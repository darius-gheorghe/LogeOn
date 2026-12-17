package com.sapphyx.logeon.data.model

data class ShortComment(
    val commentId: String = "",
    val shortId: String = "",
    val authorUid: String = "",
    val authorUsername: String = "",
    val authorDisplayName: String? = null,
    val authorPhotoUrl: String? = null,
    val text: String = "",
    val createdAt: Long = 0L,
    val likeCount: Long = 0L,
    val replyCount: Long = 0L,
    val parentCommentId: String? = null,
    val replyToUid: String? = null,
    val replyToUsername: String? = null
)

enum class CommentSortOption {
    MOST_POPULAR,
    NEWEST
}