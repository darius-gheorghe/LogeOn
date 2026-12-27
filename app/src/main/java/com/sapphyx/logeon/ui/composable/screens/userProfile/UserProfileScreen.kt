package com.sapphyx.logeon.ui.composable.screens.userProfile

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.R
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.composable.components.LogeOnFullScreenShortPlayerDialog
import com.sapphyx.logeon.ui.composable.components.LogeOnProfileDetailsSection
import com.sapphyx.logeon.ui.composable.components.LogeOnShortPreviewDialog
import com.sapphyx.logeon.ui.composable.components.LogeOnUserAvatar
import com.sapphyx.logeon.ui.composable.components.ProfileMediaTab
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenEffect
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenState
import com.sapphyx.logeon.viewModelImpl.userProfile.UserProfileScreenViewModel
import kotlinx.coroutines.flow.SharedFlow

object UserProfileScreen :
    BaseScreen<UserProfileScreenState, UserProfileScreenAction, UserProfileScreenEffect, UserProfileScreenViewModel>() {

    @OptIn(UnstableApi::class)
    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Screen(
        state: UserProfileScreenState,
        effect: SharedFlow<UserProfileScreenEffect>,
        processUiAction: (action: UserProfileScreenAction) -> Unit
    ) {
        val snackbarHostState = remember { SnackbarHostState() }
        val scrollState = rememberScrollState()
        val isScrolled by remember { derivedStateOf { scrollState.value > 0 } }
        var topBarBottomPx by remember { mutableFloatStateOf(0f) }
        var isAvatarScrolledPast by remember { mutableStateOf(false) }
        var isUsernameScrolledPast by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            effect.collect { currentEffect ->
                when (currentEffect) {
                    is UserProfileScreenEffect.ShowSnackbar ->
                        snackbarHostState.showSnackbar(currentEffect.message)
                }
            }
        }

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    processUiAction(UserProfileScreenAction.FlushPendingUpdates)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                processUiAction(UserProfileScreenAction.FlushPendingUpdates)
            }
        }

        val topBarContainerColor by animateColorAsState(
            targetValue = if (isScrolled) {
                MaterialTheme.colorScheme.surface
            } else {
                Color.Transparent
            },
            label = "userProfileTopBarColor"
        )

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    modifier = Modifier.onGloballyPositioned { coords ->
                        topBarBottomPx = coords.boundsInRoot().bottom
                    },
                    title = {},
                    navigationIcon = {
                        IconButton(onClick = { processUiAction(UserProfileScreenAction.BackClick) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.user_search_back_cd)
                            )
                        }
                    },
                    actions = {
                        state.profile?.let { profile ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(end = 12.dp)
                            ) {
                                AnimatedVisibility(
                                    visible = isUsernameScrolledPast,
                                    enter = fadeIn() + slideInVertically { it / 2 },
                                    exit = fadeOut() + slideOutVertically { it / 2 }
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = if (profile.username.isNotBlank()) {
                                                stringResource(
                                                    R.string.username_handle,
                                                    profile.username
                                                )
                                            } else {
                                                profile.displayName.orEmpty()
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 200.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                    }
                                }
                                AnimatedVisibility(
                                    visible = isAvatarScrolledPast,
                                    enter = fadeIn() + slideInVertically { it / 2 },
                                    exit = fadeOut() + slideOutVertically { it / 2 }
                                ) {
                                    LogeOnUserAvatar(
                                        photoModel = profile.photoUrl,
                                        username = profile.username,
                                        displayName = profile.displayName,
                                        size = 32.dp,
                                        borderWidth = 1.dp,
                                        initialStyle = MaterialTheme.typography.labelLarge,
                                        initialFontWeight = FontWeight.Normal
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = topBarContainerColor,
                        scrolledContainerColor = topBarContainerColor
                    )
                )
            }
        ) { innerPadding ->
            val topPadding = innerPadding.calculateTopPadding()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
            ) {
                when {
                    state.isLoading && state.profile == null -> {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(top = topPadding)
                        )
                    }

                    state.loadError != null && state.profile == null -> {
                        Text(
                            text = state.loadError,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(top = topPadding)
                                .padding(24.dp)
                        )
                    }

                    state.profile != null -> {
                        val profile = state.profile
                        LogeOnProfileDetailsSection(
                            username = profile.username,
                            displayName = profile.displayName,
                            photoUrl = profile.photoUrl,
                            bio = profile.bio,
                            country = profile.country,
                            age = state.age,
                            followingCount = profile.followingCount,
                            followerCount = profile.followerCount,
                            totalViews = profile.totalViews,
                            userShorts = state.userShorts,
                            isShortsLoading = state.isShortsLoading,
                            shortsLoadError = state.shortsLoadError,
                            emptyShortsText = stringResource(R.string.user_profile_shorts_empty),
                            hasMoreShorts = state.hasMoreShorts,
                            isLoadingMoreShorts = state.isLoadingMoreShorts,
                            onLoadMoreShorts = {
                                val lastCreatedAt =
                                    state.userShorts.lastOrNull()?.shortVideo?.createdAt
                                if (lastCreatedAt != null && lastCreatedAt > 0L) {
                                    processUiAction(
                                        UserProfileScreenAction.LoadMoreShorts(lastCreatedAt)
                                    )
                                }
                            },
                            selectedMediaTab = state.selectedMediaTab,
                            onSelectMediaTab = { tab ->
                                processUiAction(UserProfileScreenAction.SelectMediaTab(tab))
                            },
                            repostedShorts = state.repostedShorts,
                            isRepostsLoading = state.isRepostsLoading,
                            repostsLoadError = state.repostsLoadError,
                            emptyRepostsText = stringResource(R.string.user_profile_reposts_empty),
                            hasMoreReposts = state.hasMoreReposts,
                            isLoadingMoreReposts = state.isLoadingMoreReposts,
                            onLoadMoreReposts = {
                                processUiAction(
                                    UserProfileScreenAction.LoadMoreReposts(state.repostsNextCursor)
                                )
                            },
                            scrollState = scrollState,
                            topBarPadding = topPadding,
                            topBarBottomPx = topBarBottomPx,
                            onAvatarScrolledPastChange = { isAvatarScrolledPast = it },
                            onUsernameScrolledPastChange = { isUsernameScrolledPast = it },
                            onShortClick = { shortVideo ->
                                processUiAction(UserProfileScreenAction.ShortClicked(shortVideo))
                            },
                            onShortLongClick = { shortVideo ->
                                processUiAction(UserProfileScreenAction.ShortLongClicked(shortVideo))
                            },
                            actionContent = {
                                if (state.currentUid.isNotBlank() && state.currentUid != profile.uid) {
                                    if (state.isFollowing) {
                                        OutlinedButton(
                                            onClick = {
                                                processUiAction(UserProfileScreenAction.ToggleFollowClick)
                                            },
                                            enabled = !state.isFollowUpdating,
                                            shape = CircleShape,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(44.dp)
                                        ) {
                                            Text(stringResource(R.string.user_profile_following_button))
                                        }
                                    } else {
                                        Button(
                                            onClick = {
                                                processUiAction(UserProfileScreenAction.ToggleFollowClick)
                                            },
                                            enabled = !state.isFollowUpdating,
                                            shape = CircleShape,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(44.dp)
                                        ) {
                                            Text(
                                                text = if (state.isFollower) {
                                                    stringResource(R.string.follow_back_action)
                                                } else {
                                                    stringResource(R.string.user_profile_follow_button)
                                                }
                                            )
                                        }
                                    }
                                }
                            },
                            avatarContent = {
                                LogeOnUserAvatar(
                                    photoModel = profile.photoUrl,
                                    username = profile.username,
                                    displayName = profile.displayName,
                                    size = 88.dp,
                                    borderWidth = 2.dp,
                                    initialStyle = MaterialTheme.typography.headlineMedium,
                                    initialFontWeight = FontWeight.Normal
                                )
                            },
                            onFollowingClick = { processUiAction(UserProfileScreenAction.FollowingClick) },
                            onFollowersClick = { processUiAction(UserProfileScreenAction.FollowersClick) },
                        )
                    }
                }
            }
        }
        state.activeShort?.let { activeShort ->
            val shortsList = remember(
                state.selectedMediaTab,
                state.userShorts,
                state.repostedShorts
            ) {
                val sourceItems = when (state.selectedMediaTab) {
                    ProfileMediaTab.SHORTS -> state.userShorts
                    ProfileMediaTab.REPOSTS -> state.repostedShorts
                }
                sourceItems.map { it.shortVideo }.ifEmpty { listOf(activeShort) }
            }

            LaunchedEffect(activeShort.shortId, shortsList) {
                val currentIndex = shortsList.indexOfFirst { it.shortId == activeShort.shortId }
                if (currentIndex >= 0) {
                    val upcomingUrls = shortsList
                        .drop(currentIndex + 1)
                        .take(3)
                        .mapNotNull { it.videoUrl.takeIf { url -> url.isNotBlank() } }
                    if (upcomingUrls.isNotEmpty()) {
                        processUiAction(UserProfileScreenAction.PrecacheUpcomingShorts(upcomingUrls))
                    }
                }
            }

            LogeOnFullScreenShortPlayerDialog(
                shorts = shortsList,
                initialShort = activeShort,
                cacheDataSourceFactory = state.cacheDataSourceFactory,
                likedShortIds = state.likedShortIds,
                repostedShortIds = state.repostedShortIds,
                onActiveShortChanged = { nextShort ->
                    processUiAction(UserProfileScreenAction.ShortClicked(nextShort))
                    val currentIndex = shortsList.indexOfFirst { it.shortId == nextShort.shortId }
                    if (currentIndex >= shortsList.lastIndex - 1) {
                        when (state.selectedMediaTab) {
                            ProfileMediaTab.SHORTS -> {
                                val lastCreatedAt =
                                    state.userShorts.lastOrNull()?.shortVideo?.createdAt
                                if (state.hasMoreShorts && !state.isLoadingMoreShorts && lastCreatedAt != null && lastCreatedAt > 0L) {
                                    processUiAction(
                                        UserProfileScreenAction.LoadMoreShorts(lastCreatedAt)
                                    )
                                }
                            }

                            ProfileMediaTab.REPOSTS -> {
                                if (state.hasMoreReposts && !state.isLoadingMoreReposts) {
                                    processUiAction(
                                        UserProfileScreenAction.LoadMoreReposts(state.repostsNextCursor)
                                    )
                                }
                            }
                        }
                    }
                },
                onLikeClick = { short, currentlyLiked ->
                    processUiAction(UserProfileScreenAction.ToggleLikeClick(short, currentlyLiked))
                },
                onRepostClick = { short, currentlyReposted ->
                    processUiAction(
                        UserProfileScreenAction.ToggleRepostClick(short, currentlyReposted)
                    )
                },
                onCommentClick = { short ->
                    processUiAction(UserProfileScreenAction.OpenCommentsClick(short))
                },
                onWatchProgress = { short, watchedMs ->
                    processUiAction(UserProfileScreenAction.RecordWatchProgress(short, watchedMs))
                },
                isCommentsSheetOpen = state.isCommentsSheetOpen,
                comments = state.comments,
                isCommentsLoading = state.isCommentsLoading,
                hasMoreComments = state.hasMoreComments,
                isLoadingMoreComments = state.isLoadingMoreComments,
                hasMoreRepliesByParentId = state.hasMoreRepliesByParentId,
                loadingMoreRepliesParentIds = state.loadingMoreRepliesParentIds,
                currentUserUid = state.currentUid,
                commentSortOption = state.commentSortOption,
                onCommentSortOptionChanged = { option ->
                    processUiAction(UserProfileScreenAction.ChangeCommentSortOption(option))
                },
                likedCommentIds = state.likedCommentIds,
                onToggleCommentLike = { comment, currentlyLiked ->
                    processUiAction(
                        UserProfileScreenAction.ToggleCommentLikeClick(
                            shortId = activeShort.shortId,
                            comment = comment,
                            currentlyLiked = currentlyLiked
                        )
                    )
                },
                onTogglePinComment = { comment, shouldPin ->
                    processUiAction(
                        UserProfileScreenAction.TogglePinCommentClick(
                            shortVideo = activeShort,
                            comment = comment,
                            shouldPin = shouldPin
                        )
                    )
                },
                repliesByParentId = state.repliesByParentId,
                expandedReplyParentIds = state.expandedReplyParentIds,
                loadingRepliesParentIds = state.loadingRepliesParentIds,
                onToggleRepliesExpanded = { parentCommentId, currentlyExpanded ->
                    processUiAction(
                        UserProfileScreenAction.ToggleRepliesExpandedClick(
                            shortId = activeShort.shortId,
                            parentCommentId = parentCommentId,
                            currentlyExpanded = currentlyExpanded
                        )
                    )
                },
                onLoadMoreReplies = { parentCommentId ->
                    processUiAction(
                        UserProfileScreenAction.LoadMoreRepliesClick(
                            shortId = activeShort.shortId,
                            parentCommentId = parentCommentId,
                            lastCreatedAt = state.replyNextCursorByParentId[parentCommentId]
                        )
                    )
                },
                replyingToComment = state.replyingToComment,
                onReplyToCommentClick = { comment ->
                    processUiAction(UserProfileScreenAction.ReplyToCommentClick(comment))
                },
                onCancelReplyClick = {
                    processUiAction(UserProfileScreenAction.CancelReplyClick)
                },
                deletingCommentIds = state.deletingCommentIds,
                commentPendingDeletion = state.commentPendingDeletion,
                onRequestDeleteComment = { comment ->
                    processUiAction(UserProfileScreenAction.RequestDeleteCommentClick(comment))
                },
                onDismissDeleteCommentDialog = {
                    processUiAction(UserProfileScreenAction.DismissDeleteCommentDialog)
                },
                onConfirmDeleteComment = { comment ->
                    processUiAction(
                        UserProfileScreenAction.ConfirmDeleteCommentClick(
                            shortId = activeShort.shortId,
                            comment = comment
                        )
                    )
                },
                onLoadMoreComments = {
                    val lastComment = state.comments.lastOrNull()
                    if (lastComment != null) {
                        processUiAction(
                            UserProfileScreenAction.LoadMoreComments(
                                shortId = activeShort.shortId,
                                sortOption = state.commentSortOption,
                                lastComment = lastComment
                            )
                        )
                    }
                },
                commentInput = state.commentInput,
                isSubmittingComment = state.isSubmittingComment,
                onCommentInputChanged = {
                    processUiAction(UserProfileScreenAction.CommentInputChanged(it))
                },
                onSubmitCommentClick = {
                    processUiAction(
                        UserProfileScreenAction.SubmitCommentClick(
                            shortVideo = activeShort,
                            text = state.commentInput,
                            replyingToComment = state.replyingToComment
                        )
                    )
                },
                onDismissComments = {
                    processUiAction(UserProfileScreenAction.DismissCommentsClick)
                },
                onDismiss = { processUiAction(UserProfileScreenAction.CloseShortPlayerClick) },
                onShortViewed = { short, watchedMs ->
                    processUiAction(UserProfileScreenAction.ShortViewed(short, watchedMs))
                },
            )
        }

        state.previewShort?.let { previewShort ->
            LogeOnShortPreviewDialog(
                shortVideo = previewShort,
                cacheDataSourceFactory = state.cacheDataSourceFactory,
                onDismiss = {
                    processUiAction(UserProfileScreenAction.DismissShortPreviewClick)
                },
                onWatchProgress = { short, watchedMs ->
                    processUiAction(UserProfileScreenAction.RecordWatchProgress(short, watchedMs))
                },
                onShortViewed = { short, watchedMs ->
                    processUiAction(UserProfileScreenAction.ShortViewed(short, watchedMs))
                }
            )
        }
    }
}