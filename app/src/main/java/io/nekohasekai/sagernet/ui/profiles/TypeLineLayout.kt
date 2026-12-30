package io.nekohasekai.sagernet.ui.profiles

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px

/** Two independent strips: endpoint with trailing totals, and wrapping badges. */
class TypeLineLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {
    private val gap = dp2px(4)
    private val minAddress = dp2px(108)
    private var starts = IntArray(0)
    private var tops = IntArray(0)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (starts.size < childCount) {
            starts = IntArray(childCount)
            tops = IntArray(childCount)
        }
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val bounded = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
        val width = if (bounded) (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight)
            .coerceAtLeast(0) else Int.MAX_VALUE
        val limit = if (bounded) MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST) else free
        var x = 0
        var y = paddingTop
        var lineStart = 0
        var lineHeight = 0
        var widest = 0

        fun finishLine(end: Int) {
            for (i in lineStart until end) {
                tops[i] = y + (lineHeight - getChildAt(i).measuredHeight) / 2
            }
            widest = maxOf(widest, x)
            y += lineHeight
            lineHeight = 0
            lineStart = end
            x = 0
        }

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            child.measure(limit, free)
            val totals = child.id == R.id.traffic_text || child.id == R.id.traffic_text_inline
            val spacing = if (totals) gap * 2 else gap
            if (x > 0 && x + spacing + child.measuredWidth > width) {
                val remaining = width - spacing - child.measuredWidth
                if (totals && id != R.id.profile_badges && remaining >= minAddress) {
                    // Only the hostname can be shortened. Keep counters and warnings intact.
                    getChildAt(0).measure(MeasureSpec.makeMeasureSpec(remaining, MeasureSpec.AT_MOST), free)
                    x = getChildAt(0).measuredWidth
                } else {
                    finishLine(i)
                    y += gap
                }
            }
            if (x > 0) x += spacing
            starts[i] = x
            x += child.measuredWidth
            lineHeight = maxOf(lineHeight, child.measuredHeight)
        }
        finishLine(childCount)
        val bottom = if (widest > 0 && id != R.id.profile_badges) gap else paddingBottom
        setMeasuredDimension(
            resolveSize(widest + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(y + bottom, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val isTrailingTotals = (child.id == R.id.traffic_text || child.id == R.id.traffic_text_inline) && starts[i] > 0
            val offset = if (isTrailingTotals) {
                width - paddingLeft - paddingRight - child.measuredWidth
            } else starts[i]
            val left = if (layoutDirection == LAYOUT_DIRECTION_RTL) {
                width - paddingRight - offset - child.measuredWidth
            } else paddingLeft + offset
            child.layout(left, tops[i], left + child.measuredWidth, tops[i] + child.measuredHeight)
        }
    }
}
