package com.sapphyx.logeon.data.model

data class ShortVideo(
    val shortId: String = "",
    val authorUid: String = "",
    val authorUsername: String = "",
    val authorDisplayName: String? = null,
    val authorPhotoUrl: String? = null,
    val videoUrl: String = "",
    val caption: String = "",
    val durationMs: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val likeCount: Long = 0L,
    val commentCount: Long = 0L,
    val repostCount: Long = 0L,
    val viewCount: Long = 0L,
    val clubPlaceId: String? = null,
    //Update implementation based on tags for VideoRecommender
    val tags: List<String> = emptyList(),
    val createdAt: Long = 0L
)