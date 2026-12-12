package com.sapphyx.logeon.test.viewModelImpl.add

import android.net.Uri
import app.cash.turbine.test
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModelImpl.add.AddScreenAction
import com.sapphyx.logeon.viewModelImpl.add.AddScreenEffect
import com.sapphyx.logeon.viewModelImpl.add.AddScreenInteractor
import com.sapphyx.logeon.viewModelImpl.add.AddScreenResult
import com.sapphyx.logeon.viewModelImpl.add.AddScreenState
import com.sapphyx.logeon.viewModelImpl.add.AddScreenViewModel
import com.sapphyx.logeon.viewModelImpl.add.ShortValidationError
import com.sapphyx.logeon.viewModelImpl.add.UploadStage
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AddScreenViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var navigationManager: NavigationManager
    private lateinit var interactor: AddScreenInteractor

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        navigationManager = mockk(relaxed = true)
        interactor = mockk(relaxed = true) {
            every { initResults() } returns emptyFlow()
        }
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial state has expected defaults`() {
        val viewModel = AddScreenViewModel(navigationManager, interactor)
        val state = viewModel.uiState.value

        assertNull(state.selectedVideoUri)
        assertEquals("", state.formattedDuration)
        assertEquals("", state.caption)
        assertFalse(state.isCaptionLimitReached)
        assertEquals(UploadStage.IDLE, state.uploadStage)
        assertFalse(state.isBusy)
        assertNull(state.validationError)
        assertNull(state.uploadError)
    }

    @Test
    fun `CaptureUriReady emits LaunchCameraCapture effect without mutating state`() = runTest {
        val uri = Uri.parse("content://com.sapphyx.logeon.fileprovider/recorded_videos/test.mp4")
        every { interactor.actionToResult(AddScreenAction.RecordVideoClick) } returns flowOf(
            AddScreenResult.CaptureUriReady(uri)
        )

        val viewModel = AddScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.uiEffect.test {
            viewModel.processUiAction(AddScreenAction.RecordVideoClick)
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(AddScreenEffect.LaunchCameraCapture(uri), awaitItem())
        }
    }

    @Test
    fun `video selection, caption updates, and clear transitions update state accurately`() =
        runTest {
            val uri = Uri.parse("content://media/external/video/10")
            every { interactor.actionToResult(AddScreenAction.VideoSelected(uri)) } returns flowOf(
                AddScreenResult.VideoValidated(uri = uri, formattedDuration = "0:32")
            )
            every { interactor.actionToResult(AddScreenAction.CaptionChanged("My clip")) } returns flowOf(
                AddScreenResult.CaptionUpdated(caption = "My clip", isLimitReached = true)
            )
            every { interactor.actionToResult(AddScreenAction.ClearSelectedVideo) } returns flowOf(
                AddScreenResult.VideoCleared
            )

            val viewModel = AddScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            viewModel.processUiAction(AddScreenAction.VideoSelected(uri))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(uri, viewModel.uiState.value.selectedVideoUri)
            assertEquals("0:32", viewModel.uiState.value.formattedDuration)

            viewModel.processUiAction(AddScreenAction.CaptionChanged("My clip"))
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals("My clip", viewModel.uiState.value.caption)
            assertTrue(viewModel.uiState.value.isCaptionLimitReached)

            viewModel.processUiAction(AddScreenAction.ClearSelectedVideo)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(AddScreenState(), viewModel.uiState.value)
        }

    @Test
    fun `validation and upload errors set expected error states`() = runTest {
        val uri = Uri.parse("content://media/external/video/11")
        every { interactor.actionToResult(AddScreenAction.VideoSelected(uri)) } returns flowOf(
            AddScreenResult.InvalidVideoError,
            AddScreenResult.DurationExceededError,
            AddScreenResult.FileSizeExceededError,
            AddScreenResult.UploadError("Upload failed")
        )

        val viewModel = AddScreenViewModel(navigationManager, interactor)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.uiState.test {
            assertEquals(AddScreenState(), awaitItem())

            viewModel.processUiAction(AddScreenAction.VideoSelected(uri))
            testDispatcher.scheduler.advanceUntilIdle()

            val invalidState = awaitItem()
            assertEquals(ShortValidationError.INVALID_VIDEO, invalidState.validationError)
            assertNull(invalidState.selectedVideoUri)

            val durationState = awaitItem()
            assertEquals(ShortValidationError.DURATION_EXCEEDED, durationState.validationError)

            val sizeState = awaitItem()
            assertEquals(ShortValidationError.FILE_SIZE_EXCEEDED, sizeState.validationError)

            val uploadErrorState = awaitItem()
            assertEquals("Upload failed", uploadErrorState.uploadError)
            assertEquals(UploadStage.IDLE, uploadErrorState.uploadStage)
        }
    }

    @Test
    fun `publish progress transitions through compressing, uploading, and navigates to Profile on success`() =
        runTest {
            val uri = Uri.parse("content://media/external/video/12")
            every {
                interactor.actionToResult(AddScreenAction.PublishClick(uri, "Hello"))
            } returns flowOf(
                AddScreenResult.CompressingVideo,
                AddScreenResult.UploadingVideo,
                AddScreenResult.ShortPublished
            )

            val viewModel = AddScreenViewModel(navigationManager, interactor)
            testDispatcher.scheduler.advanceUntilIdle()

            viewModel.uiState.test {
                assertEquals(AddScreenState(), awaitItem())

                viewModel.processUiAction(AddScreenAction.PublishClick(uri, "Hello"))
                testDispatcher.scheduler.advanceUntilIdle()

                val compressingState = awaitItem()
                assertEquals(UploadStage.COMPRESSING, compressingState.uploadStage)
                assertTrue(compressingState.isBusy)

                val uploadingState = awaitItem()
                assertEquals(UploadStage.UPLOADING, uploadingState.uploadStage)
                assertTrue(uploadingState.isBusy)

                val resetState = awaitItem()
                assertEquals(AddScreenState(), resetState)
                assertFalse(resetState.isBusy)
            }

            verify(exactly = 1) { navigationManager.navigateTab(LogeOnDestinations.Profile) }
        }
}