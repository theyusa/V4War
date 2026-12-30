package io.nekohasekai.sagernet.ui.profiles

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isGone
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import kotlin.math.max

/**
 * The type line of a profile card: the type, the test result right after it and the traffic at the end. When the
 * three do not fit on one line, the result takes a line of its own above them and wraps there between its items.
 * Decided while measuring, so a bound card is laid out once.
 */
class TypeLineLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {

    private val gap = dp2px(8)
    private val progressGap = dp2px(6)
    private val lineGap = dp2px(4)

    private lateinit var type: View
    private lateinit var progress: View
    private lateinit var result: TextView
    private lateinit var traffic: TextView

    /** Where [traffic] is placed relative to [type] (badges) and [result] (latency/exit IP). */
    private enum class TrafficSlot { NONE, WITH_BADGES, WITH_RESULT, OWN_LINE }

    /** The last measure kept the result beside the type; else its own line is [resultLineHeight] tall. */
    private var inline = true
    private var trafficSlot = TrafficSlot.NONE
    private var resultLineHeight = 0
    private var badgeLineHeight = 0

    override fun onFinishInflate() {
        super.onFinishInflate()
        type = findViewById<View?>(R.id.profile_badges) ?: findViewById(R.id.profile_type)
        progress = findViewById(R.id.test_progress)
        result = findViewById(R.id.profile_result)
        traffic = findViewById(R.id.traffic_text)
    }

