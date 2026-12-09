package io.nekohasekai.sagernet.tools.gps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSimulatorTest {

    private fun lineRoutePoints(segmentMeters: Double = 100.0): List<GpsPoint> {
        val p0 = GpsPoint(41.0, 29.0, 10.0, "P0")
        val (lat1, lon1) = GeoMath.offsetByMeters(p0.latitude, p0.longitude, northMeters = segmentMeters, eastMeters = 0.0)
        val p1 = GpsPoint(lat1, lon1, 20.0, "P1", pauseSeconds = 2.0)
        val (lat2, lon2) = GeoMath.offsetByMeters(lat1, lon1, northMeters = segmentMeters, eastMeters = 0.0)
        val p2 = GpsPoint(lat2, lon2, 30.0, "P2")
        return listOf(p0, p1, p2)
    }

    @Test
    fun speedMultiplierScalesDistanceLinearlyFrom1xTo5x() {
        val pts = lineRoutePoints(segmentMeters = 1000.0)

        val sim1x = RouteSimulator(pts, baseSpeedMps = 10.0, speedMultiplier = 1f)
        val snap1x = sim1x.step(10_000L) // 10s * 10 m/s = 100m
        assertEquals(100.0, snap1x.coveredMeters, 1.0)
        assertEquals(10.0, snap1x.speedMps, 1e-6)

        val sim5x = RouteSimulator(pts, baseSpeedMps = 10.0, speedMultiplier = 5f)
        val snap5x = sim5x.step(10_000L) // 10s * 50 m/s = 500m
        assertEquals(500.0, snap5x.coveredMeters, 1.0)
        assertEquals(50.0, snap5x.speedMps, 1e-6)

        // Speed clamps to [1f, 5f]
        sim5x.speedMultiplier = 12f
        assertEquals(5f, sim5x.speedMultiplier, 1e-6f)
        sim5x.speedMultiplier = 0.2f
        assertEquals(1f, sim5x.speedMultiplier, 1e-6f)
    }

    @Test
    fun waypointPauseHoldsPositionThenResumes() {
        val pts = lineRoutePoints(segmentMeters = 50.0) // P0 -> (50m) P1 [pause 2s] -> (50m) P2
        val sim = RouteSimulator(pts, baseSpeedMps = 10.0, speedMultiplier = 1f, loop = false)

        // 6 seconds at 10 m/s: 5s reaches P1 (50m), remaining 1s is consumed in the 2s pause!
        val midPause = sim.step(6_000L)
        assertTrue(midPause.isPausedAtWaypoint)
        assertEquals(0.0, midPause.speedMps, 1e-6)
        assertEquals(50.0, midPause.coveredMeters, 1.0)
        assertEquals(1, midPause.segmentIndex)

        // Advance another 2 seconds: 1s finishes pause, 1s moves 10m into segment 2 (total 60m)
        val afterPause = sim.step(2_000L)
        assertFalse(afterPause.isPausedAtWaypoint)
        assertEquals(10.0, afterPause.speedMps, 1e-6)
        assertEquals(60.0, afterPause.coveredMeters, 1.0)
    }

    @Test
    fun loopModeWrapsAroundAndNonLoopFinishes() {
        val pts = listOf(
            GpsPoint(41.0, 29.0, 10.0, "Start"),
            GeoMath.offsetByMeters(41.0, 29.0, 100.0, 0.0).let { GpsPoint(it.first, it.second, 10.0, "End") },
        )

        val noLoop = RouteSimulator(pts, baseSpeedMps = 20.0, speedMultiplier = 1f, loop = false)
        val endSnap = noLoop.step(10_000L) // 200m potential > 100m route
        assertTrue(endSnap.isFinished)
        assertEquals(1f, endSnap.progressFraction, 1e-5f)
        assertEquals(0.0, endSnap.speedMps, 1e-6)

        val looped = RouteSimulator(pts, baseSpeedMps = 20.0, speedMultiplier = 1f, loop = true)
        val loopSnap = looped.step(6_000L) // 120m = wraps 20m into next loop
        assertFalse(loopSnap.isFinished)
        assertEquals(20.0, loopSnap.coveredMeters, 1.0)
        assertEquals(0.2f, loopSnap.progressFraction, 0.02f)
    }
}
