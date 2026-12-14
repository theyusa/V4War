@file:Suppress("DEPRECATION")

package io.nekohasekai.sagernet.tools.gps

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ui.gps.GpsLocatorActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class MockLocationState(
    val isMocking: Boolean = false,
    val point: GpsPoint = GpsPoint(41.0082, 28.9784, 32.0, "Istanbul"),
    val speedMps: Double = 0.0,
    val bearingDegrees: Double = 0.0,
    val isRouteMode: Boolean = false,
    val isRoutePaused: Boolean = false,
    val routeName: String = "",
    val routeSpeedMultiplier: Float = 1f,
    val routeLoop: Boolean = false,
    val routeProgress: Float = 0f,
    val routeSegmentIndex: Int = 0,
    val routeTotalSegments: Int = 0,
    val jitterEnabled: Boolean = true,
    val lastError: String? = null,
)

/**
 * Rootless Android mock location foreground service using [LocationManager.addTestProvider]
 * and [LocationManager.setTestProviderLocation] across GPS and Network providers (API 24–35).
 */
class MockLocationService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateLock = Any()

    private var tickerJob: Job? = null
    private var locationManager: LocationManager? = null
    private var providersRegistered = false

    private var currentPoint = GpsPoint(41.0082, 28.9784, 32.0, "Istanbul")
    private var jitterEnabled = true
    private var routeSimulator: RouteSimulator? = null
    private var routeName: String = ""
    private var routePaused: Boolean = false

    companion object {
        const val CHANNEL_ID = "gps-mock-location-v1"
        private const val NOTIFICATION_ID = 41088
        private const val TICK_INTERVAL_MS = 500L

        const val ACTION_START_STATIC = "io.nekohasekai.sagernet.gps.ACTION_START_STATIC"
        const val ACTION_UPDATE_LOCATION = "io.nekohasekai.sagernet.gps.ACTION_UPDATE_LOCATION"
        const val ACTION_NUDGE_METERS = "io.nekohasekai.sagernet.gps.ACTION_NUDGE_METERS"
        const val ACTION_START_ROUTE = "io.nekohasekai.sagernet.gps.ACTION_START_ROUTE"
        const val ACTION_PAUSE_ROUTE = "io.nekohasekai.sagernet.gps.ACTION_PAUSE_ROUTE"
        const val ACTION_RESUME_ROUTE = "io.nekohasekai.sagernet.gps.ACTION_RESUME_ROUTE"
        const val ACTION_STOP_ROUTE = "io.nekohasekai.sagernet.gps.ACTION_STOP_ROUTE"
        const val ACTION_SET_ROUTE_SPEED = "io.nekohasekai.sagernet.gps.ACTION_SET_ROUTE_SPEED"
        const val ACTION_SET_ROUTE_LOOP = "io.nekohasekai.sagernet.gps.ACTION_SET_ROUTE_LOOP"
        const val ACTION_SET_JITTER = "io.nekohasekai.sagernet.gps.ACTION_SET_JITTER"
        const val ACTION_STOP = "io.nekohasekai.sagernet.gps.ACTION_STOP"

        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        const val EXTRA_ALT = "alt"
        const val EXTRA_LABEL = "label"
        const val EXTRA_JITTER = "jitter"
        const val EXTRA_NORTH_METERS = "north_m"
        const val EXTRA_EAST_METERS = "east_m"
        const val EXTRA_ROUTE_NAME = "route_name"
        const val EXTRA_ROUTE_GPX = "route_gpx"
        const val EXTRA_SPEED_MULTIPLIER = "speed_mult"
        const val EXTRA_BASE_SPEED_MPS = "base_speed_mps"
        const val EXTRA_PAUSE_SECONDS = "pause_sec"
        const val EXTRA_LOOP = "loop"

        private val _state = MutableStateFlow(MockLocationState())
        val state: StateFlow<MockLocationState> = _state.asStateFlow()

        fun startStatic(context: Context, point: GpsPoint, jitterEnabled: Boolean) {
            val intent = Intent(context, MockLocationService::class.java).apply {
                action = ACTION_START_STATIC
                putExtra(EXTRA_LAT, point.latitude)
                putExtra(EXTRA_LON, point.longitude)
                putExtra(EXTRA_ALT, point.altitudeMeters)
                putExtra(EXTRA_LABEL, point.name)
                putExtra(EXTRA_JITTER, jitterEnabled)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun updateLocation(context: Context, point: GpsPoint) {
            val intent = Intent(context, MockLocationService::class.java).apply {
                action = ACTION_UPDATE_LOCATION
                putExtra(EXTRA_LAT, point.latitude)
                putExtra(EXTRA_LON, point.longitude)
                putExtra(EXTRA_ALT, point.altitudeMeters)
                putExtra(EXTRA_LABEL, point.name)
            }
            if (_state.value.isMocking) {
                context.startService(intent)
            }
        }

        fun nudgeMeters(context: Context, northMeters: Double, eastMeters: Double) {
            val intent = Intent(context, MockLocationService::class.java).apply {
                action = ACTION_NUDGE_METERS
                putExtra(EXTRA_NORTH_METERS, northMeters)
                putExtra(EXTRA_EAST_METERS, eastMeters)
            }
            if (_state.value.isMocking) {
                context.startService(intent)
            } else {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun startRoute(context: Context, route: SavedRoute) {
            val gpx = GpxKmlCodec.encodeGpx(route.name, route.points)
            val intent = Intent(context, MockLocationService::class.java).apply {
                action = ACTION_START_ROUTE
                putExtra(EXTRA_ROUTE_NAME, route.name)
                putExtra(EXTRA_ROUTE_GPX, gpx)
                putExtra(EXTRA_SPEED_MULTIPLIER, route.speedMultiplier)
                putExtra(EXTRA_BASE_SPEED_MPS, route.baseSpeedMps)
                putExtra(EXTRA_PAUSE_SECONDS, route.waypointPauseSeconds)
                putExtra(EXTRA_LOOP, route.loop)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pauseRoute(context: Context) {
            if (_state.value.isMocking) {
                context.startService(Intent(context, MockLocationService::class.java).setAction(ACTION_PAUSE_ROUTE))
            }
        }

        fun resumeRoute(context: Context) {
            if (_state.value.isMocking) {
                context.startService(Intent(context, MockLocationService::class.java).setAction(ACTION_RESUME_ROUTE))
            }
        }

        fun stopRoute(context: Context) {
            if (_state.value.isMocking) {
                context.startService(Intent(context, MockLocationService::class.java).setAction(ACTION_STOP_ROUTE))
            }
        }

        fun setRouteSpeedMultiplier(context: Context, multiplier: Float) {
            if (_state.value.isMocking) {
                context.startService(
                    Intent(context, MockLocationService::class.java).apply {
                        action = ACTION_SET_ROUTE_SPEED
                        putExtra(EXTRA_SPEED_MULTIPLIER, multiplier)
                    },
                )
            }
        }

        fun setRouteLoop(context: Context, loop: Boolean) {
            if (_state.value.isMocking) {
                context.startService(
                    Intent(context, MockLocationService::class.java).apply {
                        action = ACTION_SET_ROUTE_LOOP
                        putExtra(EXTRA_LOOP, loop)
                    },
                )
            }
        }

        fun setJitterEnabled(context: Context, enabled: Boolean) {
            if (_state.value.isMocking) {
                context.startService(
                    Intent(context, MockLocationService::class.java).apply {
                        action = ACTION_SET_JITTER
                        putExtra(EXTRA_JITTER, enabled)
                    },
                )
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MockLocationService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMockingAndSelf()
            return START_NOT_STICKY
        }

        if (!promoteToForeground()) {
            _state.value = _state.value.copy(
                isMocking = false,
                lastError = "Location permission is required for foreground mock location service.",
            )
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_START_STATIC -> handleStartStatic(intent)
            ACTION_UPDATE_LOCATION -> handleUpdateLocation(intent)
            ACTION_NUDGE_METERS -> handleNudgeMeters(intent)
            ACTION_START_ROUTE -> handleStartRoute(intent)
            ACTION_PAUSE_ROUTE -> handlePauseRoute(true)
            ACTION_RESUME_ROUTE -> handlePauseRoute(false)
            ACTION_STOP_ROUTE -> handleStopRoute()
            ACTION_SET_ROUTE_SPEED -> {
                val mult = intent.getFloatExtra(EXTRA_SPEED_MULTIPLIER, 1f)
                    .coerceIn(RouteSimulator.MIN_SPEED_MULTIPLIER, RouteSimulator.MAX_SPEED_MULTIPLIER)
                synchronized(stateLock) {
                    routeSimulator?.speedMultiplier = mult
                }
                publishStateSnapshot(0.0, 0.0, null)
            }
            ACTION_SET_ROUTE_LOOP -> {
                val loop = intent.getBooleanExtra(EXTRA_LOOP, false)
                synchronized(stateLock) {
                    routeSimulator?.loop = loop
                }
                publishStateSnapshot(0.0, 0.0, null)
            }
            ACTION_SET_JITTER -> {
                synchronized(stateLock) {
                    jitterEnabled = intent.getBooleanExtra(EXTRA_JITTER, true)
                }
                publishStateSnapshot(0.0, 0.0, null)
            }
            else -> {
                val lastPin = GpsRepository(this).getLastPin()
                synchronized(stateLock) {
                    currentPoint = lastPin
                }
                ensureProvidersAndStartTicker()
            }
        }

        return START_STICKY
    }

    private fun handleStartStatic(intent: Intent) {
        val lat = intent.getDoubleExtra(EXTRA_LAT, currentPoint.latitude)
        val lon = intent.getDoubleExtra(EXTRA_LON, currentPoint.longitude)
        val alt = intent.getDoubleExtra(EXTRA_ALT, currentPoint.altitudeMeters)
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        val jitter = intent.getBooleanExtra(EXTRA_JITTER, jitterEnabled)
        synchronized(stateLock) {
            routeSimulator = null
            routeName = ""
            routePaused = false
            jitterEnabled = jitter
            currentPoint = GpsPoint(
                latitude = GeoMath.clampLatitude(lat),
                longitude = GeoMath.normalizeLongitude(lon),
                altitudeMeters = alt,
                name = label,
            )
        }
        ensureProvidersAndStartTicker()
    }

    private fun handleUpdateLocation(intent: Intent) {
        val lat = intent.getDoubleExtra(EXTRA_LAT, currentPoint.latitude)
        val lon = intent.getDoubleExtra(EXTRA_LON, currentPoint.longitude)
        val alt = intent.getDoubleExtra(EXTRA_ALT, currentPoint.altitudeMeters)
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        synchronized(stateLock) {
            currentPoint = GpsPoint(
                latitude = GeoMath.clampLatitude(lat),
                longitude = GeoMath.normalizeLongitude(lon),
                altitudeMeters = alt,
                name = label,
            )
        }
        ensureProvidersAndStartTicker()
        pushCurrentMockLocation(0.0, 0.0)
    }

    private fun handleNudgeMeters(intent: Intent) {
        val north = intent.getDoubleExtra(EXTRA_NORTH_METERS, 0.0)
        val east = intent.getDoubleExtra(EXTRA_EAST_METERS, 0.0)
        val updated: GpsPoint
        synchronized(stateLock) {
            val base = if (!_state.value.isMocking && tickerJob == null) {
                GpsRepository(this).getLastPin()
            } else {
                currentPoint
            }
            val (nLat, nLon) = GeoMath.offsetByMeters(base.latitude, base.longitude, north, east)
            updated = base.copy(latitude = nLat, longitude = nLon)
            currentPoint = updated
            routeSimulator = null
            routePaused = false
        }
        GpsRepository(this).saveLastPin(updated)
        ensureProvidersAndStartTicker()
        val bearing = GeoMath.bearingDegrees(0.0, 0.0, north, east)
        pushCurrentMockLocation(0.0, bearing)
        publishStateSnapshot(0.0, bearing, null)
    }

    private fun handleStartRoute(intent: Intent) {
        val name = intent.getStringExtra(EXTRA_ROUTE_NAME).orEmpty().ifBlank { "Route" }
        val gpx = intent.getStringExtra(EXTRA_ROUTE_GPX).orEmpty()
        val pts = GpxKmlCodec.decodeGpx(gpx)
        if (pts.size < 2) {
            _state.value = _state.value.copy(lastError = "Route requires at least 2 waypoints")
            return
        }
        val speedMult = intent.getFloatExtra(EXTRA_SPEED_MULTIPLIER, 1f)
        val baseSpeed = intent.getDoubleExtra(EXTRA_BASE_SPEED_MPS, RouteSimulator.DEFAULT_BASE_SPEED_MPS)
        val pauseSec = intent.getDoubleExtra(EXTRA_PAUSE_SECONDS, 0.0)
        val loop = intent.getBooleanExtra(EXTRA_LOOP, false)

        val sim = RouteSimulator(
            points = pts,
            baseSpeedMps = baseSpeed,
            speedMultiplier = speedMult,
            loop = loop,
            defaultWaypointPauseSeconds = pauseSec,
        )
        val initial = sim.currentSnapshot()
        synchronized(stateLock) {
            routeSimulator = sim
            routeName = name
            routePaused = false
            currentPoint = initial.point
        }
        ensureProvidersAndStartTicker()
        pushCurrentMockLocation(initial.speedMps, initial.bearingDegrees)
        publishStateSnapshot(initial.speedMps, initial.bearingDegrees, initial)
    }

    private fun handlePauseRoute(paused: Boolean) {
        synchronized(stateLock) {
            if (routeSimulator == null) return
            routePaused = paused
        }
        publishStateSnapshot(0.0, _state.value.bearingDegrees, null)
    }

    private fun handleStopRoute() {
        synchronized(stateLock) {
            routeSimulator = null
            routeName = ""
            routePaused = false
        }
        publishStateSnapshot(0.0, 0.0, null)
    }

    private fun ensureProvidersAndStartTicker() {
        val registered = ensureTestProviders()
        if (!registered) {
            _state.value = _state.value.copy(
                isMocking = false,
                lastError = "Enable mock location for V4War Lite in Developer Options",
            )
            stopSelf()
            return
        }
        if (tickerJob?.isActive != true) {
            tickerJob = scope.launch {
                while (isActive) {
                    tickOnce()
                    delay(TICK_INTERVAL_MS)
                }
            }
        }
        updateNotification()
    }

    private fun tickOnce() {
        var speed = 0.0
        var bearing = 0.0
        var snapshot: RouteSimulationSnapshot? = null

        synchronized(stateLock) {
            val sim = routeSimulator
            if (sim != null) {
                snapshot = if (routePaused) {
                    sim.currentSnapshot()
                } else {
                    sim.step(TICK_INTERVAL_MS)
                }
                snapshot?.let { snap ->
                    currentPoint = snap.point
                    speed = if (routePaused) 0.0 else snap.speedMps
                    bearing = snap.bearingDegrees
                    if (snap.isFinished && !sim.loop) {
                        routePaused = true
                    }
                }
            }
        }

        val ok = pushCurrentMockLocation(speed, bearing)
        if (!ok) {
            stopMockingAndSelf("Mock location permission revoked in Developer Options")
            return
        }
        publishStateSnapshot(speed, bearing, snapshot)
        updateNotification()
    }

    private fun publishStateSnapshot(speed: Double, bearing: Double, snap: RouteSimulationSnapshot?) {
        val snapshot = synchronized(stateLock) {
            val sim = routeSimulator
            val activeSnap = snap ?: sim?.currentSnapshot()
            MockLocationState(
                isMocking = providersRegistered,
                point = currentPoint,
                speedMps = speed,
                bearingDegrees = bearing,
                isRouteMode = sim != null,
                isRoutePaused = routePaused,
                routeName = routeName,
                routeSpeedMultiplier = sim?.speedMultiplier ?: 1f,
                routeLoop = sim?.loop ?: false,
                routeProgress = activeSnap?.progressFraction ?: 0f,
                routeSegmentIndex = activeSnap?.segmentIndex ?: 0,
                routeTotalSegments = activeSnap?.totalSegments ?: 0,
                jitterEnabled = jitterEnabled,
                lastError = null,
            )
        }
        _state.value = snapshot
    }

    private fun ensureTestProviders(): Boolean {
        if (providersRegistered) return true
        val lm = locationManager ?: return false
        return try {
            registerSingleProvider(lm, LocationManager.GPS_PROVIDER, fine = true)
            runCatching { registerSingleProvider(lm, LocationManager.NETWORK_PROVIDER, fine = false) }
            providersRegistered = true
            true
        } catch (se: SecurityException) {
            Logs.w("MockLocationService: SecurityException adding test provider", se)
            false
        } catch (t: Throwable) {
            Logs.w("MockLocationService: Failed to add test provider", t)
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun registerSingleProvider(lm: LocationManager, provider: String, fine: Boolean) {
        runCatching { lm.removeTestProvider(provider) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val props = android.location.provider.ProviderProperties.Builder()
                .setHasNetworkRequirement(!fine)
                .setHasSatelliteRequirement(fine)
                .setHasCellRequirement(false)
                .setHasMonetaryCost(false)
                .setHasAltitudeSupport(true)
                .setHasSpeedSupport(true)
                .setHasBearingSupport(true)
                .setPowerUsage(android.location.provider.ProviderProperties.POWER_USAGE_LOW)
                .setAccuracy(
                    if (fine) android.location.provider.ProviderProperties.ACCURACY_FINE
                    else android.location.provider.ProviderProperties.ACCURACY_COARSE,
                )
                .build()
            lm.addTestProvider(provider, props)
        } else {
            @Suppress("DEPRECATION")
            lm.addTestProvider(
                provider,
                !fine,
                fine,
                false,
                false,
                true,
                true,
                true,
                Criteria.POWER_LOW,
                if (fine) Criteria.ACCURACY_FINE else Criteria.ACCURACY_COARSE,
            )
        }
        lm.setTestProviderEnabled(provider, true)
    }

    private fun pushCurrentMockLocation(speedMps: Double, bearingDeg: Double): Boolean {
        val lm = locationManager ?: return false
        val (basePoint, useJitter) = synchronized(stateLock) {
            currentPoint to jitterEnabled
        }
        val maxJitter = when {
            !useJitter -> 0.0
            speedMps > 0.5 -> 0.8
            else -> 1.6
        }
        val (lat, lon, alt) = GeoMath.applyJitter(
            lat = basePoint.latitude,
            lon = basePoint.longitude,
            altitude = basePoint.altitudeMeters,
            maxHorizontalMeters = maxJitter,
        )

        return try {
            val nowMs = System.currentTimeMillis()
            val nowElapsed = SystemClock.elapsedRealtimeNanos()
            val gpsLoc = buildLocation(
                provider = LocationManager.GPS_PROVIDER,
                lat = lat,
                lon = lon,
                alt = alt,
                accuracyMeters = 3.8f,
                speedMps = speedMps.toFloat(),
                bearingDeg = bearingDeg.toFloat(),
                timeMs = nowMs,
                elapsedNanos = nowElapsed,
            )
            lm.setTestProviderLocation(LocationManager.GPS_PROVIDER, gpsLoc)

            runCatching {
                val netLoc = buildLocation(
                    provider = LocationManager.NETWORK_PROVIDER,
                    lat = lat,
                    lon = lon,
                    alt = alt,
                    accuracyMeters = 20.0f,
                    speedMps = speedMps.toFloat(),
                    bearingDeg = bearingDeg.toFloat(),
                    timeMs = nowMs,
                    elapsedNanos = nowElapsed,
                )
                lm.setTestProviderLocation(LocationManager.NETWORK_PROVIDER, netLoc)
            }
            true
        } catch (se: SecurityException) {
            Logs.w("MockLocationService: SecurityException setting test location", se)
            false
        } catch (e: Exception) {
            Logs.w("MockLocationService: Failed setting test location", e)
            false
        }
    }

    private fun buildLocation(
        provider: String,
        lat: Double,
        lon: Double,
        alt: Double,
        accuracyMeters: Float,
        speedMps: Float,
        bearingDeg: Float,
        timeMs: Long,
        elapsedNanos: Long,
    ): Location {
        return Location(provider).apply {
            latitude = lat
            longitude = lon
            altitude = alt
            accuracy = accuracyMeters
            speed = speedMps.coerceAtLeast(0f)
            bearing = ((bearingDeg % 360f) + 360f) % 360f
            time = timeMs
            elapsedRealtimeNanos = elapsedNanos
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                verticalAccuracyMeters = if (provider == LocationManager.GPS_PROVIDER) 4.0f else 15.0f
                speedAccuracyMetersPerSecond = 0.5f
                bearingAccuracyDegrees = 2.0f
            }
        }
    }

    private fun removeTestProviders() {
        val lm = locationManager ?: return
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching { lm.setTestProviderEnabled(provider, false) }
            runCatching { lm.removeTestProvider(provider) }
        }
        providersRegistered = false
    }

    private fun stopMockingAndSelf(errorMessage: String? = null) {
        tickerJob?.cancel()
        tickerJob = null
        removeTestProviders()
        _state.value = _state.value.copy(
            isMocking = false,
            isRouteMode = false,
            isRoutePaused = false,
            speedMps = 0.0,
            lastError = errorMessage,
        )
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        tickerJob?.cancel()
        removeTestProviders()
        _state.value = _state.value.copy(
            isMocking = false,
            isRouteMode = false,
            isRoutePaused = false,
            speedMps = 0.0,
        )
        scope.cancel()
        super.onDestroy()
    }

    @SuppressLint("InlinedApi")
    private fun promoteToForeground(): Boolean {
        val notification = buildNotification()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (se: SecurityException) {
            Logs.w("MockLocationService: unable to start foreground location service", se)
            false
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Mock GPS Location",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
                description = "Rootless mock GPS location service"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val st = synchronized(stateLock) {
            val sim = routeSimulator
            Triple(currentPoint, sim != null, sim?.speedMultiplier ?: 1f)
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, GpsLocatorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MockLocationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val coords = GeoMath.formatWgs84(st.first.latitude, st.first.longitude, 5)
        val title = if (st.second) {
            val mult = if (routePaused) "Paused" else "${st.third}x"
            "GPS Route ($mult) · ${routeName.ifBlank { "Active" }}"
        } else {
            val place = st.first.name.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
            "Mock GPS Active · $place$coords"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_baseline_push_pin_24)
            .setContentTitle(title)
            .setContentText(coords)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(R.drawable.ic_notification_stop, "Stop", stopIntent)
            .build()
    }
}
