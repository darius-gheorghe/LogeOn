package com.sapphyx.logeon.ui.composable.screens.userProfile

import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.R
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.composable.components.LogeOnFullScreenShortPlayerDialog
import com.sapphyx.logeon.ui.composable.components.LogeOnProfileDetailsSection
import com.sapphyx.logeon.ui.composable.components.LogeOnUserAvatar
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
        val snackbarHostState = remember { SnackbarHostState() }
        val usernameHandle = state.profile?.username
            ?.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.username_handle, it) }
        val topBarTitle = usernameHandle ?: stringResource(R.string.user_profile_fallback_title)

        LaunchedEffect(Unit) {
            effect.collect { currentEffect ->
                when (currentEffect) {
                    is UserProfileScreenEffect.ShowSnackbar ->
                        snackbarHostState.showSnackbar(currentEffect.message)
                }
            }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                    state.isLoading && state.profile == null -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }

                    state.loadError != null && state.profile == null -> {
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
                        val profile = state.profile
                        val totalViews = remember(state.userShorts) {
                            state.userShorts.sumOf { it.shortVideo.viewCount }
                        }
                        LogeOnProfileDetailsSection(
                            username = profile.username,
                            displayName = profile.displayName,
                            bio = profile.bio,
                            country = profile.country,
                            age = state.age,
                            followingCount = profile.followingCount,
                            followerCount = profile.followerCount,
                            totalViews = totalViews,
                            userShorts = state.userShorts,
                            isShortsLoading = state.isShortsLoading,
                            shortsLoadError = state.shortsLoadError,
                            emptyShortsText = stringResource(R.string.user_profile_shorts_empty),
                            onShortClick = { shortVideo ->
                                processUiAction(UserProfileScreenAction.ShortClicked(shortVideo))
                            },
                            actionContent = {
                                if (state.currentUid.isNotBlank() && state.currentUid != profile.uid) {
                                    if (state.isFollowing) {
                                        OutlinedButton(
                                            onClick = {
                                                processUiAction(UserProfileScreenAction.ToggleFollowClick)
                                            },
                                            enabled = !state.isFollowUpdating,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(stringResource(R.string.user_profile_following_button))
                                        }
                                    } else {
                                        Button(
                                            onClick = {
                                                processUiAction(UserProfileScreenAction.ToggleFollowClick)
                                            },
                                            enabled = !state.isFollowUpdating,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = if (state.isFollower) {
                                                    stringResource(R.string.follow_back_action)
                                                } else {
                                                    stringResource(R.string.user_profile_follow_button)
                                                }
                                            )
                                        }
                                    }
                                }
                            },
                            avatarContent = {
                                LogeOnUserAvatar(
                                    photoModel = profile.photoUrl,
                                    username = profile.username,
                                    displayName = profile.displayName,
                                    size = 84.dp,
                                    borderWidth = 2.dp,
                                    initialStyle = MaterialTheme.typography.headlineMedium,
                                    initialFontWeight = FontWeight.Normal
                                )
                            },
                            onFollowingClick = { processUiAction(UserProfileScreenAction.FollowingClick) },
                            onFollowersClick = { processUiAction(UserProfileScreenAction.FollowersClick) },
                        )
                    }
                }
            }
        }

        state.activeShort?.let { activeShort ->
            val shortsList = remember(state.userShorts) {
                state.userShorts.map { it.shortVideo }
            }
            LogeOnFullScreenShortPlayerDialog(
                shorts = shortsList,
                initialShort = activeShort,
                cacheDataSourceFactory = state.cacheDataSourceFactory,
                likedShortIds = state.likedShortIds,
                onActiveShortChanged = { nextShort ->
                    processUiAction(UserProfileScreenAction.ShortClicked(nextShort))
                },
                onLikeClick = { short, currentlyLiked ->
                    processUiAction(UserProfileScreenAction.ToggleLikeClick(short, currentlyLiked))
                },
                onCommentClick = { short ->
                    processUiAction(UserProfileScreenAction.OpenCommentsClick(short))
                },
                onWatchProgress = { short, watchedMs ->
                    processUiAction(UserProfileScreenAction.RecordWatchProgress(short, watchedMs))
                },
                isCommentsSheetOpen = state.isCommentsSheetOpen,
                comments = state.comments,
                isCommentsLoading = state.isCommentsLoading,
                hasMoreComments = state.hasMoreComments,
                isLoadingMoreComments = state.isLoadingMoreComments,
                currentUserUid = state.currentUid,
                commentSortOption = state.commentSortOption,
                onCommentSortOptionChanged = { option ->
                    processUiAction(UserProfileScreenAction.ChangeCommentSortOption(option))
                },
                likedCommentIds = state.likedCommentIds,
                onToggleCommentLike = { comment, currentlyLiked ->
                    processUiAction(
                        UserProfileScreenAction.ToggleCommentLikeClick(
                            shortId = activeShort.shortId,
                            comment = comment,
                            currentlyLiked = currentlyLiked
                        )
                    )
                },
                onTogglePinComment = { comment, shouldPin ->
                    processUiAction(
                        UserProfileScreenAction.TogglePinCommentClick(
                            shortVideo = activeShort,
                            comment = comment,
                            shouldPin = shouldPin
                        )
                    )
                },
                repliesByParentId = state.repliesByParentId,
                expandedReplyParentIds = state.expandedReplyParentIds,
                loadingRepliesParentIds = state.loadingRepliesParentIds,
                onToggleRepliesExpanded = { parentCommentId, currentlyExpanded ->
                    processUiAction(
                        UserProfileScreenAction.ToggleRepliesExpandedClick(
                            shortId = activeShort.shortId,
                            parentCommentId = parentCommentId,
                            currentlyExpanded = currentlyExpanded
                        )
                    )
                },
                replyingToComment = state.replyingToComment,
                onReplyToCommentClick = { comment ->
                    processUiAction(UserProfileScreenAction.ReplyToCommentClick(comment))
                },
                onCancelReplyClick = {
                    processUiAction(UserProfileScreenAction.CancelReplyClick)
                },
                deletingCommentIds = state.deletingCommentIds,
                commentPendingDeletion = state.commentPendingDeletion,
                onRequestDeleteComment = { comment ->
                    processUiAction(UserProfileScreenAction.RequestDeleteCommentClick(comment))
                },
                onDismissDeleteCommentDialog = {
                    processUiAction(UserProfileScreenAction.DismissDeleteCommentDialog)
                },
                onConfirmDeleteComment = { comment ->
                    processUiAction(
                        UserProfileScreenAction.ConfirmDeleteCommentClick(
                            shortId = activeShort.shortId,
                            comment = comment
                        )
                    )
                },
                onLoadMore = {
                    val lastComment = state.comments.lastOrNull()
                    if (lastComment != null) {
                        processUiAction(
                            UserProfileScreenAction.LoadMoreComments(
                                shortId = activeShort.shortId,
                                sortOption = state.commentSortOption,
                                lastComment = lastComment
                            )
                        )
                    }
                },
                commentInput = state.commentInput,
                isSubmittingComment = state.isSubmittingComment,
                onCommentInputChanged = {
                    processUiAction(UserProfileScreenAction.CommentInputChanged(it))
                },
                onSubmitCommentClick = {
                    processUiAction(
                        UserProfileScreenAction.SubmitCommentClick(
                            shortVideo = activeShort,
                            text = state.commentInput,
                            replyingToComment = state.replyingToComment
                        )
                    )
                },
                onDismissComments = {
                    processUiAction(UserProfileScreenAction.DismissCommentsClick)
                },
                onDismiss = { processUiAction(UserProfileScreenAction.CloseShortPlayerClick) },
                onShortViewed = { short, watchedMs ->
                    processUiAction(UserProfileScreenAction.ShortViewed(short, watchedMs))
                },
            )
        }
    }
}