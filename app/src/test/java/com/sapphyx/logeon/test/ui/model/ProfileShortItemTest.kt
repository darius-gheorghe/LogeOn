package com.sapphyx.logeon.test.ui.model

import com.sapphyx.logeon.data.model.ShortVideo
import com.sapphyx.logeon.ui.model.ProfileShortItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ProfileShortItemTest {

    @Test
    fun `ProfileShortItem stores ShortVideo and formattedDuration accurately`() {
        val shortVideo = ShortVideo(
            shortId = "short-1",
            authorUid = "uid-1",
            caption = "Friday night set",
            durationMs = 45_000L
        )
        val item = ProfileShortItem(
            shortVideo = shortVideo,
            formattedDuration = "0:45"
        )

        assertEquals(shortVideo, item.shortVideo)
        assertEquals("0:45", item.formattedDuration)
    }

    @Test
    fun `ProfileShortItem supports data class equality and copy`() {
        val shortVideo = ShortVideo(shortId = "short-1", durationMs = 12_000L)
        val original = ProfileShortItem(shortVideo = shortVideo, formattedDuration = "0:12")
        val duplicate = ProfileShortItem(shortVideo = shortVideo, formattedDuration = "0:12")
        val updated = original.copy(formattedDuration = "0:15")

        assertEquals(original, duplicate)
        assertEquals(original.hashCode(), duplicate.hashCode())
        assertNotEquals(original, updated)
        assertEquals("0:15", updated.formattedDuration)
        assertEquals(shortVideo, updated.shortVideo)
    }
}