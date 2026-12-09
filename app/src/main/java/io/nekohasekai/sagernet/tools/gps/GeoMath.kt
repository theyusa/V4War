package io.nekohasekai.sagernet.tools.gps

import java.util.Locale
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A geographic point in WGS84 coordinates with optional altitude, label, and route pause.
 */
data class GpsPoint(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double = 18.0,
    val name: String = "",
    val pauseSeconds: Double = 0.0,
)

/**
 * Pure WGS84 geodesic and coordinate math helpers (no Android framework dependencies).
 */
object GeoMath {

    const val EARTH_RADIUS_METERS = 6_371_000.0
    const val MIN_LAT = -90.0
    const val MAX_LAT = 90.0
    const val MIN_LON = -180.0
    const val MAX_LON = 180.0
    private const val METERS_PER_DEGREE_LAT = 111_320.0

    fun clampLatitude(lat: Double): Double = lat.coerceIn(MIN_LAT, MAX_LAT)

    fun normalizeLongitude(lon: Double): Double {
        if (!lon.isFinite()) return 0.0
        var wrapped = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        if (wrapped == -180.0 && lon > 0.0) wrapped = 180.0
        return wrapped
    }

    fun isValidCoordinate(lat: Double, lon: Double): Boolean {
        return lat.isFinite() && lon.isFinite() && lat in MIN_LAT..MAX_LAT && lon in MIN_LON..MAX_LON
    }

    fun formatWgs84(lat: Double, lon: Double, decimals: Int = 6): String {
        val fmt = "%.${decimals.coerceIn(1, 8)}f"
        return String.format(Locale.US, "$fmt, $fmt", clampLatitude(lat), normalizeLongitude(lon))
    }

    /**
     * Parses WGS84 coordinates from common user inputs:
     * - `"41.0082, 28.9784"` / `"41.0082 28.9784"` / `"41.0082; 28.9784"`
     * - `"41°00'29.5\"N 28°58'42.2\"E"`
     */
    fun parseWgs84(raw: String): Pair<Double, Double>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        val decimalParts = trimmed.split(',', ';', ' ', '\t')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (decimalParts.size == 2) {
            val lat = decimalParts[0].toDoubleOrNull()
            val lon = decimalParts[1].toDoubleOrNull()
            if (lat != null && lon != null && isValidCoordinate(lat, lon)) {
                return lat to lon
            }
        }

        val dmsMatches = Regex(
            """([+-]?\d+(?:\.\d+)?)\s*°\s*(?:(\d+(?:\.\d+)?)\s*['′]\s*(?:(\d+(?:\.\d+)?)\s*["″]?)?)?\s*([NSEWnsew])?""",
        ).findAll(trimmed).toList()
        if (dmsMatches.size == 2) {
            val first = parseDmsToken(dmsMatches[0]) ?: return null
            val second = parseDmsToken(dmsMatches[1]) ?: return null
            val firstDir = dmsMatches[0].groupValues[4].uppercase(Locale.US)
            val secondDir = dmsMatches[1].groupValues[4].uppercase(Locale.US)
            val (lat, lon) = if (firstDir in setOf("E", "W") || secondDir in setOf("N", "S")) {
                second to first
            } else {
                first to second
            }
            if (isValidCoordinate(lat, lon)) return lat to lon
        }

