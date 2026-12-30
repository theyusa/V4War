package io.nekohasekai.sagernet.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.preference.Preference
import androidx.preference.DialogPreference
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.SwitchPreference
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.navigation.NavigationView
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.tabs.TabLayout
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.FixedLinearLayoutManager
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.ExpressivePreferenceDecoration
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Material 3 Expressive geometric container shapes for icon badges and appearance studio cards.
 */
enum class ExpressiveShape {
    CIRCLE,
    SCALLOP_12,
    SQUIRCLE,
    CLOVER_8,
}

/**
 * Vector-crisp M3 Expressive geometric badge background supporting [ExpressiveShape] variants.
 */
class ExpressiveShapeDrawable(
    shapeType: ExpressiveShape = ExpressiveShape.CIRCLE,
    color: Int = Color.TRANSPARENT,
    private val fixedSizePx: Int = 0,
) : Drawable() {

    private class ShapeState(
        var shapeType: ExpressiveShape,
        var color: Int,
        var fixedSizePx: Int,
        var alpha: Int = 255,
    ) : ConstantState() {
        override fun newDrawable(): Drawable =
            ExpressiveShapeDrawable(shapeType, color, fixedSizePx).apply { alpha = this@ShapeState.alpha }

        override fun getChangingConfigurations(): Int = 0
    }

    private var state = ShapeState(shapeType, color, fixedSizePx)
    private var mutated = false

    var shapeType: ExpressiveShape
        get() = state.shapeType
        set(value) {
            if (state.shapeType != value) {
                state.shapeType = value
                lastShape = null
                invalidateSelf()
            }
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = color
    }
    private val path = Path()
    private val rectF = RectF()
    private var lastWidth = -1
    private var lastHeight = -1
    private var lastShape: ExpressiveShape? = null

    fun setFillColor(color: Int) {
        state.color = color
        if (paint.color != color) {
            paint.color = color
            invalidateSelf()
        }
    }

    override fun getConstantState(): ConstantState = state

    override fun mutate(): Drawable {
        if (!mutated && super.mutate() === this) {
            state = ShapeState(state.shapeType, state.color, state.fixedSizePx, state.alpha)
            mutated = true
        }
        return this
    }

    override fun getIntrinsicWidth(): Int = if (fixedSizePx > 0) fixedSizePx else super.getIntrinsicWidth()

    override fun getIntrinsicHeight(): Int = if (fixedSizePx > 0) fixedSizePx else super.getIntrinsicHeight()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuildPath(bounds.width(), bounds.height())
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        if (b.width() != lastWidth || b.height() != lastHeight || shapeType != lastShape) {
            rebuildPath(b.width(), b.height())
        }
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    private fun rebuildPath(w: Int, h: Int) {
        lastWidth = w
        lastHeight = h
        lastShape = shapeType
        path.reset()
        if (w <= 0 || h <= 0) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val radius = min(w, h) * 0.5f

        when (shapeType) {
            ExpressiveShape.CIRCLE -> {
                path.addCircle(cx, cy, radius, Path.Direction.CW)
            }

            ExpressiveShape.SQUIRCLE -> {
                val r = radius * 0.56f
                rectF.set(cx - radius * 0.94f, cy - radius * 0.94f, cx + radius * 0.94f, cy + radius * 0.94f)
                path.addRoundRect(rectF, r, r, Path.Direction.CW)
            }

            ExpressiveShape.SCALLOP_12 -> {
                buildWavePolygonPath(cx, cy, radius * 0.90f, radius * 0.11f, lobes = 12)
            }

            ExpressiveShape.CLOVER_8 -> {
                buildWavePolygonPath(cx, cy, radius * 0.88f, radius * 0.13f, lobes = 8)
            }
        }
    }

    private fun buildWavePolygonPath(cx: Float, cy: Float, baseR: Float, amp: Float, lobes: Int) {
        val steps = 120
        for (i in 0..steps) {
            val theta = (2.0 * PI * i) / steps
            val r = baseR + amp * cos(lobes * theta).toFloat()
            val x = cx + r * cos(theta).toFloat()
            val y = cy + r * sin(theta).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }

    override fun setAlpha(alpha: Int) {
        state.alpha = alpha
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Material 3 Expressive design helper.
 * Generates 42dp (settings) and 36dp (drawer) tonal masked icon badges across M3 Expressive shapes,
 * fully harmonized with V4War's 3-tone seed theme system.
 */
object ExpressiveSettingsHelper {

    /**
     * Unwraps any existing LayerDrawable layers to extract the original core vector drawable.
     * Prevents nested layer wrapping, accumulated insets, and disappearing icons.
     */
    fun unwrapOriginalIcon(drawable: Drawable): Drawable {
        var cur = drawable
        while (cur is LayerDrawable && cur.numberOfLayers >= 2) {
            cur = cur.getDrawable(1)
        }
        return cur
    }

    fun createMaskedIcon(
        context: Context,
        originalDrawable: Drawable,
        containerColor: Int,
        iconColor: Int,
        sizeDp: Int = 42,
        iconSizeDp: Int = 22,
        shape: ExpressiveShape = ExpressiveShape.SQUIRCLE,
    ): Drawable {
        val size = dp2px(sizeDp)
        val iconSize = dp2px(iconSizeDp)
        val inset = (size - iconSize) / 2

        val rawIcon = unwrapOriginalIcon(originalDrawable)
        val background = ExpressiveShapeDrawable(shape, containerColor, size)

        val iconCopy = (rawIcon.constantState?.newDrawable(context.resources) ?: rawIcon).mutate()
        iconCopy.clearColorFilter()
        DrawableCompat.setTint(iconCopy, iconColor)

        return LayerDrawable(arrayOf(background, iconCopy)).apply {
            setLayerInset(1, inset, inset, inset, inset)
            setBounds(0, 0, size, size)
        }
    }

    internal fun resolveBadgeColors(context: Context, isDark: Boolean, isAmoled: Boolean): Pair<Int, Int> {
        val tintIcons = DataStore.tintPreferenceIcons
        if (isAmoled && Theme.isMonochromeBlack(context)) {
            val containerColor = Color.parseColor("#1EFFFFFF")
            val iconColor = if (tintIcons) Color.WHITE else Color.parseColor("#C4C7C5")
            return containerColor to iconColor
        }

        if (Theme.isMaterialTheme(Theme.activeThemeId())) {
            val containerAttr = if (tintIcons) {
                com.google.android.material.R.attr.colorSecondaryContainer
            } else {
                com.google.android.material.R.attr.colorSurfaceContainerHighest
            }
            val onContainerAttr = if (tintIcons) {
                com.google.android.material.R.attr.colorOnSecondaryContainer
            } else {
                com.google.android.material.R.attr.colorOnSurfaceVariant
            }
            val m3Container = context.getColorAttr(containerAttr)
            val m3OnContainer = context.getColorAttr(onContainerAttr)
            if (m3Container != 0 && m3OnContainer != 0) {
                return m3Container to m3OnContainer
            }
        }

        val themeAccent = Theme.getSeedPrimaryColor(context).takeIf { it != 0 && it != Color.WHITE }
            ?: context.getColorAttr(androidx.appcompat.R.attr.colorAccent).takeIf { it != 0 && it != Color.WHITE }
            ?: ContextCompat.getColor(context, R.color.material_blue_accent_200)

        val containerColor = when {
            isAmoled -> ColorUtils.setAlphaComponent(themeAccent, (255 * 0.20f).toInt())
            isDark -> ColorUtils.setAlphaComponent(themeAccent, (255 * 0.16f).toInt())
            else -> ColorUtils.blendARGB(themeAccent, Color.WHITE, 0.88f)
        }

        val iconColor = if (tintIcons) {
            if (isDark) {
                ColorUtils.blendARGB(themeAccent, Color.WHITE, 0.15f)
            } else {
                themeAccent
            }
        } else {
            if (isDark) Color.parseColor("#C4C7C5") else Color.parseColor("#444746")
        }

        return containerColor to iconColor
    }

    internal enum class PreferenceAccent {
        PRIMARY,
        SECONDARY,
        TERTIARY,
    }

    /** Resolves the same semantic M3 palettes used by the Tools categories for Settings icon badges. */
    internal fun resolvePreferenceBadgeColors(
        context: Context,
        isDark: Boolean,
        isAmoled: Boolean,
        accent: PreferenceAccent,
    ): Pair<Int, Int> {
        if (!DataStore.tintPreferenceIcons || (isAmoled && Theme.isMonochromeBlack(context))) {
            return resolveBadgeColors(context, isDark, isAmoled)
        }

        if (Theme.isMaterialTheme(Theme.activeThemeId())) {
            val (containerAttr, iconAttr) = when (accent) {
                PreferenceAccent.PRIMARY ->
                    com.google.android.material.R.attr.colorPrimaryContainer to
                        com.google.android.material.R.attr.colorOnPrimaryContainer
                PreferenceAccent.SECONDARY ->
                    com.google.android.material.R.attr.colorSecondaryContainer to
                        com.google.android.material.R.attr.colorOnSecondaryContainer
                PreferenceAccent.TERTIARY ->
                    com.google.android.material.R.attr.colorTertiaryContainer to
                        com.google.android.material.R.attr.colorOnTertiaryContainer
            }
            val container = context.getColorAttr(containerAttr)
            val icon = context.getColorAttr(iconAttr)
            if (container != 0 && icon != 0) return container to icon
        }

        if (accent == PreferenceAccent.PRIMARY) return resolveBadgeColors(context, isDark, isAmoled)

        val accentColor = when (accent) {
            PreferenceAccent.PRIMARY -> resolveAccentColor(context)
            PreferenceAccent.SECONDARY -> if (isDark) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()
            PreferenceAccent.TERTIARY -> if (isDark) 0xFF2DD4BF.toInt() else 0xFF0D9488.toInt()
        }
        val alpha = if (isDark) 42 else 28
        return ColorUtils.setAlphaComponent(accentColor, alpha) to accentColor
    }

    fun applyDrawerMaskedIcons(navigation: NavigationView, context: Context) {
        val isDark = Theme.usingNightMode(context)
        val isAmoled = Theme.isBlackTheme(context)
        val (containerColor, iconColor) = resolveBadgeColors(context, isDark, isAmoled)

        navigation.itemIconTintList = null

        if (navigation.headerCount > 0) {
            val headerView = navigation.getHeaderView(0)
            val headerCard = headerView?.findViewById<MaterialCardView>(R.id.drawerHeaderCard)
            headerCard?.apply {
                setCardBackgroundColor(Theme.resolveCardBackground(context))
                strokeColor = Theme.resolveCardStrokeColor(context, selected = false)
                strokeWidth = Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)
            }
        }

        val menu = navigation.menu
        fun processItem(item: MenuItem) {
            val d = item.icon ?: return
            item.icon = createMaskedIcon(
                context,
                d,
                containerColor,
                iconColor,
                sizeDp = 36,
                iconSizeDp = 20,
                shape = ExpressiveShape.SQUIRCLE,
            )
        }

        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            if (item.hasSubMenu()) {
                val subMenu = item.subMenu ?: continue
                for (j in 0 until subMenu.size()) {
                    processItem(subMenu.getItem(j))
                }
            } else {
                processItem(item)
            }
        }
    }

    /**
     * Compact `36dp` M3 Expressive floating header bar (`[navButton] [titlePill]`) shared across Settings and Tools.
     */
    data class FloatingPillAction(
        val container: FrameLayout,
        val icon: ImageView,
    )

    class FloatingPillHeader(
        val root: LinearLayout,
        private val navButton: FrameLayout,
        private val navIcon: ImageView,
        private val titleView: TextView,
    ) {
        fun update(
            context: Context,
            title: CharSequence,
            iconRes: Int,
            contentDescription: CharSequence,
            onNavClick: () -> Unit,
        ) {
            val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
            if (root.visibility != View.VISIBLE) root.visibility = View.VISIBLE
            if (titleView.text != title) {
                if (titleView.isInLayout) {
                    titleView.post { if (titleView.text != title) titleView.text = title }
                } else {
                    titleView.text = title
                }
            }
            navButton.contentDescription = contentDescription
            navButton.setOnClickListener {
                HapticHelper.perform(context, navButton, HapticHelper.HapticKind.TAP)
                onNavClick()
            }
            val drawable = ResourcesCompat.getDrawable(context.resources, iconRes, context.theme)?.mutate()
            if (drawable != null) {
                DrawableCompat.setTint(drawable, textPrimary)
                navIcon.setImageDrawable(drawable)
            }
        }

        fun addActionButton(
            context: Context,
            iconRes: Int,
            contentDescription: CharSequence,
            onClick: () -> Unit,
        ): FloatingPillAction {
            val isNight = Theme.usingNightMode(context)
            val pillBg = Theme.resolveCardBackground(context)
            val pillStroke = Theme.resolveCardStrokeColor(context, selected = false)
            val strokePx = Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)
            val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
            val rippleColor = ColorUtils.setAlphaComponent(textPrimary, if (isNight) 38 else 28)
            val pillHeight = dp2px(36)

            val btn = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(pillHeight, pillHeight).apply {
                    marginStart = dp2px(8)
                }
                isClickable = true
                isFocusable = true
                this.contentDescription = contentDescription
                val bgShape = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(pillBg)
                    setStroke(strokePx, pillStroke)
                }
                val mask = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                }
                background = RippleDrawable(ColorStateList.valueOf(rippleColor), bgShape, mask)
                setOnClickListener {
                    HapticHelper.perform(context, this, HapticHelper.HapticKind.TAP)
                    onClick()
                }
            }
            val icon = ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(dp2px(18), dp2px(18), Gravity.CENTER)
                val drawable = ResourcesCompat.getDrawable(context.resources, iconRes, context.theme)?.mutate()
                if (drawable != null) {
                    DrawableCompat.setTint(drawable, textPrimary)
                    setImageDrawable(drawable)
                }
            }
            btn.addView(icon)
            root.addView(btn)
            return FloatingPillAction(btn, icon)
        }
    }

    fun attachFloatingPillHeader(appbar: AppBarLayout?, context: Context): FloatingPillHeader? {
        appbar ?: return null
        val isNight = Theme.usingNightMode(context)
        val pillBg = Theme.resolveCardBackground(context)
        val pillStroke = Theme.resolveCardStrokeColor(context, selected = false)
        val strokePx = Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)
        val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
        val rippleColor = ColorUtils.setAlphaComponent(textPrimary, if (isNight) 38 else 28)

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(dp2px(16), dp2px(6), dp2px(16), dp2px(6))
            visibility = View.VISIBLE
        }

        val pillHeight = dp2px(36)
        val navButton = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(pillHeight, pillHeight).apply {
                marginEnd = dp2px(8)
            }
            isClickable = true
            isFocusable = true
            val bgShape = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(pillBg)
                setStroke(strokePx, pillStroke)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            background = RippleDrawable(ColorStateList.valueOf(rippleColor), bgShape, mask)
        }
        val navIcon = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp2px(18), dp2px(18), Gravity.CENTER)
        }
        navButton.addView(navIcon)
        headerRow.addView(navButton)

        val titlePill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = pillHeight
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(dp2px(14), 0, dp2px(14), 0)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(18).toFloat()
                setColor(pillBg)
                setStroke(strokePx, pillStroke)
            }
        }
        val titleText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            includeFontPadding = false
            setTextColor(textPrimary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        titlePill.addView(titleText)
        // Reserve the trailing actions before measuring a translated title.
        headerRow.addOnLayoutChangeListener { row, _, _, _, _, _, _, _, _ ->
            val used = (0 until headerRow.childCount).sumOf { index ->
                val child = headerRow.getChildAt(index)
                val params = child.layoutParams as LinearLayout.LayoutParams
                if (child.visibility == View.GONE || params.width <= 0) 0
                else params.width + params.marginStart + params.marginEnd
            }
            val available = (row.width - row.paddingLeft - row.paddingRight - used - dp2px(28)).coerceAtLeast(dp2px(24))
            if (titleText.maxWidth != available) titleText.maxWidth = available
        }
        headerRow.addView(titlePill)
        headerRow.addView(android.widget.Space(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        appbar.addView(headerRow)
        return FloatingPillHeader(headerRow, navButton, navIcon, titleText)
    }

    fun styleExpressiveCard(card: MaterialCardView, cornerRadiusDp: Float = 20f) {
        val ctx = card.context
        card.radius = dp2px(cornerRadiusDp.toInt()).toFloat()
        card.cardElevation = 0f
        card.setCardBackgroundColor(Theme.resolveCardBackground(ctx))
        card.strokeColor = Theme.resolveCardStrokeColor(ctx, selected = false)
        card.strokeWidth = Theme.resolveCardStrokeWidthPx(ctx, selected = false).toInt().coerceAtLeast(1)
    }

    fun resolveAccentColor(context: Context): Int = when {
        Theme.isMonochromeBlack(context) -> Color.WHITE
        Theme.isWhiteTheme(context) -> Color.parseColor("#18181B")
        Theme.isLightGrayTheme(context) -> Color.parseColor("#2563EB")
        else -> Theme.getSeedPrimaryColor(context)
    }

    fun styleExpressiveTabs(
        container: View,
        tabLayout: TabLayout,
        cornerRadiusDp: Float = 14f,
    ) {
        val ctx = container.context
        val isNight = Theme.usingNightMode(ctx)
        val seedPrimary = Theme.getSeedPrimaryColor(ctx)
        val containerBg = Theme.resolveCardBackground(ctx)
        val strokeColor = Theme.resolveCardStrokeColor(ctx, selected = false)
        val strokeWidth = Theme.resolveCardStrokeWidthPx(ctx, selected = false).toInt().coerceAtLeast(1)

        container.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(cornerRadiusDp.toInt()).toFloat()
            setColor(containerBg)
            setStroke(strokeWidth, strokeColor)
        }

        val indicatorColor = when {
            Theme.isMonochromeBlack(ctx) -> ColorUtils.setAlphaComponent(Color.WHITE, 42)
            Theme.isWhiteTheme(ctx) -> ColorUtils.setAlphaComponent(Color.BLACK, 24)
            Theme.isLightGrayTheme(ctx) -> ColorUtils.setAlphaComponent(Color.parseColor("#2563EB"), 32)
            else -> ColorUtils.setAlphaComponent(seedPrimary, if (isNight) 54 else 32)
        }
        val selectedTextColor = when {
            Theme.isMonochromeBlack(ctx) -> Color.WHITE
            Theme.isWhiteTheme(ctx) -> Color.BLACK
            Theme.isLightGrayTheme(ctx) -> Color.parseColor("#1D4ED8")
            else -> if (isNight) Color.WHITE else seedPrimary
        }
        val unselectedTextColor = ctx.getColorAttr(android.R.attr.textColorSecondary)

        val tabColorStates = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
            intArrayOf(selectedTextColor, unselectedTextColor),
        )
        tabLayout.setSelectedTabIndicatorColor(indicatorColor)
        tabLayout.setTabTextColors(unselectedTextColor, selectedTextColor)
        tabLayout.tabIconTint = tabColorStates
        applyTabTypography(tabLayout)
    }

    private val mediumTypeface: Typeface by lazy {
        Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private val pendingTabFitRunnables = WeakHashMap<TabLayout, Runnable>()

    fun applyTabTypography(tabLayout: TabLayout) {
        val mediumFace = mediumTypeface
        val tabStrip = tabLayout.getChildAt(0) as? ViewGroup ?: return
        val inlineIconSize = dp2px(18)
        val inlineIconGap = dp2px(6)
        for (i in 0 until tabStrip.childCount) {
            val tabView = tabStrip.getChildAt(i) as? ViewGroup ?: continue
            for (j in 0 until tabView.childCount) {
                val child = tabView.getChildAt(j)
                if (child is TextView) {
                    if (child.typeface !== mediumFace) child.typeface = mediumFace
                    if (child.letterSpacing != 0f) child.letterSpacing = 0f
                    if (child.includeFontPadding) child.includeFontPadding = false
                    if (child.transformationMethod != null) child.isAllCaps = false
                } else if (child is android.widget.ImageView && tabLayout.isInlineLabel) {
                    val lp = child.layoutParams as? ViewGroup.MarginLayoutParams
                    if (lp != null && (lp.width != inlineIconSize || lp.height != inlineIconSize)) {
                        lp.width = inlineIconSize
                        lp.height = inlineIconSize
                        lp.marginEnd = inlineIconGap
                        child.layoutParams = lp
                    }
                }
            }
        }
    }

    fun fitTabsToContainer(tabLayout: TabLayout) {
        if (tabLayout.tabCount <= 0) return
        pendingTabFitRunnables.remove(tabLayout)?.let(tabLayout::removeCallbacks)
        val runnable = Runnable {
            pendingTabFitRunnables.remove(tabLayout)
            if (!tabLayout.isAttachedToWindow || tabLayout.tabCount <= 0) return@Runnable
            applyTabTypography(tabLayout)
            val parentView = tabLayout.parent as? View
            val availableWidth = if (parentView != null && parentView.width > 0) {
                parentView.width - parentView.paddingLeft - parentView.paddingRight
            } else {
                tabLayout.width
            }
            if (availableWidth <= 0) return@Runnable

            val tabStrip = tabLayout.getChildAt(0) as? ViewGroup ?: return@Runnable
            var totalNaturalWidth = 0
            val minExtraPx = dp2px(8)
            for (i in 0 until tabStrip.childCount) {
                val tabView = tabStrip.getChildAt(i) as? ViewGroup ?: continue
                var textWidth = 0f
                var iconWidth = 0
                for (j in 0 until tabView.childCount) {
                    when (val child = tabView.getChildAt(j)) {
                        is TextView -> {
                            val label = child.text?.toString().orEmpty()
                            textWidth += child.paint.measureText(label)
                        }
                        is ImageView -> {
                            if (child.visibility == View.VISIBLE && child.drawable != null) {
                                iconWidth += child.drawable.intrinsicWidth.coerceAtLeast(dp2px(18)) + dp2px(6)
                            }
                        }
                    }
                }
                val horizontalPad = tabView.paddingLeft + tabView.paddingRight
                totalNaturalWidth += kotlin.math.ceil((textWidth + iconWidth + horizontalPad + minExtraPx).toDouble()).toInt()
            }

            val targetMode = if (totalNaturalWidth <= availableWidth) {
                TabLayout.MODE_FIXED
            } else {
                TabLayout.MODE_SCROLLABLE
            }
            val targetGravity = if (targetMode == TabLayout.MODE_FIXED) {
                TabLayout.GRAVITY_FILL
            } else {
                TabLayout.GRAVITY_START
            }
            if (tabLayout.tabMode != targetMode) {
                tabLayout.tabMode = targetMode
            }
            if (tabLayout.tabGravity != targetGravity) {
                tabLayout.tabGravity = targetGravity
            }
        }
        pendingTabFitRunnables[tabLayout] = runnable
        tabLayout.post(runnable)
    }

    fun attachActivityFloatingHeader(activity: AppCompatActivity, root: View, title: CharSequence): FloatingPillHeader? {
        val isAmoled = Theme.isBlackTheme(activity)
        val screenBg = if (DataStore.liveBackground != 0) Color.TRANSPARENT
        else if (isAmoled) Color.BLACK
        else activity.getColorAttr(android.R.attr.colorBackground)
        root.setBackgroundColor(screenBg)

        val appbar = root.findViewById<AppBarLayout>(R.id.appbar)
        val toolbar = root.findViewById<Toolbar>(R.id.toolbar)
        appbar?.setBackgroundColor(screenBg)
        toolbar?.visibility = View.GONE

        val header = attachFloatingPillHeader(appbar, activity)
        header?.update(
            context = activity,
            title = title,
            iconRes = R.drawable.baseline_arrow_back_24,
            contentDescription = activity.getString(R.string.navigation_back),
        ) {
            activity.onBackPressedDispatcher.onBackPressed()
        }
        return header
    }

    fun applySquircleIcon(
        imageView: ImageView,
        iconRes: Int,
        sizeDp: Int = 40,
        iconSizeDp: Int = 20,
        customContainerColor: Int? = null,
        customIconColor: Int? = null,
    ) {
        val ctx = imageView.context
        val isNight = Theme.usingNightMode(ctx)
        val isAmoled = Theme.isBlackTheme(ctx)
        val (defaultContainer, defaultIcon) = resolveBadgeColors(ctx, isNight, isAmoled)
        val raw = ResourcesCompat.getDrawable(ctx.resources, iconRes, ctx.theme) ?: return
        val container = customContainerColor ?: defaultContainer
        val surface = ColorUtils.setAlphaComponent(ctx.getColorAttr(android.R.attr.colorBackground), 255)
        val background = ColorUtils.compositeColors(container, surface)
        val ink = customIconColor ?: defaultIcon
        val readableInk = when {
            ColorUtils.calculateContrast(ink, background) >= 3.0 -> ink
            ColorUtils.calculateLuminance(background) > 0.18 -> Color.BLACK
            else -> Color.WHITE
        }
        if (imageView.imageTintList != null) imageView.imageTintList = null
        imageView.setImageDrawable(
            createMaskedIcon(ctx, raw, container, readableInk, sizeDp, iconSizeDp),
        )
        // ImageView can propagate its own null tint to both layers during attachment.
        // Apply the icon tint after attachment and leave the container untouched.
        (imageView.drawable as? LayerDrawable)?.getDrawable(1)?.let {
            DrawableCompat.setTint(it, readableInk)
        }
    }

    fun styleExpressiveNestedBox(
        view: View,
        cornerRadiusDp: Float = 14f,
        strokeAlpha: Int = 255,
    ) {
        val ctx = view.context
        val isBorderTheme = Theme.isAnyAmoled(ctx) || Theme.isMonochromeBlack(ctx)
        val nestedBg = Theme.resolveNestedBoxBackground(ctx)
        val baseStroke = Theme.resolveCardStrokeColor(ctx, selected = false)
        val strokeColor = if (strokeAlpha < 255) {
            ColorUtils.setAlphaComponent(baseStroke, strokeAlpha)
        } else {
            baseStroke
        }
        view.backgroundTintList = null
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(cornerRadiusDp.toInt()).toFloat()
            setColor(nestedBg)
            if (isBorderTheme) {
                setStroke(dp2px(1), strokeColor)
            }
        }
    }

    enum class SemanticRole {
        SUCCESS,
        WARNING,
        ERROR,
        INFO,
        NEUTRAL,
    }

    fun resolveSemanticColor(context: Context, role: SemanticRole): Int {
        val isNight = Theme.usingNightMode(context)
        return when (role) {
            SemanticRole.SUCCESS -> if (isNight) 0xFF10B981.toInt() else 0xFF059669.toInt()
            SemanticRole.WARNING -> if (isNight) 0xFFF59E0B.toInt() else 0xFFD97706.toInt()
            SemanticRole.ERROR -> if (isNight) 0xFFEF4444.toInt() else 0xFFDC2626.toInt()
            SemanticRole.INFO -> if (isNight) 0xFF38BDF8.toInt() else 0xFF0284C7.toInt()
            SemanticRole.NEUTRAL -> if (isNight) 0xFF9CA3AF.toInt() else 0xFF6B7280.toInt()
        }
    }

    fun styleExpressiveBadge(
        textView: TextView,
        accentColor: Int? = null,
        cornerRadiusDp: Float = 10f,
    ) {
        val ctx = textView.context
        val isNight = Theme.usingNightMode(ctx)
        val accent = accentColor ?: resolveAccentColor(ctx)
        val isMonochromeAccent = accent == Color.WHITE || accent == Color.BLACK
        val fill = if (Theme.isMonochromeBlack(ctx) && isMonochromeAccent) {
            ColorUtils.setAlphaComponent(Color.WHITE, 28)
        } else {
            ColorUtils.setAlphaComponent(accent, if (isNight) 38 else 26)
        }
        val textCol = if (Theme.isMonochromeBlack(ctx) && isMonochromeAccent) {
            Color.WHITE
        } else if (isNight && ColorUtils.calculateLuminance(accent) < 0.35) {
            ColorUtils.blendARGB(accent, Color.WHITE, 0.35f)
        } else {
            accent
        }
        textView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(cornerRadiusDp.toInt()).toFloat()
            setColor(fill)
            if (Theme.isAnyAmoled(ctx) || Theme.isMonochromeBlack(ctx)) {
                setStroke(dp2px(1), ColorUtils.setAlphaComponent(accent, 90))
            }
        }
        textView.setTextColor(textCol)
    }

    fun contrastOnColor(backgroundColor: Int): Int {
        val darkInk = Color.parseColor("#111827")
        val whiteContrast = ColorUtils.calculateContrast(Color.WHITE, backgroundColor)
        val darkContrast = ColorUtils.calculateContrast(darkInk, backgroundColor)
        return if (darkContrast > whiteContrast * 1.15) darkInk else Color.WHITE
    }

    private fun applyUnifiedButtonTypography(button: MaterialButton) {
        button.isAllCaps = false
        button.letterSpacing = 0f
        button.includeFontPadding = false
        button.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun stylePrimaryButton(button: MaterialButton) {
        val ctx = button.context
        val accent = resolveAccentColor(ctx)
        val onAccent = when {
            Theme.isMonochromeBlack(ctx) -> Color.BLACK
            else -> contrastOnColor(accent)
        }
        applyUnifiedButtonTypography(button)
        button.backgroundTintList = ColorStateList.valueOf(accent)
        button.setTextColor(onAccent)
        button.iconTint = ColorStateList.valueOf(onAccent)
        HapticHelper.attachTapHaptic(button, HapticHelper.HapticKind.CONFIRM)
    }

    fun styleOutlinedButton(button: MaterialButton) {
        val ctx = button.context
        val isNight = Theme.usingNightMode(ctx)
        val isBorderTheme = Theme.isAnyAmoled(ctx) || Theme.isMonochromeBlack(ctx)
        val accent = resolveAccentColor(ctx)
        val strokeColor = if (isBorderTheme) {
            Theme.resolveCardStrokeColor(ctx, selected = false)
        } else {
            ColorUtils.setAlphaComponent(accent, if (isNight) 150 else 120)
        }
        val textColor = when {
            Theme.isMonochromeBlack(ctx) -> Color.WHITE
            Theme.isWhiteTheme(ctx) -> Color.parseColor("#18181B")
            Theme.isLightGrayTheme(ctx) -> Color.parseColor("#2563EB")
            else -> accent
        }
        applyUnifiedButtonTypography(button)
        button.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        button.strokeColor = ColorStateList.valueOf(strokeColor)
        button.strokeWidth = dp2px(1)
        button.setTextColor(textColor)
        button.iconTint = ColorStateList.valueOf(textColor)
        button.rippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 38))
        HapticHelper.attachTapHaptic(button, HapticHelper.HapticKind.TAP)
    }

    fun styleExpressiveChip(chip: Chip, cornerRadiusDp: Float = 12f) {
        val ctx = chip.context
        val isNight = Theme.usingNightMode(ctx)
        val accent = resolveAccentColor(ctx)
        val isMonoBlack = Theme.isMonochromeBlack(ctx)
        val isWhite = Theme.isWhiteTheme(ctx)
        val isLightGray = Theme.isLightGrayTheme(ctx)

        val checkedBg = when {
            isMonoBlack -> ColorUtils.setAlphaComponent(Color.WHITE, 44)
            isWhite || isLightGray -> ColorUtils.setAlphaComponent(accent, 34)
            isNight -> ColorUtils.setAlphaComponent(accent, 52)
            else -> ColorUtils.setAlphaComponent(accent, 34)
        }
        val uncheckedBg = Theme.resolveNestedBoxBackground(ctx)
        val checkedStroke = when {
            isMonoBlack -> Color.WHITE
            isWhite -> Color.parseColor("#18181B")
            else -> accent
        }
        val uncheckedStroke = Theme.resolveCardStrokeColor(ctx, selected = false)
        val checkedText = when {
            isMonoBlack -> Color.WHITE
            isWhite -> Color.parseColor("#18181B")
            isLightGray -> Color.parseColor("#1D4ED8")
            isNight && ColorUtils.calculateLuminance(accent) < 0.35 ->
                ColorUtils.blendARGB(accent, Color.WHITE, 0.35f)
            else -> accent
        }
        val uncheckedText = ctx.getColorAttr(android.R.attr.textColorPrimary)

        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(),
        )
        chip.shapeAppearanceModel = ShapeAppearanceModel.builder()
            .setAllCorners(CornerFamily.ROUNDED, dp2px(cornerRadiusDp.toInt()).toFloat())
            .build()
        chip.chipBackgroundColor = ColorStateList(states, intArrayOf(checkedBg, uncheckedBg))
        chip.chipStrokeColor = ColorStateList(states, intArrayOf(checkedStroke, uncheckedStroke))
        chip.chipStrokeWidth = dp2px(1).toFloat()
        chip.setTextColor(ColorStateList(states, intArrayOf(checkedText, uncheckedText)))
        chip.checkedIconTint = ColorStateList.valueOf(checkedText)
        chip.chipIconTint = ColorStateList(states, intArrayOf(checkedText, uncheckedText))
        chip.rippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 38))

        chip.isAllCaps = false
        chip.letterSpacing = 0f
        chip.includeFontPadding = false
        chip.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        chip.textSize = 13f
        chip.isSingleLine = true
        chip.maxLines = 1
        chip.ellipsize = null
        chip.chipMinHeight = dp2px(36).toFloat()
        chip.minHeight = dp2px(36)
        chip.setEnsureMinTouchTargetSize(false)
        chip.chipStartPadding = dp2px(10).toFloat()
        chip.chipEndPadding = dp2px(10).toFloat()
        chip.textStartPadding = dp2px(4).toFloat()
        chip.textEndPadding = dp2px(4).toFloat()
        chip.iconStartPadding = dp2px(2).toFloat()
        chip.iconEndPadding = dp2px(2).toFloat()
        HapticHelper.attachTapHaptic(chip, HapticHelper.HapticKind.SELECTION)
    }

    fun showExpressiveInfoDialog(
        context: Context,
        title: CharSequence,
        message: CharSequence,
        iconDrawable: Drawable? = null,
    ) {
        val isNight = Theme.usingNightMode(context)
        val isAmoled = Theme.isBlackTheme(context)
        val isBorderTheme = Theme.isAnyAmoled(context) || Theme.isMonochromeBlack(context)
        val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = context.getColorAttr(android.R.attr.textColorSecondary)
        val cardBg = Theme.resolveCardBackground(context)
        val nestedBg = Theme.resolveNestedBoxBackground(context)
        val strokeCol = Theme.resolveCardStrokeColor(context, selected = false)
        val strokeWidthPx = dp2px(1)

        val (containerColor, iconColor) = resolveBadgeColors(context, isNight, isAmoled)
        val rawIcon = iconDrawable?.let { unwrapOriginalIcon(it) }
            ?: ResourcesCompat.getDrawable(context.resources, R.drawable.ic_baseline_help_outline_24, context.theme)
        val badgeIcon = rawIcon?.let {
            createMaskedIcon(
                context = context,
                originalDrawable = it,
                containerColor = containerColor,
                iconColor = iconColor,
                sizeDp = 44,
                iconSizeDp = 22,
                shape = ExpressiveShape.SQUIRCLE,
            )
        }

        val cardRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(22), dp2px(20), dp2px(22), dp2px(18))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        if (badgeIcon != null) {
            headerRow.addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(44), dp2px(44)).apply {
                    marginEnd = dp2px(14)
                }
                setImageDrawable(badgeIcon)
            })
        }
        headerRow.addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            setTextColor(textPrimary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        cardRoot.addView(headerRow)

        val messageBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp2px(14)
            }
            setPadding(dp2px(16), dp2px(14), dp2px(16), dp2px(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(18).toFloat()
                setColor(nestedBg)
                setStroke(
                    strokeWidthPx,
                    if (isBorderTheme) strokeCol else ColorUtils.setAlphaComponent(strokeCol, 140),
                )
            }
        }

        val maxBodyHeight = (context.resources.displayMetrics.heightPixels * 0.42f).toInt().coerceAtLeast(dp2px(140))
        val scrollView = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cappedHeightSpec = MeasureSpec.makeMeasureSpec(maxBodyHeight, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cappedHeightSpec)
            }
        }.apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        scrollView.addView(TextView(context).apply {
            text = message
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp2px(2).toFloat(), 1.25f)
            setTextColor(textPrimary)
        })
        messageBox.addView(scrollView)
        cardRoot.addView(messageBox)

        var dialog: AlertDialog? = null
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp2px(18)
            }
        }
        val okButton = MaterialButton(context).apply {
            text = context.getString(android.R.string.ok)
            cornerRadius = dp2px(99)
            minHeight = dp2px(42)
            minimumHeight = dp2px(42)
            minWidth = dp2px(96)
            insetTop = 0
            insetBottom = 0
            stylePrimaryButton(this)
            setOnClickListener {
                HapticHelper.perform(context, this, HapticHelper.HapticKind.TAP)
                dialog?.dismiss()
            }
        }
        actionRow.addView(okButton)
        cardRoot.addView(actionRow)

        dialog = MaterialAlertDialogBuilder(context)
            .setView(cardRoot)
            .create()

        dialog.setOnShowListener {
            val inset = context.resources.getDimensionPixelSize(R.dimen.dialog_background_inset)
            val surfaceBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(28).toFloat()
                setColor(ColorUtils.setAlphaComponent(cardBg, 0xFF))
                setStroke(
                    strokeWidthPx,
                    if (isBorderTheme) strokeCol else ColorUtils.setAlphaComponent(textSecondary, 60),
                )
            }
            dialog.window?.setBackgroundDrawable(InsetDrawable(surfaceBg, inset))
            io.nekohasekai.sagernet.widget.LiveBackgroundView.attachToDialogWindow(
                dialog.window,
                dp2px(28).toFloat(),
            )
        }
        dialog.show()
    }

    fun styleExpressiveAlertDialog(dialog: AlertDialog, animateBackground: Boolean = true) {
        val ctx = dialog.context
        val isBorderTheme = Theme.isAnyAmoled(ctx) || Theme.isMonochromeBlack(ctx)
        val cardBg = Theme.resolveCardBackground(ctx)
        val strokeCol = Theme.resolveCardStrokeColor(ctx, selected = false)
        val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = ctx.getColorAttr(android.R.attr.textColorSecondary)
        val onSurfaceVariant = ctx.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant)
            .takeIf { it != 0 } ?: textSecondary
        val outlineVariant = ctx.getColorAttr(com.google.android.material.R.attr.colorOutlineVariant)
            .takeIf { it != 0 } ?: textSecondary
        val accent = resolveAccentColor(ctx)
        val strokePx = dp2px(1)

        val inset = ctx.resources.getDimensionPixelSize(R.dimen.dialog_background_inset)
        val surfaceBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(28).toFloat()
            setColor(ColorUtils.setAlphaComponent(cardBg, 0xFF))
            setStroke(
                strokePx,
                if (isBorderTheme) strokeCol else ColorUtils.setAlphaComponent(outlineVariant, 95),
            )
        }
        dialog.window?.setBackgroundDrawable(InsetDrawable(surfaceBg, inset))
        if (animateBackground) io.nekohasekai.sagernet.widget.LiveBackgroundView.attachToDialogWindow(
            dialog.window,
            dp2px(28).toFloat(),
        )

        dialog.findViewById<ImageView>(android.R.id.icon)?.takeIf { it.visibility == View.VISIBLE }?.let { icon ->
            icon.drawable?.mutate()?.let { d ->
                DrawableCompat.setTint(d, accent)
                icon.setImageDrawable(d)
            }
        }
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTextColor(textPrimary)
        }
        dialog.findViewById<TextView>(android.R.id.message)?.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp2px(2).toFloat(), 1.2f)
            setTextColor(onSurfaceVariant)
        }
        dialog.listView?.apply {
            divider = null
            dividerHeight = 0
            setPadding(dp2px(8), dp2px(4), dp2px(8), dp2px(4))
            clipToPadding = false
        }
        dialog.window?.decorView?.let { decor ->
            styleDialogInputs(decor, ctx, accent, onSurfaceVariant, outlineVariant)
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.let { btn ->
            if (btn is MaterialButton) {
                btn.cornerRadius = dp2px(99)
                btn.insetTop = 0
                btn.insetBottom = 0
                btn.minHeight = dp2px(40)
                btn.setPadding(dp2px(20), btn.paddingTop, dp2px(20), btn.paddingBottom)
                stylePrimaryButton(btn)
            } else {
                btn.isAllCaps = false
                btn.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                btn.setTextColor(accent)
                HapticHelper.attachTapHaptic(btn, HapticHelper.HapticKind.CONFIRM)
            }
        }
        listOf(AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { which ->
            dialog.getButton(which)?.let { btn ->
                if (btn is MaterialButton) {
                    btn.cornerRadius = dp2px(99)
                    btn.insetTop = 0
                    btn.insetBottom = 0
                    btn.minHeight = dp2px(40)
                    btn.setPadding(dp2px(16), btn.paddingTop, dp2px(16), btn.paddingBottom)
                }
                btn.isAllCaps = false
                btn.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                btn.setTextColor(onSurfaceVariant)
                HapticHelper.attachTapHaptic(btn, HapticHelper.HapticKind.TAP)
            }
        }
    }

    private fun styleDialogInputs(
        root: View,
        ctx: Context,
        accent: Int,
        onSurfaceVariant: Int,
        outlineVariant: Int,
    ) {
        if (root is com.google.android.material.textfield.TextInputLayout) {
            val r = dp2px(16).toFloat()
            root.setBoxCornerRadii(r, r, r, r)
            root.boxBackgroundMode = com.google.android.material.textfield.TextInputLayout.BOX_BACKGROUND_OUTLINE
            root.boxBackgroundColor = Theme.resolveNestedBoxBackground(ctx)
            val unfocusedStroke = ColorUtils.setAlphaComponent(outlineVariant, 160)
            root.setBoxStrokeColorStateList(
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                    intArrayOf(accent, unfocusedStroke),
                ),
            )
            root.defaultHintTextColor = ColorStateList.valueOf(onSurfaceVariant)
            root.hintTextColor = ColorStateList.valueOf(accent)
            return
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                styleDialogInputs(root.getChildAt(i), ctx, accent, onSurfaceVariant, outlineVariant)
            }
        }
    }

    fun styleExpressiveSnackbar(snackbar: com.google.android.material.snackbar.Snackbar): com.google.android.material.snackbar.Snackbar {
        val view = snackbar.view
        val ctx = view.context
        val isNight = Theme.usingNightMode(ctx)
        val isAmoledOrMono = Theme.isAnyAmoled(ctx) || Theme.isMonochromeBlack(ctx)
        val density = ctx.resources.displayMetrics.density

        val bgColor = when {
            Theme.isMonochromeBlack(ctx) -> Color.parseColor("#141414")
            isAmoledOrMono -> Theme.resolveNestedBoxBackground(ctx)
            isNight -> {
                ctx.getColorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest)
                    .takeIf { it != 0 } ?: Theme.resolveNestedBoxBackground(ctx)
            }
            else -> {
                ctx.getColorAttr(com.google.android.material.R.attr.colorSurfaceInverse)
                    .takeIf { it != 0 && ColorUtils.calculateLuminance(it) < 0.35 }
                    ?: Color.parseColor("#1F2229")
            }
        }
        val textColor = if (isNight || isAmoledOrMono) {
            ctx.getColorAttr(com.google.android.material.R.attr.colorOnSurface)
                .takeIf { it != 0 && ColorUtils.calculateContrast(it, bgColor) >= 4.5 }
                ?: Color.WHITE
        } else {
            ctx.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceInverse)
                .takeIf { it != 0 && ColorUtils.calculateContrast(it, bgColor) >= 4.5 }
                ?: Color.parseColor("#F4F6F9")
        }

        val outlineCol = if (isAmoledOrMono) {
            Theme.resolveCardStrokeColor(ctx, selected = false)
        } else {
            val ov = ctx.getColorAttr(com.google.android.material.R.attr.colorOutlineVariant)
                .takeIf { it != 0 } ?: textColor
            ColorUtils.setAlphaComponent(ov, if (isNight) 90 else 40)
        }
        val strokeWidthPx = if (isAmoledOrMono) {
            Theme.resolveCardStrokeWidthPx(ctx, selected = false).toInt().coerceAtLeast(1)
        } else {
            dp2px(1)
        }

        view.backgroundTintList = null
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            setColor(bgColor)
            setStroke(strokeWidthPx, outlineCol)
        }
        view.elevation = 4f * density

        view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)?.apply {
            maxLines = Int.MAX_VALUE
            ellipsize = null
            maxHeight = (resources.displayMetrics.heightPixels * 0.45f).toInt()
            if (text.length > 40 || '\n' in text) {
                if (snackbar.duration != com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE) {
                    snackbar.duration = (text.length * 80L).coerceIn(8000L, 60000L).toInt()
                }
            }
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (lineCount > 2 && !hasOnClickListeners()) {
                    movementMethod = android.text.method.ScrollingMovementMethod.getInstance()
                    setOnClickListener {
                        io.nekohasekai.sagernet.ui.showUserMessage(context, text, android.widget.Toast.LENGTH_LONG)
                        snackbar.dismiss()
                    }
                }
            }
            setTextColor(textColor)
        }

        val seed = resolveAccentColor(ctx)
        var actionColor = if (Theme.isMonochromeBlack(ctx)) Color.WHITE else seed
        val targetInk = if (ColorUtils.calculateLuminance(bgColor) < 0.5) Color.WHITE else Color.BLACK
        var step = 0.20f
        while (ColorUtils.calculateContrast(actionColor, bgColor) < 4.5 && step <= 0.95f) {
            actionColor = ColorUtils.blendARGB(seed, targetInk, step)
            step += 0.15f
        }
        snackbar.setActionTextColor(actionColor)
        return snackbar
    }

    fun styleExpressiveChips(root: View) {
        if (root is Chip) {
            styleExpressiveChip(root)
        } else if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                styleExpressiveChips(root.getChildAt(i))
            }
        }
    }

    fun showExpressiveSingleChoiceSheet(
        context: Context,
        title: CharSequence,
        items: List<CharSequence>,
        checkedIndex: Int,
        disabledIndices: Set<Int> = emptySet(),
        onSelected: (index: Int) -> Unit,
    ) {
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(context)
        val isNight = Theme.usingNightMode(context)
        val accent = resolveAccentColor(context)
        val sheetBg = Theme.resolveCardBackground(context)
        val nestedBg = Theme.resolveNestedBoxBackground(context)
        val primaryInk = context.getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = context.getColorAttr(android.R.attr.textColorSecondary)
        val strokeBase = Theme.resolveCardStrokeColor(context, selected = false)

        val dp = { v: Int -> (v * context.resources.displayMetrics.density).toInt() }
        val root = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(22))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                val r = dp(28).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setColor(sheetBg)
            }
        }

        // Drag handle pill
        root.addView(
            View(context).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                    gravity = android.view.Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(14)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(2).toFloat()
                    setColor(ColorUtils.setAlphaComponent(secondaryInk, 90))
                }
            },
        )

        // Title
        root.addView(
            TextView(context).apply {
                text = title
                textSize = 17f
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                setTextColor(primaryInk)
                setPadding(dp(4), 0, dp(4), dp(12))
            },
        )

        items.forEachIndexed { index, label ->
            val selected = index == checkedIndex
            val disabled = index in disabledIndices
            val row = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = dp(8)
                }
                minimumHeight = dp(48)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                alpha = if (disabled) 0.48f else 1f
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(16).toFloat()
                    setColor(
                        if (selected) ColorUtils.setAlphaComponent(accent, if (isNight) 44 else 28) else nestedBg,
                    )
                    setStroke(
                        dp(1),
                        if (selected) ColorUtils.setAlphaComponent(accent, if (isNight) 170 else 130) else strokeBase,
                    )
                }
                setOnClickListener {
                    HapticHelper.perform(context, this, HapticHelper.HapticKind.SELECTION)
                    onSelected(index)
                    if (!disabled) dialog.dismiss()
                }
            }

            row.addView(
                TextView(context).apply {
                    text = label
                    textSize = 14.5f
                    typeface = android.graphics.Typeface.create(
                        if (selected) "sans-serif-medium" else "sans-serif",
                        android.graphics.Typeface.NORMAL,
                    )
                    setTextColor(if (selected) accent else primaryInk)
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        0,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f,
                    )
                },
            )

            if (selected) {
                row.addView(
                    ImageView(context).apply {
                        layoutParams = android.widget.LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                            marginStart = dp(10)
                        }
                        setImageResource(R.drawable.ic_baseline_check_circle_24)
                        setColorFilter(accent)
                    },
                )
            }

            root.addView(row)
        }

        dialog.setContentView(
            io.nekohasekai.sagernet.widget.LiveBackgroundView.wrapBottomSheetContent(
                root,
                dp(28).toFloat(),
            ),
        )
        dialog.show()
    }
}

