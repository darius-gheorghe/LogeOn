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
            is UserSearchScreenResult.QueryUpdated -> {
                val previousNormalized = previousState.query.trim().removePrefix(AT_SYMBOL_STRING)
                val nextNormalized = result.query.trim().removePrefix(AT_SYMBOL_STRING)
                val hasSearchTerm = nextNormalized.isNotEmpty()
                val queryChanged = nextNormalized != previousNormalized
                previousState.copy(
                    query = result.query,
                    isSearching = hasSearchTerm && (queryChanged || previousState.isSearching),
                    results = if (hasSearchTerm) previousState.results else emptyList(),
                    errorMessage = if (queryChanged) null else previousState.errorMessage
                )
            }

            is UserSearchScreenResult.SearchCleared ->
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

            is UserSearchScreenResult.SearchLoaded ->
                previousState.copy(
                    isSearching = false,
                    results = result.users,
                    errorMessage = null
                )

            is UserSearchScreenResult.SearchError ->
                previousState.copy(
                    isSearching = false,
                    errorMessage = result.message
                )

            is UserSearchScreenResult.NavigateToUser -> {
                if (result.isCurrentUser) {
                    navigationManager.navigateTab(LogeOnDestinations.Profile)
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

    private companion object {
        const val AT_SYMBOL_STRING = "@"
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
    data object RetrySearchClick : UserSearchScreenAction
    data class UserClick(val uid: String) : UserSearchScreenAction
    data object BackClick : UserSearchScreenAction
}

sealed interface UserSearchScreenEffect

sealed interface UserSearchScreenResult {
    data class QueryUpdated(val query: String) : UserSearchScreenResult
    data object SearchCleared : UserSearchScreenResult
    data object Searching : UserSearchScreenResult
    data class SearchLoaded(val users: List<UserProfile>) : UserSearchScreenResult
    data class SearchError(val message: String) : UserSearchScreenResult
    data class NavigateToUser(val targetUid: String, val isCurrentUser: Boolean) :
        UserSearchScreenResult

    data object NavigateBack : UserSearchScreenResult
}