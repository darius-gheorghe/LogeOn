package com.sapphyx.logeon.viewModelImpl.home

import com.sapphyx.logeon.data.repository.NightLifeRepository
import com.sapphyx.logeon.data.repository.NightLifeVenuesResponse
import com.sapphyx.logeon.viewModel.BaseInteractor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class HomeScreenInteractor @Inject constructor(
    private val nightlifeRepository: NightLifeRepository
) : BaseInteractor<HomeScreenAction, HomeScreenResult> {

    override fun initResults(): Flow<HomeScreenResult> =
        nightlifeRepository
            .observeNearbyNightlifeFromUserLocation()
            .mapToHomeScreenResult(shouldAnimateCamera = true)

    override fun actionToResult(action: HomeScreenAction): Flow<HomeScreenResult> =
        when (action) {
            is HomeScreenAction.LocationPermissionResult ->
                nightlifeRepository
                    .observeNearbyNightlifeFromUserLocation()
                    .mapToHomeScreenResult(shouldAnimateCamera = true)

            is HomeScreenAction.RecenterOnUser ->
                nightlifeRepository
                    .observeNearbyNightlifeFromUserLocation()
                    .mapToHomeScreenResult(shouldAnimateCamera = true)

            is HomeScreenAction.SearchArea ->
                nightlifeRepository
                    .observeNearbyNightlifeAt(center = action.center)
                    .mapToHomeScreenResult(shouldAnimateCamera = false)

            is HomeScreenAction.SelectVenue ->
                flowOf(HomeScreenResult.VenueSelected(action.venue))

            is HomeScreenAction.DismissVenueSheet ->
                flowOf(HomeScreenResult.VenueSelected(null))
        }

    private fun Flow<NightLifeVenuesResponse>.mapToHomeScreenResult(
        shouldAnimateCamera: Boolean
    ): Flow<HomeScreenResult> = map { response ->
        when (response) {
            is NightLifeVenuesResponse.Loading -> HomeScreenResult.Loading
            is NightLifeVenuesResponse.Success -> HomeScreenResult.VenuesLoaded(
                center = response.center,
                venues = response.venues,
                hasLocationPermission = response.hasLocationPermission,
                shouldAnimateCamera = shouldAnimateCamera
            )

            is NightLifeVenuesResponse.Error -> HomeScreenResult.Error(
                message = response.message,
                center = response.center,
                hasLocationPermission = response.hasLocationPermission
            )
        }
    }
}