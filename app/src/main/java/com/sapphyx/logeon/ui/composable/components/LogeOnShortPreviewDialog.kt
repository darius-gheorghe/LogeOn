package com.sapphyx.logeon.ui.composable.components

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.ui.composable.components.exoPlayer.LogeOnExoPlayerFactory
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val PREVIEW_TICK_MS = 200L
private const val SCALE_LABEL = "shortPreviewScale"
private const val ALPHA_LABEL = "shortPreviewAlpha"

@OptIn(UnstableApi::class)
@Composable
fun LogeOnShortPreviewDialog(
    shortVideo: ShortVideo,
    cacheDataSourceFactory: CacheDataSource.Factory?,
    onDismiss: () -> Unit,
    onWatchProgress: ((ShortVideo, Long) -> Unit)? = null,
    onShortViewed: ((ShortVideo, Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }

    val scale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.88f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = SCALE_LABEL
    )
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        label = ALPHA_LABEL
    )

    var isUserPaused by remember(shortVideo.shortId) { mutableStateOf(false) }
    var isLifecycleResumed by remember { mutableStateOf(true) }
    var hasRenderedFirstFrame by remember(shortVideo.shortId) { mutableStateOf(false) }

    val latestShort by rememberUpdatedState(shortVideo)
    val latestOnWatchProgress by rememberUpdatedState(onWatchProgress)
    val latestOnShortViewed by rememberUpdatedState(onShortViewed)

    val exoPlayer = remember(cacheDataSourceFactory) {
        LogeOnExoPlayerFactory.createStreamingPlayer(
            context = context,
            cacheDataSourceFactory = cacheDataSourceFactory
        ).apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }

    DisposableEffect(exoPlayer, shortVideo.shortId) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                hasRenderedFirstFrame = true
            }
        }
        exoPlayer.addListener(listener)
        exoPlayer.setMediaItem(MediaItem.fromUri(shortVideo.videoUrl))
        exoPlayer.prepare()
        if (isLifecycleResumed) {
            exoPlayer.play()
        }
        onDispose {
            val watchedMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            latestOnWatchProgress?.invoke(latestShort, watchedMs)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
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

    val shouldKeepScreenOn = !isUserPaused && isLifecycleResumed
    DisposableEffect(view, shouldKeepScreenOn) {
        view.keepScreenOn = shouldKeepScreenOn
        onDispose {
            view.keepScreenOn = false
        }
    }

    LaunchedEffect(shortVideo.shortId, isLifecycleResumed) {
        if (!isLifecycleResumed) return@LaunchedEffect
        var accumulatedActiveMs = 0L
        var lastTickMs = System.currentTimeMillis()
        while (accumulatedActiveMs < VideoRepository.SHORT_VIEW_THRESHOLD_MS) {
            delay(PREVIEW_TICK_MS.milliseconds)
            val nowMs = System.currentTimeMillis()
            if (exoPlayer.isPlaying) {
                accumulatedActiveMs += (nowMs - lastTickMs).coerceAtLeast(0L)
            }
            lastTickMs = nowMs
        }
        latestOnShortViewed?.invoke(latestShort, accumulatedActiveMs)
    }

    val thumbnailRequest = rememberShortThumbnailRequest(
        shortId = shortVideo.shortId,
        videoUrl = shortVideo.videoUrl
    )

    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val backdropColor = if (isDarkTheme) {
        MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f * alpha)
    } else {
        MaterialTheme.colorScheme.scrim.copy(alpha = 0.48f * alpha)
    }

    val dismissInteraction = remember { MutableInteractionSource() }
    val videoTapInteraction = remember { MutableInteractionSource() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler(onBack = onDismiss)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backdropColor)
                .clickable(
                    interactionSource = dismissInteraction,
                    indication = null,
                    onClick = onDismiss
                )
                .padding(horizontal = 32.dp, vertical = 48.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color.Black,
                tonalElevation = 6.dp,
                shadowElevation = 12.dp,
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .aspectRatio(9f / 16f)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    }
                    .clickable(
                        interactionSource = videoTapInteraction,
                        indication = null,
                        onClick = {
                            if (exoPlayer.isPlaying) {
                                exoPlayer.pause()
                                isUserPaused = true
                            } else {
                                exoPlayer.play()
                                isUserPaused = false
                            }
                        }
                    )
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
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
                        update = { playerView ->
                            if (playerView.player !== exoPlayer) {
                                playerView.player = exoPlayer
                            }
                        },
                        onRelease = { playerView ->
                            playerView.player = null
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    if (!hasRenderedFirstFrame) {
                        AsyncImage(
                            model = thumbnailRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (isUserPaused) {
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
                }
            }
        }
    }
}