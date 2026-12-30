package io.nekohasekai.sagernet.widget

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.MaterialShapeDrawable
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.animationsEnabled
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.DockToolbarBinding
import io.nekohasekai.sagernet.ktx.dp2px as dp
import io.nekohasekai.sagernet.utils.Theme
import com.google.android.material.R as MaterialR

enum class DockStyle(val id: Int, val title: Int) {
    CLASSIC(1, R.string.dock_classic),
    RAIL(2, R.string.dock_rail),
    CORE(3, R.string.dock_core),
    CAPSULE(4, R.string.dock_capsule);

    companion object {
        fun saved(): DockStyle {
            val id = DataStore.dockStyle
            return entries.firstOrNull { it.id == id } ?: CORE
        }
    }
}

// Fill the available span on phones, but keep the controls together on larger screens.
class DockRow(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    var span = 0
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = if (span == 0) widthMeasureSpec else MeasureSpec.makeMeasureSpec(
            minOf(span, MeasureSpec.getSize(widthMeasureSpec)), MeasureSpec.EXACTLY
        )
        super.onMeasure(width, heightMeasureSpec)
    }
}

/** Shared visual state only. Navigation and the VPN action belong to the host. */
class DockController(
    private val views: DockToolbarBinding,
    initial: DockStyle,
    private val sideRail: Boolean = false,
) {
    private val bar = views.root
    private val context = bar.context
    private val row = views.floatingToolbarContent
    private val power = views.toolbarPowerContainer
    private val fab = views.fab
    val tabs = listOf(views.toolbarNavHome, views.toolbarNavProfiles, views.toolbarNavRoute, views.toolbarNavTools)
    private val originalIcons = tabs.map { it.icon }
    private val expressiveIcons = listOf(
        R.drawable.ic_dock_home, R.drawable.ic_dock_profiles, R.drawable.ic_ui_route, R.drawable.ic_dock_tools
    )
    private val classicBackground = bar.background
    private val classicElevation = bar.elevation
    private val primary = MaterialColors.getColor(bar, androidx.appcompat.R.attr.colorPrimary)
    private val surface = if (Theme.isAnyAmoled(context) || Theme.isBlackTheme(context))
        Theme.resolveCardBackground(context) else
        MaterialColors.getColor(bar, MaterialR.attr.colorSurfaceContainerHigh, Theme.resolveCardBackground(context))
    private val secondary = MaterialColors.getColor(bar, MaterialR.attr.colorSecondaryContainer, surface)
    private val onSecondary = MaterialColors.getColor(bar, MaterialR.attr.colorOnSecondaryContainer, primary)
    private val muted = MaterialColors.getColor(bar, MaterialR.attr.colorOnSurfaceVariant, primary)
    private val tertiary = MaterialColors.getColor(bar, MaterialR.attr.colorTertiary, muted)
    private val overshoot = OvershootInterpolator(.6f)
    private val springs = tabs.map { button ->
        listOf(SpringAnimation(button, SpringAnimation.SCALE_X, 1f), SpringAnimation(button, SpringAnimation.SCALE_Y, 1f))
            .onEach { it.spring.dampingRatio = SpringForce.DAMPING_RATIO_LOW_BOUNCY }
    }
    private var style = initial
    private var active = -1
    private var state = BaseService.State.Idle
    private val classicAnimator = fab.stateListAnimator
    private var layoutGeneration = 0
    private var showLabel = true
    private var connectionAmount = 0f
    private var coreFill: Int? = null
    private var morph: ValueAnimator? = null
    private val focusOuter = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(Color.TRANSPARENT)
        setStroke(dp(3), 0x99000000.toInt())
    }
    private val focusInner = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(Color.TRANSPARENT)
        setStroke(dp(2), Color.WHITE)
    }
    private val focusRing = StateListDrawable().apply {
        val inset = dp(3)
        val layers = LayerDrawable(arrayOf(focusOuter, focusInner)).apply {
            setLayerInset(1, inset, inset, inset, inset)
        }
        addState(intArrayOf(android.R.attr.state_focused), layers)
    }

    init {
        fab.foreground = focusRing
        fab.initProgress(views.fabProgress)
        row.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            if (style == DockStyle.CAPSULE) {
                val fits = right - left >= dp(268) && context.resources.configuration.fontScale <= 1.5f
                if (showLabel != fits) {
                    showLabel = fits
                    select(active, animate = false)
                }
            }
        }
        applyStyle(initial)
    }

    private fun panel(fill: Int, radius: Int, border: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(ColorUtils.blendARGB(fill, Color.WHITE, .055f), fill)
    ).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), border)
    }

    fun applyStyle(next: DockStyle) {
        layoutGeneration++
        morph?.cancel()
        coreFill = null
        style = next
        power.animate().cancel()
        power.scaleX = 1f
        power.scaleY = 1f
        val classic = next == DockStyle.CLASSIC
        val core = next == DockStyle.CORE
        val capsule = next == DockStyle.CAPSULE
        val vibrant = next == DockStyle.RAIL
        val separate = !classic && !core
        val compact = classic && sideRail
        val gap = dp(if (classic) 5 else 3)
        row.span = when {
            compact -> 0
            classic -> dp(236)
            capsule -> dp(322)
            core -> dp(284)
            else -> dp(268)
        }
        bar.setPadding(0, 0, 0, 0)
        bar.minimumHeight = dp(48)
        bar.elevation = if (classic) classicElevation else 0f
        bar.background = if (classic) classicBackground else null
        (bar.background as? MaterialShapeDrawable)?.let {
            it.fillColor = ColorStateList.valueOf(surface)
            it.setStroke(Theme.resolveCardStrokeWidthPx(context), Theme.resolveCardStrokeColor(context))
            it.setCornerSize(dp(24).toFloat())
        }

        // Keep the actual ServiceButton, listeners and progress indicator across changes.
        tabs.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        row.removeAllViews()
        row.background = null
        val edge = if (classic) dp(6) else 0
        row.setPadding(edge, 0, edge, 0)
        row.clipToOutline = false
        val rail = if (separate) LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            row.addView(this, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        } else row
        if (!classic) {
            val fill = if (vibrant) primary else surface
            rail.background = panel(fill, if (vibrant) 24 else 26, ColorUtils.setAlphaComponent(primary, 75))
            rail.clipToOutline = true
            val horizontal = dp(5)
            val vertical = dp(if (core) 3 else 4)
            rail.setPadding(horizontal, vertical, horizontal, vertical)
        }
        tabs.forEachIndexed { index, button ->
            springs[index].forEach { it.cancel() }
            button.animate().cancel()
            button.translationX = 0f
            button.scaleX = 1f
            button.scaleY = 1f
            button.isVisible = !compact
            button.isCheckable = true
            // Only select() changes the checked tab, including on repeated taps.
            button.setToggleCheckedStateOnClick(false)
            button.isSingleLine = true
            button.ellipsize = TextUtils.TruncateAt.END
            button.isAllCaps = false
            button.textSize = 11.5f
            button.text = null
            button.iconPadding = 0
            if (classic) {
                button.icon = originalIcons[index]
            } else {
                button.icon = ContextCompat.getDrawable(button.context, expressiveIcons[index])?.let {
                    DockIcon(it, index)
                }
            }
            button.iconSize = dp(19)
            val height = if (classic) 38 else if (vibrant) 40 else 44
            rail.addView(button, LayoutParams(0, dp(height), 1f).apply {
                if (index != 0 && (separate || index != 2)) marginStart = gap
            })
        }
        val width = if (core) 46 else 48
        val height = if (core) 46 else if (capsule) 52 else 48
        row.addView(power, if (separate) 1 else 2, LayoutParams(dp(width), dp(height)).apply {
            marginStart = when {
                compact -> 0
                separate -> dp(6)
                core -> dp(5)
                else -> gap
            }
            marginEnd = if (separate) 0 else marginStart
        })
        power.elevation = 0f
        fab.stateListAnimator = if (classic) classicAnimator else null
        fab.translationZ = 0f
        fab.elevation = 0f
        val size = dp(if (classic) 40 else minOf(width, height))
        fab.useCoreIcon = core
        fab.setMaxImageSize(dp(20))
        fab.customSize = size
        fab.layoutParams = fab.layoutParams.apply { this.width = size; this.height = size }
        views.fabProgress.indicatorSize = dp(if (core) 36 else 44)
        select(active.coerceAtLeast(0), false)
        connection(state, false)
    }

    fun select(index: Int, animate: Boolean = true) {
        if (active == index && animate) return
        val moving = animate && active >= 0 && bar.isShown && style != DockStyle.CLASSIC && animationsEnabled()
        val previous = active
        val generation = ++layoutGeneration
        active = index
        val classic = style == DockStyle.CLASSIC
        val vibrant = style == DockStyle.RAIL
        val capsule = style == DockStyle.CAPSULE
        val fill = if (vibrant) surface else secondary
        val ink = if (vibrant) primary else onSecondary
        val passive = when {
            classic -> muted
            vibrant -> MaterialColors.getColor(bar, MaterialR.attr.colorOnPrimary, Color.WHITE)
            else -> tertiary
        }
        tabs.forEachIndexed { i, button ->
            (button.icon as? DockIcon)?.setMoving(moving && i == index)
            if (!moving || i == previous) {
                springs[i].forEach { it.cancel() }
                button.scaleX = 1f
                button.scaleY = 1f
            }
            if (!moving) {
                button.animate().cancel()
                button.translationX = 0f
            }
            if (animate && i != previous && i != index) return@forEachIndexed
            val selected = i == index
            button.isChecked = selected
            button.isSelected = selected
            button.cornerRadius = dp(when {
                classic -> 19
                style == DockStyle.CORE -> 16
                vibrant -> 20
                else -> 22
            })
            button.backgroundTintList = ColorStateList.valueOf(if (selected) fill else Color.TRANSPARENT)
            button.strokeWidth = if (selected && !vibrant) dp(1) else 0
            button.strokeColor = ColorStateList.valueOf(if (classic) ColorUtils.setAlphaComponent(ink, 95) else primary)
            button.iconTint = ColorStateList.valueOf(if (selected) ink else passive)
            button.setTextColor(ink)
            if (capsule) {
                // Measure the final label once. The ellipsis follows the actual available width.
                val expanded = selected && showLabel
                (button.layoutParams as LayoutParams).weight = if (expanded) 2.2f else 1f
                button.iconPadding = if (expanded) dp(4) else 0
                button.text = if (expanded) button.contentDescription else null
            }
            if (moving && selected) springs[i].forEachIndexed { axis, spring ->
                spring.cancel()
                spring.setStartValue(if (capsule && showLabel && axis == 0) .68f else .93f).start()
            }
        }
        if (!capsule || (animate && !showLabel)) return
        // Move from the last visible centers, including any interrupted transition.
        // Only translation changes during playback, so no per-frame measurement is needed.
        if (moving) {
            val centers = FloatArray(tabs.size) { i -> tabs[i].x + tabs[i].width / 2f }
            tabs.forEach { it.animate().cancel() }
            row.doOnNextLayout {
                if (generation != layoutGeneration) return@doOnNextLayout
                tabs.forEachIndexed { i, tab ->
                    tab.translationX = centers[i] - tab.left - tab.width / 2f
                    tab.animate().translationX(0f).setDuration(210)
                        .setInterpolator(overshoot).start()
                }
            }
        }
        row.requestLayout()
    }

    fun connection(next: BaseService.State, animate: Boolean) {
        if (animate && next == state) return
        val connected = next == BaseService.State.Connected
        val color = ContextCompat.getColor(context, when (next) {
            BaseService.State.Connected -> R.color.material_green_500
            BaseService.State.Connecting, BaseService.State.Stopping -> R.color.material_amber_500
            else -> R.color.material_red_500
        })
        val classic = style == DockStyle.CLASSIC
        val core = style == DockStyle.CORE
        val capsule = style == DockStyle.CAPSULE
        val target = if (connected) 1f else 0f
        val moving = animate && bar.isShown && animationsEnabled()
        state = next
        views.fabProgress.setIndicatorColor(if (core) Color.BLACK else color)
        fab.backgroundTintList = ColorStateList.valueOf(if (classic) color else Color.TRANSPARENT)
        val fill = when {
            !core -> ColorUtils.blendARGB(surface, color, .12f)
            connected -> 0xFF2EE59D.toInt()
            next == BaseService.State.Connecting || next == BaseService.State.Stopping -> color
            else -> 0xFFFF5252.toInt()
        }
        val icon = if (classic) Color.WHITE else if (core) {
            if (next == BaseService.State.Idle || next == BaseService.State.Stopped) Color.WHITE else 0xFF031B12.toInt()
        } else if (ColorUtils.calculateContrast(color, fill) >= 3) color
            else ColorUtils.blendARGB(color, if (ColorUtils.calculateLuminance(fill) > .4) Color.BLACK else Color.WHITE, .45f)
        fab.imageTintList = ColorStateList.valueOf(icon)
        val background = when {
            classic -> null
            core -> GradientDrawable().apply {
                setColor(fill)
                val edge = ColorUtils.blendARGB(
                    fill,
                    if (ColorUtils.calculateLuminance(fill) > .4) Color.BLACK else Color.WHITE,
                    .25f,
                )
                setStroke(dp(1), ColorUtils.setAlphaComponent(edge, 140))
            }
            else -> panel(fill, 18, ColorUtils.setAlphaComponent(color, 155))
        }
        power.background = background
        val density = context.resources.displayMetrics.density
        val restingRadius = if (core) 14f else 16f
        val connectedRadius = if (core) 22f else 24f
        fun shape(amount: Float) {
            connectionAmount = amount
            val radiusPx = if (classic) 20f * density
                else (restingRadius + (connectedRadius - restingRadius) * amount) * density
            background?.cornerRadius = radiusPx
            focusOuter.cornerRadius = radiusPx
            focusInner.cornerRadius = (radiusPx - dp(3)).coerceAtLeast(0f)
            fab.shapeAppearanceModel = fab.shapeAppearanceModel.withCornerSize(radiusPx)
        }
        morph?.cancel()
        val startAmount = connectionAmount
        val startFill = coreFill ?: fill
        coreFill = if (core) fill else null
        if (moving && !classic && (startAmount != target || startFill != fill)) {
            morph = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (core) 300 else 220
                addUpdateListener {
                    val fraction = it.animatedFraction
                    shape(startAmount + (target - startAmount) * fraction)
                    if (core) {
                        val tint = ColorUtils.blendARGB(startFill, fill, fraction)
                        coreFill = tint
                        background?.setColor(tint)
                    }
                }
                start()
            }
        } else shape(target)
        power.animate().cancel()
        if (moving) {
            power.scaleX = .92f
            power.scaleY = .92f
            power.animate().scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(overshoot).start()
        } else {
            power.scaleX = 1f
            power.scaleY = 1f
        }
    }
}


/** Animate only the glyph so the tab's label and touch target stay in place. */
private class DockIcon(icon: Drawable, private val tab: Int) : LayerDrawable(arrayOf(icon)) {
    private var amount = 0f
    private val motion = ValueAnimator.ofFloat(0f, 1f, -0.25f, 0f).apply {
        duration = 380L
        addUpdateListener {
            amount = it.animatedValue as Float
            invalidateSelf()
        }
    }

    fun setMoving(selected: Boolean) {
        motion.cancel()
        amount = 0f
        invalidateSelf()
        if (selected) motion.start()
    }

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        when (tab) {
            0 -> canvas.translate(0f, -bounds.height() * 0.16f * amount)
            1 -> canvas.rotate(-14f * amount, bounds.exactCenterX(), bounds.exactCenterY())
            2 -> canvas.translate(bounds.width() * 0.15f * amount, 0f)
            3 -> canvas.rotate(30f * amount, bounds.exactCenterX(), bounds.exactCenterY())
        }
        super.draw(canvas)
        canvas.restoreToCount(save)
    }
}
