package io.nekohasekai.sagernet.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.annotation.DrawableRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.radiobutton.MaterialRadioButton
import io.nekohasekai.sagernet.widget.LiveBackgroundView

data class ExpressiveChoiceOption(
    val label: CharSequence,
    val description: CharSequence? = null,
    @DrawableRes val iconRes: Int = 0,
    @AttrRes val badgeColorAttr: Int = 0,
)

data class ExpressiveSheetAction(
    val label: CharSequence,
    val primary: Boolean = false,
    val dismissOnClick: Boolean = true,
    val onClick: () -> Unit = {},
)

internal fun resolveThemeColor(
    context: Context,
    @AttrRes attrRes: Int,
    @AttrRes fallbackAttrRes: Int = android.R.attr.colorBackground,
): Int {
    val tv = TypedValue()
    if (context.theme.resolveAttribute(attrRes, tv, true)) {
        if (tv.resourceId != 0) return context.getColor(tv.resourceId)
        return tv.data
    }
    if (fallbackAttrRes != 0 && context.theme.resolveAttribute(fallbackAttrRes, tv, true)) {
        if (tv.resourceId != 0) return context.getColor(tv.resourceId)
        return tv.data
    }
    return MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.TRANSPARENT)
}

internal fun createExpressiveCardBackground(
    context: Context,
    fillColor: Int,
    strokeColor: Int,
    strokeWidthDp: Float,
    cornerRadiusDp: Float = 14f,
): RippleDrawable {
    val dp = context.resources.displayMetrics.density
    val radius = cornerRadiusDp * dp
    val content = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radius
        setColor(fillColor)
        setStroke((strokeWidthDp * dp).toInt().coerceAtLeast(1), strokeColor)
    }
    val mask = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radius
        setColor(Color.WHITE)
    }
    val rippleColor = resolveThemeColor(
        context,
        com.google.android.material.R.attr.colorControlHighlight,
        com.google.android.material.R.attr.colorSecondaryContainer,
    )
    return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
}

internal fun createExpressiveActionButton(
    context: Context,
    label: CharSequence,
    primary: Boolean,
): MaterialButton {
    val dp = context.resources.displayMetrics.density
    val px = { v: Int -> (v * dp).toInt() }
    val primaryColor = resolveThemeColor(context, androidx.appcompat.R.attr.colorPrimary)
    val onPrimary = resolveThemeColor(context, com.google.android.material.R.attr.colorOnPrimary, com.google.android.material.R.attr.colorOnSurface)
    val tonalBg = resolveThemeColor(context, com.google.android.material.R.attr.colorSurfaceContainerHighest, com.google.android.material.R.attr.colorSurfaceContainerHigh)
    val onSurface = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSurface)
    val outlineVar = resolveThemeColor(context, com.google.android.material.R.attr.colorOutlineVariant)

    val styleAttr = if (primary) {
        com.google.android.material.R.attr.materialButtonStyle
    } else {
        com.google.android.material.R.attr.materialButtonOutlinedStyle
    }
    return MaterialButton(context, null, styleAttr).apply {
        text = label
        isAllCaps = false
        minHeight = px(48)
        insetTop = 0
        insetBottom = 0
        cornerRadius = px(14)
        if (primary) {
            backgroundTintList = ColorStateList.valueOf(primaryColor)
            setTextColor(onPrimary)
        } else {
            backgroundTintList = ColorStateList.valueOf(tonalBg)
            strokeColor = ColorStateList.valueOf(outlineVar)
            strokeWidth = px(1).coerceAtLeast(1)
            setTextColor(onSurface)
        }
    }
}

/**
 * Configures a [BottomSheetDialog] with an opaque M3 Expressive surface (plus low-opacity live
 * background behind content when enabled in settings), full expansion (`STATE_EXPANDED` +
 * `skipCollapsed`), and bottom padding for the system navigation bar.
 */
