package com.sapphyx.logeon.test.data.model

import com.sapphyx.logeon.data.model.CommentSortOption
import com.sapphyx.logeon.data.model.ShortComment
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertFalse
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue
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
        assertEquals(0L, defaultComment.likeCount)
        assertEquals(0L, defaultComment.replyCount)
        assertFalse(defaultComment.isPinned)
        assertNull(defaultComment.parentCommentId)
        assertNull(defaultComment.replyToUid)
        assertNull(defaultComment.replyToUsername)

        val populated = ShortComment(
            commentId = "c-1",
            shortId = "s-1",
            authorUid = "u-1",
            authorUsername = "alex",
            authorDisplayName = "Alex",
            authorPhotoUrl = "https://example.com",
            text = "Great vibe!",
            createdAt = 12345L,
            likeCount = 14L,
            replyCount = 3L,
            isPinned = true,
            parentCommentId = "c-parent",
            replyToUid = "u-2",
            replyToUsername = "sam"
        )
        assertEquals("c-1", populated.commentId)
        assertEquals("s-1", populated.shortId)
        assertEquals("u-1", populated.authorUid)
        assertEquals("alex", populated.authorUsername)
        assertEquals("Alex", populated.authorDisplayName)
        assertEquals("https://example.com", populated.authorPhotoUrl)
        assertEquals("Great vibe!", populated.text)
        assertEquals(12345L, populated.createdAt)
        assertEquals(14L, populated.likeCount)
        assertEquals(3L, populated.replyCount)
        assertTrue(populated.isPinned)
        assertEquals("c-parent", populated.parentCommentId)
        assertEquals("u-2", populated.replyToUid)
        assertEquals("sam", populated.replyToUsername)
    }

    @Test
    fun `ShortComment copy preserves untouched fields and updates counts and reply metadata`() {
        val original = ShortComment(
            commentId = "c-1",
            shortId = "s-1",
            authorUid = "u-1",
            authorUsername = "alex",
            text = "Original",
            createdAt = 100L,
            likeCount = 2L,
            replyCount = 1L,
            isPinned = false
        )

        val updated = original.copy(
            likeCount = 3L,
            replyCount = 2L,
            isPinned = true,
            parentCommentId = "c-root",
            replyToUid = "u-9",
            replyToUsername = "taylor"
        )

        assertEquals(original.commentId, updated.commentId)
        assertEquals(original.text, updated.text)
        assertEquals(3L, updated.likeCount)
        assertEquals(2L, updated.replyCount)
        assertTrue(updated.isPinned)
        assertEquals("c-root", updated.parentCommentId)
        assertEquals("u-9", updated.replyToUid)
        assertEquals("taylor", updated.replyToUsername)
        assertFalse(original == updated)
    }

    @Test
    fun `CommentSortOption defines MOST_POPULAR and NEWEST in expected order`() {
        val values = CommentSortOption.entries
        assertEquals(listOf(CommentSortOption.MOST_POPULAR, CommentSortOption.NEWEST), values)
        assertEquals(CommentSortOption.MOST_POPULAR, CommentSortOption.valueOf("MOST_POPULAR"))
        assertEquals(CommentSortOption.NEWEST, CommentSortOption.valueOf("NEWEST"))
    }
}