fun Preference.applyMaskedIconBadges(
    context: Context,
    resolveColors: (Preference) -> Pair<Int, Int>,
) {
    if (this is PreferenceGroup) {
        for (i in 0 until preferenceCount) {
            getPreference(i).applyMaskedIconBadges(context, resolveColors)
        }
        return
    }
    if ((this is SwitchPreference && this !is SplitSwitchPreference) || this is SwitchPreferenceCompat) {
        widgetLayoutResource = R.layout.preference_widget_expressive_switch
    }
    icon?.let { d ->
        val (containerColor, iconColor) = resolveColors(this)
        icon = ExpressiveSettingsHelper.createMaskedIcon(
            context,
            d,
            containerColor,
            iconColor,
            shape = ExpressiveShape.SQUIRCLE,
        )
    }
}

fun PreferenceFragmentCompat.applyExpressiveSettingsStyle(onHelp: ((String, String) -> Unit)? = null) {
    val ctx = context ?: return
    val list = listView ?: return

    if (list.layoutManager !is FixedLinearLayoutManager) {
        list.layoutManager = FixedLinearLayoutManager(list)
    }

    // Obliterate default divider lines completely
    setDivider(null)
    setDividerHeight(0)

    for (i in list.itemDecorationCount - 1 downTo 0) {
        val deco = list.getItemDecorationAt(i)
        if (deco !is ExpressivePreferenceDecoration) {
            list.removeItemDecoration(deco)
        }
    }

    val isNight = Theme.usingNightMode(ctx)
    val isAmoled = Theme.isBlackTheme(ctx)

    // 3-Tone Dynamic Theme Harmony: Deep background (Derin zemin)
    val screenBg = when {
        isAmoled -> 0xFF000000.toInt()
        else -> {
            val bg = ctx.getColorAttr(android.R.attr.colorBackground)
            if (bg != 0) bg else if (isNight) 0xFF121413.toInt() else 0xFFF0F4F1.toInt()
        }
    }
    val effectiveListBg = if (DataStore.liveBackground != 0) Color.TRANSPARENT else screenBg
    list.setBackgroundColor(effectiveListBg)

    var hasExpressiveDeco = false
    for (i in 0 until list.itemDecorationCount) {
        if (list.getItemDecorationAt(i) is ExpressivePreferenceDecoration) {
            hasExpressiveDeco = true
            break
        }
    }
    if (!hasExpressiveDeco) {
        list.addItemDecoration(ExpressivePreferenceDecoration())
    }

    preferenceScreen?.applyMaskedIconBadges(ctx) { preference ->
        val accent = resolveSettingsIconAccent(preference)
        ExpressiveSettingsHelper.resolvePreferenceBadgeColors(ctx, isNight, isAmoled, accent)
    }

    preferenceScreen?.prepareExpressivePreferenceSummaries()

    attachPreferenceInfoHelper(
        list,
        expandText = findPreference<Preference>("autoselPlan") != null,
        groupForm = findPreference<Preference>("groupCommon") != null,
        onHelp = onHelp,
    )
}

