package com.sapphyx.logeon.viewModelImpl.followList

import androidx.lifecycle.SavedStateHandle
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import java.util.Collections
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
class FollowListScreenInteractor @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val authRepository: AuthenticationRepository,
    private val userRepository: UserRepository
) : BaseInteractor<FollowListScreenAction, FollowListScreenResult> {

    private val targetUid: String =
        savedStateHandle.get<String>(ParameterizedDestination.FollowList.ARG_UID).orEmpty()

    private val initialTab: Int =
        (savedStateHandle.get<Int>(ParameterizedDestination.FollowList.ARG_INITIAL_TAB)
            ?: ParameterizedDestination.FollowList.TAB_FOLLOWING)
            .coerceIn(
                ParameterizedDestination.FollowList.TAB_FOLLOWING,
                ParameterizedDestination.FollowList.TAB_FOLLOWERS
            )

    private val retryFollowingTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val retryFollowersTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val inFlightFollowUserIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightRemoveFollowerIds = Collections.synchronizedSet(mutableSetOf<String>())

    private val currentUidFlow: Flow<String> = authRepository.observeCurrentUserId()
        .distinctUntilChanged()

    override fun initResults(): Flow<FollowListScreenResult> {
        if (targetUid.isBlank()) {
            val currentUid = authRepository.currentUser?.uid.orEmpty()
            return flowOf(
                FollowListScreenResult.ContextInitialized(
                    currentUid = currentUid,
                    targetUid = EMPTY_STRING,
                    initialTab = initialTab
                ),
                FollowListScreenResult.FollowingError(DEFAULT_LOAD_ERROR),
                FollowListScreenResult.FollowersError(DEFAULT_LOAD_ERROR)
            )
        }

        val authScopedFlows = currentUidFlow.flatMapLatest { currentUid ->
            merge(
                flowOf(
                    FollowListScreenResult.ContextInitialized(
                        currentUid = currentUid,
                        targetUid = targetUid,
                        initialTab = initialTab
                    )
                ),
                observeFollowingList(currentUid),
                observeFollowersList(currentUid),
                observeViewerFollowingIds(currentUid),
                observeViewerFollowerIds(currentUid)
            )
        }

        return merge(
            observeTargetUsername(),
            authScopedFlows
        )
    }

    override fun actionToResult(action: FollowListScreenAction): Flow<FollowListScreenResult> =
        when (action) {
            is FollowListScreenAction.BackClick ->
                flowOf(FollowListScreenResult.NavigateBack)

            is FollowListScreenAction.TabSelected ->
                flowOf(
                    FollowListScreenResult.TabSelected(
                        action.tabIndex.coerceIn(
                            ParameterizedDestination.FollowList.TAB_FOLLOWING,
                            ParameterizedDestination.FollowList.TAB_FOLLOWERS
                        )
                    )
                )

            is FollowListScreenAction.SearchQueryChanged ->
                flowOf(FollowListScreenResult.SearchQueryUpdated(action.query))

            is FollowListScreenAction.RetryFollowingClick -> {
                retryFollowingTrigger.tryEmit(Unit)
                flowOf(FollowListScreenResult.FollowingLoading)
            }

            is FollowListScreenAction.RetryFollowersClick -> {
                retryFollowersTrigger.tryEmit(Unit)
                flowOf(FollowListScreenResult.FollowersLoading)
            }

            is FollowListScreenAction.UserClick ->
                flowOf(
                    FollowListScreenResult.NavigateToUser(
                        targetUid = action.userUid,
                        isCurrentUser = action.userUid == authRepository.currentUser?.uid
                    )
                )

            is FollowListScreenAction.ToggleFollowClick ->
                toggleFollow(action.userUid, action.currentlyFollowing)

            is FollowListScreenAction.RequestRemoveFollowerClick ->
                flowOf(FollowListScreenResult.RemoveFollowerPromptOpened(action.user))

            is FollowListScreenAction.DismissRemoveFollowerDialog ->
                flowOf(FollowListScreenResult.RemoveFollowerPromptDismissed)

            is FollowListScreenAction.ConfirmRemoveFollowerClick ->
                removeFollower(action.user)
        }

    private fun observeTargetUsername(): Flow<FollowListScreenResult> = flow {
        val cached = userRepository.getCachedUserProfile(targetUid)
        if (cached != null && cached.username.isNotBlank()) {
            emit(FollowListScreenResult.TargetUserLoaded(cached.username))
            return@flow
        }
        val state = userRepository.observeUserProfile(targetUid)
            .firstOrNull { it !is UserProfileState.Loading }
        val username = (state as? UserProfileState.Success)?.profile?.username.orEmpty()
        if (username.isNotBlank()) {
            emit(FollowListScreenResult.TargetUserLoaded(username))
        }
    }

    private fun observeFollowingList(currentUid: String): Flow<FollowListScreenResult> {
        val isOwnList = currentUid.isNotBlank() && currentUid == targetUid
        val externalCountChanges = if (isOwnList) {
            emptyFlow()
        } else {
            userRepository.observeUserProfile(targetUid)
                .map { state -> (state as? UserProfileState.Success)?.profile?.followingCount }
                .distinctUntilChanged()
                .drop(1)
        }

        return merge(
            retryFollowingTrigger.onStart { emit(Unit) },
            externalCountChanges
        ).flatMapLatest {
            flow {
                emit(FollowListScreenResult.FollowingLoading)
                val users = userRepository.getFollowingUsers(targetUid)
                users.forEach { userRepository.seedProfile(it) }
                emit(FollowListScreenResult.FollowingLoaded(users))
            }.catch { throwable ->
                if (throwable is CancellationException) throw throwable
                emit(
                    FollowListScreenResult.FollowingError(
                        throwable.message ?: DEFAULT_LOAD_ERROR
                    )
                )
            }
        }
    }

    private fun observeFollowersList(currentUid: String): Flow<FollowListScreenResult> {
        val isOwnList = currentUid.isNotBlank() && currentUid == targetUid
        val externalCountChanges = if (isOwnList) {
            emptyFlow()
        } else {
            userRepository.observeUserProfile(targetUid)
                .map { state -> (state as? UserProfileState.Success)?.profile?.followerCount }
                .distinctUntilChanged()
                .drop(1)
        }

        return merge(
            retryFollowersTrigger.onStart { emit(Unit) },
            externalCountChanges
        ).flatMapLatest {
            flow {
                emit(FollowListScreenResult.FollowersLoading)
                val users = userRepository.getFollowerUsers(targetUid)
                users.forEach { userRepository.seedProfile(it) }
                emit(FollowListScreenResult.FollowersLoaded(users))
            }.catch { throwable ->
                if (throwable is CancellationException) throw throwable
                emit(
                    FollowListScreenResult.FollowersError(
                        throwable.message ?: DEFAULT_LOAD_ERROR
                    )
                )
            }
        }
    }

    private fun observeViewerFollowingIds(currentUid: String): Flow<FollowListScreenResult> {
        if (currentUid.isBlank()) {
            return flowOf(FollowListScreenResult.FollowingSetSynced(emptySet()))
        }
        return userRepository.observeFollowingUids(currentUid).map { ids ->
            FollowListScreenResult.FollowingSetSynced(ids)
        }
    }

    private fun observeViewerFollowerIds(currentUid: String): Flow<FollowListScreenResult> {
        if (currentUid.isBlank()) {
            return flowOf(FollowListScreenResult.FollowerSetSynced(emptySet()))
        }
        return userRepository.observeFollowerUids(currentUid).map { ids ->
            FollowListScreenResult.FollowerSetSynced(ids)
        }
    }

    private fun toggleFollow(
        userUid: String,
        currentlyFollowing: Boolean
    ): Flow<FollowListScreenResult> = flow {
        val currentUid = authRepository.currentUser?.uid ?: return@flow
        if (currentUid == userUid || userUid.isBlank()) return@flow
        if (!inFlightFollowUserIds.add(userUid)) return@flow
        val optimisticFollowing = !currentlyFollowing
        emit(
            FollowListScreenResult.FollowUpdating(
                targetUid = userUid,
                isFollowing = optimisticFollowing
            )
        )
        try {
            val confirmedFollowing = userRepository.toggleFollow(
                currentUid = currentUid,
                targetUid = userUid,
                currentlyFollowing = currentlyFollowing
            )
            emit(
                FollowListScreenResult.FollowCompleted(
                    targetUid = userUid,
                    isFollowing = confirmedFollowing
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                FollowListScreenResult.FollowFailed(
                    targetUid = userUid,
                    isFollowing = currentlyFollowing,
                    message = e.message ?: DEFAULT_FOLLOW_ERROR
                )
            )
        } finally {
            inFlightFollowUserIds.remove(userUid)
        }
    }

    private fun removeFollower(user: UserProfile): Flow<FollowListScreenResult> = flow {
        val currentUid = authRepository.currentUser?.uid ?: return@flow
        if (currentUid != targetUid || user.uid.isBlank() || user.uid == currentUid) return@flow
        if (!inFlightRemoveFollowerIds.add(user.uid)) return@flow
        emit(FollowListScreenResult.FollowerRemoved(followerUid = user.uid))
        try {
            userRepository.removeFollower(
                currentUid = currentUid,
                followerUid = user.uid
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                FollowListScreenResult.FollowerRemoveFailed(
                    user = user,
                    message = e.message ?: DEFAULT_REMOVE_FOLLOWER_ERROR
                )
            )
        } finally {
            inFlightRemoveFollowerIds.remove(user.uid)
        }
    }

    private companion object {
        const val DEFAULT_LOAD_ERROR = "Unable to load users."
        const val DEFAULT_FOLLOW_ERROR = "Unable to update follow status."
        const val DEFAULT_REMOVE_FOLLOWER_ERROR = "Unable to remove follower."
        const val EMPTY_STRING = ""
    }
}