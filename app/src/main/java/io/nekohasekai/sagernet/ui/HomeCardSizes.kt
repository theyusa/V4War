package io.nekohasekai.sagernet.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr

/** Reconfigure the same bound views so live updates and click targets survive resizing. */
internal class HomeCardSizes {
    private val labels = mutableMapOf<Int, TextView>()

    private fun label(parent: LinearLayout, key: Int, index: Int, weight: Float = 0f) =
        labels.getOrPut(key) {
            TextView(parent.context).apply {
                setText(key)
                textSize = 13f
                setTextColor(context.getColorAttr(android.R.attr.textColorSecondary))
                setPadding(if (weight > 0) dp2px(5) else 0, if (weight > 0) 0 else dp2px(5), 0, 0)
                parent.addView(this, index, LinearLayout.LayoutParams(if (weight > 0) 0 else -1, -2, weight))
            }
        }

    fun apply(tile: HomeLayout.Tile, card: View) {
        val wide = tile.width == 6
        val small = tile.width == 2
        if (tile.key != "status") {
            val surface = card as com.google.android.material.card.MaterialCardView
            surface.radius = dp2px(if (small) 18 else 22).toFloat()
            val content = surface.getChildAt(0) as LinearLayout
            val inset = dp2px(if (small) 8 else if (wide) 16 else 11)
            content.layoutParams = content.layoutParams.apply { height = -1 }
            content.gravity = Gravity.TOP
            val top = when (tile.key) {
                "network", "route", "apps", "smart" -> 8
                else -> if (wide) 14 else 12
            }
            content.setPadding(inset, dp2px(top), inset, dp2px(6))
            val heading = content.getChildAt(0)
            heading.minimumHeight = dp2px(24)
            card.minimumHeight = 0
        }
        fun view(id: Int) = card.findViewById<View>(id)
        val accent = io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.resolveAccentColor(card.context)
        fun band(alpha: Int) = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp2px(10).toFloat()
            setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(accent, alpha))
        }
        fun footer(id: Int, enabled: Boolean) {
            card.findViewById<TextView>(id).apply {
                val inset = if (enabled) dp2px(6) else 0
                setPaddingRelative(inset, 0, inset, 0)
                background = if (enabled) band(26) else null
                minimumHeight = if (enabled) dp2px(32) else 0
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp2px(if (enabled) 8 else 3) }
            }
        }
        fun value(id: Int) = card.findViewById<TextView>(id).apply {
            textSize = when (tile.width) {
                2 -> 12f
                3 -> 15f
                else -> 19f
            }
            maxLines = if (small) 1 else 2
        }
        fun TextView.fit(maxSp: Int) {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this, 10, maxSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP
            )
        }
        fun chart(id: Int, readout: Int, panel: Int) {
            val number = card.findViewById<TextView>(readout)
            val row = number.parent as LinearLayout
            row.isBaselineAligned = false
            val title = row.getChildAt(row.indexOfChild(number) - 1) as TextView
            if (readout == R.id.home_conn_value_text) {
                title.setText(if (small) R.string.home_connections_short else R.string.live_graph_connections)
                title.contentDescription = card.context.getString(R.string.live_graph_connections)
            }
            title.fit(if (small) 11 else 12)
            number.setTextColor(card.context.getColorAttr(android.R.attr.textColorPrimary))
            number.typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            number.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            number.maxWidth = dp2px(when { small -> 57; wide -> 160; else -> 91 })
            number.fit(if (wide) 20 else if (small) 14 else 16)
            card.findViewById<HomePanel>(panel).apply {
                isVisible = !small
                resizeReadings(tile.width)
                updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp2px(if (wide) 8 else 3) }
            }
            view(id).updateLayoutParams<LinearLayout.LayoutParams> { height = 0; weight = 1f }
        }
        when (tile.key) {
            "status" -> {
                val profile = card.findViewById<TextView>(R.id.home_status_subtitle)
                val labels = profile.parent as LinearLayout
                val row = labels.parent as LinearLayout
                row.setPaddingRelative(dp2px(10), dp2px(if (wide) 10 else 5), dp2px(10), dp2px(if (wide) 8 else 5))
                row.orientation = if (small) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                row.gravity = if (small) Gravity.CENTER else Gravity.CENTER_VERTICAL
                labels.updateLayoutParams<LinearLayout.LayoutParams> {
                    width = if (small) -1 else 0
                    weight = if (small) 0f else 1f
                    marginStart = if (small) 0 else dp2px(8)
                    topMargin = if (small) dp2px(6) else 0
                }
                profile.gravity = if (small) Gravity.CENTER else Gravity.START
                profile.textSize = if (small) 12f else 13f
                profile.maxLines = if (small) 1 else 2
                val type = view(R.id.home_status_type_chip) as TextView
                (type.parent as LinearLayout).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        width = -2
                        gravity = if (small) Gravity.CENTER_HORIZONTAL else Gravity.START
                    }
                }
                type.updateLayoutParams<LinearLayout.LayoutParams> { weight = 1f }
                type.maxWidth = dp2px(when (tile.width) { 2 -> 88; 3 -> 96; 4 -> 116; else -> 144 })
                (view(R.id.home_status_mode_tag) as TextView).apply {
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxWidth = dp2px(if (tile.width <= 3) 56 else 86)
                }
                (view(R.id.home_status_test_text) as TextView).apply {
                    maxLines = if (wide) 1 else 2
                    textSize = if (wide) 12f else 11f
                }
                view(R.id.home_profile_actions).isVisible = tile.width >= 4
                view(R.id.home_edit_container).isVisible = wide
                val switch = view(R.id.home_sub_switch_btn) as com.google.android.material.button.MaterialButton
                switch.contentDescription = card.context.getString(R.string.action_switch)
                switch.text = if (wide) switch.contentDescription else ""
                switch.iconPadding = if (wide) dp2px(3) else 0
                view(R.id.home_profile_details).isVisible = !small
                view(R.id.home_group_container).isVisible = wide
                view(R.id.home_status_test_bar).minimumHeight = dp2px(if (wide) 40 else 34)
                (view(R.id.home_status_exit_country) as TextView).apply {
                    maxWidth = dp2px(if (wide) 120 else if (tile.width == 4) 74 else 0)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    updateLayoutParams<LinearLayout.LayoutParams> { marginStart = if (tile.width == 3) 0 else dp2px(8) }
                }
            }
            "speed" -> {
                view(R.id.home_speed_chart).updateLayoutParams<LinearLayout.LayoutParams> {
                    height = 0
                    weight = 1f
                }
            }
            "cpu" -> chart(R.id.home_cpu_chart, R.id.home_cpu_value_text, R.id.home_panel_cpu)
            "ram" -> chart(R.id.home_ram_chart, R.id.home_ram_value_text, R.id.home_panel_ram)
            "connections" -> chart(R.id.home_conn_chart, R.id.home_conn_value_text, R.id.home_panel_connections)
            "usage" -> {
                val ring = view(R.id.home_traffic_ring)
                val group = ring.parent as LinearLayout
                group.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                val fontScale = card.resources.configuration.fontScale.coerceAtLeast(1f)
                val largeText = fontScale > 1.25f
                ring.isVisible = !small && !largeText
                group.updateLayoutParams<LinearLayout.LayoutParams> {
                    topMargin = dp2px(if (small) 2 else 4)
                    height = 0
                    weight = 1f
                }
                ring.updateLayoutParams {
                    width = dp2px(when { tile.width == 4 && !largeText -> 60; else -> 44 })
                    height = width
                }
                val stack = group.getChildAt(1) as LinearLayout
                stack.updateLayoutParams<LinearLayout.LayoutParams> {
                    marginStart = if (ring.isVisible) dp2px(8) else 0
                    width = 0
                    weight = 1f
                }
                val title = view(R.id.home_title_traffic_usage) as TextView
                title.textSize = if (small) 11f else 12f
                title.maxLines = if (small) 2 else 1
                (title.parent as LinearLayout).apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    isBaselineAligned = false
                }
                for ((id, text) in listOf(
                    R.id.home_traffic_up_value to R.string.home_up_label,
                    R.id.home_traffic_down_value to R.string.home_down_label,
                    R.id.home_traffic_total_value to R.string.live_graph_total,
                )) {
                    val number = card.findViewById<TextView>(id)
                    val line = number.parent as LinearLayout
                    line.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    val labeled = tile.width == 4 && !largeText
                    val size = when (tile.width) { 4 -> 11.5f; else -> 12f }
                    val pad = dp2px(if (labeled) 4 else 2)
                    line.setPaddingRelative(pad, 0, pad, 0)
                    line.background = band(when (id) {
                        R.id.home_traffic_up_value -> 20
                        R.id.home_traffic_down_value -> 32
                        else -> 26
                    })
                    line.isBaselineAligned = false
                    line.updateLayoutParams<LinearLayout.LayoutParams> {
                        topMargin = if (id == R.id.home_traffic_up_value) 0 else dp2px(3)
                        height = dp2px(kotlin.math.ceil(20 * fontScale).toInt())
                    }
                    val caption = label(line, text, 1, 1f)
                    caption.isVisible = labeled
                    line.getChildAt(0).contentDescription = if (labeled) null else card.context.getString(text)
                    caption.ellipsize = android.text.TextUtils.TruncateAt.END
                    val unit = line.getChildAt(line.childCount - 1) as TextView
                    number.updateLayoutParams<LinearLayout.LayoutParams> {
                        width = if (labeled) -2 else 0
                        weight = if (labeled) 0f else 1f
                    }
                    for (field in listOf(caption, number, unit)) {
                        field.textSize = size
                        field.includeFontPadding = false
                        field.gravity = (if (field === number) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL
                        field.maxLines = 1
                        field.updateLayoutParams<LinearLayout.LayoutParams> { height = -1 }
                    }
                    caption.fit(12)
                    number.fit(12)
                }
            }
            "network" -> {
                val horizontal = tile.width >= 4
                val title = view(R.id.home_title_network_egress) as TextView
                title.isVisible = !small
                title.fit(12)
                (view(R.id.home_network_latency_text) as TextView).apply {
                    maxWidth = dp2px(when { small -> 57; wide -> 128; else -> 68 })
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPaddingRelative(dp2px(4), dp2px(2), dp2px(4), dp2px(2))
                }
                (title.parent as LinearLayout).gravity = Gravity.START or Gravity.CENTER_VERTICAL
                val address = view(R.id.home_address_row) as LinearLayout
                address.apply {
                    orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                    background = if (horizontal) band(28) else null
                    val inset = if (horizontal) dp2px(6) else 0
                    setPaddingRelative(inset, inset / 2, inset, inset / 2)
                    isBaselineAligned = false
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        topMargin = dp2px(4)
                        height = if (small) 0 else -2
                        weight = if (small) 1f else 0f
                    }
                }
                val ip = view(R.id.home_network_ip_text) as TextView
                val meta = view(R.id.home_network_meta_text) as TextView
                meta.setTag(R.id.home_network_meta_text, small)
                (meta.getTag(R.id.home_network_ip_text) as? String)?.let { meta.showNetworkMeta(it) }
                for (field in listOf(ip, meta)) {
                    val primary = field === ip
                    field.fit(if (primary) (if (small) 13 else 14) else 12)
                    if (primary) field.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    field.background = if (horizontal) null else band(if (primary) 38 else 22)
                    val pad = dp2px(if (horizontal) 0 else 5)
                    field.setPaddingRelative(pad, 0, pad, 0)
                    field.minimumHeight = if (tile.width == 3) dp2px(22) else 0
                    field.gravity = Gravity.CENTER_VERTICAL or when {
                        !horizontal -> Gravity.CENTER_HORIZONTAL
                        primary -> Gravity.START
                        else -> Gravity.END
                    }
                    field.updateLayoutParams<LinearLayout.LayoutParams> {
                        width = if (horizontal) 0 else -1
                        height = if (small) 0 else -2
                        weight = when {
                            small -> 1f
                            !horizontal -> 0f
                            primary -> 1f
                            else -> 0.77f
                        }
                        topMargin = if (!horizontal && !primary) dp2px(4) else 0
                        marginStart = if (horizontal && !primary) dp2px(5) else 0
                    }
                }
                card.findViewById<HomeDetailRow>(R.id.home_link_detail).apply {
                    isVisible = !small
                    resize(tile.width)
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        topMargin = dp2px(5)
                        height = 0
                        weight = 1f
                    }
                }
            }
            "route", "apps", "smart" -> {
                val (main, summary, detail) = when (tile.key) {
                    "route" -> Triple(R.id.home_mode_pill_rule_text, R.id.home_route_summary_text, R.id.home_route_detail)
                    "apps" -> Triple(R.id.home_app_proxy_mode_text, R.id.home_app_proxy_meta_text, R.id.home_app_proxy_meta_text_detail)
                    else -> Triple(R.id.home_smart_connect_value, R.id.home_smart_connect_subtitle, R.id.home_smart_connect_subtitle_detail)
                }
                val headingId = when (tile.key) {
                    "route" -> R.id.home_title_running_mode
                    "apps" -> R.id.home_title_app_proxy
                    else -> R.id.home_smart_connect_title
                }
                val title = view(headingId) as TextView
                val heading = title.parent as LinearLayout
                val mode = view(main) as TextView
                val caption = view(summary) as TextView
                val panel = view(detail) as HomePanel
                val badge = view(when (tile.key) {
                    "route" -> R.id.home_route_mode_badge
                    "apps" -> R.id.home_app_proxy_badge
                    else -> R.id.home_smart_connect_badge
                }) as TextView
                // Keep the original bound views across span changes and live status updates.
                val body = (card as ViewGroup).getChildAt(0) as LinearLayout
                if (heading.parent === body) {
                    val pair = LinearLayout(card.context).apply { isBaselineAligned = false }
                    val lead = LinearLayout(card.context).apply { orientation = LinearLayout.VERTICAL }
                    for (item in listOf(heading, mode, caption)) {
                        body.removeView(item)
                        lead.addView(item)
                    }
                    body.removeView(panel)
                    pair.addView(lead)
                    if (tile.key == "route") {
                        val ring = view(R.id.home_route_balance)
                        body.removeView(ring)
                        pair.addView(ring)
                    }
                    pair.addView(panel)
                    body.addView(pair, 0, LinearLayout.LayoutParams(-1, 0, 1f))
                }
                val lead = heading.parent as LinearLayout
                val pair = lead.parent as LinearLayout
                val split = tile.width >= 4
                val routing = tile.key == "route"
                if (routing) view(R.id.home_route_balance).isVisible = split
                pair.orientation = if (split) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                pair.updateLayoutParams<LinearLayout.LayoutParams> { bottomMargin = dp2px(4) }
                lead.gravity = Gravity.TOP
                lead.layoutParams = if (split) LinearLayout.LayoutParams(0, -1, if (routing) 0.43f else 0.45f)
                    else LinearLayout.LayoutParams(-1, if (small) -1 else -2)
                title.fit(if (small) 11 else 12)
                if (tile.key == "smart") title.setText(
                    if (small || split) R.string.smart_connect_short_title else R.string.smart_connect_title
                )
                val badgeHost = if (split) lead else heading
                if (badge.parent !== badgeHost) {
                    (badge.parent as ViewGroup).removeView(badge)
                    badgeHost.addView(badge)
                }
                badge.isVisible = !routing || !split
                badge.maxLines = 1
                badge.ellipsize = android.text.TextUtils.TruncateAt.END
                badge.maxWidth = dp2px(when { small -> 46; split -> 120; else -> 75 })
                badge.textSize = if (split) 11f else 9.5f
                badge.updateLayoutParams<LinearLayout.LayoutParams> {
                    marginStart = if (split) 0 else dp2px(3)
                    topMargin = if (split) dp2px(6) else 0
                }
                mode.apply {
                    maxLines = if (small || (split && !routing)) 2 else 1
                    gravity = if (tile.width == 3) Gravity.CENTER else Gravity.START
                    background = if (tile.width == 3) band(20) else null
                    textSize = if (small) 13f else 14f
                    updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp2px(if (small) 7 else 4) }
                }
                caption.isVisible = small || (routing && split)
                footer(summary, small)
                caption.apply {
                    textSize = 11f
                    maxLines = 1
                    if (split && routing) {
                        background = band(32)
                        setPaddingRelative(dp2px(8), dp2px(3), dp2px(8), dp2px(3))
                    }
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        width = if (split) -2 else -1
                        topMargin = dp2px(6)
                    }
                }
                panel.isVisible = !small
                panel.resizeReadings(tile.width)
                panel.layoutParams = if (split) LinearLayout.LayoutParams(0, -1, if (routing) 0.57f else 0.55f).apply {
                    marginStart = dp2px(8)
                } else LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp2px(5) }
                if (routing) view(R.id.home_panel_rules).apply {
                    isVisible = split
                    updateLayoutParams<LinearLayout.LayoutParams> { topMargin = 0; bottomMargin = dp2px(2) }
                }
            }
            "share" -> {
                val icon = view(R.id.home_hotspot_icon)
                val row = icon.parent as LinearLayout
                val body = row.parent as LinearLayout
                val title = card.findViewById<TextView>(R.id.home_hotspot_title)
                val subtitle = card.findViewById<TextView>(R.id.home_hotspot_subtitle)
                val names = title.parent as LinearLayout
                if (subtitle.parent === names) {
                    names.removeView(subtitle)
                    body.addView(subtitle, 1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp2px(4) })
                }
                icon.isVisible = true
                icon.updateLayoutParams { width = dp2px(26); height = width }
                names.updateLayoutParams<LinearLayout.LayoutParams> { marginStart = dp2px(if (small) 3 else 6) }
                title.setText(if (tile.width <= 4 || card.resources.configuration.fontScale > 1.1f)
                    R.string.ui_share_short else R.string.lan_sharing)
                title.contentDescription = card.context.getString(R.string.lan_sharing)
                title.fit(if (small) 11 else 12)
                view(R.id.home_hotspot_chevron).isVisible = true
                val badge = card.findViewById<TextView>(R.id.home_hotspot_badge)
                val host = if (small) body else row
                if (badge.parent !== host) {
                    (badge.parent as ViewGroup).removeView(badge)
                    host.addView(badge, if (small) 1 else row.childCount - 1, LinearLayout.LayoutParams(-2, -2))
                }
                badge.maxWidth = dp2px(if (small) 90 else 52)
                badge.ellipsize = android.text.TextUtils.TruncateAt.END
                badge.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = if (small) dp2px(6) else 0 }
                subtitle.isVisible = true
                subtitle.maxLines = if (small) 2 else 1
                subtitle.textSize = if (tile.width <= 3) 10.5f else 12f
                view(R.id.home_hotspot_chips_row).apply {
                    isVisible = !small
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        height = 0
                        weight = 1f
                        topMargin = dp2px(5)
                        bottomMargin = dp2px(4)
                    }
                }
                view(R.id.home_hotspot_chip_lan).isVisible = tile.width >= 4
                for (id in listOf(R.id.home_hotspot_chip_mode, R.id.home_hotspot_chip_port, R.id.home_hotspot_chip_lan)) {
                    val chip = view(id) as LinearLayout
                    val pad = dp2px(4)
                    chip.gravity = Gravity.CENTER
                    chip.updateLayoutParams<LinearLayout.LayoutParams> { height = -1 }
                    chip.setPadding(pad, 0, pad, 0)
                    (chip.getChildAt(0) as TextView).apply {
                        gravity = Gravity.CENTER
                        fit(11)
                        if (id == R.id.home_hotspot_chip_lan) setText(R.string.home_gateway_short)
                    }
                    (chip.getChildAt(1) as TextView).apply {
                        fit(12)
                        gravity = Gravity.CENTER
                        typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
                    }
                }
            }
            "stun", "dns", "access" -> {
                val (id, panel) = when (tile.key) {
                    "stun" -> R.id.home_diag_stun_value to R.id.home_panel_stun
                    "dns" -> R.id.home_diag_dns_value to R.id.home_panel_dns
                    else -> R.id.home_diag_conn_value to R.id.home_panel_access
                }
                val result = value(id)
                val meta = when (tile.key) {
                    "stun" -> R.id.home_diag_stun_meta
                    "dns" -> R.id.home_diag_dns_meta
                    else -> R.id.home_diag_conn_meta
                }
                val logoGrid = tile.key == "access"
                view(meta).isVisible = if (logoGrid) !small else small
                footer(meta, small && !logoGrid)
                result.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp2px(4) }
                result.fit(when (tile.width) { 3 -> 14; 4 -> 12; else -> 13 })
                val inline = tile.width >= 4
                val open = view(when (tile.key) {
                    "access" -> R.id.home_diag_conn_open_btn
                    "stun" -> R.id.home_diag_stun_open_btn
                    else -> R.id.home_diag_dns_open_btn
                })
                val heading = open.parent as LinearLayout
                val body = heading.parent as LinearLayout
                val summary = if (logoGrid) result.parent as LinearLayout else result
                val host = if (inline) heading else body
                if (summary.parent !== host) {
                    (summary.parent as ViewGroup).removeView(summary)
                    host.addView(summary, if (inline) host.indexOfChild(open) else 1)
                }
                summary.updateLayoutParams<LinearLayout.LayoutParams> {
                    width = if (inline) -2 else -1
                    marginEnd = if (inline) dp2px(6) else 0
                    if (inline) topMargin = 0
                }
                if (logoGrid) {
                    result.updateLayoutParams<LinearLayout.LayoutParams> {
                        width = if (inline) -2 else 0
                        weight = if (inline) 0f else 1f
                        topMargin = if (inline) 0 else dp2px(4)
                    }
                    (view(meta) as TextView).apply {
                        maxWidth = if (inline) dp2px(if (wide) 82 else 56) else Int.MAX_VALUE
                        updateLayoutParams<LinearLayout.LayoutParams> { topMargin = if (inline) 0 else dp2px(3) }
                    }
                }
                result.maxWidth = when {
                    wide -> dp2px(146)
                    inline -> dp2px(if (logoGrid) 66 else 108)
                    else -> Int.MAX_VALUE
                }
                if (!logoGrid) {
                    result.gravity = Gravity.CENTER
                    result.background = band(32)
                    result.minimumHeight = dp2px(23)
                    result.setPaddingRelative(dp2px(7), 0, dp2px(7), 0)
                    (view(meta) as TextView).gravity = Gravity.CENTER
                }
                if (inline) {
                    val pad = dp2px(if (tile.key == "dns") 8 else 10)
                    body.setPadding(body.paddingLeft, pad, body.paddingRight, pad)
                }
                card.findViewById<HomePanel>(panel).apply {
                    diagnosticSpan = tile.width
                    isVisible = !small || logoGrid
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        topMargin = dp2px(6)
                        height = 0
                        weight = 1f
                    }
                }
            }
        }
    }
}

internal fun TextView.showNetworkMeta(detail: String) {
    setTag(R.id.home_network_ip_text, detail)
    text = if (getTag(R.id.home_network_meta_text) == true) detail.substringBefore(" (") else detail
}
