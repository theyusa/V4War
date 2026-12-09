package io.nekohasekai.sagernet.tools.gps

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Persistent storage for GPS Locator favorites (with groups), location history,
 * saved routes, and active pin/simulation preferences.
 */
class GpsRepository(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "gps_locator_store"
        private const val KEY_FAVORITES = "favorites_v1"
        private const val KEY_HISTORY = "history_v1"
        private const val KEY_ROUTES = "routes_v1"
        private const val KEY_LAST_LAT = "last_lat"
        private const val KEY_LAST_LON = "last_lon"
        private const val KEY_LAST_ALT = "last_alt"
        private const val KEY_LAST_LABEL = "last_label"
        private const val KEY_JOYSTICK_STEP_METERS = "joystick_step_m"
        private const val KEY_JITTER_ENABLED = "jitter_enabled"
        private const val KEY_NIGHT_MAP = "night_map_filter"
        private const val MAX_HISTORY = 80

        val DEFAULT_GROUPS = listOf("Default", "VPN Exits", "Work", "Travel")
        private const val DEFAULT_LAT = 41.0082
        private const val DEFAULT_LON = 28.9784
        private const val DEFAULT_ALT = 32.0
    }

    fun getLastPin(): GpsPoint {
        val lat = prefs.getString(KEY_LAST_LAT, null)?.toDoubleOrNull() ?: DEFAULT_LAT
        val lon = prefs.getString(KEY_LAST_LON, null)?.toDoubleOrNull() ?: DEFAULT_LON
        val alt = prefs.getString(KEY_LAST_ALT, null)?.toDoubleOrNull() ?: DEFAULT_ALT
        val label = prefs.getString(KEY_LAST_LABEL, null).orEmpty().ifBlank { "Istanbul" }
        return GpsPoint(
            latitude = GeoMath.clampLatitude(lat),
            longitude = GeoMath.normalizeLongitude(lon),
            altitudeMeters = alt,
            name = label,
        )
    }

    fun saveLastPin(point: GpsPoint) {
        prefs.edit()
            .putString(KEY_LAST_LAT, point.latitude.toString())
            .putString(KEY_LAST_LON, point.longitude.toString())
            .putString(KEY_LAST_ALT, point.altitudeMeters.toString())
            .putString(KEY_LAST_LABEL, point.name)
            .apply()
    }

    var joystickStepMeters: Double
        get() = prefs.getString(KEY_JOYSTICK_STEP_METERS, null)?.toDoubleOrNull()?.coerceIn(1.0, 500.0) ?: 5.0
        set(value) = prefs.edit().putString(KEY_JOYSTICK_STEP_METERS, value.coerceIn(1.0, 500.0).toString()).apply()

    var jitterEnabled: Boolean
        get() = prefs.getBoolean(KEY_JITTER_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_JITTER_ENABLED, value).apply()

    var nightMapFilter: Boolean?
        get() = if (prefs.contains(KEY_NIGHT_MAP)) prefs.getBoolean(KEY_NIGHT_MAP, false) else null
        set(value) {
            if (value == null) prefs.edit().remove(KEY_NIGHT_MAP).apply()
            else prefs.edit().putBoolean(KEY_NIGHT_MAP, value).apply()
        }

    fun getFavorites(): List<FavoriteLocation> {
        val raw = prefs.getString(KEY_FAVORITES, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lat = obj.optDouble("lat", Double.NaN)
                val lon = obj.optDouble("lon", Double.NaN)
                if (!GeoMath.isValidCoordinate(lat, lon)) continue
                add(
                    FavoriteLocation(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        name = obj.optString("name").ifBlank { GeoMath.formatWgs84(lat, lon, 4) },
                        group = obj.optString("group").ifBlank { "Default" },
                        latitude = lat,
                        longitude = lon,
                        altitudeMeters = obj.optDouble("alt", 18.0),
                        note = obj.optString("note"),
                        createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                    ),
                )
            }
        }
    }

    fun getFavoriteGroups(): List<String> {
        val custom = getFavorites().map { it.group }.filter { it.isNotBlank() }
        return (DEFAULT_GROUPS + custom).distinct()
    }

    fun saveFavorite(favorite: FavoriteLocation) {
        val current = getFavorites().toMutableList()
        val idx = current.indexOfFirst { it.id == favorite.id }
        if (idx >= 0) current[idx] = favorite else current.add(0, favorite)
        writeFavorites(current)
    }

    fun deleteFavorite(id: String) {
        writeFavorites(getFavorites().filterNot { it.id == id })
    }

    private fun writeFavorites(list: List<FavoriteLocation>) {
        val arr = JSONArray()
        for (fav in list) {
            arr.put(
                JSONObject().apply {
                    put("id", fav.id)
                    put("name", fav.name)
                    put("group", fav.group.ifBlank { "Default" })
                    put("lat", fav.latitude)
                    put("lon", fav.longitude)
                    put("alt", fav.altitudeMeters)
                    put("note", fav.note)
                    put("createdAtMs", fav.createdAtMs)
                },
            )
        }
        prefs.edit().putString(KEY_FAVORITES, arr.toString()).apply()
    }

    fun getHistory(): List<LocationHistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lat = obj.optDouble("lat", Double.NaN)
                val lon = obj.optDouble("lon", Double.NaN)
                if (!GeoMath.isValidCoordinate(lat, lon)) continue
                add(
                    LocationHistoryEntry(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        label = obj.optString("label").ifBlank { GeoMath.formatWgs84(lat, lon, 4) },
                        latitude = lat,
                        longitude = lon,
                        source = obj.optString("source").ifBlank { "Manual" },
                        timestampMs = obj.optLong("timestampMs", System.currentTimeMillis()),
                    ),
                )
            }
        }
    }

    fun recordHistory(label: String, lat: Double, lon: Double, source: String) {
        if (!GeoMath.isValidCoordinate(lat, lon)) return
        val current = getHistory().toMutableList()
        val latest = current.firstOrNull()
        if (latest != null &&
            GeoMath.haversineDistanceMeters(latest.latitude, latest.longitude, lat, lon) < 25.0 &&
            latest.source == source
        ) {
            current[0] = latest.copy(
                label = label.ifBlank { latest.label },
                timestampMs = System.currentTimeMillis(),
            )
        } else {
            current.add(
                0,
                LocationHistoryEntry(
                    id = UUID.randomUUID().toString(),
                    label = label.ifBlank { GeoMath.formatWgs84(lat, lon, 4) },
                    latitude = GeoMath.clampLatitude(lat),
                    longitude = GeoMath.normalizeLongitude(lon),
                    source = source,
                    timestampMs = System.currentTimeMillis(),
                ),
            )
        }
        writeHistory(current.take(MAX_HISTORY))
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    private fun writeHistory(list: List<LocationHistoryEntry>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("label", item.label)
                    put("lat", item.latitude)
                    put("lon", item.longitude)
                    put("source", item.source)
                    put("timestampMs", item.timestampMs)
                },
            )
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun getSavedRoutes(): List<SavedRoute> {
        val raw = prefs.getString(KEY_ROUTES, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val ptsArr = obj.optJSONArray("points") ?: continue
                val pts = buildList {
                    for (j in 0 until ptsArr.length()) {
                        val p = ptsArr.optJSONObject(j) ?: continue
                        val lat = p.optDouble("lat", Double.NaN)
                        val lon = p.optDouble("lon", Double.NaN)
                        if (!GeoMath.isValidCoordinate(lat, lon)) continue
                        add(
                            GpsPoint(
                                latitude = lat,
                                longitude = lon,
                                altitudeMeters = p.optDouble("alt", 18.0),
                                name = p.optString("name"),
                                pauseSeconds = p.optDouble("pauseSec", 0.0),
                            ),
                        )
                    }
                }
                if (pts.isEmpty()) continue
                add(
                    SavedRoute(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        name = obj.optString("name").ifBlank { "Route ${i + 1}" },
                        points = pts,
                        loop = obj.optBoolean("loop", false),
                        speedMultiplier = obj.optDouble("speedMult", 1.0).toFloat()
                            .coerceIn(RouteSimulator.MIN_SPEED_MULTIPLIER, RouteSimulator.MAX_SPEED_MULTIPLIER),
                        baseSpeedMps = obj.optDouble("baseSpeedMps", RouteSimulator.DEFAULT_BASE_SPEED_MPS),
                        waypointPauseSeconds = obj.optDouble("waypointPauseSec", 0.0),
                        updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis()),
                    ),
                )
            }
        }
    }

    fun saveRoute(route: SavedRoute) {
        val current = getSavedRoutes().toMutableList()
        val idx = current.indexOfFirst { it.id == route.id }
        if (idx >= 0) current[idx] = route else current.add(0, route)
        writeRoutes(current)
    }

    fun deleteRoute(id: String) {
        writeRoutes(getSavedRoutes().filterNot { it.id == id })
    }

    private fun writeRoutes(routes: List<SavedRoute>) {
        val arr = JSONArray()
        for (route in routes) {
            val ptsArr = JSONArray()
            for (p in route.points) {
                ptsArr.put(
                    JSONObject().apply {
                        put("lat", p.latitude)
                        put("lon", p.longitude)
                        put("alt", p.altitudeMeters)
                        put("name", p.name)
                        put("pauseSec", p.pauseSeconds)
                    },
                )
            }
            arr.put(
                JSONObject().apply {
                    put("id", route.id)
                    put("name", route.name)
                    put("points", ptsArr)
                    put("loop", route.loop)
                    put("speedMult", route.speedMultiplier.toDouble())
                    put("baseSpeedMps", route.baseSpeedMps)
                    put("waypointPauseSec", route.waypointPauseSeconds)
                    put("updatedAtMs", route.updatedAtMs)
                },
            )
        }
        prefs.edit().putString(KEY_ROUTES, arr.toString()).apply()
    }
}
