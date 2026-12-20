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
internal class HomeCardSizes(container: ViewGroup) {
    private val speedRate = container.findViewById<TextView>(R.id.home_speed_rate_text)
    private val header = speedRate.parent as LinearLayout
    private val speedBody = header.parent as LinearLayout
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
            content.setPadding(inset, dp2px(if (wide) 14 else 12), inset, dp2px(6))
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
        fun chart(id: Int, readout: Int, panel: Int) {
            val graph = view(id)
            val body = graph.parent as LinearLayout
            val number = card.findViewById<TextView>(readout)
            if (number.parent !== body) {
                (number.parent as ViewGroup).removeView(number)
                body.addView(number, 1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp2px(6) })
            }
            number.setTextAppearance(if (wide) com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall
                else com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            number.setTextColor(card.context.getColorAttr(android.R.attr.textColorPrimary))
            number.textSize = if (wide) 18f else 15f
            number.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0))
            number.maxLines = 1
            number.setPadding(0, 0, 0, dp2px(3))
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
                (type.parent as LinearLayout).gravity = if (small) Gravity.CENTER else Gravity.CENTER_VERTICAL
                type.maxWidth = if (wide) dp2px(110) else dp2px(if (small) 50 else 60)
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
                card.findViewById<TextView>(R.id.home_title_network_speed).maxLines = if (small) 2 else 1
                if (speedRate.parent === header) {
                    header.removeView(speedRate)
                    speedBody.addView(speedRate, 1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp2px(6) })
                }
                val legend = header.indexOfChild(view(R.id.home_speed_dot_vpn))
                for (i in legend until header.childCount) header.getChildAt(i).isVisible = wide
                speedRate.textSize = if (wide) 16f else if (small) 12f else 14f
                speedRate.setTag(R.id.home_speed_rate_text, wide)
                (speedRate.getTag(R.id.home_speed_chart) as? HomeReadout)?.let {
                    speedRate.showHomeRates(it.down, it.up)
                }
                speedRate.setTextColor(card.context.getColorAttr(android.R.attr.textColorPrimary))
                speedRate.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0))
                speedRate.maxLines = 2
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
                ring.isVisible = !small
                ring.updateLayoutParams {
                    width = dp2px(when (tile.width) { 4 -> 64; else -> 44 })
                    height = width
                }
                val stack = group.getChildAt(1) as LinearLayout
                stack.updateLayoutParams<LinearLayout.LayoutParams> {
                    marginStart = dp2px(when { small -> 0; else -> 8 })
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
                for ((id, text) in listOf(R.id.home_traffic_up_value to R.string.home_up_label,
                    R.id.home_traffic_down_value to R.string.home_down_label)) {
                    val number = card.findViewById<TextView>(id)
                    val line = number.parent as LinearLayout
                    line.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    val labeled = tile.width == 4
                    val size = when (tile.width) { 4 -> 11.5f; else -> 12f }
                    val pad = dp2px(if (labeled) 4 else 0)
                    line.setPaddingRelative(pad, 0, pad, 0)
                    line.minimumHeight = dp2px(20)
                    line.background = if (labeled) band(if (id == R.id.home_traffic_up_value) 20 else 32) else null
                    line.isBaselineAligned = false
                    line.updateLayoutParams<LinearLayout.LayoutParams> {
                        topMargin = if (id == R.id.home_traffic_down_value) dp2px(3) else 0
                    }
                    val caption = label(line, text, 1, 1f)
                    caption.isVisible = labeled
                    caption.ellipsize = android.text.TextUtils.TruncateAt.END
                    val unit = line.getChildAt(line.childCount - 1) as TextView
                    for (field in listOf(caption, number, unit)) {
                        field.textSize = size
                        field.includeFontPadding = false
                        field.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        field.maxLines = 1
                        field.updateLayoutParams<LinearLayout.LayoutParams> { height = -1 }
                    }
                }
                card.findViewById<TextView>(R.id.home_traffic_total_text).apply {
                    textSize = when (tile.width) { 4 -> 13f; else -> 11f }
                    gravity = Gravity.START
                    setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0))
                }
            }
            "network" -> {
                val horizontal = tile.width >= 4
                val title = view(R.id.home_title_network_egress) as TextView
                title.isVisible = !small
                title.textSize = 12f
                (title.parent as LinearLayout).gravity = Gravity.START or Gravity.CENTER_VERTICAL
                card.findViewById<LinearLayout>(R.id.home_address_row).apply {
                    orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                    background = if (wide) band(28) else null
                    val inset = if (wide) dp2px(9) else 0
                    setPaddingRelative(inset, inset / 2, inset, inset / 2)
                    isBaselineAligned = false
                    updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp2px(if (small) 8 else 4) }
                }
                value(R.id.home_network_ip_text).apply {
                    maxLines = if (small) 2 else 1
                    gravity = Gravity.START
                    textSize = if (wide) 15f else if (small) 13f else 14f
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        topMargin = 0
                        width = if (horizontal) 0 else -1
                        weight = if (horizontal) 1f else 0f
                    }
                }
                footer(R.id.home_network_meta_text, small)
                card.findViewById<TextView>(R.id.home_network_meta_text).apply {
                    setTag(R.id.home_network_meta_text, small)
                    (getTag(R.id.home_network_ip_text) as? String)?.let { showNetworkMeta(it) }
                    maxLines = 1
                    textSize = 11.5f
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        width = if (horizontal) 0 else -1
                        weight = if (horizontal) 0.77f else 0f
                        marginStart = if (horizontal) dp2px(5) else 0
                        if (!small) topMargin = if (horizontal) 0 else dp2px(2)
                    }
                    gravity = (if (horizontal) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL
                }
                card.findViewById<HomeDetailRow>(R.id.home_link_detail).apply {
                    isVisible = !small
                    resize(tile.width)
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        topMargin = dp2px(if (wide) 9 else 5)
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
                card.findViewById<TextView>(headingId).textSize = if (small) 11f else 12f
                value(main).apply {
                    maxLines = 1
                    textSize = if (wide) 15f else if (small) 13f else 14f
                    updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp2px(if (small) 10 else 4) }
                }
                card.findViewById<TextView>(summary).apply {
                    isVisible = small
                    textSize = 11f
                    maxLines = 1
                    updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp2px(6) }
                }
                footer(summary, small)
                card.findViewById<HomePanel>(detail).apply {
                    isVisible = !small
                    resizeReadings(tile.width)
                    updateLayoutParams<LinearLayout.LayoutParams> {
                        topMargin = dp2px(6)
                        bottomMargin = dp2px(4)
                        val wrap = wide && tile.key != "route"
                        height = if (wrap) -2 else 0
                        weight = if (wrap) 0f else 1f
                    }
                }
                if (tile.key == "route") {
                    val heading = view(headingId).parent as LinearLayout
                    val body = heading.parent as LinearLayout
                    val target = if (wide) heading else body
                    card.findViewById<TextView>(summary).apply {
                        if (parent !== target) {
                            (parent as ViewGroup).removeView(this)
                            target.addView(this, if (wide) -1 else body.indexOfChild(view(main)) + 1)
                        }
                        isVisible = wide || small
                        maxWidth = if (wide) dp2px(154) else Int.MAX_VALUE
                        if (wide) {
                            background = band(32)
                            setPaddingRelative(dp2px(8), dp2px(3), dp2px(8), dp2px(3))
                        }
                        updateLayoutParams<LinearLayout.LayoutParams> {
                            width = if (wide) -2 else -1
                            topMargin = if (wide) 0 else dp2px(8)
                        }
                    }
                    view(R.id.home_panel_rules).apply {
                        isVisible = wide
                        updateLayoutParams<LinearLayout.LayoutParams> { topMargin = 0 }
                    }
                    view(R.id.home_route_mode_badge).isVisible = tile.width <= 3
                } else if (tile.key == "smart") {
                    card.findViewById<TextView>(R.id.home_smart_connect_title).setText(
                        if (small) R.string.smart_connect_short_title else R.string.smart_connect_title
                    )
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
                title.setText(if (tile.width <= 3) R.string.home_hotspot_chip_hotspot else R.string.lan_sharing)
                title.textSize = if (small) 11f else 12f
                title.maxLines = 1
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
                    chip.gravity = Gravity.CENTER_VERTICAL
                    chip.updateLayoutParams<LinearLayout.LayoutParams> { height = -1 }
                    chip.setPadding(pad, 0, pad, 0)
                    (chip.getChildAt(0) as TextView).apply {
                        textSize = 10.5f
                        if (id == R.id.home_hotspot_chip_lan) setText(R.string.home_gateway_short)
                    }
                    (chip.getChildAt(1) as TextView).textSize = 12f
                }
            }
            "stun", "dns", "access" -> {
                val (id, panel) = when (tile.key) {
                    "stun" -> R.id.home_diag_stun_value to R.id.home_panel_stun
                    "dns" -> R.id.home_diag_dns_value to R.id.home_panel_dns
                    else -> R.id.home_diag_conn_value to R.id.home_panel_access
                }
                val result = value(id)
                result.maxLines = 1
                val meta = when (tile.key) {
                    "stun" -> R.id.home_diag_stun_meta
                    "dns" -> R.id.home_diag_dns_meta
                    else -> R.id.home_diag_conn_meta
                }
                val logoGrid = tile.key == "access"
                view(meta).isVisible = if (logoGrid) !small else small
                footer(meta, small && !logoGrid)
                result.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp2px(if (small && !logoGrid) 10 else 4) }
                result.textSize = if (small) 13f else 15f
                if (tile.key == "stun" && tile.width <= 3) {
                    result.gravity = Gravity.CENTER
                    result.background = band(32)
                    result.minimumHeight = dp2px(23)
                    result.updateLayoutParams<LinearLayout.LayoutParams> { topMargin = dp2px(4) }
                    (view(meta) as TextView).gravity = Gravity.CENTER
                } else if (tile.key == "stun") {
                    result.gravity = Gravity.CENTER_VERTICAL
                    result.background = null
                    result.minimumHeight = 0
                }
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
                if (inline) {
                    result.textSize = if (wide) 13f else 11.5f
                    body.setPadding(body.paddingLeft, dp2px(10), body.paddingRight, dp2px(10))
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

private data class HomeReadout(val down: CharSequence, val up: CharSequence)

internal fun TextView.showHomeRates(down: CharSequence, up: CharSequence) {
    setTag(R.id.home_speed_chart, HomeReadout(down, up))
    text = android.text.SpannableStringBuilder().apply {
        append("↓ ").append(down)
        append(if (getTag(R.id.home_speed_rate_text) == true) "    ↑ " else "\n↑ ").append(up)
    }
}

internal fun TextView.showNetworkMeta(detail: String) {
    setTag(R.id.home_network_ip_text, detail)
    text = if (getTag(R.id.home_network_meta_text) == true) detail.substringBefore(" (") else detail
}