fun configureExpandedBottomSheet(sheet: BottomSheetDialog, contentView: View) {
    val ctx = contentView.context
    val dp = ctx.resources.displayMetrics.density
    val surfaceBg = resolveThemeColor(
        ctx,
        com.google.android.material.R.attr.colorSurfaceContainerHigh,
        com.google.android.material.R.attr.colorSurface,
    )
    val radius = 28f * dp
    contentView.background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        setColor(surfaceBg)
    }

    val baseLeft = contentView.paddingLeft
    val baseTop = contentView.paddingTop
    val baseRight = contentView.paddingRight
    val baseBottom = contentView.paddingBottom
    val extraNavGap = (8 * dp).toInt()
    ViewCompat.setOnApplyWindowInsetsListener(contentView) { v, insets ->
        val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        v.setPadding(baseLeft, baseTop, baseRight, baseBottom + navBottom + extraNavGap)
        insets
    }

    val wrapped = LiveBackgroundView.wrapBottomSheetContent(contentView, radius)
    if (wrapped !== contentView && wrapped is ViewGroup) {
        for (i in 0 until wrapped.childCount) {
            val child = wrapped.getChildAt(i)
            if (child is LiveBackgroundView) {
                child.alpha = 0.42f
            }
        }
    }

    sheet.setContentView(wrapped)
    sheet.behavior.skipCollapsed = true
    sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    sheet.setOnShowListener {
        val container = sheet.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
        if (container != null) {
            container.setBackgroundColor(Color.TRANSPARENT)
            BottomSheetBehavior.from(container).apply {
                skipCollapsed = true
                state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        ViewCompat.requestApplyInsets(contentView)
    }
}

/**
 * Material 3 Expressive single-choice bottom sheet (Option C): clearly clickable boxed option rows
 * with ripple feedback, tonal selected highlight, leading icon or themed status dot, and real
 * MaterialRadioButton indicators.
 */
fun showExpressiveChoiceSheet(
    context: Context,
    title: CharSequence,
    options: List<ExpressiveChoiceOption>,
    selectedIndex: Int,
    subtitle: CharSequence? = null,
    onSelected: (index: Int) -> Unit,
) {
    val sheet = BottomSheetDialog(context)
    val dp = context.resources.displayMetrics.density
    val px = { v: Int -> (v * dp).toInt() }

    val onSurface = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSurface)
    val onSurfaceVar = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, com.google.android.material.R.attr.colorOnSurface)
    val outlineVar = resolveThemeColor(context, com.google.android.material.R.attr.colorOutlineVariant)
    val primary = resolveThemeColor(context, androidx.appcompat.R.attr.colorPrimary)
    val secondaryContainer = resolveThemeColor(context, com.google.android.material.R.attr.colorSecondaryContainer)
    val onSecondaryContainer = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSecondaryContainer, com.google.android.material.R.attr.colorOnSurface)
    val cardUnselectedBg = resolveThemeColor(
        context,
        com.google.android.material.R.attr.colorSurfaceContainerHighest,
        com.google.android.material.R.attr.colorSurfaceContainerHigh,
    )

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(18), px(12), px(18), px(20))
    }

    // Drag handle (36dp x 4dp)
    root.addView(
        View(context).apply {
            layoutParams = LinearLayout.LayoutParams(px(36), px(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = px(14)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 2f * dp
                setColor(outlineVar)
            }
        },
    )

    // Header block (left-aligned title + optional 1-line subtitle)
    root.addView(
        TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(onSurface)
            setPadding(px(4), 0, px(4), if (subtitle.isNullOrEmpty()) px(14) else px(4))
        },
    )
    if (!subtitle.isNullOrEmpty()) {
        root.addView(
            TextView(context).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(onSurfaceVar)
                maxLines = 1
                setPadding(px(4), 0, px(4), px(14))
            },
        )
    }

    val listContainer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    options.forEachIndexed { index, opt ->
        val selected = index == selectedIndex
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(52)
            setPadding(px(14), px(12), px(10), px(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (index > 0) topMargin = px(8)
            }
            background = createExpressiveCardBackground(
                context = context,
                fillColor = if (selected) secondaryContainer else cardUnselectedBg,
                strokeColor = if (selected) primary else outlineVar,
                strokeWidthDp = if (selected) 1.5f else 1f,
                cornerRadiusDp = 14f,
            )
            isClickable = true
            isFocusable = true
            setOnClickListener {
                onSelected(index)
                sheet.dismiss()
            }
        }

        if (opt.badgeColorAttr != 0) {
            val dotColor = resolveThemeColor(context, opt.badgeColorAttr, com.google.android.material.R.attr.colorOnSurfaceVariant)
            row.addView(
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(px(10), px(10)).apply {
                        marginEnd = px(12)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(dotColor)
                    }
                },
            )
        } else if (opt.iconRes != 0) {
            row.addView(
                ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(px(20), px(20)).apply {
                        marginEnd = px(12)
                    }
                    setImageResource(opt.iconRes)
                    imageTintList = ColorStateList.valueOf(if (selected) onSecondaryContainer else onSurfaceVar)
                },
            )
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(
            TextView(context).apply {
                text = opt.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) onSecondaryContainer else onSurface)
            },
        )
        if (!opt.description.isNullOrEmpty()) {
            textCol.addView(
                TextView(context).apply {
                    text = opt.description
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(if (selected) onSecondaryContainer else onSurfaceVar)
                    maxLines = 1
                    setPadding(0, px(2), 0, 0)
                },
            )
        }
        row.addView(textCol)

        row.addView(
            MaterialRadioButton(context).apply {
                isChecked = selected
                isClickable = false
                isFocusable = false
                minWidth = 0
                minHeight = 0
                buttonTintList = ColorStateList.valueOf(if (selected) primary else onSurfaceVar)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = px(8)
                }
            },
        )

        listContainer.addView(row)
    }

    val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(listContainer)
    }
    root.addView(scroll)

    configureExpandedBottomSheet(sheet, root)
    sheet.show()
}