private fun PreferenceFragmentCompat.resolveSettingsIconAccent(
    preference: Preference,
): ExpressiveSettingsHelper.PreferenceAccent {
    val screenName = javaClass.simpleName
    if (screenName == "SettingsPreferenceFragment") {
        // Alternate PRIMARY and TERTIARY per section so Material 3 multi-hue palettes
        // (e.g. Fruit Salad: green/blue) always contrast cleanly on adjacent rows.
        return when (preference.key) {
            "settingsAppearance", "settingsProxy", "settingsRouting",
            "settingsTesting", "settingsPresets", "settingsAppUpdate", "settingsWarp" ->
                ExpressiveSettingsHelper.PreferenceAccent.TERTIARY
            else -> ExpressiveSettingsHelper.PreferenceAccent.PRIMARY
        }
    }
    return when {
        screenName.contains("Appearance", ignoreCase = true) ||
            screenName.contains("Proxy", ignoreCase = true) ||
            screenName.contains("Routing", ignoreCase = true) ||
            screenName.contains("Testing", ignoreCase = true) ||
            screenName.contains("Preset", ignoreCase = true) ||
            screenName.contains("AppUpdate", ignoreCase = true) ||
            screenName.contains("Warp", ignoreCase = true) ->
            ExpressiveSettingsHelper.PreferenceAccent.TERTIARY
        else -> ExpressiveSettingsHelper.PreferenceAccent.PRIMARY
    }
}

