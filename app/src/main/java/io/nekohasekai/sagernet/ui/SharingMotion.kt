package io.nekohasekai.sagernet.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.ktx.dp2px
import kotlin.math.PI
import kotlin.math.cos

/** One clock for the network path and the power ring. No work while the page is hidden. */
internal class SharingMotion(private val power: ImageView, private val color: Int) {
    private val density = power.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private var phase = 0f
    private var starting = false
    private var active = false
    private var visible = false
    private val segments = mutableListOf<View>()
    private val ring = object : View(power.context) {
        override fun onDraw(canvas: Canvas) {
            if (!starting && !active) return
            val mid = width / 2f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            if (starting) {
                paint.color = color
                val gap = 3f * density
                canvas.drawArc(gap, gap, width - gap, height - gap, phase * 360f - 90f, 105f, false, paint)
            } else {
                val pulse = (1f - cos(phase * 2 * PI).toFloat()) / 2
                paint.color = ColorUtils.setAlphaComponent(color, (135 - pulse * 100).toInt())
                canvas.drawCircle(mid, mid, mid - density * (6 - 4 * pulse), paint)
            }
        }
    }
    val button = FrameLayout(power.context).apply {
        addView(ring, -1, -1)
        addView(power, FrameLayout.LayoutParams(dp2px(94), dp2px(94), android.view.Gravity.CENTER))
    }
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        interpolator = LinearInterpolator()
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            phase = it.animatedValue as Float
            ring.invalidate()
            segments.forEach { line -> if (line.isActivated) line.invalidate() }
        }
    }

    init {
        fun scale(target: Float, duration: Long) = ObjectAnimator.ofPropertyValuesHolder(power,
            PropertyValuesHolder.ofFloat(View.SCALE_X, target),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, target)).setDuration(duration)
        power.stateListAnimator = StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed), scale(.90f, 85))
            addState(intArrayOf(), scale(1f, 175))
        }
    }

    fun segment(index: Int): View = object : View(power.context) {
        override fun onDraw(canvas: Canvas) {
            val y = height / 2f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density * 1.6f
            paint.color = ColorUtils.setAlphaComponent(color, if (isActivated) 118 else 42)
            canvas.drawLine(0f, y, width.toFloat(), y, paint)
            if (!isActivated || !clock.isRunning) return
            val t = (phase * 3f - index).coerceIn(0f, 1f)
            if (t <= 0f || t >= 1f) return
            paint.style = Paint.Style.FILL
            paint.color = color
            canvas.drawCircle(width * (if (layoutDirection == LAYOUT_DIRECTION_RTL) 1 - t else t), y, density * 2.5f, paint)
        }
    }.also { segments.add(it) }

    fun connected(index: Int, on: Boolean) {
        val line = segments[index]
        if (line.isActivated == on) return
        line.isActivated = on
        line.invalidate()
    }

    fun update(shown: Boolean, pending: Boolean, sharing: Boolean) {
        if (visible == shown && starting == pending && active == sharing) return
        visible = shown
        starting = pending
        active = sharing
        clock.cancel()
        phase = 0f
        ring.invalidate()
        segments.forEach { it.invalidate() }
        if (visible && (pending || sharing) &&
            (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())) {
            clock.duration = if (pending) 1050L else 1900L
            clock.start()
        }
    }
}
