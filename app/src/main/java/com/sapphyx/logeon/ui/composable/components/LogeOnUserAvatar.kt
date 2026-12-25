package com.sapphyx.logeon.ui.composable.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.sapphyx.logeon.R

private const val AVATAR_CACHE_PIXEL_SIZE = 256

@Composable
fun LogeOnUserAvatar(
    photoModel: Any?,
    username: String,
    modifier: Modifier = Modifier,
    displayName: String? = null,
    size: Dp = 48.dp,
    borderWidth: Dp = 1.dp,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    initialStyle: TextStyle = MaterialTheme.typography.titleMedium,
    initialFontWeight: FontWeight = FontWeight.Bold,
    cachePixelSize: Int = AVATAR_CACHE_PIXEL_SIZE,
    contentDescription: String = stringResource(R.string.pulse_user_avatar_cd),
) {
    val fallbackInitial = stringResource(R.string.pulse_avatar_fallback_initial)
    val avatarLetter = remember(displayName, username, fallbackInitial) {
        resolveAvatarInitial(
            displayName = displayName,
            username = username,
            fallback = fallbackInitial
        )
    }
    val hasPhoto = when (photoModel) {
        is String -> photoModel.isNotBlank()
        null -> false
        else -> true
    }
    var loadFailed by remember(photoModel) { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .size(size)
            .clip(CircleShape),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(width = borderWidth, color = borderColor)
    ) {
        if (hasPhoto && !loadFailed) {
            val context = LocalContext.current
            val imageRequest = remember(photoModel, context, cachePixelSize) {
                ImageRequest.Builder(context)
                    .data(photoModel)
                    .size(cachePixelSize)
                    .precision(Precision.INEXACT)
                    .apply {
                        if (photoModel is String && cachePixelSize == AVATAR_CACHE_PIXEL_SIZE) {
                            memoryCacheKey(photoModel)
                            diskCacheKey(photoModel)
                            placeholderMemoryCacheKey(photoModel)
                        }
                    }
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                onError = { loadFailed = true },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = avatarLetter,
                    style = initialStyle,
                    fontWeight = initialFontWeight,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

private fun resolveAvatarInitial(
    displayName: String?,
    username: String,
    fallback: String
): String {
    val ch = displayName?.trim()?.firstOrNull()
        ?: username.trim().firstOrNull()
    return ch?.uppercaseChar()?.toString() ?: fallback
}