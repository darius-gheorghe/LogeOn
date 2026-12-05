package com.sapphyx.logeon.viewModelImpl.userSearch

import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class UserSearchScreenInteractor @Inject constructor(
    private val authRepository: AuthenticationRepository,
    private val userRepository: UserRepository
) : BaseInteractor<UserSearchScreenAction, UserSearchScreenResult> {

    private val searchQueries = MutableSharedFlow<String>(extraBufferCapacity = 1)

    override fun initResults(): Flow<UserSearchScreenResult> =
        searchQueries
            .debounce(SEARCH_DEBOUNCE_MS.milliseconds)
            .distinctUntilChanged()
            .flatMapLatest { rawQuery ->
                val trimmed = rawQuery.trim().removePrefix(AT_SYMBOL_STRING)
                if (trimmed.isEmpty()) {
                    flowOf(UserSearchScreenResult.SearchScreenCleared)
                } else {
                    flow {
                        emit(UserSearchScreenResult.Searching)
                        val users = userRepository.searchUsers(query = trimmed)
                        emit(UserSearchScreenResult.SearchScreenLoaded(users))
                    }.catch { throwable ->
                        emit(
                            UserSearchScreenResult.SearchScreenError(
                                throwable.message ?: DEFAULT_SEARCH_ERROR
                            )
                        )
                    }
                }
            }

    override fun actionToResult(action: UserSearchScreenAction): Flow<UserSearchScreenResult> =
        when (action) {
            is UserSearchScreenAction.QueryChanged -> {
                searchQueries.tryEmit(action.query)
                flowOf(UserSearchScreenResult.QueryUpdated(action.query))
            }

            is UserSearchScreenAction.ClearQueryClick -> {
                searchQueries.tryEmit(EMPTY_STRING)
                flowOf(
                    UserSearchScreenResult.QueryUpdated(EMPTY_STRING),
                    UserSearchScreenResult.SearchScreenCleared
                )
            }

            is UserSearchScreenAction.UserClickScreen ->
                flowOf(
                    UserSearchScreenResult.NavigateToUserScreen(
                        targetUid = action.uid,
                        isCurrentUser = action.uid == authRepository.currentUser?.uid
                    )
                )

            is UserSearchScreenAction.BackClick ->
                flowOf(UserSearchScreenResult.NavigateBack)
        }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
        const val DEFAULT_SEARCH_ERROR = "Unable to search users."
        private const val EMPTY_STRING = ""
        private const val AT_SYMBOL_STRING = "@"
    }
}