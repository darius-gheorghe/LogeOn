package com.sapphyx.logeon.test.util

import com.sapphyx.logeon.util.CountryProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

class CountryProviderTest {

    @Before
    fun setUp() {
        CountryProvider.clearCache()
    }

    @Test
    fun `getCachedCountries returns null before computation and returns cached list after`() {
        assertNull(CountryProvider.getCachedCountries(Locale.ENGLISH))

        val computed = CountryProvider.getSortedCountries(Locale.ENGLISH)
        assertSame(computed, CountryProvider.getCachedCountries(Locale.ENGLISH))
        assertNull(CountryProvider.getCachedCountries(Locale.FRENCH))
    }

    @Test
    fun `getSortedCountries returns non-empty distinct sorted list and caches per locale`() {
        val firstEnglish = CountryProvider.getSortedCountries(Locale.ENGLISH)
        val secondEnglish = CountryProvider.getSortedCountries(Locale.ENGLISH)

        assertTrue(firstEnglish.isNotEmpty())
        assertFalse(firstEnglish.any { it.isBlank() })
        assertEquals(firstEnglish, firstEnglish.distinct())
        assertTrue(firstEnglish.contains("Romania"))
        assertSame(firstEnglish, secondEnglish)

        // Switching locale invalidates and updates the cached list
        val french = CountryProvider.getSortedCountries(Locale.FRENCH)
        assertNotSame(firstEnglish, french)
        assertTrue(french.contains("Roumanie"))
    }

    @Test
    fun `getSortedCountriesAsync computes on background dispatcher and returns cached result on subsequent calls`() =
        runTest {
            assertNull(CountryProvider.getCachedCountries(Locale.ENGLISH))

            val firstAsync = CountryProvider.getSortedCountriesAsync(Locale.ENGLISH)
            assertTrue(firstAsync.contains("Romania"))
            assertSame(firstAsync, CountryProvider.getCachedCountries(Locale.ENGLISH))

            // Second async call hits the fast-path cache without recomputing
            val secondAsync = CountryProvider.getSortedCountriesAsync(Locale.ENGLISH)
            assertSame(firstAsync, secondAsync)
        }

    @Test
    fun `default locale overloads use Locale getDefault when no argument is provided`() = runTest {
        val originalDefault = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            assertNull(CountryProvider.getCachedCountries())

            val asyncCountries = CountryProvider.getSortedCountriesAsync()
            val syncCountries = CountryProvider.getSortedCountries()
            val cachedCountries = CountryProvider.getCachedCountries()

            assertTrue(asyncCountries.contains("Romania"))
            assertSame(asyncCountries, syncCountries)
            assertSame(asyncCountries, cachedCountries)
        } finally {
            Locale.setDefault(originalDefault)
        }
    }
}