/**
 * Material 3 Expressive info/detail bottom sheet: plain non-boxed body text above equal-width
 * boxed action buttons (`minHeight = 48dp`, `14dp` corners, `8dp` gap).
 */
fun showExpressiveInfoSheet(
    context: Context,
    title: CharSequence,
    body: CharSequence,
    subtitle: CharSequence? = null,
    monospaceBody: Boolean = false,
    actions: List<ExpressiveSheetAction>,
) {
    val sheet = BottomSheetDialog(context)
    val dp = context.resources.displayMetrics.density
    val px = { v: Int -> (v * dp).toInt() }

    val onSurface = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSurface)
    val onSurfaceVar = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, com.google.android.material.R.attr.colorOnSurface)
    val outlineVar = resolveThemeColor(context, com.google.android.material.R.attr.colorOutlineVariant)

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(18), px(12), px(18), px(20))
    }

    root.addView(
        View(context).apply {
            layoutParams = LinearLayout.LayoutParams(px(36), px(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = px(14)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 2f * dp
                setColor(outlineVar)
            }
        },
    )

    root.addView(
        TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(onSurface)
            setPadding(px(4), 0, px(4), if (subtitle.isNullOrEmpty()) px(10) else px(4))
        },
    )
    if (!subtitle.isNullOrEmpty()) {
        root.addView(
            TextView(context).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(onSurfaceVar)
                maxLines = 1
                setPadding(px(4), 0, px(4), px(10))
            },
        )
    }

    val scroll = ScrollView(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f,
        )
        addView(
            TextView(context).apply {
                text = body
                if (monospaceBody) typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (monospaceBody) 11.5f else 13.5f)
                setTextColor(onSurface)
                setTextIsSelectable(true)
                setPadding(px(4), px(4), px(4), px(14))
            },
        )
    }
    root.addView(scroll)

    if (actions.isNotEmpty()) {
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(12), 0, 0)
        }
        actions.forEachIndexed { idx, action ->
            val btn = createExpressiveActionButton(context, action.label, action.primary).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = px(8)
                }
                setOnClickListener {
                    action.onClick()
                    if (action.dismissOnClick) sheet.dismiss()
                }
            }
            btnRow.addView(btn)
        }
        root.addView(btnRow)
    }

    configureExpandedBottomSheet(sheet, root)
    sheet.show()
}
