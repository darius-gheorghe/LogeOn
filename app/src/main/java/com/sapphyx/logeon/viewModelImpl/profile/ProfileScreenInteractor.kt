package com.sapphyx.logeon.viewModelImpl.profile

import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.AuthenticationRepository
import com.sapphyx.logeon.data.repository.UpdateProfileResponse
import com.sapphyx.logeon.data.repository.UserProfileState
import com.sapphyx.logeon.data.repository.UserRepository
import com.sapphyx.logeon.data.repository.UserShortsState
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.data.repository.util.user.BioValidationResult
import com.sapphyx.logeon.data.repository.util.user.UsernameValidationResult
import com.sapphyx.logeon.ui.model.ProfileShortItem
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import java.util.Collections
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

    private val commentsQueryFlow =
        MutableStateFlow<Pair<String, CommentSortOption>?>(null)

    private val inFlightLikeShortIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightRepostShortIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightCommentLikeIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val inFlightReplyPageParentIds = Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile
    private var isLoadingMoreShortsInFlight = false

    @Volatile
    private var isLoadingMoreRepostsInFlight = false


    private val currentUidFlow: Flow<String> = authRepository.observeCurrentUserId()
        .distinctUntilChanged()

    override fun initResults(): Flow<ProfileScreenResult> {
        val cacheReadyFlow = flowOf(
            ProfileScreenResult.VideoCacheReady(videoRepository.cacheDataSourceFactory)
        )

        val userScopedFlows = currentUidFlow.flatMapLatest { uid ->
            if (uid.isBlank()) {
                flowOf(
                    ProfileScreenResult.CurrentUserReady(EMPTY_STRING),
                    ProfileScreenResult.LoadError(SESSION_EXPIRED_ERROR)
                )
            } else {
                val currentUidEmission = flowOf(ProfileScreenResult.CurrentUserReady(uid))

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
                            val shortIds = shortsState.shortVideos.map { it.shortId }
                            val likedIds = if (shortIds.isNotEmpty()) {
                                videoRepository.getLikedShortIds(uid = uid, shortIds = shortIds)
                            } else {
                                emptySet()
                            }
                            val repostedIds = if (shortIds.isNotEmpty()) {
                                videoRepository.getRepostedShortIds(uid = uid, shortIds = shortIds)
                            } else {
                                emptySet()
                            }
                            ProfileScreenResult.ShortsLoaded(
                                shortItems = shortsState.shortVideos.map { video ->
                                    ProfileShortItem(
                                        shortVideo = video,
                                        formattedDuration = videoRepository.formatDurationSeconds(
                                            video.durationMs
                                        )
                                    )
                                },
                                likedShortIds = likedIds,
                                repostedShortIds = repostedIds
                            )
                        }

                        is UserShortsState.Error -> ProfileScreenResult.ShortsLoadError(shortsState.message)
                    }
                }

                val repostsFlow =
                    videoRepository.observeUserRepostedShorts(uid).map { repostsState ->
                        when (repostsState) {
                            is UserShortsState.Loading -> ProfileScreenResult.RepostsLoading
                            is UserShortsState.Success -> {
                                val shortIds = repostsState.shortVideos.map { it.shortId }
                                val likedIds = if (shortIds.isNotEmpty()) {
                                    videoRepository.getLikedShortIds(uid = uid, shortIds = shortIds)
                                } else {
                                    emptySet()
                                }
                                ProfileScreenResult.RepostsLoaded(
                                    repostItems = repostsState.shortVideos.map { video ->
                                        ProfileShortItem(
                                            shortVideo = video,
                                            formattedDuration = videoRepository.formatDurationSeconds(
                                                video.durationMs
                                            )
                                        )
                                    },
                                    likedShortIds = likedIds,
                                    repostedShortIds = shortIds.toSet()
                                )
                            }

                            is UserShortsState.Error -> ProfileScreenResult.RepostsLoadError(
                                repostsState.message
                            )
                        }
                    }

                merge(currentUidEmission, profileFlow, shortsFlow, repostsFlow)
            }
        }

        return merge(
            cacheReadyFlow,
            userScopedFlows,
            observeActiveShortComments()
        )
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

            is ProfileScreenAction.BioChanged -> {
                val result = userRepository.checkBioValidation(action.bio)
                flowOf(
                    ProfileScreenResult.EditBioUpdated(
                        bio = action.bio,
                        bioError = result.takeIf { it != BioValidationResult.CORRECT }
                    )
                )
            }

            is ProfileScreenAction.CountrySelected ->
                flowOf(ProfileScreenResult.EditCountryUpdated(action.country))

            is ProfileScreenAction.PhotoSelected ->
                action.uri?.let { flowOf(ProfileScreenResult.EditPhotoUpdated(it)) } ?: emptyFlow()

            is ProfileScreenAction.RemovePhotoClick ->
                flowOf(ProfileScreenResult.EditPhotoRemoved)

            is ProfileScreenAction.SaveProfileClick -> saveProfileClick(action)

            is ProfileScreenAction.SettingsClick -> flowOf(ProfileScreenResult.NavigateToSettings)

            is ProfileScreenAction.SelectMediaTab ->
                flowOf(ProfileScreenResult.MediaTabSelected(action.tab))

            is ProfileScreenAction.ShortClicked -> {
                clearActiveCommentLikeScope()
                flowOf(ProfileScreenResult.OpenShortPlayer(action.shortVideo))
            }

            is ProfileScreenAction.CloseShortPlayerClick -> {
                clearActiveCommentLikeScope()
                flowOf(ProfileScreenResult.CloseShortPlayer)
            }

            is ProfileScreenAction.DeleteShortClick -> deleteShortClick(action.shortId)

            is ProfileScreenAction.ToggleLikeClick ->
                handleToggleLike(action.shortVideo, action.currentlyLiked)

            is ProfileScreenAction.ToggleRepostClick ->
                handleToggleRepost(action.shortVideo, action.currentlyReposted)

            is ProfileScreenAction.OpenCommentsClick -> {
                val defaultSort = CommentSortOption.MOST_POPULAR
                commentsQueryFlow.value = action.shortVideo.shortId to defaultSort
                flowOf(ProfileScreenResult.CommentsSheetOpened(action.shortVideo, defaultSort))
            }

            is ProfileScreenAction.DismissCommentsClick -> {
                clearActiveCommentLikeScope()
                flowOf(ProfileScreenResult.CommentsSheetDismissed)
            }

            is ProfileScreenAction.ChangeCommentSortOption -> {
                val currentShortId = commentsQueryFlow.value?.first
                if (!currentShortId.isNullOrBlank()) {
                    commentsQueryFlow.value = currentShortId to action.sortOption
                }
                flowOf(ProfileScreenResult.CommentSortOptionChanged(action.sortOption))
            }

            is ProfileScreenAction.LoadMoreComments ->
                handleLoadMoreComments(action.shortId, action.sortOption, action.lastComment)

            is ProfileScreenAction.CommentInputChanged ->
                flowOf(ProfileScreenResult.CommentInputUpdated(action.text))

            is ProfileScreenAction.ReplyToCommentClick ->
                flowOf(ProfileScreenResult.ReplyingToCommentChanged(action.comment))

            is ProfileScreenAction.CancelReplyClick ->
                flowOf(ProfileScreenResult.ReplyingToCommentChanged(null))

            is ProfileScreenAction.SubmitCommentClick ->
                handleSubmitComment(action.shortVideo, action.text, action.replyingToComment)

            is ProfileScreenAction.ToggleCommentLikeClick ->
                handleToggleCommentLike(action.shortId, action.comment, action.currentlyLiked)

            is ProfileScreenAction.ToggleRepliesExpandedClick ->
                handleToggleRepliesExpanded(
                    shortId = action.shortId,
                    parentCommentId = action.parentCommentId,
                    currentlyExpanded = action.currentlyExpanded
                )

            is ProfileScreenAction.RequestDeleteCommentClick ->
                flowOf(ProfileScreenResult.DeleteCommentConfirmationRequested(action.comment))

            is ProfileScreenAction.DismissDeleteCommentDialog ->
                flowOf(ProfileScreenResult.DeleteCommentConfirmationRequested(null))

            is ProfileScreenAction.ConfirmDeleteCommentClick ->
                handleDeleteComment(action.shortId, action.comment)

            is ProfileScreenAction.RecordWatchProgress ->
                handleRecordWatchProgress(action.shortVideo, action.watchedMs)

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

            is ProfileScreenAction.TogglePinCommentClick ->
                handleTogglePinComment(
                    shortVideo = action.shortVideo,
                    comment = action.comment,
                    shouldPin = action.shouldPin
                )

            is ProfileScreenAction.LoadMoreShorts ->
                handleLoadMoreShorts(action.lastCreatedAt)

            is ProfileScreenAction.LoadMoreReposts ->
                handleLoadMoreReposts(action.lastRepostedAt)

            is ProfileScreenAction.PrecacheUpcomingShorts -> {
                videoRepository.precacheUpcomingShorts(action.videoUrls)
                emptyFlow()
            }

            is ProfileScreenAction.FlushPendingUpdates -> flow {
                videoRepository.flushPendingUpdates()
            }

            is ProfileScreenAction.LoadMoreRepliesClick ->
                handleLoadMoreReplies(
                    shortId = action.shortId,
                    parentCommentId = action.parentCommentId,
                    lastCreatedAt = action.lastCreatedAt
                )

            is ProfileScreenAction.ShortLongClicked ->
                flowOf(ProfileScreenResult.OpenShortPreview(action.shortVideo))

            is ProfileScreenAction.DismissShortPreviewClick ->
                flowOf(ProfileScreenResult.CloseShortPreview)
        }

    fun createInitialState(): ProfileScreenState {
        val currentUser = authRepository.currentUser
        val uid = currentUser?.uid.orEmpty()
        if (uid.isBlank()) return ProfileScreenState()
        val cachedOrFallbackProfile = userRepository.getCachedUserProfile(uid)
            ?: UserProfile(
                uid = uid,
                displayName = currentUser?.displayName,
                photoUrl = currentUser?.photoUrl?.toString(),
                onboardingCompleted = true
            )
        return ProfileScreenState(
            isLoading = false,
            currentUid = uid,
            profile = cachedOrFallbackProfile,
            age = cachedOrFallbackProfile.calculateAge()
        )
    }

    private fun observeActiveShortComments(): Flow<ProfileScreenResult> =
        commentsQueryFlow.flatMapLatest { query ->
            if (query == null || query.first.isBlank()) {
                emptyFlow()
            } else {
                val (shortId, sortOption) = query
                videoRepository.observeShortComments(shortId, sortOption)
                    .map<List<ShortComment>, ProfileScreenResult> { comments ->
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
                        ProfileScreenResult.CommentsUpdated(
                            comments = comments,
                            likedCommentIds = likedIds
                        )
                    }
                    .catch { throwable ->
                        if (throwable is CancellationException) throw throwable
                        emit(ProfileScreenResult.CommentsUpdated(emptyList()))
                    }
            }
        }

    private fun handleToggleLike(
        shortVideo: ShortVideo,
        currentlyLiked: Boolean
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (!inFlightLikeShortIds.add(shortVideo.shortId)) return@flow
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
        } finally {
            inFlightLikeShortIds.remove(shortVideo.shortId)
        }
    }

    private fun handleToggleRepost(
        shortVideo: ShortVideo,
        currentlyReposted: Boolean
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (!inFlightRepostShortIds.add(shortVideo.shortId)) return@flow
        val targetReposted = !currentlyReposted
        val delta = if (targetReposted) 1L else -1L
        emit(
            ProfileScreenResult.RepostUpdated(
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
                ProfileScreenResult.RepostUpdated(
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
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return@flow
        emit(ProfileScreenResult.CommentSubmitting)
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
                ProfileScreenResult.CommentSubmitted(
                    shortId = shortVideo.shortId,
                    createdComment = createdComment
                )
            )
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

    private fun handleToggleCommentLike(
        shortId: String,
        comment: ShortComment,
        currentlyLiked: Boolean
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (!inFlightCommentLikeIds.add(comment.commentId)) return@flow
        val targetLiked = !currentlyLiked
        val delta = if (targetLiked) 1L else -1L
        emit(
            ProfileScreenResult.CommentLikeUpdated(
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
                ProfileScreenResult.CommentLikeUpdated(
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
    ): Flow<ProfileScreenResult> = flow {
        if (currentlyExpanded) {
            emit(
                ProfileScreenResult.CommentRepliesVisibilityChanged(
                    parentCommentId = parentCommentId,
                    isExpanded = false
                )
            )
            return@flow
        }
        emit(ProfileScreenResult.CommentRepliesLoading(parentCommentId))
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
                ProfileScreenResult.CommentRepliesLoaded(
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
                ProfileScreenResult.CommentRepliesVisibilityChanged(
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
    ): Flow<ProfileScreenResult> = flow {
        if (shortId.isBlank() || parentCommentId.isBlank()) return@flow
        if (lastCreatedAt != null && lastCreatedAt <= 0L) return@flow
        if (!inFlightReplyPageParentIds.add(parentCommentId)) return@flow
        emit(ProfileScreenResult.CommentRepliesLoadingMore(parentCommentId))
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
                ProfileScreenResult.CommentRepliesPageLoaded(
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
                ProfileScreenResult.CommentRepliesPageLoaded(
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
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        emit(ProfileScreenResult.CommentDeleting(comment.commentId))
        try {
            val deletedCount = videoRepository.deleteComment(
                uid = uid,
                shortId = shortId,
                comment = comment
            )
            emit(
                ProfileScreenResult.CommentDeleted(
                    shortId = shortId,
                    comment = comment,
                    deletedCount = deletedCount
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(
                ProfileScreenResult.CommentDeleteError(
                    commentId = comment.commentId,
                    message = e.message ?: DEFAULT_COMMENT_DELETE_ERROR
                )
            )
        }
    }

    private fun handleRecordWatchProgress(
        shortVideo: ShortVideo,
        watchedMs: Long
    ): Flow<ProfileScreenResult> {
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

    private fun deleteShortClick(shortId: String): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid
        if (uid == null) {
            emit(ProfileScreenResult.DeleteShortError(SESSION_EXPIRED_ERROR))
            return@flow
        }
        emit(ProfileScreenResult.DeletingShort)
        try {
            videoRepository.deleteShort(uid = uid, shortId = shortId)
            clearActiveCommentLikeScope()
            emit(ProfileScreenResult.DeleteShortSuccess)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(ProfileScreenResult.DeleteShortError(e.message ?: DEFAULT_DELETE_SHORT_ERROR))
        }
    }

    private fun usernameChanged(action: ProfileScreenAction.UsernameChanged): Flow<ProfileScreenResult> =
        flow {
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
                val uid = authRepository.currentUser?.uid.orEmpty()
                val availability = userRepository.checkUsernameAvailable(
                    username = trimmed,
                    currentUid = uid
                )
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

            // 1. Synchronous local checks/validations (no network/storage calls)
            val bioResult = userRepository.checkBioValidation(action.bio)
            if (bioResult != BioValidationResult.CORRECT) {
                emit(ProfileScreenResult.SaveBioError(bioResult))
                return@flow
            }
            if (action.country.trim().isEmpty()) {
                emit(ProfileScreenResult.SaveCountryError)
                return@flow
            }
            emit(ProfileScreenResult.Saving)

            // 2. Validates username format locally first, then checks Firestore availability
            val normalizedNewUsername = action.newUsername.trim().lowercase()
            val usernameCheck = userRepository.checkUsernameAvailable(
                username = normalizedNewUsername,
                currentUid = uid
            )
            if (usernameCheck != UsernameValidationResult.CORRECT) {
                emit(ProfileScreenResult.SaveUsernameError(usernameCheck))
                return@flow
            }

            // 3. Safe to upload or delete the photo in Firebase Storage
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

            // 4. Commit profile update in Firestore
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
                            try {
                                videoRepository.syncAuthorProfileOnShorts(
                                    authorUid = uid,
                                    username = normalizedNewUsername,
                                    displayName = action.displayName.trim(),
                                    photoUrl = resolvedPhotoUrl
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                            ProfileScreenResult.SaveSuccess
                        }

                        is UpdateProfileResponse.UsernameError ->
                            ProfileScreenResult.SaveUsernameError(response.error)

                        is UpdateProfileResponse.BioError ->
                            ProfileScreenResult.SaveBioError(response.error)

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
        sortOption: CommentSortOption,
        lastComment: ShortComment
    ): Flow<ProfileScreenResult> = flow {
        emit(ProfileScreenResult.CommentsLoadingMore)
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
                ProfileScreenResult.CommentsPageLoaded(
                    newComments = nextPage,
                    likedCommentIds = likedIds,
                    hasMore = nextPage.size >= VideoRepository.COMMENTS_PAGE_SIZE
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                ProfileScreenResult.CommentsPageLoaded(
                    newComments = emptyList(),
                    likedCommentIds = emptySet(),
                    hasMore = true
                )
            )
        }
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

    private fun handleTogglePinComment(
        shortVideo: ShortVideo,
        comment: ShortComment,
        shouldPin: Boolean
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (shortVideo.authorUid != uid || !comment.parentCommentId.isNullOrBlank()) return@flow
        emit(
            ProfileScreenResult.CommentPinUpdated(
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
                ProfileScreenResult.CommentPinUpdated(
                    commentId = comment.commentId,
                    isPinned = !shouldPin
                )
            )
            emit(
                ProfileScreenResult.CommentPinError(
                    e.message ?: DEFAULT_COMMENT_PIN_ERROR
                )
            )
        }
    }

    private fun handleLoadMoreShorts(
        lastCreatedAt: Long
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (lastCreatedAt <= 0L || isLoadingMoreShortsInFlight) return@flow
        isLoadingMoreShortsInFlight = true
        emit(ProfileScreenResult.ShortsLoadingMore)
        try {
            val nextShorts = videoRepository.loadMoreUserShorts(
                uid = uid,
                lastCreatedAt = lastCreatedAt
            )
            val shortIds = nextShorts.map { it.shortId }
            val likedIds = if (shortIds.isNotEmpty()) {
                videoRepository.getLikedShortIds(uid = uid, shortIds = shortIds)
            } else {
                emptySet()
            }
            val repostedIds = if (shortIds.isNotEmpty()) {
                videoRepository.getRepostedShortIds(uid = uid, shortIds = shortIds)
            } else {
                emptySet()
            }
            emit(
                ProfileScreenResult.ShortsPageLoaded(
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
                ProfileScreenResult.ShortsPageLoaded(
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
    ): Flow<ProfileScreenResult> = flow {
        val uid = authRepository.currentUser?.uid ?: return@flow
        if (isLoadingMoreRepostsInFlight) return@flow
        isLoadingMoreRepostsInFlight = true
        emit(ProfileScreenResult.RepostsLoadingMore)
        try {
            val page = videoRepository.loadMoreUserRepostedShorts(
                uid = uid,
                lastRepostedAt = lastRepostedAt
            )
            val shortIds = page.shorts.map { it.shortId }
            val likedIds = if (shortIds.isNotEmpty()) {
                videoRepository.getLikedShortIds(uid = uid, shortIds = shortIds)
            } else {
                emptySet()
            }
            emit(
                ProfileScreenResult.RepostsPageLoaded(
                    newRepostItems = page.shorts.map { video ->
                        ProfileShortItem(
                            shortVideo = video,
                            formattedDuration = videoRepository.formatDurationSeconds(video.durationMs)
                        )
                    },
                    likedShortIds = likedIds,
                    repostedShortIds = shortIds.toSet(),
                    lastRepostedAt = page.lastRepostedAt,
                    hasMore = page.hasMore
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emit(
                ProfileScreenResult.RepostsPageLoaded(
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
        const val USERNAME_CHECK_DEBOUNCE_MS = 400L
        const val DEFAULT_PHOTO_UPLOAD_ERROR = "Failed to update profile photo"
        const val DEFAULT_DELETE_SHORT_ERROR = "Failed to delete Short."
        const val SESSION_EXPIRED_ERROR = "User session expired."
        const val PROFILE_NOT_FOUND_ERROR = "Profile not found."
        const val DEFAULT_COMMENT_SUBMIT_ERROR = "Unable to post comment."
        const val DEFAULT_COMMENT_DELETE_ERROR = "Unable to delete comment."
        const val DISPLAY_NAME_REGEX = "[^a-z0-9._]"
        const val DISPLAY_NAME_REPLACEMENT_STRING = "_"
        const val DISPLAY_NAME_NULL_STRING = "user"
        const val DEFAULT_COMMENT_PIN_ERROR = "Unable to update pinned comment."
        const val MIN_WATCH_PROGRESS_MS = 500L
        const val EMPTY_STRING = ""
    }
}