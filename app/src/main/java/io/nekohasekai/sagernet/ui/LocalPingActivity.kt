package io.nekohasekai.sagernet.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.ImageButton
import android.widget.ImageView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import io.nekohasekai.sagernet.utils.Theme
import android.net.ConnectivityManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.text.InputType
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.nekohasekai.sagernet.databinding.PingOptionsBinding
import io.nekohasekai.sagernet.database.DataStore
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.isVisible
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.utils.toolbox.IpLookupEngine
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.databinding.ActivityLocalPingBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.widget.applyListInsets
import io.nekohasekai.sagernet.utils.toolbox.LocalPingEngine
import io.nekohasekai.sagernet.utils.toolbox.PingProtocol
import io.nekohasekai.sagernet.utils.toolbox.PingSample
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class LocalPingActivity : ThemedActivity(), SagerConnection.Callback {

    private lateinit var binding: ActivityLocalPingBinding
    private val connection = SagerConnection(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
    private var pingJob: Job? = null
    private val samples = mutableListOf<PingSample>()
    private var lastProtocol: PingProtocol = PingProtocol.TCP
    private var lastPort: Int = 443
    private var customCount: Int? = null
    private var customIntervalMs: Long? = null
    private var customPayloadSize: Int? = null
    private var copyAction: ExpressiveSettingsHelper.FloatingPillAction? = null
    private var clearAction: ExpressiveSettingsHelper.FloatingPillAction? = null

    private var selectedProto: PingProtocol = PingProtocol.TCP
    private var directPhysicalEnabled = !DataStore.serviceState.connected
    private lateinit var options: PingOptionsBinding
    private var lastHost = ""
    private var running = false
    private var lastDirect = true
    private var lastCount = 0
    private lateinit var destination: TextView
    private lateinit var proxyNode: TextView
    private lateinit var secondWire: View
    private var selectedCountOption: CountOption = CountOption.COUNT_10
    private var selectedIntervalOption: IntervalOption = IntervalOption.INTERVAL_500
    private var selectedSizeOption: SizeOption = SizeOption.SIZE_56

    private enum class CountOption { COUNT_5, COUNT_10, COUNT_25, COUNT_INF, COUNT_CUSTOM }
    private enum class IntervalOption { INTERVAL_200, INTERVAL_500, INTERVAL_1000, INTERVAL_CUSTOM }
    private enum class SizeOption { SIZE_32, SIZE_56, SIZE_1472, SIZE_CUSTOM }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLocalPingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_local_ping),
        )
        copyAction = header?.addActionButton(
            this,
            R.drawable.ic_content_copy,
            getString(R.string.action_copy),
        ) {
            if (samples.isEmpty()) return@addActionButton
            val report = LocalPingEngine.formatReport(lastHost, lastPort, lastProtocol, samples)
            val ok = SagerNet.trySetPrimaryClip(report)
            Toast.makeText(
                this,
                if (ok) R.string.grp_copied else R.string.action_export_err,
                Toast.LENGTH_SHORT,
            ).show()
        }
        clearAction = header?.addActionButton(
            this,
            R.drawable.ic_baseline_delete_24,
            getString(R.string.ping_clear),
        ) {
            if (pingJob?.isActive == true) stopPing()
            samples.clear()
            refreshStatsAndLog()
        }
        copyAction?.container?.visibility = View.GONE
        clearAction?.container?.visibility = View.GONE
        options = PingOptionsBinding.inflate(layoutInflater)
        styleUi()
        setupProtocolPills()
        setupParamPills()
        setupRoute()
        val sheet = pingSheet(R.string.ping_options, options.root)
        binding.options.setOnClickListener { sheet.show() }
        binding.editHost.doAfterTextChanged { updateRoute() }
        binding.editPort.doAfterTextChanged { updateRoute() }
        refreshStatsAndLog()

        binding.btnStartStop.setOnClickListener {
            if (pingJob?.isActive == true) {
                stopPing()
            } else {
                startPing()
            }
        }

        binding.btnPresets.setOnClickListener {
            val local = IpLookupEngine.detectLocalNetworkInfo(getSystemService(ConnectivityManager::class.java))
            val presets = (listOf(
                "1.1.1.1" to "Cloudflare DNS",
                "8.8.8.8" to "Google DNS",
                "9.9.9.9" to "Quad9 DNS",
                "google.com" to "Google",
                "github.com" to "GitHub",
                "1.0.0.1" to "Cloudflare DNS",
                local.gateway to getString(R.string.ip_lookup_local_gateway),
            ) + local.dnsServers.map { it to "DNS" }).filter { it.first.isNotBlank() }.distinctBy { it.first }
            val current = binding.editHost.text?.toString().orEmpty().trim()
            val selectedIdx = presets.indexOfFirst { it.first.equals(current, ignoreCase = true) }
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val dialog = pingSheet(R.string.ping_targets, list)
            presets.forEachIndexed { index, (host, description) ->
                val icon = when (host) {
                    "1.1.1.1", "1.0.0.1" -> R.drawable.ic_platform_cloudflare
                    "8.8.8.8", "google.com" -> R.drawable.ic_platform_google
                    "github.com" -> R.drawable.ic_platform_github
                    local.gateway -> R.drawable.ic_hardware_router
                    else -> R.drawable.ic_action_dns
                }
                val row = targetRow(host, description, icon, index == selectedIdx)
                row.setOnClickListener {
                    binding.editHost.setText(host)
                    binding.editHost.setSelection(host.length)
                    dialog.dismiss()
                }
                list.addView(row)
            }
            dialog.show()
        }
    }

    private fun pingSheet(title: Int, content: View): BottomSheetDialog {
        val dialog = BottomSheetDialog(this)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Theme.resolveCardBackground(this@LocalPingActivity))
                cornerRadius = dp2px(26).toFloat()
            }
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(dp2px(16) + bars.left, dp2px(10), dp2px(16) + bars.right, dp2px(18) + bars.bottom)
                insets
            }
        }
        panel.addView(View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp2px(2).toFloat()
                setColor(ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorSecondary), 100))
            }
        }, LinearLayout.LayoutParams(dp2px(36), dp2px(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        panel.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp2px(5), dp2px(6), 0, dp2px(10))
            addView(TextView(context).apply {
                setText(title)
                textSize = 20f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(getColorAttr(android.R.attr.textColorPrimary))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_navigation_close)
                contentDescription = getString(R.string.navigation_close)
                setColorFilter(getColorAttr(android.R.attr.textColorSecondary))
                background = null
                setOnClickListener { dialog.dismiss() }
            }, dp2px(44), dp2px(44))
        })
        panel.addView(NestedScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, -2, 1f))
        dialog.setContentView(panel)
        dialog.behavior.skipCollapsed = true
        dialog.setOnShowListener {
            dialog.behavior.maxHeight = (binding.root.height * 0.86f).toInt()
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            panel.requestLayout()
        }
        return dialog
    }

    private fun targetRow(host: String, description: String, icon: Int, selected: Boolean): LinearLayout {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val ink = getColorAttr(android.R.attr.textColorPrimary)
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp2px(60)
            isSelected = selected
            setPadding(dp2px(12), dp2px(8), dp2px(12), dp2px(8))
            if (selected) background = GradientDrawable().apply {
                setColor(ColorUtils.setAlphaComponent(accent, 30))
                cornerRadius = dp2px(16).toFloat()
            }
            addView(ImageView(context).apply {
                setImageResource(icon)
                when (icon) {
                    R.drawable.ic_action_dns, R.drawable.ic_hardware_router -> setColorFilter(accent)
                    R.drawable.ic_platform_github -> setColorFilter(ink)
                }
            }, dp2px(26), dp2px(26))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp2px(14), 0, dp2px(8), 0)
                addView(TextView(context).apply {
                    text = host
                    textSize = 15f
                    setTextColor(if (selected) accent else ink)
                    typeface = Typeface.DEFAULT_BOLD
                })
                addView(TextView(context).apply {
                    text = description
                    textSize = 12.5f
                    setTextColor(getColorAttr(android.R.attr.textColorSecondary))
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (selected) addView(TextView(context).apply {
                text = "✓"
                textSize = 20f
                setTextColor(accent)
            })
        }
    }

    override fun onStart() {
        super.onStart()
        connection.connect(this, this)
    }

    override fun onStop() {
        connection.disconnect(this)
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        pingJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollLocalPing.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardControls, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardMetrics, cornerRadiusDp = 24f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardLog, cornerRadiusDp = 24f)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)
        val hPad = dp2px(14)
        listOf(binding.editHost, binding.editPort).forEach { edit ->
            ExpressiveSettingsHelper.styleExpressiveNestedBox(edit, cornerRadiusDp = 16f)
            edit.setPadding(hPad, 0, hPad, 0)
        }
        val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
        val trackTint = android.content.res.ColorStateList.valueOf(trackBgColor)
        listOf(
            binding.groupProtocol,
            options.trackCount,
            options.trackInterval,
            options.trackSize,
        ).forEach { track ->
            track.backgroundTintList = trackTint
        }

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
    }

    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) = Unit

    override fun onServiceConnected(service: ISagerNetService) = Unit

    private fun selectedProtocol(): PingProtocol = selectedProto

    private fun setupProtocolPills() {
        binding.btnProtoTcp.setOnClickListener { selectProtocol(PingProtocol.TCP) }
        binding.btnProtoUdp.setOnClickListener { selectProtocol(PingProtocol.UDP) }
        binding.btnProtoIcmp.setOnClickListener { selectProtocol(PingProtocol.ICMP) }
        selectProtocol(selectedProto)
    }

    private fun selectProtocol(proto: PingProtocol) {
        selectedProto = proto
        val protoViews = listOf(binding.btnProtoTcp, binding.btnProtoUdp, binding.btnProtoIcmp)
        val selectedView = when (proto) {
            PingProtocol.TCP -> binding.btnProtoTcp
            PingProtocol.UDP -> binding.btnProtoUdp
            PingProtocol.ICMP -> binding.btnProtoIcmp
        }
        updatePillTrackSelection(protoViews, selectedView, boldOnlySelected = false)
        if (::destination.isInitialized) updateRoute()
        binding.editPort.visibility = if (proto == PingProtocol.ICMP) View.GONE else View.VISIBLE
        if (proto == PingProtocol.UDP && binding.editPort.text?.toString() == "443") {
            binding.editPort.setText("53")
        } else if (proto == PingProtocol.TCP && binding.editPort.text?.toString() == "53") {
            binding.editPort.setText("443")
        }
    }

    private fun setupParamPills() {
        options.optCount5.setOnClickListener { selectedCountOption = CountOption.COUNT_5; updateCountPills() }
        options.optCount10.setOnClickListener { selectedCountOption = CountOption.COUNT_10; updateCountPills() }
        options.optCount25.setOnClickListener { selectedCountOption = CountOption.COUNT_25; updateCountPills() }
        options.optCountContinuous.setOnClickListener { selectedCountOption = CountOption.COUNT_INF; updateCountPills() }
        options.optCountCustom.setOnClickListener {
            showNumericInputDialog(
                title = getString(R.string.ping_param_count),
                initialValue = (customCount ?: selectedCount()).let { if (it == 0) 10 else it }.toString(),
                min = 1,
                max = 500,
            ) { value ->
                customCount = value
                selectedCountOption = CountOption.COUNT_CUSTOM
                updateCountPills()
            }
        }

        options.optInterval200.setOnClickListener { selectedIntervalOption = IntervalOption.INTERVAL_200; updateIntervalPills() }
        options.optInterval500.setOnClickListener { selectedIntervalOption = IntervalOption.INTERVAL_500; updateIntervalPills() }
        options.optInterval1000.setOnClickListener { selectedIntervalOption = IntervalOption.INTERVAL_1000; updateIntervalPills() }
        options.optIntervalCustom.setOnClickListener {
            showNumericInputDialog(
                title = "${getString(R.string.ping_param_interval)} (ms)",
                initialValue = (customIntervalMs ?: selectedIntervalMs()).toString(),
                min = 100,
                max = 5000,
            ) { value ->
                customIntervalMs = value.toLong()
                selectedIntervalOption = IntervalOption.INTERVAL_CUSTOM
                updateIntervalPills()
            }
        }

        options.optSize32.setOnClickListener { selectedSizeOption = SizeOption.SIZE_32; updateSizePills() }
        options.optSize56.setOnClickListener { selectedSizeOption = SizeOption.SIZE_56; updateSizePills() }
        options.optSize1472.setOnClickListener { selectedSizeOption = SizeOption.SIZE_1472; updateSizePills() }
        options.optSizeCustom.setOnClickListener {
            showNumericInputDialog(
                title = "${getString(R.string.ping_param_size)} (B)",
                initialValue = (customPayloadSize ?: selectedPayloadSize()).toString(),
                min = 8,
                max = 1472,
            ) { value ->
                customPayloadSize = value
                selectedSizeOption = SizeOption.SIZE_CUSTOM
                updateSizePills()
            }
        }

        updateCountPills()
        updateIntervalPills()
        updateSizePills()
    }

    private fun updateCountPills() {
        val countViews = listOf(
            options.optCount5,
            options.optCount10,
            options.optCount25,
            options.optCountContinuous,
            options.optCountCustom,
        )
        val selectedView = when (selectedCountOption) {
            CountOption.COUNT_5 -> options.optCount5
            CountOption.COUNT_10 -> options.optCount10
            CountOption.COUNT_25 -> options.optCount25
            CountOption.COUNT_INF -> options.optCountContinuous
            CountOption.COUNT_CUSTOM -> options.optCountCustom
        }
        updatePillTrackSelection(countViews, selectedView)
        updateSummary()
    }

    private fun updateIntervalPills() {
        val intervalViews = listOf(
            options.optInterval200,
            options.optInterval500,
            options.optInterval1000,
            options.optIntervalCustom,
        )
        val selectedView = when (selectedIntervalOption) {
            IntervalOption.INTERVAL_200 -> options.optInterval200
            IntervalOption.INTERVAL_500 -> options.optInterval500
            IntervalOption.INTERVAL_1000 -> options.optInterval1000
            IntervalOption.INTERVAL_CUSTOM -> options.optIntervalCustom
        }
        updatePillTrackSelection(intervalViews, selectedView)
        updateSummary()
    }

    private fun updateSizePills() {
        val sizeViews = listOf(
            options.optSize32,
            options.optSize56,
            options.optSize1472,
            options.optSizeCustom,
        )
        val selectedView = when (selectedSizeOption) {
            SizeOption.SIZE_32 -> options.optSize32
            SizeOption.SIZE_56 -> options.optSize56
            SizeOption.SIZE_1472 -> options.optSize1472
            SizeOption.SIZE_CUSTOM -> options.optSizeCustom
        }
        updatePillTrackSelection(sizeViews, selectedView)
        updateSummary()
    }

    private fun updatePillTrackSelection(
        views: List<View>,
        selectedView: View,
        boldOnlySelected: Boolean = true,
    ) {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val selectedBgColor = ColorUtils.setAlphaComponent(accent, 45)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)

        views.forEach { v ->
            val isSelected = (v == selectedView)
            v.isSelected = isSelected
            if (isSelected) {
                v.setBackgroundResource(R.drawable.bg_ping_pill_selected)
                v.backgroundTintList = android.content.res.ColorStateList.valueOf(selectedBgColor)
                if (v is TextView) {
                    v.setTextColor(accent)
                    if (boldOnlySelected) {
                        v.setTypeface(null, Typeface.BOLD)
                    }
                } else if (v is android.widget.ImageView) {
                    v.imageTintList = android.content.res.ColorStateList.valueOf(accent)
                }
            } else {
                v.background = null
                v.backgroundTintList = null
                if (v is TextView) {
                    v.setTextColor(secondaryInk)
                    if (boldOnlySelected) {
                        v.setTypeface(null, Typeface.NORMAL)
                    }
                } else if (v is android.widget.ImageView) {
                    v.imageTintList = android.content.res.ColorStateList.valueOf(secondaryInk)
                }
            }
        }
    }

    private fun showNumericInputDialog(
        title: String,
        initialValue: String,
        min: Int,
        max: Int,
        onConfirm: (Int) -> Unit,
    ) {
        val primaryText = getColorAttr(android.R.attr.textColorPrimary)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp2px(20)
            setPadding(p, p, p, dp2px(16))
        }
        container.addView(TextView(this).apply {
            text = title
            textSize = 18f
            setTextColor(primaryText)
        })
        val edit = TextInputEditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(initialValue)
            setSelection(text?.length ?: 0)
        }
        val til = TextInputLayout(this).apply {
            hint = "$min – $max"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp2px(12) }
            addView(edit)
        }
        container.addView(til)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp2px(16) }
        }
        val cancelBtn = MaterialButton(this).apply {
            text = getString(android.R.string.cancel)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp2px(8) }
        }
        val okBtn = MaterialButton(this).apply {
            text = getString(android.R.string.ok)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        ExpressiveSettingsHelper.styleOutlinedButton(cancelBtn)
        ExpressiveSettingsHelper.stylePrimaryButton(okBtn)
        btnRow.addView(cancelBtn)
        btnRow.addView(okBtn)
        container.addView(btnRow)

        val dialog = createExpressiveFloatingDialog(this, container)
        cancelBtn.setOnClickListener { dialog.dismiss() }
        okBtn.setOnClickListener {
            val parsed = edit.text?.toString()?.trim()?.toIntOrNull()
            if (parsed == null || parsed !in min..max) {
                til.error = "$min – $max"
                return@setOnClickListener
            }
            onConfirm(parsed)
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun selectedCount(): Int = when (selectedCountOption) {
        CountOption.COUNT_5 -> 5
        CountOption.COUNT_10 -> 10
        CountOption.COUNT_25 -> 25
        CountOption.COUNT_INF -> 0
        CountOption.COUNT_CUSTOM -> customCount ?: 10
    }

    private fun selectedIntervalMs(): Long = when (selectedIntervalOption) {
        IntervalOption.INTERVAL_200 -> 200L
        IntervalOption.INTERVAL_500 -> 500L
        IntervalOption.INTERVAL_1000 -> 1000L
        IntervalOption.INTERVAL_CUSTOM -> customIntervalMs ?: 500L
    }

    private fun selectedPayloadSize(): Int = when (selectedSizeOption) {
        SizeOption.SIZE_32 -> 32
        SizeOption.SIZE_56 -> 56
        SizeOption.SIZE_1472 -> 1472
        SizeOption.SIZE_CUSTOM -> customPayloadSize ?: 56
    }

    private fun updateSummary() {
        val count = selectedCount().takeIf { it > 0 }?.toString() ?: "∞"
        options.labelCount.text = "${getString(R.string.ping_param_count)}  ·  $count"
        options.labelInterval.text = "${getString(R.string.ping_param_interval)}  ·  ${selectedIntervalMs()} ms"
        options.labelSize.text = "${getString(R.string.ping_param_size)}  ·  ${selectedPayloadSize()} B"
        binding.paramsSummary.text = getString(R.string.ping_summary, count, selectedIntervalMs(), selectedPayloadSize())
    }

    private fun setupRoute() {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        fun node(icon: Int, name: String): TextView {
            val image = androidx.appcompat.content.res.AppCompatResources.getDrawable(this, icon)!!.mutate()
            image.setBounds(0, 0, dp2px(28), dp2px(28))
            image.setTint(accent)
            val circle = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(ColorUtils.setAlphaComponent(accent, 40))
                setStroke(dp2px(1), ColorUtils.setAlphaComponent(accent, 120))
            }
            val badge = android.graphics.drawable.LayerDrawable(arrayOf(circle, image)).apply {
                val inset = dp2px(11)
                setLayerInset(1, inset, inset, inset, inset)
                setBounds(0, 0, dp2px(50), dp2px(50))
            }
            return TextView(this).apply {
                text = name
                textSize = 12f
                gravity = Gravity.CENTER
                setCompoundDrawables(null, badge, null, null)
                compoundDrawablePadding = dp2px(7)
                binding.topology.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        fun wire() = View(this).apply {
            setBackgroundColor(ColorUtils.setAlphaComponent(accent, 150))
            binding.topology.addView(this, LinearLayout.LayoutParams(0, dp2px(2), 0.45f).apply {
                topMargin = dp2px(24)
            })
        }
        node(R.drawable.ic_communication_phonelink_ring, getString(R.string.ping_phone))
        wire()
        proxyNode = node(R.drawable.ic_adblock_shield_24, getString(R.string.reach_proxy))
        secondWire = wire()
        destination = node(R.drawable.baseline_public_24, "")
        binding.direct.setOnClickListener { directPhysicalEnabled = true; updateRoute() }
        binding.proxy.setOnClickListener { directPhysicalEnabled = false; updateRoute() }
        updateRoute()
    }

    private fun updateRoute() {
        val button = if (directPhysicalEnabled) binding.direct else binding.proxy
        updatePillTrackSelection(listOf(binding.direct, binding.proxy), button)
        val measured = running || samples.isNotEmpty()
        val direct = if (measured) lastDirect else directPhysicalEnabled
        val host = if (measured) lastHost else binding.editHost.text.toString()
        val port = if (measured) lastPort.toString() else binding.editPort.text.toString()
        val protocol = if (measured) lastProtocol else selectedProto
        destination.text = if (protocol == PingProtocol.ICMP) host else "$host:$port"
        proxyNode.isVisible = !direct
        secondWire.isVisible = !direct
    }

    private fun startPing() {
        val host = binding.editHost.text?.toString().orEmpty().trim()
        if (host.isEmpty()) {
            showUserMessage(this, R.string.ping_empty_host_error, Toast.LENGTH_SHORT)
            return
        }
        val protocol = selectedProtocol()
        val port = if (protocol == PingProtocol.ICMP) 0 else binding.editPort.text.toString().toIntOrNull() ?: 0
        if (protocol != PingProtocol.ICMP && port !in 1..65535) {
            binding.editPort.error = getString(R.string.ping_invalid_port)
            return
        }
        if (directPhysicalEnabled && DataStore.killSwitch) {
            showUserMessage(this, R.string.reach_blocked, Toast.LENGTH_SHORT)
            return
        }
        if (!directPhysicalEnabled && IpLookupEngine.findVpnNetwork(getSystemService(ConnectivityManager::class.java)) == null) {
            showUserMessage(this, R.string.ping_vpn_required, Toast.LENGTH_SHORT)
            return
        }
        lastHost = host
        lastDirect = directPhysicalEnabled
        lastCount = selectedCount()
        lastProtocol = protocol
        lastPort = port
        val count = selectedCount()
        val intervalMs = selectedIntervalMs()
        val payloadSize = selectedPayloadSize()
        val direct = directPhysicalEnabled
        val cm = getSystemService(ConnectivityManager::class.java)

        samples.clear()
        binding.progressIndicator.visibility = View.VISIBLE
        binding.btnStartStop.setText(R.string.ping_stop)

        pingJob?.cancel()
        running = true
        refreshStatsAndLog()
        pingJob = lifecycleScope.launch {
            LocalPingEngine.startPing(
                host = host,
                port = port,
                protocol = protocol,
                count = count,
                intervalMs = intervalMs,
                timeoutMs = 2500,
                directPhysical = direct,
                connectivity = cm,
                payloadSize = payloadSize,
            ).collect { sample ->
                samples.add(sample)
                refreshStatsAndLog()
            }
            finishPing()
        }
    }

    private fun stopPing() {
        pingJob?.cancel()
        pingJob = null
        finishPing()
    }

    private fun finishPing() {
        running = false
        binding.progressIndicator.visibility = View.GONE
        binding.btnStartStop.setText(R.string.ping_go)
        refreshStatsAndLog()
    }

    private fun refreshStatsAndLog() {
        val hasSamples = samples.isNotEmpty()
        binding.cardMetrics.isVisible = hasSamples
        binding.cardLog.isVisible = hasSamples
        updateRoute()
        val last = samples.lastOrNull()
        binding.latest.text = when {
            last == null -> if (running) "…" else "— ms"
            last.success -> String.format("%.1f ms", last.rttMs)
            else -> getString(R.string.ping_stat_loss)
        }
        binding.runState.text = when {
            running -> getString(R.string.ping_measuring, samples.size, lastCount.takeIf { it > 0 }?.toString() ?: "∞")
            hasSamples -> getString(R.string.ping_finished, samples.size)
            else -> getString(R.string.reach_ready)
        }
        copyAction?.container?.visibility = if (hasSamples) View.VISIBLE else View.GONE
        clearAction?.container?.visibility = if (hasSamples) View.VISIBLE else View.GONE

        binding.chartRtt.setSamples(samples)
        val stats = LocalPingEngine.computeStats(samples)
        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorWarning = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)

        binding.latest.setTextColor(when {
            last == null -> secondaryInk
            last.success -> latencyColor(last.rttMs, colorSuccess, colorWarning, colorError)
            else -> colorError
        })
        if (stats.sent == 0) {
            binding.textStatAvg.text = "-"
            binding.textStatAvg.setTextColor(primaryInk)
            binding.textStatMinmax.text = "-"
            binding.textStatJitter.text = "-"
            binding.textStatLoss.text = "-"
            binding.textStatLoss.setTextColor(primaryInk)
        } else if (stats.received == 0) {
            binding.textStatAvg.text = "-"
            binding.textStatAvg.setTextColor(primaryInk)
            binding.textStatMinmax.text = "-"
            binding.textStatJitter.text = "-"
            binding.textStatLoss.text = String.format("%.0f%%", stats.lossPercent)
            binding.textStatLoss.setTextColor(colorError)
        } else {
            binding.textStatAvg.text = String.format("%.1f ms", stats.avgMs)
            binding.textStatAvg.setTextColor(latencyColor(stats.avgMs, colorSuccess, colorWarning, colorError))
            binding.textStatMinmax.text = String.format("%.0f/%.0f ms", stats.minMs, stats.maxMs)
            binding.textStatJitter.text = String.format("%.1f ms", stats.jitterMs)
            binding.textStatLoss.text = String.format("%.0f%%", stats.lossPercent)
            binding.textStatLoss.setTextColor(
                when {
                    stats.lossPercent <= 0.0 -> colorSuccess
                    stats.lossPercent < 50.0 -> colorWarning
                    else -> colorError
                },
            )
        }

        binding.containerSamples.removeAllViews()
        val recent = samples.asReversed().take(20)
        recent.forEach { sample ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp2px(5), 0, dp2px(5))
            }
            val dotColor = if (sample.success) {
                latencyColor(sample.rttMs, colorSuccess, colorWarning, colorError)
            } else {
                colorError
            }
            val dotView = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(8), dp2px(8)).apply {
                    marginEnd = dp2px(8)
                }
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(dotColor)
                }
            }
            val seqTv = TextView(this).apply {
                text = "#${sample.seq}"
                textSize = 12.5f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(secondaryInk)
                setPadding(0, 0, dp2px(8), 0)
            }
            val detailText = buildString {
                if (lastProtocol == PingProtocol.ICMP) {
                    if (sample.ttl > 0) {
                        append("TTL ").append(sample.ttl).append(" · ")
                    } else if (sample.detail.isNotBlank()) {
                        append(sample.detail).append(" · ")
                    }
                    append(sample.payloadSize).append(" B")
                } else {
                    append(lastProtocol.name).append(':').append(lastPort)
                    append(" · ").append(sample.payloadSize).append(" B")
                }
            }
            val detailTv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = detailText
                textSize = 12.5f
                fontFeatureSettings = "tnum"
                setTextColor(secondaryInk)
            }
            val rttTv = TextView(this).apply {
                text = if (sample.success) String.format("%.1f ms", sample.rttMs) else "TIMEOUT"
                textSize = 13f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(dotColor)
            }
            row.addView(dotView)
            row.addView(seqTv)
            row.addView(detailTv)
            row.addView(rttTv)
            binding.containerSamples.addView(row)
        }
    }

    private fun latencyColor(ms: Double, success: Int, warning: Int, error: Int): Int = when {
        ms < 100.0 -> success
        ms < 250.0 -> warning
        else -> error
    }
}
