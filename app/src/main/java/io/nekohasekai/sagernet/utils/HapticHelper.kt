package io.nekohasekai.sagernet.utils

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import io.nekohasekai.sagernet.database.DataStore

/**
 * Centralized app-wide haptic feedback engine respecting [DataStore.hapticEnabled]
 * and [DataStore.hapticStrength] (`1 = Light`, `2 = Medium`, `3 = Strong`).
 */
object HapticHelper {

    enum class HapticKind(private val pulses: Array<Pair<Long, Int>>) {
        TAP(arrayOf(8L to 40, 12L to 75, 18L to 122)),
        TOGGLE(arrayOf(14L to 75, 24L to 145, 36L to 225)),
        TOGGLE_OFF(arrayOf(9L to 52, 15L to 98, 21L to 155)),
        CONFIRM(arrayOf(12L to 82, 20L to 155, 30L to 230)),
        SELECTION(arrayOf(6L to 30, 9L to 52, 13L to 86)),
        HEADER(arrayOf(13L to 70, 21L to 130, 30L to 196)),
        NAVIGATION(arrayOf(17L to 92, 28L to 166, 42L to 238)),
        HEAVY(arrayOf(20L to 105, 34L to 185, 52L to 255));

        internal fun pulse(strength: Int) = pulses[strength.coerceIn(STRENGTH_LIGHT, STRENGTH_STRONG) - 1]
    }

    const val STRENGTH_LIGHT = 1
    const val STRENGTH_MEDIUM = 2
    const val STRENGTH_STRONG = 3

    fun switchKind(checked: Boolean) = if (checked) HapticKind.TOGGLE else HapticKind.TOGGLE_OFF

    fun switchChanged(view: View, checked: Boolean) {
        if (view.isEnabled) perform(view.context, view, switchKind(checked))
    }

    private const val TAG_HAPTIC_KIND = 0x56415711
    private val touchAudio by lazy {
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    }

