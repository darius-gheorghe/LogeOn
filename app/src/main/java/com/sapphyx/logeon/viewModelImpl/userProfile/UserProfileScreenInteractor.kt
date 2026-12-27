package com.sapphyx.logeon.viewModelImpl.userProfile

import androidx.annotation.OptIn
import androidx.lifecycle.SavedStateHandle
import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.ui.model.ProfileShortItem
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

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

    private val commentsQueryFlow =
        MutableStateFlow<Pair<String, CommentSortOption>?>(null)

    private val inFlightLikeShortIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightRepostShortIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightCommentLikeIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightReplyPageParentIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val isFollowToggleInFlight = AtomicBoolean(false)

    @Volatile
    private var latestIsFollowing = false

    @Volatile
    private var isLoadingMoreShortsInFlight = false

    @Volatile
    private var isLoadingMoreRepostsInFlight = false

    private val currentUidFlow: Flow<String> = authRepository.observeCurrentUserId()
        .distinctUntilChanged()

    override fun initResults(): Flow<UserProfileScreenResult> {
        if (targetUid.isBlank()) {
            return flowOf(UserProfileScreenResult.ProfileError(DEFAULT_NOT_FOUND_ERROR))
        }
        val authScopedFlows = currentUidFlow.flatMapLatest { currentUid ->
            merge(
                flowOf(UserProfileScreenResult.CurrentUserReady(currentUid)),
                observeTargetFollowStatus(currentUid),
                observeTargetFollowerStatus(currentUid),
                observeTargetShorts(currentUid),
                observeTargetReposts(currentUid)
            )
        }
        return merge(
            flowOf(UserProfileScreenResult.CacheFactoryReady(videoRepository.cacheDataSourceFactory)),
            observeTargetProfile(),
            authScopedFlows,
            observeActiveShortComments()
        )
    }

    override fun actionToResult(action: UserProfileScreenAction): Flow<UserProfileScreenResult> =
        when (action) {
            is UserProfileScreenAction.BackClick ->
                flowOf(UserProfileScreenResult.NavigateBack)

            is UserProfileScreenAction.SelectMediaTab ->
                flowOf(UserProfileScreenResult.MediaTabSelected(action.tab))

            is UserProfileScreenAction.ShortClicked -> {
                clearActiveCommentLikeScope()
                flowOf(UserProfileScreenResult.ShortPlayerOpened(action.shortVideo))
            }

            is UserProfileScreenAction.CloseShortPlayerClick -> {
                clearActiveCommentLikeScope()
                flowOf(UserProfileScreenResult.ShortPlayerClosed)
            }

            is UserProfileScreenAction.ToggleLikeClick ->
                handleToggleLike(action.shortVideo, action.currentlyLiked)

            is UserProfileScreenAction.ToggleRepostClick ->
                handleToggleRepost(action.shortVideo, action.currentlyReposted)

            is UserProfileScreenAction.OpenCommentsClick -> {
                val defaultSort = CommentSortOption.MOST_POPULAR
                commentsQueryFlow.value = action.shortVideo.shortId to defaultSort
                flowOf(UserProfileScreenResult.CommentsSheetOpened(action.shortVideo, defaultSort))
            }

            is UserProfileScreenAction.DismissCommentsClick -> {
                clearActiveCommentLikeScope()
                flowOf(UserProfileScreenResult.CommentsSheetDismissed)
            }

            is UserProfileScreenAction.ChangeCommentSortOption -> {
                val currentShortId = commentsQueryFlow.value?.first
                if (!currentShortId.isNullOrBlank()) {
                    commentsQueryFlow.value = currentShortId to action.sortOption
                }
                flowOf(UserProfileScreenResult.CommentSortOptionChanged(action.sortOption))
            }

            is UserProfileScreenAction.LoadMoreComments ->
                handleLoadMoreComments(action.shortId, action.sortOption, action.lastComment)

            is UserProfileScreenAction.CommentInputChanged ->
                flowOf(UserProfileScreenResult.CommentInputUpdated(action.text))

            is UserProfileScreenAction.ReplyToCommentClick ->
                flowOf(UserProfileScreenResult.ReplyingToCommentChanged(action.comment))

            is UserProfileScreenAction.CancelReplyClick ->
                flowOf(UserProfileScreenResult.ReplyingToCommentChanged(null))

            is UserProfileScreenAction.SubmitCommentClick ->
                handleSubmitComment(action.shortVideo, action.text, action.replyingToComment)

            is UserProfileScreenAction.ToggleCommentLikeClick ->
                handleToggleCommentLike(action.shortId, action.comment, action.currentlyLiked)

            is UserProfileScreenAction.ToggleRepliesExpandedClick ->
                handleToggleRepliesExpanded(
                    shortId = action.shortId,
                    parentCommentId = action.parentCommentId,
                    currentlyExpanded = action.currentlyExpanded
                )

            is UserProfileScreenAction.RequestDeleteCommentClick ->
                flowOf(UserProfileScreenResult.DeleteCommentConfirmationRequested(action.comment))

            is UserProfileScreenAction.DismissDeleteCommentDialog ->
                flowOf(UserProfileScreenResult.DeleteCommentConfirmationRequested(null))

            is UserProfileScreenAction.ConfirmDeleteCommentClick ->
                handleDeleteComment(action.shortId, action.comment)

            is UserProfileScreenAction.RecordWatchProgress ->
                handleRecordWatchProgress(action.shortVideo, action.watchedMs)

            is UserProfileScreenAction.ToggleFollowClick -> handleToggleFollow()

            is UserProfileScreenAction.ShortViewed ->
                handleShortViewed(action.shortVideo, action.watchedMs)

            is UserProfileScreenAction.FollowingClick ->
                flowOf(UserProfileScreenResult.NavigateToFollowingList(uid = targetUid))

            is UserProfileScreenAction.FollowersClick ->
                flowOf(UserProfileScreenResult.NavigateToFollowerList(uid = targetUid))

            is UserProfileScreenAction.TogglePinCommentClick ->
                handleTogglePinComment(
                    shortVideo = action.shortVideo,
                    comment = action.comment,
                    shouldPin = action.shouldPin
                )

            is UserProfileScreenAction.LoadMoreShorts ->
                handleLoadMoreShorts(action.lastCreatedAt)

            is UserProfileScreenAction.LoadMoreReposts ->
                handleLoadMoreReposts(action.lastRepostedAt)

            is UserProfileScreenAction.PrecacheUpcomingShorts -> {
                videoRepository.precacheUpcomingShorts(action.videoUrls)
                emptyFlow()
            }

            is UserProfileScreenAction.FlushPendingUpdates -> flow {
                videoRepository.flushPendingUpdates()
            }

            is UserProfileScreenAction.LoadMoreRepliesClick ->
                handleLoadMoreReplies(
                    shortId = action.shortId,
                    parentCommentId = action.parentCommentId,
                    lastCreatedAt = action.lastCreatedAt
                )

            is UserProfileScreenAction.ShortLongClicked ->
                flowOf(UserProfileScreenResult.ShortPreviewOpened(action.shortVideo))

            is UserProfileScreenAction.DismissShortPreviewClick ->
                flowOf(UserProfileScreenResult.ShortPreviewClosed)
        }

    fun createInitialState(): UserProfileScreenState {
        if (targetUid.isBlank()) return UserProfileScreenState()

        val initialProfile = userRepository.getCachedUserProfile(targetUid)
            ?: UserProfile(uid = targetUid)

        return UserProfileScreenState(
            isLoading = false,
            profile = initialProfile,
            age = initialProfile.calculateAge()
        )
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

    private fun observeTargetFollowStatus(currentUid: String): Flow<UserProfileScreenResult> {
        if (currentUid.isBlank() || currentUid == targetUid) {
            latestIsFollowing = false
            return flowOf(UserProfileScreenResult.FollowStatusUpdated(false))
        }
        return userRepository.observeIsFollowing(currentUid, targetUid).map { following ->
            latestIsFollowing = following
            UserProfileScreenResult.FollowStatusUpdated(following)
        }
    }

    private fun observeTargetShorts(currentUid: String): Flow<UserProfileScreenResult> =
        videoRepository.observeUserShorts(targetUid).map { state ->
            when (state) {
                is UserShortsState.Loading -> UserProfileScreenResult.ShortsLoading
                is UserShortsState.Success -> {
                    val shortIds = state.shortVideos.map { it.shortId }
                    val likedIds = if (currentUid.isNotBlank() && shortIds.isNotEmpty()) {
                        videoRepository.getLikedShortIds(
                            uid = currentUid,
                            shortIds = shortIds
                        )
                    } else {
                        emptySet()
                    }
                    val repostedIds = if (currentUid.isNotBlank() && shortIds.isNotEmpty()) {
                        videoRepository.getRepostedShortIds(
                            uid = currentUid,
                            shortIds = shortIds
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
                        likedShortIds = likedIds,
                        repostedShortIds = repostedIds
                    )
                }

                is UserShortsState.Error -> UserProfileScreenResult.ShortsError(state.message)
            }
        }

    private fun observeTargetReposts(currentUid: String): Flow<UserProfileScreenResult> =
        videoRepository.observeUserRepostedShorts(targetUid).map { state ->
            when (state) {
                is UserShortsState.Loading -> UserProfileScreenResult.RepostsLoading
                is UserShortsState.Success -> {
                    val shortIds = state.shortVideos.map { it.shortId }
                    val likedIds = if (currentUid.isNotBlank() && shortIds.isNotEmpty()) {
                        videoRepository.getLikedShortIds(
                            uid = currentUid,
                            shortIds = shortIds
                        )
                    } else {
                        emptySet()
                    }
                    val repostedIds = if (currentUid.isNotBlank() && shortIds.isNotEmpty()) {
                        videoRepository.getRepostedShortIds(
                            uid = currentUid,
                            shortIds = shortIds
                        )
                    } else {
                        emptySet()
                    }
                    UserProfileScreenResult.RepostsLoaded(
                        items = state.shortVideos.map { short ->
                            ProfileShortItem(
                                shortVideo = short,
                                formattedDuration = videoRepository.formatDurationSeconds(short.durationMs)
                            )
                        },
                        likedShortIds = likedIds,
                        repostedShortIds = repostedIds
                    )
                }

                is UserShortsState.Error -> UserProfileScreenResult.RepostsError(state.message)
            }
        }

    private fun observeActiveShortComments(): Flow<UserProfileScreenResult> =
        commentsQueryFlow.flatMapLatest { query ->
            if (query == null || query.first.isBlank()) {
                emptyFlow()
            } else {
                val (shortId, sortOption) = query
                videoRepository.observeShortComments(shortId, sortOption)
                    .map<List<ShortComment>, UserProfileScreenResult> { comments ->
                        comments.forEach { comment ->
                            userRepository.seedProfileSummary(
                                uid = comment.authorUid,
                                username = comment.authorUsername,
                                displayName = comment.authorDisplayName,
                                photoUrl = comment.authorPhotoUrl
                            )
                        }
                        val uid = authRepository.currentUser?.uid
                        val likedIds = if (uid != null && comments.isNotEmpty()) {
                            videoRepository.getLikedCommentIds(
                                uid = uid,
                                shortId = shortId,
                                commentIds = comments.map { it.commentId }
                            )
                        } else {
                            emptySet()
                        }
                        UserProfileScreenResult.CommentsUpdated(
                            comments = comments,
                            likedCommentIds = likedIds
                        )
                    }
                    .catch { throwable ->
                        if (throwable is CancellationException) throw throwable
                        emit(UserProfileScreenResult.CommentsUpdated(emptyList()))
                    }
            }
        }

    private fun handleToggleLike(
        shortVideo: ShortVideo,
        currentlyLiked: Boolean
    ): Flow<UserProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (!inFlightLikeShortIds.add(shortVideo.shortId)) return@flow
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
        } finally {
            inFlightLikeShortIds.remove(shortVideo.shortId)
        }
    }

    private fun handleToggleRepost(
        shortVideo: ShortVideo,
        currentlyReposted: Boolean
    ): Flow<UserProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (!inFlightRepostShortIds.add(shortVideo.shortId)) return@flow
        val targetReposted = !currentlyReposted
        val delta = if (targetReposted) 1L else -1L
        emit(
            UserProfileScreenResult.RepostUpdated(
                shortId = shortVideo.shortId,
                isReposted = targetReposted,
                deltaCount = delta
            )
        )
        try {
            videoRepository.toggleShortRepost(uid, shortVideo, currentlyReposted)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                UserProfileScreenResult.RepostUpdated(
                    shortId = shortVideo.shortId,
                    isReposted = currentlyReposted,
                    deltaCount = -delta
                )
            )
        } finally {
            inFlightRepostShortIds.remove(shortVideo.shortId)
        }
    }

    private fun handleSubmitComment(
        shortVideo: ShortVideo,
        rawText: String,
        replyingToComment: ShortComment?
    ): Flow<UserProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return@flow
        emit(UserProfileScreenResult.CommentSubmitting)
        try {
            val authorProfile = resolveCurrentUserProfile(uid)
            val parentCommentId = replyingToComment?.let { target ->
                target.parentCommentId?.takeIf { it.isNotBlank() } ?: target.commentId
            }
            val createdComment = videoRepository.addComment(
                short = shortVideo,
                authorProfile = authorProfile,
                text = trimmed,
                parentCommentId = parentCommentId,
                replyToUid = replyingToComment?.authorUid,
                replyToUsername = replyingToComment?.authorUsername
            )
            emit(
                UserProfileScreenResult.CommentSubmitted(
                    shortId = shortVideo.shortId,
                    createdComment = createdComment
                )
            )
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

    private fun handleToggleCommentLike(
        shortId: String,
        comment: ShortComment,
        currentlyLiked: Boolean
    ): Flow<UserProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (!inFlightCommentLikeIds.add(comment.commentId)) return@flow
        val targetLiked = !currentlyLiked
        val delta = if (targetLiked) 1L else -1L
        emit(
            UserProfileScreenResult.CommentLikeUpdated(
                commentId = comment.commentId,
                parentCommentId = comment.parentCommentId,
                isLiked = targetLiked,
                deltaCount = delta
            )
        )
        try {
            videoRepository.toggleCommentLike(
                uid = uid,
                shortId = shortId,
                commentId = comment.commentId,
                currentlyLiked = currentlyLiked
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                UserProfileScreenResult.CommentLikeUpdated(
                    commentId = comment.commentId,
                    parentCommentId = comment.parentCommentId,
                    isLiked = currentlyLiked,
                    deltaCount = -delta
                )
            )
        } finally {
            inFlightCommentLikeIds.remove(comment.commentId)
        }
    }

    private fun handleToggleRepliesExpanded(
        shortId: String,
        parentCommentId: String,
        currentlyExpanded: Boolean
    ): Flow<UserProfileScreenResult> = flow {
        if (currentlyExpanded) {
            emit(
                UserProfileScreenResult.CommentRepliesVisibilityChanged(
                    parentCommentId = parentCommentId,
                    isExpanded = false
                )
            )
            return@flow
        }
        emit(UserProfileScreenResult.CommentRepliesLoading(parentCommentId))
        try {
            val replies = videoRepository.getCommentReplies(
                shortId = shortId,
                parentCommentId = parentCommentId
            )
            replies.forEach { comment ->
                userRepository.seedProfileSummary(
                    uid = comment.authorUid,
                    username = comment.authorUsername,
                    displayName = comment.authorDisplayName,
                    photoUrl = comment.authorPhotoUrl
                )
            }
            val uid = authRepository.currentUser?.uid
            val likedReplyIds = if (uid != null && replies.isNotEmpty()) {
                videoRepository.getLikedCommentIds(
                    uid = uid,
                    shortId = shortId,
                    commentIds = replies.map { it.commentId }
                )
            } else {
                emptySet()
            }
            emit(
                UserProfileScreenResult.CommentRepliesLoaded(
                    parentCommentId = parentCommentId,
                    replies = replies,
                    likedCommentIds = likedReplyIds,
                    hasMore = replies.size >= VideoRepository.REPLIES_PAGE_SIZE.toInt()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                UserProfileScreenResult.CommentRepliesVisibilityChanged(
                    parentCommentId = parentCommentId,
                    isExpanded = false
                )
            )
        }
    }

    private fun handleLoadMoreReplies(
        shortId: String,
        parentCommentId: String,
        lastCreatedAt: Long?
    ): Flow<UserProfileScreenResult> = flow {
        if (shortId.isBlank() || parentCommentId.isBlank()) return@flow
        if (lastCreatedAt != null && lastCreatedAt <= 0L) return@flow
        if (!inFlightReplyPageParentIds.add(parentCommentId)) return@flow
        emit(UserProfileScreenResult.CommentRepliesLoadingMore(parentCommentId))
        try {
            val nextReplies = videoRepository.getCommentReplies(
                shortId = shortId,
                parentCommentId = parentCommentId,
                lastCreatedAt = lastCreatedAt
            )
            nextReplies.forEach { comment ->
                userRepository.seedProfileSummary(
                    uid = comment.authorUid,
                    username = comment.authorUsername,
                    displayName = comment.authorDisplayName,
                    photoUrl = comment.authorPhotoUrl
                )
            }
            val uid = authRepository.currentUser?.uid
            val likedReplyIds = if (uid != null && nextReplies.isNotEmpty()) {
                videoRepository.getLikedCommentIds(
                    uid = uid,
                    shortId = shortId,
                    commentIds = nextReplies.map { it.commentId }
                )
            } else {
                emptySet()
            }
            emit(
                UserProfileScreenResult.CommentRepliesPageLoaded(
                    parentCommentId = parentCommentId,
                    newReplies = nextReplies,
                    likedCommentIds = likedReplyIds,
                    hasMore = nextReplies.size >= VideoRepository.REPLIES_PAGE_SIZE.toInt()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                UserProfileScreenResult.CommentRepliesPageLoaded(
                    parentCommentId = parentCommentId,
                    newReplies = emptyList(),
                    likedCommentIds = emptySet(),
                    hasMore = true
                )
            )
        } finally {
            inFlightReplyPageParentIds.remove(parentCommentId)
        }
    }

    private fun handleDeleteComment(
        shortId: String,
        comment: ShortComment
    ): Flow<UserProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        emit(UserProfileScreenResult.CommentDeleting(comment.commentId))
        try {
            val deletedCount = videoRepository.deleteComment(
                uid = uid,
                shortId = shortId,
                comment = comment
            )
            emit(
                UserProfileScreenResult.CommentDeleted(
                    shortId = shortId,
                    comment = comment,
                    deletedCount = deletedCount
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                UserProfileScreenResult.CommentDeleteError(
                    commentId = comment.commentId,
                    message = e.message ?: DEFAULT_COMMENT_DELETE_ERROR
                )
            )
        }
    }

    private fun handleRecordWatchProgress(
        shortVideo: ShortVideo,
        watchedMs: Long
    ): Flow<UserProfileScreenResult> {
        if (watchedMs < MIN_WATCH_PROGRESS_MS) return emptyFlow()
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
        sortOption: CommentSortOption,
        lastComment: ShortComment
    ): Flow<UserProfileScreenResult> = flow {
        emit(UserProfileScreenResult.CommentsLoadingMore)
        try {
            val nextPage = videoRepository.loadMoreComments(
                shortId = shortId,
                sortOption = sortOption,
                lastComment = lastComment
            )
            nextPage.forEach { comment ->
                userRepository.seedProfileSummary(
                    uid = comment.authorUid,
                    username = comment.authorUsername,
                    displayName = comment.authorDisplayName,
                    photoUrl = comment.authorPhotoUrl
                )
            }

            val uid = authRepository.currentUser?.uid
            val likedIds = if (uid != null && nextPage.isNotEmpty()) {
                videoRepository.getLikedCommentIds(
                    uid = uid,
                    shortId = shortId,
                    commentIds = nextPage.map { it.commentId }
                )
            } else {
                emptySet()
            }
            emit(
                UserProfileScreenResult.CommentsPageLoaded(
                    newComments = nextPage,
                    likedCommentIds = likedIds,
                    hasMore = nextPage.size >= VideoRepository.COMMENTS_PAGE_SIZE
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                UserProfileScreenResult.CommentsPageLoaded(
                    newComments = emptyList(),
                    likedCommentIds = emptySet(),
                    hasMore = true
                )
            )
        }
    }

    private fun handleToggleFollow(): Flow<UserProfileScreenResult> = flow {
        val currentUid = authRepository.currentUser?.uid ?: return@flow
        if (currentUid == targetUid) return@flow
        if (!isFollowToggleInFlight.compareAndSet(false, true)) return@flow
        val previousFollowing = latestIsFollowing
        emit(UserProfileScreenResult.FollowUpdating)
        try {
            val updatedFollowing = userRepository.toggleFollow(
                currentUid = currentUid,
                targetUid = targetUid,
                currentlyFollowing = previousFollowing
            )
            latestIsFollowing = updatedFollowing
            emit(UserProfileScreenResult.FollowToggleCompleted(isFollowing = updatedFollowing))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                UserProfileScreenResult.FollowToggleError(
                    e.message ?: DEFAULT_FOLLOW_ERROR
                )
            )
        } finally {
            isFollowToggleInFlight.set(false)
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

    private fun observeTargetFollowerStatus(currentUid: String): Flow<UserProfileScreenResult> {
        if (currentUid.isBlank() || currentUid == targetUid) {
            return flowOf(UserProfileScreenResult.FollowerStatusUpdated(false))
        }
        return userRepository.observeFollowerUids(currentUid).map { followerIds ->
            UserProfileScreenResult.FollowerStatusUpdated(targetUid in followerIds)
        }
    }

    private fun handleTogglePinComment(
        shortVideo: ShortVideo,
        comment: ShortComment,
        shouldPin: Boolean
    ): Flow<UserProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (shortVideo.authorUid != uid || !comment.parentCommentId.isNullOrBlank()) return@flow
        emit(
            UserProfileScreenResult.CommentPinUpdated(
                commentId = comment.commentId,
                isPinned = shouldPin
            )
        )
        try {
            videoRepository.togglePinComment(
                uid = uid,
                short = shortVideo,
                comment = comment,
                shouldPin = shouldPin
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                UserProfileScreenResult.CommentPinUpdated(
                    commentId = comment.commentId,
                    isPinned = !shouldPin
                )
            )
            emit(
                UserProfileScreenResult.CommentPinError(
                    e.message ?: DEFAULT_COMMENT_PIN_ERROR
                )
            )
        }
    }

    private fun handleLoadMoreShorts(
        lastCreatedAt: Long
    ): Flow<UserProfileScreenResult> = flow {
        if (targetUid.isBlank() || lastCreatedAt <= 0L || isLoadingMoreShortsInFlight) return@flow
        isLoadingMoreShortsInFlight = true
        emit(UserProfileScreenResult.ShortsLoadingMore)
        try {
            val nextShorts = videoRepository.loadMoreUserShorts(
                uid = targetUid,
                lastCreatedAt = lastCreatedAt
            )
            val currentUid = authRepository.currentUser?.uid.orEmpty()
            val shortIds = nextShorts.map { it.shortId }
            val likedIds = if (currentUid.isNotBlank() && shortIds.isNotEmpty()) {
                videoRepository.getLikedShortIds(uid = currentUid, shortIds = shortIds)
            } else {
                emptySet()
            }
            val repostedIds = if (currentUid.isNotBlank() && shortIds.isNotEmpty()) {
                videoRepository.getRepostedShortIds(uid = currentUid, shortIds = shortIds)
            } else {
                emptySet()
            }
            emit(
                UserProfileScreenResult.ShortsPageLoaded(
                    newShortItems = nextShorts.map { video ->
                        ProfileShortItem(
                            shortVideo = video,
                            formattedDuration = videoRepository.formatDurationSeconds(video.durationMs)
                        )
                    },
                    likedShortIds = likedIds,
                    repostedShortIds = repostedIds,
                    hasMore = nextShorts.size >= VideoRepository.PROFILE_SHORTS_PAGE_SIZE.toInt()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                UserProfileScreenResult.ShortsPageLoaded(
                    newShortItems = emptyList(),
                    hasMore = false
                )
            )
        } finally {
            isLoadingMoreShortsInFlight = false
        }
    }

    private fun handleLoadMoreReposts(
        lastRepostedAt: Long?
    ): Flow<UserProfileScreenResult> = flow {
        if (targetUid.isBlank() || isLoadingMoreRepostsInFlight) return@flow
        isLoadingMoreRepostsInFlight = true
        emit(UserProfileScreenResult.RepostsLoadingMore)
        try {
            val page = videoRepository.loadMoreUserRepostedShorts(
                uid = targetUid,
                lastRepostedAt = lastRepostedAt
            )
            val currentUid = authRepository.currentUser?.uid.orEmpty()
            val shortIds = page.shorts.map { it.shortId }
            val likedIds = if (currentUid.isNotBlank() && shortIds.isNotEmpty()) {
                videoRepository.getLikedShortIds(uid = currentUid, shortIds = shortIds)
            } else {
                emptySet()
            }
            val repostedIds = if (currentUid.isNotBlank() && shortIds.isNotEmpty()) {
                videoRepository.getRepostedShortIds(uid = currentUid, shortIds = shortIds)
            } else {
                emptySet()
            }
            emit(
                UserProfileScreenResult.RepostsPageLoaded(
                    newRepostItems = page.shorts.map { video ->
                        ProfileShortItem(
                            shortVideo = video,
                            formattedDuration = videoRepository.formatDurationSeconds(video.durationMs)
                        )
                    },
                    likedShortIds = likedIds,
                    repostedShortIds = repostedIds,
                    lastRepostedAt = page.lastRepostedAt,
                    hasMore = page.hasMore
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                UserProfileScreenResult.RepostsPageLoaded(
                    newRepostItems = emptyList(),
                    lastRepostedAt = lastRepostedAt,
                    hasMore = false
                )
            )
        } finally {
            isLoadingMoreRepostsInFlight = false
        }
    }

    private fun clearActiveCommentLikeScope() {
        val dismissedShortId = commentsQueryFlow.value?.first
        val uid = authRepository.currentUser?.uid.orEmpty()
        commentsQueryFlow.value = null
        if (uid.isNotBlank() && !dismissedShortId.isNullOrBlank()) {
            videoRepository.clearCommentLikeScope(uid = uid, shortId = dismissedShortId)
        }
    }

    private companion object {
        const val DEFAULT_NOT_FOUND_ERROR = "User profile not found."
        const val DEFAULT_COMMENT_SUBMIT_ERROR = "Unable to post comment."
        const val DEFAULT_COMMENT_DELETE_ERROR = "Unable to delete comment."
        const val DISPLAY_NAME_REGEX = "[^a-z0-9._]"
        const val DISPLAY_NAME_REPLACEMENT_STRING = "_"
        const val DISPLAY_NAME_NULL_STRING = "user"
        const val DEFAULT_FOLLOW_ERROR = "Unable to update follow status."
        const val DEFAULT_COMMENT_PIN_ERROR = "Unable to update pinned comment."
        const val MIN_WATCH_PROGRESS_MS = 500L
    }
}