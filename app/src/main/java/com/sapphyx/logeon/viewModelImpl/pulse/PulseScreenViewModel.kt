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
                    likedShortIds = result.likedShortIds
                )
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
                    navigationManager.navigate(LogeOnDestinations.Profile)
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
                    comments = emptyList(),
                    isCommentsLoading = true,
                    commentInput = "",
                    isSubmittingComment = false
                )

            is PulseScreenResult.CommentsSheetDismissed ->
                previousState.copy(
                    activeCommentsShort = null,
                    comments = emptyList(),
                    isCommentsLoading = false,
                    commentInput = "",
                    isSubmittingComment = false
                )

            is PulseScreenResult.CommentsUpdated ->
                previousState.copy(
                    comments = result.comments,
                    isCommentsLoading = false
                )

            is PulseScreenResult.CommentInputUpdated ->
                previousState.copy(
                    commentInput = result.text.take(VideoRepository.MAX_COMMENT_LENGTH)
                )

            is PulseScreenResult.CommentSubmitting ->
                previousState.copy(isSubmittingComment = true)

            is PulseScreenResult.CommentSubmitted -> {
                val updatedShorts = previousState.shorts.map { item ->
                    if (item.shortId == result.shortId) {
                        item.copy(commentCount = item.commentCount + 1L)
                    } else {
                        item
                    }
                }
                previousState.copy(
                    isSubmittingComment = false,
                    commentInput = "",
                    shorts = updatedShorts
                )
            }

            is PulseScreenResult.CommentSubmitError -> {
                emitEffect(PulseScreenEffect.ShowSnackbar(result.message))
                previousState.copy(isSubmittingComment = false)
            }
        }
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
    val commentInput: String = "",
    val isSubmittingComment: Boolean = false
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
    data class CommentInputChanged(val text: String) : PulseScreenAction
    data class SubmitCommentClick(val shortVideo: ShortVideo, val text: String) : PulseScreenAction
    data class RecordWatchProgress(val shortVideo: ShortVideo, val watchedMs: Long) :
        PulseScreenAction
    data class PrecacheShort(val videoUrl: String) : PulseScreenAction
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
        val likedShortIds: Set<String>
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
    data class CommentInputUpdated(val text: String) : PulseScreenResult
    data object CommentSubmitting : PulseScreenResult
    data class CommentSubmitted(val shortId: String) : PulseScreenResult
    data class CommentSubmitError(val message: String) : PulseScreenResult
}