package com.sapphyx.logeon.test.viewModelImpl.followList

import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenInteractor
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenResult
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenState
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FollowListScreenViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var interactor: FollowListScreenInteractor
    private lateinit var navigationManager: NavigationManager
    private lateinit var viewModel: FollowListScreenViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        interactor = mockk(relaxed = true)
        navigationManager = mockk(relaxed = true)
        every { interactor.initResults() } returns emptyFlow()

        viewModel = FollowListScreenViewModel(
            interactor = interactor,
            navigationManager = navigationManager
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `handleResult initializes context, username, and tab selection`() = runTest {
        val initialized = viewModel.handleResult(
            FollowListScreenState(),
            FollowListScreenResult.ContextInitialized(
                currentUid = "viewer-1",
                targetUid = "target-1",
                initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
            )
        )
        assertEquals("viewer-1", initialized.currentUid)
        assertEquals("target-1", initialized.targetUid)
        assertEquals(ParameterizedDestination.FollowList.TAB_FOLLOWERS, initialized.selectedTab)

        val withUsername = viewModel.handleResult(
            initialized,
            FollowListScreenResult.TargetUserLoaded("alex")
        )
        assertEquals("alex", withUsername.targetUsername)

        val switchedTab = viewModel.handleResult(
            withUsername,
            FollowListScreenResult.TabSelected(ParameterizedDestination.FollowList.TAB_FOLLOWING)
        )
        assertEquals(ParameterizedDestination.FollowList.TAB_FOLLOWING, switchedTab.selectedTab)
    }

    @Test
    fun `handleResult manages following and followers loading, loaded, and error states independently`() =
        runTest {
            val u1 = UserProfile(uid = "u1", username = "sam")
            val u2 = UserProfile(uid = "u2", username = "jordan")

            val followingError = viewModel.handleResult(
                FollowListScreenState(),
                FollowListScreenResult.FollowingError("Following error")
            )
            assertFalse(followingError.isFollowingLoading)
            assertEquals("Following error", followingError.followingError)

            val followingLoading = viewModel.handleResult(
                followingError,
                FollowListScreenResult.FollowingLoading
            )
            assertTrue(followingLoading.isFollowingLoading)
            assertNull(followingLoading.followingError)

            val followingLoaded = viewModel.handleResult(
                followingLoading,
                FollowListScreenResult.FollowingLoaded(listOf(u1))
            )
            assertFalse(followingLoaded.isFollowingLoading)
            assertEquals(listOf(u1), followingLoaded.followingUsers)

            val followersError = viewModel.handleResult(
                followingLoaded,
                FollowListScreenResult.FollowersError("Followers error")
            )
            assertFalse(followersError.isFollowersLoading)
            assertEquals("Followers error", followersError.followersError)

            val followersLoading = viewModel.handleResult(
                followersError,
                FollowListScreenResult.FollowersLoading
            )
            assertTrue(followersLoading.isFollowersLoading)
            assertNull(followersLoading.followersError)

            val followersLoaded = viewModel.handleResult(
                followersLoading,
                FollowListScreenResult.FollowersLoaded(listOf(u2))
            )
            assertFalse(followersLoaded.isFollowersLoading)
            assertEquals(listOf(u2), followersLoaded.followerUsers)
        }

    @Test
    fun `handleResult syncs following and follower sets and applies optimistic FollowUpdated`() =
        runTest {
            val syncedFollowing = viewModel.handleResult(
                FollowListScreenState(),
                FollowListScreenResult.FollowingSetSynced(setOf("u1", "u2"))
            )
            assertEquals(setOf("u1", "u2"), syncedFollowing.followingUserIds)

            val syncedFollowers = viewModel.handleResult(
                syncedFollowing,
                FollowListScreenResult.FollowerSetSynced(setOf("u2", "u3"))
            )
            assertEquals(setOf("u2", "u3"), syncedFollowers.followerUserIds)

            val followedU3 = viewModel.handleResult(
                syncedFollowers,
                FollowListScreenResult.FollowUpdated(targetUid = "u3", isFollowing = true)
            )
            assertEquals(setOf("u1", "u2", "u3"), followedU3.followingUserIds)

            val unfollowedU1 = viewModel.handleResult(
                followedU3,
                FollowListScreenResult.FollowUpdated(targetUid = "u1", isFollowing = false)
            )
            assertEquals(setOf("u2", "u3"), unfollowedU1.followingUserIds)
        }

    @Test
    fun `handleResult navigates back, to own Profile tab, or to UserProfile`() = runTest {
        val initial = FollowListScreenState()

        val afterBack = viewModel.handleResult(initial, FollowListScreenResult.NavigateBack)
        assertEquals(initial, afterBack)
        verify(exactly = 1) { navigationManager.navigateBack() }

        val afterSelf = viewModel.handleResult(
            initial,
            FollowListScreenResult.NavigateToUser(targetUid = "viewer-1", isCurrentUser = true)
        )
        assertEquals(initial, afterSelf)
        verify(exactly = 1) { navigationManager.navigateTab(LogeOnDestinations.Profile) }

        val afterOther = viewModel.handleResult(
            initial,
            FollowListScreenResult.NavigateToUser(targetUid = "other-2", isCurrentUser = false)
        )
        assertEquals(initial, afterOther)
        verify(exactly = 1) {
            navigationManager.navigate(ParameterizedDestination.UserProfile("other-2"))
        }
    }
}