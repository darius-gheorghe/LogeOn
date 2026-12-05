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
        assertEquals(0L, shortVideo.createdAt)
        assertEquals(0L, shortVideo.likeCount)
        assertEquals(0L, shortVideo.commentCount)
        assertNull(shortVideo.clubPlaceId)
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
            createdAt = 1_700_000_000_000L,
            likeCount = 12L,
            commentCount = 3L,
            clubPlaceId = "place-123"
        )

        assertEquals("short-1", original.shortId)
        assertEquals("uid-1", original.authorUid)
        assertEquals("alex", original.authorUsername)
        assertEquals("Alex M", original.authorDisplayName)
        assertEquals("https://example.com", original.authorPhotoUrl)
        assertEquals("Friday night vibes", original.caption)
        assertEquals("https://example.com", original.videoUrl)
        assertEquals(15_000L, original.durationMs)
        assertEquals(1_700_000_000_000L, original.createdAt)
        assertEquals(12L, original.likeCount)
        assertEquals(3L, original.commentCount)
        assertEquals("place-123", original.clubPlaceId)

        val copied = original.copy(likeCount = 13L)
        assertEquals(13L, copied.likeCount)
        assertEquals(original.shortId, copied.shortId)
    }

    @Test
    fun `ShortVideo defaults tags to empty list`() {
        val video = ShortVideo()
        assertTrue(video.tags.isEmpty())
    }
}