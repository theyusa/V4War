package io.nekohasekai.sagernet.tools.gps

data class FavoriteLocation(
    val id: String,
    val name: String,
    val group: String,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double = 18.0,
    val note: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class LocationHistoryEntry(
    val id: String,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val source: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class SavedRoute(
    val id: String,
    val name: String,
    val points: List<GpsPoint>,
    val loop: Boolean = false,
    val speedMultiplier: Float = 1f,
    val baseSpeedMps: Double = RouteSimulator.DEFAULT_BASE_SPEED_MPS,
    val waypointPauseSeconds: Double = 0.0,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class CityIndexEntry(
    val name: String,
    val country: String,
    val countryCode: String,
    val latitude: Double,
    val longitude: Double,
    val isCapital: Boolean = false,
)

data class GeoSearchResult(
    val displayName: String,
    val subtitle: String,
    val latitude: Double,
    val longitude: Double,
    val isOffline: Boolean,
)

data class VpnExitLocationResult(
    val ip: String,
    val city: String,
    val region: String,
    val country: String,
    val countryCode: String,
    val latitude: Double,
    val longitude: Double,
    val source: String,
)
