package com.sapphyx.logeon.ui.composable.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ScrollState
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
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.ui.model.ProfileShortItem
import kotlinx.coroutines.flow.distinctUntilChanged

private const val COLLAPSED_BIO_LINES = 3
private const val MAX_EXPANDED_BIO_LINES = 8
private const val PAGINATION_SCROLL_THRESHOLD_PX = 300

enum class ProfileMediaTab {
    SHORTS,
    REPOSTS
}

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
    repostedShorts: List<ProfileShortItem> = emptyList(),
    isRepostsLoading: Boolean = false,
    repostsLoadError: String? = null,
    emptyRepostsText: String = "",
    hasMoreShorts: Boolean = false,
    isLoadingMoreShorts: Boolean = false,
    onLoadMoreShorts: () -> Unit = {},
    hasMoreReposts: Boolean = false,
    isLoadingMoreReposts: Boolean = false,
    onLoadMoreReposts: () -> Unit = {},
    selectedMediaTab: ProfileMediaTab = ProfileMediaTab.SHORTS,
    onSelectMediaTab: (ProfileMediaTab) -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
    topBarPadding: Dp = 0.dp,
    topBarBottomPx: Float = 0f,
    onAvatarScrolledPastChange: (Boolean) -> Unit = {},
    onUsernameScrolledPastChange: (Boolean) -> Unit = {},
    onFollowingClick: (() -> Unit)? = null,
    onFollowersClick: (() -> Unit)? = null,
    actionContent: (@Composable () -> Unit)? = null,
    avatarContent: @Composable () -> Unit
) {
    val backgroundColor = MaterialTheme.colorScheme.background
    val heroTintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val secondaryLabelColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    val hasDisplayName = !displayName.isNullOrBlank()

    var avatarBottomInRootPx by remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
    var usernameBottomInRootPx by remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }

    val isAvatarScrolledPast by remember(topBarBottomPx) {
        derivedStateOf {
            topBarBottomPx > 0f && avatarBottomInRootPx <= topBarBottomPx
        }
    }
    val isUsernameScrolledPast by remember(topBarBottomPx) {
        derivedStateOf {
            topBarBottomPx > 0f && usernameBottomInRootPx <= topBarBottomPx
        }
    }

    LaunchedEffect(isAvatarScrolledPast) {
        onAvatarScrolledPastChange(isAvatarScrolledPast)
    }

    LaunchedEffect(isUsernameScrolledPast) {
        onUsernameScrolledPastChange(isUsernameScrolledPast)
    }

    val activeHasMore = when (selectedMediaTab) {
        ProfileMediaTab.SHORTS -> hasMoreShorts
        ProfileMediaTab.REPOSTS -> hasMoreReposts
    }
    val activeLoadingMore = when (selectedMediaTab) {
        ProfileMediaTab.SHORTS -> isLoadingMoreShorts
        ProfileMediaTab.REPOSTS -> isLoadingMoreReposts
    }
    val activeItemCount = when (selectedMediaTab) {
        ProfileMediaTab.SHORTS -> userShorts.size
        ProfileMediaTab.REPOSTS -> repostedShorts.size
    }

    LaunchedEffect(
        scrollState,
        selectedMediaTab,
        activeHasMore,
        activeLoadingMore,
        activeItemCount
    ) {
        if (!activeHasMore || activeLoadingMore || activeItemCount == 0) return@LaunchedEffect
        snapshotFlow {
            val max = scrollState.maxValue
            max > 0 && scrollState.value >= (max - PAGINATION_SCROLL_THRESHOLD_PX).coerceAtLeast(0)
        }
            .distinctUntilChanged()
            .collect { shouldLoadMore ->
                if (shouldLoadMore) {
                    when (selectedMediaTab) {
                        ProfileMediaTab.SHORTS -> onLoadMoreShorts()
                        ProfileMediaTab.REPOSTS -> onLoadMoreReposts()
                    }
                }
            }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
    ) {
        // Edge-to-edge Hero Header with vertical gradient fading into background
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    brush = Brush.verticalGradient(
                        0.0f to heroTintColor,
                        0.8f to backgroundColor.copy(alpha = 0.35f),
                        1.0f to backgroundColor
                    )
                )
                .padding(horizontal = 20.dp)
                .padding(top = topBarPadding + 8.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 1. Centered Avatar (tracked in root window coordinates)
            Box(
                modifier = Modifier.onGloballyPositioned { coords ->
                    if (coords.size.height > 0) {
                        avatarBottomInRootPx = coords.boundsInRoot().bottom
                    }
                }
            ) {
                avatarContent()
            }

            // 2. Bold Display Name + Shaded Grey Username stacked underneath (tracked in root window coordinates)
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        if (coords.size.height > 0) {
                            usernameBottomInRootPx = coords.boundsInRoot().bottom
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (hasDisplayName) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (username.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.username_handle, username),
                            style = MaterialTheme.typography.bodyMedium,
                            color = secondaryLabelColor,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else if (username.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.username_handle, username),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
// 3. Equal-width Centered Stats Cluster so middle stat aligns with avatar & name
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProfileStatItem(
                    count = followerCount,
                    label = stringResource(R.string.profile_stat_followers),
                    labelColor = secondaryLabelColor,
                    onClick = onFollowersClick,
                    modifier = Modifier.weight(1f)
                )
                VerticalDivider(
                    modifier = Modifier.height(32.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                ProfileStatItem(
                    count = followingCount,
                    label = stringResource(R.string.profile_stat_following),
                    labelColor = secondaryLabelColor,
                    onClick = onFollowingClick,
                    modifier = Modifier.weight(1f)
                )
                VerticalDivider(
                    modifier = Modifier.height(32.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                ProfileStatItem(
                    count = totalViews,
                    label = stringResource(R.string.profile_stat_views),
                    labelColor = secondaryLabelColor,
                    modifier = Modifier.weight(1f)
                )
            }
        }
// Body Content
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = 16.dp)
        ) {
// 4. Optional Action Row (Follow button on UserProfileScreen)
            if (actionContent != null) {
                actionContent()
                Spacer(modifier = Modifier.height(16.dp))
            }
// 5. Left-Aligned Metadata & Elevated Bio Card
            var isBioExpanded by rememberSaveable(bio) { mutableStateOf(false) }
            var isBioOverflowing by remember(bio) { mutableStateOf(false) }
            val canExpandBio = !bio.isNullOrBlank() && (isBioOverflowing || isBioExpanded)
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
// Slightly elevated Bio card (only rendered when bio is present)
                if (!bio.isNullOrBlank()) {
                    val cardSurfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
                    Surface(
                        color = cardSurfaceColor,
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .then(
                                if (canExpandBio) {
                                    Modifier.clickable { isBioExpanded = !isBioExpanded }
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .animateContentSize()
                                .then(
                                    if (isBioExpanded) {
                                        Modifier.heightIn(min = 60.dp)
                                    } else {
                                        Modifier.height(60.dp)
                                    }
                                )
                        ) {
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
                                                0.25f to cardSurfaceColor,
                                                1.0f to cardSurfaceColor
                                            )
                                        )
                                        .padding(start = 16.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))
// 6. Shorts / Reposts Tab Switcher
            PrimaryTabRow(
                selectedTabIndex = selectedMediaTab.ordinal,
                containerColor = Color.Transparent,
                divider = {}
            ) {
                Tab(
                    selected = selectedMediaTab == ProfileMediaTab.SHORTS,
                    onClick = { onSelectMediaTab(ProfileMediaTab.SHORTS) },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.VideoLibrary,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(
                                    R.string.profile_shorts_tab_title,
                                    userShorts.size
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (selectedMediaTab == ProfileMediaTab.SHORTS) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                }
                            )
                        }
                    }
                )
                Tab(
                    selected = selectedMediaTab == ProfileMediaTab.REPOSTS,
                    onClick = { onSelectMediaTab(ProfileMediaTab.REPOSTS) },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Repeat,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(
                                    R.string.profile_reposts_tab_title,
                                    repostedShorts.size
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (selectedMediaTab == ProfileMediaTab.REPOSTS) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                }
                            )
                        }
                    }
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            val activeItems = when (selectedMediaTab) {
                ProfileMediaTab.SHORTS -> userShorts
                ProfileMediaTab.REPOSTS -> repostedShorts
            }
            val activeLoading = when (selectedMediaTab) {
                ProfileMediaTab.SHORTS -> isShortsLoading
                ProfileMediaTab.REPOSTS -> isRepostsLoading
            }
            val activeError = when (selectedMediaTab) {
                ProfileMediaTab.SHORTS -> shortsLoadError
                ProfileMediaTab.REPOSTS -> repostsLoadError
            }
            val activeEmptyText = when (selectedMediaTab) {
                ProfileMediaTab.SHORTS -> emptyShortsText
                ProfileMediaTab.REPOSTS -> emptyRepostsText.ifBlank {
                    stringResource(R.string.profile_reposts_empty)
                }
            }
            when {
                activeLoading && activeItems.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                activeError != null && activeItems.isEmpty() -> {
                    Text(
                        text = activeError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp)
                    )
                }

                activeItems.isEmpty() -> {
                    Text(
                        text = activeEmptyText,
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
                        shortItems = activeItems,
                        onShortClick = onShortClick
                    )
                    if (activeLoadingMore) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileStatItem(
    count: Long,
    label: String,
    modifier: Modifier = Modifier,
    labelColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            .padding(vertical = 4.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = formatCompactCount(count),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            maxLines = 1
        )
    }
}