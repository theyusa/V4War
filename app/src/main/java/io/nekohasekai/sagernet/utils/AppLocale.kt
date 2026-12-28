package io.nekohasekai.sagernet.utils

import android.app.Activity
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.view.drawToBitmap
import io.nekohasekai.sagernet.database.DataStore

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

    fun captureTransitionSnapshot(activity: Activity) {
        val old = transitionSnapshot
        transitionSnapshot = null
        if (old != null && !old.isRecycled) old.recycle()
        pendingFade = true
        transitionTimestampMs = SystemClock.elapsedRealtime()
        val decor = activity.window?.decorView ?: return
        if (decor.width <= 0 || decor.height <= 0) return
        transitionSnapshot = runCatching { decor.drawToBitmap() }.getOrNull()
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
