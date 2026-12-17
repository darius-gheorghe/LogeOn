package com.sapphyx.logeon.test.data.repository.video

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.transformer.Composition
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
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.WriteBatch
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageReference
import com.google.firebase.storage.UploadTask
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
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
        externalScope = TestScope(testDispatcher)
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
        mockkConstructor(MediaMetadataRetriever::class)
        every {
            anyConstructed<MediaMetadataRetriever>().setDataSource(eq(context), eq(uri))
        } returns Unit
        every {
            anyConstructed<MediaMetadataRetriever>().extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )
        } returns "25000"
        every { anyConstructed<MediaMetadataRetriever>().release() } returns Unit

        assertEquals(25_000L, repository.extractVideoDurationMs(uri))

        every {
            anyConstructed<MediaMetadataRetriever>().setDataSource(eq(context), eq(uri))
        } throws RuntimeException("Corrupt file")
        assertEquals(0L, repository.extractVideoDurationMs(uri))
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
        mockMetadataDuration(uri, "61000")

        repository.uploadShort(uri, "caption", UserProfile(uid = "u1")).test {
            assertEquals(UploadShortResponse.DurationExceeded, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `uploadShort emits FileSizeExceeded when compressed output exceeds 5MB`() = runTest {
        val uri = Uri.parse("content://media/external/video/large")
        mockMetadataDuration(uri, "15000")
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
        mockMetadataDuration(uri, "15000")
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
        mockMetadataDuration(uri, "15000")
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
    fun `uploadShort uploads compressed file, writes Firestore document, and emits Success`() =
        runTest {
            val uri = Uri.parse("content://media/external/video/ok")
            mockMetadataDuration(uri, "12000")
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
            every { fileRef.downloadUrl } returns Tasks.forResult(Uri.parse("https://example.com"))
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document(any()) } returns shortDoc
            every { shortDoc.set(any()) } returns Tasks.forResult(null)
            val profile = UserProfile(
                uid = "uid-1",
                username = "alex",
                displayName = "Alex",
                photoUrl = "https://example.com"
            )
            repository.uploadShort(uri, "  Awesome night!  ", profile, clubPlaceId = "club-9")
                .test {
                    assertEquals(UploadShortResponse.Compressing, awaitItem())
                    assertEquals(UploadShortResponse.Uploading, awaitItem())
                    val success = awaitItem() as UploadShortResponse.Success
                    assertEquals("uid-1", success.shortVideo.authorUid)
                    assertEquals("alex", success.shortVideo.authorUsername)
                    assertEquals("Awesome night!", success.shortVideo.caption)
                    assertEquals("https://example.com", success.shortVideo.videoUrl)
                    assertEquals(12_000L, success.shortVideo.durationMs)
                    assertEquals("club-9", success.shortVideo.clubPlaceId)
                    awaitComplete()
                }
        }

    @Test
    fun `observeUserShorts emits Loading, Success sorted newest first, Error, and reuses SharedFlow listener`() =
        runTest(testDispatcher) {
            val collection: CollectionReference = mockk()
            val whereQuery: Query = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<QuerySnapshot>>()
            every { firestore.collection("shorts") } returns collection
            every { collection.whereEqualTo("authorUid", "uid-1") } returns whereQuery
            every { whereQuery.addSnapshotListener(capture(listenerSlot)) } returns registration
            repository.observeUserShorts("uid-1").test {
                assertEquals(UserShortsState.Loading, awaitItem())
                val olderDoc: DocumentSnapshot = mockk {
                    every { toObject(ShortVideo::class.java) } returns ShortVideo(
                        shortId = "s-old",
                        authorUid = "uid-1",
                        createdAt = 100L
                    )
                }
                val newerDoc: DocumentSnapshot = mockk {
                    every { toObject(ShortVideo::class.java) } returns ShortVideo(
                        shortId = "s-new",
                        authorUid = "uid-1",
                        createdAt = 300L
                    )
                }
                val querySnap: QuerySnapshot = mockk {
                    every { documents } returns listOf(olderDoc, newerDoc)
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
            verify(exactly = 1) { whereQuery.addSnapshotListener(any()) }
            externalScope.advanceTimeBy(5_001L.milliseconds)
            verify(exactly = 1) { registration.remove() }
        }

    @Test
    fun `deleteShort removes Firestore doc and ignores missing storage file`() = runTest {
        val collection: CollectionReference = mockk()
        val docRef: DocumentReference = mockk()
        val emptySubSnap: QuerySnapshot = mockk { every { isEmpty } returns true }
        val subCol: CollectionReference = mockk {
            every { get() } returns Tasks.forResult(emptySubSnap)
        }
        val rootRef: StorageReference = mockk()
        val fileRef: StorageReference = mockk()
        every { firestore.collection("shorts") } returns collection
        every { collection.document("s1") } returns docRef
        every { docRef.collection(any()) } returns subCol
        every { docRef.delete() } returns Tasks.forResult(null)
        every { storage.reference } returns rootRef
        every { rootRef.child("shorts/uid-1/s1.mp4") } returns fileRef
        val notFoundException: StorageException = mockk {
            every { errorCode } returns StorageException.ERROR_OBJECT_NOT_FOUND
        }
        every { fileRef.delete() } returns Tasks.forException(notFoundException)
        repository.deleteShort(uid = "uid-1", shortId = "s1")
        verify(exactly = 1) { docRef.collection("likes") }
        verify(exactly = 1) { docRef.collection("comments") }
        verify(exactly = 1) { docRef.delete() }
        verify(exactly = 1) { fileRef.delete() }
    }

    @Test
    fun `deleteAllUserShorts deletes every Firestore doc, Storage object, and evicts cache`() =
        runTest(testDispatcher) {
            val collection: CollectionReference = mockk()
            val whereQuery: Query = mockk()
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
            val writeBatch: WriteBatch = mockk()
            val rootRef: StorageReference = mockk()
            val fileRef: StorageReference = mockk()
            val emptySubSnap: QuerySnapshot = mockk { every { isEmpty } returns true }
            val subCol: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(emptySubSnap)
            }
            every { doc1.collection(any()) } returns subCol
            every { firestore.collection("shorts") } returns collection
            every { collection.whereEqualTo("authorUid", "uid-1") } returns whereQuery
            every { whereQuery.addSnapshotListener(capture(listenerSlot)) } returns registration
            every { whereQuery.get() } returns Tasks.forResult(querySnapshot)
            every { firestore.batch() } returns writeBatch
            every { writeBatch.delete(doc1) } returns writeBatch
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
            verify(exactly = 2) { whereQuery.addSnapshotListener(any()) }
        }

    @Test
    fun `extractVideoDurationMs returns 0L when metadata is null and rethrows CancellationException`() =
        runTest {
            val uri = Uri.parse("content://media/external/video/null-meta")
            mockkConstructor(MediaMetadataRetriever::class)
            every {
                anyConstructed<MediaMetadataRetriever>().setDataSource(eq(context), eq(uri))
            } returns Unit
            every {
                anyConstructed<MediaMetadataRetriever>().extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION
                )
            } returns null
            every { anyConstructed<MediaMetadataRetriever>().release() } returns Unit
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
    fun `uploadShort uses fallback error message when exception message is null`() = runTest {
        val uri = Uri.parse("content://media/external/video/null-err")
        mockMetadataDuration(uri, "10000")
        val transformer: Transformer = mockk(relaxed = true)
        mockkConstructor(Transformer.Builder::class)
        every { anyConstructed<Transformer.Builder>().setLooper(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().setVideoMimeType(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().setAudioMimeType(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().addListener(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().build() } returns transformer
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
            mockMetadataDuration(uri, "10000")
            val started = CompletableDeferred<Unit>()
            val transformer: Transformer = mockk(relaxed = true)
            mockkConstructor(Transformer.Builder::class)
            every { anyConstructed<Transformer.Builder>().setLooper(any()) } answers { self as Transformer.Builder }
            every { anyConstructed<Transformer.Builder>().setVideoMimeType(any()) } answers { self as Transformer.Builder }
            every { anyConstructed<Transformer.Builder>().setAudioMimeType(any()) } answers { self as Transformer.Builder }
            every { anyConstructed<Transformer.Builder>().addListener(any()) } answers { self as Transformer.Builder }
            every { anyConstructed<Transformer.Builder>().build() } returns transformer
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
    fun `observeUserShorts handles null snapshot and null error message fallback`() =
        runTest(testDispatcher) {
            val collection: CollectionReference = mockk()
            val whereQuery: Query = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<QuerySnapshot>>()
            every { firestore.collection("shorts") } returns collection
            every { collection.whereEqualTo("authorUid", "uid-1") } returns whereQuery
            every { whereQuery.addSnapshotListener(capture(listenerSlot)) } returns registration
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
    fun `deleteShort rethrows non-not-found StorageException and Firestore exceptions`() = runTest {
        val collection: CollectionReference = mockk()
        val docRef: DocumentReference = mockk()
        val emptySubSnap: QuerySnapshot = mockk { every { isEmpty } returns true }
        val subCol: CollectionReference = mockk {
            every { get() } returns Tasks.forResult(emptySubSnap)
        }
        val rootRef: StorageReference = mockk()
        val fileRef: StorageReference = mockk()
        every { firestore.collection("shorts") } returns collection
        every { collection.document("s1") } returns docRef
        every { docRef.collection(any()) } returns subCol
        every { docRef.delete() } returns Tasks.forResult(null)
        every { storage.reference } returns rootRef
        every { rootRef.child("shorts/uid-1/s1.mp4") } returns fileRef
        val unauthorizedStorageException: StorageException = mockk {
            every { errorCode } returns StorageException.ERROR_NOT_AUTHORIZED
        }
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
    fun `deleteShort removes subcollections, Firestore doc, and ignores missing storage file`() =
        runTest {
            val collection: CollectionReference = mockk()
            val docRef: DocumentReference = mockk()
            val emptySubSnap: QuerySnapshot = mockk { every { isEmpty } returns true }
            val likesSub: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(emptySubSnap)
            }
            val commentsSub: CollectionReference = mockk {
                every { get() } returns Tasks.forResult(emptySubSnap)
            }
            val rootRef: StorageReference = mockk()
            val fileRef: StorageReference = mockk()
            every { firestore.collection("shorts") } returns collection
            every { collection.document("s1") } returns docRef
            every { docRef.collection("likes") } returns likesSub
            every { docRef.collection("comments") } returns commentsSub
            every { docRef.delete() } returns Tasks.forResult(null)
            every { storage.reference } returns rootRef
            every { rootRef.child("shorts/uid-1/s1.mp4") } returns fileRef
            val notFoundException: StorageException = mockk {
                every { errorCode } returns StorageException.ERROR_OBJECT_NOT_FOUND
            }
            every { fileRef.delete() } returns Tasks.forException(notFoundException)
            repository.deleteShort(uid = "uid-1", shortId = "s1")
            verify(exactly = 1) { likesSub.get() }
            verify(exactly = 1) { commentsSub.get() }
            verify(exactly = 1) { docRef.delete() }
            verify(exactly = 1) { fileRef.delete() }
        }

    @Test
    fun `deleteAllUserShorts rethrows exceptions when query fails`() = runTest {
        val collection: CollectionReference = mockk()
        val query: Query = mockk()
        every { firestore.collection("shorts") } returns collection
        every { collection.whereEqualTo("authorUid", "uid-1") } returns query
        every { query.get() } returns Tasks.forException(RuntimeException("Query failed"))
        var caughtQueryError = false
        try {
            repository.deleteAllUserShorts("uid-1")
        } catch (_: RuntimeException) {
            caughtQueryError = true
        }
        assertTrue(caughtQueryError)
    }

    private fun mockTransformerError(exportException: ExportException) {
        val listenerSlot = slot<Transformer.Listener>()
        val transformer: Transformer = mockk(relaxed = true)
        mockkConstructor(Transformer.Builder::class)
        every { anyConstructed<Transformer.Builder>().setLooper(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().setVideoMimeType(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().setAudioMimeType(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().addListener(capture(listenerSlot)) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().build() } returns transformer
        every {
            transformer.start(any(EditedMediaItem::class), any(String::class))
        } answers {
            val composition: Composition = mockk()
            val exportResult: ExportResult = mockk()
            listenerSlot.captured.onError(composition, exportResult, exportException)
        }
    }

    // -------------------------------------------------------------------------
    // Pulse Feed, Taste Profile, Likes, Comments & Watch Signals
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
            val expectedProfile = com.sapphyx.logeon.data.model.UserTasteProfile(
                watchedShortIds = listOf("s1"),
                authorScores = mapOf("a1" to 4.0)
            )
            repository.observeUserTasteProfile("uid-1").test {
                testDispatcher.scheduler.runCurrent()
                val snap: DocumentSnapshot = mockk {
                    every { toObject(com.sapphyx.logeon.data.model.UserTasteProfile::class.java) } returns expectedProfile
                }
                listenerSlot.captured.onEvent(snap, null)
                assertEquals(expectedProfile, awaitItem())
                // Error falls back to default empty UserTasteProfile
                val err: FirebaseFirestoreException = mockk(relaxed = true)
                listenerSlot.captured.onEvent(null, err)
                assertEquals(com.sapphyx.logeon.data.model.UserTasteProfile(), awaitItem())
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
            val doc1: DocumentSnapshot =
                mockk { every { toObject(ShortVideo::class.java) } returns s1 }
            val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(doc1) }
            val tasteSnap: DocumentSnapshot = mockk {
                every { toObject(com.sapphyx.logeon.data.model.UserTasteProfile::class.java) } returns
                        com.sapphyx.logeon.data.model.UserTasteProfile()
            }
            val authorWhereInQuery: Query = mockk()
            val emptyAuthorsSnap: QuerySnapshot = mockk { every { documents } returns emptyList() }
            every {
                usersCollection.whereIn(
                    com.google.firebase.firestore.FieldPath.documentId(),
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
    fun `isShortLiked and toggleShortLike cache state, update count, and rollback on failure`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val likesCollection: CollectionReference = mockk()
            val likeDoc: DocumentReference = mockk()
            val likeSnap: DocumentSnapshot = mockk { every { exists() } returns false }
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("likes") } returns likesCollection
            every { likesCollection.document("uid-1") } returns likeDoc
            every { likeDoc.get() } returns Tasks.forResult(likeSnap)
            // Blank guard
            assertEquals(false, repository.isShortLiked("", "s1"))
            // First check hits Firestore; second hits likedShortsCache
            assertEquals(false, repository.isShortLiked("uid-1", "s1"))
            assertEquals(false, repository.isShortLiked("uid-1", "s1"))
            verify(exactly = 1) { likeDoc.get() }
            // Mock WriteBatch for toggleShortLike
            val writeBatch: WriteBatch = mockk()
            every { firestore.batch() } returns writeBatch
            every { writeBatch.set(likeDoc, any()) } returns writeBatch
            every { writeBatch.delete(likeDoc) } returns writeBatch
            every { writeBatch.update(shortDoc, "likeCount", any()) } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            // Mock taste_profile transaction triggered when newLiked == true
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val summarySnap: DocumentSnapshot = mockk {
                every { toObject(com.sapphyx.logeon.data.model.UserTasteProfile::class.java) } returns null
            }
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            val transaction: com.google.firebase.firestore.Transaction = mockk(relaxed = true)
            every { transaction.get(summaryDoc) } returns summarySnap
            val fnSlot = slot<com.google.firebase.firestore.Transaction.Function<Any?>>()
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
            assertEquals(true, likedResult)
            assertEquals(true, repository.isShortLiked("uid-1", "s1"))
            // Toggle unlike -> false
            val unlikedResult = repository.toggleShortLike("uid-1", short, currentlyLiked = true)
            assertEquals(false, unlikedResult)
            // Failure rolls back likedShortsCache
            every { writeBatch.commit() } returns Tasks.forException(RuntimeException("Batch failed"))
            var failed = false
            try {
                repository.toggleShortLike("uid-1", short, currentlyLiked = false)
            } catch (_: RuntimeException) {
                failed = true
            }
            assertTrue(failed)
            assertEquals(false, repository.isShortLiked("uid-1", "s1"))
        }

    @Test
    fun `loadMoreComments fetches next page using startAfter cursor for both sort options`() =
        runTest {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val topLevelQuery: Query = mockk()
            // MOST_POPULAR query chain
            val popularByLikesQuery: Query = mockk()
            val popularByCreatedQuery: Query = mockk()
            val popularCursorQuery: Query = mockk()
            val popularLimitedQuery: Query = mockk()
            // NEWEST query chain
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
            // MOST_POPULAR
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
            // NEWEST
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
            val popularPage2 = repository.loadMoreComments(
                shortId = "s1",
                sortOption = CommentSortOption.MOST_POPULAR,
                lastComment = cursorComment
            )
            assertEquals(listOf(page2Comment), popularPage2)
            val newestPage2 = repository.loadMoreComments(
                shortId = "s1",
                sortOption = CommentSortOption.NEWEST,
                lastComment = cursorComment
            )
            assertEquals(listOf(page2Comment), newestPage2)
        }

    @Test
    fun `observeShortComments and addComment stream comments, support replies, and reject blank text`() =
        runTest(testDispatcher) {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val topLevelQuery: Query = mockk()
            val byLikesQuery: Query = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val commentDoc: DocumentReference = mockk()
            val parentCommentDoc: DocumentReference = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<QuerySnapshot>>()
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCollection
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
            every { limitedQuery.addSnapshotListener(capture(listenerSlot)) } returns registration
            every { commentsCollection.document(any()) } returns commentDoc
            every { commentsCollection.document("parent-1") } returns parentCommentDoc
            val sampleComment = ShortComment(
                commentId = "c1",
                shortId = "s1",
                authorUid = "uid-1",
                authorUsername = "alex",
                text = "Fire!"
            )
            repository.observeShortComments("s1", CommentSortOption.MOST_POPULAR).test {
                testDispatcher.scheduler.runCurrent()
                val docSnap: DocumentSnapshot = mockk {
                    every { toObject(ShortComment::class.java) } returns sampleComment
                }
                val snap: QuerySnapshot = mockk { every { documents } returns listOf(docSnap) }
                listenerSlot.captured.onEvent(snap, null)
                assertEquals(listOf(sampleComment), awaitItem())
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
            // Valid reply writes document via WriteBatch, increments replyCount on parent, and records taste signal
            val writeBatch: WriteBatch = mockk()
            every { firestore.batch() } returns writeBatch
            every { writeBatch.set(commentDoc, any()) } returns writeBatch
            every { writeBatch.update(shortDoc, "commentCount", any()) } returns writeBatch
            every { writeBatch.update(parentCommentDoc, "replyCount", any()) } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val summarySnap: DocumentSnapshot = mockk {
                every { toObject(com.sapphyx.logeon.data.model.UserTasteProfile::class.java) } returns
                        com.sapphyx.logeon.data.model.UserTasteProfile()
            }
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            val transaction: com.google.firebase.firestore.Transaction = mockk(relaxed = true)
            every { transaction.get(summaryDoc) } returns summarySnap
            val fnSlot = slot<com.google.firebase.firestore.Transaction.Function<Any?>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                fnSlot.captured.apply(transaction)
                Tasks.forResult(null)
            }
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
    fun `recordWatchProgress records high completion and skip signals once per short per session and ignores mid-range ratios`() =
        runTest {
            val usersCollection: CollectionReference = mockk()
            val userDoc: DocumentReference = mockk()
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val summarySnap: DocumentSnapshot = mockk {
                every { toObject(com.sapphyx.logeon.data.model.UserTasteProfile::class.java) } returns
                        com.sapphyx.logeon.data.model.UserTasteProfile()
            }
            every { firestore.collection("users") } returns usersCollection
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            val transaction: com.google.firebase.firestore.Transaction = mockk(relaxed = true)
            every { transaction.get(summaryDoc) } returns summarySnap
            val fnSlot = slot<com.google.firebase.firestore.Transaction.Function<Any?>>()
            every { firestore.runTransaction(capture(fnSlot)) } answers {
                fnSlot.captured.apply(transaction)
                Tasks.forResult(null)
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
            // Mid-range watch (50%) -> ignored (0 transactions)
            repository.recordWatchProgress(uid = "uid-1", short = short1, watchedMs = 5_000L)
            verify(exactly = 0) { firestore.runTransaction(any<com.google.firebase.firestore.Transaction.Function<Any?>>()) }
            // High completion (90%) on short1 -> recorded (1 transaction)
            repository.recordWatchProgress(uid = "uid-1", short = short1, watchedMs = 9_000L)
            verify(exactly = 1) { firestore.runTransaction(any<com.google.firebase.firestore.Transaction.Function<Any?>>()) }
            // Duplicate signal for short1 in the same session -> ignored (still 1 transaction)
            repository.recordWatchProgress(uid = "uid-1", short = short1, watchedMs = 1_000L)
            verify(exactly = 1) { firestore.runTransaction(any<com.google.firebase.firestore.Transaction.Function<Any?>>()) }
            // Quick skip (10%) on a different short2 -> recorded (2nd transaction)
            repository.recordWatchProgress(uid = "uid-1", short = short2, watchedMs = 1_000L)
            verify(exactly = 2) { firestore.runTransaction(any<com.google.firebase.firestore.Transaction.Function<Any?>>()) }
        }

    @Test
    fun `precacheShort caches once per URL, skips blank URLs, and retries after failure`() =
        runTest {
            mockkConstructor(androidx.media3.datasource.cache.CacheWriter::class)
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() } returns Unit
            val url1 = "https://loge-on.app"
            val url2 = "https://logeon.app"
            // 1. Blank URL is ignored
            repository.precacheShort("   ")
            verify(exactly = 0) { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() }
            // 2. Valid URL caches once and deduplicates subsequent calls
            repository.precacheShort(url1)
            repository.precacheShort(url1)
            verify(exactly = 1) { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() }
            // 3. Failure on url2 removes it from prefetchedUrls so a later retry succeeds
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() } throws
                    RuntimeException("Cache I/O error")
            repository.precacheShort(url2)
            every { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() } returns Unit
            repository.precacheShort(url2)
            verify(exactly = 3) { anyConstructed<androidx.media3.datasource.cache.CacheWriter>().cache() }
        }

    // -------------------------------------------------------------------------
    // Batch like checks, feed cache invalidation/count sync, offline fallback
    // -------------------------------------------------------------------------

    @Test
    fun `getLikedShortIds hydrates via single collectionGroup query and reuses likedShortsCache`() =
        runTest {
            val likesGroup: Query = mockk()
            val uidQuery: Query = mockk()
            val shortsColRef: CollectionReference = mockk { every { id } returns "shorts" }
            val shortDoc1: DocumentReference = mockk {
                every { id } returns "s1"
                every { parent } returns shortsColRef
            }
            val likesCollection1: CollectionReference = mockk { every { parent } returns shortDoc1 }
            val likeDocRef1: DocumentReference = mockk { every { parent } returns likesCollection1 }
            val likeSnap1: DocumentSnapshot = mockk { every { reference } returns likeDocRef1 }
            val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(likeSnap1) }
            every { firestore.collectionGroup("likes") } returns likesGroup
            every { likesGroup.whereEqualTo("uid", "uid-1") } returns uidQuery
            every { uidQuery.get() } returns Tasks.forResult(querySnap)
            assertEquals(emptySet<String>(), repository.getLikedShortIds("", listOf("s1")))
            assertEquals(emptySet<String>(), repository.getLikedShortIds("uid-1", emptyList()))
            val firstBatch = repository.getLikedShortIds("uid-1", listOf("s1", "s2", "s1"))
            assertEquals(setOf("s1"), firstBatch)
            // Second call serves completely from likedShortsCache with 0 extra Firestore reads
            val secondBatch = repository.getLikedShortIds("uid-1", listOf("s1", "s2"))
            assertEquals(setOf("s1"), secondBatch)
            verify(exactly = 1) { uidQuery.get() }
        }

    @Test
    fun `getRecommendedShorts updates cached counts on like and comment and falls back to cache on error`() =
        runTest {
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
            val tasteCollection: CollectionReference = mockk()
            val summaryDoc: DocumentReference = mockk()
            val s1 = ShortVideo(
                shortId = "s1",
                authorUid = "a1",
                likeCount = 2L,
                commentCount = 1L,
                createdAt = System.currentTimeMillis()
            )
            val doc1: DocumentSnapshot =
                mockk { every { toObject(ShortVideo::class.java) } returns s1 }
            val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(doc1) }
            val tasteSnap: DocumentSnapshot = mockk {
                every { toObject(com.sapphyx.logeon.data.model.UserTasteProfile::class.java) } returns
                        com.sapphyx.logeon.data.model.UserTasteProfile()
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
            every { usersCollection.document("uid-1") } returns userDoc
            every { userDoc.collection("taste_profile") } returns tasteCollection
            every { tasteCollection.document("summary") } returns summaryDoc
            every { summaryDoc.get() } returns Tasks.forResult(tasteSnap)
            val writeBatch: WriteBatch = mockk()
            every { firestore.batch() } returns writeBatch
            every { writeBatch.set(any(), any()) } returns writeBatch
            every { writeBatch.update(shortDoc, any<String>(), any()) } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val transaction: com.google.firebase.firestore.Transaction = mockk(relaxed = true)
            every { transaction.get(summaryDoc) } returns tasteSnap
            val fnSlot = slot<com.google.firebase.firestore.Transaction.Function<Any?>>()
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
        val shortDoc: DocumentReference = mockk()
        val likesCollection: CollectionReference = mockk()
        val likeDoc: DocumentReference = mockk()
        val usersCollection: CollectionReference = mockk()
        val userDoc: DocumentReference = mockk()
        val tasteCollection: CollectionReference = mockk()
        val summaryDoc: DocumentReference = mockk()
        val s1 =
            ShortVideo(shortId = "s1", authorUid = "a1", createdAt = System.currentTimeMillis())
        val doc1: DocumentSnapshot = mockk { every { toObject(ShortVideo::class.java) } returns s1 }
        val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(doc1) }
        val tasteSnap: DocumentSnapshot = mockk {
            every { toObject(com.sapphyx.logeon.data.model.UserTasteProfile::class.java) } returns
                    com.sapphyx.logeon.data.model.UserTasteProfile()
        }
        val likeSnap: DocumentSnapshot = mockk { every { exists() } returns true }
        val authorWhereInQuery: Query = mockk()
        val emptyAuthorsSnap: QuerySnapshot = mockk { every { documents } returns emptyList() }
        every {
            usersCollection.whereIn(
                com.google.firebase.firestore.FieldPath.documentId(),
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
        every { shortsCollection.document("s1") } returns shortDoc
        every { shortDoc.collection("likes") } returns likesCollection
        every { likesCollection.document("uid-1") } returns likeDoc
        every { likeDoc.get() } returns Tasks.forResult(likeSnap)
        every { firestore.collection("users") } returns usersCollection
        every { usersCollection.document("uid-1") } returns userDoc
        every { userDoc.collection("taste_profile") } returns tasteCollection
        every { tasteCollection.document("summary") } returns summaryDoc
        every { summaryDoc.get() } returns Tasks.forResult(tasteSnap)
        repository.getRecommendedShorts("uid-1")
        repository.isShortLiked("uid-1", "s1")
        repository.clearSessionCaches()
        repository.getRecommendedShorts("uid-1")
        repository.isShortLiked("uid-1", "s1")
        verify(exactly = 2) { limitedQuery.get() }
        verify(exactly = 2) { likeDoc.get() }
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
        val s1 =
            ShortVideo(shortId = "s1", authorUid = "a1", createdAt = System.currentTimeMillis())
        val doc1: DocumentSnapshot = mockk { every { toObject(ShortVideo::class.java) } returns s1 }
        val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(doc1) }
        val tasteSnap: DocumentSnapshot = mockk {
            every { toObject(com.sapphyx.logeon.data.model.UserTasteProfile::class.java) } returns
                    com.sapphyx.logeon.data.model.UserTasteProfile()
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
        every { firestore.collection("users") } returns usersCollection
        every { usersCollection.document("uid-1") } returns userDoc
        every { userDoc.collection("taste_profile") } returns tasteCollection
        every { tasteCollection.document("summary") } returns summaryDoc
        every { summaryDoc.get() } returns Tasks.forResult(tasteSnap)
        // Prime cache
        repository.getRecommendedShorts("uid-1")
        verify(exactly = 1) { limitedQuery.get() }
        repository.feedInvalidated.test {
            repository.invalidateFeedCache()
            assertEquals(Unit, awaitItem())
        }
        // Next call re-fetches from Firestore because cache was cleared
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
            val job = launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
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
            verify(exactly = 2) { batch.commit() }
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
        // Quick skip (10%) on own untagged video -> 0 Firestore transactions
        repository.recordWatchProgress(uid = "uid-1", short = ownUntaggedShort, watchedMs = 1_000L)
        verify(exactly = 0) {
            firestore.runTransaction(any<com.google.firebase.firestore.Transaction.Function<Any?>>())
        }
    }

    @Test
    fun `getLikedShortIds retries after error and clearSessionCaches resets hydration`() =
        runTest {
            val likesGroup: Query = mockk()
            val uidQuery: Query = mockk()
            val shortsColRef: CollectionReference = mockk { every { id } returns "shorts" }
            val shortDoc1: DocumentReference = mockk {
                every { id } returns "s1"
                every { parent } returns shortsColRef
            }
            val likesCollection1: CollectionReference = mockk { every { parent } returns shortDoc1 }
            val likeDocRef1: DocumentReference = mockk { every { parent } returns likesCollection1 }
            val likeSnap1: DocumentSnapshot = mockk { every { reference } returns likeDocRef1 }
            val querySnap: QuerySnapshot = mockk { every { documents } returns listOf(likeSnap1) }
            every { firestore.collectionGroup("likes") } returns likesGroup
            every { likesGroup.whereEqualTo("uid", "uid-1") } returns uidQuery
            // 1. First attempt fails -> returns emptySet without poisoning hydration cache
            every { uidQuery.get() } returns Tasks.forException(RuntimeException("Network error"))
            assertEquals(emptySet<String>(), repository.getLikedShortIds("uid-1", listOf("s1")))
            // 2. Next attempt retries and succeeds
            every { uidQuery.get() } returns Tasks.forResult(querySnap)
            assertEquals(setOf("s1"), repository.getLikedShortIds("uid-1", listOf("s1")))
            verify(exactly = 2) { uidQuery.get() }
            // 3. clearSessionCaches resets hydration so next call queries Firestore again
            repository.clearSessionCaches()
            assertEquals(setOf("s1"), repository.getLikedShortIds("uid-1", listOf("s1")))
            verify(exactly = 3) { uidQuery.get() }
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
        verify(exactly = 0) { firestore.runTransaction<Any>(any()) }
    }

    // -------------------------------------------------------------------------
    // recordShortView & batched view increments
    // -------------------------------------------------------------------------

    @Test
    fun `recordShortView returns false when watchedMs is below threshold or viewer is the author`() =
        runTest(testDispatcher) {
            val short = ShortVideo(
                shortId = "s-1",
                authorUid = "author-1",
                viewCount = 5L
            )
            // Below 2,000ms threshold
            assertFalse(
                repository.recordShortView(
                    uid = "viewer-1",
                    short = short,
                    watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS - 1L
                )
            )
            // Author watching their own Short
            assertFalse(
                repository.recordShortView(
                    uid = "author-1",
                    short = short,
                    watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
            // Blank uid or shortId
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
            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s-1") } returns shortDocRef
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val initialShort = ShortVideo(
                shortId = "s-1",
                authorUid = "author-1",
                viewCount = 10L
            )
            // First valid 2s view -> returns true and schedules batch flush
            val firstCounted = repository.recordShortView(
                uid = "viewer-1",
                short = initialShort,
                watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS
            )
            assertTrue(firstCounted)
            // Duplicate view in same session -> returns false and is ignored
            val duplicateCounted = repository.recordShortView(
                uid = "viewer-1",
                short = initialShort,
                watchedMs = 5_000L
            )
            assertFalse(duplicateCounted)
            // Advance past the batch flush delay (10,000ms) so Firestore batch commits once
            externalScope.advanceTimeBy(10_001L.milliseconds)
            verify(exactly = 1) {
                writeBatch.update(shortDocRef, "viewCount", any())
            }
            verify(exactly = 1) { writeBatch.commit() }
        }

    @Test
    fun `clearSessionCaches resets viewedShortIdsSession so subsequent views can be counted again`() =
        runTest(testDispatcher)
        {
            val shortsCollection: CollectionReference = mockk()
            val shortDocRef: DocumentReference = mockk()
            val writeBatch: WriteBatch = mockk(relaxed = true)
            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s-1") } returns shortDocRef
            every { firestore.batch() } returns writeBatch
            every { writeBatch.commit() } returns Tasks.forResult(null)
            val short = ShortVideo(shortId = "s-1", authorUid = "author-1")
            assertTrue(
                repository.recordShortView(
                    uid = "viewer-1",
                    short = short,
                    watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
            assertFalse(
                repository.recordShortView(
                    uid = "viewer-1",
                    short = short,
                    watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
            repository.clearSessionCaches()
            assertTrue(
                repository.recordShortView(
                    uid = "viewer-1",
                    short = short,
                    watchedMs = VideoRepository.SHORT_VIEW_THRESHOLD_MS
                )
            )
        }

    // -------------------------------------------------------------------------
    // Comment Replies, Comment Likes & Comment Deletion
    // -------------------------------------------------------------------------

    @Test
    fun `getCommentReplies fetches replies ordered oldest first`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val shortDoc: DocumentReference = mockk()
        val commentsCollection: CollectionReference = mockk()
        val whereQuery: Query = mockk()
        val orderedQuery: Query = mockk()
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
        every { orderedQuery.get() } returns Tasks.forResult(querySnap)
        assertEquals(emptyList<ShortComment>(), repository.getCommentReplies("", "c1"))
        assertEquals(emptyList<ShortComment>(), repository.getCommentReplies("s1", ""))
        assertEquals(listOf(reply), repository.getCommentReplies("s1", "c1"))
    }

    @Test
    fun `getLikedCommentIds and toggleCommentLike cache state and rollback on error`() = runTest {
        val shortsCollection: CollectionReference = mockk()
        val shortDoc: DocumentReference = mockk()
        val commentsCollection: CollectionReference = mockk()
        val commentDoc: DocumentReference = mockk()
        val likesCollection: CollectionReference = mockk()
        val likeDoc: DocumentReference = mockk()
        val likeSnap: DocumentSnapshot = mockk { every { exists() } returns true }
        every { firestore.collection("shorts") } returns shortsCollection
        every { shortsCollection.document("s1") } returns shortDoc
        every { shortDoc.collection("comments") } returns commentsCollection
        every { commentsCollection.document("c1") } returns commentDoc
        every { commentDoc.collection("likes") } returns likesCollection
        every { likesCollection.document("uid-1") } returns likeDoc
        every { likeDoc.get() } returns Tasks.forResult(likeSnap)
        // First call checks Firestore; second call uses likedCommentsCache
        assertEquals(setOf("c1"), repository.getLikedCommentIds("uid-1", "s1", listOf("c1", "c1")))
        assertEquals(setOf("c1"), repository.getLikedCommentIds("uid-1", "s1", listOf("c1")))
        verify(exactly = 1) { likeDoc.get() }
        // Toggle unlike -> false
        val writeBatch: WriteBatch = mockk()
        every { firestore.batch() } returns writeBatch
        every { writeBatch.set(likeDoc, any()) } returns writeBatch
        every { writeBatch.delete(likeDoc) } returns writeBatch
        every { writeBatch.update(commentDoc, "likeCount", any()) } returns writeBatch
        every { writeBatch.commit() } returns Tasks.forResult(null)
        assertFalse(
            repository.toggleCommentLike(
                uid = "uid-1",
                shortId = "s1",
                commentId = "c1",
                currentlyLiked = true
            )
        )
        assertEquals(emptySet<String>(), repository.getLikedCommentIds("uid-1", "s1", listOf("c1")))
        // Failure rolls back likedCommentsCache
        every { writeBatch.commit() } returns Tasks.forException(RuntimeException("Network failure"))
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
        assertEquals(emptySet<String>(), repository.getLikedCommentIds("uid-1", "s1", listOf("c1")))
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
            every { topCommentDoc.collection("likes") } returns emptyLikesCol
            every { replyDoc.collection("likes") } returns emptyLikesCol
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
            // Non-owner cannot delete
            assertEquals(0, repository.deleteComment("other-user", "s1", topComment))
            // Owner deletes top-level comment + 1 reply -> returns 2
            val deletedTopCount = repository.deleteComment("uid-1", "s1", topComment)
            assertEquals(2, deletedTopCount)
            verify(exactly = 1) { writeBatch.delete(topCommentDoc) }
            verify(exactly = 1) { writeBatch.delete(replyDoc) }
            // Owner deletes a single reply -> returns 1 and decrements parent replyCount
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

            // Non-creator cannot pin
            assertFalse(
                repository.togglePinComment(
                    uid = "viewer-1",
                    short = short,
                    comment = topComment,
                    shouldPin = true
                )
            )
            verify(exactly = 0) { firestore.batch() }

            // Creator cannot pin a reply
            assertFalse(
                repository.togglePinComment(
                    uid = "creator-1",
                    short = short,
                    comment = replyComment,
                    shouldPin = true
                )
            )
            verify(exactly = 0) { firestore.batch() }

            // Creator pins top-level comment -> unpins previously pinned "c1" and pins "c2"
            val oldPinnedSnap: DocumentSnapshot = mockk {
                every { id } returns "c1"
                every { reference } returns oldPinnedDoc
            }
            val previouslyPinnedQuerySnap: QuerySnapshot = mockk {
                every { documents } returns listOf(oldPinnedSnap)
            }
            every { pinnedQuery.get() } returns Tasks.forResult(previouslyPinnedQuerySnap)

            val pinnedResult = repository.togglePinComment(
                uid = "creator-1",
                short = short,
                comment = topComment,
                shouldPin = true
            )
            assertTrue(pinnedResult)
            verify(exactly = 1) { writeBatch.update(oldPinnedDoc, "isPinned", false) }
            verify(exactly = 1) { writeBatch.update(targetCommentDoc, "isPinned", true) }
            verify(exactly = 1) { writeBatch.commit() }

            // Creator unpins "c2"
            val currentPinnedSnap: DocumentSnapshot = mockk {
                every { id } returns "c2"
                every { reference } returns targetCommentDoc
            }
            val currentPinnedQuerySnap: QuerySnapshot = mockk {
                every { documents } returns listOf(currentPinnedSnap)
            }
            every { pinnedQuery.get() } returns Tasks.forResult(currentPinnedQuerySnap)

            val unpinnedResult = repository.togglePinComment(
                uid = "creator-1",
                short = short,
                comment = topComment.copy(isPinned = true),
                shouldPin = false
            )
            assertFalse(unpinnedResult)
            verify(exactly = 1) { writeBatch.update(targetCommentDoc, "isPinned", false) }
        }

    @Test
    fun `observeShortComments places pinned top-level comment first regardless of sort option`() =
        runTest(testDispatcher) {
            val shortsCollection: CollectionReference = mockk()
            val shortDoc: DocumentReference = mockk()
            val commentsCollection: CollectionReference = mockk()
            val topLevelQuery: Query = mockk()
            val byLikesQuery: Query = mockk()
            val orderedQuery: Query = mockk()
            val limitedQuery: Query = mockk()
            val registration: ListenerRegistration = mockk(relaxed = true)
            val listenerSlot = slot<EventListener<QuerySnapshot>>()

            every { firestore.collection("shorts") } returns shortsCollection
            every { shortsCollection.document("s1") } returns shortDoc
            every { shortDoc.collection("comments") } returns commentsCollection
            every { commentsCollection.whereEqualTo("parentCommentId", null) } returns topLevelQuery
            every {
                topLevelQuery.orderBy("likeCount", Query.Direction.DESCENDING)
            } returns byLikesQuery
            every {
                byLikesQuery.orderBy("createdAt", Query.Direction.DESCENDING)
            } returns orderedQuery
            every { orderedQuery.limit(VideoRepository.COMMENTS_PAGE_SIZE) } returns limitedQuery
            every { limitedQuery.addSnapshotListener(capture(listenerSlot)) } returns registration

            repository.observeShortComments("s1", CommentSortOption.MOST_POPULAR).test {
                testDispatcher.scheduler.runCurrent()
                val popularDoc: DocumentSnapshot = mockk {
                    every { id } returns "c-popular"
                    every { toObject(ShortComment::class.java) } returns ShortComment(
                        commentId = "c-popular",
                        shortId = "s1",
                        likeCount = 500L,
                        createdAt = 200L,
                        isPinned = false
                    )
                }
                val pinnedDoc: DocumentSnapshot = mockk {
                    every { id } returns "c-pinned"
                    every { toObject(ShortComment::class.java) } returns ShortComment(
                        commentId = "c-pinned",
                        shortId = "s1",
                        likeCount = 2L,
                        createdAt = 100L,
                        isPinned = true
                    )
                }
                val snapshot: QuerySnapshot = mockk {
                    every { documents } returns listOf(popularDoc, pinnedDoc)
                }
                listenerSlot.captured.onEvent(snapshot, null)

                val items = awaitItem()
                assertEquals(listOf("c-pinned", "c-popular"), items.map { it.commentId })
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun mockMetadataDuration(uri: Uri, durationStr: String) {
        mockkConstructor(MediaMetadataRetriever::class)
        every {
            anyConstructed<MediaMetadataRetriever>().setDataSource(eq(context), eq(uri))
        } returns Unit
        every {
            anyConstructed<MediaMetadataRetriever>().extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )
        } returns durationStr
        every { anyConstructed<MediaMetadataRetriever>().release() } returns Unit
    }

    private fun mockTransformerCompletion(bytesToWrite: Int) {
        val listenerSlot = slot<Transformer.Listener>()
        val transformer: Transformer = mockk(relaxed = true)
        mockkConstructor(Transformer.Builder::class)
        every { anyConstructed<Transformer.Builder>().setLooper(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().setVideoMimeType(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().setAudioMimeType(any()) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().addListener(capture(listenerSlot)) } answers { self as Transformer.Builder }
        every { anyConstructed<Transformer.Builder>().build() } returns transformer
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
}