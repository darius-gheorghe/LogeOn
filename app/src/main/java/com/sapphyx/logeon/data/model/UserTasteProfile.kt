package com.sapphyx.logeon.data.model

//Update UserTasteProfile and VideoRecommender as we improve app to take into consideration
// more data, including clubs, likes, comments, reposts, views and other metrics
data class UserTasteProfile(
    val watchedShortIds: List<String> = emptyList(),
    val authorScores: Map<String, Double> = emptyMap(),
    val tagScores: Map<String, Double> = emptyMap(),
    val updatedAt: Long = 0L
)