package com.sapphyx.logeon.ui.composable.screens.profile

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.util.UnstableApi
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.UserProfile
import com.sapphyx.logeon.data.repository.util.user.BioValidator
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.ui.composable.components.LogeOnFullScreenShortPlayerDialog
import com.sapphyx.logeon.ui.composable.components.LogeOnProfileDetailsSection
import com.sapphyx.logeon.ui.composable.components.LogeOnShortPreviewDialog
import com.sapphyx.logeon.ui.composable.components.LogeOnUserAvatar
import com.sapphyx.logeon.ui.composable.components.ProfileMediaTab
import com.sapphyx.logeon.ui.util.toErrorMessage
import com.sapphyx.logeon.util.CountryProvider
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenAction
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenEffect
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenState
import com.sapphyx.logeon.viewModelImpl.profile.ProfileScreenViewModel
import kotlinx.coroutines.flow.SharedFlow

private const val TOP_BAR_COLOR_LABEL = "profileTopBarColor"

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
        var showDeleteConfirm by remember(state.activeShort?.shortId) { mutableStateOf(false) }
        var showProfileMenuSheet by remember { mutableStateOf(false) }
        val scrollState = rememberScrollState()
        val isScrolled by remember { derivedStateOf { scrollState.value > 0 } }
        var topBarBottomPx by remember { mutableFloatStateOf(0f) }
        var isAvatarScrolledPast by remember { mutableStateOf(false) }
        var isUsernameScrolledPast by remember { mutableStateOf(false) }

        LaunchedEffect(state.isEditing) {
            if (state.isEditing) {
                isAvatarScrolledPast = false
                isUsernameScrolledPast = false
            }
        }

        BackHandler(enabled = state.isEditing && !state.isSaving) {
            processUiAction(ProfileScreenAction.CancelEditClick)
        }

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

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    processUiAction(ProfileScreenAction.FlushPendingUpdates)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                processUiAction(ProfileScreenAction.FlushPendingUpdates)
            }
        }

        val topBarContainerColor by animateColorAsState(
            targetValue = if (state.isEditing || isScrolled) {
                MaterialTheme.colorScheme.surface
            } else {
                Color.Transparent
            },
            label = TOP_BAR_COLOR_LABEL
        )

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    modifier = Modifier.onGloballyPositioned { coords ->
                        topBarBottomPx = coords.boundsInRoot().bottom
                    },
                    title = {
                        when {
                            state.isEditing -> {
                                Text(stringResource(R.string.profile_edit_content_description))
                            }

                            state.profile != null -> {
                                val profile = state.profile
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    AnimatedVisibility(
                                        visible = isAvatarScrolledPast,
                                        enter = fadeIn() + slideInVertically { it / 2 },
                                        exit = fadeOut() + slideOutVertically { it / 2 }
                                    ) {
                                        LogeOnUserAvatar(
                                            photoModel = profile.photoUrl,
                                            username = profile.username,
                                            displayName = profile.displayName,
                                            size = 32.dp,
                                            borderWidth = 1.dp,
                                            initialStyle = MaterialTheme.typography.labelLarge,
                                            initialFontWeight = FontWeight.Normal
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = isUsernameScrolledPast,
                                        enter = fadeIn() + slideInVertically { it / 2 },
                                        exit = fadeOut() + slideOutVertically { it / 2 }
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = if (profile.username.isNotBlank()) {
                                                    stringResource(
                                                        R.string.username_handle,
                                                        profile.username
                                                    )
                                                } else {
                                                    profile.displayName.orEmpty()
                                                },
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    actions = {
                        if (!state.isEditing) {
                            IconButton(
                                onClick = { showProfileMenuSheet = true }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = stringResource(R.string.profile_settings_content_description)
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = topBarContainerColor,
                        scrolledContainerColor = topBarContainerColor
                    )
                )
            }
        ) { innerPadding ->
            val topPadding = innerPadding.calculateTopPadding()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
            ) {
                when {
                    state.isLoading && state.profile == null -> {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(top = topPadding)
                        )
                    }

                    state.loadError != null && state.profile == null -> {
                        Text(
                            text = state.loadError,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(top = topPadding)
                                .padding(24.dp)
                        )
                    }

                    state.profile != null && state.isEditing -> {
                        EditProfileContent(
                            state = state,
                            currentProfile = state.profile,
                            processUiAction = processUiAction,
                            modifier = Modifier.padding(top = topPadding)
                        )
                    }

                    state.profile != null -> {
                        val profile = state.profile
                        LogeOnProfileDetailsSection(
                            username = profile.username,
                            displayName = profile.displayName,
                            photoUrl = profile.photoUrl,
                            bio = profile.bio,
                            country = profile.country,
                            age = state.age,
                            followingCount = profile.followingCount,
                            followerCount = profile.followerCount,
                            totalViews = profile.totalViews,
                            userShorts = state.userShorts,
                            isShortsLoading = state.isShortsLoading,
                            shortsLoadError = state.shortsLoadError,
                            emptyShortsText = stringResource(R.string.profile_shorts_empty),
                            hasMoreShorts = state.hasMoreShorts,
                            isLoadingMoreShorts = state.isLoadingMoreShorts,
                            onLoadMoreShorts = {
                                val lastCreatedAt =
                                    state.userShorts.lastOrNull()?.shortVideo?.createdAt
                                if (lastCreatedAt != null && lastCreatedAt > 0L) {
                                    processUiAction(ProfileScreenAction.LoadMoreShorts(lastCreatedAt))
                                }
                            },
                            selectedMediaTab = state.selectedMediaTab,
                            onSelectMediaTab = { tab ->
                                processUiAction(ProfileScreenAction.SelectMediaTab(tab))
                            },
                            repostedShorts = state.repostedShorts,
                            isRepostsLoading = state.isRepostsLoading,
                            repostsLoadError = state.repostsLoadError,
                            emptyRepostsText = stringResource(R.string.profile_reposts_empty),
                            hasMoreReposts = state.hasMoreReposts,
                            isLoadingMoreReposts = state.isLoadingMoreReposts,
                            onLoadMoreReposts = {
                                processUiAction(
                                    ProfileScreenAction.LoadMoreReposts(state.repostsNextCursor)
                                )
                            },
                            scrollState = scrollState,
                            topBarPadding = topPadding,
                            topBarBottomPx = topBarBottomPx,
                            onAvatarScrolledPastChange = { isAvatarScrolledPast = it },
                            onUsernameScrolledPastChange = { isUsernameScrolledPast = it },
                            onShortClick = { shortVideo ->
                                processUiAction(ProfileScreenAction.ShortClicked(shortVideo))
                            },
                            onShortLongClick = { shortVideo ->
                                processUiAction(ProfileScreenAction.ShortLongClicked(shortVideo))
                            },
                            actionContent = {
                                OutlinedButton(
                                    onClick = { processUiAction(ProfileScreenAction.EditClick) },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.profile_edit_content_description))
                                }
                            },
                            avatarContent = {
                                LogeOnUserAvatar(
                                    photoModel = profile.photoUrl,
                                    username = profile.username,
                                    displayName = profile.displayName,
                                    size = 88.dp,
                                    borderWidth = 2.dp,
                                    initialStyle = MaterialTheme.typography.headlineMedium,
                                    initialFontWeight = FontWeight.Normal
                                )
                            },
                            onFollowingClick = { processUiAction(ProfileScreenAction.FollowingClick) },
                            onFollowersClick = { processUiAction(ProfileScreenAction.FollowersClick) },
                        )
                    }
                }
            }
        }
        if (showProfileMenuSheet) {
            ModalBottomSheet(
                onDismissRequest = { showProfileMenuSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                ) {
                    ListItem(
                        headlineContent = {
                            Text(stringResource(R.string.profile_settings_content_description))
                        },
                        leadingContent = {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = null
                            )
                        },
                        modifier = Modifier.clickable {
                            showProfileMenuSheet = false
                            processUiAction(ProfileScreenAction.SettingsClick)
                        }
                    )
                }
            }
        }
        state.activeShort?.let { activeShort ->
            val shortsList = remember(
                state.selectedMediaTab,
                state.userShorts,
                state.repostedShorts,
                state.isDeletingShort
            ) {
                if (state.isDeletingShort) {
                    listOf(activeShort)
                } else {
                    val sourceItems = when (state.selectedMediaTab) {
                        ProfileMediaTab.SHORTS -> state.userShorts
                        ProfileMediaTab.REPOSTS -> state.repostedShorts
                    }
                    sourceItems.map { it.shortVideo }.ifEmpty { listOf(activeShort) }
                }
            }
            LaunchedEffect(activeShort.shortId, shortsList) {
                val currentIndex = shortsList.indexOfFirst { it.shortId == activeShort.shortId }
                if (currentIndex >= 0) {
                    val upcomingUrls = shortsList
                        .drop(currentIndex + 1)
                        .take(3)
                        .mapNotNull { it.videoUrl.takeIf { url -> url.isNotBlank() } }
                    if (upcomingUrls.isNotEmpty()) {
                        processUiAction(ProfileScreenAction.PrecacheUpcomingShorts(upcomingUrls))
                    }
                }
            }

            val isOwnShort = activeShort.authorUid == state.currentUid
            LogeOnFullScreenShortPlayerDialog(
                shorts = shortsList,
                initialShort = activeShort,
                cacheDataSourceFactory = state.cacheDataSourceFactory,
                dismissEnabled = !state.isDeletingShort,
                likedShortIds = state.likedShortIds,
                repostedShortIds = state.repostedShortIds,
                onActiveShortChanged = { nextShort ->
                    processUiAction(ProfileScreenAction.ShortClicked(nextShort))
                    val currentIndex = shortsList.indexOfFirst { it.shortId == nextShort.shortId }
                    if (currentIndex >= shortsList.lastIndex - 1) {
                        when (state.selectedMediaTab) {
                            ProfileMediaTab.SHORTS -> {
                                val lastCreatedAt =
                                    state.userShorts.lastOrNull()?.shortVideo?.createdAt
                                if (state.hasMoreShorts && !state.isLoadingMoreShorts && lastCreatedAt != null && lastCreatedAt > 0L) {
                                    processUiAction(
                                        ProfileScreenAction.LoadMoreShorts(lastCreatedAt)
                                    )
                                }
                            }

                            ProfileMediaTab.REPOSTS -> {
                                if (state.hasMoreReposts && !state.isLoadingMoreReposts) {
                                    processUiAction(
                                        ProfileScreenAction.LoadMoreReposts(state.repostsNextCursor)
                                    )
                                }
                            }
                        }
                    }
                },
                onLikeClick = { short, currentlyLiked ->
                    processUiAction(ProfileScreenAction.ToggleLikeClick(short, currentlyLiked))
                },
                onRepostClick = { short, currentlyReposted ->
                    processUiAction(
                        ProfileScreenAction.ToggleRepostClick(short, currentlyReposted)
                    )
                },
                onCommentClick = { short ->
                    processUiAction(ProfileScreenAction.OpenCommentsClick(short))
                },
                onWatchProgress = { short, watchedMs ->
                    processUiAction(ProfileScreenAction.RecordWatchProgress(short, watchedMs))
                },
                isCommentsSheetOpen = state.isCommentsSheetOpen,
                comments = state.comments,
                isCommentsLoading = state.isCommentsLoading,
                hasMoreComments = state.hasMoreComments,
                isLoadingMoreComments = state.isLoadingMoreComments,
                currentUserUid = state.currentUid,
                commentSortOption = state.commentSortOption,
                onCommentSortOptionChanged = { option ->
                    processUiAction(ProfileScreenAction.ChangeCommentSortOption(option))
                },
                likedCommentIds = state.likedCommentIds,
                onToggleCommentLike = { comment, currentlyLiked ->
                    processUiAction(
                        ProfileScreenAction.ToggleCommentLikeClick(
                            shortId = activeShort.shortId,
                            comment = comment,
                            currentlyLiked = currentlyLiked
                        )
                    )
                },
                onTogglePinComment = { comment, shouldPin ->
                    processUiAction(
                        ProfileScreenAction.TogglePinCommentClick(
                            shortVideo = activeShort,
                            comment = comment,
                            shouldPin = shouldPin
                        )
                    )
                },
                repliesByParentId = state.repliesByParentId,
                expandedReplyParentIds = state.expandedReplyParentIds,
                loadingRepliesParentIds = state.loadingRepliesParentIds,
                hasMoreRepliesByParentId = state.hasMoreRepliesByParentId,
                loadingMoreRepliesParentIds = state.loadingMoreRepliesParentIds,
                onLoadMoreReplies = { parentCommentId ->
                    processUiAction(
                        ProfileScreenAction.LoadMoreRepliesClick(
                            shortId = activeShort.shortId,
                            parentCommentId = parentCommentId,
                            lastCreatedAt = state.replyNextCursorByParentId[parentCommentId]
                        )
                    )
                },
                onToggleRepliesExpanded = { parentCommentId, currentlyExpanded ->
                    processUiAction(
                        ProfileScreenAction.ToggleRepliesExpandedClick(
                            shortId = activeShort.shortId,
                            parentCommentId = parentCommentId,
                            currentlyExpanded = currentlyExpanded
                        )
                    )
                },
                replyingToComment = state.replyingToComment,
                onReplyToCommentClick = { comment ->
                    processUiAction(ProfileScreenAction.ReplyToCommentClick(comment))
                },
                onCancelReplyClick = {
                    processUiAction(ProfileScreenAction.CancelReplyClick)
                },
                deletingCommentIds = state.deletingCommentIds,
                commentPendingDeletion = state.commentPendingDeletion,
                onRequestDeleteComment = { comment ->
                    processUiAction(ProfileScreenAction.RequestDeleteCommentClick(comment))
                },
                onDismissDeleteCommentDialog = {
                    processUiAction(ProfileScreenAction.DismissDeleteCommentDialog)
                },
                onConfirmDeleteComment = { comment ->
                    processUiAction(
                        ProfileScreenAction.ConfirmDeleteCommentClick(
                            shortId = activeShort.shortId,
                            comment = comment
                        )
                    )
                },
                onLoadMoreComments = {
                    val lastComment = state.comments.lastOrNull()
                    if (lastComment != null) {
                        processUiAction(
                            ProfileScreenAction.LoadMoreComments(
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
                    processUiAction(ProfileScreenAction.CommentInputChanged(it))
                },
                onSubmitCommentClick = {
                    processUiAction(
                        ProfileScreenAction.SubmitCommentClick(
                            shortVideo = activeShort,
                            text = state.commentInput,
                            replyingToComment = state.replyingToComment
                        )
                    )
                },
                onDismissComments = {
                    processUiAction(ProfileScreenAction.DismissCommentsClick)
                },
                onDismiss = { processUiAction(ProfileScreenAction.CloseShortPlayerClick) },
                onShortViewed = { short, watchedMs ->
                    processUiAction(ProfileScreenAction.ShortViewed(short, watchedMs))
                },
                trailingTopAction = if (isOwnShort) {
                    {
                        IconButton(
                            onClick = { showDeleteConfirm = true },
                            enabled = !state.isDeletingShort
                        ) {
                            if (state.isDeletingShort) {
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
                } else {
                    null
                }
            )
            if (showDeleteConfirm && isOwnShort) {
                AlertDialog(
                    onDismissRequest = { showDeleteConfirm = false },
                    title = { Text(stringResource(R.string.profile_delete_short_dialog_title)) },
                    text = { Text(stringResource(R.string.profile_delete_short_dialog_message)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showDeleteConfirm = false
                                processUiAction(ProfileScreenAction.DeleteShortClick(activeShort.shortId))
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

        state.previewShort?.let { previewShort ->
            LogeOnShortPreviewDialog(
                shortVideo = previewShort,
                cacheDataSourceFactory = state.cacheDataSourceFactory,
                onDismiss = {
                    processUiAction(ProfileScreenAction.DismissShortPreviewClick)
                },
                onWatchProgress = { short, watchedMs ->
                    processUiAction(ProfileScreenAction.RecordWatchProgress(short, watchedMs))
                },
                onShortViewed = { short, watchedMs ->
                    processUiAction(ProfileScreenAction.ShortViewed(short, watchedMs))
                }
            )
        }
    }

    @Composable
    private fun EditableProfileAvatar(
        photoModel: Any?,
        username: String,
        displayName: String?,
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
        val changePhotoActionLabel = stringResource(R.string.profile_change_photo_action)
        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier.size(104.dp),
                contentAlignment = Alignment.Center
            ) {
                LogeOnUserAvatar(
                    photoModel = photoModel,
                    username = username,
                    displayName = displayName,
                    size = 104.dp,
                    borderWidth = 2.dp,
                    initialStyle = MaterialTheme.typography.headlineLarge,
                    initialFontWeight = FontWeight.Normal,
                    contentDescription = stringResource(R.string.profile_photo_cd),
                    modifier = if (isEditing && enabled) {
                        Modifier
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = changePhotoActionLabel,
                                onClick = onPickPhotoClick
                            )
                    } else {
                        Modifier
                    }
                )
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
                                contentDescription = stringResource(R.string.profile_select_photo_cd),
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
                        Text(
                            text = stringResource(
                                if (hasPhoto) R.string.profile_change_photo_button
                                else R.string.profile_add_photo_button
                            )
                        )
                    }
                    if (hasPhoto) {
                        TextButton(
                            onClick = onRemovePhotoClick,
                            enabled = enabled,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text(text = stringResource(R.string.profile_remove_photo_button))
                        }
                    }
                }
            }
        }
    }

    @kotlin.OptIn(ExperimentalMaterial3Api::class)
    @UnstableApi
    @Composable
    private fun EditProfileContent(
        state: ProfileScreenState,
        currentProfile: UserProfile,
        processUiAction: (action: ProfileScreenAction) -> Unit,
        modifier: Modifier = Modifier
    ) {
        val availableText = stringResource(R.string.onboarding_username_available)
        var countryExpanded by remember { mutableStateOf(false) }
        val photoPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            processUiAction(ProfileScreenAction.PhotoSelected(uri))
        }
        val previewPhotoModel: Any? = when {
            state.selectedPhotoUri != null -> state.selectedPhotoUri
            state.isPhotoRemoved -> null
            else -> currentProfile.photoUrl
        }
        val effectiveUsername = state.editUsername.trim().ifBlank { currentProfile.username }
        val currentLocale =
            LocalConfiguration.current.locales[0] ?: LocalLocale.current.platformLocale
        val countries by produceState(
            initialValue = CountryProvider.getCachedCountries(currentLocale).orEmpty(),
            key1 = currentLocale
        ) {
            if (value.isEmpty()) {
                value = CountryProvider.getSortedCountriesAsync(currentLocale)
            }
        }
        Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp)
                .imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            EditableProfileAvatar(
                photoModel = previewPhotoModel,
                username = effectiveUsername,
                displayName = state.editDisplayName,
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
                prefix = { Text(stringResource(R.string.username_prefix)) },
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
                isError = state.bioError != null,
                supportingText = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = state.bioError?.toErrorMessage().orEmpty(),
                            color = if (state.bioError != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Text(
                            text = stringResource(
                                R.string.bio_character_count,
                                state.editBio.length,
                                BioValidator.MAX_LENGTH
                            ),
                            color = if (state.bioError != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences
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