private const val EXTRA_EXPRESSIVE_HELP_TEXT = "io.nekohasekai.sagernet.preference.help_text"

/** Associates detailed help with a preference while leaving its summary available for the current value. */
fun Preference.setExpressiveHelpText(text: CharSequence?) {
    extras.putCharSequence(EXTRA_EXPRESSIVE_HELP_TEXT, text?.takeIf { it.isNotBlank() })
    // setSummary() throws when a SummaryProvider is installed; this setter safely rebinds the row.
    setSummaryProvider(summaryProvider)
}

private fun Preference.expressiveHelpText(): CharSequence? =
    extras.getCharSequence(EXTRA_EXPRESSIVE_HELP_TEXT)?.takeIf { it.isNotBlank() }

private fun PreferenceGroup.prepareExpressivePreferenceSummaries() {
    for (index in 0 until preferenceCount) {
        val preference = getPreference(index)
        if (preference is PreferenceGroup) {
            preference.prepareExpressivePreferenceSummaries()
            continue
        }

        if (preference is DialogPreference) {
            preference.dialogMessage?.takeIf { it.isNotBlank() }?.let { message ->
                if (preference.expressiveHelpText() == null) preference.setExpressiveHelpText(message)
            }
        }

        val sensitive = preference.isSensitivePreference()
        when (preference) {
            is EditTextPreference -> {
                if (preference.summaryProvider == null && !preference.summary.isNullOrBlank() &&
                    preference.expressiveHelpText() == null
                ) preference.setExpressiveHelpText(preference.summary)

                @Suppress("UNCHECKED_CAST")
                val current = preference.summaryProvider as? Preference.SummaryProvider<EditTextPreference>
                val base = (current as? ExpressiveEditTextSummaryProvider)?.baseProvider ?: current
                if (current !is ExpressiveEditTextSummaryProvider || current.sensitive != sensitive) {
                    preference.summaryProvider = ExpressiveEditTextSummaryProvider(base, sensitive)
                }
            }
            is MultiSelectListPreference -> {
                if (preference.summaryProvider == null && !preference.summary.isNullOrBlank() &&
                    preference.expressiveHelpText() == null
                ) preference.setExpressiveHelpText(preference.summary)

                @Suppress("UNCHECKED_CAST")
                val current = preference.summaryProvider as? Preference.SummaryProvider<MultiSelectListPreference>
                val base = (current as? ExpressiveMultiSelectSummaryProvider)?.baseProvider ?: current
                if (current !is ExpressiveMultiSelectSummaryProvider || current.sensitive != sensitive) {
                    preference.summaryProvider = ExpressiveMultiSelectSummaryProvider(base, sensitive)
                }
            }
            is ListPreference -> {
                if (preference.summaryProvider == null && !preference.summary.isNullOrBlank() &&
                    preference.expressiveHelpText() == null
                ) preference.setExpressiveHelpText(preference.summary)

                @Suppress("UNCHECKED_CAST")
                val current = preference.summaryProvider as? Preference.SummaryProvider<ListPreference>
                val base = (current as? ExpressiveListSummaryProvider)?.baseProvider ?: current
                if (current !is ExpressiveListSummaryProvider || current.sensitive != sensitive) {
                    preference.summaryProvider = ExpressiveListSummaryProvider(base, sensitive)
                }
            }
        }
    }
}

