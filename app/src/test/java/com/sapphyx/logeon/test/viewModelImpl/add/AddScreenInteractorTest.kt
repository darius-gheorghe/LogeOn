package com.sapphyx.logeon.test.viewModelImpl.add

import android.net.Uri
import app.cash.turbine.test
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UploadShortResponse
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.viewModelImpl.add.AddScreenAction
import com.sapphyx.logeon.viewModelImpl.add.AddScreenInteractor
import com.sapphyx.logeon.viewModelImpl.add.AddScreenResult
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AddScreenInteractorTest {

    private lateinit var authRepository: AuthenticationRepository
    private lateinit var userRepository: UserRepository
    private lateinit var videoRepository: VideoRepository
    private lateinit var interactor: AddScreenInteractor

    @Before
    fun setUp() {
        authRepository = mockk(relaxed = true)
        userRepository = mockk(relaxed = true)
        videoRepository = mockk(relaxed = true)
        interactor = AddScreenInteractor(
            authRepository = authRepository,
            userRepository = userRepository,
            videoRepository = videoRepository
        )
    }

    @Test
    fun `initResults returns empty flow`() = runTest {
        interactor.initResults().test {
            awaitComplete()
        }
    }

    @Test
    fun `RecordVideoClick emits CaptureUriReady with uri from VideoRepository`() = runTest {
        val expectedUri =
            Uri.parse("content://com.sapphyx.logeon.fileprovider/recorded_videos/capture.mp4")
        every { videoRepository.createTempCaptureUri() } returns expectedUri

        interactor.actionToResult(AddScreenAction.RecordVideoClick).test {
            assertEquals(AddScreenResult.CaptureUriReady(expectedUri), awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `VideoSelected emits InvalidVideoError when duration is zero or negative`() = runTest {
        val uri = Uri.parse("content://media/external/video/1")
        coEvery { videoRepository.extractVideoDurationMs(uri) } returns 0L

        interactor.actionToResult(AddScreenAction.VideoSelected(uri)).test {
            assertEquals(AddScreenResult.InvalidVideoError, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `VideoSelected emits DurationExceededError when duration exceeds max limit`() = runTest {
        val uri = Uri.parse("content://media/external/video/2")
        coEvery { videoRepository.extractVideoDurationMs(uri) } returns VideoRepository.MAX_SHORT_DURATION_MS + 1L

        interactor.actionToResult(AddScreenAction.VideoSelected(uri)).test {
            assertEquals(AddScreenResult.DurationExceededError, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `VideoSelected emits VideoValidated with formatted duration when valid`() = runTest {
        val uri = Uri.parse("content://media/external/video/3")
        coEvery { videoRepository.extractVideoDurationMs(uri) } returns 45_000L
        every { videoRepository.formatDurationSeconds(45_000L) } returns "0:45"

        interactor.actionToResult(AddScreenAction.VideoSelected(uri)).test {
            assertEquals(
                AddScreenResult.VideoValidated(uri = uri, formattedDuration = "0:45"),
                awaitItem()
            )
            awaitComplete()
        }
    }

    @Test
    fun `ClearSelectedVideo emits VideoCleared`() = runTest {
        interactor.actionToResult(AddScreenAction.ClearSelectedVideo).test {
            assertEquals(AddScreenResult.VideoCleared, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun `CaptionChanged emits CaptionUpdated and clamps at max caption length`() = runTest {
        interactor.actionToResult(AddScreenAction.CaptionChanged("Hello world")).test {
            val result = awaitItem() as AddScreenResult.CaptionUpdated
            assertEquals("Hello world", result.caption)
            assertFalse(result.isLimitReached)
            awaitComplete()
        }

        val longCaption = "a".repeat(VideoRepository.MAX_CAPTION_LENGTH + 25)
        interactor.actionToResult(AddScreenAction.CaptionChanged(longCaption)).test {
            val result = awaitItem() as AddScreenResult.CaptionUpdated
            assertEquals(VideoRepository.MAX_CAPTION_LENGTH, result.caption.length)
            assertTrue(result.isLimitReached)
            awaitComplete()
        }
    }

    @Test
    fun `PublishClick emits UploadError when current user uid is null or blank`() = runTest {
        val uri = Uri.parse("content://media/external/video/1")
        every { authRepository.currentUser } returns null

        interactor.actionToResult(AddScreenAction.PublishClick(uri, "caption")).test {
            val result = awaitItem() as AddScreenResult.UploadError
            assertTrue(result.message.contains("session expired", ignoreCase = true))
            awaitComplete()
        }

        val blankUser = mockk<FirebaseUser> { every { uid } returns "  " }
        every { authRepository.currentUser } returns blankUser

        interactor.actionToResult(AddScreenAction.PublishClick(uri, "caption")).test {
            val result = awaitItem() as AddScreenResult.UploadError
            assertTrue(result.message.contains("session expired", ignoreCase = true))
            awaitComplete()
        }
    }

    @Test
    fun `PublishClick emits UploadError when user profile fails to load`() = runTest {
        val uri = Uri.parse("content://media/external/video/1")
        val firebaseUser = mockk<FirebaseUser> { every { uid } returns "uid-123" }
        every { authRepository.currentUser } returns firebaseUser
        every { userRepository.observeUserProfile("uid-123") } returns flowOf(
            UserProfileState.Loading,
            UserProfileState.Error("Firestore unavailable")
        )

        interactor.actionToResult(AddScreenAction.PublishClick(uri, "caption")).test {
            val result = awaitItem() as AddScreenResult.UploadError
            assertTrue(result.message.contains("Unable to load your profile", ignoreCase = true))
            awaitComplete()
        }
    }

    @Test
    fun `PublishClick maps all UploadShortResponse states to AddScreenResult`() = runTest {
        val uri = Uri.parse("content://media/external/video/1")
        val firebaseUser = mockk<FirebaseUser> { every { uid } returns "uid-123" }
        val profile = UserProfile(uid = "uid-123", username = "alex")
        every { authRepository.currentUser } returns firebaseUser
        every { userRepository.observeUserProfile("uid-123") } returns flowOf(
            UserProfileState.Success(profile)
        )
        every {
            videoRepository.uploadShort(
                videoUri = uri,
                caption = "Great night",
                authorProfile = profile
            )
        } returns flowOf(
            UploadShortResponse.Compressing,
            UploadShortResponse.Uploading,
            UploadShortResponse.InvalidVideo,
            UploadShortResponse.DurationExceeded,
            UploadShortResponse.FileSizeExceeded,
            UploadShortResponse.Error("Network timeout"),
            UploadShortResponse.Success(ShortVideo(shortId = "s1"))
        )

        interactor.actionToResult(AddScreenAction.PublishClick(uri, "Great night")).test {
            assertEquals(AddScreenResult.CompressingVideo, awaitItem())
            assertEquals(AddScreenResult.UploadingVideo, awaitItem())
            assertEquals(AddScreenResult.InvalidVideoError, awaitItem())
            assertEquals(AddScreenResult.DurationExceededError, awaitItem())
            assertEquals(AddScreenResult.FileSizeExceededError, awaitItem())
            assertEquals(AddScreenResult.UploadError("Network timeout"), awaitItem())
            assertEquals(AddScreenResult.ShortPublished, awaitItem())
            awaitComplete()
        }
    }
}