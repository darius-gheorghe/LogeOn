package com.sapphyx.logeon.viewModelImpl.followList

import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class FollowListScreenViewModel @Inject constructor(
    interactor: FollowListScreenInteractor,
    private val navigationManager: NavigationManager
) : BaseViewModel<FollowListScreenState, FollowListScreenAction, FollowListScreenEffect, FollowListScreenResult>(
    interactor = interactor,
    initialUiState = FollowListScreenState()
) {

    override suspend fun handleResult(
        previousState: FollowListScreenState,
        result: FollowListScreenResult
    ): FollowListScreenState {
        return when (result) {
            is FollowListScreenResult.ContextInitialized ->
                previousState.copy(
                    currentUid = result.currentUid,
                    targetUid = result.targetUid,
                    selectedTab = result.initialTab
                )

            is FollowListScreenResult.TargetUserLoaded ->
                previousState.copy(targetUsername = result.username)

            is FollowListScreenResult.TabSelected ->
                previousState.copy(selectedTab = result.tabIndex)

            is FollowListScreenResult.FollowingLoading ->
                previousState.copy(
                    isFollowingLoading = true,
                    followingError = null
                )

            is FollowListScreenResult.FollowingLoaded ->
                previousState.copy(
                    isFollowingLoading = false,
                    followingError = null,
                    followingUsers = result.users
                )

            is FollowListScreenResult.FollowingError ->
                previousState.copy(
                    isFollowingLoading = false,
                    followingError = result.message
                )

            is FollowListScreenResult.FollowersLoading ->
                previousState.copy(
                    isFollowersLoading = true,
                    followersError = null
                )

            is FollowListScreenResult.FollowersLoaded ->
                previousState.copy(
                    isFollowersLoading = false,
                    followersError = null,
                    followerUsers = result.users
                )

            is FollowListScreenResult.FollowersError ->
                previousState.copy(
                    isFollowersLoading = false,
                    followersError = result.message
                )

            is FollowListScreenResult.FollowingSetSynced ->
                previousState.copy(followingUserIds = result.followingUserIds)

            is FollowListScreenResult.FollowerSetSynced ->
                previousState.copy(followerUserIds = result.followerUserIds)

            is FollowListScreenResult.FollowUpdated -> {
                val updatedFollowing = if (result.isFollowing) {
                    previousState.followingUserIds + result.targetUid
                } else {
                    previousState.followingUserIds - result.targetUid
                }
                previousState.copy(followingUserIds = updatedFollowing)
            }

            is FollowListScreenResult.NavigateBack -> {
                navigationManager.navigateBack()
                previousState
            }

            is FollowListScreenResult.NavigateToUser -> {
                if (result.isCurrentUser) {
                    navigationManager.navigateTab(LogeOnDestinations.Profile)
                } else {
                    navigationManager.navigate(ParameterizedDestination.UserProfile(result.targetUid))
                }
                previousState
            }
        }
    }
}

data class FollowListScreenState(
    val currentUid: String = "",
    val targetUid: String = "",
    val targetUsername: String = "",
    val selectedTab: Int = ParameterizedDestination.FollowList.TAB_FOLLOWING,
    val isFollowingLoading: Boolean = true,
    val followingUsers: List<UserProfile> = emptyList(),
    val followingError: String? = null,
    val isFollowersLoading: Boolean = true,
    val followerUsers: List<UserProfile> = emptyList(),
    val followersError: String? = null,
    val followingUserIds: Set<String> = emptySet(),
    val followerUserIds: Set<String> = emptySet()
)

sealed interface FollowListScreenAction {
    data object BackClick : FollowListScreenAction
    data class TabSelected(val tabIndex: Int) : FollowListScreenAction
    data object RetryFollowingClick : FollowListScreenAction
    data object RetryFollowersClick : FollowListScreenAction
    data class UserClick(val userUid: String) : FollowListScreenAction
    data class ToggleFollowClick(val userUid: String, val currentlyFollowing: Boolean) :
        FollowListScreenAction
}

sealed interface FollowListScreenEffect

sealed interface FollowListScreenResult {
    data class ContextInitialized(
        val currentUid: String,
        val targetUid: String,
        val initialTab: Int
    ) : FollowListScreenResult

    data class TargetUserLoaded(val username: String) : FollowListScreenResult
    data class TabSelected(val tabIndex: Int) : FollowListScreenResult

    data object FollowingLoading : FollowListScreenResult
    data class FollowingLoaded(val users: List<UserProfile>) : FollowListScreenResult
    data class FollowingError(val message: String) : FollowListScreenResult

    data object FollowersLoading : FollowListScreenResult
    data class FollowersLoaded(val users: List<UserProfile>) : FollowListScreenResult
    data class FollowersError(val message: String) : FollowListScreenResult

    data class FollowingSetSynced(val followingUserIds: Set<String>) : FollowListScreenResult
    data class FollowerSetSynced(val followerUserIds: Set<String>) : FollowListScreenResult
    data class FollowUpdated(val targetUid: String, val isFollowing: Boolean) :
        FollowListScreenResult

    data object NavigateBack : FollowListScreenResult
    data class NavigateToUser(val targetUid: String, val isCurrentUser: Boolean) :
        FollowListScreenResult
}