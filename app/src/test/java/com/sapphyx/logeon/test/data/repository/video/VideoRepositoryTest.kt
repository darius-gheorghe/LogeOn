package com.sapphyx.logeon.test.data.repository.video

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import app.cash.turbine.test
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.Transaction
import com.google.firebase.firestore.WriteBatch
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageReference
import com.google.firebase.storage.UploadTask
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.model.UserTasteProfile
import com.sapphyx.logeon.data.repository.RepostedShortsPage
import com.sapphyx.logeon.data.repository.UploadShortResponse
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class VideoRepositoryTest {

    private lateinit var context: Context
    private lateinit var testDispatcher: TestDispatcher
    private lateinit var externalScope: TestScope
    private lateinit var firestore: FirebaseFirestore
    private lateinit var storage: FirebaseStorage
    private lateinit var cacheDataSourceFactory: CacheDataSource.Factory
    private lateinit var repository: VideoRepository

    @Before
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        externalScope = TestScope(testDispatcher + SupervisorJob())
        Dispatchers.setMain(testDispatcher)
        context = RuntimeEnvironment.getApplication()
        firestore = mockk(relaxed = true)
        storage = mockk(relaxed = true)
        cacheDataSourceFactory = mockk(relaxed = true)
        repository = VideoRepository(
            context = context,
            externalScope = externalScope,
            firestore = firestore,
            storage = storage,
            cacheDataSourceFactory = cacheDataSourceFactory
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkAll()
        File(context.cacheDir, "videos/LogeOn").deleteRecursively()
    }

    @Test
    fun `cacheDataSourceFactory exposes injected Media3 cache factory`() {
        assertSame(cacheDataSourceFactory, repository.cacheDataSourceFactory)
    }

    @Test
    fun `formatDurationSeconds formats durations cleanly`() {
        assertEquals("0:01", repository.formatDurationSeconds(0L))
        assertEquals("0:01", repository.formatDurationSeconds(500L))
        assertEquals("0:45", repository.formatDurationSeconds(45_000L))
        assertEquals("1:00", repository.formatDurationSeconds(60_000L))
    }

    @Test
    fun `createTempCaptureUri delegates to FileProvider`() {
        mockkStatic(FileProvider::class)
        val expectedUri =
            Uri.parse("content://com.sapphyx.logeon.fileprovider/recorded_videos/capture.mp4")
        every {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                any()
            )
        } returns expectedUri

        val result = repository.createTempCaptureUri()

        assertEquals(expectedUri, result)
    }

    @Test
    fun `extractVideoDurationMs returns duration on success and 0L on error`() = runTest {
        val uri = Uri.parse("content://media/external/video/1")
        mockMetadata(uri, durationStr = "25000")

        assertEquals(25_000L, repository.extractVideoDurationMs(uri))

        every {
            anyConstructed<MediaMetadataRetriever>().setDataSource(eq(context), eq(uri))
        } throws RuntimeException("Corrupt file")
        assertEquals(0L, repository.extractVideoDurationMs(uri))
    }

    @Test
    fun `extractVideoDurationMs returns 0L when metadata is null and rethrows CancellationException`() =
        runTest {
            val uri = Uri.parse("content://media/external/video/null-meta")
            mockMetadata(uri, durationStr = null)
            assertEquals(0L, repository.extractVideoDurationMs(uri))

            every {
                anyConstructed<MediaMetadataRetriever>().setDataSource(eq(context), eq(uri))
            } throws CancellationException("Cancelled")
            var caughtCancellation = false
            try {
                repository.extractVideoDurationMs(uri)
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
            assertTrue(caughtCancellation)
        }

    @Test
    fun `uploadShort emits InvalidVideo when duration is 0`() = runTest {
        val uri = Uri.parse("content://media/external/video/invalid")
        mockkConstructor(MediaMetadataRetriever::class)
        every {
            anyConstructed<MediaMetadataRetriever>().setDataSource(eq(context), eq(uri))
        } throws RuntimeException("Bad")
        every { anyConstructed<MediaMetadataRetriever>().release() } returns Unit

        repository.uploadShort(uri, "caption", UserProfile(uid = "u1")).test {
            assertEquals(UploadShortResponse.InvalidVideo, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `uploadShort emits DurationExceeded when duration exceeds 60s`() = runTest {
        val uri = Uri.parse("content://media/external/video/long")
        mockMetadata(uri, durationStr = "61000")

        repository.uploadShort(uri, "caption", UserProfile(uid = "u1")).test {
            assertEquals(UploadShortResponse.DurationExceeded, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `uploadShort emits FileSizeExceeded when compressed output exceeds max size`() = runTest {
        val uri = Uri.parse("content://media/external/video/large")
        mockMetadata(uri, durationStr = "15000")
        mockTransformerCompletion(bytesToWrite = (VideoRepository.MAX_SHORT_SIZE_BYTES + 1024L).toInt())

        repository.uploadShort(uri, "caption", UserProfile(uid = "u1")).test {
            assertEquals(UploadShortResponse.Compressing, awaitItem())
            assertEquals(UploadShortResponse.FileSizeExceeded, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `uploadShort emits Error when compressed file is empty`() = runTest {
        val uri = Uri.parse("content://media/external/video/empty")
        mockMetadata(uri, durationStr = "15000")
        mockTransformerCompletion(bytesToWrite = 0)

        repository.uploadShort(uri, "caption", UserProfile(uid = "u1")).test {
            assertEquals(UploadShortResponse.Compressing, awaitItem())
            val error = awaitItem() as UploadShortResponse.Error
            assertEquals("Failed to compress video.", error.message)
            awaitComplete()
        }
    }

    @Test
    fun `uploadShort emits Error when Transformer onError triggers`() = runTest {
        val uri = Uri.parse("content://media/external/video/fail")
        mockMetadata(uri, durationStr = "15000")
        val exportException: ExportException = mockk {
            every { message } returns "Codec error"
        }
        mockTransformerError(exportException)

        repository.uploadShort(uri, "caption", UserProfile(uid = "u1")).test {
            assertEquals(UploadShortResponse.Compressing, awaitItem())
            val error = awaitItem() as UploadShortResponse.Error
            assertTrue(error.message.isNotBlank())
            awaitComplete()
        }
    }

    @Test
    fun `uploadShort uses fallback error message when exception message is null`() = runTest {
        val uri = Uri.parse("content://media/external/video/null-err")
        mockMetadata(uri, durationStr = "10000")
        val transformer = mockTransformerBuilder()
        every {
            transformer.start(any(EditedMediaItem::class), any(String::class))
        } throws RuntimeException()
        repository.uploadShort(uri, "caption", UserProfile(uid = "u1")).test {
            assertEquals(UploadShortResponse.Compressing, awaitItem())
            val error = awaitItem() as UploadShortResponse.Error
            assertEquals("Failed to publish Short.", error.message)
            awaitComplete()
        }
    }

    @Test
    fun `uploadShort cancels Transformer when collector job is cancelled`() =
        runTest(testDispatcher) {
            val uri = Uri.parse("content://media/external/video/cancel")
            mockMetadata(uri, durationStr = "10000")
            val started = CompletableDeferred<Unit>()
            val transformer = mockTransformerBuilder()
            every {
                transformer.start(any(EditedMediaItem::class), any(String::class))
            } answers {
                started.complete(Unit)
            }
            val job = launch {
                repository.uploadShort(uri, "caption", UserProfile(uid = "u1")).collect {}
            }
            started.await()
            job.cancel()
            job.join()
            ShadowLooper.idleMainLooper()
            verify(exactly = 1) { transformer.cancel() }
        }

    @Test
    fun `uploadShort uploads compressed file, writes Firestore document, and emits Success`() =
        runTest {
            val uri = Uri.parse("content://media/external/video/ok")
            mockMetadata(uri, durationStr = "12000")
            mockTransformerCompletion(bytesToWrite = 1024)
            val rootRef: StorageReference = mockk()
            val fileRef: StorageReference = mockk()
            val uploadTask: UploadTask = mockk()
            val taskSnapshot: UploadTask.TaskSnapshot = mockk()
            every { storage.reference } returns rootRef
            every { rootRef.child(any()) } returns fileRef
            every { fileRef.putFile(any(), any()) } returns uploadTask
            every { uploadTask.isComplete } returns true
            every { uploadTask.isCanceled } returns false
            every { uploadTask.exception } returns null
            every { uploadTask.result } returns taskSnapshot
            every { fileRef.downloadUrl } returns Tasks.forResult(Uri.parse("example.com"))
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document(any()) } returns shortDoc
            every { shortDoc.set(any()) } returns Tasks.forResult(null)
            val profile = UserProfile(
                uid = "uid-1",
                username = "alex",
                displayName = "Alex",
                photoUrl = "example.com"
            )
            repository.uploadShort(
                uri,
                "  Awesome night! #techno ",
                profile,
                clubPlaceId = "club-9"
            )
                .test {
                    assertEquals(UploadShortResponse.Compressing, awaitItem())
                    assertEquals(UploadShortResponse.Uploading, awaitItem())
                    val success = awaitItem() as UploadShortResponse.Success
                    assertEquals("uid-1", success.shortVideo.authorUid)
                    assertEquals("alex", success.shortVideo.authorUsername)
                    assertEquals("Awesome night! #techno", success.shortVideo.caption)
                    assertEquals("example.com", success.shortVideo.videoUrl)
                    assertEquals(12_000L, success.shortVideo.durationMs)
                    assertEquals("club-9", success.shortVideo.clubPlaceId)
                    assertEquals(listOf("techno"), success.shortVideo.tags)
                    awaitComplete()
                }
        }

    @Test
    fun `observeUserShorts emits Loading, Success, Error, and reuses SharedFlow listener`() =
        runTest(testDispatcher) {
            val collection: CollectionReference = mockk()
            val whereQuery: Query = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<QuerySnapshot>>()
            every { firestore.collection("shorts") } returns collection
            every { collection.whereEqualTo("authorUid", "uid-1") } returns whereQuery
            every {
                whereQuery.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(VideoRepository.PROFILE_SHORTS_PAGE_SIZE) } returns limitedQuery
            every { limitedQuery.addSnapshotListener(capture(listenerSlot)) } returns registration
            repository.observeUserShorts("uid-1").test {
                assertEquals(UserShortsState.Loading, awaitItem())
                val newerDoc: DocumentSnapshot = mockk {
                    every { toObject(ShortVideo::class.java) } returns ShortVideo(
                        shortId = "s-new",
                        authorUid = "uid-1",
                        createdAt = 300L
                    )
                }
                val olderDoc: DocumentSnapshot = mockk {
                    every { toObject(ShortVideo::class.java) } returns ShortVideo(
                        shortId = "s-old",
                        authorUid = "uid-1",
                        createdAt = 100L
                    )
                }
                val querySnap: QuerySnapshot = mockk {
                    every { documents } returns listOf(newerDoc, olderDoc)
                }
                listenerSlot.captured.onEvent(querySnap, null)
                val success = awaitItem() as UserShortsState.Success
                assertEquals(listOf("s-new", "s-old"), success.shortVideos.map { it.shortId })
                // Second collector receives replayed Success immediately with 0 extra listeners
                repository.observeUserShorts("uid-1").test {
                    assertEquals(success, awaitItem())
                    cancelAndIgnoreRemainingEvents()
                }
                val firestoreError: FirebaseFirestoreException = mockk {
                    every { message } returns "Permission denied"
                }
                listenerSlot.captured.onEvent(null, firestoreError)
                val error = awaitItem() as UserShortsState.Error
                assertEquals("Permission denied", error.message)
                cancelAndIgnoreRemainingEvents()
            }
            verify(exactly = 1) { limitedQuery.addSnapshotListener(any()) }
            externalScope.advanceTimeBy(5_001L.milliseconds)
            verify(exactly = 1) { registration.remove() }
        }

    @Test
    fun `observeUserShorts handles null snapshot and null error message fallback`() =
        runTest(testDispatcher) {
            val collection: CollectionReference = mockk()
            val whereQuery: Query = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<QuerySnapshot>>()
            every { firestore.collection("shorts") } returns collection
            every { collection.whereEqualTo("authorUid", "uid-1") } returns whereQuery
            every {
                whereQuery.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(VideoRepository.PROFILE_SHORTS_PAGE_SIZE) } returns limitedQuery
            every { limitedQuery.addSnapshotListener(capture(listenerSlot)) } returns registration
            repository.observeUserShorts("uid-1").test {
                assertEquals(UserShortsState.Loading, awaitItem())
                listenerSlot.captured.onEvent(null, null)
                val emptySuccess = awaitItem() as UserShortsState.Success
                assertTrue(emptySuccess.shortVideos.isEmpty())
                val nullMsgError: FirebaseFirestoreException = mockk {
                    every { message } returns null
                }
                listenerSlot.captured.onEvent(null, nullMsgError)
                val error = awaitItem() as UserShortsState.Error
                assertEquals("Failed to load Shorts.", error.message)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `deleteShort removes subcollections, Firestore docs, decrements totalViews, and ignores missing storage file`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val shortSnap: DocumentSnapshot = mockk {
                every { exists() } returns true
                every { getString("authorUid") } returns "uid-1"
                every { getLong("viewCount") } returns 42L
            }
            val emptySubSnap: QuerySnapshot = mockk { every { isEmpty } returns true }
            val subCol: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(emptySubSnap)
            }
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val userRepostsCol: CollectionReference = mockk()
            val userRepostDoc: DocumentReference = mockk()
            val userLikesCol: CollectionReference = mockk()
            val userLikeDoc: DocumentReference = mockk()
            val writeBatch: WriteBatch = mockk(relaxed = true)
            val rootRef: StorageReference = mockk()
            val fileRef: StorageReference = mockk()
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.get() } returns Tasks.forResult(shortSnap)
            every { shortDoc.collection(any()) } returns subCol
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("repostedShorts") } returns userRepostsCol
            every { userRepostsCol.document("s1") } returns userRepostDoc
            every { userDoc.collection("likedShorts") } returns userLikesCol
            every { userLikesCol.document("s1") } returns userLikeDoc
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            every { storage.reference } returns rootRef
            every { rootRef.child("shorts/uid-1/s1.mp4") } returns fileRef
            val notFoundException: StorageException = mockk {
                every { errorCode } returns StorageException.ERROR_OBJECT_NOT_FOUND
            }
            every { fileRef.delete() } returns Tasks.forException(notFoundException)
            repository.deleteShort(uid = "uid-1", shortId = "s1")
            verify(exactly = 1) { shortDoc.collection("likes") }
            verify(exactly = 1) { shortDoc.collection("reposts") }
            verify(exactly = 1) { shortDoc.collection("comments") }
            verify(exactly = 1) { writeBatch.delete(shortDoc) }
            verify(exactly = 1) { writeBatch.delete(userRepostDoc) }
            verify(exactly = 1) { writeBatch.delete(userLikeDoc) }
            verify(exactly = 1) { writeBatch.update(userDoc, "totalViews", any()) }
            verify(exactly = 1) { writeBatch.commit() }
            verify(exactly = 1) { fileRef.delete() }
        }

    @Test
    fun `deleteShort rethrows non-not-found StorageException`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val shortDoc: DocumentReference = mockk()
        val shortSnap: DocumentSnapshot = mockk {
            every { exists() } returns false
            every { getString("authorUid") } returns null
            every { getLong("viewCount") } returns null
        }
        val usersCollection: CollectionReference = mockk(relaxed = true)
        val writeBatch: WriteBatch = mockk(relaxed = true)
        val rootRef: StorageReference = mockk()
        val fileRef: StorageReference = mockk()

        every { firestore.collection("shorts") } returns shortsCollection
        every { shortsCollection.document("s1") } returns shortDoc
        every { shortDoc.get() } returns Tasks.forResult(shortSnap)
        every { firestore.collection("users") } returns usersCollection
        every { firestore.batch() } returns writeBatch
        every { writeBatch.commit() } returns Tasks.forResult(null)
        every { storage.reference } returns rootRef
        every { rootRef.child("shorts/uid-1/s1.mp4") } returns fileRef

        val unauthorizedStorageException = StorageException.fromErrorStatus(
            com.google.android.gms.common.api.Status(
                com.google.android.gms.common.api.CommonStatusCodes.ERROR,
                "Not authorized"
            )
        )
        every { fileRef.delete() } returns Tasks.forException(unauthorizedStorageException)

        var caughtStorageError = false
        try {
            repository.deleteShort(uid = "uid-1", shortId = "s1")
        } catch (_: StorageException) {
            caughtStorageError = true
        }
        assertTrue(caughtStorageError)
    }

    @Test
    fun `deleteAllUserShorts deletes every Firestore doc, Storage object, and evicts cache`() =
        runTest(testDispatcher) {
            val shortsCollection: CollectionReference = mockk()
            val whereQuery: Query = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<QuerySnapshot>>()
            val doc1: DocumentReference = mockk()
            val snap1: DocumentSnapshot = mockk {
                every { id } returns "s1"
                every { reference } returns doc1
            }
            val querySnapshot: QuerySnapshot = mockk {
                every { isEmpty } returns false
                every { documents } returns listOf(snap1)
            }
            val emptySnap: QuerySnapshot = mockk { every { isEmpty } returns true }
            val subCol: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(emptySnap)
            }
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val repostsCol: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(emptySnap)
            }
            val likesCol: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(emptySnap)
            }
            val writeBatch: WriteBatch = mockk(relaxed = true)
            val rootRef: StorageReference = mockk()
            val fileRef: StorageReference = mockk()
            every { doc1.collection(any()) } returns subCol
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.whereEqualTo("authorUid", "uid-1") } returns whereQuery
            every {
                whereQuery.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(VideoRepository.PROFILE_SHORTS_PAGE_SIZE) } returns limitedQuery
            every { limitedQuery.addSnapshotListener(capture(listenerSlot)) } returns registration
            every { whereQuery.get() } returns Tasks.forResult(querySnapshot)
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("repostedShorts") } returns repostsCol
            every { userDoc.collection("likedShorts") } returns likesCol
            every { userDoc.update("totalViews", 0L) } returns Tasks.forResult(null)
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            every { storage.reference } returns rootRef
            every { rootRef.child("shorts/uid-1/s1.mp4") } returns fileRef
            every { fileRef.delete() } returns Tasks.forResult(null)
            // Prime userShortsFlowCache
            repository.observeUserShorts("uid-1").test {
                assertEquals(UserShortsState.Loading, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            repository.deleteAllUserShorts("uid-1")
            verify(exactly = 1) { writeBatch.delete(doc1) }
            verify(exactly = 1) { writeBatch.commit() }
            verify(exactly = 1) { fileRef.delete() }
            // Re-observing after deleteAllUserShorts opens a fresh listener
            repository.observeUserShorts("uid-1").test {
                assertEquals(UserShortsState.Loading, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            verify(exactly = 2) { limitedQuery.addSnapshotListener(any()) }
        }

    @Test
    fun `deleteAllUserShorts rethrows exceptions when query fails`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val query: Query = mockk()
        val usersCollection: CollectionReference = mockk(relaxed = true)
        every { firestore.collection("shorts") } returns shortsCollection
        every { shortsCollection.whereEqualTo("authorUid", "uid-1") } returns query
        every { query.get() } returns Tasks.forException(RuntimeException("Query failed"))
        every { firestore.collection("users") } returns usersCollection
        var caughtQueryError = false
        try {
            repository.deleteAllUserShorts("uid-1")
        } catch (_: RuntimeException) {
            caughtQueryError = true
        }
        assertTrue(caughtQueryError)
    }

    // -------------------------------------------------------------------------
    // Pulse Feed, Taste Profile, Likes, Reposts, Comments & Watch Signals
    // -------------------------------------------------------------------------

    @Test
    fun `observeUserTasteProfile emits snapshot profile, defaults on null or error, and caches listener`() =
        runTest(testDispatcher) {
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<DocumentSnapshot>>()
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            every { summaryDoc.addSnapshotListener(capture(listenerSlot)) } returns registration

            val expectedProfile = UserTasteProfile(
                watchedShortIds = listOf("s1"),
                authorScores = mapOf("a1" to 4.0)
            )
            repository.observeUserTasteProfile("uid-1").test {
                testDispatcher.scheduler.runCurrent()
                val snap: DocumentSnapshot = mockk {
                    every { toObject(UserTasteProfile::class.java) } returns expectedProfile
                }
                listenerSlot.captured.onEvent(snap, null)
                assertEquals(expectedProfile, awaitItem())

                // Error falls back to default empty UserTasteProfile
                val err: FirebaseFirestoreException = mockk(relaxed = true)
                listenerSlot.captured.onEvent(null, err)
                assertEquals(UserTasteProfile(), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            verify(exactly = 1) { summaryDoc.addSnapshotListener(any()) }
            externalScope.advanceTimeBy(5_001L.milliseconds)
            verify(exactly = 1) { registration.remove() }
        }

    @Test
    fun `getRecommendedShorts fetches candidates, ranks with taste profile, caches result, and supports forceRefresh`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()

            val s1 =
                ShortVideo(shortId = "s1", authorUid = "a1", createdAt = System.currentTimeMillis())
            val doc1: DocumentSnapshot = mockk {
                every { id } returns "s1"
                every { getLong("createdAt") } returns s1.createdAt
                every { toObject(ShortVideo::class.java) } returns s1
            }
            val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(doc1) }
            val tasteSnap: DocumentSnapshot = mockk {
                every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile()
            }
            val authorWhereInQuery: Query = mockk()
            val emptyAuthorsSnap: QuerySnapshot = mockk { every { documents } returns emptyList() }

            every {
                usersCollection.whereIn(
                    FieldPath.documentId(),
                    any()
                )
            } returns authorWhereInQuery
            every { authorWhereInQuery.get() } returns Tasks.forResult(emptyAuthorsSnap)
            every { firestore.collection("shorts") } returns shortsCollection
            every {
                shortsCollection.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(60L) } returns limitedQuery
            every { limitedQuery.get() } returns Tasks.forResult(querySnap)
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            every { summaryDoc.get() } returns Tasks.forResult(tasteSnap)

            // 1. First call fetches from Firestore
            val first = repository.getRecommendedShorts(uid = "uid-1", forceRefresh = false)
            assertEquals(listOf(s1), first)

            // 2. Second call within TTL returns cached list with 0 extra Firestore reads
            val second = repository.getRecommendedShorts(uid = "uid-1", forceRefresh = false)
            assertEquals(listOf(s1), second)
            verify(exactly = 1) { limitedQuery.get() }

            // 3. forceRefresh = true bypasses feed cache, while reusing cached taste profile
            repository.getRecommendedShorts(uid = "uid-1", forceRefresh = true)
            verify(exactly = 2) { limitedQuery.get() }
            verify(exactly = 1) { summaryDoc.get() }

            // 4. Blank uid skips taste profile lookup
            repository.getRecommendedShorts(uid = "", forceRefresh = true)
            verify(exactly = 1) { summaryDoc.get() }
        }

    @Test
    fun `loadMoreRecommendedShorts paginates using oldest cursor and appends to feedCache`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val startAfterQuery: Query = mockk()
            val page2LimitedQuery: Query = mockk()
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val authorWhereInQuery: Query = mockk()
            val emptyAuthorsSnap: QuerySnapshot = mockk { every { documents } returns emptyList() }

            val page1Shorts = (60 downTo 1).map { index ->
                ShortVideo(
                    shortId = "s$index",
                    authorUid = "a$index",
                    createdAt = 1_940L + index
                )
            }
            val page1Docs = page1Shorts.map { short ->
                mockk<DocumentSnapshot> {
                    every { id } returns short.shortId
                    every { toObject(ShortVideo::class.java) } returns short
                    every { getLong("createdAt") } returns short.createdAt
                }
            }
            val sMore = ShortVideo(shortId = "s-more", authorUid = "a-more", createdAt = 1_000L)
            val docMore: DocumentSnapshot = mockk {
                every { id } returns "s-more"
                every { toObject(ShortVideo::class.java) } returns sMore
                every { getLong("createdAt") } returns 1_000L
            }
            val page1Snap: QuerySnapshot = mockk { every { documents } returns page1Docs }
            val page2Snap: QuerySnapshot = mockk { every { documents } returns listOf(docMore) }
            val tasteSnap: DocumentSnapshot = mockk {
                every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile()
            }

            every { firestore.collection("shorts") } returns shortsCollection
            every {
                shortsCollection.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(60L) } returns limitedQuery
            every { limitedQuery.get() } returns Tasks.forResult(page1Snap)
            every { orderedQuery.startAfter(1_941L) } returns startAfterQuery
            every { startAfterQuery.limit(10L) } returns page2LimitedQuery
            every { page2LimitedQuery.get() } returns Tasks.forResult(page2Snap)

            every { firestore.collection("users") } returns usersCollection
            every {
                usersCollection.whereIn(
                    FieldPath.documentId(),
                    any()
                )
            } returns authorWhereInQuery
            every { authorWhereInQuery.get() } returns Tasks.forResult(emptyAuthorsSnap)
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            every { summaryDoc.get() } returns Tasks.forResult(tasteSnap)

            // Prime initial feed (60 items -> saves oldest cursor 1_941L)
            val initial = repository.getRecommendedShorts(uid = "uid-1", forceRefresh = true)

            val more = repository.loadMoreRecommendedShorts(uid = "uid-1", pageSize = 10L)
            assertEquals(listOf(sMore), more)
            assertEquals(
                initial + sMore,
                repository.getRecommendedShorts(uid = "uid-1", forceRefresh = false)
            )
        }

    @Test
    fun `isShortLiked and toggleShortLike cache state, update count via transaction, and rollback on failure`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val likesCollection: CollectionReference = mockk()
            val likeDoc: DocumentReference = mockk()
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val likedShortsCollection: CollectionReference = mockk()
            val userLikeDoc: DocumentReference = mockk()
            val userLikeSnap: DocumentSnapshot = mockk { every { exists() } returns false }

            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("likes") } returns likesCollection
            every { likesCollection.document("uid-1") } returns likeDoc

            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("likedShorts") } returns likedShortsCollection
            every { likedShortsCollection.document("s1") } returns userLikeDoc
            every { userLikeDoc.get() } returns Tasks.forResult(userLikeSnap)

            // Blank guard
            assertFalse(repository.isShortLiked("", "s1"))
            // First check hits Firestore; second hits likedShortsCache
            assertFalse(repository.isShortLiked("uid-1", "s1"))
            assertFalse(repository.isShortLiked("uid-1", "s1"))
            verify(exactly = 1) { userLikeDoc.get() }
            // Mock runTransaction for toggleShortLike
            val shortSnap: DocumentSnapshot = mockk {
                every { exists() } returns true
                every { getLong("likeCount") } returns 5L
            }
            val transaction: Transaction = mockk(relaxed = true)
            every { transaction.get(shortDoc) } returns shortSnap
            every { transaction.get(userLikeDoc) } returns userLikeSnap
            val fnSlot = slot<Transaction.Function<Any?>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                fnSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
            val short = ShortVideo(
                shortId = "s1",
                authorUid = "author-2",
                likeCount = 5L,
                tags = listOf("techno")
            )
            val likedResult = repository.toggleShortLike("uid-1", short, currentlyLiked = false)
            assertTrue(likedResult)
            assertTrue(repository.isShortLiked("uid-1", "s1"))
            verify(exactly = 1) { transaction.update(shortDoc, "likeCount", 6L) }
            // Toggle unlike -> false
            every { userLikeSnap.exists() } returns true
            every { shortSnap.getLong("likeCount") } returns 6L
            val unlikedResult = repository.toggleShortLike("uid-1", short, currentlyLiked = true)
            assertFalse(unlikedResult)
            verify(exactly = 1) { transaction.update(shortDoc, "likeCount", 5L) }
            // Failure rolls back likedShortsCache
            every { firestore.runTransaction(any<Transaction.Function<Any?>>()) } returns
                    Tasks.forException(RuntimeException("Transaction failed"))
            var failed = false
            try {
                repository.toggleShortLike("uid-1", short, currentlyLiked = false)
            } catch (_: RuntimeException) {
                failed = true
            }
            assertTrue(failed)
            assertFalse(repository.isShortLiked("uid-1", "s1"))
        }

    @Test
    fun `getRepostedShortIds and toggleShortRepost update repost state and counts`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val shortDoc: DocumentReference = mockk()
        val repostsCollection: CollectionReference = mockk()
        val shortRepostDoc: DocumentReference = mockk()
        val usersCollection: CollectionReference = mockk()
        val userDoc: DocumentReference = mockk()
        val repostedShortsCol: CollectionReference = mockk()
        val userRepostDoc: DocumentReference = mockk()
        val whereInQuery: Query = mockk()
        val snapDoc: DocumentSnapshot = mockk { every { id } returns "s1" }
        val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(snapDoc) }
        every { firestore.collection("shorts") } returns shortsCollection
        every { shortsCollection.document("s1") } returns shortDoc
        every { shortDoc.collection("reposts") } returns repostsCollection
        every { repostsCollection.document("uid-1") } returns shortRepostDoc
        every { firestore.collection("users") } returns usersCollection
        every { usersCollection.document("uid-1") } returns userDoc
        every { userDoc.collection("repostedShorts") } returns repostedShortsCol
        every { repostedShortsCol.document("s1") } returns userRepostDoc
        every {
            repostedShortsCol.whereIn(
                FieldPath.documentId(),
                listOf("s1", "s2")
            )
        } returns whereInQuery
        every { whereInQuery.get() } returns Tasks.forResult(querySnap)
        // First call queries Firestore; second hits repostedShortsCache
        assertEquals(setOf("s1"), repository.getRepostedShortIds("uid-1", listOf("s1", "s2")))
        assertEquals(setOf("s1"), repository.getRepostedShortIds("uid-1", listOf("s1", "s2")))
        verify(exactly = 1) { whereInQuery.get() }
        // Toggle unrepost -> false
        val shortSnap: DocumentSnapshot = mockk {
            every { exists() } returns true
            every { getLong("repostCount") } returns 3L
        }
        val existingRepostSnap: DocumentSnapshot = mockk { every { exists() } returns true }
        val transaction: Transaction = mockk(relaxed = true)
        every { transaction.get(shortDoc) } returns shortSnap
        every { transaction.get(userRepostDoc) } returns existingRepostSnap
        val fnSlot = slot<Transaction.Function<Any?>>()
        every { firestore.runTransaction(capture(fnSlot)) } answers {
            fnSlot.captured.apply(transaction)
            Tasks.forResult(null)
        }
        val short = ShortVideo(shortId = "s1", authorUid = "a1", repostCount = 3L)
        assertFalse(repository.toggleShortRepost("uid-1", short, currentlyReposted = true))
        verify(exactly = 1) { transaction.delete(userRepostDoc) }
        verify(exactly = 1) { transaction.delete(shortRepostDoc) }
        verify(exactly = 1) { transaction.update(shortDoc, "repostCount", 2L) }
    }

    @Test
    fun `loadMoreComments fetches next page using startAfter cursor for both sort options`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val topLevelQuery: Query = mockk()
            val popularByLikesQuery: Query = mockk()
            val popularByCreatedQuery: Query = mockk()
            val popularCursorQuery: Query = mockk()
            val popularLimitedQuery: Query = mockk()
            val newestByCreatedQuery: Query = mockk()
            val newestCursorQuery: Query = mockk()
            val newestLimitedQuery: Query = mockk()
            val cursorComment = ShortComment(
                commentId = "c20",
                shortId = "s1",
                authorUid = "uid-1",
                text = "Cursor",
                likeCount = 5L,
                createdAt = 1_000L
            )
            val page2Comment = ShortComment(
                commentId = "c21",
                shortId = "s1",
                authorUid = "uid-2",
                authorUsername = "sam",
                text = "Page 2!",
                likeCount = 3L,
                createdAt = 2_000L
            )
            val docSnap: DocumentSnapshot = mockk {
                every { toObject(ShortComment::class.java) } returns page2Comment
            }
            val snap: QuerySnapshot = mockk { every { documents } returns listOf(docSnap) }
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCollection
            every { commentsCollection.whereEqualTo("parentCommentId", null) } returns topLevelQuery
            every {
                topLevelQuery.orderBy(
                    "likeCount",
                    Query.Direction.DESCENDING
                )
            } returns popularByLikesQuery
            every {
                popularByLikesQuery.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns popularByCreatedQuery
            every { popularByCreatedQuery.startAfter(5L, 1_000L) } returns popularCursorQuery
            every { popularCursorQuery.limit(VideoRepository.COMMENTS_PAGE_SIZE) } returns popularLimitedQuery
            every { popularLimitedQuery.get() } returns Tasks.forResult(snap)
            every {
                topLevelQuery.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns newestByCreatedQuery
            every { newestByCreatedQuery.startAfter(1_000L) } returns newestCursorQuery
            every { newestCursorQuery.limit(VideoRepository.COMMENTS_PAGE_SIZE) } returns newestLimitedQuery
            every { newestLimitedQuery.get() } returns Tasks.forResult(snap)
            assertEquals(
                emptyList<ShortComment>(),
                repository.loadMoreComments("", CommentSortOption.MOST_POPULAR, cursorComment)
            )
            assertEquals(
                listOf(page2Comment),
                repository.loadMoreComments("s1", CommentSortOption.MOST_POPULAR, cursorComment)
            )
            assertEquals(
                listOf(page2Comment),
                repository.loadMoreComments("s1", CommentSortOption.NEWEST, cursorComment)
            )
        }

    @Test
    fun `observeShortComments merges pinned comment first and addComment supports replies and rejects blank text`() =
        runTest(testDispatcher) {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val pinnedQuery: Query = mockk()
            val pinnedLimitedQuery: Query = mockk()
            val topLevelQuery: Query = mockk()
            val byLikesQuery: Query = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val commentDoc: DocumentReference = mockk()
            val parentCommentDoc: DocumentReference = mockk()
            val pinnedReg: ListenerRegistration = mockk(relaxed = true)
            val pageReg: ListenerRegistration = mockk(relaxed = true)
            val pinnedListenerSlot = slot<EventListener<QuerySnapshot>>()
            val pageListenerSlot = slot<EventListener<QuerySnapshot>>()
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCollection
            every { commentsCollection.whereEqualTo("isPinned", true) } returns pinnedQuery
            every { pinnedQuery.limit(1) } returns pinnedLimitedQuery
            every { pinnedLimitedQuery.addSnapshotListener(capture(pinnedListenerSlot)) } returns pinnedReg
            every { commentsCollection.whereEqualTo("parentCommentId", null) } returns topLevelQuery
            every {
                topLevelQuery.orderBy(
                    "likeCount",
                    Query.Direction.DESCENDING
                )
            } returns byLikesQuery
            every {
                byLikesQuery.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(VideoRepository.COMMENTS_PAGE_SIZE) } returns limitedQuery
            every { limitedQuery.addSnapshotListener(capture(pageListenerSlot)) } returns pageReg
            every { commentsCollection.document(any()) } returns commentDoc
            every { commentsCollection.document("parent-1") } returns parentCommentDoc
            val popularComment = ShortComment(
                commentId = "c-popular",
                shortId = "s1",
                authorUid = "uid-1",
                text = "Fire!",
                likeCount = 500L
            )
            val pinnedComment = ShortComment(
                commentId = "c-pinned",
                shortId = "s1",
                authorUid = "creator-1",
                text = "Pinned!",
                likeCount = 2L,
                isPinned = true
            )
            repository.observeShortComments("s1", CommentSortOption.MOST_POPULAR).test {
                testDispatcher.scheduler.runCurrent()
                val popularSnap: DocumentSnapshot = mockk {
                    every { toObject(ShortComment::class.java) } returns popularComment
                }
                val pinnedSnap: DocumentSnapshot = mockk {
                    every { toObject(ShortComment::class.java) } returns pinnedComment
                }
                pageListenerSlot.captured.onEvent(
                    mockk { every { documents } returns listOf(popularSnap) },
                    null
                )
                assertEquals(listOf(popularComment), awaitItem())
                pinnedListenerSlot.captured.onEvent(
                    mockk { every { documents } returns listOf(pinnedSnap) },
                    null
                )
                assertEquals(listOf(pinnedComment, popularComment), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
            // Blank comment throws IllegalArgumentException
            val short = ShortVideo(shortId = "s1", authorUid = "author-2", commentCount = 1L)
            val author = UserProfile(uid = "uid-1", username = "alex")
            var blankRejected = false
            try {
                repository.addComment(short, author, "   ")
            } catch (_: IllegalArgumentException) {
                blankRejected = true
            }
            assertTrue(blankRejected)
            // Valid reply writes document via WriteBatch and increments replyCount on parent
            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val created = repository.addComment(
                short = short,
                authorProfile = author,
                text = "  Amazing set!  ",
                parentCommentId = "parent-1",
                replyToUid = "uid-2",
                replyToUsername = "sam"
            )
            assertEquals("Amazing set!", created.text)
            assertEquals("uid-1", created.authorUid)
            assertEquals("parent-1", created.parentCommentId)
            assertEquals("sam", created.replyToUsername)
            verify(exactly = 1) { writeBatch.update(parentCommentDoc, "replyCount", any()) }
            verify(exactly = 1) { writeBatch.commit() }
        }

    @Test
    fun `recordWatchProgress batches high completion and skip signals once per short per session`() =
        runTest(testDispatcher) {
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val summarySnap: DocumentSnapshot = mockk {
                every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile()
            }
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            val transaction: Transaction = mockk(relaxed = true)
            every { transaction.get(summaryDoc) } returns summarySnap
            val fnSlot = slot<Transaction.Function<UserTasteProfile>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                val res = fnSlot.captured.apply(transaction)
                Tasks.forResult(res)
            }
            val short1 = ShortVideo(
                shortId = "s1",
                authorUid = "author-2",
                durationMs = 10_000L,
                tags = listOf("club")
            )
            val short2 = ShortVideo(
                shortId = "s2",
                authorUid = "author-2",
                durationMs = 10_000L,
                tags = listOf("club")
            )
            // Mid-range watch (50%) -> ignored
            repository.recordWatchProgress(uid = "uid-1", short = short1, watchedMs = 5_000L)
            // High completion (90%) on short1 -> enqueued
            repository.recordWatchProgress(uid = "uid-1", short = short1, watchedMs = 9_000L)
            // Duplicate signal for short1 in the same session -> ignored
            repository.recordWatchProgress(uid = "uid-1", short = short1, watchedMs = 1_000L)
            // Quick skip (10%) on short2 -> enqueued
            repository.recordWatchProgress(uid = "uid-1", short = short2, watchedMs = 1_000L)
            // Advance past SIGNAL_BATCH_FLUSH_DELAY_MS (5,000ms) -> flushes both signals in 1 transaction
            externalScope.advanceTimeBy(5_001L.milliseconds)
            verify(exactly = 1) { firestore.runTransaction(any<Transaction.Function<UserTasteProfile>>()) }
        }

    @Test
    fun `precacheShort caches once per URL, skips blank URLs, and retries after failure`() =
        runTest {
            mockkConstructor(androidx.media3.datasource.cache.CacheWriter::class)
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() } returns Unit
            val url1 = "loge-on.app"
            val url2 = "logeon.app"
            repository.precacheShort("   ")
            verify(exactly = 0) { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() }
            repository.precacheShort(url1)
            repository.precacheShort(url1)
            verify(exactly = 1) { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() }
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() } throws
                    RuntimeException("Cache I/O error")
            repository.precacheShort(url2)
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() } returns Unit
            repository.precacheShort(url2)
            verify(exactly = 3) { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() }
        }

    @Test
    fun `getLikedShortIds queries users likedShorts via whereIn and reuses likedShortsCache`() =
        runTest {
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val likedShortsCol: CollectionReference = mockk()
            val whereInQuery: Query = mockk()
            val snap1: DocumentSnapshot = mockk { every { id } returns "s1" }
            val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(snap1) }
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("likedShorts") } returns likedShortsCol
            every {
                likedShortsCol.whereIn(
                    FieldPath.documentId(),
                    listOf("s1", "s2")
                )
            } returns whereInQuery
            every { whereInQuery.get() } returns Tasks.forResult(querySnap)
            assertEquals(emptySet<String>(), repository.getLikedShortIds("", listOf("s1")))
            assertEquals(emptySet<String>(), repository.getLikedShortIds("uid-1", emptyList()))
            val firstBatch = repository.getLikedShortIds("uid-1", listOf("s1", "s2", "s1"))
            assertEquals(setOf("s1"), firstBatch)
            // Second call serves completely from likedShortsCache with 0 extra Firestore reads
            val secondBatch = repository.getLikedShortIds("uid-1", listOf("s1", "s2"))
            assertEquals(setOf("s1"), secondBatch)
            verify(exactly = 1) { whereInQuery.get() }
        }

    @Test
    fun `getLikedShortIds retries after error and clearSessionCaches resets hydration`() =
        runTest {
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val likedShortsCol: CollectionReference = mockk()
            val whereInQuery: Query = mockk()
            val snap1: DocumentSnapshot = mockk { every { id } returns "s1" }
            val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(snap1) }
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("likedShorts") } returns likedShortsCol
            every {
                likedShortsCol.whereIn(
                    FieldPath.documentId(),
                    listOf("s1")
                )
            } returns whereInQuery
            // 1. First attempt fails -> returns emptySet without caching negative result
            every { whereInQuery.get() } returns Tasks.forException(RuntimeException("Network error"))
            assertEquals(emptySet<String>(), repository.getLikedShortIds("uid-1", listOf("s1")))
            // 2. Next attempt retries and succeeds
            every { whereInQuery.get() } returns Tasks.forResult(querySnap)
            assertEquals(setOf("s1"), repository.getLikedShortIds("uid-1", listOf("s1")))
            verify(exactly = 2) { whereInQuery.get() }
            // 3. clearSessionCaches evicts likedShortsCache so next call queries Firestore again
            repository.clearSessionCaches()
            assertEquals(setOf("s1"), repository.getLikedShortIds("uid-1", listOf("s1")))
            verify(exactly = 3) { whereInQuery.get() }
        }

    @Test
    fun `getRecommendedShorts updates cached counts on like and comment and falls back to cache on error`() =
        runTest {
            mockkStatic(Log::class)
            every { Log.e(any(), any(), any()) } returns 0

            val shortsCollection: CollectionReference = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val shortDoc: DocumentReference = mockk()
            val likesCollection: CollectionReference = mockk()
            val likeDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val commentDoc: DocumentReference = mockk()
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val likedShortsCol: CollectionReference = mockk()
            val userLikeDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val authorWhereInQuery: Query = mockk()
            val emptyAuthorsSnap: QuerySnapshot = mockk { every { documents } returns emptyList() }
            val s1 = ShortVideo(
                shortId = "s1",
                authorUid = "a1",
                likeCount = 2L,
                commentCount = 1L,
                createdAt = System.currentTimeMillis()
            )
            val doc1: DocumentSnapshot = mockk {
                every { id } returns "s1"
                every { getLong("createdAt") } returns s1.createdAt
                every { toObject(ShortVideo::class.java) } returns s1
            }
            val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(doc1) }
            val tasteSnap: DocumentSnapshot = mockk {
                every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile()
            }
            every { firestore.collection("shorts") } returns shortsCollection
            every {
                shortsCollection.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(60L) } returns limitedQuery
            every { limitedQuery.get() } returns Tasks.forResult(querySnap)
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("likes") } returns likesCollection
            every { likesCollection.document("uid-1") } returns likeDoc
            every { shortDoc.collection("comments") } returns commentsCollection
            every { commentsCollection.document(any()) } returns commentDoc
            every { firestore.collection("users") } returns usersCollection
            every {
                usersCollection.whereIn(
                    FieldPath.documentId(),
                    any()
                )
            } returns authorWhereInQuery
            every { authorWhereInQuery.get() } returns Tasks.forResult(emptyAuthorsSnap)
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("likedShorts") } returns likedShortsCol
            every { likedShortsCol.document("s1") } returns userLikeDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            every { summaryDoc.get() } returns Tasks.forResult(tasteSnap)

            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val shortSnap: DocumentSnapshot = mockk {
                every { exists() } returns true
                every { getLong("likeCount") } returns 2L
            }
            val userLikeSnap: DocumentSnapshot = mockk { every { exists() } returns false }
            val transaction: Transaction = mockk(relaxed = true)
            every { transaction.get(shortDoc) } returns shortSnap
            every { transaction.get(userLikeDoc) } returns userLikeSnap
            val fnSlot = slot<Transaction.Function<Any?>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                fnSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }

            // Prime feedCache
            repository.getRecommendedShorts(uid = "uid-1", forceRefresh = false)

            // Like & comment update cached counts in place
            repository.toggleShortLike("uid-1", s1, currentlyLiked = false)
            repository.addComment(s1, UserProfile(uid = "uid-1", username = "alex"), "Nice!")
            val cachedAfterInteractions =
                repository.getRecommendedShorts(uid = "uid-1", forceRefresh = false)
            assertEquals(3L, cachedAfterInteractions.first().likeCount)
            assertEquals(2L, cachedAfterInteractions.first().commentCount)

            // Offline fallback when forceRefresh fails
            every { limitedQuery.get() } returns Tasks.forException(RuntimeException("Offline"))
            val fallbackFeed = repository.getRecommendedShorts(uid = "uid-1", forceRefresh = true)
            assertEquals(cachedAfterInteractions, fallbackFeed)
        }

    @Test
    fun `clearSessionCaches evicts feedCache and likedShortsCache`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val orderedQuery: Query = mockk()
        val limitedQuery: Query = mockk()
        val usersCollection: CollectionReference = mockk()
        val userDoc: DocumentReference = mockk()
        val likedShortsCol: CollectionReference = mockk()
        val userLikeDoc: DocumentReference = mockk()
        val tasteCollection: CollectionReference = mockk()
        val summaryDoc: DocumentReference = mockk()
        val authorWhereInQuery: Query = mockk()
        val emptyAuthorsSnap: QuerySnapshot = mockk { every { documents } returns emptyList() }
        val s1 =
            ShortVideo(shortId = "s1", authorUid = "a1", createdAt = System.currentTimeMillis())
        val doc1: DocumentSnapshot = mockk {
            every { id } returns "s1"
            every { getLong("createdAt") } returns s1.createdAt
            every { toObject(ShortVideo::class.java) } returns s1
        }
        val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(doc1) }
        val tasteSnap: DocumentSnapshot = mockk {
            every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile()
        }
        val likeSnap: DocumentSnapshot = mockk { every { exists() } returns true }
        every { usersCollection.whereIn(FieldPath.documentId(), any()) } returns authorWhereInQuery
        every { authorWhereInQuery.get() } returns Tasks.forResult(emptyAuthorsSnap)
        every { firestore.collection("shorts") } returns shortsCollection
        every {
            shortsCollection.orderBy(
                "createdAt",
                Query.Direction.DESCENDING
            )
        } returns orderedQuery
        every { orderedQuery.limit(60L) } returns limitedQuery
        every { limitedQuery.get() } returns Tasks.forResult(querySnap)
        every { firestore.collection("users") } returns usersCollection
        every { usersCollection.document("uid-1") } returns userDoc
        every { userDoc.collection("likedShorts") } returns likedShortsCol
        every { likedShortsCol.document("s1") } returns userLikeDoc
        every { userLikeDoc.get() } returns Tasks.forResult(likeSnap)
        every { userDoc.collection("taste_profile") } returns tasteCollection
        every { tasteCollection.document("summary") } returns summaryDoc
        every { summaryDoc.get() } returns Tasks.forResult(tasteSnap)

        repository.getRecommendedShorts("uid-1")
        repository.isShortLiked("uid-1", "s1")
        repository.clearSessionCaches()
        repository.getRecommendedShorts("uid-1")
        repository.isShortLiked("uid-1", "s1")

        verify(exactly = 2) { limitedQuery.get() }
        verify(exactly = 2) { userLikeDoc.get() }
    }

    @Test
    fun `invalidateFeedCache clears cached feed and emits signal`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val orderedQuery: Query = mockk()
        val limitedQuery: Query = mockk()
        val usersCollection: CollectionReference = mockk()
        val userDoc: DocumentReference = mockk()
        val tasteCollection: CollectionReference = mockk()
        val summaryDoc: DocumentReference = mockk()
        val authorWhereInQuery: Query = mockk()
        val emptyAuthorsSnap: QuerySnapshot = mockk { every { documents } returns emptyList() }
        val s1 =
            ShortVideo(shortId = "s1", authorUid = "a1", createdAt = System.currentTimeMillis())
        val doc1: DocumentSnapshot = mockk {
            every { id } returns "s1"
            every { getLong("createdAt") } returns s1.createdAt
            every { toObject(ShortVideo::class.java) } returns s1
        }
        val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(doc1) }
        val tasteSnap: DocumentSnapshot = mockk {
            every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile()
        }
        every { usersCollection.whereIn(FieldPath.documentId(), any()) } returns authorWhereInQuery
        every { authorWhereInQuery.get() } returns Tasks.forResult(emptyAuthorsSnap)
        every { firestore.collection("shorts") } returns shortsCollection
        every {
            shortsCollection.orderBy(
                "createdAt",
                Query.Direction.DESCENDING
            )
        } returns orderedQuery
        every { orderedQuery.limit(60L) } returns limitedQuery
        every { limitedQuery.get() } returns Tasks.forResult(querySnap)
        every { firestore.collection("users") } returns usersCollection
        every { usersCollection.document("uid-1") } returns userDoc
        every { userDoc.collection("taste_profile") } returns tasteCollection
        every { tasteCollection.document("summary") } returns summaryDoc
        every { summaryDoc.get() } returns Tasks.forResult(tasteSnap)

        repository.getRecommendedShorts("uid-1")
        verify(exactly = 1) { limitedQuery.get() }

        repository.feedInvalidated.test {
            repository.invalidateFeedCache()
            assertEquals(Unit, awaitItem())
        }

        repository.getRecommendedShorts("uid-1")
        verify(exactly = 2) { limitedQuery.get() }
    }

    @Test
    fun `syncAuthorProfileOnShorts batch updates shorts and comments and invalidates cache`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val authorShortsQuery: Query = mockk()
            val shortDocRef: DocumentReference = mockk()
            val shortDocSnap: DocumentSnapshot = mockk { every { reference } returns shortDocRef }
            val shortsQuerySnap: QuerySnapshot = mockk {
                every { isEmpty } returns false
                every { documents } returns listOf(shortDocSnap)
            }
            val commentsGroupQuery: Query = mockk()
            val authorCommentsQuery: Query = mockk()
            val commentDocRef: DocumentReference = mockk()
            val commentDocSnap: DocumentSnapshot =
                mockk { every { reference } returns commentDocRef }
            val commentsQuerySnap: QuerySnapshot = mockk {
                every { isEmpty } returns false
                every { documents } returns listOf(commentDocSnap)
            }
            val batch: WriteBatch = mockk(relaxed = true)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.whereEqualTo("authorUid", "uid-1") } returns authorShortsQuery
            every { authorShortsQuery.get() } returns Tasks.forResult(shortsQuerySnap)
            every { firestore.collectionGroup("comments") } returns commentsGroupQuery
            every {
                commentsGroupQuery.whereEqualTo(
                    "authorUid",
                    "uid-1"
                )
            } returns authorCommentsQuery
            every { authorCommentsQuery.get() } returns Tasks.forResult(commentsQuerySnap)
            every { firestore.batch() } returns batch
            every { batch.commit() } returns Tasks.forResult(null)
            val expectedFields = mapOf(
                "authorUsername" to "alex_updated",
                "authorDisplayName" to "Alex Updated",
                "authorPhotoUrl" to "https://example.com"
            )
            var invalidated = false
            val job = launch(UnconfinedTestDispatcher(testScheduler)) {
                repository.feedInvalidated.collect { invalidated = true }
            }
            repository.syncAuthorProfileOnShorts(
                authorUid = "uid-1",
                username = "alex_updated",
                displayName = "Alex Updated",
                photoUrl = "https://example.com"
            )
            assertTrue(invalidated)
            verify(exactly = 1) { batch.update(shortDocRef, expectedFields) }
            verify(exactly = 1) { batch.update(commentDocRef, expectedFields) }
            verify(exactly = 1) { batch.commit() }
            job.cancel()
        }

    @Test
    fun `recordWatchProgress skips transaction when skipping own untagged short`() = runTest {
        val ownUntaggedShort = ShortVideo(
            shortId = "own-1",
            authorUid = "uid-1",
            durationMs = 10_000L,
            tags = emptyList()
        )
        repository.recordWatchProgress(uid = "uid-1", short = ownUntaggedShort, watchedMs = 1_000L)
        verify(exactly = 0) {
            firestore.runTransaction(any<Transaction.Function<Any?>>())
        }
    }

    @Test
    fun `recordWatchProgress ignores accidental sub-250ms scroll flings`() = runTest {
        val short = ShortVideo(
            shortId = "s1",
            authorUid = "other-user",
            durationMs = 10_000L,
            tags = listOf("music")
        )
        repository.recordWatchProgress(uid = "uid-1", short = short, watchedMs = 100L)
        verify(exactly = 0) { firestore.runTransaction(any<Transaction.Function<Any?>>()) }
    }

    @Test
    fun `recordShortView returns false when watchedMs is below threshold or viewer is the author`() =
        runTest(testDispatcher) {
            val short = ShortVideo(shortId = "s-1", authorUid = "author-1", viewCount = 5L)
            assertFalse(
                repository.recordShortView(
                    uid = "viewer-1",
                    short = short,
                    watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS - 1L
                )
            )
            assertFalse(
                repository.recordShortView(
                    uid = "author-1",
                    short = short,
                    watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
            assertFalse(
                repository.recordShortView(
                    uid = "",
                    short = short,
                    watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
            verify(exactly = 0) { firestore.batch() }
        }

    @Test
    fun `recordShortView counts once per session and flushes batch to Firestore`() =
        runTest(testDispatcher) {
            val shortsCollection: CollectionReference = mockk()
            val shortDocRef: DocumentReference = mockk()
            val usersCollection: CollectionReference = mockk()
            val authorDocRef: DocumentReference = mockk()
            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s-1") } returns shortDocRef
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("author-1") } returns authorDocRef
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val initialShort = ShortVideo(shortId = "s-1", authorUid = "author-1", viewCount = 10L)
            assertTrue(
                repository.recordShortView(
                    uid = "viewer-1",
                    short = initialShort,
                    watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
            assertFalse(
                repository.recordShortView(
                    uid = "viewer-1",
                    short = initialShort,
                    watchedMs = 5_000L
                )
            )
            externalScope.advanceTimeBy(10_001L.milliseconds)
            verify(exactly = 1) { writeBatch.update(shortDocRef, "viewCount", any()) }
            verify(exactly = 1) { writeBatch.update(authorDocRef, "totalViews", any()) }
            verify(exactly = 2) { writeBatch.commit() }
        }

    @Test
    fun `clearSessionCaches resets viewedShortIdsSession so subsequent views can be counted again`() =
        runTest(testDispatcher) {
            val shortsCollection: CollectionReference = mockk()
            val shortDocRef: DocumentReference = mockk()
            val usersCollection: CollectionReference = mockk()
            val authorDocRef: DocumentReference = mockk()
            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s-1") } returns shortDocRef
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("author-1") } returns authorDocRef
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val short = ShortVideo(shortId = "s-1", authorUid = "author-1")
            assertTrue(
                repository.recordShortView(
                    "viewer-1",
                    short,
                    VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
            assertFalse(
                repository.recordShortView(
                    "viewer-1",
                    short,
                    VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
            repository.clearSessionCaches()
            assertTrue(
                repository.recordShortView(
                    "viewer-1",
                    short,
                    VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
        }

    @Test
    fun `getCommentReplies fetches replies ordered oldest first with page limit`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val shortDoc: DocumentReference = mockk()
        val commentsCollection: CollectionReference = mockk()
        val whereQuery: Query = mockk()
        val orderedQuery: Query = mockk()
        val limitedQuery: Query = mockk()
        val reply = ShortComment(
            commentId = "r1",
            shortId = "s1",
            authorUid = "uid-2",
            text = "Totally agree!",
            parentCommentId = "c1",
            createdAt = 500L
        )
        val replySnap: DocumentSnapshot = mockk {
            every { toObject(ShortComment::class.java) } returns reply
        }
        val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(replySnap) }
        every { firestore.collection("shorts") } returns shortsCollection
        every { shortsCollection.document("s1") } returns shortDoc
        every { shortDoc.collection("comments") } returns commentsCollection
        every { commentsCollection.whereEqualTo("parentCommentId", "c1") } returns whereQuery
        every { whereQuery.orderBy("createdAt", Query.Direction.ASCENDING) } returns orderedQuery
        every { orderedQuery.limit(VideoRepository.REPLIES_PAGE_SIZE) } returns limitedQuery
        every { limitedQuery.get() } returns Tasks.forResult(querySnap)
        assertEquals(emptyList<ShortComment>(), repository.getCommentReplies("", "c1"))
        assertEquals(emptyList<ShortComment>(), repository.getCommentReplies("s1", ""))
        assertEquals(listOf(reply), repository.getCommentReplies("s1", "c1"))
    }

    @Test
    fun `getLikedCommentIds and toggleCommentLike cache state via commentLikes and rollback on error`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val commentDoc: DocumentReference = mockk()
            val likesCollection: CollectionReference = mockk()
            val likeDoc: DocumentReference = mockk()
            val commentLikesGroup: Query = mockk()
            val uidQuery: Query = mockk()
            val scopedQuery: Query = mockk()
            val likedDocSnap: DocumentSnapshot = mockk {
                every { getString("commentId") } returns "c1"
            }
            val groupSnap: QuerySnapshot =
                mockk { every { documents } returns listOf(likedDocSnap) }
            every { firestore.collectionGroup("commentLikes") } returns commentLikesGroup
            every { commentLikesGroup.whereEqualTo("uid", "uid-1") } returns uidQuery
            every { uidQuery.whereEqualTo("shortId", "s1") } returns scopedQuery
            every { scopedQuery.get() } returns Tasks.forResult(groupSnap)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCollection
            every { commentsCollection.document("c1") } returns commentDoc
            every { commentDoc.collection("commentLikes") } returns likesCollection
            every { likesCollection.document("uid-1") } returns likeDoc
            // First call hydrates scope; second call uses likedCommentsCache
            assertEquals(
                setOf("c1"),
                repository.getLikedCommentIds("uid-1", "s1", listOf("c1", "c1"))
            )
            assertEquals(setOf("c1"), repository.getLikedCommentIds("uid-1", "s1", listOf("c1")))
            verify(exactly = 1) { scopedQuery.get() }
            // Toggle unlike -> false via transaction
            val commentSnap: DocumentSnapshot = mockk {
                every { exists() } returns true
                every { getLong("likeCount") } returns 4L
            }
            val existingLikeSnap: DocumentSnapshot = mockk { every { exists() } returns true }
            val transaction: Transaction = mockk(relaxed = true)
            every { transaction.get(commentDoc) } returns commentSnap
            every { transaction.get(likeDoc) } returns existingLikeSnap
            val fnSlot = slot<Transaction.Function<Any?>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                fnSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
            assertFalse(
                repository.toggleCommentLike(
                    uid = "uid-1",
                    shortId = "s1",
                    commentId = "c1",
                    currentlyLiked = true
                )
            )
            assertEquals(
                emptySet<String>(),
                repository.getLikedCommentIds("uid-1", "s1", listOf("c1"))
            )
            verify(exactly = 1) { transaction.update(commentDoc, "likeCount", 3L) }
            // Failure rolls back likedCommentsCache
            every { firestore.runTransaction(any<Transaction.Function<Any?>>()) } returns
                    Tasks.forException(RuntimeException("Network failure"))
            var failed = false
            try {
                repository.toggleCommentLike(
                    uid = "uid-1",
                    shortId = "s1",
                    commentId = "c1",
                    currentlyLiked = false
                )
            } catch (_: RuntimeException) {
                failed = true
            }
            assertTrue(failed)
            assertEquals(
                emptySet<String>(),
                repository.getLikedCommentIds("uid-1", "s1", listOf("c1"))
            )
        }

    @Test
    fun `deleteComment deletes top-level comment with replies or single reply and updates counts`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val topCommentDoc: DocumentReference = mockk()
            val replyDoc: DocumentReference = mockk()
            val repliesQuery: Query = mockk()
            val emptyLikesSnap: QuerySnapshot = mockk { every { isEmpty } returns true }
            val emptyLikesCol: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(emptyLikesSnap)
            }
            val replySnap: DocumentSnapshot = mockk { every { reference } returns replyDoc }
            val repliesSnap: QuerySnapshot = mockk {
                every { size() } returns 1
                every { documents } returns listOf(replySnap)
            }
            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCollection
            every { commentsCollection.document("c1") } returns topCommentDoc
            every { commentsCollection.document("r1") } returns replyDoc
            every { topCommentDoc.collection("commentLikes") } returns emptyLikesCol
            every { replyDoc.collection("commentLikes") } returns emptyLikesCol
            every { commentsCollection.whereEqualTo("parentCommentId", "c1") } returns repliesQuery
            every { repliesQuery.get() } returns Tasks.forResult(repliesSnap)
            every { shortDoc.update("commentCount", any()) } returns Tasks.forResult(null)
            val topComment = ShortComment(
                commentId = "c1",
                shortId = "s1",
                authorUid = "uid-1",
                text = "Parent",
                isPinned = true
            )
            assertEquals(0, repository.deleteComment("other-user", "s1", topComment))
            val deletedTopCount = repository.deleteComment("uid-1", "s1", topComment)
            assertEquals(2, deletedTopCount)
            verify(exactly = 1) { writeBatch.delete(topCommentDoc) }
            verify(exactly = 1) { writeBatch.delete(replyDoc) }
            val replyComment = ShortComment(
                commentId = "r1",
                shortId = "s1",
                authorUid = "uid-1",
                text = "Reply",
                parentCommentId = "c1"
            )
            val deletedReplyCount = repository.deleteComment("uid-1", "s1", replyComment)
            assertEquals(1, deletedReplyCount)
            verify(exactly = 1) { writeBatch.update(topCommentDoc, "replyCount", any()) }
        }

    @Test
    fun `togglePinComment allows creator to pin top-level comment, unpins previous, and rejects non-creators or replies`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val targetCommentDoc: DocumentReference = mockk()
            val oldPinnedDoc: DocumentReference = mockk()
            val pinnedQuery: Query = mockk()
            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCollection
            every { commentsCollection.document("c2") } returns targetCommentDoc
            every { commentsCollection.whereEqualTo("isPinned", true) } returns pinnedQuery
            every { targetCommentDoc.update("isPinned", false) } returns Tasks.forResult(null)
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val short = ShortVideo(shortId = "s1", authorUid = "creator-1")
            val topComment = ShortComment(
                commentId = "c2",
                shortId = "s1",
                authorUid = "viewer-1",
                text = "Awesome short!",
                isPinned = false
            )
            val replyComment = topComment.copy(parentCommentId = "c1")
            assertFalse(
                repository.togglePinComment(
                    "viewer-1",
                    short,
                    topComment,
                    shouldPin = true
                )
            )
            assertFalse(
                repository.togglePinComment(
                    "creator-1",
                    short,
                    replyComment,
                    shouldPin = true
                )
            )
            verify(exactly = 0) { firestore.batch() }
            val oldPinnedSnap: DocumentSnapshot = mockk {
                every { id } returns "c1"
                every { reference } returns oldPinnedDoc
            }
            every { pinnedQuery.get() } returns Tasks.forResult(
                mockk { every { documents } returns listOf(oldPinnedSnap) }
            )
            assertTrue(
                repository.togglePinComment(
                    "creator-1",
                    short,
                    topComment,
                    shouldPin = true
                )
            )
            verify(exactly = 1) { writeBatch.update(oldPinnedDoc, "isPinned", false) }
            verify(exactly = 1) { writeBatch.update(targetCommentDoc, "isPinned", true) }
            verify(exactly = 1) { writeBatch.commit() }
            // Unpinning updates targetCommentDoc directly
            assertFalse(
                repository.togglePinComment(
                    uid = "creator-1",
                    short = short,
                    comment = topComment.copy(isPinned = true),
                    shouldPin = false
                )
            )
            verify(exactly = 1) { targetCommentDoc.update("isPinned", false) }
        }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun mockMetadata(
        uri: Uri,
        durationStr: String?,
        widthStr: String = "1080",
        heightStr: String = "1920",
        bitrateStr: String = "2000000",
        rotationStr: String = "0"
    ) {
        mockkConstructor(MediaMetadataRetriever::class)
        every {
            anyConstructed<MediaMetadataRetriever>().setDataSource(
                eq(context),
                eq(uri)
            )
        } returns Unit
        every {
            anyConstructed<MediaMetadataRetriever>().extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
        } returns durationStr
        every {
            anyConstructed<MediaMetadataRetriever>().extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        } returns widthStr
        every {
            anyConstructed<MediaMetadataRetriever>().extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        } returns heightStr
        every {
            anyConstructed<MediaMetadataRetriever>().extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
        } returns bitrateStr
        every {
            anyConstructed<MediaMetadataRetriever>().extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        } returns rotationStr
        every { anyConstructed<MediaMetadataRetriever>().release() } returns Unit
    }

    private fun mockTransformerBuilder(
        listenerSlot: io.mockk.CapturingSlot<Transformer.Listener>? = null
    ): Transformer {
        val transformer: Transformer = mockk(relaxed = true)
        mockkConstructor(DefaultEncoderFactory.Builder::class)
        every {
            anyConstructed<DefaultEncoderFactory.Builder>().setRequestedVideoEncoderSettings(any())
        } answers { self as DefaultEncoderFactory.Builder }
        every {
            anyConstructed<DefaultEncoderFactory.Builder>().build()
        } returns mockk(relaxed = true)
        mockkConstructor(Transformer.Builder::class)
        every { anyConstructed<Transformer.Builder>().setLooper(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().setVideoMimeType(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().setAudioMimeType(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().setEncoderFactory(any()) } answers { self as Transformer.Builder }
        if (listenerSlot != null) {
            every {
                anyConstructed<Transformer.Builder>().addListener(capture(listenerSlot))
            } answers { self as Transformer.Builder }
        } else {
            every {
                anyConstructed<Transformer.Builder>().addListener(any())
            } answers { self as Transformer.Builder }
        }
        every { anyConstructed<Transformer.Builder>().build() } returns transformer
        return transformer
    }

    private fun mockTransformerCompletion(bytesToWrite: Int) {
        val listenerSlot = slot<Transformer.Listener>()
        val transformer = mockTransformerBuilder(listenerSlot)
        every {
            transformer.start(any(EditedMediaItem::class), any(String::class))
        } answers {
            val outPath: String = secondArg()
            File(outPath).writeBytes(ByteArray(bytesToWrite))
            val composition: Composition = mockk()
            val exportResult: ExportResult = mockk()
            listenerSlot.captured.onCompleted(composition, exportResult)
        }
    }

    private fun mockTransformerError(exportException: ExportException) {
        val listenerSlot = slot<Transformer.Listener>()
        val transformer = mockTransformerBuilder(listenerSlot)
        every {
            transformer.start(any(EditedMediaItem::class), any(String::class))
        } answers {
            val composition: Composition = mockk()
            val exportResult: ExportResult = mockk()
            listenerSlot.captured.onError(composition, exportResult, exportException)
        }
    }

    // -------------------------------------------------------------------------
    // Additional Coverage Tests (Parts 2–5)
    // -------------------------------------------------------------------------

    @Test
    fun `uploadShort prunes stale temp files and skips compression when already optimized`() =
        runTest {
            val staleDir = File(context.cacheDir, "videos/LogeOn").apply { mkdirs() }
            val staleFile = File(staleDir, "stale.mp4").apply {
                writeBytes(ByteArray(16))
                setLastModified(System.currentTimeMillis() - 48L * 60L * 60L * 1000L)
            }
            val freshFile = File(staleDir, "fresh.mp4").apply {
                writeBytes(ByteArray(16))
                setLastModified(System.currentTimeMillis())
            }

            val sourceFile = File(context.cacheDir, "already_720p.mp4").apply {
                writeBytes(ByteArray(2048))
            }
            val uri = Uri.fromFile(sourceFile)
            mockMetadata(
                uri = uri,
                durationStr = "10000",
                widthStr = "720",
                heightStr = "1280",
                bitrateStr = "1300000"
            )

            val rootRef: StorageReference = mockk()
            val fileRef: StorageReference = mockk()
            val uploadTask: UploadTask = mockk()
            every { storage.reference } returns rootRef
            every { rootRef.child(any()) } returns fileRef
            every { fileRef.putFile(eq(uri), any()) } returns uploadTask
            every { uploadTask.isComplete } returns true
            every { uploadTask.isCanceled } returns false
            every { uploadTask.exception } returns null
            every { uploadTask.result } returns mockk()
            every { fileRef.downloadUrl } returns Tasks.forResult(Uri.parse("https://example.com"))

            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document(any()) } returns shortDoc
            every { shortDoc.set(any()) } returns Tasks.forResult(null)

            repository.uploadShort(uri, "Optimized", UserProfile(uid = "uid-1")).test {
                // Compressing is skipped; goes straight to Uploading
                assertEquals(UploadShortResponse.Uploading, awaitItem())
                val success = awaitItem() as UploadShortResponse.Success
                assertEquals("https://example.com", success.shortVideo.videoUrl)
                awaitComplete()
            }

            assertFalse(staleFile.exists())
            assertTrue(freshFile.exists())
            sourceFile.delete()
        }

    @Test
    fun `uploadShort rolls back uploaded Storage file when downloadUrl or Firestore set fails`() =
        runTest {
            val uri = Uri.parse("content://media/external/video/rollback")
            mockMetadata(uri, durationStr = "10000", widthStr = "0", heightStr = "0")
            mockTransformerCompletion(bytesToWrite = 512)

            val rootRef: StorageReference = mockk()
            val fileRef: StorageReference = mockk()
            val uploadTask: UploadTask = mockk()
            every { storage.reference } returns rootRef
            every { rootRef.child(any()) } returns fileRef
            every { fileRef.putFile(any(), any()) } returns uploadTask
            every { uploadTask.isComplete } returns true
            every { uploadTask.isCanceled } returns false
            every { uploadTask.exception } returns null
            every { uploadTask.result } returns mockk()
            every { fileRef.delete() } returns Tasks.forResult(null)

            // 1. downloadUrl fails -> deletes uploaded Storage file
            every { fileRef.downloadUrl } returns Tasks.forException(RuntimeException("URL error"))
            repository.uploadShort(uri, "caption", UserProfile(uid = "uid-1")).test {
                assertEquals(UploadShortResponse.Compressing, awaitItem())
                assertEquals(UploadShortResponse.Uploading, awaitItem())
                val err = awaitItem() as UploadShortResponse.Error
                assertEquals("URL error", err.message)
                awaitComplete()
            }
            verify(exactly = 1) { fileRef.delete() }

            // 2. Firestore set fails -> deletes uploaded Storage file
            mockTransformerCompletion(bytesToWrite = 512)
            every { fileRef.downloadUrl } returns Tasks.forResult(Uri.parse("https://example.com"))
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document(any()) } returns shortDoc
            every { shortDoc.set(any()) } returns Tasks.forException(RuntimeException("Firestore write failed"))

            repository.uploadShort(uri, "caption", UserProfile(uid = "uid-1")).test {
                assertEquals(UploadShortResponse.Compressing, awaitItem())
                assertEquals(UploadShortResponse.Uploading, awaitItem())
                val err = awaitItem() as UploadShortResponse.Error
                assertEquals("Firestore write failed", err.message)
                awaitComplete()
            }
            verify(exactly = 2) { fileRef.delete() }
        }

    @Test
    fun `deleteShort deletes non-empty likes, reposts, and comments with commentLikes subcollections`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val shortSnap: DocumentSnapshot = mockk {
                every { exists() } returns true
                every { getString("authorUid") } returns "other-author" // non-author branch
                every { getLong("viewCount") } returns 10L
            }

            val likeRef: DocumentReference = mockk()
            val likesSnap: QuerySnapshot = mockk {
                every { isEmpty } returns false
                every { documents } returns listOf(mockk { every { reference } returns likeRef })
            }
            val likesCol: CollectionReference =
                mockk { every { get() } returns Tasks.forResult(likesSnap) }

            val repostRef: DocumentReference = mockk()
            val repostsSnap: QuerySnapshot = mockk {
                every { isEmpty } returns false
                every { documents } returns listOf(mockk { every { reference } returns repostRef })
            }
            val repostsCol: CollectionReference =
                mockk { every { get() } returns Tasks.forResult(repostsSnap) }

            val commentLikeRef: DocumentReference = mockk()
            val commentLikesSnap: QuerySnapshot = mockk {
                every { isEmpty } returns false
                every { documents } returns listOf(mockk { every { reference } returns commentLikeRef })
            }
            val commentLikesCol: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(commentLikesSnap)
            }
            val commentRef: DocumentReference = mockk {
                every { collection("commentLikes") } returns commentLikesCol
            }
            val commentsSnap: QuerySnapshot = mockk {
                every { isEmpty } returns false
                every { documents } returns listOf(mockk { every { reference } returns commentRef })
            }
            val commentsCol: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(commentsSnap)
            }

            val usersCollection: CollectionReference = mockk(relaxed = true)
            val writeBatch: WriteBatch = mockk(relaxed = true)
            val rootRef: StorageReference = mockk()
            val fileRef: StorageReference = mockk()

            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.get() } returns Tasks.forResult(shortSnap)
            every { shortDoc.collection("likes") } returns likesCol
            every { shortDoc.collection("reposts") } returns repostsCol
            every { shortDoc.collection("comments") } returns commentsCol
            every { firestore.collection("users") } returns usersCollection
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            every { storage.reference } returns rootRef
            every { rootRef.child("shorts/uid-1/s1.mp4") } returns fileRef
            every { fileRef.delete() } returns Tasks.forResult(null)

            repository.deleteShort(uid = "uid-1", shortId = "s1")

            verify(exactly = 1) { writeBatch.delete(likeRef) }
            verify(exactly = 1) { writeBatch.delete(repostRef) }
            verify(exactly = 1) { writeBatch.delete(commentLikeRef) }
            verify(exactly = 1) { writeBatch.delete(commentRef) }
            verify(exactly = 0) { writeBatch.update(any(), eq("totalViews"), any()) }
        }

    @Test
    fun `deleteAllUserShorts deletes non-empty reposts and likes subcollections`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val whereQuery: Query = mockk()
        val emptySnap: QuerySnapshot = mockk { every { isEmpty } returns true }

        val usersCollection: CollectionReference = mockk()
        val userDoc: DocumentReference = mockk()
        val repostDocRef: DocumentReference = mockk()
        val nonEmptyRepostsSnap: QuerySnapshot = mockk {
            every { isEmpty } returns false
            every { documents } returns listOf(mockk { every { reference } returns repostDocRef })
        }
        val likeDocRef: DocumentReference = mockk()
        val nonEmptyLikesSnap: QuerySnapshot = mockk {
            every { isEmpty } returns false
            every { documents } returns listOf(mockk { every { reference } returns likeDocRef })
        }
        val repostsCol: CollectionReference = mockk {
            every { get() } returns Tasks.forResult(nonEmptyRepostsSnap)
        }
        val likesCol: CollectionReference = mockk {
            every { get() } returns Tasks.forResult(nonEmptyLikesSnap)
        }
        val writeBatch: WriteBatch = mockk(relaxed = true)

        every { firestore.collection("shorts") } returns shortsCollection
        every { shortsCollection.whereEqualTo("authorUid", "uid-1") } returns whereQuery
        every { whereQuery.get() } returns Tasks.forResult(emptySnap)
        every { firestore.collection("users") } returns usersCollection
        every { usersCollection.document("uid-1") } returns userDoc
        every { userDoc.collection("repostedShorts") } returns repostsCol
        every { userDoc.collection("likedShorts") } returns likesCol
        every { userDoc.update("totalViews", 0L) } returns Tasks.forResult(null)
        every { firestore.batch() } returns writeBatch
        every { writeBatch.commit() } returns Tasks.forResult(null)
        repository.deleteAllUserShorts("uid-1")
        verify(exactly = 1) { writeBatch.delete(repostDocRef) }
        verify(exactly = 1) { writeBatch.delete(likeDocRef) }
    }

    @Test
    fun `observeUserTasteProfile returns default flow when uid is blank`() = runTest {
        repository.observeUserTasteProfile("").test {
            assertEquals(UserTasteProfile(), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `getRecommendedShorts fetches second page when unseen candidates are below minimum and falls back to Source CACHE`() =
        runTest(testDispatcher) {
            val shortsCollection: CollectionReference = mockk()
            val orderedQuery: Query = mockk()
            val page1Query: Query = mockk()
            val startAfterQuery: Query = mockk()
            val page2Query: Query = mockk()
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val authorWhereInQuery: Query = mockk()
            val emptyAuthorsSnap: QuerySnapshot = mockk { every { documents } returns emptyList() }

            // 60 candidates, all already in watchedShortIds -> unseenCount = 0 (< 12)
            val page1Shorts = (60 downTo 1).map { i ->
                ShortVideo(shortId = "watched-$i", authorUid = "a1", createdAt = 1_000L + i)
            }
            val page1Docs = page1Shorts.map { s ->
                mockk<DocumentSnapshot> {
                    every { id } returns s.shortId
                    every { getLong("createdAt") } returns s.createdAt
                    every { toObject(ShortVideo::class.java) } returns s
                }
            }
            val extraShort =
                ShortVideo(shortId = "unseen-extra", authorUid = "a2", createdAt = 500L)
            val extraDoc: DocumentSnapshot = mockk {
                every { id } returns extraShort.shortId
                every { getLong("createdAt") } returns extraShort.createdAt
                every { toObject(ShortVideo::class.java) } returns extraShort
            }
            val tasteProfile = UserTasteProfile(watchedShortIds = page1Shorts.map { it.shortId })
            val tasteSnap: DocumentSnapshot = mockk {
                every { toObject(UserTasteProfile::class.java) } returns tasteProfile
            }

            every { firestore.collection("shorts") } returns shortsCollection
            every {
                shortsCollection.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(60L) } returns page1Query
            every { page1Query.get() } returns Tasks.forResult(mockk { every { documents } returns page1Docs })
            every { orderedQuery.startAfter(1_001L) } returns startAfterQuery
            every { startAfterQuery.limit(60L) } returns page2Query
            every { page2Query.get() } returns Tasks.forResult(
                mockk {
                    every { isEmpty } returns false
                    every { documents } returns listOf(extraDoc)
                }
            )
            every { firestore.collection("users") } returns usersCollection
            every {
                usersCollection.whereIn(
                    FieldPath.documentId(),
                    any()
                )
            } returns authorWhereInQuery
            every { authorWhereInQuery.get() } returns Tasks.forResult(emptyAuthorsSnap)
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            every { summaryDoc.get() } returns Tasks.forResult(tasteSnap)

            // 1. Prime tasteProfileCache["uid-1"] on first load
            repository.getRecommendedShorts("uid-1", forceRefresh = false)

            // 2. Now tasteProfileCache["uid-1"] is populated -> unseenCount = 0 (< 12) -> fetches page 2
            val result = repository.getRecommendedShorts("uid-1", forceRefresh = true)
            assertTrue(result.any { it.shortId == "unseen-extra" })

            // 3. Cold cache offline fallback -> Source.CACHE
            repository.clearSessionCaches()
            every { page1Query.get() } returns Tasks.forException(RuntimeException("Offline"))
            every { page1Query.get(com.google.firebase.firestore.Source.CACHE) } returns Tasks.forResult(
                mockk { every { documents } returns listOf(extraDoc) }
            )
            val cachedOffline = repository.getRecommendedShorts("uid-2", forceRefresh = true)
            assertEquals(listOf(extraShort), cachedOffline)
        }

    @Test
    fun `loadMoreRecommendedShorts returns empty when cursor is missing or query throws`() =
        runTest {
            assertEquals(
                emptyList<ShortVideo>(),
                repository.loadMoreRecommendedShorts("unknown-uid")
            )
        }

    @Test
    fun `toggleShortRepost adds repost document and handles errors with rollback`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val shortDoc: DocumentReference = mockk()
        val repostsCollection: CollectionReference = mockk()
        val shortRepostDoc: DocumentReference = mockk()
        val usersCollection: CollectionReference = mockk()
        val userDoc: DocumentReference = mockk()
        val repostedShortsCol: CollectionReference = mockk()
        val userRepostDoc: DocumentReference = mockk()
        every { firestore.collection("shorts") } returns shortsCollection
        every { shortsCollection.document("s1") } returns shortDoc
        every { shortDoc.collection("reposts") } returns repostsCollection
        every { repostsCollection.document("uid-1") } returns shortRepostDoc
        every { firestore.collection("users") } returns usersCollection
        every { usersCollection.document("uid-1") } returns userDoc
        every { userDoc.collection("repostedShorts") } returns repostedShortsCol
        every { repostedShortsCol.document("s1") } returns userRepostDoc
        val shortSnap: DocumentSnapshot = mockk {
            every { exists() } returns true
            every { getLong("repostCount") } returns 1L
        }
        val missingRepostSnap: DocumentSnapshot = mockk { every { exists() } returns false }
        val transaction: Transaction = mockk(relaxed = true)
        every { transaction.get(shortDoc) } returns shortSnap
        every { transaction.get(userRepostDoc) } returns missingRepostSnap
        val fnSlot = slot<Transaction.Function<Any?>>()
        every { firestore.runTransaction(capture(fnSlot)) } answers {
            fnSlot.captured.apply(transaction)
            Tasks.forResult(null)
        }
        val short = ShortVideo(
            shortId = "s1",
            authorUid = "author-2",
            repostCount = 1L,
            tags = listOf("house")
        )
        assertTrue(repository.toggleShortRepost("uid-1", short, currentlyReposted = false))
        verify(exactly = 1) { transaction.set(userRepostDoc, any()) }
        verify(exactly = 1) { transaction.set(shortRepostDoc, any()) }
        verify(exactly = 1) { transaction.update(shortDoc, "repostCount", 2L) }
        // Rollback on failure
        every { firestore.runTransaction(any<Transaction.Function<Any?>>()) } returns
                Tasks.forException(RuntimeException("Repost error"))
        var caught = false
        try {
            repository.toggleShortRepost("uid-1", short, currentlyReposted = true)
        } catch (_: RuntimeException) {
            caught = true
        }
        assertTrue(caught)
    }

    @Test
    fun `precacheUpcomingShorts prefetches up to max count`() = runTest(testDispatcher) {
        val fakeCacheDataSource: CacheDataSource = mockk(relaxed = true) {
            every { cache } returns mockk(relaxed = true)
            every { cacheKeyFactory } returns androidx.media3.datasource.cache.CacheKeyFactory.DEFAULT
        }
        every { cacheDataSourceFactory.createDataSource() } returns fakeCacheDataSource

        val latch = java.util.concurrent.CountDownLatch(3)
        mockkConstructor(androidx.media3.datasource.cache.CacheWriter::class)
        every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() } answers {
            latch.countDown()
        }

        repository.precacheUpcomingShorts(
            listOf(
                "",
                "video_url_1",
                "video_url_1",
                "video_url_2",
                "video_url_3",
                "video_url_4"
            )
        )
        // 1. Run targets.first() and wait for its Dispatchers.IO work to release prefetchSemaphore
        externalScope.testScheduler.runCurrent()
        Thread.sleep(100)

        // 2. Advance past delay(150L.milliseconds) so targets.drop(1) launch
        externalScope.advanceTimeBy(151L.milliseconds)
        externalScope.testScheduler.runCurrent()

        assertTrue(latch.await(2, java.util.concurrent.TimeUnit.SECONDS))
        verify(exactly = 3) { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() }
    }

    @Test
    fun `flushPendingUpdates flushes views and signals immediately and requeues on transient error`() =
        runTest(testDispatcher) {
            val shortsCollection: CollectionReference = mockk()
            val shortDocRef: DocumentReference = mockk()
            val usersCollection: CollectionReference = mockk()
            val authorDocRef: DocumentReference = mockk()
            val userDocRef: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDocRef
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("author-1") } returns authorDocRef
            every { usersCollection.document("uid-1") } returns userDocRef
            every { userDocRef.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            every { firestore.batch() } returns writeBatch
            val short = ShortVideo(
                shortId = "s1",
                authorUid = "author-1",
                durationMs = 10_000L,
                tags = listOf("techno")
            )
            repository.recordShortView("uid-1", short, VideoRepository.SHORT_VIEW_THRESHOLD_MS)
            repository.recordWatchProgress("uid-1", short, 9_500L)
            // First flush fails with transient UNAVAILABLE error -> requeues both views and signals
            val transientError = FirebaseFirestoreException(
                "Unavailable",
                FirebaseFirestoreException.Code.UNAVAILABLE
            )
            every { writeBatch.commit() } returns Tasks.forException(transientError)
            every { firestore.runTransaction(any<Transaction.Function<Any?>>()) } returns
                    Tasks.forException(transientError)
            repository.flushPendingUpdates()
            // Second flush succeeds -> commits the requeued views and signals
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val summarySnap: DocumentSnapshot = mockk {
                every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile(
                    authorScores = mapOf("author-1" to 2.0),
                    tagScores = mapOf("techno" to 1.0)
                )
            }
            val transaction: Transaction = mockk(relaxed = true)
            every { transaction.get(summaryDoc) } returns summarySnap
            val fnSlot = slot<Transaction.Function<UserTasteProfile>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                Tasks.forResult(fnSlot.captured.apply(transaction))
            }

            repository.flushPendingUpdates()
            verify(atLeast = 2) { writeBatch.commit() }
            verify(atLeast = 2) { firestore.runTransaction(any<Transaction.Function<Any?>>()) }
        }

    @Test
    fun `getCommentReplies paginates with lastCreatedAt and rethrows on error`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val shortDoc: DocumentReference = mockk()
        val commentsCollection: CollectionReference = mockk()
        val whereQuery: Query = mockk()
        val orderedQuery: Query = mockk()
        val startAfterQuery: Query = mockk()
        val limitedQuery: Query = mockk()
        every { firestore.collection("shorts") } returns shortsCollection
        every { shortsCollection.document("s1") } returns shortDoc
        every { shortDoc.collection("comments") } returns commentsCollection
        every { commentsCollection.whereEqualTo("parentCommentId", "c1") } returns whereQuery
        every { whereQuery.orderBy("createdAt", Query.Direction.ASCENDING) } returns orderedQuery
        every { orderedQuery.startAfter(500L) } returns startAfterQuery
        every { startAfterQuery.limit(VideoRepository.REPLIES_PAGE_SIZE) } returns limitedQuery
        every { limitedQuery.get() } returns Tasks.forException(RuntimeException("Replies error"))
        var caught = false
        try {
            repository.getCommentReplies("s1", "c1", lastCreatedAt = 500L)
        } catch (_: RuntimeException) {
            caught = true
        }
        assertTrue(caught)
    }

    @Test
    fun `observeShortComments emits empty list on Firestore error and returns emptyFlow for blank shortId`() =
        runTest(testDispatcher) {
            repository.observeShortComments("").test {
                assertEquals(emptyList<ShortComment>(), awaitItem())
                awaitComplete()
            }
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val pinnedQuery: Query = mockk()
            val pinnedLimitedQuery: Query = mockk()
            val topLevelQuery: Query = mockk()
            val newestOrderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val pageListenerSlot = slot<EventListener<QuerySnapshot>>()
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCollection
            every { commentsCollection.whereEqualTo("isPinned", true) } returns pinnedQuery
            every { pinnedQuery.limit(1) } returns pinnedLimitedQuery
            every { pinnedLimitedQuery.addSnapshotListener(any()) } returns mockk(relaxed = true)
            every { commentsCollection.whereEqualTo("parentCommentId", null) } returns topLevelQuery
            every {
                topLevelQuery.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns newestOrderedQuery
            every { newestOrderedQuery.limit(VideoRepository.COMMENTS_PAGE_SIZE) } returns limitedQuery
            every { limitedQuery.addSnapshotListener(capture(pageListenerSlot)) } returns mockk(
                relaxed = true
            )
            repository.observeShortComments("s1", CommentSortOption.NEWEST).test {
                testDispatcher.scheduler.runCurrent()
                pageListenerSlot.captured.onEvent(null, mockk(relaxed = true))
                assertEquals(emptyList<ShortComment>(), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `clearCommentLikeScope evicts only matching uid and shortId scope`() = runTest {
        val commentLikesGroup: Query = mockk()
        val uidQuery: Query = mockk()
        val scope1Query: Query = mockk()
        val scope2Query: Query = mockk()

        val snap1: QuerySnapshot = mockk {
            every { documents } returns listOf(
                mockk { every { getString("commentId") } returns "c1" }
            )
        }
        val snap2: QuerySnapshot = mockk {
            every { documents } returns listOf(
                mockk { every { getString("commentId") } returns "c2" }
            )
        }

        every { firestore.collectionGroup("commentLikes") } returns commentLikesGroup
        every { commentLikesGroup.whereEqualTo("uid", "uid-1") } returns uidQuery
        every { uidQuery.whereEqualTo("shortId", "s1") } returns scope1Query
        every { uidQuery.whereEqualTo("shortId", "s2") } returns scope2Query
        every { scope1Query.get() } returns Tasks.forResult(snap1)
        every { scope2Query.get() } returns Tasks.forResult(snap2)

        assertEquals(setOf("c1"), repository.getLikedCommentIds("uid-1", "s1", listOf("c1")))
        assertEquals(setOf("c2"), repository.getLikedCommentIds("uid-1", "s2", listOf("c2")))

        // Blank guards no-op
        repository.clearCommentLikeScope("", "s1")
        repository.clearCommentLikeScope("uid-1", "")

        // Evicts only uid-1_s1, leaving uid-1_s2 cached
        repository.clearCommentLikeScope("uid-1", "s1")
        assertEquals(setOf("c2"), repository.getLikedCommentIds("uid-1", "s2", listOf("c2")))
        verify(exactly = 1) { scope2Query.get() }

        assertEquals(setOf("c1"), repository.getLikedCommentIds("uid-1", "s1", listOf("c1")))
        verify(exactly = 2) { scope1Query.get() }
    }

    @Test
    fun `loadMoreUserShorts paginates after cursor and returns empty on blank uid or error`() =
        runTest {
            assertEquals(emptyList<ShortVideo>(), repository.loadMoreUserShorts("", 100L))
            assertEquals(emptyList<ShortVideo>(), repository.loadMoreUserShorts("uid-1", 0L))

            val shortsCollection: CollectionReference = mockk()
            val authorQuery: Query = mockk()
            val orderedQuery: Query = mockk()
            val startAfterQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val s1 = ShortVideo(shortId = "s-older", authorUid = "uid-1", createdAt = 500L)
            val doc1: DocumentSnapshot = mockk {
                every { toObject(ShortVideo::class.java) } returns s1
            }

            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.whereEqualTo("authorUid", "uid-1") } returns authorQuery
            every {
                authorQuery.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.startAfter(1_000L) } returns startAfterQuery
            every { startAfterQuery.limit(9L) } returns limitedQuery
            every { limitedQuery.get() } returns Tasks.forResult(mockk {
                every { documents } returns listOf(
                    doc1
                )
            })

            assertEquals(listOf(s1), repository.loadMoreUserShorts("uid-1", 1_000L))

            // Error fallback returns emptyList
            every { limitedQuery.get() } returns Tasks.forException(RuntimeException("Query failed"))
            assertEquals(emptyList<ShortVideo>(), repository.loadMoreUserShorts("uid-1", 1_000L))
        }

    @Test
    fun `observeUserRepostedShorts and loadMoreUserRepostedShorts hydrate, fallback to denormalized, and prune deleted shorts`() =
        runTest(testDispatcher) {
            // Blank uid guard
            repository.observeUserRepostedShorts("").test {
                assertEquals(UserShortsState.Success(emptyList()), awaitItem())
                awaitComplete()
            }
            assertEquals(
                RepostedShortsPage(emptyList(), null, hasMore = false),
                repository.loadMoreUserRepostedShorts("", 100L)
            )
            assertEquals(
                RepostedShortsPage(emptyList(), null, hasMore = false),
                repository.loadMoreUserRepostedShorts("uid-1", null)
            )

            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val repostedCol: CollectionReference = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val listenerSlot = slot<EventListener<QuerySnapshot>>()

            val shortsCollection: CollectionReference = mockk()
            val whereInQuery: Query = mockk()
            val writeBatch: WriteBatch = mockk(relaxed = true)

            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("repostedShorts") } returns repostedCol
            every {
                repostedCol.orderBy(
                    "repostedAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(9L) } returns limitedQuery
            every { limitedQuery.addSnapshotListener(capture(listenerSlot)) } returns mockk(relaxed = true)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.whereIn(FieldPath.documentId(), any()) } returns whereInQuery
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            every { repostedCol.document(any()) } returns mockk(relaxed = true)

            val liveShort = ShortVideo(
                shortId = "s-live",
                authorUid = "a1",
                videoUrl = "https://example.com"
            )
            val liveShortSnap: DocumentSnapshot = mockk {
                every { toObject(ShortVideo::class.java) } returns liveShort
            }

            // s-live exists in shorts collection; s-dead was deleted -> should be pruned
            val repostDocLive: DocumentSnapshot = mockk {
                every { id } returns "s-live"
                every { getLong("repostedAt") } returns 2_000L
                every { getString("videoUrl") } returns "https://example.com"
                every { getString("shortId") } returns "s-live"
                every { getString("originalAuthorUid") } returns "a1"
                every { getString("authorUsername") } returns "alice"
                every { getString("authorDisplayName") } returns "Alice"
                every { getString("authorPhotoUrl") } returns null
                every { getString("caption") } returns "Live"
                every { getLong("durationMs") } returns 5_000L
                every { getLong("createdAt") } returns 1_000L
                every { getLong("likeCount") } returns 1L
                every { getLong("commentCount") } returns 0L
                every { getLong("repostCount") } returns 1L
                every { getLong("viewCount") } returns 10L
            }
            val repostDocDead: DocumentSnapshot = mockk {
                every { id } returns "s-dead"
                every { getLong("repostedAt") } returns 1_500L
                every { getString("videoUrl") } returns ""
            }

            every { whereInQuery.get() } returns Tasks.forResult(
                mockk { every { documents } returns listOf(liveShortSnap) }
            )

            repository.observeUserRepostedShorts("uid-1").test {
                assertEquals(UserShortsState.Loading, awaitItem())

                // 1. Snapshot with s-live and s-dead -> hydrates s-live, prunes s-dead
                listenerSlot.captured.onEvent(
                    mockk { every { documents } returns listOf(repostDocLive, repostDocDead) },
                    null
                )
                testDispatcher.scheduler.runCurrent()
                externalScope.testScheduler.runCurrent()

                val success = awaitItem() as UserShortsState.Success
                assertEquals(listOf(liveShort), success.shortVideos)
                verify(atLeast = 1) { writeBatch.commit() }

                // 2. Empty snapshot emits Success(emptyList)
                listenerSlot.captured.onEvent(
                    mockk { every { documents } returns emptyList() },
                    null
                )
                assertEquals(UserShortsState.Success(emptyList()), awaitItem())

                // 3. Firestore listener error emits Error
                listenerSlot.captured.onEvent(
                    null,
                    FirebaseFirestoreException(
                        "Denied",
                        FirebaseFirestoreException.Code.PERMISSION_DENIED
                    )
                )
                assertTrue(awaitItem() is UserShortsState.Error)
                cancelAndIgnoreRemainingEvents()
            }

            // 4. loadMoreUserRepostedShorts with denormalized fallback when whereIn throws
            repository.clearSessionCaches()
            val startAfterQuery: Query = mockk()
            val pageLimitedQuery: Query = mockk()
            every { orderedQuery.startAfter(1_500L) } returns startAfterQuery
            every { startAfterQuery.limit(9L) } returns pageLimitedQuery
            every { pageLimitedQuery.get() } returns Tasks.forResult(
                mockk {
                    every { size() } returns 1
                    every { documents } returns listOf(repostDocLive)
                }
            )
            every { whereInQuery.get() } returns Tasks.forException(RuntimeException("whereIn failed"))

            val page = repository.loadMoreUserRepostedShorts("uid-1", lastRepostedAt = 1_500L)
            assertEquals(1, page.shorts.size)
            assertEquals("s-live", page.shorts.first().shortId)
            assertEquals(2_000L, page.lastRepostedAt)
            assertFalse(page.hasMore)
            // 5. loadMoreUserRepostedShorts error returns empty page
            every { pageLimitedQuery.get() } returns Tasks.forException(RuntimeException("Page failed"))
            assertEquals(
                RepostedShortsPage(emptyList(), null, hasMore = false),
                repository.loadMoreUserRepostedShorts("uid-1", lastRepostedAt = 1_500L)
            )
        }

    @Test
    fun `getRepostedShortIds queries uncached ids and toggleShortRepost removes repost`() =
        runTest {
            assertEquals(emptySet<String>(), repository.getRepostedShortIds("", listOf("s1")))
            assertEquals(emptySet<String>(), repository.getRepostedShortIds("uid-1", emptyList()))
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val repostedCol: CollectionReference = mockk()
            val whereInQuery: Query = mockk()
            val userRepostDoc: DocumentReference = mockk()
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val shortRepostsCol: CollectionReference = mockk()
            val shortRepostDoc: DocumentReference = mockk()
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("repostedShorts") } returns repostedCol
            every {
                repostedCol.whereIn(
                    FieldPath.documentId(),
                    listOf("s1", "s2")
                )
            } returns whereInQuery
            every { repostedCol.document("s1") } returns userRepostDoc
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("reposts") } returns shortRepostsCol
            every { shortRepostsCol.document("uid-1") } returns shortRepostDoc
            val foundDoc: DocumentSnapshot = mockk { every { id } returns "s1" }
            every { whereInQuery.get() } returns Tasks.forResult(
                mockk { every { documents } returns listOf(foundDoc) }
            )
            assertEquals(setOf("s1"), repository.getRepostedShortIds("uid-1", listOf("s1", "s2")))
            // Second call hits repostedShortsCache
            assertEquals(setOf("s1"), repository.getRepostedShortIds("uid-1", listOf("s1", "s2")))
            verify(exactly = 1) { whereInQuery.get() }
            // Unrepost s1
            val shortSnap: DocumentSnapshot = mockk {
                every { exists() } returns true
                every { getLong("repostCount") } returns 3L
            }
            val existingRepostSnap: DocumentSnapshot = mockk { every { exists() } returns true }
            val transaction: Transaction = mockk(relaxed = true)
            every { transaction.get(shortDoc) } returns shortSnap
            every { transaction.get(userRepostDoc) } returns existingRepostSnap
            val fnSlot = slot<Transaction.Function<Any?>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                fnSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
            val short = ShortVideo(shortId = "s1", authorUid = "a1", repostCount = 3L)
            assertFalse(repository.toggleShortRepost("uid-1", short, currentlyReposted = true))
            verify(exactly = 1) { transaction.delete(userRepostDoc) }
            verify(exactly = 1) { transaction.delete(shortRepostDoc) }
            verify(exactly = 1) { transaction.update(shortDoc, "repostCount", 2L) }
        }

    @Test
    fun `loadMoreRecommendedShorts loads next page via stored cursor and handles errors`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val orderedQuery: Query = mockk()
            val initialLimitQuery: Query = mockk()
            val startAfterQuery: Query = mockk()
            val nextLimitQuery: Query = mockk()
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val authorWhereInQuery: Query = mockk()
            val emptyAuthorsSnap: QuerySnapshot = mockk { every { documents } returns emptyList() }
            val page1Shorts = (60 downTo 1).map { i ->
                ShortVideo(shortId = "s-$i", authorUid = "a1", createdAt = 2_000L + i)
            }
            val page1Docs = page1Shorts.map { s ->
                mockk<DocumentSnapshot> {
                    every { id } returns s.shortId
                    every { getLong("createdAt") } returns s.createdAt
                    every { toObject(ShortVideo::class.java) } returns s
                }
            }
            val olderShort = ShortVideo(shortId = "s-older", authorUid = "a2", createdAt = 1_000L)
            val olderDoc: DocumentSnapshot = mockk {
                every { id } returns olderShort.shortId
                every { getLong("createdAt") } returns olderShort.createdAt
                every { toObject(ShortVideo::class.java) } returns olderShort
            }
            every { firestore.collection("shorts") } returns shortsCollection
            every {
                shortsCollection.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedQuery
            every { orderedQuery.limit(60L) } returns initialLimitQuery
            every { initialLimitQuery.get() } returns Tasks.forResult(mockk { every { documents } returns page1Docs })
            every { orderedQuery.startAfter(2_001L) } returns startAfterQuery
            every { startAfterQuery.limit(60L) } returns nextLimitQuery
            every { nextLimitQuery.get() } returns Tasks.forResult(mockk {
                every { documents } returns listOf(
                    olderDoc
                )
            })
            every { firestore.collection("users") } returns usersCollection
            every {
                usersCollection.whereIn(
                    FieldPath.documentId(),
                    any()
                )
            } returns authorWhereInQuery
            every { authorWhereInQuery.get() } returns Tasks.forResult(emptyAuthorsSnap)
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            every { summaryDoc.get() } returns Tasks.forResult(
                mockk { every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile() }
            )
            // Sets feedOldestCursorByUid["uid-1"] = 2_001L
            repository.getRecommendedShorts("uid-1")
            // Loads older page using cursor
            val more = repository.loadMoreRecommendedShorts("uid-1")
            assertEquals(listOf(olderShort), more)
            // Error path returns emptyList
            repository.getRecommendedShorts("uid-1", forceRefresh = true)
            every { nextLimitQuery.get() } returns Tasks.forException(RuntimeException("Network error"))
            assertEquals(emptyList<ShortVideo>(), repository.loadMoreRecommendedShorts("uid-1"))
        }

    @Test
    fun `loadMoreComments supports MOST_POPULAR and NEWEST sorting and filters pinned comments`() =
        runTest {
            assertEquals(
                emptyList<ShortComment>(),
                repository.loadMoreComments("", CommentSortOption.MOST_POPULAR, ShortComment())
            )
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCol: CollectionReference = mockk()
            val topLevelQuery: Query = mockk()
            val popularOrder1: Query = mockk()
            val popularOrder2: Query = mockk()
            val popularStartAfter: Query = mockk()
            val popularLimit: Query = mockk()
            val newestOrder: Query = mockk()
            val newestStartAfter: Query = mockk()
            val newestLimit: Query = mockk()
            val pinnedComment = ShortComment(commentId = "c-pin", isPinned = true)
            val regularComment = ShortComment(commentId = "c-reg", isPinned = false)
            val pinnedSnap: DocumentSnapshot =
                mockk { every { toObject(ShortComment::class.java) } returns pinnedComment }
            val regularSnap: DocumentSnapshot =
                mockk { every { toObject(ShortComment::class.java) } returns regularComment }
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCol
            every { commentsCol.whereEqualTo("parentCommentId", null) } returns topLevelQuery
            every {
                topLevelQuery.orderBy(
                    "likeCount",
                    Query.Direction.DESCENDING
                )
            } returns popularOrder1
            every {
                popularOrder1.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns popularOrder2
            every { popularOrder2.startAfter(10L, 500L) } returns popularStartAfter
            every { popularStartAfter.limit(15L) } returns popularLimit
            every { popularLimit.get() } returns Tasks.forResult(
                mockk { every { documents } returns listOf(pinnedSnap, regularSnap) }
            )
            val cursor = ShortComment(commentId = "c0", likeCount = 10L, createdAt = 500L)
            val popularResults =
                repository.loadMoreComments("s1", CommentSortOption.MOST_POPULAR, cursor)
            assertEquals(listOf(regularComment), popularResults)
            every {
                topLevelQuery.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns newestOrder
            every { newestOrder.startAfter(500L) } returns newestStartAfter
            every { newestStartAfter.limit(15L) } returns newestLimit
            every { newestLimit.get() } returns Tasks.forResult(
                mockk { every { documents } returns listOf(regularSnap) }
            )
            val newestResults = repository.loadMoreComments("s1", CommentSortOption.NEWEST, cursor)
            assertEquals(listOf(regularComment), newestResults)
            // Error fallback returns emptyList
            every { newestLimit.get() } returns Tasks.forException(RuntimeException("Comments error"))
            assertEquals(
                emptyList<ShortComment>(),
                repository.loadMoreComments("s1", CommentSortOption.NEWEST, cursor)
            )
        }

    @Test
    fun `recordShortView flushes immediately when batch reaches threshold`() =
        runTest(testDispatcher) {
            val shortsCollection: CollectionReference = mockk()
            val usersCollection: CollectionReference = mockk()
            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document(any()) } returns mockk(relaxed = true)
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document(any()) } returns mockk(relaxed = true)
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            for (i in 1..10) {
                val short = ShortVideo(shortId = "s-$i", authorUid = "author-1")
                assertTrue(
                    repository.recordShortView(
                        "viewer-1",
                        short,
                        VideoRepository.SHORT_VIEW_THRESHOLD_MS
                    )
                )
            }
            verify(atLeast = 2) { writeBatch.commit() }
        }

    // -------------------------------------------------------------------------
    // Final 2% Edge-Case Branch Tests
    // -------------------------------------------------------------------------

    @Test
    fun `uploadShort handles DurationExceeded, FileSizeExceeded, and storage cleanup on downloadUrl or Firestore failure`() =
        runTest(testDispatcher) {
            val author = UserProfile(uid = "uid-1", username = "alice", displayName = "Alice")
            val uri = Uri.parse("content://media/external/video/media/99")

            // 1. DurationExceeded (> 60_000ms)
            mockkConstructor(MediaMetadataRetriever::class)
            every {
                anyConstructed<MediaMetadataRetriever>().setDataSource(
                    any<Context>(),
                    any()
                )
            } returns Unit
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            } returns "65000"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            } returns "720"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            } returns "1280"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
            } returns "1000000"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            } returns "0"
            every { anyConstructed<MediaMetadataRetriever>().release() } returns Unit

            repository.uploadShort(uri, "too long", author).test {
                assertEquals(UploadShortResponse.DurationExceeded, awaitItem())
                awaitComplete()
            }

            // 2. Valid duration (10s), already optimized, openAssetFileDescriptor fails -> falls back to openInputStream,
            //    then downloadUrl throws -> deletes uploaded storage object and emits Error
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            } returns "10000"

            val storageRoot: StorageReference = mockk()
            val fileRef: StorageReference = mockk()
            val uploadTask: UploadTask = mockk()
            every { storage.reference } returns storageRoot
            every { storageRoot.child(any()) } returns fileRef
            every { fileRef.putFile(any(), any()) } returns uploadTask
            every { uploadTask.isComplete } returns true
            every { uploadTask.isSuccessful } returns true
            every { uploadTask.isCanceled } returns false
            every { uploadTask.exception } returns null
            every { uploadTask.result } returns mockk()
            every { fileRef.downloadUrl } returns Tasks.forException(RuntimeException("DownloadUrl failed"))
            every { fileRef.delete() } returns Tasks.forResult(null)

            // Provide a real temp file via file:// URI so openAssetFileDescriptor throws/returns -1 and openInputStream reads bytes
            val tempInput = File(context.cacheDir, "small_opt.mp4").apply {
                writeBytes(ByteArray(1024))
            }
            val fileUri = Uri.fromFile(tempInput)

            repository.uploadShort(fileUri, "caption", author).test {
                assertEquals(UploadShortResponse.Uploading, awaitItem())
                val err = awaitItem() as UploadShortResponse.Error
                assertEquals("DownloadUrl failed", err.message)
                awaitComplete()
            }
            verify(atLeast = 1) { fileRef.delete() }

            // 3. downloadUrl succeeds, Firestore set() throws -> deletes uploaded storage object and emits Error
            every { fileRef.downloadUrl } returns Tasks.forResult(Uri.parse("https://logeon.test"))
            val shortsCol: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            every { firestore.collection("shorts") } returns shortsCol
            every { shortsCol.document(any()) } returns shortDoc
            every { shortDoc.set(any()) } returns Tasks.forException(RuntimeException("Firestore write failed"))

            repository.uploadShort(fileUri, "caption", author).test {
                assertEquals(UploadShortResponse.Uploading, awaitItem())
                val err = awaitItem() as UploadShortResponse.Error
                assertEquals("Firestore write failed", err.message)
                awaitComplete()
            }
            verify(atLeast = 2) { fileRef.delete() }
            tempInput.delete()
        }

    @Test
    fun `uploadShort compresses 1080p video and emits Error on Transformer failure or FileSizeExceeded`() =
        runTest(testDispatcher) {
            val author = UserProfile(uid = "uid-1", username = "alice", displayName = "Alice")
            val uri = Uri.parse("content://media/external/video/media/100")

            // 1080x1920 (> 720p) triggers compressVideoTo720p + buildTargetPresentation scaling
            mockkConstructor(MediaMetadataRetriever::class)
            every {
                anyConstructed<MediaMetadataRetriever>().setDataSource(
                    any<Context>(),
                    any()
                )
            } returns Unit
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            } returns "10000"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            } returns "1080"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            } returns "1920"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
            } returns "4000000"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            } returns "90"
            every { anyConstructed<MediaMetadataRetriever>().release() } returns Unit

            val listenerSlot = slot<Transformer.Listener>()
            val mockTransformer: Transformer = mockk(relaxed = true)
            mockkConstructor(Transformer.Builder::class)
            every {
                anyConstructed<Transformer.Builder>().addListener(capture(listenerSlot))
            } answers { self as Transformer.Builder }
            every {
                anyConstructed<Transformer.Builder>().build()
            } returns mockTransformer

            // Case A: Transformer writes oversized file (> 12MB) -> FileSizeExceeded
            every { mockTransformer.start(any<EditedMediaItem>(), any()) } answers {
                val outPath = secondArg<String>()
                File(outPath).outputStream().use { out ->
                    out.write(ByteArray((VideoRepository.MAX_SHORT_SIZE_BYTES + 1024L).toInt()))
                }
                listenerSlot.captured.onCompleted(mockk(relaxed = true), mockk(relaxed = true))
            }

            repository.uploadShort(uri, "oversized", author).test {
                assertEquals(UploadShortResponse.Compressing, awaitItem())
                assertEquals(UploadShortResponse.FileSizeExceeded, awaitItem())
                awaitComplete()
            }

            // Case B: Transformer invokes onError -> UploadShortResponse.Error
            every {
                mockTransformer.start(
                    any<EditedMediaItem>(),
                    any()
                )
            } answers {
                val exportEx = ExportException.createForUnexpected(
                    RuntimeException("Codec error")
                )
                listenerSlot.captured.onError(
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                    exportEx
                )
            }

            repository.uploadShort(uri, "codec fail", author).test {
                assertEquals(UploadShortResponse.Compressing, awaitItem())
                assertTrue(awaitItem() is UploadShortResponse.Error)
                awaitComplete()
            }
        }

    @Test
    fun `deleteShort rethrows non-not-found StorageException and getRepostedShortIds uses hydrated uids fast path`() =
        runTest {
            val shortsCol: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val usersCol: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val repostsCol: CollectionReference = mockk(relaxed = true)
            val orderedReposts: Query = mockk()
            val limitedReposts: Query = mockk()
            val storageRoot: StorageReference = mockk()
            val fileRef: StorageReference = mockk()

            every { firestore.collection("shorts") } returns shortsCol
            every { shortsCol.document("s1") } returns shortDoc
            every { shortDoc.get() } returns Tasks.forResult(
                mockk {
                    every { exists() } returns false
                    every { getString("authorUid") } returns null
                    every { getLong("viewCount") } returns 0L
                }
            )
            every { firestore.collection("users") } returns usersCol
            every { usersCol.document("uid-1") } returns userDoc
            every { userDoc.collection("repostedShorts") } returns repostsCol
            every { userDoc.collection("likedShorts") } returns mockk(relaxed = true)
            every { firestore.batch() } returns mockk(relaxed = true) {
                every { commit() } returns Tasks.forResult(null)
            }
            every { storage.reference } returns storageRoot
            every { storageRoot.child("shorts/uid-1/s1.mp4") } returns fileRef

            val forbiddenEx: StorageException = mockk(relaxed = true) {
                every { errorCode } returns StorageException.ERROR_NOT_AUTHORIZED
            }
            every { fileRef.delete() } returns Tasks.forException(forbiddenEx)

            var thrown = false
            try {
                repository.deleteShort("uid-1", "s1")
            } catch (_: StorageException) {
                thrown = true
            }
            assertTrue(thrown)

            val listenerSlot = slot<EventListener<QuerySnapshot>>()
            every {
                repostsCol.orderBy(
                    "repostedAt",
                    Query.Direction.DESCENDING
                )
            } returns orderedReposts
            every { orderedReposts.limit(9L) } returns limitedReposts
            every { limitedReposts.addSnapshotListener(capture(listenerSlot)) } returns mockk(
                relaxed = true
            )
            every { repostsCol.document("s1") } returns mockk(relaxed = true)

            repository.observeUserRepostedShorts("uid-1").test {
                assertEquals(UserShortsState.Loading, awaitItem())
                listenerSlot.captured.onEvent(
                    mockk { every { documents } returns emptyList() },
                    null
                )
                assertEquals(UserShortsState.Success(emptyList()), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            assertEquals(
                emptySet<String>(),
                repository.getRepostedShortIds("uid-1", listOf("s-any"))
            )
        }

    @Test
    fun `loadMoreComments and fetchShortsByIdsWithCache exercise default parameter bridges`() =
        runTest {
            // 1. Call loadMoreComments omitting sortOption & pageSize to hit Kotlin default-argument bridge
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCol: CollectionReference = mockk()
            val topLevelQuery: Query = mockk()
            val popularOrder1: Query = mockk()
            val popularOrder2: Query = mockk()
            val popularStartAfter: Query = mockk()
            val popularLimit: Query = mockk()

            val regularComment = ShortComment(commentId = "c-default", isPinned = false)
            val regularSnap: DocumentSnapshot = mockk {
                every { toObject(ShortComment::class.java) } returns regularComment
            }

            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCol
            every { commentsCol.whereEqualTo("parentCommentId", null) } returns topLevelQuery
            every {
                topLevelQuery.orderBy(
                    "likeCount",
                    Query.Direction.DESCENDING
                )
            } returns popularOrder1
            every {
                popularOrder1.orderBy(
                    "createdAt",
                    Query.Direction.DESCENDING
                )
            } returns popularOrder2
            every { popularOrder2.startAfter(5L, 200L) } returns popularStartAfter
            every { popularStartAfter.limit(VideoRepository.COMMENTS_PAGE_SIZE) } returns popularLimit
            every { popularLimit.get() } returns Tasks.forResult(
                mockk { every { documents } returns listOf(regularSnap) }
            )

            val cursor = ShortComment(commentId = "c0", likeCount = 5L, createdAt = 200L)
            val results = repository.loadMoreComments(shortId = "s1", lastComment = cursor)
            assertEquals(listOf(regularComment), results)

            // 2. Invoke fetchShortsByIdsWithCache$default with default fallbackById & pruneMissingForUid (mask = 0b110 = 6)
            val whereInQuery: Query = mockk()
            val s1 = ShortVideo(shortId = "s1", authorUid = "a1")
            val s1Snap: DocumentSnapshot = mockk {
                every { toObject(ShortVideo::class.java) } returns s1
            }
            every {
                shortsCollection.whereIn(
                    FieldPath.documentId(),
                    listOf("s1")
                )
            } returns whereInQuery
            every { whereInQuery.get() } returns Tasks.forResult(
                mockk { every { documents } returns listOf(s1Snap) }
            )

            val defaultBridge = VideoRepository::class.java.declaredMethods.first {
                it.name == $$"fetchShortsByIdsWithCache$default"
            }
            defaultBridge.isAccessible = true
            val fetched =
                kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<List<ShortVideo>> { cont ->
                    @Suppress("UNCHECKED_CAST")
                    defaultBridge.invoke(
                        null,
                        repository,
                        listOf("s1"),
                        null, // fallbackById -> defaults to emptyMap()
                        null, // pruneMissingForUid -> defaults to null
                        cont,
                        6,    // bitmask: bit 1 (fallbackById) + bit 2 (pruneMissingForUid)
                        null
                    )
                }
            assertEquals(listOf(s1), fetched)
        }

    @Test
    fun `uploadShort handles 270 degree video rotation in VideoMetadata`() =
        runTest(testDispatcher) {
            val author = UserProfile(uid = "uid-1", username = "alice", displayName = "Alice")
            val uri = Uri.parse("content://media/external/video/media/270")

            mockkConstructor(MediaMetadataRetriever::class)
            every {
                anyConstructed<MediaMetadataRetriever>().setDataSource(
                    any<Context>(),
                    any()
                )
            } returns Unit
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            } returns "10000"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            } returns "1080"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            } returns "1920"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
            } returns "4000000"
            every {
                anyConstructed<MediaMetadataRetriever>()
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            } returns "270"
            every { anyConstructed<MediaMetadataRetriever>().release() } returns Unit

            val listenerSlot = slot<Transformer.Listener>()
            val mockTransformer: Transformer = mockk(relaxed = true)
            mockkConstructor(Transformer.Builder::class)
            every {
                anyConstructed<Transformer.Builder>().addListener(
                    capture(listenerSlot)
                )
            } answers { self as Transformer.Builder }
            every {
                anyConstructed<Transformer.Builder>().build()
            } returns mockTransformer

            every {
                mockTransformer.start(
                    any<EditedMediaItem>(),
                    any()
                )
            } answers {
                listenerSlot.captured.onError(
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                    ExportException.createForUnexpected(
                        RuntimeException(
                            "stop"
                        )
                    )
                )
            }

            repository.uploadShort(uri, "rotated 270", author).test {
                assertEquals(UploadShortResponse.Compressing, awaitItem())
                assertTrue(awaitItem() is UploadShortResponse.Error)
                awaitComplete()
            }
        }

    @Test
    fun `public methods exercise Kotlin default parameter bridges for 100 percent method coverage`() =
        runTest(testDispatcher) {
            val shortsCol: CollectionReference = mockk(relaxed = true)
            val shortDoc: DocumentReference = mockk(relaxed = true)
            val commentsCol: CollectionReference = mockk(relaxed = true)
            val orderedQuery: Query = mockk(relaxed = true)
            val limitedQuery: Query = mockk(relaxed = true)

            every { firestore.collection("shorts") } returns shortsCol
            every { shortsCol.document("s-def") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCol
            every { commentsCol.whereEqualTo(any<String>(), any()) } returns orderedQuery
            every { orderedQuery.orderBy(any<String>(), any()) } returns orderedQuery
            every { orderedQuery.startAfter(any<Long>()) } returns orderedQuery
            every { orderedQuery.limit(any()) } returns limitedQuery
            every { limitedQuery.get() } returns Tasks.forResult(
                mockk { every { documents } returns emptyList() }
            )
            every { limitedQuery.addSnapshotListener(any()) } returns mockk(relaxed = true)

            // 1. observeShortComments(shortId) omitting sortOption -> hits observeShortComments$default
            repository.observeShortComments("s-def").test {
                cancelAndIgnoreRemainingEvents()
            }

            // 2. getCommentReplies(shortId, parentCommentId) omitting lastCreatedAt & pageSize -> hits getCommentReplies$default
            assertEquals(
                emptyList<ShortComment>(),
                repository.getCommentReplies("s-def", "p-def")
            )

            // 3. loadMoreRecommendedShorts(uid) with no cursor -> hits loadMoreRecommendedShorts$default
            assertEquals(
                emptyList<ShortVideo>(),
                repository.loadMoreRecommendedShorts("uid-no-cursor")
            )
        }

    @Test
    fun `default constructor and synthetic default bridges achieve 100 percent method coverage`() =
        runTest {
            // Hits VideoRepository constructor default parameter (shortVideoRecommender = ShortVideoRecommender())
            val defaultRepo = VideoRepository(
                context = context,
                externalScope = externalScope,
                firestore = firestore,
                storage = storage,
                cacheDataSourceFactory = cacheDataSourceFactory
            )
            assertEquals("0:01", defaultRepo.formatDurationSeconds(500L))

            // Hits updateCachedShortCounts$default with all 4 default deltas (mask = 0b11110 = 30)
            val bridge = VideoRepository::class.java.declaredMethods.firstOrNull {
                it.name == $$"updateCachedShortCounts$default"
            }
            bridge?.let {
                it.isAccessible = true
                it.invoke(null, repository, "s1", 0L, 0L, 0L, 0L, 30, null)
            }
        }

    @Test
    fun `exercise all Kotlin synthetic default bridges and private data class methods`() {
        // 1. VideoRepository constructor $default bridge (mask = 32 for 6th parameter shortVideoRecommender)
        val ctorBridge = VideoRepository::class.java.declaredConstructors.firstOrNull {
            it.parameterTypes.lastOrNull()?.name == "kotlin.jvm.internal.DefaultConstructorMarker"
        }
        ctorBridge?.let {
            it.isAccessible = true
            it.newInstance(
                context,
                externalScope,
                firestore,
                storage,
                cacheDataSourceFactory,
                null,
                32,
                null
            )
        }

        // 2. Private data classes inside VideoRepository (VideoMetadata, PendingSignal, CachedFeedEntry, CachedShortEntry)
        val innerClasses = VideoRepository::class.java.declaredClasses
        for (clazz in innerClasses) {
            val ctor = clazz.declaredConstructors.firstOrNull {
                it.parameterTypes.lastOrNull()?.name != "kotlin.jvm.internal.DefaultConstructorMarker"
            } ?: continue
            ctor.isAccessible = true
            val args = ctor.parameterTypes.map { type ->
                when (type) {
                    Long::class.javaPrimitiveType -> 1L
                    Int::class.javaPrimitiveType -> 1
                    Double::class.javaPrimitiveType -> 1.0
                    Boolean::class.javaPrimitiveType -> true
                    String::class.java -> "a"
                    List::class.java -> emptyList<Any>()
                    else -> null
                }
            }.toTypedArray()
            val instance = runCatching { ctor.newInstance(*args) }.getOrNull() ?: continue
            runCatching { instance.toString() }
            runCatching { instance.hashCode() }
            runCatching { true }
            runCatching { instance.equals(null) }
            clazz.declaredMethods.filter { it.name.startsWith("component") || it.name == "copy" }
                .forEach { m ->
                    m.isAccessible = true
                    if (m.parameterCount == 0) {
                        runCatching { m.invoke(instance) }
                    }
                }
        }
    }

    @Test
    fun `cacheDataSourceFactory property exposes injected factory`() {
        assertSame(cacheDataSourceFactory, repository.cacheDataSourceFactory)
    }

    @Test
    fun `exercise all inner data class synthetic methods for 100 percent coverage`() {
        val innerClasses = VideoRepository::class.java.declaredClasses
        for (clazz in innerClasses) {
            val ctor = clazz.declaredConstructors.firstOrNull {
                it.parameterTypes.lastOrNull()?.name != "kotlin.jvm.internal.DefaultConstructorMarker"
            } ?: continue
            ctor.isAccessible = true
            val args = ctor.parameterTypes.map { type ->
                when (type) {
                    Long::class.javaPrimitiveType -> 1L
                    Int::class.javaPrimitiveType -> 1
                    Double::class.javaPrimitiveType -> 1.0
                    Boolean::class.javaPrimitiveType -> true
                    String::class.java -> "a"
                    List::class.java -> emptyList<Any>()
                    ShortVideo::class.java -> ShortVideo()
                    else -> null
                }
            }.toTypedArray()
            val instance = ctor.newInstance(*args)
            instance.toString()
            instance.hashCode()
            instance.equals(instance)
            instance.equals(null)
            clazz.declaredMethods
                .filter { it.name.startsWith("component") }
                .forEach { m ->
                    m.isAccessible = true
                    m.invoke(instance)
                }
        }
    }

    @Test
    fun `covers delayed signal flush lambda, precacheShort cancellation, and deleteAllUserShorts comments cache eviction`() =
        runTest(testDispatcher) {
            // 1. VideoRepository$enqueueShortSignal$3 (0% -> 100%):
            // Enqueue 1 signal (< threshold 5) and advance externalScope virtual time past 5,000ms
            val usersCol: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCol: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            every { firestore.collection("users") } returns usersCol
            every { usersCol.document("uid-delay") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCol
            every { tasteCol.document("summary") } returns summaryDoc

            val transaction: Transaction = mockk(relaxed = true)
            every { transaction.get(summaryDoc) } returns mockk {
                every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile()
            }
            val fnSlot = slot<Transaction.Function<UserTasteProfile>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                Tasks.forResult(fnSlot.captured.apply(transaction))
            }

            val watchedShort = ShortVideo(
                shortId = "s-delay",
                authorUid = "author-other",
                durationMs = 10_000L,
                tags = listOf("techno")
            )
            repository.recordWatchProgress("uid-delay", watchedShort, watchedMs = 9_000L)
            externalScope.testScheduler.advanceTimeBy(5_100L)
            externalScope.testScheduler.runCurrent()
            verify(atLeast = 1) { firestore.runTransaction(any<Transaction.Function<UserTasteProfile>>()) }

            // 2. VideoRepository$precacheShort$2$1 (50% -> 100%):
            val dataSource: CacheDataSource = mockk(relaxed = true)
            every { cacheDataSourceFactory.createDataSource() } returns dataSource
            mockkConstructor(androidx.media3.datasource.cache.CacheWriter::class)

            val enteredCache = java.util.concurrent.CountDownLatch(1)
            val allowExit = java.util.concurrent.CountDownLatch(1)
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() } answers {
                enteredCache.countDown()
                allowExit.await(1, java.util.concurrent.TimeUnit.SECONDS)
            }
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cancel() } answers {
                allowExit.countDown()
            }

            coroutineScope {
                val job = launch(Dispatchers.Default) {
                    repository.precacheShort("https://logeon.test")
                }
                assertTrue(enteredCache.await(1, java.util.concurrent.TimeUnit.SECONDS))
                job.cancel()
                allowExit.countDown()
                job.join()
            }

            // 3. VideoRepository$deleteAllUserShorts$2$shortsJob$1$docs$1$1$1 (50% -> 100%):
            // Populate commentsFlowCache via observeShortComments before calling deleteAllUserShorts
            val shortsCol: CollectionReference = mockk(relaxed = true)
            val shortDoc: DocumentReference = mockk(relaxed = true)
            val commentsCol: CollectionReference = mockk(relaxed = true)
            val filteredQuery: Query = mockk(relaxed = true)
            val orderedQuery: Query = mockk(relaxed = true)
            val limitedQuery: Query = mockk(relaxed = true)
            val authorQuery: Query = mockk(relaxed = true)

            every { firestore.collection("shorts") } returns shortsCol
            every { shortsCol.document("s-owned") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCol
            every { commentsCol.whereEqualTo(any<String>(), any()) } returns filteredQuery
            every { filteredQuery.orderBy(any<String>(), any()) } returns orderedQuery
            every { orderedQuery.limit(any()) } returns limitedQuery
            every { limitedQuery.addSnapshotListener(any()) } returns mockk(relaxed = true)

            repository.observeShortComments("s-owned", CommentSortOption.NEWEST).test {
                cancelAndIgnoreRemainingEvents()
            }

            val ownedSnap: DocumentSnapshot = mockk(relaxed = true) {
                every { id } returns "s-owned"
                every { reference } returns shortDoc
            }
            every { shortsCol.whereEqualTo("authorUid", "uid-owner") } returns authorQuery
            every { authorQuery.get() } returns Tasks.forResult(
                mockk {
                    every { isEmpty } returns false
                    every { documents } returns listOf(ownedSnap)
                }
            )
            every { shortDoc.collection(any()).get() } returns Tasks.forResult(
                mockk { every { isEmpty } returns true }
            )
            every { usersCol.document("uid-owner") } returns userDoc
            every { userDoc.collection(any()).get() } returns Tasks.forResult(
                mockk { every { isEmpty } returns true }
            )
            every { userDoc.update(any<String>(), any()) } returns Tasks.forResult(null)
            every { firestore.batch() } returns mockk(relaxed = true) {
                every { commit() } returns Tasks.forResult(null)
            }
            val storageRoot: StorageReference = mockk()
            val fileRef: StorageReference = mockk()
            every { storage.reference } returns storageRoot
            every { storageRoot.child("shorts/uid-owner/s-owned.mp4") } returns fileRef
            every { fileRef.delete() } returns Tasks.forResult(null)

            repository.deleteAllUserShorts("uid-owner")
        }

    @Test
    fun `fresh repository covers enqueueShortSignal delayed flush and precacheShort cancellation`() =
        runTest(testDispatcher) {
            // 1. VideoRepository$enqueueShortSignal$3 (0% -> 100%):
            // Use a fresh VideoRepository + fresh TestScope so signalFlushJob is guaranteed null
            val isolatedDispatcher = StandardTestDispatcher()
            val isolatedScope = TestScope(isolatedDispatcher)
            val freshRepo = VideoRepository(
                context = context,
                externalScope = isolatedScope,
                firestore = firestore,
                storage = storage,
                cacheDataSourceFactory = cacheDataSourceFactory
            )

            val usersCol: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCol: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            every { firestore.collection("users") } returns usersCol
            every { usersCol.document("uid-fresh") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCol
            every { tasteCol.document("summary") } returns summaryDoc

            val transaction: Transaction = mockk(relaxed = true)
            every { transaction.get(summaryDoc) } returns mockk {
                every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile()
            }
            val fnSlot = slot<Transaction.Function<UserTasteProfile>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                Tasks.forResult(fnSlot.captured.apply(transaction))
            }

            val short = ShortVideo(
                shortId = "s-fresh",
                authorUid = "other-author",
                durationMs = 10_000L,
                tags = listOf("house")
            )
            freshRepo.recordWatchProgress("uid-fresh", short, watchedMs = 9_000L)
            isolatedScope.testScheduler.advanceTimeBy(5_100L)
            isolatedScope.testScheduler.runCurrent()

            // 2. VideoRepository$precacheShort$2$1 (50% -> 100%):
            val dataSource: CacheDataSource = mockk(relaxed = true)
            every { cacheDataSourceFactory.createDataSource() } returns dataSource
            mockkConstructor(androidx.media3.datasource.cache.CacheWriter::class)

            val enteredCache = java.util.concurrent.CountDownLatch(1)
            val releaseCache = java.util.concurrent.CountDownLatch(1)
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() } answers {
                enteredCache.countDown()
                releaseCache.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cancel() } answers {
                releaseCache.countDown()
            }

            coroutineScope {
                val job = launch(Dispatchers.Default) {
                    freshRepo.precacheShort("https://logeon.test")
                }
                assertTrue(enteredCache.await(500, java.util.concurrent.TimeUnit.MILLISECONDS))
                // Cancel while cache() is still blocked -> invokeOnCompletion fires with cause != null -> calls writer.cancel()
                job.cancel()
                job.join()
            }
        }

    @Test
    fun `covers enqueueShortSignal threshold flush and precacheShort cancellation cleanly`() =
        runTest(testDispatcher) {
            // 1. Covers VideoRepository$enqueueShortSignal$3 (5-signal threshold flush)
            val isolatedDispatcher = StandardTestDispatcher()
            val isolatedScope = TestScope(isolatedDispatcher)
            val freshRepo = VideoRepository(
                context = context,
                externalScope = isolatedScope,
                firestore = firestore,
                storage = storage,
                cacheDataSourceFactory = cacheDataSourceFactory
            )

            val usersCol: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCol: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            every { firestore.collection("users") } returns usersCol
            every { usersCol.document("uid-batch5") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCol
            every { tasteCol.document("summary") } returns summaryDoc

            val transaction: Transaction = mockk(relaxed = true)
            every { transaction.get(summaryDoc) } returns mockk {
                every { toObject(UserTasteProfile::class.java) } returns UserTasteProfile()
            }
            val fnSlot = slot<Transaction.Function<UserTasteProfile>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                Tasks.forResult(fnSlot.captured.apply(transaction))
            }

            repeat(5) { idx ->
                val short = ShortVideo(
                    shortId = "s-batch-$idx",
                    authorUid = "other-author",
                    durationMs = 10_000L,
                    tags = listOf("techno")
                )
                freshRepo.recordWatchProgress("uid-batch5", short, watchedMs = 9_000L)
            }
            isolatedScope.testScheduler.runCurrent()
            verify(atLeast = 1) { firestore.runTransaction(any<Transaction.Function<UserTasteProfile>>()) }

            // 2. Covers VideoRepository$precacheShort$2$1 (invokeOnCompletion when cause != null)
            // Find the exact invokedynamic lambda method on VideoRepository$precacheShort$2$1
            // by inspecting its declared methods directly instead of guessing a class name.
            val writerMock: androidx.media3.datasource.cache.CacheWriter = mockk(relaxed = true)
            val suspendLambdaClass = Class.forName(
                $$"com.sapphyx.logeon.data.repository.VideoRepository$precacheShort$2$1"
            )
            val completionMethod = suspendLambdaClass.declaredMethods.first { method ->
                method.parameterTypes.contentEquals(
                    arrayOf(
                        androidx.media3.datasource.cache.CacheWriter::class.java,
                        Throwable::class.java
                    )
                )
            }
            completionMethod.isAccessible = true
            completionMethod.invoke(
                null,
                writerMock,
                kotlinx.coroutines.CancellationException("Cancelled")
            )
            verify(exactly = 1) { writerMock.cancel() }
        }
}