package com.sapphyx.logeon.test.data.repository.video

import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.data.model.UserTasteProfile
import com.sapphyx.logeon.data.repository.util.video.ShortVideoRecommender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ShortVideoRecommenderTest {

    private val recommender = ShortVideoRecommender()

    @Test
    fun `extractHashtags normalizes lowercase, deduplicates, ignores invalid tags, and caps at 10`() {
        val caption = "Night out #Techno #techno #Rooftop_Vibes #a #123 " +
                "#t1 #t2 #t3 #t4 #t5 #t6 #t7 #t8 #t9 #t10"

        val tags = recommender.extractHashtags(caption)

        assertEquals(10, tags.size)
        assertEquals(
            listOf("techno", "rooftop_vibes", "123", "t1", "t2", "t3", "t4", "t5", "t6", "t7"),
            tags
        )
    }

    @Test
    fun `rankCandidates returns empty list when candidates are empty`() {
        val result = recommender.rankCandidates(
            candidates = emptyList(),
            tasteProfile = UserTasteProfile(),
            currentUserUid = "user-1"
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun `rankCandidates ranks by affinity, engagement, freshness, and penalizes watched and own shorts`() {
        val now = 1_000_000_000L
        val tasteProfile = UserTasteProfile(
            watchedShortIds = listOf("watched-short"),
            authorScores = mapOf("fav-author" to 8.0),
            tagScores = mapOf("techno" to 6.0)
        )

        val favoriteShort = ShortVideo(
            shortId = "fav-short",
            authorUid = "fav-author",
            createdAt = now - 3_600_000L,
            likeCount = 20L,
            commentCount = 5L,
            tags = listOf("techno")
        )
        val neutralFreshShort = ShortVideo(
            shortId = "neutral-short",
            authorUid = "other-author",
            createdAt = now - 3_600_000L,
            likeCount = 2L,
            commentCount = 0L,
            tags = emptyList()
        )
        val ownShort = ShortVideo(
            shortId = "own-short",
            authorUid = "me",
            createdAt = now - 3_600_000L,
            likeCount = 0L,
            commentCount = 0L,
            tags = emptyList()
        )
        val watchedShort = ShortVideo(
            shortId = "watched-short",
            authorUid = "other-author-2",
            createdAt = now - 72_000_000L,
            likeCount = 0L,
            commentCount = 0L,
            tags = listOf("unseen_tag")
        )
        val duplicateFavorite = favoriteShort.copy(caption = "duplicate")

        val ranked = recommender.rankCandidates(
            candidates = listOf(
                watchedShort,
                ownShort,
                neutralFreshShort,
                favoriteShort,
                duplicateFavorite
            ),
            tasteProfile = tasteProfile,
            currentUserUid = "me",
            nowMillis = now,
            random = Random(42)
        )

        assertEquals(
            listOf("fav-short", "neutral-short", "own-short", "watched-short"),
            ranked.map { it.shortId }
        )
    }

    @Test
    fun `rankCandidates sorts 60 candidates without TimSort comparison contract violation`() {
        val candidates = (1..60).map { i ->
            ShortVideo(
                shortId = "short-$i",
                authorUid = "author-${i % 5}",
                createdAt = 1_000_000L,
                likeCount = 10L,
                commentCount = 2L
            )
        }

        val ranked = recommender.rankCandidates(
            candidates = candidates,
            tasteProfile = UserTasteProfile(),
            currentUserUid = "viewer",
            nowMillis = 1_000_000L
        )

        assertEquals(60, ranked.size)
        assertEquals(candidates.map { it.shortId }.toSet(), ranked.map { it.shortId }.toSet())
    }
}