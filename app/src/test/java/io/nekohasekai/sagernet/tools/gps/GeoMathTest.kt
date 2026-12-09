package io.nekohasekai.sagernet.tools.gps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoMathTest {

    @Test
    fun parseWgs84SupportsDecimalAndDms() {
        val comma = GeoMath.parseWgs84("41.0082, 28.9784")
        assertNotNull(comma)
        assertEquals(41.0082, comma!!.first, 1e-6)
        assertEquals(28.9784, comma.second, 1e-6)

        val space = GeoMath.parseWgs84("-33.8688 151.2093")
        assertNotNull(space)
        assertEquals(-33.8688, space!!.first, 1e-6)
        assertEquals(151.2093, space.second, 1e-6)

        val dms = GeoMath.parseWgs84("""41°00'30"N 28°58'42"E""")
        assertNotNull(dms)
        assertEquals(41.008333, dms!!.first, 1e-4)
        assertEquals(28.978333, dms.second, 1e-4)

        assertNull(GeoMath.parseWgs84("95.0, 10.0"))
        assertNull(GeoMath.parseWgs84("not coordinates"))
    }

    @Test
    fun haversineAndBearingMatchExpectedValues() {
        // ~1 degree of latitude is ~111.195 km
        val dist = GeoMath.haversineDistanceMeters(0.0, 0.0, 1.0, 0.0)
        assertEquals(111_195.0, dist, 200.0)

        assertEquals(0.0, GeoMath.bearingDegrees(0.0, 0.0, 1.0, 0.0), 0.1)
        assertEquals(90.0, GeoMath.bearingDegrees(0.0, 0.0, 0.0, 1.0), 0.1)
        assertEquals(180.0, GeoMath.bearingDegrees(1.0, 0.0, 0.0, 0.0), 0.1)
        assertEquals(270.0, GeoMath.bearingDegrees(0.0, 1.0, 0.0, 0.0), 0.1)
    }

    @Test
    fun offsetByMetersMovesAccuratelyNorthAndEast() {
        val (latN, lonN) = GeoMath.offsetByMeters(41.0, 29.0, northMeters = 100.0, eastMeters = 0.0)
        val movedNorth = GeoMath.haversineDistanceMeters(41.0, 29.0, latN, lonN)
        assertEquals(100.0, movedNorth, 1.0)
        assertTrue(latN > 41.0)

        val (latE, lonE) = GeoMath.offsetByMeters(41.0, 29.0, northMeters = 0.0, eastMeters = 50.0)
        val movedEast = GeoMath.haversineDistanceMeters(41.0, 29.0, latE, lonE)
        assertEquals(50.0, movedEast, 1.0)
        assertTrue(lonE > 29.0)
    }

    @Test
    fun interpolateLinearHandlesAntimeridianShortestPath() {
        val a = GpsPoint(10.0, 179.0, 10.0)
        val b = GpsPoint(10.0, -179.0, 30.0)
        val mid = GeoMath.interpolateLinear(a, b, 0.5)
        assertEquals(10.0, mid.latitude, 1e-6)
        assertEquals(180.0, kotlin.math.abs(mid.longitude), 1e-6)
        assertEquals(20.0, mid.altitudeMeters, 1e-6)
    }

    @Test
    fun validationRejectsOutOfRangeOrInfinite() {
        assertTrue(GeoMath.isValidCoordinate(0.0, 0.0))
        assertFalse(GeoMath.isValidCoordinate(90.1, 0.0))
        assertFalse(GeoMath.isValidCoordinate(0.0, -180.5))
        assertFalse(GeoMath.isValidCoordinate(Double.NaN, 10.0))
    }
}
