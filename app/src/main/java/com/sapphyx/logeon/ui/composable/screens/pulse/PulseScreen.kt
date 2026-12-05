package com.sapphyx.logeon.ui.composable.screens.pulse

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenAction
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenEffect
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenState
import com.sapphyx.logeon.viewModelImpl.pulse.PulseScreenViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withContext
import androidx.core.net.toUri
import com.sapphyx.logeon.R
import java.util.Locale

private const val PRECACHE_BYTES = 512L * 1024L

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

                // Top Header Bar (Pulse title + Refresh + User Search icon)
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
            CommentsBottomSheet(
                shortVideo = targetShort,
                comments = state.comments,
                isLoading = state.isCommentsLoading,
                commentInput = state.commentInput,
                isSubmitting = state.isSubmittingComment,
                onInputChanged = { processUiAction(PulseScreenAction.CommentInputChanged(it)) },
                onSubmitClick = {
                    processUiAction(
                        PulseScreenAction.SubmitCommentClick(
                            targetShort,
                            state.commentInput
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
        val lifecycleOwner = LocalLifecycleOwner.current
        val pagerState = rememberPagerState(pageCount = { state.shorts.size })
        var isUserPaused by remember { mutableStateOf(false) }
        val exoPlayer = remember(state.cacheDataSourceFactory) {
            ExoPlayer.Builder(context).build().apply {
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
                    Lifecycle.Event.ON_PAUSE -> exoPlayer.pause()
                    Lifecycle.Event.ON_RESUME -> if (!isUserPaused) exoPlayer.play()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
        val settledIndex =
            pagerState.settledPage.coerceIn(0, (state.shorts.size - 1).coerceAtLeast(0))
        val activeShort = state.shorts.getOrNull(settledIndex)
        var pageStartedAtMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
        // Attach ExoPlayer to settled Short & report watch progress when leaving it
        LaunchedEffect(activeShort?.shortId, state.cacheDataSourceFactory) {
            val short = activeShort ?: return@LaunchedEffect
            isUserPaused = false
            pageStartedAtMillis = System.currentTimeMillis()
            val mediaItem = MediaItem.fromUri(short.videoUrl)
            val factory = state.cacheDataSourceFactory
            if (factory != null) {
                exoPlayer.setMediaSource(
                    ProgressiveMediaSource.Factory(factory).createMediaSource(mediaItem)
                )
            } else {
                exoPlayer.setMediaItem(mediaItem)
            }
            exoPlayer.playWhenReady = true
            exoPlayer.prepare()
        }
        DisposableEffect(activeShort?.shortId) {
            onDispose {
                if (activeShort != null) {
                    val watchedMs =
                        (System.currentTimeMillis() - pageStartedAtMillis).coerceAtLeast(0L)
                    processUiAction(PulseScreenAction.RecordWatchProgress(activeShort, watchedMs))
                }
            }
        }
        // Pre-cache first 512 KB of next Short for instant swipe playback
        val nextShort = state.shorts.getOrNull(settledIndex + 1)
        LaunchedEffect(nextShort?.shortId, state.cacheDataSourceFactory) {
            val factory = state.cacheDataSourceFactory ?: return@LaunchedEffect
            val upcoming = nextShort ?: return@LaunchedEffect
            if (upcoming.videoUrl.isBlank()) return@LaunchedEffect
            withContext(Dispatchers.IO) {
                runCatching {
                    val dataSource = factory.createDataSource()
                    val dataSpec = DataSpec.Builder()
                        .setUri(upcoming.videoUrl.toUri())
                        .setPosition(0L)
                        .setLength(PRECACHE_BYTES)
                        .build()
                    CacheWriter(dataSource, dataSpec, null, null).cache()
                }
            }
        }
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            key = { index -> state.shorts.getOrNull(index)?.shortId ?: index },
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val short = state.shorts[page]
            val isCurrentPage = page == settledIndex
            val isLiked = short.shortId in state.likedShortIds
            PulseShortPage(
                shortVideo = short,
                isCurrentPage = isCurrentPage,
                exoPlayer = exoPlayer,
                isUserPaused = isUserPaused,
                isLiked = isLiked,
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
                onLikeClick = {
                    processUiAction(PulseScreenAction.ToggleLikeClick(short, isLiked))
                },
                onCommentClick = {
                    processUiAction(PulseScreenAction.OpenCommentsClick(short))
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
        isMuted: Boolean,
        onTogglePlayPause: () -> Unit,
        onAuthorClick: () -> Unit,
        onLikeClick: () -> Unit,
        onCommentClick: () -> Unit,
        onMuteClick: () -> Unit,
        onHideClick: () -> Unit
    ) {
        val context = LocalContext.current
        var captionExpanded by remember(shortVideo.shortId) { mutableStateOf(false) }
        var showMoreMenu by remember(shortVideo.shortId) { mutableStateOf(false) }
        val thumbnailRequest = remember(shortVideo.shortId, shortVideo.videoUrl, context) {
            val cacheKey = "short_thumb_${shortVideo.shortId}"
            ImageRequest.Builder(context)
                .data(shortVideo.videoUrl)
                .videoFrameMillis(1_000L)
                .memoryCacheKey(cacheKey)
                .diskCacheKey(cacheKey)
                .crossfade(true)
                .build()
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(onClick = onTogglePlayPause)
        ) {
            // Thumbnail placeholder underneath video surface
            AsyncImage(
                model = thumbnailRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (isCurrentPage) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = false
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
                    modifier = Modifier.fillMaxSize()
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
            // Bottom gradient for readable text & icons
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))
                        )
                    )
            )
            // Bottom-left author info + caption
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(0.78f)
                    .padding(start = 16.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(R.string.pulse_open_author_cd),
                        onClick = onAuthorClick
                    )
                ) {
                    SmallUserAvatar(
                        photoUrl = shortVideo.authorPhotoUrl,
                        username = shortVideo.authorUsername,
                        displayName = shortVideo.authorDisplayName,
                        sizeDp = 40
                    )
                    Column {
                        if (!shortVideo.authorDisplayName.isNullOrBlank()) {
                            Text(
                                text = shortVideo.authorDisplayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                        Text(
                            text = "@${shortVideo.authorUsername}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White.copy(alpha = 0.9f)
                        )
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
            // Right-side vertical social action rail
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

    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun CommentsBottomSheet(
        shortVideo: ShortVideo,
        comments: List<ShortComment>,
        isLoading: Boolean,
        commentInput: String,
        isSubmitting: Boolean,
        onInputChanged: (String) -> Unit,
        onSubmitClick: () -> Unit,
        onAuthorClick: (String) -> Unit,
        onDismiss: () -> Unit
    ) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Text(
                    text = stringResource(
                        R.string.pulse_comments_sheet_title,
                        shortVideo.commentCount
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                )
                HorizontalDivider()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                ) {
                    when {
                        isLoading && comments.isEmpty() -> {
                            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        }

                        comments.isEmpty() -> {
                            Text(
                                text = stringResource(R.string.pulse_comments_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }

                        else -> {
                            LazyColumn(
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(comments, key = { it.commentId }) { comment ->
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.Top,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        SmallUserAvatar(
                                            photoUrl = comment.authorPhotoUrl,
                                            username = comment.authorUsername,
                                            displayName = comment.authorDisplayName,
                                            sizeDp = 34,
                                            modifier = Modifier.clickable {
                                                onAuthorClick(comment.authorUid)
                                            }
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "@${comment.authorUsername}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.clickable {
                                                    onAuthorClick(comment.authorUid)
                                                }
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = comment.text,
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = commentInput,
                        onValueChange = onInputChanged,
                        placeholder = { Text(stringResource(R.string.pulse_comment_input_placeholder)) },
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onSubmitClick,
                        enabled = commentInput.trim().isNotEmpty() && !isSubmitting
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = stringResource(R.string.pulse_send_comment_cd),
                                tint = if (commentInput.trim().isNotEmpty()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SmallUserAvatar(
        photoUrl: String?,
        username: String,
        displayName: String?,
        sizeDp: Int,
        modifier: Modifier = Modifier
    ) {
        val fallbackInitial = stringResource(R.string.pulse_avatar_fallback_initial)
        val fallbackLetter = remember(displayName, username, fallbackInitial) {
            val initialChar = displayName?.trim()?.firstOrNull() ?: username.firstOrNull()
            initialChar?.uppercaseChar()?.toString() ?: fallbackInitial
        }
        Surface(
            modifier = modifier
                .size(sizeDp.dp)
                .clip(CircleShape),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.5f))
        ) {
            if (!photoUrl.isNullOrBlank()) {
                val context = LocalContext.current
                val request = remember(photoUrl, context) {
                    ImageRequest.Builder(context)
                        .data(photoUrl)
                        .memoryCacheKey(photoUrl)
                        .diskCacheKey(photoUrl)
                        .crossfade(true)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = stringResource(R.string.pulse_user_avatar_cd),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = fallbackLetter,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }

    @Composable
    private fun formatCompactCount(count: Long): String = when {
        count >= 1_000_000L -> String.format(
            Locale.US,
            stringResource(R.string.pulse_count_millions),
            count / 1_000_000.0
        )
        count >= 1_000L -> String.format(
            Locale.US,
            stringResource(R.string.pulse_count_thousands),
            count / 1_000.0
        )
        else -> count.coerceAtLeast(0L).toString()
    }
}