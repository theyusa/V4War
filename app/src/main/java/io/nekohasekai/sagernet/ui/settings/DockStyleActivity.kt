package io.nekohasekai.sagernet.ui.settings

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.radiobutton.MaterialRadioButton
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.bg.BaseService.State
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.DockToolbarBinding
import io.nekohasekai.sagernet.ktx.dp2px as dp
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.DockController
import io.nekohasekai.sagernet.widget.DockStyle
import io.nekohasekai.sagernet.widget.applyInsetPadding

class DockStyleActivity : ThemedActivity() {
    private val cards = mutableMapOf<DockStyle, Pair<MaterialCardView, MaterialRadioButton>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layoutInflater.inflate(R.layout.layout_appbar, root, true)
        val scroll = NestedScrollView(this).apply {
            clipToPadding = false
            applyInsetPadding(bottom = true, horizontal = true)
        }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(24))
        }
        scroll.addView(content, MATCH_PARENT, WRAP_CONTENT)
        content.addView(TextView(this).apply {
            setText(R.string.dock_hint)
            textSize = 13f
            setPadding(dp(8), dp(2), dp(8), dp(12))
        })
        DockStyle.entries.forEach { style ->
            content.addView(card(style), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }
        highlight(DockStyle.saved())
        setContentView(root)
        ExpressiveSettingsHelper.attachActivityFloatingHeader(this, root, getString(R.string.dock_style))
    }

    private fun card(style: DockStyle): MaterialCardView {
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(Theme.resolveCardBackground(context))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), 0, dp(8), dp(12))
        }
        card.addView(column, MATCH_PARENT, WRAP_CONTENT)
        val choice = MaterialRadioButton(this).apply {
            setText(style.title)
            minHeight = dp(42)
            textSize = 14f
            setPaddingRelative(dp(6), 0, dp(4), 0)
        }
        cards[style] = card to choice
        column.addView(choice, MATCH_PARENT, WRAP_CONTENT)
        card.setOnClickListener {
            HapticHelper.perform(this, card, HapticHelper.HapticKind.SELECTION)
            DataStore.dockStyle = style.id
            highlight(style)
        }
        choice.setOnClickListener { card.performClick() }

        // Previews own their state. Never call a service or a navigation handler here.
        val preview = DockToolbarBinding.inflate(layoutInflater, column, false)
        // The scroll container already handles system bars for all preview cards.
        ViewCompat.setOnApplyWindowInsetsListener(preview.root) { _, insets -> insets }
        preview.root.isSaveFromParentEnabled = false
        column.addView(preview.root, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        val dock = DockController(preview, style)
        dock.tabs.forEachIndexed { index, tab -> tab.setHapticClickListener(HapticHelper.HapticKind.SELECTION) { dock.select(index) } }
        var state = State.Idle
        preview.fab.changeState(state, state, false)
        preview.fab.setHapticClickListener(HapticHelper.HapticKind.HEAVY) {
            val previous = state
            state = if (state == State.Connected) State.Idle else State.Connected
            preview.fab.changeState(state, previous, true)
            dock.connection(state, true)
        }
        return card
    }

    private fun highlight(selected: DockStyle) {
        cards.forEach { (style, pair) ->
            val (card, choice) = pair
            val active = style == selected
            choice.isChecked = active
            card.strokeColor = Theme.resolveCardStrokeColor(this, active)
            card.strokeWidth = Theme.resolveCardStrokeWidthPx(this, active).toInt()
        }
    }
}