    @JvmStatic
    @JvmOverloads
    fun perform(
        context: Context?,
        view: View? = null,
        kind: HapticKind = HapticKind.TAP,
        forceStrength: Int? = null,
    ) {
        if (forceStrength == null && !DataStore.hapticEnabled) return
        val strength = forceStrength ?: DataStore.hapticStrength
        val ctx = context ?: view?.context ?: return

        val (durationMs, amplitude) = kind.pulse(strength)
        val vibrator = resolveVibrator(ctx)
        if (vibrator != null && vibrator.hasVibrator()) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val amp = if (vibrator.hasAmplitudeControl()) {
                        amplitude
                    } else {
                        VibrationEffect.DEFAULT_AMPLITUDE
                    }
                    val native = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        nativeEffect(vibrator, kind, amplitude)
                    } else null
                    // Fixed effects collapse light and medium into the same pulse on some motors.
                    val scaledPulse = amp > 0 && (kind == HapticKind.TOGGLE ||
                        kind == HapticKind.TOGGLE_OFF || kind == HapticKind.SELECTION)
                    val predefined = if (native == null && !scaledPulse && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        predefinedEffect(vibrator, kind, strength)
                    } else null
                    val effect = native ?: predefined ?: if (kind == HapticKind.CONFIRM) {
                        // A short lead-in and a stronger landing for primary actions.
                        VibrationEffect.createWaveform(
                            longArrayOf(0, durationMs / 2, 32, durationMs),
                            intArrayOf(0, if (amp > 0) amp / 2 else amp, 0, amp),
                            -1,
                        )
                    } else VibrationEffect.createOneShot(durationMs, amp)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        vibrator.vibrate(
                            effect,
                            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH),
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator.vibrate(effect, touchAudio)
                    }
                } else {
                    @Suppress("DEPRECATION")
                    if (kind == HapticKind.CONFIRM) {
                        vibrator.vibrate(longArrayOf(0, durationMs / 2, 32, durationMs), -1, touchAudio)
                    } else vibrator.vibrate(durationMs, touchAudio)
                }
                return
            } catch (_: SecurityException) {
                // Fall back to view haptic feedback if VIBRATE is unavailable.
            } catch (_: Exception) {
                // Ignore transient platform vibrator errors.
            }
        }
        performViewFallback(view, kind)
    }

    /**
     * Attaches a release haptic trigger without replacing existing click listeners.
     */
    @JvmStatic
    @JvmOverloads
    fun attachTapHaptic(view: View?, kind: HapticKind = HapticKind.TAP) {
        view ?: return
        if (view.getTag(TAG_HAPTIC_KIND) == kind) return
        view.setTag(TAG_HAPTIC_KIND, kind)
        view.setOnTouchListener { v, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP && v.isEnabled && v.isPressed) {
                perform(v.context, v, kind)
            }
            false
        }
    }

    // Use the actuator's own shapes when available. Older motors use the timed pulses above.
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun nativeEffect(vibrator: Vibrator, kind: HapticKind, amplitude: Int): VibrationEffect? {
        val primitive = when (kind) {
            HapticKind.SELECTION, HapticKind.TAP -> VibrationEffect.Composition.PRIMITIVE_TICK
            HapticKind.TOGGLE_OFF -> VibrationEffect.Composition.PRIMITIVE_LOW_TICK
            HapticKind.TOGGLE, HapticKind.HEADER -> VibrationEffect.Composition.PRIMITIVE_CLICK
            HapticKind.NAVIGATION, HapticKind.HEAVY -> VibrationEffect.Composition.PRIMITIVE_THUD
            HapticKind.CONFIRM -> return null
        }
        if (!vibrator.areAllPrimitivesSupported(primitive)) return null
        return VibrationEffect.startComposition().addPrimitive(primitive, amplitude / 255f).compose()
    }

    // Hardware predefined effects for LRA motors that lack Composition primitives (e.g., Xiaomi/Poco).
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun predefinedEffect(vibrator: Vibrator, kind: HapticKind, strength: Int): VibrationEffect? {
        val effectId = predefinedEffectId(kind, strength)
        if (vibrator.areAllEffectsSupported(effectId) != Vibrator.VIBRATION_EFFECT_SUPPORT_YES) {
            return null
        }
        return VibrationEffect.createPredefined(effectId)
    }

    internal fun predefinedEffectId(kind: HapticKind, strength: Int): Int {
        val level = strength.coerceIn(STRENGTH_LIGHT, STRENGTH_STRONG)
        return when (kind) {
            HapticKind.CONFIRM -> VibrationEffect.EFFECT_DOUBLE_CLICK
            HapticKind.SELECTION, HapticKind.TOGGLE_OFF ->
                if (level >= STRENGTH_STRONG) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK
            HapticKind.TAP ->
                if (level >= STRENGTH_STRONG) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK
            HapticKind.TOGGLE, HapticKind.HEADER ->
                if (level >= STRENGTH_STRONG) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_CLICK
            HapticKind.NAVIGATION ->
                if (level <= STRENGTH_LIGHT) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_HEAVY_CLICK
            HapticKind.HEAVY -> VibrationEffect.EFFECT_HEAVY_CLICK
        }
    }

    private fun resolveVibrator(context: Context): Vibrator? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(VibratorManager::class.java)
                manager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun performViewFallback(view: View?, kind: HapticKind) {
        view ?: return
        val constant = when (kind) {
            HapticKind.SELECTION -> HapticFeedbackConstants.CLOCK_TICK
            HapticKind.TAP -> HapticFeedbackConstants.KEYBOARD_TAP
            HapticKind.TOGGLE_OFF -> if (Build.VERSION.SDK_INT >= 34) {
                HapticFeedbackConstants.TOGGLE_OFF
            } else HapticFeedbackConstants.CLOCK_TICK
            HapticKind.TOGGLE -> if (Build.VERSION.SDK_INT >= 34) {
                HapticFeedbackConstants.TOGGLE_ON
            } else HapticFeedbackConstants.VIRTUAL_KEY
            HapticKind.CONFIRM -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
            HapticKind.HEADER -> HapticFeedbackConstants.VIRTUAL_KEY
            HapticKind.NAVIGATION, HapticKind.HEAVY -> HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(constant)
    }
}

/** Trigger feedback on a completed click, including keyboard and accessibility activation. */
internal fun View.setHapticClickListener(
    kind: HapticHelper.HapticKind = HapticHelper.HapticKind.TAP,
    action: (View) -> Unit,
) {
    setOnClickListener { view ->
        HapticHelper.perform(view.context, view, kind)
        action(view)
    }
}
