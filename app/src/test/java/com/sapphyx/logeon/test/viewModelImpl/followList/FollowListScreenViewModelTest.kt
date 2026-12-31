package com.sapphyx.logeon.test.viewModelImpl.followList

import app.cash.turbine.test
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenEffect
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
        assertFalse(initialized.isOwnList)
        assertEquals(ParameterizedDestination.FollowList.TAB_FOLLOWERS, initialized.selectedTab)

        val ownInitialized = viewModel.handleResult(
            FollowListScreenState(),
            FollowListScreenResult.ContextInitialized(
                currentUid = "viewer-1",
                targetUid = "viewer-1",
                initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWING
            )
        )
        assertTrue(ownInitialized.isOwnList)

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
            assertEquals(listOf(u1), followingLoaded.filteredFollowingUsers)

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
            assertEquals(listOf(u2), followersLoaded.filteredFollowerUsers)
        }

    @Test
    fun `handleResult syncs following and follower sets and updates own followingUsers on FollowUpdating, FollowCompleted, and FollowFailed`() =
        runTest {
            val u1 = UserProfile(uid = "u1", username = "sam")
            val u2 = UserProfile(uid = "u2", username = "jordan")
            val u3 = UserProfile(uid = "u3", username = "taylor")

            val baseOwnState = FollowListScreenState(
                currentUid = "viewer-1",
                targetUid = "viewer-1",
                followingUsers = listOf(u1, u2),
                filteredFollowingUsers = listOf(u1, u2),
                followerUsers = listOf(u2, u3),
                filteredFollowerUsers = listOf(u2, u3)
            )

            val syncedFollowing = viewModel.handleResult(
                baseOwnState,
                FollowListScreenResult.FollowingSetSynced(setOf("u1", "u2"))
            )
            assertEquals(setOf("u1", "u2"), syncedFollowing.followingUserIds)

            val syncedFollowers = viewModel.handleResult(
                syncedFollowing,
                FollowListScreenResult.FollowerSetSynced(setOf("u2", "u3"))
            )
            assertEquals(setOf("u2", "u3"), syncedFollowers.followerUserIds)

            // Optimistic FollowUpdating marks u3 in updatingFollowUserIds and appends u3 to own followingUsers
            val updatingU3 = viewModel.handleResult(
                syncedFollowers,
                FollowListScreenResult.FollowUpdating(targetUid = "u3", isFollowing = true)
            )
            assertEquals(setOf("u3"), updatingU3.updatingFollowUserIds)
            assertEquals(setOf("u1", "u2", "u3"), updatingU3.followingUserIds)
            assertEquals(listOf(u1, u2, u3), updatingU3.followingUsers)

            // FollowCompleted clears u3 from updatingFollowUserIds
            val followedU3 = viewModel.handleResult(
                updatingU3,
                FollowListScreenResult.FollowCompleted(targetUid = "u3", isFollowing = true)
            )
            assertTrue(followedU3.updatingFollowUserIds.isEmpty())
            assertEquals(setOf("u1", "u2", "u3"), followedU3.followingUserIds)
            assertEquals(listOf(u1, u2, u3), followedU3.followingUsers)
            assertEquals(listOf(u1, u2, u3), followedU3.filteredFollowingUsers)

            // Unfollowing u1 immediately removes u1 from own followingUsers
            val unfollowedU1 = viewModel.handleResult(
                followedU3,
                FollowListScreenResult.FollowCompleted(targetUid = "u1", isFollowing = false)
            )
            assertEquals(setOf("u2", "u3"), unfollowedU1.followingUserIds)
            assertEquals(listOf(u2, u3), unfollowedU1.followingUsers)
            assertEquals(listOf(u2, u3), unfollowedU1.filteredFollowingUsers)

            // Viewing another user's list does NOT alter target's followingUsers
            val otherListState = FollowListScreenState(
                currentUid = "viewer-1",
                targetUid = "target-9",
                followingUsers = listOf(u1),
                filteredFollowingUsers = listOf(u1),
                followerUsers = listOf(u3),
                filteredFollowerUsers = listOf(u3),
                updatingFollowUserIds = setOf("u3")
            )
            viewModel.uiEffect.test {
                val otherFailed = viewModel.handleResult(
                    otherListState,
                    FollowListScreenResult.FollowFailed(
                        targetUid = "u3",
                        isFollowing = false,
                        message = "Unable to update follow status."
                    )
                )
                assertEquals(
                    FollowListScreenEffect.ShowSnackbar("Unable to update follow status."),
                    awaitItem()
                )
                assertTrue(otherFailed.updatingFollowUserIds.isEmpty())
                assertTrue(otherFailed.followingUserIds.isEmpty())
                assertEquals(listOf(u1), otherFailed.followingUsers)
            }
        }

    @Test
    fun `handleResult filters followingUsers and followerUsers by searchQuery`() = runTest {
        val u1 = UserProfile(uid = "u1", username = "sam_dev", displayName = "Samuel Lee")
        val u2 = UserProfile(uid = "u2", username = "jordan", displayName = "Jordan Taylor")
        val initial = FollowListScreenState(
            followingUsers = listOf(u1, u2),
            filteredFollowingUsers = listOf(u1, u2),
            followerUsers = listOf(u2),
            filteredFollowerUsers = listOf(u2)
        )
        val byDisplayName = viewModel.handleResult(
            initial,
            FollowListScreenResult.SearchQueryUpdated("SAMUEL")
        )
        assertEquals("SAMUEL", byDisplayName.searchQuery)
        assertEquals(listOf(u1), byDisplayName.filteredFollowingUsers)
        assertTrue(byDisplayName.filteredFollowerUsers.isEmpty())
        val cleared = viewModel.handleResult(
            byDisplayName,
            FollowListScreenResult.SearchQueryUpdated("   ")
        )
        assertEquals(listOf(u1, u2), cleared.filteredFollowingUsers)
        assertEquals(listOf(u2), cleared.filteredFollowerUsers)
    }

    @Test
    fun `handleResult handles remove follower prompt, optimistic removal, and rollback on failure`() =
        runTest {
            val u1 = UserProfile(uid = "u1", username = "sam")
            val u2 = UserProfile(uid = "u2", username = "jordan")
            val initial = FollowListScreenState(
                currentUid = "viewer-1",
                targetUid = "viewer-1",
                followerUsers = listOf(u1, u2),
                filteredFollowerUsers = listOf(u1, u2),
                followerUserIds = setOf("u1", "u2")
            )
            val prompted = viewModel.handleResult(
                initial,
                FollowListScreenResult.RemoveFollowerPromptOpened(u1)
            )
            assertEquals(u1, prompted.followerPendingRemoval)
            val dismissed = viewModel.handleResult(
                prompted,
                FollowListScreenResult.RemoveFollowerPromptDismissed
            )
            assertNull(dismissed.followerPendingRemoval)
            val removed = viewModel.handleResult(
                prompted,
                FollowListScreenResult.FollowerRemoved("u1")
            )
            assertNull(removed.followerPendingRemoval)
            assertEquals(listOf(u2), removed.followerUsers)
            assertEquals(listOf(u2), removed.filteredFollowerUsers)
            assertEquals(setOf("u2"), removed.followerUserIds)
            viewModel.uiEffect.test {
                val rolledBack = viewModel.handleResult(
                    removed,
                    FollowListScreenResult.FollowerRemoveFailed(u1, "Network error")
                )
                assertEquals(
                    FollowListScreenEffect.ShowSnackbar("Network error"),
                    awaitItem()
                )
                assertEquals(listOf(u2, u1), rolledBack.followerUsers)
                assertEquals(listOf(u2, u1), rolledBack.filteredFollowerUsers)
                assertEquals(setOf("u2", "u1"), rolledBack.followerUserIds)
            }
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

    @Test
    fun `handleResult covers edge branches in FollowCompleted, FollowerRemoveFailed, filterUsers, and isOwnList`() =
        runTest {
            // Blank currentUid == blank targetUid -> isOwnList must be false
            assertFalse(FollowListScreenState(currentUid = "", targetUid = "").isOwnList)
            val u1 = UserProfile(uid = "u1", username = "sam_dev", displayName = null)
            val u2 = UserProfile(uid = "u2", username = "jordan", displayName = "Jordan")
            val ownState = FollowListScreenState(
                currentUid = "viewer-1",
                targetUid = "viewer-1",
                followingUsers = listOf(u1),
                filteredFollowingUsers = listOf(u1),
                followerUsers = listOf(u1),
                filteredFollowerUsers = listOf(u1)
            )
            // FollowCompleted(isFollowing = true) when u1 is ALREADY in followingUsers -> no duplicate added
            val alreadyFollowing = viewModel.handleResult(
                ownState,
                FollowListScreenResult.FollowCompleted(targetUid = "u1", isFollowing = true)
            )
            assertEquals(listOf(u1), alreadyFollowing.followingUsers)
            // FollowCompleted(isFollowing = true) when targetUid is NOT in followerUsers -> list unchanged
            val unknownProfile = viewModel.handleResult(
                ownState,
                FollowListScreenResult.FollowCompleted(
                    targetUid = "unknown-uid",
                    isFollowing = true
                )
            )
            assertEquals(listOf(u1), unknownProfile.followingUsers)
            assertEquals(setOf("unknown-uid"), unknownProfile.followingUserIds)
            // FollowerRemoveFailed when user is ALREADY in followerUsers -> no duplicate added
            val failedWhilePresent = viewModel.handleResult(
                ownState,
                FollowListScreenResult.FollowerRemoveFailed(u1, "Already present error")
            )
            assertEquals(listOf(u1), failedWhilePresent.followerUsers)
            // filterUsers matching by username when displayName is null
            val filteredByUsername = viewModel.handleResult(
                FollowListScreenState(
                    followingUsers = listOf(u1, u2),
                    followerUsers = listOf(u1, u2)
                ),
                FollowListScreenResult.SearchQueryUpdated("SAM_DEV")
            )
            assertEquals(listOf(u1), filteredByUsername.filteredFollowingUsers)
            assertEquals(listOf(u1), filteredByUsername.filteredFollowerUsers)
        }
}