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
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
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
import kotlinx.coroutines.Deferred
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
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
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

    init {
        storage.maxUploadRetryTimeMillis = MAX_UPLOAD_RETRY_MS
        storage.maxOperationRetryTimeMillis = MAX_OPERATION_RETRY_MS
    }

    private val userShortsFlowCache = ConcurrentHashMap<String, SharedFlow<UserShortsState>>()
    private val userRepostsFlowCache = ConcurrentHashMap<String, SharedFlow<UserShortsState>>()
    private val initialRepostCursorByUid = ConcurrentHashMap<String, Long>()
    private val feedCache = ConcurrentHashMap<String, CachedFeedEntry>()
    private val feedOldestCursorByUid = ConcurrentHashMap<String, Long>()
    private val inFlightFeedRequests = ConcurrentHashMap<String, Deferred<List<ShortVideo>>>()

    private val shortMetadataCache = createLruMap<String, CachedShortEntry>(MAX_SHORT_CACHE_ENTRIES)
    private val tasteProfileFlowCache = ConcurrentHashMap<String, SharedFlow<UserTasteProfile>>()
    private val tasteProfileCache = ConcurrentHashMap<String, UserTasteProfile>()

    private val likedShortsCache = createLruMap<String, Boolean>(MAX_INTERACTION_CACHE_ENTRIES)
    private val repostedShortsCache = createLruMap<String, Boolean>(MAX_INTERACTION_CACHE_ENTRIES)
    private val repostedShortsHydratedUids = ConcurrentHashMap.newKeySet<String>()
    private val recordedWatchSignals = createLruSet<String>(MAX_INTERACTION_CACHE_ENTRIES)
    private val commentsFlowCache = ConcurrentHashMap<String, SharedFlow<List<ShortComment>>>()
    private val likedCommentsCache = createLruMap<String, Boolean>(MAX_INTERACTION_CACHE_ENTRIES)
    private val hydratedCommentLikeScopes = createLruSet<String>(MAX_COMMENT_SCOPE_ENTRIES)

    private val toggleMutexByKey = ConcurrentHashMap<String, Mutex>()

    private val prefetchedUrls = createLruSet<String>(MAX_PREFETCH_URL_ENTRIES)
    private val prefetchSemaphore = Semaphore(MAX_CONCURRENT_PREFETCHES)
    private val viewedShortIdsSession = createLruSet<String>(MAX_INTERACTION_CACHE_ENTRIES)
    private val pendingViewShortIds = ConcurrentHashMap.newKeySet<String>()
    private val pendingViewAuthorsByShortId = ConcurrentHashMap<String, String>()
    private val viewFlushMutex = Mutex()

    private val pendingSignalsByUid = ConcurrentHashMap<String, MutableList<PendingSignal>>()
    private val signalFlushMutex = Mutex()

    @Volatile
    private var viewFlushJob: Job? = null

    @Volatile
    private var signalFlushJob: Job? = null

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

    private data class PendingSignal(
        val shortId: String,
        val authorUid: String,
        val tags: List<String>,
        val deltaScore: Double,
        val markWatched: Boolean
    )

    private data class VideoMetadata(
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val bitrate: Int,
        val rotationDegrees: Int
    ) {
        val effectiveWidth: Int
            get() = if (rotationDegrees == 90 || rotationDegrees == 270) height else width

        val effectiveHeight: Int
            get() = if (rotationDegrees == 90 || rotationDegrees == 270) width else height
    }

    fun clearSessionCaches() {
        viewFlushJob?.cancel()
        signalFlushJob?.cancel()
        pendingViewShortIds.clear()
        pendingViewAuthorsByShortId.clear()
        pendingSignalsByUid.clear()

        feedCache.clear()
        feedOldestCursorByUid.clear()
        inFlightFeedRequests.clear()
        shortMetadataCache.clear()
        tasteProfileFlowCache.clear()
        tasteProfileCache.clear()
        likedShortsCache.clear()
        repostedShortsCache.clear()
        repostedShortsHydratedUids.clear()
        recordedWatchSignals.clear()
        userShortsFlowCache.clear()
        userRepostsFlowCache.clear()
        initialRepostCursorByUid.clear()
        commentsFlowCache.clear()
        viewedShortIdsSession.clear()
        likedCommentsCache.clear()
        hydratedCommentLikeScopes.clear()
        toggleMutexByKey.clear()
    }

    fun invalidateFeedCache() {
        feedCache.clear()
        feedOldestCursorByUid.clear()
        _feedInvalidated.tryEmit(Unit)
    }

    fun clearCommentLikeScope(uid: String, shortId: String) {
        if (uid.isBlank() || shortId.isBlank()) return
        val scopeKey = "$uid$CACHE_KEY_SEPARATOR$shortId"
        hydratedCommentLikeScopes.remove(scopeKey)

        likedCommentsCache.keys.removeAll { it.startsWith("$scopeKey$CACHE_KEY_SEPARATOR") }
    }

    fun observeUserShorts(uid: String): Flow<UserShortsState> {
        if (uid.isBlank()) return flowOf(UserShortsState.Success(emptyList()))
        return userShortsFlowCache.computeIfAbsent(uid) {
            lateinit var sharedFlow: SharedFlow<UserShortsState>
            sharedFlow = callbackFlow {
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
                        precacheUpcomingShorts(
                            shortVideos.take(MAX_UPCOMING_PREFETCH_COUNT).map { it.videoUrl }
                        )
                        trySend(UserShortsState.Success(shortVideos))
                    }
                awaitClose {
                    registration.remove()
                    userShortsFlowCache.remove(uid, sharedFlow)
                }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
                replay = 1
            )
            sharedFlow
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
        return userRepostsFlowCache.computeIfAbsent(uid) {
            lateinit var sharedFlow: SharedFlow<UserShortsState>
            sharedFlow = callbackFlow {
                trySend(UserShortsState.Loading)
                var hydrationJob: Job? = null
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
                        if (docs.size < PROFILE_SHORTS_PAGE_SIZE.toInt()) {
                            repostedShortsHydratedUids.add(uid)
                        }
                        if (orderedShortIds.isEmpty()) {
                            hydrationJob?.cancel()
                            trySend(UserShortsState.Success(emptyList()))
                            return@addSnapshotListener
                        }
                        val denormalizedById = docs.mapNotNull { doc ->
                            doc.toDenormalizedShortVideo()?.let { doc.id to it }
                        }.toMap()
                        hydrationJob?.cancel()
                        hydrationJob = launch {
                            try {
                                val hydratedShorts = fetchShortsByIdsWithCache(
                                    orderedIds = orderedShortIds,
                                    fallbackById = denormalizedById,
                                    pruneMissingForUid = uid
                                )
                                precacheUpcomingShorts(
                                    hydratedShorts.take(MAX_UPCOMING_PREFETCH_COUNT)
                                        .map { it.videoUrl }
                                )
                                trySend(UserShortsState.Success(hydratedShorts))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.e(LOG_TAG, LOG_OBSERVE_REPOSTS_ERROR, e)
                                trySend(UserShortsState.Error(e.message ?: DEFAULT_REPOSTS_ERROR))
                            }
                        }
                    }
                awaitClose {
                    hydrationJob?.cancel()
                    registration.remove()
                    userRepostsFlowCache.remove(uid, sharedFlow)
                }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
                replay = 1
            )
            sharedFlow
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
            val docs = snap.documents
            val orderedShortIds = docs.map { it.id }
            val nextCursor = docs.lastOrNull()?.getLong(FIELD_REPOSTED_AT)
            for (shortId in orderedShortIds) {
                repostedShortsCache["$uid$CACHE_KEY_SEPARATOR$shortId"] = true
            }
            if (docs.size < pageSize.toInt()) {
                repostedShortsHydratedUids.add(uid)
            }
            val denormalizedById = docs.mapNotNull { doc ->
                doc.toDenormalizedShortVideo()?.let { doc.id to it }
            }.toMap()
            val hydratedShorts = fetchShortsByIdsWithCache(
                orderedIds = orderedShortIds,
                fallbackById = denormalizedById,
                pruneMissingForUid = uid
            )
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

    private fun DocumentSnapshot.toDenormalizedShortVideo(): ShortVideo? {
        val videoUrl = getString(FIELD_VIDEO_URL).orEmpty()
        if (videoUrl.isBlank()) return null
        val shortId = getString(FIELD_SHORT_ID)?.takeIf { it.isNotBlank() } ?: id
        return ShortVideo(
            shortId = shortId,
            authorUid = getString(FIELD_ORIGINAL_AUTHOR_UID).orEmpty(),
            authorUsername = getString(FIELD_AUTHOR_USERNAME).orEmpty(),
            authorDisplayName = getString(FIELD_AUTHOR_DISPLAY_NAME).orEmpty(),
            authorPhotoUrl = getString(FIELD_AUTHOR_PHOTO_URL),
            caption = getString(FIELD_CAPTION).orEmpty(),
            videoUrl = videoUrl,
            durationMs = getLong(FIELD_DURATION_MS) ?: 0L,
            createdAt = getLong(FIELD_CREATED_AT) ?: 0L,
            likeCount = getLong(FIELD_LIKE_COUNT) ?: 0L,
            commentCount = getLong(FIELD_COMMENT_COUNT) ?: 0L,
            repostCount = getLong(FIELD_REPOST_COUNT) ?: 0L,
            viewCount = getLong(FIELD_VIEW_COUNT) ?: 0L
        )
    }

    private suspend fun fetchShortsByIdsWithCache(
        orderedIds: List<String>,
        fallbackById: Map<String, ShortVideo> = emptyMap(),
        pruneMissingForUid: String? = null
    ): List<ShortVideo> {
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
            val fetchedIds = mutableSetOf<String>()
            var fetchSucceeded = true
            try {
                coroutineScope {
                    missingIds.chunked(WHERE_IN_CHUNK_LIMIT).map { chunk ->
                        async {
                            val querySnap = firestore.collection(SHORTS_COLLECTION)
                                .whereIn(FieldPath.documentId(), chunk)
                                .get()
                                .await()
                            querySnap.documents.mapNotNull { it.toObject(ShortVideo::class.java) }
                        }
                    }.awaitAll().flatten().forEach { short ->
                        fetchedIds.add(short.shortId)
                        resolvedMap[short.shortId] = short
                        shortMetadataCache[short.shortId] = CachedShortEntry(
                            shortVideo = short,
                            cachedAtMillis = now
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fetchSucceeded = false
                Log.e(LOG_TAG, LOG_OBSERVE_REPOSTS_ERROR, e)
                for (id in missingIds) {
                    fallbackById[id]?.let { resolvedMap[id] = it }
                }
            }
            if (fetchSucceeded && !pruneMissingForUid.isNullOrBlank()) {
                val deletedIds = missingIds.filterNot { it in fetchedIds }
                if (deletedIds.isNotEmpty()) {
                    externalScope.launch {
                        runCatching {
                            val userRepostsCol = firestore.collection(USERS_COLLECTION)
                                .document(pruneMissingForUid)
                                .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                            deletedIds.chunked(BATCH_UPDATE_LIMIT).forEach { chunk ->
                                val batch = firestore.batch()
                                chunk.forEach { deadId ->
                                    batch.delete(userRepostsCol.document(deadId))
                                    repostedShortsCache.remove(
                                        "$pruneMissingForUid$CACHE_KEY_SEPARATOR$deadId"
                                    )
                                }
                                batch.commit().await()
                            }
                        }
                    }
                }
            }
        }
        return orderedIds.mapNotNull { resolvedMap[it] }
    }

    fun createTempCaptureUri(): Uri {
        val videoDir = File(context.cacheDir, TEMP_VIDEO_SUBDIR).apply {
            mkdirs()
            pruneStaleTempFiles(this)
        }
        val tempFile =
            File(videoDir, "$CAPTURE_FILE_PREFIX${System.currentTimeMillis()}$MP4_EXTENSION")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}$FILE_PROVIDER_SUFFIX",
            tempFile
        )
    }

    private fun pruneStaleTempFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - TEMP_FILE_TTL_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    fun formatDurationSeconds(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(1L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, DURATION_FORMAT, minutes, seconds)
    }

    suspend fun extractVideoDurationMs(videoUri: Uri): Long =
        extractVideoMetadata(videoUri).durationMs

    private suspend fun extractVideoMetadata(videoUri: Uri): VideoMetadata =
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, videoUri)
                val duration =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                val width =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: 0
                val height =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: 0
                val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    ?.toIntOrNull() ?: 0
                val rotation =
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        ?.toIntOrNull() ?: 0
                VideoMetadata(
                    durationMs = duration,
                    width = width,
                    height = height,
                    bitrate = bitrate,
                    rotationDegrees = rotation
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, LOG_METADATA_ERROR, e)
                VideoMetadata(0L, 0, 0, 0, 0)
            } finally {
                runCatching { retriever.release() }
            }
        }

    private suspend fun resolveUriFileSizeBytes(uri: Uri): Long = withContext(Dispatchers.IO) {
        val afdSize = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        }.getOrDefault(-1L)
        if (afdSize > 0L) return@withContext afdSize
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.available().toLong() } ?: -1L
        }.getOrDefault(-1L)
    }

    fun uploadShort(
        videoUri: Uri,
        caption: String,
        authorProfile: UserProfile,
        clubPlaceId: String? = null
    ): Flow<UploadShortResponse> = flow {
        val metadata = extractVideoMetadata(videoUri)
        if (metadata.durationMs <= 0L) {
            emit(UploadShortResponse.InvalidVideo)
            return@flow
        }
        if (metadata.durationMs > MAX_SHORT_DURATION_MS) {
            emit(UploadShortResponse.DurationExceeded)
            return@flow
        }
        val shortId = UUID.randomUUID().toString()
        val tempDir = withContext(Dispatchers.IO) {
            File(context.cacheDir, TEMP_VIDEO_SUBDIR).apply {
                mkdirs()
                pruneStaleTempFiles(this)
            }
        }
        val compressedFile = File(tempDir, "$shortId$MP4_EXTENSION")
        var createdTempFile = false
        try {
            val shortSide = minOf(metadata.effectiveWidth, metadata.effectiveHeight)
            val alreadyOptimized = shortSide in 1..TARGET_SHORT_SIDE_PX &&
                    metadata.bitrate in 1..(TARGET_VIDEO_BITRATE_BPS + 200_000)
            val sourceSizeBytes = if (alreadyOptimized) {
                resolveUriFileSizeBytes(videoUri)
            } else {
                -1L
            }
            val uploadUri: Uri =
                if (alreadyOptimized && sourceSizeBytes in 1L..MAX_SHORT_SIZE_BYTES) {
                    videoUri
                } else {
                    emit(UploadShortResponse.Compressing)
                    compressVideoTo720p(
                        inputUri = videoUri,
                        outputFile = compressedFile,
                        metadata = metadata
                    )
                    createdTempFile = true
                    val validFile = withContext(Dispatchers.IO) {
                        compressedFile.exists() && compressedFile.length() > 0L
                    }
                    if (!validFile) {
                        emit(UploadShortResponse.Error(DEFAULT_COMPRESSION_ERROR))
                        return@flow
                    }
                    val fileSize = withContext(Dispatchers.IO) { compressedFile.length() }
                    if (fileSize > MAX_SHORT_SIZE_BYTES) {
                        emit(UploadShortResponse.FileSizeExceeded)
                        return@flow
                    }
                    Uri.fromFile(compressedFile)
                }
            emit(UploadShortResponse.Uploading)
            val storageRef = storage.reference
                .child("$SHORTS_STORAGE_PATH/${authorProfile.uid}/$shortId$MP4_EXTENSION")
            val storageMeta = storageMetadata {
                contentType = VIDEO_CONTENT_TYPE
                cacheControl = IMMUTABLE_VIDEO_CACHE_CONTROL
            }
            storageRef.putFile(uploadUri, storageMeta).await()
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
                durationMs = metadata.durationMs,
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
            externalScope.launch { precacheShort(downloadUrl) }
            emit(UploadShortResponse.Success(shortVideo))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_UPLOAD_ERROR, e)
            emit(UploadShortResponse.Error(e.message ?: DEFAULT_UPLOAD_ERROR))
        } finally {
            if (createdTempFile) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        if (compressedFile.exists()) {
                            compressedFile.delete()
                        }
                    }
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    suspend fun deleteShort(uid: String, shortId: String) {
        try {
            pendingViewShortIds.remove(shortId)
            pendingViewAuthorsByShortId.remove(shortId)
            val shortRef = firestore.collection(SHORTS_COLLECTION).document(shortId)
            val shortSnap = shortRef.get().await()
            val isAuthor = shortSnap.getString(FIELD_AUTHOR_UID) == uid
            val deletedViewCount = (shortSnap.getLong(FIELD_VIEW_COUNT) ?: 0L).coerceAtLeast(0L)
            val userRef = firestore.collection(USERS_COLLECTION).document(uid)
            val userRepostRef = userRef
                .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                .document(shortId)
            val userLikeRef = userRef
                .collection(LIKED_SHORTS_SUBCOLLECTION)
                .document(shortId)
            coroutineScope {
                val subcollectionsJob = async {
                    if (shortSnap.exists()) {
                        deleteShortSubcollections(shortRef)
                    }
                }
                val batchJob = async {
                    val batch = firestore.batch()
                    batch.delete(shortRef)
                    batch.delete(userRepostRef)
                    batch.delete(userLikeRef)
                    if (shortSnap.exists() && isAuthor && deletedViewCount > 0L) {
                        batch.update(
                            userRef,
                            FIELD_TOTAL_VIEWS,
                            FieldValue.increment(-deletedViewCount)
                        )
                    }
                    batch.commit().await()
                }
                val storageJob = async {
                    deleteShortStorageFile(uid = uid, shortId = shortId)
                }
                awaitAll(subcollectionsJob, batchJob, storageJob)
            }
            feedCache.replaceAll { _, entry ->
                entry.copy(shorts = entry.shorts.filterNot { it.shortId == shortId })
            }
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
            val userDocRef = firestore.collection(USERS_COLLECTION).document(uid)
            coroutineScope {
                val shortsJob = async {
                    val snapshot = firestore.collection(SHORTS_COLLECTION)
                        .whereEqualTo(FIELD_AUTHOR_UID, uid)
                        .get()
                        .await()
                    if (!snapshot.isEmpty) {
                        val subcollections = async {
                            snapshot.documents.chunked(SUBCOLLECTION_DELETE_CONCURRENCY)
                                .forEach { chunk ->
                                    chunk.map { doc ->
                                        async { deleteShortSubcollections(doc.reference) }
                                    }.awaitAll()
                                }
                        }
                        val docs = async {
                            snapshot.documents.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                                async {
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
                            }.awaitAll()
                        }
                        val files = async {
                            snapshot.documents.chunked(SUBCOLLECTION_DELETE_CONCURRENCY)
                                .forEach { chunk ->
                                    chunk.map { doc ->
                                        async {
                                            deleteShortStorageFile(
                                                uid = uid,
                                                shortId = doc.id
                                            )
                                        }
                                    }.awaitAll()
                                }
                        }
                        awaitAll(subcollections, docs, files)
                    }
                }
                val repostsJob = async {
                    val userRepostsSnap = userDocRef
                        .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                        .get()
                        .await()
                    if (!userRepostsSnap.isEmpty) {
                        userRepostsSnap.documents.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                            async {
                                val batch = firestore.batch()
                                chunk.forEach { batch.delete(it.reference) }
                                batch.commit().await()
                            }
                        }.awaitAll()
                    }
                }
                val likesJob = async {
                    val userLikesSnap = userDocRef
                        .collection(LIKED_SHORTS_SUBCOLLECTION)
                        .get()
                        .await()
                    if (!userLikesSnap.isEmpty) {
                        userLikesSnap.documents.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                            async {
                                val batch = firestore.batch()
                                chunk.forEach { batch.delete(it.reference) }
                                batch.commit().await()
                            }
                        }.awaitAll()
                    }
                }
                awaitAll(shortsJob, repostsJob, likesJob)
            }
            userShortsFlowCache.remove(uid)
            userRepostsFlowCache.remove(uid)
            initialRepostCursorByUid.remove(uid)
            feedCache.clear()
            feedOldestCursorByUid.clear()
            tasteProfileFlowCache.remove(uid)
            tasteProfileCache.remove(uid)
            likedShortsCache.clear()
            repostedShortsCache.clear()
            repostedShortsHydratedUids.remove(uid)
            recordedWatchSignals.clear()
            viewedShortIdsSession.clear()
            runCatching {
                userDocRef.update(FIELD_TOTAL_VIEWS, 0L).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_DELETE_ALL_SHORTS_ERROR, e)
            throw e
        }
    }

    fun observeUserTasteProfile(uid: String): Flow<UserTasteProfile> {
        if (uid.isBlank()) return flowOf(UserTasteProfile())
        return tasteProfileFlowCache.computeIfAbsent(uid) {
            lateinit var sharedFlow: SharedFlow<UserTasteProfile>
            sharedFlow = callbackFlow {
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
                awaitClose {
                    registration.remove()
                    tasteProfileFlowCache.remove(uid, sharedFlow)
                }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
                replay = 1
            )
            sharedFlow
        }
    }

    suspend fun getRecommendedShorts(
        uid: String,
        forceRefresh: Boolean = false
    ): List<ShortVideo> {
        val now = System.currentTimeMillis()
        val cached = feedCache[uid]
        if (!forceRefresh && cached != null && (now - cached.fetchedAtMillis) < FEED_CACHE_TTL_MS) {
            precacheUpcomingShorts(
                cached.shorts.take(MAX_UPCOMING_PREFETCH_COUNT).map { it.videoUrl }
            )
            return cached.shorts
        }

        val deferred = inFlightFeedRequests.compute(uid) { _, existing ->
            if (existing != null && existing.isActive) {
                existing
            } else {
                externalScope.async {
                    try {
                        val (candidateDocs, tasteProfile) = supervisorScope {
                            val candidatesDeferred = async {
                                val baseQuery = firestore.collection(SHORTS_COLLECTION)
                                    .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                                    .limit(FEED_CANDIDATE_LIMIT)

                                val networkSnap = baseQuery.get().await()
                                var docs = networkSnap.documents

                                val watchedSet =
                                    tasteProfileCache[uid]?.watchedShortIds?.toSet().orEmpty()
                                val unseenCount = docs.count { it.id !in watchedSet }
                                val oldestCreatedAt = docs.lastOrNull()?.getLong(FIELD_CREATED_AT)
                                if (docs.size >= FEED_CANDIDATE_LIMIT.toInt() &&
                                    unseenCount < MIN_UNSEEN_FEED_CANDIDATES &&
                                    oldestCreatedAt != null &&
                                    oldestCreatedAt > 0L
                                ) {
                                    val olderSnap = firestore.collection(SHORTS_COLLECTION)
                                        .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                                        .startAfter(oldestCreatedAt)
                                        .limit(FEED_CANDIDATE_LIMIT)
                                        .get()
                                        .await()
                                    if (!olderSnap.isEmpty) {
                                        docs = docs + olderSnap.documents
                                    }
                                }
                                docs
                            }
                            val tasteProfileDeferred = async {
                                if (uid.isNotBlank()) {
                                    val cachedProfile = tasteProfileCache[uid]
                                        ?: tasteProfileFlowCache[uid]?.replayCache?.firstOrNull()
                                    if (cachedProfile != null) {
                                        cachedProfile
                                    } else {
                                        val fetchedProfile = firestore.collection(USERS_COLLECTION)
                                            .document(uid)
                                            .collection(TASTE_PROFILE_SUBCOLLECTION)
                                            .document(TASTE_SUMMARY_DOC)
                                            .get()
                                            .await()
                                            .toObject(UserTasteProfile::class.java)
                                            ?: UserTasteProfile()
                                        tasteProfileCache[uid] = fetchedProfile
                                        fetchedProfile
                                    }
                                } else {
                                    UserTasteProfile()
                                }
                            }
                            candidatesDeferred.await() to tasteProfileDeferred.await()
                        }
                        val oldestCursor = candidateDocs.lastOrNull()?.getLong(FIELD_CREATED_AT)
                        if (oldestCursor != null &&
                            oldestCursor > 0L &&
                            candidateDocs.size >= FEED_CANDIDATE_LIMIT.toInt()
                        ) {
                            feedOldestCursorByUid[uid] = oldestCursor
                        } else {
                            feedOldestCursorByUid.remove(uid)
                        }
                        val ranked = withContext(Dispatchers.Default) {
                            val candidates = candidateDocs
                                .mapNotNull { it.toObject(ShortVideo::class.java) }
                                .distinctBy { it.shortId }
                            cacheShorts(candidates)
                            shortVideoRecommender.rankCandidates(
                                candidates = candidates,
                                tasteProfile = tasteProfile,
                                currentUserUid = uid,
                                nowMillis = now
                            )
                        }
                        feedCache[uid] = CachedFeedEntry(shorts = ranked, fetchedAtMillis = now)
                        precacheUpcomingShorts(
                            ranked.take(MAX_UPCOMING_PREFETCH_COUNT).map { it.videoUrl }
                        )
                        ranked
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(LOG_TAG, LOG_FEED_ERROR, e)
                        if (cached != null) {
                            precacheUpcomingShorts(
                                cached.shorts.take(MAX_UPCOMING_PREFETCH_COUNT).map { it.videoUrl }
                            )
                            cached.shorts
                        } else {
                            val localCacheSnap = runCatching {
                                firestore.collection(SHORTS_COLLECTION)
                                    .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                                    .limit(FEED_CANDIDATE_LIMIT)
                                    .get(Source.CACHE)
                                    .await()
                            }.getOrNull()
                            val localShorts = localCacheSnap?.documents
                                ?.mapNotNull { it.toObject(ShortVideo::class.java) }
                                .orEmpty()
                            localShorts.ifEmpty { throw e }
                        }
                    }
                }.also { job ->
                    job.invokeOnCompletion {
                        inFlightFeedRequests.remove(uid, job)
                    }
                }
            }
        }!!

        return deferred.await()
    }

    suspend fun loadMoreRecommendedShorts(
        uid: String,
        pageSize: Long = FEED_CANDIDATE_LIMIT
    ): List<ShortVideo> {
        val cursor = feedOldestCursorByUid[uid] ?: return emptyList()
        if (cursor <= 0L) return emptyList()
        return try {
            val snap = firestore.collection(SHORTS_COLLECTION)
                .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                .startAfter(cursor)
                .limit(pageSize)
                .get()
                .await()
            val docs = snap.documents
            val nextCursor = docs.lastOrNull()?.getLong(FIELD_CREATED_AT)
            if (nextCursor != null && nextCursor > 0L && docs.size >= pageSize.toInt()) {
                feedOldestCursorByUid[uid] = nextCursor
            } else {
                feedOldestCursorByUid.remove(uid)
            }
            if (docs.isEmpty()) return emptyList()

            val existingIds = feedCache[uid]?.shorts?.mapTo(mutableSetOf()) { it.shortId }.orEmpty()
            val tasteProfile = tasteProfileCache[uid] ?: UserTasteProfile()
            val now = System.currentTimeMillis()
            val rankedMore = withContext(Dispatchers.Default) {
                val candidates = docs
                    .mapNotNull { it.toObject(ShortVideo::class.java) }
                    .distinctBy { it.shortId }
                    .filterNot { it.shortId in existingIds }
                cacheShorts(candidates)
                shortVideoRecommender.rankCandidates(
                    candidates = candidates,
                    tasteProfile = tasteProfile,
                    currentUserUid = uid,
                    nowMillis = now
                )
            }
            if (rankedMore.isNotEmpty()) {
                feedCache.computeIfPresent(uid) { _, entry ->
                    entry.copy(shorts = entry.shorts + rankedMore)
                }
            }
            rankedMore
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_FEED_ERROR, e)
            emptyList()
        }
    }

    suspend fun isShortLiked(uid: String, shortId: String): Boolean {
        if (uid.isBlank() || shortId.isBlank()) return false
        val cacheKey = "$uid$CACHE_KEY_SEPARATOR$shortId"
        likedShortsCache[cacheKey]?.let { return it }
        return try {
            val doc = firestore.collection(USERS_COLLECTION)
                .document(uid)
                .collection(LIKED_SHORTS_SUBCOLLECTION)
                .document(shortId)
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
        if (uid.isBlank() || short.shortId.isBlank()) return currentlyLiked
        val shortId = short.shortId
        val cacheKey = "$uid$CACHE_KEY_SEPARATOR$shortId"
        val mutex =
            toggleMutexByKey.computeIfAbsent("like$CACHE_KEY_SEPARATOR$cacheKey") { Mutex() }
        return mutex.withLock {
            val effectiveCurrent = likedShortsCache[cacheKey] ?: currentlyLiked
            val newLiked = !effectiveCurrent
            likedShortsCache[cacheKey] = newLiked
            val shortRef = firestore.collection(SHORTS_COLLECTION).document(shortId)
            val likeRef = shortRef.collection(LIKES_SUBCOLLECTION).document(uid)
            val userLikeRef = firestore.collection(USERS_COLLECTION)
                .document(uid)
                .collection(LIKED_SHORTS_SUBCOLLECTION)
                .document(shortId)
            val now = System.currentTimeMillis()
            var actualDelta = 0L
            try {
                firestore.runTransaction { transaction ->
                    val shortSnap = transaction.get(shortRef)
                    if (!shortSnap.exists()) return@runTransaction
                    val existingLikeSnap = transaction.get(userLikeRef)
                    val currentCount =
                        (shortSnap.getLong(FIELD_LIKE_COUNT) ?: 0L).coerceAtLeast(0L)
                    if (newLiked) {
                        if (!existingLikeSnap.exists()) {
                            actualDelta = 1L
                            transaction.set(
                                likeRef,
                                mapOf(FIELD_UID to uid, FIELD_CREATED_AT to now)
                            )
                            transaction.set(
                                userLikeRef,
                                mapOf(FIELD_SHORT_ID to shortId, FIELD_CREATED_AT to now)
                            )
                            transaction.update(shortRef, FIELD_LIKE_COUNT, currentCount + 1L)
                        }
                    } else {
                        if (existingLikeSnap.exists()) {
                            actualDelta = -1L
                            transaction.delete(likeRef)
                            transaction.delete(userLikeRef)
                            transaction.update(
                                shortRef,
                                FIELD_LIKE_COUNT,
                                (currentCount - 1L).coerceAtLeast(0L)
                            )
                        }
                    }
                }.await()
                if (actualDelta != 0L) {
                    updateCachedShortCounts(shortId = shortId, likeDelta = actualDelta)
                }
                if (newLiked) {
                    enqueueShortSignal(
                        uid = uid,
                        short = short,
                        deltaScore = SIGNAL_LIKE_DELTA,
                        markWatched = true
                    )
                }
                newLiked
            } catch (e: CancellationException) {
                likedShortsCache[cacheKey] = effectiveCurrent
                throw e
            } catch (e: Exception) {
                likedShortsCache[cacheKey] = effectiveCurrent
                Log.e(LOG_TAG, LOG_TOGGLE_LIKE_ERROR, e)
                throw e
            }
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
                coroutineScope {
                    uncachedIds.chunked(WHERE_IN_CHUNK_LIMIT).map { chunk ->
                        async {
                            val snap = firestore.collection(USERS_COLLECTION)
                                .document(uid)
                                .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                                .whereIn(FieldPath.documentId(), chunk)
                                .get()
                                .await()
                            chunk to snap.documents.map { it.id }.toSet()
                        }
                    }.awaitAll().forEach { (chunk, foundIds) ->
                        for (id in chunk) {
                            val isReposted = id in foundIds
                            repostedShortsCache["$uid$CACHE_KEY_SEPARATOR$id"] = isReposted
                            if (isReposted) result.add(id)
                        }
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
        val shortId = short.shortId
        val cacheKey = "$uid$CACHE_KEY_SEPARATOR$shortId"
        val mutex =
            toggleMutexByKey.computeIfAbsent("repost$CACHE_KEY_SEPARATOR$cacheKey") { Mutex() }
        return mutex.withLock {
            val effectiveCurrent = repostedShortsCache[cacheKey] ?: currentlyReposted
            val newReposted = !effectiveCurrent
            repostedShortsCache[cacheKey] = newReposted
            val shortRef = firestore.collection(SHORTS_COLLECTION).document(shortId)
            val shortRepostRef = shortRef.collection(REPOSTS_SUBCOLLECTION).document(uid)
            val userRepostRef = firestore.collection(USERS_COLLECTION)
                .document(uid)
                .collection(REPOSTED_SHORTS_SUBCOLLECTION)
                .document(shortId)
            val now = System.currentTimeMillis()
            var actualDelta = 0L
            try {
                firestore.runTransaction { transaction ->
                    val shortSnap = transaction.get(shortRef)
                    if (!shortSnap.exists()) return@runTransaction
                    val existingRepostSnap = transaction.get(userRepostRef)
                    val currentCount =
                        (shortSnap.getLong(FIELD_REPOST_COUNT) ?: 0L).coerceAtLeast(0L)
                    if (newReposted) {
                        if (!existingRepostSnap.exists()) {
                            actualDelta = 1L
                            transaction.set(
                                userRepostRef,
                                mapOf(
                                    FIELD_SHORT_ID to shortId,
                                    FIELD_ORIGINAL_AUTHOR_UID to short.authorUid,
                                    FIELD_AUTHOR_USERNAME to short.authorUsername,
                                    FIELD_AUTHOR_DISPLAY_NAME to short.authorDisplayName,
                                    FIELD_AUTHOR_PHOTO_URL to short.authorPhotoUrl,
                                    FIELD_CAPTION to short.caption,
                                    FIELD_VIDEO_URL to short.videoUrl,
                                    FIELD_DURATION_MS to short.durationMs,
                                    FIELD_CREATED_AT to short.createdAt,
                                    FIELD_LIKE_COUNT to short.likeCount,
                                    FIELD_COMMENT_COUNT to short.commentCount,
                                    FIELD_REPOST_COUNT to (currentCount + 1L),
                                    FIELD_VIEW_COUNT to short.viewCount,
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
                    enqueueShortSignal(
                        uid = uid,
                        short = short,
                        deltaScore = SIGNAL_REPOST_DELTA,
                        markWatched = true
                    )
                }
                newReposted
            } catch (e: CancellationException) {
                repostedShortsCache[cacheKey] = effectiveCurrent
                throw e
            } catch (e: Exception) {
                repostedShortsCache[cacheKey] = effectiveCurrent
                Log.e(LOG_TAG, LOG_TOGGLE_REPOST_ERROR, e)
                throw e
            }
        }
    }

    fun recordWatchProgress(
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
        enqueueShortSignal(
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

    fun precacheUpcomingShorts(videoUrls: List<String>) {
        val targets = videoUrls
            .asSequence()
            .filter { it.isNotBlank() && it !in prefetchedUrls }
            .distinct()
            .take(MAX_UPCOMING_PREFETCH_COUNT)
            .toList()
        if (targets.isEmpty()) return

        externalScope.launch {
            launch { precacheShort(targets.first()) }
            if (targets.size > 1) {
                delay(150L.milliseconds)
                targets.drop(1).forEach { url ->
                    launch { precacheShort(url) }
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    suspend fun precacheShort(videoUrl: String) {
        if (videoUrl.isBlank() || !prefetchedUrls.add(videoUrl)) return
        prefetchSemaphore.withPermit {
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
                    runCatching { dataSource.close() }
                }
            }
        }
    }

    suspend fun getLikedShortIds(uid: String, shortIds: List<String>): Set<String> {
        if (uid.isBlank() || shortIds.isEmpty()) return emptySet()
        val result = mutableSetOf<String>()
        val uncachedIds = mutableListOf<String>()
        for (shortId in shortIds.distinct()) {
            val cached = likedShortsCache["$uid$CACHE_KEY_SEPARATOR$shortId"]
            if (cached != null) {
                if (cached) result.add(shortId)
            } else {
                uncachedIds.add(shortId)
            }
        }
        if (uncachedIds.isNotEmpty()) {
            try {
                coroutineScope {
                    uncachedIds.chunked(WHERE_IN_CHUNK_LIMIT).map { chunk ->
                        async {
                            val snap = firestore.collection(USERS_COLLECTION)
                                .document(uid)
                                .collection(LIKED_SHORTS_SUBCOLLECTION)
                                .whereIn(FieldPath.documentId(), chunk)
                                .get()
                                .await()
                            chunk to snap.documents.map { it.id }.toSet()
                        }
                    }.awaitAll().forEach { (chunk, foundIds) ->
                        for (id in chunk) {
                            val isLiked = id in foundIds
                            likedShortsCache["$uid$CACHE_KEY_SEPARATOR$id"] = isLiked
                            if (isLiked) result.add(id)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, LOG_LIKE_CHECK_ERROR, e)
            }
        }
        return result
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
            coroutineScope {
                val shortsSnapDeferred = async {
                    firestore.collection(SHORTS_COLLECTION)
                        .whereEqualTo(FIELD_AUTHOR_UID, authorUid)
                        .get()
                        .await()
                }
                val commentsSnapDeferred = async {
                    firestore.collectionGroup(COMMENTS_SUBCOLLECTION)
                        .whereEqualTo(FIELD_AUTHOR_UID, authorUid)
                        .get()
                        .await()
                }
                val userShortsSnap = shortsSnapDeferred.await()
                val userCommentsSnap = commentsSnapDeferred.await()
                val allRefs = userShortsSnap.documents.map { it.reference } +
                        userCommentsSnap.documents.map { it.reference }
                allRefs.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                    async {
                        val batch = firestore.batch()
                        chunk.forEach { ref -> batch.update(ref, updatedAuthorFields) }
                        batch.commit().await()
                    }
                }.awaitAll()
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
        if (shortId.isBlank()) return flowOf(emptyList())
        val cacheKey = "$shortId$CACHE_KEY_SEPARATOR${sortOption.name}"
        return commentsFlowCache.computeIfAbsent(cacheKey) {
            lateinit var sharedFlow: SharedFlow<List<ShortComment>>
            sharedFlow = callbackFlow {
                val commentsCol = firestore.collection(SHORTS_COLLECTION)
                    .document(shortId)
                    .collection(COMMENTS_SUBCOLLECTION)
                val baseQuery = commentsCol.whereEqualTo(FIELD_PARENT_COMMENT_ID, null)
                val orderedQuery = when (sortOption) {
                    CommentSortOption.MOST_POPULAR -> baseQuery
                        .orderBy(FIELD_LIKE_COUNT, Query.Direction.DESCENDING)
                        .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)

                    CommentSortOption.NEWEST -> baseQuery
                        .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                }
                var latestPinned: List<ShortComment> = emptyList()
                var latestPage: List<ShortComment> = emptyList()
                fun emitMerged() {
                    val pinnedIds = latestPinned.mapTo(mutableSetOf()) { it.commentId }
                    val merged = latestPinned + latestPage.filterNot { it.commentId in pinnedIds }
                    trySend(merged)
                }

                val pinnedRegistration = commentsCol
                    .whereEqualTo(FIELD_IS_PINNED, true)
                    .limit(1)
                    .addSnapshotListener { snapshot, _ ->
                        latestPinned = snapshot?.documents
                            ?.mapNotNull { it.toObject(ShortComment::class.java) }
                            ?.filter { it.parentCommentId.isNullOrBlank() }
                            .orEmpty()
                        emitMerged()
                    }
                val pageRegistration = orderedQuery
                    .limit(COMMENTS_PAGE_SIZE)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_COMMENTS_ERROR, error)
                            trySend(emptyList())
                            return@addSnapshotListener
                        }
                        latestPage = snapshot?.documents
                            ?.mapNotNull { it.toObject(ShortComment::class.java) }
                            .orEmpty()
                        emitMerged()
                    }
                awaitClose {
                    pinnedRegistration.remove()
                    pageRegistration.remove()
                    commentsFlowCache.remove(cacheKey, sharedFlow)
                }
            }.shareIn(
                scope = externalScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L),
                replay = 1
            )
            sharedFlow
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
            snap.documents
                .mapNotNull { it.toObject(ShortComment::class.java) }
                .filterNot { it.isPinned }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_COMMENTS_ERROR, e)
            emptyList()
        }
    }

    suspend fun getCommentReplies(
        shortId: String,
        parentCommentId: String,
        lastCreatedAt: Long? = null,
        pageSize: Long = REPLIES_PAGE_SIZE
    ): List<ShortComment> {
        if (shortId.isBlank() || parentCommentId.isBlank()) return emptyList()
        return try {
            var query = firestore.collection(SHORTS_COLLECTION)
                .document(shortId)
                .collection(COMMENTS_SUBCOLLECTION)
                .whereEqualTo(FIELD_PARENT_COMMENT_ID, parentCommentId)
                .orderBy(FIELD_CREATED_AT, Query.Direction.ASCENDING)
            if (lastCreatedAt != null && lastCreatedAt > 0L) {
                query = query.startAfter(lastCreatedAt)
            }
            val snap = query.limit(pageSize).get().await()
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
            enqueueShortSignal(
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
        val scopeKey = uid + CACHE_KEY_SEPARATOR + shortId
        if (scopeKey !in hydratedCommentLikeScopes) {
            try {
                val snap = firestore.collectionGroup(COMMENT_LIKES_SUBCOLLECTION)
                    .whereEqualTo(FIELD_UID, uid)
                    .whereEqualTo(FIELD_SHORT_ID, shortId)
                    .get()
                    .await()
                for (doc in snap.documents) {
                    val likedCommentId = doc.getString(FIELD_COMMENT_ID)
                        ?.takeIf { it.isNotBlank() }
                        ?: doc.reference.parent.parent?.id.orEmpty()
                    if (likedCommentId.isNotBlank()) {
                        likedCommentsCache[scopeKey + CACHE_KEY_SEPARATOR + likedCommentId] = true
                    }
                }
                hydratedCommentLikeScopes.add(scopeKey)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, LOG_COMMENT_LIKE_ERROR, e)
            }
        }
        return commentIds.filterTo(mutableSetOf()) { commentId ->
            likedCommentsCache[scopeKey + CACHE_KEY_SEPARATOR + commentId] == true
        }
    }

    suspend fun toggleCommentLike(
        uid: String,
        shortId: String,
        commentId: String,
        currentlyLiked: Boolean
    ): Boolean {
        if (uid.isBlank() || shortId.isBlank() || commentId.isBlank()) return currentlyLiked
        val cacheKey = uid + CACHE_KEY_SEPARATOR + shortId + CACHE_KEY_SEPARATOR + commentId
        val mutex =
            toggleMutexByKey.computeIfAbsent(COMMENT_LIKE + CACHE_KEY_SEPARATOR + cacheKey) { Mutex() }
        return mutex.withLock {
            val effectiveCurrent = likedCommentsCache[cacheKey] ?: currentlyLiked
            val newLiked = !effectiveCurrent
            likedCommentsCache[cacheKey] = newLiked
            val commentRef = firestore.collection(SHORTS_COLLECTION)
                .document(shortId)
                .collection(COMMENTS_SUBCOLLECTION)
                .document(commentId)
            val likeRef = commentRef.collection(COMMENT_LIKES_SUBCOLLECTION).document(uid)
            val now = System.currentTimeMillis()
            try {
                firestore.runTransaction { transaction ->
                    val commentSnap = transaction.get(commentRef)
                    if (!commentSnap.exists()) return@runTransaction
                    val existingLikeSnap = transaction.get(likeRef)
                    val currentCount =
                        (commentSnap.getLong(FIELD_LIKE_COUNT) ?: 0L).coerceAtLeast(0L)
                    if (newLiked) {
                        if (!existingLikeSnap.exists()) {
                            transaction.set(
                                likeRef,
                                mapOf(
                                    FIELD_UID to uid,
                                    FIELD_SHORT_ID to shortId,
                                    FIELD_COMMENT_ID to commentId,
                                    FIELD_CREATED_AT to now
                                )
                            )
                            transaction.update(commentRef, FIELD_LIKE_COUNT, currentCount + 1L)
                        }
                    } else {
                        if (existingLikeSnap.exists()) {
                            transaction.delete(likeRef)
                            transaction.update(
                                commentRef,
                                FIELD_LIKE_COUNT,
                                (currentCount - 1L).coerceAtLeast(0L)
                            )
                        }
                    }
                }.await()
                newLiked
            } catch (e: CancellationException) {
                likedCommentsCache[cacheKey] = effectiveCurrent
                throw e
            } catch (e: Exception) {
                likedCommentsCache[cacheKey] = effectiveCurrent
                Log.e(LOG_TAG, LOG_COMMENT_LIKE_ERROR, e)
                throw e
            }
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
                coroutineScope {
                    val allCommentRefs =
                        listOf(commentRef) + repliesSnap.documents.map { it.reference }
                    allCommentRefs.chunked(SUBCOLLECTION_DELETE_CONCURRENCY).forEach { chunk ->
                        chunk.map { ref ->
                            async { deleteCommentLikesSubcollection(ref) }
                        }.awaitAll()
                    }
                }
                val allDocsToDelete =
                    listOf(commentRef) + repliesSnap.documents.map { it.reference }
                if (allDocsToDelete.size < BATCH_UPDATE_LIMIT) {
                    val batch = firestore.batch()
                    allDocsToDelete.forEach { batch.delete(it) }
                    batch.update(
                        shortRef,
                        FIELD_COMMENT_COUNT,
                        FieldValue.increment(-totalDeleted.toLong())
                    )
                    batch.commit().await()
                } else {
                    allDocsToDelete.chunked(BATCH_UPDATE_LIMIT).forEach { chunk ->
                        val batch = firestore.batch()
                        chunk.forEach { batch.delete(it) }
                        batch.commit().await()
                    }
                    shortRef.update(
                        FIELD_COMMENT_COUNT,
                        FieldValue.increment(-totalDeleted.toLong())
                    ).await()
                }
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
                uid + CACHE_KEY_SEPARATOR + shortId + CACHE_KEY_SEPARATOR + comment.commentId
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
            if (!shouldPin) {
                targetCommentRef.update(FIELD_IS_PINNED, false).await()
                return false
            }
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
            batch.update(targetCommentRef, FIELD_IS_PINNED, true)
            batch.commit().await()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_PIN_COMMENT_ERROR, e)
            throw e
        }
    }

    suspend fun flushPendingUpdates() {
        flushPendingViews()
        flushPendingSignals()
    }

    private fun isTransientFirestoreError(error: Throwable): Boolean {
        val code = (error as? FirebaseFirestoreException)?.code ?: return false
        return code == FirebaseFirestoreException.Code.UNAVAILABLE ||
                code == FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ||
                code == FirebaseFirestoreException.Code.ABORTED ||
                code == FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED
    }

    private suspend fun flushPendingViews() = viewFlushMutex.withLock {
        val batchIds = pendingViewShortIds.toList()
        if (batchIds.isEmpty()) return@withLock
        pendingViewShortIds.removeAll(batchIds.toSet())
        val authorByShortId = batchIds.associateWith { id ->
            pendingViewAuthorsByShortId.remove(id).orEmpty()
        }
        try {
            val viewIncrementsByAuthor = authorByShortId.values
                .filter { it.isNotBlank() }
                .groupingBy { it }
                .eachCount()
            coroutineScope {
                val shortsJob = async {
                    batchIds.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                        async {
                            val shortBatch = firestore.batch()
                            chunk.forEach { shortId ->
                                val ref = firestore.collection(SHORTS_COLLECTION).document(shortId)
                                shortBatch.update(ref, FIELD_VIEW_COUNT, FieldValue.increment(1L))
                            }
                            shortBatch.commit().await()
                        }
                    }.awaitAll()
                }
                val authorsJob = async {
                    viewIncrementsByAuthor.entries.chunked(BATCH_UPDATE_LIMIT).map { chunk ->
                        async {
                            val userBatch = firestore.batch()
                            chunk.forEach { (authorUid, count) ->
                                val userRef =
                                    firestore.collection(USERS_COLLECTION).document(authorUid)
                                userBatch.update(
                                    userRef,
                                    FIELD_TOTAL_VIEWS,
                                    FieldValue.increment(count.toLong())
                                )
                            }
                            userBatch.commit().await()
                        }
                    }.awaitAll()
                }
                awaitAll(shortsJob, authorsJob)
            }
        } catch (e: CancellationException) {
            pendingViewShortIds.addAll(batchIds)
            authorByShortId.forEach { (id, author) ->
                if (author.isNotBlank()) pendingViewAuthorsByShortId[id] = author
            }
            throw e
        } catch (e: Exception) {
            if (isTransientFirestoreError(e)) {
                pendingViewShortIds.addAll(batchIds)
                authorByShortId.forEach { (id, author) ->
                    if (author.isNotBlank()) pendingViewAuthorsByShortId[id] = author
                }
            }
            Log.e(LOG_TAG, LOG_VIEW_COUNT_ERROR, e)
        }
    }

    private fun enqueueShortSignal(
        uid: String,
        short: ShortVideo,
        deltaScore: Double,
        markWatched: Boolean
    ) {
        if (uid.isBlank()) return
        val isOtherAuthor = short.authorUid.isNotBlank() && short.authorUid != uid
        val effectiveTags = if (isOtherAuthor) short.tags else emptyList()
        if (!markWatched && effectiveTags.isEmpty() && !isOtherAuthor) return
        val signal = PendingSignal(
            shortId = short.shortId,
            authorUid = short.authorUid,
            tags = effectiveTags,
            deltaScore = deltaScore,
            markWatched = markWatched
        )
        tasteProfileCache[uid]?.let { current ->
            tasteProfileCache[uid] = applySignalsToProfile(
                uid = uid,
                current = current,
                signals = listOf(signal),
                applyDecay = false
            )
        }
        val list = pendingSignalsByUid.getOrPut(uid) {
            Collections.synchronizedList(mutableListOf())
        }
        synchronized(list) {
            list.add(signal)
            while (list.size > MAX_PENDING_SIGNALS_PER_USER) {
                list.removeAt(0)
            }
        }
        if (list.size >= SIGNAL_BATCH_FLUSH_THRESHOLD) {
            externalScope.launch { flushPendingSignals() }
        } else if (signalFlushJob?.isActive != true) {
            signalFlushJob = externalScope.launch {
                delay(SIGNAL_BATCH_FLUSH_DELAY_MS.milliseconds)
                flushPendingSignals()
            }
        }
    }

    private suspend fun flushPendingSignals() = signalFlushMutex.withLock {
        val snapshotByUid = mutableMapOf<String, List<PendingSignal>>()
        val iterator = pendingSignalsByUid.entries.iterator()
        while (iterator.hasNext()) {
            val (uid, signals) = iterator.next()
            synchronized(signals) {
                if (signals.isNotEmpty()) {
                    snapshotByUid[uid] = signals.toList()
                    signals.clear()
                }
            }
            if (signals.isEmpty()) {
                iterator.remove()
            }
        }
        if (snapshotByUid.isEmpty()) return@withLock
        coroutineScope {
            snapshotByUid.map { (uid, signals) ->
                async {
                    try {
                        val summaryRef = firestore.collection(USERS_COLLECTION)
                            .document(uid)
                            .collection(TASTE_PROFILE_SUBCOLLECTION)
                            .document(TASTE_SUMMARY_DOC)
                        val committedProfile = firestore.runTransaction { transaction ->
                            val current = transaction.get(summaryRef)
                                .toObject(UserTasteProfile::class.java)
                                ?: UserTasteProfile()
                            val updatedProfile = applySignalsToProfile(
                                uid = uid,
                                current = current,
                                signals = signals,
                                applyDecay = true
                            )
                            transaction.set(summaryRef, updatedProfile)
                            updatedProfile
                        }.await()
                        tasteProfileCache[uid] = committedProfile
                    } catch (e: CancellationException) {
                        requeueSignalsCapped(uid, signals)
                        throw e
                    } catch (e: Exception) {
                        if (isTransientFirestoreError(e)) {
                            requeueSignalsCapped(uid, signals)
                        }
                        Log.e(LOG_TAG, LOG_SIGNAL_ERROR, e)
                    }
                }
            }.awaitAll()
        }
    }

    private fun requeueSignalsCapped(uid: String, signals: List<PendingSignal>) {
        val list = pendingSignalsByUid.getOrPut(uid) {
            Collections.synchronizedList(mutableListOf())
        }
        synchronized(list) {
            list.addAll(0, signals)
            while (list.size > MAX_PENDING_SIGNALS_PER_USER) {
                list.removeAt(0)
            }
        }
    }

    private fun applySignalsToProfile(
        uid: String,
        current: UserTasteProfile,
        signals: List<PendingSignal>,
        applyDecay: Boolean
    ): UserTasteProfile {
        val watchedAdditions = signals.filter { it.markWatched }.map { it.shortId }
        val updatedWatched = if (watchedAdditions.isNotEmpty()) {
            (current.watchedShortIds + watchedAdditions)
                .distinct()
                .takeLast(MAX_WATCHED_HISTORY)
        } else {
            current.watchedShortIds
        }
        val decay = if (applyDecay) AFFINITY_DECAY_FACTOR else 1.0
        val updatedAuthors =
            current.authorScores.mapValuesTo(mutableMapOf()) { (_, v) -> v * decay }
        val updatedTags = current.tagScores.mapValuesTo(mutableMapOf()) { (_, v) -> v * decay }
        for ((_, authorUid, tags, deltaScore) in signals) {
            if (authorUid.isNotBlank() && authorUid != uid) {
                val next = ((updatedAuthors[authorUid] ?: 0.0) + deltaScore)
                    .coerceIn(MIN_AFFINITY_SCORE, MAX_AFFINITY_SCORE)
                updatedAuthors[authorUid] = next
            }
            for (rawTag in tags) {
                val tag = rawTag.lowercase()
                val next = ((updatedTags[tag] ?: 0.0) + deltaScore)
                    .coerceIn(MIN_AFFINITY_SCORE, MAX_AFFINITY_SCORE)
                updatedTags[tag] = next
            }
        }
        return UserTasteProfile(
            watchedShortIds = updatedWatched,
            authorScores = updatedAuthors,
            tagScores = updatedTags,
            updatedAt = System.currentTimeMillis()
        )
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
        outputFile: File,
        metadata: VideoMetadata
    ) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            val mediaItem = MediaItem.fromUri(inputUri)
            val presentation = buildTargetPresentation(metadata)
            val videoEffects = if (presentation != null) listOf(presentation) else emptyList()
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

    @OptIn(UnstableApi::class)
    private fun buildTargetPresentation(metadata: VideoMetadata): Presentation? {
        val w = metadata.effectiveWidth
        val h = metadata.effectiveHeight
        if (w <= 0 || h <= 0) {
            return Presentation.createForHeight(TARGET_SHORT_SIDE_PX)
        }
        val shortSide = minOf(w, h)
        if (shortSide <= TARGET_SHORT_SIDE_PX) {
            return null
        }
        val scale = TARGET_SHORT_SIDE_PX.toDouble() / shortSide.toDouble()
        val evenWidth = ((w * scale).roundToInt() / 2) * 2
        val evenHeight = ((h * scale).roundToInt() / 2) * 2
        return Presentation.createForWidthAndHeight(
            evenWidth.coerceAtLeast(2),
            evenHeight.coerceAtLeast(2),
            Presentation.LAYOUT_SCALE_TO_FIT
        )
    }

    private suspend fun deleteCommentLikesSubcollection(
        commentRef: DocumentReference
    ) = coroutineScope {
        val likesSnap = commentRef.collection(COMMENT_LIKES_SUBCOLLECTION).get().await()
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
                commentsSnap.documents.chunked(SUBCOLLECTION_DELETE_CONCURRENCY).forEach { chunk ->
                    chunk.map { commentDoc ->
                        async { deleteCommentLikesSubcollection(commentDoc.reference) }
                    }.awaitAll()
                }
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

    private fun updateCachedShortCounts(
        shortId: String,
        likeDelta: Long = 0L,
        commentDelta: Long = 0L,
        repostDelta: Long = 0L,
        viewDelta: Long = 0L
    ) {
        if (likeDelta == 0L && commentDelta == 0L && repostDelta == 0L && viewDelta == 0L) return
        shortMetadataCache.computeIfPresent(shortId) { _, entry ->
            entry.copy(
                shortVideo = entry.shortVideo.copy(
                    likeCount = (entry.shortVideo.likeCount + likeDelta).coerceAtLeast(0L),
                    commentCount = (entry.shortVideo.commentCount + commentDelta).coerceAtLeast(0L),
                    repostCount = (entry.shortVideo.repostCount + repostDelta).coerceAtLeast(0L),
                    viewCount = (entry.shortVideo.viewCount + viewDelta).coerceAtLeast(0L)
                )
            )
        }
        feedCache.replaceAll { _, entry ->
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
            if (changed) entry.copy(shorts = updatedShorts) else entry
        }
    }

    private fun <K, V> createLruMap(maxEntries: Int): MutableMap<K, V> =
        Collections.synchronizedMap(
            object : LinkedHashMap<K, V>(maxEntries, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
                    size > maxEntries
            }
        )

    private fun <T> createLruSet(maxEntries: Int): MutableSet<T> =
        Collections.newSetFromMap(createLruMap(maxEntries))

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
        private const val IMMUTABLE_VIDEO_CACHE_CONTROL = "public, max-age=31536000, immutable"
        private const val TARGET_SHORT_SIDE_PX = 720
        private const val MAX_UPLOAD_RETRY_MS = 60_000L
        private const val MAX_OPERATION_RETRY_MS = 30_000L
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
        private const val COMMENT_LIKES_SUBCOLLECTION = "commentLikes"
        private const val LIKED_SHORTS_SUBCOLLECTION = "likedShorts"
        private const val REPOSTS_SUBCOLLECTION = "reposts"
        private const val REPOSTED_SHORTS_SUBCOLLECTION = "repostedShorts"
        private const val COMMENTS_SUBCOLLECTION = "comments"
        private const val FIELD_UID = "uid"
        private const val FIELD_SHORT_ID = "shortId"
        private const val FIELD_COMMENT_ID = "commentId"
        private const val FIELD_ORIGINAL_AUTHOR_UID = "originalAuthorUid"
        private const val FIELD_CAPTION = "caption"
        private const val FIELD_VIDEO_URL = "videoUrl"
        private const val FIELD_DURATION_MS = "durationMs"
        private const val FIELD_REPOSTED_AT = "repostedAt"
        private const val FIELD_LIKE_COUNT = "likeCount"
        private const val FIELD_COMMENT_COUNT = "commentCount"
        private const val FIELD_REPOST_COUNT = "repostCount"
        private const val FEED_CACHE_TTL_MS = 3L * 60L * 1000L
        private const val SHORT_CACHE_TTL_MS = 5L * 60L * 1000L
        private const val TEMP_FILE_TTL_MS = 24L * 60L * 60L * 1000L
        private const val WHERE_IN_CHUNK_LIMIT = 10
        private const val FEED_CANDIDATE_LIMIT = 60L
        private const val MIN_UNSEEN_FEED_CANDIDATES = 12
        const val COMMENTS_PAGE_SIZE = 15L
        const val REPLIES_PAGE_SIZE = 10L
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
        private const val AFFINITY_DECAY_FACTOR = 0.98
        private const val MAX_PENDING_SIGNALS_PER_USER = 100
        private const val LOG_TASTE_PROFILE_ERROR = "Error observing taste profile"
        private const val LOG_FEED_ERROR = "Error loading recommended shorts"
        private const val LOG_LIKE_CHECK_ERROR = "Error checking short like status"
        private const val LOG_TOGGLE_LIKE_ERROR = "Error toggling short like"
        private const val LOG_REPOST_CHECK_ERROR = "Error checking short repost status"
        private const val LOG_TOGGLE_REPOST_ERROR = "Error toggling short repost"
        private const val LOG_COMMENTS_ERROR = "Error observing short comments"
        private const val LOG_ADD_COMMENT_ERROR = "Error adding short comment"
        private const val LOG_SIGNAL_ERROR = "Error recording short interaction signal"
        const val PRECACHE_BYTES = 384L * 1024L
        private const val MAX_CONCURRENT_PREFETCHES = 2
        private const val MAX_UPCOMING_PREFETCH_COUNT = 3
        private const val MAX_SHORT_CACHE_ENTRIES = 300
        private const val MAX_INTERACTION_CACHE_ENTRIES = 1_000
        private const val MAX_COMMENT_SCOPE_ENTRIES = 100
        private const val MAX_PREFETCH_URL_ENTRIES = 150
        private const val CAPTURE_FILE_PREFIX = "capture_"
        private const val MP4_EXTENSION = ".mp4"
        private const val FILE_PROVIDER_SUFFIX = ".fileprovider"
        private const val DURATION_FORMAT = "%d:%02d"
        private const val CACHE_KEY_SEPARATOR = "_"
        private const val EMPTY_COMMENT_ERROR = "Comment text cannot be blank."
        private const val BATCH_UPDATE_LIMIT = 450
        private const val SUBCOLLECTION_DELETE_CONCURRENCY = 20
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
        private const val SIGNAL_BATCH_FLUSH_THRESHOLD = 5
        private const val SIGNAL_BATCH_FLUSH_DELAY_MS = 5_000L
        private const val FIELD_PARENT_COMMENT_ID = "parentCommentId"
        private const val FIELD_REPLY_COUNT = "replyCount"
        private const val LOG_COMMENT_LIKE_ERROR = "Error updating comment like"
        private const val LOG_DELETE_COMMENT_ERROR = "Error deleting short comment"
        private const val FIELD_IS_PINNED = "isPinned"
        private const val LOG_PIN_COMMENT_ERROR = "Error updating pinned comment"
        private const val FIELD_TOTAL_VIEWS = "totalViews"
        private const val COMMENT_LIKE = "commentLike"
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