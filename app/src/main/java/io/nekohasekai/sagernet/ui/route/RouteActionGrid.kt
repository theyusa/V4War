package io.nekohasekai.sagernet.ui.route

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.children
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px

/** Keep icons aligned and reserve the same label space for every shortcut. */
class RouteActionGrid(context: Context, attrs: AttributeSet) : ViewGroup(context, attrs) {
    private val gap = dp2px(4)
    private var groups: List<List<View>> = emptyList()

    private fun rows(items: List<View>, columns: Int): List<List<View>> {
        if (items.isEmpty()) return emptyList()
        val count = (items.size + columns - 1) / columns
        val perRow = items.size / count
        val extra = items.size % count
        var start = 0
        return List(count) { index ->
            val end = start + perRow + if (index < extra) 1 else 0
            items.subList(start, end).also { start = end }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val space = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val scale = resources.configuration.fontScale.coerceAtLeast(1f)
        val items = children.filter { it.visibility != GONE }.toList()
        val capacity = ((space + gap) / (dp2px(52) * scale + gap)).toInt()
        var columns = capacity.coerceIn(1, if (items.size == 10) 5 else 3)
        var tallest: Int
        while (true) {
            groups = rows(items, columns)
            tallest = 0
            var fits = true
            for (row in groups) {
                val cell = ((space + gap) / row.size - gap).coerceAtLeast(0)
                val exact = MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY)
                for (item in row) {
                    item.measure(exact, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                    tallest = maxOf(tallest, item.measuredHeight)
                    if (item.findViewById<TextView>(R.id.tile_label).lineCount > 2) fits = false
                }
            }
            if (fits || columns <= 2) break
            columns--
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
        for (row in groups) {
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
