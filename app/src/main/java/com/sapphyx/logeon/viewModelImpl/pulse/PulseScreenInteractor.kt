package com.sapphyx.logeon.viewModelImpl.pulse

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import java.util.Collections
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
class PulseScreenInteractor @Inject constructor(
    private val authRepository: AuthenticationRepository,
    private val userRepository: UserRepository,
    private val videoRepository: VideoRepository
) : BaseInteractor<PulseScreenAction, PulseScreenResult> {

    private val feedRefreshTrigger = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)
    private val activeCommentsSession = MutableStateFlow<Pair<String, CommentSortOption>?>(null)
    private val inFlightFollowUids = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightLikeShortIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightRepostShortIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightCommentLikeIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightReplyPageParentIds = Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile
    private var lastObservedUid: String? = null

    private val currentUidFlow: Flow<String> = authRepository.observeCurrentUserId()
        .onEach { uid ->
            val prev = lastObservedUid
            if (prev != null && prev != uid) {
                userRepository.clearUserCaches()
                videoRepository.clearSessionCaches()
            }
            lastObservedUid = uid
        }
        .distinctUntilChanged()

    override fun initResults(): Flow<PulseScreenResult> = merge(
        flowOf(PulseScreenResult.CacheFactoryReady(videoRepository.cacheDataSourceFactory)),
        currentUidFlow.map { uid -> PulseScreenResult.CurrentUserReady(uid) },
        observeRecommendedFeed(),
        observeActiveShortComments(),
        observeFollowingUids(),
        observeFollowerUids(),
    )

    override fun actionToResult(action: PulseScreenAction): Flow<PulseScreenResult> =
        when (action) {
            is PulseScreenAction.RefreshFeed -> {
                feedRefreshTrigger.tryEmit(true)
                flowOf(PulseScreenResult.FeedRefreshing)
            }

            is PulseScreenAction.RetryFeedLoad -> {
                feedRefreshTrigger.tryEmit(false)
                flowOf(PulseScreenResult.FeedLoading)
            }

            is PulseScreenAction.SearchClick ->
                flowOf(PulseScreenResult.NavigateToSearch)

            is PulseScreenAction.AuthorClick ->
                flowOf(
                    PulseScreenResult.NavigateToUser(
                        targetUid = action.authorUid,
                        isCurrentUser = action.authorUid == authRepository.currentUser?.uid
                    )
                )

            is PulseScreenAction.ToggleMuteClick ->
                flowOf(PulseScreenResult.MuteToggled)

            is PulseScreenAction.HideShortClick ->
                flowOf(PulseScreenResult.ShortHidden(action.shortId))

            is PulseScreenAction.ToggleLikeClick ->
                toggleLike(action.shortVideo, action.currentlyLiked)

            is PulseScreenAction.ToggleRepostClick ->
                toggleRepost(action.shortVideo, action.currentlyReposted)

            is PulseScreenAction.OpenCommentsClick -> {
                val defaultSort = CommentSortOption.MOST_POPULAR
                activeCommentsSession.value = action.shortVideo.shortId to defaultSort
                flowOf(PulseScreenResult.CommentsSheetOpened(action.shortVideo, defaultSort))
            }

            is PulseScreenAction.ChangeCommentSortOption -> {
                val shortId = activeCommentsSession.value?.first
                if (!shortId.isNullOrBlank()) {
                    activeCommentsSession.value = shortId to action.sortOption
                }
                flowOf(PulseScreenResult.CommentSortOptionChanged(action.sortOption))
            }

            is PulseScreenAction.CommentInputChanged ->
                flowOf(PulseScreenResult.CommentInputUpdated(action.text))

            is PulseScreenAction.ReplyToCommentClick ->
                flowOf(PulseScreenResult.ReplyingToCommentChanged(action.comment))

            is PulseScreenAction.CancelReplyClick ->
                flowOf(PulseScreenResult.ReplyingToCommentChanged(null))

            is PulseScreenAction.SubmitCommentClick ->
                submitComment(
                    shortVideo = action.shortVideo,
                    text = action.text,
                    replyingToComment = action.replyingToComment
                )

            is PulseScreenAction.ToggleCommentLikeClick ->
                toggleCommentLike(
                    shortId = action.shortId,
                    comment = action.comment,
                    currentlyLiked = action.currentlyLiked
                )

            is PulseScreenAction.ToggleRepliesExpandedClick ->
                toggleRepliesExpanded(
                    shortId = action.shortId,
                    parentCommentId = action.parentCommentId,
                    currentlyExpanded = action.currentlyExpanded
                )

            is PulseScreenAction.RequestDeleteCommentClick ->
                flowOf(PulseScreenResult.DeleteCommentConfirmationRequested(action.comment))

            is PulseScreenAction.DismissDeleteCommentDialog ->
                flowOf(PulseScreenResult.DeleteCommentConfirmationRequested(null))

            is PulseScreenAction.ConfirmDeleteCommentClick ->
                deleteComment(
                    shortId = action.shortId,
                    comment = action.comment
                )

            is PulseScreenAction.RecordWatchProgress ->
                recordWatch(action.shortVideo, action.watchedMs)

            is PulseScreenAction.LoadMoreFeed ->
                loadMoreRecommendedFeed()

            is PulseScreenAction.DismissCommentsClick -> {
                val dismissedShortId = activeCommentsSession.value?.first
                val uid = authRepository.currentUser?.uid.orEmpty()
                activeCommentsSession.value = null
                if (uid.isNotBlank() && !dismissedShortId.isNullOrBlank()) {
                    videoRepository.clearCommentLikeScope(uid = uid, shortId = dismissedShortId)
                }
                flowOf(PulseScreenResult.CommentsSheetDismissed)
            }

            is PulseScreenAction.PrecacheUpcomingShorts -> {
                videoRepository.precacheUpcomingShorts(action.videoUrls)
                emptyFlow()
            }

            is PulseScreenAction.FlushPendingUpdates -> flow {
                videoRepository.flushPendingUpdates()
            }

            is PulseScreenAction.LoadMoreComments ->
                loadMoreComments(
                    shortId = action.shortId,
                    sortOption = action.sortOption,
                    lastComment = action.lastComment
                )

            is PulseScreenAction.ShortViewed -> flow {
                val uid = authRepository.currentUser?.uid ?: return@flow
                videoRepository.recordShortView(
                    uid = uid,
                    short = action.shortVideo,
                    watchedMs = action.watchedMs
                )
            }

            is PulseScreenAction.ToggleFollowAuthorClick ->
                toggleFollowAuthor(action.authorUid, action.currentlyFollowing)

            is PulseScreenAction.TogglePinCommentClick ->
                togglePinComment(
                    shortVideo = action.shortVideo,
                    comment = action.comment,
                    shouldPin = action.shouldPin
                )

            is PulseScreenAction.LoadMoreRepliesClick ->
                loadMoreReplies(
                    shortId = action.shortId,
                    parentCommentId = action.parentCommentId,
                    lastCreatedAt = action.lastCreatedAt
                )
        }

    private fun observeRecommendedFeed(): Flow<PulseScreenResult> =
        combine(
            currentUidFlow,
            merge(
                feedRefreshTrigger.onStart { emit(false) },
                videoRepository.feedInvalidated.map { false }
            )
        ) { uid, forceRefresh -> uid to forceRefresh }
            .flatMapLatest { (uid, forceRefresh) ->
                flow {
                    if (!forceRefresh) {
                        emit(PulseScreenResult.FeedLoading)
                    }
                    val shorts = videoRepository.getRecommendedShorts(
                        uid = uid,
                        forceRefresh = forceRefresh
                    )
                    shorts.forEach { short ->
                        userRepository.seedProfileSummary(
                            uid = short.authorUid,
                            username = short.authorUsername,
                            displayName = short.authorDisplayName,
                            photoUrl = short.authorPhotoUrl
                        )
                    }

                    val (likedIds, repostedIds) = if (uid.isNotBlank() && shorts.isNotEmpty()) {
                        val ids = shorts.map { it.shortId }
                        coroutineScope {
                            val likedDeferred = async {
                                videoRepository.getLikedShortIds(uid = uid, shortIds = ids)
                            }
                            val repostedDeferred = async {
                                videoRepository.getRepostedShortIds(uid = uid, shortIds = ids)
                            }
                            likedDeferred.await() to repostedDeferred.await()
                        }
                    } else {
                        emptySet<String>() to emptySet()
                    }
                    emit(
                        PulseScreenResult.FeedLoaded(
                            shorts = shorts,
                            likedShortIds = likedIds,
                            repostedShortIds = repostedIds
                        )
                    )
                }.catch { throwable ->
                    if (throwable is CancellationException) throw throwable
                    emit(PulseScreenResult.FeedError(throwable.message ?: DEFAULT_FEED_ERROR))
                }
            }

    private fun observeActiveShortComments(): Flow<PulseScreenResult> =
        activeCommentsSession
            .flatMapLatest { session ->
                val shortId = session?.first
                val sortOption = session?.second ?: CommentSortOption.MOST_POPULAR
                if (shortId.isNullOrBlank()) {
                    emptyFlow()
                } else {
                    val uid = authRepository.currentUser?.uid.orEmpty()
                    videoRepository.observeShortComments(shortId, sortOption)
                        .map<List<ShortComment>, PulseScreenResult> { comments ->
                            comments.forEach { comment ->
                                userRepository.seedProfileSummary(
                                    uid = comment.authorUid,
                                    username = comment.authorUsername,
                                    displayName = comment.authorDisplayName,
                                    photoUrl = comment.authorPhotoUrl
                                )
                            }
                            val likedIds = if (uid.isNotBlank() && comments.isNotEmpty()) {
                                videoRepository.getLikedCommentIds(
                                    uid = uid,
                                    shortId = shortId,
                                    commentIds = comments.map { it.commentId }
                                )
                            } else {
                                emptySet()
                            }
                            PulseScreenResult.CommentsUpdated(
                                comments = comments,
                                likedCommentIds = likedIds
                            )
                        }
                        .catch { throwable ->
                            if (throwable is CancellationException) throw throwable
                            emit(PulseScreenResult.CommentsUpdated(emptyList(), emptySet()))
                        }
                }
            }

    private fun loadMoreComments(
        shortId: String,
        sortOption: CommentSortOption,
        lastComment: ShortComment
    ): Flow<PulseScreenResult> = flow {
        emit(PulseScreenResult.CommentsLoadingMore)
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
            val uid = authRepository.currentUser?.uid.orEmpty()
            val likedIds = if (uid.isNotBlank() && nextPage.isNotEmpty()) {
                videoRepository.getLikedCommentIds(
                    uid = uid,
                    shortId = shortId,
                    commentIds = nextPage.map { it.commentId }
                )
            } else {
                emptySet()
            }
            emit(
                PulseScreenResult.CommentsPageLoaded(
                    newComments = nextPage,
                    likedCommentIds = likedIds,
                    hasMore = nextPage.size >= VideoRepository.COMMENTS_PAGE_SIZE
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                PulseScreenResult.CommentsPageLoaded(
                    newComments = emptyList(),
                    likedCommentIds = emptySet(),
                    hasMore = true
                )
            )
        }
    }

    private fun toggleLike(
        shortVideo: ShortVideo,
        currentlyLiked: Boolean
    ): Flow<PulseScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (!inFlightLikeShortIds.add(shortVideo.shortId)) return@flow
        val optimisticLiked = !currentlyLiked
        emit(
            PulseScreenResult.LikeUpdated(
                shortId = shortVideo.shortId,
                isLiked = optimisticLiked,
                deltaCount = if (optimisticLiked) DELTA_COUNT_ADD else DELTA_COUNT_SUBTRACT
            )
        )
        try {
            videoRepository.toggleShortLike(
                uid = uid,
                short = shortVideo,
                currentlyLiked = currentlyLiked
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                PulseScreenResult.LikeUpdated(
                    shortId = shortVideo.shortId,
                    isLiked = currentlyLiked,
                    deltaCount = if (currentlyLiked) DELTA_COUNT_ADD else DELTA_COUNT_SUBTRACT
                )
            )
        } finally {
            inFlightLikeShortIds.remove(shortVideo.shortId)
        }
    }

    private fun toggleRepost(
        shortVideo: ShortVideo,
        currentlyReposted: Boolean
    ): Flow<PulseScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (!inFlightRepostShortIds.add(shortVideo.shortId)) return@flow
        val optimisticReposted = !currentlyReposted
        emit(
            PulseScreenResult.RepostUpdated(
                shortId = shortVideo.shortId,
                isReposted = optimisticReposted,
                deltaCount = if (optimisticReposted) DELTA_COUNT_ADD else DELTA_COUNT_SUBTRACT
            )
        )
        try {
            videoRepository.toggleShortRepost(
                uid = uid,
                short = shortVideo,
                currentlyReposted = currentlyReposted
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                PulseScreenResult.RepostUpdated(
                    shortId = shortVideo.shortId,
                    isReposted = currentlyReposted,
                    deltaCount = if (currentlyReposted) DELTA_COUNT_ADD else DELTA_COUNT_SUBTRACT
                )
            )
        } finally {
            inFlightRepostShortIds.remove(shortVideo.shortId)
        }
    }

    private fun submitComment(
        shortVideo: ShortVideo,
        text: String,
        replyingToComment: ShortComment?
    ): Flow<PulseScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@flow
        emit(PulseScreenResult.CommentSubmitting)
        try {
            val cachedProfile = userRepository.getCachedUserProfile(uid)
            val profile = cachedProfile
                ?: (userRepository.observeUserProfile(uid)
                    .firstOrNull { it !is UserProfileState.Loading } as? UserProfileState.Success)?.profile
                ?: UserProfile(
                    uid = uid,
                    username = authRepository.currentUser?.displayName
                        ?.lowercase()
                        ?.replace(SUBMIT_COMMENT_USER_OLD_VALUE, SUBMIT_COMMENT_USER_NEW_VALUE)
                        .orEmpty()
                        .ifBlank { DEFAULT_USERNAME }
                )
            val resolvedParentId = replyingToComment?.let {
                it.parentCommentId ?: it.commentId
            }
            val createdComment = videoRepository.addComment(
                short = shortVideo,
                authorProfile = profile,
                text = trimmed,
                parentCommentId = resolvedParentId,
                replyToUid = replyingToComment?.authorUid,
                replyToUsername = replyingToComment?.authorUsername?.takeIf { it.isNotBlank() }
            )
            emit(
                PulseScreenResult.CommentSubmitted(
                    shortId = shortVideo.shortId,
                    createdComment = createdComment
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(PulseScreenResult.CommentSubmitError(e.message ?: DEFAULT_COMMENT_ERROR))
        }
    }

    private fun toggleCommentLike(
        shortId: String,
        comment: ShortComment,
        currentlyLiked: Boolean
    ): Flow<PulseScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (!inFlightCommentLikeIds.add(comment.commentId)) return@flow
        val optimisticLiked = !currentlyLiked
        emit(
            PulseScreenResult.CommentLikeUpdated(
                commentId = comment.commentId,
                parentCommentId = comment.parentCommentId,
                isLiked = optimisticLiked,
                deltaCount = if (optimisticLiked) DELTA_COUNT_ADD else DELTA_COUNT_SUBTRACT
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
                PulseScreenResult.CommentLikeUpdated(
                    commentId = comment.commentId,
                    parentCommentId = comment.parentCommentId,
                    isLiked = currentlyLiked,
                    deltaCount = if (currentlyLiked) DELTA_COUNT_ADD else DELTA_COUNT_SUBTRACT
                )
            )
        } finally {
            inFlightCommentLikeIds.remove(comment.commentId)
        }
    }

    private fun toggleRepliesExpanded(
        shortId: String,
        parentCommentId: String,
        currentlyExpanded: Boolean
    ): Flow<PulseScreenResult> = flow {
        if (currentlyExpanded) {
            emit(
                PulseScreenResult.CommentRepliesVisibilityChanged(
                    parentCommentId = parentCommentId,
                    isExpanded = false
                )
            )
            return@flow
        }
        emit(PulseScreenResult.CommentRepliesLoading(parentCommentId))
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
            val uid = authRepository.currentUser?.uid.orEmpty()
            val likedReplyIds = if (uid.isNotBlank() && replies.isNotEmpty()) {
                videoRepository.getLikedCommentIds(
                    uid = uid,
                    shortId = shortId,
                    commentIds = replies.map { it.commentId }
                )
            } else {
                emptySet()
            }
            emit(
                PulseScreenResult.CommentRepliesLoaded(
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
                PulseScreenResult.CommentRepliesVisibilityChanged(
                    parentCommentId = parentCommentId,
                    isExpanded = false
                )
            )
        }
    }

    private fun loadMoreReplies(
        shortId: String,
        parentCommentId: String,
        lastCreatedAt: Long?
    ): Flow<PulseScreenResult> = flow {
        if (shortId.isBlank() || parentCommentId.isBlank()) return@flow
        if (lastCreatedAt != null && lastCreatedAt <= 0L) return@flow
        if (!inFlightReplyPageParentIds.add(parentCommentId)) return@flow
        emit(PulseScreenResult.CommentRepliesLoadingMore(parentCommentId))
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
            val uid = authRepository.currentUser?.uid.orEmpty()
            val likedReplyIds = if (uid.isNotBlank() && nextReplies.isNotEmpty()) {
                videoRepository.getLikedCommentIds(
                    uid = uid,
                    shortId = shortId,
                    commentIds = nextReplies.map { it.commentId }
                )
            } else {
                emptySet()
            }
            emit(
                PulseScreenResult.CommentRepliesPageLoaded(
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
                PulseScreenResult.CommentRepliesPageLoaded(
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

    private fun deleteComment(
        shortId: String,
        comment: ShortComment
    ): Flow<PulseScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        emit(PulseScreenResult.CommentDeleting(comment.commentId))
        try {
            val deletedCount = videoRepository.deleteComment(
                uid = uid,
                shortId = shortId,
                comment = comment
            )
            emit(
                PulseScreenResult.CommentDeleted(
                    shortId = shortId,
                    comment = comment,
                    deletedCount = deletedCount
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                PulseScreenResult.CommentDeleteError(
                    commentId = comment.commentId,
                    message = e.message ?: DEFAULT_COMMENT_DELETE_ERROR
                )
            )
        }
    }

    private fun recordWatch(
        shortVideo: ShortVideo,
        watchedMs: Long
    ): Flow<PulseScreenResult> = flow {
        if (watchedMs < MIN_WATCH_PROGRESS_MS) return@flow
        val uid = authRepository.currentUser?.uid ?: return@flow
        videoRepository.recordWatchProgress(
            uid = uid,
            short = shortVideo,
            watchedMs = watchedMs
        )
    }

    private fun toggleFollowAuthor(
        authorUid: String,
        currentlyFollowing: Boolean
    ): Flow<PulseScreenResult> = flow {
        val currentUid = authRepository.currentUser?.uid ?: return@flow
        if (currentUid == authorUid || authorUid.isBlank()) return@flow
        if (!inFlightFollowUids.add(authorUid)) return@flow
        val optimisticFollowing = !currentlyFollowing
        emit(
            PulseScreenResult.FollowUpdated(
                targetUid = authorUid,
                isFollowing = optimisticFollowing
            )
        )
        try {
            userRepository.toggleFollow(
                currentUid = currentUid,
                targetUid = authorUid,
                currentlyFollowing = currentlyFollowing
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                PulseScreenResult.FollowUpdated(
                    targetUid = authorUid,
                    isFollowing = currentlyFollowing
                )
            )
        } finally {
            inFlightFollowUids.remove(authorUid)
        }
    }

    private fun observeFollowingUids(): Flow<PulseScreenResult> =
        currentUidFlow.flatMapLatest { currentUid ->
            if (currentUid.isBlank()) {
                flowOf(PulseScreenResult.FollowingSetSynced(emptySet()))
            } else {
                userRepository.observeFollowingUids(currentUid).map { followingIds ->
                    PulseScreenResult.FollowingSetSynced(followingIds)
                }
            }
        }

    private fun observeFollowerUids(): Flow<PulseScreenResult> =
        currentUidFlow.flatMapLatest { currentUid ->
            if (currentUid.isBlank()) {
                flowOf(PulseScreenResult.FollowerSetSynced(emptySet()))
            } else {
                userRepository.observeFollowerUids(currentUid).map { followerIds ->
                    PulseScreenResult.FollowerSetSynced(followerIds)
                }
            }
        }

    private fun togglePinComment(
        shortVideo: ShortVideo,
        comment: ShortComment,
        shouldPin: Boolean
    ): Flow<PulseScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (shortVideo.authorUid != uid || !comment.parentCommentId.isNullOrBlank()) return@flow
        emit(
            PulseScreenResult.CommentPinUpdated(
                shortId = shortVideo.shortId,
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
                PulseScreenResult.CommentPinUpdated(
                    shortId = shortVideo.shortId,
                    commentId = comment.commentId,
                    isPinned = !shouldPin
                )
            )
            emit(
                PulseScreenResult.CommentPinError(
                    e.message ?: DEFAULT_COMMENT_PIN_ERROR
                )
            )
        }
    }

    private fun loadMoreRecommendedFeed(): Flow<PulseScreenResult> = flow {
        val uid = authRepository.currentUser?.uid.orEmpty()
        if (uid.isBlank()) return@flow
        emit(PulseScreenResult.FeedLoadingMore)
        val moreShorts = videoRepository.loadMoreRecommendedShorts(uid = uid)
        moreShorts.forEach { short ->
            userRepository.seedProfileSummary(
                uid = short.authorUid,
                username = short.authorUsername,
                displayName = short.authorDisplayName,
                photoUrl = short.authorPhotoUrl
            )
        }
        val (likedIds, repostedIds) = if (moreShorts.isNotEmpty()) {
            val ids = moreShorts.map { it.shortId }
            coroutineScope {
                val likedDeferred = async {
                    videoRepository.getLikedShortIds(uid = uid, shortIds = ids)
                }
                val repostedDeferred = async {
                    videoRepository.getRepostedShortIds(uid = uid, shortIds = ids)
                }
                likedDeferred.await() to repostedDeferred.await()
            }
        } else {
            emptySet<String>() to emptySet()
        }
        emit(
            PulseScreenResult.FeedMoreLoaded(
                shorts = moreShorts,
                likedShortIds = likedIds,
                repostedShortIds = repostedIds,
                hasMore = moreShorts.isNotEmpty()
            )
        )
    }.catch { throwable ->
        if (throwable is CancellationException) throw throwable
        emit(
            PulseScreenResult.FeedMoreLoaded(
                shorts = emptyList(),
                likedShortIds = emptySet(),
                repostedShortIds = emptySet(),
                hasMore = false
            )
        )
    }

    private companion object {
        const val DEFAULT_FEED_ERROR = "Unable to load Pulse feed."
        const val DEFAULT_COMMENT_ERROR = "Unable to post comment."
        const val DEFAULT_COMMENT_DELETE_ERROR = "Unable to delete comment."
        const val DEFAULT_USERNAME = "user"
        const val SUBMIT_COMMENT_USER_OLD_VALUE = " "
        const val SUBMIT_COMMENT_USER_NEW_VALUE = "_"
        const val DELTA_COUNT_ADD = 1L
        const val DELTA_COUNT_SUBTRACT = -1L
        const val DEFAULT_COMMENT_PIN_ERROR = "Unable to update pinned comment."
        const val MIN_WATCH_PROGRESS_MS = 500L
    }
}