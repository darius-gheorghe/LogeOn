package com.sapphyx.logeon.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storageMetadata
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.util.user.BioValidationResult
import com.sapphyx.logeon.data.repository.util.user.BioValidator
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.data.repository.util.user.UsernameValidator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val externalScope: CoroutineScope,
    private val firestore: FirebaseFirestore,
    private val storage: FirebaseStorage,
    private val usernameValidator: UsernameValidator,
    private val bioValidator: BioValidator,
) {

    internal var currentTimeMillisProvider: () -> Long = System::currentTimeMillis

    private val profileFlowCache: MutableMap<String, SharedFlow<UserProfileState>> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, SharedFlow<UserProfileState>>(
                MAX_PROFILE_FLOW_CACHE,
                LOAD_FACTOR,
                true
            ) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, SharedFlow<UserProfileState>>?
                ): Boolean = size > MAX_PROFILE_FLOW_CACHE
            }
        )

    private val profileSnapshotCache: MutableMap<String, UserProfile> =
        Collections.synchronizedMap(
            object :
                LinkedHashMap<String, UserProfile>(MAX_PROFILE_SNAPSHOT_CACHE, LOAD_FACTOR, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, UserProfile>?): Boolean =
                    size > MAX_PROFILE_SNAPSHOT_CACHE
            }
        )

    private data class CachedSearchEntry(
        val timestampMs: Long,
        val results: List<UserProfile>
    )

    private data class CachedFollowListEntry(
        val timestampMs: Long,
        val users: List<UserProfile>
    )

    private val searchCache: MutableMap<String, CachedSearchEntry> =
        Collections.synchronizedMap(
            object :
                LinkedHashMap<String, CachedSearchEntry>(
                    MAX_SEARCH_CACHE_ENTRIES,
                    LOAD_FACTOR,
                    true
                ) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, CachedSearchEntry>?
                ): Boolean = size > MAX_SEARCH_CACHE_ENTRIES
            }
        )

    private val onboardingPrefs by lazy {
        context.getSharedPreferences(ONBOARDING_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val followingCache = ConcurrentHashMap<String, Boolean>()
    private val followingFlowCache: MutableMap<String, SharedFlow<Boolean>> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, SharedFlow<Boolean>>(
                MAX_FOLLOWING_FLOW_CACHE,
                LOAD_FACTOR,
                true
            ) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, SharedFlow<Boolean>>?
                ): Boolean = size > MAX_FOLLOWING_FLOW_CACHE
            }
        )

    private val followingUidsFlowCache = ConcurrentHashMap<String, SharedFlow<Set<String>>>()
    private val followerUidsFlowCache = ConcurrentHashMap<String, SharedFlow<Set<String>>>()
    private val activeFollowingCollectors = ConcurrentHashMap<String, AtomicInteger>()
    private val activeFollowerCollectors = ConcurrentHashMap<String, AtomicInteger>()

    private val followingHydratedUids = ConcurrentHashMap.newKeySet<String>()
    private val _followingUidsFlow = MutableStateFlow<Set<String>>(emptySet())
    val followingUidsFlow: StateFlow<Set<String>> = _followingUidsFlow

    private val followerHydratedUids = ConcurrentHashMap.newKeySet<String>()
    private val followerUidsByUser = ConcurrentHashMap<String, Set<String>>()
    private val _followerUidsFlow = MutableStateFlow<Set<String>>(emptySet())
    val followerUidsFlow: StateFlow<Set<String>> = _followerUidsFlow

    private val followingListCache: MutableMap<String, CachedFollowListEntry> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, CachedFollowListEntry>(
                MAX_FOLLOW_LIST_CACHE_ENTRIES,
                LOAD_FACTOR,
                true
            ) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, CachedFollowListEntry>?
                ): Boolean = size > MAX_FOLLOW_LIST_CACHE_ENTRIES
            }
        )

    private val followersListCache: MutableMap<String, CachedFollowListEntry> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, CachedFollowListEntry>(
                MAX_FOLLOW_LIST_CACHE_ENTRIES,
                LOAD_FACTOR,
                true
            ) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, CachedFollowListEntry>?
                ): Boolean = size > MAX_FOLLOW_LIST_CACHE_ENTRIES
            }
        )

    fun isOnboardingCompletedLocally(uid: String): Boolean =
        onboardingPrefs.getBoolean("$ONBOARDED_KEY_PREFIX$uid", false)

    fun getCachedUserProfile(uid: String): UserProfile? {
        if (uid.isBlank()) return null
        profileSnapshotCache[uid]?.let { return it }
        val activeState = profileFlowCache[uid]?.replayCache?.lastOrNull()
        return (activeState as? UserProfileState.Success)?.profile
    }

    fun clearUserCaches() {
        searchCache.clear()
        profileSnapshotCache.clear()
        profileFlowCache.clear()
        followingCache.clear()
        followingFlowCache.clear()
        followingUidsFlowCache.clear()
        followerUidsFlowCache.clear()
        activeFollowingCollectors.clear()
        activeFollowerCollectors.clear()
        followingHydratedUids.clear()
        _followingUidsFlow.value = emptySet()
        followerHydratedUids.clear()
        followerUidsByUser.clear()
        _followerUidsFlow.value = emptySet()
        followingListCache.clear()
        followersListCache.clear()
    }

    fun observeUserProfile(uid: String): Flow<UserProfileState> {
        if (uid.isBlank()) return flowOf(UserProfileState.NotFound)
        synchronized(profileFlowCache) {
            profileFlowCache[uid]?.let { return it }

            val sharedFlow = callbackFlow {
                val cachedSnapshot = profileSnapshotCache[uid]
                if (cachedSnapshot != null && cachedSnapshot.onboardingCompleted) {
                    trySend(UserProfileState.Success(cachedSnapshot))
                } else {
                    trySend(UserProfileState.Loading)
                }

                val registration = firestore.collection(USERS_COLLECTION)
                    .document(uid)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_OBSERVE_PROFILE_ERROR, error)
                            if (profileSnapshotCache[uid] == null) {
                                trySend(
                                    UserProfileState.Error(
                                        error.message ?: DEFAULT_PROFILE_ERROR
                                    )
                                )
                            }
                            return@addSnapshotListener
                        }

                        val profile = snapshot?.toObject(UserProfile::class.java)
                        if (profile != null && profile.onboardingCompleted) {
                            val previous = profileSnapshotCache[uid]
                            if (previous != null && previous.followerCount != profile.followerCount) {
                                followersListCache.remove(uid)
                                if ((activeFollowerCollectors[uid]?.get() ?: 0) == 0) {
                                    followerHydratedUids.remove(uid)
                                }
                            }
                            if (previous != null && previous.followingCount != profile.followingCount) {
                                followingListCache.remove(uid)
                                if ((activeFollowingCollectors[uid]?.get() ?: 0) == 0) {
                                    followingHydratedUids.remove(uid)
                                }
                            }
                            profileSnapshotCache[uid] = profile
                            setOnboardingCompletedLocally(uid, true)
                            trySend(UserProfileState.Success(profile))
                        } else {
                            profileSnapshotCache.remove(uid)
                            followersListCache.remove(uid)
                            followingListCache.remove(uid)
                            setOnboardingCompletedLocally(uid, false)
                            trySend(UserProfileState.NotFound)
                        }
                    }
                awaitClose { registration.remove() }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = STOP_TIMEOUT),
                replay = 1
            )
            profileFlowCache[uid] = sharedFlow
            return sharedFlow
        }
    }

    suspend fun checkUsernameAvailable(
        username: String,
        currentUid: String = ""
    ): UsernameValidationResult {
        val trimmed = username.trim()
        val formatResult = usernameValidator(trimmed)
        if (formatResult != UsernameValidationResult.CORRECT) {
            return formatResult
        }
        if (currentUid.isNotBlank()) {
            val cachedOwnUsername = getCachedUserProfile(currentUid)?.username
            if (cachedOwnUsername != null && cachedOwnUsername.equals(trimmed, ignoreCase = true)) {
                return UsernameValidationResult.CORRECT
            }
        }
        return try {
            val doc = firestore.collection(USERNAMES_COLLECTION)
                .document(trimmed.lowercase())
                .get()
                .await()
            if (doc.exists()) {
                UsernameValidationResult.ALREADY_TAKEN
            } else {
                UsernameValidationResult.CORRECT
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_CHECK_USERNAME_ERROR, e)
            UsernameValidationResult.CORRECT
        }
    }

    fun checkBioValidation(bio: String): BioValidationResult {
        return bioValidator(bio)
    }

    fun completeOnboarding(
        uid: String,
        email: String,
        username: String,
        displayName: String?,
        bio: String?,
        dateOfBirthMillis: Long?,
        country: String
    ): Flow<OnboardingResponse> = flow {
        val trimmedUsername = username.trim()
        val trimmedCountry = country.trim()
        val usernameResult = usernameValidator(trimmedUsername)
        val bioResult = bioValidator(bio)

        if (usernameResult != UsernameValidationResult.CORRECT) {
            emit(OnboardingResponse.UsernameError(usernameResult))
            return@flow
        }
        if (bioResult != BioValidationResult.CORRECT) {
            emit(OnboardingResponse.BioError(bioResult))
            return@flow
        }
        if (dateOfBirthMillis == null || dateOfBirthMillis <= 0L) {
            emit(OnboardingResponse.DateOfBirthRequired)
            return@flow
        }
        if (trimmedCountry.isEmpty()) {
            emit(OnboardingResponse.CountryRequired)
            return@flow
        }
        emit(OnboardingResponse.Loading)
        val normalizedUsername = trimmedUsername.lowercase()
        val usernameDocRef = firestore.collection(USERNAMES_COLLECTION).document(normalizedUsername)
        val userDocRef = firestore.collection(USERS_COLLECTION).document(uid)
        val response = try {
            val bioSanitized = bioValidator.sanitize(bio)?.trim()?.takeIf { it.isNotEmpty() }
            val userProfile = UserProfile(
                uid = uid,
                email = email,
                username = trimmedUsername,
                displayName = displayName?.trim()?.takeIf { it.isNotEmpty() },
                bio = bioSanitized,
                dateOfBirthMillis = dateOfBirthMillis,
                country = trimmedCountry,
                onboardingCompleted = true
            )
            firestore.runTransaction { transaction ->
                val existingUsername = transaction.get(usernameDocRef)
                if (existingUsername.exists()) {
                    throw UsernameTakenException()
                }
                transaction.set(usernameDocRef, mapOf(FIELD_UID to uid))
                transaction.set(userDocRef, userProfile)
            }.await()
            profileSnapshotCache[uid] = userProfile
            setOnboardingCompletedLocally(uid, true)
            searchCache.clear()
            OnboardingResponse.Success
        } catch (e: CancellationException) {
            throw e
        } catch (_: UsernameTakenException) {
            OnboardingResponse.UsernameError(UsernameValidationResult.ALREADY_TAKEN)
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_COMPLETE_ONBOARDING_ERROR, e)
            OnboardingResponse.Error(e.message ?: DEFAULT_ONBOARDING_ERROR)
        }
        emit(response)
    }

    suspend fun uploadProfilePhoto(uid: String, imageUri: Uri): String {
        return try {
            val compressedBytes = compressAvatarImage(imageUri)
            val photoRef = storage.reference.child("$PROFILE_PHOTOS_PATH/$uid/$AVATAR_FILE_NAME")
            val metadata = storageMetadata {
                contentType = AVATAR_CONTENT_TYPE
            }
            photoRef.putBytes(compressedBytes, metadata).await()
            photoRef.downloadUrl.await().toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_UPLOAD_PHOTO_ERROR, e)
            throw e
        }
    }

    suspend fun deleteProfilePhoto(uid: String) {
        try {
            val photoRef = storage.reference.child("$PROFILE_PHOTOS_PATH/$uid/$AVATAR_FILE_NAME")
            photoRef.delete().await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: StorageException) {
            if (e.errorCode != StorageException.ERROR_OBJECT_NOT_FOUND) {
                Log.e(LOG_TAG, LOG_DELETE_PHOTO_ERROR, e)
                throw e
            }
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_DELETE_PHOTO_ERROR, e)
            throw e
        }
    }

    fun updateUserProfile(
        uid: String,
        oldUsername: String,
        newUsername: String,
        displayName: String?,
        bio: String?,
        country: String,
        photoUrl: String?
    ): Flow<UpdateProfileResponse> = flow {
        val trimmedNewUsername = newUsername.trim()
        val trimmedOldUsername = oldUsername.trim()
        val trimmedCountry = country.trim()
        val usernameResult = usernameValidator(trimmedNewUsername)
        val bioResult = bioValidator(bio)

        if (usernameResult != UsernameValidationResult.CORRECT) {
            emit(UpdateProfileResponse.UsernameError(usernameResult))
            return@flow
        }
        if (bioResult != BioValidationResult.CORRECT) {
            emit(UpdateProfileResponse.BioError(bioResult))
            return@flow
        }
        if (trimmedCountry.isEmpty()) {
            emit(UpdateProfileResponse.CountryRequired)
            return@flow
        }
        emit(UpdateProfileResponse.Loading)
        val normalizedNew = trimmedNewUsername.lowercase()
        val normalizedOld = trimmedOldUsername.lowercase()
        val isUsernameChanged = normalizedNew != normalizedOld
        val newUsernameDocRef = firestore.collection(USERNAMES_COLLECTION).document(normalizedNew)
        val oldUsernameDocRef = firestore.collection(USERNAMES_COLLECTION).document(normalizedOld)
        val userDocRef = firestore.collection(USERS_COLLECTION).document(uid)
        val sanitizedDisplayName = displayName?.trim()?.takeIf { it.isNotEmpty() }
        val sanitizedBio = bioValidator.sanitize(bio)?.trim()?.takeIf { it.isNotEmpty() }
        val response = try {
            firestore.runTransaction { transaction ->
                if (isUsernameChanged) {
                    val existingUsername = transaction.get(newUsernameDocRef)
                    if (existingUsername.exists()) {
                        throw UsernameTakenException()
                    }
                    transaction.set(newUsernameDocRef, mapOf(FIELD_UID to uid))
                    if (normalizedOld.isNotEmpty()) {
                        transaction.delete(oldUsernameDocRef)
                    }
                }
                transaction.update(
                    userDocRef,
                    mapOf(
                        FIELD_USERNAME to trimmedNewUsername,
                        FIELD_DISPLAY_NAME to sanitizedDisplayName,
                        FIELD_BIO to sanitizedBio,
                        FIELD_COUNTRY to trimmedCountry,
                        FIELD_PHOTO_URL to photoUrl
                    )
                )
            }.await()
            profileSnapshotCache[uid]?.let { existing ->
                profileSnapshotCache[uid] = existing.copy(
                    username = trimmedNewUsername,
                    displayName = sanitizedDisplayName,
                    bio = sanitizedBio,
                    country = trimmedCountry,
                    photoUrl = photoUrl
                )
            }
            searchCache.clear()
            UpdateProfileResponse.Success
        } catch (e: CancellationException) {
            throw e
        } catch (_: UsernameTakenException) {
            UpdateProfileResponse.UsernameError(UsernameValidationResult.ALREADY_TAKEN)
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_UPDATE_PROFILE_ERROR, e)
            UpdateProfileResponse.Error(e.message ?: DEFAULT_UPDATE_PROFILE_ERROR)
        }
        emit(response)
    }

    suspend fun deleteUserData(uid: String, username: String) {
        try {
            val normalizedUsername = username.trim().lowercase()
            val userDocRef = firestore.collection(USERS_COLLECTION).document(uid)
            val tasteSummaryDocRef = userDocRef
                .collection(TASTE_PROFILE_SUBCOLLECTION)
                .document(TASTE_SUMMARY_DOC)
            val usernameDocRef = if (normalizedUsername.isNotEmpty()) {
                firestore.collection(USERNAMES_COLLECTION).document(normalizedUsername)
            } else {
                null
            }
            firestore.runTransaction { transaction ->
                if (usernameDocRef != null) {
                    transaction.delete(usernameDocRef)
                }
                transaction.delete(tasteSummaryDocRef)
                transaction.delete(userDocRef)
            }.await()
            deleteProfilePhoto(uid)
            searchCache.clear()
            profileSnapshotCache.remove(uid)
            profileFlowCache.remove(uid)
            followingListCache.remove(uid)
            followersListCache.remove(uid)
            setOnboardingCompletedLocally(uid, false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_DELETE_USER_DATA_ERROR, e)
            throw e
        }
    }

    suspend fun searchUsers(query: String, excludeUid: String = ""): List<UserProfile> {
        val normalized = query.trim().lowercase()
        if (normalized.length < MIN_SEARCH_QUERY_LENGTH) return emptyList()
        val now = currentTimeMillisProvider()
        val cached = searchCache[normalized]
        if (cached != null && (now - cached.timestampMs) < SEARCH_CACHE_TTL_MS) {
            return cached.results.filterNot { it.uid == excludeUid }
        }
        return try {
            val snapshot = firestore.collection(USERS_COLLECTION)
                .orderBy(FIELD_USERNAME)
                .startAt(normalized)
                .endAt(normalized + SEARCH_PREFIX_END)
                .limit(SEARCH_RESULT_LIMIT)
                .get()
                .await()
            val results = snapshot.documents
                .mapNotNull { it.toObject(UserProfile::class.java) }
                .filter { it.onboardingCompleted }
            results.forEach { profile ->
                if (profile.uid.isNotBlank()) {
                    profileSnapshotCache[profile.uid] = profile
                }
            }
            searchCache[normalized] = CachedSearchEntry(timestampMs = now, results = results)
            results.filterNot { it.uid == excludeUid }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_SEARCH_USERS_ERROR, e)
            throw e
        }
    }

    fun observeIsFollowing(currentUid: String, targetUid: String): Flow<Boolean> {
        if (currentUid.isBlank() || targetUid.isBlank() || currentUid == targetUid) {
            return flowOf(false)
        }
        if (followingHydratedUids.contains(currentUid) ||
            (activeFollowingCollectors[currentUid]?.get() ?: 0) > 0
        ) {
            return observeFollowingUids(currentUid)
                .map { targetUid in it }
                .distinctUntilChanged()
        }
        val cacheKey = "${currentUid}_$targetUid"
        synchronized(followingFlowCache) {
            followingFlowCache[cacheKey]?.let { return it }
            val sharedFlow = callbackFlow {
                followingCache[cacheKey]?.let { trySend(it) }
                val registration = firestore.collection(USERS_COLLECTION)
                    .document(targetUid)
                    .collection(FOLLOWERS_SUBCOLLECTION)
                    .document(currentUid)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_OBSERVE_FOLLOW_ERROR, error)
                            trySend(followingCache[cacheKey] ?: false)
                            return@addSnapshotListener
                        }
                        val isFollowing = snapshot?.exists() == true
                        followingCache[cacheKey] = isFollowing
                        publishFollowingUids(currentUid)
                        trySend(isFollowing)
                    }
                awaitClose { registration.remove() }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = STOP_TIMEOUT),
                replay = 1
            )
            followingFlowCache[cacheKey] = sharedFlow
            return sharedFlow
        }
    }

    suspend fun getFollowingUserIds(
        currentUid: String,
        targetUids: List<String>
    ): Set<String> {
        if (currentUid.isBlank() || targetUids.isEmpty()) return emptySet()
        if (!followingHydratedUids.contains(currentUid) &&
            (activeFollowingCollectors[currentUid]?.get() ?: 0) > 0
        ) {
            observeFollowingUids(currentUid).first()
        } else if (followingHydratedUids.add(currentUid)) {
            try {
                val snap = firestore.collection(USERS_COLLECTION)
                    .document(currentUid)
                    .collection(FOLLOWING_SUBCOLLECTION)
                    .get()
                    .await()
                for (doc in snap.documents) {
                    val followedUid = doc.id
                    if (followedUid.isNotBlank()) {
                        followingCache["${currentUid}_$followedUid"] = true
                    }
                }
                publishFollowingUids(currentUid)
            } catch (e: CancellationException) {
                followingHydratedUids.remove(currentUid)
                throw e
            } catch (e: Exception) {
                followingHydratedUids.remove(currentUid)
                Log.e(LOG_TAG, LOG_OBSERVE_FOLLOW_ERROR, e)
            }
        }
        return targetUids.filterTo(mutableSetOf()) { targetUid ->
            targetUid != currentUid && followingCache["${currentUid}_$targetUid"] == true
        }
    }

    suspend fun toggleFollow(
        currentUid: String,
        targetUid: String,
        currentlyFollowing: Boolean
    ): Boolean {
        if (currentUid.isBlank() || targetUid.isBlank() || currentUid == targetUid) {
            return currentlyFollowing
        }
        val shouldFollow = !currentlyFollowing
        val targetUserRef = firestore.collection(USERS_COLLECTION).document(targetUid)
        val currentUserRef = firestore.collection(USERS_COLLECTION).document(currentUid)
        val followerDocRef = targetUserRef
            .collection(FOLLOWERS_SUBCOLLECTION)
            .document(currentUid)
        val followingDocRef = currentUserRef
            .collection(FOLLOWING_SUBCOLLECTION)
            .document(targetUid)
        val now = currentTimeMillisProvider()
        return try {
            firestore.runTransaction { transaction ->
                val existingFollowerSnap = transaction.get(followerDocRef)
                val isAlreadyFollowing = existingFollowerSnap.exists()
                if (shouldFollow && !isAlreadyFollowing) {
                    transaction.set(
                        followerDocRef,
                        mapOf(
                            FIELD_UID to currentUid,
                            FIELD_CREATED_AT to now
                        )
                    )
                    transaction.set(
                        followingDocRef,
                        mapOf(
                            FIELD_UID to targetUid,
                            FIELD_CREATED_AT to now
                        )
                    )
                    transaction.update(
                        targetUserRef,
                        FIELD_FOLLOWER_COUNT,
                        FieldValue.increment(1L)
                    )
                    transaction.update(
                        currentUserRef,
                        FIELD_FOLLOWING_COUNT,
                        FieldValue.increment(1L)
                    )
                } else if (!shouldFollow && isAlreadyFollowing) {
                    transaction.delete(followerDocRef)
                    transaction.delete(followingDocRef)
                    transaction.update(
                        targetUserRef,
                        FIELD_FOLLOWER_COUNT,
                        FieldValue.increment(-1L)
                    )
                    transaction.update(
                        currentUserRef,
                        FIELD_FOLLOWING_COUNT,
                        FieldValue.increment(-1L)
                    )
                }
            }.await()
            followingCache["${currentUid}_$targetUid"] = shouldFollow
            publishFollowingUids(currentUid)
            updateCachedFollowListsOnToggle(
                currentUid = currentUid,
                targetUid = targetUid,
                shouldFollow = shouldFollow,
                timestampMs = now
            )
            val delta = if (shouldFollow) 1L else -1L
            profileSnapshotCache[targetUid]?.let { target ->
                profileSnapshotCache[targetUid] = target.copy(
                    followerCount = (target.followerCount + delta).coerceAtLeast(0L)
                )
            }
            profileSnapshotCache[currentUid]?.let { current ->
                profileSnapshotCache[currentUid] = current.copy(
                    followingCount = (current.followingCount + delta).coerceAtLeast(0L)
                )
            }
            shouldFollow
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_TOGGLE_FOLLOW_ERROR, e)
            throw e
        }
    }

    internal suspend fun ensureFollowerIdsLoaded(
        currentUid: String,
        forceRefresh: Boolean = false
    ): Set<String> {
        if (currentUid.isBlank()) return emptySet()
        if (forceRefresh) {
            followerHydratedUids.remove(currentUid)
        }
        if (!followerHydratedUids.contains(currentUid) &&
            (activeFollowerCollectors[currentUid]?.get() ?: 0) > 0
        ) {
            return observeFollowerUids(currentUid).first()
        }
        if (followerHydratedUids.add(currentUid)) {
            try {
                val snap = firestore.collection(USERS_COLLECTION)
                    .document(currentUid)
                    .collection(FOLLOWERS_SUBCOLLECTION)
                    .get()
                    .await()
                val ids =
                    snap.documents.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }.toSet()
                followerUidsByUser[currentUid] = ids
                _followerUidsFlow.value = ids
            } catch (e: CancellationException) {
                followerHydratedUids.remove(currentUid)
                throw e
            } catch (e: Exception) {
                followerHydratedUids.remove(currentUid)
                Log.e(LOG_TAG, LOG_OBSERVE_FOLLOW_ERROR, e)
            }
        }
        return followerUidsByUser[currentUid].orEmpty()
    }

    fun observeFollowerUids(currentUid: String): Flow<Set<String>> {
        if (currentUid.isBlank()) return flowOf(emptySet())
        val shared = followerUidsFlowCache.getOrPut(currentUid) {
            val counter = activeFollowerCollectors.getOrPut(currentUid) { AtomicInteger(0) }
            callbackFlow {
                val initial = followerUidsByUser[currentUid].orEmpty()
                if (initial.isNotEmpty()) {
                    trySend(initial)
                }
                val registration = firestore.collection(USERS_COLLECTION)
                    .document(currentUid)
                    .collection(FOLLOWERS_SUBCOLLECTION)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_OBSERVE_FOLLOW_ERROR, error)
                            return@addSnapshotListener
                        }
                        val ids = snapshot?.documents
                            ?.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }
                            ?.toSet()
                            ?: emptySet()
                        followerHydratedUids.add(currentUid)
                        followerUidsByUser[currentUid] = ids
                        _followerUidsFlow.value = ids
                        trySend(ids)
                    }
                awaitClose { registration.remove() }
            }
                .distinctUntilChanged()
                .onStart { counter.incrementAndGet() }
                .onCompletion { counter.updateAndGet { if (it > 0) it - 1 else 0 } }
                .shareIn(
                    scope = externalScope,
                    started = SharingStarted.WhileSubscribed(stopTimeoutMillis = STOP_TIMEOUT),
                    replay = 1
                )
        }
        return shared
    }

    fun observeFollowingUids(currentUid: String): Flow<Set<String>> {
        if (currentUid.isBlank()) return flowOf(emptySet())
        val shared = followingUidsFlowCache.getOrPut(currentUid) {
            val counter = activeFollowingCollectors.getOrPut(currentUid) { AtomicInteger(0) }
            callbackFlow {
                val prefix = "${currentUid}_"
                val initial = followingCache.entries
                    .filter { (key, isFollowing) -> key.startsWith(prefix) && isFollowing }
                    .map { (key, _) -> key.removePrefix(prefix) }
                    .toSet()
                if (initial.isNotEmpty()) {
                    trySend(initial)
                }
                val registration = firestore.collection(USERS_COLLECTION)
                    .document(currentUid)
                    .collection(FOLLOWING_SUBCOLLECTION)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_OBSERVE_FOLLOW_ERROR, error)
                            return@addSnapshotListener
                        }
                        val ids = snapshot?.documents
                            ?.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }
                            ?.toSet()
                            ?: emptySet()
                        followingCache.keys.removeIf { it.startsWith(prefix) }
                        for (id in ids) {
                            followingCache["$prefix$id"] = true
                        }
                        followingHydratedUids.add(currentUid)
                        _followingUidsFlow.value = ids
                        trySend(ids)
                    }
                awaitClose { registration.remove() }
            }
                .distinctUntilChanged()
                .onStart { counter.incrementAndGet() }
                .onCompletion { counter.updateAndGet { if (it > 0) it - 1 else 0 } }
                .shareIn(
                    scope = externalScope,
                    started = SharingStarted.WhileSubscribed(stopTimeoutMillis = STOP_TIMEOUT),
                    replay = 1
                )
        }
        return shared
    }

    suspend fun getFollowingUsers(
        uid: String,
        forceRefresh: Boolean = false
    ): List<UserProfile> {
        if (uid.isBlank()) return emptyList()
        val now = currentTimeMillisProvider()
        if (!forceRefresh) {
            val cached = followingListCache[uid]
            if (cached != null && (now - cached.timestampMs) < FOLLOW_LIST_CACHE_TTL_MS) {
                return cached.users.map { profileSnapshotCache[it.uid] ?: it }
            }
        }
        return try {
            val snap = firestore.collection(USERS_COLLECTION)
                .document(uid)
                .collection(FOLLOWING_SUBCOLLECTION)
                .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                .get()
                .await()
            val orderedIds = snap.documents.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }
            val resolved = fetchProfilesBatched(orderedIds)
            followingListCache[uid] = CachedFollowListEntry(timestampMs = now, users = resolved)
            resolved
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_FETCH_FOLLOW_LIST_ERROR, e)
            throw e
        }
    }

    suspend fun getFollowerUsers(
        uid: String,
        forceRefresh: Boolean = false
    ): List<UserProfile> {
        if (uid.isBlank()) return emptyList()
        val now = currentTimeMillisProvider()
        if (!forceRefresh) {
            val cached = followersListCache[uid]
            if (cached != null && (now - cached.timestampMs) < FOLLOW_LIST_CACHE_TTL_MS) {
                return cached.users.map { profileSnapshotCache[it.uid] ?: it }
            }
        }
        return try {
            val snap = firestore.collection(USERS_COLLECTION)
                .document(uid)
                .collection(FOLLOWERS_SUBCOLLECTION)
                .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                .get()
                .await()
            val orderedIds = snap.documents.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }
            val resolved = fetchProfilesBatched(orderedIds)
            followersListCache[uid] = CachedFollowListEntry(timestampMs = now, users = resolved)
            resolved
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_FETCH_FOLLOW_LIST_ERROR, e)
            throw e
        }
    }

    suspend fun removeFollower(currentUid: String, followerUid: String) {
        if (currentUid.isBlank() || followerUid.isBlank() || currentUid == followerUid) return
        val currentUserRef = firestore.collection(USERS_COLLECTION).document(currentUid)
        val followerUserRef = firestore.collection(USERS_COLLECTION).document(followerUid)
        val followerDocRef = currentUserRef
            .collection(FOLLOWERS_SUBCOLLECTION)
            .document(followerUid)
        val followingDocRef = followerUserRef
            .collection(FOLLOWING_SUBCOLLECTION)
            .document(currentUid)
        try {
            firestore.runTransaction { transaction ->
                val existingSnap = transaction.get(followerDocRef)
                if (existingSnap.exists()) {
                    transaction.delete(followerDocRef)
                    transaction.delete(followingDocRef)
                    transaction.update(
                        currentUserRef,
                        FIELD_FOLLOWER_COUNT,
                        FieldValue.increment(-1L)
                    )
                    transaction.update(
                        followerUserRef,
                        FIELD_FOLLOWING_COUNT,
                        FieldValue.increment(-1L)
                    )
                }
            }.await()
            val updatedFollowers = followerUidsByUser[currentUid].orEmpty() - followerUid
            followerUidsByUser[currentUid] = updatedFollowers
            _followerUidsFlow.value = updatedFollowers
            followersListCache[currentUid]?.let { cached ->
                followersListCache[currentUid] = cached.copy(
                    users = cached.users.filterNot { it.uid == followerUid }
                )
            }
            followingListCache[followerUid]?.let { cached ->
                followingListCache[followerUid] = cached.copy(
                    users = cached.users.filterNot { it.uid == currentUid }
                )
            }
            profileSnapshotCache[currentUid]?.let { current ->
                profileSnapshotCache[currentUid] = current.copy(
                    followerCount = (current.followerCount - 1L).coerceAtLeast(0L)
                )
            }
            profileSnapshotCache[followerUid]?.let { follower ->
                profileSnapshotCache[followerUid] = follower.copy(
                    followingCount = (follower.followingCount - 1L).coerceAtLeast(0L)
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_REMOVE_FOLLOWER_ERROR, e)
            throw e
        }
    }

    fun seedProfile(profile: UserProfile) {
        if (profile.uid.isBlank() || profileSnapshotCache.containsKey(profile.uid)) return
        profileSnapshotCache.putIfAbsent(profile.uid, profile)
    }

    fun seedProfileSummary(
        uid: String,
        username: String,
        displayName: String?,
        photoUrl: String?
    ) {
        if (uid.isBlank() || profileSnapshotCache.containsKey(uid)) return
        profileSnapshotCache.putIfAbsent(
            uid,
            UserProfile(
                uid = uid,
                username = username,
                displayName = displayName,
                photoUrl = photoUrl,
                onboardingCompleted = true
            )
        )
    }

    private fun updateCachedFollowListsOnToggle(
        currentUid: String,
        targetUid: String,
        shouldFollow: Boolean,
        timestampMs: Long
    ) {
        if (!shouldFollow) {
            followingListCache[currentUid]?.let { cached ->
                followingListCache[currentUid] = cached.copy(
                    users = cached.users.filterNot { it.uid == targetUid }
                )
            }
            followersListCache[targetUid]?.let { cached ->
                followersListCache[targetUid] = cached.copy(
                    users = cached.users.filterNot { it.uid == currentUid }
                )
            }
        } else {
            val targetProfile = getCachedUserProfile(targetUid)
            if (targetProfile != null) {
                followingListCache[currentUid]?.let { cached ->
                    val deduplicated = cached.users.filterNot { it.uid == targetUid }
                    followingListCache[currentUid] = CachedFollowListEntry(
                        timestampMs = timestampMs,
                        users = listOf(targetProfile) + deduplicated
                    )
                }
            } else {
                followingListCache.remove(currentUid)
            }
            val currentProfile = getCachedUserProfile(currentUid)
            if (currentProfile != null) {
                followersListCache[targetUid]?.let { cached ->
                    val deduplicated = cached.users.filterNot { it.uid == currentUid }
                    followersListCache[targetUid] = CachedFollowListEntry(
                        timestampMs = timestampMs,
                        users = listOf(currentProfile) + deduplicated
                    )
                }
            } else {
                followersListCache.remove(targetUid)
            }
        }
    }

    private suspend fun fetchProfilesBatched(orderedIds: List<String>): List<UserProfile> {
        if (orderedIds.isEmpty()) return emptyList()
        val resolvedById = HashMap<String, UserProfile>(orderedIds.size)
        val missingIds = ArrayList<String>()
        for (id in orderedIds) {
            val cached = profileSnapshotCache[id]
            if (cached != null && cached.onboardingCompleted) {
                resolvedById[id] = cached
            } else {
                missingIds.add(id)
            }
        }
        for (chunk in missingIds.chunked(FIRESTORE_WHERE_IN_LIMIT)) {
            val querySnap = firestore.collection(USERS_COLLECTION)
                .whereIn(FieldPath.documentId(), chunk)
                .get()
                .await()
            for (doc in querySnap.documents) {
                val profile = doc.toObject(UserProfile::class.java)
                if (profile != null && profile.onboardingCompleted) {
                    val normalizedProfile =
                        if (profile.uid.isBlank()) profile.copy(uid = doc.id) else profile
                    profileSnapshotCache[normalizedProfile.uid] = normalizedProfile
                    resolvedById[normalizedProfile.uid] = normalizedProfile
                }
            }
        }
        return orderedIds.mapNotNull { resolvedById[it] }
    }

    private fun publishFollowingUids(currentUid: String) {
        if (currentUid.isBlank()) return
        val prefix = "${currentUid}_"
        val updated = followingCache.entries
            .filter { (key, isFollowing) -> key.startsWith(prefix) && isFollowing }
            .map { (key, _) -> key.removePrefix(prefix) }
            .toSet()
        _followingUidsFlow.value = updated
    }

    private suspend fun compressAvatarImage(imageUri: Uri): ByteArray =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(imageUri)?.use { input ->
                BitmapFactory.decodeStream(input, null, boundsOptions)
            }
            val sampleSize = calculateInSampleSize(
                width = boundsOptions.outWidth,
                height = boundsOptions.outHeight,
            )
            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decodedBitmap = resolver.openInputStream(imageUri)?.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOptions)
            } ?: throw IllegalArgumentException(UNABLE_TO_DECODE_EXCEPTION)
            val rotatedBitmap = applyExifOrientation(imageUri, decodedBitmap)
            val side = minOf(rotatedBitmap.width, rotatedBitmap.height)
            val xOffset = (rotatedBitmap.width - side) / 2
            val yOffset = (rotatedBitmap.height - side) / 2
            val squareBitmap = Bitmap.createBitmap(rotatedBitmap, xOffset, yOffset, side, side)
            if (squareBitmap !== rotatedBitmap) rotatedBitmap.recycle()
            val scaledBitmap = if (side > AVATAR_MAX_DIMENSION_PX) {
                squareBitmap.scale(AVATAR_MAX_DIMENSION_PX, AVATAR_MAX_DIMENSION_PX).also {
                    if (it !== squareBitmap) squareBitmap.recycle()
                }
            } else {
                squareBitmap
            }
            ByteArrayOutputStream().use { outputStream ->
                scaledBitmap.compress(Bitmap.CompressFormat.JPEG, AVATAR_JPEG_QUALITY, outputStream)
                scaledBitmap.recycle()
                outputStream.toByteArray()
            }
        }

    private fun applyExifOrientation(imageUri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = context.contentResolver.openInputStream(imageUri)?.use { input ->
            ExifInterface(input).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> ORIENTATION_ROTATE_90_DEGREES
            ExifInterface.ORIENTATION_ROTATE_180 -> ORIENTATION_ROTATE_180_DEGREES
            ExifInterface.ORIENTATION_ROTATE_270 -> ORIENTATION_ROTATE_270_DEGREES
            else -> return bitmap
        }
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
            if (it !== bitmap) bitmap.recycle()
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int): Int {
        var inSampleSize = 1
        if (height > AVATAR_MAX_DIMENSION_PX || width > AVATAR_MAX_DIMENSION_PX) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= AVATAR_MAX_DIMENSION_PX &&
                (halfWidth / inSampleSize) >= AVATAR_MAX_DIMENSION_PX
            ) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun setOnboardingCompletedLocally(uid: String, completed: Boolean) {
        if (completed) {
            onboardingPrefs.edit { putBoolean("$ONBOARDED_KEY_PREFIX$uid", true) }
        } else {
            onboardingPrefs.edit { remove("$ONBOARDED_KEY_PREFIX$uid") }
        }
    }

    private class UsernameTakenException : Exception()
    private companion object {
        const val LOG_TAG = "UserRepository"
        const val USERS_COLLECTION = "users"
        const val USERNAMES_COLLECTION = "usernames"
        const val PROFILE_PHOTOS_PATH = "profile_photos"
        const val AVATAR_FILE_NAME = "avatar.jpg"
        const val AVATAR_CONTENT_TYPE = "image/jpeg"
        const val AVATAR_MAX_DIMENSION_PX = 512
        const val AVATAR_JPEG_QUALITY = 80
        const val FIELD_UID = "uid"
        const val FIELD_USERNAME = "username"
        const val FIELD_DISPLAY_NAME = "displayName"
        const val FIELD_BIO = "bio"
        const val FIELD_COUNTRY = "country"
        const val FIELD_PHOTO_URL = "photoUrl"
        const val DEFAULT_PROFILE_ERROR = "Failed to load user profile"
        const val DEFAULT_ONBOARDING_ERROR = "Failed to complete onboarding"
        const val LOG_OBSERVE_PROFILE_ERROR = "Error observing user profile"
        const val LOG_CHECK_USERNAME_ERROR = "Error checking username availability"
        const val LOG_COMPLETE_ONBOARDING_ERROR = "Error completing onboarding"
        const val DEFAULT_UPDATE_PROFILE_ERROR = "Failed to update profile"
        const val LOG_UPDATE_PROFILE_ERROR = "Error updating user profile"
        const val LOG_DELETE_USER_DATA_ERROR = "Error deleting user data"
        const val LOG_UPLOAD_PHOTO_ERROR = "Error uploading profile photo"
        const val LOG_DELETE_PHOTO_ERROR = "Error deleting profile photo"
        const val SEARCH_PREFIX_END = "\uf8ff"
        const val MIN_SEARCH_QUERY_LENGTH = 2
        const val SEARCH_RESULT_LIMIT = 20L
        const val LOG_SEARCH_USERS_ERROR = "Error searching users"
        const val MAX_PROFILE_FLOW_CACHE = 50
        const val MAX_PROFILE_SNAPSHOT_CACHE = 100
        const val MAX_FOLLOWING_FLOW_CACHE = 100
        const val MAX_SEARCH_CACHE_ENTRIES = 50
        const val MAX_FOLLOW_LIST_CACHE_ENTRIES = 30
        const val SEARCH_CACHE_TTL_MS = 60_000L
        const val FOLLOW_LIST_CACHE_TTL_MS = 180_000L
        const val ONBOARDING_PREFS_NAME = "user_onboarding_prefs"
        const val ONBOARDED_KEY_PREFIX = "onboarded_"
        const val TASTE_PROFILE_SUBCOLLECTION = "taste_profile"
        const val TASTE_SUMMARY_DOC = "summary"
        const val UNABLE_TO_DECODE_EXCEPTION = "Unable to decode selected image."
        const val STOP_TIMEOUT = 5_000L
        const val LOAD_FACTOR = 0.75f
        const val ORIENTATION_ROTATE_90_DEGREES = 90f
        const val ORIENTATION_ROTATE_180_DEGREES = 180f
        const val ORIENTATION_ROTATE_270_DEGREES = 270f
        const val FOLLOWERS_SUBCOLLECTION = "followers"
        const val FOLLOWING_SUBCOLLECTION = "following"
        const val FIELD_FOLLOWER_COUNT = "followerCount"
        const val FIELD_FOLLOWING_COUNT = "followingCount"
        const val FIELD_CREATED_AT = "createdAt"
        const val LOG_OBSERVE_FOLLOW_ERROR = "Error observing follow state"
        const val LOG_TOGGLE_FOLLOW_ERROR = "Error toggling follow state"
        const val FIRESTORE_WHERE_IN_LIMIT = 30
        const val LOG_FETCH_FOLLOW_LIST_ERROR = "Error fetching follow list"
        const val LOG_REMOVE_FOLLOWER_ERROR = "Error removing follower"
    }
}

sealed interface UserProfileState {
    data object Loading : UserProfileState
    data object NotFound : UserProfileState
    data class Success(val profile: UserProfile) : UserProfileState
    data class Error(val message: String) : UserProfileState
}

sealed interface OnboardingResponse {
    data object Loading : OnboardingResponse
    data object Success : OnboardingResponse
    data class UsernameError(val error: UsernameValidationResult) : OnboardingResponse
    data class BioError(val error: BioValidationResult) : OnboardingResponse
    data object DateOfBirthRequired : OnboardingResponse
    data object CountryRequired : OnboardingResponse
    data class Error(val message: String) : OnboardingResponse
}

sealed interface UpdateProfileResponse {
    data object Loading : UpdateProfileResponse
    data object Success : UpdateProfileResponse
    data class UsernameError(val error: UsernameValidationResult) : UpdateProfileResponse
    data class BioError(val error: BioValidationResult) : UpdateProfileResponse
    data object CountryRequired : UpdateProfileResponse
    data class Error(val message: String) : UpdateProfileResponse
}