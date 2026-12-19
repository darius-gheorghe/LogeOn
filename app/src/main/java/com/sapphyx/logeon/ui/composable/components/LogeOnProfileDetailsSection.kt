package com.sapphyx.logeon.ui.composable.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cake
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.viewModelImpl.profile.ProfileShortItem

private const val COLLAPSED_BIO_LINES = 3
private const val MAX_EXPANDED_BIO_LINES = 8

@Composable
fun LogeOnProfileDetailsSection(
    username: String,
    displayName: String?,
    bio: String?,
    country: String,
    age: Int?,
    followingCount: Long,
    followerCount: Long,
    totalViews: Long,
    userShorts: List<ProfileShortItem>,
    isShortsLoading: Boolean,
    shortsLoadError: String?,
    emptyShortsText: String,
    onShortClick: (ShortVideo) -> Unit,
    modifier: Modifier = Modifier,
    onFollowingClick: (() -> Unit)? = null,
    onFollowersClick: (() -> Unit)? = null,
    actionContent: (@Composable () -> Unit)? = null,
    avatarContent: @Composable () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            avatarContent()

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!displayName.isNullOrBlank()) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (username.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.username_handle, username),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    ProfileStatItem(
                        count = followingCount,
                        label = stringResource(R.string.profile_stat_following),
                        onClick = onFollowingClick
                    )
                    ProfileStatItem(
                        count = followerCount,
                        label = stringResource(R.string.profile_stat_followers),
                        onClick = onFollowersClick
                    )
                    ProfileStatItem(
                        count = totalViews,
                        label = stringResource(R.string.profile_stat_views)
                    )
                }
            }
        }

        if (actionContent != null) {
            Spacer(modifier = Modifier.height(14.dp))
            actionContent()
        }


        var isBioExpanded by rememberSaveable(bio) { mutableStateOf(false) }
        var isBioOverflowing by remember(bio) { mutableStateOf(false) }
        val canExpandBio = !bio.isNullOrBlank() && (isBioOverflowing || isBioExpanded)

        Spacer(modifier = Modifier.height(14.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Fixed 20.dp Age row (prevents layout jump while Firestore loads)
            Row(
                modifier = Modifier.height(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (age != null) {
                    Icon(
                        imageVector = Icons.Outlined.Cake,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.profile_age_label, age),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Fixed 20.dp Country row (prevents layout jump while Firestore loads)
            Row(
                modifier = Modifier.height(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (country.isNotBlank()) {
                    Icon(
                        imageVector = Icons.Outlined.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = country,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Fixed 60.dp (3-line) Bio slot with inline "… more" expansion up to 8 lines
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .animateContentSize()
                    .then(
                        if (isBioExpanded) {
                            Modifier.heightIn(min = 60.dp)
                        } else {
                            Modifier.height(60.dp)
                        }
                    )
                    .then(
                        if (canExpandBio) {
                            Modifier.clickable { isBioExpanded = !isBioExpanded }
                        } else {
                            Modifier
                        }
                    )
            ) {
                if (!bio.isNullOrBlank()) {
                    Text(
                        text = bio,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = if (isBioExpanded) MAX_EXPANDED_BIO_LINES else COLLAPSED_BIO_LINES,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { result ->
                            if (!isBioExpanded) {
                                isBioOverflowing = result.hasVisualOverflow
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (!isBioExpanded && isBioOverflowing) {
                        val surfaceColor = MaterialTheme.colorScheme.background
                        Text(
                            text = stringResource(R.string.bio_inline_more),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .background(
                                    brush = Brush.horizontalGradient(
                                        0.0f to Color.Transparent,
                                        0.25f to surfaceColor,
                                        1.0f to surfaceColor
                                    )
                                )
                                .padding(start = 16.dp)
                        )
                    }
                }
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
                    text = emptyShortsText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp)
                )
            }

            else -> {
                LogeOnShortsGrid(
                    shortItems = userShorts,
                    onShortClick = onShortClick
                )
            }
        }
    }
}

@Composable
private fun ProfileStatItem(
    count: Long,
    label: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(vertical = 2.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = formatCompactCount(count),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}