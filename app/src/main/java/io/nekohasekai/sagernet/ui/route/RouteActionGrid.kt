package io.nekohasekai.sagernet.ui.route

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import io.nekohasekai.sagernet.ktx.dp2px

/** Keep icons aligned and reserve the same label space for every shortcut. */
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
        val groups = rows()
        var tallest = 0
        for (row in groups) {
            val cell = ((space + gap) / row.size - gap).coerceAtLeast(0)
            val exact = MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY)
            for (item in row) {
                item.measure(exact, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                tallest = maxOf(tallest, item.measuredHeight)
            }
        }
        val exactHeight = MeasureSpec.makeMeasureSpec(tallest, MeasureSpec.EXACTLY)
        for (item in items) {
            item.measure(MeasureSpec.makeMeasureSpec(item.measuredWidth, MeasureSpec.EXACTLY), exactHeight)
        }
        val height = paddingTop + paddingBottom + groups.size * tallest + (groups.size - 1).coerceAtLeast(0) * gap
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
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
