package io.nekohasekai.sagernet.ui.settings

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.LiveBackgroundView
import io.nekohasekai.sagernet.widget.applyInsetPadding

/**
 * Interactive Material 3 Expressive picker for live animated app backgrounds with real-time per-card previews.
 */
class BackgroundAnimationActivity : ThemedActivity() {

    private lateinit var previewBg: LiveBackgroundView
    private lateinit var previewTitle: TextView
    private lateinit var cardNone: MaterialCardView
    private lateinit var cardRandom: MaterialCardView
    private lateinit var cardRandomOnLaunch: MaterialCardView
    private val previews = mutableListOf<LiveBackgroundView>()
    private val styleCards = mutableMapOf<Int, Pair<MaterialCardView, ImageView>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
            )
        }
        val appbar = layoutInflater.inflate(R.layout.layout_appbar, root, false)
        root.addView(appbar)

        val scroll = androidx.core.widget.NestedScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            clipToPadding = false
            applyInsetPadding(bottom = true, horizontal = true)
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(16), dp2px(8), dp2px(16), dp2px(24))
        }

        // Top Live Preview Card
        val previewCard = MaterialCardView(this).apply {
            radius = dp2px(22).toFloat()
            cardElevation = 0f
            strokeWidth = Theme.resolveCardStrokeWidthPx(this@BackgroundAnimationActivity, selected = false).toInt()
            strokeColor = Theme.resolveCardStrokeColor(this@BackgroundAnimationActivity, selected = false)
            setCardBackgroundColor(Theme.resolveCardBackground(this@BackgroundAnimationActivity))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        val previewStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val previewCanvasWrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp2px(140),
            )
        }
        previewBg = LiveBackgroundView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        previewCanvasWrap.addView(previewBg)

        val previewCaption = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(16), dp2px(12), dp2px(16), dp2px(14))
        }
        previewTitle = TextView(this).apply {
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(MaterialColors.getColor(this, android.R.attr.textColorPrimary, 0))
        }
        val previewSub = TextView(this).apply {
            textSize = 12.5f
            setText(R.string.live_background_preview_sub)
            setTextColor(MaterialColors.getColor(this, android.R.attr.textColorSecondary, 0))
        }
        previewCaption.addView(previewTitle)
        previewCaption.addView(previewSub)
        previewStack.addView(previewCanvasWrap)
        previewStack.addView(previewCaption)
        previewCard.addView(previewStack)
        content.addView(previewCard)

        // None & Random Quick Actions
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp2px(12) }
        }
        cardNone = buildQuickActionCard(R.drawable.ic_baseline_visibility_off_24, R.string.live_background_off) {
            selectStyle(LiveBackgroundView.STYLE_OFF)
        }
        cardRandom = buildQuickActionCard(R.drawable.ic_baseline_shuffle_24, R.string.live_background_random) {
            val others = LiveBackgroundView.ALL_STYLES.map { it.id }.filter { it != DataStore.liveBackground }
            selectStyle(others.randomOrNull() ?: LiveBackgroundView.STYLE_WIREFRAME)
        }
        cardRandomOnLaunch = buildQuickActionCard(R.drawable.ic_baseline_refresh_24, R.string.live_bg_motion_random) {
            selectStyle(LiveBackgroundView.STYLE_MOTION_RANDOM)
        }
        quickRow.addView(
            cardNone,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp2px(4) },
        )
        quickRow.addView(
            cardRandom,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp2px(4)
                marginEnd = dp2px(4)
            },
        )
        quickRow.addView(
            cardRandomOnLaunch,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp2px(4) },
        )
        content.addView(quickRow)

        // Categorized 2-Column Live Preview Grid
        val accentColor = ExpressiveSettingsHelper.resolveAccentColor(this)
        for (category in LiveBackgroundView.Category.entries) {
            val header = TextView(this).apply {
                setText(category.titleRes)
                textSize = 13.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(accentColor)
                setPadding(dp2px(4), dp2px(18), dp2px(4), dp2px(8))
            }
            content.addView(header)

            val grid = GridLayout(this).apply {
                columnCount = 2
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            val items = LiveBackgroundView.ALL_STYLES.filter { it.category == category }
            items.forEachIndexed { idx, spec ->
                val card = buildStylePreviewCard(spec)
                val params = GridLayout.LayoutParams().apply {
                    width = 0
                    height = dp2px(128)
                    columnSpec = GridLayout.spec(idx % 2, 1f)
                    rowSpec = GridLayout.spec(idx / 2)
                    setMargins(
                        if (idx % 2 == 0) 0 else dp2px(5),
                        dp2px(5),
                        if (idx % 2 == 1) 0 else dp2px(5),
                        dp2px(5),
                    )
                }
                grid.addView(card, params)
            }
            content.addView(grid)
        }

        previews.add(previewBg)
        val visibleRect = android.graphics.Rect()
        fun updatePreviews() {
            for (preview in previews) {
                preview.setInViewport(preview.getLocalVisibleRect(visibleRect))
            }
        }
        scroll.setOnScrollChangeListener(androidx.core.widget.NestedScrollView.OnScrollChangeListener { _, _, _, _, _ ->
            updatePreviews()
        })
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updatePreviews() }
        scroll.addView(content)
        root.addView(scroll)
        setContentView(root)

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            root,
            getString(R.string.live_background),
        )
        syncSelectionUi(DataStore.liveBackground)
    }

    private fun buildQuickActionCard(iconRes: Int, titleRes: Int, onClick: () -> Unit): MaterialCardView {
        val card = MaterialCardView(this).apply {
            radius = dp2px(18).toFloat()
            cardElevation = 0f
            isClickable = true
            isFocusable = true
            setCardBackgroundColor(Theme.resolveCardBackground(this@BackgroundAnimationActivity))
            setOnClickListener {
                HapticHelper.perform(this@BackgroundAnimationActivity, it, HapticHelper.HapticKind.SELECTION)
                onClick()
            }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp2px(12), dp2px(14), dp2px(12), dp2px(14))
        }
        val icon = ImageView(this).apply {
            setImageResource(iconRes)
            imageTintList = android.content.res.ColorStateList.valueOf(
                ExpressiveSettingsHelper.resolveAccentColor(this@BackgroundAnimationActivity),
            )
            layoutParams = LinearLayout.LayoutParams(dp2px(22), dp2px(22))
        }
        val label = TextView(this).apply {
            setText(titleRes)
            textSize = 12.5f
            gravity = Gravity.CENTER
            setPadding(0, dp2px(6), 0, 0)
            setTextColor(MaterialColors.getColor(this, android.R.attr.textColorPrimary, 0))
        }
        box.addView(icon)
        box.addView(label)
        card.addView(box)
        return card
    }

    private fun buildStylePreviewCard(spec: LiveBackgroundView.StyleSpec): MaterialCardView {
        val card = MaterialCardView(this).apply {
            radius = dp2px(18).toFloat()
            cardElevation = 0f
            isClickable = true
            isFocusable = true
            setOnClickListener {
                HapticHelper.perform(this@BackgroundAnimationActivity, it, HapticHelper.HapticKind.SELECTION)
                selectStyle(spec.id)
            }
        }
        val frame = FrameLayout(this)
        val live = LiveBackgroundView(this).apply {
            previews.add(this)
            setStyle(spec.id)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        val check = ImageView(this).apply {
            setImageResource(R.drawable.ic_action_done)
            imageTintList = android.content.res.ColorStateList.valueOf(
                ExpressiveSettingsHelper.resolveAccentColor(this@BackgroundAnimationActivity),
            )
            val lp = FrameLayout.LayoutParams(dp2px(18), dp2px(18), Gravity.TOP or Gravity.END).apply {
                setMargins(dp2px(10), dp2px(10), dp2px(10), dp2px(10))
            }
            layoutParams = lp
            visibility = View.GONE
        }
        val label = TextView(this).apply {
            setText(spec.nameRes)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(MaterialColors.getColor(this, android.R.attr.textColorPrimary, 0))
            gravity = Gravity.CENTER
            val lp = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                bottomMargin = dp2px(10)
                marginStart = dp2px(8)
                marginEnd = dp2px(8)
            }
            layoutParams = lp
        }
        frame.addView(live)
        frame.addView(check)
        frame.addView(label)
        card.addView(frame)
        styleCards[spec.id] = card to check
        return card
    }

    private fun selectStyle(styleId: Int) {
        DataStore.liveBackground = styleId
        syncLiveBackground(styleId)
        syncSelectionUi(styleId)
    }

    private fun syncSelectionUi(selectedId: Int) {
        previewBg.setStyle(selectedId)
        val name = getString(LiveBackgroundView.nameResFor(selectedId))
        previewTitle.text = getString(R.string.live_background_preview_title, name)

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val baseBg = Theme.resolveCardBackground(this)
        val selectedBg = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(accent, 34), baseBg)
        val normalStroke = Theme.resolveCardStrokeColor(this, selected = false)
        val normalStrokeW = Theme.resolveCardStrokeWidthPx(this, selected = false).toInt()
        val selectedStrokeW = Theme.resolveCardStrokeWidthPx(this, selected = true).toInt()

        cardNone.setCardBackgroundColor(if (selectedId == LiveBackgroundView.STYLE_OFF) selectedBg else baseBg)
        cardNone.strokeColor = if (selectedId == LiveBackgroundView.STYLE_OFF) accent else normalStroke
        cardNone.strokeWidth = if (selectedId == LiveBackgroundView.STYLE_OFF) selectedStrokeW else normalStrokeW

        cardRandom.setCardBackgroundColor(baseBg)
        cardRandom.strokeColor = normalStroke
        cardRandom.strokeWidth = normalStrokeW

        val randomOnLaunchSelected = selectedId == LiveBackgroundView.STYLE_MOTION_RANDOM
        cardRandomOnLaunch.setCardBackgroundColor(if (randomOnLaunchSelected) selectedBg else baseBg)
        cardRandomOnLaunch.strokeColor = if (randomOnLaunchSelected) accent else normalStroke
        cardRandomOnLaunch.strokeWidth = if (randomOnLaunchSelected) selectedStrokeW else normalStrokeW

        styleCards.forEach { (id, pair) ->
            val (card, check) = pair
            val isSelected = id == selectedId
            card.setCardBackgroundColor(if (isSelected) selectedBg else baseBg)
            card.strokeColor = if (isSelected) accent else normalStroke
            card.strokeWidth = if (isSelected) selectedStrokeW else normalStrokeW
            check.visibility = if (isSelected) View.VISIBLE else View.GONE
        }
    }
}
