package com.sapphyx.logeon.test.data.model

import com.sapphyx.logeon.data.model.ShortVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortVideoTest {

    @Test
    fun `default constructor initializes expected default values`() {
        val shortVideo = ShortVideo()

        assertEquals("", shortVideo.shortId)
        assertEquals("", shortVideo.authorUid)
        assertEquals("", shortVideo.authorUsername)
        assertNull(shortVideo.authorDisplayName)
        assertNull(shortVideo.authorPhotoUrl)
        assertEquals("", shortVideo.caption)
        assertEquals("", shortVideo.videoUrl)
        assertEquals(0L, shortVideo.durationMs)
        assertEquals(0L, shortVideo.fileSizeBytes)
        assertEquals(0L, shortVideo.createdAt)
        assertEquals(0L, shortVideo.likeCount)
        assertEquals(0L, shortVideo.commentCount)
        assertEquals(0L, shortVideo.repostCount)
        assertEquals(0L, shortVideo.viewCount)
        assertNull(shortVideo.clubPlaceId)
        assertTrue(shortVideo.tags.isEmpty())
    }

    @Test
    fun `custom constructor and copy preserve all properties`() {
        val original = ShortVideo(
            shortId = "short-1",
            authorUid = "uid-1",
            authorUsername = "alex",
            authorDisplayName = "Alex M",
            authorPhotoUrl = "https://example.com",
            caption = "Friday night vibes",
            videoUrl = "https://example.com",
            durationMs = 15_000L,
            fileSizeBytes = 2_450_000L,
            createdAt = 1_700_000_000_000L,
            likeCount = 12L,
            commentCount = 3L,
            repostCount = 5L,
            viewCount = 420L,
            clubPlaceId = "place-123",
            tags = listOf("nightlife", "techno")
        )

        assertEquals("short-1", original.shortId)
        assertEquals("uid-1", original.authorUid)
        assertEquals("alex", original.authorUsername)
        assertEquals("Alex M", original.authorDisplayName)
        assertEquals("https://example.com", original.authorPhotoUrl)
        assertEquals("Friday night vibes", original.caption)
        assertEquals("https://example.com", original.videoUrl)
        assertEquals(15_000L, original.durationMs)
        assertEquals(2_450_000L, original.fileSizeBytes)
        assertEquals(1_700_000_000_000L, original.createdAt)
        assertEquals(12L, original.likeCount)
        assertEquals(3L, original.commentCount)
        assertEquals(5L, original.repostCount)
        assertEquals(420L, original.viewCount)
        assertEquals("place-123", original.clubPlaceId)
        assertEquals(listOf("nightlife", "techno"), original.tags)

        val copied = original.copy(
            likeCount = 13L,
            repostCount = 6L,
            viewCount = 421L
        )
        assertEquals(13L, copied.likeCount)
        assertEquals(6L, copied.repostCount)
        assertEquals(421L, copied.viewCount)
        assertEquals(original.shortId, copied.shortId)
        assertEquals(original.fileSizeBytes, copied.fileSizeBytes)
        assertEquals(original.tags, copied.tags)
    }
}