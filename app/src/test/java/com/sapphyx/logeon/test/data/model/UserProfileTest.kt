package com.sapphyx.logeon.test.data.model

import com.sapphyx.logeon.data.model.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserProfileTest {

    @Test
    fun `default constructor initializes expected default values`() {
        val profile = UserProfile()

        assertEquals("", profile.uid)
        assertEquals("", profile.email)
        assertEquals("", profile.username)
        assertNull(profile.displayName)
        assertNull(profile.bio)
        assertEquals(0L, profile.dateOfBirthMillis)
        assertEquals("", profile.country)
        assertFalse(profile.onboardingCompleted)
        assertNull(profile.photoUrl)
    }

    @Test
    fun `custom constructor, copy, and structural equality preserve all properties`() {
        val original = UserProfile(
            uid = "uid-42",
            email = "alex@example.com",
            username = "alexm",
            displayName = "Alex M",
            bio = "Nightlife & music",
            dateOfBirthMillis = 946_684_800_000L,
            country = "Romania",
            onboardingCompleted = true,
            photoUrl = "https://example.com"
        )

        assertEquals("uid-42", original.uid)
        assertEquals("alex@example.com", original.email)
        assertEquals("alexm", original.username)
        assertEquals("Alex M", original.displayName)
        assertEquals("Nightlife & music", original.bio)
        assertEquals(946_684_800_000L, original.dateOfBirthMillis)
        assertEquals("Romania", original.country)
        assertTrue(original.onboardingCompleted)
        assertEquals("https://example.com", original.photoUrl)

        val updated = original.copy(
            displayName = "Alexandru M",
            bio = "Updated bio"
        )
        assertEquals("Alexandru M", updated.displayName)
        assertEquals("Updated bio", updated.bio)
        assertEquals(original.uid, updated.uid)
        assertNotEquals(original, updated)
        assertEquals(original, original.copy())
    }
}