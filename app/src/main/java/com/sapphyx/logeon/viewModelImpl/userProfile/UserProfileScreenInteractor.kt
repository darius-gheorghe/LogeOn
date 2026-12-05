package com.sapphyx.logeon.viewModelImpl.userProfile

import androidx.annotation.OptIn
import androidx.lifecycle.SavedStateHandle
import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModel.BaseInteractor
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import javax.inject.Inject

@OptIn(UnstableApi::class)
class UserProfileScreenInteractor @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val userRepository: UserRepository,
    private val videoRepository: VideoRepository
) : BaseInteractor<UserProfileScreenAction, UserProfileScreenResult> {

    private val targetUid: String =
        savedStateHandle.get<String>(ParameterizedDestination.UserProfile.ARG_UID).orEmpty()

    override fun initResults(): Flow<UserProfileScreenResult> {
        if (targetUid.isBlank()) {
            return flowOf(UserProfileScreenResult.ProfileError(DEFAULT_NOT_FOUND_ERROR))
        }
        return merge(
            flowOf(UserProfileScreenResult.CacheFactoryReady(videoRepository.cacheDataSourceFactory)),
            observeTargetProfile(),
            observeTargetShorts()
        )
    }

    override fun actionToResult(action: UserProfileScreenAction): Flow<UserProfileScreenResult> =
        when (action) {
            is UserProfileScreenAction.BackClick ->
                flowOf(UserProfileScreenResult.NavigateBack)

            is UserProfileScreenAction.ShortClicked ->
                flowOf(UserProfileScreenResult.ShortPlayerOpened(action.shortVideo))

            is UserProfileScreenAction.CloseShortPlayerClick ->
                flowOf(UserProfileScreenResult.ShortPlayerClosed)
        }

    private fun observeTargetProfile(): Flow<UserProfileScreenResult> =
        userRepository.observeUserProfile(targetUid).map { state ->
            when (state) {
                is UserProfileState.Loading -> UserProfileScreenResult.ProfileLoading
                is UserProfileState.Success -> UserProfileScreenResult.ProfileLoaded(state.profile)
                is UserProfileState.NotFound ->
                    UserProfileScreenResult.ProfileError(DEFAULT_NOT_FOUND_ERROR)

                is UserProfileState.Error -> UserProfileScreenResult.ProfileError(state.message)
            }
        }

    private fun observeTargetShorts(): Flow<UserProfileScreenResult> =
        videoRepository.observeUserShorts(targetUid).map { state ->
            when (state) {
                is UserShortsState.Loading -> UserProfileScreenResult.ShortsLoading
                is UserShortsState.Success -> UserProfileScreenResult.ShortsLoaded(
                    state.shortVideos.map { short ->
                        ProfileShortItem(
                            shortVideo = short,
                            formattedDuration = videoRepository.formatDurationSeconds(short.durationMs)
                        )
                    }
                )

                is UserShortsState.Error -> UserProfileScreenResult.ShortsError(state.message)
            }
        }

    private companion object {
        const val DEFAULT_NOT_FOUND_ERROR = "User profile not found."
    }
}