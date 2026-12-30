package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.ActionMenuView
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.ColorUtils
import androidx.core.view.children
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.Theme

/** Keep the native menu, popup anchors, selection mode and expandable search intact. */
internal fun Toolbar.stylePillActions() {
    val ink = context.getColorAttr(android.R.attr.textColorPrimary)
    val surface = Theme.resolveCardBackground(context)
    val stroke = Theme.resolveCardStrokeColor(context, selected = false)
    val line = Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)
    fun pill() = GradientDrawable().apply {
        cornerRadius = dp2px(18).toFloat()
        setColor(surface)
        setStroke(line, stroke)
    }
    fun styleButton(button: View) {
        if (button is TextView) {
            button.compoundDrawables[0]?.let { icon ->
                val targetSize = dp2px(18)
                if (icon.bounds.width() != targetSize || icon.bounds.height() != targetSize) {
                    icon.setBounds(0, 0, targetSize, targetSize)
                    button.setCompoundDrawables(icon, null, null, null)
                }
            }
        }
        if (button.getTag(R.id.pill_styled) == true) return
        button.setTag(R.id.pill_styled, true)
        button.minimumWidth = 0
        button.minimumHeight = 0
        button.layoutParams = button.layoutParams.apply { width = dp2px(44); height = dp2px(48) }
        button.background = InsetDrawable(
            RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 36)), pill(), null),
            dp2px(4), dp2px(6), dp2px(4), dp2px(6)
        )
        if (button is TextView) {
            button.minWidth = 0
            button.minHeight = 0
            button.gravity = Gravity.CENTER
            button.compoundDrawablePadding = 0
            button.setPadding(dp2px(13), dp2px(15), dp2px(13), dp2px(15))
        }
        if (button is ImageView) {
            button.scaleType = ImageView.ScaleType.FIT_CENTER
            button.setColorFilter(ink)
            button.setPadding(dp2px(13), dp2px(15), dp2px(13), dp2px(15))
        }
    }

    setContentInsetsRelative(0, 0)
    contentInsetStartWithNavigation = 0
    contentInsetEndWithActions = 0
    setTitleMargin(dp2px(4), 0, 0, 0)
    setPaddingRelative(dp2px(12), 0, dp2px(12), 0)
    minimumHeight = dp2px(48)
    layoutParams = layoutParams.apply { height = dp2px(48) }
    fun sync() {
        for (child in children) when (child) {
            is ImageButton -> styleButton(child)
            is TextView -> if (child.text == title && child.getTag(R.id.pill_styled) != true) {
                child.setTag(R.id.pill_styled, true)
                child.background = pill()
                child.setTextColor(ink)
                child.textSize = 14.5f
                child.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                child.includeFontPadding = false
                child.gravity = Gravity.CENTER
                child.setPaddingRelative(dp2px(14), 0, dp2px(14), 0)
                child.minHeight = dp2px(36)
                child.isSingleLine = false
                child.maxLines = 2
            }
            is ActionMenuView -> for (action in child.children) {
                if (action is ImageView || (action is TextView && action.text.isNullOrBlank())) {
                    styleButton(action)
                }
                action.findViewById<ImageView>(androidx.appcompat.R.id.search_button)?.let { search ->
                    if (search.getTag(R.id.pill_styled) != true) {
                        search.setImageResource(R.drawable.ic_toolbar_search)
                        styleButton(search)
                    }
                }
            }
        }
    }
    sync()
    addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sync() }
}
