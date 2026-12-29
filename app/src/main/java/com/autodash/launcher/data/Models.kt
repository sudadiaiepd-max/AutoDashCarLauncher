package com.autodash.launcher.data

import android.graphics.drawable.Drawable
import org.osmdroid.util.GeoPoint

data class PlaceResult(
    val name: String,
    val address: String,
    val lat: Double,
    val lon: Double,
    val distanceMeters: Double? = null
)

data class SavedPlace(
    val label: String,
    val lat: Double,
    val lon: Double
)

enum class ManeuverDirection {
    STRAIGHT,
    LEFT,
    RIGHT,
    UTURN,
    ARRIVE
}

data class NavStep(
    val instruction: String,
    val roadName: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val maneuverPoint: GeoPoint,
    val direction: ManeuverDirection
)

data class NavRoute(
    val destinationName: String,
    val destinationPoint: GeoPoint,
    val polylinePoints: List<GeoPoint>,
    val steps: List<NavStep>,
    val totalDistanceMeters: Double,
    val totalDurationSeconds: Double
)

data class AppEntry(
    val label: String,
    val packageName: String,
    val icon: Drawable
)
