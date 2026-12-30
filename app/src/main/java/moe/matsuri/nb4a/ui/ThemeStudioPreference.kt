package moe.matsuri.nb4a.ui

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.settings.ExpressiveShape
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme

/**
 * Collapsible Material 3 Expressive appearance studio at the top of Appearance Settings:
 * - Box 1: Collapsible Live Interactive Preview (Turn 1/2/3 miniature mockup).
 * - Box 2: Collapsible Görünüm Modu (Pure AMOLED, AMOLED, Dark, Light, System) + Özel Temalar chips.
 */
class ThemeStudioPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.preference.R.attr.preferenceStyle,
) : Preference(context, attrs, defStyleAttr) {

    init {
        layoutResource = R.layout.layout_pref_theme_studio
        isSelectable = false
    }

    private data class ModeSpec(
        val nightMode: Int,
        val labelRes: Int,
        val winBg: Int,
        val boxBg: Int,
        val boxBg2: Int,
        val boxStroke: Int,
        val boxStrokeWidthDp: Float,
        val isSplit: Boolean = false,
    )

    private fun recreateHost() {
        notifyChanged()
        callChangeListener(DataStore.nightTheme)
        val host = context as? Activity ?: return
        host.window?.decorView?.post {
            if (!host.isFinishing && !host.isDestroyed) {
                io.nekohasekai.sagernet.utils.AppLocale.captureTransitionSnapshot(host)
                ActivityCompat.recreate(host)
            }
        }
    }

    private fun selectSurfaceMode(mode: Int) {
        HapticHelper.perform(context, kind = HapticHelper.HapticKind.SELECTION)
        DataStore.nightTheme = mode
        Theme.currentNightMode = mode
        DataStore.amoledTheme = (mode == Theme.NIGHT_PURE_AMOLED)

        val currentTheme = DataStore.appTheme
        val restoreSeedNeeded = currentTheme == Theme.BLACK ||
            (mode in setOf(Theme.NIGHT_DARK, Theme.NIGHT_AMOLED, Theme.NIGHT_PURE_AMOLED, Theme.NIGHT_SYSTEM) &&
                currentTheme in setOf(Theme.WHITE, Theme.LIGHT_GRAY))
        if (restoreSeedNeeded) {
            val restored = Theme.resolveSeedRestoreTheme()
            DataStore.appTheme = restored
            DataStore.useSystemTheme = (restored == Theme.MONET && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        }

        Theme.applyNightTheme()
        recreateHost()
    }

    private fun selectSpecialTheme(themeId: Int) {
        HapticHelper.perform(context, kind = HapticHelper.HapticKind.SELECTION)
        if (Theme.isColorfulSeed(DataStore.appTheme)) {
            Theme.rememberSeedTheme(DataStore.appTheme)
        }
        DataStore.appTheme = themeId
        DataStore.useSystemTheme = false
        when (themeId) {
            Theme.BLACK -> {
                if (DataStore.nightTheme !in setOf(Theme.NIGHT_AMOLED, Theme.NIGHT_PURE_AMOLED)) {
                    DataStore.nightTheme = Theme.NIGHT_PURE_AMOLED
                }
                DataStore.amoledTheme = (DataStore.nightTheme == Theme.NIGHT_PURE_AMOLED)
                Theme.currentNightMode = DataStore.nightTheme
            }
            Theme.WHITE, Theme.LIGHT_GRAY -> {
                DataStore.nightTheme = Theme.NIGHT_LIGHT
                DataStore.amoledTheme = false
                Theme.currentNightMode = Theme.NIGHT_LIGHT
            }
        }
        Theme.applyNightTheme()
        recreateHost()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val root = holder.itemView as? ViewGroup ?: return

        val activeTheme = Theme.activeThemeId()
        val seedColor = resolveEffectiveAccent(activeTheme)
        val isNight = Theme.usingNightMode(context)
        val isAmoled = Theme.isBlackTheme(context)
        val stateKey = "$activeTheme|${Theme.currentNightMode}|${DataStore.nightTheme}|$isNight|$isAmoled|${DataStore.liveBackground}|${DataStore.appearanceModeExpanded}|${DataStore.tintPreferenceIcons}|$seedColor"
        if (root.childCount > 0 && root.tag == stateKey) return
        root.tag = stateKey
        root.removeAllViews()
        val textPrimary = context.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = context.getColorAttr(android.R.attr.textColorSecondary)
        val activeLabel = resolveActiveModeBadgeText(activeTheme, isNight)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(0, dp2px(4), 0, dp2px(4))
        }
        root.addView(container)

        // Box 1: Always-open Live Preview Card (non-collapsible)
        val previewCanvas = buildLivePreviewCanvas(activeTheme, seedColor, isNight, activeLabel)
        container.addView(
            buildCollapsibleExpressiveBox(
                animRoot = container,
                iconRes = R.drawable.ic_baseline_contrast_24,
                iconShape = ExpressiveShape.SQUIRCLE,
                title = context.getString(R.string.theme_studio_preview),
                subtitle = activeLabel,
                expanded = true,
                collapsible = false,
                onToggle = {},
                isNight = isNight,
                isAmoled = isAmoled,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                seedColor = seedColor,
                bodyContent = previewCanvas,
                bottomMarginPx = dp2px(8),
            ),
        )

        // Box 2: Collapsible Surface Mode & Special Themes Card (collapsed by default)
        val modeAndSpecialBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(buildModeStrip(activeTheme, seedColor, textPrimary, textSecondary))
            addView(TextView(context).apply {
                text = context.getString(R.string.theme_studio_special)
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                letterSpacing = 0f
                setTextColor(textSecondary)
                setPadding(dp2px(2), dp2px(12), dp2px(2), dp2px(6))
            })
            addView(buildSpecialThemeRow(activeTheme, seedColor, textPrimary, isNight))
        }
        container.addView(
            buildCollapsibleExpressiveBox(
                animRoot = container,
                iconRes = R.drawable.ic_baseline_layers_24,
                iconShape = ExpressiveShape.SQUIRCLE,
                title = context.getString(R.string.theme_studio_mode),
                subtitle = activeLabel,
                expanded = DataStore.appearanceModeExpanded,
                collapsible = true,
                onToggle = {
                    DataStore.appearanceModeExpanded = it
                    root.tag = "$activeTheme|${Theme.currentNightMode}|${DataStore.nightTheme}|$isNight|$isAmoled|${DataStore.liveBackground}|$it|${DataStore.tintPreferenceIcons}|$seedColor"
                },
                isNight = isNight,
                isAmoled = isAmoled,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                seedColor = seedColor,
                bodyContent = modeAndSpecialBody,
                bottomMarginPx = 0,
            ),
        )
    }

    private fun resolveActiveModeBadgeText(activeTheme: Int, isNight: Boolean): String {
        val isPure = Theme.isPureAmoled(context)
        val isTinted = Theme.isTintedAmoled(context)
        val isWhite = Theme.isWhiteTheme(context)
        val isLightGray = Theme.isLightGrayTheme(context)
        return when {
            activeTheme == Theme.BLACK -> context.getString(R.string.theme_special_black)
            isWhite -> context.getString(R.string.theme_special_white)
            isLightGray -> context.getString(R.string.theme_special_light_gray)
            isPure -> context.getString(R.string.night_mode_pure_amoled)
            isTinted -> context.getString(R.string.night_mode_amoled)
            isNight -> context.getString(R.string.night_mode_dark)
            else -> context.getString(R.string.night_mode_light)
        }
    }

    private fun buildCollapsibleExpressiveBox(
        animRoot: ViewGroup,
        iconRes: Int,
        iconShape: ExpressiveShape,
        title: String,
        subtitle: String,
        expanded: Boolean,
        collapsible: Boolean,
        onToggle: (Boolean) -> Unit,
        isNight: Boolean,
        isAmoled: Boolean,
        textPrimary: Int,
        textSecondary: Int,
        seedColor: Int,
        bodyContent: View,
        bottomMarginPx: Int,
    ): LinearLayout {
        val isAmoledBorder = Theme.isAnyAmoled(context) || Theme.isMonochromeBlack(context)
        val cardBg = Theme.resolveCardBackground(context)
        val cardStrokeCol = Theme.resolveCardStrokeColor(context, selected = false)
        val cardStrokePx = Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = bottomMarginPx
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(20).toFloat()
                setColor(cardBg)
                if (isAmoledBorder) {
                    setStroke(cardStrokePx, cardStrokeCol)
                }
            }
            clipToOutline = true
        }

        val isExpandedState = if (collapsible) expanded else true
        val bodyWrap = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(dp2px(14), 0, dp2px(14), dp2px(14))
            visibility = if (isExpandedState) View.VISIBLE else View.GONE
            addView(bodyContent)
        }

        val chevron = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp2px(18), dp2px(18), Gravity.CENTER)
        }

        fun updateChevron(isExpanded: Boolean) {
            val resId = if (isExpanded) R.drawable.ic_baseline_expand_less_24 else R.drawable.ic_baseline_expand_more_24
            val d = ResourcesCompat.getDrawable(context.resources, resId, null)?.mutate()
            if (d != null) {
                DrawableCompat.setTint(d, textSecondary)
                chevron.setImageDrawable(d)
            }
        }
        if (collapsible) updateChevron(isExpandedState)

        var currentExpanded = isExpandedState
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp2px(58)
            setPadding(dp2px(16), dp2px(12), dp2px(14), dp2px(12))
            if (collapsible) {
                isClickable = true
                isFocusable = true
                val mask = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(20).toFloat()
                    setColor(Color.WHITE)
                }
                background = RippleDrawable(
                    ColorStateList.valueOf(ColorUtils.setAlphaComponent(seedColor, if (isNight) 38 else 24)),
                    null,
                    mask,
                )
                setOnClickListener {
                    HapticHelper.perform(context, this, HapticHelper.HapticKind.TAP)
                    currentExpanded = !currentExpanded
                    onToggle(currentExpanded)
                    updateChevron(currentExpanded)
                    TransitionManager.endTransitions(animRoot)
                    if (animRoot.isAttachedToWindow && animRoot.isLaidOut) {
                        TransitionManager.beginDelayedTransition(
                            animRoot,
                            AutoTransition().apply { duration = 150L },
                        )
                    }
                    bodyWrap.visibility = if (currentExpanded) View.VISIBLE else View.GONE
                }
            }
        }

        val (badgeContainer, badgeIconCol) = ExpressiveSettingsHelper.resolveBadgeColors(context, isNight, isAmoled)
        val rawIcon = ResourcesCompat.getDrawable(context.resources, iconRes, null)
        if (rawIcon != null) {
            val badgeDrawable = ExpressiveSettingsHelper.createMaskedIcon(
                context = context,
                originalDrawable = rawIcon,
                containerColor = badgeContainer,
                iconColor = badgeIconCol,
                sizeDp = 40,
                iconSizeDp = 20,
                shape = iconShape,
            )
            header.addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(40), dp2px(40)).apply {
                    marginEnd = dp2px(14)
                }
                setImageDrawable(badgeDrawable)
            })
        }

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp2px(8)
            }
        }
        titleCol.addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            setTextColor(textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        titleCol.addView(TextView(context).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            letterSpacing = 0f
            setTextColor(textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        header.addView(titleCol)

        if (collapsible) {
            val chevronPill = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(30), dp2px(30))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Theme.resolveNestedBoxBackground(context))
                    if (isAmoledBorder) {
                        setStroke(cardStrokePx, cardStrokeCol)
                    }
                }
                addView(chevron)
            }
            header.addView(chevronPill)
        }

        card.addView(header)
        card.addView(bodyWrap)
        return card
    }

    private fun resolveEffectiveAccent(activeTheme: Int): Int {
        return when (activeTheme) {
            Theme.BLACK -> Color.WHITE
            Theme.WHITE -> Color.parseColor("#2563EB")
            Theme.LIGHT_GRAY -> Color.parseColor("#475569")
            else -> Theme.getSeedPrimaryColor(context)
        }
    }

    private fun buildLivePreviewCanvas(
        activeTheme: Int,
        seedColor: Int,
        isNight: Boolean,
        modeBadgeText: String,
    ): View {
        val isMonoBlack = Theme.isMonochromeBlack(context)
        val isPure = Theme.isPureAmoled(context)
        val isTinted = Theme.isTintedAmoled(context)
        val isWhite = Theme.isWhiteTheme(context)
        val isLightGray = Theme.isLightGrayTheme(context)

        val canvasBg = when {
            isMonoBlack || isPure || isTinted -> Color.BLACK
            isWhite -> Color.parseColor("#FFFFFF")
            isLightGray -> Color.parseColor("#F5F5F7")
            else -> context.getColorAttr(android.R.attr.colorBackground).takeIf { it != 0 }
                ?: if (isNight) 0xFF121413.toInt() else 0xFFF4F6F5.toInt()
        }
        val boxBg = Theme.resolveCardBackground(context)
        val nestedBg = Theme.resolveNestedBoxBackground(context)
        val boxStrokeCol = Theme.resolveCardStrokeColor(context, selected = false)
        val selectedStrokeCol = Theme.resolveCardStrokeColor(context, selected = true)
        val thinStrokePx = Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)
        val selectedStrokePx = Theme.resolveCardStrokeWidthPx(context, selected = true).toInt().coerceAtLeast(1)

        val onCanvasText = if (ColorUtils.calculateLuminance(canvasBg) > 0.45) {
            Color.parseColor("#111827")
        } else {
            Color.WHITE
        }
        val mutedLine = ColorUtils.setAlphaComponent(onCanvasText, if (ColorUtils.calculateLuminance(canvasBg) > 0.45) 38 else 46)

        val outerCard = MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            radius = dp2px(16).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(canvasBg)
            strokeWidth = thinStrokePx
            strokeColor = if (isPure) selectedStrokeCol else boxStrokeCol
        }

        val outerStack = FrameLayout(context)
        val liveBg = io.nekohasekai.sagernet.widget.LiveBackgroundView(context).apply {
            setStyle(DataStore.liveBackground)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(12), dp2px(11), dp2px(12), dp2px(11))
        }
        outerStack.addView(liveBg)
        outerStack.addView(inner)
        outerCard.addView(outerStack)

        // Top header bar inside mockup
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp2px(2), 0, dp2px(2), dp2px(9))
        }
        topBar.addView(TextView(context).apply {
            text = context.getString(R.string.app_name)
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            setTextColor(onCanvasText)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val badgeBg = if (isMonoBlack) {
            ColorUtils.setAlphaComponent(Color.WHITE, 28)
        } else {
            ColorUtils.setAlphaComponent(seedColor, if (ColorUtils.calculateLuminance(canvasBg) > 0.45) 32 else 45)
        }
        val badgeTextColor = if (isMonoBlack) Color.WHITE else seedColor
        topBar.addView(TextView(context).apply {
            text = modeBadgeText
            textSize = 10.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0f
            setTextColor(badgeTextColor)
            setPadding(dp2px(9), dp2px(3), dp2px(9), dp2px(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(99).toFloat()
                setColor(badgeBg)
                setStroke(thinStrokePx, ColorUtils.setAlphaComponent(badgeTextColor, 110))
            }
        })
        inner.addView(topBar)

        // Two miniature profile/box cards side-by-side in preview
        val cardsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        cardsRow.addView(buildMockupProfileCard(
            bgColor = if (isPure) ColorUtils.blendARGB(Color.BLACK, seedColor, 0.07f) else nestedBg,
            cardStrokeColor = selectedStrokeCol,
            strokePx = selectedStrokePx,
            accentColor = seedColor,
            lineColor = mutedLine,
            selected = true,
            marginEndPx = dp2px(8),
        ))

        cardsRow.addView(buildMockupProfileCard(
            bgColor = boxBg,
            cardStrokeColor = boxStrokeCol,
            strokePx = thinStrokePx,
            accentColor = seedColor,
            lineColor = mutedLine,
            selected = false,
            marginEndPx = 0,
        ))
        inner.addView(cardsRow)

        // Bottom StatsBar + FAB mockup row
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp2px(9), 0, 0)
        }
        val statsPillBg = when {
            isMonoBlack || isPure -> Color.BLACK
            isTinted -> boxBg
            !isNight && !isWhite && !isLightGray -> seedColor
            else -> boxBg
        }
        val statsTextCol = if (ColorUtils.calculateLuminance(statsPillBg) > 0.45) Color.parseColor("#1E293B") else Color.WHITE
        val statsPill = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp2px(28), 1f).apply {
                marginEnd = dp2px(10)
            }
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp2px(10), 0, dp2px(10), 0)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(14).toFloat()
                setColor(statsPillBg)
                if (isMonoBlack || isPure || isTinted) {
                    setStroke(thinStrokePx, boxStrokeCol)
                }
            }
            addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(7), dp2px(7)).apply { marginEnd = dp2px(7) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (statsPillBg == seedColor) Color.WHITE else seedColor)
                }
            })
            addView(TextView(context).apply {
                text = "↑ 1.8 MB/s  •  ↓ 24.6 MB/s"
                textSize = 10.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(statsTextCol)
            })
        }
        bottomRow.addView(statsPill)

        val fabBg = when {
            isMonoBlack -> Color.parseColor("#242424")
            isWhite || isLightGray -> Color.parseColor("#1F2937")
            ColorUtils.calculateLuminance(seedColor) > 0.85 -> Color.parseColor("#242424")
            else -> seedColor
        }
        val fabCard = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(30), dp2px(30))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fabBg)
            }
            val iconCol = if (ColorUtils.calculateLuminance(fabBg) > 0.45) Color.BLACK else Color.WHITE
            addView(ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(dp2px(15), dp2px(15), Gravity.CENTER)
                val d = ResourcesCompat.getDrawable(context.resources, R.drawable.ic_service_connected, null)?.mutate()
                if (d != null) {
                    DrawableCompat.setTint(d, iconCol)
                    setImageDrawable(d)
                }
            })
        }
        bottomRow.addView(fabCard)
        inner.addView(bottomRow)

        return outerCard
    }

    private fun buildMockupProfileCard(
        bgColor: Int,
        cardStrokeColor: Int,
        strokePx: Int,
        accentColor: Int,
        lineColor: Int,
        selected: Boolean,
        marginEndPx: Int,
    ): MaterialCardView {
        val isDark = ColorUtils.calculateLuminance(bgColor) < 0.45
        val primaryBarCol = ColorUtils.setAlphaComponent(if (isDark) Color.WHITE else Color.BLACK, if (selected) 215 else 155)
        return MaterialCardView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = marginEndPx
            }
            radius = dp2px(12).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(bgColor)
            strokeColor = cardStrokeColor
            strokeWidth = strokePx

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp2px(8), dp2px(8), dp2px(8), dp2px(8))
            }
            if (selected) {
                row.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp2px(3.5f), dp2px(26)).apply {
                        marginEnd = dp2px(7)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp2px(4).toFloat()
                        setColor(accentColor)
                    }
                })
            }
            val lines = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            lines.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(56), dp2px(7)).apply {
                    bottomMargin = dp2px(5)
                }
                background = GradientDrawable().apply {
                    cornerRadius = dp2px(4).toFloat()
                    setColor(primaryBarCol)
                }
            })
            lines.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(38), dp2px(5))
                background = GradientDrawable().apply {
                    cornerRadius = dp2px(4).toFloat()
                    setColor(lineColor)
                }
            })
            row.addView(lines)

            row.addView(TextView(context).apply {
                text = if (selected) "38 ms" else "64 ms"
                textSize = 9.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (selected) accentColor else ColorUtils.setAlphaComponent(primaryBarCol, 150))
            })
            addView(row)
        }
    }

    private fun buildModeStrip(
        activeTheme: Int,
        seedColor: Int,
        textPrimary: Int,
        textSecondary: Int,
    ): View {
        val seedForSample = if (activeTheme in setOf(Theme.BLACK, Theme.WHITE, Theme.LIGHT_GRAY)) {
            Color.parseColor("#00B96B")
        } else {
            seedColor
        }
        val tintedCardSample = ColorUtils.blendARGB(Color.BLACK, seedForSample, 0.16f)
        val tintedInnerSample = ColorUtils.blendARGB(Color.BLACK, seedForSample, 0.28f)
        val activeNight = if (Theme.currentNightMode != -1) Theme.currentNightMode else DataStore.nightTheme
        val isSpecialLight = activeTheme in setOf(Theme.WHITE, Theme.LIGHT_GRAY)
        val isSpecialBlack = activeTheme == Theme.BLACK

        val modes = listOf(
            ModeSpec(
                nightMode = Theme.NIGHT_PURE_AMOLED,
                labelRes = R.string.night_mode_pure_amoled,
                winBg = Color.BLACK,
                boxBg = Color.BLACK,
                boxBg2 = ColorUtils.blendARGB(Color.BLACK, seedForSample, 0.08f),
                boxStroke = ColorUtils.setAlphaComponent(seedForSample, 190),
                boxStrokeWidthDp = 0.6f,
            ),
            ModeSpec(
                nightMode = Theme.NIGHT_AMOLED,
                labelRes = R.string.night_mode_amoled,
                winBg = Color.BLACK,
                boxBg = tintedCardSample,
                boxBg2 = tintedInnerSample,
                boxStroke = Color.parseColor("#29FFFFFF"),
                boxStrokeWidthDp = 0.5f,
            ),
            ModeSpec(
                nightMode = Theme.NIGHT_DARK,
                labelRes = R.string.night_mode_dark,
                winBg = Color.parseColor("#141619"),
                boxBg = Color.parseColor("#23272C"),
                boxBg2 = Color.parseColor("#2D3238"),
                boxStroke = Color.parseColor("#26FFFFFF"),
                boxStrokeWidthDp = 0.5f,
            ),
            ModeSpec(
                nightMode = Theme.NIGHT_LIGHT,
                labelRes = R.string.night_mode_light,
                winBg = Color.parseColor("#F1F5F9"),
                boxBg = Color.WHITE,
                boxBg2 = Color.parseColor("#E2E8F0"),
                boxStroke = Color.parseColor("#22000000"),
                boxStrokeWidthDp = 0.5f,
            ),
            ModeSpec(
                nightMode = Theme.NIGHT_SYSTEM,
                labelRes = R.string.theme_mode_system,
                winBg = Color.parseColor("#141619"),
                boxBg = Color.parseColor("#24282D"),
                boxBg2 = Color.WHITE,
                boxStroke = Color.parseColor("#2E888888"),
                boxStrokeWidthDp = 0.5f,
                isSplit = true,
            ),
        )

        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val strip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp2px(1), dp2px(2), dp2px(1), dp2px(2))
        }
        scroll.addView(strip)

        val ringAccent = if (isSpecialBlack) Color.WHITE else if (isSpecialLight) Color.parseColor("#1F2937") else seedColor
        for (spec in modes) {
            val isSelected = !isSpecialBlack && !isSpecialLight && activeNight == spec.nightMode
            val cardBg = if (isSelected) {
                ColorUtils.setAlphaComponent(ringAccent, 24)
            } else {
                Theme.resolveNestedBoxBackground(context)
            }
            val strokeCol = if (isSelected) ringAccent else Theme.resolveCardStrokeColor(context, selected = false)
            val strokePx = if (isSelected) dp2px(1.5f) else Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(dp2px(90), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp2px(8)
                }
                setPadding(dp2px(7), dp2px(7), dp2px(7), dp2px(8))
                isClickable = true
                isFocusable = true
                val bgShape = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(15).toFloat()
                    setColor(cardBg)
                    setStroke(strokePx, strokeCol)
                }
                val mask = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(15).toFloat()
                    setColor(Color.WHITE)
                }
                background = RippleDrawable(
                    ColorStateList.valueOf(ColorUtils.setAlphaComponent(ringAccent, 38)),
                    bgShape,
                    mask,
                )
                setOnClickListener { selectSurfaceMode(spec.nightMode) }
            }

            // Miniature phone-canvas thumbnail inside mode card
            val thumb = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp2px(50),
                ).apply { bottomMargin = dp2px(6) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(10).toFloat()
                    setColor(spec.winBg)
                    setStroke(dp2px(0.5f).coerceAtLeast(1), Color.parseColor("#24888888"))
                }
                clipToOutline = true
            }

            if (spec.isSplit) {
                val halves = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                }
                halves.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    setBackgroundColor(Color.parseColor("#F1F5F9"))
                })
                halves.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    setBackgroundColor(Color.parseColor("#141619"))
                })
                thumb.addView(halves)
            }

            val miniBoxes = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
                setPadding(dp2px(6), dp2px(6), dp2px(6), dp2px(6))
            }
            val miniStrokePx = (spec.boxStrokeWidthDp * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
            miniBoxes.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp2px(16),
                ).apply { bottomMargin = dp2px(4) }
                background = GradientDrawable().apply {
                    cornerRadius = dp2px(5).toFloat()
                    setColor(spec.boxBg)
                    setStroke(miniStrokePx, spec.boxStroke)
                }
            })
            miniBoxes.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp2px(14),
                )
                background = GradientDrawable().apply {
                    cornerRadius = dp2px(5).toFloat()
                    setColor(spec.boxBg2)
                    setStroke(miniStrokePx, spec.boxStroke)
                }
            })
            thumb.addView(miniBoxes)

            thumb.addView(View(context).apply {
                layoutParams = FrameLayout.LayoutParams(dp2px(9), dp2px(9), Gravity.BOTTOM or Gravity.END).apply {
                    setMargins(0, 0, dp2px(5), dp2px(5))
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(seedForSample)
                }
            })
            card.addView(thumb)

            card.addView(TextView(context).apply {
                text = context.getString(spec.labelRes)
                textSize = 11.5f
                minLines = 2
                gravity = Gravity.CENTER
                typeface = Typeface.create(if (isSelected) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                letterSpacing = 0f
                setTextColor(if (isSelected) textPrimary else textSecondary)
            })

            strip.addView(card)
        }
        return scroll
    }

    private fun buildSpecialThemeRow(
        activeTheme: Int,
        seedColor: Int,
        textPrimary: Int,
        isNight: Boolean,
    ): LinearLayout {
        data class SpecialSpec(
            val themeId: Int,
            val label: String,
            val dotColor: Int,
            val dotBorder: Int,
        )

        val specials = listOf(
            SpecialSpec(Theme.BLACK, context.getString(R.string.theme_special_black), Color.BLACK, Color.parseColor("#64748B")),
            SpecialSpec(Theme.WHITE, context.getString(R.string.theme_special_white), Color.WHITE, Color.parseColor("#CBD5E1")),
            SpecialSpec(Theme.LIGHT_GRAY, context.getString(R.string.theme_special_light_gray), Color.parseColor("#E5E7EB"), Color.parseColor("#94A3B8")),
        )

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val activeRing = when {
            activeTheme == Theme.BLACK -> Color.WHITE
            activeTheme in setOf(Theme.WHITE, Theme.LIGHT_GRAY) -> Color.parseColor("#1F2937")
            else -> seedColor
        }
        val unselectedChipBg = Theme.resolveNestedBoxBackground(context)
        val unselectedStroke = Theme.resolveCardStrokeColor(context, selected = false)
        val thinStrokePx = Theme.resolveCardStrokeWidthPx(context, selected = false).toInt().coerceAtLeast(1)

        specials.forEachIndexed { idx, spec ->
            val selected = activeTheme == spec.themeId &&
                (spec.themeId == Theme.BLACK || !isNight)
            val chipBg = if (selected) {
                ColorUtils.setAlphaComponent(activeRing, if (isNight) 32 else 20)
            } else {
                unselectedChipBg
            }
            val chipStroke = if (selected) activeRing else unselectedStroke
            val chipStrokePx = if (selected) dp2px(1.4f) else thinStrokePx

            // Use LinearLayout + GradientDrawable + RippleDrawable directly so borders NEVER get overwritten!
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < specials.lastIndex) marginEnd = dp2px(8)
                }
                setPadding(dp2px(8), dp2px(10), dp2px(8), dp2px(10))
                isClickable = true
                isFocusable = true
                val bgShape = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(14).toFloat()
                    setColor(chipBg)
                    setStroke(chipStrokePx, chipStroke)
                }
                val mask = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(14).toFloat()
                    setColor(Color.WHITE)
                }
                background = RippleDrawable(
                    ColorStateList.valueOf(ColorUtils.setAlphaComponent(activeRing, 38)),
                    bgShape,
                    mask,
                )
                setOnClickListener { selectSpecialTheme(spec.themeId) }
            }

            chip.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(15), dp2px(15)).apply { marginEnd = dp2px(7) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(spec.dotColor)
                    setStroke(dp2px(1), spec.dotBorder)
                }
            })
            chip.addView(TextView(context).apply {
                text = spec.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                typeface = Typeface.create(if (selected) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
                letterSpacing = 0f
                setTextColor(textPrimary)
            })
            row.addView(chip)
        }
        return row
    }

    private fun dp2px(dp: Float): Int = (dp * context.resources.displayMetrics.density).toInt()
}
