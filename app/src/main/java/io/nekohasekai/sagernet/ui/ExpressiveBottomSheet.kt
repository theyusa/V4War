package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.utils.setHapticClickListener
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatDialog
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.radiobutton.MaterialRadioButton
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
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

private class MaxHeightFrameLayout(
    context: Context,
    private val maxHeightPx: Int,
) : FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val cappedHeightSpec = if (maxHeightPx > 0) {
            val mode = MeasureSpec.getMode(heightMeasureSpec)
            val size = MeasureSpec.getSize(heightMeasureSpec)
            when (mode) {
                MeasureSpec.EXACTLY -> MeasureSpec.makeMeasureSpec(size.coerceAtMost(maxHeightPx), MeasureSpec.EXACTLY)
                MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec(size.coerceAtMost(maxHeightPx), MeasureSpec.AT_MOST)
                else -> MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            }
        } else {
            heightMeasureSpec
        }
        super.onMeasure(widthMeasureSpec, cappedHeightSpec)
    }
}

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
        androidx.appcompat.R.attr.colorControlHighlight,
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
    val tonalBg = resolveThemeColor(context, com.google.android.material.R.attr.colorSurfaceContainerLow, com.google.android.material.R.attr.colorSurfaceContainer)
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
        minHeight = px(44)
        insetTop = 0
        insetBottom = 0
        cornerRadius = px(14)
        setPadding(px(18), px(8), px(18), px(8))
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
 * Builds a centered floating Material 3 Expressive dialog card (Option C):
 * 24dp rounded corners on all 4 sides, 20dp horizontal screen margin, 1dp colorOutlineVariant border,
 * max height capped at 78% of screen height, and optional clipped live background layer inside.
 */
fun createExpressiveFloatingDialog(
    context: Context,
    contentView: View,
    animateBackground: Boolean = true,
    surfaceColorOverride: Int? = null,
): Dialog {
    val dialog = AppCompatDialog(context)
    dialog.supportRequestWindowFeature(Window.FEATURE_NO_TITLE)

    val dm = context.resources.displayMetrics
    val dp = dm.density
    val px = { v: Int -> (v * dp).toInt() }
    val radiusPx = 24f * dp
    val maxHeightPx = (dm.heightPixels * 0.78f).toInt()
    val strokePx = px(1).coerceAtLeast(1)

    val surfaceBg = surfaceColorOverride ?: resolveThemeColor(
        context,
        com.google.android.material.R.attr.colorSurfaceContainer,
        com.google.android.material.R.attr.colorSurface,
    )
    val outlineVar = resolveThemeColor(
        context,
        com.google.android.material.R.attr.colorOutlineVariant,
        com.google.android.material.R.attr.colorOutline,
    )

    val card = MaxHeightFrameLayout(context, maxHeightPx).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(surfaceBg)
            setStroke(strokePx, outlineVar)
        }
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
        clipToOutline = true
    }

    val liveStyle = DataStore.liveBackground
    if (animateBackground && liveStyle != LiveBackgroundView.STYLE_OFF) {
        val liveView = LiveBackgroundView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ).apply {
                setMargins(strokePx, strokePx, strokePx, strokePx)
            }
            alpha = 0.42f
            setStyle(liveStyle)
        }
        card.addView(liveView, 0)
    }

    contentView.setBackgroundColor(Color.TRANSPARENT)
    (contentView.parent as? ViewGroup)?.removeView(contentView)
    card.addView(
        contentView,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ),
    )

    dialog.setContentView(card)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.CENTER)
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(0.5f)
        val targetWidth = (dm.widthPixels - px(40)).coerceAtLeast(px(280))
        setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    return dialog
}

internal fun createTonalCircleBadge(
    context: Context,
    @DrawableRes iconRes: Int = 0,
    iconTint: Int = 0,
    dotColor: Int = 0,
    circleFillColor: Int,
): FrameLayout {
    val dp = context.resources.displayMetrics.density
    val px = { v: Int -> (v * dp).toInt() }
    return FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(px(32), px(32)).apply {
            marginEnd = px(12)
        }
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(circleFillColor)
        }
        if (dotColor != 0) {
            addView(
                View(context).apply {
                    layoutParams = FrameLayout.LayoutParams(px(10), px(10), Gravity.CENTER)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(dotColor)
                    }
                },
            )
        } else if (iconRes != 0) {
            addView(
                ImageView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER)
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(iconTint)
                },
            )
        }
    }
}

