package com.sapphyx.logeon.viewModelImpl.userSearch

import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class UserSearchScreenInteractor @Inject constructor(
    private val authRepository: AuthenticationRepository,
    private val userRepository: UserRepository
) : BaseInteractor<UserSearchScreenAction, UserSearchScreenResult> {

    private val latestRawQuery = MutableStateFlow(EMPTY_STRING)
    private val retryTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun initResults(): Flow<UserSearchScreenResult> {
        val debouncedQueries = latestRawQuery
            .debounce(SEARCH_DEBOUNCE_MS.milliseconds)
            .map { it.trim().removePrefix(AT_SYMBOL_STRING) }
            .distinctUntilChanged()

        val retryQueries = retryTrigger
            .map { latestRawQuery.value.trim().removePrefix(AT_SYMBOL_STRING) }

        return merge(debouncedQueries, retryQueries)
            .flatMapLatest { normalizedQuery ->
                if (normalizedQuery.isEmpty()) {
                    flowOf(UserSearchScreenResult.SearchCleared)
                } else {
                    flow {
                        emit(UserSearchScreenResult.Searching)
                        val users = userRepository.searchUsers(query = normalizedQuery)
                        users.forEach { userRepository.seedProfile(it) }
                        emit(UserSearchScreenResult.SearchLoaded(users))
                    }.catch { throwable ->
                        if (throwable is CancellationException) throw throwable
                        emit(
                            UserSearchScreenResult.SearchError(
                                throwable.message ?: DEFAULT_SEARCH_ERROR
                            )
                        )
                    }
                }
            }
    }

    override fun actionToResult(action: UserSearchScreenAction): Flow<UserSearchScreenResult> =
        when (action) {
            is UserSearchScreenAction.QueryChanged -> {
                latestRawQuery.value = action.query
                flowOf(UserSearchScreenResult.QueryUpdated(action.query))
            }

            is UserSearchScreenAction.ClearQueryClick -> {
                latestRawQuery.value = EMPTY_STRING
                flowOf(
                    UserSearchScreenResult.QueryUpdated(EMPTY_STRING),
                    UserSearchScreenResult.SearchCleared
                )
            }

            is UserSearchScreenAction.RetrySearchClick -> {
                val normalized = latestRawQuery.value.trim().removePrefix(AT_SYMBOL_STRING)
                if (normalized.isEmpty()) {
                    flowOf(UserSearchScreenResult.SearchCleared)
                } else {
                    retryTrigger.tryEmit(Unit)
                    flowOf(UserSearchScreenResult.Searching)
                }
            }

            is UserSearchScreenAction.UserClick ->
                flowOf(
                    UserSearchScreenResult.NavigateToUser(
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
        const val EMPTY_STRING = ""
        const val AT_SYMBOL_STRING = "@"
    }
}