package io.nekohasekai.sagernet.utils

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import io.nekohasekai.sagernet.database.DataStore
import kotlin.math.roundToInt

object AppLocale {

    private const val TRANSITION_TIMEOUT_MS = 3000L

    @Volatile
    private var transitionSnapshot: Bitmap? = null

    @Volatile
    private var transitionTimestampMs: Long = 0L

    @Volatile
    private var pendingFade: Boolean = false

    // Empty tag means "follow system".
    fun localeList(tag: String?): LocaleListCompat {
        return if (tag.isNullOrEmpty()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
    }

    fun willChange(tag: String? = DataStore.appLanguage): Boolean {
        val target = localeList(tag)
        val current = AppCompatDelegate.getApplicationLocales()
        return !((target.isEmpty && current.isEmpty) ||
            current == target ||
            current.toLanguageTags().equals(target.toLanguageTags(), ignoreCase = true))
    }

    fun captureScaledSnapshot(view: View, scale: Float = 0.5f): Bitmap? {
        if (view.width <= 0 || view.height <= 0) return null
        val targetW = (view.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (view.height * scale).roundToInt().coerceAtLeast(1)
        return runCatching {
            val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            // Fill with the resolved window background so transparent pixels never turn black.
            val ctx = view.context
            val bg = if (io.nekohasekai.sagernet.utils.Theme.isBlackTheme(ctx)) {
                android.graphics.Color.BLACK
            } else {
                val tv = android.util.TypedValue()
                if (ctx.theme.resolveAttribute(android.R.attr.colorBackground, tv, true) &&
                    tv.type in android.util.TypedValue.TYPE_FIRST_COLOR_INT..android.util.TypedValue.TYPE_LAST_COLOR_INT
                ) {
                    tv.data
                } else {
                    android.graphics.Color.BLACK
                }
            }
            canvas.drawColor(bg)
            canvas.scale(scale, scale)
            view.draw(canvas)
            bitmap
        }.getOrNull()
    }

    fun captureTransitionSnapshot(activity: Activity) {
        val old = transitionSnapshot
        transitionSnapshot = null
        if (old != null && !old.isRecycled) old.recycle()
        pendingFade = true
        transitionTimestampMs = SystemClock.elapsedRealtime()
        val decor = activity.window?.decorView ?: return
        transitionSnapshot = captureScaledSnapshot(decor)
    }

    fun consumeTransitionSnapshot(): Bitmap? {
        val snapshot = transitionSnapshot
        transitionSnapshot = null
        if (snapshot == null) return null
        val fresh = SystemClock.elapsedRealtime() - transitionTimestampMs <= TRANSITION_TIMEOUT_MS
        if (!fresh || snapshot.isRecycled) {
            if (!snapshot.isRecycled) snapshot.recycle()
            return null
        }
        pendingFade = false
        return snapshot
    }

    fun consumePendingFade(): Boolean {
        val shouldFade = pendingFade &&
            SystemClock.elapsedRealtime() - transitionTimestampMs <= TRANSITION_TIMEOUT_MS
        pendingFade = false
        return shouldFade
    }

    // Applies the in-app language. AppCompat handles persistence (API 33+ via the
    // framework, below via SharedPreferences) and recreates active activities.
    // Returns true when the locale changed.
    fun apply(tag: String? = DataStore.appLanguage): Boolean {
        if (!willChange(tag)) return false
        AppCompatDelegate.setApplicationLocales(localeList(tag))
        return true
    }

}
