package com.sapphyx.logeon.data.model

data class UserTasteProfile(
    val watchedShortIds: List<String> = emptyList(),
    val authorScores: Map<String, Double> = emptyMap(),
    val tagScores: Map<String, Double> = emptyMap(),
    val updatedAt: Long = 0L
)