package com.sapphyx.logeon.viewModelImpl.userSearch

import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class UserSearchScreenViewModel @Inject constructor(
    interactor: UserSearchScreenInteractor,
    private val navigationManager: NavigationManager
) : BaseViewModel<UserSearchScreenState, UserSearchScreenAction, UserSearchScreenEffect, UserSearchScreenResult>(
    interactor = interactor,
    initialUiState = UserSearchScreenState()
) {

    override suspend fun handleResult(
        previousState: UserSearchScreenState,
        result: UserSearchScreenResult
    ): UserSearchScreenState {
        return when (result) {
            is UserSearchScreenResult.QueryUpdated ->
                previousState.copy(
                    query = result.query,
                    errorMessage = null
                )

            is UserSearchScreenResult.SearchScreenCleared ->
                previousState.copy(
                    isSearching = false,
                    results = emptyList(),
                    errorMessage = null
                )

            is UserSearchScreenResult.Searching ->
                previousState.copy(
                    isSearching = true,
                    errorMessage = null
                )

            is UserSearchScreenResult.SearchScreenLoaded ->
                previousState.copy(
                    isSearching = false,
                    results = result.users,
                    errorMessage = null
                )

            is UserSearchScreenResult.SearchScreenError ->
                previousState.copy(
                    isSearching = false,
                    errorMessage = result.message
                )

            is UserSearchScreenResult.NavigateToUserScreen -> {
                if (result.isCurrentUser) {
                    navigationManager.navigate(LogeOnDestinations.Profile)
                } else {
                    navigationManager.navigate(ParameterizedDestination.UserProfile(result.targetUid))
                }
                previousState
            }

            is UserSearchScreenResult.NavigateBack -> {
                navigationManager.navigateBack()
                previousState
            }
        }
    }
}

data class UserSearchScreenState(
    val query: String = "",
    val isSearching: Boolean = false,
    val results: List<UserProfile> = emptyList(),
    val errorMessage: String? = null
)

sealed interface UserSearchScreenAction {
    data class QueryChanged(val query: String) : UserSearchScreenAction
    data object ClearQueryClick : UserSearchScreenAction
    data class UserClickScreen(val uid: String) : UserSearchScreenAction
    data object BackClick : UserSearchScreenAction
}

sealed interface UserSearchScreenEffect

sealed interface UserSearchScreenResult {
    data class QueryUpdated(val query: String) : UserSearchScreenResult
    data object SearchScreenCleared : UserSearchScreenResult
    data object Searching : UserSearchScreenResult
    data class SearchScreenLoaded(val users: List<UserProfile>) : UserSearchScreenResult
    data class SearchScreenError(val message: String) : UserSearchScreenResult
    data class NavigateToUserScreen(val targetUid: String, val isCurrentUser: Boolean) :
        UserSearchScreenResult

    data object NavigateBack : UserSearchScreenResult
}