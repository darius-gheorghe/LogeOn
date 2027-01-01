package com.sapphyx.logeon.test.viewModelImpl.home

import app.cash.turbine.test
import com.google.android.gms.maps.model.LatLng
import com.sapphyx.logeon.data.model.NightLifeVenue
import com.sapphyx.logeon.data.repository.NightLifeRepository
import com.sapphyx.logeon.data.repository.NightLifeVenuesResponse
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenAction
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenInteractor
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenResult
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeScreenInteractorTest {

    private val nightlifeRepository: NightLifeRepository = mockk()
    private val interactor = HomeScreenInteractor(nightlifeRepository)

    @Test
    fun `initResults maps Loading and Success with shouldAnimateCamera true`() = runTest {
        val center = LatLng(45.6486, 25.6061)
        val venues = listOf(sampleVenue("p1", "Kruhnen Musik Halle"))
        every { nightlifeRepository.observeNearbyNightlifeFromUserLocation() } returns flowOf(
            NightLifeVenuesResponse.Loading,
            NightLifeVenuesResponse.Success(
                center = center,
                venues = venues,
                hasLocationPermission = true
            )
        )

        interactor.initResults().test {
            assertEquals(HomeScreenResult.Loading, awaitItem())
            assertEquals(
                HomeScreenResult.VenuesLoaded(
                    center = center,
                    venues = venues,
                    hasLocationPermission = true,
                    shouldAnimateCamera = true
                ),
                awaitItem()
            )
            awaitComplete()
        }
    }

    @Test
    fun `initResults maps Error response properly`() = runTest {
        val fallbackCenter = LatLng(45.6486, 25.6061)
        every { nightlifeRepository.observeNearbyNightlifeFromUserLocation() } returns flowOf(
            NightLifeVenuesResponse.Loading,
            NightLifeVenuesResponse.Error(
                message = "Network unavailable",
                center = fallbackCenter,
                hasLocationPermission = false
            )
        )

        interactor.initResults().test {
            assertEquals(HomeScreenResult.Loading, awaitItem())
            assertEquals(
                HomeScreenResult.Error(
                    message = "Network unavailable",
                    center = fallbackCenter,
                    hasLocationPermission = false
                ),
                awaitItem()
            )
            awaitComplete()
        }
    }

    @Test
    fun `LocationPermissionResult and RecenterOnUser map user location results with camera animation`() =
        runTest {
            val center = LatLng(45.6510, 25.6100)
            val venues = listOf(sampleVenue("p2", "Times Pub"))
            every { nightlifeRepository.observeNearbyNightlifeFromUserLocation() } returns flowOf(
                NightLifeVenuesResponse.Loading,
                NightLifeVenuesResponse.Success(
                    center = center,
                    venues = venues,
                    hasLocationPermission = true
                )
            )

            interactor.actionToResult(HomeScreenAction.LocationPermissionResult(granted = true))
                .test {
                    assertEquals(HomeScreenResult.Loading, awaitItem())
                    assertEquals(
                        HomeScreenResult.VenuesLoaded(
                            center = center,
                            venues = venues,
                            hasLocationPermission = true,
                            shouldAnimateCamera = true
                        ),
                        awaitItem()
                    )
                    awaitComplete()
                }

            interactor.actionToResult(HomeScreenAction.RecenterOnUser).test {
                assertEquals(HomeScreenResult.Loading, awaitItem())
                assertEquals(
                    HomeScreenResult.VenuesLoaded(
                        center = center,
                        venues = venues,
                        hasLocationPermission = true,
                        shouldAnimateCamera = true
                    ),
                    awaitItem()
                )
                awaitComplete()
            }

            verify(exactly = 2) { nightlifeRepository.observeNearbyNightlifeFromUserLocation() }
        }

    @Test
    fun `SearchArea queries observeNearbyNightlifeAt with shouldAnimateCamera false`() = runTest {
        val searchCenter = LatLng(44.4268, 26.1025)
        val venues = listOf(sampleVenue("p3", "Control Club"))
        every { nightlifeRepository.observeNearbyNightlifeAt(center = searchCenter) } returns flowOf(
            NightLifeVenuesResponse.Loading,
            NightLifeVenuesResponse.Success(
                center = searchCenter,
                venues = venues,
                hasLocationPermission = false
            )
        )

        interactor.actionToResult(HomeScreenAction.SearchArea(searchCenter)).test {
            assertEquals(HomeScreenResult.Loading, awaitItem())
            assertEquals(
                HomeScreenResult.VenuesLoaded(
                    center = searchCenter,
                    venues = venues,
                    hasLocationPermission = false,
                    shouldAnimateCamera = false
                ),
                awaitItem()
            )
            awaitComplete()
        }

        verify(exactly = 1) { nightlifeRepository.observeNearbyNightlifeAt(center = searchCenter) }
    }

    @Test
    fun `SelectVenue and DismissVenueSheet emit VenueSelected results`() = runTest {
        val venue = sampleVenue("p4", "Deane's Irish Pub")

        interactor.actionToResult(HomeScreenAction.SelectVenue(venue)).test {
            assertEquals(HomeScreenResult.VenueSelected(venue), awaitItem())
            awaitComplete()
        }

        interactor.actionToResult(HomeScreenAction.DismissVenueSheet).test {
            assertEquals(HomeScreenResult.VenueSelected(null), awaitItem())
            awaitComplete()
        }
    }

    private fun sampleVenue(placeId: String, name: String) = NightLifeVenue(
        placeId = placeId,
        name = name,
        address = "Brașov, Romania",
        latLng = LatLng(45.6486, 25.6061),
        primaryType = "night_club"
    )
}