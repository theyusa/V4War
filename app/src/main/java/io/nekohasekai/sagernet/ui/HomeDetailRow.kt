package io.nekohasekai.sagernet.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import io.nekohasekai.sagernet.R
import androidx.core.graphics.ColorUtils
import android.graphics.drawable.GradientDrawable
import android.widget.TextView
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper

class HomeDetailRow(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val accent = ExpressiveSettingsHelper.resolveAccentColor(context)
    private val symbols = listOf(R.drawable.ic_hardware_router, R.drawable.ic_action_dns, R.drawable.ic_baseline_compare_arrows_24)
    private val fields = List(3) { index ->
        val box = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp2px(8), dp2px(5), dp2px(8), dp2px(5))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp2px(12).toFloat()
                setColor(ColorUtils.setAlphaComponent(accent, 24))
            }
            addView(ImageView(context).apply {
                setImageResource(symbols[index])
                setColorFilter(accent)
            }, LayoutParams(dp2px(16), dp2px(16)).apply { bottomMargin = dp2px(3) })
        }
        addView(box)
        val label = TextView(context).apply {
            textSize = 11f
            setTextColor(context.getColorAttr(android.R.attr.textColorSecondary))
            box.addView(this)
        }
        val value = TextView(context).apply {
            textSize = 13f
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            setTextColor(context.getColorAttr(android.R.attr.textColorPrimary))
            box.addView(this)
        }
        label to value
    }

    fun resize(span: Int) {
        val inline = span == 3
        fields.forEachIndexed { index, (label, value) ->
            val cell = getChildAt(index) as LinearLayout
            cell.visibility = if (index == 0 || span >= 4) View.VISIBLE else View.GONE
            cell.layoutParams = LayoutParams(0, -1, if (span >= 4 && index == 2) 0.72f else 1f).apply {
                if (index > 0) marginStart = dp2px(5)
            }
            cell.orientation = if (inline) HORIZONTAL else VERTICAL
            cell.getChildAt(0).apply {
                visibility = if (span >= 4) View.VISIBLE else View.GONE
                layoutParams = LayoutParams(dp2px(13), dp2px(13)).apply { bottomMargin = dp2px(1) }
            }
            val pad = dp2px(if (inline) 6 else 2)
            cell.setPadding(pad, dp2px(2), pad, dp2px(2))
            cell.minimumHeight = 0
            label.gravity = if (inline) Gravity.START else Gravity.CENTER
            value.gravity = if (inline) Gravity.END else Gravity.CENTER
            value.layoutParams = LayoutParams(if (inline) -2 else -1, -2)
            label.layoutParams = if (inline) LayoutParams(0, -2, 1f) else LayoutParams(-1, -2)
            value.maxWidth = if (inline) dp2px(90) else Int.MAX_VALUE
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                value, 10, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP
            )
            label.includeFontPadding = false
            value.includeFontPadding = false
        }
    }

    fun bind(first: Pair<String, String>, second: Pair<String, String>, third: Pair<String, String>) {
        val data = listOf(first, second, third)
        orientation = HORIZONTAL
        fields.forEachIndexed { index, (label, value) ->
            for (item in listOf(label, value)) {
                item.maxLines = 1
                item.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            }
            label.text = data[index].first
            value.text = data[index].second
        }
    }
}
