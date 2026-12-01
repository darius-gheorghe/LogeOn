package com.sapphyx.logeon.viewModelImpl.add

import android.net.Uri
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UploadShortResponse
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject

class AddScreenInteractor @Inject constructor(
    private val authRepository: AuthenticationRepository,
    private val userRepository: UserRepository,
    private val videoRepository: VideoRepository
) : BaseInteractor<AddScreenAction, AddScreenResult> {

    override fun initResults(): Flow<AddScreenResult> = emptyFlow()

    override fun actionToResult(action: AddScreenAction): Flow<AddScreenResult> =
        when (action) {
            is AddScreenAction.RecordVideoClick ->
                flowOf(AddScreenResult.CaptureUriReady(videoRepository.createTempCaptureUri()))

            is AddScreenAction.VideoSelected -> handleVideoSelected(action.uri)

            is AddScreenAction.ClearSelectedVideo ->
                flowOf(AddScreenResult.VideoCleared)

            is AddScreenAction.CaptionChanged -> {
                val clampedCaption = action.caption.take(VideoRepository.MAX_CAPTION_LENGTH)
                flowOf(
                    AddScreenResult.CaptionUpdated(
                        caption = clampedCaption,
                        isLimitReached = action.caption.length >= VideoRepository.MAX_CAPTION_LENGTH
                    )
                )
            }

            is AddScreenAction.PublishClick ->
                publishShort(videoUri = action.videoUri, caption = action.caption)
        }

    private fun handleVideoSelected(uri: Uri): Flow<AddScreenResult> = flow {
        val durationMs = videoRepository.extractVideoDurationMs(uri)
        when {
            durationMs <= 0L -> emit(AddScreenResult.InvalidVideoError)
            durationMs > VideoRepository.MAX_SHORT_DURATION_MS -> emit(AddScreenResult.DurationExceededError)
            else -> emit(
                AddScreenResult.VideoValidated(
                    uri = uri,
                    formattedDuration = videoRepository.formatDurationSeconds(durationMs)
                )
            )
        }
    }

    private fun publishShort(videoUri: Uri, caption: String): Flow<AddScreenResult> = flow {
        val uid = authRepository.currentUser?.uid
        if (uid.isNullOrBlank()) {
            emit(AddScreenResult.UploadError("User session expired. Please sign in again."))
            return@flow
        }

        val profileState = userRepository.observeUserProfile(uid)
            .firstOrNull { it !is UserProfileState.Loading }
        val authorProfile = (profileState as? UserProfileState.Success)?.profile
        if (authorProfile == null) {
            emit(AddScreenResult.UploadError("Unable to load your profile. Please try again."))
            return@flow
        }

        videoRepository.uploadShort(
            videoUri = videoUri,
            caption = caption,
            authorProfile = authorProfile
        ).collect { response ->
            when (response) {
                is UploadShortResponse.Compressing ->
                    emit(AddScreenResult.CompressingVideo)

                is UploadShortResponse.Uploading ->
                    emit(AddScreenResult.UploadingVideo)

                is UploadShortResponse.InvalidVideo ->
                    emit(AddScreenResult.InvalidVideoError)

                is UploadShortResponse.DurationExceeded ->
                    emit(AddScreenResult.DurationExceededError)

                is UploadShortResponse.FileSizeExceeded ->
                    emit(AddScreenResult.FileSizeExceededError)

                is UploadShortResponse.Success ->
                    emit(AddScreenResult.ShortPublished)

                is UploadShortResponse.Error ->
                    emit(AddScreenResult.UploadError(response.message))
            }
        }
    }
}