package com.sapphyx.logeon.test.data.model

import com.google.android.gms.maps.model.LatLng
import com.sapphyx.logeon.data.model.NightLifeVenue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NightLifeVenueTest {

    @Test
    fun `constructor sets all properties and defaults primaryType to null`() {
        val coordinates = LatLng(45.6486, 25.6061)
        val venue = NightLifeVenue(
            placeId = "place_123",
            name = "Club Times",
            address = "Strada Republicii 12, Brașov",
            latLng = coordinates,
            primaryType = null
        )

        assertEquals("place_123", venue.placeId)
        assertEquals("Club Times", venue.name)
        assertEquals("Strada Republicii 12, Brașov", venue.address)
        assertEquals(coordinates, venue.latLng)
        assertNull(venue.primaryType)
    }

    @Test
    fun `constructor preserves explicit primaryType values`() {
        val club = NightLifeVenue(
            placeId = "place_club",
            name = "Kruhnen Musik Halle",
            address = "Strada Nicolae Titulescu 2P, Brașov",
            latLng = LatLng(45.6540, 25.6112),
            primaryType = "night_club"
        )
        val bar = club.copy(
            placeId = "place_bar",
            name = "Deane's Irish Pub",
            primaryType = "bar"
        )

        assertEquals("night_club", club.primaryType)
        assertEquals("bar", bar.primaryType)
        assertEquals("place_bar", bar.placeId)
        assertEquals("Deane's Irish Pub", bar.name)
        assertEquals(club.address, bar.address)
        assertEquals(club.latLng, bar.latLng)
    }

    @Test
    fun `data class equality and hashCode compare all fields accurately`() {
        val first = NightLifeVenue(
            placeId = "place_1",
            name = "Venue One",
            address = "Address 1",
            latLng = LatLng(45.64, 25.60),
            primaryType = "night_club"
        )
        val identical = NightLifeVenue(
            placeId = "place_1",
            name = "Venue One",
            address = "Address 1",
            latLng = LatLng(45.64, 25.60),
            primaryType = "night_club"
        )
        val differentType = first.copy(primaryType = "bar")
        val differentLocation = first.copy(latLng = LatLng(45.65, 25.61))

        assertEquals(first, identical)
        assertEquals(first.hashCode(), identical.hashCode())
        assertNotEquals(first, differentType)
        assertNotEquals(first, differentLocation)
    }
}