package com.sapphyx.logeon.ui.composable.screens.userProfile

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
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
        val usernameHandle = state.profile?.username
            ?.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.username_handle, it) }
        val topBarTitle = usernameHandle ?: stringResource(R.string.user_profile_fallback_title)

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = topBarTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { processUiAction(UserProfileScreenAction.BackClick) }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.user_search_back_cd)
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when {
                    state.isLoading -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }

                    state.loadError != null -> {
                        Text(
                            text = state.loadError,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp)
                        )
                    }

                    state.profile != null -> {
                        PublicProfileContent(
                            profile = state.profile,
                            age = state.age,
                            userShorts = state.userShorts,
                            isShortsLoading = state.isShortsLoading,
                            shortsLoadError = state.shortsLoadError,
                            onShortClick = { shortVideo ->
                                processUiAction(UserProfileScreenAction.ShortClicked(shortVideo))
                            }
                        )
                    }
                }
            }
        }

        state.activeShort?.let { activeShort ->
            PublicShortPlayerDialog(
                shortVideo = activeShort,
                cacheDataSourceFactory = state.cacheDataSourceFactory,
                onDismiss = { processUiAction(UserProfileScreenAction.CloseShortPlayerClick) }
            )
        }
    }

    @Composable
    private fun PublicProfileContent(
        profile: UserProfile,
        age: Int?,
        userShorts: List<ProfileShortItem>,
        isShortsLoading: Boolean,
        shortsLoadError: String?,
        onShortClick: (ShortVideo) -> Unit
    ) {
        val fallbackInitial = stringResource(R.string.pulse_avatar_fallback_initial)
        val avatarLetter = remember(profile.displayName, profile.username, fallbackInitial) {
            val ch = profile.displayName?.trim()?.firstOrNull() ?: profile.username.firstOrNull()
            ch?.uppercaseChar()?.toString() ?: fallbackInitial
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                modifier = Modifier
                    .size(104.dp)
                    .clip(CircleShape),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                border = BorderStroke(
                    width = 2.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                if (!profile.photoUrl.isNullOrBlank()) {
                    val context = LocalContext.current
                    val imageRequest = remember(profile.photoUrl, context) {
                        ImageRequest.Builder(context)
                            .data(profile.photoUrl)
                            .memoryCacheKey(profile.photoUrl)
                            .diskCacheKey(profile.photoUrl)
                            .crossfade(true)
                            .build()
                    }
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = stringResource(R.string.pulse_user_avatar_cd),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = avatarLetter,
                            style = MaterialTheme.typography.headlineLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
            if (!profile.displayName.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = profile.displayName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(modifier = Modifier.height(if (profile.displayName.isNullOrBlank()) 16.dp else 4.dp))
            Text(
                text = stringResource(R.string.username_handle, profile.username),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center
            )
            if (!profile.bio.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = profile.bio,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (profile.country.isNotBlank() || age != null) {
                Spacer(modifier = Modifier.height(20.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))
            }
            if (profile.country.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = profile.country,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (age != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Cake,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.profile_age_label, age),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.VideoLibrary,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.profile_shorts_section_title, userShorts.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            when {
                isShortsLoading && userShorts.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                shortsLoadError != null && userShorts.isEmpty() -> {
                    Text(
                        text = shortsLoadError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp)
                    )
                }

                userShorts.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.user_profile_shorts_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp)
                    )
                }

                else -> {
                    PublicShortsGrid(
                        shortItems = userShorts,
                        onShortClick = onShortClick
                    )
                }
            }
        }
    }

    @Composable
    private fun PublicShortsGrid(
        shortItems: List<ProfileShortItem>,
        onShortClick: (ShortVideo) -> Unit
    ) {
        val rows = remember(shortItems) { shortItems.chunked(3) }
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowItems.forEach { item ->
                        PublicShortGridTile(
                            item = item,
                            onClick = { onShortClick(item.shortVideo) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(3 - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }

    @Composable
    private fun PublicShortGridTile(
        item: ProfileShortItem,
        onClick: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        val shortVideo = item.shortVideo
        val context = LocalContext.current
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
            modifier = modifier
                .aspectRatio(9f / 16f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.profile_play_short_cd),
                    onClick = onClick
                )
        ) {
            AsyncImage(
                model = thumbnailRequest,
                contentDescription = shortVideo.caption.ifBlank {
                    stringResource(R.string.profile_play_short_cd)
                },
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))
                        )
                    )
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = item.formattedDuration,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }

    @OptIn(UnstableApi::class)
    @Composable
    private fun PublicShortPlayerDialog(
        shortVideo: ShortVideo,
        cacheDataSourceFactory: CacheDataSource.Factory?,
        onDismiss: () -> Unit
    ) {
        val context = LocalContext.current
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
        DisposableEffect(exoPlayer) {
            onDispose {
                exoPlayer.release()
            }
        }
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnBackPress = true,
                dismissOnClickOutside = false
            )
        ) {
            BackHandler { onDismiss() }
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
                        .align(Alignment.TopStart),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.profile_close_short_cd),
                            tint = Color.White
                        )
                    }
                }
                if (shortVideo.caption.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomStart)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.75f)
                                    )
                                )
                            )
                            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 72.dp)
                    ) {
                        Text(
                            text = shortVideo.caption,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}