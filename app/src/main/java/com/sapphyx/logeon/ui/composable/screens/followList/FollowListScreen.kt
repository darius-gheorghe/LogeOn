package com.sapphyx.logeon.ui.composable.screens.followList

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.navigation.ParameterizedDestination
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.composable.components.LogeOnUserAvatar
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenAction
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenEffect
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenState
import com.sapphyx.logeon.viewModelImpl.followList.FollowListScreenViewModel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

object FollowListScreen :
    BaseScreen<FollowListScreenState, FollowListScreenAction, FollowListScreenEffect, FollowListScreenViewModel>() {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Screen(
        state: FollowListScreenState,
        effect: SharedFlow<FollowListScreenEffect>,
        processUiAction: (action: FollowListScreenAction) -> Unit
    ) {
        val pagerState = rememberPagerState(
            initialPage = state.selectedTab,
            pageCount = { 2 }
        )
        val coroutineScope = rememberCoroutineScope()

        // Sync pager page when state.selectedTab initializes or updates externally
        LaunchedEffect(state.selectedTab) {
            if (pagerState.currentPage != state.selectedTab && !pagerState.isScrollInProgress) {
                pagerState.scrollToPage(state.selectedTab)
            }
        }

        // Sync state.selectedTab when user swipes between pages
        LaunchedEffect(pagerState) {
            snapshotFlow { pagerState.settledPage }
                .distinctUntilChanged()
                .collect { settled ->
                    if (settled != state.selectedTab) {
                        processUiAction(FollowListScreenAction.TabSelected(settled))
                    }
                }
        }

        val tabs = listOf(
            stringResource(R.string.follow_list_following_tab),
            stringResource(R.string.follow_list_followers_tab)
        )

        Scaffold(
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Text(
                                text = if (state.targetUsername.isNotBlank()) {
                                    stringResource(R.string.username_handle, state.targetUsername)
                                } else {
                                    stringResource(R.string.follow_list_default_title)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { processUiAction(FollowListScreenAction.BackClick) }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(R.string.follow_list_navigate_back_cd)
                                )
                            }
                        }
                    )
                    PrimaryTabRow(selectedTabIndex = pagerState.currentPage) {
                        tabs.forEachIndexed { index, title ->
                            Tab(
                                selected = pagerState.currentPage == index,
                                onClick = {
                                    processUiAction(FollowListScreenAction.TabSelected(index))
                                    coroutineScope.launch {
                                        pagerState.animateScrollToPage(index)
                                    }
                                },
                                text = {
                                    Text(
                                        text = title,
                                        fontWeight = if (pagerState.currentPage == index) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Normal
                                        }
                                    )
                                }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) { page ->
                when (page) {
                    ParameterizedDestination.FollowList.TAB_FOLLOWING -> {
                        FollowUsersPage(
                            users = state.followingUsers,
                            isLoading = state.isFollowingLoading,
                            error = state.followingError,
                            emptyMessage = stringResource(R.string.follow_list_empty_following),
                            currentUid = state.currentUid,
                            followingUserIds = state.followingUserIds,
                            followerUserIds = state.followerUserIds,
                            onRetryClick = {
                                processUiAction(FollowListScreenAction.RetryFollowingClick)
                            },
                            onUserClick = { uid ->
                                processUiAction(FollowListScreenAction.UserClick(uid))
                            },
                            onToggleFollowClick = { uid, currentlyFollowing ->
                                processUiAction(
                                    FollowListScreenAction.ToggleFollowClick(
                                        userUid = uid,
                                        currentlyFollowing = currentlyFollowing
                                    )
                                )
                            }
                        )
                    }

                    else -> {
                        FollowUsersPage(
                            users = state.followerUsers,
                            isLoading = state.isFollowersLoading,
                            error = state.followersError,
                            emptyMessage = stringResource(R.string.follow_list_empty_followers),
                            currentUid = state.currentUid,
                            followingUserIds = state.followingUserIds,
                            followerUserIds = state.followerUserIds,
                            onRetryClick = {
                                processUiAction(FollowListScreenAction.RetryFollowersClick)
                            },
                            onUserClick = { uid ->
                                processUiAction(FollowListScreenAction.UserClick(uid))
                            },
                            onToggleFollowClick = { uid, currentlyFollowing ->
                                processUiAction(
                                    FollowListScreenAction.ToggleFollowClick(
                                        userUid = uid,
                                        currentlyFollowing = currentlyFollowing
                                    )
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun FollowUsersPage(
        users: List<UserProfile>,
        isLoading: Boolean,
        error: String?,
        emptyMessage: String,
        currentUid: String,
        followingUserIds: Set<String>,
        followerUserIds: Set<String>,
        onRetryClick: () -> Unit,
        onUserClick: (String) -> Unit,
        onToggleFollowClick: (String, Boolean) -> Unit
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                isLoading && users.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }

                error != null && users.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center
                        )
                        Button(onClick = onRetryClick) {
                            Text(text = stringResource(R.string.follow_list_retry))
                        }
                    }
                }

                users.isEmpty() -> {
                    Text(
                        text = emptyMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp)
                    )
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        items(
                            items = users,
                            key = { it.uid }
                        ) { user ->
                            val isSelf = user.uid == currentUid
                            val isFollowing = user.uid in followingUserIds
                            val isFollower = user.uid in followerUserIds
                            FollowUserRow(
                                user = user,
                                showFollowButton = currentUid.isNotBlank() && !isSelf,
                                isFollowing = isFollowing,
                                isFollower = isFollower,
                                onRowClick = { onUserClick(user.uid) },
                                onFollowClick = { onToggleFollowClick(user.uid, isFollowing) }
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun FollowUserRow(
        user: UserProfile,
        showFollowButton: Boolean,
        isFollowing: Boolean,
        isFollower: Boolean,
        onRowClick: () -> Unit,
        onFollowClick: () -> Unit
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onRowClick)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LogeOnUserAvatar(
                photoModel = user.photoUrl,
                username = user.username,
                displayName = user.displayName,
                size = 48.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                val primaryLabel = user.displayName?.takeIf { it.isNotBlank() } ?: user.username
                Text(
                    text = primaryLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (user.username.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.username_handle, user.username),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (showFollowButton) {
                Spacer(modifier = Modifier.width(12.dp))
                if (isFollowing) {
                    OutlinedButton(
                        onClick = onFollowClick,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.user_profile_following_button),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                } else {
                    Button(
                        onClick = onFollowClick,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = stringResource(
                                if (isFollower) {
                                    R.string.follow_back_action
                                } else {
                                    R.string.user_profile_follow_button
                                }
                            ),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
    }
}