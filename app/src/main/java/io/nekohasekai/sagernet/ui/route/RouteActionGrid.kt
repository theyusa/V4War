package io.nekohasekai.sagernet.ui.route

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import io.nekohasekai.sagernet.ktx.dp2px

/** Equal-width shortcuts with row heights measured from the actual translated labels. */
class RouteActionGrid(context: Context, attrs: AttributeSet) : ViewGroup(context, attrs) {
    private val gap = dp2px(4)
    private var columns = 1

    private fun rows(): List<List<View>> {
        val items = children.filter { it.visibility != GONE }.toList()
        // Keep the last two rows balanced when ten actions span three columns.
        return if (columns == 3 && items.size == 10) {
            items.take(6).chunked(3) + items.drop(6).chunked(2)
        } else items.chunked(columns)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val space = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val scale = resources.configuration.fontScale.coerceAtLeast(1f)
        val items = children.filter { it.visibility != GONE }.toList()
        val capacity = ((space + gap) / (dp2px(60) * scale + gap)).toInt()
        columns = when {
            capacity >= 5 && items.size == 10 -> 5
            capacity >= 3 -> 3
            else -> 2
        }
        var height = paddingTop + paddingBottom
        for (row in rows()) {
            val cell = ((space + gap) / row.size - gap).coerceAtLeast(0)
            val exact = MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY)
            var tallest = 0
            for (item in row) {
                item.measure(exact, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                tallest = maxOf(tallest, item.measuredHeight)
            }
            for (item in row) item.measure(exact, MeasureSpec.makeMeasureSpec(tallest, MeasureSpec.EXACTLY))
            height += tallest + gap
        }
        setMeasuredDimension(width, resolveSize(if (items.isEmpty()) height else height - gap, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var y = paddingTop
        for (row in rows()) {
            val cell = row.first().measuredWidth
            var x = (width - row.size * (cell + gap) + gap) / 2
            for (item in row) {
                val left = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) width - x - cell else x
                item.layout(left, y, left + cell, y + item.measuredHeight)
                x += cell + gap
            }
            y += row.first().measuredHeight + gap
        }
    }
}
