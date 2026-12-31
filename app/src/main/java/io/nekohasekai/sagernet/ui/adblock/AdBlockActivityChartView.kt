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
import android.util.TypedValue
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

    var onBucket: ((TimeBucketStat?, Boolean) -> Unit)? = null
    private var selected = -1
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private var points = emptyList<Float>()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(io.nekohasekai.sagernet.R.string.adblock_chart_title)
    }

    fun clearSelection() = select(-1)

    private fun select(index: Int) {
        selected = index
        onBucket?.invoke(buckets.getOrNull(index), isHourly)
        invalidate()
    }

    private fun nearest(x: Float) = points.indices.minByOrNull { kotlin.math.abs(points[it] - x) } ?: -1

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dx = kotlin.math.abs(event.x - downX)
                if (!dragging && dx > slop && dx > kotlin.math.abs(event.y - downY)) {
                    parent.requestDisallowInterceptTouchEvent(true)
                    dragging = true
                }
                if (dragging) nearest(event.x).takeIf { it != selected }?.let { select(it) }
            }
            android.view.MotionEvent.ACTION_UP -> {
                parent.requestDisallowInterceptTouchEvent(false)
                if (!dragging) {
                    val next = nearest(event.x)
                    select(if (next == selected) -1 else next)
                    super.performClick()
                }
                dragging = false
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                parent.requestDisallowInterceptTouchEvent(false)
                dragging = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        select(if (selected < 0) buckets.lastIndex else selected - 1)
        return true
    }

    var bars = true
        set(value) { field = value; invalidate() }

    private var buckets: List<TimeBucketStat> = emptyList()
    private var isHourly: Boolean = true
    private var accentColor: Int = Color.parseColor("#3B82F6")
    private var blockedColor: Int = Color.parseColor("#EF4444")
    private var labelColor: Int = Color.GRAY
    private var emptyMessage: String = "No DNS activity data yet"

    private val density = resources.displayMetrics.density
    private fun sp(value: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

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
        textSize = sp(10f)
        textAlign = Paint.Align.CENTER
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(12.5f)
        textAlign = Paint.Align.CENTER
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val yLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(9.5f)
        textAlign = Paint.Align.RIGHT
    }

    private val totalPath = Path()
    private val blockedPath = Path()
    private val totalFillPath = Path()
    private val blockedFillPath = Path()

    private val hourFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dayFormatter = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMdd"), Locale.getDefault())

    fun setChartData(
        buckets: List<TimeBucketStat>,
        isHourly: Boolean,
        accentColor: Int,
        blockedColor: Int,
        labelColor: Int,
        emptyMessage: String,
    ) {
        if (this.buckets.size != buckets.size) selected = -1
        this.buckets = buckets
        this.isHourly = isHourly
        this.accentColor = accentColor
        this.blockedColor = blockedColor
        this.labelColor = labelColor
        this.emptyMessage = emptyMessage

        totalStrokePaint.color = accentColor
        blockedStrokePaint.color = blockedColor
        labelPaint.color = labelColor
        yLabelPaint.color = withAlpha(labelColor, 200)
        onBucket?.invoke(buckets.getOrNull(selected), isHourly)
        emptyPaint.color = labelColor
        gridPaint.color = withAlpha(labelColor, 42)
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

        val series = buckets
        if (series.size < 2) return
        val padLeft = 36f * density
        val padRight = 14f * density
        val padTop = 12f * density
        val padBottom = 24f * density
        val chartW = (w - padLeft - padRight).coerceAtLeast(1f)
        val chartH = (h - padTop - padBottom).coerceAtLeast(1f)
        val bottomY = padTop + chartH

        val rawMax = max(1, series.maxOf { max(it.total, it.blocked) })
        val maxVal = rawMax.toFloat()

        for (i in 0..2) {
            if (i == 1 && rawMax < 2) continue
            val gy = padTop + (chartH * i / 2f)
            canvas.drawLine(padLeft, gy, padLeft + chartW, gy, gridPaint)
            val tickVal = when (i) {
                0 -> formatCompactCount(rawMax)
                1 -> formatCompactCount(max(1, rawMax / 2))
                else -> "0"
            }
            canvas.drawText(tickVal, padLeft - 6f * density, gy + 3.5f * density, yLabelPaint)
        }

        val stepX = chartW / (series.size - 1)
        points = series.indices.map { i ->
            if (bars) padLeft + chartW * (i + .5f) / series.size else padLeft + stepX * i
        }
        if (bars) {
            val slot = chartW / series.size
            val half = minOf(slot * .36f, density * 11f)
            val radius = minOf(half, 3f * density)
            series.forEachIndexed { index, stat ->
                val x = padLeft + slot * (index + .5f)
                fun bar(count: Int, color: Int) {
                    if (count == 0) return
                    dotPaint.color = color
                    val top = bottomY - max(density * 2, count * chartH / maxVal)
                    canvas.drawRoundRect(x - half, top, x + half, bottomY, radius, radius, dotPaint)
                }
                bar(stat.total, withAlpha(accentColor, 112))
                bar(stat.blocked, blockedColor)
            }
        } else {
            drawLines(canvas, series, padLeft, stepX, bottomY, chartH, maxVal, padTop)
        }

        points.getOrNull(selected)?.let { x ->
            val half = chartW / series.size * .47f
            dotPaint.color = withAlpha(blockedColor, 44)
            canvas.drawRoundRect(x-half, padTop, x+half, bottomY, 4*density, 4*density, dotPaint)
            dotPaint.color = blockedColor
            canvas.drawRect(x-density*.6f, padTop, x+density*.6f, bottomY, dotPaint)
            canvas.drawCircle(x, bottomY - series[selected].blocked * chartH / maxVal, density*4, dotPaint)
        }

        // Draw up to 5 evenly spaced X-axis time labels.
        val labelCount = minOf(5, series.size, (chartW / (labelPaint.measureText("00:00") + 8 * density)).toInt().coerceAtLeast(2))
        val fmt = if (isHourly) hourFormatter else dayFormatter
        val labelY = h - 6f * density
        val step = (series.size - 1).toFloat() / (labelCount - 1)
        for (k in 0 until labelCount) {
            val idx = (k * step).toInt().coerceIn(0, series.lastIndex)
            val item = series[idx]
            val x = (if (bars) padLeft + chartW * (idx + .5f) / series.size else padLeft + stepX * idx)
                .coerceIn(padLeft, max(padLeft, w - labelPaint.measureText("00:00") / 2))
            val label = synchronized(fmt) { fmt.format(Date(item.bucket + if (isHourly) 3_600_000L else 86_400_000L)) }
            canvas.drawText(label, x, labelY, labelPaint)
        }
    }

    private fun drawLines(
        canvas: Canvas, series: List<TimeBucketStat>, padLeft: Float, stepX: Float,
        bottomY: Float, chartH: Float, maxVal: Float, padTop: Float,
    ) {
        val totalPts = ArrayList<Pair<Float, Float>>(series.size)
        val blockedPts = ArrayList<Pair<Float, Float>>(series.size)

        for (i in series.indices) {
            val item = series[i]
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

        val dotRadius = 3f * density
        for (i in series.indices) {
            if (series[i].total > 0) {
                dotPaint.color = accentColor
                canvas.drawCircle(totalPts[i].first, totalPts[i].second, dotRadius, dotPaint)
            }
            if (series[i].blocked > 0) {
                dotPaint.color = blockedColor
                canvas.drawCircle(blockedPts[i].first, blockedPts[i].second, dotRadius, dotPaint)
            }
        }

    }

    private fun formatCompactCount(value: Int): String = when {
        value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000f)
        value >= 1_000 -> String.format(Locale.US, "%.1fk", value / 1_000f)
        else -> value.toString()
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
