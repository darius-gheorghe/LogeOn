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
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storageMetadata
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn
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

@Singleton
class VideoRepository @OptIn(UnstableApi::class)
@Inject constructor(
    @ApplicationContext private val context: Context,
    private val externalScope: CoroutineScope,
    private val firestore: FirebaseFirestore,
    private val storage: FirebaseStorage,
    val cacheDataSourceFactory: CacheDataSource.Factory
) {

    private val userShortsFlowCache = ConcurrentHashMap<String, SharedFlow<UserShortsState>>()

    fun observeUserShorts(uid: String): Flow<UserShortsState> {
        return userShortsFlowCache.getOrPut(uid) {
            callbackFlow {
                trySend(UserShortsState.Loading)

                val registration = firestore.collection(SHORTS_COLLECTION)
                    .whereEqualTo(FIELD_AUTHOR_UID, uid)
                    .orderBy(FIELD_CREATED_AT, Query.Direction.DESCENDING)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(LOG_TAG, LOG_OBSERVE_SHORTS_ERROR, error)
                            trySend(UserShortsState.Error(error.message ?: DEFAULT_OBSERVE_ERROR))
                            return@addSnapshotListener
                        }

                        val shortVideos = snapshot?.documents
                            ?.mapNotNull { it.toObject(ShortVideo::class.java) }
                            .orEmpty()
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

    fun createTempCaptureUri(): Uri {
        val videoDir = File(context.cacheDir, TEMP_VIDEO_SUBDIR).apply { mkdirs() }
        val tempFile = File(videoDir, "capture_${System.currentTimeMillis()}.mp4")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            tempFile
        )
    }

    fun formatDurationSeconds(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(1L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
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
        val compressedFile = File(tempDir, "$shortId.mp4")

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
                .child("$SHORTS_STORAGE_PATH/${authorProfile.uid}/$shortId.mp4")
            val metadata = storageMetadata {
                contentType = VIDEO_CONTENT_TYPE
            }
            storageRef.putFile(Uri.fromFile(compressedFile), metadata).await()
            val downloadUrl = storageRef.downloadUrl.await().toString()

            val shortVideo = ShortVideo(
                shortId = shortId,
                authorUid = authorProfile.uid,
                authorUsername = authorProfile.username,
                authorDisplayName = authorProfile.displayName,
                authorPhotoUrl = authorProfile.photoUrl,
                caption = caption.trim().take(MAX_CAPTION_LENGTH),
                videoUrl = downloadUrl,
                durationMs = durationMs,
                createdAt = System.currentTimeMillis(),
                likeCount = 0L,
                commentCount = 0L,
                clubPlaceId = clubPlaceId
            )

            firestore.collection(SHORTS_COLLECTION)
                .document(shortId)
                .set(shortVideo)
                .await()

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
            firestore.collection(SHORTS_COLLECTION)
                .document(shortId)
                .delete()
                .await()

            deleteShortStorageFile(uid = uid, shortId = shortId)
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

            for (doc in snapshot.documents) {
                doc.reference.delete().await()
                deleteShortStorageFile(uid = uid, shortId = doc.id)
            }
            userShortsFlowCache.remove(uid)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_DELETE_ALL_SHORTS_ERROR, e)
            throw e
        }
    }

    private suspend fun deleteShortStorageFile(uid: String, shortId: String) {
        try {
            storage.reference
                .child("$SHORTS_STORAGE_PATH/$uid/$shortId.mp4")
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

            val transformer = Transformer.Builder(context)
                .setLooper(Looper.getMainLooper())
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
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

    companion object {
        const val MAX_SHORT_DURATION_MS = 60_000L
        const val MAX_SHORT_SIZE_BYTES = 5L * 1024L * 1024L
        const val MAX_CAPTION_LENGTH = 220
        private const val LOG_TAG = "VideoRepository"
        private const val SHORTS_COLLECTION = "shorts"
        private const val SHORTS_STORAGE_PATH = "shorts"
        private const val TEMP_VIDEO_SUBDIR = "videos/LogeOn"
        private const val VIDEO_CONTENT_TYPE = "video/mp4"
        private const val TARGET_SHORT_SIDE_PX = 720
        private const val FIELD_AUTHOR_UID = "authorUid"
        private const val FIELD_CREATED_AT = "createdAt"
        private const val LOG_METADATA_ERROR = "Error reading video metadata"
        private const val LOG_UPLOAD_ERROR = "Error uploading short"
        private const val LOG_OBSERVE_SHORTS_ERROR = "Error observing user shorts"
        private const val LOG_DELETE_SHORT_ERROR = "Error deleting short"
        private const val LOG_DELETE_ALL_SHORTS_ERROR = "Error deleting all user shorts"
        private const val DEFAULT_COMPRESSION_ERROR = "Failed to compress video."
        private const val DEFAULT_UPLOAD_ERROR = "Failed to publish Short."
        private const val DEFAULT_OBSERVE_ERROR = "Failed to load Shorts."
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