package com.sapphyx.logeon.test.data.model

import com.sapphyx.logeon.data.model.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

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
        assertEquals(0L, profile.followerCount)
        assertEquals(0L, profile.followingCount)
        assertEquals(0L, profile.totalViews)
    }

    @Test
    fun `custom constructor, copy, and structural equality preserve all properties`() {
        val original = UserProfile(
            uid = "uid-42",
            email = "alex@example.com",
            username = "alex.m",
            displayName = "Alex M",
            bio = "Nightlife & music",
            dateOfBirthMillis = 946_684_800_000L,
            country = "Romania",
            onboardingCompleted = true,
            photoUrl = "https://example.com",
            followerCount = 120L,
            followingCount = 85L,
            totalViews = 9_500L
        )

        assertEquals("uid-42", original.uid)
        assertEquals("alex@example.com", original.email)
        assertEquals("alex.m", original.username)
        assertEquals("Alex M", original.displayName)
        assertEquals("Nightlife & music", original.bio)
        assertEquals(946_684_800_000L, original.dateOfBirthMillis)
        assertEquals("Romania", original.country)
        assertTrue(original.onboardingCompleted)
        assertEquals("https://example.com", original.photoUrl)
        assertEquals(120L, original.followerCount)
        assertEquals(85L, original.followingCount)
        assertEquals(9_500L, original.totalViews)

        val updated = original.copy(
            displayName = "Alexandru M",
            bio = "Updated bio",
            followerCount = 121L,
            followingCount = 86L,
            totalViews = 9_501L
        )
        assertEquals("Alexandru M", updated.displayName)
        assertEquals("Updated bio", updated.bio)
        assertEquals(121L, updated.followerCount)
        assertEquals(86L, updated.followingCount)
        assertEquals(9_501L, updated.totalViews)
        assertEquals(original.uid, updated.uid)
        assertNotEquals(original, updated)
        assertEquals(original, original.copy())
    }

    @Test
    fun `calculateAge returns null when dateOfBirthMillis is zero, or negative`() {
        assertNull(UserProfile(dateOfBirthMillis = 0L).calculateAge())
        assertNull(UserProfile(dateOfBirthMillis = -100L).calculateAge())
    }

    @Test
    fun `calculateAge clamps future birth dates to 0`() {
        val profile = UserProfile(dateOfBirthMillis = utcMillis(2030, Calendar.JANUARY, 1))
        val now = utcMillis(2026, Calendar.NOVEMBER, 28)

        assertEquals(0, profile.calculateAge(nowMillis = now))
    }

    @Test
    fun `calculateAge handles month before, day before, and exact birthday`() {
        val profile = UserProfile(dateOfBirthMillis = utcMillis(2000, Calendar.JUNE, 15))

        // One month before 26th birthday -> 25
        assertEquals(25, profile.calculateAge(nowMillis = utcMillis(2026, Calendar.MAY, 15)))

        // Same month, one day before 26th birthday -> 25
        assertEquals(25, profile.calculateAge(nowMillis = utcMillis(2026, Calendar.JUNE, 14)))

        // On exact 26th birthday -> 26
        assertEquals(26, profile.calculateAge(nowMillis = utcMillis(2026, Calendar.JUNE, 15)))
    }

    private fun utcMillis(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month, day)
        }.timeInMillis
}