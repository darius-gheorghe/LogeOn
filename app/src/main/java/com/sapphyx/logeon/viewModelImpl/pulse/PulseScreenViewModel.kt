package com.sapphyx.logeon.viewModelImpl.pulse

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@OptIn(UnstableApi::class)
@HiltViewModel
class PulseScreenViewModel @Inject constructor(
    interactor: PulseScreenInteractor,
    private val navigationManager: NavigationManager
) : BaseViewModel<PulseScreenState, PulseScreenAction, PulseScreenEffect, PulseScreenResult>(
    interactor = interactor,
    initialUiState = PulseScreenState()
) {

    override suspend fun handleResult(
        previousState: PulseScreenState,
        result: PulseScreenResult
    ): PulseScreenState {
        return when (result) {
            is PulseScreenResult.CacheFactoryReady ->
                previousState.copy(cacheDataSourceFactory = result.factory)

            is PulseScreenResult.FeedLoading ->
                previousState.copy(
                    isLoading = true,
                    isRefreshing = false,
                    loadError = null
                )

            is PulseScreenResult.FeedRefreshing ->
                previousState.copy(
                    isRefreshing = true,
                    loadError = null
                )

            is PulseScreenResult.FeedLoadingMore ->
                previousState.copy(isLoadingMoreFeed = true)

            is PulseScreenResult.FeedMoreLoaded -> {
                val existingIds = previousState.shorts.mapTo(mutableSetOf()) { it.shortId }
                val newVisible = result.shorts.filterNot {
                    it.shortId in existingIds || it.shortId in previousState.hiddenShortIds
                }
                previousState.copy(
                    isLoadingMoreFeed = false,
                    hasMoreFeed = result.hasMore,
                    shorts = previousState.shorts + newVisible,
                    likedShortIds = previousState.likedShortIds + result.likedShortIds,
                    repostedShortIds = previousState.repostedShortIds + result.repostedShortIds
                )
            }

            is PulseScreenResult.FeedLoaded -> {
                val visibleShorts =
                    result.shorts.filterNot { it.shortId in previousState.hiddenShortIds }
                previousState.copy(
                    isLoading = false,
                    isRefreshing = false,
                    loadError = null,
                    shorts = visibleShorts,
                    likedShortIds = result.likedShortIds,
                    repostedShortIds = result.repostedShortIds,
                    isLoadingMoreFeed = false,
                    hasMoreFeed = result.shorts.isNotEmpty()
                )
            }

            is PulseScreenResult.FollowUpdated -> {
                val updatedFollowing = if (result.isFollowing) {
                    previousState.followingUserIds + result.targetUid
                } else {
                    previousState.followingUserIds - result.targetUid
                }
                previousState.copy(followingUserIds = updatedFollowing)
            }

            is PulseScreenResult.FeedError ->
                previousState.copy(
                    isLoading = false,
                    isRefreshing = false,
                    loadError = result.message
                )

            is PulseScreenResult.NavigateToSearch -> {
                navigationManager.navigate(LogeOnDestinations.UserSearch)
                previousState
            }

            is PulseScreenResult.NavigateToUser -> {
                if (result.isCurrentUser) {
                    navigationManager.navigateTab(LogeOnDestinations.Profile)
                } else {
                    navigationManager.navigate(ParameterizedDestination.UserProfile(result.targetUid))
                }
                previousState
            }

            is PulseScreenResult.MuteToggled ->
                previousState.copy(isMuted = !previousState.isMuted)

            is PulseScreenResult.ShortHidden -> {
                val updatedHidden = previousState.hiddenShortIds + result.shortId
                previousState.copy(
                    hiddenShortIds = updatedHidden,
                    shorts = previousState.shorts.filterNot { it.shortId in updatedHidden }
                )
            }

            is PulseScreenResult.LikeUpdated -> {
                val updatedLiked = if (result.isLiked) {
                    previousState.likedShortIds + result.shortId
                } else {
                    previousState.likedShortIds - result.shortId
                }
                val updatedShorts = previousState.shorts.map { item ->
                    if (item.shortId == result.shortId) {
                        item.copy(likeCount = (item.likeCount + result.deltaCount).coerceAtLeast(0L))
                    } else {
                        item
                    }
                }
                previousState.copy(
                    likedShortIds = updatedLiked,
                    shorts = updatedShorts
                )
            }

            is PulseScreenResult.RepostUpdated -> {
                val updatedReposted = if (result.isReposted) {
                    previousState.repostedShortIds + result.shortId
                } else {
                    previousState.repostedShortIds - result.shortId
                }
                val updatedShorts = previousState.shorts.map { item ->
                    if (item.shortId == result.shortId) {
                        item.copy(
                            repostCount = (item.repostCount + result.deltaCount).coerceAtLeast(0L)
                        )
                    } else {
                        item
                    }
                }
                previousState.copy(
                    repostedShortIds = updatedReposted,
                    shorts = updatedShorts
                )
            }

            is PulseScreenResult.CommentsSheetOpened ->
                previousState.copy(
                    activeCommentsShort = result.shortVideo,
                    commentsSheetBaseCount = result.shortVideo.commentCount,
                    commentSortOption = result.sortOption,
                    comments = emptyList(),
                    likedCommentIds = emptySet(),
                    repliesByParentId = emptyMap(),
                    expandedReplyParentIds = emptySet(),
                    loadingRepliesParentIds = emptySet(),
                    replyingToComment = null,
                    deletingCommentIds = emptySet(),
                    commentPendingDeletion = null,
                    isCommentsLoading = true,
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = COMMENT_INPUT_EMPTY_STRING,
                    isSubmittingComment = false,
                    hasMoreRepliesByParentId = emptyMap(),
                    loadingMoreRepliesParentIds = emptySet(),
                    replyNextCursorByParentId = emptyMap(),
                )

            is PulseScreenResult.CommentsSheetDismissed ->
                previousState.copy(
                    activeCommentsShort = null,
                    comments = emptyList(),
                    likedCommentIds = emptySet(),
                    repliesByParentId = emptyMap(),
                    expandedReplyParentIds = emptySet(),
                    loadingRepliesParentIds = emptySet(),
                    replyingToComment = null,
                    deletingCommentIds = emptySet(),
                    commentPendingDeletion = null,
                    isCommentsLoading = false,
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = COMMENT_INPUT_EMPTY_STRING,
                    isSubmittingComment = false,
                    hasMoreRepliesByParentId = emptyMap(),
                    loadingMoreRepliesParentIds = emptySet(),
                    replyNextCursorByParentId = emptyMap(),
                )

            is PulseScreenResult.CommentSortOptionChanged -> {
                val preSortedComments = previousState.comments.sortedFor(result.sortOption)
                previousState.copy(
                    commentSortOption = result.sortOption,
                    comments = preSortedComments,
                    isCommentsLoading = preSortedComments.isEmpty(),
                    hasMoreComments = preSortedComments.size >= VideoRepository.COMMENTS_PAGE_SIZE,
                    isLoadingMoreComments = false
                )
            }

            is PulseScreenResult.CommentsUpdated -> {
                val activeId = previousState.activeCommentsShort?.shortId ?: return previousState
                val mergedComments = if (previousState.comments.size > result.comments.size) {
                    (result.comments + previousState.comments)
                        .distinctBy { it.commentId }
                        .sortedFor(previousState.commentSortOption)
                } else {
                    result.comments
                }
                val loadedRepliesCount =
                    previousState.repliesByParentId.values.sumOf { it.size }.toLong()
                val liveCount = mergedComments.size.toLong() + loadedRepliesCount
                val targetCount = maxOf(previousState.commentsSheetBaseCount, liveCount)
                val updatedShorts = previousState.shorts.map { item ->
                    if (item.shortId == activeId) item.copy(commentCount = targetCount) else item
                }
                val updatedActive =
                    previousState.activeCommentsShort.copy(commentCount = targetCount)
                val hasMore = if (previousState.comments.isEmpty()) {
                    result.comments.size >= VideoRepository.COMMENTS_PAGE_SIZE
                } else {
                    previousState.hasMoreComments || result.comments.size >= VideoRepository.COMMENTS_PAGE_SIZE
                }
                previousState.copy(
                    comments = mergedComments,
                    likedCommentIds = previousState.likedCommentIds + result.likedCommentIds,
                    isCommentsLoading = false,
                    hasMoreComments = hasMore,
                    shorts = updatedShorts,
                    activeCommentsShort = updatedActive
                )
            }

            is PulseScreenResult.CommentsLoadingMore ->
                previousState.copy(isLoadingMoreComments = true)

            is PulseScreenResult.CommentsPageLoaded -> {
                if (previousState.activeCommentsShort == null) return previousState
                val mergedComments =
                    (previousState.comments + result.newComments).distinctBy { it.commentId }
                previousState.copy(
                    comments = mergedComments,
                    likedCommentIds = previousState.likedCommentIds + result.likedCommentIds,
                    isLoadingMoreComments = false,
                    hasMoreComments = result.hasMore
                )
            }

            is PulseScreenResult.CommentInputUpdated ->
                previousState.copy(
                    commentInput = result.text.take(VideoRepository.MAX_COMMENT_LENGTH)
                )

            is PulseScreenResult.ReplyingToCommentChanged ->
                previousState.copy(replyingToComment = result.comment)

            is PulseScreenResult.CommentSubmitting ->
                previousState.copy(isSubmittingComment = true)

            is PulseScreenResult.CommentSubmitted -> {
                val newBase = previousState.commentsSheetBaseCount + 1L
                val parentId = result.createdComment.parentCommentId
                val updatedRepliesMap = if (parentId != null) {
                    val existing = previousState.repliesByParentId[parentId].orEmpty()
                    previousState.repliesByParentId + (
                            parentId to (existing + result.createdComment).distinctBy { it.commentId }
                            )
                } else {
                    previousState.repliesByParentId
                }
                val updatedExpandedParents = if (parentId != null) {
                    previousState.expandedReplyParentIds + parentId
                } else {
                    previousState.expandedReplyParentIds
                }
                val loadedRepliesCount = updatedRepliesMap.values.sumOf { it.size }.toLong()
                val liveCount = previousState.comments.size.toLong() + loadedRepliesCount
                val targetCount = maxOf(newBase, liveCount)
                val updatedShorts = previousState.shorts.map { item ->
                    if (item.shortId == result.shortId) {
                        item.copy(commentCount = targetCount)
                    } else {
                        item
                    }
                }
                val updatedActive = previousState.activeCommentsShort?.let { active ->
                    if (active.shortId == result.shortId) {
                        active.copy(commentCount = targetCount)
                    } else {
                        active
                    }
                }
                val updatedHasMoreRepliesMap =
                    if (parentId != null && parentId !in previousState.repliesByParentId) {
                        val existingParentReplyCount = previousState.comments
                            .find { it.commentId == parentId }
                            ?.replyCount
                            ?: 0L
                        previousState.hasMoreRepliesByParentId + (parentId to (existingParentReplyCount > 0L))
                    } else {
                        previousState.hasMoreRepliesByParentId
                    }
                previousState.copy(
                    isSubmittingComment = false,
                    commentInput = COMMENT_INPUT_EMPTY_STRING,
                    replyingToComment = null,
                    commentsSheetBaseCount = newBase,
                    repliesByParentId = updatedRepliesMap,
                    expandedReplyParentIds = updatedExpandedParents,
                    shorts = updatedShorts,
                    activeCommentsShort = updatedActive,
                    hasMoreRepliesByParentId = updatedHasMoreRepliesMap,
                )
            }

            is PulseScreenResult.CommentSubmitError -> {
                emitEffect(PulseScreenEffect.ShowSnackbar(result.message))
                previousState.copy(isSubmittingComment = false)
            }

            is PulseScreenResult.CommentLikeUpdated -> {
                val updatedLikedCommentIds = if (result.isLiked) {
                    previousState.likedCommentIds + result.commentId
                } else {
                    previousState.likedCommentIds - result.commentId
                }
                val parentId = result.parentCommentId
                val updatedTopComments = if (parentId == null) {
                    previousState.comments.map { item ->
                        if (item.commentId == result.commentId) {
                            item.copy(
                                likeCount = (item.likeCount + result.deltaCount).coerceAtLeast(
                                    0L
                                )
                            )
                        } else {
                            item
                        }
                    }
                } else {
                    previousState.comments
                }
                val updatedRepliesMap = if (parentId != null) {
                    val currentReplies = previousState.repliesByParentId[parentId].orEmpty()
                    val nextReplies = currentReplies.map { reply ->
                        if (reply.commentId == result.commentId) {
                            reply.copy(
                                likeCount = (reply.likeCount + result.deltaCount).coerceAtLeast(
                                    0L
                                )
                            )
                        } else {
                            reply
                        }
                    }
                    previousState.repliesByParentId + (parentId to nextReplies)
                } else {
                    previousState.repliesByParentId
                }
                previousState.copy(
                    likedCommentIds = updatedLikedCommentIds,
                    comments = updatedTopComments,
                    repliesByParentId = updatedRepliesMap
                )
            }

            is PulseScreenResult.CommentRepliesLoading ->
                previousState.copy(
                    loadingRepliesParentIds = previousState.loadingRepliesParentIds + result.parentCommentId
                )

            is PulseScreenResult.CommentRepliesLoaded -> {
                if (previousState.activeCommentsShort == null) return previousState
                val nextCursor = result.replies.lastOrNull()?.createdAt
                val updatedCursorMap = if (nextCursor != null && nextCursor > 0L) {
                    previousState.replyNextCursorByParentId + (result.parentCommentId to nextCursor)
                } else {
                    previousState.replyNextCursorByParentId - result.parentCommentId
                }
                previousState.copy(
                    loadingRepliesParentIds = previousState.loadingRepliesParentIds - result.parentCommentId,
                    expandedReplyParentIds = previousState.expandedReplyParentIds + result.parentCommentId,
                    repliesByParentId = previousState.repliesByParentId + (result.parentCommentId to result.replies),
                    hasMoreRepliesByParentId = previousState.hasMoreRepliesByParentId + (result.parentCommentId to result.hasMore),
                    replyNextCursorByParentId = updatedCursorMap,
                    likedCommentIds = previousState.likedCommentIds + result.likedCommentIds
                )
            }

            is PulseScreenResult.CommentRepliesLoadingMore ->
                previousState.copy(
                    loadingMoreRepliesParentIds = previousState.loadingMoreRepliesParentIds + result.parentCommentId
                )

            is PulseScreenResult.CommentRepliesPageLoaded -> {
                if (previousState.activeCommentsShort == null) return previousState
                val existing = previousState.repliesByParentId[result.parentCommentId].orEmpty()
                val merged = (existing + result.newReplies).distinctBy { it.commentId }
                val nextCursor = result.newReplies.lastOrNull()?.createdAt
                val updatedCursorMap = if (nextCursor != null && nextCursor > 0L) {
                    previousState.replyNextCursorByParentId + (result.parentCommentId to nextCursor)
                } else {
                    previousState.replyNextCursorByParentId
                }
                previousState.copy(
                    loadingMoreRepliesParentIds = previousState.loadingMoreRepliesParentIds - result.parentCommentId,
                    repliesByParentId = previousState.repliesByParentId + (result.parentCommentId to merged),
                    hasMoreRepliesByParentId = previousState.hasMoreRepliesByParentId + (result.parentCommentId to result.hasMore),
                    replyNextCursorByParentId = updatedCursorMap,
                    likedCommentIds = previousState.likedCommentIds + result.likedCommentIds
                )
            }

            is PulseScreenResult.CommentRepliesVisibilityChanged -> {
                val updatedExpanded = if (result.isExpanded) {
                    previousState.expandedReplyParentIds + result.parentCommentId
                } else {
                    previousState.expandedReplyParentIds - result.parentCommentId
                }
                previousState.copy(
                    loadingRepliesParentIds = previousState.loadingRepliesParentIds - result.parentCommentId,
                    expandedReplyParentIds = updatedExpanded
                )
            }

            is PulseScreenResult.DeleteCommentConfirmationRequested ->
                previousState.copy(commentPendingDeletion = result.comment)

            is PulseScreenResult.CommentDeleting ->
                previousState.copy(
                    commentPendingDeletion = null,
                    deletingCommentIds = previousState.deletingCommentIds + result.commentId
                )

            is PulseScreenResult.CommentDeleted -> {
                val deletedComment = result.comment
                val parentId = deletedComment.parentCommentId
                val decrement = result.deletedCount.toLong().coerceAtLeast(1L)
                val newBase = (previousState.commentsSheetBaseCount - decrement).coerceAtLeast(0L)
                val updatedTopComments = if (parentId == null) {
                    previousState.comments.filterNot { it.commentId == deletedComment.commentId }
                } else {
                    previousState.comments.map { item ->
                        if (item.commentId == parentId) {
                            item.copy(replyCount = (item.replyCount - 1L).coerceAtLeast(0L))
                        } else {
                            item
                        }
                    }
                }
                val updatedRepliesMap = if (parentId == null) {
                    previousState.repliesByParentId - deletedComment.commentId
                } else {
                    val remainingReplies = previousState.repliesByParentId[parentId]
                        .orEmpty()
                        .filterNot { it.commentId == deletedComment.commentId }
                    previousState.repliesByParentId + (parentId to remainingReplies)
                }
                val loadedRepliesCount = updatedRepliesMap.values.sumOf { it.size }.toLong()
                val targetCount =
                    maxOf(newBase, updatedTopComments.size.toLong() + loadedRepliesCount)
                val updatedShorts = previousState.shorts.map { item ->
                    if (item.shortId == result.shortId) {
                        item.copy(commentCount = targetCount)
                    } else {
                        item
                    }
                }
                val updatedActive = previousState.activeCommentsShort?.let { active ->
                    if (active.shortId == result.shortId) {
                        active.copy(commentCount = targetCount)
                    } else {
                        active
                    }
                }
                val updatedHasMoreRepliesMap = if (parentId == null) {
                    previousState.hasMoreRepliesByParentId - deletedComment.commentId
                } else {
                    previousState.hasMoreRepliesByParentId
                }
                val updatedReplyCursorMap = if (parentId == null) {
                    previousState.replyNextCursorByParentId - deletedComment.commentId
                } else {
                    previousState.replyNextCursorByParentId
                }
                previousState.copy(
                    deletingCommentIds = previousState.deletingCommentIds - deletedComment.commentId,
                    commentsSheetBaseCount = newBase,
                    comments = updatedTopComments,
                    repliesByParentId = updatedRepliesMap,
                    likedCommentIds = previousState.likedCommentIds - deletedComment.commentId,
                    shorts = updatedShorts,
                    activeCommentsShort = updatedActive,
                    hasMoreRepliesByParentId = updatedHasMoreRepliesMap,
                    replyNextCursorByParentId = updatedReplyCursorMap
                )
            }

            is PulseScreenResult.CommentDeleteError -> {
                emitEffect(PulseScreenEffect.ShowSnackbar(result.message))
                previousState.copy(
                    deletingCommentIds = previousState.deletingCommentIds - result.commentId
                )
            }

            is PulseScreenResult.CurrentUserReady ->
                if (previousState.currentUid == result.uid) {
                    previousState
                } else {
                    previousState.copy(
                        currentUid = result.uid,
                        likedShortIds = emptySet(),
                        repostedShortIds = emptySet(),
                        followingUserIds = emptySet(),
                        followerUserIds = emptySet(),
                        hiddenShortIds = emptySet()
                    )
                }

            is PulseScreenResult.FollowingSetSynced ->
                previousState.copy(followingUserIds = result.followingUserIds)

            is PulseScreenResult.FollowerSetSynced ->
                previousState.copy(followerUserIds = result.followerUserIds)

            is PulseScreenResult.CommentPinUpdated -> {
                val updatedComments = previousState.comments
                    .map { item ->
                        when {
                            item.commentId == result.commentId -> item.copy(isPinned = result.isPinned)
                            result.isPinned && item.isPinned -> item.copy(isPinned = false)
                            else -> item
                        }
                    }
                    .sortedFor(previousState.commentSortOption)
                previousState.copy(comments = updatedComments)
            }

            is PulseScreenResult.CommentPinError -> {
                emitEffect(PulseScreenEffect.ShowSnackbar(result.message))
                previousState
            }
        }
    }

    private fun List<ShortComment>.sortedFor(sortOption: CommentSortOption): List<ShortComment> =
        when (sortOption) {
            CommentSortOption.MOST_POPULAR -> sortedWith(
                compareByDescending<ShortComment> { it.isPinned }
                    .thenByDescending { it.likeCount }
                    .thenByDescending { it.createdAt }
            )

            CommentSortOption.NEWEST -> sortedWith(
                compareByDescending<ShortComment> { it.isPinned }
                    .thenByDescending { it.createdAt }
            )
        }

    private companion object {
        const val COMMENT_INPUT_EMPTY_STRING = ""
    }
}

