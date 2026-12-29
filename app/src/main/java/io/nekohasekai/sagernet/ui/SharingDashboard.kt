package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.databinding.ActivityLanSharingBinding
import io.nekohasekai.sagernet.hotspotshare.HotspotShareSelector
import io.nekohasekai.sagernet.hotspotshare.ShareEnvironment
import io.nekohasekai.sagernet.hotspotshare.ShareSelection
import io.nekohasekai.sagernet.hotspotshare.ShareMethod
import io.nekohasekai.sagernet.hotspotshare.SharePreference
import io.nekohasekai.sagernet.hotspotshare.ShareState
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.applyListInsets

internal class SharingDashboard(
    private val ctx: LanSharingActivity,
    private val b: ActivityLanSharingBinding,
    private val selectTab: (Int) -> Unit,
) {
    private val accent = ExpressiveSettingsHelper.resolveAccentColor(ctx)
    private val ink = ctx.getColorAttr(android.R.attr.textColorPrimary)
    private val muted = ctx.getColorAttr(android.R.attr.textColorSecondary)
    private val card = Theme.resolveCardBackground(ctx)
    private val soft = ColorUtils.blendARGB(card, accent, .15f)
    private val amber = ExpressiveSettingsHelper.resolveSemanticColor(ctx, ExpressiveSettingsHelper.SemanticRole.WARNING)
    private fun dp(n: Int) = dp2px(n)
    private fun str(id: Int) = ctx.getString(id)
    private fun row() = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun col() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private fun flex() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun full(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun box(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), ColorUtils.setAlphaComponent(stroke, 54))
    }
    private fun label(size: Int = 13, bold: Boolean = false) = TextView(ctx).apply {
        textSize = size.toFloat()
        gravity = Gravity.CENTER
        setTextColor(if (bold) ink else muted)
        if (bold) setTypeface(null, Typeface.BOLD)
    }
    private fun icon(res: Int, pad: Int = 9) = ImageView(ctx).apply {
        setImageResource(res)
        setColorFilter(accent)
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        background = box(soft, 12)
    }
    private fun View.click(radius: Int = 18, block: () -> Unit) {
        isFocusable = true
        foreground = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 45)), null, box(-1, radius))
        setOnClickListener { block() }
    }
    private fun ViewGroup.move(view: View, gap: Int = 0) {
        (view.parent as? ViewGroup)?.removeView(view)
        addView(view, full(gap))
    }

    private val nodes = mutableListOf<Pair<ImageView, TextView>>()
    private val description = label()
    private val power = icon(R.drawable.ic_power_settings_new_24, 25)
    private val motion = SharingMotion(power, accent)
    private var resumed = false
    private var sharePage = false
    private var starting = false
    private var sharing = false
    private val title = label(21, true)
    private val detail = label(15)
    private val settings = col()
    private val permission = row()
    private val permissionText = label(14, true)
    private val permissionButton = label(13, true)
    private val diagnostics = col()
    private val status = label(12)
    private val chevron = icon(R.drawable.ic_baseline_expand_more_24, 0)
    private val method = label()
    private val route = label()
    private val failure = label()
    private val failRow: View
    private val quotaSummary = label(12).apply { gravity = Gravity.START }
    private val quotaTtlChip = label(11, true).apply {
        setTextColor(accent)
        background = box(soft, 12)
        setPadding(dp(9), dp(5), dp(9), dp(5))
    }
    private val quotaSwitch = io.nekohasekai.sagernet.widget.V4Switch(ctx)
    private val quotaRow: View
    private val channels = col()
    private val controls = col()
    private val nav = mutableListOf<Pair<ImageView, TextView>>()
    private var online = false
    private var deviceCount = 0
    private var lastPower: Boolean? = null

    init {
        val tabs = listOf(R.string.share_flow_share, R.string.share_flow_proxy, R.string.lan_tab_devices_auto, R.string.lan_tab_logs)
        val icons = listOf(R.drawable.ic_hardware_router, R.drawable.baseline_public_24,
            R.drawable.ic_communication_phonelink_ring, R.drawable.ic_action_description)
        b.lanTabContainer.apply {
            applyListInsets(ime = true)
            setBackgroundColor(card)
            tabs.forEachIndexed { i, text ->
                val image = icon(icons[i], 4)
                val caption = label(12).apply { this.text = str(text) }
                nav.add(image to caption)
                addView(col().apply {
                    gravity = Gravity.CENTER
                    minimumHeight = dp(52)
                    addView(image, dp(56), dp(30))
                    addView(caption, full(3))
                    click { selectTab(i) }
                }, flex())
            }
        }
        b.layoutNoDevices.apply {
            background = box(card, 22, muted)
            orientation = LinearLayout.VERTICAL
            addView(label(14, true).apply {
                text = str(R.string.share_flow_open)
                setTextColor(accent)
                background = box(soft, 22)
                minimumHeight = dp(48)
                click { selectTab(0) }
            }, full(16))
        }
        val page = b.containerTabHotspotShare
        // Keep the existing switch listeners and state labels as the single source of truth.
        for (i in 0 until page.childCount) page.getChildAt(i).isVisible = false
        val chain = row().apply { gravity = Gravity.TOP }
        listOf(R.drawable.baseline_public_24, R.drawable.ic_baseline_security_24,
            R.drawable.ic_device_developer_mode, R.drawable.ic_communication_phonelink_ring).forEachIndexed { i, id ->
            if (i > 0) {
                chain.addView(motion.segment(i - 1), LinearLayout.LayoutParams(dp(26), dp(8)).apply { topMargin = dp(18) })
            }
            val image = icon(id, 11)
            val text = label(12)
            nodes.add(image to text)
            chain.addView(col().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(image, dp(44), dp(44))
                addView(text, full(4))
                click {
                    image.animate().scaleX(.85f).scaleY(.85f).setDuration(75).withEndAction {
                        image.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                    }.start()
                    when (i) {
                        0, 1 -> showConnection(i)
                        2 -> b.boxShareMethodSelector.performClick()
                        3 -> selectTab(2)
                    }
                }
            }, flex())
        }
        page.addView(chain, full(4))
        page.addView(description, full(8))
        power.click(60) {
            if (b.btnHotspotShareToggle.isEnabled) b.btnHotspotShareToggle.performClick()
        }
        page.addView(motion.button, LinearLayout.LayoutParams(dp(110), dp(110)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(4)
        })
        page.addView(title, full(1))
        page.addView(detail, full(3))
        page.move(b.bannerShareWarning, 10)
        page.move(b.layoutShareTraffic, 10)
        page.move(b.textShareClients, 4)
        b.textShareClients.gravity = Gravity.CENTER
        permission.apply {
            background = box(ColorUtils.blendARGB(card, amber, .12f), 18, amber)
            setPadding(dp(14), dp(8), dp(10), dp(8))
            permissionText.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            permissionText.gravity = Gravity.START
            permissionText.setTextColor(amber)
            addView(permissionText, flex())
            permissionButton.apply {
                minimumHeight = dp(44)
                setPadding(dp(14), 0, dp(14), 0)
                background = box(soft, 24)
                setTextColor(accent)
                maxWidth = dp(144)
            }
            addView(permissionButton)
            isVisible = false
        }
        page.addView(permission, full(10))
        page.move(b.layoutShizukuAction, 8)
        settings.background = box(card, 22, muted)
        settings.addView(option(R.drawable.ic_baseline_tune_24, R.string.share_flow_method, method) {
            b.boxShareMethodSelector.performClick()
        })
        settings.addView(option(R.drawable.ic_baseline_link_24, R.string.share_flow_path, route) {
            channels.isVisible = !channels.isVisible
        })
        channels.isVisible = false
        channels.setPadding(dp(12), 0, dp(12), dp(10))
        channels.move(b.tetherChannelsContainer)
        settings.addView(channels)
        failRow = option(R.drawable.ic_baseline_security_24, R.string.share_flow_loss, failure) {
            b.boxFailClosedSelector.performClick()
        }
        settings.addView(failRow)
        quotaSummary.text = str(R.string.hotspot_quota_bypass_summary)
        quotaTtlChip.click(12) {
            b.btnQuotaBypassTtl.performClick()
        }
        quotaRow = row().apply {
            minimumHeight = dp(64)
            setPadding(dp(14), dp(10), dp(12), dp(10))
            addView(icon(R.drawable.ic_baseline_speed_24), dp(38), dp(38))
            addView(col().apply {
                setPaddingRelative(dp(12), 0, dp(8), 0)
                addView(label(15, true).apply {
                    text = str(R.string.hotspot_quota_bypass_title)
                    gravity = Gravity.START
                })
                addView(quotaSummary, full(2))
            }, flex())
            addView(quotaTtlChip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            addView(quotaSwitch, LinearLayout.LayoutParams(-2, -2))
            click {
                b.rowQuotaBypass.performClick()
            }
        }
        quotaSwitch.setOnClickListener {
            b.rowQuotaBypass.performClick()
        }
        settings.addView(quotaRow)
        page.addView(settings, full(14))
        val system = option(R.drawable.ic_hardware_router, R.string.share_flow_system,
            label().apply { text = str(R.string.share_flow_system_hint) }) { b.btnOpenSystemHotspotSettings.performClick() }
        system.background = box(ColorUtils.blendARGB(card, accent, .08f), 20, accent)
        page.addView(system, full(12))
        diagnostics.background = box(card, 18, muted)
        diagnostics.addView(row().apply {
            minimumHeight = dp(50)
            setPadding(dp(14), dp(6), dp(12), dp(6))
            addView(label(14, true).apply {
                text = str(R.string.share_ui_dash)
                gravity = Gravity.START
            }, flex())
            status.gravity = Gravity.END
            addView(status, flex())
            chevron.background = null
            addView(chevron, dp(22), dp(22))
            click {
                controls.isVisible = !controls.isVisible
                chevron.rotation = if (controls.isVisible) 180f else 0f
            }
        })
        controls.isVisible = false
        controls.setPadding(dp(10),0,dp(10),dp(10))
        controls.move(b.layoutShizukuDash)
        b.layoutShizukuDash.background = null
        diagnostics.addView(controls)
        page.addView(diagnostics, full(12))
    }

    private fun option(drawable: Int, name: Int, value: TextView, onTap: () -> Unit) = row().apply {
        minimumHeight = dp(64)
        setPadding(dp(14), dp(10), dp(12), dp(10))
        addView(icon(drawable), dp(38), dp(38))
        addView(col().apply {
            setPaddingRelative(dp(12),0,dp(6),0)
            addView(label(15, true).apply { text = str(name); gravity = Gravity.START })
            value.gravity = Gravity.START
            addView(value, full(2))
        }, flex())
        addView(icon(R.drawable.ic_chevron_right_24, 0).apply { background = null }, dp(19), dp(19))
        click { onTap() }
    }

    private fun showConnection(index: Int) {
        val info = if (index == 0) {
            str(if (online) R.string.share_net_verified else R.string.share_net_unverified)
        } else {
            str(if (nodes[1].first.tag == true) R.string.share_vpn_connected else R.string.share_flow_offline) +
                "\n" + title.text
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setTitle(nodes[index].second.text)
            .setMessage(info)
            .setNegativeButton(android.R.string.ok, null)
            .setPositiveButton(R.string.network_interfaces_title) { _, _ ->
                ctx.startActivity(android.content.Intent(ctx, NetworkInterfacesActivity::class.java))
            }.show()
    }

    fun setResumed(value: Boolean) {
        resumed = value
        motion.update(resumed && sharePage, starting, sharing)
    }

    fun select(index: Int) {
        sharePage = index == 0
        motion.update(resumed && sharePage, starting, sharing)
        if (sharePage && resumed) {
            nodes.forEachIndexed { i, (image, _) ->
                image.scaleX = .82f
                image.scaleY = .82f
                image.animate().scaleX(1f).scaleY(1f).setStartDelay(55L * i).setDuration(200)
                    .withEndAction { image.animate().startDelay = 0L }.start()
            }
        }
        b.cardHero.isVisible = false
        nav.forEachIndexed { i, (image, label) ->
            val selected = i == index
            b.lanTabContainer.getChildAt(i).isSelected = selected
            image.background = if (selected) box(soft, 20) else null
            image.setColorFilter(if (selected) accent else muted)
            label.setTextColor(if (selected) accent else muted)
            label.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
        b.scrollLanSharing.scrollTo(0,0)
    }

    fun network(validated: Boolean, clients: Int) {
        online = validated
        deviceCount = clients
        node(0, str(R.string.share_flow_internet), online)
        node(3, if (clients > 0) ctx.getString(R.string.share_flow_clients, clients) else str(R.string.share_flow_empty), clients > 0)
    }

    private fun node(index: Int, caption: String, on: Boolean) {
        val (image, text) = nodes[index]
        if (text.text != caption) text.text = caption
        if (image.tag == on) return
        image.tag = on
        image.background = box(if (on) soft else card, 23)
        image.setColorFilter(if (on) accent else muted)
        for (i in 0..2) {
            motion.connected(i, nodes[i].first.tag == true && nodes[i + 1].first.tag == true)
        }
        if (resumed && sharePage) {
            image.alpha = .45f
            image.animate().alpha(1f).setDuration(220).start()
        }
    }

    fun updateOptions() {
        method.text = b.textShareMethodValue.text
        failure.text = b.textFailClosedValue.text
        failRow.isVisible = b.rowFailClosed.isVisible
        val bypassOn = b.switchQuotaBypass.isChecked
        if (quotaSwitch.isChecked != bypassOn) quotaSwitch.isChecked = bypassOn
        quotaTtlChip.isVisible = bypassOn
        quotaTtlChip.text = b.btnQuotaBypassTtl.text
        route.text = listOf(b.chipTetherWifi, b.chipTetherUsb, b.chipTetherBluetooth)
            .filter { it.isVisible && it.isChecked }
            .joinToString(" + ") { it.text }.ifBlank { str(R.string.share_flow_none) }
    }

    fun render(state: ShareState, pref: SharePreference, vpn: Boolean, enabled: Boolean,
               portAndAuth: String, environment: ShareEnvironment) {
        val active = state as? ShareState.Active
        starting = state is ShareState.Starting
        sharing = active != null
        motion.update(resumed && sharePage, starting, sharing)
        val shizukuReady = environment.shizukuRunning && environment.shizukuGranted
        val backend = active?.method ?: when (val result = HotspotShareSelector.resolve(pref, environment)) {
            is ShareSelection.Chosen -> result.method
            is ShareSelection.Unavailable -> result.requested
        }
        network(online, deviceCount)
        node(1, "VPN", vpn)
        node(2, when (backend) {
            ShareMethod.ROOT -> "Root"
            ShareMethod.SHIZUKU -> "Shizuku"
            ShareMethod.LAN_PROXY -> str(R.string.share_flow_proxy)
        }, active != null)
        description.text = when {
            active != null || state !is ShareState.Off -> b.badgeShareStatus.text
            !vpn -> str(R.string.share_flow_offline)
            else -> str(R.string.share_flow_waiting)
        }
        title.text = when (state) {
            is ShareState.Off -> str(R.string.share_flow_idle)
            is ShareState.Active -> str(R.string.share_flow_active)
            else -> b.badgeShareStatus.text
        }
        description.isVisible = state is ShareState.Off || active != null
        detail.isVisible = backend == ShareMethod.LAN_PROXY
        detail.text = portAndAuth
        if (lastPower != enabled) {
            lastPower = enabled
            power.background = box(if (enabled) accent else soft, 60)
            power.setColorFilter(if (enabled) ColorUtils.blendARGB(card, ink, .05f) else accent)
            power.contentDescription = str(if (enabled) R.string.hotspot_share_btn_stop else R.string.hotspot_share_btn_start)
            power.isSelected = enabled
        }
        val show = b.layoutShizukuDash.isVisible
        val grant = show && b.btnDashGrantShizuku.isVisible
        val revive = show && b.btnDashReviveAdb.isVisible
        diagnostics.isVisible = show
        b.layoutDashActions.isVisible = active != null && (grant || revive)
        status.text = b.textDashShizukuStatus.text
        (b.textDashShizukuStatus.parent as View).isVisible = false
        status.setTextColor(if (shizukuReady) accent else amber)
        permission.isVisible = (grant || revive) && active == null
        updatePermission()
        updateOptions()
    }

    fun setReviving(busy: Boolean) {
        b.btnDashReviveAdb.isEnabled = !busy
        b.btnDashReviveAdb.setText(
            if (busy) R.string.hotspot_share_dash_reviving else R.string.hotspot_share_dash_btn_revive
        )
        updatePermission()
    }

    private fun updatePermission() {
        if (!permission.isVisible) return
        val grant = b.btnDashGrantShizuku.isVisible
        val busy = !grant && !b.btnDashReviveAdb.isEnabled
        permissionButton.isVisible = !busy
        permissionText.setTextColor(if (busy) accent else amber)
        permissionText.text = str(when {
            busy -> R.string.hotspot_share_dash_reviving
            grant -> R.string.share_flow_grant
            else -> R.string.share_flow_revive
        })
        val target = if (grant) b.btnDashGrantShizuku else b.btnDashReviveAdb
        permissionButton.text = if (grant) str(R.string.share_flow_allow) else target.text
        permissionButton.click { if (target.isEnabled) target.performClick() }
    }
}