private fun Preference.isSensitivePreference(): Boolean {
    // This menu reports an on/off policy, never the device identifier.
    if (key == "groupSubSendHwid") return false
    val identity = (key.orEmpty() + " " + title?.toString().orEmpty()).lowercase().filter { it.isLetterOrDigit() }
    return listOf(
        "password", "passwd", "token", "secret", "uuid", "privatekey", "hwid", "credential",
        "apikey", "accesskey", "clientsecret", "authkey",
    )
        .any(identity::contains)
}

private fun Preference.notSetSummary(): String = context.getString(androidx.preference.R.string.not_set)

private class ExpressiveEditTextSummaryProvider(
    val baseProvider: Preference.SummaryProvider<EditTextPreference>?,
    val sensitive: Boolean,
) : Preference.SummaryProvider<EditTextPreference> {
    override fun provideSummary(preference: EditTextPreference): CharSequence {
        val value = preference.text?.trim().orEmpty()
        if (sensitive) return if (value.isEmpty()) preference.notSetSummary() else "••••••••"
        return baseProvider?.provideSummary(preference)?.toString()?.trim()?.takeIf(String::isNotEmpty)
            ?: value.takeIf(String::isNotEmpty)
            ?: preference.notSetSummary()
    }
}

private class ExpressiveListSummaryProvider(
    val baseProvider: Preference.SummaryProvider<ListPreference>?,
    val sensitive: Boolean,
) : Preference.SummaryProvider<ListPreference> {
    override fun provideSummary(preference: ListPreference): CharSequence {
        val value = preference.value.orEmpty()
        if (sensitive) return if (value.isEmpty()) preference.notSetSummary() else "••••••••"
        val entry = preference.entry?.toString()?.trim().orEmpty()
        return baseProvider?.provideSummary(preference)?.toString()?.trim()?.takeIf(String::isNotEmpty)
            ?: entry.takeIf(String::isNotEmpty)
            ?: preference.notSetSummary()
    }
}

