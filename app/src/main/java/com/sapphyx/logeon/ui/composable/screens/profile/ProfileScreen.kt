package com.sapphyx.logeon.ui.composable.screens.profile

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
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
import com.sapphyx.logeon.ui.util.toErrorMessage
import com.sapphyx.logeon.util.CountryProvider
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenEffect
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenState
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenViewModel
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem
import kotlinx.coroutines.flow.SharedFlow
import java.util.Locale

object ProfileScreen :
    BaseScreen<ProfileScreenState, ProfileScreenAction, ProfileScreenEffect, ProfileScreenViewModel>() {

    @OptIn(UnstableApi::class)
    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Screen(
        state: ProfileScreenState,
        effect: SharedFlow<ProfileScreenEffect>,
        processUiAction: (action: ProfileScreenAction) -> Unit
    ) {
        val snackbarHostState = remember { SnackbarHostState() }
        val updatedMessage = stringResource(R.string.profile_updated_message)
        val shortDeletedMessage = stringResource(R.string.profile_short_deleted_message)

        LaunchedEffect(Unit) {
            effect.collect { currentEffect ->
                when (currentEffect) {
                    is ProfileScreenEffect.ShowProfileUpdatedMessage ->
                        snackbarHostState.showSnackbar(updatedMessage)

                    is ProfileScreenEffect.ShowShortDeletedMessage ->
                        snackbarHostState.showSnackbar(shortDeletedMessage)

                    is ProfileScreenEffect.ShowErrorMessage ->
                        snackbarHostState.showSnackbar(currentEffect.message)
                }
            }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.profile_screen_title)) },
                    actions = {
                        if (state.profile != null && !state.isEditing) {
                            IconButton(
                                onClick = { processUiAction(ProfileScreenAction.EditClick) }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = stringResource(R.string.profile_edit_content_description)
                                )
                            }
                        }
                        IconButton(
                            onClick = { processUiAction(ProfileScreenAction.SettingsClick) }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = stringResource(R.string.profile_settings_content_description)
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

                    state.profile != null && state.isEditing -> {
                        EditProfileContent(
                            state = state,
                            currentProfile = state.profile,
                            processUiAction = processUiAction
                        )
                    }

                    state.profile != null -> {
                        ViewProfileContent(
                            profile = state.profile,
                            age = state.age,
                            userShorts = state.userShorts,
                            isShortsLoading = state.isShortsLoading,
                            shortsLoadError = state.shortsLoadError,
                            onShortClick = { shortVideo ->
                                processUiAction(ProfileScreenAction.ShortClicked(shortVideo))
                            }
                        )
                    }
                }
            }
        }

        state.activeShort?.let { activeShort ->
            FullScreenShortPlayerDialog(
                shortVideo = activeShort,
                cacheDataSourceFactory = state.cacheDataSourceFactory,
                isDeleting = state.isDeletingShort,
                onDismiss = { processUiAction(ProfileScreenAction.CloseShortPlayerClick) },
                onDeleteConfirmed = {
                    processUiAction(ProfileScreenAction.DeleteShortClick(activeShort.shortId))
                }
            )
        }
    }

    @Composable
    private fun ProfileAvatar(
        photoModel: Any?,
        fallbackLetter: String,
        isEditing: Boolean,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        onPickPhotoClick: () -> Unit = {},
        onRemovePhotoClick: () -> Unit = {},
    ) {
        val hasPhoto = when (photoModel) {
            is String -> photoModel.isNotBlank()
            null -> false
            else -> true
        }
        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier.size(104.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .then(
                            if (isEditing && enabled) {
                                Modifier.clickable(
                                    role = Role.Button,
                                    onClickLabel = "Change profile photo",
                                    onClick = onPickPhotoClick
                                )
                            } else {
                                Modifier
                            }
                        ),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    if (hasPhoto) {
                        val context = LocalContext.current
                        val imageRequest = remember(photoModel, context) {
                            ImageRequest.Builder(context)
                                .data(photoModel)
                                .apply {
                                    if (photoModel is String) {
                                        memoryCacheKey(photoModel)
                                        diskCacheKey(photoModel)
                                    }
                                }
                                .crossfade(true)
                                .build()
                        }
                        AsyncImage(
                            model = imageRequest,
                            contentDescription = "Profile photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = fallbackLetter,
                                style = MaterialTheme.typography.headlineLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
                if (isEditing) {
                    Surface(
                        onClick = onPickPhotoClick,
                        enabled = enabled,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.surface),
                        modifier = Modifier
                            .size(32.dp)
                            .align(Alignment.BottomEnd)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.CameraAlt,
                                contentDescription = "Select profile photo",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            if (isEditing) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onPickPhotoClick,
                        enabled = enabled
                    ) {
                        Text(text = if (hasPhoto) "Change photo" else "Add photo")
                    }
                    if (hasPhoto) {
                        TextButton(
                            onClick = onRemovePhotoClick,
                            enabled = enabled,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text(text = "Remove")
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ViewProfileContent(
        profile: UserProfile,
        age: Int?,
        userShorts: List<ProfileShortItem>,
        isShortsLoading: Boolean,
        shortsLoadError: String?,
        onShortClick: (ShortVideo) -> Unit
    ) {
        val avatarLetter = remember(profile.displayName, profile.username) {
            (profile.displayName?.trim()?.firstOrNull() ?: profile.username.firstOrNull() ?: '?')
                .uppercaseChar()
                .toString()
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ProfileAvatar(
                photoModel = profile.photoUrl,
                fallbackLetter = avatarLetter,
                isEditing = false
            )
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
                text = "@${profile.username}",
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
            Spacer(modifier = Modifier.height(20.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))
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
                        text = stringResource(R.string.profile_shorts_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp)
                    )
                }

                else -> {
                    ShortsGrid(
                        shortItems = userShorts,
                        onShortClick = onShortClick
                    )
                }
            }
        }
    }

    @Composable
    private fun ShortsGrid(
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
                        ShortGridTile(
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
    private fun ShortGridTile(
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
    private fun FullScreenShortPlayerDialog(
        shortVideo: ShortVideo,
        cacheDataSourceFactory: CacheDataSource.Factory?,
        isDeleting: Boolean,
        onDismiss: () -> Unit,
        onDeleteConfirmed: () -> Unit
    ) {
        val context = LocalContext.current
        var showDeleteConfirm by remember { mutableStateOf(false) }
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
            onDismissRequest = { if (!isDeleting) onDismiss() },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnBackPress = !isDeleting,
                dismissOnClickOutside = false
            )
        ) {
            BackHandler(enabled = !isDeleting) {
                onDismiss()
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
                        enabled = !isDeleting
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.profile_close_short_cd),
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = { showDeleteConfirm = true },
                        enabled = !isDeleting
                    ) {
                        if (isDeleting) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.profile_delete_short_cd),
                                tint = Color.White
                            )
                        }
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
        if (showDeleteConfirm) {
            AlertDialog(
                onDismissRequest = { showDeleteConfirm = false },
                title = { Text(stringResource(R.string.profile_delete_short_dialog_title)) },
                text = { Text(stringResource(R.string.profile_delete_short_dialog_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDeleteConfirm = false
                            onDeleteConfirmed()
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text(stringResource(R.string.profile_delete_short_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteConfirm = false }) {
                        Text(stringResource(R.string.profile_cancel_button))
                    }
                }
            )
        }
    }

    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @UnstableApi
    @Composable
    private fun EditProfileContent(
        state: ProfileScreenState,
        currentProfile: UserProfile,
        processUiAction: (action: ProfileScreenAction) -> Unit
    ) {
        val availableText = stringResource(R.string.onboarding_username_available)
        var countryExpanded by remember { mutableStateOf(false) }
        val photoPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            processUiAction(ProfileScreenAction.PhotoSelected(uri))
        }
        val avatarLetter =
            remember(state.editDisplayName, state.editUsername, currentProfile.username) {
                (
                        state.editDisplayName.trim().firstOrNull()
                            ?: state.editUsername.trim().firstOrNull()
                            ?: currentProfile.username.firstOrNull()
                            ?: '?'
                        )
                    .uppercaseChar()
                    .toString()
            }
        val previewPhotoModel: Any? = when {
            state.selectedPhotoUri != null -> state.selectedPhotoUri
            state.isPhotoRemoved -> null
            else -> currentProfile.photoUrl
        }
        val currentLocale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
        val countries by produceState(
            initialValue = CountryProvider.getCachedCountries(currentLocale).orEmpty(),
            key1 = currentLocale
        ) {
            if (value.isEmpty()) {
                value = CountryProvider.getSortedCountriesAsync(currentLocale)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ProfileAvatar(
                photoModel = previewPhotoModel,
                fallbackLetter = avatarLetter,
                isEditing = true,
                enabled = !state.isSaving,
                onPickPhotoClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onRemovePhotoClick = {
                    processUiAction(ProfileScreenAction.RemovePhotoClick)
                }
            )
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = state.editUsername,
                onValueChange = {
                    processUiAction(
                        ProfileScreenAction.UsernameChanged(
                            username = it,
                            currentUsername = currentProfile.username
                        )
                    )
                },
                label = { Text(stringResource(R.string.onboarding_username_label)) },
                prefix = { Text("@") },
                trailingIcon = if (state.isUsernameAvailable && state.usernameError == null) {
                    {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = availableText,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    null
                },
                isError = state.usernameError != null,
                supportingText = when {
                    state.usernameError != null ->
                        state.usernameError.toErrorMessage()?.let { error ->
                            { Text(error) }
                        }

                    state.isUsernameAvailable -> {
                        {
                            Text(
                                text = availableText,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    else -> null
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                singleLine = true,
                enabled = !state.isSaving,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = state.editDisplayName,
                onValueChange = { processUiAction(ProfileScreenAction.DisplayNameChanged(it)) },
                label = { Text(stringResource(R.string.onboarding_display_name_label)) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next
                ),
                singleLine = true,
                enabled = !state.isSaving,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = state.editBio,
                onValueChange = { processUiAction(ProfileScreenAction.BioChanged(it)) },
                label = { Text(stringResource(R.string.onboarding_bio_label)) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Next
                ),
                minLines = 2,
                maxLines = 3,
                enabled = !state.isSaving,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            ExposedDropdownMenuBox(
                expanded = countryExpanded && !state.isSaving,
                onExpandedChange = { if (!state.isSaving) countryExpanded = !countryExpanded },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = state.editCountry,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.onboarding_country_label)) },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = countryExpanded)
                    },
                    isError = state.countryError,
                    supportingText = if (state.countryError) {
                        { Text(stringResource(R.string.onboarding_country_required_error)) }
                    } else {
                        null
                    },
                    enabled = !state.isSaving,
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = countryExpanded && !state.isSaving,
                    onDismissRequest = { countryExpanded = false }
                ) {
                    countries.forEach { country ->
                        DropdownMenuItem(
                            text = { Text(country) },
                            onClick = {
                                processUiAction(ProfileScreenAction.CountrySelected(country))
                                countryExpanded = false
                            }
                        )
                    }
                }
            }
            state.saveError?.let { error ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
            if (state.isSaving) {
                CircularProgressIndicator()
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { processUiAction(ProfileScreenAction.CancelEditClick) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.profile_cancel_button))
                    }
                    Button(
                        onClick = {
                            processUiAction(
                                ProfileScreenAction.SaveProfileClick(
                                    oldUsername = currentProfile.username,
                                    newUsername = state.editUsername,
                                    displayName = state.editDisplayName,
                                    bio = state.editBio,
                                    country = state.editCountry,
                                    currentPhotoUrl = currentProfile.photoUrl,
                                    selectedPhotoUri = state.selectedPhotoUri,
                                    removePhoto = state.isPhotoRemoved
                                )
                            )
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.profile_save_button))
                    }
                }
            }
        }
    }
}