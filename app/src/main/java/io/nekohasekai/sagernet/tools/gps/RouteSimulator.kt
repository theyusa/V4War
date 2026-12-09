package io.nekohasekai.sagernet.tools.gps

/**
 * Snapshot emitted on each [RouteSimulator.step] tick.
 */
data class RouteSimulationSnapshot(
    val point: GpsPoint,
    val speedMps: Double,
    val bearingDegrees: Double,
    val segmentIndex: Int,
    val totalSegments: Int,
    val coveredMeters: Double,
    val totalMeters: Double,
    val progressFraction: Float,
    val isPausedAtWaypoint: Boolean,
    val isFinished: Boolean,
)

/**
 * Deterministic multi-point route playback engine supporting 1x–5x speed scaling,
 * waypoint pauses, and loop mode.
 */
class RouteSimulator(
    points: List<GpsPoint>,
    baseSpeedMps: Double = DEFAULT_BASE_SPEED_MPS,
    speedMultiplier: Float = 1f,
    var loop: Boolean = false,
    defaultWaypointPauseSeconds: Double = 0.0,
) {

    companion object {
        const val MIN_SPEED_MULTIPLIER = 1f
        const val MAX_SPEED_MULTIPLIER = 5f
        const val DEFAULT_BASE_SPEED_MPS = 5.0
    }

    private val waypoints: List<GpsPoint> = points.toList()
    private val segmentLengths: DoubleArray
    val totalDistanceMeters: Double

    var baseSpeedMps: Double = baseSpeedMps.coerceAtLeast(0.2)
        set(value) {
            field = value.coerceAtLeast(0.2)
        }

    var speedMultiplier: Float = speedMultiplier.coerceIn(MIN_SPEED_MULTIPLIER, MAX_SPEED_MULTIPLIER)
        set(value) {
            field = value.coerceIn(MIN_SPEED_MULTIPLIER, MAX_SPEED_MULTIPLIER)
        }

    var defaultWaypointPauseSeconds: Double = defaultWaypointPauseSeconds.coerceAtLeast(0.0)
        set(value) {
            field = value.coerceAtLeast(0.0)
        }

    private var segmentIndex: Int = 0
    private var distanceInSegmentMeters: Double = 0.0
    private var pauseRemainingSeconds: Double = 0.0
    private var finished: Boolean = waypoints.size < 2
    private var lastBearing: Double = 0.0

    init {
        if (waypoints.size >= 2) {
            segmentLengths = DoubleArray(waypoints.lastIndex) { i ->
                GeoMath.haversineDistanceMeters(
                    waypoints[i].latitude,
                    waypoints[i].longitude,
                    waypoints[i + 1].latitude,
                    waypoints[i + 1].longitude,
                )
            }
            totalDistanceMeters = segmentLengths.sum()
            lastBearing = GeoMath.bearingDegrees(
                waypoints[0].latitude,
                waypoints[0].longitude,
                waypoints[1].latitude,
                waypoints[1].longitude,
            )
        } else {
            segmentLengths = DoubleArray(0)
            totalDistanceMeters = 0.0
        }
    }

    val effectiveSpeedMps: Double
        get() = baseSpeedMps * speedMultiplier.toDouble()

    fun reset() {
        segmentIndex = 0
        distanceInSegmentMeters = 0.0
        pauseRemainingSeconds = 0.0
        finished = waypoints.size < 2
        if (waypoints.size >= 2) {
            lastBearing = GeoMath.bearingDegrees(
                waypoints[0].latitude,
                waypoints[0].longitude,
                waypoints[1].latitude,
                waypoints[1].longitude,
            )
        }
    }

    fun currentSnapshot(): RouteSimulationSnapshot {
        if (waypoints.isEmpty()) {
            return RouteSimulationSnapshot(
                point = GpsPoint(0.0, 0.0),
                speedMps = 0.0,
                bearingDegrees = 0.0,
                segmentIndex = 0,
                totalSegments = 0,
                coveredMeters = 0.0,
                totalMeters = 0.0,
                progressFraction = 0f,
                isPausedAtWaypoint = false,
                isFinished = true,
            )
        }
        if (waypoints.size == 1) {
            return RouteSimulationSnapshot(
                point = waypoints[0],
                speedMps = 0.0,
                bearingDegrees = 0.0,
                segmentIndex = 0,
                totalSegments = 0,
                coveredMeters = 0.0,
                totalMeters = 0.0,
                progressFraction = 1f,
                isPausedAtWaypoint = false,
                isFinished = true,
            )
        }

        val currentPoint = if (finished) {
            waypoints.last()
        } else {
            val segLen = segmentLengths[segmentIndex]
            val frac = if (segLen <= 1e-6) 1.0 else (distanceInSegmentMeters / segLen).coerceIn(0.0, 1.0)
            GeoMath.interpolateLinear(waypoints[segmentIndex], waypoints[segmentIndex + 1], frac)
        }

        val covered = if (finished) {
            totalDistanceMeters
        } else {
            var sum = distanceInSegmentMeters
            for (i in 0 until segmentIndex) sum += segmentLengths[i]
            sum.coerceIn(0.0, totalDistanceMeters)
        }
        val progress = if (totalDistanceMeters <= 1e-6) {
            if (finished) 1f else 0f
        } else {
            (covered / totalDistanceMeters).toFloat().coerceIn(0f, 1f)
        }
        val paused = !finished && pauseRemainingSeconds > 0.0
        val currentSpeed = if (finished || paused) 0.0 else effectiveSpeedMps

        return RouteSimulationSnapshot(
            point = currentPoint,
            speedMps = currentSpeed,
            bearingDegrees = lastBearing,
            segmentIndex = segmentIndex,
            totalSegments = segmentLengths.size,
            coveredMeters = covered,
            totalMeters = totalDistanceMeters,
            progressFraction = progress,
            isPausedAtWaypoint = paused,
            isFinished = finished,
        )
    }

    /**
     * Advances simulation by [deltaMs] milliseconds and returns the updated [RouteSimulationSnapshot].
     */
    fun step(deltaMs: Long): RouteSimulationSnapshot {
        if (waypoints.size < 2 || finished || deltaMs <= 0L) {
            return currentSnapshot()
        }

        var remainingSeconds = deltaMs / 1000.0
        while (remainingSeconds > 1e-9 && !finished) {
            if (pauseRemainingSeconds > 0.0) {
                if (remainingSeconds < pauseRemainingSeconds) {
                    pauseRemainingSeconds -= remainingSeconds
                    remainingSeconds = 0.0
                    break
                } else {
                    remainingSeconds -= pauseRemainingSeconds
                    pauseRemainingSeconds = 0.0
                }
            }

            val segLen = segmentLengths[segmentIndex]
            val segBearing = GeoMath.bearingDegrees(
                waypoints[segmentIndex].latitude,
                waypoints[segmentIndex].longitude,
                waypoints[segmentIndex + 1].latitude,
                waypoints[segmentIndex + 1].longitude,
            )
            if (segLen > 1e-6) {
                lastBearing = segBearing
            }

            val speed = effectiveSpeedMps
            val distToSegmentEnd = (segLen - distanceInSegmentMeters).coerceAtLeast(0.0)
            val travelPossible = remainingSeconds * speed

            if (travelPossible < distToSegmentEnd) {
                distanceInSegmentMeters += travelPossible
                remainingSeconds = 0.0
            } else {
                val timeConsumed = if (speed > 0.0) distToSegmentEnd / speed else 0.0
                remainingSeconds = (remainingSeconds - timeConsumed).coerceAtLeast(0.0)
                val reachedWaypointIndex = segmentIndex + 1
                val waypointPause = resolveWaypointPauseSeconds(waypoints[reachedWaypointIndex])

                if (segmentIndex < segmentLengths.lastIndex) {
                    segmentIndex++
                    distanceInSegmentMeters = 0.0
                    if (waypointPause > 0.0) {
                        pauseRemainingSeconds = waypointPause
                    }
                } else if (loop) {
                    segmentIndex = 0
                    distanceInSegmentMeters = 0.0
                    val loopPause = maxOf(waypointPause, resolveWaypointPauseSeconds(waypoints[0]))
                    if (loopPause > 0.0) {
                        pauseRemainingSeconds = loopPause
                    }
                } else {
                    distanceInSegmentMeters = segLen
                    finished = true
                    remainingSeconds = 0.0
                }
            }
        }

        return currentSnapshot()
    }

    private fun resolveWaypointPauseSeconds(point: GpsPoint): Double {
        return if (point.pauseSeconds > 0.0) point.pauseSeconds else defaultWaypointPauseSeconds
    }
}
