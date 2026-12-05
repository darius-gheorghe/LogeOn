package com.sapphyx.logeon.test.data.model

import com.sapphyx.logeon.data.model.ShortComment
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNull
import org.junit.Test

class ShortCommentTest {

    @Test
    fun `ShortComment has expected default values and supports custom values`() {
        val defaultComment = ShortComment()
        assertEquals("", defaultComment.commentId)
        assertEquals("", defaultComment.shortId)
        assertEquals("", defaultComment.authorUid)
        assertEquals("", defaultComment.authorUsername)
        assertNull(defaultComment.authorDisplayName)
        assertNull(defaultComment.authorPhotoUrl)
        assertEquals("", defaultComment.text)
        assertEquals(0L, defaultComment.createdAt)

        val populated = ShortComment(
            commentId = "c-1",
            shortId = "s-1",
            authorUid = "u-1",
            authorUsername = "alex",
            authorDisplayName = "Alex",
            authorPhotoUrl = "https://example.com",
            text = "Great vibe!",
            createdAt = 12345L
        )
        assertEquals("c-1", populated.commentId)
        assertEquals("s-1", populated.shortId)
        assertEquals("u-1", populated.authorUid)
        assertEquals("alex", populated.authorUsername)
        assertEquals("Alex", populated.authorDisplayName)
        assertEquals("https://example.com", populated.authorPhotoUrl)
        assertEquals("Great vibe!", populated.text)
        assertEquals(12345L, populated.createdAt)
    }
}