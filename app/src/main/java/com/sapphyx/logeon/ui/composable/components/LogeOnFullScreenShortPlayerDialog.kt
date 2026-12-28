package com.sapphyx.logeon.ui.composable.components

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.ui.composable.components.exoPlayer.LogeOnExoPlayerFactory
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val ACCUMULATED_TIME = 0L
private const val DELAY_TIME = 200L
private const val DOUBLE_TAP_HEART_DURATION_MS = 650L
private val REPOST_ACTIVE_COLOR = Color(0xFF10B981)

@OptIn(UnstableApi::class)
@Composable
fun LogeOnFullScreenShortPlayerDialog(
    shorts: List<ShortVideo>,
    initialShort: ShortVideo,
    cacheDataSourceFactory: CacheDataSource.Factory?,
    dismissEnabled: Boolean = true,
    likedShortIds: Set<String> = emptySet(),
    repostedShortIds: Set<String> = emptySet(),
    onActiveShortChanged: (ShortVideo) -> Unit = {},
    onLikeClick: ((ShortVideo, Boolean) -> Unit)? = null,
    onCommentClick: ((ShortVideo) -> Unit)? = null,
    onRepostClick: ((ShortVideo, Boolean) -> Unit)? = null,
    onWatchProgress: ((ShortVideo, Long) -> Unit)? = null,
    isCommentsSheetOpen: Boolean = false,
    comments: List<ShortComment> = emptyList(),
    isCommentsLoading: Boolean = false,
    hasMoreComments: Boolean = false,
    isLoadingMoreComments: Boolean = false,
    onLoadMoreComments: () -> Unit = {},
    commentInput: String = "",
    isSubmittingComment: Boolean = false,
    onCommentInputChanged: (String) -> Unit = {},
    onSubmitCommentClick: () -> Unit = {},
    onCommentAuthorClick: ((String) -> Unit)? = null,
    currentUserUid: String = "",
    commentSortOption: CommentSortOption = CommentSortOption.MOST_POPULAR,
    onCommentSortOptionChanged: (CommentSortOption) -> Unit = {},
    likedCommentIds: Set<String> = emptySet(),
    onToggleCommentLike: (ShortComment, Boolean) -> Unit = { _, _ -> },
    onTogglePinComment: (ShortComment, Boolean) -> Unit = { _, _ -> },
    repliesByParentId: Map<String, List<ShortComment>> = emptyMap(),
    expandedReplyParentIds: Set<String> = emptySet(),
    loadingRepliesParentIds: Set<String> = emptySet(),
    onToggleRepliesExpanded: (String, Boolean) -> Unit = { _, _ -> },
    replyingToComment: ShortComment? = null,
    onReplyToCommentClick: (ShortComment) -> Unit = {},
    onCancelReplyClick: () -> Unit = {},
    deletingCommentIds: Set<String> = emptySet(),
    commentPendingDeletion: ShortComment? = null,
    onRequestDeleteComment: (ShortComment) -> Unit = {},
    onDismissDeleteCommentDialog: () -> Unit = {},
    onConfirmDeleteComment: (ShortComment) -> Unit = {},
    onDismissComments: () -> Unit = {},
    onDismiss: () -> Unit,
    onShortViewed: ((ShortVideo, Long) -> Unit)? = null,
    trailingTopAction: (@Composable RowScope.() -> Unit)? = null,
    hasMoreRepliesByParentId: Map<String, Boolean> = emptyMap(),
    loadingMoreRepliesParentIds: Set<String> = emptySet(),
    onLoadMoreReplies: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var lastKnownIndex by remember(initialShort.shortId) {
        mutableIntStateOf(
            shorts.indexOfFirst { it.shortId == initialShort.shortId }.coerceAtLeast(0)
        )
    }

    val effectiveShorts = remember(shorts, initialShort) {
        val currentIndex = shorts.indexOfFirst { it.shortId == initialShort.shortId }
        if (currentIndex >= 0) {
            lastKnownIndex = currentIndex
            shorts
        } else {
            val insertIndex = lastKnownIndex.coerceIn(0, shorts.size)
            shorts.toMutableList().apply { add(insertIndex, initialShort) }
        }
    }

    val initialIndex = remember(initialShort.shortId) {
        effectiveShorts.indexOfFirst { it.shortId == initialShort.shortId }.coerceAtLeast(0)
    }

    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { effectiveShorts.size }
    )

    var isMuted by rememberSaveable { mutableStateOf(false) }
    var isUserPaused by remember { mutableStateOf(false) }
    var isLifecycleResumed by remember { mutableStateOf(true) }
    var lastPreparedShortId by remember { mutableStateOf<String?>(null) }

    val latestOnWatchProgress by rememberUpdatedState(onWatchProgress)
    val latestOnShortViewed by rememberUpdatedState(onShortViewed)
    val latestOnActiveShortChanged by rememberUpdatedState(onActiveShortChanged)
    val latestOnDismissComments by rememberUpdatedState(onDismissComments)

    val exoPlayer = remember(cacheDataSourceFactory) {
        LogeOnExoPlayerFactory.createStreamingPlayer(
            context = context,
            cacheDataSourceFactory = cacheDataSourceFactory
        ).apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.release()
        }
    }

    LaunchedEffect(isMuted) {
        exoPlayer.volume = if (isMuted) 0f else 1f
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    isLifecycleResumed = false
                    exoPlayer.pause()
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
        }
    }

    val activeIndex =
        pagerState.currentPage.coerceIn(0, (effectiveShorts.size - 1).coerceAtLeast(0))
    val activeShort = effectiveShorts.getOrNull(activeIndex) ?: initialShort

    val settledIndex =
        pagerState.settledPage.coerceIn(0, (effectiveShorts.size - 1).coerceAtLeast(0))
    val settledShort = effectiveShorts.getOrNull(settledIndex) ?: initialShort

    LaunchedEffect(settledShort.shortId) {
        if (settledShort.shortId != initialShort.shortId) {
            if (isCommentsSheetOpen) {
                latestOnDismissComments()
            }
            latestOnActiveShortChanged(settledShort)
        }
    }
    val shouldKeepScreenOn = !isUserPaused && isLifecycleResumed
    DisposableEffect(view, shouldKeepScreenOn) {
        view.keepScreenOn = shouldKeepScreenOn
        onDispose {
            view.keepScreenOn = false
        }
    }
    LaunchedEffect(activeShort.shortId, exoPlayer) {
        if (lastPreparedShortId == activeShort.shortId && exoPlayer.playbackState != Player.STATE_IDLE) {
            return@LaunchedEffect
        }
        lastPreparedShortId = activeShort.shortId
        isUserPaused = false
        exoPlayer.setMediaItem(MediaItem.fromUri(activeShort.videoUrl), true)
        exoPlayer.prepare()
        if (isLifecycleResumed) {
            exoPlayer.play()
        }
    }
    val latestSettledShort by rememberUpdatedState(settledShort)
    DisposableEffect(settledShort.shortId) {
        onDispose {
            val watchedMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            latestOnWatchProgress?.invoke(latestSettledShort, watchedMs)
        }
    }
    LaunchedEffect(settledShort.shortId, isLifecycleResumed) {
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
        latestOnShortViewed?.invoke(latestSettledShort, accumulatedActiveMs)
    }
    Dialog(
        onDismissRequest = { if (dismissEnabled) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = dismissEnabled,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(enabled = dismissEnabled) {
            if (isCommentsSheetOpen) {
                onDismissComments()
            } else {
                onDismiss()
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            VerticalPager(
                state = pagerState,
                userScrollEnabled = dismissEnabled,
                beyondViewportPageCount = 1,
                key = { index -> effectiveShorts.getOrNull(index)?.shortId ?: index },
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val short = effectiveShorts.getOrNull(page) ?: return@VerticalPager
                val isCurrentPage = page == activeIndex
                val isLiked = short.shortId in likedShortIds
                val isReposted = short.shortId in repostedShortIds
                FullScreenShortPage(
                    shortVideo = short,
                    isCurrentPage = isCurrentPage,
                    exoPlayer = exoPlayer,
                    isUserPaused = isUserPaused,
                    isLiked = isLiked,
                    isReposted = isReposted,
                    isMuted = isMuted,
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
                    onLikeClick = onLikeClick?.let { callback ->
                        { callback(short, isLiked) }
                    },
                    onCommentClick = onCommentClick?.let { callback ->
                        { callback(short) }
                    },
                    onRepostClick = onRepostClick?.let { callback ->
                        { callback(short, isReposted) }
                    },
                    onMuteClick = { isMuted = !isMuted }
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onDismiss,
                    enabled = dismissEnabled
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.profile_close_short_cd),
                        tint = Color.White
                    )
                }
                trailingTopAction?.invoke(this)
            }
            if (isCommentsSheetOpen) {
                LogeOnCommentsBottomSheet(
                    shortVideo = settledShort,
                    comments = comments,
                    isLoading = isCommentsLoading,
                    commentInput = commentInput,
                    isSubmitting = isSubmittingComment,
                    onInputChanged = onCommentInputChanged,
                    onSubmitClick = onSubmitCommentClick,
                    onAuthorClick = onCommentAuthorClick,
                    currentUserUid = currentUserUid,
                    sortOption = commentSortOption,
                    onSortOptionChanged = onCommentSortOptionChanged,
                    likedCommentIds = likedCommentIds,
                    onToggleCommentLike = onToggleCommentLike,
                    onTogglePinComment = onTogglePinComment,
                    repliesByParentId = repliesByParentId,
                    expandedReplyParentIds = expandedReplyParentIds,
                    loadingRepliesParentIds = loadingRepliesParentIds,
                    onToggleRepliesExpanded = onToggleRepliesExpanded,
                    replyingToComment = replyingToComment,
                    onReplyClick = onReplyToCommentClick,
                    onCancelReply = onCancelReplyClick,
                    deletingCommentIds = deletingCommentIds,
                    commentPendingDeletion = commentPendingDeletion,
                    onRequestDeleteComment = onRequestDeleteComment,
                    onDismissDeleteDialog = onDismissDeleteCommentDialog,
                    onConfirmDeleteComment = onConfirmDeleteComment,
                    onDismiss = onDismissComments,
                    hasMoreComments = hasMoreComments,
                    isLoadingMore = isLoadingMoreComments,
                    onLoadMore = onLoadMoreComments,
                    hasMoreRepliesByParentId = hasMoreRepliesByParentId,
                    loadingMoreRepliesParentIds = loadingMoreRepliesParentIds,
                    onLoadMoreReplies = onLoadMoreReplies
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun FullScreenShortPage(
    shortVideo: ShortVideo,
    isCurrentPage: Boolean,
    exoPlayer: ExoPlayer,
    isUserPaused: Boolean,
    isLiked: Boolean,
    isReposted: Boolean,
    isMuted: Boolean,
    onTogglePlayPause: () -> Unit,
    onLikeClick: (() -> Unit)?,
    onCommentClick: (() -> Unit)?,
    onRepostClick: (() -> Unit)?,
    onMuteClick: () -> Unit
) {
    var captionExpanded by remember(shortVideo.shortId) { mutableStateOf(false) }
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
            hasRenderedFirstFrame = false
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
                    if (onLikeClick != null) {
                        showDoubleTapHeart = true
                        if (!isLiked) {
                            onLikeClick()
                        }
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
        if (shortVideo.caption.isNotBlank()) {
            Text(
                text = shortVideo.caption,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                maxLines = if (captionExpanded) 8 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(0.78f)
                    .padding(start = 16.dp, bottom = 28.dp)
                    .clickable { captionExpanded = !captionExpanded }
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (onLikeClick != null) {
                ShortPlayerActionButton(
                    icon = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    contentDescription = stringResource(
                        if (isLiked) R.string.pulse_unlike_short_cd
                        else R.string.pulse_like_short_cd
                    ),
                    label = formatCompactCount(shortVideo.likeCount),
                    tint = if (isLiked) Color(0xFFFF3B5C) else Color.White,
                    onClick = onLikeClick
                )
            }
            if (onCommentClick != null) {
                ShortPlayerActionButton(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    contentDescription = stringResource(R.string.pulse_comments_cd),
                    label = formatCompactCount(shortVideo.commentCount),
                    tint = Color.White,
                    onClick = onCommentClick
                )
            }
            if (onRepostClick != null) {
                ShortPlayerActionButton(
                    icon = Icons.Rounded.Repeat,
                    contentDescription = stringResource(
                        if (isReposted) R.string.pulse_unrepost_short_cd
                        else R.string.pulse_repost_short_cd
                    ),
                    label = formatCompactCount(shortVideo.repostCount),
                    tint = if (isReposted) REPOST_ACTIVE_COLOR else Color.White,
                    onClick = onRepostClick
                )
            }
            ShortPlayerActionButton(
                icon = if (isMuted) {
                    Icons.AutoMirrored.Outlined.VolumeOff
                } else {
                    Icons.AutoMirrored.Outlined.VolumeUp
                },
                contentDescription = stringResource(
                    if (isMuted) R.string.pulse_unmute_cd else R.string.pulse_mute_cd
                ),
                label = stringResource(
                    if (isMuted) R.string.pulse_muted_label else R.string.pulse_sound_label
                ),
                tint = Color.White,
                onClick = onMuteClick
            )
        }
    }
}

@Composable
private fun ShortPlayerActionButton(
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