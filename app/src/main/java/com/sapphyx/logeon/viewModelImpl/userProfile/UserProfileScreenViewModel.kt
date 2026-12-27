package com.sapphyx.logeon.viewModelImpl.userProfile

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.ui.composable.components.ProfileMediaTab
import com.sapphyx.logeon.ui.model.ProfileShortItem
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@OptIn(UnstableApi::class)
@HiltViewModel
class UserProfileScreenViewModel @Inject constructor(
    interactor: UserProfileScreenInteractor,
    private val navigationManager: NavigationManager
) : BaseViewModel<UserProfileScreenState, UserProfileScreenAction, UserProfileScreenEffect, UserProfileScreenResult>(
    interactor = interactor,
    initialUiState = interactor.createInitialState()
) {

    override suspend fun handleResult(
        previousState: UserProfileScreenState,
        result: UserProfileScreenResult
    ): UserProfileScreenState {
        return when (result) {
            is UserProfileScreenResult.CacheFactoryReady ->
                previousState.copy(cacheDataSourceFactory = result.factory)

            is UserProfileScreenResult.CurrentUserReady ->
                previousState.copy(currentUid = result.uid)

            is UserProfileScreenResult.ProfileLoading ->
                previousState.copy(
                    isLoading = previousState.profile == null,
                    loadError = null
                )

            is UserProfileScreenResult.ProfileLoaded ->
                previousState.copy(
                    isLoading = false,
                    loadError = null,
                    profile = result.profile,
                    age = result.profile.calculateAge()
                )

            is UserProfileScreenResult.ProfileError ->
                previousState.copy(
                    isLoading = false,
                    profile = previousState.profile?.takeIf { it.username.isNotBlank() },
                    loadError = result.message
                )

            is UserProfileScreenResult.ShortsLoading ->
                previousState.copy(isShortsLoading = true, shortsLoadError = null)

            is UserProfileScreenResult.ShortsLoaded -> {
                val liveIds = result.items.mapTo(mutableSetOf()) { it.shortVideo.shortId }
                val olderLoaded =
                    previousState.userShorts.filterNot { it.shortVideo.shortId in liveIds }
                val mergedShorts = result.items + olderLoaded
                val hasMore = if (previousState.userShorts.isEmpty()) {
                    result.items.size >= VideoRepository.PROFILE_SHORTS_PAGE_SIZE.toInt()
                } else {
                    previousState.hasMoreShorts
                }
                previousState.copy(
                    isShortsLoading = false,
                    shortsLoadError = null,
                    userShorts = mergedShorts,
                    hasMoreShorts = hasMore,
                    likedShortIds = previousState.likedShortIds + result.likedShortIds,
                    repostedShortIds = previousState.repostedShortIds + result.repostedShortIds,
                    activeShort = previousState.activeShort?.let { current ->
                        mergedShorts.find { it.shortVideo.shortId == current.shortId }?.shortVideo
                            ?: current
                    }
                )
            }

            is UserProfileScreenResult.ShortsLoadingMore -> previousState.copy(
                isLoadingMoreShorts = true
            )

            is UserProfileScreenResult.ShortsPageLoaded -> previousState.copy(
                isLoadingMoreShorts = false,
                userShorts = (previousState.userShorts + result.newShortItems)
                    .distinctBy { it.shortVideo.shortId },
                likedShortIds = previousState.likedShortIds + result.likedShortIds,
                repostedShortIds = previousState.repostedShortIds + result.repostedShortIds,
                hasMoreShorts = result.hasMore
            )

            is UserProfileScreenResult.ShortsError ->
                previousState.copy(
                    isShortsLoading = false,
                    shortsLoadError = result.message
                )

            is UserProfileScreenResult.RepostsLoading ->
                previousState.copy(isRepostsLoading = true, repostsLoadError = null)

            is UserProfileScreenResult.RepostsLoaded -> {
                val liveIds = result.items.mapTo(mutableSetOf()) { it.shortVideo.shortId }
                val olderLoaded =
                    previousState.repostedShorts.filterNot { it.shortVideo.shortId in liveIds }
                val mergedReposts = result.items + olderLoaded
                val hasMore = if (previousState.repostedShorts.isEmpty()) {
                    result.items.size >= VideoRepository.PROFILE_SHORTS_PAGE_SIZE.toInt()
                } else {
                    previousState.hasMoreReposts
                }
                previousState.copy(
                    isRepostsLoading = false,
                    repostsLoadError = null,
                    repostedShorts = mergedReposts,
                    hasMoreReposts = hasMore,
                    repostsNextCursor = if (previousState.repostedShorts.isEmpty()) null else previousState.repostsNextCursor,
                    likedShortIds = previousState.likedShortIds + result.likedShortIds,
                    repostedShortIds = previousState.repostedShortIds + result.repostedShortIds,
                    activeShort = previousState.activeShort?.let { current ->
                        mergedReposts.find { it.shortVideo.shortId == current.shortId }?.shortVideo
                            ?: current
                    }
                )
            }

            is UserProfileScreenResult.RepostsLoadingMore -> previousState.copy(
                isLoadingMoreReposts = true
            )

            is UserProfileScreenResult.RepostsPageLoaded -> previousState.copy(
                isLoadingMoreReposts = false,
                repostedShorts = (previousState.repostedShorts + result.newRepostItems)
                    .distinctBy { it.shortVideo.shortId },
                likedShortIds = previousState.likedShortIds + result.likedShortIds,
                repostedShortIds = previousState.repostedShortIds + result.repostedShortIds,
                repostsNextCursor = result.lastRepostedAt ?: previousState.repostsNextCursor,
                hasMoreReposts = result.hasMore
            )

            is UserProfileScreenResult.RepostsError ->
                previousState.copy(
                    isRepostsLoading = false,
                    repostsLoadError = result.message
                )

            is UserProfileScreenResult.MediaTabSelected ->
                previousState.copy(selectedMediaTab = result.tab)

            is UserProfileScreenResult.ShortPlayerOpened ->
                previousState.copy(
                    activeShort = result.shortVideo,
                    isCommentsSheetOpen = false,
                    commentSortOption = CommentSortOption.MOST_POPULAR,
                    comments = emptyList(),
                    likedCommentIds = emptySet(),
                    repliesByParentId = emptyMap(),
                    expandedReplyParentIds = emptySet(),
                    loadingRepliesParentIds = emptySet(),
                    replyingToComment = null,
                    deletingCommentIds = emptySet(),
                    commentPendingDeletion = null,
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = INPUT_COMMENT_EMPTY_STRING,
                    isSubmittingComment = false,
                    hasMoreRepliesByParentId = emptyMap(),
                    loadingMoreRepliesParentIds = emptySet(),
                    replyNextCursorByParentId = emptyMap(),
                    previewShort = null,
                )

            is UserProfileScreenResult.ShortPlayerClosed ->
                previousState.copy(
                    activeShort = null,
                    isCommentsSheetOpen = false,
                    comments = emptyList(),
                    likedCommentIds = emptySet(),
                    repliesByParentId = emptyMap(),
                    expandedReplyParentIds = emptySet(),
                    loadingRepliesParentIds = emptySet(),
                    replyingToComment = null,
                    deletingCommentIds = emptySet(),
                    commentPendingDeletion = null,
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = INPUT_COMMENT_EMPTY_STRING,
                    isSubmittingComment = false,
                    hasMoreRepliesByParentId = emptyMap(),
                    loadingMoreRepliesParentIds = emptySet(),
                    replyNextCursorByParentId = emptyMap(),
                )

            is UserProfileScreenResult.LikeUpdated -> {
                val updatedLiked = if (result.isLiked) {
                    previousState.likedShortIds + result.shortId
                } else {
                    previousState.likedShortIds - result.shortId
                }
                val updateShortList: (List<ProfileShortItem>) -> List<ProfileShortItem> = { list ->
                    list.map { item ->
                        if (item.shortVideo.shortId == result.shortId) {
                            item.copy(
                                shortVideo = item.shortVideo.copy(
                                    likeCount = (item.shortVideo.likeCount + result.deltaCount)
                                        .coerceAtLeast(0L)
                                )
                            )
                        } else {
                            item
                        }
                    }
                }
                val updatedActive = previousState.activeShort?.let { active ->
                    if (active.shortId == result.shortId) {
                        active.copy(
                            likeCount = (active.likeCount + result.deltaCount).coerceAtLeast(0L)
                        )
                    } else {
                        active
                    }
                }
                previousState.copy(
                    likedShortIds = updatedLiked,
                    userShorts = updateShortList(previousState.userShorts),
                    repostedShorts = updateShortList(previousState.repostedShorts),
                    activeShort = updatedActive
                )
            }

            is UserProfileScreenResult.RepostUpdated -> {
                val updatedRepostedIds = if (result.isReposted) {
                    previousState.repostedShortIds + result.shortId
                } else {
                    previousState.repostedShortIds - result.shortId
                }
                val applyDelta: (List<ProfileShortItem>) -> List<ProfileShortItem> = { list ->
                    list.map { item ->
                        if (item.shortVideo.shortId == result.shortId) {
                            item.copy(
                                shortVideo = item.shortVideo.copy(
                                    repostCount = (item.shortVideo.repostCount + result.deltaCount)
                                        .coerceAtLeast(0L)
                                )
                            )
                        } else {
                            item
                        }
                    }
                }
                val updatedUserShorts = applyDelta(previousState.userShorts)
                val updatedActive = previousState.activeShort?.let { active ->
                    if (active.shortId == result.shortId) {
                        active.copy(
                            repostCount = (active.repostCount + result.deltaCount).coerceAtLeast(0L)
                        )
                    } else {
                        active
                    }
                }
                val isViewingOwnProfile = previousState.currentUid.isNotBlank() &&
                        previousState.profile?.uid == previousState.currentUid
                val updatedRepostedShorts = if (isViewingOwnProfile) {
                    if (result.isReposted) {
                        val existing = applyDelta(previousState.repostedShorts)
                        if (existing.any { it.shortVideo.shortId == result.shortId }) {
                            existing
                        } else {
                            val candidate =
                                updatedUserShorts.find { it.shortVideo.shortId == result.shortId }
                                    ?: updatedActive?.takeIf { it.shortId == result.shortId }?.let {
                                        ProfileShortItem(shortVideo = it, formattedDuration = "")
                                    }
                            if (candidate != null) listOf(candidate) + existing else existing
                        }
                    } else {
                        previousState.repostedShorts.filterNot { it.shortVideo.shortId == result.shortId }
                    }
                } else {
                    applyDelta(previousState.repostedShorts)
                }
                previousState.copy(
                    repostedShortIds = updatedRepostedIds,
                    userShorts = updatedUserShorts,
                    repostedShorts = updatedRepostedShorts,
                    activeShort = updatedActive
                )
            }

            is UserProfileScreenResult.CommentsSheetOpened ->
                previousState.copy(
                    isCommentsSheetOpen = true,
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
                    commentInput = INPUT_COMMENT_EMPTY_STRING,
                    isSubmittingComment = false,
                    hasMoreRepliesByParentId = emptyMap(),
                    loadingMoreRepliesParentIds = emptySet(),
                    replyNextCursorByParentId = emptyMap(),
                )

            is UserProfileScreenResult.CommentsSheetDismissed ->
                previousState.copy(
                    isCommentsSheetOpen = false,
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
                    commentInput = INPUT_COMMENT_EMPTY_STRING,
                    isSubmittingComment = false,
                    hasMoreRepliesByParentId = emptyMap(),
                    loadingMoreRepliesParentIds = emptySet(),
                    replyNextCursorByParentId = emptyMap(),
                )

            is UserProfileScreenResult.CommentSortOptionChanged -> {
                val preSortedComments = previousState.comments.sortedFor(result.sortOption)
                previousState.copy(
                    commentSortOption = result.sortOption,
                    comments = preSortedComments,
                    isCommentsLoading = preSortedComments.isEmpty(),
                    hasMoreComments = preSortedComments.size >= VideoRepository.COMMENTS_PAGE_SIZE,
                    isLoadingMoreComments = false
                )
            }

            is UserProfileScreenResult.CommentsUpdated -> {
                val activeId = previousState.activeShort?.shortId
                val mergedComments = if (previousState.comments.size > result.comments.size) {
                    (result.comments + previousState.comments)
                        .distinctBy { it.commentId }
                        .sortedFor(previousState.commentSortOption)
                } else {
                    result.comments
                }
                val liveCount = mergedComments.size.toLong()
                val targetCount = maxOf(previousState.commentsSheetBaseCount, liveCount)
                val updateCommentCount: (List<ProfileShortItem>) -> List<ProfileShortItem> =
                    { list ->
                        if (activeId != null) {
                            list.map { item ->
                                if (item.shortVideo.shortId == activeId) {
                                    item.copy(shortVideo = item.shortVideo.copy(commentCount = targetCount))
                                } else {
                                    item
                                }
                            }
                        } else {
                            list
                        }
                    }
                val updatedActive = previousState.activeShort?.copy(commentCount = targetCount)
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
                    userShorts = updateCommentCount(previousState.userShorts),
                    repostedShorts = updateCommentCount(previousState.repostedShorts),
                    activeShort = updatedActive
                )
            }

            is UserProfileScreenResult.CommentsLoadingMore ->
                previousState.copy(isLoadingMoreComments = true)

            is UserProfileScreenResult.CommentsPageLoaded ->
                previousState.copy(
                    comments = (previousState.comments + result.newComments).distinctBy { it.commentId },
                    likedCommentIds = previousState.likedCommentIds + result.likedCommentIds,
                    isLoadingMoreComments = false,
                    hasMoreComments = result.hasMore
                )

            is UserProfileScreenResult.CommentInputUpdated ->
                previousState.copy(
                    commentInput = result.text.take(VideoRepository.MAX_COMMENT_LENGTH)
                )

            is UserProfileScreenResult.ReplyingToCommentChanged ->
                previousState.copy(replyingToComment = result.comment)

            is UserProfileScreenResult.CommentSubmitting ->
                previousState.copy(isSubmittingComment = true)

            is UserProfileScreenResult.CommentSubmitted -> {
                val newBase = previousState.commentsSheetBaseCount + 1L
                val liveCount = previousState.comments.size.toLong()
                val targetCount = maxOf(newBase, liveCount)
                val updateCommentCount: (List<ProfileShortItem>) -> List<ProfileShortItem> =
                    { list ->
                        list.map { item ->
                            if (item.shortVideo.shortId == result.shortId) {
                                item.copy(shortVideo = item.shortVideo.copy(commentCount = targetCount))
                            } else {
                                item
                            }
                        }
                    }
                val updatedActive = previousState.activeShort?.let { active ->
                    if (active.shortId == result.shortId) {
                        active.copy(commentCount = targetCount)
                    } else {
                        active
                    }
                }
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
                    commentInput = INPUT_COMMENT_EMPTY_STRING,
                    replyingToComment = null,
                    isSubmittingComment = false,
                    commentsSheetBaseCount = newBase,
                    repliesByParentId = updatedRepliesMap,
                    expandedReplyParentIds = updatedExpandedParents,
                    userShorts = updateCommentCount(previousState.userShorts),
                    repostedShorts = updateCommentCount(previousState.repostedShorts),
                    activeShort = updatedActive,
                    hasMoreRepliesByParentId = updatedHasMoreRepliesMap,
                )
            }

            is UserProfileScreenResult.CommentSubmitError -> {
                emitEffect(UserProfileScreenEffect.ShowSnackbar(result.message))
                previousState.copy(isSubmittingComment = false)
            }

            is UserProfileScreenResult.CommentLikeUpdated -> {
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
                                likeCount = (item.likeCount + result.deltaCount).coerceAtLeast(0L)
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
                                likeCount = (reply.likeCount + result.deltaCount).coerceAtLeast(0L)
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

            is UserProfileScreenResult.CommentRepliesLoading ->
                previousState.copy(
                    loadingRepliesParentIds = previousState.loadingRepliesParentIds + result.parentCommentId
                )

            is UserProfileScreenResult.CommentRepliesLoaded -> {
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

            is UserProfileScreenResult.CommentRepliesLoadingMore ->
                previousState.copy(
                    loadingMoreRepliesParentIds = previousState.loadingMoreRepliesParentIds + result.parentCommentId
                )

            is UserProfileScreenResult.CommentRepliesPageLoaded -> {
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

            is UserProfileScreenResult.CommentRepliesVisibilityChanged -> {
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

            is UserProfileScreenResult.DeleteCommentConfirmationRequested ->
                previousState.copy(commentPendingDeletion = result.comment)

            is UserProfileScreenResult.CommentDeleting ->
                previousState.copy(
                    commentPendingDeletion = null,
                    deletingCommentIds = previousState.deletingCommentIds + result.commentId
                )

            is UserProfileScreenResult.CommentDeleted -> {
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
                val targetCount = maxOf(newBase, updatedTopComments.size.toLong())
                val updateCommentCount: (List<ProfileShortItem>) -> List<ProfileShortItem> =
                    { list ->
                        list.map { item ->
                            if (item.shortVideo.shortId == result.shortId) {
                                item.copy(shortVideo = item.shortVideo.copy(commentCount = targetCount))
                            } else {
                                item
                            }
                        }
                    }
                val updatedActive = previousState.activeShort?.let { active ->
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
                    userShorts = updateCommentCount(previousState.userShorts),
                    repostedShorts = updateCommentCount(previousState.repostedShorts),
                    activeShort = updatedActive,
                    hasMoreRepliesByParentId = updatedHasMoreRepliesMap,
                    replyNextCursorByParentId = updatedReplyCursorMap
                )
            }

            is UserProfileScreenResult.CommentDeleteError -> {
                emitEffect(UserProfileScreenEffect.ShowSnackbar(result.message))
                previousState.copy(
                    deletingCommentIds = previousState.deletingCommentIds - result.commentId
                )
            }

            is UserProfileScreenResult.NavigateBack -> {
                navigationManager.navigateBack()
                previousState
            }

            is UserProfileScreenResult.FollowStatusUpdated ->
                previousState.copy(isFollowing = result.isFollowing)

            is UserProfileScreenResult.FollowUpdating ->
                previousState.copy(isFollowUpdating = true)

            is UserProfileScreenResult.FollowToggleCompleted ->
                previousState.copy(
                    isFollowing = result.isFollowing,
                    isFollowUpdating = false
                )

            is UserProfileScreenResult.FollowToggleError -> {
                emitEffect(UserProfileScreenEffect.ShowSnackbar(result.message))
                previousState.copy(isFollowUpdating = false)
            }

            is UserProfileScreenResult.ShortViewRecorded -> {
                val incrementViews: (List<ProfileShortItem>) -> List<ProfileShortItem> = { list ->
                    list.map { item ->
                        if (item.shortVideo.shortId == result.shortId) {
                            item.copy(
                                shortVideo = item.shortVideo.copy(
                                    viewCount = item.shortVideo.viewCount + 1L
                                )
                            )
                        } else {
                            item
                        }
                    }
                }
                previousState.copy(
                    userShorts = incrementViews(previousState.userShorts),
                    repostedShorts = incrementViews(previousState.repostedShorts),
                    activeShort = previousState.activeShort?.let { active ->
                        if (active.shortId == result.shortId) {
                            active.copy(viewCount = active.viewCount + 1L)
                        } else {
                            active
                        }
                    }
                )
            }

            is UserProfileScreenResult.FollowerStatusUpdated ->
                previousState.copy(isFollower = result.isFollower)

            is UserProfileScreenResult.NavigateToFollowingList -> {
                navigationManager.navigate(
                    ParameterizedDestination.FollowList(
                        uid = result.uid,
                        initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWING
                    )
                )
                previousState
            }

            is UserProfileScreenResult.NavigateToFollowerList -> {
                navigationManager.navigate(
                    ParameterizedDestination.FollowList(
                        uid = result.uid,
                        initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
                    )
                )
                previousState
            }

            is UserProfileScreenResult.CommentPinUpdated -> {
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

            is UserProfileScreenResult.CommentPinError -> {
                emitEffect(UserProfileScreenEffect.ShowSnackbar(result.message))
                previousState
            }

            is UserProfileScreenResult.ShortPreviewOpened -> previousState.copy(
                previewShort = result.shortVideo
            )

            is UserProfileScreenResult.ShortPreviewClosed -> previousState.copy(
                previewShort = null
            )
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
        const val INPUT_COMMENT_EMPTY_STRING = ""
    }
}

@OptIn(UnstableApi::class)
data class UserProfileScreenState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val profile: UserProfile? = null,
    val age: Int? = null,
    val userShorts: List<ProfileShortItem> = emptyList(),
    val likedShortIds: Set<String> = emptySet(),
    val isShortsLoading: Boolean = true,
    val shortsLoadError: String? = null,
    val repostedShorts: List<ProfileShortItem> = emptyList(),
    val repostedShortIds: Set<String> = emptySet(),
    val isRepostsLoading: Boolean = true,
    val repostsLoadError: String? = null,
    val selectedMediaTab: ProfileMediaTab = ProfileMediaTab.SHORTS,
    val activeShort: ShortVideo? = null,
    val isCommentsSheetOpen: Boolean = false,
    val commentSortOption: CommentSortOption = CommentSortOption.MOST_POPULAR,
    val comments: List<ShortComment> = emptyList(),
    val likedCommentIds: Set<String> = emptySet(),
    val repliesByParentId: Map<String, List<ShortComment>> = emptyMap(),
    val expandedReplyParentIds: Set<String> = emptySet(),
    val loadingRepliesParentIds: Set<String> = emptySet(),
    val hasMoreRepliesByParentId: Map<String, Boolean> = emptyMap(),
    val loadingMoreRepliesParentIds: Set<String> = emptySet(),
    val replyingToComment: ShortComment? = null,
    val deletingCommentIds: Set<String> = emptySet(),
    val commentPendingDeletion: ShortComment? = null,
    val isCommentsLoading: Boolean = false,
    val hasMoreComments: Boolean = false,
    val isLoadingMoreComments: Boolean = false,
    val commentInput: String = "",
    val isSubmittingComment: Boolean = false,
    val commentsSheetBaseCount: Long = 0L,
    val currentUid: String = "",
    val cacheDataSourceFactory: CacheDataSource.Factory? = null,
    val isFollowing: Boolean = false,
    val isFollowUpdating: Boolean = false,
    val isFollower: Boolean = false,
    val hasMoreShorts: Boolean = false,
    val isLoadingMoreShorts: Boolean = false,
    val hasMoreReposts: Boolean = false,
    val isLoadingMoreReposts: Boolean = false,
    val repostsNextCursor: Long? = null,
    val replyNextCursorByParentId: Map<String, Long> = emptyMap(),
    val previewShort: ShortVideo? = null,
)

sealed interface UserProfileScreenAction {
    data object BackClick : UserProfileScreenAction
    data class SelectMediaTab(val tab: ProfileMediaTab) : UserProfileScreenAction
    data class ShortClicked(val shortVideo: ShortVideo) : UserProfileScreenAction
    data object CloseShortPlayerClick : UserProfileScreenAction
    data class ToggleLikeClick(val shortVideo: ShortVideo, val currentlyLiked: Boolean) :
        UserProfileScreenAction

    data class ToggleRepostClick(val shortVideo: ShortVideo, val currentlyReposted: Boolean) :
        UserProfileScreenAction

    data class OpenCommentsClick(val shortVideo: ShortVideo) : UserProfileScreenAction
    data object DismissCommentsClick : UserProfileScreenAction
    data class ChangeCommentSortOption(val sortOption: CommentSortOption) : UserProfileScreenAction
    data class LoadMoreComments(
        val shortId: String,
        val sortOption: CommentSortOption,
        val lastComment: ShortComment
    ) : UserProfileScreenAction

    data class CommentInputChanged(val text: String) : UserProfileScreenAction
    data class ReplyToCommentClick(val comment: ShortComment) : UserProfileScreenAction
    data object CancelReplyClick : UserProfileScreenAction
    data class SubmitCommentClick(
        val shortVideo: ShortVideo,
        val text: String,
        val replyingToComment: ShortComment? = null
    ) : UserProfileScreenAction

    data class ToggleCommentLikeClick(
        val shortId: String,
        val comment: ShortComment,
        val currentlyLiked: Boolean
    ) : UserProfileScreenAction

    data class ToggleRepliesExpandedClick(
        val shortId: String,
        val parentCommentId: String,
        val currentlyExpanded: Boolean
    ) : UserProfileScreenAction

    data class RequestDeleteCommentClick(val comment: ShortComment) : UserProfileScreenAction
    data object DismissDeleteCommentDialog : UserProfileScreenAction
    data class ConfirmDeleteCommentClick(
        val shortId: String,
        val comment: ShortComment
    ) : UserProfileScreenAction

    data class RecordWatchProgress(val shortVideo: ShortVideo, val watchedMs: Long) :
        UserProfileScreenAction

    data object ToggleFollowClick : UserProfileScreenAction
    data class ShortViewed(val shortVideo: ShortVideo, val watchedMs: Long) :
        UserProfileScreenAction

    data object FollowingClick : UserProfileScreenAction
    data object FollowersClick : UserProfileScreenAction

    data class TogglePinCommentClick(
        val shortVideo: ShortVideo,
        val comment: ShortComment,
        val shouldPin: Boolean
    ) : UserProfileScreenAction

    data class LoadMoreShorts(val lastCreatedAt: Long) : UserProfileScreenAction
    data class LoadMoreReposts(val lastRepostedAt: Long?) : UserProfileScreenAction

    data class PrecacheUpcomingShorts(val videoUrls: List<String>) : UserProfileScreenAction
    data object FlushPendingUpdates : UserProfileScreenAction

    data class LoadMoreRepliesClick(
        val shortId: String,
        val parentCommentId: String,
        val lastCreatedAt: Long?
    ) : UserProfileScreenAction

    data class ShortLongClicked(val shortVideo: ShortVideo) : UserProfileScreenAction
    data object DismissShortPreviewClick : UserProfileScreenAction
}

sealed interface UserProfileScreenEffect {
    data class ShowSnackbar(val message: String) : UserProfileScreenEffect
}

@OptIn(UnstableApi::class)
sealed interface UserProfileScreenResult {
    data class CacheFactoryReady(val factory: CacheDataSource.Factory) : UserProfileScreenResult
    data class CurrentUserReady(val uid: String) : UserProfileScreenResult
    data object ProfileLoading : UserProfileScreenResult
    data class ProfileLoaded(val profile: UserProfile) : UserProfileScreenResult
    data class ProfileError(val message: String) : UserProfileScreenResult
    data object ShortsLoading : UserProfileScreenResult
    data class ShortsLoaded(
        val items: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet(),
        val repostedShortIds: Set<String> = emptySet()
    ) : UserProfileScreenResult

    data class ShortsError(val message: String) : UserProfileScreenResult
    data object RepostsLoading : UserProfileScreenResult
    data class RepostsLoaded(
        val items: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet(),
        val repostedShortIds: Set<String> = emptySet()
    ) : UserProfileScreenResult

    data class RepostsError(val message: String) : UserProfileScreenResult
    data class MediaTabSelected(val tab: ProfileMediaTab) : UserProfileScreenResult
    data class ShortPlayerOpened(val shortVideo: ShortVideo) : UserProfileScreenResult
    data object ShortPlayerClosed : UserProfileScreenResult
    data class LikeUpdated(
        val shortId: String,
        val isLiked: Boolean,
        val deltaCount: Long
    ) : UserProfileScreenResult

    data class RepostUpdated(
        val shortId: String,
        val isReposted: Boolean,
        val deltaCount: Long
    ) : UserProfileScreenResult

    data class CommentsSheetOpened(
        val shortVideo: ShortVideo,
        val sortOption: CommentSortOption = CommentSortOption.MOST_POPULAR
    ) : UserProfileScreenResult

    data object CommentsSheetDismissed : UserProfileScreenResult
    data class CommentSortOptionChanged(val sortOption: CommentSortOption) : UserProfileScreenResult
    data class CommentsUpdated(
        val comments: List<ShortComment>,
        val likedCommentIds: Set<String> = emptySet()
    ) : UserProfileScreenResult

    data class CommentInputUpdated(val text: String) : UserProfileScreenResult
    data class ReplyingToCommentChanged(val comment: ShortComment?) : UserProfileScreenResult
    data object CommentSubmitting : UserProfileScreenResult
    data class CommentSubmitted(
        val shortId: String,
        val createdComment: ShortComment
    ) : UserProfileScreenResult

    data class CommentSubmitError(val message: String) : UserProfileScreenResult
    data class CommentLikeUpdated(
        val commentId: String,
        val parentCommentId: String?,
        val isLiked: Boolean,
        val deltaCount: Long
    ) : UserProfileScreenResult

    data class CommentRepliesLoading(val parentCommentId: String) : UserProfileScreenResult

    data class CommentRepliesVisibilityChanged(
        val parentCommentId: String,
        val isExpanded: Boolean
    ) : UserProfileScreenResult

    data class DeleteCommentConfirmationRequested(val comment: ShortComment?) :
        UserProfileScreenResult

    data class CommentDeleting(val commentId: String) : UserProfileScreenResult
    data class CommentDeleted(
        val shortId: String,
        val comment: ShortComment,
        val deletedCount: Int
    ) : UserProfileScreenResult

    data class CommentDeleteError(
        val commentId: String,
        val message: String
    ) : UserProfileScreenResult

    data object CommentsLoadingMore : UserProfileScreenResult
    data class CommentsPageLoaded(
        val newComments: List<ShortComment>,
        val likedCommentIds: Set<String> = emptySet(),
        val hasMore: Boolean
    ) : UserProfileScreenResult

    data class FollowStatusUpdated(val isFollowing: Boolean) : UserProfileScreenResult
    data object FollowUpdating : UserProfileScreenResult
    data class FollowToggleCompleted(val isFollowing: Boolean) : UserProfileScreenResult
    data class FollowToggleError(val message: String) : UserProfileScreenResult
    data class ShortViewRecorded(val shortId: String) : UserProfileScreenResult
    data object NavigateBack : UserProfileScreenResult
    data class NavigateToFollowingList(val uid: String) : UserProfileScreenResult
    data class NavigateToFollowerList(val uid: String) : UserProfileScreenResult
    data class FollowerStatusUpdated(val isFollower: Boolean) : UserProfileScreenResult
    data class CommentPinUpdated(
        val commentId: String,
        val isPinned: Boolean
    ) : UserProfileScreenResult

    data class CommentPinError(val message: String) : UserProfileScreenResult

    data object ShortsLoadingMore : UserProfileScreenResult
    data class ShortsPageLoaded(
        val newShortItems: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet(),
        val repostedShortIds: Set<String> = emptySet(),
        val hasMore: Boolean
    ) : UserProfileScreenResult

    data object RepostsLoadingMore : UserProfileScreenResult
    data class RepostsPageLoaded(
        val newRepostItems: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet(),
        val repostedShortIds: Set<String> = emptySet(),
        val lastRepostedAt: Long?,
        val hasMore: Boolean
    ) : UserProfileScreenResult

    data class CommentRepliesLoaded(
        val parentCommentId: String,
        val replies: List<ShortComment>,
        val likedCommentIds: Set<String>,
        val hasMore: Boolean
    ) : UserProfileScreenResult

    data class CommentRepliesLoadingMore(val parentCommentId: String) : UserProfileScreenResult
    data class CommentRepliesPageLoaded(
        val parentCommentId: String,
        val newReplies: List<ShortComment>,
        val likedCommentIds: Set<String>,
        val hasMore: Boolean
    ) : UserProfileScreenResult

    data class ShortPreviewOpened(val shortVideo: ShortVideo) : UserProfileScreenResult
    data object ShortPreviewClosed : UserProfileScreenResult
}