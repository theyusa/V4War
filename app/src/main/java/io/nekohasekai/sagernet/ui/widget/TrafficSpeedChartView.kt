package io.nekohasekai.sagernet.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Looper
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import java.util.Locale
import kotlin.math.max

/**
 * Material 3 Expressive dual live speed chart (Download + Upload) for StatisticsFragment.
 *
 * Uses theme attributes exclusively (colorPrimary for Download, colorTertiary for Upload,
 * colorOutlineVariant / colorOnSurfaceVariant for grid and axis labels) and pre-allocates
 * all Path/Paint/buffer objects to avoid per-frame allocations in onDraw().
 */
class TrafficSpeedChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val MAX_POINTS = 60
        private const val MIN_SCALE_BPS = 1024f // 1 KB/s floor so idle traffic stays readable
    }

    private val dp = resources.displayMetrics.density
    private fun sp(value: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    private var downloadColor = resolveThemeColor(
        androidx.appcompat.R.attr.colorPrimary,
        resolveThemeColor(android.R.attr.colorAccent, Color.GRAY),
    )
    private var uploadColor = resolveThemeColor(
        com.google.android.material.R.attr.colorTertiary,
        resolveThemeColor(com.google.android.material.R.attr.colorSecondary, downloadColor),
    )
    private val gridColor = ColorUtils.setAlphaComponent(
        resolveThemeColor(
            com.google.android.material.R.attr.colorOutlineVariant,
            resolveThemeColor(android.R.attr.textColorSecondary, Color.GRAY),
        ),
        120,
    )
    private val labelColor = resolveThemeColor(
        com.google.android.material.R.attr.colorOnSurfaceVariant,
        resolveThemeColor(android.R.attr.textColorSecondary, Color.GRAY),
    )

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * dp
        color = gridColor
        pathEffect = DashPathEffect(floatArrayOf(4f * dp, 4f * dp), 0f)
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = labelColor
        textSize = sp(10f)
        textAlign = Paint.Align.RIGHT
    }

    private val downLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = downloadColor
    }

    private val downFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val upLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = uploadColor
    }

    private val upFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val downPath = Path()
    private val downFillPath = Path()
    private val upPath = Path()
    private val upFillPath = Path()

    private val downSamples = FloatArray(MAX_POINTS)
    private val upSamples = FloatArray(MAX_POINTS)
    private var sampleCount = 0

    private var cachedTop = -1f
    private var cachedBottom = -1f

    fun setSeries(downloadBps: FloatArray, uploadBps: FloatArray, count: Int) {
        val n = count.coerceIn(0, minOf(MAX_POINTS, downloadBps.size, uploadBps.size))
        for (i in 0 until n) {
            val d = downloadBps[i]
            val u = uploadBps[i]
            downSamples[i] = if (d.isFinite() && d > 0f) d else 0f
            upSamples[i] = if (u.isFinite() && u > 0f) u else 0f
        }
        sampleCount = n
        if (Looper.myLooper() == Looper.getMainLooper()) {
            invalidate()
        } else {
            postInvalidate()
        }
    }

    fun clear() {
        if (sampleCount == 0) return
        sampleCount = 0
        if (Looper.myLooper() == Looper.getMainLooper()) {
            invalidate()
        } else {
            postInvalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cachedTop = -1f
        cachedBottom = -1f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padLeft = 8f * dp
        val padRight = 54f * dp
        val padTop = 10f * dp
        val padBottom = 10f * dp

        val chartLeft = padLeft
        val chartRight = (w - padRight).coerceAtLeast(chartLeft + 1f)
        val chartTop = padTop
        val chartBottom = (h - padBottom).coerceAtLeast(chartTop + 1f)
        val chartWidth = chartRight - chartLeft
        val chartHeight = chartBottom - chartTop

        ensureShaders(chartTop, chartBottom)

        var maxVal = MIN_SCALE_BPS
        for (i in 0 until sampleCount) {
            if (downSamples[i] > maxVal) maxVal = downSamples[i]
            if (upSamples[i] > maxVal) maxVal = upSamples[i]
        }
        val scaleMax = maxVal * 1.15f

        // 3 horizontal dashed grid lines (top, mid, bottom) with right-aligned speed labels
        val labelX = w - 4f * dp
        val midY = chartTop + chartHeight * 0.5f
        canvas.drawLine(chartLeft, chartTop, chartRight, chartTop, gridPaint)
        canvas.drawLine(chartLeft, midY, chartRight, midY, gridPaint)
        canvas.drawLine(chartLeft, chartBottom, chartRight, chartBottom, gridPaint)

        val textOffset = (labelPaint.descent() - labelPaint.ascent()) * 0.32f
        canvas.drawText(formatRateCompact(scaleMax), labelX, chartTop + textOffset, labelPaint)
        canvas.drawText(formatRateCompact(scaleMax * 0.5f), labelX, midY + textOffset, labelPaint)
        canvas.drawText("0", labelX, chartBottom + textOffset, labelPaint)

        if (sampleCount <= 0) return

        val stepCount = max(sampleCount - 1, 1)
        buildSmoothPaths(
            samples = downSamples,
            count = sampleCount,
            scaleMax = scaleMax,
            left = chartLeft,
            width = chartWidth,
            top = chartTop,
            bottom = chartBottom,
            height = chartHeight,
            stepCount = stepCount,
            linePath = downPath,
            fillPath = downFillPath,
        )
        buildSmoothPaths(
            samples = upSamples,
            count = sampleCount,
            scaleMax = scaleMax,
            left = chartLeft,
            width = chartWidth,
            top = chartTop,
            bottom = chartBottom,
            height = chartHeight,
            stepCount = stepCount,
            linePath = upPath,
            fillPath = upFillPath,
        )

        canvas.drawPath(downFillPath, downFillPaint)
        canvas.drawPath(upFillPath, upFillPaint)
        canvas.drawPath(downPath, downLinePaint)
        canvas.drawPath(upPath, upLinePaint)

        // Draw active endpoint dots
        val lastX = if (sampleCount == 1) chartLeft + chartWidth else chartLeft + chartWidth
        val lastDownY = chartBottom - (downSamples[sampleCount - 1] / scaleMax).coerceIn(0f, 1f) * chartHeight
        val lastUpY = chartBottom - (upSamples[sampleCount - 1] / scaleMax).coerceIn(0f, 1f) * chartHeight
        val dotRadius = 3.2f * dp

        dotPaint.color = downloadColor
        canvas.drawCircle(lastX, lastDownY, dotRadius, dotPaint)
        dotPaint.color = uploadColor
        canvas.drawCircle(lastX, lastUpY, dotRadius, dotPaint)
    }

    private fun buildSmoothPaths(
        samples: FloatArray,
        count: Int,
        scaleMax: Float,
        left: Float,
        width: Float,
        top: Float,
        bottom: Float,
        height: Float,
        stepCount: Int,
        linePath: Path,
        fillPath: Path,
    ) {
        linePath.reset()
        fillPath.reset()
        if (count == 1) {
            val y = bottom - (samples[0] / scaleMax).coerceIn(0f, 1f) * height
            linePath.moveTo(left, y)
            linePath.lineTo(left + width, y)
            fillPath.moveTo(left, bottom)
            fillPath.lineTo(left, y)
            fillPath.lineTo(left + width, y)
            fillPath.lineTo(left + width, bottom)
            fillPath.close()
            return
        }

        var prevX = left
        var prevY = bottom - (samples[0] / scaleMax).coerceIn(0f, 1f) * height
        linePath.moveTo(prevX, prevY)
        fillPath.moveTo(prevX, bottom)
        fillPath.lineTo(prevX, prevY)

        for (i in 1 until count) {
            val x = left + (i.toFloat() / stepCount) * width
            val y = (bottom - (samples[i] / scaleMax).coerceIn(0f, 1f) * height).coerceIn(top, bottom)
            val cx = (prevX + x) * 0.5f
            linePath.cubicTo(cx, prevY, cx, y, x, y)
            fillPath.cubicTo(cx, prevY, cx, y, x, y)
            prevX = x
            prevY = y
        }

        fillPath.lineTo(prevX, bottom)
        fillPath.close()
    }

    private fun ensureShaders(top: Float, bottom: Float) {
        if (cachedTop == top && cachedBottom == bottom) return
        cachedTop = top
        cachedBottom = bottom
        downFillPaint.shader = LinearGradient(
            0f,
            top,
            0f,
            bottom,
            ColorUtils.setAlphaComponent(downloadColor, 72),
            ColorUtils.setAlphaComponent(downloadColor, 0),
            Shader.TileMode.CLAMP,
        )
        upFillPaint.shader = LinearGradient(
            0f,
            top,
            0f,
            bottom,
            ColorUtils.setAlphaComponent(uploadColor, 56),
            ColorUtils.setAlphaComponent(uploadColor, 0),
            Shader.TileMode.CLAMP,
        )
    }

    private fun resolveThemeColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attr, tv, true)) tv.data else fallback
    }

    private fun formatRateCompact(bps: Float): String {
        val v = bps.toDouble()
        return when {
            v >= 1_000_000_000.0 -> String.format(Locale.US, "%.1f GB/s", v / 1_000_000_000.0)
            v >= 1_000_000.0 -> String.format(Locale.US, "%.1f MB/s", v / 1_000_000.0)
            v >= 1_000.0 -> String.format(Locale.US, "%.0f KB/s", v / 1_000.0)
            else -> String.format(Locale.US, "%.0f B/s", v)
        }
    }
}