        return null
    }

    private fun parseDmsToken(match: MatchResult): Double? {
        val deg = match.groupValues[1].toDoubleOrNull() ?: return null
        val min = match.groupValues[2].takeIf { it.isNotEmpty() }?.toDoubleOrNull() ?: 0.0
        val sec = match.groupValues[3].takeIf { it.isNotEmpty() }?.toDoubleOrNull() ?: 0.0
        val dir = match.groupValues[4].uppercase(Locale.US)
        val sign = if (deg < 0 || dir == "S" || dir == "W") -1.0 else 1.0
        return sign * (kotlin.math.abs(deg) + min / 60.0 + sec / 3600.0)
    }

    /** Great-circle distance in meters using the Haversine formula. */
    fun haversineDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val rLat1 = Math.toRadians(clampLatitude(lat1))
        val rLat2 = Math.toRadians(clampLatitude(lat2))
        val dLat = Math.toRadians(clampLatitude(lat2) - clampLatitude(lat1))
        val dLon = Math.toRadians(shortestLonDelta(lon1, lon2))

        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val a = (sinLat * sinLat + cos(rLat1) * cos(rLat2) * sinLon * sinLon).coerceIn(0.0, 1.0)
        val c = 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
        return EARTH_RADIUS_METERS * c
    }

    /** Total polyline distance in meters. */
    fun totalDistanceMeters(points: List<GpsPoint>): Double {
        if (points.size < 2) return 0.0
        var total = 0.0
        for (i in 0 until points.lastIndex) {
            total += haversineDistanceMeters(
                points[i].latitude,
                points[i].longitude,
                points[i + 1].latitude,
                points[i + 1].longitude,
            )
        }
        return total
    }

    /** Initial compass bearing from point 1 to point 2 in degrees `[0, 360)`. */
    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1 == lat2 && lon1 == lon2) return 0.0
        val rLat1 = Math.toRadians(clampLatitude(lat1))
        val rLat2 = Math.toRadians(clampLatitude(lat2))
        val dLon = Math.toRadians(shortestLonDelta(lon1, lon2))
        val y = sin(dLon) * cos(rLat2)
        val x = cos(rLat1) * sin(rLat2) - sin(rLat1) * cos(rLat2) * cos(dLon)
        val deg = Math.toDegrees(atan2(y, x))
        return (deg % 360.0 + 360.0) % 360.0
    }

    /** Linear interpolation between two points with shortest-path longitude wrapping. */
    fun interpolateLinear(a: GpsPoint, b: GpsPoint, fraction: Double): GpsPoint {
        val t = fraction.coerceIn(0.0, 1.0)
        val lat = clampLatitude(a.latitude + (b.latitude - a.latitude) * t)
        val dLon = shortestLonDelta(a.longitude, b.longitude)
        val lon = normalizeLongitude(a.longitude + dLon * t)
        val alt = a.altitudeMeters + (b.altitudeMeters - a.altitudeMeters) * t
        return GpsPoint(
            latitude = lat,
            longitude = lon,
            altitudeMeters = alt,
            name = if (t >= 1.0) b.name else a.name,
            pauseSeconds = 0.0,
        )
    }

    /** Offsets a coordinate by local East/North meters (used by the floating joystick). */
    fun offsetByMeters(
        lat: Double,
        lon: Double,
        northMeters: Double,
        eastMeters: Double,
    ): Pair<Double, Double> {
        val newLat = clampLatitude(lat + northMeters / METERS_PER_DEGREE_LAT)
        val cosLat = cos(Math.toRadians(newLat)).coerceAtLeast(0.01)
        val newLon = normalizeLongitude(lon + eastMeters / (METERS_PER_DEGREE_LAT * cosLat))
        return newLat to newLon
    }

    /** Offsets a coordinate along a compass bearing by [distanceMeters]. */
    fun offsetByBearing(
        lat: Double,
        lon: Double,
        distanceMeters: Double,
        bearingDegrees: Double,
    ): Pair<Double, Double> {
        if (distanceMeters == 0.0) return clampLatitude(lat) to normalizeLongitude(lon)
        val angularDistance = distanceMeters / EARTH_RADIUS_METERS
        val brng = Math.toRadians(bearingDegrees)
        val rLat1 = Math.toRadians(clampLatitude(lat))
        val rLon1 = Math.toRadians(normalizeLongitude(lon))

        val rLat2 = asin(
            (sin(rLat1) * cos(angularDistance) + cos(rLat1) * sin(angularDistance) * cos(brng))
                .coerceIn(-1.0, 1.0),
        )
        val rLon2 = rLon1 + atan2(
            sin(brng) * sin(angularDistance) * cos(rLat1),
            cos(angularDistance) - sin(rLat1) * sin(rLat2),
        )
        return clampLatitude(Math.toDegrees(rLat2)) to normalizeLongitude(Math.toDegrees(rLon2))
    }

    /** Applies realistic small GPS jitter around a coordinate. */
    fun applyJitter(
        lat: Double,
        lon: Double,
        altitude: Double,
        maxHorizontalMeters: Double,
        maxAltitudeMeters: Double = 0.6,
        random: Random = Random.Default,
    ): Triple<Double, Double, Double> {
        if (maxHorizontalMeters <= 0.0) {
            return Triple(clampLatitude(lat), normalizeLongitude(lon), altitude)
        }
        val radius = sqrt(random.nextDouble()) * maxHorizontalMeters
        val angle = random.nextDouble(0.0, 2.0 * PI)
        val north = radius * cos(angle)
        val east = radius * sin(angle)
        val (jLat, jLon) = offsetByMeters(lat, lon, north, east)
        val jAlt = altitude + (random.nextDouble(-1.0, 1.0) * maxAltitudeMeters)
        return Triple(jLat, jLon, jAlt)
    }

    fun formatDistance(meters: Double): String {
        return if (meters >= 1000.0) {
            String.format(Locale.US, "%.2f km", meters / 1000.0)
        } else {
            String.format(Locale.US, "%.0f m", meters)
        }
    }

    private fun shortestLonDelta(lon1: Double, lon2: Double): Double {
        val a = normalizeLongitude(lon1)
        val b = normalizeLongitude(lon2)
        var delta = b - a
        if (delta > 180.0) delta -= 360.0
        if (delta < -180.0) delta += 360.0
        return delta
    }
}
