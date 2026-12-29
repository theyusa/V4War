package io.nekohasekai.sagernet.ui.gps

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.ActivityGpsLocatorBinding
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.startFilesForResult
import io.nekohasekai.sagernet.tools.gps.CityQuickIndex
import io.nekohasekai.sagernet.tools.gps.FavoriteLocation
import io.nekohasekai.sagernet.tools.gps.FloatingJoystickService
import io.nekohasekai.sagernet.tools.gps.GeoMath
import io.nekohasekai.sagernet.tools.gps.GeoSearchResult
import io.nekohasekai.sagernet.tools.gps.GpsPoint
import io.nekohasekai.sagernet.tools.gps.GpsRepository
import io.nekohasekai.sagernet.tools.gps.GpxKmlCodec
import io.nekohasekai.sagernet.tools.gps.MockLocationService
import io.nekohasekai.sagernet.tools.gps.MockLocationSetupHelper
import io.nekohasekai.sagernet.tools.gps.MockLocationState
import io.nekohasekai.sagernet.tools.gps.NominatimGeocoder
import io.nekohasekai.sagernet.tools.gps.RouteSimulator
import io.nekohasekai.sagernet.tools.gps.SavedRoute
import io.nekohasekai.sagernet.ui.SaveDocument
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.widget.applyInsetMargin
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.applyInsetPadding
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * M3 Expressive GPS Locator screen featuring OpenStreetMap pin/route editing,
 * rootless mock location control, offline + Nominatim search, Favorites/History,
 * GPX/KML import/export, 1x–5x route playback, Floating Joystick toggle,
 * and "Match Active VPN Exit Location".
 */
class GpsLocatorActivity : ThemedActivity() {

    private lateinit var binding: ActivityGpsLocatorBinding
    private lateinit var repository: GpsRepository

    private var pinMarker: Marker? = null
    private var routePolyline: Polyline? = null
    private val waypointMarkers = mutableListOf<Marker>()

    private var currentPin: GpsPoint = GpsPoint(41.0082, 28.9784, 32.0, "Istanbul")
    private var draftRoutePoints = mutableListOf<GpsPoint>()
    private lateinit var draftRouteName: String
    private var draftSpeedMultiplier = 1f
    private var draftBaseSpeedMps = RouteSimulator.DEFAULT_BASE_SPEED_MPS
    private var draftWaypointPauseSec = 0.0
    private var draftLoop = false
    private var routeTapMode = false
    private var nightMapEnabled = false

