package com.sapphyx.logeon.data.repository

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storageMetadata
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.model.UserTasteProfile
import com.sapphyx.logeon.data.repository.util.video.ShortVideoRecommender
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.milliseconds

@Singleton
class VideoRepository @OptIn(UnstableApi::class)
@Inject constructor(
    @ApplicationContext private val context: Context,
    private val externalScope: CoroutineScope,
    private val firestore: FirebaseFirestore,
    private val storage: FirebaseStorage,
    val cacheDataSourceFactory: CacheDataSource.Factory,
    private val shortVideoRecommender: ShortVideoRecommender = ShortVideoRecommender()
) {

    private val userShortsFlowCache = ConcurrentHashMap<String, SharedFlow<UserShortsState>>()
    private val userRepostsFlowCache = ConcurrentHashMap<String, SharedFlow<UserShortsState>>()
    private val initialRepostCursorByUid = ConcurrentHashMap<String, Long>()
    private val feedCache = ConcurrentHashMap<String, CachedFeedEntry>()
    private val shortMetadataCache = ConcurrentHashMap<String, CachedShortEntry>()
    private val tasteProfileFlowCache = ConcurrentHashMap<String, SharedFlow<UserTasteProfile>>()
    private val tasteProfileCache = ConcurrentHashMap<String, UserTasteProfile>()
    private val likedShortsCache = ConcurrentHashMap<String, Boolean>()
    private val likedShortsHydratedUids = ConcurrentHashMap.newKeySet<String>()
    private val repostedShortsCache = ConcurrentHashMap<String, Boolean>()
    private val repostedShortsHydratedUids = ConcurrentHashMap.newKeySet<String>()
    private val recordedWatchSignals = ConcurrentHashMap.newKeySet<String>()
    private val commentsFlowCache = ConcurrentHashMap<String, SharedFlow<List<ShortComment>>>()
    private val likedCommentsCache = ConcurrentHashMap<String, Boolean>()
    private val prefetchedUrls = ConcurrentHashMap.newKeySet<String>()
    private val viewedShortIdsSession = ConcurrentHashMap.newKeySet<String>()
    private val pendingViewShortIds = ConcurrentHashMap.newKeySet<String>()
    private val pendingViewAuthorsByShortId = ConcurrentHashMap<String, String>()

    @Volatile
    private var viewFlushJob: Job? = null
    private val _feedInvalidated = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val feedInvalidated: Flow<Unit> = _feedInvalidated.asSharedFlow()

    private data class CachedFeedEntry(
        val shorts: List<ShortVideo>,
        val fetchedAtMillis: Long
    )

    private data class CachedShortEntry(
        val shortVideo: ShortVideo,
        val cachedAtMillis: Long
    )

    private fun cacheShorts(shorts: List<ShortVideo>) {
        if (shorts.isEmpty()) return
        val now = System.currentTimeMillis()
        for (short in shorts) {
            if (short.shortId.isNotBlank()) {
                shortMetadataCache[short.shortId] = CachedShortEntry(
                    shortVideo = short,
                    cachedAtMillis = now
                )
            }
        }
    }

    private fun getCachedShortIfFresh(shortId: String): ShortVideo? {
        val entry = shortMetadataCache[shortId] ?: return null
        if (System.currentTimeMillis() - entry.cachedAtMillis > SHORT_CACHE_TTL_MS) {
            shortMetadataCache.remove(shortId)
            return null
        }
        return entry.shortVideo
    }

    fun clearSessionCaches() {
        feedCache.clear()
        shortMetadataCache.clear()
        tasteProfileFlowCache.clear()
        tasteProfileCache.clear()
        likedShortsCache.clear()
        likedShortsHydratedUids.clear()
        repostedShortsCache.clear()
        repostedShortsHydratedUids.clear()
        recordedWatchSignals.clear()
        userShortsFlowCache.clear()
        userRepostsFlowCache.clear()
        initialRepostCursorByUid.clear()
        commentsFlowCache.clear()
        viewedShortIdsSession.clear()
        likedCommentsCache.clear()
    }

    fun invalidateFeedCache() {
        feedCache.clear()
        _feedInvalidated.tryEmit(Unit)
    }

    fun observeUserShorts(uid: String): Flow<UserShortsState> {
        return userShortsFlowCache.getOrPut(uid) {
            callbackFlow {
                trySend(UserShortsState.Loading)

                val registration = firestore.collection(SHORTS_COLLECTION)
                    .whereEqualTo(FIELD_AUTHOR_UID, uid)
                    .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                    .limit(PROFILE_SHORTS_PAGE_SIZE)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_OBSERVE_SHORTS_ERROR, error)
                            trySend(UserShortsState.Error(error.message ?: DEFAULT_OBSERVE_ERROR))
                            return@addSnapshotListener
                        }

                        val shortVideos = snapshot?.documents
                            ?.mapNotNull { it.toObject(ShortVideo::class.java) }
                            .orEmpty()
                        cacheShorts(shortVideos)
                        trySend(UserShortsState.Success(shortVideos))
                    }

                awaitClose { registration.remove() }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
                replay = 1
            )
        }
    }

    suspend fun loadMoreUserShorts(
        uid: String,
        lastCreatedAt: Long,
        pageSize: Long = PROFILE_SHORTS_PAGE_SIZE
    ): List<ShortVideo> {
        if (uid.isBlank() || lastCreatedAt <= 0L) return emptyList()
        return try {
            val snap = firestore.collection(SHORTS_COLLECTION)
                .whereEqualTo(FIELD_AUTHOR_UID, uid)
                .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                .startAfter(lastCreatedAt)
                .limit(pageSize)
                .get()
                .await()
            val shorts = snap.documents.mapNotNull { it.toObject(ShortVideo::class.java) }
            cacheShorts(shorts)
            shorts
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_OBSERVE_SHORTS_ERROR, e)
            emptyList()
        }
    }

    fun observeUserRepostedShorts(uid: String): Flow<UserShortsState> {
        if (uid.isBlank()) return flowOf(UserShortsState.Success(emptyList()))
        return userRepostsFlowCache.getOrPut(uid) {
            callbackFlow {
                trySend(UserShortsState.Loading)

                val registration = firestore.collection(USERS_COLLECTION)
                    .document(uid)
                    .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                    .orderBy(FIELD_REPOSTED_AT, Query.Direction.DESCENDING)
                    .limit(PROFILE_SHORTS_PAGE_SIZE)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_OBSERVE_REPOSTS_ERROR, error)
                            trySend(UserShortsState.Error(error.message ?: DEFAULT_REPOSTS_ERROR))
                            return@addSnapshotListener
                        }

                        val docs = snapshot?.documents.orEmpty()
                        val orderedShortIds = docs.map { it.id }
                        val oldestRepostedAt = docs.lastOrNull()?.getLong(FIELD_REPOSTED_AT)
                        if (oldestRepostedAt != null) {
                            initialRepostCursorByUid[uid] = oldestRepostedAt
                        } else {
                            initialRepostCursorByUid.remove(uid)
                        }
                        for (shortId in orderedShortIds) {
                            repostedShortsCache["$uid$CACHE_KEY_SEPARATOR$shortId"] = true
                        }
                        if (orderedShortIds.isEmpty()) {
                            trySend(UserShortsState.Success(emptyList()))
                            return@addSnapshotListener
                        }
                        launch {
                            try {
                                val hydratedShorts = fetchShortsByIdsWithCache(orderedShortIds)
                                trySend(UserShortsState.Success(hydratedShorts))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.e(LOG_TAG, LOG_OBSERVE_REPOSTS_ERROR, e)
                                trySend(UserShortsState.Error(e.message ?: DEFAULT_REPOSTS_ERROR))
                            }
                        }
                    }
                awaitClose { registration.remove() }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
                replay = 1
            )
        }
    }

    suspend fun loadMoreUserRepostedShorts(
        uid: String,
        lastRepostedAt: Long?,
        pageSize: Long = PROFILE_SHORTS_PAGE_SIZE
    ): RepostedShortsPage {
        val cursor = lastRepostedAt ?: initialRepostCursorByUid[uid]
        if (uid.isBlank() || cursor == null || cursor <= 0L) {
            return RepostedShortsPage(emptyList(), null, hasMore = false)
        }
        return try {
            val snap = firestore.collection(USERS_COLLECTION)
                .document(uid)
                .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                .orderBy(FIELD_REPOSTED_AT, Query.Direction.DESCENDING)
                .startAfter(cursor)
                .limit(pageSize)
                .get()
                .await()
            val orderedShortIds = snap.documents.map { it.id }
            val nextCursor = snap.documents.lastOrNull()?.getLong(FIELD_REPOSTED_AT)
            for (shortId in orderedShortIds) {
                repostedShortsCache["$uid$CACHE_KEY_SEPARATOR$shortId"] = true
            }
            val hydratedShorts = fetchShortsByIdsWithCache(orderedShortIds)
            RepostedShortsPage(
                shorts = hydratedShorts,
                lastRepostedAt = nextCursor,
                hasMore = snap.size() >= pageSize.toInt()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_OBSERVE_REPOSTS_ERROR, e)
            RepostedShortsPage(emptyList(), null, hasMore = false)
        }
    }

    private suspend fun fetchShortsByIdsWithCache(orderedIds: List<String>): List<ShortVideo> {
        if (orderedIds.isEmpty()) return emptyList()
        val resolvedMap = mutableMapOf<String, ShortVideo>()
        val missingIds = mutableListOf<String>()
        for (id in orderedIds.distinct()) {
            val cached = getCachedShortIfFresh(id)
            if (cached != null) {
                resolvedMap[id] = cached
            } else {
                missingIds.add(id)
            }
        }
        if (missingIds.isNotEmpty()) {
            val now = System.currentTimeMillis()
            for (chunk in missingIds.chunked(WHERE_IN_CHUNK_LIMIT)) {
                val querySnap = firestore.collection(SHORTS_COLLECTION)
                    .whereIn(FieldPath.documentId(), chunk)
                    .get()
                    .await()
                for (doc in querySnap.documents) {
                    doc.toObject(ShortVideo::class.java)?.let { short ->
                        resolvedMap[short.shortId] = short
                        shortMetadataCache[short.shortId] = CachedShortEntry(
                            shortVideo = short,
                            cachedAtMillis = now
                        )
                    }
                }
            }
        }
        return orderedIds.mapNotNull { resolvedMap[it] }
    }

    fun createTempCaptureUri(): Uri {
        val videoDir = File(context.cacheDir, TEMP_VIDEO_SUBDIR).apply { mkdirs() }
        val tempFile =
            File(videoDir, "$CAPTURE_FILE_PREFIX${System.currentTimeMillis()}$MP4_EXTENSION")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}$FILE_PROVIDER_SUFFIX",
            tempFile
        )
    }

    fun formatDurationSeconds(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(1L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, DURATION_FORMAT, minutes, seconds)
    }

    suspend fun extractVideoDurationMs(videoUri: Uri): Long = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, videoUri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?: 0L
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_METADATA_ERROR, e)
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun uploadShort(
        videoUri: Uri,
        caption: String,
        authorProfile: UserProfile,
        //Add implementation for adding clubPlaceId after implementing home page
        clubPlaceId: String? = null
    ): Flow<UploadShortResponse> = flow {
        val durationMs = extractVideoDurationMs(videoUri)
        if (durationMs <= 0L) {
            emit(UploadShortResponse.InvalidVideo)
            return@flow
        }
        if (durationMs > MAX_SHORT_DURATION_MS) {
            emit(UploadShortResponse.DurationExceeded)
            return@flow
        }
        emit(UploadShortResponse.Compressing)
        val tempDir = File(context.cacheDir, TEMP_VIDEO_SUBDIR).apply { mkdirs() }
        val shortId = UUID.randomUUID().toString()
        val compressedFile = File(tempDir, "$shortId$MP4_EXTENSION")
        try {
            compressVideoTo720p(inputUri = videoUri, outputFile = compressedFile)
            if (!compressedFile.exists() || compressedFile.length() <= 0L) {
                emit(UploadShortResponse.Error(DEFAULT_COMPRESSION_ERROR))
                return@flow
            }
            if (compressedFile.length() > MAX_SHORT_SIZE_BYTES) {
                emit(UploadShortResponse.FileSizeExceeded)
                return@flow
            }
            emit(UploadShortResponse.Uploading)
            val storageRef = storage.reference
                .child("$SHORTS_STORAGE_PATH/${authorProfile.uid}/$shortId$MP4_EXTENSION")
            val metadata = storageMetadata {
                contentType = VIDEO_CONTENT_TYPE
            }
            storageRef.putFile(Uri.fromFile(compressedFile), metadata).await()
            val downloadUrl = try {
                storageRef.downloadUrl.await().toString()
            } catch (e: Exception) {
                runCatching { storageRef.delete().await() }
                throw e
            }
            val sanitizedCaption = caption.trim().take(MAX_CAPTION_LENGTH)
            val shortVideo = ShortVideo(
                shortId = shortId,
                authorUid = authorProfile.uid,
                authorUsername = authorProfile.username,
                authorDisplayName = authorProfile.displayName,
                authorPhotoUrl = authorProfile.photoUrl,
                caption = sanitizedCaption,
                videoUrl = downloadUrl,
                durationMs = durationMs,
                createdAt = System.currentTimeMillis(),
                likeCount = 0L,
                commentCount = 0L,
                repostCount = 0L,
                clubPlaceId = clubPlaceId,
                tags = shortVideoRecommender.extractHashtags(sanitizedCaption)
            )
            try {
                firestore.collection(SHORTS_COLLECTION)
                    .document(shortId)
                    .set(shortVideo)
                    .await()
            } catch (e: Exception) {
                runCatching { storageRef.delete().await() }
                throw e
            }
            cacheShorts(listOf(shortVideo))
            invalidateFeedCache()
            emit(UploadShortResponse.Success(shortVideo))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_UPLOAD_ERROR, e)
            emit(UploadShortResponse.Error(e.message ?: DEFAULT_UPLOAD_ERROR))
        } finally {
            runCatching {
                if (compressedFile.exists()) {
                    compressedFile.delete()
                }
            }
        }
    }

    suspend fun deleteShort(uid: String, shortId: String) {
        try {
            val shortRef = firestore.collection(SHORTS_COLLECTION).document(shortId)
            val shortSnap = shortRef.get().await()
            val deletedViewCount = (shortSnap.getLong(FIELD_VIEW_COUNT) ?: 0L).coerceAtLeast(0L)
            deleteShortSubcollections(shortRef)
            val userRef = firestore.collection(USERS_COLLECTION).document(uid)
            val userRepostRef = userRef
                .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                .document(shortId)
            val batch = firestore.batch()
            batch.delete(shortRef)
            batch.delete(userRepostRef)
            if (shortSnap.exists() && deletedViewCount > 0L) {
                batch.update(userRef, FIELD_TOTAL_VIEWS, FieldValue.increment(-deletedViewCount))
            }
            batch.commit().await()
            deleteShortStorageFile(uid = uid, shortId = shortId)
            feedCache.clear()
            shortMetadataCache.remove(shortId)
            commentsFlowCache.keys.removeAll { it.startsWith("$shortId$CACHE_KEY_SEPARATOR") }
            likedShortsCache.keys.removeAll { it.endsWith("$CACHE_KEY_SEPARATOR$shortId") }
            repostedShortsCache.keys.removeAll { it.endsWith("$CACHE_KEY_SEPARATOR$shortId") }
            recordedWatchSignals.removeAll { it.endsWith("$CACHE_KEY_SEPARATOR$shortId") }
            viewedShortIdsSession.removeAll { it.endsWith("$CACHE_KEY_SEPARATOR$shortId") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_DELETE_SHORT_ERROR, e)
            throw e
        }
    }

    suspend fun deleteAllUserShorts(uid: String) {
        try {
            val snapshot = firestore.collection(SHORTS_COLLECTION)
                .whereEqualTo(FIELD_AUTHOR_UID, uid)
                .get()
                .await()
            if (!snapshot.isEmpty) {
                coroutineScope {
                    snapshot.documents.map { doc ->
                        async { deleteShortSubcollections(doc.reference) }
                    }.awaitAll()
                }
                snapshot.documents.chunked(BATCH_UPDATE_LIMIT).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { doc ->
                        batch.delete(doc.reference)
                        shortMetadataCache.remove(doc.id)
                        commentsFlowCache.keys.removeAll {
                            it.startsWith("${doc.id}$CACHE_KEY_SEPARATOR")
                        }
                    }
                    batch.commit().await()
                }
                coroutineScope {
                    snapshot.documents.map { doc ->
                        async { deleteShortStorageFile(uid = uid, shortId = doc.id) }
                    }.awaitAll()
                }
            }
            val userRepostsSnap = firestore.collection(USERS_COLLECTION)
                .document(uid)
                .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                .get()
                .await()
            if (!userRepostsSnap.isEmpty) {
                userRepostsSnap.documents.chunked(BATCH_UPDATE_LIMIT).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }
            userShortsFlowCache.remove(uid)
            userRepostsFlowCache.remove(uid)
            initialRepostCursorByUid.remove(uid)
            feedCache.clear()
            tasteProfileFlowCache.remove(uid)
            tasteProfileCache.remove(uid)
            likedShortsCache.clear()
            likedShortsHydratedUids.remove(uid)
            repostedShortsCache.clear()
            repostedShortsHydratedUids.remove(uid)
            recordedWatchSignals.clear()
            viewedShortIdsSession.clear()
            firestore.collection(USERS_COLLECTION)
                .document(uid)
                .update(FIELD_TOTAL_VIEWS, 0L)
                .await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_DELETE_ALL_SHORTS_ERROR, e)
            throw e
        }
    }

    fun observeUserTasteProfile(uid: String): Flow<UserTasteProfile> {
        return tasteProfileFlowCache.getOrPut(uid) {
            callbackFlow {
                val registration = firestore.collection(USERS_COLLECTION)
                    .document(uid)
                    .collection(TASTE_PROFILE_SUBCOLLECTION)
                    .document(TASTE_SUMMARY_DOC)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_TASTE_PROFILE_ERROR, error)
                            trySend(UserTasteProfile())
                            return@addSnapshotListener
                        }
                        val profile =
                            snapshot?.toObject(UserTasteProfile::class.java) ?: UserTasteProfile()
                        tasteProfileCache[uid] = profile
                        trySend(profile)
                    }
                awaitClose { registration.remove() }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
                replay = 1
            )
        }
    }

    suspend fun getRecommendedShorts(
        uid: String,
        forceRefresh: Boolean = false
    ): List<ShortVideo> {
        val now = System.currentTimeMillis()
        val cached = feedCache[uid]
        if (!forceRefresh && cached != null && (now - cached.fetchedAtMillis) < FEED_CACHE_TTL_MS) {
            return cached.shorts
        }
        return try {
            val candidatesSnapshot = firestore.collection(SHORTS_COLLECTION)
                .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                .limit(FEED_CANDIDATE_LIMIT)
                .get()
                .await()
            val candidates = candidatesSnapshot.documents
                .mapNotNull { it.toObject(ShortVideo::class.java) }
            cacheShorts(candidates)
            val tasteProfile = if (uid.isNotBlank()) {
                tasteProfileCache[uid]
                    ?: tasteProfileFlowCache[uid]?.replayCache?.firstOrNull()
                    ?: firestore.collection(USERS_COLLECTION)
                        .document(uid)
                        .collection(TASTE_PROFILE_SUBCOLLECTION)
                        .document(TASTE_SUMMARY_DOC)
                        .get()
                        .await()
                        .toObject(UserTasteProfile::class.java)
                        ?.also { tasteProfileCache[uid] = it }
                    ?: UserTasteProfile()
            } else {
                UserTasteProfile()
            }
            val ranked = shortVideoRecommender.rankCandidates(
                candidates = candidates,
                tasteProfile = tasteProfile,
                currentUserUid = uid,
                nowMillis = now
            )
            feedCache[uid] = CachedFeedEntry(shorts = ranked, fetchedAtMillis = now)
            ranked
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_FEED_ERROR, e)
            cached?.shorts ?: throw e
        }
    }

    suspend fun isShortLiked(uid: String, shortId: String): Boolean {
        if (uid.isBlank() || shortId.isBlank()) return false
        val cacheKey = "$uid$CACHE_KEY_SEPARATOR$shortId"
        likedShortsCache[cacheKey]?.let { return it }
        return try {
            val doc = firestore.collection(SHORTS_COLLECTION)
                .document(shortId)
                .collection(LIKES_SUBCOLLECTION)
                .document(uid)
                .get()
                .await()
            val liked = doc.exists()
            likedShortsCache[cacheKey] = liked
            liked
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_LIKE_CHECK_ERROR, e)
            false
        }
    }

    suspend fun toggleShortLike(
        uid: String,
        short: ShortVideo,
        currentlyLiked: Boolean
    ): Boolean {
        val newLiked = !currentlyLiked
        val shortId = short.shortId
        val cacheKey = "$uid$CACHE_KEY_SEPARATOR$shortId"
        likedShortsCache[cacheKey] = newLiked
        val shortRef = firestore.collection(SHORTS_COLLECTION).document(shortId)
        val likeRef = shortRef.collection(LIKES_SUBCOLLECTION).document(uid)
        return try {
            val batch = firestore.batch()
            if (newLiked) {
                batch.set(
                    likeRef,
                    mapOf(FIELD_UID to uid, FIELD_CREATED_AT to System.currentTimeMillis())
                )
                batch.update(shortRef, FIELD_LIKE_COUNT, FieldValue.increment(1L))
            } else {
                batch.delete(likeRef)
                batch.update(shortRef, FIELD_LIKE_COUNT, FieldValue.increment(-1L))
            }
            batch.commit().await()
            updateCachedShortCounts(
                shortId = shortId,
                likeDelta = if (newLiked) 1L else -1L
            )
            if (newLiked) {
                recordShortSignal(
                    uid = uid,
                    short = short,
                    deltaScore = SIGNAL_LIKE_DELTA,
                    markWatched = true
                )
            }
            newLiked
        } catch (e: CancellationException) {
            likedShortsCache[cacheKey] = currentlyLiked
            throw e
        } catch (e: Exception) {
            likedShortsCache[cacheKey] = currentlyLiked
            Log.e(LOG_TAG, LOG_TOGGLE_LIKE_ERROR, e)
            throw e
        }
    }

    suspend fun getRepostedShortIds(uid: String, shortIds: List<String>): Set<String> {
        if (uid.isBlank() || shortIds.isEmpty()) return emptySet()
        if (uid in repostedShortsHydratedUids) {
            return shortIds.filterTo(mutableSetOf()) { shortId ->
                repostedShortsCache["$uid$CACHE_KEY_SEPARATOR$shortId"] == true
            }
        }
        val result = mutableSetOf<String>()
        val uncachedIds = mutableListOf<String>()
        for (shortId in shortIds.distinct()) {
            val cached = repostedShortsCache["$uid$CACHE_KEY_SEPARATOR$shortId"]
            if (cached != null) {
                if (cached) result.add(shortId)
            } else {
                uncachedIds.add(shortId)
            }
        }
        if (uncachedIds.isNotEmpty()) {
            try {
                for (chunk in uncachedIds.chunked(WHERE_IN_CHUNK_LIMIT)) {
                    val snap = firestore.collection(USERS_COLLECTION)
                        .document(uid)
                        .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                        .whereIn(FieldPath.documentId(), chunk)
                        .get()
                        .await()
                    val foundIds = snap.documents.map { it.id }.toSet()
                    for (id in chunk) {
                        val isReposted = id in foundIds
                        repostedShortsCache["$uid$CACHE_KEY_SEPARATOR$id"] = isReposted
                        if (isReposted) result.add(id)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, LOG_REPOST_CHECK_ERROR, e)
            }
        }
        return result
    }

    suspend fun toggleShortRepost(
        uid: String,
        short: ShortVideo,
        currentlyReposted: Boolean
    ): Boolean {
        if (uid.isBlank() || short.shortId.isBlank()) return currentlyReposted
        val newReposted = !currentlyReposted
        val shortId = short.shortId
        val cacheKey = "$uid$CACHE_KEY_SEPARATOR$shortId"
        repostedShortsCache[cacheKey] = newReposted
        val shortRef = firestore.collection(SHORTS_COLLECTION).document(shortId)
        val shortRepostRef = shortRef.collection(REPOSTS_SUBCOLLECTION).document(uid)
        val userRepostRef = firestore.collection(USERS_COLLECTION)
            .document(uid)
            .collection(REPOSTED_SHORTS_SUBCOLLECTION)
            .document(shortId)
        val now = System.currentTimeMillis()
        var actualDelta = 0L
        return try {
            firestore.runTransaction { transaction ->
                val shortSnap = transaction.get(shortRef)
                if (!shortSnap.exists()) return@runTransaction
                val existingRepostSnap = transaction.get(userRepostRef)
                val currentCount = (shortSnap.getLong(FIELD_REPOST_COUNT) ?: 0L).coerceAtLeast(0L)
                if (newReposted) {
                    if (!existingRepostSnap.exists()) {
                        actualDelta = 1L
                        transaction.set(
                            userRepostRef,
                            mapOf(
                                FIELD_SHORT_ID to shortId,
                                FIELD_ORIGINAL_AUTHOR_UID to short.authorUid,
                                FIELD_REPOSTED_AT to now
                            )
                        )
                        transaction.set(
                            shortRepostRef,
                            mapOf(
                                FIELD_UID to uid,
                                FIELD_REPOSTED_AT to now
                            )
                        )
                        transaction.update(shortRef, FIELD_REPOST_COUNT, currentCount + 1L)
                    }
                } else {
                    if (existingRepostSnap.exists()) {
                        actualDelta = -1L
                        transaction.delete(userRepostRef)
                        transaction.delete(shortRepostRef)
                        transaction.update(
                            shortRef,
                            FIELD_REPOST_COUNT,
                            (currentCount - 1L).coerceAtLeast(0L)
                        )
                    }
                }
            }.await()
            if (actualDelta != 0L) {
                updateCachedShortCounts(shortId = shortId, repostDelta = actualDelta)
            }
            if (newReposted) {
                recordShortSignal(
                    uid = uid,
                    short = short,
                    deltaScore = SIGNAL_REPOST_DELTA,
                    markWatched = true
                )
            }
            newReposted
        } catch (e: CancellationException) {
            repostedShortsCache[cacheKey] = currentlyReposted
            throw e
        } catch (e: Exception) {
            repostedShortsCache[cacheKey] = currentlyReposted
            Log.e(LOG_TAG, LOG_TOGGLE_REPOST_ERROR, e)
            throw e
        }
    }

    suspend fun recordWatchProgress(
        uid: String,
        short: ShortVideo,
        watchedMs: Long
    ) {
        if (uid.isBlank() || short.durationMs <= 0L || watchedMs < MIN_VALID_WATCH_MS) return
        val watchRatio = watchedMs.toDouble() / short.durationMs.toDouble()
        val deltaScore = when {
            watchRatio >= HIGH_WATCH_RATIO -> SIGNAL_COMPLETION_DELTA
            watchRatio <= LOW_WATCH_RATIO -> SIGNAL_SKIP_DELTA
            else -> return
        }
        val sessionKey = "$uid$CACHE_KEY_SEPARATOR${short.shortId}"
        if (!recordedWatchSignals.add(sessionKey)) return
        recordShortSignal(
            uid = uid,
            short = short,
            deltaScore = deltaScore,
            markWatched = watchRatio >= HIGH_WATCH_RATIO
        )
    }

    suspend fun recordShortView(
        uid: String,
        short: ShortVideo,
        watchedMs: Long
    ): Boolean {
        if (uid.isBlank() ||
            short.shortId.isBlank() ||
            short.authorUid == uid ||
            watchedMs < SHORT_VIEW_THRESHOLD_MS
        ) return false
        val sessionKey = "$uid$CACHE_KEY_SEPARATOR${short.shortId}"
        if (!viewedShortIdsSession.add(sessionKey)) return false
        updateCachedShortCounts(shortId = short.shortId, viewDelta = 1L)
        pendingViewAuthorsByShortId[short.shortId] = short.authorUid
        pendingViewShortIds.add(short.shortId)
        if (pendingViewShortIds.size >= VIEW_BATCH_FLUSH_THRESHOLD) {
            flushPendingViews()
        } else if (viewFlushJob?.isActive != true) {
            viewFlushJob = externalScope.launch {
                delay(VIEW_BATCH_FLUSH_DELAY_MS.milliseconds)
                flushPendingViews()
            }
        }
        return true
    }

    @OptIn(UnstableApi::class)
    suspend fun precacheShort(videoUrl: String) {
        if (videoUrl.isBlank() || !prefetchedUrls.add(videoUrl)) return
        withContext(Dispatchers.IO) {
            val dataSource = cacheDataSourceFactory.createDataSource()
            val dataSpec = DataSpec.Builder()
                .setUri(videoUrl)
                .setPosition(0L)
                .setLength(PRECACHE_BYTES)
                .build()
            val writer = CacheWriter(dataSource, dataSpec, null, null)
            val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) {
                    writer.cancel()
                }
            }
            try {
                writer.cache()
            } catch (e: CancellationException) {
                prefetchedUrls.remove(videoUrl)
                throw e
            } catch (_: Exception) {
                prefetchedUrls.remove(videoUrl)
            } finally {
                completionHandle?.dispose()
            }
        }
    }

    suspend fun getLikedShortIds(uid: String, shortIds: List<String>): Set<String> {
        if (uid.isBlank() || shortIds.isEmpty()) return emptySet()
        if (likedShortsHydratedUids.add(uid)) {
            try {
                val snap = firestore.collectionGroup(LIKES_SUBCOLLECTION)
                    .whereEqualTo(FIELD_UID, uid)
                    .get()
                    .await()
                for (doc in snap.documents) {
                    val parentShortRef = doc.reference.parent.parent
                    if (parentShortRef?.parent?.id == SHORTS_COLLECTION) {
                        val likedShortId = parentShortRef.id
                        if (likedShortId.isNotBlank()) {
                            likedShortsCache["$uid$CACHE_KEY_SEPARATOR$likedShortId"] = true
                        }
                    }
                }
            } catch (e: CancellationException) {
                likedShortsHydratedUids.remove(uid)
                throw e
            } catch (e: Exception) {
                likedShortsHydratedUids.remove(uid)
                Log.e(LOG_TAG, LOG_LIKE_CHECK_ERROR, e)
            }
        }
        return shortIds.filterTo(mutableSetOf()) { shortId ->
            likedShortsCache["$uid$CACHE_KEY_SEPARATOR$shortId"] == true
        }
    }

    suspend fun syncAuthorProfileOnShorts(
        authorUid: String,
        username: String,
        displayName: String,
        photoUrl: String?
    ) {
        if (authorUid.isBlank()) return
        val updatedAuthorFields = mapOf(
            FIELD_AUTHOR_USERNAME to username,
            FIELD_AUTHOR_DISPLAY_NAME to displayName,
            FIELD_AUTHOR_PHOTO_URL to photoUrl
        )
        try {
            val userShortsSnap = firestore.collection(SHORTS_COLLECTION)
                .whereEqualTo(FIELD_AUTHOR_UID, authorUid)
                .get()
                .await()
            if (!userShortsSnap.isEmpty) {
                userShortsSnap.documents.chunked(BATCH_UPDATE_LIMIT).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { doc ->
                        batch.update(doc.reference, updatedAuthorFields)
                    }
                    batch.commit().await()
                }
            }
            val userCommentsSnap = firestore.collectionGroup(COMMENTS_SUBCOLLECTION)
                .whereEqualTo(FIELD_AUTHOR_UID, authorUid)
                .get()
                .await()
            if (!userCommentsSnap.isEmpty) {
                userCommentsSnap.documents.chunked(BATCH_UPDATE_LIMIT).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { doc ->
                        batch.update(doc.reference, updatedAuthorFields)
                    }
                    batch.commit().await()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_SYNC_AUTHOR_ERROR, e)
        } finally {
            shortMetadataCache.clear()
            invalidateFeedCache()
        }
    }

    fun observeShortComments(
        shortId: String,
        sortOption: CommentSortOption = CommentSortOption.MOST_POPULAR
    ): Flow<List<ShortComment>> {
        val cacheKey = "$shortId$CACHE_KEY_SEPARATOR${sortOption.name}"
        return commentsFlowCache.getOrPut(cacheKey) {
            callbackFlow {
                val baseQuery = firestore.collection(SHORTS_COLLECTION)
                    .document(shortId)
                    .collection(COMMENTS_SUBCOLLECTION)
                    .whereEqualTo(FIELD_PARENT_COMMENT_ID, null)
                val orderedQuery = when (sortOption) {
                    CommentSortOption.MOST_POPULAR -> baseQuery
                        .orderBy(FIELD_LIKE_COUNT, Query.Direction.DESCENDING)
                        .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)

                    CommentSortOption.NEWEST -> baseQuery
                        .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                }
                val registration = orderedQuery
                    .limit(COMMENTS_PAGE_SIZE)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_COMMENTS_ERROR, error)
                            trySend(emptyList())
                            return@addSnapshotListener
                        }
                        val comments = snapshot?.documents
                            ?.mapNotNull { it.toObject(ShortComment::class.java) }
                            ?.sortedWith(compareByDescending { it.isPinned })
                            .orEmpty()
                        trySend(comments)
                    }
                awaitClose { registration.remove() }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
                replay = 1
            )
        }
    }

    suspend fun loadMoreComments(
        shortId: String,
        sortOption: CommentSortOption = CommentSortOption.MOST_POPULAR,
        lastComment: ShortComment,
        pageSize: Long = COMMENTS_PAGE_SIZE
    ): List<ShortComment> {
        if (shortId.isBlank()) return emptyList()
        return try {
            val baseQuery = firestore.collection(SHORTS_COLLECTION)
                .document(shortId)
                .collection(COMMENTS_SUBCOLLECTION)
                .whereEqualTo(FIELD_PARENT_COMMENT_ID, null)
            val pagedQuery = when (sortOption) {
                CommentSortOption.MOST_POPULAR -> baseQuery
                    .orderBy(FIELD_LIKE_COUNT, Query.Direction.DESCENDING)
                    .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                    .startAfter(lastComment.likeCount, lastComment.createdAt)

                CommentSortOption.NEWEST -> baseQuery
                    .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                    .startAfter(lastComment.createdAt)
            }
            val snap = pagedQuery
                .limit(pageSize)
                .get()
                .await()
            snap.documents.mapNotNull { it.toObject(ShortComment::class.java) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_COMMENTS_ERROR, e)
            emptyList()
        }
    }

    suspend fun getCommentReplies(
        shortId: String,
        parentCommentId: String
    ): List<ShortComment> {
        if (shortId.isBlank() || parentCommentId.isBlank()) return emptyList()
        return try {
            val snap = firestore.collection(SHORTS_COLLECTION)
                .document(shortId)
                .collection(COMMENTS_SUBCOLLECTION)
                .whereEqualTo(FIELD_PARENT_COMMENT_ID, parentCommentId)
                .orderBy(FIELD_CREATED_AT, Query.Direction.ASCENDING)
                .get()
                .await()
            snap.documents.mapNotNull { it.toObject(ShortComment::class.java) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_COMMENTS_ERROR, e)
            throw e
        }
    }

    suspend fun addComment(
        short: ShortVideo,
        authorProfile: UserProfile,
        text: String,
        parentCommentId: String? = null,
        replyToUid: String? = null,
        replyToUsername: String? = null
    ): ShortComment {
        val trimmedText = text.trim().take(MAX_COMMENT_LENGTH)
        require(trimmedText.isNotEmpty()) { EMPTY_COMMENT_ERROR }
        val commentId = UUID.randomUUID().toString()
        val normalizedParentId = parentCommentId?.takeIf { it.isNotBlank() }
        val comment = ShortComment(
            commentId = commentId,
            shortId = short.shortId,
            authorUid = authorProfile.uid,
            authorUsername = authorProfile.username,
            authorDisplayName = authorProfile.displayName,
            authorPhotoUrl = authorProfile.photoUrl,
            text = trimmedText,
            createdAt = System.currentTimeMillis(),
            likeCount = 0L,
            replyCount = 0L,
            parentCommentId = normalizedParentId,
            replyToUid = replyToUid?.takeIf { it.isNotBlank() },
            replyToUsername = replyToUsername?.takeIf { it.isNotBlank() }
        )
        val shortRef = firestore.collection(SHORTS_COLLECTION).document(short.shortId)
        val commentRef = shortRef.collection(COMMENTS_SUBCOLLECTION).document(commentId)
        try {
            val batch = firestore.batch()
            batch.set(commentRef, comment)
            batch.update(shortRef, FIELD_COMMENT_COUNT, FieldValue.increment(1L))
            if (normalizedParentId != null) {
                val parentRef =
                    shortRef.collection(COMMENTS_SUBCOLLECTION).document(normalizedParentId)
                batch.update(parentRef, FIELD_REPLY_COUNT, FieldValue.increment(1L))
            }
            batch.commit().await()
            updateCachedShortCounts(
                shortId = short.shortId,
                commentDelta = 1L
            )
            recordShortSignal(
                uid = authorProfile.uid,
                short = short,
                deltaScore = SIGNAL_COMMENT_DELTA,
                markWatched = true
            )
            return comment
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_ADD_COMMENT_ERROR, e)
            throw e
        }
    }

    suspend fun getLikedCommentIds(
        uid: String,
        shortId: String,
        commentIds: List<String>
    ): Set<String> {
        if (uid.isBlank() || shortId.isBlank() || commentIds.isEmpty()) return emptySet()
        val result = mutableSetOf<String>()
        val uncached = mutableListOf<String>()
        for (commentId in commentIds.distinct()) {
            val key = "$uid$CACHE_KEY_SEPARATOR$shortId$CACHE_KEY_SEPARATOR$commentId"
            val cached = likedCommentsCache[key]
            if (cached != null) {
                if (cached) result.add(commentId)
            } else {
                uncached.add(commentId)
            }
        }
        if (uncached.isEmpty()) return result
        return try {
            coroutineScope {
                uncached.map { commentId ->
                    async {
                        val doc = firestore.collection(SHORTS_COLLECTION)
                            .document(shortId)
                            .collection(COMMENTS_SUBCOLLECTION)
                            .document(commentId)
                            .collection(LIKES_SUBCOLLECTION)
                            .document(uid)
                            .get()
                            .await()
                        val isLiked = doc.exists()
                        likedCommentsCache[
                            "$uid$CACHE_KEY_SEPARATOR$shortId$CACHE_KEY_SEPARATOR$commentId"
                        ] = isLiked
                        if (isLiked) commentId else null
                    }
                }.awaitAll().filterNotNullTo(result)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_COMMENT_LIKE_ERROR, e)
            result
        }
    }

    suspend fun toggleCommentLike(
        uid: String,
        shortId: String,
        commentId: String,
        currentlyLiked: Boolean
    ): Boolean {
        if (uid.isBlank() || shortId.isBlank() || commentId.isBlank()) return currentlyLiked
        val newLiked = !currentlyLiked
        val cacheKey = "$uid$CACHE_KEY_SEPARATOR$shortId$CACHE_KEY_SEPARATOR$commentId"
        likedCommentsCache[cacheKey] = newLiked
        val commentRef = firestore.collection(SHORTS_COLLECTION)
            .document(shortId)
            .collection(COMMENTS_SUBCOLLECTION)
            .document(commentId)
        val likeRef = commentRef.collection(LIKES_SUBCOLLECTION).document(uid)
        return try {
            val batch = firestore.batch()
            if (newLiked) {
                batch.set(
                    likeRef,
                    mapOf(FIELD_UID to uid, FIELD_CREATED_AT to System.currentTimeMillis())
                )
                batch.update(commentRef, FIELD_LIKE_COUNT, FieldValue.increment(1L))
            } else {
                batch.delete(likeRef)
                batch.update(commentRef, FIELD_LIKE_COUNT, FieldValue.increment(-1L))
            }
            batch.commit().await()
            newLiked
        } catch (e: CancellationException) {
            likedCommentsCache[cacheKey] = currentlyLiked
            throw e
        } catch (e: Exception) {
            likedCommentsCache[cacheKey] = currentlyLiked
            Log.e(LOG_TAG, LOG_COMMENT_LIKE_ERROR, e)
            throw e
        }
    }

    suspend fun deleteComment(
        uid: String,
        shortId: String,
        comment: ShortComment
    ): Int {
        if (uid.isBlank() || shortId.isBlank() || comment.authorUid != uid) return 0
        val shortRef = firestore.collection(SHORTS_COLLECTION).document(shortId)
        val commentsCol = shortRef.collection(COMMENTS_SUBCOLLECTION)
        val commentRef = commentsCol.document(comment.commentId)
        return try {
            var totalDeleted = 1
            if (comment.parentCommentId.isNullOrBlank()) {
                val repliesSnap = commentsCol
                    .whereEqualTo(FIELD_PARENT_COMMENT_ID, comment.commentId)
                    .get()
                    .await()
                totalDeleted += repliesSnap.size()
                for (replyDoc in repliesSnap.documents) {
                    deleteCommentLikesSubcollection(replyDoc.reference)
                }
                deleteCommentLikesSubcollection(commentRef)
                val allDocsToDelete =
                    listOf(commentRef) + repliesSnap.documents.map { it.reference }
                allDocsToDelete.chunked(BATCH_UPDATE_LIMIT).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { batch.delete(it) }
                    batch.commit().await()
                }
                shortRef.update(
                    FIELD_COMMENT_COUNT,
                    FieldValue.increment(-totalDeleted.toLong())
                ).await()
            } else {
                deleteCommentLikesSubcollection(commentRef)
                val parentRef = commentsCol.document(comment.parentCommentId)
                val batch = firestore.batch()
                batch.delete(commentRef)
                batch.update(parentRef, FIELD_REPLY_COUNT, FieldValue.increment(-1L))
                batch.update(shortRef, FIELD_COMMENT_COUNT, FieldValue.increment(-1L))
                batch.commit().await()
            }
            likedCommentsCache.remove(
                "$uid$CACHE_KEY_SEPARATOR$shortId$CACHE_KEY_SEPARATOR${comment.commentId}"
            )
            updateCachedShortCounts(
                shortId = shortId,
                commentDelta = -totalDeleted.toLong()
            )
            totalDeleted
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_DELETE_COMMENT_ERROR, e)
            throw e
        }
    }

    suspend fun togglePinComment(
        uid: String,
        short: ShortVideo,
        comment: ShortComment,
        shouldPin: Boolean
    ): Boolean {
        if (uid.isBlank() ||
            short.shortId.isBlank() ||
            short.authorUid != uid ||
            !comment.parentCommentId.isNullOrBlank()
        ) {
            return comment.isPinned
        }
        val shortRef = firestore.collection(SHORTS_COLLECTION).document(short.shortId)
        val commentsCol = shortRef.collection(COMMENTS_SUBCOLLECTION)
        val targetCommentRef = commentsCol.document(comment.commentId)
        return try {
            val previouslyPinnedSnap = commentsCol
                .whereEqualTo(FIELD_IS_PINNED, true)
                .get()
                .await()
            val batch = firestore.batch()
            for (doc in previouslyPinnedSnap.documents) {
                if (doc.id != comment.commentId) {
                    batch.update(doc.reference, FIELD_IS_PINNED, false)
                }
            }
            batch.update(targetCommentRef, FIELD_IS_PINNED, shouldPin)
            batch.commit().await()
            shouldPin
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_PIN_COMMENT_ERROR, e)
            throw e
        }
    }

    private suspend fun flushPendingViews() {
        val batchIds = pendingViewShortIds.toList()
        if (batchIds.isEmpty()) return
        pendingViewShortIds.removeAll(batchIds.toSet())
        val authorByShortId = batchIds.associateWith { id ->
            pendingViewAuthorsByShortId.remove(id).orEmpty()
        }
        try {
            batchIds.chunked(BATCH_UPDATE_LIMIT).forEach { chunk ->
                val shortBatch = firestore.batch()
                chunk.forEach { shortId ->
                    val ref = firestore.collection(SHORTS_COLLECTION).document(shortId)
                    shortBatch.update(ref, FIELD_VIEW_COUNT, FieldValue.increment(1L))
                }
                shortBatch.commit().await()
            }

            val viewIncrementsByAuthor = authorByShortId.values
                .filter { it.isNotBlank() }
                .groupingBy { it }
                .eachCount()

            viewIncrementsByAuthor.entries.chunked(BATCH_UPDATE_LIMIT).forEach { chunk ->
                val userBatch = firestore.batch()
                chunk.forEach { (authorUid, count) ->
                    val userRef = firestore.collection(USERS_COLLECTION).document(authorUid)
                    userBatch.update(userRef, FIELD_TOTAL_VIEWS, FieldValue.increment(count.toLong()))
                }
                userBatch.commit().await()
            }
        } catch (e: CancellationException) {
            pendingViewShortIds.addAll(batchIds)
            authorByShortId.forEach { (id, author) ->
                if (author.isNotBlank()) pendingViewAuthorsByShortId[id] = author
            }
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_VIEW_COUNT_ERROR, e)
        }
    }


    private suspend fun deleteShortStorageFile(uid: String, shortId: String) {
        try {
            storage.reference
                .child("$SHORTS_STORAGE_PATH/$uid/$shortId$MP4_EXTENSION")
                .delete()
                .await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: StorageException) {
            if (e.errorCode != StorageException.ERROR_OBJECT_NOT_FOUND) {
                throw e
            }
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun compressVideoTo720p(
        inputUri: Uri,
        outputFile: File
    ) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            val mediaItem = MediaItem.fromUri(inputUri)
            val videoEffects = listOf(
                Presentation.createForHeight(TARGET_SHORT_SIDE_PX)
            )
            val editedMediaItem = EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(emptyList(), videoEffects))
                .build()
            val encoderFactory = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(
                    VideoEncoderSettings.Builder()
                        .setBitrate(TARGET_VIDEO_BITRATE_BPS)
                        .build()
                )
                .build()
            val transformer = Transformer.Builder(context)
                .setLooper(Looper.getMainLooper())
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoderFactory)
                .addListener(
                    object : Transformer.Listener {
                        override fun onCompleted(
                            composition: Composition,
                            exportResult: ExportResult
                        ) {
                            if (continuation.isActive) {
                                continuation.resume(Unit)
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            if (continuation.isActive) {
                                continuation.resumeWithException(exportException)
                            }
                        }
                    }
                )
                .build()
            continuation.invokeOnCancellation {
                Handler(Looper.getMainLooper()).post {
                    transformer.cancel()
                }
            }
            transformer.start(editedMediaItem, outputFile.absolutePath)
        }
    }

    private suspend fun deleteCommentLikesSubcollection(
        commentRef: DocumentReference
    ) = coroutineScope {
        val likesSnap = commentRef.collection(LIKES_SUBCOLLECTION).get().await()
        if (!likesSnap.isEmpty) {
            likesSnap.documents.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                async {
                    val batch = firestore.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
            }.awaitAll()
        }
    }

    private suspend fun deleteShortSubcollections(
        shortRef: DocumentReference
    ) = coroutineScope {
        val likesJob = async {
            val likesSnap = shortRef.collection(LIKES_SUBCOLLECTION).get().await()
            if (!likesSnap.isEmpty) {
                likesSnap.documents.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                    async {
                        val batch = firestore.batch()
                        chunk.forEach { batch.delete(it.reference) }
                        batch.commit().await()
                    }
                }.awaitAll()
            }
        }
        val repostsJob = async {
            val repostsSnap = shortRef.collection(REPOSTS_SUBCOLLECTION).get().await()
            if (!repostsSnap.isEmpty) {
                repostsSnap.documents.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                    async {
                        val batch = firestore.batch()
                        chunk.forEach { batch.delete(it.reference) }
                        batch.commit().await()
                    }
                }.awaitAll()
            }
        }
        val commentsJob = async {
            val commentsSnap = shortRef.collection(COMMENTS_SUBCOLLECTION).get().await()
            if (!commentsSnap.isEmpty) {
                commentsSnap.documents.map { commentDoc ->
                    async { deleteCommentLikesSubcollection(commentDoc.reference) }
                }.awaitAll()
                commentsSnap.documents.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                    async {
                        val batch = firestore.batch()
                        chunk.forEach { batch.delete(it.reference) }
                        batch.commit().await()
                    }
                }.awaitAll()
            }
        }
        awaitAll(likesJob, repostsJob, commentsJob)
    }

    private suspend fun recordShortSignal(
        uid: String,
        short: ShortVideo,
        deltaScore: Double,
        markWatched: Boolean
    ) {
        if (uid.isBlank()) return
        val hasRelevantTags = short.tags.isNotEmpty()
        val isOtherAuthor = short.authorUid.isNotBlank() && short.authorUid != uid
        if (!markWatched && !hasRelevantTags && !isOtherAuthor) return
        try {
            val summaryRef = firestore.collection(USERS_COLLECTION)
                .document(uid)
                .collection(TASTE_PROFILE_SUBCOLLECTION)
                .document(TASTE_SUMMARY_DOC)
            val committedProfile = firestore.runTransaction { transaction ->
                val current = transaction.get(summaryRef)
                    .toObject(UserTasteProfile::class.java)
                    ?: UserTasteProfile()
                val updatedWatched = if (markWatched) {
                    (current.watchedShortIds + short.shortId)
                        .distinct()
                        .takeLast(MAX_WATCHED_HISTORY)
                } else {
                    current.watchedShortIds
                }
                val updatedAuthors = current.authorScores.toMutableMap().apply {
                    if (short.authorUid.isNotBlank() && short.authorUid != uid) {
                        val next = ((this[short.authorUid] ?: 0.0) + deltaScore)
                            .coerceIn(MIN_AFFINITY_SCORE, MAX_AFFINITY_SCORE)
                        this[short.authorUid] = next
                    }
                }
                val updatedTags = current.tagScores.toMutableMap().apply {
                    short.tags.forEach { rawTag ->
                        val tag = rawTag.lowercase()
                        val next = ((this[tag] ?: 0.0) + deltaScore)
                            .coerceIn(MIN_AFFINITY_SCORE, MAX_AFFINITY_SCORE)
                        this[tag] = next
                    }
                }
                val updatedProfile = UserTasteProfile(
                    watchedShortIds = updatedWatched,
                    authorScores = updatedAuthors,
                    tagScores = updatedTags,
                    updatedAt = System.currentTimeMillis()
                )
                transaction.set(summaryRef, updatedProfile)
                updatedProfile
            }.await()
            tasteProfileCache[uid] = committedProfile
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_SIGNAL_ERROR, e)
        }
    }

    private fun updateCachedShortCounts(
        shortId: String,
        likeDelta: Long = 0L,
        commentDelta: Long = 0L,
        repostDelta: Long = 0L,
        viewDelta: Long = 0L
    ) {
        if (likeDelta == 0L && commentDelta == 0L && repostDelta == 0L && viewDelta == 0L) return
        shortMetadataCache[shortId]?.let { entry ->
            shortMetadataCache[shortId] = entry.copy(
                shortVideo = entry.shortVideo.copy(
                    likeCount = (entry.shortVideo.likeCount + likeDelta).coerceAtLeast(0L),
                    commentCount = (entry.shortVideo.commentCount + commentDelta).coerceAtLeast(0L),
                    repostCount = (entry.shortVideo.repostCount + repostDelta).coerceAtLeast(0L),
                    viewCount = (entry.shortVideo.viewCount + viewDelta).coerceAtLeast(0L)
                )
            )
        }
        feedCache.forEach { (uid, entry) ->
            var changed = false
            val updatedShorts = entry.shorts.map { item ->
                if (item.shortId == shortId) {
                    changed = true
                    item.copy(
                        likeCount = (item.likeCount + likeDelta).coerceAtLeast(0L),
                        commentCount = (item.commentCount + commentDelta).coerceAtLeast(0L),
                        repostCount = (item.repostCount + repostDelta).coerceAtLeast(0L),
                        viewCount = (item.viewCount + viewDelta).coerceAtLeast(0L)
                    )
                } else {
                    item
                }
            }
            if (changed) {
                feedCache[uid] = entry.copy(shorts = updatedShorts)
            }
        }
    }

    companion object {
        const val PROFILE_SHORTS_PAGE_SIZE = 9L
        const val TARGET_VIDEO_BITRATE_BPS = 1_200_000
        const val MAX_SHORT_DURATION_MS = 60_000L
        const val MAX_SHORT_SIZE_BYTES = 12L * 1024L * 1024L
        const val MAX_CAPTION_LENGTH = 220
        private const val LOG_TAG = "VideoRepository"
        private const val SHORTS_COLLECTION = "shorts"
        private const val SHORTS_STORAGE_PATH = "shorts"
        private const val TEMP_VIDEO_SUBDIR = "videos/LogeOn"
        private const val VIDEO_CONTENT_TYPE = "video/mp4"
        private const val TARGET_SHORT_SIDE_PX = 720
        private const val FIELD_CREATED_AT = "createdAt"
        private const val LOG_METADATA_ERROR = "Error reading video metadata"
        private const val LOG_UPLOAD_ERROR = "Error uploading short"
        private const val LOG_OBSERVE_SHORTS_ERROR = "Error observing user shorts"
        private const val LOG_OBSERVE_REPOSTS_ERROR = "Error observing user reposts"
        private const val LOG_DELETE_SHORT_ERROR = "Error deleting short"
        private const val LOG_DELETE_ALL_SHORTS_ERROR = "Error deleting all user shorts"
        private const val DEFAULT_COMPRESSION_ERROR = "Failed to compress video."
        private const val DEFAULT_UPLOAD_ERROR = "Failed to publish Short."
        private const val DEFAULT_OBSERVE_ERROR = "Failed to load Shorts."
        private const val DEFAULT_REPOSTS_ERROR = "Failed to load Reposts."
        const val MAX_COMMENT_LENGTH = 300
        private const val USERS_COLLECTION = "users"
        private const val TASTE_PROFILE_SUBCOLLECTION = "taste_profile"
        private const val TASTE_SUMMARY_DOC = "summary"
        private const val LIKES_SUBCOLLECTION = "likes"
        private const val REPOSTS_SUBCOLLECTION = "reposts"
        private const val REPOSTED_SHORTS_SUBCOLLECTION = "repostedShorts"
        private const val COMMENTS_SUBCOLLECTION = "comments"
        private const val FIELD_UID = "uid"
        private const val FIELD_SHORT_ID = "shortId"
        private const val FIELD_ORIGINAL_AUTHOR_UID = "originalAuthorUid"
        private const val FIELD_REPOSTED_AT = "repostedAt"
        private const val FIELD_LIKE_COUNT = "likeCount"
        private const val FIELD_COMMENT_COUNT = "commentCount"
        private const val FIELD_REPOST_COUNT = "repostCount"
        private const val FEED_CACHE_TTL_MS = 3L * 60L * 1000L
        private const val SHORT_CACHE_TTL_MS = 5L * 60L * 1000L
        private const val WHERE_IN_CHUNK_LIMIT = 10
        private const val FEED_CANDIDATE_LIMIT = 60L
        const val COMMENTS_PAGE_SIZE = 20L
        private const val MAX_WATCHED_HISTORY = 150
        private const val HIGH_WATCH_RATIO = 0.80
        private const val LOW_WATCH_RATIO = 0.15
        private const val SIGNAL_LIKE_DELTA = 4.0
        private const val SIGNAL_REPOST_DELTA = 4.5
        private const val SIGNAL_COMMENT_DELTA = 5.0
        private const val SIGNAL_COMPLETION_DELTA = 3.0
        private const val SIGNAL_SKIP_DELTA = -1.0
        private const val MIN_AFFINITY_SCORE = -5.0
        private const val MAX_AFFINITY_SCORE = 25.0
        private const val LOG_TASTE_PROFILE_ERROR = "Error observing taste profile"
        private const val LOG_FEED_ERROR = "Error loading recommended shorts"
        private const val LOG_LIKE_CHECK_ERROR = "Error checking short like status"
        private const val LOG_TOGGLE_LIKE_ERROR = "Error toggling short like"
        private const val LOG_REPOST_CHECK_ERROR = "Error checking short repost status"
        private const val LOG_TOGGLE_REPOST_ERROR = "Error toggling short repost"
        private const val LOG_COMMENTS_ERROR = "Error observing short comments"
        private const val LOG_ADD_COMMENT_ERROR = "Error adding short comment"
        private const val LOG_SIGNAL_ERROR = "Error recording short interaction signal"
        const val PRECACHE_BYTES = 768L * 1024L
        private const val CAPTURE_FILE_PREFIX = "capture_"
        private const val MP4_EXTENSION = ".mp4"
        private const val FILE_PROVIDER_SUFFIX = ".fileprovider"
        private const val DURATION_FORMAT = "%d:%02d"
        private const val CACHE_KEY_SEPARATOR = "_"
        private const val EMPTY_COMMENT_ERROR = "Comment text cannot be blank."
        private const val BATCH_UPDATE_LIMIT = 450
        private const val FIELD_AUTHOR_UID = "authorUid"
        private const val FIELD_AUTHOR_USERNAME = "authorUsername"
        private const val FIELD_AUTHOR_DISPLAY_NAME = "authorDisplayName"
        private const val FIELD_AUTHOR_PHOTO_URL = "authorPhotoUrl"
        private const val LOG_SYNC_AUTHOR_ERROR = "Failed to sync author profile on shorts"
        private const val MIN_VALID_WATCH_MS = 250L
        const val SHORT_VIEW_THRESHOLD_MS = 2_000L
        private const val FIELD_VIEW_COUNT = "viewCount"
        private const val LOG_VIEW_COUNT_ERROR = "Error incrementing short view count"
        private const val VIEW_BATCH_FLUSH_THRESHOLD = 10
        private const val VIEW_BATCH_FLUSH_DELAY_MS = 10_000L
        private const val FIELD_PARENT_COMMENT_ID = "parentCommentId"
        private const val FIELD_REPLY_COUNT = "replyCount"
        private const val LOG_COMMENT_LIKE_ERROR = "Error updating comment like"
        private const val LOG_DELETE_COMMENT_ERROR = "Error deleting short comment"
        private const val FIELD_IS_PINNED = "isPinned"
        private const val LOG_PIN_COMMENT_ERROR = "Error updating pinned comment"
        private const val FIELD_TOTAL_VIEWS = "totalViews"
    }
}

sealed interface UploadShortResponse {
    data object Compressing : UploadShortResponse
    data object Uploading : UploadShortResponse
    data object InvalidVideo : UploadShortResponse
    data object DurationExceeded : UploadShortResponse
    data object FileSizeExceeded : UploadShortResponse
    data class Success(val shortVideo: ShortVideo) : UploadShortResponse
    data class Error(val message: String) : UploadShortResponse
}

sealed interface UserShortsState {
    data object Loading : UserShortsState
    data class Success(val shortVideos: List<ShortVideo>) : UserShortsState
    data class Error(val message: String) : UserShortsState
}

data class RepostedShortsPage(
    val shorts: List<ShortVideo>,
    val lastRepostedAt: Long?,
    val hasMore: Boolean
)