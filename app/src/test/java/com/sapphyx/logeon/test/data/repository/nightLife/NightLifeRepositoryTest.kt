package com.sapphyx.logeon.test.data.repository.nightLife

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import androidx.core.content.ContextCompat
import app.cash.turbine.test
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.tasks.Tasks
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.net.PlacesClient
import com.google.android.libraries.places.api.net.SearchNearbyResponse
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.sapphyx.logeon.data.model.NightLifeVenue
import com.sapphyx.logeon.data.repository.NightLifeRepository
import com.sapphyx.logeon.data.repository.NightLifeVenuesResponse
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class NightLifeRepositoryTest {

    private lateinit var context: Context
    private lateinit var firestore: FirebaseFirestore
    private lateinit var cacheCollection: CollectionReference
    private lateinit var cellDocRef: DocumentReference
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var placesClient: PlacesClient
    private lateinit var repository: NightLifeRepository

    private var fakeNowMs = 1_700_000_000_000L

    @Before
    fun setUp() {
        mockkStatic(ContextCompat::class)
        mockkStatic(LocationServices::class)
        mockkStatic(Places::class)

        context = mockk(relaxed = true)
        firestore = mockk(relaxed = true)
        cacheCollection = mockk(relaxed = true)
        cellDocRef = mockk(relaxed = true)
        fusedLocationClient = mockk(relaxed = true)
        placesClient = mockk(relaxed = true)

        every { firestore.collection("nightlife_cache") } returns cacheCollection
        every { cacheCollection.document(any()) } returns cellDocRef
        every { LocationServices.getFusedLocationProviderClient(context) } returns fusedLocationClient
        every { Places.createClient(context) } returns placesClient

        repository = NightLifeRepository(
            context = context,
            firestore = firestore
        ).apply {
            currentTimeMillisProvider = { fakeNowMs }
        }
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `toGeoCellId buckets nearby coordinates into identical cell id`() {
        val first = LatLng(45.6486, 25.6061)
        val nearby = LatLng(45.6491, 25.6058)
        val farther = LatLng(45.6610, 25.6210)

        assertEquals("4565_2561", repository.toGeoCellId(first))
        assertEquals("4565_2561", repository.toGeoCellId(nearby))
        assertEquals("4566_2562", repository.toGeoCellId(farther))
    }

    @Test
    fun `seedVenue, getCachedVenue, and clearNightlifeCaches manage snapshot cache properly`() {
        val venue = sampleVenue("place_1", "Club Times")
        val duplicateWithNewName = sampleVenue("place_1", "Updated Name")

        assertNull(repository.getCachedVenue(""))
        assertNull(repository.getCachedVenue("place_1"))

        repository.seedVenue(sampleVenue("", "Ignored Blank ID"))
        assertNull(repository.getCachedVenue(""))

        repository.seedVenue(venue)
        assertEquals(venue, repository.getCachedVenue("place_1"))

        // seedVenue does not overwrite an already cached entry
        repository.seedVenue(duplicateWithNewName)
        assertEquals("Club Times", repository.getCachedVenue("place_1")?.name)

        repository.clearNightlifeCaches()
        assertNull(repository.getCachedVenue("place_1"))
    }

    @Test
    fun `getCurrentOrFallbackLocation returns DEFAULT_CENTER and false when permission denied`() =
        runTest {
            setLocationPermissions(fineGranted = false, coarseGranted = false)

            val (center, hasPermission) = repository.getCurrentOrFallbackLocation()

            assertFalse(repository.hasLocationPermission())
            assertFalse(hasPermission)
            assertEquals(NightLifeRepository.DEFAULT_CENTER, center)
            verify(exactly = 0) { fusedLocationClient.lastLocation }
        }

    @Test
    fun `getCurrentOrFallbackLocation returns lastLocation when permission granted`() = runTest {
        setLocationPermissions(fineGranted = true, coarseGranted = false)
        val mockLocation = mockk<Location> {
            every { latitude } returns 45.6512
            every { longitude } returns 25.6104
        }
        every { fusedLocationClient.lastLocation } returns Tasks.forResult(mockLocation)

        val (center, hasPermission) = repository.getCurrentOrFallbackLocation()

        assertTrue(hasPermission)
        assertEquals(LatLng(45.6512, 25.6104), center)
    }

    @Test
    fun `getCurrentOrFallbackLocation falls back to getCurrentLocation when lastLocation is null`() =
        runTest {
            setLocationPermissions(fineGranted = false, coarseGranted = true)
            val freshLocation = mockk<Location> {
                every { latitude } returns 44.4268
                every { longitude } returns 26.1025
            }
            every { fusedLocationClient.lastLocation } returns Tasks.forResult(null)
            every {
                fusedLocationClient.getCurrentLocation(any<Int>(), any())
            } returns Tasks.forResult(freshLocation)

            val (center, hasPermission) = repository.getCurrentOrFallbackLocation()

            assertTrue(hasPermission)
            assertEquals(LatLng(44.4268, 26.1025), center)
        }

    @Test
    fun `getNearbyNightlife serves Tier 1 memory cache within TTL without hitting Firestore or Places`() =
        runTest {
            val center = LatLng(45.6486, 25.6061)
            val snapshot = buildFirestoreCacheSnapshot(
                cachedAtMillis = fakeNowMs,
                venues = listOf(sampleVenue("p1", "Kruhnen Musik Halle"))
            )
            every { cellDocRef.get() } returns Tasks.forResult(snapshot)

            // First call populates Tier 1 memory cache from Tier 2 Firestore
            val firstResult = repository.getNearbyNightlife(center)
            assertEquals(1, firstResult.size)

            // Advance 29 minutes (still within 30-min memory TTL)
            fakeNowMs += TimeUnit.MINUTES.toMillis(29)
            val secondResult = repository.getNearbyNightlife(center)

            assertEquals(firstResult, secondResult)
            verify(exactly = 1) { cellDocRef.get() }
            verify(exactly = 0) { placesClient.searchNearby(any()) }
        }

    @Test
    fun `getNearbyNightlife falls back to Tier 2 Firestore when Tier 1 memory TTL expires`() =
        runTest {
            val center = LatLng(45.6486, 25.6061)
            val initialSnapshot = buildFirestoreCacheSnapshot(
                cachedAtMillis = fakeNowMs,
                venues = listOf(sampleVenue("p1", "Venue A"))
            )
            every { cellDocRef.get() } returns Tasks.forResult(initialSnapshot)

            repository.getNearbyNightlife(center)

            // Expire Tier 1 (31 mins), while Tier 2 Firestore (14 days) is still fresh
            fakeNowMs += TimeUnit.MINUTES.toMillis(31)
            val refreshedSnapshot = buildFirestoreCacheSnapshot(
                cachedAtMillis = fakeNowMs,
                venues = listOf(sampleVenue("p1", "Venue A"), sampleVenue("p2", "Venue B"))
            )
            every { cellDocRef.get() } returns Tasks.forResult(refreshedSnapshot)

            val result = repository.getNearbyNightlife(center)

            assertEquals(2, result.size)
            assertNotNull(repository.getCachedVenue("p2"))
            verify(exactly = 2) { cellDocRef.get() }
            verify(exactly = 0) { placesClient.searchNearby(any()) }
        }

    @Test
    fun `getNearbyNightlife queries Tier 3 Google Places Pro when Firestore is stale and writes cache`() =
        runTest {
            val center = LatLng(45.6486, 25.6061)
            val staleTimestamp = fakeNowMs - TimeUnit.DAYS.toMillis(15)
            val staleSnapshot = buildFirestoreCacheSnapshot(
                cachedAtMillis = staleTimestamp,
                venues = listOf(sampleVenue("old_1", "Old Club"))
            )
            every { cellDocRef.get() } returns Tasks.forResult(staleSnapshot)

            val payloadSlot = slot<Map<String, Any>>()
            every { cellDocRef.set(capture(payloadSlot)) } returns Tasks.forResult(null)

            val validPlace = mockk<Place> {
                every { id } returns "pro_1"
                every { displayName } returns "Aftehours Club"
                every { formattedAddress } returns "Strada Lungă 5, Brașov"
                every { location } returns LatLng(45.6501, 25.6010)
                every { primaryType } returns "night_club"
            }
            val incompletePlace = mockk<Place> {
                every { id } returns "pro_missing_loc"
                every { displayName } returns "Incomplete Bar"
                every { location } returns null
            }
            val placesResponse = mockk<SearchNearbyResponse> {
                every { places } returns listOf(validPlace, incompletePlace)
            }
            every { placesClient.searchNearby(any()) } returns Tasks.forResult(placesResponse)
            val result = repository.getNearbyNightlife(center)
            assertEquals(1, result.size)
            assertEquals("pro_1", result.first().placeId)
            assertEquals("Aftehours Club", result.first().name)
            assertEquals("night_club", result.first().primaryType)
            assertEquals(result.first(), repository.getCachedVenue("pro_1"))
            verify(exactly = 1) { placesClient.searchNearby(any()) }
            verify(exactly = 1) { cellDocRef.set(any()) }
            assertEquals("4565_2561", payloadSlot.captured["cellId"])
            assertEquals(fakeNowMs, payloadSlot.captured["cachedAtMillis"])
        }

    @Test
    fun `getNearbyNightlife with forceRefresh bypasses caches and queries Places directly`() =
        runTest {
            val center = LatLng(45.6486, 25.6061)
            val cachedSnapshot = buildFirestoreCacheSnapshot(
                cachedAtMillis = fakeNowMs,
                venues = listOf(sampleVenue("cached_1", "Cached Club"))
            )
            every { cellDocRef.get() } returns Tasks.forResult(cachedSnapshot)
            every { cellDocRef.set(any()) } returns Tasks.forResult(null)

            // Populate Tier 1 cache
            assertEquals("cached_1", repository.getNearbyNightlife(center).first().placeId)

            val freshPlace = mockk<Place> {
                every { id } returns "fresh_1"
                every { displayName } returns "Fresh Club"
                every { formattedAddress } returns "Center"
                every { location } returns center
                every { primaryType } returns "bar"
            }
            val placesResponse = mockk<SearchNearbyResponse> {
                every { places } returns listOf(freshPlace)
            }
            every { placesClient.searchNearby(any()) } returns Tasks.forResult(placesResponse)

            val refreshed = repository.getNearbyNightlife(center, forceRefresh = true)

            assertEquals(1, refreshed.size)
            assertEquals("fresh_1", refreshed.first().placeId)
            // Firestore read was only called once (before forceRefresh)
            verify(exactly = 1) { cellDocRef.get() }
            verify(exactly = 1) { placesClient.searchNearby(any()) }
        }

    @Test
    fun `observeNearbyNightlifeFromUserLocation emits Loading then Success`() = runTest {
        setLocationPermissions(fineGranted = false, coarseGranted = false)
        val venues = listOf(sampleVenue("p1", "Times Pub"))
        val snapshot = buildFirestoreCacheSnapshot(cachedAtMillis = fakeNowMs, venues = venues)
        every { cellDocRef.get() } returns Tasks.forResult(snapshot)
        repository.observeNearbyNightlifeFromUserLocation().test {
            assertEquals(NightLifeVenuesResponse.Loading, awaitItem())
            val success = awaitItem() as NightLifeVenuesResponse.Success
            assertEquals(NightLifeRepository.DEFAULT_CENTER, success.center)
            assertEquals(venues, success.venues)
            assertFalse(success.hasLocationPermission)
            awaitComplete()
        }
    }

    @Test
    fun `observeNearbyNightlifeAt emits Loading then Error when Places fails`() = runTest {
        setLocationPermissions(fineGranted = true, coarseGranted = true)
        val target = LatLng(45.6500, 25.6100)
        val missingSnapshot = mockk<DocumentSnapshot> {
            every { exists() } returns false
        }
        every { cellDocRef.get() } returns Tasks.forResult(missingSnapshot)
        every { placesClient.searchNearby(any()) } returns Tasks.forException(
            RuntimeException("Places quota exceeded")
        )

        repository.observeNearbyNightlifeAt(center = target).test {
            assertEquals(NightLifeVenuesResponse.Loading, awaitItem())
            val error = awaitItem() as NightLifeVenuesResponse.Error
            assertEquals("Places quota exceeded", error.message)
            assertEquals(target, error.center)
            assertTrue(error.hasLocationPermission)
            awaitComplete()
        }
    }

    private fun setLocationPermissions(fineGranted: Boolean, coarseGranted: Boolean) {
        every {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        } returns if (fineGranted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        every {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        } returns if (coarseGranted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    private fun sampleVenue(placeId: String, name: String) = NightLifeVenue(
        placeId = placeId,
        name = name,
        address = "Brașov, Romania",
        latLng = LatLng(45.6486, 25.6061),
        primaryType = "night_club"
    )

    private fun buildFirestoreCacheSnapshot(
        cachedAtMillis: Long,
        venues: List<NightLifeVenue>
    ): DocumentSnapshot {
        val rawVenues: List<Map<String, Any?>> = venues.map { v ->
            mapOf(
                "placeId" to v.placeId,
                "name" to v.name,
                "address" to v.address,
                "lat" to v.latLng.latitude,
                "lng" to v.latLng.longitude,
                "primaryType" to v.primaryType
            )
        }
        val snapshot = mockk<DocumentSnapshot>()
        every { snapshot.exists() } returns true
        every { snapshot.getLong("cachedAtMillis") } returns cachedAtMillis
        every { snapshot.get("venues") } returns rawVenues
        return snapshot
    }
}