/**
 * Centered floating Material 3 Expressive single-choice dialog (Option C):
 * left-aligned bold title + optional 1-line subtitle, clickable boxed rows with 32dp circular
 * tonal icon/dot badge + label + description + MaterialRadioButton, and right-aligned boxed
 * Cancel / Apply action buttons.
 */
fun showExpressiveChoiceSheet(
    context: Context,
    title: CharSequence,
    options: List<ExpressiveChoiceOption>,
    selectedIndex: Int,
    subtitle: CharSequence? = null,
    confirmLabel: CharSequence = context.getString(R.string.apply),
    onSelected: (index: Int) -> Unit,
) {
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
        com.google.android.material.R.attr.colorSurfaceContainerLow,
        com.google.android.material.R.attr.colorSurfaceContainer,
    )

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(20), px(20), px(20), px(18))
    }

    // Header block (left-aligned titleLarge bold + optional 1-line subtitle)
    root.addView(
        TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(onSurface)
            setPadding(px(2), 0, px(2), if (subtitle.isNullOrEmpty()) px(14) else px(4))
        },
    )
    if (!subtitle.isNullOrEmpty()) {
        root.addView(
            TextView(context).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(onSurfaceVar)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(px(2), 0, px(2), px(14))
            },
        )
    }

    var pendingIndex = selectedIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0))

    data class RowHolder(
        val row: LinearLayout,
        val badge: FrameLayout?,
        val iconView: ImageView?,
        val titleTv: TextView,
        val descTv: TextView?,
        val radio: MaterialRadioButton,
        val opt: ExpressiveChoiceOption,
        val dotColor: Int,
    )

    val listContainer = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    val holders = ArrayList<RowHolder>(options.size)

    fun refreshRowStates() {
        holders.forEachIndexed { idx, h ->
            val selected = idx == pendingIndex
            h.row.background = createExpressiveCardBackground(
                context = context,
                fillColor = if (selected) secondaryContainer else cardUnselectedBg,
                strokeColor = if (selected) primary else outlineVar,
                strokeWidthDp = if (selected) 1.5f else 1f,
                cornerRadiusDp = 14f,
            )
            h.titleTv.setTextColor(if (selected) onSecondaryContainer else onSurface)
            h.descTv?.setTextColor(if (selected) onSecondaryContainer else onSurfaceVar)
            h.radio.isChecked = selected
            h.radio.buttonTintList = ColorStateList.valueOf(if (selected) primary else onSurfaceVar)
            if (h.badge != null) {
                val circleFill = if (h.dotColor != 0) {
                    ColorUtils.setAlphaComponent(h.dotColor, if (selected) 56 else 36)
                } else {
                    ColorUtils.setAlphaComponent(if (selected) primary else onSurfaceVar, if (selected) 40 else 24)
                }
                (h.badge.background as? GradientDrawable)?.setColor(circleFill)
                h.iconView?.imageTintList = ColorStateList.valueOf(if (selected) onSecondaryContainer else onSurfaceVar)
            }
        }
    }

    options.forEachIndexed { index, opt ->
        val selected = index == pendingIndex
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(54)
            setPadding(px(12), px(10), px(10), px(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (index > 0) topMargin = px(8)
            }
            isClickable = true
            isFocusable = true
            setHapticClickListener {
                pendingIndex = index
                refreshRowStates()
            }
        }

        var badge: FrameLayout? = null
        var iconView: ImageView? = null
        var dotColor = 0
        if (opt.badgeColorAttr != 0) {
            dotColor = resolveThemeColor(context, opt.badgeColorAttr, com.google.android.material.R.attr.colorOnSurfaceVariant)
            badge = createTonalCircleBadge(
                context = context,
                dotColor = dotColor,
                circleFillColor = ColorUtils.setAlphaComponent(dotColor, if (selected) 56 else 36),
            )
            row.addView(badge)
        } else if (opt.iconRes != 0) {
            badge = createTonalCircleBadge(
                context = context,
                iconRes = opt.iconRes,
                iconTint = if (selected) onSecondaryContainer else onSurfaceVar,
                circleFillColor = ColorUtils.setAlphaComponent(if (selected) primary else onSurfaceVar, if (selected) 40 else 24),
            )
            iconView = badge.getChildAt(0) as? ImageView
            row.addView(badge)
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(context).apply {
            text = opt.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (selected) onSecondaryContainer else onSurface)
        }
        textCol.addView(titleTv)
        val descTv = if (!opt.description.isNullOrEmpty()) {
            TextView(context).apply {
                text = opt.description
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(if (selected) onSecondaryContainer else onSurfaceVar)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, px(2), 0, 0)
            }.also { textCol.addView(it) }
        } else {
            null
        }
        row.addView(textCol)

        val radio = MaterialRadioButton(context).apply {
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
        }
        row.addView(radio)

        listContainer.addView(row)
        holders.add(RowHolder(row, badge, iconView, titleTv, descTv, radio, opt, dotColor))
    }
    refreshRowStates()

    val scroll = ScrollView(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1f,
        )
        isVerticalScrollBarEnabled = false
        addView(listContainer)
    }
    root.addView(scroll)

    val dialog = createExpressiveFloatingDialog(context, root)

    // Right-aligned boxed Cancel + Apply action row
    val actionRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, px(16), 0, 0)
    }
    val cancelBtn = createExpressiveActionButton(
        context = context,
        label = context.getString(android.R.string.cancel),
        primary = false,
    ).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        setHapticClickListener { dialog.dismiss() }
    }
    val applyBtn = createExpressiveActionButton(
        context = context,
        label = confirmLabel,
        primary = true,
    ).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = px(10)
        }
        setHapticClickListener {
            if (options.isNotEmpty()) {
                onSelected(pendingIndex)
            }
            dialog.dismiss()
        }
    }
    actionRow.addView(cancelBtn)
    actionRow.addView(applyBtn)
    root.addView(actionRow)

    dialog.show()
}

