package com.sapphyx.logeon.test.viewModelImpl.followList

import androidx.lifecycle.SavedStateHandle
import com.google.firebase.auth.FirebaseUser
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenAction
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenInteractor
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FollowListScreenInteractorTest {

    private lateinit var authRepository: AuthenticationRepository
    private lateinit var userRepository: UserRepository
    private lateinit var firebaseUser: FirebaseUser

    @Before
    fun setUp() {
        authRepository = mockk(relaxed = true)
        userRepository = mockk(relaxed = true)
        firebaseUser = mockk(relaxed = true)

        every { firebaseUser.uid } returns "viewer-1"
        every { authRepository.currentUser } returns firebaseUser
        every { authRepository.observeCurrentUserId() } returns flowOf("viewer-1")
        every { userRepository.getCachedUserProfile(any()) } returns null
        every { userRepository.observeUserProfile(any()) } returns emptyFlow()
        every { userRepository.observeFollowingUids(any()) } returns flowOf(emptySet())
        every { userRepository.observeFollowerUids(any()) } returns flowOf(emptySet())
        coEvery { userRepository.getFollowingUsers(any(), any()) } returns emptyList()
        coEvery { userRepository.getFollowerUsers(any(), any()) } returns emptyList()
    }

    private fun createInteractor(
        targetUid: String = "target-1",
        initialTab: Int = ParameterizedDestination.FollowList.TAB_FOLLOWING
    ): FollowListScreenInteractor {
        val savedStateHandle = SavedStateHandle(
            mapOf(
                ParameterizedDestination.FollowList.ARG_UID to targetUid,
                ParameterizedDestination.FollowList.ARG_INITIAL_TAB to initialTab
            )
        )
        return FollowListScreenInteractor(
            savedStateHandle = savedStateHandle,
            authRepository = authRepository,
            userRepository = userRepository
        )
    }

    @Test
    fun `initResults emits errors immediately when targetUid is blank`() = runTest {
        val interactor = createInteractor(
            targetUid = "",
            initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
        )

        val results = interactor.initResults().toList()

        assertEquals(3, results.size)
        assertEquals(
            FollowListScreenResult.ContextInitialized(
                currentUid = "viewer-1",
                targetUid = "",
                initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
            ),
            results[0]
        )
        assertTrue(results[1] is FollowListScreenResult.FollowingError)
        assertTrue(results[2] is FollowListScreenResult.FollowersError)
    }

    @Test
    fun `initResults loads initial lists, target username, and syncs viewer following and follower sets`() =
        runTest {
            val u1 = UserProfile(uid = "u1", username = "sam")
            val u2 = UserProfile(uid = "u2", username = "jordan")
            val targetProfile = UserProfile(
                uid = "target-1",
                username = "alex",
                followingCount = 1L,
                followerCount = 1L
            )

            every { userRepository.getCachedUserProfile("target-1") } returns targetProfile
            coEvery { userRepository.getFollowingUsers("target-1", false) } returns listOf(u1)
            coEvery { userRepository.getFollowerUsers("target-1", false) } returns listOf(u2)
            every { userRepository.observeFollowingUids("viewer-1") } returns flowOf(setOf("u1"))
            every { userRepository.observeFollowerUids("viewer-1") } returns flowOf(setOf("u2"))

            val interactor = createInteractor(targetUid = "target-1")
            val results = mutableListOf<FollowListScreenResult>()
            val job = launch {
                interactor.initResults().collect { results.add(it) }
            }
            runCurrent()

            assertTrue(
                results.contains(
                    FollowListScreenResult.ContextInitialized(
                        currentUid = "viewer-1",
                        targetUid = "target-1",
                        initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWING
                    )
                )
            )
            assertTrue(results.contains(FollowListScreenResult.TargetUserLoaded("alex")))
            assertTrue(results.contains(FollowListScreenResult.FollowingLoaded(listOf(u1))))
            assertTrue(results.contains(FollowListScreenResult.FollowersLoaded(listOf(u2))))
            assertTrue(results.contains(FollowListScreenResult.FollowingSetSynced(setOf("u1"))))
            assertTrue(results.contains(FollowListScreenResult.FollowerSetSynced(setOf("u2"))))

            job.cancel()
        }

    @Test
    fun `initResults reloads following and followers lists in real time when profile counts change`() =
        runTest {
            val u1 = UserProfile(uid = "u1", username = "sam")
            val u2 = UserProfile(uid = "u2", username = "jordan")
            val profileFlow = MutableStateFlow<UserProfileState>(
                UserProfileState.Success(
                    UserProfile(
                        uid = "target-1",
                        username = "alex",
                        followingCount = 1L,
                        followerCount = 0L
                    )
                )
            )

            every { userRepository.observeUserProfile("target-1") } returns profileFlow
            coEvery { userRepository.getFollowingUsers("target-1", false) } returnsMany listOf(
                listOf(u1),
                listOf(u1, u2)
            )
            coEvery { userRepository.getFollowerUsers("target-1", false) } returnsMany listOf(
                emptyList(),
                listOf(u2)
            )

            val interactor = createInteractor(targetUid = "target-1")
            val collected = mutableListOf<FollowListScreenResult>()
            val job = launch {
                interactor.initResults().collect { collected.add(it) }
            }
            runCurrent()

            assertTrue(collected.contains(FollowListScreenResult.FollowingLoaded(listOf(u1))))
            assertTrue(collected.contains(FollowListScreenResult.FollowersLoaded(emptyList())))

            // Simulate real-time profile count update
            profileFlow.value = UserProfileState.Success(
                UserProfile(
                    uid = "target-1",
                    username = "alex",
                    followingCount = 2L,
                    followerCount = 1L
                )
            )
            runCurrent()

            assertTrue(collected.contains(FollowListScreenResult.FollowingLoaded(listOf(u1, u2))))
            assertTrue(collected.contains(FollowListScreenResult.FollowersLoaded(listOf(u2))))

            job.cancel()
        }

    @Test
    fun `initResults streams real-time follower and following set changes`() = runTest {
        val followingFlow = MutableSharedFlow<Set<String>>(replay = 1).apply {
            tryEmit(setOf("u1"))
        }
        val followerFlow = MutableSharedFlow<Set<String>>(replay = 1).apply {
            tryEmit(emptySet())
        }
        every { userRepository.observeFollowingUids("viewer-1") } returns followingFlow
        every { userRepository.observeFollowerUids("viewer-1") } returns followerFlow

        val interactor = createInteractor(targetUid = "target-1")
        val collected = mutableListOf<FollowListScreenResult>()
        val job = launch {
            interactor.initResults().collect { collected.add(it) }
        }
        runCurrent()

        followerFlow.tryEmit(setOf("u3"))
        followingFlow.tryEmit(emptySet())
        runCurrent()

        assertTrue(collected.contains(FollowListScreenResult.FollowerSetSynced(setOf("u3"))))
        assertTrue(collected.contains(FollowListScreenResult.FollowingSetSynced(emptySet())))

        job.cancel()
    }

    @Test
    fun `actionToResult ToggleFollowClick emits FollowUpdating, FollowCompleted, and FollowFailed on error`() =
        runTest {
            val interactor = createInteractor(targetUid = "target-1")

            coEvery {
                userRepository.toggleFollow("viewer-1", "u2", false)
            } returns true

            val successResults = interactor.actionToResult(
                FollowListScreenAction.ToggleFollowClick(userUid = "u2", currentlyFollowing = false)
            ).toList()

            assertEquals(
                listOf(
                    FollowListScreenResult.FollowUpdating(targetUid = "u2", isFollowing = true),
                    FollowListScreenResult.FollowCompleted(targetUid = "u2", isFollowing = true)
                ),
                successResults
            )
            coVerify(exactly = 1) { userRepository.toggleFollow("viewer-1", "u2", false) }
            coEvery {
                userRepository.toggleFollow("viewer-1", "u2", false)
            } throws RuntimeException("Network failure")
            val failedResults = interactor.actionToResult(
                FollowListScreenAction.ToggleFollowClick(userUid = "u2", currentlyFollowing = false)
            ).toList()
            assertEquals(
                listOf(
                    FollowListScreenResult.FollowUpdating(targetUid = "u2", isFollowing = true),
                    FollowListScreenResult.FollowFailed(
                        targetUid = "u2",
                        isFollowing = false,
                        message = "Network failure"
                    )
                ),
                failedResults
            )
        }

    @Test
    fun `actionToResult ConfirmRemoveFollowerClick removes follower on own list and rolls back on failure`() =
        runTest {
            val follower = UserProfile(uid = "u2", username = "jordan")
            val ownInteractor = createInteractor(targetUid = "viewer-1")
            coEvery { userRepository.removeFollower("viewer-1", "u2") } returns Unit
            val successResults = ownInteractor.actionToResult(
                FollowListScreenAction.ConfirmRemoveFollowerClick(follower)
            ).toList()
            assertEquals(
                listOf(FollowListScreenResult.FollowerRemoved(followerUid = "u2")),
                successResults
            )
            coVerify(exactly = 1) { userRepository.removeFollower("viewer-1", "u2") }
            coEvery {
                userRepository.removeFollower("viewer-1", "u2")
            } throws RuntimeException("Remove failed")
            val failedResults = ownInteractor.actionToResult(
                FollowListScreenAction.ConfirmRemoveFollowerClick(follower)
            ).toList()
            assertEquals(
                listOf(
                    FollowListScreenResult.FollowerRemoved(followerUid = "u2"),
                    FollowListScreenResult.FollowerRemoveFailed(
                        user = follower,
                        message = "Remove failed"
                    )
                ),
                failedResults
            )
        }

    @Test
    fun `actionToResult RetryFollowingClick and RetryFollowersClick trigger reloads`() = runTest {
        val u1 = UserProfile(uid = "u1", username = "sam")
        val u2 = UserProfile(uid = "u2", username = "jordan")
        coEvery { userRepository.getFollowingUsers("target-1", false) } returns listOf(u1)
        coEvery { userRepository.getFollowerUsers("target-1", false) } returns listOf(u2)
        val interactor = createInteractor(targetUid = "target-1")
        val collected = mutableListOf<FollowListScreenResult>()
        val job = launch {
            interactor.initResults().collect { collected.add(it) }
        }
        runCurrent()
        val retryFollowing = interactor.actionToResult(FollowListScreenAction.RetryFollowingClick)
            .take(1)
            .toList()
        val retryFollowers = interactor.actionToResult(FollowListScreenAction.RetryFollowersClick)
            .take(1)
            .toList()
        runCurrent()
        assertEquals(listOf(FollowListScreenResult.FollowingLoading), retryFollowing)
        assertEquals(listOf(FollowListScreenResult.FollowersLoading), retryFollowers)
        coVerify(exactly = 2) { userRepository.getFollowingUsers("target-1", false) }
        coVerify(exactly = 2) { userRepository.getFollowerUsers("target-1", false) }
        job.cancel()
    }

    @Test
    fun `actionToResult maps navigation, tab, search, and remove-dialog actions`() = runTest {
        val interactor = createInteractor(targetUid = "target-1")
        val follower = UserProfile(uid = "u2", username = "jordan")
        assertEquals(
            listOf(FollowListScreenResult.NavigateBack),
            interactor.actionToResult(FollowListScreenAction.BackClick).toList()
        )
        assertEquals(
            listOf(FollowListScreenResult.TabSelected(ParameterizedDestination.FollowList.TAB_FOLLOWERS)),
            interactor.actionToResult(
                FollowListScreenAction.TabSelected(ParameterizedDestination.FollowList.TAB_FOLLOWERS)
            ).toList()
        )
        // Clamps out-of-bounds tab indices (TAB_FOLLOWERS = 0, TAB_FOLLOWING = 1)
        assertEquals(
            listOf(FollowListScreenResult.TabSelected(ParameterizedDestination.FollowList.TAB_FOLLOWERS)),
            interactor.actionToResult(FollowListScreenAction.TabSelected(-5)).toList()
        )
        assertEquals(
            listOf(FollowListScreenResult.TabSelected(ParameterizedDestination.FollowList.TAB_FOLLOWING)),
            interactor.actionToResult(FollowListScreenAction.TabSelected(99)).toList()
        )
        assertEquals(
            listOf(FollowListScreenResult.SearchQueryUpdated("alex")),
            interactor.actionToResult(FollowListScreenAction.SearchQueryChanged("alex")).toList()
        )
        assertEquals(
            listOf(
                FollowListScreenResult.NavigateToUser(
                    targetUid = "viewer-1",
                    isCurrentUser = true
                )
            ),
            interactor.actionToResult(FollowListScreenAction.UserClick("viewer-1")).toList()
        )
        assertEquals(
            listOf(
                FollowListScreenResult.NavigateToUser(
                    targetUid = "u2",
                    isCurrentUser = false
                )
            ),
            interactor.actionToResult(FollowListScreenAction.UserClick("u2")).toList()
        )
        assertEquals(
            listOf(FollowListScreenResult.RemoveFollowerPromptOpened(follower)),
            interactor.actionToResult(
                FollowListScreenAction.RequestRemoveFollowerClick(follower)
            ).toList()
        )
        assertEquals(
            listOf(FollowListScreenResult.RemoveFollowerPromptDismissed),
            interactor.actionToResult(FollowListScreenAction.DismissRemoveFollowerDialog).toList()
        )
    }

    @Test
    fun `initResults loads target username from observeUserProfile when cache misses and handles list errors`() =
        runTest {
            every { userRepository.getCachedUserProfile("target-1") } returns null
            every { userRepository.observeUserProfile("target-1") } returns flowOf(
                UserProfileState.Loading,
                UserProfileState.Success(UserProfile(uid = "target-1", username = "observed_alex"))
            )
            coEvery { userRepository.getFollowingUsers("target-1", false) } throws
                    RuntimeException("Following failed")
            coEvery { userRepository.getFollowerUsers("target-1", false) } throws
                    RuntimeException()
            // Also cover logged-out viewer branch (blank currentUid)
            every { authRepository.currentUser } returns null
            every { authRepository.observeCurrentUserId() } returns flowOf("")
            val interactor = createInteractor(targetUid = "target-1")
            val results = mutableListOf<FollowListScreenResult>()
            val job = backgroundScope.launch {
                interactor.initResults().collect { results.add(it) }
            }
            testScheduler.runCurrent()
            assertTrue(results.contains(FollowListScreenResult.TargetUserLoaded("observed_alex")))
            assertTrue(results.contains(FollowListScreenResult.FollowingError("Following failed")))
            assertTrue(results.contains(FollowListScreenResult.FollowersError("Unable to load users.")))
            assertTrue(results.contains(FollowListScreenResult.FollowingSetSynced(emptySet())))
            assertTrue(results.contains(FollowListScreenResult.FollowerSetSynced(emptySet())))
            job.cancel()
        }

    @Test
    fun `toggleFollow and removeFollower ignore invalid or unauthorized targets and use default error message`() =
        runTest {
            val otherListInteractor = createInteractor(targetUid = "target-1")
            // Self-follow and blank UID emit nothing
            assertTrue(
                otherListInteractor.actionToResult(
                    FollowListScreenAction.ToggleFollowClick("viewer-1", currentlyFollowing = false)
                ).toList().isEmpty()
            )
            assertTrue(
                otherListInteractor.actionToResult(
                    FollowListScreenAction.ToggleFollowClick("", currentlyFollowing = false)
                ).toList().isEmpty()
            )
            // Cannot remove follower when viewing someone else's list
            val follower = UserProfile(uid = "u2", username = "jordan")
            assertTrue(
                otherListInteractor.actionToResult(
                    FollowListScreenAction.ConfirmRemoveFollowerClick(follower)
                ).toList().isEmpty()
            )
            // Default fallback message when removeFollower throws exception with null message
            val ownInteractor = createInteractor(targetUid = "viewer-1")
            coEvery { userRepository.removeFollower("viewer-1", "u2") } throws RuntimeException()
            val failedResults = ownInteractor.actionToResult(
                FollowListScreenAction.ConfirmRemoveFollowerClick(follower)
            ).toList()
            assertEquals(
                listOf(
                    FollowListScreenResult.FollowerRemoved("u2"),
                    FollowListScreenResult.FollowerRemoveFailed(
                        user = follower,
                        message = "Unable to remove follower."
                    )
                ),
                failedResults
            )
        }
}