private class ExpressiveMultiSelectSummaryProvider(
    val baseProvider: Preference.SummaryProvider<MultiSelectListPreference>?,
    val sensitive: Boolean,
) : Preference.SummaryProvider<MultiSelectListPreference> {
    override fun provideSummary(preference: MultiSelectListPreference): CharSequence {
        val values = preference.values
        if (sensitive) return if (values.isEmpty()) preference.notSetSummary() else "••••••••"
        val selected = preference.entryValues.indices
            .filter { preference.entryValues[it].toString() in values }
            .map { preference.entries[it].toString() }
            .joinToString(", ")
        return baseProvider?.provideSummary(preference)?.toString()?.trim()?.takeIf(String::isNotEmpty)
            ?: selected.takeIf(String::isNotEmpty)
            ?: preference.notSetSummary()
    }
}

private const val TAG_INFO_LISTENER_ATTACHED = 0x56415701
private const val TAG_INFO_BUTTON = "v4war_pref_info_btn"

private const val TAG_CHOICE_BADGE = "v4war_choice_badge"

private const val EXTRA_BADGE_LABEL = "io.nekohasekai.sagernet.preference.badge"
private const val EXTRA_BADGE_SUMMARY = "io.nekohasekai.sagernet.preference.badge_summary"

/** Preserve the complete localized summary for search, narrow rows and accessibility. */
internal fun Preference.setBadgeStatus(
    @androidx.annotation.StringRes label: Int,
    @androidx.annotation.StringRes fullSummary: Int = label,
) {
    showSettingValue(context.getString(fullSummary), context.getString(label))
}