@OptIn(UnstableApi::class)
data class PulseScreenState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val loadError: String? = null,
    val shorts: List<ShortVideo> = emptyList(),
    val likedShortIds: Set<String> = emptySet(),
    val repostedShortIds: Set<String> = emptySet(),
    val hiddenShortIds: Set<String> = emptySet(),
    val isMuted: Boolean = false,
    val cacheDataSourceFactory: CacheDataSource.Factory? = null,
    val activeCommentsShort: ShortVideo? = null,
    val commentSortOption: CommentSortOption = CommentSortOption.MOST_POPULAR,
    val comments: List<ShortComment> = emptyList(),
    val likedCommentIds: Set<String> = emptySet(),
    val repliesByParentId: Map<String, List<ShortComment>> = emptyMap(),
    val expandedReplyParentIds: Set<String> = emptySet(),
    val loadingRepliesParentIds: Set<String> = emptySet(),
    val hasMoreRepliesByParentId: Map<String, Boolean> = emptyMap(),
    val loadingMoreRepliesParentIds: Set<String> = emptySet(),
    val replyNextCursorByParentId: Map<String, Long> = emptyMap(),
    val replyingToComment: ShortComment? = null,
    val deletingCommentIds: Set<String> = emptySet(),
    val commentPendingDeletion: ShortComment? = null,
    val isCommentsLoading: Boolean = false,
    val hasMoreComments: Boolean = false,
    val isLoadingMoreComments: Boolean = false,
    val commentInput: String = "",
    val isSubmittingComment: Boolean = false,
    val commentsSheetBaseCount: Long = 0L,
    val followingUserIds: Set<String> = emptySet(),
    val followerUserIds: Set<String> = emptySet(),
    val currentUid: String = "",
    val isLoadingMoreFeed: Boolean = false,
    val hasMoreFeed: Boolean = true,
)

