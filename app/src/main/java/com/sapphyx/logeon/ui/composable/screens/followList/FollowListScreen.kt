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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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

private const val EMPTY_STRING = ""

object FollowListScreen :
    BaseScreen<FollowListScreenState, FollowListScreenAction, FollowListScreenEffect, FollowListScreenViewModel>() {

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Screen(
        state: FollowListScreenState,
        effect: SharedFlow<FollowListScreenEffect>,
        processUiAction: (action: FollowListScreenAction) -> Unit
    ) {
        val snackbarHostState = remember { SnackbarHostState() }
        val safeInitialTab = state.selectedTab.coerceIn(0, 1)
        val pagerState = rememberPagerState(
            initialPage = safeInitialTab,
            pageCount = { 2 }
        )
        val coroutineScope = rememberCoroutineScope()

        LaunchedEffect(Unit) {
            effect.collect { currentEffect ->
                when (currentEffect) {
                    is FollowListScreenEffect.ShowSnackbar ->
                        snackbarHostState.showSnackbar(currentEffect.message)
                }
            }
        }

        // Sync pager page when state.selectedTab initializes or updates externally
        LaunchedEffect(state.selectedTab) {
            val targetPage = state.selectedTab.coerceIn(0, 1)
            if (pagerState.currentPage != targetPage && !pagerState.isScrollInProgress) {
                pagerState.scrollToPage(targetPage)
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
            stringResource(R.string.follow_list_followers_tab),
            stringResource(R.string.follow_list_following_tab)
        )

        val trimmedQuery = state.searchQuery.trim()

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                    FollowListSearchBar(
                        query = state.searchQuery,
                        onQueryChange = {
                            processUiAction(FollowListScreenAction.SearchQueryChanged(it))
                        },
                        onClearClick = {
                            processUiAction(FollowListScreenAction.SearchQueryChanged(EMPTY_STRING))
                        }
                    )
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
                    ParameterizedDestination.FollowList.TAB_FOLLOWERS -> {
                        FollowUsersPage(
                            allUsersCount = state.followerUsers.size,
                            users = state.filteredFollowerUsers,
                            searchQuery = trimmedQuery,
                            isLoading = state.isFollowersLoading,
                            error = state.followersError,
                            emptyMessage = stringResource(R.string.follow_list_empty_followers),
                            currentUid = state.currentUid,
                            followingUserIds = state.followingUserIds,
                            followerUserIds = state.followerUserIds,
                            updatingFollowUserIds = state.updatingFollowUserIds,
                            canRemoveFollowers = state.isOwnList,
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
                            },
                            onRemoveFollowerClick = { user ->
                                processUiAction(
                                    FollowListScreenAction.RequestRemoveFollowerClick(user)
                                )
                            }
                        )
                    }

                    else -> {
                        FollowUsersPage(
                            allUsersCount = state.followingUsers.size,
                            users = state.filteredFollowingUsers,
                            searchQuery = trimmedQuery,
                            isLoading = state.isFollowingLoading,
                            error = state.followingError,
                            emptyMessage = stringResource(R.string.follow_list_empty_following),
                            currentUid = state.currentUid,
                            followingUserIds = state.followingUserIds,
                            followerUserIds = state.followerUserIds,
                            updatingFollowUserIds = state.updatingFollowUserIds,
                            canRemoveFollowers = false,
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
                            },
                            onRemoveFollowerClick = {}
                        )
                    }
                }
            }
        }
        state.followerPendingRemoval?.let { pendingUser ->
            AlertDialog(
                onDismissRequest = {
                    processUiAction(FollowListScreenAction.DismissRemoveFollowerDialog)
                },
                title = {
                    Text(text = stringResource(R.string.follow_list_remove_follower_title))
                },
                text = {
                    Text(
                        text = stringResource(
                            R.string.follow_list_remove_follower_message,
                            pendingUser.username.ifBlank { pendingUser.displayName.orEmpty() }
                        )
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            processUiAction(
                                FollowListScreenAction.ConfirmRemoveFollowerClick(pendingUser)
                            )
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.follow_list_remove_follower_confirm),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            processUiAction(FollowListScreenAction.DismissRemoveFollowerDialog)
                        }
                    ) {
                        Text(text = stringResource(R.string.follow_list_remove_follower_cancel))
                    }
                }
            )
        }
    }

    @Composable
    private fun FollowListSearchBar(
        query: String,
        onQueryChange: (String) -> Unit,
        onClearClick: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = {
                Text(text = stringResource(R.string.follow_list_search_placeholder))
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = onClearClick) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.follow_list_clear_search_cd)
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }

    @Composable
    private fun FollowUsersPage(
        allUsersCount: Int,
        users: List<UserProfile>,
        searchQuery: String,
        isLoading: Boolean,
        error: String?,
        emptyMessage: String,
        currentUid: String,
        followingUserIds: Set<String>,
        followerUserIds: Set<String>,
        updatingFollowUserIds: Set<String>,
        canRemoveFollowers: Boolean,
        onRetryClick: () -> Unit,
        onUserClick: (String) -> Unit,
        onToggleFollowClick: (String, Boolean) -> Unit,
        onRemoveFollowerClick: (UserProfile) -> Unit
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            when {
                isLoading && allUsersCount == 0 -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }

                error != null && allUsersCount == 0 -> {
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

                allUsersCount == 0 -> {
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

                users.isEmpty() && searchQuery.isNotBlank() -> {
                    Text(
                        text = stringResource(R.string.follow_list_no_search_results, searchQuery),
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
                            val isFollowUpdating = user.uid in updatingFollowUserIds
                            FollowUserRow(
                                user = user,
                                showFollowButton = currentUid.isNotBlank() && !isSelf,
                                isFollowing = isFollowing,
                                isFollower = isFollower,
                                isFollowUpdating = isFollowUpdating,
                                showRemoveButton = canRemoveFollowers && !isSelf,
                                onRowClick = { onUserClick(user.uid) },
                                onFollowClick = { onToggleFollowClick(user.uid, isFollowing) },
                                onRemoveClick = { onRemoveFollowerClick(user) }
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
        isFollowUpdating: Boolean,
        showRemoveButton: Boolean,
        onRowClick: () -> Unit,
        onFollowClick: () -> Unit,
        onRemoveClick: () -> Unit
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
                        enabled = !isFollowUpdating,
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
                        enabled = !isFollowUpdating,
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
            if (showRemoveButton) {
                Spacer(modifier = Modifier.width(4.dp))
                IconButton(
                    onClick = onRemoveClick,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.follow_list_remove_follower_cd),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}