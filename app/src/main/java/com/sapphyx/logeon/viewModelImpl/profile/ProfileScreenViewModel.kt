package com.sapphyx.logeon.viewModelImpl.profile

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.navigation.LogeOnDestinations
import com.sapphyx.logeon.navigation.NavigationManager
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@UnstableApi
@HiltViewModel
class ProfileScreenViewModel @Inject constructor(
    private val navigationManager: NavigationManager,
    interactor: ProfileScreenInteractor
) : BaseViewModel<ProfileScreenState, ProfileScreenAction, ProfileScreenEffect, ProfileScreenResult>(
    initialUiState = ProfileScreenState(),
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

            is ProfileScreenResult.Loading -> previousState.copy(
                isLoading = true,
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

            is ProfileScreenResult.ShortsLoaded -> previousState.copy(
                isShortsLoading = false,
                shortsLoadError = null,
                userShorts = result.shortItems,
                likedShortIds = result.likedShortIds,
                activeShort = previousState.activeShort?.let { current ->
                    result.shortItems.find { it.shortVideo.shortId == current.shortId }?.shortVideo
                }
            )

            is ProfileScreenResult.ShortsLoadError -> previousState.copy(
                isShortsLoading = false,
                shortsLoadError = result.message
            )

            is ProfileScreenResult.OpenShortPlayer -> previousState.copy(
                activeShort = result.shortVideo,
                isCommentsSheetOpen = false,
                comments = emptyList(),
                hasMoreComments = false,
                isLoadingMoreComments = false,
                commentInput = INPUT_COMMENT_EMPTY_STRING,
                isSubmittingComment = false
            )

            is ProfileScreenResult.CloseShortPlayer -> previousState.copy(
                activeShort = null,
                isDeletingShort = false,
                isCommentsSheetOpen = false,
                comments = emptyList(),
                hasMoreComments = false,
                isLoadingMoreComments = false,
                commentInput = INPUT_COMMENT_EMPTY_STRING,
                isSubmittingComment = false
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
                    hasMoreComments = false,
                    isLoadingMoreComments = false,
                    commentInput = INPUT_COMMENT_EMPTY_STRING,
                    isSubmittingComment = false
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

            is ProfileScreenResult.CommentsSheetOpened -> previousState.copy(
                isCommentsSheetOpen = true,
                comments = emptyList(),
                isCommentsLoading = true,
                hasMoreComments = false,
                isLoadingMoreComments = false,
                commentInput = INPUT_COMMENT_EMPTY_STRING
            )

            is ProfileScreenResult.CommentsSheetDismissed -> previousState.copy(
                isCommentsSheetOpen = false,
                comments = emptyList(),
                isCommentsLoading = false,
                hasMoreComments = false,
                isLoadingMoreComments = false,
                commentInput = INPUT_COMMENT_EMPTY_STRING,
                isSubmittingComment = false
            )

            is ProfileScreenResult.CommentsUpdated -> {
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

            is ProfileScreenResult.CommentsLoadingMore -> previousState.copy(
                isLoadingMoreComments = true
            )

            is ProfileScreenResult.CommentsPageLoaded -> previousState.copy(
                comments = (previousState.comments + result.newComments).distinctBy { it.commentId },
                isLoadingMoreComments = false,
                hasMoreComments = result.hasMore
            )

            is ProfileScreenResult.CommentInputUpdated -> previousState.copy(
                commentInput = result.text
            )

            is ProfileScreenResult.CommentSubmitting -> previousState.copy(
                isSubmittingComment = true
            )

            is ProfileScreenResult.CommentSubmitted -> previousState.copy(
                commentInput = INPUT_COMMENT_EMPTY_STRING,
                isSubmittingComment = false
            )

            is ProfileScreenResult.CommentSubmitError -> {
                emitEffect(ProfileScreenEffect.ShowErrorMessage(result.message))
                previousState.copy(isSubmittingComment = false)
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
                    countryError = false,
                    saveError = null
                )
            }

            is ProfileScreenResult.EditModeCancelled -> previousState.copy(
                isEditing = false,
                selectedPhotoUri = null,
                isPhotoRemoved = false,
                usernameError = null,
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
                    countryError = false,
                    saveError = null
                )
            }

            is ProfileScreenResult.SaveUsernameError -> previousState.copy(
                isSaving = false,
                usernameError = result.error,
                isUsernameAvailable = false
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

            is ProfileScreenResult.ShortViewRecorded -> previousState.copy(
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
        }
    }

    private companion object {
        const val INPUT_COMMENT_EMPTY_STRING = ""
    }
}

data class ProfileShortItem(
    val shortVideo: ShortVideo,
    val formattedDuration: String
)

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
    val activeShort: ShortVideo? = null,
    val isDeletingShort: Boolean = false,
    val isCommentsSheetOpen: Boolean = false,
    val comments: List<ShortComment> = emptyList(),
    val isCommentsLoading: Boolean = false,
    val commentInput: String = "",
    val isSubmittingComment: Boolean = false,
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
    val countryError: Boolean = false,
    val saveError: String? = null,
    val hasMoreComments: Boolean = false,
    val isLoadingMoreComments: Boolean = false,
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
    data class ShortClicked(val shortVideo: ShortVideo) : ProfileScreenAction
    data object CloseShortPlayerClick : ProfileScreenAction
    data class DeleteShortClick(val shortId: String) : ProfileScreenAction
    data class ToggleLikeClick(val shortVideo: ShortVideo, val currentlyLiked: Boolean) :
        ProfileScreenAction

    data class OpenCommentsClick(val shortVideo: ShortVideo) : ProfileScreenAction
    data object DismissCommentsClick : ProfileScreenAction
    data class CommentInputChanged(val text: String) : ProfileScreenAction
    data class SubmitCommentClick(val shortVideo: ShortVideo, val text: String) :
        ProfileScreenAction

    data class RecordWatchProgress(val shortVideo: ShortVideo, val watchedMs: Long) :
        ProfileScreenAction

    data class LoadMoreComments(val shortId: String, val afterCreatedAt: Long) :
        ProfileScreenAction

    data class ShortViewed(val shortVideo: ShortVideo, val watchedMs: Long) : ProfileScreenAction

    data object FollowingClick : ProfileScreenAction
    data object FollowersClick : ProfileScreenAction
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

    data object Loading : ProfileScreenResult
    data class ProfileLoaded(val profile: UserProfile, val age: Int?) : ProfileScreenResult
    data class LoadError(val message: String) : ProfileScreenResult
    data object ShortsLoading : ProfileScreenResult
    data class ShortsLoaded(
        val shortItems: List<ProfileShortItem>,
        val likedShortIds: Set<String> = emptySet()
    ) : ProfileScreenResult

    data class ShortsLoadError(val message: String) : ProfileScreenResult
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

    data class CommentsSheetOpened(val shortVideo: ShortVideo) : ProfileScreenResult
    data object CommentsSheetDismissed : ProfileScreenResult
    data class CommentsUpdated(val comments: List<ShortComment>) : ProfileScreenResult
    data class CommentInputUpdated(val text: String) : ProfileScreenResult
    data object CommentSubmitting : ProfileScreenResult
    data class CommentSubmitted(val shortId: String) : ProfileScreenResult
    data class CommentSubmitError(val message: String) : ProfileScreenResult
    data object CommentsLoadingMore : ProfileScreenResult
    data class CommentsPageLoaded(
        val newComments: List<ShortComment>,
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
    data class EditBioUpdated(val bio: String) : ProfileScreenResult
    data class EditCountryUpdated(val country: String) : ProfileScreenResult
    data class EditPhotoUpdated(val uri: Uri) : ProfileScreenResult
    data object EditPhotoRemoved : ProfileScreenResult
    data object Saving : ProfileScreenResult
    data object SaveSuccess : ProfileScreenResult
    data class SaveUsernameError(val error: UsernameValidationResult) : ProfileScreenResult
    data object SaveCountryError : ProfileScreenResult
    data class SaveError(val message: String) : ProfileScreenResult
    data class ShortViewRecorded(val shortId: String) : ProfileScreenResult
    data class NavigateToFollowerList(val uid: String) : ProfileScreenResult
    data class NavigateToFollowingList(val uid: String) : ProfileScreenResult
}