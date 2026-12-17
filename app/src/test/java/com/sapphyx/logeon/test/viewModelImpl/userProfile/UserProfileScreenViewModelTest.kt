package com.sapphyx.logeon.test.viewModelImpl.userProfile

import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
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
    fun `handleResult updates cache factory, currentUid, profile loading, loaded with age, and error states`() =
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

            val withUid = viewModel.handleResult(
                withFactory,
                UserProfileScreenResult.CurrentUserReady("viewer-1")
            )
            assertEquals("viewer-1", withUid.currentUid)

            val profileLoading = viewModel.handleResult(
                withUid.copy(loadError = "old"),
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
    fun `handleResult updates likes, comments sheet, sort options, and emits snackbar on comment error`() =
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

            // Unlike short1 -> removes from likedShortIds and clamps count at 0L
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
            assertEquals(2L, sheetOpened.commentsSheetBaseCount)
            assertEquals(CommentSortOption.MOST_POPULAR, sheetOpened.commentSortOption)
            assertEquals(emptyList<ShortComment>(), sheetOpened.comments)
            assertEquals("", sheetOpened.commentInput)

            // Receive comments with likedCommentIds
            val olderPopular = ShortComment(
                commentId = "c1",
                shortId = "s1",
                text = "Hello",
                likeCount = 10L,
                createdAt = 1_000L
            )
            val newerLessPopular = ShortComment(
                commentId = "c3",
                shortId = "s1",
                text = "Fresh",
                likeCount = 1L,
                createdAt = 5_000L
            )
            val commentsLoaded = viewModel.handleResult(
                sheetOpened,
                UserProfileScreenResult.CommentsUpdated(
                    comments = listOf(olderPopular, newerLessPopular),
                    likedCommentIds = setOf("c1")
                )
            )
            assertFalse(commentsLoaded.isCommentsLoading)
            assertEquals(listOf(olderPopular, newerLessPopular), commentsLoaded.comments)
            assertEquals(setOf("c1"), commentsLoaded.likedCommentIds)

            // Change sort option pre-sorts existing comments without entering loading
            val sortChanged = viewModel.handleResult(
                commentsLoaded,
                UserProfileScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST)
            )
            assertEquals(CommentSortOption.NEWEST, sortChanged.commentSortOption)
            assertFalse(sortChanged.isCommentsLoading)
            assertEquals(listOf(newerLessPopular, olderPopular), sortChanged.comments)

            // Type input & submit top-level comment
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
            val createdTop = ShortComment(
                commentId = "c2",
                shortId = "s1",
                text = "Nice video!"
            )
            val submitted = viewModel.handleResult(
                submitting,
                UserProfileScreenResult.CommentSubmitted("s1", createdTop)
            )
            assertFalse(submitted.isSubmittingComment)
            assertEquals("", submitted.commentInput)
            assertEquals(3L, submitted.commentsSheetBaseCount)
            assertEquals(3L, submitted.userShorts[0].shortVideo.commentCount)
            assertEquals(1L, submitted.userShorts[1].shortVideo.commentCount)
            assertEquals(3L, submitted.activeShort?.commentCount)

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
            assertEquals(emptySet<String>(), dismissed.likedCommentIds)
            assertEquals("", dismissed.commentInput)
        }

    @Test
    fun `handleResult manages comment likes, replies expansion, reply submission, and comment deletion`() =
        runTest {
            val short1 = ShortVideo(shortId = "s1", commentCount = 5L)
            val parentComment = ShortComment(
                commentId = "c1",
                shortId = "s1",
                likeCount = 2L,
                replyCount = 1L
            )
            val replyComment = ShortComment(
                commentId = "r1",
                shortId = "s1",
                parentCommentId = "c1",
                likeCount = 0L
            )
            val initialState = UserProfileScreenState(
                userShorts = listOf(ProfileShortItem(short1, "0:10")),
                activeShort = short1,
                commentsSheetBaseCount = 5L,
                comments = listOf(parentComment)
            )
            // 1. Like top-level comment
            val likedTop = viewModel.handleResult(
                initialState,
                UserProfileScreenResult.CommentLikeUpdated(
                    commentId = "c1",
                    parentCommentId = null,
                    isLiked = true,
                    deltaCount = 1L
                )
            )
            assertEquals(setOf("c1"), likedTop.likedCommentIds)
            assertEquals(3L, likedTop.comments.first().likeCount)
            // 2. Load replies for c1
            val loadingReplies = viewModel.handleResult(
                likedTop,
                UserProfileScreenResult.CommentRepliesLoading("c1")
            )
            assertTrue("c1" in loadingReplies.loadingRepliesParentIds)
            val loadedReplies = viewModel.handleResult(
                loadingReplies,
                UserProfileScreenResult.CommentRepliesLoaded(
                    parentCommentId = "c1",
                    replies = listOf(replyComment),
                    likedCommentIds = setOf("r1")
                )
            )
            assertFalse("c1" in loadedReplies.loadingRepliesParentIds)
            assertTrue("c1" in loadedReplies.expandedReplyParentIds)
            assertEquals(listOf(replyComment), loadedReplies.repliesByParentId["c1"])
            assertEquals(setOf("c1", "r1"), loadedReplies.likedCommentIds)
            // 3. Like reply r1
            val likedReply = viewModel.handleResult(
                loadedReplies,
                UserProfileScreenResult.CommentLikeUpdated(
                    commentId = "r1",
                    parentCommentId = "c1",
                    isLiked = true,
                    deltaCount = 1L
                )
            )
            assertEquals(1L, likedReply.repliesByParentId["c1"]?.first()?.likeCount)
            // 4. Reply to c1 and submit -> appends reply and keeps c1 expanded
            val replyingState = viewModel.handleResult(
                likedReply,
                UserProfileScreenResult.ReplyingToCommentChanged(parentComment)
            )
            assertEquals(parentComment, replyingState.replyingToComment)
            val newReply = ShortComment(
                commentId = "r2",
                shortId = "s1",
                parentCommentId = "c1",
                text = "New reply"
            )
            val afterReplySubmit = viewModel.handleResult(
                replyingState,
                UserProfileScreenResult.CommentSubmitted("s1", newReply)
            )
            assertNull(afterReplySubmit.replyingToComment)
            assertEquals(2, afterReplySubmit.repliesByParentId["c1"]?.size)
            assertTrue("c1" in afterReplySubmit.expandedReplyParentIds)
            // 5. Delete confirmation, deleting, and deleted (reply deletion decrements parent replyCount & total count)
            val confirmDialog = viewModel.handleResult(
                afterReplySubmit,
                UserProfileScreenResult.DeleteCommentConfirmationRequested(newReply)
            )
            assertEquals(newReply, confirmDialog.commentPendingDeletion)
            val deleting = viewModel.handleResult(
                confirmDialog,
                UserProfileScreenResult.CommentDeleting("r2")
            )
            assertNull(deleting.commentPendingDeletion)
            assertTrue("r2" in deleting.deletingCommentIds)
            val afterReplyDelete = viewModel.handleResult(
                deleting,
                UserProfileScreenResult.CommentDeleted(
                    shortId = "s1",
                    comment = newReply,
                    deletedCount = 1
                )
            )
            assertFalse("r2" in afterReplyDelete.deletingCommentIds)
            assertEquals(1, afterReplyDelete.repliesByParentId["c1"]?.size)
            assertEquals(0L, afterReplyDelete.comments.first().replyCount)
            assertEquals(5L, afterReplyDelete.activeShort?.commentCount)
            // 6. Delete error emits ShowSnackbar and clears deletingCommentIds
            viewModel.uiEffect.test {
                val deleteErrored = viewModel.handleResult(
                    afterReplyDelete.copy(deletingCommentIds = setOf("c1")),
                    UserProfileScreenResult.CommentDeleteError("c1", "Cannot delete")
                )
                assertFalse("c1" in deleteErrored.deletingCommentIds)
                assertEquals(
                    UserProfileScreenEffect.ShowSnackbar("Cannot delete"),
                    awaitItem()
                )
            }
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
                UserProfileScreenResult.CommentsPageLoaded(
                    newComments = page2,
                    likedCommentIds = setOf("c20"),
                    hasMore = false
                )
            )
            assertFalse(afterPage2.isLoadingMoreComments)
            assertFalse(afterPage2.hasMoreComments)
            assertEquals(page1.size + 1, afterPage2.comments.size)
            assertEquals("c20", afterPage2.comments.last().commentId)
            assertTrue("c20" in afterPage2.likedCommentIds)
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
                    ParameterizedDestination.FollowList(
                        uid = "uid-2",
                        initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWING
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
                    ParameterizedDestination.FollowList(
                        uid = "uid-2",
                        initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
                    )
                )
            }
        }

    @Test
    fun `CommentSortOptionChanged pre-sorts existing comments without triggering loading state`() =
        runTest {
            val olderPopular = ShortComment(
                commentId = "c1",
                text = "Popular",
                likeCount = 25L,
                createdAt = 1_000L
            )
            val newerLessPopular = ShortComment(
                commentId = "c2",
                text = "Newest",
                likeCount = 2L,
                createdAt = 5_000L
            )

            val opened = viewModel.handleResult(
                UserProfileScreenState(),
                UserProfileScreenResult.CommentsSheetOpened(
                    shortVideo = ShortVideo(shortId = "s1"),
                    sortOption = CommentSortOption.MOST_POPULAR
                )
            )
            val populated = viewModel.handleResult(
                opened,
                UserProfileScreenResult.CommentsUpdated(
                    comments = listOf(
                        olderPopular,
                        newerLessPopular
                    )
                )
            )

            val switchedToNewest = viewModel.handleResult(
                populated,
                UserProfileScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST)
            )

            assertEquals(CommentSortOption.NEWEST, switchedToNewest.commentSortOption)
            assertEquals(listOf("c2", "c1"), switchedToNewest.comments.map { it.commentId })
            assertFalse(switchedToNewest.isCommentsLoading)

            val switchedBackToPopular = viewModel.handleResult(
                switchedToNewest,
                UserProfileScreenResult.CommentSortOptionChanged(CommentSortOption.MOST_POPULAR)
            )

            assertEquals(CommentSortOption.MOST_POPULAR, switchedBackToPopular.commentSortOption)
            assertEquals(listOf("c1", "c2"), switchedBackToPopular.comments.map { it.commentId })
            assertFalse(switchedBackToPopular.isCommentsLoading)
        }

    @Test
    fun `CommentSortOptionChanged keeps isCommentsLoading true when comments list is empty`() =
        runTest {
            val state = UserProfileScreenState(
                comments = emptyList(),
                commentSortOption = CommentSortOption.MOST_POPULAR
            )

            val next = viewModel.handleResult(
                state,
                UserProfileScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST)
            )

            assertTrue(next.comments.isEmpty())
            assertTrue(next.isCommentsLoading)
            assertFalse(next.hasMoreComments)
        }

    @Test
    fun `handleResult pins and unpins comments, enforces single pinned comment at top across sorts, and emits snackbar on error`() =
        runTest {
            val s1 = ShortVideo(shortId = "s1", commentCount = 2L)
            val c1Popular = ShortComment(
                commentId = "c1",
                shortId = "s1",
                likeCount = 50L,
                createdAt = 1_000L,
                isPinned = true
            )
            val c2LessPopular = ShortComment(
                commentId = "c2",
                shortId = "s1",
                likeCount = 2L,
                createdAt = 2_000L,
                isPinned = false
            )
            val initial = UserProfileScreenState(
                activeShort = s1,
                isCommentsSheetOpen = true,
                commentSortOption = CommentSortOption.MOST_POPULAR,
                comments = listOf(c1Popular, c2LessPopular)
            )

            // 1. Pin c2 -> c2 moves to top and c1 is automatically unpinned
            val pinnedC2 = viewModel.handleResult(
                initial,
                UserProfileScreenResult.CommentPinUpdated(
                    commentId = "c2",
                    isPinned = true
                )
            )
            assertEquals(listOf("c2", "c1"), pinnedC2.comments.map { it.commentId })
            assertTrue(pinnedC2.comments.first { it.commentId == "c2" }.isPinned)
            assertFalse(pinnedC2.comments.first { it.commentId == "c1" }.isPinned)

            // 2. Switching sort option keeps pinned c2 at the top
            val switchedToNewest = viewModel.handleResult(
                pinnedC2,
                UserProfileScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST)
            )
            assertEquals(listOf("c2", "c1"), switchedToNewest.comments.map { it.commentId })

            // 3. Unpin c2 -> re-sorts normally under MOST_POPULAR
            val backToPopular = viewModel.handleResult(
                switchedToNewest,
                UserProfileScreenResult.CommentSortOptionChanged(CommentSortOption.MOST_POPULAR)
            )
            val unpinnedC2 = viewModel.handleResult(
                backToPopular,
                UserProfileScreenResult.CommentPinUpdated(
                    commentId = "c2",
                    isPinned = false
                )
            )
            assertFalse(unpinnedC2.comments.first { it.commentId == "c2" }.isPinned)
            assertEquals(listOf("c1", "c2"), unpinnedC2.comments.map { it.commentId })

            // 4. CommentPinError emits ShowSnackbar effect
            viewModel.uiEffect.test {
                val errored = viewModel.handleResult(
                    unpinnedC2,
                    UserProfileScreenResult.CommentPinError("Unable to update pinned comment.")
                )
                assertEquals(unpinnedC2, errored)
                assertEquals(
                    UserProfileScreenEffect.ShowSnackbar("Unable to update pinned comment."),
                    awaitItem()
                )
            }
        }
}