package com.sapphyx.logeon.ui.composable.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.ui.model.ProfileShortItem

private const val SHORT_THUMB_CACHE_PREFIX = "short_thumb_"
private const val UNDERSCORE = "_"

@Composable
fun LogeOnShortsGrid(
    shortItems: List<ProfileShortItem>,
    onShortClick: (ShortVideo) -> Unit,
    modifier: Modifier = Modifier,
    onShortLongClick: ((ShortVideo) -> Unit)? = null,
) {
    val rows = remember(shortItems) { shortItems.chunked(3) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rowItems.forEach { item ->
                    LogeOnShortGridTile(
                        item = item,
                        onClick = { onShortClick(item.shortVideo) },
                        onLongClick = onShortLongClick?.let { callback ->
                            { callback(item.shortVideo) }
                        },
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
fun LogeOnShortGridTile(
    item: ProfileShortItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null
) {
    val shortVideo = item.shortVideo
    val hapticFeedback = LocalHapticFeedback.current
    val thumbnailRequest = rememberShortThumbnailRequest(
        shortId = shortVideo.shortId,
        videoUrl = shortVideo.videoUrl
    )

    Box(
        modifier = modifier
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(
                role = Role.Button,
                onClickLabel = stringResource(R.string.profile_play_short_cd),
                onClick = onClick,
                onLongClick = onLongClick?.let { callback ->
                    {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        callback()
                    }
                }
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
        LogeOnBottomVideoScrim(
            height = 48.dp,
            endAlpha = 0.7f,
            modifier = Modifier.align(Alignment.BottomCenter)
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

@Composable
fun LogeOnBottomVideoScrim(
    modifier: Modifier = Modifier,
    height: Dp? = null,
    endAlpha: Float = 0.75f
) {
    val heightModifier = if (height != null) Modifier.height(height) else Modifier
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(heightModifier)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = endAlpha))
                )
            )
    )
}

@Composable
fun rememberShortThumbnailRequest(
    shortId: String,
    videoUrl: String,
    frameMillis: Long = 0L
): ImageRequest {
    val context = LocalContext.current
    return remember(shortId, videoUrl, frameMillis, context) {
        val cacheKey = "$SHORT_THUMB_CACHE_PREFIX${shortId}$UNDERSCORE$frameMillis"
        ImageRequest.Builder(context)
            .data(videoUrl)
            .videoFrameMillis(frameMillis)
            .memoryCacheKey(cacheKey)
            .diskCacheKey(cacheKey)
            .crossfade(false)
            .build()
    }
}