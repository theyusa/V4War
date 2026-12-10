package io.nekohasekai.sagernet.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import io.nekohasekai.sagernet.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Lightweight, battery-friendly animated background view supporting multiple subtle Material 3 Expressive themes.
 * Automatically pauses when detached or hidden, and respects system reduced-motion settings.
 */
class LiveBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val STYLE_OFF = 0
        const val STYLE_WIREFRAME = 1
        const val STYLE_EXPRESSIVE_SHAPES = 2
        const val STYLE_AURORA = 3
        const val STYLE_STARFIELD = 4
    }

    private var styleMode: Int = STYLE_OFF
    private var primaryColor: Int = Color.GRAY
    private var secondaryColor: Int = Color.DKGRAY
    private var tertiaryColor: Int = Color.LTGRAY

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sharedPath = Path()

    private var phase = 0f
    private var lastTickNs = 0L
    private var animator: ValueAnimator? = null

    // Pre-allocated 3D wireframe octahedron vertices & edges
    private val octaVerts = arrayOf(
        floatArrayOf(0f, 1.25f, 0f),
        floatArrayOf(1f, 0f, 0f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(-1f, 0f, 0f),
        floatArrayOf(0f, 0f, -1f),
        floatArrayOf(0f, -1.25f, 0f),
    )
    private val octaEdges = arrayOf(
        0 to 1, 0 to 2, 0 to 3, 0 to 4,
        5 to 1, 5 to 2, 5 to 3, 5 to 4,
        1 to 2, 2 to 3, 3 to 4, 4 to 1,
    )
    private val projX = FloatArray(6)
    private val projY = FloatArray(6)

    // Pre-allocated wireframe instances: (normX, normY, sizeFraction, speed, phaseOffset)
    private val wireframeNodes = arrayOf(
        floatArrayOf(0.84f, 0.16f, 0.17f, 0.28f, 0.0f),
        floatArrayOf(0.16f, 0.44f, 0.13f, -0.22f, 1.7f),
        floatArrayOf(0.78f, 0.72f, 0.19f, 0.18f, 3.4f),
        floatArrayOf(0.24f, 0.86f, 0.11f, -0.30f, 4.9f),
    )

    // Pre-allocated expressive shape instances: (normX, normY, radiusFrac, lobes, speed, phaseOffset)
    private val expressiveNodes = arrayOf(
        floatArrayOf(0.82f, 0.20f, 0.16f, 8f, 0.20f, 0.2f),
        floatArrayOf(0.18f, 0.48f, 0.13f, 12f, -0.16f, 1.8f),
        floatArrayOf(0.74f, 0.78f, 0.18f, 8f, 0.14f, 3.1f),
    )

    // Pre-allocated starfield particles: (normX, normY, vx, vy, radiusDp)
    private val stars = Array(26) { i ->
        val fx = ((i * 37 + 13) % 97) / 97f
        val fy = ((i * 53 + 29) % 89) / 89f
        val angle = (i * 1.17)
        val spd = 0.008f + (i % 4) * 0.004f
        floatArrayOf(fx, fy, (cos(angle) * spd).toFloat(), (sin(angle) * spd).toFloat(), 1.3f + (i % 3) * 0.6f)
    }

    private var auroraShaderA: RadialGradient? = null
    private var auroraShaderB: RadialGradient? = null
    private var lastW = 0
    private var lastH = 0

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        refreshThemeColors()
    }

    fun refreshThemeColors() {
        primaryColor = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, Color.CYAN)
        secondaryColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondary, primaryColor)
        tertiaryColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorTertiary, primaryColor)
        auroraShaderA = null
        auroraShaderB = null
        invalidate()
    }

    fun setStyle(style: Int) {
        if (styleMode == style) return
        styleMode = style
        visibility = if (style == STYLE_OFF) GONE else VISIBLE
        refreshThemeColors()
        updateAnimatorState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimatorState()
    }

    override fun onDetachedFromWindow() {
        stopAnimator()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) updateAnimatorState() else stopAnimator()
    }

    private fun updateAnimatorState() {
        val shouldRun = styleMode != STYLE_OFF &&
            isAttachedToWindow &&
            visibility == VISIBLE &&
            ValueAnimator.areAnimatorsEnabled()
        if (!shouldRun) {
            stopAnimator()
            return
        }
        if (animator?.isRunning == true) return
        lastTickNs = System.nanoTime()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 60_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val now = System.nanoTime()
                val dt = ((now - lastTickNs).coerceIn(0L, 100_000_000L)) / 1_000_000_000f
                lastTickNs = now
                phase += dt
                invalidate()
            }
            start()
        }
    }

    private fun stopAnimator() {
        animator?.cancel()
        animator = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != lastW || h != lastH) {
            lastW = w
            lastH = h
            auroraShaderA = null
            auroraShaderB = null
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (styleMode == STYLE_OFF || width <= 0 || height <= 0) return
        when (styleMode) {
            STYLE_WIREFRAME -> drawWireframe(canvas)
            STYLE_EXPRESSIVE_SHAPES -> drawExpressiveShapes(canvas)
            STYLE_AURORA -> drawAurora(canvas)
            STYLE_STARFIELD -> drawStarfield(canvas)
        }
    }

    private fun drawWireframe(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val minDim = min(w, h)
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 1.1f * density
        strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, 34)
        fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 12)

        for (node in wireframeNodes) {
            val driftX = sin(phase * 0.25f + node[4]) * minDim * 0.025f
            val driftY = cos(phase * 0.20f + node[4]) * minDim * 0.025f
            val cx = node[0] * w + driftX
            val cy = node[1] * h + driftY
            val scale = node[2] * minDim
            val ay = phase * node[3] + node[4]
            val ax = ay * 0.65f + 0.45f
            val cosY = cos(ay)
            val sinY = sin(ay)
            val cosX = cos(ax)
            val sinX = sin(ax)

            for (i in 0 until 6) {
                val v = octaVerts[i]
                val x1 = v[0] * cosY - v[2] * sinY
                val z1 = v[0] * sinY + v[2] * cosY
                val y2 = v[1] * cosX - z1 * sinX
                val z2 = v[1] * sinX + z1 * cosX
                val persp = 3.2f / (3.2f + z2 * 0.45f)
                projX[i] = cx + x1 * scale * persp
                projY[i] = cy + y2 * scale * persp
            }

            // Soft fill diamond behind wireframe
            sharedPath.reset()
            sharedPath.moveTo(projX[0], projY[0])
            sharedPath.lineTo(projX[1], projY[1])
            sharedPath.lineTo(projX[5], projY[5])
            sharedPath.lineTo(projX[3], projY[3])
            sharedPath.close()
            canvas.drawPath(sharedPath, fillPaint)

            for (edge in octaEdges) {
                val a = edge.first
                val b = edge.second
                canvas.drawLine(projX[a], projY[a], projX[b], projY[b], strokePaint)
            }
        }
    }

    private fun drawExpressiveShapes(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val minDim = min(w, h)
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 1.4f * density
        strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, 32)
        fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 14)

        for (node in expressiveNodes) {
            val driftX = cos(phase * 0.22f + node[5]) * minDim * 0.03f
            val driftY = sin(phase * 0.18f + node[5]) * minDim * 0.03f
            val cx = node[0] * w + driftX
            val cy = node[1] * h + driftY
            val baseR = node[2] * minDim
            val lobes = node[3].toInt()
            val amp = baseR * 0.11f
            val rot = phase * node[4] + node[5]

            sharedPath.reset()
            val steps = 72
            for (i in 0..steps) {
                val t = (i.toFloat() / steps) * (2f * PI.toFloat())
                val r = baseR + amp * cos(lobes * (t - rot))
                val x = cx + r * cos(t)
                val y = cy + r * sin(t)
                if (i == 0) sharedPath.moveTo(x, y) else sharedPath.lineTo(x, y)
            }
            sharedPath.close()
            canvas.drawPath(sharedPath, fillPaint)
            canvas.drawPath(sharedPath, strokePaint)
        }
    }

    private fun drawAurora(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val rA = min(w, h) * 0.58f
        val rB = min(w, h) * 0.52f
        if (auroraShaderA == null) {
            auroraShaderA = RadialGradient(
                0f, 0f, rA,
                intArrayOf(
                    ColorUtils.setAlphaComponent(primaryColor, 46),
                    ColorUtils.setAlphaComponent(primaryColor, 12),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            auroraShaderB = RadialGradient(
                0f, 0f, rB,
                intArrayOf(
                    ColorUtils.setAlphaComponent(tertiaryColor, 38),
                    ColorUtils.setAlphaComponent(secondaryColor, 10),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }

        val ax = w * (0.28f + 0.18f * cos(phase * 0.22f))
        val ay = h * (0.22f + 0.12f * sin(phase * 0.17f))
        canvas.save()
        canvas.translate(ax, ay)
        glowPaint.shader = auroraShaderA
        canvas.drawCircle(0f, 0f, rA, glowPaint)
        canvas.restore()

        val bx = w * (0.72f + 0.16f * sin(phase * 0.19f))
        val by = h * (0.74f + 0.14f * cos(phase * 0.21f))
        canvas.save()
        canvas.translate(bx, by)
        glowPaint.shader = auroraShaderB
        canvas.drawCircle(0f, 0f, rB, glowPaint)
        canvas.restore()
    }

    private fun drawStarfield(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        val linkDist = min(w, h) * 0.22f
        fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 72)
        strokePaint.strokeWidth = 0.8f * density

        for (i in stars.indices) {
            val s = stars[i]
            val sx = ((s[0] + phase * s[2]) % 1f + 1f) % 1f * w
            val sy = ((s[1] + phase * s[3]) % 1f + 1f) % 1f * h
            canvas.drawCircle(sx, sy, s[4] * density, fillPaint)

            for (j in i + 1 until stars.size) {
                val o = stars[j]
                val ox = ((o[0] + phase * o[2]) % 1f + 1f) % 1f * w
                val oy = ((o[1] + phase * o[3]) % 1f + 1f) % 1f * h
                val d = hypot(sx - ox, sy - oy)
                if (d < linkDist) {
                    val alpha = ((1f - d / linkDist) * 32f).toInt().coerceIn(0, 32)
                    strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, alpha)
                    canvas.drawLine(sx, sy, ox, oy, strokePaint)
                }
            }
        }
    }
}
