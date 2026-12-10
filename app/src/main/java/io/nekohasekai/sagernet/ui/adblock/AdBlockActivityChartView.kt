package io.nekohasekai.sagernet.ui.adblock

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
import io.nekohasekai.sagernet.adblock.TimeBucketStat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/**
 * Dual-curve smooth cubic Bezier chart displaying Total vs Blocked DNS queries over time,
 * modeled after blockads-android's StatsChart / DailyStatsChart in M3 Expressive style.
 */
class AdBlockActivityChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var buckets: List<TimeBucketStat> = emptyList()
    private var isHourly: Boolean = true
    private var accentColor: Int = Color.parseColor("#3B82F6")
    private var blockedColor: Int = Color.parseColor("#EF4444")
    private var labelColor: Int = Color.GRAY
    private var emptyMessage: String = "No DNS activity data yet"

    private val density = resources.displayMetrics.density
    private val spDensity = resources.displayMetrics.scaledDensity

    private val totalStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val blockedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val totalFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val blockedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10f * spDensity
        textAlign = Paint.Align.CENTER
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12.5f * spDensity
        textAlign = Paint.Align.CENTER
    }

    private val totalPath = Path()
    private val blockedPath = Path()
    private val totalFillPath = Path()
    private val blockedFillPath = Path()

    private val hourFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dayFormatter = SimpleDateFormat("MM/dd", Locale.getDefault())

    fun setChartData(
        buckets: List<TimeBucketStat>,
        isHourly: Boolean,
        accentColor: Int,
        blockedColor: Int,
        labelColor: Int,
        emptyMessage: String,
    ) {
        this.buckets = buckets
        this.isHourly = isHourly
        this.accentColor = accentColor
        this.blockedColor = blockedColor
        this.labelColor = labelColor
        this.emptyMessage = emptyMessage

        totalStrokePaint.color = accentColor
        blockedStrokePaint.color = blockedColor
        labelPaint.color = labelColor
        emptyPaint.color = labelColor
        gridPaint.color = Color.argb(42, Color.red(labelColor), Color.green(labelColor), Color.blue(labelColor))
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (buckets.isEmpty()) {
            canvas.drawText(emptyMessage, w / 2f, h / 2f + 4f * density, emptyPaint)
            return
        }

        val padLeft = 14f * density
        val padRight = 14f * density
        val padTop = 12f * density
        val padBottom = 24f * density
        val chartW = (w - padLeft - padRight).coerceAtLeast(1f)
        val chartH = (h - padTop - padBottom).coerceAtLeast(1f)
        val bottomY = padTop + chartH

        for (i in 0..2) {
            val gy = padTop + (chartH * i / 2f)
            canvas.drawLine(padLeft, gy, padLeft + chartW, gy, gridPaint)
        }

        val maxVal = max(1f, buckets.maxOf { max(it.total, it.blocked) }.toFloat())

        // If there is only a single bucket, duplicate endpoint visually so a smooth curve renders cleanly.
        val pointsCount = if (buckets.size == 1) 2 else buckets.size
        val stepX = if (pointsCount > 1) chartW / (pointsCount - 1) else chartW

        val totalPts = ArrayList<Pair<Float, Float>>(pointsCount)
        val blockedPts = ArrayList<Pair<Float, Float>>(pointsCount)

        for (i in 0 until pointsCount) {
            val item = buckets[if (buckets.size == 1) 0 else i]
            val x = padLeft + stepX * i
            val yTotal = bottomY - (item.total.toFloat() / maxVal) * chartH
            val yBlocked = bottomY - (item.blocked.toFloat() / maxVal) * chartH
            totalPts.add(x to yTotal)
            blockedPts.add(x to yBlocked)
        }

        buildSmoothPaths(totalPts, bottomY, totalPath, totalFillPath)
        buildSmoothPaths(blockedPts, bottomY, blockedPath, blockedFillPath)

        totalFillPaint.shader = LinearGradient(
            0f,
            padTop,
            0f,
            bottomY,
            withAlpha(accentColor, 72),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        blockedFillPaint.shader = LinearGradient(
            0f,
            padTop,
            0f,
            bottomY,
            withAlpha(blockedColor, 58),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )

        canvas.drawPath(totalFillPath, totalFillPaint)
        canvas.drawPath(blockedFillPath, blockedFillPaint)
        canvas.drawPath(totalPath, totalStrokePaint)
        canvas.drawPath(blockedPath, blockedStrokePaint)

        // Draw up to 5 evenly spaced X-axis time labels.
        val labelCount = minOf(5, buckets.size)
        val fmt = if (isHourly) hourFormatter else dayFormatter
        val labelY = h - 6f * density
        if (labelCount == 1) {
            val label = synchronized(fmt) { fmt.format(Date(buckets[0].bucket)) }
            canvas.drawText(label, w / 2f, labelY, labelPaint)
        } else {
            val step = (buckets.size - 1).toFloat() / (labelCount - 1)
            for (k in 0 until labelCount) {
                val idx = (k * step).toInt().coerceIn(0, buckets.lastIndex)
                val item = buckets[idx]
                val x = (padLeft + stepX * idx).coerceIn(padLeft + 18f * density, w - padRight - 18f * density)
                val label = synchronized(fmt) { fmt.format(Date(item.bucket)) }
                canvas.drawText(label, x, labelY, labelPaint)
            }
        }
    }

    private fun buildSmoothPaths(
        pts: List<Pair<Float, Float>>,
        bottomY: Float,
        linePath: Path,
        fillPath: Path,
    ) {
        linePath.reset()
        fillPath.reset()
        if (pts.isEmpty()) return

        linePath.moveTo(pts[0].first, pts[0].second)
        fillPath.moveTo(pts[0].first, bottomY)
        fillPath.lineTo(pts[0].first, pts[0].second)

        for (i in 1 until pts.size) {
            val (x0, y0) = pts[i - 1]
            val (x1, y1) = pts[i]
            val midX = (x0 + x1) / 2f
            linePath.cubicTo(midX, y0, midX, y1, x1, y1)
            fillPath.cubicTo(midX, y0, midX, y1, x1, y1)
        }
        fillPath.lineTo(pts.last().first, bottomY)
        fillPath.close()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
