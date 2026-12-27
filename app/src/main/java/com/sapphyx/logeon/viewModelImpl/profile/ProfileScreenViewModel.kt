package com.sapphyx.logeon.viewModelImpl.profile

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.data.repository.util.user.BioValidationResult
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.ui.composable.components.ProfileMediaTab
import com.sapphyx.logeon.ui.model.ProfileShortItem
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@UnstableApi
@HiltViewModel
class ProfileScreenViewModel @Inject constructor(
    private val navigationManager: NavigationManager,
    interactor: ProfileScreenInteractor
) : BaseViewModel<ProfileScreenState, ProfileScreenAction, ProfileScreenEffect, ProfileScreenResult>(
    initialUiState = interactor.createInitialState(),
    interactor = interactor
) {

    override suspend fun handleResult(
        previousState: ProfileScreenState,
        result: ProfileScreenResult
    ): ProfileScreenState {
        return when (result) {
            is ProfileScreenResult.VideoCacheReady -> previousState.copy(
                cacheDataSourceFactory = result.cacheDataSourceFactory
            )

            is ProfileScreenResult.CurrentUserReady -> previousState.copy(
                currentUid = result.uid
            )

            is ProfileScreenResult.Loading -> previousState.copy(
                isLoading = previousState.profile == null,
                loadError = null
            )

            is ProfileScreenResult.ProfileLoaded -> previousState.copy(
                isLoading = false,
                loadError = null,
                profile = result.profile,
                age = result.age
            )

            is ProfileScreenResult.LoadError -> previousState.copy(
                isLoading = false,
                loadError = result.message
            )

            is ProfileScreenResult.ShortsLoading -> previousState.copy(
                isShortsLoading = true,
                shortsLoadError = null
            )

            is ProfileScreenResult.ShortsLoaded -> {
                val liveIds = result.shortItems.mapTo(mutableSetOf()) { it.shortVideo.shortId }
                val olderLoaded =
                    previousState.userShorts.filterNot { it.shortVideo.shortId in liveIds }
                val mergedShorts = result.shortItems + olderLoaded
                val hasMore = if (previousState.userShorts.isEmpty()) {
                    result.shortItems.size >= VideoRepository.PROFILE_SHORTS_PAGE_SIZE.toInt()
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

            is ProfileScreenResult.ShortsLoadingMore -> previousState.copy(
                isLoadingMoreShorts = true
            )

            is ProfileScreenResult.ShortsPageLoaded -> previousState.copy(
                isLoadingMoreShorts = false,
                userShorts = (previousState.userShorts + result.newShortItems)
                    .distinctBy { it.shortVideo.shortId },
                likedShortIds = previousState.likedShortIds + result.likedShortIds,
                repostedShortIds = previousState.repostedShortIds + result.repostedShortIds,
                hasMoreShorts = result.hasMore
            )

            is ProfileScreenResult.ShortsLoadError -> previousState.copy(
                isShortsLoading = false,
                shortsLoadError = result.message
            )

            is ProfileScreenResult.RepostsLoading -> previousState.copy(
                isRepostsLoading = true,
                repostsLoadError = null
            )

            is ProfileScreenResult.RepostsLoaded -> {
                val liveIds = result.repostItems.mapTo(mutableSetOf()) { it.shortVideo.shortId }
                val olderLoaded =
                    previousState.repostedShorts.filterNot { it.shortVideo.shortId in liveIds }
                val mergedReposts = result.repostItems + olderLoaded
                val hasMore = if (previousState.repostedShorts.isEmpty()) {
                    result.repostItems.size >= VideoRepository.PROFILE_SHORTS_PAGE_SIZE.toInt()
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

            is ProfileScreenResult.RepostsLoadingMore -> previousState.copy(
                isLoadingMoreReposts = true
            )

            is ProfileScreenResult.RepostsPageLoaded -> previousState.copy(
                isLoadingMoreReposts = false,
                repostedShorts = (previousState.repostedShorts + result.newRepostItems)
                    .distinctBy { it.shortVideo.shortId },
                likedShortIds = previousState.likedShortIds + result.likedShortIds,
                repostedShortIds = previousState.repostedShortIds + result.repostedShortIds,
                repostsNextCursor = result.lastRepostedAt ?: previousState.repostsNextCursor,
                hasMoreReposts = result.hasMore
            )

            is ProfileScreenResult.RepostsLoadError -> previousState.copy(
                isRepostsLoading = false,
                repostsLoadError = result.message
            )

            is ProfileScreenResult.MediaTabSelected -> previousState.copy(
                selectedMediaTab = result.tab
            )

            is ProfileScreenResult.OpenShortPlayer -> previousState.copy(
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

            is ProfileScreenResult.CloseShortPlayer -> previousState.copy(
                activeShort = null,
                isDeletingShort = false,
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

            is ProfileScreenResult.DeletingShort -> previousState.copy(
                isDeletingShort = true
            )

            is ProfileScreenResult.DeleteShortSuccess -> {
                emitEffect(ProfileScreenEffect.ShowShortDeletedMessage)
                previousState.copy(
                    isDeletingShort = false,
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
                    previewShort = null,
                )
            }

            is ProfileScreenResult.DeleteShortError -> {
                emitEffect(ProfileScreenEffect.ShowErrorMessage(result.message))
                previousState.copy(
                    isDeletingShort = false
                )
            }

            is ProfileScreenResult.LikeUpdated -> {
                val updatedLiked = if (result.isLiked) {
                    previousState.likedShortIds + result.shortId
                } else {
                    previousState.likedShortIds - result.shortId
                }
                val updateItemLike: (ProfileShortItem) -> ProfileShortItem = { item ->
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
                    userShorts = previousState.userShorts.map(updateItemLike),
                    repostedShorts = previousState.repostedShorts.map(updateItemLike),
                    activeShort = updatedActive
                )
            }

            is ProfileScreenResult.RepostUpdated -> {
                val updatedReposted = if (result.isReposted) {
                    previousState.repostedShortIds + result.shortId
                } else {
                    previousState.repostedShortIds - result.shortId
                }
                val updateItemRepost: (ProfileShortItem) -> ProfileShortItem = { item ->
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
                val updatedActive = previousState.activeShort?.let { active ->
                    if (active.shortId == result.shortId) {
                        active.copy(
                            repostCount = (active.repostCount + result.deltaCount).coerceAtLeast(0L)
                        )
                    } else {
                        active
                    }
                }
                previousState.copy(
                    repostedShortIds = updatedReposted,
                    userShorts = previousState.userShorts.map(updateItemRepost),
                    repostedShorts = previousState.repostedShorts.map(updateItemRepost),
                    activeShort = updatedActive
                )
            }

            is ProfileScreenResult.CommentsSheetOpened -> previousState.copy(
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

            is ProfileScreenResult.CommentsSheetDismissed -> previousState.copy(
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

            is ProfileScreenResult.CommentSortOptionChanged -> {
                val preSortedComments = previousState.comments.sortedFor(result.sortOption)
                previousState.copy(
                    commentSortOption = result.sortOption,
                    comments = preSortedComments,
                    isCommentsLoading = preSortedComments.isEmpty(),
                    hasMoreComments = preSortedComments.size >= VideoRepository.COMMENTS_PAGE_SIZE,
                    isLoadingMoreComments = false
                )
            }

            is ProfileScreenResult.CommentsUpdated -> {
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
                val updateCommentCount: (ProfileShortItem) -> ProfileShortItem = { item ->
                    if (activeId != null && item.shortVideo.shortId == activeId) {
                        item.copy(shortVideo = item.shortVideo.copy(commentCount = targetCount))
                    } else {
                        item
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
                    userShorts = previousState.userShorts.map(updateCommentCount),
                    repostedShorts = previousState.repostedShorts.map(updateCommentCount),
                    activeShort = updatedActive
                )
            }

            is ProfileScreenResult.CommentsLoadingMore -> previousState.copy(
                isLoadingMoreComments = true
            )

            is ProfileScreenResult.CommentsPageLoaded -> previousState.copy(
                comments = (previousState.comments + result.newComments).distinctBy { it.commentId },
                likedCommentIds = previousState.likedCommentIds + result.likedCommentIds,
                isLoadingMoreComments = false,
                hasMoreComments = result.hasMore
            )

            is ProfileScreenResult.CommentInputUpdated -> previousState.copy(
                commentInput = result.text.take(VideoRepository.MAX_COMMENT_LENGTH)
            )

            is ProfileScreenResult.ReplyingToCommentChanged -> previousState.copy(
                replyingToComment = result.comment
            )

            is ProfileScreenResult.CommentSubmitting -> previousState.copy(
                isSubmittingComment = true
            )

            is ProfileScreenResult.CommentSubmitted -> {
                val newBase = previousState.commentsSheetBaseCount + 1L
                val liveCount = previousState.comments.size.toLong()
                val targetCount = maxOf(newBase, liveCount)
                val updateCommentCount: (ProfileShortItem) -> ProfileShortItem = { item ->
                    if (item.shortVideo.shortId == result.shortId) {
                        item.copy(shortVideo = item.shortVideo.copy(commentCount = targetCount))
                    } else {
                        item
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
                    userShorts = previousState.userShorts.map(updateCommentCount),
                    repostedShorts = previousState.repostedShorts.map(updateCommentCount),
                    activeShort = updatedActive,
                    hasMoreRepliesByParentId = updatedHasMoreRepliesMap
                )
            }

            is ProfileScreenResult.CommentSubmitError -> {
                emitEffect(ProfileScreenEffect.ShowErrorMessage(result.message))
                previousState.copy(isSubmittingComment = false)
            }

            is ProfileScreenResult.CommentLikeUpdated -> {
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

            is ProfileScreenResult.CommentRepliesLoading -> previousState.copy(
                loadingRepliesParentIds = previousState.loadingRepliesParentIds + result.parentCommentId
            )

            is ProfileScreenResult.CommentRepliesLoaded -> {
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
                    likedCommentIds = previousState.likedCommentIds + result.likedCommentIds,
                    replyNextCursorByParentId = updatedCursorMap,
                )
            }

            is ProfileScreenResult.CommentRepliesLoadingMore -> previousState.copy(
                loadingMoreRepliesParentIds = previousState.loadingMoreRepliesParentIds + result.parentCommentId
            )

            is ProfileScreenResult.CommentRepliesPageLoaded -> {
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
                    likedCommentIds = previousState.likedCommentIds + result.likedCommentIds,
                    replyNextCursorByParentId = updatedCursorMap,
                )
            }

            is ProfileScreenResult.CommentRepliesVisibilityChanged -> {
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

            is ProfileScreenResult.DeleteCommentConfirmationRequested -> previousState.copy(
                commentPendingDeletion = result.comment
            )

            is ProfileScreenResult.CommentDeleting -> previousState.copy(
                commentPendingDeletion = null,
                deletingCommentIds = previousState.deletingCommentIds + result.commentId
            )

            is ProfileScreenResult.CommentDeleted -> {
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
                val updateCommentCount: (ProfileShortItem) -> ProfileShortItem = { item ->
                    if (item.shortVideo.shortId == result.shortId) {
                        item.copy(shortVideo = item.shortVideo.copy(commentCount = targetCount))
                    } else {
                        item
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
                    userShorts = previousState.userShorts.map(updateCommentCount),
                    repostedShorts = previousState.repostedShorts.map(updateCommentCount),
                    activeShort = updatedActive,
                    hasMoreRepliesByParentId = updatedHasMoreRepliesMap,
                    replyNextCursorByParentId = updatedReplyCursorMap
                )
            }

            is ProfileScreenResult.CommentDeleteError -> {
                emitEffect(ProfileScreenEffect.ShowErrorMessage(result.message))
                previousState.copy(
                    deletingCommentIds = previousState.deletingCommentIds - result.commentId
                )
            }

            is ProfileScreenResult.EditModeStarted -> {
                val profile = previousState.profile ?: return previousState
                previousState.copy(
                    isEditing = true,
                    editUsername = profile.username,
                    editDisplayName = profile.displayName.orEmpty(),
                    editBio = profile.bio.orEmpty(),
                    editCountry = profile.country,
                    selectedPhotoUri = null,
                    isPhotoRemoved = false,
                    isUsernameAvailable = false,
                    usernameError = null,
                    bioError = null,
                    countryError = false,
                    saveError = null
                )
            }

            is ProfileScreenResult.EditModeCancelled -> previousState.copy(
                isEditing = false,
                selectedPhotoUri = null,
                isPhotoRemoved = false,
                usernameError = null,
                bioError = null,
                countryError = false,
                saveError = null
            )

            is ProfileScreenResult.EditUsernameUpdated -> previousState.copy(
                editUsername = result.username,
                usernameError = null,
                isUsernameAvailable = false,
                saveError = null
            )

            is ProfileScreenResult.EditUsernameChecked -> {
                if (previousState.editUsername != result.checkedUsername) {
                    previousState
                } else if (result.validationResult == UsernameValidationResult.CORRECT) {
                    previousState.copy(
                        usernameError = null,
                        isUsernameAvailable = !result.isUnchanged
                    )
                } else {
                    previousState.copy(
                        usernameError = result.validationResult,
                        isUsernameAvailable = false
                    )
                }
            }

            is ProfileScreenResult.EditDisplayNameUpdated -> previousState.copy(
                editDisplayName = result.displayName,
                saveError = null
            )

            is ProfileScreenResult.EditBioUpdated -> previousState.copy(
                editBio = result.bio,
                bioError = result.bioError,
                saveError = null
            )

            is ProfileScreenResult.EditCountryUpdated -> previousState.copy(
                editCountry = result.country,
                countryError = false,
                saveError = null
            )

            is ProfileScreenResult.EditPhotoUpdated -> previousState.copy(
                selectedPhotoUri = result.uri,
                isPhotoRemoved = false,
                saveError = null
            )

            is ProfileScreenResult.EditPhotoRemoved -> previousState.copy(
                selectedPhotoUri = null,
                isPhotoRemoved = true,
                saveError = null
            )

            is ProfileScreenResult.Saving -> previousState.copy(
                isSaving = true,
                saveError = null
            )

            is ProfileScreenResult.SaveSuccess -> {
                emitEffect(ProfileScreenEffect.ShowProfileUpdatedMessage)
                previousState.copy(
                    isSaving = false,
                    isEditing = false,
                    selectedPhotoUri = null,
                    isPhotoRemoved = false,
                    usernameError = null,
                    bioError = null,
                    countryError = false,
                    saveError = null
                )
            }

            is ProfileScreenResult.SaveUsernameError -> previousState.copy(
                isSaving = false,
                usernameError = result.error,
                isUsernameAvailable = false
            )

            is ProfileScreenResult.SaveBioError -> previousState.copy(
                isSaving = false,
                bioError = result.error
            )

            is ProfileScreenResult.SaveCountryError -> previousState.copy(
                isSaving = false,
                countryError = true
            )

            is ProfileScreenResult.SaveError -> previousState.copy(
                isSaving = false,
                saveError = result.message
            )

            is ProfileScreenResult.NavigateToSettings -> {
                navigationManager.navigate(LogeOnDestinations.Settings)
                previousState
            }

            is ProfileScreenResult.ShortViewRecorded -> {
                val incrementViews: (ProfileShortItem) -> ProfileShortItem = { item ->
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
                previousState.copy(
                    userShorts = previousState.userShorts.map(incrementViews),
                    repostedShorts = previousState.repostedShorts.map(incrementViews),
                    activeShort = previousState.activeShort?.let { active ->
                        if (active.shortId == result.shortId) {
                            active.copy(viewCount = active.viewCount + 1L)
                        } else {
                            active
                        }
                    }
                )
            }

            is ProfileScreenResult.NavigateToFollowingList -> {
                navigationManager.navigate(
                    ParameterizedDestination.FollowList(
                        uid = result.uid,
                        initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWING
                    )
                )
                previousState
            }

            is ProfileScreenResult.NavigateToFollowerList -> {
                navigationManager.navigate(
                    ParameterizedDestination.FollowList(
                        uid = result.uid,
                        initialTab = ParameterizedDestination.FollowList.TAB_FOLLOWERS
                    )
                )
                previousState
            }

            is ProfileScreenResult.CommentPinUpdated -> {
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

            is ProfileScreenResult.CommentPinError -> {
                emitEffect(ProfileScreenEffect.ShowErrorMessage(result.message))
                previousState
            }

            is ProfileScreenResult.OpenShortPreview -> previousState.copy(
                previewShort = result.shortVideo
            )

            is ProfileScreenResult.CloseShortPreview -> previousState.copy(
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

@UnstableApi
data class ProfileScreenState(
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
    val isDeletingShort: Boolean = false,
    val isCommentsSheetOpen: Boolean = false,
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
    val commentInput: String = "",
    val isSubmittingComment: Boolean = false,
    val commentsSheetBaseCount: Long = 0L,
    val currentUid: String = "",
    val cacheDataSourceFactory: CacheDataSource.Factory? = null,
    val isEditing: Boolean = false,
    val isSaving: Boolean = false,
    val editUsername: String = "",
    val editDisplayName: String = "",
    val editBio: String = "",
    val editCountry: String = "",
    val selectedPhotoUri: Uri? = null,
    val isPhotoRemoved: Boolean = false,
    val isUsernameAvailable: Boolean = false,
    val usernameError: UsernameValidationResult? = null,
    val bioError: BioValidationResult? = null,
    val countryError: Boolean = false,
    val saveError: String? = null,
    val hasMoreComments: Boolean = false,
    val isLoadingMoreComments: Boolean = false,
    val hasMoreShorts: Boolean = false,
    val isLoadingMoreShorts: Boolean = false,
    val hasMoreReposts: Boolean = false,
    val isLoadingMoreReposts: Boolean = false,
    val repostsNextCursor: Long? = null,
    val previewShort: ShortVideo? = null,
)

sealed interface ProfileScreenAction {
    data object EditClick : ProfileScreenAction
    data object CancelEditClick : ProfileScreenAction
    data class UsernameChanged(val username: String, val currentUsername: String) :
        ProfileScreenAction

    data class DisplayNameChanged(val displayName: String) : ProfileScreenAction
    data class BioChanged(val bio: String) : ProfileScreenAction
    data class CountrySelected(val country: String) : ProfileScreenAction
    data class PhotoSelected(val uri: Uri?) : ProfileScreenAction
    data object RemovePhotoClick : ProfileScreenAction
    data class SaveProfileClick(
        val oldUsername: String,
        val newUsername: String,
        val displayName: String,
        val bio: String,
        val country: String,
        val currentPhotoUrl: String? = null,
        val selectedPhotoUri: Uri? = null,
        val removePhoto: Boolean = false
    ) : ProfileScreenAction

    data object SettingsClick : ProfileScreenAction
    data class SelectMediaTab(val tab: ProfileMediaTab) : ProfileScreenAction
    data class ShortClicked(val shortVideo: ShortVideo) : ProfileScreenAction
    data object CloseShortPlayerClick : ProfileScreenAction
    data class DeleteShortClick(val shortId: String) : ProfileScreenAction
    data class ToggleLikeClick(val shortVideo: ShortVideo, val currentlyLiked: Boolean) :
        ProfileScreenAction

    data class ToggleRepostClick(val shortVideo: ShortVideo, val currentlyReposted: Boolean) :
        ProfileScreenAction

    data class OpenCommentsClick(val shortVideo: ShortVideo) : ProfileScreenAction
    data object DismissCommentsClick : ProfileScreenAction
    data class ChangeCommentSortOption(val sortOption: CommentSortOption) : ProfileScreenAction
    data class LoadMoreComments(
        val shortId: String,
        val sortOption: CommentSortOption,
        val lastComment: ShortComment
    ) : ProfileScreenAction

    data class CommentInputChanged(val text: String) : ProfileScreenAction
    data class ReplyToCommentClick(val comment: ShortComment) : ProfileScreenAction
    data object CancelReplyClick : ProfileScreenAction
    data class SubmitCommentClick(
        val shortVideo: ShortVideo,
        val text: String,
        val replyingToComment: ShortComment? = null
    ) : ProfileScreenAction

    data class ToggleCommentLikeClick(
        val shortId: String,
        val comment: ShortComment,
        val currentlyLiked: Boolean
    ) : ProfileScreenAction

    data class ToggleRepliesExpandedClick(
        val shortId: String,
        val parentCommentId: String,
        val currentlyExpanded: Boolean
    ) : ProfileScreenAction

    data class RequestDeleteCommentClick(val comment: ShortComment) : ProfileScreenAction
    data object DismissDeleteCommentDialog : ProfileScreenAction
    data class ConfirmDeleteCommentClick(
        val shortId: String,
        val comment: ShortComment
    ) : ProfileScreenAction

    data class RecordWatchProgress(val shortVideo: ShortVideo, val watchedMs: Long) :
        ProfileScreenAction

    data class ShortViewed(val shortVideo: ShortVideo, val watchedMs: Long) : ProfileScreenAction
    data object FollowingClick : ProfileScreenAction
    data object FollowersClick : ProfileScreenAction

    data class TogglePinCommentClick(
        val shortVideo: ShortVideo,
        val comment: ShortComment,
        val shouldPin: Boolean
    ) : ProfileScreenAction

    data class LoadMoreShorts(val lastCreatedAt: Long) : ProfileScreenAction
    data class LoadMoreReposts(val lastRepostedAt: Long?) : ProfileScreenAction

    data class PrecacheUpcomingShorts(val videoUrls: List<String>) : ProfileScreenAction
    data object FlushPendingUpdates : ProfileScreenAction

    data class LoadMoreRepliesClick(
        val shortId: String,
        val parentCommentId: String,
        val lastCreatedAt: Long?
    ) : ProfileScreenAction

    data class ShortLongClicked(val shortVideo: ShortVideo) : ProfileScreenAction
    data object DismissShortPreviewClick : ProfileScreenAction
}

sealed interface ProfileScreenEffect {
    data object ShowProfileUpdatedMessage : ProfileScreenEffect
    data object ShowShortDeletedMessage : ProfileScreenEffect
    data class ShowErrorMessage(val message: String) : ProfileScreenEffect
}

@UnstableApi
sealed interface ProfileScreenResult {
    data class VideoCacheReady(val cacheDataSourceFactory: CacheDataSource.Factory) :
        ProfileScreenResult

    data class CurrentUserReady(val uid: String) : ProfileScreenResult
    data object Loading : ProfileScreenResult
    data class ProfileLoaded(val profile: UserProfile, val age: Int?) : ProfileScreenResult
    data class LoadError(val message: String) : ProfileScreenResult
    data object ShortsLoading : ProfileScreenResult
    data class ShortsLoaded(
        val shortItems: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet(),
        val repostedShortIds: Set<String> = emptySet()
    ) : ProfileScreenResult

    data class ShortsLoadError(val message: String) : ProfileScreenResult
    data object RepostsLoading : ProfileScreenResult
    data class RepostsLoaded(
        val repostItems: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet(),
        val repostedShortIds: Set<String> = emptySet()
    ) : ProfileScreenResult

    data class RepostsLoadError(val message: String) : ProfileScreenResult
    data class MediaTabSelected(val tab: ProfileMediaTab) : ProfileScreenResult
    data class OpenShortPlayer(val shortVideo: ShortVideo) : ProfileScreenResult
    data object CloseShortPlayer : ProfileScreenResult
    data object DeletingShort : ProfileScreenResult
    data object DeleteShortSuccess : ProfileScreenResult
    data class DeleteShortError(val message: String) : ProfileScreenResult
    data class LikeUpdated(
        val shortId: String,
        val isLiked: Boolean,
        val deltaCount: Long
    ) : ProfileScreenResult

    data class RepostUpdated(
        val shortId: String,
        val isReposted: Boolean,
        val deltaCount: Long
    ) : ProfileScreenResult

    data class CommentsSheetOpened(
        val shortVideo: ShortVideo,
        val sortOption: CommentSortOption = CommentSortOption.MOST_POPULAR
    ) : ProfileScreenResult

    data object CommentsSheetDismissed : ProfileScreenResult
    data class CommentSortOptionChanged(val sortOption: CommentSortOption) : ProfileScreenResult
    data class CommentsUpdated(
        val comments: List<ShortComment>,
        val likedCommentIds: Set<String> = emptySet()
    ) : ProfileScreenResult

    data class CommentInputUpdated(val text: String) : ProfileScreenResult
    data class ReplyingToCommentChanged(val comment: ShortComment?) : ProfileScreenResult
    data object CommentSubmitting : ProfileScreenResult
    data class CommentSubmitted(
        val shortId: String,
        val createdComment: ShortComment
    ) : ProfileScreenResult

    data class CommentSubmitError(val message: String) : ProfileScreenResult
    data class CommentLikeUpdated(
        val commentId: String,
        val parentCommentId: String?,
        val isLiked: Boolean,
        val deltaCount: Long
    ) : ProfileScreenResult

    data class CommentRepliesLoading(val parentCommentId: String) : ProfileScreenResult
    data class CommentRepliesLoaded(
        val parentCommentId: String,
        val replies: List<ShortComment>,
        val likedCommentIds: Set<String>,
        val hasMore: Boolean
    ) : ProfileScreenResult

    data class CommentRepliesLoadingMore(val parentCommentId: String) : ProfileScreenResult
    data class CommentRepliesPageLoaded(
        val parentCommentId: String,
        val newReplies: List<ShortComment>,
        val likedCommentIds: Set<String>,
        val hasMore: Boolean
    ) : ProfileScreenResult

    data class CommentRepliesVisibilityChanged(
        val parentCommentId: String,
        val isExpanded: Boolean
    ) : ProfileScreenResult

    data class DeleteCommentConfirmationRequested(val comment: ShortComment?) : ProfileScreenResult
    data class CommentDeleting(val commentId: String) : ProfileScreenResult
    data class CommentDeleted(
        val shortId: String,
        val comment: ShortComment,
        val deletedCount: Int
    ) : ProfileScreenResult

    data class CommentDeleteError(
        val commentId: String,
        val message: String
    ) : ProfileScreenResult

    data object CommentsLoadingMore : ProfileScreenResult
    data class CommentsPageLoaded(
        val newComments: List<ShortComment>,
        val likedCommentIds: Set<String> = emptySet(),
        val hasMore: Boolean
    ) : ProfileScreenResult

    data object NavigateToSettings : ProfileScreenResult
    data object EditModeStarted : ProfileScreenResult
    data object EditModeCancelled : ProfileScreenResult
    data class EditUsernameUpdated(val username: String) : ProfileScreenResult
    data class EditUsernameChecked(
        val checkedUsername: String,
        val validationResult: UsernameValidationResult,
        val isUnchanged: Boolean
    ) : ProfileScreenResult

    data class EditDisplayNameUpdated(val displayName: String) : ProfileScreenResult
    data class EditBioUpdated(val bio: String, val bioError: BioValidationResult?) :
        ProfileScreenResult

    data class EditCountryUpdated(val country: String) : ProfileScreenResult
    data class EditPhotoUpdated(val uri: Uri) : ProfileScreenResult
    data object EditPhotoRemoved : ProfileScreenResult
    data object Saving : ProfileScreenResult
    data object SaveSuccess : ProfileScreenResult
    data class SaveUsernameError(val error: UsernameValidationResult) : ProfileScreenResult
    data class SaveBioError(val error: BioValidationResult) : ProfileScreenResult
    data object SaveCountryError : ProfileScreenResult
    data class SaveError(val message: String) : ProfileScreenResult
    data class ShortViewRecorded(val shortId: String) : ProfileScreenResult
    data class NavigateToFollowerList(val uid: String) : ProfileScreenResult
    data class NavigateToFollowingList(val uid: String) : ProfileScreenResult
    data class CommentPinUpdated(
        val commentId: String,
        val isPinned: Boolean
    ) : ProfileScreenResult

    data class CommentPinError(val message: String) : ProfileScreenResult

    data object ShortsLoadingMore : ProfileScreenResult
    data class ShortsPageLoaded(
        val newShortItems: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet(),
        val repostedShortIds: Set<String> = emptySet(),
        val hasMore: Boolean
    ) : ProfileScreenResult

    data object RepostsLoadingMore : ProfileScreenResult
    data class RepostsPageLoaded(
        val newRepostItems: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet(),
        val repostedShortIds: Set<String> = emptySet(),
        val lastRepostedAt: Long?,
        val hasMore: Boolean
    ) : ProfileScreenResult

    data class OpenShortPreview(val shortVideo: ShortVideo) : ProfileScreenResult
    data object CloseShortPreview : ProfileScreenResult
}