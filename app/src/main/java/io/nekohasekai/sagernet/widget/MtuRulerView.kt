package io.nekohasekai.sagernet.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.toolbox.MtuProbeEngine
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Custom dynamic-zoom ruler gauge for the Path MTU Discovery "Cetvel" UI.
 * Displays green passing zone, red fragmented zone, auto-scaled tick marks,
 * probed MTU markers, and a live vertical needle during binary search.
 */
class MtuRulerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val passColor = Color.parseColor("#34D399")
    private val failColor = Color.parseColor("#FB7185")

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val okZonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(passColor, 38)
    }
    private val badZonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(failColor, 34)
    }
    private val okEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = passColor
        strokeWidth = dp(2f)
    }
    private val badEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = failColor
        strokeWidth = dp(2f)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(1f)
    }
    private val tickTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(10f)
        textAlign = Paint.Align.CENTER
    }
    private val markFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(2.2f)
        strokeCap = Paint.Cap.ROUND
    }

    private val trackRect = RectF()
    private val clipPath = Path()

    private var steps: List<MtuProbeEngine.ProbeStep> = emptyList()
    private var hasOk = false
    private var hasBad = false
    private var lowMtu = 1280f
    private var highMtu = 1500f
    private var currentMin = 1262f
    private var currentMax = 1518f
    private var needleMtu: Float? = null
    private var rangeAnimator: ValueAnimator? = null

    init {
        refreshThemeColors()
    }

    private fun refreshThemeColors() {
        val isNight = Theme.usingNightMode(context)
        val isAmoled = Theme.isBlackTheme(context)
        trackPaint.color = when {
            isAmoled -> Color.parseColor("#0A0D10")
            isNight -> Color.parseColor("#071117")
            else -> ColorUtils.setAlphaComponent(context.getColorAttr(android.R.attr.textColorPrimary), 14)
        }
        strokePaint.color = Theme.resolveCardStrokeColor(context, selected = false)
        tickPaint.color = ColorUtils.setAlphaComponent(
            context.getColorAttr(android.R.attr.textColorSecondary),
            if (isNight) 150 else 120,
        )
        tickTextPaint.color = context.getColorAttr(android.R.attr.textColorSecondary)
        markRingPaint.color = Theme.resolveCardBackground(context)
        needlePaint.color = if (isNight) Color.WHITE else context.getColorAttr(android.R.attr.textColorPrimary)
    }

    fun updateState(
        probeSteps: List<MtuProbeEngine.ProbeStep>,
        activeProbeMtu: Int? = null,
    ) {
        refreshThemeColors()
        steps = probeSteps.toList()
        hasOk = steps.any { it.passed }
        hasBad = steps.any { !it.passed }

        lowMtu = steps.filter { it.passed }.maxOfOrNull { it.mtu }?.toFloat() ?: 1280f
        highMtu = steps.filter { !it.passed }.minOfOrNull { it.mtu }?.toFloat() ?: 1500f
        needleMtu = activeProbeMtu?.toFloat()

        val targetMin: Float
        val targetMax: Float
        if (steps.size > 2) {
            val span = max(2f, highMtu - lowMtu)
            val pad = max(2f, span * 0.18f)
            targetMin = lowMtu - pad
            targetMax = highMtu + pad
        } else {
            targetMin = 1262f
            targetMax = 1518f
        }

        animateRange(targetMin, targetMax)
    }

    fun reset() {
        updateState(emptyList(), null)
    }

    private fun animateRange(targetMin: Float, targetMax: Float) {
        rangeAnimator?.cancel()
        val startMin = currentMin
        val startMax = currentMax
        if (kotlin.math.abs(startMin - targetMin) < 0.5f && kotlin.math.abs(startMax - targetMax) < 0.5f) {
            currentMin = targetMin
            currentMax = targetMax
            invalidate()
            return
        }
        rangeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedFraction
                currentMin = startMin + (targetMin - startMin) * f
                currentMax = startMax + (targetMax - startMax) * f
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        rangeAnimator?.cancel()
        rangeAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = dp(80f).toInt()
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padH = dp(4f)
        val trackTop = dp(8f)
        val trackHeight = dp(52f)
        val trackBottom = trackTop + trackHeight
        val radius = dp(12f)

        trackRect.set(padH, trackTop, width - padH, trackBottom)
        val span = max(1f, currentMax - currentMin)
        fun xOf(mtu: Float): Float = trackRect.left + ((mtu - currentMin) / span) * trackRect.width()

        // Track background + clipped zones
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)
        clipPath.reset()
        clipPath.addRoundRect(trackRect, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        if (hasOk) {
            val okRight = min(trackRect.right, max(trackRect.left, xOf(lowMtu)))
            canvas.drawRect(trackRect.left, trackRect.top, okRight, trackRect.bottom, okZonePaint)
            canvas.drawLine(okRight, trackRect.top, okRight, trackRect.bottom, okEdgePaint)
        }
        if (hasBad) {
            val badLeft = max(trackRect.left, min(trackRect.right, xOf(highMtu)))
            canvas.drawRect(badLeft, trackRect.top, trackRect.right, trackRect.bottom, badZonePaint)
            canvas.drawLine(badLeft, trackRect.top, badLeft, trackRect.bottom, badEdgePaint)
        }

        // Tick marks inside bottom edge of track
        val tickStep = when {
            span > 120f -> 50f
            span > 50f -> 20f
            span > 16f -> 5f
            else -> 1f
        }
        val firstTick = ceil(currentMin / tickStep) * tickStep
        var t = firstTick
        while (t <= currentMax) {
            val tx = xOf(t)
            if (tx >= trackRect.left + dp(4f) && tx <= trackRect.right - dp(4f)) {
                canvas.drawLine(tx, trackBottom - dp(9f), tx, trackBottom, tickPaint)
            }
            t += tickStep
        }
        canvas.restore()

        // Track outline
        canvas.drawRoundRect(trackRect, radius, radius, strokePaint)

        // Tick labels below track
        val labelY = trackBottom + dp(14f)
        t = firstTick
        while (t <= currentMax) {
            val tx = xOf(t)
            if (tx >= trackRect.left + dp(14f) && tx <= trackRect.right - dp(14f)) {
                canvas.drawText(t.toInt().toString(), tx, labelY, tickTextPaint)
            }
            t += tickStep
        }

        // Probed dots
        val dotY = trackTop + trackHeight * 0.44f
        val dotR = dp(5f)
        for (step in steps) {
            val mx = xOf(step.mtu.toFloat())
            if (mx > trackRect.left + dp(2f) && mx < trackRect.right - dp(2f)) {
                markFillPaint.color = if (step.passed) passColor else failColor
                canvas.drawCircle(mx, dotY, dotR, markFillPaint)
                canvas.drawCircle(mx, dotY, dotR, markRingPaint)
            }
        }

        // Live needle during probe
        val needle = needleMtu
        if (needle != null) {
            val nx = min(trackRect.right - dp(2f), max(trackRect.left + dp(2f), xOf(needle)))
            canvas.drawLine(nx, trackTop - dp(5f), nx, trackBottom + dp(3f), needlePaint)
        }
    }
}
