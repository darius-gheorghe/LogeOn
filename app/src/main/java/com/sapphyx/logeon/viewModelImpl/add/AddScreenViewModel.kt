package com.sapphyx.logeon.viewModelImpl.add

import android.net.Uri
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class AddScreenViewModel @Inject constructor(
    private val navigationManager: NavigationManager,
    interactor: AddScreenInteractor
) : BaseViewModel<AddScreenState, AddScreenAction, AddScreenEffect, AddScreenResult>(
    interactor = interactor,
    initialUiState = AddScreenState()
) {

    override suspend fun handleResult(
        previousState: AddScreenState,
        result: AddScreenResult
    ): AddScreenState = when (result) {
        is AddScreenResult.CaptureUriReady -> {
            emitEffect(AddScreenEffect.LaunchCameraCapture(result.uri))
            previousState
        }

        is AddScreenResult.VideoValidated -> previousState.copy(
            selectedVideoUri = result.uri,
            formattedDuration = result.formattedDuration,
            validationError = null,
            uploadError = null
        )

        is AddScreenResult.VideoCleared -> AddScreenState()

        is AddScreenResult.CaptionUpdated -> previousState.copy(
            caption = result.caption,
            isCaptionLimitReached = result.isLimitReached,
            uploadError = null
        )

        is AddScreenResult.InvalidVideoError -> previousState.copy(
            selectedVideoUri = null,
            formattedDuration = "",
            uploadStage = UploadStage.IDLE,
            validationError = ShortValidationError.INVALID_VIDEO
        )

        is AddScreenResult.DurationExceededError -> previousState.copy(
            selectedVideoUri = null,
            formattedDuration = "",
            uploadStage = UploadStage.IDLE,
            validationError = ShortValidationError.DURATION_EXCEEDED
        )

        is AddScreenResult.FileSizeExceededError -> previousState.copy(
            uploadStage = UploadStage.IDLE,
            validationError = ShortValidationError.FILE_SIZE_EXCEEDED
        )

        is AddScreenResult.CompressingVideo -> previousState.copy(
            uploadStage = UploadStage.COMPRESSING,
            validationError = null,
            uploadError = null
        )

        is AddScreenResult.UploadingVideo -> previousState.copy(
            uploadStage = UploadStage.UPLOADING,
            validationError = null,
            uploadError = null
        )

        is AddScreenResult.ShortPublished -> {
            navigationManager.navigateTab(LogeOnDestinations.Profile)
            AddScreenState()
        }

        is AddScreenResult.UploadError -> previousState.copy(
            uploadStage = UploadStage.IDLE,
            uploadError = result.message
        )
    }
}

data class AddScreenState(
    val selectedVideoUri: Uri? = null,
    val formattedDuration: String = "",
    val caption: String = "",
    val isCaptionLimitReached: Boolean = false,
    val uploadStage: UploadStage = UploadStage.IDLE,
    val validationError: ShortValidationError? = null,
    val uploadError: String? = null
) {
    val isBusy: Boolean
        get() = uploadStage != UploadStage.IDLE
}

enum class UploadStage {
    IDLE,
    COMPRESSING,
    UPLOADING
}

enum class ShortValidationError {
    INVALID_VIDEO,
    DURATION_EXCEEDED,
    FILE_SIZE_EXCEEDED
}

sealed interface AddScreenAction {
    data object RecordVideoClick : AddScreenAction
    data class VideoSelected(val uri: Uri) : AddScreenAction
    data object ClearSelectedVideo : AddScreenAction
    data class CaptionChanged(val caption: String) : AddScreenAction
    data class PublishClick(val videoUri: Uri, val caption: String) : AddScreenAction
}

sealed interface AddScreenEffect {
    data class LaunchCameraCapture(val uri: Uri) : AddScreenEffect
}

sealed interface AddScreenResult {
    data class CaptureUriReady(val uri: Uri) : AddScreenResult
    data class VideoValidated(val uri: Uri, val formattedDuration: String) : AddScreenResult
    data object VideoCleared : AddScreenResult
    data class CaptionUpdated(val caption: String, val isLimitReached: Boolean) : AddScreenResult
    data object InvalidVideoError : AddScreenResult
    data object DurationExceededError : AddScreenResult
    data object FileSizeExceededError : AddScreenResult
    data object CompressingVideo : AddScreenResult
    data object UploadingVideo : AddScreenResult
    data object ShortPublished : AddScreenResult
    data class UploadError(val message: String) : AddScreenResult
}