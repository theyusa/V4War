package io.nekohasekai.sagernet.widget

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Geometric scalloped verdict badge inspired by Material 3 Expressive shapes.
 * Supports Circle (idle), SoftBurst spinning (running), Cookie9 (ok), Cookie12 (warn), and Burst (fail).
 */
class SniMorphBadgeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class Shape { CIRCLE, SOFT_BURST, COOKIE_9, COOKIE_12, BURST }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private var spinAnimator: ObjectAnimator? = null

    var shape: Shape = Shape.CIRCLE
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var fillColor: Int
        get() = fillPaint.color
        set(value) {
            if (fillPaint.color != value) {
                fillPaint.color = value
                invalidate()
            }
        }

    fun setSpinning(spinning: Boolean) {
        if (spinning) {
            if (spinAnimator?.isRunning == true) return
            spinAnimator = ObjectAnimator.ofFloat(this, ROTATION, rotation, rotation + 360f).apply {
                duration = 7000L
                repeatCount = ObjectAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        } else {
            spinAnimator?.cancel()
            spinAnimator = null
            rotation = 0f
        }
    }

    override fun onDetachedFromWindow() {
        spinAnimator?.cancel()
        spinAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxR = min(w, h) * 0.48f

        val (lobes, amp) = when (shape) {
            Shape.CIRCLE -> 0 to 0f
            Shape.COOKIE_9 -> 9 to 0.085f
            Shape.COOKIE_12 -> 12 to 0.068f
            Shape.SOFT_BURST -> 10 to 0.115f
            Shape.BURST -> 12 to 0.14f
        }

        path.reset()
        if (lobes == 0) {
            path.addCircle(cx, cy, maxR, Path.Direction.CW)
        } else {
            val baseR = maxR * (1f - amp)
            val steps = 120
            for (i in 0..steps) {
                val theta = (i.toDouble() / steps) * (2.0 * PI) - PI / 2.0
                val wave = cos(lobes * theta).toFloat()
                val r = baseR + (maxR * amp) * wave
                val x = cx + r * cos(theta).toFloat()
                val y = cy + r * sin(theta).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
        }
        canvas.drawPath(path, fillPaint)
    }
}
