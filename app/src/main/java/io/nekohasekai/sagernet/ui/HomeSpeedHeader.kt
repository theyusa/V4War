package io.nekohasekai.sagernet.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.TextViewCompat
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px

/** Keep the two live rates at the trailing edge, including on one-third tiles. */
class HomeSpeedHeader(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val heading by lazy { findViewById<LinearLayout>(R.id.home_speed_heading) }
    private val title by lazy { findViewById<TextView>(R.id.home_title_network_speed) }
    private val legend by lazy { findViewById<LinearLayout>(R.id.home_speed_legend) }
    private val rate by lazy { findViewById<TextView>(R.id.home_speed_rate_text) }
    private var lastWidth = -1
    private var stacked = true
    private var down: CharSequence = ""
    private var up: CharSequence = ""
    private var downColor = 0
    private var upColor = 0

    fun setColors(download: Int, upload: Int) {
        downColor = download
        upColor = upload
        fun dot(color: Int) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        findViewById<View>(R.id.home_speed_dot_vpn).background = dot(download)
        findViewById<View>(R.id.home_speed_dot_up).background = dot(upload)
        render()
    }

    fun showRates(download: CharSequence, upload: CharSequence) {
        down = download
        up = upload
        render()
    }

    private fun render() {
        if (down.isEmpty() && up.isEmpty()) return
        rate.text = SpannableStringBuilder().apply {
            append("\u2193", ForegroundColorSpan(downColor), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append('\u00a0').append(down)
            append(if (stacked) "\n" else "   ")
            append("\u2191", ForegroundColorSpan(upColor), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append('\u00a0').append(up)
        }
        rate.contentDescription = context.getString(R.string.live_graph_down) + " $down, " +
            context.getString(R.string.live_graph_up) + " $up"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        if (width != lastWidth && width > 0) {
            lastWidth = width
            isBaselineAligned = false
            val scale = resources.configuration.fontScale.coerceAtLeast(1f)
            val compact = width < dp2px(145) * scale
            val full = context.getString(R.string.home_network_speed)
            title.textSize = if (compact) 10.5f else 12f
            val titleWidth = Layout.getDesiredWidth(full, title.paint) + dp2px(21)
            title.text = if (titleWidth + dp2px(95) * scale <= width) full else context.getString(R.string.home_speed_short)
            title.contentDescription = full
            heading.orientation = if (compact) VERTICAL else HORIZONTAL
            title.updateLayoutParams<LayoutParams> { marginStart = if (compact) 0 else dp2px(5) }
            title.maxWidth = (width * if (compact) 0.34f else 0.46f).toInt()
            val free = width - minOf(title.maxWidth.toFloat(), Layout.getDesiredWidth(title.text, title.paint)) -
                dp2px(if (compact) 6 else 26)
            legend.measure(MeasureSpec.UNSPECIFIED, heightMeasureSpec)
            legend.isVisible = free >= legend.measuredWidth + dp2px(145) * scale
            stacked = free < dp2px(145) * scale
            rate.maxLines = if (stacked) 2 else 1
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                rate, 10, if (compact) 12 else if (stacked) 13 else 15, 1, TypedValue.COMPLEX_UNIT_SP
            )
            render()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
