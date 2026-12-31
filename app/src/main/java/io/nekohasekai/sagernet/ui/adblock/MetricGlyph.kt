package io.nekohasekai.sagernet.ui.adblock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import io.nekohasekai.sagernet.adblock.TimeBucketStat

class MetricGlyph(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp = resources.displayMetrics.density
    private var fraction = 0f
    private var samples: List<TimeBucketStat>? = null
    private var focusTime: Long? = null

    fun trend(data: List<TimeBucketStat>, selection: TimeBucketStat?, tint: Int) {
        samples = data
        focusTime = selection?.bucket
        ink.color = tint
        invalidate()
    }

    fun ratio(value: Float, tint: Int) {
        fraction = value.coerceIn(0f, 1f)
        ink.color = tint
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (width < 20 * dp) return
        val data = samples
        if (data == null) {
            val size = minOf(width, height).toFloat()
            val left = if (layoutDirection == LAYOUT_DIRECTION_RTL) 0f else width - size
            val top = (height - size) / 2
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = size * .13f
            ink.strokeCap = Paint.Cap.ROUND
            canvas.translate(left + size / 2, top + size / 2)
            val r = (size - ink.strokeWidth) / 2
            ink.alpha = 42
            canvas.drawCircle(0f, 0f, r, ink)
            ink.alpha = 255
            if (fraction > 0) canvas.drawArc(-r, -r, r, r, -90f, fraction * 360, false, ink)
            return
        }
        val peak = data.maxOfOrNull { it.total }?.coerceAtLeast(1) ?: return
        val slot = width.toFloat() / data.size
        ink.style = Paint.Style.FILL
        data.forEachIndexed { i, sample ->
            ink.alpha = when {
                sample.bucket == focusTime -> 255
                sample.total == 0 -> 50
                focusTime != null -> 92
                else -> 210
            }
            val h = maxOf(2 * dp, (height - 4 * dp) * sample.total / peak)
            val x = slot * i
            canvas.drawRoundRect(x + slot * .12f, height - dp - h,
                x + slot * .88f, height - dp, dp, dp, ink)
        }
    }
}
