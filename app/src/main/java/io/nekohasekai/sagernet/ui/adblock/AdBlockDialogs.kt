package io.nekohasekai.sagernet.ui.adblock

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import io.nekohasekai.sagernet.widget.applyInsetPadding
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.Theme

internal fun MaterialAlertDialogBuilder.present(): AlertDialog = create().apply {
    setOnShowListener { ExpressiveSettingsHelper.styleExpressiveAlertDialog(this) }
    show()
}

/** Keep long package names and permission scopes readable, including at larger font scales. */
internal class AdBlockChoices(
    context: Context,
    items: List<String> = emptyList(),
    private val selected: Int = -1,
) : ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, items.toMutableList()) {
    private val accent = ExpressiveSettingsHelper.resolveAccentColor(context)
    private val surface = Theme.resolveCardBackground(context)
    private fun dp(n: Int) = (context.resources.displayMetrics.density * n).toInt()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val active = selected == position
        return (convertView as? TextView ?: TextView(context)).apply {
            val label = getItem(position).orEmpty()
            val split = label.indexOf('\n')
            text = if (split < 0) label else android.text.SpannableString(label).apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, split, 0)
                setSpan(android.text.style.RelativeSizeSpan(.87f), split + 1, length, 0)
            }
            textSize = 15f
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(56)
            setTextColor(context.getColorAttr(android.R.attr.textColorPrimary))
            compoundDrawablePadding = dp(10)
            val end = if (active) R.drawable.ic_baseline_check_circle_24 else R.drawable.ic_chevron_right_24
            val icon = context.getDrawable(end)?.mutate()?.also {
                it.setTint(if (active) accent else context.getColorAttr(android.R.attr.textColorSecondary))
            }
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, icon, null)
            background = android.graphics.drawable.InsetDrawable(GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(ColorUtils.blendARGB(surface, accent, if (active) .16f else .055f))
                setStroke(dp(1), if (active) accent else Theme.resolveCardStrokeColor(context, false))
            }, dp(6), dp(3), dp(6), dp(3))
            setPaddingRelative(dp(20), dp(14), dp(18), dp(14))
            isSelected = active
        }
    }
}

internal fun Context.pickAdBlockOption(
    title: CharSequence, items: List<String>, selected: Int = -1, choose: (Int) -> Unit,
) {
    // A ListView measures a multiline choice at the height of a short row on some skins.
    val options = AdBlockChoices(this, items, selected)
    val column = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        val gap = (resources.displayMetrics.density * 8).toInt()
        setPadding(gap, gap, gap, gap)
    }
    val scroll = androidx.core.widget.NestedScrollView(this).apply { addView(column) }
    val dialog = MaterialAlertDialogBuilder(this)
        .setTitle(title)
        .setView(scroll)
        .setNegativeButton(android.R.string.cancel, null)
        .create()
    items.indices.forEach { index ->
        column.addView(options.getView(index, null, column).apply {
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                choose(index)
            }
        }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    dialog.setOnShowListener {
        ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog)
        scroll.post {
            column.getChildAt(selected)?.let { row ->
                if (row.bottom > scroll.height) scroll.scrollTo(0, row.bottom - scroll.height)
            }
        }
    }
    dialog.show()
}

internal fun Context.showAdBlockSheet(
    heading: String,
    summary: String,
    color: Int,
    fields: List<Pair<String, String>>,
    actions: List<Pair<Int, () -> Unit>>,
    source: (suspend () -> String?)? = null,
) {
    fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    val dialog = BottomSheetDialog(this)
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(10), dp(20), dp(18))
    }
    fun label(value: String, size: Float, ink: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(ink)
    }
    val main = getColorAttr(android.R.attr.textColorPrimary)
    val muted = getColorAttr(android.R.attr.textColorSecondary)
    content.addView(View(this).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(3).toFloat()
            setColor(ColorUtils.setAlphaComponent(muted, 110))
        }
    }, LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
    content.addView(label(heading, 21f, main).apply {
        typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
        setPadding(0, dp(18), 0, dp(8))
        setTextIsSelectable(true)
    })
    content.addView(label(summary, 13f, color).apply { setPadding(0, 0, 0, dp(18)) })
    val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    ExpressiveSettingsHelper.styleExpressiveNestedBox(group, cornerRadiusDp = 18f, strokeAlpha = 110)
    fields.forEachIndexed { i, (key, value) ->
        if (i > 0) group.addView(View(this).apply {
            setBackgroundColor(ColorUtils.setAlphaComponent(muted, 36))
        }, LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(14); marginEnd = dp(14) })
        val compact = resources.configuration.screenWidthDp < 360 || resources.configuration.fontScale > 1.2f
        val row = LinearLayout(this).apply {
            orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13))
        }
        row.addView(label(key, 13f, muted), if (compact) LinearLayout.LayoutParams(-1,-2)
            else LinearLayout.LayoutParams(0,-2, .39f))
        row.addView(label(value, 14f, main).apply {
            gravity = if (compact) Gravity.START else Gravity.END
            setTextIsSelectable(true)
        }, if (compact) LinearLayout.LayoutParams(-1,-2) else LinearLayout.LayoutParams(0,-2,.61f))
        group.addView(row)
    }
    val sourceText = label("…", 14f, main)
    val sourceRow = LinearLayout(this)
    if (source != null) {
        sourceRow.orientation = LinearLayout.VERTICAL
        sourceRow.setPadding(dp(14), dp(12), dp(14), dp(14))
        sourceRow.addView(label(getString(R.string.adblock_log_source_detail, "").trim().trimEnd('·', ':', '：'), 13f, muted))
        sourceRow.addView(sourceText)
        group.addView(sourceRow)
    }
    if (group.childCount > 0) content.addView(group)
    actions.forEachIndexed { i, (title, action) ->
        val button = MaterialButton(this).apply {
            setText(title)
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { dialog.dismiss(); action() }
        }
        if (i == 0) ExpressiveSettingsHelper.stylePrimaryButton(button)
        else ExpressiveSettingsHelper.styleOutlinedButton(button)
        content.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (i == 0) 14 else 4) })
    }
    val scroll = NestedScrollView(this).apply {
        addView(content)
        background = GradientDrawable().apply {
            val r = dp(28).toFloat()
            cornerRadii = floatArrayOf(r,r,r,r,0f,0f,0f,0f)
            setColor(ColorUtils.setAlphaComponent(Theme.resolveCardBackground(context), 255))
        }
        applyInsetPadding(bottom = true, horizontal = true)
    }
    dialog.setContentView(scroll)
    dialog.setOnShowListener {
        (scroll.parent as? View)?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }
    dialog.show()
    if (source != null) {
        val job = dialog.lifecycleScope.launch {
            val result = source()
            if (result.isNullOrBlank()) sourceRow.visibility = View.GONE
            else sourceText.text = result
        }
        dialog.setOnDismissListener { job.cancel() }
    }
}
