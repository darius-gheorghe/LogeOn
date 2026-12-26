package com.sapphyx.logeon.ui.composable.components

import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.repository.VideoRepository
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val EMPTY_STRING = ""
private const val LOAD_MORE_THRESHOLD_ITEMS = 3
private const val COMMENT_ITEM_KEY = "comments_loading_more"
private const val RELATIVE_TIME_TICK_INTERVAL_MS = 30_000L
private const val JUST_NOW_THRESHOLD_SECONDS = 5L
private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3_600L
private const val SECONDS_PER_DAY = 86_400L
private const val SECONDS_PER_MONTH = 2_592_000L
private const val SECONDS_PER_YEAR = 31_536_000L
private const val REPLY_KEY = "reply_"
private const val UNDERSCORE = "_"
private const val REPLY_LOADER_KEY = "reply_loader_"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogeOnCommentsBottomSheet(
    shortVideo: ShortVideo,
    comments: List<ShortComment>,
    isLoading: Boolean,
    commentInput: String,
    isSubmitting: Boolean,
    onInputChanged: (String) -> Unit,
    onSubmitClick: () -> Unit,
    hasMoreComments: Boolean = false,
    isLoadingMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    onAuthorClick: ((String) -> Unit)? = null,
    currentUserUid: String = "",
    sortOption: CommentSortOption = CommentSortOption.MOST_POPULAR,
    onSortOptionChanged: (CommentSortOption) -> Unit = {},
    likedCommentIds: Set<String> = emptySet(),
    onToggleCommentLike: (ShortComment, Boolean) -> Unit = { _, _ -> },
    onTogglePinComment: (ShortComment, Boolean) -> Unit = { _, _ -> },
    repliesByParentId: Map<String, List<ShortComment>> = emptyMap(),
    expandedReplyParentIds: Set<String> = emptySet(),
    loadingRepliesParentIds: Set<String> = emptySet(),
    hasMoreRepliesByParentId: Map<String, Boolean> = emptyMap(),
    loadingMoreRepliesParentIds: Set<String> = emptySet(),
    onToggleRepliesExpanded: (String, Boolean) -> Unit = { _, _ -> },
    onLoadMoreReplies: (String) -> Unit = {},
    replyingToComment: ShortComment? = null,
    onReplyClick: (ShortComment) -> Unit = {},
    onCancelReply: () -> Unit = {},
    deletingCommentIds: Set<String> = emptySet(),
    commentPendingDeletion: ShortComment? = null,
    onRequestDeleteComment: (ShortComment) -> Unit = {},
    onDismissDeleteDialog: () -> Unit = {},
    onConfirmDeleteComment: (ShortComment) -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    var draftText by remember(shortVideo.shortId) { mutableStateOf(commentInput) }
    var selectedActionComment by remember(shortVideo.shortId) {
        mutableStateOf<ShortComment?>(null)
    }
    val inputFocusRequester = remember { FocusRequester() }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(RELATIVE_TIME_TICK_INTERVAL_MS.milliseconds)
            nowMillis = System.currentTimeMillis()
        }
    }

    LaunchedEffect(commentInput) {
        if (commentInput.isEmpty() && draftText.isNotEmpty()) {
            draftText = EMPTY_STRING
        }
    }

    LaunchedEffect(replyingToComment?.commentId) {
        if (replyingToComment != null) {
            runCatching { inputFocusRequester.requestFocus() }
        }
    }

    selectedActionComment?.let { targetComment ->
        val isVideoAuthor =
            currentUserUid.isNotBlank() && shortVideo.authorUid == currentUserUid
        val isCommentAuthor =
            currentUserUid.isNotBlank() && targetComment.authorUid == currentUserUid
        val canPin = isVideoAuthor && targetComment.parentCommentId.isNullOrBlank()

        if (canPin || isCommentAuthor) {
            CommentActionsBottomSheet(
                comment = targetComment,
                canPin = canPin,
                canDelete = isCommentAuthor,
                onPinToggleClick = {
                    val shouldPin = !targetComment.isPinned
                    selectedActionComment = null
                    onTogglePinComment(targetComment, shouldPin)
                },
                onDeleteClick = {
                    selectedActionComment = null
                    onRequestDeleteComment(targetComment)
                },
                onDismiss = { selectedActionComment = null }
            )
        } else {
            selectedActionComment = null
        }
    }

    if (commentPendingDeletion != null) {
        AlertDialog(
            onDismissRequest = onDismissDeleteDialog,
            title = { Text(stringResource(R.string.pulse_comment_delete_dialog_title)) },
            text = { Text(stringResource(R.string.pulse_comment_delete_dialog_message)) },
            confirmButton = {
                TextButton(
                    onClick = { onConfirmDeleteComment(commentPendingDeletion) }
                ) {
                    Text(
                        text = stringResource(R.string.pulse_comment_delete_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDeleteDialog) {
                    Text(stringResource(R.string.pulse_comment_delete_cancel))
                }
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        val sheetView = LocalView.current
        val sheetFocusManager = LocalFocusManager.current
        val sheetKeyboardController = LocalSoftwareKeyboardController.current

        val submitAndHideKeyboard = {
            if (draftText.trim().isNotEmpty() && !isSubmitting) {
                sheetFocusManager.clearFocus()
                sheetKeyboardController?.hide()
                val imm =
                    context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(sheetView.windowToken, 0)
                nowMillis = System.currentTimeMillis()
                onInputChanged(draftText)
                onSubmitClick()
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Text(
                text = stringResource(
                    R.string.pulse_comments_sheet_title,
                    shortVideo.commentCount
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = sortOption == CommentSortOption.MOST_POPULAR,
                    onClick = {
                        if (sortOption != CommentSortOption.MOST_POPULAR) {
                            onSortOptionChanged(CommentSortOption.MOST_POPULAR)
                        }
                    },
                    label = { Text(stringResource(R.string.pulse_comments_sort_top)) }
                )
                FilterChip(
                    selected = sortOption == CommentSortOption.NEWEST,
                    onClick = {
                        if (sortOption != CommentSortOption.NEWEST) {
                            onSortOptionChanged(CommentSortOption.NEWEST)
                        }
                    },
                    label = { Text(stringResource(R.string.pulse_comments_sort_newest)) }
                )
            }
            HorizontalDivider()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(min = 160.dp, max = 320.dp)
            ) {
                when {
                    isLoading && comments.isEmpty() -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }

                    comments.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.pulse_comments_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    else -> {
                        val listState = remember(shortVideo.shortId, sortOption) { LazyListState() }
                        LaunchedEffect(shortVideo.shortId, sortOption) {
                            listState.scrollToItem(0)
                        }
                        val shouldLoadMore by remember {
                            derivedStateOf {
                                val layoutInfo = listState.layoutInfo
                                val totalItems = layoutInfo.totalItemsCount
                                val lastVisibleIndex =
                                    layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                                totalItems > 0 &&
                                        lastVisibleIndex >= totalItems - LOAD_MORE_THRESHOLD_ITEMS
                            }
                        }
                        LaunchedEffect(
                            shouldLoadMore,
                            hasMoreComments,
                            isLoadingMore,
                            comments.size
                        ) {
                            if (shouldLoadMore && hasMoreComments && !isLoadingMore) {
                                onLoadMore()
                            }
                        }
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            comments.forEach { comment ->
                                val isExpanded = comment.commentId in expandedReplyParentIds
                                val isLoadingReplies = comment.commentId in loadingRepliesParentIds
                                val isLoadingMoreReplies =
                                    comment.commentId in loadingMoreRepliesParentIds
                                val replies = repliesByParentId[comment.commentId].orEmpty()
                                val remainingReplies =
                                    (comment.replyCount - replies.size).coerceAtLeast(0L)
                                val hasMoreReplies =
                                    hasMoreRepliesByParentId[comment.commentId]
                                        ?: (remainingReplies > 0L)

                                item(key = comment.commentId) {
                                    val isVideoAuthor =
                                        currentUserUid.isNotBlank() && shortVideo.authorUid == currentUserUid
                                    val isCommentAuthor =
                                        currentUserUid.isNotBlank() && comment.authorUid == currentUserUid
                                    val canLongPress =
                                        (isVideoAuthor || isCommentAuthor) &&
                                                comment.commentId !in deletingCommentIds

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CommentItemRow(
                                            comment = comment,
                                            nowMillis = nowMillis,
                                            isReply = false,
                                            isLiked = comment.commentId in likedCommentIds,
                                            isDeleting = comment.commentId in deletingCommentIds,
                                            canLongPress = canLongPress,
                                            onAuthorClick = onAuthorClick,
                                            onLikeClick = {
                                                onToggleCommentLike(
                                                    comment,
                                                    comment.commentId in likedCommentIds
                                                )
                                            },
                                            onReplyClick = { onReplyClick(comment) },
                                            onLongPress = { selectedActionComment = comment }
                                        )
                                        if (comment.replyCount > 0L || replies.isNotEmpty()) {
                                            Row(
                                                modifier = Modifier
                                                    .padding(start = 44.dp)
                                                    .clickable(enabled = !isLoadingReplies) {
                                                        onToggleRepliesExpanded(
                                                            comment.commentId,
                                                            isExpanded
                                                        )
                                                    },
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                val displayReplyCount = maxOf(
                                                    comment.replyCount,
                                                    replies.size.toLong()
                                                ).toInt()
                                                Text(
                                                    text = if (isExpanded) {
                                                        stringResource(R.string.pulse_comment_hide_replies)
                                                    } else {
                                                        pluralStringResource(
                                                            R.plurals.pulse_comment_view_replies,
                                                            displayReplyCount,
                                                            displayReplyCount
                                                        )
                                                    },
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                if (isLoadingReplies) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(12.dp),
                                                        strokeWidth = 1.5.dp
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (isExpanded && replies.isNotEmpty()) {
                                    items(
                                        items = replies,
                                        key = { reply -> "$REPLY_KEY${comment.commentId}$UNDERSCORE${reply.commentId}" }
                                    ) { reply ->
                                        val isReplyAuthor =
                                            currentUserUid.isNotBlank() && reply.authorUid == currentUserUid
                                        val canLongPressReply =
                                            isReplyAuthor && reply.commentId !in deletingCommentIds
                                        Box(modifier = Modifier.padding(start = 44.dp)) {
                                            CommentItemRow(
                                                comment = reply,
                                                nowMillis = nowMillis,
                                                isReply = true,
                                                parentCommentAuthorUid = comment.authorUid,
                                                isLiked = reply.commentId in likedCommentIds,
                                                isDeleting = reply.commentId in deletingCommentIds,
                                                canLongPress = canLongPressReply,
                                                onAuthorClick = onAuthorClick,
                                                onLikeClick = {
                                                    onToggleCommentLike(
                                                        reply,
                                                        reply.commentId in likedCommentIds
                                                    )
                                                },
                                                onReplyClick = { onReplyClick(reply) },
                                                onLongPress = { selectedActionComment = reply }
                                            )
                                        }
                                    }

                                    if (hasMoreReplies) {
                                        item(key = "$REPLY_LOADER_KEY${comment.commentId}") {
                                            LaunchedEffect(
                                                comment.commentId,
                                                replies.size,
                                                isLoadingMoreReplies
                                            ) {
                                                if (!isLoadingMoreReplies) {
                                                    onLoadMoreReplies(comment.commentId)
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(
                                                        start = 44.dp,
                                                        top = 2.dp,
                                                        bottom = 4.dp
                                                    ),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
                                                    strokeWidth = 2.dp
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (isLoadingMore) {
                                item(key = COMMENT_ITEM_KEY) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            if (replyingToComment != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(
                            R.string.pulse_comment_replying_to,
                            replyingToComment.authorUsername
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.pulse_comment_cancel_reply_cd),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable(onClick = onCancelReply)
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draftText,
                    onValueChange = { updated ->
                        val capped = updated.take(VideoRepository.MAX_COMMENT_LENGTH)
                        draftText = capped
                        onInputChanged(capped)
                    },
                    placeholder = {
                        Text(stringResource(R.string.pulse_comment_input_placeholder))
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitAndHideKeyboard() }),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(inputFocusRequester)
                )
                IconButton(
                    onClick = submitAndHideKeyboard,
                    enabled = draftText.trim().isNotEmpty() && !isSubmitting
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = stringResource(R.string.pulse_send_comment_cd)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CommentActionsBottomSheet(
    comment: ShortComment,
    canPin: Boolean,
    canDelete: Boolean,
    onPinToggleClick: () -> Unit,
    onDeleteClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val actionSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = actionSheetState,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            if (canPin) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onPinToggleClick)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = if (comment.isPinned) {
                            Icons.Outlined.PushPin
                        } else {
                            Icons.Filled.PushPin
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = stringResource(
                            if (comment.isPinned) {
                                R.string.pulse_comment_unpin_action
                            } else {
                                R.string.pulse_comment_pin_action
                            }
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            if (canDelete) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onDeleteClick)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.pulse_comment_delete_cd),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = stringResource(R.string.pulse_comment_delete_action),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun CommentItemRow(
    comment: ShortComment,
    nowMillis: Long,
    isReply: Boolean,
    parentCommentAuthorUid: String? = null,
    isLiked: Boolean,
    isDeleting: Boolean,
    canLongPress: Boolean,
    onAuthorClick: ((String) -> Unit)?,
    onLikeClick: () -> Unit,
    onReplyClick: () -> Unit,
    onLongPress: () -> Unit
) {
    val avatarSize = if (isReply) 26.dp else 34.dp
    val hapticFeedback = LocalHapticFeedback.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(
                if (canLongPress) {
                    Modifier.combinedClickable(
                        onClick = {},
                        onLongClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPress()
                        }
                    )
                } else {
                    Modifier
                }
            )
    ) {
        LogeOnUserAvatar(
            photoModel = comment.authorPhotoUrl,
            username = comment.authorUsername,
            displayName = comment.authorDisplayName,
            size = avatarSize,
            initialStyle = MaterialTheme.typography.labelMedium,
            modifier = Modifier
                .align(Alignment.Top)
                .clip(CircleShape)
                .then(
                    if (onAuthorClick != null) {
                        Modifier.clickable { onAuthorClick(comment.authorUid) }
                    } else {
                        Modifier
                    }
                )
        )
        Column(modifier = Modifier.weight(1f)) {
            if (!isReply && comment.isPinned) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(bottom = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.PushPin,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = stringResource(R.string.pulse_comment_pinned_label),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            val usernameTextStyle = MaterialTheme.typography.labelMedium.copy(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(
                    alignment = LineHeightStyle.Alignment.Top,
                    trim = LineHeightStyle.Trim.FirstLineTop
                )
            )
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(
                        R.string.username_handle,
                        comment.authorUsername
                    ),
                    style = usernameTextStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = if (onAuthorClick != null) {
                        Modifier.clickable { onAuthorClick(comment.authorUid) }
                    } else {
                        Modifier
                    }
                )
                if (comment.createdAt > 0L) {
                    Text(
                        text = stringResource(R.string.pulse_comment_time_separator) +
                                formatRelativeTimeAgo(
                                    timestampMillis = comment.createdAt,
                                    nowMillis = nowMillis
                                ),
                        style = usernameTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            val replyTarget = comment.replyToUsername
            val showThreadMention = isReply &&
                    !replyTarget.isNullOrBlank() &&
                    comment.replyToUid != parentCommentAuthorUid
            if (showThreadMention) {
                val primaryColor = MaterialTheme.colorScheme.primary
                val mentionPrefix =
                    stringResource(R.string.pulse_comment_reply_mention, replyTarget)
                val annotatedText = buildAnnotatedString {
                    withStyle(
                        SpanStyle(
                            color = primaryColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    ) {
                        append(mentionPrefix)
                    }
                    append(comment.text)
                }
                Text(
                    text = annotatedText,
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Text(
                    text = comment.text,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = stringResource(R.string.pulse_comment_reply_action),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable(onClick = onReplyClick)
                )
                if (isDeleting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.5.dp
                    )
                }
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .width(36.dp)
                .clickable(onClick = onLikeClick)
        ) {
            Icon(
                imageVector = if (isLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = stringResource(
                    if (isLiked) R.string.pulse_comment_unlike_cd else R.string.pulse_comment_like_cd
                ),
                tint = if (isLiked) Color(0xFFFF3B5C) else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            if (comment.likeCount > 0L) {
                Text(
                    text = formatCompactCount(comment.likeCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun formatRelativeTimeAgo(
    timestampMillis: Long,
    nowMillis: Long = System.currentTimeMillis()
): String {
    val elapsedSeconds = ((nowMillis - timestampMillis) / MILLIS_PER_SECOND).coerceAtLeast(0L)
    return when {
        elapsedSeconds < JUST_NOW_THRESHOLD_SECONDS -> stringResource(R.string.pulse_comment_time_just_now)
        elapsedSeconds < SECONDS_PER_MINUTE -> stringResource(
            R.string.pulse_comment_time_seconds,
            elapsedSeconds
        )

        elapsedSeconds < SECONDS_PER_HOUR -> stringResource(
            R.string.pulse_comment_time_minutes,
            elapsedSeconds / SECONDS_PER_MINUTE
        )

        elapsedSeconds < SECONDS_PER_DAY -> stringResource(
            R.string.pulse_comment_time_hours,
            elapsedSeconds / SECONDS_PER_HOUR
        )

        elapsedSeconds < SECONDS_PER_MONTH -> stringResource(
            R.string.pulse_comment_time_days,
            elapsedSeconds / SECONDS_PER_DAY
        )

        elapsedSeconds < SECONDS_PER_YEAR -> stringResource(
            R.string.pulse_comment_time_months,
            elapsedSeconds / SECONDS_PER_MONTH
        )

        else -> stringResource(
            R.string.pulse_comment_time_years,
            elapsedSeconds / SECONDS_PER_YEAR
        )
    }
}

@Composable
fun formatCompactCount(count: Long): String = when {
    count >= 1_000_000L -> String.format(
        Locale.US,
        stringResource(R.string.pulse_count_millions),
        count / 1_000_000.0
    )

    count >= 1_000L -> String.format(
        Locale.US,
        stringResource(R.string.pulse_count_thousands),
        count / 1_000.0
    )

    else -> count.coerceAtLeast(0L).toString()
}