sealed interface PulseScreenAction {
    data object RefreshFeed : PulseScreenAction
    data object RetryFeedLoad : PulseScreenAction
    data object SearchClick : PulseScreenAction
    data class AuthorClick(val authorUid: String) : PulseScreenAction
    data object ToggleMuteClick : PulseScreenAction
    data class HideShortClick(val shortId: String) : PulseScreenAction
    data class ToggleLikeClick(val shortVideo: ShortVideo, val currentlyLiked: Boolean) :
        PulseScreenAction

    data class ToggleRepostClick(val shortVideo: ShortVideo, val currentlyReposted: Boolean) :
        PulseScreenAction

    data class OpenCommentsClick(val shortVideo: ShortVideo) : PulseScreenAction
    data object DismissCommentsClick : PulseScreenAction
    data class ChangeCommentSortOption(val sortOption: CommentSortOption) : PulseScreenAction
    data class LoadMoreComments(
        val shortId: String,
        val sortOption: CommentSortOption,
        val lastComment: ShortComment
    ) : PulseScreenAction

    data class CommentInputChanged(val text: String) : PulseScreenAction
    data class ReplyToCommentClick(val comment: ShortComment) : PulseScreenAction
    data object CancelReplyClick : PulseScreenAction
    data class SubmitCommentClick(
        val shortVideo: ShortVideo,
        val text: String,
        val replyingToComment: ShortComment? = null
    ) : PulseScreenAction

