package com.sapphyx.logeon.data.repository.util.video

import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserTasteProfile
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random

@Singleton
class ShortVideoRecommender @Inject constructor() {

    fun extractHashtags(caption: String): List<String> {
        return HASHTAG_REGEX.findAll(caption)
            .map { it.groupValues[1].lowercase() }
            .distinct()
            .take(MAX_TAGS_PER_SHORT)
            .toList()
    }

    fun rankCandidates(
        candidates: List<ShortVideo>,
        tasteProfile: UserTasteProfile,
        currentUserUid: String,
        nowMillis: Long = System.currentTimeMillis(),
        random: Random = Random.Default
    ): List<ShortVideo> {
        if (candidates.isEmpty()) return emptyList()

        val watchedSet = tasteProfile.watchedShortIds.toSet()

        return candidates
            .distinctBy { it.shortId }
            .map { short ->
                short to scoreShort(
                    short = short,
                    tasteProfile = tasteProfile,
                    watchedSet = watchedSet,
                    currentUserUid = currentUserUid,
                    nowMillis = nowMillis,
                    jitter = random.nextDouble(0.0, EXPLORATION_JITTER_MAX)
                )
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    internal fun scoreShort(
        short: ShortVideo,
        tasteProfile: UserTasteProfile,
        watchedSet: Set<String>,
        currentUserUid: String,
        nowMillis: Long,
        jitter: Double
    ): Double {
        val ageHours = ((nowMillis - short.createdAt).coerceAtLeast(0L)) / MILLIS_PER_HOUR
        val freshnessScore = WEIGHT_RECENCY * exp(-RECENCY_DECAY_LAMBDA * ageHours)

        val weightedEngagement = (short.likeCount.coerceAtLeast(0L) +
                2L * short.commentCount.coerceAtLeast(0L)).toDouble()
        val engagementScore = WEIGHT_ENGAGEMENT * ln(1.0 + weightedEngagement)

        val authorAffinity = tasteProfile.authorScores[short.authorUid] ?: 0.0
        val authorScore = WEIGHT_AUTHOR_AFFINITY * authorAffinity

        val tagAffinity = if (short.tags.isEmpty()) {
            0.0
        } else {
            short.tags.sumOf { tag -> tasteProfile.tagScores[tag.lowercase()] ?: 0.0 } /
                    short.tags.size
        }
        val tagScore = WEIGHT_TAG_AFFINITY * tagAffinity

        val watchedPenalty = if (short.shortId in watchedSet) WATCHED_PENALTY else 0.0
        val selfPenalty = if (short.authorUid == currentUserUid) SELF_AUTHOR_PENALTY else 0.0

        return freshnessScore +
                engagementScore +
                authorScore +
                tagScore +
                jitter -
                watchedPenalty -
                selfPenalty
    }

    companion object {
        private val HASHTAG_REGEX = Regex("#([A-Za-z0-9_]{2,30})")
        private const val MAX_TAGS_PER_SHORT = 10
        private const val MILLIS_PER_HOUR = 3_600_000.0
        private const val RECENCY_DECAY_LAMBDA = 0.03
        private const val WEIGHT_RECENCY = 3.0
        private const val WEIGHT_ENGAGEMENT = 1.2
        private const val WEIGHT_AUTHOR_AFFINITY = 1.5
        private const val WEIGHT_TAG_AFFINITY = 1.2
        private const val EXPLORATION_JITTER_MAX = 0.35
        private const val WATCHED_PENALTY = 4.0
        private const val SELF_AUTHOR_PENALTY = 1.0
    }
}