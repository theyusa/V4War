package io.nekohasekai.sagernet.tools.gps

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme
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

/**
 * Floating meter-level directional pad overlay service (`SYSTEM_ALERT_WINDOW`).
 * Allows dragging anywhere on screen and nudging mock GPS coordinates in 1m / 5m / 20m / 100m steps.
 */
class FloatingJoystickService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var holdJob: Job? = null
    private var stateJob: Job? = null

    private val stepsMeters = listOf(1.0, 5.0, 20.0, 100.0)
    private var stepIndex = 1
    private lateinit var repository: GpsRepository

    companion object {
        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running.asStateFlow()

        fun start(context: Context): Boolean {
            if (!MockLocationSetupHelper.canDrawOverlays(context)) return false
            context.startService(Intent(context, FloatingJoystickService::class.java))
            return true
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingJoystickService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    override fun onCreate() {
        super.onCreate()
        if (!MockLocationSetupHelper.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        repository = GpsRepository(this)
        val currentStep = repository.joystickStepMeters
        stepIndex = stepsMeters.indexOfFirst { it == currentStep }.takeIf { it >= 0 } ?: 1

        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val themedCtx = ContextThemeWrapper(this, Theme.getTheme(this))
        val view = LayoutInflater.from(themedCtx).inflate(R.layout.view_gps_joystick, null)
        overlayView = view

        val card = view.findViewById<MaterialCardView>(R.id.card_joystick_root)
        val dragBar = view.findViewById<View>(R.id.joystick_drag_bar)
        val titleText = view.findViewById<TextView>(R.id.text_joystick_title)
        val stepBtn = view.findViewById<TextView>(R.id.btn_joystick_step)
        val closeBtn = view.findViewById<ImageButton>(R.id.btn_joystick_close)
        val coordsText = view.findViewById<TextView>(R.id.text_joystick_coords)
        val northBtn = view.findViewById<ImageButton>(R.id.btn_joy_north)
        val southBtn = view.findViewById<ImageButton>(R.id.btn_joy_south)
        val eastBtn = view.findViewById<ImageButton>(R.id.btn_joy_east)
        val westBtn = view.findViewById<ImageButton>(R.id.btn_joy_west)

        styleOverlay(themedCtx, card, titleText, stepBtn, coordsText, closeBtn, listOf(northBtn, southBtn, eastBtn, westBtn))
        updateStepLabel(stepBtn)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp2px(20)
            y = dp2px(160)
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        dragBar.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    runCatching { windowManager?.updateViewLayout(view, params) }
                    true
                }
                else -> false
            }
        }

        stepBtn.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.SELECTION)
            stepIndex = (stepIndex + 1) % stepsMeters.size
            repository.joystickStepMeters = stepsMeters[stepIndex]
            updateStepLabel(stepBtn)
        }

        closeBtn.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            stopSelf()
        }

        attachRepeatDirection(northBtn, northFactor = 1.0, eastFactor = 0.0)
        attachRepeatDirection(southBtn, northFactor = -1.0, eastFactor = 0.0)
        attachRepeatDirection(eastBtn, northFactor = 0.0, eastFactor = 1.0)
        attachRepeatDirection(westBtn, northFactor = 0.0, eastFactor = -1.0)

        stateJob = scope.launch {
            MockLocationService.state.collect { st ->
                val pt = if (st.isMocking) st.point else repository.getLastPin()
                coordsText.text = GeoMath.formatWgs84(pt.latitude, pt.longitude, 5)
            }
        }

        try {
            windowManager?.addView(view, params)
            _running.value = true
        } catch (t: Throwable) {
            Logs.w("FloatingJoystickService: failed to add overlay view", t)
            stopSelf()
        }
    }

    private fun styleOverlay(
        ctx: Context,
        card: MaterialCardView,
        titleText: TextView,
        stepBtn: TextView,
        coordsText: TextView,
        closeBtn: ImageButton,
        dirButtons: List<ImageButton>,
    ) {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(ctx)
        val bg = ColorUtils.setAlphaComponent(Theme.resolveCardBackground(ctx), 240)
        val stroke = Theme.resolveCardStrokeColor(ctx, selected = false)
        val nestedBg = Theme.resolveNestedBoxBackground(ctx)
        val primaryInk = if (Theme.usingNightMode(ctx)) Color.WHITE else Color.parseColor("#111827")
        val secondaryInk = if (Theme.usingNightMode(ctx)) Color.parseColor("#CBD5E1") else Color.parseColor("#4B5563")

        card.setCardBackgroundColor(bg)
        card.strokeColor = stroke
        card.strokeWidth = Theme.resolveCardStrokeWidthPx(ctx, selected = false).toInt().coerceAtLeast(1)
        titleText.setTextColor(primaryInk)
        coordsText.setTextColor(secondaryInk)
        closeBtn.setColorFilter(secondaryInk)

        ExpressiveSettingsHelper.styleExpressiveBadge(stepBtn, accentColor = accent, cornerRadiusDp = 10f)
        for (btn in dirButtons) {
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(12).toFloat()
                setColor(nestedBg)
                setStroke(dp2px(1), ColorUtils.setAlphaComponent(accent, 90))
            }
            btn.setColorFilter(primaryInk)
        }
    }

    private fun updateStepLabel(stepBtn: TextView) {
        val m = stepsMeters[stepIndex].toInt()
        stepBtn.text = "$m m"
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachRepeatDirection(button: ImageButton, northFactor: Double, eastFactor: Double) {
        button.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    HapticHelper.perform(this, v, HapticHelper.HapticKind.TAP)
                    triggerNudge(northFactor, eastFactor)
                    holdJob?.cancel()
                    holdJob = scope.launch {
                        delay(340L)
                        while (isActive) {
                            triggerNudge(northFactor, eastFactor)
                            delay(180L)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    holdJob?.cancel()
                    holdJob = null
                    true
                }
                else -> false
            }
        }
    }

    private fun triggerNudge(northFactor: Double, eastFactor: Double) {
        val step = stepsMeters[stepIndex]
        val north = step * northFactor
        val east = step * eastFactor
        if (MockLocationService.state.value.isMocking) {
            MockLocationService.nudgeMeters(this, north, east)
        } else {
            val cur = repository.getLastPin()
            val (nLat, nLon) = GeoMath.offsetByMeters(cur.latitude, cur.longitude, north, east)
            val updated = cur.copy(latitude = nLat, longitude = nLon)
            repository.saveLastPin(updated)
            if (MockLocationSetupHelper.isMockLocationAppSelected(this) &&
                MockLocationSetupHelper.hasLocationPermissions(this)
            ) {
                MockLocationService.startStatic(this, updated, repository.jitterEnabled)
            }
        }
    }

    override fun onDestroy() {
        holdJob?.cancel()
        stateJob?.cancel()
        overlayView?.let { v ->
            runCatching { windowManager?.removeViewImmediate(v) }
        }
        overlayView = null
        _running.value = false
        scope.cancel()
        super.onDestroy()
    }
}
