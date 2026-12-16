package com.sapphyx.logeon.test.viewModelImpl.followList

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FollowListScreenInteractorTest {

    private lateinit var authRepository: AuthenticationRepository
    private lateinit var userRepository: UserRepository
    private lateinit var firebaseUser: FirebaseUser

    @Before
    fun setUp() {
        authRepository = mockk(relaxed = true)
        userRepository = mockk(relaxed = true)
        firebaseUser = mockk(relaxed = true)

        every { authRepository.currentUser } returns firebaseUser
        every { firebaseUser.uid } returns "viewer-1"
        every { userRepository.getCachedUserProfile(any()) } returns null
        every { userRepository.observeUserProfile(any()) } returns flowOf(UserProfileState.Loading)
        every { userRepository.followingUidsFlow } returns MutableStateFlow(emptySet())
        every { userRepository.followerUidsFlow } returns MutableStateFlow(emptySet())
        coEvery { userRepository.ensureFollowerIdsLoaded(any()) } returns emptySet()
    }

    private fun createInteractor(
        targetUid: String = "target-1",
        initialTab: Int? = ParameterizedDestination.FollowList.TAB_FOLLOWING
    ): FollowListScreenInteractor {
        val stateMap = buildMap<String, Any?> {
            put(ParameterizedDestination.FollowList.ARG_UID, targetUid)
            if (initialTab != null) {
                put(ParameterizedDestination.FollowList.ARG_INITIAL_TAB, initialTab)
            }
        }
        return FollowListScreenInteractor(
            savedStateHandle = SavedStateHandle(stateMap),
            authRepository = authRepository,
            userRepository = userRepository
        )
    }

    @Test
    fun `initResults emits errors immediately when targetUid is blank`() = runTest {
        val results = createInteractor(targetUid = "").initResults().toList()

        assertEquals(
            listOf(
                FollowListScreenResult.ContextInitialized(
                    currentUid = "viewer-1",
                    targetUid = "",
                    initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWING
                ),
                FollowListScreenResult.FollowingError("Unable to load users."),
                FollowListScreenResult.FollowersError("Unable to load users.")
            ),
            results
        )
    }

    @Test
    fun `initResults loads context, cached username, following, followers, and viewer sets`() =
        runTest {
            val cachedTarget = UserProfile(uid = "target-1", username = "alex")
            val followingUser = UserProfile(uid = "u-following", username = "sam")
            val followerUser = UserProfile(uid = "u-follower", username = "jordan")

            every { userRepository.getCachedUserProfile("target-1") } returns cachedTarget
            coEvery { userRepository.getFollowingUsers("target-1") } returns listOf(followingUser)
            coEvery { userRepository.getFollowerUsers("target-1") } returns listOf(followerUser)
            every { userRepository.followingUidsFlow } returns MutableStateFlow(setOf("u-following"))
            every { userRepository.followerUidsFlow } returns MutableStateFlow(setOf("u-follower"))
            coEvery { userRepository.ensureFollowerIdsLoaded("viewer-1") } returns setOf("u-follower")

            val interactor = createInteractor(
                targetUid = "target-1",
                initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
            )

            // ContextInitialized + TargetUserLoaded + FollowingLoading + FollowingLoaded
            // + FollowersLoading + FollowersLoaded + FollowingSetSynced + FollowerSetSynced = 8
            val results = interactor.initResults().take(8).toList()

            assertTrue(
                results.contains(
                    FollowListScreenResult.ContextInitialized(
                        currentUid = "viewer-1",
                        targetUid = "target-1",
                        initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
                    )
                )
            )
            assertTrue(results.contains(FollowListScreenResult.TargetUserLoaded("alex")))
            assertTrue(results.contains(FollowListScreenResult.FollowingLoading))
            assertTrue(
                results.contains(FollowListScreenResult.FollowingLoaded(listOf(followingUser)))
            )
            assertTrue(results.contains(FollowListScreenResult.FollowersLoading))
            assertTrue(
                results.contains(FollowListScreenResult.FollowersLoaded(listOf(followerUser)))
            )
            assertTrue(
                results.contains(FollowListScreenResult.FollowingSetSynced(setOf("u-following")))
            )
            assertTrue(
                results.contains(FollowListScreenResult.FollowerSetSynced(setOf("u-follower")))
            )
        }

    @Test
    fun `initResults falls back to observeUserProfile when target profile is not cached`() =
        runTest {
            val profile = UserProfile(uid = "target-1", username = "taylor")
            every { userRepository.observeUserProfile("target-1") } returns flowOf(
                UserProfileState.Loading,
                UserProfileState.Success(profile)
            )
            coEvery { userRepository.getFollowingUsers("target-1") } returns emptyList()
            coEvery { userRepository.getFollowerUsers("target-1") } returns emptyList()

            val results = createInteractor("target-1").initResults().take(8).toList()

            assertTrue(results.contains(FollowListScreenResult.TargetUserLoaded("taylor")))
        }

    @Test
    fun `initResults supports retry actions and maps load errors`() = runTest {
        coEvery { userRepository.getFollowingUsers("target-1") } throws RuntimeException("Following failed")
        coEvery { userRepository.getFollowerUsers("target-1") } throws RuntimeException()

        val interactor = createInteractor("target-1")

        interactor.initResults().test {
            // Drain initial 7 emissions (TargetUserLoaded does not emit since stream stays Loading)
            val initial = List(7) { awaitItem() }
            assertTrue(initial.contains(FollowListScreenResult.FollowingError("Following failed")))
            assertTrue(
                initial.contains(FollowListScreenResult.FollowersError("Unable to load users."))
            )

            // Retry following succeeds
            val recoveredUser = UserProfile(uid = "u1", username = "recovered")
            coEvery { userRepository.getFollowingUsers("target-1") } returns listOf(recoveredUser)
            interactor.actionToResult(FollowListScreenAction.RetryFollowingClick).test {
                assertEquals(FollowListScreenResult.FollowingLoading, awaitItem())
                awaitComplete()
            }
            assertEquals(FollowListScreenResult.FollowingLoading, awaitItem())
            assertEquals(
                FollowListScreenResult.FollowingLoaded(listOf(recoveredUser)),
                awaitItem()
            )

            // Retry followers succeeds
            coEvery { userRepository.getFollowerUsers("target-1") } returns emptyList()
            interactor.actionToResult(FollowListScreenAction.RetryFollowersClick).test {
                assertEquals(FollowListScreenResult.FollowersLoading, awaitItem())
                awaitComplete()
            }
            assertEquals(FollowListScreenResult.FollowersLoading, awaitItem())
            assertEquals(FollowListScreenResult.FollowersLoaded(emptyList()), awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `actionToResult maps BackClick, TabSelected, and UserClick`() = runTest {
        val interactor = createInteractor("target-1")

        interactor.actionToResult(FollowListScreenAction.BackClick).test {
            assertEquals(FollowListScreenResult.NavigateBack, awaitItem())
            awaitComplete()
        }

        // Clamps out-of-range tab indices
        interactor.actionToResult(FollowListScreenAction.TabSelected(99)).test {
            assertEquals(
                FollowListScreenResult.TabSelected(ParameterizedDestination.FollowList.TAB_FOLLOWERS),
                awaitItem()
            )
            awaitComplete()
        }

        interactor.actionToResult(FollowListScreenAction.UserClick("viewer-1")).test {
            assertEquals(
                FollowListScreenResult.NavigateToUser(targetUid = "viewer-1", isCurrentUser = true),
                awaitItem()
            )
            awaitComplete()
        }

        interactor.actionToResult(FollowListScreenAction.UserClick("other-1")).test {
            assertEquals(
                FollowListScreenResult.NavigateToUser(targetUid = "other-1", isCurrentUser = false),
                awaitItem()
            )
            awaitComplete()
        }
    }

    @Test
    fun `ToggleFollowClick emits optimistic update, calls repository, and rolls back on failure`() =
        runTest {
            val interactor = createInteractor("target-1")
            // 1. Follow success
            coEvery { userRepository.toggleFollow("viewer-1", "u2", false) } returns true
            interactor.actionToResult(
                FollowListScreenAction.ToggleFollowClick(userUid = "u2", currentlyFollowing = false)
            ).test {
                assertEquals(
                    FollowListScreenResult.FollowUpdated(targetUid = "u2", isFollowing = true),
                    awaitItem()
                )
                awaitComplete()
            }
            coVerify(exactly = 1) { userRepository.toggleFollow("viewer-1", "u2", false) }
            // 2. Follow failure -> rolls back optimistic state
            coEvery {
                userRepository.toggleFollow(
                    "viewer-1",
                    "u2",
                    false
                )
            } throws RuntimeException("Boom")
            interactor.actionToResult(
                FollowListScreenAction.ToggleFollowClick(userUid = "u2", currentlyFollowing = false)
            ).test {
                assertEquals(
                    FollowListScreenResult.FollowUpdated(targetUid = "u2", isFollowing = true),
                    awaitItem()
                )
                assertEquals(
                    FollowListScreenResult.FollowUpdated(targetUid = "u2", isFollowing = false),
                    awaitItem()
                )
                awaitComplete()
            }
            // 3. Self-follow is ignored
            interactor.actionToResult(
                FollowListScreenAction.ToggleFollowClick(
                    userUid = "viewer-1",
                    currentlyFollowing = false
                )
            ).test {
                awaitComplete()
            }
        }
}