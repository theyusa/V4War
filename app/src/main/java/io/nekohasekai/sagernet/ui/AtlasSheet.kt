package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.utils.setHapticClickListener
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.ui.test.TestFormat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.R as M
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr

internal data class AtlasChoice(
    val name: CharSequence,
    val icon: Int = 0,
    val detail: String = "",
    val count: Int? = null,
    val destructive: Boolean = false,
    val menuItem: android.view.MenuItem? = null,
    val divider: Boolean = false,
)

internal fun Context.countrySheet(counts: Map<String, Int>, current: String?, choose: (String?) -> Unit) {
    val codes = listOf(null) + AtlasCountry.ordered(counts.keys + listOfNotNull(current))
    val choices = codes.map { code ->
        val label = if (code.isNullOrEmpty()) AtlasCountry.name(this, code) else TestFormat.countryName(code)
        AtlasChoice(label, count = if (code == null) counts.values.sum() else counts[code] ?: 0)
    }
    atlasSheet(getString(R.string.cag_exit_country), choices, codes.indexOf(current),
        countryCodes = codes) { choose(codes[it]) }
}

internal fun Context.atlasSheet(
    title: String, choices: List<AtlasChoice>, selected: Int = -1, note: String = "",
    countryCodes: List<String?>? = null, choose: (Int) -> Unit,
) {
    val dialog = BottomSheetDialog(this)
    val ctx = dialog.context
    val surface = ColorUtils.setAlphaComponent(ctx.getColorAttr(M.attr.colorSurfaceContainerLow), 255)
    val ink = ctx.getColorAttr(M.attr.colorOnSurface)
    val muted = ctx.getColorAttr(M.attr.colorOnSurfaceVariant)
    val primary = ctx.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
    val secondary = ctx.getColorAttr(M.attr.colorTertiary)
    val error = ctx.getColorAttr(androidx.appcompat.R.attr.colorError)
    fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
    }
    fun box(row: Boolean = false) = LinearLayout(ctx).apply {
        orientation = if (row) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
    }
    fun text(value: CharSequence, size: Int, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    fun icon(id: Int, tint: Int, pad: Int) = ImageView(ctx).apply {
        setImageResource(id)
        setColorFilter(tint)
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }
    fun View.touch(action: () -> Unit) {
        isFocusable = true
        foreground = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 50)), null, shape(-1, 18))
        setHapticClickListener { action() }
    }
    val root = box().apply {
        background = shape(surface, 28)
        setPadding(dp(16), dp(10), dp(16), dp(20))
    }
    root.addView(View(ctx).apply { background = shape(ColorUtils.setAlphaComponent(muted, 95), 3) },
        LinearLayout.LayoutParams(dp(38), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
    val header = box(true).apply { setPadding(dp(6), dp(10), 0, dp(8)) }
    val heading = box()
    heading.addView(text(title, 20, ink, true))
    if (countryCodes != null) heading.addView(text(getString(R.string.atlas_countries,
        countryCodes.count { !it.isNullOrEmpty() }, choices.first().count), 13, muted))
    header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
    header.addView(icon(R.drawable.ic_navigation_close, muted, 13).apply {
        contentDescription = getString(android.R.string.cancel)
        background = shape(ColorUtils.blendARGB(surface, muted, .09f), 24)
        touch { dialog.dismiss() }
    }, dp(48), dp(48))
    root.addView(header, -1, -2)
    val rows = box()
    val scroll = NestedScrollView(ctx).apply { addView(rows, -1, -2) }
    if (countryCodes != null) {
        fun countryRow(index: Int): View {
            val entry = choices[index]
            val code = countryCodes[index]
            val active = selected == index
            val row = box(true).apply {
                isSelected = active
                minimumHeight = dp(48)
                setPaddingRelative(dp(10), dp(6), dp(12), dp(6))
                if (active) background = shape(ColorUtils.blendARGB(surface, primary, .14f), 16)
                touch { dialog.dismiss(); choose(index) }
            }
            val glyph = when (code) {
                null -> icon(R.drawable.baseline_public_24, primary, 4)
                "" -> icon(R.drawable.ic_baseline_help_outline_24, muted, 4)
                else -> text(ProxyEntity.countryFlag(code), 19, ink).apply { gravity = Gravity.CENTER }
            }
            row.addView(glyph, dp(32), dp(32))
            row.addView(text(entry.name, 15, if (active) primary else ink, active || index == 0).apply {
                setPaddingRelative(dp(10), 0, dp(6), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (active) row.addView(icon(R.drawable.ic_baseline_check_circle_24, primary, 3), dp(26), dp(26))
            else if (!code.isNullOrEmpty()) row.addView(text(code, 12, muted))
            row.addView(text(entry.count.toString(), 13, if (active) primary else ink, true).apply {
                background = shape(ColorUtils.blendARGB(surface, if (active) primary else muted, .12f), 12)
                gravity = Gravity.CENTER
                minWidth = dp(34)
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
            return row
        }
        val search = android.widget.EditText(ctx).apply {
            hint = getString(R.string.atlas_country_search)
            setSingleLine()
            textSize = 14f
            background = null
            setPadding(0, 0, 0, 0)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val clear = icon(R.drawable.ic_navigation_close, muted, 14).apply {
            contentDescription = getString(android.R.string.cancel)
            touch { search.text.clear() }
        }
        val sort = text("A–Z", 13, primary, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            background = shape(ColorUtils.blendARGB(surface, primary, .12f), 16)
            contentDescription = getString(R.string.atlas_count)
        }
        val tools = box(true)
        val input = box(true).apply {
            background = shape(ColorUtils.blendARGB(surface, muted, .085f), 16)
            addView(icon(R.drawable.ic_baseline_manage_search_24, muted, 10), dp(44), dp(44))
            addView(search, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(clear, dp(48), dp(48))
        }
        tools.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        tools.addView(sort, LinearLayout.LayoutParams(-2, dp(48)).apply { marginStart = dp(8) })
        if (choices.size > 4) root.addView(tools, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val pinned = box().apply {
            background = shape(ColorUtils.blendARGB(surface, muted, .05f), 16)
            addView(countryRow(0), -1, -2)
            if (selected > 0) addView(countryRow(selected), -1, -2)
        }
        val compact = resources.configuration.screenHeightDp < 480
        if (!compact) root.addView(pinned, -1, -2)
        var byCount = false
        val entries = choices.indices.filter { it != 0 && it != selected }
        val views = entries.associateWith(::countryRow)
        val empty = text(getString(R.string.atlas_empty), 14, muted).apply { gravity = Gravity.CENTER }
        fun refresh() {
            val query = search.text.toString().trim()
            clear.isVisible = query.isNotEmpty()
            rows.removeAllViews()
            if (compact) rows.addView(pinned, -1, -2)
            val filtered = entries.filter { i ->
                choices[i].name.contains(query, ignoreCase = true) ||
                    countryCodes[i].orEmpty().equals(query, ignoreCase = true)
            }
            val indices = if (byCount) filtered.sortedByDescending { choices[it].count } else filtered
            indices.forEach { rows.addView(views.getValue(it), -1, -2) }
            val selectedMatches = selected in choices.indices &&
                (choices[selected].name.contains(query, true) || countryCodes[selected].orEmpty().equals(query, true))
            if (indices.isEmpty() && query.isNotEmpty() && !selectedMatches) rows.addView(empty, -1, dp(64))
            scroll.scrollTo(0, 0)
        }
        sort.touch {
            byCount = !byCount
            sort.text = if (byCount) getString(R.string.atlas_count) + " ↓" else "A–Z"
            sort.contentDescription = getString(if (byCount) R.string.atlas_sort_name else R.string.atlas_count)
            refresh()
        }
        search.doAfterTextChanged { refresh() }
        refresh()
        @Suppress("DEPRECATION")
        val resizeMode = android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        dialog.window?.setSoftInputMode(resizeMode)
    }
    if (note.isNotBlank()) rows.addView(text(note, 14, muted).apply {
        setPadding(dp(6), 0, dp(6), dp(10))
    }, -1, -2)
    if (countryCodes == null) choices.forEachIndexed { index, item ->
        val active = index == selected
        val accent = when {
            item.destructive -> error
            active || index % 2 == 0 -> primary
            else -> secondary
        }
        val row = box(true).apply {
            minimumHeight = dp(56)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSelected = active
            background = shape(ColorUtils.blendARGB(surface, if (active) primary else muted,
                if (active) .15f else .065f), 18).apply {
                if (active) setStroke(dp(1), ColorUtils.setAlphaComponent(primary, 130))
            }
            touch { dialog.dismiss(); choose(index) }
        }
        if (item.icon != 0) row.addView(icon(item.icon, accent, 9).apply {
            background = shape(ColorUtils.blendARGB(surface, accent, .14f), 13)
        }, dp(40), dp(40))
        val labels = box().apply { setPaddingRelative(if (item.icon == 0) 0 else dp(12), 0, dp(6), 0) }
        labels.addView(text(item.name, 15, if (active || item.destructive) accent else ink, true))
        if (item.detail.isNotEmpty()) labels.addView(text(item.detail, 13, muted))
        row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        item.count?.let { count ->
            row.addView(text(count.toString(), 13, accent, true).apply {
                background = shape(ColorUtils.blendARGB(surface, accent, .14f), 14)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            })
        }
        row.addView(icon(if (active) R.drawable.ic_baseline_check_circle_24 else R.drawable.ic_chevron_right_24,
            if (active) primary else muted, 3), dp(28), dp(28))
        rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
    }
    if (countryCodes != null && choices.size > 8) {
        root.addView(scroll, -1, (resources.displayMetrics.heightPixels * .54f).toInt())
    } else root.addView(scroll, -1, -2)
    dialog.setContentView(root)
    dialog.behavior.apply {
        maxHeight = (resources.displayMetrics.heightPixels * .88f).toInt()
        skipCollapsed = true
        state = BottomSheetBehavior.STATE_EXPANDED
    }
    dialog.show()
    if (countryCodes == null && selected in choices.indices) scroll.post {
        val row = rows.getChildAt(selected + if (note.isBlank()) 0 else 1)
        if (row.bottom > scroll.height) scroll.scrollTo(0, row.bottom - scroll.height)
    }
}

internal fun Context.atlasConfirm(title: String, message: String?, action: Int, confirm: () -> Unit) {
    val destructive = action == R.string.delete || action == R.string.confirm_clear
    val icon = when (action) {
        R.string.delete -> R.drawable.ic_baseline_delete_24
        R.string.confirm_clear -> R.drawable.baseline_delete_sweep_24
        else -> R.drawable.ic_baseline_update_24
    }
    atlasSheet(title, listOf(
        AtlasChoice(getString(action), icon, destructive = destructive),
        AtlasChoice(getString(android.R.string.cancel), R.drawable.ic_navigation_close),
    ), note = message.orEmpty()) { if (it == 0) confirm() }
}

class AtlasMenuPreference @JvmOverloads constructor(
    context: Context, attrs: android.util.AttributeSet? = null,
) : moe.matsuri.nb4a.ui.SimpleMenuPreference(context, attrs) {
    override fun onClick() {
        val values = entryValues ?: return
        val names = entries ?: return
        context.atlasSheet(title.toString(), names.map { AtlasChoice(it) }, findIndexOfValue(value)) { i ->
            val next = values[i].toString()
            if (next != value && callChangeListener(next)) value = next
        }
    }
}

/** Compact overflow anchored to the touched group, separate from the full selection sheets. */
internal fun View.atlasOverflow(
    choices: List<AtlasChoice>, selected: Int = -1, matchAnchor: Boolean = false, choose: (Int) -> Unit,
) {
    val ctx = context
    fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    val surfaceAttr = if (choices.any { it.menuItem != null }) R.attr.cardElevatedSurfaceColor else M.attr.colorSurfaceContainerHigh
    val base = ColorUtils.setAlphaComponent(ctx.getColorAttr(surfaceAttr), 255)
    val normal = ctx.getColorAttr(M.attr.colorOnSurface)
    val error = ctx.getColorAttr(androidx.appcompat.R.attr.colorError)
    val list = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
    }
    val scroll = NestedScrollView(ctx).apply { addView(list, -1, -2) }
    val popup = android.widget.PopupWindow(scroll, -2, -2, true).apply {
        isOutsideTouchable = true
        elevation = dp(10).toFloat()
        setBackgroundDrawable(GradientDrawable().apply {
            setColor(base)
            setStroke(dp(1), ColorUtils.setAlphaComponent(normal, 32))
            cornerRadius = dp(20).toFloat()
        })
    }
    choices.forEachIndexed { i, item ->
        if (i > 0 && (item.divider || item.destructive && !choices[i - 1].destructive)) {
            list.addView(View(ctx).apply { setBackgroundColor(ColorUtils.setAlphaComponent(normal, 32)) },
                LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(10),dp(4),dp(10),dp(4)) })
        }
        val entry = item.menuItem
        val active = selected == i || entry?.isChecked == true
        val tint = when {
            item.destructive -> error
            active -> ctx.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
            else -> normal
        }
        list.addView(TextView(ctx).apply {
            text = item.name
            isSelected = active
            textSize = 14f
            setTextColor(tint)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            val gap = dp(if (matchAnchor) 7 else 12)
            setPadding(gap, dp(6), gap, dp(6))
            compoundDrawablePadding = gap
            val iconId = if (active && matchAnchor) R.drawable.ic_baseline_check_circle_24 else item.icon
            val glyph = (entry?.icon?.let { it.constantState?.newDrawable(resources) ?: it }
                ?: iconId.takeIf { it != 0 }?.let(ctx::getDrawable))?.mutate()?.apply {
                setTint(if (item.destructive || active) tint else ctx.getColorAttr(M.attr.colorOnSurfaceVariant))
                setBounds(0, 0, dp(20), dp(20))
            }
            val endIcon = when {
                entry?.hasSubMenu() == true -> R.drawable.ic_chevron_right_24
                active && !matchAnchor -> R.drawable.ic_baseline_check_circle_24
                else -> null
            }
            val check = endIcon?.let { ctx.getDrawable(it) }?.mutate()?.apply {
                setTint(tint)
                setBounds(0, 0, dp(18), dp(18))
            }
            val end = check ?: if (entry?.isCheckable == true) GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), ColorUtils.setAlphaComponent(normal, 110))
                setBounds(0, 0, dp(18), dp(18))
            } else null
            setCompoundDrawablesRelative(glyph, null, end, null)
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(tint, 35)), null,
                GradientDrawable().apply { setColor(-1); cornerRadius = dp(12).toFloat() })
            isFocusable = true
            setHapticClickListener { popup.dismiss(); choose(i) }
            isEnabled = entry?.isEnabled != false
            if (!isEnabled) alpha = .42f
        }, -1, -2)
    }
    // Measure actual type, icons and padding so translated labels determine the menu width.
    val available = rootView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
    val maxWidth = minOf(dp(340), (available - dp(32)).coerceAtLeast(1))
    val widest = (0 until list.childCount).maxOfOrNull { index ->
        val label = list.getChildAt(index) as? TextView ?: return@maxOfOrNull 0
        val textWidth = kotlin.math.ceil(android.text.Layout.getDesiredWidth(label.text, label.paint)).toInt()
        // Relative drawables are not resolved into left/right padding before the first layout.
        val icons = label.compoundDrawablesRelative
        fun space(index: Int) = icons[index]?.let { it.bounds.width() + label.compoundDrawablePadding } ?: 0
        textWidth + label.paddingLeft + label.paddingRight + space(0) + space(2)
    } ?: return
    val contentWidth = widest + list.paddingLeft + list.paddingRight + dp(2)
    val popupWidth = if (matchAnchor) width else minOf(maxWidth, maxOf(dp(158), contentWidth))
    popup.width = popupWidth
    list.measure(
        View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
    )
    val desiredHeight = list.measuredHeight
    val displayFrame = Rect()
    getWindowVisibleDisplayFrame(displayFrame)
    val anchorScreen = IntArray(2)
    getLocationOnScreen(anchorScreen)
    val anchorWin = IntArray(2)
    getLocationInWindow(anchorWin)
    val margin = dp(8)
    val spaceBelow = (displayFrame.bottom - (anchorScreen[1] + height) - margin).coerceAtLeast(0)
    val spaceAbove = (anchorScreen[1] - displayFrame.top - margin).coerceAtLeast(0)
    if (desiredHeight > spaceBelow && spaceAbove > spaceBelow) {
        val popupHeight = minOf(desiredHeight, spaceAbove).coerceAtLeast(dp(48))
        popup.height = popupHeight
        val offsetX = anchorScreen[0] - anchorWin[0]
        val offsetY = anchorScreen[1] - anchorWin[1]
        val winLeft = displayFrame.left - offsetX
        val winTop = displayFrame.top - offsetY
        val winRight = displayFrame.right - offsetX
        val rawX = if (layoutDirection == View.LAYOUT_DIRECTION_RTL) anchorWin[0] else anchorWin[0] + width - popupWidth
        val x = rawX.coerceIn(winLeft + margin, (winRight - popupWidth - margin).coerceAtLeast(winLeft + margin))
        val y = (anchorWin[1] - popupHeight - dp(4)).coerceAtLeast(winTop + margin)
        popup.showAtLocation(this, Gravity.TOP or Gravity.START, x, y)
    } else {
        if (desiredHeight > spaceBelow) {
            popup.height = spaceBelow.coerceAtLeast(dp(48))
        }
        popup.showAsDropDown(this, 0, 0, Gravity.END)
    }
}
