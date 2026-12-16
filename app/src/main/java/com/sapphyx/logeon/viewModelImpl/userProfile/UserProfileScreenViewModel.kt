package com.sapphyx.logeon.viewModelImpl.userProfile

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModel.BaseViewModel
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@OptIn(UnstableApi::class)
@HiltViewModel
class UserProfileScreenViewModel @Inject constructor(
    interactor: UserProfileScreenInteractor,
    private val navigationManager: NavigationManager
) : BaseViewModel<UserProfileScreenState, UserProfileScreenAction, UserProfileScreenEffect, UserProfileScreenResult>(
    interactor = interactor,
    initialUiState = UserProfileScreenState()
) {

    override suspend fun handleResult(
        previousState: UserProfileScreenState,
        result: UserProfileScreenResult
    ): UserProfileScreenState {
        return when (result) {
            is UserProfileScreenResult.CacheFactoryReady ->
                previousState.copy(cacheDataSourceFactory = result.factory)

            is UserProfileScreenResult.ProfileLoading ->
                previousState.copy(isLoading = true, loadError = null)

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
                    loadError = result.message
                )

            is UserProfileScreenResult.ShortsLoading ->
                previousState.copy(isShortsLoading = true, shortsLoadError = null)

            is UserProfileScreenResult.ShortsLoaded ->
                previousState.copy(
                    isShortsLoading = false,
                    shortsLoadError = null,
                    userShorts = result.items,
                    likedShortIds = result.likedShortIds,
                    activeShort = previousState.activeShort?.let { current ->
                        result.items.find { it.shortVideo.shortId == current.shortId }?.shortVideo
                    }
                )

            is UserProfileScreenResult.ShortsError ->
                previousState.copy(
                    isShortsLoading = false,
                    shortsLoadError = result.message
                )

            is UserProfileScreenResult.ShortPlayerOpened ->
                previousState.copy(
                    activeShort = result.shortVideo,
                    isCommentsSheetOpen = false,
                    comments = emptyList(),
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = "",
                    isSubmittingComment = false
                )

            is UserProfileScreenResult.ShortPlayerClosed ->
                previousState.copy(
                    activeShort = null,
                    isCommentsSheetOpen = false,
                    comments = emptyList(),
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = "",
                    isSubmittingComment = false
                )

            is UserProfileScreenResult.LikeUpdated -> {
                val updatedLiked = if (result.isLiked) {
                    previousState.likedShortIds + result.shortId
                } else {
                    previousState.likedShortIds - result.shortId
                }
                val updatedItems = previousState.userShorts.map { item ->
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
                    userShorts = updatedItems,
                    activeShort = updatedActive
                )
            }

            is UserProfileScreenResult.CommentsSheetOpened ->
                previousState.copy(
                    isCommentsSheetOpen = true,
                    comments = emptyList(),
                    isCommentsLoading = true,
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = ""
                )

            is UserProfileScreenResult.CommentsSheetDismissed ->
                previousState.copy(
                    isCommentsSheetOpen = false,
                    comments = emptyList(),
                    isCommentsLoading = false,
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = "",
                    isSubmittingComment = false
                )

            is UserProfileScreenResult.CommentsUpdated -> {
                val mergedComments = if (previousState.comments.size > result.comments.size) {
                    (result.comments + previousState.comments).distinctBy { it.commentId }
                } else {
                    result.comments
                }
                val hasMore = if (previousState.comments.isEmpty()) {
                    result.comments.size >= VideoRepository.COMMENTS_PAGE_SIZE
                } else {
                    previousState.hasMoreComments
                }
                previousState.copy(
                    comments = mergedComments,
                    isCommentsLoading = false,
                    hasMoreComments = hasMore
                )
            }

            is UserProfileScreenResult.CommentsLoadingMore ->
                previousState.copy(isLoadingMoreComments = true)

            is UserProfileScreenResult.CommentsPageLoaded ->
                previousState.copy(
                    comments = (previousState.comments + result.newComments).distinctBy { it.commentId },
                    isLoadingMoreComments = false,
                    hasMoreComments = result.hasMore
                )

            is UserProfileScreenResult.CommentInputUpdated ->
                previousState.copy(commentInput = result.text)

            is UserProfileScreenResult.CommentSubmitting ->
                previousState.copy(isSubmittingComment = true)

            is UserProfileScreenResult.CommentSubmitted -> previousState.copy(
                commentInput = INPUT_COMMENT_EMPTY_STRING,
                isSubmittingComment = false
            )

            is UserProfileScreenResult.CommentSubmitError -> {
                emitEffect(UserProfileScreenEffect.ShowSnackbar(result.message))
                previousState.copy(isSubmittingComment = false)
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
                    isFollowUpdating = false,
                    profile = previousState.profile?.let { profile ->
                        profile.copy(
                            followerCount = (profile.followerCount + result.deltaFollowers)
                                .coerceAtLeast(0L)
                        )
                    }
                )

            is UserProfileScreenResult.FollowToggleError -> {
                emitEffect(UserProfileScreenEffect.ShowSnackbar(result.message))
                previousState.copy(isFollowUpdating = false)
            }

            is UserProfileScreenResult.ShortViewRecorded -> previousState.copy(
                userShorts = previousState.userShorts.map { item ->
                    if (item.shortVideo.shortId == result.shortId) {
                        item.copy(
                            shortVideo = item.shortVideo.copy(
                                viewCount = item.shortVideo.viewCount + 1L
                            )
                        )
                    } else {
                        item
                    }
                },
                activeShort = previousState.activeShort?.let { active ->
                    if (active.shortId == result.shortId) {
                        active.copy(viewCount = active.viewCount + 1L)
                    } else {
                        active
                    }
                }
            )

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
        }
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
    val activeShort: ShortVideo? = null,
    val isCommentsSheetOpen: Boolean = false,
    val comments: List<ShortComment> = emptyList(),
    val isCommentsLoading: Boolean = false,
    val hasMoreComments: Boolean = false,
    val isLoadingMoreComments: Boolean = false,
    val commentInput: String = "",
    val isSubmittingComment: Boolean = false,
    val cacheDataSourceFactory: CacheDataSource.Factory? = null,
    val isFollowing: Boolean = false,
    val isFollowUpdating: Boolean = false,
    val isFollower: Boolean = false,
)