    data class ToggleCommentLikeClick(
        val shortId: String,
        val comment: ShortComment,
        val currentlyLiked: Boolean
    ) : PulseScreenAction

    data class ToggleRepliesExpandedClick(
        val shortId: String,
        val parentCommentId: String,
        val currentlyExpanded: Boolean
    ) : PulseScreenAction

    data class RequestDeleteCommentClick(val comment: ShortComment) : PulseScreenAction
    data object DismissDeleteCommentDialog : PulseScreenAction
    data class ConfirmDeleteCommentClick(
        val shortId: String,
        val comment: ShortComment
    ) : PulseScreenAction

    data class RecordWatchProgress(val shortVideo: ShortVideo, val watchedMs: Long) :
        PulseScreenAction

    data object LoadMoreFeed : PulseScreenAction
    data class PrecacheUpcomingShorts(val videoUrls: List<String>) : PulseScreenAction
    data object FlushPendingUpdates : PulseScreenAction

    data class ShortViewed(val shortVideo: ShortVideo, val watchedMs: Long) : PulseScreenAction

    data class ToggleFollowAuthorClick(
        val authorUid: String,
        val currentlyFollowing: Boolean
    ) : PulseScreenAction

    data class TogglePinCommentClick(
        val shortVideo: ShortVideo,
        val comment: ShortComment,
        val shouldPin: Boolean
    ) : PulseScreenAction