/**
 * Centered floating Material 3 Expressive clickable action list dialog:
 * boxed cards with subtle border + ripple, circular tonal icon badge, title/description,
 * and trailing chevron (or check badge when [selectedIndex] matches) so every clickable row is obvious.
 */
fun showExpressiveActionListSheet(
    context: Context,
    title: CharSequence,
    options: List<ExpressiveChoiceOption>,
    subtitle: CharSequence? = null,
    selectedIndex: Int = -1,
    emptyMessage: CharSequence? = null,
    onSelected: (index: Int) -> Unit,
) {
    val dp = context.resources.displayMetrics.density
    val px = { v: Int -> (v * dp).toInt() }

    val onSurface = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSurface)
    val onSurfaceVar = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, com.google.android.material.R.attr.colorOnSurface)
    val outlineVar = resolveThemeColor(context, com.google.android.material.R.attr.colorOutlineVariant)
    val primary = resolveThemeColor(context, androidx.appcompat.R.attr.colorPrimary)
    val dialogBackdrop = resolveThemeColor(
        context,
        com.google.android.material.R.attr.colorSurfaceContainerLowest,
        android.R.attr.colorBackground,
    )
    val cardBg = resolveThemeColor(
        context,
        com.google.android.material.R.attr.colorSurfaceContainerHigh,
        com.google.android.material.R.attr.colorSurfaceContainer,
    )
    val selectedCardBg = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(primary, 38), cardBg)
    val rippleColor = resolveThemeColor(context, androidx.appcompat.R.attr.colorControlHighlight, androidx.appcompat.R.attr.colorPrimary)

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(20), px(20), px(20), px(18))
    }

    root.addView(
        TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(onSurface)
            setPadding(px(2), 0, px(2), if (subtitle.isNullOrEmpty()) px(14) else px(4))
        },
    )
    if (!subtitle.isNullOrEmpty()) {
        root.addView(
            TextView(context).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(onSurfaceVar)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(px(2), 0, px(2), px(14))
            },
        )
    }

    val dialog = createExpressiveFloatingDialog(context, root, surfaceColorOverride = dialogBackdrop)

    if (options.isEmpty()) {
        root.addView(
            TextView(context).apply {
                text = emptyMessage ?: ""
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(onSurfaceVar)
                gravity = Gravity.CENTER
                setPadding(px(8), px(20), px(8), px(20))
            },
        )
    } else {
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        options.forEachIndexed { index, opt ->
            val selected = index == selectedIndex
            val cardShape = createExpressiveCardBackground(
                context = context,
                fillColor = if (selected) selectedCardBg else cardBg,
                strokeColor = if (selected) primary else outlineVar,
                strokeWidthDp = if (selected) 1.5f else 1f,
                cornerRadiusDp = 14f,
            )
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp * 14f
                setColor(Color.WHITE)
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(54)
                setPadding(px(12), px(10), px(12), px(10))
                background = RippleDrawable(ColorStateList.valueOf(rippleColor), cardShape, mask)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index < options.lastIndex) bottomMargin = px(8)
                }
                setHapticClickListener {
                    dialog.dismiss()
                    onSelected(index)
                }
            }
            if (opt.iconRes != 0) {
                val badgeColor = if (opt.badgeColorAttr != 0) resolveThemeColor(context, opt.badgeColorAttr) else primary
                val badgeFill = ColorUtils.setAlphaComponent(badgeColor, if (selected) 56 else 28)
                val badge = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(12) }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(badgeFill)
                    }
                    addView(
                        ImageView(context).apply {
                            layoutParams = FrameLayout.LayoutParams(px(18), px(18), Gravity.CENTER)
                            setImageResource(opt.iconRes)
                            imageTintList = ColorStateList.valueOf(badgeColor)
                        },
                    )
                }
                row.addView(badge)
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(
                TextView(context).apply {
                    text = opt.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(onSurface)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
            if (!opt.description.isNullOrEmpty()) {
                textCol.addView(
                    TextView(context).apply {
                        text = opt.description
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTextColor(onSurfaceVar)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, px(2), 0, 0)
                    },
                )
            }
            row.addView(textCol)

            row.addView(
                ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(px(20), px(20)).apply { marginStart = px(8) }
                    setImageResource(if (selected) R.drawable.ic_baseline_check_circle_24 else R.drawable.ic_chevron_right_24)
                    imageTintList = ColorStateList.valueOf(if (selected) primary else onSurfaceVar)
                },
            )
            listContainer.addView(row)
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f,
            )
            isVerticalScrollBarEnabled = false
            addView(listContainer)
        }
        root.addView(scroll)
    }

    val actionRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, px(16), 0, 0)
    }
    actionRow.addView(
        createExpressiveActionButton(
            context = context,
            label = context.getString(android.R.string.cancel),
            primary = false,
        ).apply {
            backgroundTintList = ColorStateList.valueOf(cardBg)
            strokeColor = ColorStateList.valueOf(outlineVar)
            strokeWidth = px(1).coerceAtLeast(1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setHapticClickListener { dialog.dismiss() }
        },
    )
    root.addView(actionRow)

    dialog.show()
}