    private var vpnMatchJob: Job? = null
    private var pendingActionAfterPermission: (() -> Unit)? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val locGranted = MockLocationSetupHelper.hasLocationPermissions(this) ||
            results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val pending = pendingActionAfterPermission
        pendingActionAfterPermission = null
        if (locGranted) {
            pending?.invoke()
        } else {
            snackbar(getString(R.string.gps_ui_location_needed)).show()
        }
    }

    private val importRouteLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        uri ?: return@registerForActivityResult
        runCatching {
            val nameHint = uri.lastPathSegment.orEmpty()
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val points = GpxKmlCodec.decodeAuto(text, nameHint)
            if (points.size < 2) {
                snackbar(getString(R.string.gps_ui_no_route)).show()
            } else {
                draftRoutePoints.clear()
                draftRoutePoints.addAll(points)
                draftRouteName = nameHint.substringAfterLast('/').substringBeforeLast('.').ifBlank { getString(R.string.gps_ui_import_title) }
                routeTapMode = false
                renderRouteOnMap(centerOnRoute = true)
                renderRoutePlaybackBar()
                snackbar(getString(R.string.gps_ui_import_done, points.size, GeoMath.formatDistance(GeoMath.totalDistanceMeters(points)))).show()
            }
        }.onFailure { e ->
            snackbar(getString(R.string.gps_ui_import_fail, e.message.orEmpty())).show()
        }
    }

    private val exportGpxLauncher = registerForActivityResult(
        SaveDocument("application/gpx+xml"),
    ) { uri ->
        uri ?: return@registerForActivityResult
        runCatching {
            val gpx = GpxKmlCodec.encodeGpx(draftRouteName, draftRoutePoints)
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(gpx) }
            snackbar(getString(R.string.gps_ui_export_gpx_ok)).show()
        }.onFailure { e ->
            snackbar(getString(R.string.gps_ui_export_failed, e.message.orEmpty())).show()
        }
    }

    private val exportKmlLauncher = registerForActivityResult(
        SaveDocument("application/vnd.google-earth.kml+xml"),
    ) { uri ->
        uri ?: return@registerForActivityResult
        runCatching {
            val kml = GpxKmlCodec.encodeKml(draftRouteName, draftRoutePoints)
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(kml) }
            snackbar(getString(R.string.gps_ui_export_kml_ok)).show()
        }.onFailure { e ->
            snackbar(getString(R.string.gps_ui_export_failed, e.message.orEmpty())).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        draftRouteName = getString(R.string.gps_ui_custom_route)
        configureOsmdroid()

        binding = ActivityGpsLocatorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = GpsRepository(this)
        currentPin = repository.getLastPin()
        nightMapEnabled = repository.nightMapFilter ?: Theme.usingNightMode(this)
        repository.getSavedRoutes().firstOrNull()?.let { latest ->
            draftRouteName = latest.name
            draftRoutePoints.addAll(latest.points)
            draftLoop = latest.loop
            draftSpeedMultiplier = latest.speedMultiplier
            draftBaseSpeedMps = latest.baseSpeedMps
            draftWaypointPauseSec = latest.waypointPauseSeconds
        }

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_gps_locator),
        )
        binding.cardBottomControls.applyInsetMargin(bottom = true, horizontal = true)

        styleUi()
        initMap()
        bindControls()
        observeServices()
        refreshSetupBanner()
        renderCoordinates()
        renderRouteOnMap(centerOnRoute = false)
        renderRoutePlaybackBar()
    }

    private fun configureOsmdroid() {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = appUserAgent()
        val base = File(cacheDir, "osmdroid").apply { mkdirs() }
        val tiles = File(base, "tiles").apply { mkdirs() }
        cfg.osmdroidBasePath = base
        cfg.osmdroidTileCache = tiles
    }

    private fun styleUi() {
        binding.cardBottomControls.applyInsetPadding(bottom = true)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardMockSetupBanner, cornerRadiusDp = 18f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardMapContainer, cornerRadiusDp = 22f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardBottomControls, cornerRadiusDp = 22f)

        val warnColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val warnContainer = ColorUtils.setAlphaComponent(warnColor, if (Theme.usingNightMode(this)) 42 else 28)
        ExpressiveSettingsHelper.applySquircleIcon(
            binding.iconSetupWarning,
            R.drawable.ic_baseline_warning_24,
            sizeDp = 36,
            iconSizeDp = 18,
            customContainerColor = warnContainer,
            customIconColor = warnColor,
        )
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconGpsPin, R.drawable.ic_baseline_push_pin_24, sizeDp = 38, iconSizeDp = 19)

        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.boxCoordinates, cornerRadiusDp = 14f, strokeAlpha = 140)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.boxRoutePlayback, cornerRadiusDp = 14f, strokeAlpha = 140)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeMockStatus)
        ExpressiveSettingsHelper.styleExpressiveBadge(
            binding.badgeRouteTapMode,
            accentColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO),
            cornerRadiusDp = 14f,
        )

        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnOpenDevSettings)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnToggleMock)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnMatchVpnExit)
        listOf(
            binding.btnZoomIn,
            binding.btnZoomOut,
            binding.btnRecenterPin,
            binding.btnToggleMapTheme,
        ).forEach { btn ->
            ExpressiveSettingsHelper.styleOutlinedButton(btn)
            btn.setBackgroundColor(ColorUtils.setAlphaComponent(Theme.resolveCardBackground(this), 235))
        }

        ExpressiveSettingsHelper.styleExpressiveChips(binding.root)

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val track = ColorUtils.setAlphaComponent(accent, 45)
        binding.progressGpsLoading.setIndicatorColor(accent)
        binding.progressGpsLoading.trackColor = track
        binding.progressRoute.setIndicatorColor(accent)
        binding.progressRoute.trackColor = track

        binding.chipJitter.isChecked = repository.jitterEnabled
        binding.chipJoystick.isChecked = FloatingJoystickService.running.value
    }

    private fun initMap() {
        val map = binding.mapView
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.controller.setZoom(13.5)
        map.controller.setCenter(GeoPoint(currentPin.latitude, currentPin.longitude))
        applyMapNightFilter()

        val eventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                if (routeTapMode) {
                    appendRouteWaypoint(
                        GpsPoint(
                            latitude = p.latitude,
                            longitude = p.longitude,
                            altitudeMeters = currentPin.altitudeMeters,
                            name = getString(R.string.gps_ui_waypoint, draftRoutePoints.size + 1),
                        ),
                    )
                } else {
                    movePinTo(
                        GpsPoint(
                            latitude = p.latitude,
                            longitude = p.longitude,
                            altitudeMeters = currentPin.altitudeMeters,
                            name = getString(R.string.gps_ui_map_pin),
                        ),
                        zoomTo = null,
                        recordSource = "Map Tap",
                    )
                }
                return true
            }

            override fun longPressHelper(p: GeoPoint): Boolean {
                movePinTo(
                    GpsPoint(
                        latitude = p.latitude,
                        longitude = p.longitude,
                        altitudeMeters = currentPin.altitudeMeters,
                        name = getString(R.string.gps_ui_map_pin),
                    ),
                    zoomTo = null,
                    recordSource = getString(R.string.gps_ui_map_pin),
                )
                return true
            }
        })
        map.overlays.add(0, eventsOverlay)

        val marker = Marker(map).apply {
            position = GeoPoint(currentPin.latitude, currentPin.longitude)
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            title = currentPin.name.ifBlank { getString(R.string.gps_ui_mock_pin) }
            isDraggable = true
            setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                override fun onMarkerDrag(marker: Marker) {
                    val pos = marker.position
                    binding.textCoordinates.text = formatCoordsLine(pos.latitude, pos.longitude, currentPin.altitudeMeters)
                }

                override fun onMarkerDragEnd(marker: Marker) {
                    val pos = marker.position
                    movePinTo(
                        GpsPoint(
                            latitude = pos.latitude,
                            longitude = pos.longitude,
                            altitudeMeters = currentPin.altitudeMeters,
                            name = getString(R.string.gps_ui_dragged),
                        ),
                        zoomTo = null,
                        recordSource = "Drag Pin",
                    )
                }

                override fun onMarkerDragStart(marker: Marker) {
                    HapticHelper.perform(this@GpsLocatorActivity, map, HapticHelper.HapticKind.SELECTION)
                }
            })
        }
        pinMarker = marker
        map.overlays.add(marker)
    }

    private fun applyMapNightFilter() {
        val overlay = binding.mapView.overlayManager.tilesOverlay
        if (nightMapEnabled) {
            // Invert RGB while keeping contrast readable for OSM tiles in dark/AMOLED themes
            val invert = floatArrayOf(
                -0.88f, 0f, 0f, 0f, 235f,
                0f, -0.88f, 0f, 0f, 235f,
                0f, 0f, -0.88f, 0f, 235f,
                0f, 0f, 0f, 1f, 0f,
            )
            overlay.setColorFilter(ColorMatrixColorFilter(ColorMatrix(invert)))
        } else {
            overlay.setColorFilter(null)
        }
        binding.mapView.invalidate()
    }

    private fun bindControls() {
        binding.btnOpenDevSettings.setOnClickListener {
            MockLocationSetupHelper.openDeveloperSettings(this)
        }
        binding.btnZoomIn.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            binding.mapView.controller.zoomIn()
        }
        binding.btnZoomOut.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            binding.mapView.controller.zoomOut()
        }
        binding.btnRecenterPin.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            binding.mapView.controller.animateTo(GeoPoint(currentPin.latitude, currentPin.longitude))
        }
        binding.btnToggleMapTheme.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TOGGLE)
            nightMapEnabled = !nightMapEnabled
            repository.nightMapFilter = nightMapEnabled
            applyMapNightFilter()
        }
        binding.badgeRouteTapMode.setOnClickListener {
            routeTapMode = false
            binding.badgeRouteTapMode.visibility = View.GONE
        }

        binding.boxCoordinates.setOnClickListener { showWgs84InputDialog() }
        binding.btnEditWgs84.setOnClickListener { showWgs84InputDialog() }

        binding.btnToggleMock.setOnClickListener {
            val mocking = MockLocationService.state.value.isMocking
            if (mocking) {
                MockLocationService.stop(this)
            } else {
                ensureReadyAndRun {
                    MockLocationService.startStatic(this, currentPin, repository.jitterEnabled)
                    repository.recordHistory(
                        currentPin.name.ifBlank { "Mock Start" },
                        currentPin.latitude,
                        currentPin.longitude,
                        "Mock GPS",
                    )
                }
            }
        }

        binding.btnMatchVpnExit.setOnClickListener { matchActiveVpnExitLocation() }
        binding.chipSearchPlace.setOnClickListener { showSearchSheet() }
        binding.chipFavoritesHistory.setOnClickListener { showFavoritesHistorySheet() }
        binding.chipRouteEditor.setOnClickListener { showRouteEditorSheet() }
        binding.chipAddFavorite.setOnClickListener { showAddFavoriteDialog(currentPin) }

        binding.chipJitter.setOnCheckedChangeListener { _, checked ->
            repository.jitterEnabled = checked
            MockLocationService.setJitterEnabled(this, checked)
        }

        binding.chipJoystick.setOnClickListener {
            toggleFloatingJoystick()
        }

        binding.btnRouteSpeed.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.SELECTION)
            val next = when {
                draftSpeedMultiplier < 2f -> 2f
                draftSpeedMultiplier < 3f -> 3f
                draftSpeedMultiplier < 4f -> 4f
                draftSpeedMultiplier < 5f -> 5f
                else -> 1f
            }
            draftSpeedMultiplier = next
            MockLocationService.setRouteSpeedMultiplier(this, next)
            renderRoutePlaybackBar()
        }

        binding.btnRouteLoop.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TOGGLE)
            draftLoop = !draftLoop
            MockLocationService.setRouteLoop(this, draftLoop)
            renderRoutePlaybackBar()
        }

        binding.btnRoutePlayPause.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            val st = MockLocationService.state.value
            if (st.isMocking && st.isRouteMode) {
                if (st.isRoutePaused) MockLocationService.resumeRoute(this)
                else MockLocationService.pauseRoute(this)
            } else {
                startDraftRoutePlayback()
            }
        }

        binding.btnRouteStop.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            if (MockLocationService.state.value.isRouteMode) {
                MockLocationService.stopRoute(this)
            } else {
                draftRoutePoints.clear()
                routeTapMode = false
                binding.badgeRouteTapMode.visibility = View.GONE
                renderRouteOnMap(centerOnRoute = false)
                renderRoutePlaybackBar()
            }
        }
    }

    private fun observeServices() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    MockLocationService.state.collect { st ->
                        if (st.isMocking) {
                            currentPin = st.point
                            repository.saveLastPin(st.point)
                            pinMarker?.position = GeoPoint(st.point.latitude, st.point.longitude)
                            if (st.isRouteMode && !st.isRoutePaused) {
                                binding.mapView.controller.animateTo(GeoPoint(st.point.latitude, st.point.longitude))
                            }
                            binding.mapView.invalidate()
                        }
                        if (st.isRouteMode) {
                            draftSpeedMultiplier = st.routeSpeedMultiplier
                            draftLoop = st.routeLoop
                        }
                        st.lastError?.let { err ->
                            snackbar(err).show()
                        }
                        renderCoordinates()
                        renderMockStatusUi(st)
                        renderRoutePlaybackBar()
                    }
                }
                launch {
                    FloatingJoystickService.running.collect { running ->
                        binding.chipJoystick.isChecked = running
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
        refreshSetupBanner()
    }

    override fun onPause() {
        binding.mapView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        vpnMatchJob?.cancel()
        super.onDestroy()
    }

    private fun refreshSetupBanner() {
        val selected = MockLocationSetupHelper.isMockLocationAppSelected(this)
        binding.cardMockSetupBanner.visibility = if (selected) View.GONE else View.VISIBLE
    }

    private fun ensureReadyAndRun(action: () -> Unit) {
        if (!MockLocationSetupHelper.hasLocationPermissions(this)) {
            pendingActionAfterPermission = {
                ensureReadyAndRun(action)
            }
            val perms = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            permissionLauncher.launch(perms)
            return
        }
        if (!MockLocationSetupHelper.isMockLocationAppSelected(this)) {
            refreshSetupBanner()
            val dlg = MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.gps_ui_setup_prompt))
                .setMessage(getString(R.string.gps_ui_setup_steps))
                .setPositiveButton(getString(R.string.gps_ui_developer)) { _, _ ->
                    MockLocationSetupHelper.openDeveloperSettings(this)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            ExpressiveSettingsHelper.styleExpressiveAlertDialog(dlg)
            return
        }
        action()
    }

    private fun toggleFloatingJoystick() {
        if (FloatingJoystickService.running.value) {
            FloatingJoystickService.stop(this)
            binding.chipJoystick.isChecked = false
            return
        }
        if (!MockLocationSetupHelper.canDrawOverlays(this)) {
            binding.chipJoystick.isChecked = false
            val dlg = MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.gps_ui_overlay_needed))
                .setMessage(getString(R.string.gps_ui_overlay_explain))
                .setPositiveButton(getString(R.string.gps_ui_settings_open)) { _, _ ->
                    MockLocationSetupHelper.openOverlaySettings(this)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            ExpressiveSettingsHelper.styleExpressiveAlertDialog(dlg)
            return
        }
        if (!FloatingJoystickService.start(this)) {
            binding.chipJoystick.isChecked = false
            snackbar(getString(R.string.gps_ui_overlay_fail)).show()
        }
    }

    private fun matchActiveVpnExitLocation() {
        if (!DataStore.serviceState.connected) {
            snackbar(getString(R.string.gps_ui_connect_first)).show()
            return
        }
        vpnMatchJob?.cancel()
        binding.progressGpsLoading.visibility = View.VISIBLE
        binding.btnMatchVpnExit.isEnabled = false

        vpnMatchJob = lifecycleScope.launch {
            val result = NominatimGeocoder.queryActiveVpnExitLocation(this@GpsLocatorActivity)
            binding.progressGpsLoading.visibility = View.GONE
            binding.btnMatchVpnExit.isEnabled = true

            result.onSuccess { exit ->
                val placeLabel = listOf(exit.city, exit.countryCode.ifBlank { exit.country })
                    .filter { it.isNotBlank() }
                    .joinToString(", ")
                    .ifBlank { "VPN Exit ${exit.ip}" }
                val target = GpsPoint(
                    latitude = exit.latitude,
                    longitude = exit.longitude,
                    altitudeMeters = currentPin.altitudeMeters,
                    name = placeLabel,
                )
                movePinTo(target, zoomTo = 12.0, recordSource = "VPN Exit (${exit.ip})")
                snackbar(getString(R.string.gps_ui_matched, placeLabel, exit.ip, exit.source)).show()
            }.onFailure { e ->
                snackbar(e.message ?: getString(R.string.gps_ui_exit_fail)).show()
            }
        }
    }

    private fun movePinTo(point: GpsPoint, zoomTo: Double? = 13.5, recordSource: String? = null) {
        val normalized = point.copy(
            latitude = GeoMath.clampLatitude(point.latitude),
            longitude = GeoMath.normalizeLongitude(point.longitude),
        )
        currentPin = normalized
        repository.saveLastPin(normalized)
        if (!recordSource.isNullOrBlank()) {
            repository.recordHistory(
                normalized.name.ifBlank { GeoMath.formatWgs84(normalized.latitude, normalized.longitude, 4) },
                normalized.latitude,
                normalized.longitude,
                recordSource,
            )
        }
        val gp = GeoPoint(normalized.latitude, normalized.longitude)
        pinMarker?.apply {
            position = gp
            title = normalized.name.ifBlank { getString(R.string.gps_pinned_location) }
        }
        if (zoomTo != null) {
            binding.mapView.controller.setZoom(zoomTo)
            binding.mapView.controller.animateTo(gp)
        }
        binding.mapView.invalidate()
        renderCoordinates()

        if (MockLocationService.state.value.isMocking && !MockLocationService.state.value.isRouteMode) {
            MockLocationService.updateLocation(this, normalized)
        }
    }

    private fun renderCoordinates() {
        binding.textPinLabel.text = currentPin.name.ifBlank { getString(R.string.gps_pinned_location) }
        binding.textCoordinates.text = formatCoordsLine(
            currentPin.latitude,
            currentPin.longitude,
            currentPin.altitudeMeters,
        )
    }

    private fun formatCoordsLine(lat: Double, lon: Double, alt: Double): String {
        return String.format(
            Locale.US,
            "%s · %.0f m",
            GeoMath.formatWgs84(lat, lon, 6),
            alt,
        )
    }

    private fun renderMockStatusUi(st: MockLocationState) {
        val role = when {
            !st.isMocking -> ExpressiveSettingsHelper.SemanticRole.NEUTRAL
            st.isRouteMode && st.isRoutePaused -> ExpressiveSettingsHelper.SemanticRole.WARNING
            else -> ExpressiveSettingsHelper.SemanticRole.SUCCESS
        }
        val color = ExpressiveSettingsHelper.resolveSemanticColor(this, role)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeMockStatus, accentColor = color)

        binding.badgeMockStatus.text = when {
            !st.isMocking -> getString(R.string.gps_status_standby)
            st.isRouteMode && st.isRoutePaused -> getString(R.string.gps_ui_paused)
            st.isRouteMode -> getString(R.string.gps_ui_route_label) + String.format(Locale.US, " %.0fx", st.routeSpeedMultiplier)
            else -> getString(R.string.gps_status_mocking)
        }
        binding.btnToggleMock.text = if (st.isMocking) getString(R.string.gps_stop_mock) else getString(R.string.gps_start_mock)
        binding.btnToggleMock.setIconResource(
            if (st.isMocking) R.drawable.ic_notification_stop else R.drawable.ic_baseline_location_on_24,
        )
        val btnBg = if (st.isMocking) {
            ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        } else {
            ExpressiveSettingsHelper.resolveAccentColor(this)
        }
        val btnFg = ExpressiveSettingsHelper.contrastOnColor(btnBg)
        binding.btnToggleMock.backgroundTintList = android.content.res.ColorStateList.valueOf(btnBg)
        binding.btnToggleMock.setTextColor(btnFg)
        binding.btnToggleMock.iconTint = android.content.res.ColorStateList.valueOf(btnFg)
    }

    private fun renderRoutePlaybackBar() {
        val st = MockLocationService.state.value
        val hasDraft = draftRoutePoints.size >= 2
        if (!st.isRouteMode && !hasDraft) {
            binding.boxRoutePlayback.visibility = View.GONE
            return
        }
        binding.boxRoutePlayback.visibility = View.VISIBLE

        val mult = if (st.isRouteMode) st.routeSpeedMultiplier else draftSpeedMultiplier
        val loop = if (st.isRouteMode) st.routeLoop else draftLoop
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val neutral = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.NEUTRAL)

        binding.btnRouteSpeed.text = String.format(Locale.US, "%.0fx", mult)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.btnRouteSpeed, accentColor = accent)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.btnRouteLoop, accentColor = if (loop) accent else neutral)

        if (st.isRouteMode) {
            val pct = (st.routeProgress * 100f).toInt()
            val segInfo = if (st.routeTotalSegments > 0) "WP ${st.routeSegmentIndex + 1}/${st.routeTotalSegments + 1}" else ""
            binding.textRouteStatus.text = "${st.routeName.ifBlank { getString(R.string.gps_ui_route_label) }} · $segInfo ($pct%)"
            binding.progressRoute.progress = (st.routeProgress * 1000f).toInt().coerceIn(0, 1000)
            binding.btnRoutePlayPause.setImageResource(
                if (st.isRoutePaused) R.drawable.ic_notification_next else R.drawable.ic_baseline_timelapse_24,
            )
        } else {
            val dist = GeoMath.formatDistance(GeoMath.totalDistanceMeters(draftRoutePoints))
            binding.textRouteStatus.text = getString(R.string.gps_ui_route_info, draftRouteName, draftRoutePoints.size, dist)
            binding.progressRoute.progress = 0
            binding.btnRoutePlayPause.setImageResource(R.drawable.ic_notification_next)
        }
    }

    private fun appendRouteWaypoint(point: GpsPoint) {
        draftRoutePoints.add(point)
        renderRouteOnMap(centerOnRoute = false)
        renderRoutePlaybackBar()
        HapticHelper.perform(this, binding.mapView, HapticHelper.HapticKind.SELECTION)
    }

    private fun renderRouteOnMap(centerOnRoute: Boolean) {
        val map = binding.mapView
        routePolyline?.let { map.overlays.remove(it) }
        routePolyline = null
        waypointMarkers.forEach { map.overlays.remove(it) }
        waypointMarkers.clear()

        if (draftRoutePoints.isNotEmpty()) {
            val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
            val geoPts = draftRoutePoints.map { GeoPoint(it.latitude, it.longitude) }
            if (geoPts.size >= 2) {
                val poly = Polyline(map).apply {
                    setPoints(geoPts)
                    outlinePaint.color = accent
                    outlinePaint.strokeWidth = dp2px(4).toFloat()
                }
                routePolyline = poly
                map.overlays.add(1.coerceAtMost(map.overlays.size), poly)
            }
            draftRoutePoints.forEachIndexed { idx, wp ->
                val m = Marker(map).apply {
                    position = GeoPoint(wp.latitude, wp.longitude)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    title = wp.name.ifBlank { getString(R.string.gps_ui_waypoint, idx + 1) }
                }
                waypointMarkers.add(m)
                map.overlays.add(m)
            }
            if (centerOnRoute) {
                val first = geoPts.first()
                map.controller.setZoom(13.0)
                map.controller.animateTo(first)
            }
        }
        map.invalidate()
    }

    private fun startDraftRoutePlayback() {
        if (draftRoutePoints.size < 2) {
            snackbar(getString(R.string.gps_ui_play_min)).show()
            return
        }
        ensureReadyAndRun {
            val route = SavedRoute(
                id = UUID.randomUUID().toString(),
                name = draftRouteName.ifBlank { getString(R.string.gps_ui_route_label) },
                points = draftRoutePoints.toList(),
                loop = draftLoop,
                speedMultiplier = draftSpeedMultiplier,
                baseSpeedMps = draftBaseSpeedMps,
                waypointPauseSeconds = draftWaypointPauseSec,
            )
            MockLocationService.startRoute(this, route)
        }
    }

    private fun showWgs84InputDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(20), dp2px(12), dp2px(20), dp2px(4))
        }
        val inputCoords = EditText(this).apply {
            hint = "lat, lon (e.g. 41.0082, 28.9784)"
            setText(GeoMath.formatWgs84(currentPin.latitude, currentPin.longitude, 6))
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        val inputAlt = EditText(this).apply {
            hint = getString(R.string.gps_ui_altitude_hint)
            setText(String.format(Locale.US, "%.1f", currentPin.altitudeMeters))
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
        }
        container.addView(inputCoords)
        container.addView(inputAlt)

        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.gps_ui_wgs_title))
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val parsed = GeoMath.parseWgs84(inputCoords.text?.toString().orEmpty())
                if (parsed == null) {
                    snackbar(getString(R.string.gps_ui_wgs_invalid)).show()
                    return@setPositiveButton
                }
                val alt = inputAlt.text?.toString()?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: currentPin.altitudeMeters
                movePinTo(
                    GpsPoint(parsed.first, parsed.second, alt, "WGS84 Input"),
                    zoomTo = 14.0,
                    recordSource = "WGS84 Input",
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        ExpressiveSettingsHelper.styleExpressiveAlertDialog(dlg)
    }

    private fun showSearchSheet() {
        val dialog = createThemedBottomSheet()
        val root = createSheetRootLayout()
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)

        root.addView(createSheetHeader(getString(R.string.gps_ui_place_search)))

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val editSearch = EditText(this).apply {
            hint = getString(R.string.gps_ui_place_hint)
            setTextColor(primaryInk)
            setHintTextColor(secondaryInk)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnOnline = MaterialButton(this).apply {
            text = getString(R.string.gps_ui_online)
            minHeight = dp2px(38)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp2px(12)
            ExpressiveSettingsHelper.stylePrimaryButton(this)
        }
        searchRow.addView(editSearch)
        searchRow.addView(btnOnline)
        root.addView(searchRow)

        val statusLabel = TextView(this).apply {
            text = getString(R.string.gps_ui_index_label)
            textSize = 11.5f
            setTextColor(secondaryInk)
            setPadding(0, dp2px(6), 0, dp2px(8))
        }
        root.addView(statusLabel)

        val resultsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp2px(320))
            addView(resultsContainer)
        }
        root.addView(scroll)

        fun renderSearchList(items: List<GeoSearchResult>) {
            resultsContainer.removeAllViews()
            if (items.isEmpty()) {
                resultsContainer.addView(TextView(this).apply {
                    text = getString(R.string.gps_ui_no_places)
                    setTextColor(secondaryInk)
                    setPadding(dp2px(4), dp2px(12), dp2px(4), dp2px(12))
                })
                return
            }
            for (item in items) {
                val row = createSheetRowCard(
                    title = item.displayName,
                    subtitle = "${item.subtitle} · ${GeoMath.formatWgs84(item.latitude, item.longitude, 4)}",
                    badgeText = if (item.isOffline) getString(R.string.gps_ui_offline) else "OSM",
                    badgeColor = if (item.isOffline) accent else ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO),
                )
                row.setOnClickListener {
                    movePinTo(
                        GpsPoint(item.latitude, item.longitude, currentPin.altitudeMeters, item.displayName),
                        zoomTo = 12.5,
                        recordSource = if (item.isOffline) "City Index" else "OSM Nominatim",
                    )
                    dialog.dismiss()
                }
                resultsContainer.addView(row)
            }
        }

        fun runOnlineSearch() {
            val q = editSearch.text?.toString().orEmpty().trim()
            if (q.isEmpty()) return
            GeoMath.parseWgs84(q)?.let { (lat, lon) ->
                movePinTo(GpsPoint(lat, lon, currentPin.altitudeMeters, getString(R.string.gps_ui_coordinates)), zoomTo = 14.0, recordSource = "WGS84 Search")
                dialog.dismiss()
                return
            }
            statusLabel.text = getString(R.string.gps_ui_searching)
            btnOnline.isEnabled = false
            lifecycleScope.launch {
                val res = NominatimGeocoder.search(q)
                btnOnline.isEnabled = true
                res.onSuccess { list ->
                    statusLabel.text = if (list.isEmpty()) getString(R.string.gps_ui_no_results) else getString(R.string.gps_ui_results, list.size)
                    renderSearchList(list)
                }.onFailure { e ->
                    statusLabel.text = getString(R.string.gps_ui_search_fail, e.message.orEmpty())
                }
            }
        }

        editSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                statusLabel.text = if (q.isBlank()) getString(R.string.gps_ui_local_cities) else getString(R.string.gps_ui_quick_index)
                renderSearchList(CityQuickIndex.search(this@GpsLocatorActivity, q))
            }
        })
        editSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                runOnlineSearch()
                true
            } else false
        }
        btnOnline.setOnClickListener { runOnlineSearch() }

        renderSearchList(CityQuickIndex.search(this, ""))
        dialog.setContentView(
            io.nekohasekai.sagernet.widget.LiveBackgroundView.wrapBottomSheetContent(
                root,
                dp2px(28).toFloat(),
            ),
        )
        dialog.show()
    }

    private fun showFavoritesHistorySheet() {
        val dialog = createThemedBottomSheet()
        val root = createSheetRootLayout()
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)

        root.addView(createSheetHeader(getString(R.string.gps_ui_saved_header)))

        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp2px(8))
        }
        val chipFavs = Chip(this).apply {
            text = getString(R.string.gps_ui_favorites)
            isCheckable = true
            isChecked = true
            ExpressiveSettingsHelper.styleExpressiveChip(this)
        }
        val chipHist = Chip(this).apply {
            text = getString(R.string.gps_ui_history)
            isCheckable = true
            isChecked = false
            ExpressiveSettingsHelper.styleExpressiveChip(this)
        }
        val btnClearOrAdd = MaterialButton(this).apply {
            text = getString(R.string.gps_ui_save_pin)
            minHeight = dp2px(36)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp2px(12)
            ExpressiveSettingsHelper.styleOutlinedButton(this)
        }
        tabRow.addView(chipFavs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp2px(6)
        })
        tabRow.addView(chipHist, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp2px(8)
        })
        tabRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        tabRow.addView(btnClearOrAdd)
        root.addView(tabRow)

        val groupStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp2px(8))
        }
        val groupScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(groupStrip)
        }
        root.addView(groupScroll)

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp2px(330))
            addView(listContainer)
        }
        root.addView(scroll)

        var selectedGroup: String? = null
        var showingHistory = false

        fun refreshList() {
            listContainer.removeAllViews()
            groupStrip.visibility = if (showingHistory) View.GONE else View.VISIBLE
            btnClearOrAdd.text = if (showingHistory) getString(R.string.gps_ui_clear) else getString(R.string.gps_ui_save_pin)

            if (!showingHistory) {
                groupStrip.removeAllViews()
                val groups = listOf<String?>(null) + repository.getFavoriteGroups()
                for (grp in groups) {
                    val chip = Chip(this).apply {
                        text = grp ?: getString(R.string.gps_ui_all)
                        isCheckable = true
                        isChecked = grp == selectedGroup
                        ExpressiveSettingsHelper.styleExpressiveChip(this)
                        setOnClickListener {
                            selectedGroup = grp
                            refreshList()
                        }
                    }
                    groupStrip.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp2px(6)
                    })
                }

                val favs = repository.getFavorites().filter { selectedGroup == null || it.group == selectedGroup }
                if (favs.isEmpty()) {
                    listContainer.addView(TextView(this).apply {
                        text = getString(R.string.gps_ui_no_favs)
                        setTextColor(secondaryInk)
                        setPadding(dp2px(4), dp2px(12), dp2px(4), dp2px(12))
                    })
                    return
                }
                for (fav in favs) {
                    val row = createSheetRowCard(
                        title = fav.name,
                        subtitle = "${fav.group} · ${GeoMath.formatWgs84(fav.latitude, fav.longitude, 5)}",
                        badgeText = getString(R.string.gps_ui_go),
                        badgeColor = accent,
                        onDelete = {
                            repository.deleteFavorite(fav.id)
                            refreshList()
                        },
                    )
                    row.setOnClickListener {
                        movePinTo(
                            GpsPoint(fav.latitude, fav.longitude, fav.altitudeMeters, fav.name),
                            zoomTo = 14.0,
                            recordSource = "Favorite",
                        )
                        dialog.dismiss()
                    }
                    listContainer.addView(row)
                }
            } else {
                val history = repository.getHistory()
                if (history.isEmpty()) {
                    listContainer.addView(TextView(this).apply {
                        text = getString(R.string.gps_ui_no_history)
                        setTextColor(secondaryInk)
                        setPadding(dp2px(4), dp2px(12), dp2px(4), dp2px(12))
                    })
                    return
                }
                for (entry in history) {
                    val row = createSheetRowCard(
                        title = entry.label,
                        subtitle = "${entry.source} · ${GeoMath.formatWgs84(entry.latitude, entry.longitude, 5)}",
                        badgeText = getString(R.string.gps_ui_use),
                        badgeColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO),
                    )
                    row.setOnClickListener {
                        movePinTo(
                            GpsPoint(entry.latitude, entry.longitude, currentPin.altitudeMeters, entry.label),
                            zoomTo = 13.5,
                            recordSource = null,
                        )
                        dialog.dismiss()
                    }
                    listContainer.addView(row)
                }
            }
        }

        chipFavs.setOnClickListener {
            showingHistory = false
            chipFavs.isChecked = true
            chipHist.isChecked = false
            refreshList()
        }
        chipHist.setOnClickListener {
            showingHistory = true
            chipFavs.isChecked = false
            chipHist.isChecked = true
            refreshList()
        }
        btnClearOrAdd.setOnClickListener {
            if (showingHistory) {
                repository.clearHistory()
                refreshList()
            } else {
                dialog.dismiss()
                showAddFavoriteDialog(currentPin)
            }
        }

        refreshList()
        dialog.setContentView(
            io.nekohasekai.sagernet.widget.LiveBackgroundView.wrapBottomSheetContent(
                root,
                dp2px(28).toFloat(),
            ),
        )
        dialog.show()
    }

    private fun showAddFavoriteDialog(point: GpsPoint) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(20), dp2px(10), dp2px(20), dp2px(4))
        }
        val editName = EditText(this).apply {
            hint = getString(R.string.gps_ui_favorite_name)
            setText(point.name.ifBlank { GeoMath.formatWgs84(point.latitude, point.longitude, 4) })
            setSingleLine(true)
        }
        val editGroup = EditText(this).apply {
            hint = getString(R.string.gps_ui_group_hint)
            setText("Default")
            setSingleLine(true)
        }
        layout.addView(editName)
        layout.addView(editGroup)

        val dlg = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.gps_ui_bookmark_title))
            .setView(layout)
            .setPositiveButton(getString(R.string.gps_ui_save)) { _, _ ->
                val name = editName.text?.toString()?.trim().orEmpty().ifBlank { getString(R.string.gps_ui_saved_pin) }
                val group = editGroup.text?.toString()?.trim().orEmpty().ifBlank { "Default" }
                repository.saveFavorite(
                    FavoriteLocation(
                        id = UUID.randomUUID().toString(),
                        name = name,
                        group = group,
                        latitude = point.latitude,
                        longitude = point.longitude,
                        altitudeMeters = point.altitudeMeters,
                    ),
                )
                snackbar(getString(R.string.gps_ui_location_saved, name, group)).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        ExpressiveSettingsHelper.styleExpressiveAlertDialog(dlg)
    }

    private fun showRouteEditorSheet() {
        val dialog = createThemedBottomSheet()
        val root = createSheetRootLayout()
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)

        root.addView(createSheetHeader(getString(R.string.gps_ui_editor)))

        val nameInput = EditText(this).apply {
            hint = getString(R.string.gps_ui_route_hint)
            setText(draftRouteName)
            setSingleLine(true)
            setTextColor(getColorAttr(android.R.attr.textColorPrimary))
            setHintTextColor(secondaryInk)
        }
        root.addView(nameInput)

        fun chipRow() = com.google.android.material.chip.ChipGroup(this).apply {
            isSingleLine = false
            chipSpacingHorizontal = dp2px(5)
            chipSpacingVertical = dp2px(4)
            setPadding(0, dp2px(4), 0, dp2px(4))
        }

        val actionsRow = chipRow()
        root.addView(actionsRow)

        fun addChipAction(label: String, iconRes: Int, onClick: () -> Unit) {
            val c = Chip(this).apply {
                text = label
                isCheckable = false
                setChipIconResource(iconRes)
                isChipIconVisible = true
                ExpressiveSettingsHelper.styleExpressiveChip(this)
                setOnClickListener { onClick() }
            }
            actionsRow.addView(c)
        }

        val summaryText = TextView(this).apply {
            textSize = 12f
            setTextColor(secondaryInk)
            setPadding(0, dp2px(4), 0, dp2px(6))
        }

        val waypointsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }


        fun refreshSheet() {
            val dist = GeoMath.formatDistance(GeoMath.totalDistanceMeters(draftRoutePoints))
            summaryText.text = getString(R.string.gps_ui_summary, draftRoutePoints.size, dist, draftSpeedMultiplier.toInt(), draftBaseSpeedMps, draftWaypointPauseSec.toInt())
            waypointsContainer.removeAllViews()

            if (draftRoutePoints.isNotEmpty()) {
                for ((idx, wp) in draftRoutePoints.withIndex()) {
                    val row = createSheetRowCard(
                        title = "${idx + 1}. ${wp.name.ifBlank { getString(R.string.gps_ui_waypoint, idx + 1) }}",
                        subtitle = GeoMath.formatWgs84(wp.latitude, wp.longitude, 5),
                        badgeText = getString(R.string.gps_ui_pin),
                        badgeColor = accent,
                        onDelete = {
                            draftRoutePoints.removeAt(idx)
                            renderRouteOnMap(centerOnRoute = false)
                            renderRoutePlaybackBar()
                            refreshSheet()
                        },
                    )
                    row.setOnClickListener {
                        movePinTo(wp, zoomTo = 14.0, recordSource = null)
                    }
                    waypointsContainer.addView(row)
                }
            }

            val saved = repository.getSavedRoutes()
            if (saved.isNotEmpty()) {
                waypointsContainer.addView(TextView(this).apply {
                    text = getString(R.string.gps_ui_saved_routes)
                    textSize = 12.5f
                    setTextColor(accent)
                    setPadding(dp2px(4), dp2px(10), dp2px(4), dp2px(4))
                })
                for (sr in saved) {
                    val d = GeoMath.formatDistance(GeoMath.totalDistanceMeters(sr.points))
                    val row = createSheetRowCard(
                        title = sr.name,
                        subtitle = getString(R.string.gps_ui_saved_summary, sr.points.size, d, sr.speedMultiplier.toInt()),
                        badgeText = getString(R.string.gps_ui_load),
                        badgeColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO),
                        onDelete = {
                            repository.deleteRoute(sr.id)
                            refreshSheet()
                        },
                    )
                    row.setOnClickListener {
                        draftRouteName = sr.name
                        nameInput.setText(sr.name)
                        draftRoutePoints.clear()
                        draftRoutePoints.addAll(sr.points)
                        draftLoop = sr.loop
                        draftSpeedMultiplier = sr.speedMultiplier
                        draftBaseSpeedMps = sr.baseSpeedMps
                        draftWaypointPauseSec = sr.waypointPauseSeconds
                        renderRouteOnMap(centerOnRoute = true)
                        renderRoutePlaybackBar()
                        refreshSheet()
                    }
                    waypointsContainer.addView(row)
                }
            }
        }

        addChipAction(getString(R.string.gps_ui_add_pin), R.drawable.ic_baseline_push_pin_24) {
            appendRouteWaypoint(currentPin.copy(name = currentPin.name.ifBlank { getString(R.string.gps_ui_waypoint, draftRoutePoints.size + 1) }))
            refreshSheet()
        }
        addChipAction(getString(R.string.gps_ui_tap_map), R.drawable.ic_baseline_add_road_24) {
            routeTapMode = true
            binding.badgeRouteTapMode.visibility = View.VISIBLE
            dialog.dismiss()
            snackbar(getString(R.string.gps_ui_tap_hint)).show()
        }
        addChipAction(getString(R.string.gps_ui_import_file), R.drawable.ic_baseline_upload_24) {
            dialog.dismiss()
            startFilesForResult(importRouteLauncher, "*/*")
        }
        addChipAction(getString(R.string.gps_ui_export_gpx), R.drawable.ic_baseline_download_24) {
            if (draftRoutePoints.size < 2) {
                snackbar(getString(R.string.gps_ui_export_min)).show()
            } else {
                draftRouteName = nameInput.text?.toString()?.trim().orEmpty().ifBlank { "route" }
                exportGpxLauncher.launch("${draftRouteName.replace(' ', '_')}.gpx")
            }
        }
        addChipAction(getString(R.string.gps_ui_export_kml), R.drawable.ic_baseline_download_24) {
            if (draftRoutePoints.size < 2) {
                snackbar(getString(R.string.gps_ui_export_min)).show()
            } else {
                draftRouteName = nameInput.text?.toString()?.trim().orEmpty().ifBlank { "route" }
                exportKmlLauncher.launch("${draftRouteName.replace(' ', '_')}.kml")
            }
        }
        addChipAction(getString(R.string.gps_ui_clear), R.drawable.ic_baseline_delete_24) {
            draftRoutePoints.clear()
            renderRouteOnMap(centerOnRoute = false)
            renderRoutePlaybackBar()
            refreshSheet()
        }

        // Speed 1x–5x + Base speed + Pause + Loop controls
        val speedRow = chipRow()
        val speedChips = mutableListOf<Pair<Float, Chip>>()
        for (mult in 1..5) {
            val mFloat = mult.toFloat()
            val c = Chip(this).apply {
                text = "${mult}x"
                isCheckable = true
                isChecked = draftSpeedMultiplier.toInt() == mult
                ExpressiveSettingsHelper.styleExpressiveChip(this)
                setOnClickListener {
                    draftSpeedMultiplier = mFloat
                    speedChips.forEach { (v, chip) -> chip.isChecked = v == mFloat }
                    MockLocationService.setRouteSpeedMultiplier(this@GpsLocatorActivity, mFloat)
                    renderRoutePlaybackBar()
                    refreshSheet()
                }
            }
            speedChips.add(mFloat to c)
            speedRow.addView(c)
        }
        val loopChip = Chip(this).apply {
            text = getString(R.string.gps_ui_loop_label)
            isCheckable = true
            isChecked = draftLoop
            ExpressiveSettingsHelper.styleExpressiveChip(this)
            setOnCheckedChangeListener { _, checked ->
                draftLoop = checked
                MockLocationService.setRouteLoop(this@GpsLocatorActivity, checked)
                renderRoutePlaybackBar()
            }
        }
        speedRow.addView(loopChip)
        root.addView(speedRow)

        val modeRow = chipRow()
        listOf(getString(R.string.gps_ui_walk) to 1.5, getString(R.string.gps_ui_bike) to 5.0, getString(R.string.gps_ui_drive) to 14.0).forEach { (label, mps) ->
            val c = Chip(this).apply {
                text = label
                isCheckable = false
                ExpressiveSettingsHelper.styleExpressiveChip(this)
                setOnClickListener {
                    draftBaseSpeedMps = mps
                    refreshSheet()
                }
            }
            modeRow.addView(c)
        }
        val pauseChip = Chip(this).apply {
            text = getString(R.string.gps_ui_pause, draftWaypointPauseSec.toInt())
            isCheckable = false
            ExpressiveSettingsHelper.styleExpressiveChip(this)
            setOnClickListener {
                draftWaypointPauseSec = when (draftWaypointPauseSec.toInt()) {
                    0 -> 2.0
                    2 -> 5.0
                    5 -> 10.0
                    else -> 0.0
                }
                text = getString(R.string.gps_ui_pause, draftWaypointPauseSec.toInt())
                refreshSheet()
            }
        }
        modeRow.addView(pauseChip)
        root.addView(modeRow)

        root.addView(summaryText)
        root.addView(waypointsContainer)

        // Bottom Save + Play buttons
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp2px(10), 0, 0)
        }
        val btnSave = MaterialButton(this).apply {
            text = getString(R.string.gps_ui_save_route)
            minHeight = dp2px(42)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp2px(14)
            ExpressiveSettingsHelper.styleOutlinedButton(this)
            setOnClickListener {
                if (draftRoutePoints.size < 2) {
                    snackbar(getString(R.string.gps_ui_save_min)).show()
                    return@setOnClickListener
                }
                draftRouteName = nameInput.text?.toString()?.trim().orEmpty().ifBlank { getString(R.string.gps_ui_custom_route) }
                repository.saveRoute(
                    SavedRoute(
                        id = UUID.randomUUID().toString(),
                        name = draftRouteName,
                        points = draftRoutePoints.toList(),
                        loop = draftLoop,
                        speedMultiplier = draftSpeedMultiplier,
                        baseSpeedMps = draftBaseSpeedMps,
                        waypointPauseSeconds = draftWaypointPauseSec,
                    ),
                )
                renderRoutePlaybackBar()
                refreshSheet()
                snackbar(getString(R.string.gps_ui_route_saved, draftRouteName)).show()
            }
        }
        val btnPlay = MaterialButton(this).apply {
            text = getString(R.string.gps_ui_play)
            minHeight = dp2px(42)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp2px(14)
            ExpressiveSettingsHelper.stylePrimaryButton(this)
            setOnClickListener {
                draftRouteName = nameInput.text?.toString()?.trim().orEmpty().ifBlank { getString(R.string.gps_ui_custom_route) }
                dialog.dismiss()
                startDraftRoutePlayback()
            }
        }
        footer.addView(btnSave, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp2px(8)
        })
        footer.addView(btnPlay, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(footer)

        refreshSheet()
        dialog.setContentView(
            io.nekohasekai.sagernet.widget.LiveBackgroundView.wrapBottomSheetContent(
                androidx.core.widget.NestedScrollView(this).apply {
                    background = root.background
                    root.background = null
                    addView(root)
                },
                dp2px(28).toFloat(),
            ),
        )
        dialog.show()
        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
    }

    private fun createThemedBottomSheet(): BottomSheetDialog = BottomSheetDialog(this)

    private fun createSheetRootLayout(): LinearLayout {
        val sheetBg = Theme.resolveCardBackground(this)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(18), dp2px(10), dp2px(18), dp2px(22))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                val r = dp2px(28).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setColor(sheetBg)
            }
            addView(View(this@GpsLocatorActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(38), dp2px(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp2px(12)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(2).toFloat()
                    setColor(ColorUtils.setAlphaComponent(secondaryInk, 90))
                }
            })
        }
    }

    private fun createSheetHeader(title: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 17f
            setTextColor(getColorAttr(android.R.attr.textColorPrimary))
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setPadding(dp2px(2), 0, dp2px(2), dp2px(10))
        }
    }

    private fun createSheetRowCard(
        title: String,
        subtitle: String,
        badgeText: String,
        badgeColor: Int,
        onDelete: (() -> Unit)? = null,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp2px(8)
            }
            setPadding(dp2px(12), dp2px(10), dp2px(12), dp2px(10))
            ExpressiveSettingsHelper.styleExpressiveNestedBox(this, cornerRadiusDp = 14f, strokeAlpha = 140)
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(getColorAttr(android.R.attr.textColorPrimary))
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(getColorAttr(android.R.attr.textColorSecondary))
        })
        row.addView(textCol)

        val badge = TextView(this).apply {
            text = badgeText
            textSize = 11f
            setPadding(dp2px(8), dp2px(3), dp2px(8), dp2px(3))
            ExpressiveSettingsHelper.styleExpressiveBadge(this, accentColor = badgeColor)
        }
        row.addView(badge)

        if (onDelete != null) {
            row.addView(ImageButton(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(32), dp2px(32)).apply {
                    marginStart = dp2px(6)
                }
                background = null
                setImageResource(R.drawable.ic_baseline_delete_24)
                setColorFilter(getColorAttr(android.R.attr.textColorSecondary))
                setOnClickListener { onDelete() }
            })
        }
        return row
    }
}
