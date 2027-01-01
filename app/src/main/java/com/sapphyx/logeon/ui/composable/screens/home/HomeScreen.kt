package com.sapphyx.logeon.ui.composable.screens.home

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocalBar
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Nightlife
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.maps.android.compose.*
import com.sapphyx.logeon.R
import com.sapphyx.logeon.data.model.NightLifeVenue
import com.sapphyx.logeon.ui.composable.baseScreen.BaseScreen
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenAction
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenEffect
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenState
import com.sapphyx.logeon.viewModelImpl.home.HomeScreenViewModel
import kotlinx.coroutines.flow.SharedFlow

private const val PRIMARY_TYPE_NIGHT_CLUB = "night_club"
private const val PRIMARY_TYPE_BAR = "bar"

object HomeScreen :
    BaseScreen<HomeScreenState, HomeScreenAction, HomeScreenEffect, HomeScreenViewModel>() {

    @Composable
    override fun Screen(
        state: HomeScreenState,
        effect: SharedFlow<HomeScreenEffect>,
        processUiAction: (action: HomeScreenAction) -> Unit
    ) {
        val permissionLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions()
        ) { permissions ->
            val granted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                    permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            processUiAction(HomeScreenAction.LocationPermissionResult(granted))
        }

        LaunchedEffect(Unit) {
            if (!state.hasLocationPermission) {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }

        val cameraPositionState = rememberCameraPositionState {
            position = CameraPosition.fromLatLngZoom(state.mapCenter, 14.5f)
        }

        LaunchedEffect(Unit) {
            effect.collect { homeEffect ->
                when (homeEffect) {
                    is HomeScreenEffect.AnimateCameraTo -> {
                        cameraPositionState.animate(
                            update = CameraUpdateFactory.newLatLngZoom(
                                homeEffect.target,
                                homeEffect.zoom
                            ),
                            durationMs = 700
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraPositionState,
                properties = MapProperties(
                    isMyLocationEnabled = state.hasLocationPermission
                ),
                uiSettings = MapUiSettings(
                    myLocationButtonEnabled = false,
                    zoomControlsEnabled = false
                ),
                onMapClick = {
                    if (state.selectedVenue != null) {
                        processUiAction(HomeScreenAction.DismissVenueSheet)
                    }
                }
            ) {
                state.venues.forEach { venue ->
                    val isSelected = state.selectedVenue?.placeId == venue.placeId
                    Marker(
                        state = rememberMarkerState(key = venue.placeId, position = venue.latLng),
                        title = venue.name,
                        snippet = venue.address,
                        icon = BitmapDescriptorFactory.defaultMarker(
                            if (isSelected) {
                                BitmapDescriptorFactory.HUE_ROSE
                            } else {
                                BitmapDescriptorFactory.HUE_VIOLET
                            }
                        ),
                        onClick = {
                            processUiAction(HomeScreenAction.SelectVenue(venue))
                            true
                        }
                    )
                }
            }

            // Top overlay: Active "Nightlife" category pill + "Search area" button
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = true,
                        onClick = {
                            processUiAction(
                                HomeScreenAction.SearchArea(cameraPositionState.position.target)
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(
                                    R.string.home_nightlife_chip_label,
                                    state.venues.size
                                ),
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Nightlife,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    )

                    FilledTonalButton(
                        onClick = {
                            processUiAction(
                                HomeScreenAction.SearchArea(cameraPositionState.position.target)
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.home_search_area),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                if (state.isLoading) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(3.dp)
                    )
                }

                state.errorMessage?.let { error ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Recenter on user FAB
            SmallFloatingActionButton(
                onClick = {
                    if (state.hasLocationPermission) {
                        processUiAction(HomeScreenAction.RecenterOnUser)
                    } else {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = 16.dp,
                        bottom = if (state.selectedVenue != null) 168.dp else 24.dp
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.MyLocation,
                    contentDescription = stringResource(R.string.home_center_on_location_cd)
                )
            }
            // Selected Venue Bottom Preview Card (ready for Club Shorts, Trending & Schedule Night Out)
            state.selectedVenue?.let { venue ->
                VenuePreviewCard(
                    venue = venue,
                    onDismiss = { processUiAction(HomeScreenAction.DismissVenueSheet) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                )
            }
        }
    }

    @Composable
    private fun VenuePreviewCard(
        venue: NightLifeVenue,
        onDismiss: () -> Unit,
        modifier: Modifier = Modifier
    ) {
        val venueCategoryLabel = when (venue.primaryType) {
            PRIMARY_TYPE_NIGHT_CLUB -> stringResource(R.string.home_venue_category_night_club)
            PRIMARY_TYPE_BAR -> stringResource(R.string.home_venue_category_bar)
            else -> stringResource(R.string.home_venue_category_default)
        }
        Card(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = venue.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (venue.address.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = venue.address,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.home_close_venue_preview_cd)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                AssistChip(
                    onClick = {},
                    leadingIcon = {
                        Icon(
                            imageVector = if (venue.primaryType == PRIMARY_TYPE_NIGHT_CLUB) {
                                Icons.Default.Nightlife
                            } else {
                                Icons.Default.LocalBar
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = venueCategoryLabel,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                )
            }
        }
    }
}