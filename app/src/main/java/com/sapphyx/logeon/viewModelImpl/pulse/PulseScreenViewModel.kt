package com.sapphyx.logeon.viewModelImpl.pulse

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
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

            is PulseScreenResult.FeedLoaded -> {
                val visibleShorts =
                    result.shorts.filterNot { it.shortId in previousState.hiddenShortIds }
                previousState.copy(
                    isLoading = false,
                    isRefreshing = false,
                    loadError = null,
                    shorts = visibleShorts,
                    likedShortIds = result.likedShortIds,
                    followingUserIds = result.followingUserIds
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

            is PulseScreenResult.CommentsSheetOpened ->
                previousState.copy(
                    activeCommentsShort = result.shortVideo,
                    commentsSheetBaseCount = result.shortVideo.commentCount,
                    comments = emptyList(),
                    isCommentsLoading = true,
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = COMMENT_INPUT_EMPTY_STRING,
                    isSubmittingComment = false
                )

            is PulseScreenResult.CommentsSheetDismissed ->
                previousState.copy(
                    activeCommentsShort = null,
                    comments = emptyList(),
                    isCommentsLoading = false,
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = COMMENT_INPUT_EMPTY_STRING,
                    isSubmittingComment = false
                )

            is PulseScreenResult.CommentsUpdated -> {
                val activeId = previousState.activeCommentsShort?.shortId
                val mergedComments = if (previousState.comments.size > result.comments.size) {
                    (result.comments + previousState.comments).distinctBy { it.commentId }
                } else {
                    result.comments
                }
                val liveCount = mergedComments.size.toLong()
                val targetCount = maxOf(previousState.commentsSheetBaseCount, liveCount)
                val updatedShorts = if (activeId != null) {
                    previousState.shorts.map { item ->
                        if (item.shortId == activeId) item.copy(commentCount = targetCount) else item
                    }
                } else {
                    previousState.shorts
                }
                val updatedActive =
                    previousState.activeCommentsShort?.copy(commentCount = targetCount)
                val hasMore = if (previousState.comments.isEmpty()) {
                    result.comments.size >= VideoRepository.COMMENTS_PAGE_SIZE
                } else {
                    previousState.hasMoreComments
                }
                previousState.copy(
                    comments = mergedComments,
                    isCommentsLoading = false,
                    hasMoreComments = hasMore,
                    shorts = updatedShorts,
                    activeCommentsShort = updatedActive
                )
            }

            is PulseScreenResult.CommentsLoadingMore ->
                previousState.copy(isLoadingMoreComments = true)

            is PulseScreenResult.CommentsPageLoaded -> {
                val mergedComments =
                    (previousState.comments + result.newComments).distinctBy { it.commentId }
                previousState.copy(
                    comments = mergedComments,
                    isLoadingMoreComments = false,
                    hasMoreComments = result.hasMore
                )
            }

            is PulseScreenResult.CommentInputUpdated ->
                previousState.copy(
                    commentInput = result.text.take(VideoRepository.MAX_COMMENT_LENGTH)
                )

            is PulseScreenResult.CommentSubmitting ->
                previousState.copy(isSubmittingComment = true)

            is PulseScreenResult.CommentSubmitted -> {
                val newBase = previousState.commentsSheetBaseCount + 1L
                val liveCount = previousState.comments.size.toLong()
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
                previousState.copy(
                    isSubmittingComment = false,
                    commentInput = "",
                    commentsSheetBaseCount = newBase,
                    shorts = updatedShorts,
                    activeCommentsShort = updatedActive
                )
            }

            is PulseScreenResult.CommentSubmitError -> {
                emitEffect(PulseScreenEffect.ShowSnackbar(result.message))
                previousState.copy(isSubmittingComment = false)
            }

            is PulseScreenResult.CurrentUserReady ->
                previousState.copy(currentUid = result.uid)

            is PulseScreenResult.FollowingSetSynced ->
                previousState.copy(followingUserIds = result.followingUserIds)

            is PulseScreenResult.FollowerSetSynced ->
                previousState.copy(followerUserIds = result.followerUserIds)
        }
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
    val hiddenShortIds: Set<String> = emptySet(),
    val isMuted: Boolean = false,
    val cacheDataSourceFactory: CacheDataSource.Factory? = null,
    val activeCommentsShort: ShortVideo? = null,
    val comments: List<ShortComment> = emptyList(),
    val isCommentsLoading: Boolean = false,
    val hasMoreComments: Boolean = false,
    val isLoadingMoreComments: Boolean = false,
    val commentInput: String = "",
    val isSubmittingComment: Boolean = false,
    val commentsSheetBaseCount: Long = 0L,
    val followingUserIds: Set<String> = emptySet(),
    val followerUserIds: Set<String> = emptySet(),
    val currentUid: String = "",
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

    data class OpenCommentsClick(val shortVideo: ShortVideo) : PulseScreenAction
    data object DismissCommentsClick : PulseScreenAction
    data class LoadMoreComments(val shortId: String, val afterCreatedAt: Long) : PulseScreenAction
    data class CommentInputChanged(val text: String) : PulseScreenAction
    data class SubmitCommentClick(val shortVideo: ShortVideo, val text: String) : PulseScreenAction
    data class RecordWatchProgress(val shortVideo: ShortVideo, val watchedMs: Long) :
        PulseScreenAction

    data class PrecacheShort(val videoUrl: String) : PulseScreenAction
    data class ShortViewed(val shortVideo: ShortVideo, val watchedMs: Long) : PulseScreenAction

    data class ToggleFollowAuthorClick(
        val authorUid: String,
        val currentlyFollowing: Boolean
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
        val followingUserIds: Set<String> = emptySet()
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

    data class CommentsSheetOpened(val shortVideo: ShortVideo) : PulseScreenResult
    data object CommentsSheetDismissed : PulseScreenResult
    data class CommentsUpdated(val comments: List<ShortComment>) : PulseScreenResult
    data object CommentsLoadingMore : PulseScreenResult
    data class CommentsPageLoaded(
        val newComments: List<ShortComment>,
        val hasMore: Boolean
    ) : PulseScreenResult

    data class CommentInputUpdated(val text: String) : PulseScreenResult
    data object CommentSubmitting : PulseScreenResult
    data class CommentSubmitted(val shortId: String) : PulseScreenResult
    data class CommentSubmitError(val message: String) : PulseScreenResult

    data class FollowUpdated(
        val targetUid: String,
        val isFollowing: Boolean
    ) : PulseScreenResult

    data class CurrentUserReady(val uid: String) : PulseScreenResult

    data class FollowingSetSynced(val followingUserIds: Set<String>) : PulseScreenResult
    data class FollowerSetSynced(val followerUserIds: Set<String>) : PulseScreenResult
}