package io.nekohasekai.sagernet.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.toolbox.PortScanResult
import io.nekohasekai.sagernet.utils.toolbox.PortStatus
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

internal enum class RadarState(val caption: Int, val tint: Int) {
    OPEN(R.string.radar_open, 0xff34d399.toInt()),
    UNCERTAIN(R.string.radar_unknown, 0xfffbbf24.toInt()),
    CLOSED(R.string.radar_closed, 0xfffb7185.toInt()),
    SILENT(R.string.radar_silent, 0xffa78bfa.toInt()),
    PENDING(R.string.radar_pending, 0xff83a4ae.toInt()),
}

internal fun PortScanResult.radarState() = when (status) {
    PortStatus.OPEN -> RadarState.OPEN
    PortStatus.CLOSED -> RadarState.CLOSED
    PortStatus.OPEN_FILTERED -> if (detail == "Timeout" || detail == "No reply / filtered")
        RadarState.SILENT else RadarState.UNCERTAIN
}

// Each port occupies one ring even when the two protocols have different outcomes.
internal fun radarRings(ports: List<Int>, results: List<PortScanResult>): Map<RadarState, List<Int>> {
    val byPort = results.groupBy { it.port }
    return ports.distinct().groupBy { port ->
        byPort[port]?.minOfOrNull { it.radarState() } ?: RadarState.PENDING
    }
}