    override fun shouldDelayChildPressedState() = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val bounded = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
        val content = if (bounded) {
            (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        } else Int.MAX_VALUE
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        fun upTo(size: Int) =
            if (bounded) MeasureSpec.makeMeasureSpec(size.coerceAtLeast(0), MeasureSpec.AT_MOST) else free

        type.measure(upTo(content), free)
        if (!traffic.isGone) traffic.measure(upTo(content), free)
        if (!progress.isGone) progress.measure(free, free)
        if (!result.isGone) result.measure(free, free)

        val hasTraffic = !traffic.isGone
        val trafficW = if (hasTraffic) traffic.measuredWidth else 0
        val trafficGapW = if (hasTraffic) gap + trafficW else 0
        val resultW = resultWidth()

        val allOnOneLine = resultW == 0 || type.measuredWidth + gap + resultW + trafficGapW <= content
        val badgesAndTrafficFit = !hasTraffic || type.measuredWidth + gap + trafficW <= content
        inline = allOnOneLine && badgesAndTrafficFit

        val width: Int
        val height: Int
        if (inline) {
            trafficSlot = if (hasTraffic) TrafficSlot.WITH_BADGES else TrafficSlot.NONE
            resultLineHeight = 0
            badgeLineHeight = max(textHeight(type, result, traffic), heightOf(progress))
            width = type.measuredWidth + (if (resultW > 0) gap + resultW else 0) + trafficGapW
            height = badgeLineHeight
        } else {
            val resultAndTrafficFit = hasTraffic && resultW > 0 && resultW + gap + trafficW <= content
            trafficSlot = when {
                !hasTraffic -> TrafficSlot.NONE
                badgesAndTrafficFit -> TrafficSlot.WITH_BADGES
                resultAndTrafficFit -> TrafficSlot.WITH_RESULT
                else -> TrafficSlot.OWN_LINE
            }
            if (!result.isGone) {
                val maxResultW = if (trafficSlot == TrafficSlot.WITH_RESULT) {
                    content - leadWidth() - gap - trafficW
                } else {
                    content - leadWidth()
                }
                result.measure(upTo(maxResultW), free)
            }
            val measuredResultW = resultWidth()
            resultLineHeight = when {
                measuredResultW == 0 -> 0
                trafficSlot == TrafficSlot.WITH_RESULT -> max(heightOf(progress), textHeight(result, traffic))
                else -> max(heightOf(progress), heightOf(result))
            }
            badgeLineHeight = if (trafficSlot == TrafficSlot.WITH_BADGES) textHeight(type, traffic) else heightOf(type)
            val topLineW = if (trafficSlot == TrafficSlot.WITH_RESULT) measuredResultW + gap + trafficW else measuredResultW
            val midLineW = if (trafficSlot == TrafficSlot.WITH_BADGES) type.measuredWidth + gap + trafficW else type.measuredWidth
            val botLineW = if (trafficSlot == TrafficSlot.OWN_LINE) trafficW else 0
            width = max(topLineW, max(midLineW, botLineW))
            var totalH = badgeLineHeight
            if (resultLineHeight > 0) totalH += resultLineHeight + lineGap
            if (trafficSlot == TrafficSlot.OWN_LINE) totalH += lineGap + heightOf(traffic)
            height = totalH
        }
        setMeasuredDimension(
            resolveSize(width + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(height + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val end = r - l - paddingRight
        val contentHeight = b - t - paddingTop - paddingBottom

        // x counts from the start edge, the right one in RTL
        fun place(child: View, x: Int, top: Int) {
            val left = if (rtl) end - x - child.measuredWidth else paddingLeft + x
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
        }

        val resultX = if (inline) type.measuredWidth + gap else 0
        val resultHeight = if (inline) contentHeight else resultLineHeight
        if (!progress.isGone) place(progress, resultX, paddingTop + (resultHeight - progress.measuredHeight) / 2)
        if (!result.isGone) {
            val offset = when {
                inline -> textTop(result, resultHeight, type, result, traffic)
                trafficSlot == TrafficSlot.WITH_RESULT -> textTop(result, resultHeight, result, traffic)
                else -> (resultHeight - result.measuredHeight) / 2
            }
            place(result, resultX + leadWidth(), paddingTop + offset)
        }

        val badgeTop = if (inline || resultLineHeight == 0) paddingTop else paddingTop + resultLineHeight + lineGap
        val badgeH = if (inline) contentHeight else badgeLineHeight
        val badgeLine = when {
            inline -> arrayOf(type, result, traffic)
            trafficSlot == TrafficSlot.WITH_BADGES -> arrayOf(type, traffic)
            else -> arrayOf(type)
        }
        place(type, 0, badgeTop + textTop(type, badgeH, *badgeLine))

        if (!traffic.isGone) {
            val endX = (end - paddingLeft - traffic.measuredWidth).coerceAtLeast(0)
            when (trafficSlot) {
                TrafficSlot.WITH_BADGES -> place(traffic, endX, badgeTop + textTop(traffic, badgeH, *badgeLine))
                TrafficSlot.WITH_RESULT -> place(traffic, endX, paddingTop + textTop(traffic, resultHeight, result, traffic))
                TrafficSlot.OWN_LINE -> place(traffic, endX, badgeTop + badgeH + lineGap)
                TrafficSlot.NONE -> Unit
            }
        }
    }

    /** The spinner and its gap before the result text. */
    private fun leadWidth() =
        if (progress.isGone) 0 else progress.measuredWidth + if (result.isGone) 0 else progressGap

    private fun resultWidth() = leadWidth() + if (result.isGone) 0 else result.measuredWidth

    private fun heightOf(view: View) = if (view.isGone) 0 else view.measuredHeight

    /** The height of the shown [views] on one baseline: emoji make a text taller than its neighbours. */
    private fun textHeight(vararg views: View): Int {
        val shown = views.filter { !it.isGone }
        if (shown.isEmpty()) return 0
        val baselines = shown.map { baselineOf(it) }
        val maxAbove = baselines.max()
        val maxBelow = shown.indices.maxOf { shown[it].measuredHeight - baselines[it] }
        return maxAbove + maxBelow
    }

    /** The top of [view] in a line [height] tall where the shown [views] share one baseline, centred. */
    private fun textTop(view: View, height: Int, vararg views: View): Int {
        val shown = views.filter { !it.isGone }
        if (shown.isEmpty()) return 0
        val maxAbove = shown.maxOf { baselineOf(it) }
        return (height - textHeight(*views)) / 2 + maxAbove - baselineOf(view)
    }

    private fun baselineOf(view: View): Int {
        val b = view.baseline
        return if (b >= 0) b else view.measuredHeight
    }
}
