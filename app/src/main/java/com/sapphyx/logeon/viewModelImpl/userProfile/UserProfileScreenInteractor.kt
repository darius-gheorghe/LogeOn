package com.sapphyx.logeon.viewModelImpl.userProfile

import androidx.annotation.OptIn
import androidx.lifecycle.SavedStateHandle
import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.viewModel.BaseInteractor
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlin.coroutines.cancellation.CancellationException

@kotlin.OptIn(ExperimentalCoroutinesApi::class)
@OptIn(UnstableApi::class)
class UserProfileScreenInteractor @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val authRepository: AuthenticationRepository,
    private val userRepository: UserRepository,
    private val videoRepository: VideoRepository
) : BaseInteractor<UserProfileScreenAction, UserProfileScreenResult> {

    private val targetUid: String =
        savedStateHandle.get<String>(ParameterizedDestination.UserProfile.ARG_UID).orEmpty()

    private val commentsShortIdFlow = MutableStateFlow<String?>(null)

    private var latestIsFollowing = false

    override fun initResults(): Flow<UserProfileScreenResult> {
        if (targetUid.isBlank()) {
            return flowOf(UserProfileScreenResult.ProfileError(DEFAULT_NOT_FOUND_ERROR))
        }
        return merge(
            flowOf(UserProfileScreenResult.CacheFactoryReady(videoRepository.cacheDataSourceFactory)),
            observeTargetProfile(),
            observeTargetShorts(),
            observeActiveShortComments(),
            observeTargetFollowStatus(),
            observeTargetFollowerStatus(),
        )
    }

    override fun actionToResult(action: UserProfileScreenAction): Flow<UserProfileScreenResult> =
        when (action) {
            is UserProfileScreenAction.BackClick ->
                flowOf(UserProfileScreenResult.NavigateBack)

            is UserProfileScreenAction.ShortClicked -> {
                commentsShortIdFlow.value = null
                flowOf(UserProfileScreenResult.ShortPlayerOpened(action.shortVideo))
            }

            is UserProfileScreenAction.CloseShortPlayerClick -> {
                commentsShortIdFlow.value = null
                flowOf(UserProfileScreenResult.ShortPlayerClosed)
            }

            is UserProfileScreenAction.ToggleLikeClick ->
                handleToggleLike(action.shortVideo, action.currentlyLiked)

            is UserProfileScreenAction.OpenCommentsClick -> {
                commentsShortIdFlow.value = action.shortVideo.shortId
                flowOf(UserProfileScreenResult.CommentsSheetOpened(action.shortVideo))
            }

            is UserProfileScreenAction.DismissCommentsClick -> {
                commentsShortIdFlow.value = null
                flowOf(UserProfileScreenResult.CommentsSheetDismissed)
            }

            is UserProfileScreenAction.CommentInputChanged ->
                flowOf(UserProfileScreenResult.CommentInputUpdated(action.text))

            is UserProfileScreenAction.SubmitCommentClick ->
                handleSubmitComment(action.shortVideo, action.text)

            is UserProfileScreenAction.RecordWatchProgress ->
                handleRecordWatchProgress(action.shortVideo, action.watchedMs)

            is UserProfileScreenAction.LoadMoreComments ->
                handleLoadMoreComments(action.shortId, action.afterCreatedAt)

            is UserProfileScreenAction.ToggleFollowClick -> handleToggleFollow()

            is UserProfileScreenAction.ShortViewed ->
                handleShortViewed(action.shortVideo, action.watchedMs)

            is UserProfileScreenAction.FollowingClick ->
                flowOf(UserProfileScreenResult.NavigateToFollowingList(uid = targetUid))

            is UserProfileScreenAction.FollowersClick ->
                flowOf(UserProfileScreenResult.NavigateToFollowerList(uid = targetUid))

        }

    private fun observeTargetProfile(): Flow<UserProfileScreenResult> =
        userRepository.observeUserProfile(targetUid).map { state ->
            when (state) {
                is UserProfileState.Loading -> UserProfileScreenResult.ProfileLoading
                is UserProfileState.Success -> UserProfileScreenResult.ProfileLoaded(state.profile)
                is UserProfileState.NotFound ->
                    UserProfileScreenResult.ProfileError(DEFAULT_NOT_FOUND_ERROR)

                is UserProfileState.Error -> UserProfileScreenResult.ProfileError(state.message)
            }
        }

    private fun observeTargetFollowStatus(): Flow<UserProfileScreenResult> {
        val currentUid = authRepository.currentUser?.uid.orEmpty()
        if (currentUid.isBlank() || currentUid == targetUid) {
            return flowOf(UserProfileScreenResult.FollowStatusUpdated(false))
        }
        return userRepository.observeIsFollowing(currentUid, targetUid).map { following ->
            latestIsFollowing = following
            UserProfileScreenResult.FollowStatusUpdated(following)
        }
    }

    private fun observeTargetShorts(): Flow<UserProfileScreenResult> =
        videoRepository.observeUserShorts(targetUid).map { state ->
            when (state) {
                is UserShortsState.Loading -> UserProfileScreenResult.ShortsLoading
                is UserShortsState.Success -> {
                    val currentUid = authRepository.currentUser?.uid.orEmpty()
                    val likedIds = if (currentUid.isNotBlank() && state.shortVideos.isNotEmpty()) {
                        videoRepository.getLikedShortIds(
                            uid = currentUid,
                            shortIds = state.shortVideos.map { it.shortId }
                        )
                    } else {
                        emptySet()
                    }
                    UserProfileScreenResult.ShortsLoaded(
                        items = state.shortVideos.map { short ->
                            ProfileShortItem(
                                shortVideo = short,
                                formattedDuration = videoRepository.formatDurationSeconds(short.durationMs)
                            )
                        },
                        likedShortIds = likedIds
                    )
                }

                is UserShortsState.Error -> UserProfileScreenResult.ShortsError(state.message)
            }
        }

    private fun observeActiveShortComments(): Flow<UserProfileScreenResult> =
        commentsShortIdFlow.flatMapLatest { shortId ->
            if (shortId.isNullOrBlank()) {
                flowOf(UserProfileScreenResult.CommentsUpdated(emptyList()))
            } else {
                videoRepository.observeShortComments(shortId)
                    .map<_, UserProfileScreenResult> { comments ->
                        UserProfileScreenResult.CommentsUpdated(comments)
                    }
                    .catch { emit(UserProfileScreenResult.CommentsUpdated(emptyList())) }
            }
        }

    private fun handleToggleLike(
        shortVideo: ShortVideo,
        currentlyLiked: Boolean
    ): Flow<UserProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        val targetLiked = !currentlyLiked
        val delta = if (targetLiked) 1L else -1L
        emit(
            UserProfileScreenResult.LikeUpdated(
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
                UserProfileScreenResult.LikeUpdated(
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
    ): Flow<UserProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return@flow

        emit(UserProfileScreenResult.CommentSubmitting)
        try {
            val authorProfile = resolveCurrentUserProfile(uid)
            videoRepository.addComment(shortVideo, authorProfile, trimmed)
            emit(UserProfileScreenResult.CommentSubmitted(shortVideo.shortId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                UserProfileScreenResult.CommentSubmitError(
                    e.message ?: DEFAULT_COMMENT_SUBMIT_ERROR
                )
            )
        }
    }

    private fun handleRecordWatchProgress(
        shortVideo: ShortVideo,
        watchedMs: Long
    ): Flow<UserProfileScreenResult> {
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

    private fun handleLoadMoreComments(
        shortId: String,
        afterCreatedAt: Long
    ): Flow<UserProfileScreenResult> = flow {
        emit(UserProfileScreenResult.CommentsLoadingMore)
        val nextPage = videoRepository.loadMoreComments(
            shortId = shortId,
            afterCreatedAt = afterCreatedAt
        )
        emit(
            UserProfileScreenResult.CommentsPageLoaded(
                newComments = nextPage,
                hasMore = nextPage.size >= VideoRepository.COMMENTS_PAGE_SIZE
            )
        )
    }

    private fun handleToggleFollow(): Flow<UserProfileScreenResult> = flow {
        val currentUid = authRepository.currentUser?.uid ?: return@flow
        if (currentUid == targetUid) return@flow
        val previousFollowing = latestIsFollowing
        emit(UserProfileScreenResult.FollowUpdating)
        try {
            val updatedFollowing = userRepository.toggleFollow(
                currentUid = currentUid,
                targetUid = targetUid,
                currentlyFollowing = previousFollowing
            )
            latestIsFollowing = updatedFollowing
            val delta = if (updatedFollowing && !previousFollowing) 1L
            else if (!updatedFollowing && previousFollowing) -1L
            else 0L
            emit(
                UserProfileScreenResult.FollowToggleCompleted(
                    isFollowing = updatedFollowing,
                    deltaFollowers = delta
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                UserProfileScreenResult.FollowToggleError(
                    e.message ?: DEFAULT_FOLLOW_ERROR
                )
            )
        }
    }

    private fun handleShortViewed(
        shortVideo: ShortVideo,
        watchedMs: Long
    ): Flow<UserProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (shortVideo.authorUid == uid) return@flow
        val counted = videoRepository.recordShortView(uid, shortVideo, watchedMs)
        if (counted) {
            emit(UserProfileScreenResult.ShortViewRecorded(shortVideo.shortId))
        }
    }

    private fun observeTargetFollowerStatus(): Flow<UserProfileScreenResult> {
        val currentUid = authRepository.currentUser?.uid.orEmpty()
        if (currentUid.isBlank() || currentUid == targetUid) {
            return flowOf(UserProfileScreenResult.FollowerStatusUpdated(false))
        }
        return flow {
            userRepository.ensureFollowerIdsLoaded(currentUid)
            emitAll(
                userRepository.followerUidsFlow.map { followerIds ->
                    UserProfileScreenResult.FollowerStatusUpdated(targetUid in followerIds)
                }
            )
        }
    }

    private companion object {
        const val DEFAULT_NOT_FOUND_ERROR = "User profile not found."
        const val DEFAULT_COMMENT_SUBMIT_ERROR = "Unable to post comment."
        const val DISPLAY_NAME_REGEX = "[^a-z0-9._]"
        const val DISPLAY_NAME_REPLACEMENT_STRING = "_"
        const val DISPLAY_NAME_NULL_STRING = "user"
        const val DEFAULT_FOLLOW_ERROR = "Unable to update follow status."
    }
}