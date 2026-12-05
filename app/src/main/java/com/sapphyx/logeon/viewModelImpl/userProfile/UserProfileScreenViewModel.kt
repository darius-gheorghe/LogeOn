package com.sapphyx.logeon.viewModelImpl.userProfile

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModel.BaseViewModel
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@OptIn(UnstableApi::class)
@HiltViewModel
class UserProfileScreenViewModel @Inject constructor(
    interactor: UserProfileScreenInteractor,
    private val navigationManager: NavigationManager
) : BaseViewModel<UserProfileScreenState, UserProfileScreenAction, UserProfileScreenEffect, UserProfileScreenResult>(
    interactor = interactor,
    initialUiState = UserProfileScreenState()
) {

    override suspend fun handleResult(
        previousState: UserProfileScreenState,
        result: UserProfileScreenResult
    ): UserProfileScreenState {
        return when (result) {
            is UserProfileScreenResult.CacheFactoryReady ->
                previousState.copy(cacheDataSourceFactory = result.factory)

            is UserProfileScreenResult.ProfileLoading ->
                previousState.copy(isLoading = true, loadError = null)

            is UserProfileScreenResult.ProfileLoaded ->
                previousState.copy(
                    isLoading = false,
                    loadError = null,
                    profile = result.profile,
                    age = result.profile.calculateAge()
                )

            is UserProfileScreenResult.ProfileError ->
                previousState.copy(
                    isLoading = false,
                    loadError = result.message
                )

            is UserProfileScreenResult.ShortsLoading ->
                previousState.copy(isShortsLoading = true, shortsLoadError = null)

            is UserProfileScreenResult.ShortsLoaded ->
                previousState.copy(
                    isShortsLoading = false,
                    shortsLoadError = null,
                    userShorts = result.items
                )

            is UserProfileScreenResult.ShortsError ->
                previousState.copy(
                    isShortsLoading = false,
                    shortsLoadError = result.message
                )

            is UserProfileScreenResult.ShortPlayerOpened ->
                previousState.copy(activeShort = result.shortVideo)

            is UserProfileScreenResult.ShortPlayerClosed ->
                previousState.copy(activeShort = null)

            is UserProfileScreenResult.NavigateBack -> {
                navigationManager.navigateBack()
                previousState
            }
        }
    }
}

@OptIn(UnstableApi::class)
data class UserProfileScreenState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val profile: UserProfile? = null,
    val age: Int? = null,
    val userShorts: List<ProfileShortItem> = emptyList(),
    val isShortsLoading: Boolean = true,
    val shortsLoadError: String? = null,
    val activeShort: ShortVideo? = null,
    val cacheDataSourceFactory: CacheDataSource.Factory? = null
)

sealed interface UserProfileScreenAction {
    data object BackClick : UserProfileScreenAction
    data class ShortClicked(val shortVideo: ShortVideo) : UserProfileScreenAction
    data object CloseShortPlayerClick : UserProfileScreenAction
}

sealed interface UserProfileScreenEffect

@OptIn(UnstableApi::class)
sealed interface UserProfileScreenResult {
    data class CacheFactoryReady(val factory: CacheDataSource.Factory) : UserProfileScreenResult
    data object ProfileLoading : UserProfileScreenResult
    data class ProfileLoaded(val profile: UserProfile) : UserProfileScreenResult
    data class ProfileError(val message: String) : UserProfileScreenResult
    data object ShortsLoading : UserProfileScreenResult
    data class ShortsLoaded(val items: List<ProfileShortItem>) : UserProfileScreenResult
    data class ShortsError(val message: String) : UserProfileScreenResult
    data class ShortPlayerOpened(val shortVideo: ShortVideo) : UserProfileScreenResult
    data object ShortPlayerClosed : UserProfileScreenResult
    data object NavigateBack : UserProfileScreenResult
}