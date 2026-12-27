package com.sapphyx.logeon.ui.composable.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.ui.model.ProfileShortItem
import kotlinx.coroutines.flow.distinctUntilChanged

private const val PAGINATION_SCROLL_THRESHOLD_PX = 300
private const val PREVIEW_AVATAR_PIXEL_SIZE = 512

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
    onShortLongClick: ((ShortVideo) -> Unit)? = null,
    photoUrl: String? = null,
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

    var isAvatarPreviewOpen by rememberSaveable { mutableStateOf(false) }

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
            // 1. Centered Tappable Avatar (tracked in root window coordinates)
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { isAvatarPreviewOpen = true }
                    .onGloballyPositioned { coords ->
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
                Spacer(modifier = Modifier.height(12.dp))
            }
            HorizontalDivider()
            Spacer(modifier = Modifier.height(6.dp))
// 5. Shorts / Reposts Tab Switcher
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
                                text = stringResource(R.string.profile_shorts_tab_title),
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
                                text = stringResource(R.string.profile_reposts_tab_title),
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
                        onShortClick = onShortClick,
                        onShortLongClick = onShortLongClick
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
    if (isAvatarPreviewOpen) {
        ProfileAvatarInspectionDialog(
            photoUrl = photoUrl,
            username = username,
            displayName = displayName,
            age = age,
            country = country,
            bio = bio,
            onDismiss = { isAvatarPreviewOpen = false }
        )
    }
}

@Composable
private fun ProfileAvatarInspectionDialog(
    photoUrl: String?,
    username: String,
    displayName: String?,
    age: Int?,
    country: String,
    bio: String?,
    onDismiss: () -> Unit
) {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val scale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.88f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "avatarPreviewScale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        label = "avatarPreviewAlpha"
    )
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val backdropColor = if (isDarkTheme) {
        MaterialTheme.colorScheme.scrim.copy(alpha = 0.72f * alpha)
    } else {
        MaterialTheme.colorScheme.scrim.copy(alpha = 0.48f * alpha)
    }
    val cardContainerColor = if (isDarkTheme) {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
    }
    val dismissInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backdropColor)
                .clickable(
                    interactionSource = dismissInteraction,
                    indication = null,
                    onClick = onDismiss
                )
                .padding(horizontal = 24.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                LogeOnUserAvatar(
                    photoModel = photoUrl,
                    username = username,
                    displayName = displayName,
                    size = 200.dp,
                    borderWidth = 3.dp,
                    borderColor = MaterialTheme.colorScheme.outlineVariant,
                    initialStyle = MaterialTheme.typography.displayMedium,
                    initialFontWeight = FontWeight.Medium,
                    cachePixelSize = PREVIEW_AVATAR_PIXEL_SIZE,
                    modifier = Modifier.clickable(
                        interactionSource = cardInteraction,
                        indication = null,
                        onClick = {}
                    )
                )
                Spacer(modifier = Modifier.height(18.dp))
                Surface(
                    color = cardContainerColor,
                    shape = RoundedCornerShape(24.dp),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = cardInteraction,
                            indication = null,
                            onClick = {}
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (!displayName.isNullOrBlank()) {
                                Text(
                                    text = displayName,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (username.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.username_handle, username),
                                    style = if (displayName.isNullOrBlank()) {
                                        MaterialTheme.typography.titleLarge
                                    } else {
                                        MaterialTheme.typography.bodyMedium
                                    },
                                    fontWeight = if (displayName.isNullOrBlank()) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                    color = if (displayName.isNullOrBlank()) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (age != null || country.isNotBlank()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(
                                    space = 16.dp,
                                    alignment = Alignment.CenterHorizontally
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (age != null) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Outlined.Cake,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = stringResource(R.string.profile_age_label, age),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (country.isNotBlank()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Outlined.LocationOn,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = country,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                        if (!bio.isNullOrBlank()) {
                            if (age != null || country.isNotBlank()) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 160.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = bio,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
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