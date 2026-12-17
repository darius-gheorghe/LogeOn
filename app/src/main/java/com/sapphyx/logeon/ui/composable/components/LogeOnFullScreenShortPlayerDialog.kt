package com.sapphyx.logeon.ui.composable.components

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.repository.VideoRepository
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val ACCUMULATED_TIME = 0L
private const val DELAY_TIME = 200L

@OptIn(UnstableApi::class)
@Composable
fun LogeOnFullScreenShortPlayerDialog(
    shortVideo: ShortVideo,
    cacheDataSourceFactory: CacheDataSource.Factory?,
    dismissEnabled: Boolean = true,
    isLiked: Boolean = false,
    onLikeClick: (() -> Unit)? = null,
    onCommentClick: (() -> Unit)? = null,
    onWatchProgress: ((ShortVideo, Long) -> Unit)? = null,
    isCommentsSheetOpen: Boolean = false,
    comments: List<ShortComment> = emptyList(),
    isCommentsLoading: Boolean = false,
    hasMoreComments: Boolean = false,
    isLoadingMoreComments: Boolean = false,
    onLoadMore: () -> Unit = {},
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
    trailingTopAction: (@Composable RowScope.() -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestShort by rememberUpdatedState(shortVideo)
    val latestOnWatchProgress by rememberUpdatedState(onWatchProgress)

    val exoPlayer = remember(shortVideo.videoUrl, cacheDataSourceFactory) {
        ExoPlayer.Builder(context).build().apply {
            val mediaItem = MediaItem.fromUri(shortVideo.videoUrl)
            if (cacheDataSourceFactory != null) {
                setMediaSource(
                    ProgressiveMediaSource.Factory(cacheDataSourceFactory)
                        .createMediaSource(mediaItem)
                )
            } else {
                setMediaItem(mediaItem)
            }
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
            prepare()
        }
    }

    val latestOnShortViewed by rememberUpdatedState(onShortViewed)

    LaunchedEffect(exoPlayer, shortVideo.shortId) {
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
        latestOnShortViewed?.invoke(latestShort, accumulatedActiveMs)
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> exoPlayer.pause()
                Lifecycle.Event.ON_RESUME -> exoPlayer.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(exoPlayer, shortVideo.shortId) {
        onDispose {
            val watchedMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            latestOnWatchProgress?.invoke(latestShort, watchedMs)
            exoPlayer.release()
        }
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
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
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

            if (shortVideo.caption.isNotBlank() || onLikeClick != null || onCommentClick != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                ) {
                    LogeOnBottomVideoScrim(
                        endAlpha = 0.78f,
                        modifier = Modifier.matchParentSize()
                    )
                    if (shortVideo.caption.isNotBlank()) {
                        Text(
                            text = shortVideo.caption,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth(0.78f)
                                .padding(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 24.dp,
                                    bottom = 96.dp
                                )
                        )
                    }
                    if (onLikeClick != null || onCommentClick != null) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = 96.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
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
                        }
                    }
                }
            }
            if (isCommentsSheetOpen) {
                LogeOnCommentsBottomSheet(
                    shortVideo = shortVideo,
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
                    onLoadMore = onLoadMore,
                )
            }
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