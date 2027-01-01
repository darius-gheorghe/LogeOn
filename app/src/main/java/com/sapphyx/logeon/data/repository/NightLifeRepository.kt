package com.sapphyx.logeon.data.repository

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.CircularBounds
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.net.PlacesClient
import com.google.android.libraries.places.api.net.SearchNearbyRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.sapphyx.logeon.data.model.NightLifeVenue
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton
class NightLifeRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val firestore: FirebaseFirestore
) {

    internal var currentTimeMillisProvider: () -> Long = System::currentTimeMillis

    private val fusedLocationClient: FusedLocationProviderClient by lazy {
        LocationServices.getFusedLocationProviderClient(context)
    }

    private val placesClient: PlacesClient by lazy {
        Places.createClient(context)
    }

    private data class CachedCellEntry(
        val timestampMs: Long,
        val venues: List<NightLifeVenue>
    )

    // Tier 1: Bounded LRU in-memory geo-cell cache
    private val cellVenuesCache: MutableMap<String, CachedCellEntry> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, CachedCellEntry>(
                MAX_CELL_CACHE_ENTRIES,
                LOAD_FACTOR,
                true
            ) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, CachedCellEntry>?
                ): Boolean = size > MAX_CELL_CACHE_ENTRIES
            }
        )

    // Bounded LRU snapshot cache keyed by placeId for O(1) lookup across Club Shorts & Night Out screens
    private val venueSnapshotCache: MutableMap<String, NightLifeVenue> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, NightLifeVenue>(
                MAX_VENUE_SNAPSHOT_CACHE,
                LOAD_FACTOR,
                true
            ) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, NightLifeVenue>?
                ): Boolean = size > MAX_VENUE_SNAPSHOT_CACHE
            }
        )

    // Deduplicates concurrent network fetches for the exact same geo-cell
    private val cellMutexes = ConcurrentHashMap<String, Mutex>()

    fun getCachedVenue(placeId: String): NightLifeVenue? {
        if (placeId.isBlank()) return null
        return venueSnapshotCache[placeId]
    }

    fun seedVenue(venue: NightLifeVenue) {
        if (venue.placeId.isBlank() || venueSnapshotCache.containsKey(venue.placeId)) return
        venueSnapshotCache.putIfAbsent(venue.placeId, venue)
    }

    fun clearNightlifeCaches() {
        cellVenuesCache.clear()
        venueSnapshotCache.clear()
        cellMutexes.clear()
    }

    fun hasLocationPermission(): Boolean {
        val fineGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fineGranted || coarseGranted
    }

    @SuppressLint("MissingPermission")
    suspend fun getCurrentOrFallbackLocation(): Pair<LatLng, Boolean> =
        withContext(Dispatchers.IO) {
            val permitted = hasLocationPermission()
            if (!permitted) {
                return@withContext DEFAULT_CENTER to false
            }
            val location = try {
                fusedLocationClient.lastLocation.await()
                    ?: fusedLocationClient.getCurrentLocation(
                        Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                        CancellationTokenSource().token
                    ).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, LOG_LOCATION_ERROR, e)
                null
            }

            val latLng = location?.let { LatLng(it.latitude, it.longitude) } ?: DEFAULT_CENTER
            latLng to true
        }

    fun observeNearbyNightlifeFromUserLocation(
        radiusMeters: Double = DEFAULT_SEARCH_RADIUS_METERS,
        forceRefresh: Boolean = false
    ): Flow<NightlifeVenuesResponse> = flow {
        emit(NightlifeVenuesResponse.Loading)
        val (center, hasPermission) = getCurrentOrFallbackLocation()
        try {
            val venues = getNearbyNightlife(
                center = center,
                radiusMeters = radiusMeters,
                forceRefresh = forceRefresh
            )
            emit(
                NightlifeVenuesResponse.Success(
                    center = center,
                    venues = venues,
                    hasLocationPermission = hasPermission
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_FETCH_NIGHTLIFE_ERROR, e)
            emit(
                NightlifeVenuesResponse.Error(
                    message = e.message ?: DEFAULT_NIGHTLIFE_ERROR,
                    center = center,
                    hasLocationPermission = hasPermission
                )
            )
        }
    }

    fun observeNearbyNightlifeAt(
        center: LatLng,
        radiusMeters: Double = DEFAULT_SEARCH_RADIUS_METERS,
        forceRefresh: Boolean = false
    ): Flow<NightlifeVenuesResponse> = flow {
        emit(NightlifeVenuesResponse.Loading)
        val hasPermission = hasLocationPermission()
        try {
            val venues = getNearbyNightlife(
                center = center,
                radiusMeters = radiusMeters,
                forceRefresh = forceRefresh
            )
            emit(
                NightlifeVenuesResponse.Success(
                    center = center,
                    venues = venues,
                    hasLocationPermission = hasPermission
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_FETCH_NIGHTLIFE_ERROR, e)
            emit(
                NightlifeVenuesResponse.Error(
                    message = e.message ?: DEFAULT_NIGHTLIFE_ERROR,
                    center = center,
                    hasLocationPermission = hasPermission
                )
            )
        }
    }

    suspend fun getNearbyNightlife(
        center: LatLng,
        radiusMeters: Double = DEFAULT_SEARCH_RADIUS_METERS,
        forceRefresh: Boolean = false
    ): List<NightLifeVenue> = withContext(Dispatchers.IO) {
        val cellId = toGeoCellId(center)
        val now = currentTimeMillisProvider()

        if (!forceRefresh) {
            val memoryCached = cellVenuesCache[cellId]
            if (memoryCached != null && (now - memoryCached.timestampMs) < MEMORY_CACHE_TTL_MS) {
                return@withContext memoryCached.venues
            }
        }

        val mutex = cellMutexes.computeIfAbsent(cellId) { Mutex() }
        mutex.withLock {
            // Re-check memory cache in case another caller just populated it while waiting on the lock
            if (!forceRefresh) {
                val memoryCached = cellVenuesCache[cellId]
                if (memoryCached != null && (now - memoryCached.timestampMs) < MEMORY_CACHE_TTL_MS) {
                    return@withContext memoryCached.venues
                }

                val firestoreVenues = readFirestoreCellCache(cellId, now)
                if (firestoreVenues != null) {
                    cacheVenuesLocally(cellId, firestoreVenues, now)
                    return@withContext firestoreVenues
                }
            }

            val freshVenues = queryGooglePlacesProTier(
                center = cellCenterFromId(cellId),
                radiusMeters = radiusMeters
            )
            cacheVenuesLocally(cellId, freshVenues, now)
            writeFirestoreCellCache(cellId, freshVenues, now)
            return@withContext freshVenues
        }
    }

    private fun cacheVenuesLocally(
        cellId: String,
        venues: List<NightLifeVenue>,
        timestampMs: Long
    ) {
        cellVenuesCache[cellId] = CachedCellEntry(timestampMs = timestampMs, venues = venues)
        for (venue in venues) {
            if (venue.placeId.isNotBlank()) {
                venueSnapshotCache[venue.placeId] = venue
            }
        }
    }

    private suspend fun readFirestoreCellCache(
        cellId: String,
        nowMillis: Long
    ): List<NightLifeVenue>? {
        val snapshot = try {
            firestore.collection(NIGHTLIFE_CACHE_COLLECTION)
                .document(cellId)
                .get()
                .await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_READ_CACHE_ERROR, e)
            return null
        }
        if (!snapshot.exists()) return null
        val cachedAtMillis = snapshot.getLong(FIELD_CACHED_AT_MILLIS) ?: return null
        if ((nowMillis - cachedAtMillis) >= FIRESTORE_CACHE_TTL_MS) return null
        @Suppress("UNCHECKED_CAST")
        val rawList = snapshot.get(FIELD_VENUES) as? List<Map<String, Any?>> ?: return null
        return rawList.mapNotNull { item ->
            val placeId = item[FIELD_PLACE_ID] as? String ?: return@mapNotNull null
            val name = item[FIELD_NAME] as? String ?: return@mapNotNull null
            val lat = (item[FIELD_LAT] as? Number)?.toDouble() ?: return@mapNotNull null
            val lng = (item[FIELD_LNG] as? Number)?.toDouble() ?: return@mapNotNull null
            NightLifeVenue(
                placeId = placeId,
                name = name,
                address = (item[FIELD_ADDRESS] as? String).orEmpty(),
                latLng = LatLng(lat, lng),
                primaryType = item[FIELD_PRIMARY_TYPE] as? String
            )
        }
    }

    private suspend fun writeFirestoreCellCache(
        cellId: String,
        venues: List<NightLifeVenue>,
        nowMillis: Long
    ) {
        val serializedVenues = venues.map { venue ->
            mapOf(
                FIELD_PLACE_ID to venue.placeId,
                FIELD_NAME to venue.name,
                FIELD_ADDRESS to venue.address,
                FIELD_LAT to venue.latLng.latitude,
                FIELD_LNG to venue.latLng.longitude,
                FIELD_PRIMARY_TYPE to venue.primaryType
            )
        }
        val payload = mapOf(
            FIELD_CELL_ID to cellId,
            FIELD_CACHED_AT_MILLIS to nowMillis,
            FIELD_VENUES to serializedVenues
        )
        try {
            firestore.collection(NIGHTLIFE_CACHE_COLLECTION)
                .document(cellId)
                .set(payload)
                .await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, LOG_WRITE_CACHE_ERROR, e)
        }
    }

    private suspend fun queryGooglePlacesProTier(
        center: LatLng,
        radiusMeters: Double
    ): List<NightLifeVenue> {
        val proPlaceFields = listOf(
            Place.Field.ID,
            Place.Field.DISPLAY_NAME,
            Place.Field.FORMATTED_ADDRESS,
            Place.Field.LOCATION,
            Place.Field.PRIMARY_TYPE
        )
        val circle = CircularBounds.newInstance(center, radiusMeters)
        val request = SearchNearbyRequest.builder(circle, proPlaceFields)
            .setIncludedTypes(NIGHTLIFE_PLACE_TYPES)
            .setMaxResultCount(MAX_PLACES_RESULT_COUNT)
            .build()
        val response = placesClient.searchNearby(request).await()
        return response.places.mapNotNull { place ->
            val id = place.id ?: return@mapNotNull null
            val name = place.displayName ?: return@mapNotNull null
            val location = place.location ?: return@mapNotNull null
            NightLifeVenue(
                placeId = id,
                name = name,
                address = place.formattedAddress.orEmpty(),
                latLng = location,
                primaryType = place.primaryType
            )
        }
    }

    fun toGeoCellId(latLng: LatLng): String {
        val latBucket = (latLng.latitude * GEO_GRID_SCALE).roundToInt()
        val lngBucket = (latLng.longitude * GEO_GRID_SCALE).roundToInt()
        return String.format(Locale.US, GEO_CELL_FORMAT, latBucket, lngBucket)
    }

    private fun cellCenterFromId(cellId: String): LatLng {
        val parts = cellId.split(GEO_CELL_SEPARATOR)
        val lat = (parts.getOrNull(0)?.toIntOrNull() ?: DEFAULT_LAT_BUCKET) / GEO_GRID_SCALE
        val lng = (parts.getOrNull(1)?.toIntOrNull() ?: DEFAULT_LNG_BUCKET) / GEO_GRID_SCALE
        return LatLng(lat, lng)
    }

    companion object {
        val DEFAULT_CENTER = LatLng(45.6486, 25.6061)
        const val DEFAULT_SEARCH_RADIUS_METERS = 2_500.0

        private const val LOG_TAG = "NightlifeRepository"
        private const val NIGHTLIFE_CACHE_COLLECTION = "nightlife_cache"
        private const val FIELD_CELL_ID = "cellId"
        private const val FIELD_CACHED_AT_MILLIS = "cachedAtMillis"
        private const val FIELD_VENUES = "venues"
        private const val FIELD_PLACE_ID = "placeId"
        private const val FIELD_NAME = "name"
        private const val FIELD_ADDRESS = "address"
        private const val FIELD_LAT = "lat"
        private const val FIELD_LNG = "lng"
        private const val FIELD_PRIMARY_TYPE = "primaryType"
        private const val DEFAULT_NIGHTLIFE_ERROR = "Failed to load nearby nightlife venues"
        private const val LOG_LOCATION_ERROR = "Error resolving current user location"
        private const val LOG_FETCH_NIGHTLIFE_ERROR = "Error fetching nearby nightlife venues"
        private const val LOG_READ_CACHE_ERROR = "Error reading nightlife cell cache"
        private const val LOG_WRITE_CACHE_ERROR = "Error writing nightlife cell cache"
        private const val MAX_CELL_CACHE_ENTRIES = 50
        private const val MAX_VENUE_SNAPSHOT_CACHE = 250
        private const val MAX_PLACES_RESULT_COUNT = 20
        private const val LOAD_FACTOR = 0.75f
        private const val GEO_GRID_SCALE = 100.0
        private const val GEO_CELL_FORMAT = "%d_%d"
        private const val GEO_CELL_SEPARATOR = "_"
        private const val DEFAULT_LAT_BUCKET = 4565
        private const val DEFAULT_LNG_BUCKET = 2561
        private val NIGHTLIFE_PLACE_TYPES = listOf("night_club", "bar")
        private val MEMORY_CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(30)
        private val FIRESTORE_CACHE_TTL_MS = TimeUnit.DAYS.toMillis(14)
    }
}

sealed interface NightlifeVenuesResponse {
    data object Loading : NightlifeVenuesResponse
    data class Success(
        val center: LatLng,
        val venues: List<NightLifeVenue>,
        val hasLocationPermission: Boolean
    ) : NightlifeVenuesResponse

    data class Error(
        val message: String,
        val center: LatLng,
        val hasLocationPermission: Boolean
    ) : NightlifeVenuesResponse
}