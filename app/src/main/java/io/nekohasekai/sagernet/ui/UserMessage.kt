package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.util.TypedValue
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.StringRes
import com.google.android.material.dialog.MaterialAlertDialogBuilder

fun showUserMessage(context: Context, @StringRes message: Int, duration: Int) =
    showUserMessage(context, context.getText(message), duration)

fun showUserMessage(context: Context, message: CharSequence, duration: Int) {
    if (Looper.myLooper() != Looper.getMainLooper()) {
        Handler(Looper.getMainLooper()).post { showUserMessage(context, message, duration) }
        return
    }
    val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>().firstOrNull() ?: MessageStore.getCurrentActivity()
    if (activity != null && !activity.isFinishing && !activity.isDestroyed &&
        activity.window.decorView.isShown && !fitsShortNotice(activity, message)
    ) {
        try {
            if (activity is ThemedActivity) {
                MaterialAlertDialogBuilder(activity)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            } else {
                android.app.AlertDialog.Builder(activity)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
            return
        } catch (_: WindowManager.BadTokenException) {
            // The window closed while the message was being delivered.
        }
    }
    Toast.makeText(context.applicationContext, message, duration).show()
}

// System toasts reserve space for the app icon and can truncate after two lines.
// Keep only short, single-line notices in them, accounting for font scaling.
private fun fitsShortNotice(activity: Activity, message: CharSequence): Boolean {
    if ('\n' in message) return false
    val metrics = activity.resources.displayMetrics
    val paint = TextPaint().apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, metrics)
    }
    val width = activity.window.decorView.width.takeIf { it > 0 } ?: metrics.widthPixels
    return paint.measureText(message.toString()) <= minOf(width * 0.7f, 280f * metrics.density)
}
