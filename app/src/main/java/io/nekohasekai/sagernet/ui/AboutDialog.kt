package io.nekohasekai.sagernet.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper as Style

internal data class AboutSection(val title: String, val value: String, val icon: Int, val reference: Boolean = false)

internal fun showAboutDialog(
    context: Context,
    title: Int,
    sections: List<AboutSection>,
    onCopy: () -> Unit,
    onReference: (() -> Unit)? = null,
    action: Int? = null,
    onAction: () -> Unit = {},
) {
    val builder = MaterialAlertDialogBuilder(context)
    val ctx = builder.context
    val ink = ctx.getColorAttr(android.R.attr.textColorPrimary)
    val muted = ctx.getColorAttr(android.R.attr.textColorSecondary)
    val accent = Style.resolveAccentColor(ctx)
    fun layout(vertical: Boolean = false) = LinearLayout(ctx).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        textAlignment = android.view.View.TEXT_ALIGNMENT_VIEW_START
        text = value
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.08f)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    fun control(icon: Int, description: Int) = ImageButton(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(dp2px(48), dp2px(48))
        contentDescription = ctx.getString(description)
        setImageResource(icon)
        setColorFilter(ink)
        setBackgroundResource(android.util.TypedValue().also {
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
        }.resourceId)
    }

    val root = layout(true).apply { setPadding(dp2px(16), dp2px(10), dp2px(16), dp2px(16)) }
    val close = control(R.drawable.ic_navigation_close, R.string.about_close)
    val header = layout()
    header.addView(label(ctx.getString(title), 19f, ink, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    header.addView(close)
    root.addView(header, MATCH_PARENT, WRAP_CONTENT)

    val body = layout(true)
    sections.forEach { section ->
        val row = layout().apply {
            Style.styleExpressiveNestedBox(this, 16f)
            setPaddingRelative(dp2px(12), dp2px(12), dp2px(if (section.reference) 2 else 12), dp2px(12))
        }
        if (section.icon != 0) {
            val icon = ImageView(ctx)
            Style.applySquircleIcon(icon, section.icon, sizeDp = 34, iconSizeDp = 18)
            row.addView(icon, LinearLayout.LayoutParams(dp2px(34), dp2px(34)).apply {
                marginEnd = dp2px(10)
                gravity = Gravity.TOP
            })
        }
        val fields = layout(true)
        if (section.title.isNotEmpty()) {
            fields.addView(label(section.title, 14f, accent, true))
        }
        fields.addView(label(section.value, 14f, if (section.title.isEmpty()) ink else muted).apply {
            if (section.title.isNotEmpty()) setPadding(0, dp2px(3), 0, 0)
            if (section.reference) typeface = Typeface.MONOSPACE
            setTextIsSelectable(!section.reference)
        })
        row.addView(fields, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (section.reference && onReference != null) {
            row.addView(control(R.drawable.ic_content_copy, R.string.about_copy_ref).apply {
                setColorFilter(accent)
                setOnClickListener { onReference() }
            })
        }
        body.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp2px(6) })
    }
    val scroll = ScrollView(ctx).apply {
        addView(body, MATCH_PARENT, WRAP_CONTENT)
        isVerticalScrollBarEnabled = true
        scrollBarStyle = android.view.View.SCROLLBARS_OUTSIDE_OVERLAY
    }
    root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
    val footer = layout()
    val copy = MaterialButton(ctx).apply {
        setText(if (sections.size > 1) R.string.about_copy_all else R.string.action_copy)
        setIconResource(R.drawable.ic_content_copy)
        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        iconSize = dp2px(18)
        if (action == null) Style.stylePrimaryButton(this) else Style.styleOutlinedButton(this)
    }
    fun addButton(button: MaterialButton, gap: Int = 0) {
        button.isAllCaps = false
        button.setPaddingRelative(dp2px(8), dp2px(8), dp2px(8), dp2px(8))
        button.minHeight = dp2px(48)
        button.insetTop = 0
        button.insetBottom = 0
        button.cornerRadius = dp2px(24)
        footer.addView(button, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp2px(gap) })
    }
    addButton(copy)
    root.addView(footer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp2px(14) })
    val dialog = builder.setView(root).create()
    close.setOnClickListener { dialog.dismiss() }
    copy.setOnClickListener { onCopy() }
    if (action != null) {
        addButton(MaterialButton(ctx).apply {
            setText(action)
            Style.stylePrimaryButton(this)
            setOnClickListener {
                dialog.dismiss()
                onAction()
            }
        }, 8)
    }
    dialog.show()
    Style.styleExpressiveAlertDialog(dialog)
}
