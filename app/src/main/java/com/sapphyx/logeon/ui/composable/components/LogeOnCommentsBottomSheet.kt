package com.sapphyx.logeon.ui.composable.components

import android.content.Context
import android.view.inputmethod.InputMethodManager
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.ShortComment
import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.repository.VideoRepository
import java.util.Locale

private const val EMPTY_STRING = ""
private const val LOAD_MORE_THRESHOLD_ITEMS = 3
private const val COMMENT_ITEM_KEY = "comments_loading_more"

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
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    var draftText by remember(shortVideo.shortId) { mutableStateOf(commentInput) }

    LaunchedEffect(commentInput) {
        if (commentInput.isEmpty() && draftText.isNotEmpty()) {
            draftText = EMPTY_STRING
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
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
                onInputChanged(draftText)
                onSubmitClick()
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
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
                    .padding(bottom = 12.dp)
            )
            HorizontalDivider()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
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
                        val listState = rememberLazyListState()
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
                            items(comments, key = { it.commentId }) { comment ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Top,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    LogeOnUserAvatar(
                                        photoModel = comment.authorPhotoUrl,
                                        username = comment.authorUsername,
                                        displayName = comment.authorDisplayName,
                                        size = 34.dp,
                                        initialStyle = MaterialTheme.typography.labelLarge,
                                        modifier = Modifier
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
                                        Text(
                                            text = stringResource(
                                                R.string.username_handle,
                                                comment.authorUsername
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = if (onAuthorClick != null) {
                                                Modifier.clickable { onAuthorClick(comment.authorUid) }
                                            } else {
                                                Modifier
                                            }
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = comment.text,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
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
                    placeholder = { Text(stringResource(R.string.pulse_comment_input_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitAndHideKeyboard() }),
                    modifier = Modifier.weight(1f)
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