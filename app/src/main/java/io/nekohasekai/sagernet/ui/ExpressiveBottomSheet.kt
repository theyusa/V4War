package io.nekohasekai.sagernet.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.radiobutton.MaterialRadioButton

data class ExpressiveChoiceOption(
    val label: CharSequence,
    @DrawableRes val iconRes: Int = 0,
)

/**
 * Configures a [BottomSheetDialog] with an opaque M3 Expressive surface, full expansion
 * (no half-open peek clipping), and bottom padding for the system navigation bar.
 */
fun configureExpandedBottomSheet(sheet: BottomSheetDialog, contentView: View) {
    val ctx = contentView.context
    val dp = ctx.resources.displayMetrics.density
    val surfaceBg = MaterialColors.getColor(
        ctx,
        com.google.android.material.R.attr.colorSurfaceContainerHigh,
        MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSurface, 0xFF1E1E22.toInt()),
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

    sheet.setContentView(contentView)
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
 * Material 3 Expressive single-choice bottom sheet with opaque surface, rounded selectable
 * option cards, tonal highlight, leading vector icons, and real Material RadioButtons.
 */
fun showExpressiveChoiceSheet(
    context: Context,
    title: CharSequence,
    options: List<ExpressiveChoiceOption>,
    selectedIndex: Int,
    onSelected: (index: Int) -> Unit,
) {
    val sheet = BottomSheetDialog(context)
    val dp = context.resources.displayMetrics.density
    val px = { v: Int -> (v * dp).toInt() }

    val onSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFFFFFFFF.toInt())
    val onSurfaceVar = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFFAAAAAA.toInt())
    val outlineVar = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, 0xFF555555.toInt())
    val primary = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, 0xFF3B82F6.toInt())
    val secondaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSecondaryContainer, 0xFF2B3A55.toInt())
    val onSecondaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSecondaryContainer, onSurface)
    val cardUnselectedBg = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainer, 0xFF26262B.toInt())

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(18), px(12), px(18), px(20))
    }

    // Drag handle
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

    // Title
    root.addView(
        TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(onSurface)
            setPadding(px(4), 0, px(4), px(14))
        },
    )

    val listContainer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    options.forEachIndexed { index, opt ->
        val selected = index == selectedIndex
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(52)
            setPadding(px(14), px(10), px(10), px(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (index > 0) topMargin = px(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * dp
                setColor(if (selected) secondaryContainer else cardUnselectedBg)
                setStroke(
                    if (selected) (1.5f * dp).toInt().coerceAtLeast(1) else (1f * dp).toInt().coerceAtLeast(1),
                    if (selected) primary else outlineVar,
                )
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                onSelected(index)
                sheet.dismiss()
            }
        }

        if (opt.iconRes != 0) {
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

        row.addView(
            TextView(context).apply {
                text = opt.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) onSecondaryContainer else onSurface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )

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