    data class LoadMoreRepliesClick(
        val shortId: String,
        val parentCommentId: String,
        val lastCreatedAt: Long?
    ) : PulseScreenAction
}

sealed interface PulseScreenEffect {
    data class ShowSnackbar(val message: String) : PulseScreenEffect
}

@OptIn(UnstableApi::class)
sealed interface PulseScreenResult {
    data class CacheFactoryReady(val factory: CacheDataSource.Factory) : PulseScreenResult
    data object FeedLoading : PulseScreenResult
    data object FeedRefreshing : PulseScreenResult
    data class FeedLoaded(
        val shorts: List<ShortVideo>,
        val likedShortIds: Set<String>,
        val repostedShortIds: Set<String>
    ) : PulseScreenResult

    data class FeedError(val message: String) : PulseScreenResult
    data object NavigateToSearch : PulseScreenResult
    data class NavigateToUser(val targetUid: String, val isCurrentUser: Boolean) : PulseScreenResult
    data object MuteToggled : PulseScreenResult
    data class ShortHidden(val shortId: String) : PulseScreenResult
    data class LikeUpdated(
        val shortId: String,
        val isLiked: Boolean,
        val deltaCount: Long
    ) : PulseScreenResult

    data class RepostUpdated(
        val shortId: String,
        val isReposted: Boolean,
        val deltaCount: Long
    ) : PulseScreenResult

