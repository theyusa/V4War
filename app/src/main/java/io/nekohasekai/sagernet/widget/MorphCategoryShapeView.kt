package io.nekohasekai.sagernet.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Animated category badge that smoothly morphs between a Circle (inactive)
 * and a 9-sided Cookie/Scallop (active), inspired by Material 3 Expressive shapes.
 */
class MorphCategoryShapeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private var morphProgress = 0f // 0f = Circle, 1f = 9-sided Cookie
    private var animator: ValueAnimator? = null

    var fillColor: Int
        get() = fillPaint.color
        set(value) {
            if (fillPaint.color != value) {
                fillPaint.color = value
                invalidate()
            }
        }

    fun setMorphed(active: Boolean, animate: Boolean = true) {
        val target = if (active) 1f else 0f
        if (!animate) {
            animator?.cancel()
            morphProgress = target
            invalidate()
            return
        }
        if (kotlin.math.abs(morphProgress - target) < 0.001f && animator?.isRunning != true) return
        animator?.cancel()
        animator = ValueAnimator.ofFloat(morphProgress, target).apply {
            duration = 320L
            interpolator = OvershootInterpolator(1.35f)
            addUpdateListener { anim ->
                morphProgress = (anim.animatedValue as Float).coerceIn(-0.15f, 1.25f)
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxR = min(w, h) * 0.47f
        val lobes = 9
        val amp = 0.088f * morphProgress // 0 = perfect circle, ~0.088 = soft 9-sided cookie
        val baseR = maxR * (1f - 0.045f * morphProgress.coerceAtLeast(0f))
        val steps = 90

        path.reset()
        for (i in 0..steps) {
            val theta = (i.toDouble() / steps) * (2.0 * PI) - PI / 2.0
            val r = baseR * (1f + amp * cos(lobes * theta).toFloat())
            val x = cx + r * cos(theta).toFloat()
            val y = cy + r * sin(theta).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        canvas.drawPath(path, fillPaint)
    }
}
