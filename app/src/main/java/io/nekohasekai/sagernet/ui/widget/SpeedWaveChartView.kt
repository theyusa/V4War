package io.nekohasekai.sagernet.ui.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ui.resolveThemeColor
import kotlin.math.max

/**
 * Lightweight real-time Mbps wave chart for iPerf3 throughput visualization.
 * Uses only Material 3 theme attributes and pre-allocated Path objects (zero per-frame Path allocs).
 */
class SpeedWaveChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var samples: List<Double> = emptyList()
    private var accentColor: Int = resolveThemeColor(context, androidx.appcompat.R.attr.colorPrimary)
    private val onSurfaceVariant = resolveThemeColor(
        context,
        com.google.android.material.R.attr.colorOnSurfaceVariant,
        android.R.attr.textColorSecondary,
    )

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp2px(1).toFloat()
        color = ColorUtils.setAlphaComponent(onSurfaceVariant, 40)
        pathEffect = DashPathEffect(floatArrayOf(dp2px(4).toFloat(), dp2px(4).toFloat()), 0f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp2px(2).toFloat()
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp2px(10).toFloat()
        color = ColorUtils.setAlphaComponent(onSurfaceVariant, 185)
    }

    private val linePath = Path()
    private val fillPath = Path()

    fun setSamples(values: List<Double>, accent: Int = accentColor) {
        samples = if (values.size > 40) values.takeLast(40) else values
        accentColor = accent
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val topPad = dp2px(14).toFloat()
        val bottomPad = dp2px(8).toFloat()
        val leftPad = dp2px(4).toFloat()
        val rightPad = dp2px(4).toFloat()
        val chartW = max(1f, w - leftPad - rightPad)
        val chartH = max(1f, h - topPad - bottomPad)

        canvas.drawLine(leftPad, topPad, w - rightPad, topPad, gridPaint)
        canvas.drawLine(leftPad, topPad + chartH / 2f, w - rightPad, topPad + chartH / 2f, gridPaint)
        canvas.drawLine(leftPad, h - bottomPad, w - rightPad, h - bottomPad, gridPaint)

        if (samples.isEmpty()) return

        val peak = max(1.0, (samples.maxOrNull() ?: 1.0) * 1.15)
        canvas.drawText(String.format("%.1f Mbps", peak), leftPad + dp2px(2), topPad - dp2px(4), labelPaint)

        if (samples.size < 2) return

        linePath.reset()
        fillPath.reset()
        val stepX = chartW / (samples.size - 1).toFloat()

        samples.forEachIndexed { idx, value ->
            val x = leftPad + idx * stepX
            val ratio = (value / peak).toFloat().coerceIn(0f, 1f)
            val y = topPad + chartH * (1f - ratio)
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h - bottomPad)
                fillPath.lineTo(x, y)
            } else {
                val prevX = leftPad + (idx - 1) * stepX
                val prevRatio = (samples[idx - 1] / peak).toFloat().coerceIn(0f, 1f)
                val prevY = topPad + chartH * (1f - prevRatio)
                val midX = (prevX + x) / 2f
                linePath.cubicTo(midX, prevY, midX, y, x, y)
                fillPath.cubicTo(midX, prevY, midX, y, x, y)
            }
        }
        fillPath.lineTo(leftPad + (samples.size - 1) * stepX, h - bottomPad)
        fillPath.close()

        fillPaint.shader = LinearGradient(
            0f,
            topPad,
            0f,
            h - bottomPad,
            ColorUtils.setAlphaComponent(accentColor, 70),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(fillPath, fillPaint)
        fillPaint.shader = null

        linePaint.color = accentColor
        canvas.drawPath(linePath, linePaint)
    }
}
