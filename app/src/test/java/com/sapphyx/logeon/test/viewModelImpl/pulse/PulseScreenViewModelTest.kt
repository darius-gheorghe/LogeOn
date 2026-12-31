package com.sapphyx.logeon.test.viewModelImpl.pulse

import androidx.media3.datasource.cache.CacheDataSource
import app.cash.turbine.test
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenEffect
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenInteractor
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenResult
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenState
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenViewModel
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

@OptIn(ExperimentalCoroutinesApi::class)
class PulseScreenViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var interactor: PulseScreenInteractor
    private lateinit var navigationManager: NavigationManager
    private lateinit var viewModel: PulseScreenViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        interactor = mockk(relaxed = true)
        navigationManager = mockk(relaxed = true)
        every { interactor.initResults() } returns emptyFlow()

        viewModel = PulseScreenViewModel(
            interactor = interactor,
            navigationManager = navigationManager
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `handleResult updates feed loading, refreshing, loaded with hidden filter, and error states`() =
        runTest {
            val factory: CacheDataSource.Factory = mockk()
            val s1 = ShortVideo(shortId = "s1", likeCount = 5L, commentCount = 2L)
            val s2 = ShortVideo(shortId = "s2", likeCount = 0L, commentCount = 0L)

            val stateWithFactory = viewModel.handleResult(
                PulseScreenState(),
                PulseScreenResult.CacheFactoryReady(factory)
            )
            assertSame(factory, stateWithFactory.cacheDataSourceFactory)

            val refreshingState = viewModel.handleResult(
                stateWithFactory.copy(loadError = "old error"),
                PulseScreenResult.FeedRefreshing
            )
            assertTrue(refreshingState.isRefreshing)
            assertNull(refreshingState.loadError)

            val hiddenState = viewModel.handleResult(
                refreshingState.copy(shorts = listOf(s1, s2)),
                PulseScreenResult.ShortHidden("s2")
            )
            assertEquals(setOf("s2"), hiddenState.hiddenShortIds)
            assertEquals(listOf(s1), hiddenState.shorts)

            val loadedState = viewModel.handleResult(
                hiddenState,
                PulseScreenResult.FeedLoaded(
                    shorts = listOf(s1, s2),
                    likedShortIds = setOf("s1"),
                    repostedShortIds = setOf("s2")
                )
            )
            assertFalse(loadedState.isLoading)
            assertFalse(loadedState.isRefreshing)
            assertNull(loadedState.loadError)
            assertEquals(listOf(s1), loadedState.shorts)
            assertEquals(setOf("s1"), loadedState.likedShortIds)
            assertEquals(setOf("s2"), loadedState.repostedShortIds)
            assertTrue(loadedState.hasMoreFeed)

            val errorState = viewModel.handleResult(
                loadedState,
                PulseScreenResult.FeedError("Network error")
            )
            assertFalse(errorState.isLoading)
            assertFalse(errorState.isRefreshing)
            assertEquals("Network error", errorState.loadError)

            val loadingState = viewModel.handleResult(
                errorState,
                PulseScreenResult.FeedLoading
            )
            assertTrue(loadingState.isLoading)
            assertFalse(loadingState.isRefreshing)
            assertNull(loadingState.loadError)
        }

    @Test
    fun `handleResult manages FeedLoadingMore and FeedMoreLoaded with deduplication and hidden filtering`() =
        runTest {
            val s1 = ShortVideo(shortId = "s1")
            val s2 = ShortVideo(shortId = "s2")
            val s3 = ShortVideo(shortId = "s3")
            val initial = PulseScreenState(
                isLoading = false,
                shorts = listOf(s1),
                hiddenShortIds = setOf("s2"),
                likedShortIds = setOf("s1"),
                repostedShortIds = emptySet()
            )

            val loadingMore = viewModel.handleResult(initial, PulseScreenResult.FeedLoadingMore)
            assertTrue(loadingMore.isLoadingMoreFeed)

            val moreLoaded = viewModel.handleResult(
                loadingMore,
                PulseScreenResult.FeedMoreLoaded(
                    shorts = listOf(s1, s2, s3),
                    likedShortIds = setOf("s3"),
                    repostedShortIds = setOf("s3"),
                    hasMore = false
                )
            )
            assertFalse(moreLoaded.isLoadingMoreFeed)
            assertFalse(moreLoaded.hasMoreFeed)
            assertEquals(listOf(s1, s3), moreLoaded.shorts)
            assertEquals(setOf("s1", "s3"), moreLoaded.likedShortIds)
            assertEquals(setOf("s3"), moreLoaded.repostedShortIds)
        }

    @Test
    fun `handleResult navigates to UserSearch, Profile, or UserProfile`() = runTest {
        val initial = PulseScreenState(isLoading = false)

        val afterSearch = viewModel.handleResult(initial, PulseScreenResult.NavigateToSearch)
        assertEquals(initial, afterSearch)
        verify(exactly = 1) { navigationManager.navigate(LogeOnDestinations.UserSearch) }

        val afterOwnProfile = viewModel.handleResult(
            initial,
            PulseScreenResult.NavigateToUser(targetUid = "uid-1", isCurrentUser = true)
        )
        assertEquals(initial, afterOwnProfile)
        verify(exactly = 1) { navigationManager.navigateTab(LogeOnDestinations.Profile) }

        val afterOtherProfile = viewModel.handleResult(
            initial,
            PulseScreenResult.NavigateToUser(targetUid = "uid-2", isCurrentUser = false)
        )
        assertEquals(initial, afterOtherProfile)
        verify(exactly = 1) { navigationManager.navigate(ParameterizedDestination.UserProfile("uid-2")) }
    }

    @Test
    fun `handleResult toggles mute and updates likes and reposts without going below zero`() =
        runTest {
            val s1 = ShortVideo(shortId = "s1", likeCount = 1L, repostCount = 2L)
            val s2 = ShortVideo(shortId = "s2", likeCount = 0L, repostCount = 0L)
            val base = PulseScreenState(isLoading = false, shorts = listOf(s1, s2))

            val muted = viewModel.handleResult(base, PulseScreenResult.MuteToggled)
            assertTrue(muted.isMuted)
            val unmuted = viewModel.handleResult(muted, PulseScreenResult.MuteToggled)
            assertFalse(unmuted.isMuted)

            // Like s1 -> likeCount becomes 2
            val likedS1 = viewModel.handleResult(
                unmuted,
                PulseScreenResult.LikeUpdated(shortId = "s1", isLiked = true, deltaCount = 1L)
            )
            assertEquals(setOf("s1"), likedS1.likedShortIds)
            assertEquals(2L, likedS1.shorts.first { it.shortId == "s1" }.likeCount)

            // Unlike s2 when count is already 0 -> coerced to 0L
            val unlikedS2 = viewModel.handleResult(
                likedS1,
                PulseScreenResult.LikeUpdated(shortId = "s2", isLiked = false, deltaCount = -1L)
            )
            assertEquals(0L, unlikedS2.shorts.first { it.shortId == "s2" }.likeCount)

            // Repost s1 -> repostCount becomes 3
            val repostedS1 = viewModel.handleResult(
                unlikedS2,
                PulseScreenResult.RepostUpdated(shortId = "s1", isReposted = true, deltaCount = 1L)
            )
            assertEquals(setOf("s1"), repostedS1.repostedShortIds)
            assertEquals(3L, repostedS1.shorts.first { it.shortId == "s1" }.repostCount)

            // Unrepost s2 when count is already 0 -> coerced to 0L
            val unrepostedS2 = viewModel.handleResult(
                repostedS1,
                PulseScreenResult.RepostUpdated(
                    shortId = "s2",
                    isReposted = false,
                    deltaCount = -1L
                )
            )
            assertEquals(0L, unrepostedS2.shorts.first { it.shortId == "s2" }.repostCount)
        }

    @Test
    fun `handleResult manages comments sheet lifecycle, sort options, input cap, submission, and error snackbar`() =
        runTest {
            val s1 = ShortVideo(shortId = "s1", commentCount = 3L)
            val s2 = ShortVideo(shortId = "s2", commentCount = 0L)
            val base = PulseScreenState(isLoading = false, shorts = listOf(s1, s2))

            // Open sheet
            val opened = viewModel.handleResult(base, PulseScreenResult.CommentsSheetOpened(s1))
            assertEquals(s1, opened.activeCommentsShort)
            assertEquals(3L, opened.commentsSheetBaseCount)
            assertEquals(CommentSortOption.MOST_POPULAR, opened.commentSortOption)
            assertTrue(opened.isCommentsLoading)

// Comments loaded with likedCommentIds
            val olderPopular = ShortComment(
                commentId = "c1",
                text = "Fire",
                likeCount = 10L,
                createdAt = 1_000L
            )
            val newerLessPopular = ShortComment(
                commentId = "c3",
                text = "Fresh",
                likeCount = 1L,
                createdAt = 5_000L
            )
            val comments = listOf(olderPopular, newerLessPopular)
            val loaded = viewModel.handleResult(
                opened,
                PulseScreenResult.CommentsUpdated(
                    comments = comments,
                    likedCommentIds = setOf("c1")
                )
            )
            assertEquals(comments, loaded.comments)
            assertEquals(setOf("c1"), loaded.likedCommentIds)
            assertFalse(loaded.isCommentsLoading)
// Sort option changed -> pre-sorts existing comments without entering loading
            val sorted = viewModel.handleResult(
                loaded,
                PulseScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST)
            )
            assertEquals(CommentSortOption.NEWEST, sorted.commentSortOption)
            assertEquals(listOf(newerLessPopular, olderPopular), sorted.comments)
            assertFalse(sorted.isCommentsLoading)
// Input capped at MAX_COMMENT_LENGTH
            val longInput = "a".repeat(VideoRepository.MAX_COMMENT_LENGTH + 25)
            val typed =
                viewModel.handleResult(sorted, PulseScreenResult.CommentInputUpdated(longInput))
            assertEquals(VideoRepository.MAX_COMMENT_LENGTH, typed.commentInput.length)
// Submitting
            val submitting = viewModel.handleResult(typed, PulseScreenResult.CommentSubmitting)
            assertTrue(submitting.isSubmittingComment)
// Submitted -> increments commentCount on s1 and activeCommentsShort, clears input
            val createdTop = ShortComment(commentId = "c2", shortId = "s1", text = "New")
            val submitted = viewModel.handleResult(
                submitting,
                PulseScreenResult.CommentSubmitted("s1", createdTop)
            )
            assertFalse(submitted.isSubmittingComment)
            assertEquals("", submitted.commentInput)
            assertEquals(4L, submitted.commentsSheetBaseCount)
            assertEquals(4L, submitted.shorts.first { it.shortId == "s1" }.commentCount)
            assertEquals(0L, submitted.shorts.first { it.shortId == "s2" }.commentCount)
            assertEquals(4L, submitted.activeCommentsShort?.commentCount)
// Error emits ShowSnackbar effect
            viewModel.uiEffect.test {
                val errored = viewModel.handleResult(
                    submitted.copy(isSubmittingComment = true),
                    PulseScreenResult.CommentSubmitError("Failed to post")
                )
                assertFalse(errored.isSubmittingComment)
                assertEquals(PulseScreenEffect.ShowSnackbar("Failed to post"), awaitItem())
            }
// Dismiss sheet
            val dismissed =
                viewModel.handleResult(submitted, PulseScreenResult.CommentsSheetDismissed)
            assertNull(dismissed.activeCommentsShort)
            assertTrue(dismissed.comments.isEmpty())
            assertTrue(dismissed.likedCommentIds.isEmpty())
            assertFalse(dismissed.isCommentsLoading)
        }

    @Test
    fun `handleResult manages comment likes, replies expansion, reply pagination, reply submission, and comment deletion`() =
        runTest {
            val s1 = ShortVideo(shortId = "s1", commentCount = 5L)
            val parentComment = ShortComment(
                commentId = "c1",
                shortId = "s1",
                likeCount = 2L,
                replyCount = 2L
            )
            val replyComment = ShortComment(
                commentId = "r1",
                shortId = "s1",
                parentCommentId = "c1",
                likeCount = 0L,
                createdAt = 1_000L
            )
            val replyPage2Comment = ShortComment(
                commentId = "r2",
                shortId = "s1",
                parentCommentId = "c1",
                likeCount = 1L,
                createdAt = 2_000L
            )
            val newReply = ShortComment(
                commentId = "r3",
                shortId = "s1",
                parentCommentId = "c1",
                text = "New reply",
                createdAt = 3_000L
            )
            val initial = PulseScreenState(
                shorts = listOf(s1),
                activeCommentsShort = s1,
                commentsSheetBaseCount = 5L,
                comments = listOf(parentComment)
            )

            // 1. Like parent comment
            val likedParent = viewModel.handleResult(
                initial,
                PulseScreenResult.CommentLikeUpdated(
                    commentId = "c1",
                    parentCommentId = null,
                    isLiked = true,
                    deltaCount = 1L
                )
            )
            assertEquals(setOf("c1"), likedParent.likedCommentIds)
            assertEquals(3L, likedParent.comments.first().likeCount)

            // 2. Loading & expanding replies (page 1)
            val loadingReplies = viewModel.handleResult(
                likedParent,
                PulseScreenResult.CommentRepliesLoading("c1")
            )
            assertTrue("c1" in loadingReplies.loadingRepliesParentIds)
            val expandedReplies = viewModel.handleResult(
                loadingReplies,
                PulseScreenResult.CommentRepliesLoaded(
                    parentCommentId = "c1",
                    replies = listOf(replyComment),
                    likedCommentIds = setOf("r1"),
                    hasMore = true
                )
            )
            assertFalse("c1" in expandedReplies.loadingRepliesParentIds)
            assertTrue("c1" in expandedReplies.expandedReplyParentIds)
            assertEquals(listOf(replyComment), expandedReplies.repliesByParentId["c1"])
            assertEquals(setOf("c1", "r1"), expandedReplies.likedCommentIds)
            assertEquals(true, expandedReplies.hasMoreRepliesByParentId["c1"])
            assertEquals(1_000L, expandedReplies.replyNextCursorByParentId["c1"])

            // 2b. Loading more replies (page 2)
            val loadingMoreReplies = viewModel.handleResult(
                expandedReplies,
                PulseScreenResult.CommentRepliesLoadingMore("c1")
            )
            assertTrue("c1" in loadingMoreReplies.loadingMoreRepliesParentIds)
            val loadedMoreReplies = viewModel.handleResult(
                loadingMoreReplies,
                PulseScreenResult.CommentRepliesPageLoaded(
                    parentCommentId = "c1",
                    newReplies = listOf(replyPage2Comment),
                    likedCommentIds = setOf("r2"),
                    hasMore = false
                )
            )
            assertFalse("c1" in loadedMoreReplies.loadingMoreRepliesParentIds)
            assertEquals(
                listOf(replyComment, replyPage2Comment),
                loadedMoreReplies.repliesByParentId["c1"]
            )
            assertEquals(false, loadedMoreReplies.hasMoreRepliesByParentId["c1"])
            assertEquals(2_000L, loadedMoreReplies.replyNextCursorByParentId["c1"])
            assertTrue("r2" in loadedMoreReplies.likedCommentIds)

            // 3. Like reply comment
            val likedReply = viewModel.handleResult(
                loadedMoreReplies,
                PulseScreenResult.CommentLikeUpdated(
                    commentId = "r1",
                    parentCommentId = "c1",
                    isLiked = true,
                    deltaCount = 1L
                )
            )
            assertEquals(1L, likedReply.repliesByParentId["c1"]?.first()?.likeCount)

            // 4. Submit reply -> appends to repliesByParentId, expands parent, clears replyingToComment
            val replying = viewModel.handleResult(
                likedReply,
                PulseScreenResult.ReplyingToCommentChanged(parentComment)
            )
            assertEquals(parentComment, replying.replyingToComment)
            val afterReplySubmit = viewModel.handleResult(
                replying,
                PulseScreenResult.CommentSubmitted("s1", newReply)
            )
            assertNull(afterReplySubmit.replyingToComment)
            assertEquals(3, afterReplySubmit.repliesByParentId["c1"]?.size)
            assertEquals(6L, afterReplySubmit.commentsSheetBaseCount)

            // 5. Delete reply -> removes from repliesByParentId, decrements parent replyCount & sheet count
            val confirmDialog = viewModel.handleResult(
                afterReplySubmit,
                PulseScreenResult.DeleteCommentConfirmationRequested(newReply)
            )
            assertEquals(newReply, confirmDialog.commentPendingDeletion)
            val deleting = viewModel.handleResult(
                confirmDialog,
                PulseScreenResult.CommentDeleting("r3")
            )
            assertNull(deleting.commentPendingDeletion)
            assertTrue("r3" in deleting.deletingCommentIds)
            val deleted = viewModel.handleResult(
                deleting,
                PulseScreenResult.CommentDeleted("s1", newReply, deletedCount = 1)
            )
            assertFalse("r3" in deleted.deletingCommentIds)
            assertEquals(2, deleted.repliesByParentId["c1"]?.size)
            assertEquals(1L, deleted.comments.first().replyCount)
            assertEquals(5L, deleted.commentsSheetBaseCount)

            // 6. Delete error -> clears deleting id and emits ShowSnackbar
            viewModel.uiEffect.test {
                val errored = viewModel.handleResult(
                    deleted.copy(deletingCommentIds = setOf("c1")),
                    PulseScreenResult.CommentDeleteError("c1", "Delete failed")
                )
                assertFalse("c1" in errored.deletingCommentIds)
                assertEquals(PulseScreenEffect.ShowSnackbar("Delete failed"), awaitItem())
            }
        }

    @Test
    fun `handleResult manages paginated comments loading, deduplication, and preserves pages on live updates`() =
        runTest {
            val s1 = ShortVideo(shortId = "s1", commentCount = 25L)
            val page1 = List(VideoRepository.COMMENTS_PAGE_SIZE.toInt()) { index ->
                ShortComment(commentId = "c$index", text = "Comment $index")
            }
            val lastPage1Comment = page1.last()
            val page2 = listOf(
                ShortComment(commentId = lastPage1Comment.commentId, text = "Duplicate overlap"),
                ShortComment(commentId = "c20", text = "Page 2 comment")
            )

            // 1. Open sheet -> resets pagination flags
            val opened = viewModel.handleResult(
                PulseScreenState(hasMoreComments = true, isLoadingMoreComments = true),
                PulseScreenResult.CommentsSheetOpened(s1)
            )
            assertFalse(opened.hasMoreComments)
            assertFalse(opened.isLoadingMoreComments)

            // 2. Initial full page -> sets hasMoreComments = true
            val afterPage1 =
                viewModel.handleResult(opened, PulseScreenResult.CommentsUpdated(page1))
            assertEquals(page1.size, afterPage1.comments.size)
            assertTrue(afterPage1.hasMoreComments)

            // 3. Loading more -> sets isLoadingMoreComments = true
            val loadingMore =
                viewModel.handleResult(afterPage1, PulseScreenResult.CommentsLoadingMore)
            assertTrue(loadingMore.isLoadingMoreComments)

            // 4. Page 2 loaded -> deduplicates overlapping commentId, merges likedIds, and updates hasMoreComments = false
            val afterPage2 = viewModel.handleResult(
                loadingMore,
                PulseScreenResult.CommentsPageLoaded(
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
                viewModel.handleResult(afterPage2, PulseScreenResult.CommentsUpdated(page1))
            assertEquals(page1.size + 1, afterLiveUpdate.comments.size)

            // 6. Dismiss resets pagination state
            val dismissed =
                viewModel.handleResult(afterLiveUpdate, PulseScreenResult.CommentsSheetDismissed)
            assertFalse(dismissed.hasMoreComments)
            assertFalse(dismissed.isLoadingMoreComments)
            assertTrue(dismissed.comments.isEmpty())
        }

    @Test
    fun `handleResult updates currentUid, resets user-scoped sets on user switch, and syncs follow sets`() =
        runTest {
            val initial = PulseScreenState(
                likedShortIds = setOf("s1"),
                repostedShortIds = setOf("s2"),
                followingUserIds = setOf("old-following"),
                followerUserIds = setOf("old-follower"),
                hiddenShortIds = setOf("s9")
            )
            val withUser = viewModel.handleResult(
                initial,
                PulseScreenResult.CurrentUserReady(uid = "uid-1")
            )
            assertEquals("uid-1", withUser.currentUid)
            assertTrue(withUser.likedShortIds.isEmpty())
            assertTrue(withUser.repostedShortIds.isEmpty())
            assertTrue(withUser.followingUserIds.isEmpty())
            assertTrue(withUser.followerUserIds.isEmpty())
            assertTrue(withUser.hiddenShortIds.isEmpty())
            val followedA1 = viewModel.handleResult(
                withUser,
                PulseScreenResult.FollowUpdated(targetUid = "a1", isFollowing = true)
            )
            assertEquals(setOf("a1"), followedA1.followingUserIds)
// Same uid does not wipe state
            val sameUser = viewModel.handleResult(
                followedA1,
                PulseScreenResult.CurrentUserReady(uid = "uid-1")
            )
            assertEquals(setOf("a1"), sameUser.followingUserIds)
            val followedA2 = viewModel.handleResult(
                sameUser,
                PulseScreenResult.FollowUpdated(targetUid = "a2", isFollowing = true)
            )
            assertEquals(setOf("a1", "a2"), followedA2.followingUserIds)
            val unfollowedA1 = viewModel.handleResult(
                followedA2,
                PulseScreenResult.FollowUpdated(targetUid = "a1", isFollowing = false)
            )
            assertEquals(setOf("a2"), unfollowedA1.followingUserIds)
            val synced = viewModel.handleResult(
                unfollowedA1,
                PulseScreenResult.FollowingSetSynced(followingUserIds = setOf("a3", "a4"))
            )
            assertEquals(setOf("a3", "a4"), synced.followingUserIds)
            val followerSynced = viewModel.handleResult(
                synced,
                PulseScreenResult.FollowerSetSynced(followerUserIds = setOf("f1", "f2"))
            )
            assertEquals(setOf("f1", "f2"), followerSynced.followerUserIds)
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
                PulseScreenState(),
                PulseScreenResult.CommentsSheetOpened(
                    shortVideo = ShortVideo(shortId = "s1"),
                    sortOption = CommentSortOption.MOST_POPULAR
                )
            )
            val populated = viewModel.handleResult(
                opened,
                PulseScreenResult.CommentsUpdated(comments = listOf(olderPopular, newerLessPopular))
            )
            val switchedToNewest = viewModel.handleResult(
                populated,
                PulseScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST)
            )
            assertEquals(CommentSortOption.NEWEST, switchedToNewest.commentSortOption)
            assertEquals(listOf("c2", "c1"), switchedToNewest.comments.map { it.commentId })
            assertFalse(switchedToNewest.isCommentsLoading)
            val switchedBackToPopular = viewModel.handleResult(
                switchedToNewest,
                PulseScreenResult.CommentSortOptionChanged(CommentSortOption.MOST_POPULAR)
            )
            assertEquals(CommentSortOption.MOST_POPULAR, switchedBackToPopular.commentSortOption)
            assertEquals(listOf("c1", "c2"), switchedBackToPopular.comments.map { it.commentId })
            assertFalse(switchedBackToPopular.isCommentsLoading)
        }

    @Test
    fun `CommentSortOptionChanged keeps isCommentsLoading true when comments list is empty`() =
        runTest {
            val state = PulseScreenState(
                comments = emptyList(),
                commentSortOption = CommentSortOption.MOST_POPULAR
            )
            val next = viewModel.handleResult(
                state,
                PulseScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST)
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
            val initial = PulseScreenState(
                shorts = listOf(s1),
                activeCommentsShort = s1,
                commentSortOption = CommentSortOption.MOST_POPULAR,
                comments = listOf(c1Popular, c2LessPopular)
            )
            // 1. Pin c2 -> c2 becomes pinned and moves to top, c1 is automatically unpinned
            val pinnedC2 = viewModel.handleResult(
                initial,
                PulseScreenResult.CommentPinUpdated(
                    shortId = "s1",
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
                PulseScreenResult.CommentSortOptionChanged(CommentSortOption.NEWEST)
            )
            assertEquals(listOf("c2", "c1"), switchedToNewest.comments.map { it.commentId })
            // 3. Unpin c2 -> c2 unpinned and comments re-sort normally (c1 first under MOST_POPULAR)
            val backToPopular = viewModel.handleResult(
                switchedToNewest,
                PulseScreenResult.CommentSortOptionChanged(CommentSortOption.MOST_POPULAR)
            )
            val unpinnedC2 = viewModel.handleResult(
                backToPopular,
                PulseScreenResult.CommentPinUpdated(
                    shortId = "s1",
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
                    PulseScreenResult.CommentPinError("Unable to update pinned comment.")
                )
                assertEquals(unpinnedC2, errored)
                assertEquals(
                    PulseScreenEffect.ShowSnackbar("Unable to update pinned comment."),
                    awaitItem()
                )
            }
        }
}