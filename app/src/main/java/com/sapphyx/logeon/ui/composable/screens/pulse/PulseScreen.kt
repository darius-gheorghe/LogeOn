package com.sapphyx.logeon.ui.composable.screens.pulse

import android.app.Activity
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.composable.components.LogeOnBottomVideoScrim
import com.sapphyx.logeon.ui.composable.components.LogeOnCommentsBottomSheet
import com.sapphyx.logeon.ui.composable.components.LogeOnUserAvatar
import com.sapphyx.logeon.ui.composable.components.exoPlayer.LogeOnExoPlayerFactory
import com.sapphyx.logeon.ui.composable.components.formatCompactCount
import com.sapphyx.logeon.ui.composable.components.rememberShortThumbnailRequest
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenAction
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenEffect
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenState
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlin.time.Duration.Companion.milliseconds

private const val ACCUMULATED_TIME = 0L
private const val DELAY_TIME = 200L
private const val DOUBLE_TAP_HEART_DURATION_MS = 650L
private val REPOST_ACTIVE_COLOR = Color(0xFF10B981)

object PulseScreen :
    BaseScreen<PulseScreenState, PulseScreenAction, PulseScreenEffect, PulseScreenViewModel>() {

    @OptIn(UnstableApi::class)
    @Composable
    override fun Screen(
        state: PulseScreenState,
        effect: SharedFlow<PulseScreenEffect>,
        processUiAction: (action: PulseScreenAction) -> Unit
    ) {
        val snackbarHostState = remember { SnackbarHostState() }

        LaunchedEffect(Unit) {
            effect.collect { currentEffect ->
                when (currentEffect) {
                    is PulseScreenEffect.ShowSnackbar ->
                        snackbarHostState.showSnackbar(currentEffect.message)
                }
            }
        }

        PulseSystemBarEffect()

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            containerColor = Color.Black
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
                    .background(Color.Black)
            ) {
                when {
                    state.isLoading && state.shorts.isEmpty() -> {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    state.loadError != null && state.shorts.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = state.loadError,
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center
                            )
                            Button(onClick = { processUiAction(PulseScreenAction.RetryFeedLoad) }) {
                                Text(text = stringResource(R.string.pulse_retry_button))
                            }
                        }
                    }

                    state.shorts.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.pulse_empty_title),
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.pulse_empty_subtitle),
                                color = Color.White.copy(alpha = 0.75f),
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center
                            )
                            Button(onClick = { processUiAction(PulseScreenAction.RefreshFeed) }) {
                                Text(text = stringResource(R.string.pulse_refresh_button))
                            }
                        }
                    }

                    else -> {
                        PulseVerticalFeed(
                            state = state,
                            processUiAction = processUiAction
                        )
                    }
                }

                PulseTopBar(
                    isRefreshing = state.isRefreshing,
                    onRefreshClick = { processUiAction(PulseScreenAction.RefreshFeed) },
                    onSearchClick = { processUiAction(PulseScreenAction.SearchClick) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .align(Alignment.TopCenter)
                )
            }
        }
        state.activeCommentsShort?.let { targetShort ->
            LogeOnCommentsBottomSheet(
                shortVideo = targetShort,
                comments = state.comments,
                isLoading = state.isCommentsLoading,
                commentInput = state.commentInput,
                isSubmitting = state.isSubmittingComment,
                hasMoreComments = state.hasMoreComments,
                isLoadingMore = state.isLoadingMoreComments,
                currentUserUid = state.currentUid,
                sortOption = state.commentSortOption,
                onSortOptionChanged = { option ->
                    processUiAction(PulseScreenAction.ChangeCommentSortOption(option))
                },
                likedCommentIds = state.likedCommentIds,
                onToggleCommentLike = { comment, currentlyLiked ->
                    processUiAction(
                        PulseScreenAction.ToggleCommentLikeClick(
                            shortId = targetShort.shortId,
                            comment = comment,
                            currentlyLiked = currentlyLiked
                        )
                    )
                },
                onTogglePinComment = { comment, shouldPin ->
                    processUiAction(
                        PulseScreenAction.TogglePinCommentClick(
                            shortVideo = targetShort,
                            comment = comment,
                            shouldPin = shouldPin
                        )
                    )
                },
                repliesByParentId = state.repliesByParentId,
                expandedReplyParentIds = state.expandedReplyParentIds,
                loadingRepliesParentIds = state.loadingRepliesParentIds,
                hasMoreRepliesByParentId = state.hasMoreRepliesByParentId,
                loadingMoreRepliesParentIds = state.loadingMoreRepliesParentIds,
                onToggleRepliesExpanded = { parentCommentId, currentlyExpanded ->
                    processUiAction(
                        PulseScreenAction.ToggleRepliesExpandedClick(
                            shortId = targetShort.shortId,
                            parentCommentId = parentCommentId,
                            currentlyExpanded = currentlyExpanded
                        )
                    )
                },
                onLoadMoreReplies = { parentCommentId ->
                    val lastCreatedAt =
                        state.repliesByParentId[parentCommentId]?.lastOrNull()?.createdAt
                    if (lastCreatedAt != null && lastCreatedAt > 0L) {
                        processUiAction(
                            PulseScreenAction.LoadMoreRepliesClick(
                                shortId = targetShort.shortId,
                                parentCommentId = parentCommentId,
                                lastCreatedAt = lastCreatedAt
                            )
                        )
                    }
                },
                replyingToComment = state.replyingToComment,
                onReplyClick = { comment ->
                    processUiAction(PulseScreenAction.ReplyToCommentClick(comment))
                },
                onCancelReply = {
                    processUiAction(PulseScreenAction.CancelReplyClick)
                },
                deletingCommentIds = state.deletingCommentIds,
                commentPendingDeletion = state.commentPendingDeletion,
                onRequestDeleteComment = { comment ->
                    processUiAction(PulseScreenAction.RequestDeleteCommentClick(comment))
                },
                onDismissDeleteDialog = {
                    processUiAction(PulseScreenAction.DismissDeleteCommentDialog)
                },
                onConfirmDeleteComment = { comment ->
                    processUiAction(
                        PulseScreenAction.ConfirmDeleteCommentClick(
                            shortId = targetShort.shortId,
                            comment = comment
                        )
                    )
                },
                onLoadMore = {
                    val lastComment = state.comments.lastOrNull()
                    if (lastComment != null && !state.isLoadingMoreComments && state.hasMoreComments) {
                        processUiAction(
                            PulseScreenAction.LoadMoreComments(
                                shortId = targetShort.shortId,
                                sortOption = state.commentSortOption,
                                lastComment = lastComment
                            )
                        )
                    }
                },
                onInputChanged = { processUiAction(PulseScreenAction.CommentInputChanged(it)) },
                onSubmitClick = {
                    processUiAction(
                        PulseScreenAction.SubmitCommentClick(
                            shortVideo = targetShort,
                            text = state.commentInput,
                            replyingToComment = state.replyingToComment
                        )
                    )
                },
                onAuthorClick = { uid ->
                    processUiAction(PulseScreenAction.DismissCommentsClick)
                    processUiAction(PulseScreenAction.AuthorClick(uid))
                },
                onDismiss = { processUiAction(PulseScreenAction.DismissCommentsClick) }
            )
        }
    }

    @Composable
    private fun PulseSystemBarEffect() {
        val view = LocalView.current
        if (!view.isInEditMode) {
            DisposableEffect(view) {
                val window = (view.context as? Activity)?.window
                val controller = window?.let { WindowCompat.getInsetsController(it, view) }
                val previousAppearance = controller?.isAppearanceLightStatusBars ?: true
                controller?.isAppearanceLightStatusBars = false
                onDispose {
                    controller?.isAppearanceLightStatusBars = previousAppearance
                }
            }
        }
    }

    @Composable
    private fun PulseTopBar(
        isRefreshing: Boolean,
        onRefreshClick: () -> Unit,
        onSearchClick: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        Row(
            modifier = modifier
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)
                    )
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.pulse_screen_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onRefreshClick, enabled = !isRefreshing) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.pulse_refresh_cd),
                            tint = Color.White
                        )
                    }
                }
                IconButton(onClick = onSearchClick) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = stringResource(R.string.pulse_search_users_cd),
                        tint = Color.White
                    )
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    @Composable
    private fun PulseVerticalFeed(
        state: PulseScreenState,
        processUiAction: (action: PulseScreenAction) -> Unit
    ) {
        val context = LocalContext.current
        val view = LocalView.current
        val lifecycleOwner = LocalLifecycleOwner.current
        val pagerState = rememberPagerState(pageCount = { state.shorts.size })
        var isUserPaused by remember { mutableStateOf(false) }
        var isLifecycleResumed by remember { mutableStateOf(true) }
        var lastPreparedShortId by remember { mutableStateOf<String?>(null) }
        val exoPlayer = remember(state.cacheDataSourceFactory) {
            LogeOnExoPlayerFactory.createStreamingPlayer(
                context = context,
                cacheDataSourceFactory = state.cacheDataSourceFactory
            ).apply {
                repeatMode = Player.REPEAT_MODE_ONE
            }
        }
        DisposableEffect(exoPlayer) {
            onDispose {
                exoPlayer.release()
            }
        }
        LaunchedEffect(state.isMuted) {
            exoPlayer.volume = if (state.isMuted) 0f else 1f
        }
        DisposableEffect(lifecycleOwner, exoPlayer) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> {
                        isLifecycleResumed = false
                        exoPlayer.pause()
                    }

                    Lifecycle.Event.ON_STOP -> {
                        processUiAction(PulseScreenAction.FlushPendingUpdates)
                    }

                    Lifecycle.Event.ON_RESUME -> {
                        isLifecycleResumed = true
                        if (!isUserPaused) exoPlayer.play()
                    }

                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                processUiAction(PulseScreenAction.FlushPendingUpdates)
            }
        }
        val settledIndex =
            pagerState.settledPage.coerceIn(0, (state.shorts.size - 1).coerceAtLeast(0))
        val activeShort = state.shorts.getOrNull(settledIndex)
        val shouldKeepScreenOn = activeShort != null && !isUserPaused && isLifecycleResumed
        DisposableEffect(view, shouldKeepScreenOn) {
            view.keepScreenOn = shouldKeepScreenOn
            onDispose {
                view.keepScreenOn = false
            }
        }
        LaunchedEffect(activeShort?.shortId, exoPlayer) {
            val short = activeShort ?: return@LaunchedEffect
            if (lastPreparedShortId == short.shortId && exoPlayer.playbackState != Player.STATE_IDLE) {
                return@LaunchedEffect
            }
            lastPreparedShortId = short.shortId
            isUserPaused = false
            exoPlayer.stop()
            exoPlayer.clearMediaItems()
            exoPlayer.setMediaItem(MediaItem.fromUri(short.videoUrl))
            exoPlayer.prepare()
            if (isLifecycleResumed) {
                exoPlayer.play()
            }
        }
        DisposableEffect(activeShort?.shortId) {
            onDispose {
                if (activeShort != null) {
                    val watchedMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                    processUiAction(PulseScreenAction.RecordWatchProgress(activeShort, watchedMs))
                }
            }
        }
        LaunchedEffect(activeShort?.shortId, isLifecycleResumed) {
            val short = activeShort ?: return@LaunchedEffect
            if (!isLifecycleResumed) return@LaunchedEffect
            var accumulatedActiveMs = ACCUMULATED_TIME
            var lastTickMs = System.currentTimeMillis()
            while (accumulatedActiveMs < VideoRepository.SHORT_VIEW_THRESHOLD_MS) {
                delay(DELAY_TIME.milliseconds)
                val nowMs = System.currentTimeMillis()
                if (exoPlayer.isPlaying) {
                    accumulatedActiveMs += (nowMs - lastTickMs).coerceAtLeast(ACCUMULATED_TIME)
                }
                lastTickMs = nowMs
            }
            processUiAction(PulseScreenAction.ShortViewed(short, accumulatedActiveMs))
        }
        LaunchedEffect(
            settledIndex,
            state.shorts.size,
            state.hasMoreFeed,
            state.isLoadingMoreFeed
        ) {
            if (state.shorts.isEmpty()) return@LaunchedEffect

            // 1. Pre-buffer up to 3 upcoming videos in one batch (cancels stale prefetches automatically)
            val upcomingUrls = state.shorts
                .drop(settledIndex + 1)
                .take(3)
                .mapNotNull { it.videoUrl.takeIf { url -> url.isNotBlank() } }
            if (upcomingUrls.isNotEmpty()) {
                processUiAction(PulseScreenAction.PrecacheUpcomingShorts(upcomingUrls))
            }

            // 2. Load next page when within 5 Shorts of the end
            if (state.hasMoreFeed && !state.isLoadingMoreFeed && settledIndex >= state.shorts.size - 5) {
                processUiAction(PulseScreenAction.LoadMoreFeed)
            }
        }
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            key = { index -> state.shorts.getOrNull(index)?.shortId ?: index },
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val short = state.shorts.getOrNull(page) ?: return@VerticalPager
            val isCurrentPage = page == settledIndex
            val isLiked = short.shortId in state.likedShortIds
            val isReposted = short.shortId in state.repostedShortIds
            val isFollowingAuthor = short.authorUid in state.followingUserIds
            val isFollowerAuthor = short.authorUid in state.followerUserIds
            val showFollowButton =
                short.authorUid.isNotBlank() && short.authorUid != state.currentUid
            PulseShortPage(
                shortVideo = short,
                isCurrentPage = isCurrentPage,
                exoPlayer = exoPlayer,
                isUserPaused = isUserPaused,
                isLiked = isLiked,
                isReposted = isReposted,
                isFollowingAuthor = isFollowingAuthor,
                isFollowerAuthor = isFollowerAuthor,
                showFollowButton = showFollowButton,
                isMuted = state.isMuted,
                onTogglePlayPause = {
                    if (isCurrentPage) {
                        if (exoPlayer.isPlaying) {
                            exoPlayer.pause()
                            isUserPaused = true
                        } else {
                            exoPlayer.play()
                            isUserPaused = false
                        }
                    }
                },
                onAuthorClick = { processUiAction(PulseScreenAction.AuthorClick(short.authorUid)) },
                onFollowClick = {
                    processUiAction(
                        PulseScreenAction.ToggleFollowAuthorClick(
                            authorUid = short.authorUid,
                            currentlyFollowing = isFollowingAuthor
                        )
                    )
                },
                onLikeClick = {
                    processUiAction(PulseScreenAction.ToggleLikeClick(short, isLiked))
                },
                onCommentClick = {
                    processUiAction(PulseScreenAction.OpenCommentsClick(short))
                },
                onRepostClick = {
                    processUiAction(PulseScreenAction.ToggleRepostClick(short, isReposted))
                },
                onMuteClick = { processUiAction(PulseScreenAction.ToggleMuteClick) },
                onHideClick = { processUiAction(PulseScreenAction.HideShortClick(short.shortId)) }
            )
        }
    }

    @OptIn(UnstableApi::class)
    @Composable
    private fun PulseShortPage(
        shortVideo: ShortVideo,
        isCurrentPage: Boolean,
        exoPlayer: ExoPlayer,
        isUserPaused: Boolean,
        isLiked: Boolean,
        isReposted: Boolean,
        isFollowingAuthor: Boolean,
        isFollowerAuthor: Boolean,
        showFollowButton: Boolean,
        isMuted: Boolean,
        onTogglePlayPause: () -> Unit,
        onAuthorClick: () -> Unit,
        onFollowClick: () -> Unit,
        onLikeClick: () -> Unit,
        onCommentClick: () -> Unit,
        onRepostClick: () -> Unit,
        onMuteClick: () -> Unit,
        onHideClick: () -> Unit
    ) {
        var captionExpanded by remember(shortVideo.shortId) { mutableStateOf(false) }
        var showMoreMenu by remember(shortVideo.shortId) { mutableStateOf(false) }
        var showDoubleTapHeart by remember(shortVideo.shortId) { mutableStateOf(false) }
        var hasRenderedFirstFrame by remember(shortVideo.shortId, isCurrentPage) {
            mutableStateOf(false)
        }
        val thumbnailRequest = rememberShortThumbnailRequest(
            shortId = shortVideo.shortId,
            videoUrl = shortVideo.videoUrl
        )
        LaunchedEffect(showDoubleTapHeart) {
            if (showDoubleTapHeart) {
                delay(DOUBLE_TAP_HEART_DURATION_MS.milliseconds)
                showDoubleTapHeart = false
            }
        }
        if (isCurrentPage) {
            DisposableEffect(exoPlayer, shortVideo.shortId) {
                val listener = object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        hasRenderedFirstFrame = true
                    }
                }
                exoPlayer.addListener(listener)
                onDispose {
                    exoPlayer.removeListener(listener)
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .combinedClickable(
                    onClick = onTogglePlayPause,
                    onDoubleClick = {
                        showDoubleTapHeart = true
                        if (!isLiked) {
                            onLikeClick()
                        }
                    }
                )
        ) {
            if (isCurrentPage) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = false
                            setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    update = { view ->
                        if (view.player !== exoPlayer) {
                            view.player = exoPlayer
                        }
                    },
                    onRelease = { view ->
                        view.player = null
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (!isCurrentPage || !hasRenderedFirstFrame) {
                AsyncImage(
                    model = thumbnailRequest,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            AnimatedVisibility(
                visible = showDoubleTapHeart,
                enter = scaleIn(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessLow
                    )
                ),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Icon(
                    imageVector = Icons.Filled.Favorite,
                    contentDescription = null,
                    tint = Color(0xFFFF3B5C),
                    modifier = Modifier.size(96.dp)
                )
            }
            if (isCurrentPage && isUserPaused) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier
                        .size(64.dp)
                        .align(Alignment.Center)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Pause,
                            contentDescription = stringResource(R.string.pulse_paused_cd),
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
            }
            LogeOnBottomVideoScrim(
                height = 240.dp,
                endAlpha = 0.85f,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(0.78f)
                    .padding(start = 16.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.pulse_open_author_cd),
                                onClick = onAuthorClick
                            )
                    ) {
                        LogeOnUserAvatar(
                            photoModel = shortVideo.authorPhotoUrl,
                            username = shortVideo.authorUsername,
                            displayName = shortVideo.authorDisplayName,
                            size = 40.dp,
                            borderColor = Color.White.copy(alpha = 0.5f),
                            initialStyle = MaterialTheme.typography.labelLarge
                        )
                        Column {
                            if (!shortVideo.authorDisplayName.isNullOrBlank()) {
                                Text(
                                    text = shortVideo.authorDisplayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = stringResource(
                                    R.string.username_handle,
                                    shortVideo.authorUsername
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.9f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (showFollowButton) {
                        Surface(
                            onClick = onFollowClick,
                            shape = CircleShape,
                            color = if (isFollowingAuthor) {
                                Color.Black.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            border = if (isFollowingAuthor) {
                                BorderStroke(1.dp, Color.White.copy(alpha = 0.6f))
                            } else {
                                null
                            }
                        ) {
                            Text(
                                text = stringResource(
                                    when {
                                        isFollowingAuthor -> R.string.user_profile_following_button
                                        isFollowerAuthor -> R.string.follow_back_action
                                        else -> R.string.user_profile_follow_button
                                    }
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isFollowingAuthor) {
                                    Color.White
                                } else {
                                    MaterialTheme.colorScheme.onPrimary
                                },
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                if (shortVideo.caption.isNotBlank()) {
                    Text(
                        text = shortVideo.caption,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        maxLines = if (captionExpanded) 8 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { captionExpanded = !captionExpanded }
                    )
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                PulseActionButton(
                    icon = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = stringResource(if (isLiked) R.string.pulse_unlike_short_cd else R.string.pulse_like_short_cd),
                    label = formatCompactCount(shortVideo.likeCount),
                    tint = if (isLiked) Color(0xFFFF3B5C) else Color.White,
                    onClick = onLikeClick
                )
                PulseActionButton(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    contentDescription = stringResource(R.string.pulse_comments_cd),
                    label = formatCompactCount(shortVideo.commentCount),
                    tint = Color.White,
                    onClick = onCommentClick
                )
                PulseActionButton(
                    icon = Icons.Rounded.Repeat,
                    contentDescription = stringResource(
                        if (isReposted) R.string.pulse_unrepost_short_cd else R.string.pulse_repost_short_cd
                    ),
                    label = formatCompactCount(shortVideo.repostCount),
                    tint = if (isReposted) REPOST_ACTIVE_COLOR else Color.White,
                    onClick = onRepostClick
                )
                PulseActionButton(
                    icon = if (isMuted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                    contentDescription = stringResource(if (isMuted) R.string.pulse_unmute_cd else R.string.pulse_mute_cd),
                    label = stringResource(if (isMuted) R.string.pulse_muted_label else R.string.pulse_sound_label),
                    tint = Color.White,
                    onClick = onMuteClick
                )
                Box {
                    IconButton(onClick = { showMoreMenu = true }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.pulse_more_options_cd),
                            tint = Color.White
                        )
                    }
                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.pulse_hide_short_option)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.VisibilityOff,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onHideClick()
                            }
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun PulseActionButton(
        icon: ImageVector,
        contentDescription: String,
        label: String,
        tint: Color,
        onClick: () -> Unit
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            IconButton(onClick = onClick) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = tint,
                    modifier = Modifier.size(30.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}