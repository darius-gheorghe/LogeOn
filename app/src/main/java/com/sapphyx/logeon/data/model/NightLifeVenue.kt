package com.sapphyx.logeon.data.model

import com.google.android.gms.maps.model.LatLng

data class NightLifeVenue(
    val placeId: String,
    val name: String,
    val address: String,
    val latLng: LatLng,
    val primaryType: String?
)