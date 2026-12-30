package io.nekohasekai.sagernet.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.AppLocale
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.applyTopInset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

abstract class ThemedActivity : AppCompatActivity {
    constructor() : super()
    constructor(contentLayoutId: Int) : super(contentLayoutId)

    companion object {
        private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)

        const val DISPLAY_SCALE_MIN = 75
        const val DISPLAY_SCALE_MAX = 150
        const val FONT_SCALE_MIN = 75
        const val FONT_SCALE_MAX = 175

        fun parseUiScalePercent(raw: String?, min: Int, max: Int): Int {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "0") return 100
            val num = trimmed.toFloatOrNull() ?: return 100
            val percent = if (num in 0.5f..2.5f) kotlin.math.round(num * 100f).toInt() else kotlin.math.round(num).toInt()
            return percent.coerceIn(min, max)
        }
    }

    var themeResId = 0
    var uiMode = 0
    open val isDialog = false

    private var lastUseSystemTheme: Boolean = false
    private var lastWallpaperColor: Int? = null
    private var lastAppTheme: Int = 0
    private var lastCustomThemeColor: Int = 0
    private var lastNightTheme: Int = 0
    private var lastAmoledTheme: Boolean = false
    private var lastUsingNight: Boolean = false
    private var lastUiDisplayScale: Int = 100
    private var lastUiFontScale: Int = 100
    private var wallpaperCheckJob: kotlinx.coroutines.Job? = null

    var lightStatusBar = false
        private set

    override fun attachBaseContext(newBase: Context) {
        val displayPercent = runCatching {
            parseUiScalePercent(io.nekohasekai.sagernet.database.DataStore.uiDisplayScale, DISPLAY_SCALE_MIN, DISPLAY_SCALE_MAX)
        }.getOrDefault(100)
        val fontPercent = runCatching {
            parseUiScalePercent(io.nekohasekai.sagernet.database.DataStore.uiFontScale, FONT_SCALE_MIN, FONT_SCALE_MAX)
        }.getOrDefault(100)
        if (displayPercent != 100 || fontPercent != 100) {
            val config = Configuration(newBase.resources.configuration)
            if (displayPercent != 100 && config.densityDpi > 0) {
                config.densityDpi = kotlin.math.round(config.densityDpi * (displayPercent / 100f)).toInt().coerceAtLeast(120)
            }
            if (fontPercent != 100) {
                config.fontScale = (config.fontScale.coerceAtLeast(0.5f) * (fontPercent / 100f)).coerceIn(0.6f, 2.5f)
            }
            super.attachBaseContext(newBase.createConfigurationContext(config))
        } else {
            super.attachBaseContext(newBase)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Theme.applyNightTheme()
        lastUseSystemTheme = Theme.useSystemTheme()
        lastWallpaperColor = null
        lastAppTheme = Theme.appTheme()
        lastCustomThemeColor = Theme.customThemeColor()
        lastNightTheme = Theme.nightTheme()
        lastAmoledTheme = Theme.amoledTheme()
        lastUsingNight = Theme.usingNightMode(this)
        lastUiDisplayScale = runCatching {
            parseUiScalePercent(io.nekohasekai.sagernet.database.DataStore.uiDisplayScale, DISPLAY_SCALE_MIN, DISPLAY_SCALE_MAX)
        }.getOrDefault(100)
        lastUiFontScale = runCatching {
            parseUiScalePercent(io.nekohasekai.sagernet.database.DataStore.uiFontScale, FONT_SCALE_MIN, FONT_SCALE_MAX)
        }.getOrDefault(100)

        if (!isDialog) {
            Theme.apply(this)
        } else {
            Theme.applyDialog(this)
        }
        if (!isDialog) enableEdgeToEdge(statusBarStyle(), navigationBarStyle())

        super.onCreate(savedInstanceState)

        uiMode = resources.configuration.uiMode
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        syncLiveBackground()
        if (!isDialog && savedInstanceState != null) {
            val snapshot = AppLocale.consumeTransitionSnapshot()
            if (snapshot != null) {
                val decor = window?.decorView as? ViewGroup
                if (decor != null) {
                    val overlay = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.FIT_XY
                        setImageBitmap(snapshot)
                        isClickable = false
                        isFocusable = false
                    }
                    decor.addView(
                        overlay,
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                    decor.post {
                        overlay.postOnAnimation {
                            overlay.postOnAnimation {
                                overlay.animate()
                                    .withLayer()
                                    .alpha(0f)
                                    .setDuration(220L)
                                    .setInterpolator(DecelerateInterpolator())
                                    .withEndAction {
                                        decor.removeView(overlay)
                                        if (!snapshot.isRecycled) snapshot.recycle()
                                    }
                                    .start()
                            }
                        }
                    }
                } else if (!snapshot.isRecycled) {
                    snapshot.recycle()
                }
            } else if (AppLocale.consumePendingFade()) {
                findViewById<View>(android.R.id.content)?.apply {
                    alpha = 0f
                    animate()
                        .alpha(1f)
                        .setDuration(200L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
            }
        }
    }

    protected fun syncLiveBackground(style: Int = io.nekohasekai.sagernet.database.DataStore.liveBackground) {
        if (isDialog) return
        val content = findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
        var bgView = content.findViewWithTag<io.nekohasekai.sagernet.widget.LiveBackgroundView>("global_live_bg")
        if (style == io.nekohasekai.sagernet.widget.LiveBackgroundView.STYLE_OFF) {
            if (bgView != null) {
                bgView.setStyle(style)
                findViewById<AppBarLayout>(R.id.appbar)?.setBackgroundColor(
                    if (Theme.isBlackTheme(this)) Color.BLACK
                    else getColorAttr(com.google.android.material.R.attr.colorSurface),
                )
            }
            return
        }
        if (bgView == null) {
            bgView = io.nekohasekai.sagernet.widget.LiveBackgroundView(this).apply {
                tag = "global_live_bg"
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                )
            }
            content.addView(bgView, 0)
        }
        bgView.setStyle(style)
        findViewById<AppBarLayout>(R.id.appbar)?.setBackgroundColor(Color.TRANSPARENT)
    }

    private fun statusBarStyle(): SystemBarStyle {
        val isDark = Theme.isBlackTheme(this)
        val isLightSurface = !isDark && ColorUtils.calculateLuminance(getColorAttr(com.google.android.material.R.attr.colorSurface)) > 0.45
        lightStatusBar = isLightSurface
        return if (lightStatusBar) {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        } else {
            SystemBarStyle.dark(Color.TRANSPARENT)
        }
    }

    private fun navigationBarStyle(): SystemBarStyle {
        return if (Theme.isBlackTheme(this)) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { Theme.usingNightMode(this) }
        }
    }

    override fun onResume() {
        super.onResume()
        syncLiveBackground()
        val currentUseSystemTheme = Theme.useSystemTheme()
        val currentAppTheme = Theme.appTheme()
        val currentCustomColor = Theme.customThemeColor()
        val currentNight = Theme.nightTheme()
        val currentAmoled = Theme.amoledTheme()
        val currentUsingNight = Theme.usingNightMode(this)
        val currentUiDisplayScale = runCatching {
            parseUiScalePercent(io.nekohasekai.sagernet.database.DataStore.uiDisplayScale, DISPLAY_SCALE_MIN, DISPLAY_SCALE_MAX)
        }.getOrDefault(100)
        val currentUiFontScale = runCatching {
            parseUiScalePercent(io.nekohasekai.sagernet.database.DataStore.uiFontScale, FONT_SCALE_MIN, FONT_SCALE_MAX)
        }.getOrDefault(100)
        if (lastUseSystemTheme != currentUseSystemTheme ||
            (!currentUseSystemTheme && lastAppTheme != currentAppTheme) ||
            (!currentUseSystemTheme && currentAppTheme == Theme.CUSTOM && lastCustomThemeColor != currentCustomColor) ||
            lastNightTheme != currentNight ||
            lastAmoledTheme != currentAmoled ||
            lastUsingNight != currentUsingNight ||
            lastUiDisplayScale != currentUiDisplayScale ||
            lastUiFontScale != currentUiFontScale
        ) {
            ActivityCompat.recreate(this)
            return
        }
        if (currentUseSystemTheme) {
            wallpaperCheckJob?.cancel()
            wallpaperCheckJob = lifecycleScope.launch {
                val currentWallpaperColor = withContext(Dispatchers.IO) {
                    Theme.getSystemWallpaperColor(applicationContext)
                }
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
                    isFinishing ||
                    isDestroyed ||
                    !Theme.useSystemTheme()
                ) {
                    return@launch
                }
                val expectedWallpaper = lastWallpaperColor
                if (expectedWallpaper == null) {
                    lastWallpaperColor = currentWallpaperColor
                } else if (expectedWallpaper != currentWallpaperColor) {
                    ActivityCompat.recreate(this@ThemedActivity)
                }
            }
        }
    }

    override fun onContentChanged() {
        super.onContentChanged()
        findViewById<AppBarLayout>(R.id.appbar)?.applyTopInset()
    }

    override fun setTheme(resId: Int) {
        super.setTheme(resId)
        themeResId = resId
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        if (newConfig.uiMode != uiMode) {
            uiMode = newConfig.uiMode
            ActivityCompat.recreate(this)
        }
    }

    fun snackbar(@StringRes resId: Int): Snackbar = snackbar(getText(resId))
    fun snackbar(text: CharSequence): Snackbar =
        io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.styleExpressiveSnackbar(
            snackbarInternal(text),
        )

    internal open fun snackbarInternal(text: CharSequence): Snackbar =
        Snackbar.make(findViewById(android.R.id.content), text, Snackbar.LENGTH_LONG)

}
