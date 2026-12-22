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
                    selectedTab = result.initialTab.coerceIn(0, 1)
                )

            is FollowListScreenResult.TargetUserLoaded ->
                previousState.copy(targetUsername = result.username)

            is FollowListScreenResult.TabSelected ->
                previousState.copy(selectedTab = result.tabIndex.coerceIn(0, 1))

            is FollowListScreenResult.SearchQueryUpdated ->
                previousState.copy(
                    searchQuery = result.query,
                    filteredFollowingUsers = filterUsers(
                        previousState.followingUsers,
                        result.query
                    ),
                    filteredFollowerUsers = filterUsers(previousState.followerUsers, result.query)
                )

            is FollowListScreenResult.FollowingLoading ->
                previousState.copy(
                    isFollowingLoading = true,
                    followingError = null
                )

            is FollowListScreenResult.FollowingLoaded ->
                previousState.copy(
                    isFollowingLoading = false,
                    followingError = null,
                    followingUsers = result.users,
                    filteredFollowingUsers = filterUsers(result.users, previousState.searchQuery)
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
                    followerUsers = result.users,
                    filteredFollowerUsers = filterUsers(result.users, previousState.searchQuery)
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

            is FollowListScreenResult.FollowUpdating ->
                applyFollowState(
                    previousState = previousState,
                    targetUid = result.targetUid,
                    isFollowing = result.isFollowing,
                    updatingIds = previousState.updatingFollowUserIds + result.targetUid
                )

            is FollowListScreenResult.FollowCompleted ->
                applyFollowState(
                    previousState = previousState,
                    targetUid = result.targetUid,
                    isFollowing = result.isFollowing,
                    updatingIds = previousState.updatingFollowUserIds - result.targetUid
                )

            is FollowListScreenResult.FollowFailed -> {
                emitEffect(FollowListScreenEffect.ShowSnackbar(result.message))
                applyFollowState(
                    previousState = previousState,
                    targetUid = result.targetUid,
                    isFollowing = result.isFollowing,
                    updatingIds = previousState.updatingFollowUserIds - result.targetUid
                )
            }

            is FollowListScreenResult.RemoveFollowerPromptOpened ->
                previousState.copy(followerPendingRemoval = result.user)

            is FollowListScreenResult.RemoveFollowerPromptDismissed ->
                previousState.copy(followerPendingRemoval = null)

            is FollowListScreenResult.FollowerRemoved -> {
                val updatedFollowers =
                    previousState.followerUsers.filterNot { it.uid == result.followerUid }
                previousState.copy(
                    followerPendingRemoval = null,
                    followerUsers = updatedFollowers,
                    filteredFollowerUsers = filterUsers(
                        updatedFollowers,
                        previousState.searchQuery
                    ),
                    followerUserIds = previousState.followerUserIds - result.followerUid
                )
            }

            is FollowListScreenResult.FollowerRemoveFailed -> {
                val restoredUsers =
                    if (previousState.followerUsers.any { it.uid == result.user.uid }) {
                        previousState.followerUsers
                    } else {
                        previousState.followerUsers + result.user
                    }
                emitEffect(FollowListScreenEffect.ShowSnackbar(result.message))
                previousState.copy(
                    followerUsers = restoredUsers,
                    filteredFollowerUsers = filterUsers(restoredUsers, previousState.searchQuery),
                    followerUserIds = previousState.followerUserIds + result.user.uid
                )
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

    private fun filterUsers(users: List<UserProfile>, rawQuery: String): List<UserProfile> {
        val query = rawQuery.trim()
        if (query.isBlank()) return users
        return users.filter { user ->
            user.username.contains(query, ignoreCase = true) ||
                    user.displayName?.contains(query, ignoreCase = true) == true
        }
    }

    private fun applyFollowState(
        previousState: FollowListScreenState,
        targetUid: String,
        isFollowing: Boolean,
        updatingIds: Set<String>
    ): FollowListScreenState {
        val updatedFollowingIds = if (isFollowing) {
            previousState.followingUserIds + targetUid
        } else {
            previousState.followingUserIds - targetUid
        }

        val updatedFollowingUsers = if (previousState.isOwnList) {
            if (isFollowing) {
                val alreadyInList =
                    previousState.followingUsers.any { it.uid == targetUid }
                val profile =
                    previousState.followerUsers.firstOrNull { it.uid == targetUid }
                if (!alreadyInList && profile != null) {
                    previousState.followingUsers + profile
                } else {
                    previousState.followingUsers
                }
            } else {
                previousState.followingUsers.filterNot { it.uid == targetUid }
            }
        } else {
            previousState.followingUsers
        }

        return previousState.copy(
            followingUserIds = updatedFollowingIds,
            followingUsers = updatedFollowingUsers,
            filteredFollowingUsers = filterUsers(
                updatedFollowingUsers,
                previousState.searchQuery
            ),
            updatingFollowUserIds = updatingIds
        )
    }
}

data class FollowListScreenState(
    val currentUid: String = "",
    val targetUid: String = "",
    val targetUsername: String = "",
    val selectedTab: Int = ParameterizedDestination.FollowList.TAB_FOLLOWERS,
    val searchQuery: String = "",
    val isFollowingLoading: Boolean = true,
    val followingUsers: List<UserProfile> = emptyList(),
    val filteredFollowingUsers: List<UserProfile> = emptyList(),
    val followingError: String? = null,
    val isFollowersLoading: Boolean = true,
    val followerUsers: List<UserProfile> = emptyList(),
    val filteredFollowerUsers: List<UserProfile> = emptyList(),
    val followersError: String? = null,
    val followingUserIds: Set<String> = emptySet(),
    val followerUserIds: Set<String> = emptySet(),
    val followerPendingRemoval: UserProfile? = null,
    val updatingFollowUserIds: Set<String> = emptySet()
) {
    val isOwnList: Boolean
        get() = currentUid.isNotBlank() && currentUid == targetUid
}

sealed interface FollowListScreenAction {
    data object BackClick : FollowListScreenAction
    data class TabSelected(val tabIndex: Int) : FollowListScreenAction
    data class SearchQueryChanged(val query: String) : FollowListScreenAction
    data object RetryFollowingClick : FollowListScreenAction
    data object RetryFollowersClick : FollowListScreenAction
    data class UserClick(val userUid: String) : FollowListScreenAction
    data class ToggleFollowClick(val userUid: String, val currentlyFollowing: Boolean) :
        FollowListScreenAction

    data class RequestRemoveFollowerClick(val user: UserProfile) : FollowListScreenAction
    data object DismissRemoveFollowerDialog : FollowListScreenAction
    data class ConfirmRemoveFollowerClick(val user: UserProfile) : FollowListScreenAction
}

sealed interface FollowListScreenEffect {
    data class ShowSnackbar(val message: String) : FollowListScreenEffect
}

sealed interface FollowListScreenResult {
    data class ContextInitialized(
        val currentUid: String,
        val targetUid: String,
        val initialTab: Int
    ) : FollowListScreenResult

    data class TargetUserLoaded(val username: String) : FollowListScreenResult
    data class TabSelected(val tabIndex: Int) : FollowListScreenResult
    data class SearchQueryUpdated(val query: String) : FollowListScreenResult

    data object FollowingLoading : FollowListScreenResult
    data class FollowingLoaded(val users: List<UserProfile>) : FollowListScreenResult
    data class FollowingError(val message: String) : FollowListScreenResult

    data object FollowersLoading : FollowListScreenResult
    data class FollowersLoaded(val users: List<UserProfile>) : FollowListScreenResult
    data class FollowersError(val message: String) : FollowListScreenResult

    data class FollowingSetSynced(val followingUserIds: Set<String>) : FollowListScreenResult
    data class FollowerSetSynced(val followerUserIds: Set<String>) : FollowListScreenResult
    data class FollowUpdating(val targetUid: String, val isFollowing: Boolean) :
        FollowListScreenResult

    data class FollowCompleted(val targetUid: String, val isFollowing: Boolean) :
        FollowListScreenResult

    data class FollowFailed(val targetUid: String, val isFollowing: Boolean, val message: String) :
        FollowListScreenResult

    data class RemoveFollowerPromptOpened(val user: UserProfile) : FollowListScreenResult
    data object RemoveFollowerPromptDismissed : FollowListScreenResult
    data class FollowerRemoved(val followerUid: String) : FollowListScreenResult
    data class FollowerRemoveFailed(val user: UserProfile, val message: String) :
        FollowListScreenResult

    data object NavigateBack : FollowListScreenResult
    data class NavigateToUser(val targetUid: String, val isCurrentUser: Boolean) :
        FollowListScreenResult
}