internal fun Preference.showSettingValue(description: String, label: String = description) {
    extras.putString(EXTRA_BADGE_LABEL, label)
    extras.putString(EXTRA_BADGE_SUMMARY, description)
    summary = description
}

private fun Preference.settingBadge(summary: String): SettingBadge? {
    if (summary.isBlank() || '\n' in summary || summary == notSetSummary() || summary == "…") return null
    // Match the original summary so a recycled or asynchronously updated row can't show stale state.
    if (extras.getString(EXTRA_BADGE_SUMMARY) == summary) {
        val label = extras.getString(EXTRA_BADGE_LABEL) ?: return null
        return SettingBadge.status(label, summary)
    }
    return when {
        this is ListPreference && entry?.toString()?.trim() == summary -> SettingBadge.choice(key, summary)
        this is EditTextPreference && key in scalarSettingKeys -> SettingBadge(summary)
        key == "settingsPlugins" -> SettingBadge.count(summary)
        key == "manageLocalRuleSets" && summary != context.getString(R.string.ruleset_manager_sum) ->
            SettingBadge.count(summary)
        key == Key.NOTIFICATION_ACTIONS && this is MultiSelectListPreference ->
            if (values.size <= 1) SettingBadge(summary)
            else SettingBadge(context.getString(R.string.picker_selected, values.size), summary)
        key == Key.UI_DISPLAY_SCALE || key == Key.UI_FONT_SCALE ->
            if (summary == context.getString(R.string.ui_scale_summary_default)) {
                SettingBadge(context.getString(R.string.settings_badge_scale))
            } else SettingBadge(summary)
        key == Key.LIVE_BACKGROUND || key == Key.DOCK_STYLE || key == "settingsWarp" ||
            key == "currentRouteProfile" || key == "xrayGeoSource" ||
            key == "networkActionsWifi" || key == "networkActionsCellular" ||
            key == "service_check_services" || key == "rootBatteryExemptions" -> SettingBadge(summary)
        else -> null
    }
}

/** Keep the full summary below the title whenever the selected label would crowd the row. */
private fun bindChoiceBadge(
    row: android.view.ViewGroup,
    widget: View?,
    value: String,
    listWidth: Int,
    hasHelp: Boolean,
    enabled: Boolean,
): Boolean {
    val existing = row.findViewWithTag<TextView>(TAG_CHOICE_BADGE)
    existing?.visibility = View.GONE
    val host = widget?.parent as? LinearLayout ?: return false
    if (host.orientation != LinearLayout.HORIZONTAL || value.isBlank() || '\n' in value) return false

    val badge = existing ?: TextView(row.context).apply {
        tag = TAG_CHOICE_BADGE
        textSize = 12.5f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        includeFontPadding = false
        gravity = Gravity.CENTER
        setPadding(dp2px(10), dp2px(5), dp2px(10), dp2px(5))
        val accent = ExpressiveSettingsHelper.resolveAccentColor(context)
        val foreground = context.getColorAttr(android.R.attr.textColorPrimary)
        setTextColor(ColorUtils.blendARGB(foreground, accent, 0.58f))
        background = GradientDrawable().apply {
            cornerRadius = dp2px(24).toFloat()
            setColor(ColorUtils.setAlphaComponent(accent, 40))
        }
    }
    // Account for card margins, icon, row padding, title and optional help action.
    val available = listWidth - dp2px(if (hasHelp) 256 else 216)
    val required = android.text.Layout.getDesiredWidth(value, badge.paint) + badge.paddingLeft + badge.paddingRight
    if (required > minOf(available.toFloat(), listWidth * 0.37f)) return false
    if (existing == null) {
        host.addView(badge, host.indexOfChild(widget), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginStart = dp2px(8)
        })
    }
    badge.isEnabled = enabled
    badge.alpha = if (enabled) 1f else 0.5f
    badge.text = value
    badge.visibility = View.VISIBLE
    return true
}