    data class CommentsSheetOpened(
        val shortVideo: ShortVideo,
        val sortOption: CommentSortOption = CommentSortOption.MOST_POPULAR
    ) : PulseScreenResult

    data object CommentsSheetDismissed : PulseScreenResult
    data class CommentSortOptionChanged(val sortOption: CommentSortOption) : PulseScreenResult
    data class CommentsUpdated(
        val comments: List<ShortComment>,
        val likedCommentIds: Set<String> = emptySet()
    ) : PulseScreenResult

    data object CommentsLoadingMore : PulseScreenResult
    data class CommentsPageLoaded(
        val newComments: List<ShortComment>,
        val likedCommentIds: Set<String> = emptySet(),
        val hasMore: Boolean
    ) : PulseScreenResult

    data class CommentInputUpdated(val text: String) : PulseScreenResult
    data class ReplyingToCommentChanged(val comment: ShortComment?) : PulseScreenResult
    data object CommentSubmitting : PulseScreenResult
    data class CommentSubmitted(
        val shortId: String,
        val createdComment: ShortComment
    ) : PulseScreenResult

    data class CommentSubmitError(val message: String) : PulseScreenResult
    data class CommentLikeUpdated(
        val commentId: String,
        val parentCommentId: String?,
        val isLiked: Boolean,
        val deltaCount: Long
    ) : PulseScreenResult