class PortRadarView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val dashes = DashPathEffect(floatArrayOf(3 * dp, 5 * dp), 0f)
    private val muted = context.getColorAttr(android.R.attr.textColorSecondary)
    private val ink = context.getColorAttr(android.R.attr.textColorPrimary)
    private val surface = Theme.resolveNestedBoxBackground(context)
    private val night = Theme.usingNightMode(context)
    private val green = RadarState.OPEN.tint
    private var center = ""
    private var subtitle = ""
    private var running = false
    private var angle = 0f
    private var rings = emptyMap<RadarState, List<Int>>()
    private var dots = emptyList<Dot>()
    private var step = 0f
    private var inner = 0f
    private var radius = 0f
    private var gradient: RadialGradient? = null
    var compact = false
        private set
    var onDensityChanged: (() -> Unit)? = null
    private data class Dot(val x: Float, val y: Float, val text: String, val state: RadarState, val key: String, val scale: Float = 1f)
    private data class Motion(val from: Dot, val to: Dot) {
        fun at(t: Float) = to.copy(
            x = from.x + (to.x - from.x) * t,
            y = from.y + (to.y - from.y) * t,
            scale = from.scale + (to.scale - from.scale) * t
        )
    }
    private var motions = emptyList<Motion>()
    private var fraction = 1f
    private val move = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 460
        interpolator = android.view.animation.DecelerateInterpolator(1.4f)
        addUpdateListener { fraction = it.animatedValue as Float; invalidate() }
    }
    private var previousAngle = 0f
    private val sweep = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 7200
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            val next = it.animatedValue as Float
            val delta = (next - previousAngle + 360f) % 360f
            previousAngle = next
            angle = (angle + delta * (if (running) 3f else 1f)) % 360f
            invalidate()
        }
    }

    private fun transition(target: List<Dot>) {
        if (target == dots) return
        val current = if (fraction < 1f) motions.map { it.at(fraction) } else dots
        move.cancel()
        dots = target
        if (!isShown || !animationsEnabled()) {
            fraction = 1f
            return
        }
        val previous = current.associateBy { it.key }.toMutableMap()
        motions = buildList {
            for (dot in target) {
                val start = previous.remove(dot.key) ?: dot.copy(x = dot.x * .68f, y = dot.y * .68f, scale = 0f)
                add(Motion(start, dot))
            }
            for (dot in previous.values) {
                if (dot.scale > .05f) add(Motion(dot, dot.copy(scale = 0f)))
            }
        }
        fraction = 0f
        move.start()
    }

    internal fun display(data: Map<RadarState, List<Int>>, scanning: Boolean, stopped: Boolean, completed: Int, checks: Int) {
        rings = data
        running = scanning
        val total = data.values.sumOf { it.size }
        val ready = total - data[RadarState.PENDING].orEmpty().size
        center = when {
            scanning -> "$completed/$checks"
            stopped -> "$completed/$checks"
            ready == 0 -> total.toString()
            else -> data[RadarState.OPEN].orEmpty().size.toString()
        }
        subtitle = context.getString(when {
            scanning -> R.string.radar_running
            stopped -> R.string.radar_stopped
            ready == 0 -> R.string.radar_count
            else -> R.string.radar_opened
        })
        contentDescription = "$center $subtitle"
        arrange()
        syncAnimation()
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        syncAnimation(isVisible)
    }

    override fun onDetachedFromWindow() {
        sweep.cancel()
        move.cancel()
        fraction = 1f
        super.onDetachedFromWindow()
    }

    private fun animationsEnabled() = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()

    private fun syncAnimation(visible: Boolean = isShown && windowVisibility == VISIBLE) {
        if (visible && animationsEnabled()) {
            if (!sweep.isStarted) {
                previousAngle = 0f
                sweep.start()
            }
        } else sweep.cancel()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, resolveSize(min(w, (395 * dp).toInt()), heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        step = h / 10.6f
        radius = step * .47f
        inner = step * 1.75f
        if (h > 0) gradient = RadialGradient(0f, 0f, h / 2f, ColorUtils.setAlphaComponent(green, 52), 0, Shader.TileMode.CLAMP)
        arrange()
    }

    private fun arrange() {
        if (step == 0f) return
        val outer = rings[RadarState.SILENT].orEmpty().size + rings[RadarState.PENDING].orEmpty().size
        val dense = outer > 27 || rings.any { (state, ports) ->
            ports.size > listOf(10, 16, 22, 27, 27)[state.ordinal] ||
                (ports.any { it > 9999 } && radius < 15 * dp)
        }
        val target = buildList {
            for (i in 0..3) {
                val state = RadarState.entries[i]
                val states = if (i == 3) listOf(state, RadarState.PENDING) else listOf(state)
                val entries = states.flatMap { type ->
                    val ports = rings[type].orEmpty()
                    if (dense && ports.isNotEmpty()) listOf(type to ports.size.toString())
                    else ports.map { type to it.toString() }
                }
                entries.forEachIndexed { index, (type, text) ->
                    val a = 2 * PI * index / entries.size - PI / 2
                    val r = inner + i * step
                    val key = if (dense) type.name else text
                    add(Dot(cos(a).toFloat() * r, sin(a).toFloat() * r, text, type, key))
                }
            }
        }
        transition(target)
        if (compact != dense) {
            compact = dense
            post { onDensityChanged?.invoke() }
        }
    }

    private fun text(canvas: Canvas, value: String, x: Float, y: Float, size: Float, limit: Float, color: Int) {
        paint.color = color
        paint.textSize = size * dp
        val measured = paint.measureText(value)
        if (measured > limit) paint.textSize *= limit / measured
        canvas.drawText(value, x, y - (paint.ascent() + paint.descent()) / 2, paint)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.translate(width / 2f, height / 2f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp
        for (i in 0..3) {
            paint.color = ColorUtils.setAlphaComponent(RadarState.entries[i].tint, 88)
            paint.pathEffect = if (i == 0) null else dashes
            canvas.drawCircle(0f, 0f, inner + step * i, paint)
        }
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        if (sweep.isStarted) {
            val r = inner + 3 * step
            paint.color = android.graphics.Color.WHITE
            paint.alpha = if (running) 255 else 155
            paint.shader = gradient
            canvas.drawArc(-r, -r, r, r, angle - 64, 64f, true, paint)
            paint.shader = null
            canvas.save()
            canvas.rotate(angle)
            paint.color = ColorUtils.setAlphaComponent(green, if (running) 200 else 105)
            canvas.drawLine(inner * .8f, 0f, r, 0f, paint)
            canvas.restore()
        }
        paint.isFakeBoldText = true
        if (fraction < 1f) {
            for ((from, to) in motions) {
                val x = from.x + (to.x - from.x) * fraction
                val y = from.y + (to.y - from.y) * fraction
                val scale = from.scale + (to.scale - from.scale) * fraction
                canvas.save()
                canvas.scale(scale, scale, x, y)
                drawDot(canvas, to, x, y, ColorUtils.blendARGB(from.state.tint, to.state.tint, fraction))
                canvas.restore()
            }
        } else {
            for (dot in dots) drawDot(canvas, dot, dot.x, dot.y, dot.state.tint)
        }
        val limit = 2 * (inner - radius) - dp * 4
        text(canvas, center, 0f, -8 * dp, 29f, limit, if (night) green else 0xff047857.toInt())
        paint.isFakeBoldText = false
        text(canvas, subtitle, 0f, 14 * dp, 12f, limit, muted)
    }

    private fun drawDot(canvas: Canvas, dot: Dot, x: Float, y: Float, color: Int) {
        val waiting = dot.state == RadarState.PENDING
        paint.color = color
        canvas.drawCircle(x, y, radius, paint)
        if (waiting) {
            paint.color = surface
            canvas.drawCircle(x, y, radius - 1.4f * dp, paint)
        }
        text(canvas, dot.text, x, y, 11f, radius * 1.75f, if (waiting) ink else 0xff061b22.toInt())
    }
}