/**
 * Centered floating Material 3 Expressive info/detail dialog (Option C):
 * left-aligned bold title + optional subtitle, scrollable body text, and boxed action buttons.
 */
fun showExpressiveInfoSheet(
    context: Context,
    title: CharSequence,
    body: CharSequence,
    subtitle: CharSequence? = null,
    monospaceBody: Boolean = false,
    actions: List<ExpressiveSheetAction>,
) {
    val dp = context.resources.displayMetrics.density
    val px = { v: Int -> (v * dp).toInt() }

    val onSurface = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSurface)
    val onSurfaceVar = resolveThemeColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, com.google.android.material.R.attr.colorOnSurface)

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(20), px(20), px(20), px(18))
    }

    root.addView(
        TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(onSurface)
            setPadding(px(2), 0, px(2), if (subtitle.isNullOrEmpty()) px(10) else px(4))
        },
    )
    if (!subtitle.isNullOrEmpty()) {
        root.addView(
            TextView(context).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(onSurfaceVar)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(px(2), 0, px(2), px(10))
            },
        )
    }

    val scroll = ScrollView(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            1f,
        )
        addView(
            TextView(context).apply {
                text = body
                if (monospaceBody) typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (monospaceBody) 11.5f else 13.5f)
                setTextColor(onSurface)
                setTextIsSelectable(true)
                setPadding(px(2), px(4), px(2), px(8))
            },
        )
    }
    root.addView(scroll)

    val dialog = createExpressiveFloatingDialog(context, root)

    if (actions.isNotEmpty()) {
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, px(16), 0, 0)
        }
        actions.forEachIndexed { idx, action ->
            val btn = createExpressiveActionButton(context, action.label, action.primary).apply {
                layoutParams = if (actions.size <= 2) {
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (idx > 0) marginStart = px(10)
                    }
                } else {
                    setPadding(px(10), px(8), px(10), px(8))
                    gravity = Gravity.CENTER
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (idx > 0) marginStart = px(8)
                    }
                }
                setHapticClickListener {
                    action.onClick()
                    if (action.dismissOnClick) dialog.dismiss()
                }
            }
            btnRow.addView(btn)
        }
        root.addView(btnRow)
    }

    dialog.show()
}
