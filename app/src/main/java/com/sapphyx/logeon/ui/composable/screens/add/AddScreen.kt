package com.sapphyx.logeon.ui.composable.screens.add

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.repository.VideoRepository
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.composable.components.exoPlayer.LogeOnExoPlayerFactory
import com.sapphyx.logeon.viewModelImpl.add.AddScreenAction
import com.sapphyx.logeon.viewModelImpl.add.AddScreenEffect
import com.sapphyx.logeon.viewModelImpl.add.AddScreenState
import com.sapphyx.logeon.viewModelImpl.add.AddScreenViewModel
import com.sapphyx.logeon.viewModelImpl.add.ShortValidationError
import com.sapphyx.logeon.viewModelImpl.add.UploadStage
import kotlinx.coroutines.flow.SharedFlow

object AddScreen :
    BaseScreen<AddScreenState, AddScreenAction, AddScreenEffect, AddScreenViewModel>() {

    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Screen(
        state: AddScreenState,
        effect: SharedFlow<AddScreenEffect>,
        processUiAction: (action: AddScreenAction) -> Unit
    ) {
        var pendingCaptureUri by rememberSaveable { mutableStateOf<Uri?>(null) }

        val galleryPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri: Uri? ->
            if (uri != null) {
                processUiAction(AddScreenAction.VideoSelected(uri))
            }
        }

        val cameraCaptureLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CaptureVideo()
        ) { success: Boolean ->
            val capturedUri = pendingCaptureUri
            if (success && capturedUri != null) {
                processUiAction(AddScreenAction.VideoSelected(capturedUri))
            }
            pendingCaptureUri = null
        }

        LaunchedEffect(effect) {
            effect.collect { currentEffect ->
                when (currentEffect) {
                    is AddScreenEffect.LaunchCameraCapture -> {
                        pendingCaptureUri = currentEffect.uri
                        cameraCaptureLauncher.launch(currentEffect.uri)
                    }
                }
            }
        }

        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.add_short_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val selectedUri = state.selectedVideoUri
                if (selectedUri == null) {
                    SourceSelectionSection(
                        enabled = !state.isBusy,
                        onRecordClick = {
                            processUiAction(AddScreenAction.RecordVideoClick)
                        },
                        onGalleryClick = {
                            galleryPickerLauncher.launch(
                                PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.VideoOnly
                                )
                            )
                        }
                    )
                } else {
                    VideoPreviewCard(
                        videoUri = selectedUri,
                        formattedDuration = state.formattedDuration,
                        enabled = !state.isBusy,
                        onClearClick = {
                            processUiAction(AddScreenAction.ClearSelectedVideo)
                        }
                    )

                    OutlinedTextField(
                        value = state.caption,
                        onValueChange = { processUiAction(AddScreenAction.CaptionChanged(it)) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.isBusy,
                        label = { Text(stringResource(R.string.add_short_caption_label)) },
                        placeholder = { Text(stringResource(R.string.add_short_caption_hint)) },
                        minLines = 2,
                        maxLines = 4,
                        supportingText = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (state.isCaptionLimitReached) {
                                        stringResource(R.string.add_short_caption_limit_reached)
                                    } else {
                                        ""
                                    },
                                    color = MaterialTheme.colorScheme.error
                                )
                                Text(
                                    text = "${state.caption.length}/${VideoRepository.MAX_CAPTION_LENGTH}",
                                    color = if (state.isCaptionLimitReached) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    )
                }

                val errorMessage = when (state.validationError) {
                    ShortValidationError.INVALID_VIDEO ->
                        stringResource(R.string.add_short_error_invalid_video)

                    ShortValidationError.DURATION_EXCEEDED ->
                        stringResource(R.string.add_short_error_duration_exceeded)

                    ShortValidationError.FILE_SIZE_EXCEEDED ->
                        stringResource(R.string.add_short_error_size_exceeded)

                    null -> state.uploadError
                }

                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMessage,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                if (selectedUri != null) {
                    Button(
                        onClick = {
                            processUiAction(
                                AddScreenAction.PublishClick(
                                    videoUri = selectedUri,
                                    caption = state.caption
                                )
                            )
                        },
                        enabled = !state.isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (state.isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            val progressText = when (state.uploadStage) {
                                UploadStage.COMPRESSING ->
                                    stringResource(R.string.add_short_stage_compressing)

                                UploadStage.UPLOADING ->
                                    stringResource(R.string.add_short_stage_uploading)

                                UploadStage.IDLE -> ""
                            }
                            Text(text = progressText)
                        } else {
                            Text(
                                text = stringResource(R.string.add_short_publish_button),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SourceSelectionSection(
        enabled: Boolean,
        onRecordClick: () -> Unit,
        onGalleryClick: () -> Unit
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.add_short_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SourceOptionCard(
                    icon = Icons.Rounded.Videocam,
                    title = stringResource(R.string.add_short_record_title),
                    subtitle = stringResource(R.string.add_short_record_subtitle),
                    enabled = enabled,
                    onClick = onRecordClick,
                    modifier = Modifier.weight(1f)
                )
                SourceOptionCard(
                    icon = Icons.Rounded.PhotoLibrary,
                    title = stringResource(R.string.add_short_gallery_title),
                    subtitle = stringResource(R.string.add_short_gallery_subtitle),
                    enabled = enabled,
                    onClick = onGalleryClick,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = stringResource(R.string.add_short_limits_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }

    @Composable
    private fun SourceOptionCard(
        icon: ImageVector,
        title: String,
        subtitle: String,
        enabled: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        OutlinedCard(
            modifier = modifier
                .height(170.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable(enabled = enabled, onClick = onClick),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = title,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    @OptIn(UnstableApi::class)
    @Composable
    private fun VideoPreviewCard(
        videoUri: Uri,
        formattedDuration: String,
        enabled: Boolean,
        onClearClick: () -> Unit
    ) {
        val context = LocalContext.current
        val exoPlayer = remember(videoUri) {
            LogeOnExoPlayerFactory.createLocalPlayer(context).apply {
                setMediaItem(MediaItem.fromUri(videoUri))
                repeatMode = Player.REPEAT_MODE_ONE
                prepare()
                playWhenReady = true
            }
        }
        DisposableEffect(exoPlayer) {
            onDispose {
                exoPlayer.release()
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth(0.68f)
                .aspectRatio(9f / 16f)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black)
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        player = exoPlayer
                    }
                },
                update = { view ->
                    view.player = exoPlayer
                },
                modifier = Modifier.fillMaxSize()
            )
            Surface(
                color = Color.Black.copy(alpha = 0.65f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
            ) {
                Text(
                    text = formattedDuration,
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            if (enabled) {
                IconButton(
                    onClick = onClearClick,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(34.dp)
                        .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.add_short_clear_video),
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}