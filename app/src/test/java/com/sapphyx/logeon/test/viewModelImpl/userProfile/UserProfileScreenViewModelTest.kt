package com.sapphyx.logeon.test.viewModelImpl.userProfile

import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenEffect
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenInteractor
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenResult
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenState
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenViewModel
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class UserProfileScreenViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var interactor: UserProfileScreenInteractor
    private lateinit var navigationManager: NavigationManager
    private lateinit var viewModel: UserProfileScreenViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        interactor = mockk(relaxed = true)
        navigationManager = mockk(relaxed = true)
        every { interactor.initResults() } returns emptyFlow()

        viewModel = UserProfileScreenViewModel(
            interactor = interactor,
            navigationManager = navigationManager
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `handleResult updates cache factory, profile loading, loaded with age, and error states`() =
        runTest {
            val factory: CacheDataSource.Factory = mockk()
            val dobMillis = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(2000, Calendar.JANUARY, 1)
            }.timeInMillis
            val profile = UserProfile(
                uid = "uid-2",
                username = "alex",
                dateOfBirthMillis = dobMillis
            )

            val withFactory = viewModel.handleResult(
                UserProfileScreenState(),
                UserProfileScreenResult.CacheFactoryReady(factory)
            )
            assertSame(factory, withFactory.cacheDataSourceFactory)

            val profileLoading = viewModel.handleResult(
                withFactory.copy(loadError = "old"),
                UserProfileScreenResult.ProfileLoading
            )
            assertTrue(profileLoading.isLoading)
            assertNull(profileLoading.loadError)

            val profileLoaded = viewModel.handleResult(
                profileLoading,
                UserProfileScreenResult.ProfileLoaded(profile)
            )
            assertFalse(profileLoaded.isLoading)
            assertNull(profileLoaded.loadError)
            assertEquals(profile, profileLoaded.profile)
            assertEquals(profile.calculateAge(), profileLoaded.age)

            val profileError = viewModel.handleResult(
                profileLoaded,
                UserProfileScreenResult.ProfileError("Not found")
            )
            assertFalse(profileError.isLoading)
            assertEquals("Not found", profileError.loadError)
        }

    @Test
    fun `handleResult updates shorts states, short player dialog, and back navigation`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2", likeCount = 1L)
            val updatedShort1 = short1.copy(likeCount = 5L)
            val item = ProfileShortItem(shortVideo = short1, formattedDuration = "0:15")
            val updatedItem =
                ProfileShortItem(shortVideo = updatedShort1, formattedDuration = "0:15")

            val shortsLoading = viewModel.handleResult(
                UserProfileScreenState(isLoading = false, shortsLoadError = "old"),
                UserProfileScreenResult.ShortsLoading
            )
            assertTrue(shortsLoading.isShortsLoading)
            assertNull(shortsLoading.shortsLoadError)

            val shortsLoaded = viewModel.handleResult(
                shortsLoading,
                UserProfileScreenResult.ShortsLoaded(
                    items = listOf(item),
                    likedShortIds = setOf("s1")
                )
            )
            assertFalse(shortsLoaded.isShortsLoading)
            assertNull(shortsLoaded.shortsLoadError)
            assertEquals(listOf(item), shortsLoaded.userShorts)
            assertEquals(setOf("s1"), shortsLoaded.likedShortIds)

            val shortsError = viewModel.handleResult(
                shortsLoaded,
                UserProfileScreenResult.ShortsError("Failed to load shorts")
            )
            assertFalse(shortsError.isShortsLoading)
            assertEquals("Failed to load shorts", shortsError.shortsLoadError)

            val playerOpened = viewModel.handleResult(
                shortsError,
                UserProfileScreenResult.ShortPlayerOpened(short1)
            )
            assertEquals(short1, playerOpened.activeShort)

            // Subsequent ShortsLoaded syncs activeShort when matching shortId is present
            val syncedLoaded = viewModel.handleResult(
                playerOpened,
                UserProfileScreenResult.ShortsLoaded(
                    items = listOf(updatedItem),
                    likedShortIds = emptySet()
                )
            )
            assertEquals(updatedShort1, syncedLoaded.activeShort)

            val playerClosed = viewModel.handleResult(
                syncedLoaded,
                UserProfileScreenResult.ShortPlayerClosed
            )
            assertNull(playerClosed.activeShort)

            val afterBack = viewModel.handleResult(
                playerClosed,
                UserProfileScreenResult.NavigateBack
            )
            assertEquals(playerClosed, afterBack)
            verify(exactly = 1) { navigationManager.navigateBack() }
        }

    @Test
    fun `handleResult updates likes and comments state transitions and emits snackbar on comment error`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", likeCount = 0L, commentCount = 2L)
            val short2 = ShortVideo(shortId = "s2", likeCount = 4L, commentCount = 1L)
            val initialState = UserProfileScreenState(
                userShorts = listOf(
                    ProfileShortItem(short1, "0:10"),
                    ProfileShortItem(short2, "0:20")
                ),
                activeShort = short1
            )

            // Like short1 -> increments count & adds to likedShortIds
            val likedState = viewModel.handleResult(
                initialState,
                UserProfileScreenResult.LikeUpdated(shortId = "s1", isLiked = true, deltaCount = 1L)
            )
            assertEquals(setOf("s1"), likedState.likedShortIds)
            assertEquals(1L, likedState.userShorts[0].shortVideo.likeCount)
            assertEquals(4L, likedState.userShorts[1].shortVideo.likeCount)
            assertEquals(1L, likedState.activeShort?.likeCount)

            // Unlike short1 twice -> removes from likedShortIds and clamps count at 0L
            val unlikedState = viewModel.handleResult(
                likedState,
                UserProfileScreenResult.LikeUpdated(
                    shortId = "s1",
                    isLiked = false,
                    deltaCount = -5L
                )
            )
            assertEquals(emptySet<String>(), unlikedState.likedShortIds)
            assertEquals(0L, unlikedState.userShorts[0].shortVideo.likeCount)
            assertEquals(0L, unlikedState.activeShort?.likeCount)

            // Open comments sheet
            val sheetOpened = viewModel.handleResult(
                unlikedState.copy(commentInput = "stale"),
                UserProfileScreenResult.CommentsSheetOpened(short1)
            )
            assertTrue(sheetOpened.isCommentsSheetOpen)
            assertTrue(sheetOpened.isCommentsLoading)
            assertEquals(emptyList<ShortComment>(), sheetOpened.comments)
            assertEquals("", sheetOpened.commentInput)

            // Receive comments
            val comment = ShortComment(commentId = "c1", shortId = "s1", text = "Hello")
            val commentsLoaded = viewModel.handleResult(
                sheetOpened,
                UserProfileScreenResult.CommentsUpdated(listOf(comment))
            )
            assertFalse(commentsLoaded.isCommentsLoading)
            assertEquals(listOf(comment), commentsLoaded.comments)

            // Type input & submit
            val inputUpdated = viewModel.handleResult(
                commentsLoaded,
                UserProfileScreenResult.CommentInputUpdated("Nice video!")
            )
            assertEquals("Nice video!", inputUpdated.commentInput)

            val submitting = viewModel.handleResult(
                inputUpdated,
                UserProfileScreenResult.CommentSubmitting
            )
            assertTrue(submitting.isSubmittingComment)

            val submitted = viewModel.handleResult(
                submitting,
                UserProfileScreenResult.CommentSubmitted("s1")
            )
            assertFalse(submitted.isSubmittingComment)
            assertEquals("", submitted.commentInput)
            // CommentSubmitted does not double-increment; live ShortsLoaded snapshot delivers 3L
            assertEquals(2L, submitted.userShorts[0].shortVideo.commentCount)
            assertEquals(1L, submitted.userShorts[1].shortVideo.commentCount)
            assertEquals(2L, submitted.activeShort?.commentCount)

            val syncedFromSnapshot = viewModel.handleResult(
                submitted,
                UserProfileScreenResult.ShortsLoaded(
                    items = listOf(
                        ProfileShortItem(short1.copy(commentCount = 3L), "0:10"),
                        ProfileShortItem(short2, "0:20")
                    ),
                    likedShortIds = emptySet()
                )
            )
            assertEquals(3L, syncedFromSnapshot.userShorts[0].shortVideo.commentCount)
            assertEquals(3L, syncedFromSnapshot.activeShort?.commentCount)

            // Submit error emits ShowSnackbar effect
            viewModel.uiEffect.test {
                val errored = viewModel.handleResult(
                    submitted.copy(isSubmittingComment = true),
                    UserProfileScreenResult.CommentSubmitError("Failed to post")
                )
                assertFalse(errored.isSubmittingComment)
                assertEquals(
                    UserProfileScreenEffect.ShowSnackbar("Failed to post"),
                    awaitItem()
                )
            }

            // Dismiss comments sheet
            val dismissed = viewModel.handleResult(
                submitted,
                UserProfileScreenResult.CommentsSheetDismissed
            )
            assertFalse(dismissed.isCommentsSheetOpen)
            assertFalse(dismissed.isCommentsLoading)
            assertEquals(emptyList<ShortComment>(), dismissed.comments)
            assertEquals("", dismissed.commentInput)
        }

    @Test
    fun `handleResult manages paginated comments loading, deduplication, and preserves pages on live updates`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2", commentCount = 25L)
            val page1 = List(VideoRepository.COMMENTS_PAGE_SIZE.toInt()) { index ->
                ShortComment(
                    commentId = "c$index",
                    text = "Comment $index",
                    createdAt = 1_000L + index
                )
            }
            val page2 = listOf(
                ShortComment(commentId = "c19", text = "Duplicate overlap", createdAt = 1_019L),
                ShortComment(commentId = "c20", text = "Page 2 comment", createdAt = 2_000L)
            )

            // 1. Open sheet -> resets pagination flags
            val opened = viewModel.handleResult(
                UserProfileScreenState(hasMoreComments = true, isLoadingMoreComments = true),
                UserProfileScreenResult.CommentsSheetOpened(short1)
            )
            assertFalse(opened.hasMoreComments)
            assertFalse(opened.isLoadingMoreComments)

            // 2. Initial full page -> sets hasMoreComments = true
            val afterPage1 =
                viewModel.handleResult(opened, UserProfileScreenResult.CommentsUpdated(page1))
            assertEquals(page1.size, afterPage1.comments.size)
            assertTrue(afterPage1.hasMoreComments)

            // 3. Loading more -> sets isLoadingMoreComments = true
            val loadingMore =
                viewModel.handleResult(afterPage1, UserProfileScreenResult.CommentsLoadingMore)
            assertTrue(loadingMore.isLoadingMoreComments)

            // 4. Page 2 loaded -> deduplicates overlapping commentId and updates hasMoreComments = false
            val afterPage2 = viewModel.handleResult(
                loadingMore,
                UserProfileScreenResult.CommentsPageLoaded(newComments = page2, hasMore = false)
            )
            assertFalse(afterPage2.isLoadingMoreComments)
            assertFalse(afterPage2.hasMoreComments)
            assertEquals(page1.size + 1, afterPage2.comments.size)
            assertEquals("c20", afterPage2.comments.last().commentId)

            // 5. Subsequent live CommentsUpdated preserves already-paginated items
            val afterLiveUpdate =
                viewModel.handleResult(afterPage2, UserProfileScreenResult.CommentsUpdated(page1))
            assertEquals(page1.size + 1, afterLiveUpdate.comments.size)

            // 6. Dismiss resets pagination state
            val dismissed =
                viewModel.handleResult(
                    afterLiveUpdate,
                    UserProfileScreenResult.CommentsSheetDismissed
                )
            assertFalse(dismissed.hasMoreComments)
            assertFalse(dismissed.isLoadingMoreComments)
            assertTrue(dismissed.comments.isEmpty())
        }

    @Test
    fun `handleResult updates follow state, adjusts followerCount, and emits snackbar on follow error`() =
        runTest {
            val profile = UserProfile(
                uid = "uid-2",
                username = "alex",
                followerCount = 5L
            )
            val initialState = UserProfileScreenState(profile = profile)

            val statusLoaded = viewModel.handleResult(
                initialState,
                UserProfileScreenResult.FollowStatusUpdated(isFollowing = false)
            )
            assertFalse(statusLoaded.isFollowing)

            val updating = viewModel.handleResult(
                statusLoaded,
                UserProfileScreenResult.FollowUpdating
            )
            assertTrue(updating.isFollowUpdating)

            val followed = viewModel.handleResult(
                updating,
                UserProfileScreenResult.FollowToggleCompleted(
                    isFollowing = true,
                    deltaFollowers = 1L
                )
            )
            assertFalse(followed.isFollowUpdating)
            assertTrue(followed.isFollowing)
            assertEquals(6L, followed.profile?.followerCount)

            // Unfollowing clamps followerCount at 0L if delta exceeds count
            val unfollowed = viewModel.handleResult(
                followed,
                UserProfileScreenResult.FollowToggleCompleted(
                    isFollowing = false,
                    deltaFollowers = -10L
                )
            )
            assertFalse(unfollowed.isFollowing)
            assertEquals(0L, unfollowed.profile?.followerCount)

            // FollowToggleError resets isFollowLoading and emits ShowSnackbar
            viewModel.uiEffect.test {
                val errored = viewModel.handleResult(
                    unfollowed.copy(isFollowUpdating = true),
                    UserProfileScreenResult.FollowToggleError("Unable to update follow")
                )
                assertFalse(errored.isFollowUpdating)
                assertEquals(
                    UserProfileScreenEffect.ShowSnackbar("Unable to update follow"),
                    awaitItem()
                )
            }
        }


    @Test
    fun `handleResult ShortViewRecorded increments viewCount on matching short and activeShort`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", authorUid = "uid-2", viewCount = 12L)
            val short2 = ShortVideo(shortId = "s2", authorUid = "uid-2", viewCount = 3L)
            val initialState = UserProfileScreenState(
                userShorts = listOf(
                    ProfileShortItem(short1, "0:10"),
                    ProfileShortItem(short2, "0:15")
                ),
                activeShort = short1
            )

            val updated = viewModel.handleResult(
                initialState,
                UserProfileScreenResult.ShortViewRecorded("s1")
            )

            assertEquals(13L, updated.userShorts[0].shortVideo.viewCount)
            assertEquals(3L, updated.userShorts[1].shortVideo.viewCount)
            assertEquals(13L, updated.activeShort?.viewCount)
        }

    @Test
    fun `handleResult updates isFollower and navigates to Following and Followers tabs`() =
        runTest {
            val followerUpdated = viewModel.handleResult(
                UserProfileScreenState(),
                UserProfileScreenResult.FollowerStatusUpdated(isFollower = true)
            )
            assertTrue(followerUpdated.isFollower)

            val afterFollowingNav = viewModel.handleResult(
                followerUpdated,
                UserProfileScreenResult.NavigateToFollowingList(uid = "uid-2")
            )
            assertEquals(followerUpdated, afterFollowingNav)
            verify(exactly = 1) {
                navigationManager.navigate(
                    com.sapphyx.logeon.navigation.ParameterizedDestination.FollowList(
                        uid = "uid-2",
                        initialTab = com.sapphyx.logeon.navigation.ParameterizedDestination.FollowList.TAB_FOLLOWING
                    )
                )
            }

            val afterFollowersNav = viewModel.handleResult(
                followerUpdated,
                UserProfileScreenResult.NavigateToFollowerList(uid = "uid-2")
            )
            assertEquals(followerUpdated, afterFollowersNav)
            verify(exactly = 1) {
                navigationManager.navigate(
                    com.sapphyx.logeon.navigation.ParameterizedDestination.FollowList(
                        uid = "uid-2",
                        initialTab = com.sapphyx.logeon.navigation.ParameterizedDestination.FollowList.TAB_FOLLOWERS
                    )
                )
            }
        }
}