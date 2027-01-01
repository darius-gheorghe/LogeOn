package com.sapphyx.logeon.viewModelImpl.home

import com.google.android.gms.maps.model.LatLng
import com.sapphyx.logeon.data.model.NightLifeVenue
import com.sapphyx.logeon.data.repository.NightLifeRepository
import com.sapphyx.logeon.viewModel.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class HomeScreenViewModel @Inject constructor(
    interactor: HomeScreenInteractor
) : BaseViewModel<HomeScreenState, HomeScreenAction, HomeScreenEffect, HomeScreenResult>(
    interactor = interactor,
    initialUiState = HomeScreenState()
) {

    override suspend fun handleResult(
        previousState: HomeScreenState,
        result: HomeScreenResult
    ): HomeScreenState {
        return when (result) {
            is HomeScreenResult.Loading -> previousState.copy(
                isLoading = true,
                errorMessage = null
            )

            is HomeScreenResult.VenuesLoaded -> {
                if (result.shouldAnimateCamera) {
                    emitEffect(HomeScreenEffect.AnimateCameraTo(result.center))
                }
                previousState.copy(
                    isLoading = false,
                    mapCenter = result.center,
                    venues = result.venues,
                    hasLocationPermission = result.hasLocationPermission,
                    errorMessage = null
                )
            }

            is HomeScreenResult.Error -> previousState.copy(
                isLoading = false,
                mapCenter = result.center,
                hasLocationPermission = result.hasLocationPermission,
                errorMessage = result.message
            )

            is HomeScreenResult.VenueSelected -> previousState.copy(
                selectedVenue = result.venue
            )
        }
    }
}

data class HomeScreenState(
    val isLoading: Boolean = true,
    val mapCenter: LatLng = NightLifeRepository.DEFAULT_CENTER,
    val venues: List<NightLifeVenue> = emptyList(),
    val selectedVenue: NightLifeVenue? = null,
    val hasLocationPermission: Boolean = false,
    val errorMessage: String? = null
)

sealed interface HomeScreenAction {
    data class LocationPermissionResult(val granted: Boolean) : HomeScreenAction
    data object RecenterOnUser : HomeScreenAction
    data class SearchArea(val center: LatLng) : HomeScreenAction
    data class SelectVenue(val venue: NightLifeVenue) : HomeScreenAction
    data object DismissVenueSheet : HomeScreenAction
}

sealed interface HomeScreenEffect {
    data class AnimateCameraTo(val target: LatLng, val zoom: Float = 14.5f) : HomeScreenEffect
}

sealed interface HomeScreenResult {
    data object Loading : HomeScreenResult
    data class VenuesLoaded(
        val center: LatLng,
        val venues: List<NightLifeVenue>,
        val hasLocationPermission: Boolean,
        val shouldAnimateCamera: Boolean
    ) : HomeScreenResult

    data class Error(
        val message: String,
        val center: LatLng,
        val hasLocationPermission: Boolean
    ) : HomeScreenResult

    data class VenueSelected(val venue: NightLifeVenue?) : HomeScreenResult
}