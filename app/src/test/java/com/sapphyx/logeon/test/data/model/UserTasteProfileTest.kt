package com.sapphyx.logeon.test.data.model

import com.sapphyx.logeon.data.model.UserTasteProfile
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertTrue
import org.junit.Test

class UserTasteProfileTest {

    @Test
    fun `UserTasteProfile has expected default values and supports custom values`() {
        val defaultProfile = UserTasteProfile()
        assertTrue(defaultProfile.watchedShortIds.isEmpty())
        assertTrue(defaultProfile.authorScores.isEmpty())
        assertTrue(defaultProfile.tagScores.isEmpty())
        assertEquals(0L, defaultProfile.updatedAt)

        val populated = UserTasteProfile(
            watchedShortIds = listOf("s-1", "s-2"),
            authorScores = mapOf("u-1" to 4.5),
            tagScores = mapOf("techno" to 3.0),
            updatedAt = 999L
        )
        assertEquals(listOf("s-1", "s-2"), populated.watchedShortIds)
        assertEquals(4.5, populated.authorScores["u-1"]!!, 0.001)
        assertEquals(3.0, populated.tagScores["techno"]!!, 0.001)
        assertEquals(999L, populated.updatedAt)
    }
}