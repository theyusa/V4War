package io.nekohasekai.sagernet.ui.route

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.Theme

internal fun roundedRouteSurface(tint: Int, radius: Int, fill: Int = Color.TRANSPARENT, border: Int = 0): RippleDrawable {
    fun shape(color: Int) = GradientDrawable().apply {
        cornerRadius = dp2px(radius).toFloat()
        setColor(color)
    }
    val content = shape(fill)
    if (border != 0) content.setStroke(dp2px(1), ColorUtils.setAlphaComponent(tint, border))
    return RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(tint, 48)), content, shape(Color.WHITE))
}

internal data class RouteChoice(
    val title: String, val summary: String, val icon: Int, val color: Int,
    val checked: Boolean = false, val badgeText: String = "", val select: () -> Unit
)

/** Search and destination drill-down use the same list with a bounded, keyboard-aware viewport. */
internal fun Context.routeChoices(
    heading: String, choices: List<RouteChoice>, emptyLabel: Int,
    searchable: Boolean = false, allRules: (() -> Unit)? = null,
    controls: View? = null, hintRes: Int = 0
) {
    val primary = getColorAttr(android.R.attr.textColorPrimary)
    val secondary = getColorAttr(android.R.attr.textColorSecondary)
    val accent = FlowExit.PROXY.color(this)
    val bg = Theme.resolveNestedBoxBackground(this)
    fun textCell(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
    }
    fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    fun flex() = LinearLayout.LayoutParams(0,-2,1f)
    fun icon(res: Int, color: Int) = ImageView(this).apply {
        setImageResource(res)
        setColorFilter(color)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp2px(8),dp2px(8),dp2px(8),dp2px(8))
    }
    val panel = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp2px(16),dp2px(14),dp2px(16),dp2px(12))
    }
    val close = icon(R.drawable.ic_navigation_close, secondary).apply {
        contentDescription = getString(android.R.string.cancel)
        background = roundedRouteSurface(accent,24,bg)
        isFocusable = true
    }
    val count = textCell(13f, accent).apply { setPadding(dp2px(8),0,dp2px(12),0) }
    panel.addView(row().apply {
        addView(textCell(19f,primary).apply { text = heading; setTypeface(null,Typeface.BOLD) },flex())
        addView(count)
        addView(close,dp2px(40),dp2px(40))
    })
    if (controls != null) panel.addView(controls, -1, -2)
    val input = EditText(this).apply {
        background = null
        textSize = 15f
        setSingleLine()
        setTextColor(primary)
        setHintTextColor(secondary)
        setHint(if (hintRes != 0) hintRes else if (allRules == null) R.string.route_flow_find else R.string.route_flow_find_rule)
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
    }
    val clear = icon(R.drawable.ic_navigation_close,secondary).apply {
        contentDescription = getString(R.string.sni_clear_host)
        background = roundedRouteSurface(accent,22)
        setOnClickListener { input.text.clear() }
    }
    if (searchable) panel.addView(row().apply {
        background = roundedRouteSurface(accent,17,bg,65)
        addView(icon(R.drawable.ic_baseline_manage_search_24,accent),dp2px(40),dp2px(40))
        addView(input,flex())
        addView(clear,dp2px(42),dp2px(42))
        minimumHeight = dp2px(50)
    }, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp2px(12) })

    var matches = choices
    val rows = object : BaseAdapter() {
        override fun getCount() = matches.size
        override fun getItem(position: Int) = matches[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val choice = getItem(position)
            return row().apply {
                setPadding(dp2px(8),dp2px(9),dp2px(6),dp2px(9))
                minimumHeight = dp2px(60)
                background = roundedRouteSurface(choice.color,16,
                    if (choice.checked) ColorUtils.blendARGB(bg,accent,.13f) else bg)
                val badgeBg = GradientDrawable().apply {
                    cornerRadius = dp2px(12).toFloat()
                    setColor(ColorUtils.setAlphaComponent(choice.color, 32))
                }
                val badge: View = if (choice.badgeText.isNotBlank()) {
                    TextView(context).apply {
                        text = choice.badgeText
                        textSize = 18f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        background = badgeBg
                    }
                } else {
                    icon(choice.icon, choice.color).apply {
                        background = badgeBg
                    }
                }
                addView(badge, dp2px(36), dp2px(36))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(textCell(14f,primary).apply { text = choice.title; setTypeface(null,Typeface.BOLD) })
                    addView(textCell(12f,secondary).apply { text = choice.summary; isVisible = text.isNotBlank() })
                },flex().apply { marginStart = dp2px(10) })
                addView(icon(if (choice.checked) R.drawable.ic_baseline_check_circle_24 else R.drawable.ic_chevron_right_24,
                    if (choice.checked) accent else secondary),dp2px(36),dp2px(36))
            }
        }
    }
    val list = ListView(this).apply {
        divider = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        dividerHeight = dp2px(6)
        setSelector(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        adapter = rows
    }
    val empty = textCell(14f,secondary).apply {
        gravity = Gravity.CENTER
        setText(emptyLabel)
        setPadding(0,dp2px(22),0,dp2px(22))
    }
    val resultArea = FrameLayout(this).apply {
        addView(list,-1,-1)
        addView(empty,-1,-2)
    }
    val height = dp2px((resources.configuration.screenHeightDp * .45f).toInt().coerceIn(116,410))
    panel.addView(resultArea,LinearLayout.LayoutParams(-1,if (searchable) height else -2,1f).apply { topMargin = dp2px(12) })
    val dialog = MaterialAlertDialogBuilder(this).setView(panel).create()
    if (allRules != null) panel.addView(textCell(14f,accent).apply {
        setText(R.string.route_flow_edit)
        gravity = Gravity.CENTER
        minimumHeight = dp2px(48)
        isFocusable = true
        background = roundedRouteSurface(accent,20,ColorUtils.blendARGB(bg,accent,.15f))
        setOnClickListener { dialog.dismiss(); allRules() }
    },LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp2px(10) })
    close.setOnClickListener { dialog.dismiss() }
    list.setOnItemClickListener { _,_,i,_ ->
        val entry = matches[i]
        dialog.dismiss()
        entry.select()
    }
    fun filter(query: String) {
        clear.isVisible = query.isNotEmpty()
        matches = choices.filter { it.title.contains(query.trim(),true) || it.summary.contains(query.trim(),true) }
        count.text = matches.size.toString()
        empty.isVisible = matches.isEmpty()
        list.isVisible = matches.isNotEmpty()
        rows.notifyDataSetChanged()
        list.setSelection(0)
    }
    input.doAfterTextChanged { filter(it.toString()) }
    filter("")
    @Suppress("DEPRECATION")
    val resizeMode = android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    dialog.window?.setSoftInputMode(resizeMode)
    if (controls != null) {
        panel.isFocusableInTouchMode = true
        panel.requestFocus()
    }
    dialog.show()
    if (searchable && controls == null) input.requestFocus()
    if (searchable && controls != null) {
        input.setOnEditorActionListener { _, action, _ ->
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) false
            else {
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(input.windowToken, 0)
                panel.requestFocus()
                true
            }
        }
    }
}
