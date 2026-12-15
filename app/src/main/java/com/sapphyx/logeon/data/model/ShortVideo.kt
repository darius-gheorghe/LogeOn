package com.sapphyx.logeon.data.model

data class ShortVideo(
    val shortId: String = "",
    val authorUid: String = "",
    val authorUsername: String = "",
    val authorDisplayName: String? = null,
    val authorPhotoUrl: String? = null,
    val caption: String = "",
    val videoUrl: String = "",
    val durationMs: Long = 0L,
    val createdAt: Long = 0L,
    val likeCount: Long = 0L,
    val commentCount: Long = 0L,
    val viewCount: Long = 0L,
    val clubPlaceId: String? = null,
    val tags: List<String> = emptyList()
)