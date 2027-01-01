package com.sapphyx.logeon.test.viewModelImpl.home

import app.cash.turbine.test
import com.google.android.gms.maps.model.LatLng
import com.sapphyx.logeon.data.model.NightLifeVenue
import com.sapphyx.logeon.data.repository.NightLifeRepository
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenAction
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenEffect
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenInteractor
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenResult
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenViewModel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

class HomeScreenViewModelTest {

    @get:Rule
    val mainDispatcherRule = HomeMainDispatcherRule()

    private val interactor: HomeScreenInteractor = mockk()

    @Test
    fun `initial load populates venues, updates permission, and emits AnimateCameraTo`() = runTest {
        val initFlow = MutableSharedFlow<HomeScreenResult>()
        every { interactor.initResults() } returns initFlow

        val viewModel = HomeScreenViewModel(interactor)
        val userCenter = LatLng(45.6512, 25.6104)
        val venues = listOf(sampleVenue("p1", "Kruhnen Musik Halle"))

        viewModel.uiEffect.test {
            initFlow.emit(HomeScreenResult.Loading)
            assertTrue(viewModel.uiState.value.isLoading)
            assertNull(viewModel.uiState.value.errorMessage)

            initFlow.emit(
                HomeScreenResult.VenuesLoaded(
                    center = userCenter,
                    venues = venues,
                    hasLocationPermission = true,
                    shouldAnimateCamera = true
                )
            )

            val effect = awaitItem()
            assertEquals(
                HomeScreenEffect.AnimateCameraTo(target = userCenter, zoom = 14.5f),
                effect
            )
            cancelAndIgnoreRemainingEvents()
        }

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(userCenter, state.mapCenter)
        assertEquals(venues, state.venues)
        assertTrue(state.hasLocationPermission)
        assertNull(state.errorMessage)
    }

    @Test
    fun `SearchArea updates venues and mapCenter without emitting AnimateCameraTo`() = runTest {
        every { interactor.initResults() } returns flowOf()
        val searchCenter = LatLng(44.4268, 26.1025)
        val venues = listOf(sampleVenue("p2", "Control Club"))
        every {
            interactor.actionToResult(HomeScreenAction.SearchArea(searchCenter))
        } returns flowOf(
            HomeScreenResult.Loading,
            HomeScreenResult.VenuesLoaded(
                center = searchCenter,
                venues = venues,
                hasLocationPermission = false,
                shouldAnimateCamera = false
            )
        )

        val viewModel = HomeScreenViewModel(interactor)

        viewModel.uiEffect.test {
            viewModel.processUiAction(HomeScreenAction.SearchArea(searchCenter))
            expectNoEvents()
        }

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(searchCenter, state.mapCenter)
        assertEquals(venues, state.venues)
        assertFalse(state.hasLocationPermission)
        assertNull(state.errorMessage)
    }

    @Test
    fun `Error result stops loading and exposes errorMessage`() = runTest {
        every { interactor.initResults() } returns flowOf(
            HomeScreenResult.Loading,
            HomeScreenResult.Error(
                message = "Unable to load venues",
                center = NightLifeRepository.DEFAULT_CENTER,
                hasLocationPermission = false
            )
        )

        val viewModel = HomeScreenViewModel(interactor)

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals("Unable to load venues", state.errorMessage)
        assertEquals(NightLifeRepository.DEFAULT_CENTER, state.mapCenter)
        assertFalse(state.hasLocationPermission)
    }

    @Test
    fun `SelectVenue and DismissVenueSheet update selectedVenue in state`() = runTest {
        every { interactor.initResults() } returns flowOf()
        val venue = sampleVenue("p3", "Deane's Irish Pub")
        every {
            interactor.actionToResult(HomeScreenAction.SelectVenue(venue))
        } returns flowOf(HomeScreenResult.VenueSelected(venue))
        every {
            interactor.actionToResult(HomeScreenAction.DismissVenueSheet)
        } returns flowOf(HomeScreenResult.VenueSelected(null))

        val viewModel = HomeScreenViewModel(interactor)
        assertNull(viewModel.uiState.value.selectedVenue)

        viewModel.processUiAction(HomeScreenAction.SelectVenue(venue))
        assertEquals(venue, viewModel.uiState.value.selectedVenue)

        viewModel.processUiAction(HomeScreenAction.DismissVenueSheet)
        assertNull(viewModel.uiState.value.selectedVenue)
    }

    private fun sampleVenue(placeId: String, name: String) = NightLifeVenue(
        placeId = placeId,
        name = name,
        address = "Brașov, Romania",
        latLng = LatLng(45.6486, 25.6061),
        primaryType = "night_club"
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class HomeMainDispatcherRule(
    private val testDispatcher: TestDispatcher = UnconfinedTestDispatcher()
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(testDispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}