private fun attachPreferenceInfoHelper(
    list: androidx.recyclerview.widget.RecyclerView, expandText: Boolean, groupForm: Boolean,
    onHelp: ((String, String) -> Unit)?,
) {
    if (list.getTag(TAG_INFO_LISTENER_ATTACHED) == true) return
    list.setTag(TAG_INFO_LISTENER_ATTACHED, true)

    fun updateRowInfoButton(view: View, bound: Preference? = null) {
        val adapter = list.adapter as? androidx.preference.PreferenceGroupAdapter ?: return
        val pos = list.getChildAdapterPosition(view)
        val pref = bound ?: if (pos != androidx.recyclerview.widget.RecyclerView.NO_POSITION && pos in 0 until adapter.itemCount) {
            adapter.getItem(pos)
        } else null

        val rootRow = view as? android.view.ViewGroup
        val existingBtn = rootRow?.findViewWithTag<View>(TAG_INFO_BUTTON)
        val widgetFrame = view.findViewById<android.view.ViewGroup>(android.R.id.widget_frame)
        val summaryView = view.findViewById<TextView>(android.R.id.summary)
        val titleView = view.findViewById<TextView>(android.R.id.title)

        // Ensure long titles wrap cleanly without crowding the switch
        titleView?.apply {
            textSize = 15f
            isSingleLine = false
            maxLines = Int.MAX_VALUE
            ellipsize = null
        }

        if (pref == null || pref is androidx.preference.PreferenceCategory || pref.key == "themeStudio" ||
            rootRow == null || summaryView == null
        ) {
            existingBtn?.visibility = View.GONE
            rootRow?.findViewWithTag<View>(TAG_CHOICE_BADGE)?.visibility = View.GONE
            return
        }

        val dynamicValue = pref is EditTextPreference || pref is ListPreference || pref is MultiSelectListPreference
        val isSensitiveValue = dynamicValue && pref.isSensitivePreference()
        val renderedSummary = if (isSensitiveValue) {
            val hasValue = when (pref) {
                is EditTextPreference -> !pref.text.isNullOrBlank()
                is ListPreference -> !pref.value.isNullOrBlank()
                is MultiSelectListPreference -> pref.values.isNotEmpty()
                else -> false
            }
            (if (hasValue) "••••••••" else pref.notSetSummary()).also { summaryView.text = it }
        } else {
            if (summaryView.visibility == View.VISIBLE) {
                summaryView.text?.toString()?.trim().orEmpty()
            } else {
                ""
            }
        }
        val summary = when (pref) {
            is androidx.preference.TwoStatePreference -> {
                val stateSummary = if (pref.isChecked) pref.summaryOn else pref.summaryOff
                stateSummary?.takeIf { it.isNotBlank() }?.toString()?.trim() ?: renderedSummary
            }
            else -> renderedSummary
        }
        val explicitHelp = pref.expressiveHelpText()?.toString()?.trim().orEmpty()
        val dialogHelp = (pref as? DialogPreference)?.dialogMessage?.toString()?.trim().orEmpty()
        val helpMessage = explicitHelp.ifEmpty { dialogHelp }

        val isUrl = pref.key.orEmpty().contains("url", ignoreCase = true) ||
            pref.title?.toString()?.equals("URL", ignoreCase = true) == true
        // Switch rows can reuse a URL or a previous switch holder. Always bind the actual description.
        if (groupForm && pref is androidx.preference.TwoStatePreference) {
            val state = if (pref.isChecked) pref.summaryOn else pref.summaryOff
            summaryView.text = state ?: pref.summary ?: ""
        }
        val multiline = expandText || !dynamicValue
        val empty = if (groupForm && pref is androidx.preference.TwoStatePreference) summaryView.text.isNullOrEmpty() else summary.isEmpty()
        val badge = if (adapter is SettingsRowAdapter && !empty && !isSensitiveValue) {
            pref.settingBadge(summary)
        } else null
        val showBadge = adapter is SettingsRowAdapter && bindChoiceBadge(
            rootRow, widgetFrame,
            badge?.label.orEmpty(),
            list.measuredWidth - list.paddingLeft - list.paddingRight,
            helpMessage.isNotEmpty(), pref.isEnabled,
        )
        if (showBadge && badge != null && badge.detail.isNotEmpty()) summaryView.text = badge.detail
        summaryView.visibility = if (empty || (showBadge && badge?.detail.isNullOrEmpty())) View.GONE else View.VISIBLE
        summaryView.isSingleLine = false
        summaryView.maxLines = if (multiline) Int.MAX_VALUE else if (isUrl) 1 else 2
        summaryView.ellipsize = if (multiline) {
            null
        } else if (isUrl) {
            TextUtils.TruncateAt.MIDDLE
        } else {
            TextUtils.TruncateAt.END
        }

        if (helpMessage.isEmpty()) {
            existingBtn?.visibility = View.GONE
            return
        }

        val ctx = view.context
        val infoBtn = (existingBtn as? android.widget.ImageButton) ?: android.widget.ImageButton(ctx).apply {
            tag = TAG_INFO_BUTTON
            val sizePx = dp2px(if (expandText) 48 else 32)
            layoutParams = android.widget.LinearLayout.LayoutParams(sizePx, sizePx).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                marginStart = dp2px(4)
                marginEnd = dp2px(4)
            }
            setBackgroundResource(R.drawable.expressive_pill_ripple)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp2px(6), dp2px(6), dp2px(6), dp2px(6))
            setImageResource(R.drawable.ic_baseline_help_outline_24)
            contentDescription = titleView?.text?.toString() ?: "Info"
            val tint = ctx.getColorAttr(android.R.attr.textColorSecondary)
            imageTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(tint, 185))
            val targetRow = (widgetFrame?.parent as? android.widget.LinearLayout)
                ?: (rootRow as? android.widget.LinearLayout)
                ?: rootRow
            val widgetIndex = if (widgetFrame != null && targetRow === widgetFrame.parent) {
                targetRow.indexOfChild(widgetFrame)
            } else {
                -1
            }
            if (widgetIndex >= 0) {
                targetRow.addView(this, widgetIndex)
            } else {
                targetRow.addView(this)
            }
        }

        infoBtn.visibility = View.VISIBLE
        infoBtn.contentDescription = titleView?.text?.toString() ?: "Info"
        infoBtn.setOnClickListener {
            HapticHelper.perform(ctx, infoBtn, HapticHelper.HapticKind.TAP)
            val titleText = pref?.title ?: titleView?.text ?: ""
            val currentSummary = summaryView.text?.toString()?.trim().orEmpty()
            val currentHelp = pref?.expressiveHelpText()?.toString()?.trim().orEmpty()
                .ifEmpty { (pref as? DialogPreference)?.dialogMessage?.toString()?.trim().orEmpty() }
                .ifEmpty {
                    val isValue = pref is EditTextPreference || pref is ListPreference ||
                        pref is MultiSelectListPreference
                    if (!isValue && (currentSummary.length > 90 || currentSummary.contains('\n'))) currentSummary else ""
                }
            if (currentHelp.isEmpty()) return@setOnClickListener
            if (onHelp != null) {
                onHelp(titleText.toString(), currentHelp)
                return@setOnClickListener
            }
            ExpressiveSettingsHelper.showExpressiveInfoDialog(
                context = ctx,
                title = titleText,
                message = currentHelp,
                iconDrawable = pref?.icon,
            )
        }
    }

    val settingsAdapter = list.adapter as? SettingsRowAdapter
    if (settingsAdapter != null) {
        settingsAdapter.decorate = ::updateRowInfoButton
        for (index in 0 until list.childCount) updateRowInfoButton(list.getChildAt(index))
        return
    }

    list.addOnChildAttachStateChangeListener(object : androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
        override fun onChildViewAttachedToWindow(view: View) {
            // Bind text metrics and help affordances before RecyclerView measures the row.
            updateRowInfoButton(view)
        }

        override fun onChildViewDetachedFromWindow(view: View) = Unit
    })

    fun refreshAttachedRows() {
        list.post {
            for (index in 0 until list.childCount) updateRowInfoButton(list.getChildAt(index))
        }
    }
    list.adapter?.registerAdapterDataObserver(object : androidx.recyclerview.widget.RecyclerView.AdapterDataObserver() {
        override fun onChanged() = refreshAttachedRows()
        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = refreshAttachedRows()
        override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) = refreshAttachedRows()
    })
    for (index in 0 until list.childCount) updateRowInfoButton(list.getChildAt(index))
}