sealed interface UserProfileScreenAction {
    data object BackClick : UserProfileScreenAction
    data class ShortClicked(val shortVideo: ShortVideo) : UserProfileScreenAction
    data object CloseShortPlayerClick : UserProfileScreenAction
    data class ToggleLikeClick(val shortVideo: ShortVideo, val currentlyLiked: Boolean) :
        UserProfileScreenAction

    data class OpenCommentsClick(val shortVideo: ShortVideo) : UserProfileScreenAction
    data object DismissCommentsClick : UserProfileScreenAction
    data class CommentInputChanged(val text: String) : UserProfileScreenAction
    data class SubmitCommentClick(val shortVideo: ShortVideo, val text: String) :
        UserProfileScreenAction

    data class RecordWatchProgress(val shortVideo: ShortVideo, val watchedMs: Long) :
        UserProfileScreenAction

    data class LoadMoreComments(val shortId: String, val afterCreatedAt: Long) :
        UserProfileScreenAction

    data object ToggleFollowClick : UserProfileScreenAction
    data class ShortViewed(val shortVideo: ShortVideo, val watchedMs: Long) :
        UserProfileScreenAction

    data object FollowingClick : UserProfileScreenAction
    data object FollowersClick : UserProfileScreenAction
}

sealed interface UserProfileScreenEffect {
    data class ShowSnackbar(val message: String) : UserProfileScreenEffect
}

@OptIn(UnstableApi::class)
sealed interface UserProfileScreenResult {
    data class CacheFactoryReady(val factory: CacheDataSource.Factory) : UserProfileScreenResult
    data object ProfileLoading : UserProfileScreenResult
    data class ProfileLoaded(val profile: UserProfile) : UserProfileScreenResult
    data class ProfileError(val message: String) : UserProfileScreenResult
    data object ShortsLoading : UserProfileScreenResult
    data class ShortsLoaded(
        val items: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet()
    ) : UserProfileScreenResult

    data class ShortsError(val message: String) : UserProfileScreenResult
    data class ShortPlayerOpened(val shortVideo: ShortVideo) : UserProfileScreenResult
    data object ShortPlayerClosed : UserProfileScreenResult
    data class LikeUpdated(
        val shortId: String,
        val isLiked: Boolean,
        val deltaCount: Long
    ) : UserProfileScreenResult

    data class CommentsSheetOpened(val shortVideo: ShortVideo) : UserProfileScreenResult
    data object CommentsSheetDismissed : UserProfileScreenResult
    data class CommentsUpdated(val comments: List<ShortComment>) : UserProfileScreenResult
    data class CommentInputUpdated(val text: String) : UserProfileScreenResult
    data object CommentSubmitting : UserProfileScreenResult
    data class CommentSubmitted(val shortId: String) : UserProfileScreenResult
    data class CommentSubmitError(val message: String) : UserProfileScreenResult
    data object CommentsLoadingMore : UserProfileScreenResult
    data class CommentsPageLoaded(
        val newComments: List<ShortComment>,
        val hasMore: Boolean
    ) : UserProfileScreenResult

    data class FollowStatusUpdated(val isFollowing: Boolean) : UserProfileScreenResult
    data object FollowUpdating : UserProfileScreenResult
    data class FollowToggleCompleted(val isFollowing: Boolean, val deltaFollowers: Long) :
        UserProfileScreenResult

    data class FollowToggleError(val message: String) : UserProfileScreenResult
    data class ShortViewRecorded(val shortId: String) : UserProfileScreenResult

    data object NavigateBack : UserProfileScreenResult

    data class NavigateToFollowingList(val uid: String) : UserProfileScreenResult
    data class NavigateToFollowerList(val uid: String) : UserProfileScreenResult
    data class FollowerStatusUpdated(val isFollower: Boolean) : UserProfileScreenResult
}