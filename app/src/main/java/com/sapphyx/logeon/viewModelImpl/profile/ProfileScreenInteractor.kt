package com.sapphyx.logeon.viewModelImpl.profile

import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UpdateProfileResponse
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
@UnstableApi
class ProfileScreenInteractor @Inject constructor(
    private val authRepository: AuthenticationRepository,
    private val userRepository: UserRepository,
    private val videoRepository: VideoRepository
) : BaseInteractor<ProfileScreenAction, ProfileScreenResult> {

    internal var currentTimeMillisProvider: () -> Long = { System.currentTimeMillis() }

    private val commentsShortIdFlow = MutableStateFlow<String?>(null)

    override fun initResults(): Flow<ProfileScreenResult> {
        val uid = authRepository.currentUser?.uid
            ?: return flowOf(ProfileScreenResult.LoadError(SESSION_EXPIRED_ERROR))

        val cacheReadyFlow = flowOf(
            ProfileScreenResult.VideoCacheReady(videoRepository.cacheDataSourceFactory)
        )

        val profileFlow = userRepository.observeUserProfile(uid).map { profileState ->
            when (profileState) {
                is UserProfileState.Loading -> ProfileScreenResult.Loading
                is UserProfileState.Success -> ProfileScreenResult.ProfileLoaded(
                    profile = profileState.profile,
                    age = profileState.profile.calculateAge()
                )

                is UserProfileState.NotFound -> ProfileScreenResult.LoadError(
                    PROFILE_NOT_FOUND_ERROR
                )

                is UserProfileState.Error -> ProfileScreenResult.LoadError(profileState.message)
            }
        }

        val shortsFlow = videoRepository.observeUserShorts(uid).map { shortsState ->
            when (shortsState) {
                is UserShortsState.Loading -> ProfileScreenResult.ShortsLoading
                is UserShortsState.Success -> {
                    val likedIds = if (shortsState.shortVideos.isNotEmpty()) {
                        videoRepository.getLikedShortIds(
                            uid = uid,
                            shortIds = shortsState.shortVideos.map { it.shortId }
                        )
                    } else {
                        emptySet()
                    }
                    ProfileScreenResult.ShortsLoaded(
                        shortItems = shortsState.shortVideos.map { video ->
                            ProfileShortItem(
                                shortVideo = video,
                                formattedDuration = videoRepository.formatDurationSeconds(video.durationMs)
                            )
                        },
                        likedShortIds = likedIds
                    )
                }

                is UserShortsState.Error -> ProfileScreenResult.ShortsLoadError(shortsState.message)
            }
        }

        return merge(cacheReadyFlow, profileFlow, shortsFlow, observeActiveShortComments())
    }

    override fun actionToResult(action: ProfileScreenAction): Flow<ProfileScreenResult> =
        when (action) {
            is ProfileScreenAction.EditClick ->
                flowOf(ProfileScreenResult.EditModeStarted)

            is ProfileScreenAction.CancelEditClick ->
                flowOf(ProfileScreenResult.EditModeCancelled)

            is ProfileScreenAction.UsernameChanged -> usernameChanged(action)

            is ProfileScreenAction.DisplayNameChanged ->
                flowOf(ProfileScreenResult.EditDisplayNameUpdated(action.displayName))

            is ProfileScreenAction.BioChanged ->
                flowOf(ProfileScreenResult.EditBioUpdated(action.bio))

            is ProfileScreenAction.CountrySelected ->
                flowOf(ProfileScreenResult.EditCountryUpdated(action.country))

            is ProfileScreenAction.PhotoSelected ->
                action.uri?.let { flowOf(ProfileScreenResult.EditPhotoUpdated(it)) } ?: emptyFlow()

            is ProfileScreenAction.RemovePhotoClick ->
                flowOf(ProfileScreenResult.EditPhotoRemoved)

            is ProfileScreenAction.SaveProfileClick -> saveProfileClick(action)

            is ProfileScreenAction.SettingsClick -> flowOf(ProfileScreenResult.NavigateToSettings)

            is ProfileScreenAction.ShortClicked -> {
                commentsShortIdFlow.value = null
                flowOf(ProfileScreenResult.OpenShortPlayer(action.shortVideo))
            }

            is ProfileScreenAction.CloseShortPlayerClick -> {
                commentsShortIdFlow.value = null
                flowOf(ProfileScreenResult.CloseShortPlayer)
            }

            is ProfileScreenAction.DeleteShortClick -> deleteShortClick(action.shortId)

            is ProfileScreenAction.ToggleLikeClick ->
                handleToggleLike(action.shortVideo, action.currentlyLiked)

            is ProfileScreenAction.OpenCommentsClick -> {
                commentsShortIdFlow.value = action.shortVideo.shortId
                flowOf(ProfileScreenResult.CommentsSheetOpened(action.shortVideo))
            }

            is ProfileScreenAction.DismissCommentsClick -> {
                commentsShortIdFlow.value = null
                flowOf(ProfileScreenResult.CommentsSheetDismissed)
            }

            is ProfileScreenAction.CommentInputChanged ->
                flowOf(ProfileScreenResult.CommentInputUpdated(action.text))

            is ProfileScreenAction.SubmitCommentClick ->
                handleSubmitComment(action.shortVideo, action.text)

            is ProfileScreenAction.RecordWatchProgress ->
                handleRecordWatchProgress(action.shortVideo, action.watchedMs)

            is ProfileScreenAction.LoadMoreComments ->
                handleLoadMoreComments(action.shortId, action.afterCreatedAt)

            is ProfileScreenAction.ShortViewed ->
                handleShortViewed(action.shortVideo, action.watchedMs)

            is ProfileScreenAction.FollowingClick ->
                authRepository.currentUser?.uid?.let { uid ->
                    flowOf(ProfileScreenResult.NavigateToFollowingList(uid = uid))
                } ?: emptyFlow()

            is ProfileScreenAction.FollowersClick ->
                authRepository.currentUser?.uid?.let { uid ->
                    flowOf(ProfileScreenResult.NavigateToFollowerList(uid = uid))
                } ?: emptyFlow()
        }

    private fun observeActiveShortComments(): Flow<ProfileScreenResult> =
        commentsShortIdFlow.flatMapLatest { shortId ->
            if (shortId.isNullOrBlank()) {
                flowOf(ProfileScreenResult.CommentsUpdated(emptyList()))
            } else {
                videoRepository.observeShortComments(shortId)
                    .map<_, ProfileScreenResult> { comments ->
                        ProfileScreenResult.CommentsUpdated(comments)
                    }
                    .catch { emit(ProfileScreenResult.CommentsUpdated(emptyList())) }
            }
        }

    private fun handleToggleLike(
        shortVideo: ShortVideo,
        currentlyLiked: Boolean
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        val targetLiked = !currentlyLiked
        val delta = if (targetLiked) 1L else -1L
        emit(
            ProfileScreenResult.LikeUpdated(
                shortId = shortVideo.shortId,
                isLiked = targetLiked,
                deltaCount = delta
            )
        )
        try {
            videoRepository.toggleShortLike(uid, shortVideo, currentlyLiked)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                ProfileScreenResult.LikeUpdated(
                    shortId = shortVideo.shortId,
                    isLiked = currentlyLiked,
                    deltaCount = -delta
                )
            )
        }
    }

    private fun handleSubmitComment(
        shortVideo: ShortVideo,
        rawText: String
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return@flow

        emit(ProfileScreenResult.CommentSubmitting)
        try {
            val authorProfile = resolveCurrentUserProfile(uid)
            videoRepository.addComment(shortVideo, authorProfile, trimmed)
            emit(ProfileScreenResult.CommentSubmitted(shortVideo.shortId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                ProfileScreenResult.CommentSubmitError(
                    e.message ?: DEFAULT_COMMENT_SUBMIT_ERROR
                )
            )
        }
    }

    private fun handleRecordWatchProgress(
        shortVideo: ShortVideo,
        watchedMs: Long
    ): Flow<ProfileScreenResult> {
        val uid = authRepository.currentUser?.uid ?: return emptyFlow()
        return flow {
            videoRepository.recordWatchProgress(uid, shortVideo, watchedMs)
        }
    }

    private suspend fun resolveCurrentUserProfile(uid: String): UserProfile {
        userRepository.getCachedUserProfile(uid)?.let { return it }
        val loaded =
            userRepository.observeUserProfile(uid).firstOrNull { it !is UserProfileState.Loading }
        if (loaded is UserProfileState.Success) {
            return loaded.profile
        }
        val fbUser = authRepository.currentUser
        return UserProfile(
            uid = uid,
            username = fbUser?.displayName
                ?.trim()
                ?.lowercase()
                ?.replace(Regex(DISPLAY_NAME_REGEX), DISPLAY_NAME_REPLACEMENT_STRING)
                ?.takeIf { it.isNotBlank() }
                ?: DISPLAY_NAME_NULL_STRING,
            displayName = fbUser?.displayName,
            photoUrl = fbUser?.photoUrl?.toString()
        )
    }

    private fun deleteShortClick(shortId: String): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid
        if (uid == null) {
            emit(ProfileScreenResult.DeleteShortError(SESSION_EXPIRED_ERROR))
            return@flow
        }
        emit(ProfileScreenResult.DeletingShort)
        try {
            videoRepository.deleteShort(uid = uid, shortId = shortId)
            commentsShortIdFlow.value = null
            emit(ProfileScreenResult.DeleteShortSuccess)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(ProfileScreenResult.DeleteShortError(e.message ?: DEFAULT_DELETE_SHORT_ERROR))
        }
    }

    private fun usernameChanged(action: ProfileScreenAction.UsernameChanged) = flow {
        val normalized = action.username.lowercase()
        val trimmed = normalized.trim()
        emit(ProfileScreenResult.EditUsernameUpdated(normalized))
        if (trimmed == action.currentUsername.trim().lowercase()) {
            emit(
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = normalized,
                    validationResult = UsernameValidationResult.CORRECT,
                    isUnchanged = true
                )
            )
        } else if (trimmed.isNotEmpty()) {
            delay(USERNAME_CHECK_DEBOUNCE_MS.milliseconds)
            val availability = userRepository.checkUsernameAvailable(trimmed)
            emit(
                ProfileScreenResult.EditUsernameChecked(
                    checkedUsername = normalized,
                    validationResult = availability,
                    isUnchanged = false
                )
            )
        }
    }

    private fun saveProfileClick(action: ProfileScreenAction.SaveProfileClick): Flow<ProfileScreenResult> =
        flow {
            val uid = authRepository.currentUser?.uid
            if (uid == null) {
                emit(ProfileScreenResult.SaveError(SESSION_EXPIRED_ERROR))
                return@flow
            }
            emit(ProfileScreenResult.Saving)
            val resolvedPhotoUrl = try {
                when {
                    action.selectedPhotoUri != null ->
                        userRepository.uploadProfilePhoto(uid, action.selectedPhotoUri)

                    action.removePhoto -> {
                        userRepository.deleteProfilePhoto(uid)
                        null
                    }

                    else -> action.currentPhotoUrl
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(ProfileScreenResult.SaveError(e.message ?: DEFAULT_PHOTO_UPLOAD_ERROR))
                return@flow
            }
            emitAll(
                userRepository.updateUserProfile(
                    uid = uid,
                    oldUsername = action.oldUsername,
                    newUsername = action.newUsername,
                    displayName = action.displayName,
                    bio = action.bio,
                    country = action.country,
                    photoUrl = resolvedPhotoUrl
                ).map { response ->
                    when (response) {
                        is UpdateProfileResponse.Loading -> ProfileScreenResult.Saving
                        is UpdateProfileResponse.Success -> {
                            videoRepository.syncAuthorProfileOnShorts(
                                authorUid = uid,
                                username = action.newUsername.trim(),
                                displayName = action.displayName.trim(),
                                photoUrl = resolvedPhotoUrl
                            )
                            ProfileScreenResult.SaveSuccess
                        }

                        is UpdateProfileResponse.UsernameError ->
                            ProfileScreenResult.SaveUsernameError(response.error)

                        is UpdateProfileResponse.CountryRequired ->
                            ProfileScreenResult.SaveCountryError

                        is UpdateProfileResponse.Error ->
                            ProfileScreenResult.SaveError(response.message)
                    }
                }
            )
        }

    private fun handleLoadMoreComments(
        shortId: String,
        afterCreatedAt: Long
    ): Flow<ProfileScreenResult> = flow {
        emit(ProfileScreenResult.CommentsLoadingMore)
        val nextPage = videoRepository.loadMoreComments(
            shortId = shortId,
            afterCreatedAt = afterCreatedAt
        )
        emit(
            ProfileScreenResult.CommentsPageLoaded(
                newComments = nextPage,
                hasMore = nextPage.size >= VideoRepository.COMMENTS_PAGE_SIZE
            )
        )
    }

    private fun handleShortViewed(
        shortVideo: ShortVideo,
        watchedMs: Long
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (shortVideo.authorUid == uid) return@flow
        val counted = videoRepository.recordShortView(uid, shortVideo, watchedMs)
        if (counted) {
            emit(ProfileScreenResult.ShortViewRecorded(shortVideo.shortId))
        }
    }

    private companion object {
        const val USERNAME_CHECK_DEBOUNCE_MS = 400L
        const val DEFAULT_PHOTO_UPLOAD_ERROR = "Failed to update profile photo"
        const val DEFAULT_DELETE_SHORT_ERROR = "Failed to delete Short."
        const val SESSION_EXPIRED_ERROR = "User session expired."
        const val PROFILE_NOT_FOUND_ERROR = "Profile not found."
        const val DEFAULT_COMMENT_SUBMIT_ERROR = "Unable to post comment."
        const val DISPLAY_NAME_REGEX = "[^a-z0-9._]"
        const val DISPLAY_NAME_REPLACEMENT_STRING = "_"
        const val DISPLAY_NAME_NULL_STRING = "user"
    }
}