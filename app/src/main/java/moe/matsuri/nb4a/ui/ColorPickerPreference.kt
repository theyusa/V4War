package moe.matsuri.nb4a.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.content.res.TypedArrayUtils
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.settings.ExpressiveShape
import io.nekohasekai.sagernet.utils.MaterialPaletteStyle
import io.nekohasekai.sagernet.utils.MaterialSchemeEngine
import io.nekohasekai.sagernet.utils.MaterialSeedPreset
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme

/**
 * Collapsible Material 3 Expressive seed-color palette box.
 * Header carries an M3 Expressive geometric badge, active seed chip, compact Custom HEX button,
 * and expand/collapse toggle; body expands/collapses the 6-column color swatch grid smoothly.
 */
class ColorPickerPreference
@JvmOverloads
constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = TypedArrayUtils.getAttr(
        context,
        androidx.preference.R.attr.preferenceStyle,
        android.R.attr.preferenceStyle,
    ),
) : Preference(context, attrs, defStyle) {

    private data class PresetTheme(
        val id: Int,
        val name: String,
        val color: Int,
    )

    init {
        layoutResource = R.layout.layout_pref_color_palette
        isSelectable = false
    }

    private fun resolveSwatchColor(themeId: Int): Int {
        return when (themeId) {
            Theme.BLACK -> Color.BLACK
            Theme.WHITE -> Color.WHITE
            Theme.LIGHT_GRAY -> Color.parseColor("#F5F5F7")
            Theme.MONET -> Theme.getSystemWallpaperColor(context) ?: Color.parseColor("#3664E8")
            Theme.VERDANT_MINT -> Color.parseColor("#00B96B")
            Theme.BLUE -> Color.parseColor("#2196F3")
            Theme.INDIGO -> Color.parseColor("#3F51B5")
            Theme.LIGHT_BLUE -> Color.parseColor("#03A9F4")
            Theme.CYAN -> Color.parseColor("#00BCD4")
            Theme.TEAL -> Color.parseColor("#009688")
            Theme.GREEN -> Color.parseColor("#4CAF50")
            Theme.LIGHT_GREEN -> Color.parseColor("#8BC34A")
            Theme.LIME -> Color.parseColor("#CDDC39")
            Theme.YELLOW -> Color.parseColor("#FFEB3B")
            Theme.AMBER -> Color.parseColor("#FFC107")
            Theme.ORANGE -> Color.parseColor("#FF9800")
            Theme.DEEP_ORANGE -> Color.parseColor("#FF5722")
            Theme.RED -> Color.parseColor("#F44336")
            Theme.PINK_SSR -> Color.parseColor("#FB7299")
            Theme.PINK -> Color.parseColor("#E91E63")
            Theme.PURPLE -> Color.parseColor("#9C27B0")
            Theme.DEEP_PURPLE -> Color.parseColor("#673AB7")
            Theme.BROWN -> Color.parseColor("#795548")
            Theme.BLUE_GREY -> Color.parseColor("#607D8B")
            Theme.GREY -> Color.parseColor("#9E9E9E")
            Theme.MATERIAL_BASELINE -> Color.parseColor("#6750A4")
            Theme.MATERIAL_BLUE -> Color.parseColor("#0061A4")
            Theme.MATERIAL_TEAL -> Color.parseColor("#006A6A")
            Theme.MATERIAL_GREEN -> Color.parseColor("#386A20")
            Theme.MATERIAL_ROSE -> Color.parseColor("#984061")
            Theme.MATERIAL_CORAL -> Color.parseColor("#9C4128")
            Theme.MATERIAL_INDIGO -> Color.parseColor("#3F5AA9")
            Theme.MATERIAL_AMBER -> Color.parseColor("#795900")
            Theme.MATERIAL_DYNAMIC -> 0xFF000000.toInt() or Theme.materialSeedColor()
            Theme.CUSTOM -> 0xFF000000.toInt() or DataStore.customThemeColor
            else -> context.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
        }
    }

    private fun getThemeName(themeId: Int): String {
        return when (themeId) {
            Theme.BLACK -> context.getString(R.string.theme_special_black)
            Theme.WHITE -> context.getString(R.string.theme_special_white)
            Theme.LIGHT_GRAY -> context.getString(R.string.theme_special_light_gray)
            Theme.MONET -> "Material You"
            Theme.MATERIAL_BASELINE -> context.getString(R.string.palette_material_violet)
            Theme.MATERIAL_BLUE -> context.getString(R.string.palette_material_ocean)
            Theme.MATERIAL_TEAL -> context.getString(R.string.palette_material_teal)
            Theme.MATERIAL_GREEN -> context.getString(R.string.palette_material_sage)
            Theme.MATERIAL_ROSE -> context.getString(R.string.palette_material_rose)
            Theme.MATERIAL_CORAL -> context.getString(R.string.palette_material_terracotta)
            Theme.MATERIAL_INDIGO -> context.getString(R.string.palette_material_indigo)
            Theme.MATERIAL_AMBER -> context.getString(R.string.palette_material_amber)
            Theme.MATERIAL_DYNAMIC -> "${MaterialSchemeEngine.findSeedName(Theme.materialSeedColor(), context)} · ${Theme.materialPaletteStyle().label(context)}"
            Theme.VERDANT_MINT -> context.getString(R.string.palette_verdant_mint)
            Theme.BLUE -> context.getString(R.string.palette_classic_blue)
            Theme.RED -> context.getString(R.string.palette_flame_red)
            Theme.DEEP_PURPLE -> context.getString(R.string.palette_deep_purple)
            Theme.PURPLE -> context.getString(R.string.palette_purple)
            Theme.DEEP_ORANGE -> context.getString(R.string.palette_coral_orange)
            Theme.ORANGE -> context.getString(R.string.palette_vivid_orange)
            Theme.AMBER -> context.getString(R.string.palette_amber)
            Theme.CYAN -> context.getString(R.string.palette_cyan)
            Theme.TEAL -> context.getString(R.string.palette_teal)
            Theme.GREEN -> context.getString(R.string.palette_forest_green)
            Theme.INDIGO -> context.getString(R.string.palette_indigo)
            Theme.LIGHT_BLUE -> context.getString(R.string.palette_sky_blue)
            Theme.LIGHT_GREEN -> context.getString(R.string.palette_light_green)
            Theme.LIME -> context.getString(R.string.palette_lime)
            Theme.YELLOW -> context.getString(R.string.palette_yellow)
            Theme.PINK_SSR -> context.getString(R.string.palette_sakura_pink)
            Theme.PINK -> context.getString(R.string.palette_neon_pink)
            Theme.BROWN -> context.getString(R.string.palette_mocha_brown)
            Theme.BLUE_GREY -> context.getString(R.string.palette_blue_grey)
            Theme.GREY -> context.getString(R.string.palette_graphite_grey)
            Theme.CUSTOM -> String.format("#%06X", 0xFFFFFF and DataStore.customThemeColor)
            else -> context.getString(R.string.theme_custom_color)
        }
    }

    override fun getSummary(): CharSequence {
        val activeThemeId = Theme.activeThemeId()
        return getThemeName(activeThemeId)
    }

    private fun buildCustomPresets(): List<PresetTheme> {
        val list = mutableListOf<PresetTheme>()
        val seedIds = listOf(
            Theme.VERDANT_MINT,
            Theme.BLUE,
            Theme.INDIGO,
            Theme.LIGHT_BLUE,
            Theme.CYAN,
            Theme.TEAL,
            Theme.GREEN,
            Theme.LIGHT_GREEN,
            Theme.LIME,
            Theme.YELLOW,
            Theme.AMBER,
            Theme.ORANGE,
            Theme.DEEP_ORANGE,
            Theme.RED,
            Theme.PINK_SSR,
            Theme.PINK,
            Theme.PURPLE,
            Theme.DEEP_PURPLE,
            Theme.BROWN,
            Theme.BLUE_GREY,
            Theme.GREY,
        )
        for (id in seedIds) {
            list.add(PresetTheme(id, getThemeName(id), resolveSwatchColor(id)))
        }
        list.add(
            PresetTheme(
                Theme.CUSTOM,
                context.getString(R.string.theme_custom_color),
                0xFF000000.toInt() or DataStore.customThemeColor,
            ),
        )
        return list
    }

    private fun buildMaterialPresets(): List<PresetTheme> {
        val list = mutableListOf<PresetTheme>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(PresetTheme(Theme.MONET, "Material You", resolveSwatchColor(Theme.MONET)))
        }
        val materialIds = listOf(
            Theme.MATERIAL_BASELINE,
            Theme.MATERIAL_BLUE,
            Theme.MATERIAL_TEAL,
            Theme.MATERIAL_GREEN,
            Theme.MATERIAL_ROSE,
            Theme.MATERIAL_CORAL,
            Theme.MATERIAL_INDIGO,
            Theme.MATERIAL_AMBER,
        )
        for (id in materialIds) {
            list.add(PresetTheme(id, getThemeName(id), resolveSwatchColor(id)))
        }
        return list
    }

    private var recreateScheduled = false

    private fun scheduleRecreate() {
        val host = context as? Activity ?: return
        host.window?.decorView?.post {
            if (!host.isFinishing && !host.isDestroyed) {
                io.nekohasekai.sagernet.utils.AppLocale.captureTransitionSnapshot(host)
                ActivityCompat.recreate(host)
            }
        }
    }

    private fun applyTheme(themeId: Int) {
        if (themeId != Theme.CUSTOM && themeId != Theme.MATERIAL_DYNAMIC && themeId == Theme.activeThemeId()) return
        if (recreateScheduled) return
        recreateScheduled = true
        if (Theme.isColorfulSeed(themeId)) {
            Theme.rememberSeedTheme(themeId)
        }
        DataStore.appTheme = themeId
        DataStore.useSystemTheme = (themeId == Theme.MONET)
        Theme.invalidateCache()
        Theme.applyNightTheme()
        notifyChanged()
        callChangeListener(themeId)
        scheduleRecreate()
    }

    private fun applyMaterialSeed(seedArgb: Int) {
        if (recreateScheduled) return
        recreateScheduled = true
        DataStore.materialSeedColor = 0xFF000000.toInt() or seedArgb
        DataStore.appTheme = Theme.MATERIAL_DYNAMIC
        DataStore.useSystemTheme = false
        Theme.rememberSeedTheme(Theme.MATERIAL_DYNAMIC)
        Theme.invalidateCache()
        Theme.applyNightTheme()
        notifyChanged()
        callChangeListener(Theme.MATERIAL_DYNAMIC)
        scheduleRecreate()
    }

    private fun applyMaterialPaletteStyle(style: MaterialPaletteStyle) {
        if (recreateScheduled) return
        recreateScheduled = true
        DataStore.materialPaletteStyle = style.id
        if (Theme.activeThemeId() != Theme.MATERIAL_DYNAMIC) {
            DataStore.appTheme = Theme.MATERIAL_DYNAMIC
            DataStore.useSystemTheme = false
            Theme.rememberSeedTheme(Theme.MATERIAL_DYNAMIC)
        }
        Theme.invalidateCache()
        Theme.applyNightTheme()
        notifyChanged()
        callChangeListener(Theme.MATERIAL_DYNAMIC)
        scheduleRecreate()
    }

    private fun showPaletteStyleDialog(currentSeed: Int, currentStyle: MaterialPaletteStyle) {
        val dialogContext = context
        val isDark = Theme.usingNightMode(dialogContext)
        val scroll = android.widget.ScrollView(dialogContext)
        val listLayout = LinearLayout(dialogContext).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(16), dp2px(8), dp2px(16), dp2px(12))
        }
        scroll.addView(listLayout)

        val activeTonal = MaterialSchemeEngine.buildTonalColors(
            primarySeedArgb = currentSeed,
            paletteStyle = currentStyle,
            isDark = isDark,
        )
        val unselectedRowBg = Theme.resolveNestedBoxBackground(dialogContext)
        var dialog: androidx.appcompat.app.AlertDialog? = null
        val styles = MaterialPaletteStyle.entries
        styles.forEachIndexed { idx, style ->
            val selected = style == currentStyle
            val styleTonal = MaterialSchemeEngine.buildTonalColors(
                primarySeedArgb = currentSeed,
                paletteStyle = style,
                isDark = isDark,
            )
            val row = LinearLayout(dialogContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp2px(12), dp2px(8), dp2px(12), dp2px(8))
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx < styles.lastIndex) bottomMargin = dp2px(4)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(16).toFloat()
                    setColor(if (selected) styleTonal.primaryContainer else unselectedRowBg)
                    if (selected) {
                        setStroke(dp2px(1), styleTonal.primary)
                    }
                }
            }
            val wheel = PaletteWheelView(dialogContext).apply {
                keyColors = MaterialSchemeEngine.getPaletteKeyColors(currentSeed, style)
                isCheckedWheel = selected
                layoutParams = LinearLayout.LayoutParams(dp2px(44), dp2px(44)).apply {
                    marginEnd = dp2px(14)
                }
            }
            val title = TextView(dialogContext).apply {
                text = style.label(context)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create(if (selected) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                setTextColor(if (selected) styleTonal.onPrimaryContainer else activeTonal.onSurface)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(wheel)
            row.addView(title)
            row.setOnClickListener {
                HapticHelper.perform(dialogContext, row, HapticHelper.HapticKind.SELECTION)
                dialog?.dismiss()
                if (style != currentStyle || Theme.activeThemeId() != Theme.MATERIAL_DYNAMIC) {
                    applyMaterialPaletteStyle(style)
                }
            }
            listLayout.addView(row)
        }

        val createdDialog = MaterialAlertDialogBuilder(dialogContext)
            .setTitle(context.getString(R.string.palette_palette_style))
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog = createdDialog
        createdDialog.setOnShowListener {
            ExpressiveSettingsHelper.styleExpressiveAlertDialog(createdDialog)
        }
        createdDialog.show()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val root = holder.itemView as? ViewGroup ?: return

        val activeThemeId = Theme.activeThemeId()
        val isNight = Theme.usingNightMode(context)
        val isAmoled = Theme.isBlackTheme(context)
        val isAmoledBorder = Theme.isAnyAmoled(context) || Theme.isMonochromeBlack(context)
        val activeColor = resolveSwatchColor(activeThemeId)
        val effectiveRing = Theme.getSeedPrimaryColor(context)
        val stateKey = "$activeThemeId|$isNight|$isAmoled|${DataStore.appearancePaletteExpanded}|${DataStore.materialPaletteStyle}|${DataStore.materialSeedColor}|${DataStore.customThemeColor}|${DataStore.tintPreferenceIcons}|$activeColor|$effectiveRing"
        if (root.childCount > 0 && root.tag == stateKey) return
        root.tag = stateKey
        root.removeAllViews()

        val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = context.getColorAttr(android.R.attr.textColorSecondary)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        // Collapsible swatch grid container
        val gridContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(0, dp2px(12), 0, 0)
            visibility = if (DataStore.appearancePaletteExpanded) View.VISIBLE else View.GONE
        }

        val presetsGrid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        var showingMaterialFamily = Theme.isMaterialTheme(activeThemeId)

        fun renderMaterialWheelGrid() {
            presetsGrid.removeAllViews()
            val currentStyle = Theme.materialPaletteStyle()
            val activeSeed = 0xFF000000.toInt() or Theme.materialSeedColor()

            // Palette Style selector pill (aShellYou-inspired)
            val styleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp2px(12), dp2px(10), dp2px(12), dp2px(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = dp2px(12)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(14).toFloat()
                    setColor(Theme.resolveNestedBoxBackground(context))
                    setStroke(
                        Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1),
                        Theme.resolveCardStrokeColor(context, selected = false),
                    )
                }
                setOnClickListener {
                    HapticHelper.perform(context, this, HapticHelper.HapticKind.TAP)
                    showPaletteStyleDialog(activeSeed, currentStyle)
                }
            }
            val miniWheel = PaletteWheelView(context).apply {
                keyColors = MaterialSchemeEngine.getPaletteKeyColors(activeSeed, currentStyle)
                isCheckedWheel = false
                layoutParams = LinearLayout.LayoutParams(dp2px(32), dp2px(32)).apply {
                    marginEnd = dp2px(10)
                }
            }
            val styleTextCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            styleTextCol.addView(
                TextView(context).apply {
                    text = context.getString(R.string.palette_palette_style)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(textSecondary)
                },
            )
            styleTextCol.addView(
                TextView(context).apply {
                    text = currentStyle.label(context)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(textPrimary)
                },
            )
            val styleChevron = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(20), dp2px(20))
                ResourcesCompat.getDrawable(context.resources, R.drawable.ic_baseline_expand_more_24, null)?.mutate()?.let {
                    DrawableCompat.setTint(it, textSecondary)
                    setImageDrawable(it)
                }
            }
            styleRow.addView(miniWheel)
            styleRow.addView(styleTextCol)
            styleRow.addView(styleChevron)
            presetsGrid.addView(styleRow)

            // Build Material wheel entries: Material You (Monet) + 20 aShellYou HCT Seed Colors
            data class WheelEntry(
                val label: String,
                val seedArgb: Int,
                val isMonet: Boolean,
                val isSelected: Boolean,
            )

            val entries = mutableListOf<WheelEntry>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                entries.add(
                    WheelEntry(
                        label = "Material You",
                        seedArgb = resolveSwatchColor(Theme.MONET),
                        isMonet = true,
                        isSelected = activeThemeId == Theme.MONET,
                    ),
                )
            }
            for (preset: MaterialSeedPreset in MaterialSchemeEngine.SEED_COLORS) {
                entries.add(
                    WheelEntry(
                        label = preset.label(context),
                        seedArgb = preset.seedArgb,
                        isMonet = false,
                        isSelected = activeThemeId == Theme.MATERIAL_DYNAMIC && activeSeed == preset.seedArgb,
                    ),
                )
            }

            val columns = 5
            val rows = entries.chunked(columns)
            rows.forEachIndexed { rowIdx, chunk ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (rowIdx < rows.lastIndex) bottomMargin = dp2px(8)
                    }
                }
                for (colIdx in 0 until columns) {
                    val cell = FrameLayout(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp2px(58), 1f).apply {
                            if (colIdx < columns - 1) marginEnd = dp2px(6)
                        }
                    }
                    val item = chunk.getOrNull(colIdx)
                    if (item != null) {
                        val wheel = PaletteWheelView(context).apply {
                            keyColors = MaterialSchemeEngine.getPaletteKeyColors(item.seedArgb, currentStyle)
                            isCheckedWheel = item.isSelected
                            isDynamicWallpaperBadge = item.isMonet
                            contentDescription = item.label
                            isClickable = true
                            isFocusable = true
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT,
                            )
                            setOnClickListener {
                                HapticHelper.perform(context, this, HapticHelper.HapticKind.SELECTION)
                                if (item.isMonet) {
                                    applyTheme(Theme.MONET)
                                } else {
                                    applyMaterialSeed(item.seedArgb)
                                }
                            }
                        }
                        cell.addView(wheel)
                    }
                    row.addView(cell)
                }
                presetsGrid.addView(row)
            }
        }

        fun renderSwatchRows(presets: List<PresetTheme>) {
            presetsGrid.removeAllViews()
            val columns = 6
            val rows = presets.chunked(columns)
            rows.forEachIndexed { rowIdx, chunk ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (rowIdx < rows.lastIndex) bottomMargin = dp2px(10)
                    }
                }
                for (colIdx in 0 until columns) {
                    val cell = FrameLayout(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp2px(46), 1f)
                    }
                    val preset = chunk.getOrNull(colIdx)
                    if (preset != null) {
                        val isSelected = activeThemeId == preset.id
                        cell.addView(buildSwatchItem(preset, isSelected, isNight, textSecondary))
                    }
                    row.addView(cell)
                }
                presetsGrid.addView(row)
            }
        }

        fun renderActiveFamily() {
            if (showingMaterialFamily) {
                renderMaterialWheelGrid()
            } else {
                renderSwatchRows(buildCustomPresets())
            }
        }

        val familyToggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp2px(12)
            }
            setPadding(dp2px(4), dp2px(4), dp2px(4), dp2px(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(14).toFloat()
                setColor(Theme.resolveNestedBoxBackground(context))
                if (isAmoledBorder) {
                    setStroke(
                        Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1),
                        Theme.resolveCardStrokeColor(context, selected = false),
                    )
                }
            }
        }

        val customTabBtn = TextView(context)
        val materialTabBtn = TextView(context)
        fun updateFamilyTabs() {
            val activePillBg = ColorUtils.setAlphaComponent(effectiveRing, if (isNight) 48 else 30)
            val activePillStroke = effectiveRing
            val activeTextCol = if (isNight) Color.WHITE else effectiveRing

            fun styleTab(btn: TextView, selected: Boolean) {
                btn.gravity = Gravity.CENTER
                btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                btn.typeface = Typeface.create(if (selected) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                btn.letterSpacing = 0f
                btn.maxLines = 1
                btn.ellipsize = TextUtils.TruncateAt.END
                btn.setPadding(dp2px(10), dp2px(7), dp2px(10), dp2px(7))
                btn.setTextColor(if (selected) activeTextCol else textSecondary)
                btn.background = if (selected) {
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp2px(10).toFloat()
                        setColor(activePillBg)
                        setStroke(dp2px(1), activePillStroke)
                    }
                } else {
                    null
                }
            }
            styleTab(customTabBtn, !showingMaterialFamily)
            styleTab(materialTabBtn, showingMaterialFamily)
        }

        customTabBtn.apply {
            text = context.getString(R.string.theme_family_custom)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp2px(4)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                HapticHelper.perform(context, this, HapticHelper.HapticKind.SELECTION)
                if (!showingMaterialFamily) return@setOnClickListener
                showingMaterialFamily = false
                updateFamilyTabs()
                if (container.isAttachedToWindow && container.isLaidOut) {
                    TransitionManager.beginDelayedTransition(container, AutoTransition().apply { duration = 120L })
                }
                renderActiveFamily()
            }
        }
        materialTabBtn.apply {
            text = context.getString(R.string.theme_family_material)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                HapticHelper.perform(context, this, HapticHelper.HapticKind.SELECTION)
                if (showingMaterialFamily) return@setOnClickListener
                showingMaterialFamily = true
                updateFamilyTabs()
                if (container.isAttachedToWindow && container.isLaidOut) {
                    TransitionManager.beginDelayedTransition(container, AutoTransition().apply { duration = 120L })
                }
                renderActiveFamily()
            }
        }
        familyToggleRow.addView(customTabBtn)
        familyToggleRow.addView(materialTabBtn)
        updateFamilyTabs()
        var familyRendered = false
        if (DataStore.appearancePaletteExpanded) {
            familyRendered = true
            renderActiveFamily()
        }

        gridContainer.addView(familyToggleRow)
        gridContainer.addView(presetsGrid)

        val chevronIcon = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp2px(18), dp2px(18), Gravity.CENTER)
        }
        fun updateChevron(expanded: Boolean) {
            val resId = if (expanded) R.drawable.ic_baseline_expand_less_24 else R.drawable.ic_baseline_expand_more_24
            val d = ResourcesCompat.getDrawable(context.resources, resId, null)?.mutate()
            if (d != null) {
                DrawableCompat.setTint(d, textSecondary)
                chevronIcon.setImageDrawable(d)
            }
        }
        updateChevron(DataStore.appearancePaletteExpanded)

        // Header row: Expressive Icon Badge + Title/Active Seed + Custom pill + Chevron toggle
        var isExpanded = DataStore.appearancePaletteExpanded
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(14).toFloat()
                setColor(Color.WHITE)
            }
            background = RippleDrawable(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(effectiveRing, if (isNight) 34 else 22)),
                null,
                mask,
            )
            setOnClickListener {
                HapticHelper.perform(context, this, HapticHelper.HapticKind.TAP)
                isExpanded = !isExpanded
                DataStore.appearancePaletteExpanded = isExpanded
                root.tag = "$activeThemeId|$isNight|$isAmoled|$isExpanded|${DataStore.materialPaletteStyle}|${DataStore.materialSeedColor}|${DataStore.customThemeColor}|${DataStore.tintPreferenceIcons}|$activeColor|$effectiveRing"
                if (isExpanded && !familyRendered) {
                    familyRendered = true
                    renderActiveFamily()
                }
                updateChevron(isExpanded)
                TransitionManager.endTransitions(container)
                if (container.isAttachedToWindow && container.isLaidOut) {
                    TransitionManager.beginDelayedTransition(
                        container,
                        AutoTransition().apply { duration = 150L },
                    )
                }
                gridContainer.visibility = if (isExpanded) View.VISIBLE else View.GONE
            }
        }

        val (badgeContainer, badgeIconCol) = ExpressiveSettingsHelper.resolveBadgeColors(context, isNight, isAmoled)
        val paletteDrawable = ResourcesCompat.getDrawable(context.resources, R.drawable.ic_baseline_color_lens_24, null)
        if (paletteDrawable != null) {
            val badge = ExpressiveSettingsHelper.createMaskedIcon(
                context = context,
                originalDrawable = paletteDrawable,
                containerColor = badgeContainer,
                iconColor = badgeIconCol,
                sizeDp = 42,
                iconSizeDp = 22,
                shape = ExpressiveShape.SQUIRCLE,
            )
            header.addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(42), dp2px(42)).apply {
                    marginEnd = dp2px(14)
                }
                setImageDrawable(badge)
            })
        }

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp2px(8)
            }
        }
        titleCol.addView(TextView(context).apply {
            text = title ?: context.getString(R.string.theme_studio_seed_color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            setTextColor(textPrimary)
        })

        val activeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp2px(2), 0, 0)
        }
        activeRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(9), dp2px(9)).apply {
                marginEnd = dp2px(6)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(activeColor)
                setStroke(dp2px(0.8f).coerceAtLeast(1), ColorUtils.setAlphaComponent(textSecondary, 90))
            }
        })
        activeRow.addView(TextView(context).apply {
            text = getThemeName(activeThemeId)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(textSecondary)
        })
        titleCol.addView(activeRow)
        header.addView(titleCol)

        // Compact Custom HEX button pill
        val customPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp2px(8)
            }
            setPadding(dp2px(10), dp2px(6), dp2px(10), dp2px(6))
            isClickable = true
            isFocusable = true
            val pillStroke = if (activeThemeId == Theme.CUSTOM) effectiveRing
            else Theme.resolveCardStrokeColor(context, selected = false)
            val pillBg = if (activeThemeId == Theme.CUSTOM) {
                ColorUtils.setAlphaComponent(effectiveRing, if (isNight) 38 else 24)
            } else {
                Theme.resolveNestedBoxBackground(context)
            }
            val bgShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(99).toFloat()
                setColor(pillBg)
                setStroke(dp2px(1), pillStroke)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(99).toFloat()
                setColor(Color.WHITE)
            }
            background = RippleDrawable(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(effectiveRing, 40)),
                bgShape,
                mask,
            )
            setOnClickListener {
                HapticHelper.perform(context, this, HapticHelper.HapticKind.TAP)
                showCustomColorDialog()
            }
        }
        customPill.addView(TextView(context).apply {
            text = context.getString(R.string.theme_custom_color)
            maxWidth = dp2px(96)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            setTextColor(textPrimary)
        })
        header.addView(customPill)

        header.addView(FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(30), dp2px(30))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Theme.resolveNestedBoxBackground(context))
                if (isAmoledBorder) {
                    setStroke(
                        Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1),
                        Theme.resolveCardStrokeColor(context, selected = false),
                    )
                }
            }
            addView(chevronIcon)
        })

        container.addView(header)
        container.addView(gridContainer)
        root.addView(container)
    }

    private fun buildSwatchItem(
        preset: PresetTheme,
        isSelected: Boolean,
        isNight: Boolean,
        ringFallback: Int,
    ): FrameLayout {
        val swatchSize = dp2px(38)
        val item = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp2px(44), dp2px(44), Gravity.CENTER)
            contentDescription = preset.name
            isClickable = true
            isFocusable = true
            background = RippleDrawable(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(preset.color, 55)),
                null,
                GradientDrawable().apply { shape = GradientDrawable.OVAL },
            )
            setOnClickListener {
                HapticHelper.perform(context, this, HapticHelper.HapticKind.SELECTION)
                if (preset.id == Theme.CUSTOM) {
                    showCustomColorDialog()
                } else {
                    applyTheme(preset.id)
                }
            }
        }

        if (isSelected) {
            item.addView(View(context).apply {
                layoutParams = FrameLayout.LayoutParams(dp2px(43), dp2px(43), Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(dp2px(2), preset.color)
                }
            })
        }

        val innerCircleSize = if (isSelected) dp2px(33) else swatchSize
        val circle = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(innerCircleSize, innerCircleSize, Gravity.CENTER)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (preset.id == Theme.MONET) {
                    colors = intArrayOf(
                        preset.color,
                        ColorUtils.blendARGB(preset.color, Color.WHITE, 0.25f),
                    )
                    orientation = GradientDrawable.Orientation.TL_BR
                } else {
                    setColor(preset.color)
                }
                if (!isSelected) {
                    setStroke(
                        dp2px(0.8f).coerceAtLeast(1),
                        ColorUtils.setAlphaComponent(ringFallback, if (isNight) 55 else 40),
                    )
                }
            }
        }
        item.addView(circle)

        val checkIconColor = if (ColorUtils.calculateLuminance(preset.color) > 0.52) Color.BLACK else Color.WHITE
        if (isSelected) {
            item.addView(ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(dp2px(18), dp2px(18), Gravity.CENTER)
                val checkDrawable = ResourcesCompat.getDrawable(
                    context.resources,
                    R.drawable.ic_baseline_check_circle_24,
                    null,
                )?.mutate()
                if (checkDrawable != null) {
                    DrawableCompat.setTint(checkDrawable, checkIconColor)
                    setImageDrawable(checkDrawable)
                }
            })
        } else if (preset.id == Theme.CUSTOM) {
            item.addView(TextView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                )
                text = "+"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(checkIconColor)
                includeFontPadding = false
            })
        }
        return item
    }

    private fun showCustomColorDialog() {
        val initialColor = 0xFF000000.toInt() or DataStore.customThemeColor
        var red = Color.red(initialColor)
        var green = Color.green(initialColor)
        var blue = Color.blue(initialColor)
        var updatingFromSliders = false
        var updatingFromText = false

        val isNight = Theme.usingNightMode(context)
        val isAmoledBorder = Theme.isAnyAmoled(context) || Theme.isMonochromeBlack(context)
        val cardBg = Theme.resolveCardBackground(context)
        val nestedBg = Theme.resolveNestedBoxBackground(context)
        val strokeCol = Theme.resolveCardStrokeColor(context, selected = false)
        val strokePx = Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)
        val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = context.getColorAttr(android.R.attr.textColorSecondary)
        val accentColor = when {
            Theme.isMonochromeBlack(context) -> Color.WHITE
            Theme.isWhiteTheme(context) -> Color.parseColor("#212121")
            Theme.isLightGrayTheme(context) -> Color.parseColor("#2563EB")
            else -> Theme.getSeedPrimaryColor(context)
        }

        val dialogLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(20), dp2px(12), dp2px(20), dp2px(4))
        }

        // Theme-harmonized preview + HEX box
        val previewCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = dp2px(12)
            }
            setPadding(dp2px(14), dp2px(12), dp2px(14), dp2px(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(18).toFloat()
                setColor(nestedBg)
                setStroke(
                    strokePx,
                    if (isAmoledBorder) strokeCol else ColorUtils.setAlphaComponent(textSecondary, 45),
                )
            }
        }
        val previewDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(44), dp2px(44)).apply {
                marginEnd = dp2px(14)
            }
        }
        previewCard.addView(previewDot)

        val inputCorner = dp2px(14).toFloat()
        val focusedStroke = accentColor
        val unfocusedStroke = ColorUtils.setAlphaComponent(textSecondary, if (isNight) 125 else 95)
        val strokeStates = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(focusedStroke, unfocusedStroke),
        )
        val hexLayout = TextInputLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            hint = context.getString(R.string.custom_color_hex_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            boxBackgroundColor = cardBg
            setBoxCornerRadii(inputCorner, inputCorner, inputCorner, inputCorner)
            setBoxStrokeColorStateList(strokeStates)
            defaultHintTextColor = ColorStateList.valueOf(textSecondary)
            hintTextColor = ColorStateList.valueOf(accentColor)
        }
        val hexInput = TextInputEditText(hexLayout.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            maxLines = 1
            typeface = Typeface.MONOSPACE
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
            setText(String.format("#%06X", 0xFFFFFF and initialColor))
        }
        hexLayout.addView(hexInput)
        previewCard.addView(hexLayout)
        dialogLayout.addView(previewCard)

        fun updatePreviewDot(color: Int) {
            previewDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(dp2px(1.5f).coerceAtLeast(1), ColorUtils.setAlphaComponent(textPrimary, 110))
            }
        }
        updatePreviewDot(initialColor)

        val slidersCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(dp2px(14), dp2px(10), dp2px(14), dp2px(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(18).toFloat()
                setColor(nestedBg)
                setStroke(
                    strokePx,
                    if (isAmoledBorder) strokeCol else ColorUtils.setAlphaComponent(textSecondary, 45),
                )
            }
        }

        val trackBgTint = ColorStateList.valueOf(ColorUtils.setAlphaComponent(textSecondary, 80))

        fun buildChannelSlider(label: String, tint: Int, initial: Int, onChange: (Int) -> Unit): SeekBar {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp2px(5), 0, dp2px(5))
            }
            val nameView = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(26), dp2px(26)).apply {
                    marginEnd = dp2px(8)
                }
                gravity = Gravity.CENTER
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(tint)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ColorUtils.setAlphaComponent(tint, if (isNight) 38 else 26))
                }
            }
            val valueView = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(36), ViewGroup.LayoutParams.WRAP_CONTENT)
                text = initial.toString()
                gravity = Gravity.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.MONOSPACE
                setTextColor(textSecondary)
            }
            val seek = SeekBar(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                max = 255
                progress = initial
                progressBackgroundTintList = trackBgTint
                progressTintList = ColorStateList.valueOf(tint)
                thumbTintList = ColorStateList.valueOf(tint)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        valueView.text = progress.toString()
                        if (fromUser && !updatingFromText) {
                            onChange(progress)
                        }
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                })
            }
            row.addView(nameView)
            row.addView(seek)
            row.addView(valueView)
            slidersCard.addView(row)
            return seek
        }
        dialogLayout.addView(slidersCard)

        lateinit var redSeek: SeekBar
        lateinit var greenSeek: SeekBar
        lateinit var blueSeek: SeekBar

        fun syncHexFromRgb() {
            val col = Color.rgb(red, green, blue)
            updatePreviewDot(col)
            updatingFromSliders = true
            hexInput.setText(String.format("#%06X", 0xFFFFFF and col))
            hexInput.setSelection(hexInput.text?.length ?: 0)
            updatingFromSliders = false
        }

        redSeek = buildChannelSlider("R", Color.parseColor("#EF4444"), red) { v ->
            red = v
            syncHexFromRgb()
        }
        greenSeek = buildChannelSlider("G", Color.parseColor("#22C55E"), green) { v ->
            green = v
            syncHexFromRgb()
        }
        blueSeek = buildChannelSlider("B", Color.parseColor("#3B82F6"), blue) { v ->
            blue = v
            syncHexFromRgb()
        }

        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingFromSliders) return
                val raw = s?.toString()?.trim().orEmpty()
                val normalized = if (raw.startsWith("#")) raw else "#$raw"
                if (normalized.length == 7 || normalized.length == 9) {
                    runCatching { Color.parseColor(normalized) }.getOrNull()?.let { parsed ->
                        updatingFromText = true
                        red = Color.red(parsed)
                        green = Color.green(parsed)
                        blue = Color.blue(parsed)
                        redSeek.progress = red
                        greenSeek.progress = green
                        blueSeek.progress = blue
                        updatePreviewDot(0xFF000000.toInt() or parsed)
                        updatingFromText = false
                    }
                }
            }
        })

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.custom_color_title))
            .setView(dialogLayout)
            .setPositiveButton(context.getString(R.string.custom_color_apply)) { _, _ ->
                val raw = hexInput.text?.toString()?.trim().orEmpty()
                val parsed = if (raw.isNotEmpty()) {
                    runCatching {
                        Color.parseColor(if (raw.startsWith("#")) raw else "#$raw")
                    }.getOrNull() ?: Color.rgb(red, green, blue)
                } else {
                    Color.rgb(red, green, blue)
                }
                DataStore.customThemeColor = 0xFF000000.toInt() or parsed
                applyTheme(Theme.CUSTOM)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog)
        }
        dialog.show()
    }

    private fun dp2px(dp: Float): Int = (dp * context.resources.displayMetrics.density).toInt()
}
