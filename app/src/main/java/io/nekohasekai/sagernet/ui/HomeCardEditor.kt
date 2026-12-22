package io.nekohasekai.sagernet.ui

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.graphics.ColorUtils
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.CheckedTextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import com.google.android.material.bottomsheet.BottomSheetBehavior
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.utils.HapticHelper.HapticKind
import io.nekohasekai.sagernet.ktx.animationsEnabled
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.Theme

internal class HomeCardEditor(
    private val container: LinearLayout,
    private val launchTool: (View, Class<*>) -> Unit,
    private val onEditingChanged: (Boolean) -> Unit,
) {
    private val context = container.context
    private data class Card(val key: String, val view: View, val label: Int, val initialWidth: Int, val icon: Int)
    private fun card(key: String, id: Int, label: Int, icon: Int, initialWidth: Int = 2) =
        Card(key, container.findViewById(id), label, initialWidth, icon)

    private val defaults = listOf(
        card("speed", R.id.home_card_network_speed, R.string.home_network_speed, R.drawable.ic_baseline_speed_24, 6),
        card("cpu", R.id.home_card_cpu_chart, R.string.live_graph_cpu, R.drawable.baseline_developer_board_24),
        card("ram", R.id.home_card_ram_chart, R.string.live_graph_ram, R.drawable.ic_device_data_usage),
        card("connections", R.id.home_card_conn_chart, R.string.live_graph_connections, R.drawable.ic_baseline_compare_arrows_24),
        card("usage", R.id.home_card_traffic_usage, R.string.tools_traffic_usage, R.drawable.ic_baseline_multiline_chart_24, 4),
        card("network", R.id.home_card_network_egress, R.string.home_network, R.drawable.ic_test_ip_24, 2),
        card("status", R.id.home_card_status_banner, R.string.connect, R.drawable.ic_power_settings_new_24, 6),
        card("smart", R.id.home_card_smart_connect, R.string.smart_connect_title, R.drawable.ic_baseline_alt_route_24),
        card("share", R.id.home_card_hotspot_share, R.string.lan_sharing, R.drawable.ic_social_share, 4),
        card("access", R.id.home_card_diag_connectivity, R.string.home_diag_conn_title, R.drawable.baseline_public_24, 4),
        card("stun", R.id.home_card_diag_stun, R.string.home_diag_stun_title, R.drawable.ic_baseline_nat_24),
        card("route", R.id.home_card_running_mode, R.string.menu_route, R.drawable.ic_maps_directions),
        card("apps", R.id.home_card_app_proxy, R.string.home_app_proxy_title, R.drawable.ic_navigation_apps),
        card("dns", R.id.home_card_diag_dns_leak, R.string.home_diag_dns_title, R.drawable.ic_action_dns),
    ) + HomeTool.entries.map { tool ->
        val tile = HomeToolCard(context, tool) { launchTool(it, tool.destination) }
        Card(tool.key, tile, tool.title, 3, tool.icon)
    }
    private val sizes = HomeCardSizes()

    private val accessibility = defaults.associate { it.key to it.view.importantForAccessibility }

    private fun settings() = HomeLayout.decode(DataStore.homeCardLayout, defaults.associate { it.key to it.initialWidth })

    private val scroll = container.parent as NestedScrollView
    private fun scrollToCard(top: Int) {
        if (animationsEnabled()) scroll.smoothScrollTo(0, top) else scroll.scrollTo(0, top)
    }

    private val nestedScrolling = scroll.isNestedScrollingEnabled
    private val root = scroll.parent as LinearLayout
    private val accent = context.getColorAttr(android.R.attr.colorAccent)
    private val ink = context.getColorAttr(android.R.attr.textColorPrimary)
    private val draft = mutableListOf<HomeLayout.Tile>()
    private val frames = linkedMapOf<String, FrameLayout>()
    private val marker = GradientDrawable().apply {
        setColor(accent)
        cornerRadius = dp2px(2).toFloat()
    }
    private var dragX = 0f
    private var viewportY = 0f
    private var edgeStep = 0
    private val edgeScroll = object : Runnable {
        override fun run() {
            if (edgeStep == 0 || !back.isEnabled || !container.isAttachedToWindow) return
            val old = scroll.scrollY
            scroll.scrollBy(0, edgeStep)
            if (old != scroll.scrollY) {
                locateGap(dragX, viewportY + scroll.scrollY)
                scroll.postOnAnimation(this)
            }
        }
    }
    private var panel: BottomSheetDialog? = null
    private val controls = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp2px(12), 0, dp2px(12), dp2px(8))
    }
    val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = finish(false)
    }

    fun restore() {
        render(settings())
        container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { stopDrag(); panel?.dismiss() }
        })
    }

    private fun finish(save: Boolean) {
        if (save) DataStore.homeCardLayout = HomeLayout.encode(draft)
        stopDrag()
        back.isEnabled = false
        container.setOnDragListener(null)
        root.removeView(controls)
        render(settings())
        scroll.isNestedScrollingEnabled = nestedScrolling
        onEditingChanged(false)
    }

    private fun icon(icon: Int, label: String, action: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        contentDescription = label
        setColorFilter(ink)
        val value = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true)
        setBackgroundResource(value.resourceId)
        setHapticClickListener { action() }
    }

    fun show() {
        if (back.isEnabled) return
        back.isEnabled = true
        scroll.isNestedScrollingEnabled = false
        onEditingChanged(true)
        draft.clear()
        draft.addAll(settings())
        controls.removeAllViews()
        val actions = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val size = dp2px(48)
        actions.addView(icon(R.drawable.ic_navigation_close, context.getString(android.R.string.cancel)) {
            finish(false)
        }, size, size)
        actions.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.home_add_cards)
            setIconResource(R.drawable.ic_home_plus)
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            isAllCaps = false
            setHapticClickListener { chooseCards() }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp2px(8) })
        actions.addView(MaterialButton(context).apply {
            setText(R.string.save)
            isAllCaps = false
            setHapticClickListener { finish(true) }
        })
        controls.addView(actions)
        controls.addView(TextView(context).apply {
            setText(R.string.home_layout_hint)
            textSize = 13f
            setPadding(dp2px(6), 0, dp2px(6), 0)
        })
        root.addView(controls, root.indexOfChild(scroll), LinearLayout.LayoutParams(-1, -2))
        container.setOnDragListener { _, event -> drag(event) }
        render(draft)
    }

    private fun chooseCards() {
        val dialog = BottomSheetDialog(context)
        panel = dialog
        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(16), dp2px(12), dp2px(16), dp2px(8))
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bottom + dp2px(8))
                insets
            }
        }
        sheet.addView(View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp2px(2).toFloat()
                setColor(ColorUtils.setAlphaComponent(ink, 80))
            }
        }, LinearLayout.LayoutParams(dp2px(36), dp2px(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp2px(4)
        })
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(context).apply {
            textSize = 21f
            setTextColor(ink)
            setText(R.string.home_choose_cards)
            ViewCompat.setAccessibilityHeading(this, true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(icon(R.drawable.ic_navigation_close, context.getString(android.R.string.cancel)) {
            dialog.dismiss()
        }, dp2px(48), dp2px(48))
        sheet.addView(header)
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        sheet.addView(NestedScrollView(context).apply {
            addView(list)
            setPadding(0, 0, 0, dp2px(12))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        val choices = draft.filter { it.visible }.mapTo(mutableSetOf()) { it.key }
        val applyButton = MaterialButton(context).apply { isAllCaps = false }
        fun updateCount() {
            applyButton.text = context.getString(R.string.home_apply_count, choices.size - 1)
        }
        updateCount()
        val groups = listOf(
            R.string.home_live to listOf("speed", "usage", "network"),
            R.string.home_resources to listOf("cpu", "ram", "connections"),
            R.string.home_controls to listOf("route", "apps", "smart", "share"),
            R.string.home_tests to listOf("stun", "dns", "access"),
            R.string.menu_tools to HomeTool.entries.map { it.key },
        )
        val config = context.resources.configuration
        val columns = if (config.screenWidthDp / config.fontScale.coerceAtLeast(1f) >= 350) 2 else 1
        for ((section, keys) in groups) {
            val category = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(dp2px(5), dp2px(12), dp2px(5), dp2px(7))
            }
            category.addView(TextView(context).apply {
                setText(section)
                setTextColor(ink)
                textSize = 15f
                typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
                ViewCompat.setAccessibilityHeading(this, true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            val count = TextView(context).apply {
                textSize = 12f
                setTextColor(accent)
                fontFeatureSettings = "tnum"
            }
            fun updateSection() {
                count.text = keys.count { it in choices }.toString() + " / " + keys.size
            }
            updateSection()
            category.addView(count)
            list.addView(category)
            for (pair in keys.chunked(columns)) {
                val line = LinearLayout(context).apply { isBaselineAligned = false }
                for (key in pair) {
                    val card = defaults.first { it.key == key }
                    val option = CheckedTextView(context).apply {
                        setText(card.label)
                        textSize = 14f
                        gravity = Gravity.CENTER_VERTICAL
                        minHeight = dp2px(if (columns == 2) 62 else 52)
                        setPaddingRelative(dp2px(11), dp2px(9), dp2px(11), dp2px(9))
                        compoundDrawablePadding = dp2px(8)
                        isFocusable = true
                        fun symbol(id: Int, tint: Int, size: Int) = context.getDrawable(id)?.mutate()?.apply {
                            setTint(tint)
                            setBounds(0, 0, dp2px(size), dp2px(size))
                        }
                        fun showChoice() {
                            isChecked = key in choices
                            background = choiceBackground(isChecked)
                            setTextColor(ink)
                            typeface = android.graphics.Typeface.create(
                                if (isChecked) "sans-serif-medium" else "sans-serif", 0
                            )
                            val tint = if (isChecked) accent else ColorUtils.setAlphaComponent(ink, 184)
                            val state = if (isChecked) R.drawable.ic_baseline_check_circle_24 else R.drawable.ic_home_plus
                            setCompoundDrawablesRelative(symbol(card.icon, tint, 21), null, symbol(state, tint, 19), null)
                        }
                        showChoice()
                        setHapticClickListener(HapticKind.TOGGLE) {
                            if (!choices.add(key)) choices.remove(key)
                            showChoice()
                            updateSection()
                            updateCount()
                        }
                    }
                    line.addView(option, LinearLayout.LayoutParams(0, -1, 1f).apply {
                        if (line.childCount > 0) marginStart = dp2px(6)
                    })
                }
                list.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp2px(6) })
            }
        }
        val footer = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        footer.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.home_restore)
            isAllCaps = false
            setHapticClickListener {
                draft.clear()
                draft.addAll(HomeLayout.decode("", defaults.associate { it.key to it.initialWidth }))
                dialog.dismiss()
                render(draft)
                scroll.scrollTo(0, 0)
            }
        })
        applyButton.setHapticClickListener {
            val added = draft.firstOrNull { !it.visible && it.key in choices }
            draft.forEach { it.visible = it.key in choices }
            dialog.dismiss()
            render(draft)
            if (added != null) container.doOnPreDraw {
                val frame = frames[added.key] ?: return@doOnPreDraw
                scrollToCard((frame.parent as View).top)
            }
        }
        footer.addView(applyButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp2px(10) })
        sheet.addView(footer)
        dialog.setContentView(sheet)
        dialog.behavior.apply {
            maxHeight = (root.height * 0.9f).toInt()
            skipCollapsed = true
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.setOnDismissListener { panel = null }
        dialog.show()
    }

    private fun render(items: List<HomeLayout.Tile>) {
        val editing = back.isEnabled
        frames.clear()
        defaults.forEach { (it.view.parent as? ViewGroup)?.removeView(it.view) }
        container.removeAllViews()
        for (line in HomeLayout.rows(items)) {
            val row = LinearLayout(context).apply {
                isBaselineAligned = false
                weightSum = 6f
            }
            container.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                if (container.childCount > 0) topMargin = dp2px(if (editing) 2 else 8)
            })
            for (tile in line) {
                val card = defaults.first { it.key == tile.key }
                card.view.importantForAccessibility = if (editing) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    else accessibility.getValue(tile.key)
                if (card.view is HomeToolCard) card.view.resize(tile.width) else sizes.apply(tile, card.view)
                val view = if (editing) editable(tile, card) else card.view
                val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
                val height = if (tile.key == "status" && tile.width == 6) ViewGroup.LayoutParams.WRAP_CONTENT else {
                    val base = if (tile.width == 6) 152 else 116
                    dp2px(kotlin.math.ceil(base * scale).toInt()) + if (editing) dp2px(14) + dp2px(2) else 0
                }
                row.addView(view, LinearLayout.LayoutParams(0, height, tile.width.toFloat()).apply {
                    if (row.childCount > 0) marginStart = dp2px(6)
                })
            }
        }
    }

    private fun choiceBackground(selected: Boolean): RippleDrawable {
        val surface = Theme.resolveNestedBoxBackground(context)
        val shape = GradientDrawable().apply {
            cornerRadius = dp2px(16).toFloat()
            setColor(if (selected) ColorUtils.blendARGB(surface, accent, 0.17f) else surface)
            if (selected) setStroke(dp2px(1), ColorUtils.setAlphaComponent(accent, 135))
        }
        val ripple = android.content.res.ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 48))
        return RippleDrawable(ripple, shape, null)
    }

    private fun editable(tile: HomeLayout.Tile, card: Card): FrameLayout {
        val headerHeight = dp2px(14)
        // Only the header's hide button receives child touches. The frame handles
        // preview gestures without a match-parent layer affecting wrap-content height.
        val frame = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
                    card.view.measure(
                        MeasureSpec.makeMeasureSpec(card.view.measuredWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec((measuredHeight - headerHeight - dp2px(2)).coerceAtLeast(0), MeasureSpec.EXACTLY),
                    )
                }
            }

            override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
                event.actionMasked == MotionEvent.ACTION_DOWN &&
                    (tile.key == "status" || event.y > dp2px(32) ||
                        (if (layoutDirection == View.LAYOUT_DIRECTION_RTL) event.x else width - event.x) > dp2px(36))
        }
        frames[tile.key] = frame
        val title = context.getString(card.label)
        frame.addView(card.view, FrameLayout.LayoutParams(-1, -2).apply {
            setMargins(dp2px(2), headerHeight, dp2px(2), dp2px(2))
        })
        val hint = when {
            tile.width == 4 -> "⅔"
            tile.width == 2 -> "⅓"
            tile.width == 3 -> "½"
            else -> context.getString(R.string.home_full_width)
        }
        frame.apply {
            contentDescription = "$title · $hint"
            for ((step, label) in listOf(-1 to R.string.grp_move_up, 1 to R.string.grp_move_down)) {
                val visible = draft.filter { it.visible }
                val neighbor = visible.getOrNull(visible.indexOf(tile) + step) ?: continue
                androidx.core.view.ViewCompat.addAccessibilityAction(this, context.getString(label)) { _, _ ->
                    HomeLayout.move(draft, tile.key, neighbor.key)
                    render(draft)
                    true
                }
            }
            isFocusable = true
            setHapticClickListener(HapticKind.SELECTION) {
                HomeLayout.resize(tile)
                render(draft)
            }
            setOnLongClickListener {
                frame.startDragAndDrop(null, View.DragShadowBuilder(frame), tile, 0)
            }
        }
        if (tile.key != "status") {
            frame.addView(icon(R.drawable.ic_navigation_close, context.getString(R.string.home_hide_card, title)) {
                tile.visible = false
                render(draft)
                val message = context.getString(R.string.home_hide_card, title)
                val snackbar = (context as? MainActivity)?.snackbar(message)
                    ?.setDuration(com.google.android.material.snackbar.Snackbar.LENGTH_SHORT)
                    ?: com.google.android.material.snackbar.Snackbar.make(
                        root,
                        message,
                        com.google.android.material.snackbar.Snackbar.LENGTH_SHORT,
                    )
                io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.styleExpressiveSnackbar(
                    snackbar.setAction(R.string.undo) {
                        if (!back.isEnabled) return@setAction
                        tile.visible = true
                        render(draft)
                    }
                ).show()
            }.apply {
                val fill = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(com.google.android.material.color.MaterialColors.getColor(
                        context, com.google.android.material.R.attr.colorSecondaryContainer, accent,
                    ))
                }
                background = android.graphics.drawable.InsetDrawable(fill, dp2px(3), dp2px(2), dp2px(3), dp2px(4))
                setColorFilter(com.google.android.material.color.MaterialColors.getColor(
                    this, com.google.android.material.R.attr.colorOnSecondaryContainer, ink,
                ))
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setPadding(dp2px(8), dp2px(7), dp2px(8), dp2px(9))
            }, FrameLayout.LayoutParams(dp2px(32), dp2px(32), Gravity.END))

        }
        return frame
    }

    private fun stopDrag() {
        edgeStep = 0
        scroll.removeCallbacks(edgeScroll)
        container.overlay.remove(marker)
        frames.values.forEach { it.alpha = 1f }
    }

    private fun locateGap(x: Float, y: Float): Pair<String, Boolean>? {
        val row = (0 until container.childCount).map { container.getChildAt(it) as LinearLayout }
            .minByOrNull { maxOf(it.top - y, y - it.bottom, 0f) } ?: return null
        val candidates = frames.entries.filter { it.value.parent === row }
        val horizontal = (row.childCount > 1 || row.getChildAt(0).width < row.width) &&
            y >= row.top && y <= row.bottom
        val entry = when {
            horizontal -> candidates.minByOrNull { kotlin.math.abs(row.left + it.value.x + it.value.width / 2f - x) }
            y < row.top -> candidates.firstOrNull()
            else -> candidates.lastOrNull()
        } ?: return null
        val frame = entry.value
        val rtl = row.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val thickness = dp2px(3)
        val after: Boolean
        if (horizontal) {
            val right = x >= row.left + frame.left + frame.width / 2f
            after = right != rtl
            val left = row.left + if (right) frame.right else frame.left - thickness
            marker.setBounds(left, row.top, left + thickness, row.bottom)
        } else {
            after = y >= row.top + row.height / 2f
            val top = if (after) row.bottom - thickness else row.top
            marker.setBounds(row.left, top, row.right, top + thickness)
        }
        return entry.key to after
    }

    private fun drag(event: DragEvent): Boolean {
        val source = event.localState as? HomeLayout.Tile ?: return false
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> {
                if (draft.none { it === source }) return false
                frames[source.key]?.alpha = 0.35f
            }
            DragEvent.ACTION_DRAG_LOCATION -> {
                dragX = event.x
                viewportY = event.y - scroll.scrollY
                locateGap(dragX, event.y)
                container.overlay.add(marker)
                edgeStep = when {
                    viewportY < dp2px(56) -> -dp2px(6)
                    viewportY > scroll.height - dp2px(76) -> dp2px(6)
                    else -> 0
                }
                scroll.removeCallbacks(edgeScroll)
                if (edgeStep != 0) scroll.postOnAnimation(edgeScroll)
            }
            DragEvent.ACTION_DROP -> {
                val (anchor, after) = locateGap(event.x, event.y) ?: return false
                HomeLayout.insert(draft, source.key, anchor, after)
                stopDrag()
                container.post {
                    if (back.isEnabled) {
                        render(draft)
                        container.doOnPreDraw {
                            val row = frames[source.key]?.parent as? View ?: return@doOnPreDraw
                            if (row.top < scroll.scrollY || row.bottom > scroll.scrollY + scroll.height - scroll.paddingBottom) {
                                scrollToCard(row.top)
                            }
                        }
                    }
                }
            }
            DragEvent.ACTION_DRAG_EXITED -> {
                scroll.removeCallbacks(edgeScroll)
                container.overlay.remove(marker)
            }
            DragEvent.ACTION_DRAG_ENDED -> stopDrag()
        }
        return true
    }
}