    data class CommentRepliesLoading(val parentCommentId: String) : PulseScreenResult
    data class CommentRepliesLoaded(
        val parentCommentId: String,
        val replies: List<ShortComment>,
        val likedCommentIds: Set<String>,
        val hasMore: Boolean
    ) : PulseScreenResult

    data class CommentRepliesLoadingMore(val parentCommentId: String) : PulseScreenResult
    data class CommentRepliesPageLoaded(
        val parentCommentId: String,
        val newReplies: List<ShortComment>,
        val likedCommentIds: Set<String>,
        val hasMore: Boolean
    ) : PulseScreenResult

    data class CommentRepliesVisibilityChanged(
        val parentCommentId: String,
        val isExpanded: Boolean
    ) : PulseScreenResult

    data class DeleteCommentConfirmationRequested(val comment: ShortComment?) : PulseScreenResult
    data class CommentDeleting(val commentId: String) : PulseScreenResult
    data class CommentDeleted(
        val shortId: String,
        val comment: ShortComment,
        val deletedCount: Int
    ) : PulseScreenResult

    data class CommentDeleteError(
        val commentId: String,
        val message: String
    ) : PulseScreenResult

    data class FollowUpdated(
        val targetUid: String,
        val isFollowing: Boolean
    ) : PulseScreenResult

    data class CurrentUserReady(val uid: String) : PulseScreenResult

    data class FollowingSetSynced(val followingUserIds: Set<String>) : PulseScreenResult
    data class FollowerSetSynced(val followerUserIds: Set<String>) : PulseScreenResult

    data class CommentPinUpdated(
        val shortId: String,
        val commentId: String,
        val isPinned: Boolean
    ) : PulseScreenResult

    data class CommentPinError(val message: String) : PulseScreenResult

    data object FeedLoadingMore : PulseScreenResult
    data class FeedMoreLoaded(
        val shorts: List<ShortVideo>,
        val likedShortIds: Set<String>,
        val repostedShortIds: Set<String>,
        val hasMore: Boolean
    ) : PulseScreenResult
}