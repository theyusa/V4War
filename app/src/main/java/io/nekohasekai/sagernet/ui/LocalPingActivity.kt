package io.nekohasekai.sagernet.ui

import android.graphics.Typeface
import android.net.ConnectivityManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.text.InputType
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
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
    private var directPhysicalEnabled: Boolean = false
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
            val host = binding.editHost.text?.toString().orEmpty().trim().ifEmpty { "1.1.1.1" }
            val proto = selectedProtocol()
            val port = binding.editPort.text?.toString()?.toIntOrNull()
                ?: if (proto == PingProtocol.UDP) 53 else 443
            val report = LocalPingEngine.formatReport(host, port, proto, samples)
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
            HomeTool.PING.clear()
            refreshStatsAndLog()
        }
        copyAction?.container?.visibility = View.GONE
        clearAction?.container?.visibility = View.GONE
        styleUi()
        renderQuickTargets()
        setupProtocolPills()
        setupParamPills()
        setupDirectPhysicalButton()

        binding.btnStartStop.setOnClickListener {
            if (pingJob?.isActive == true) {
                stopPing()
                publishPingSummary()
            } else {
                startPing()
            }
        }

        binding.btnPresets.setOnClickListener {
            val presets = listOf(
                "1.1.1.1" to "Cloudflare DNS",
                "8.8.8.8" to "Google DNS",
                "9.9.9.9" to "Quad9 DNS",
                "google.com" to "Google",
                "github.com" to "GitHub",
            )
            val current = binding.editHost.text?.toString().orEmpty().trim()
            val selectedIdx = presets.indexOfFirst { it.first.equals(current, ignoreCase = true) }
            showExpressiveChoiceSheet(
                context = this,
                title = getString(R.string.tools_quick_presets),
                options = presets.map { (host, desc) ->
                    ExpressiveChoiceOption(
                        label = host,
                        description = desc,
                        iconRes = R.drawable.ic_test_latency_24,
                    )
                },
                selectedIndex = selectedIdx,
            ) { idx ->
                binding.editHost.setText(presets[idx].first)
                binding.editHost.setSelection(presets[idx].first.length)
            }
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
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardEmptyState, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconEmptyPing, R.drawable.ic_baseline_multiline_chart_24)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardMetrics, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardLog, cornerRadiusDp = 20f)
        listOf(
            binding.tileStatAvg,
            binding.tileStatLoss,
            binding.tileStatMinmax,
            binding.tileStatJitter,
        ).forEach { ExpressiveSettingsHelper.styleExpressiveNestedBox(it, cornerRadiusDp = 14f, strokeAlpha = 160) }
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconPing, R.drawable.ic_test_latency_24)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnPresets)
        ExpressiveSettingsHelper.styleExpressiveChips(binding.root)

        val hPad = dp2px(14)
        listOf(binding.editHost, binding.editPort).forEach { edit ->
            ExpressiveSettingsHelper.styleExpressiveNestedBox(edit, cornerRadiusDp = 16f)
            edit.setPadding(hPad, 0, hPad, 0)
        }
        ExpressiveSettingsHelper.styleExpressiveNestedBox(
            binding.boxParamsContainer,
            cornerRadiusDp = 20f,
            strokeAlpha = 140,
        )

        val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
        val trackTint = android.content.res.ColorStateList.valueOf(trackBgColor)
        listOf(
            binding.groupProtocol,
            binding.trackCount,
            binding.trackInterval,
            binding.trackSize,
        ).forEach { track ->
            track.backgroundTintList = trackTint
        }

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        updateDirectPhysicalButton()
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
        binding.editPort.visibility = if (proto == PingProtocol.ICMP) View.GONE else View.VISIBLE
        if (proto == PingProtocol.UDP && binding.editPort.text?.toString() == "443") {
            binding.editPort.setText("53")
        } else if (proto == PingProtocol.TCP && binding.editPort.text?.toString() == "53") {
            binding.editPort.setText("443")
        }
    }

    private fun renderQuickTargets() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val localInfo = IpLookupEngine.detectLocalNetworkInfo(cm)
        val targets = linkedMapOf<String, String>()
        if (localInfo.gateway.isNotBlank()) {
            targets[localInfo.gateway] = "${getString(R.string.ip_lookup_local_gateway)} ${localInfo.gateway}"
        }
        for (dns in localInfo.dnsServers) {
            if (!dns.contains(':') && !targets.containsKey(dns)) {
                targets[dns] = "DNS $dns"
            }
        }
        if (!targets.containsKey("1.1.1.1")) targets["1.1.1.1"] = "DNS 1.1.1.1"
        if (!targets.containsKey("1.0.0.1")) targets["1.0.0.1"] = "DNS 1.0.0.1"

        binding.chipGroupQuickTargets.removeAllViews()
        for ((host, label) in targets) {
            val chip = Chip(this).apply {
                text = label
                isCheckable = false
                setOnClickListener {
                    binding.editHost.setText(host)
                    binding.editHost.setSelection(host.length)
                }
            }
            ExpressiveSettingsHelper.styleExpressiveChip(chip)
            binding.chipGroupQuickTargets.addView(chip)
        }
    }

    private fun setupParamPills() {
        binding.optCount5.setOnClickListener { selectedCountOption = CountOption.COUNT_5; updateCountPills() }
        binding.optCount10.setOnClickListener { selectedCountOption = CountOption.COUNT_10; updateCountPills() }
        binding.optCount25.setOnClickListener { selectedCountOption = CountOption.COUNT_25; updateCountPills() }
        binding.optCountContinuous.setOnClickListener { selectedCountOption = CountOption.COUNT_INF; updateCountPills() }
        binding.optCountCustom.setOnClickListener {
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

        binding.optInterval200.setOnClickListener { selectedIntervalOption = IntervalOption.INTERVAL_200; updateIntervalPills() }
        binding.optInterval500.setOnClickListener { selectedIntervalOption = IntervalOption.INTERVAL_500; updateIntervalPills() }
        binding.optInterval1000.setOnClickListener { selectedIntervalOption = IntervalOption.INTERVAL_1000; updateIntervalPills() }
        binding.optIntervalCustom.setOnClickListener {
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

        binding.optSize32.setOnClickListener { selectedSizeOption = SizeOption.SIZE_32; updateSizePills() }
        binding.optSize56.setOnClickListener { selectedSizeOption = SizeOption.SIZE_56; updateSizePills() }
        binding.optSize1472.setOnClickListener { selectedSizeOption = SizeOption.SIZE_1472; updateSizePills() }
        binding.optSizeCustom.setOnClickListener {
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
            binding.optCount5,
            binding.optCount10,
            binding.optCount25,
            binding.optCountContinuous,
            binding.optCountCustom,
        )
        val selectedView = when (selectedCountOption) {
            CountOption.COUNT_5 -> binding.optCount5
            CountOption.COUNT_10 -> binding.optCount10
            CountOption.COUNT_25 -> binding.optCount25
            CountOption.COUNT_INF -> binding.optCountContinuous
            CountOption.COUNT_CUSTOM -> binding.optCountCustom
        }
        updatePillTrackSelection(countViews, selectedView)
    }

    private fun updateIntervalPills() {
        val intervalViews = listOf(
            binding.optInterval200,
            binding.optInterval500,
            binding.optInterval1000,
            binding.optIntervalCustom,
        )
        val selectedView = when (selectedIntervalOption) {
            IntervalOption.INTERVAL_200 -> binding.optInterval200
            IntervalOption.INTERVAL_500 -> binding.optInterval500
            IntervalOption.INTERVAL_1000 -> binding.optInterval1000
            IntervalOption.INTERVAL_CUSTOM -> binding.optIntervalCustom
        }
        updatePillTrackSelection(intervalViews, selectedView)
    }

    private fun updateSizePills() {
        val sizeViews = listOf(
            binding.optSize32,
            binding.optSize56,
            binding.optSize1472,
            binding.optSizeCustom,
        )
        val selectedView = when (selectedSizeOption) {
            SizeOption.SIZE_32 -> binding.optSize32
            SizeOption.SIZE_56 -> binding.optSize56
            SizeOption.SIZE_1472 -> binding.optSize1472
            SizeOption.SIZE_CUSTOM -> binding.optSizeCustom
        }
        updatePillTrackSelection(sizeViews, selectedView)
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

    private fun setupDirectPhysicalButton() {
        binding.btnDirectPhysical.setOnClickListener {
            directPhysicalEnabled = !directPhysicalEnabled
            updateDirectPhysicalButton()
        }
    }

    private fun updateDirectPhysicalButton() {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        if (directPhysicalEnabled) {
            binding.btnDirectPhysical.setBackgroundResource(R.drawable.bg_ping_pill_selected)
            binding.btnDirectPhysical.backgroundTintList =
                android.content.res.ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 45))
            binding.iconDirectPhysical.imageTintList = android.content.res.ColorStateList.valueOf(accent)
            binding.textDirectPhysical.setTextColor(accent)
            binding.textDirectPhysical.setTypeface(null, Typeface.BOLD)
        } else {
            val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
            binding.btnDirectPhysical.setBackgroundResource(R.drawable.bg_ping_pill_track)
            binding.btnDirectPhysical.backgroundTintList = android.content.res.ColorStateList.valueOf(trackBgColor)
            binding.iconDirectPhysical.imageTintList = android.content.res.ColorStateList.valueOf(secondaryInk)
            binding.textDirectPhysical.setTextColor(secondaryInk)
            binding.textDirectPhysical.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun startPing() {
        val host = binding.editHost.text?.toString().orEmpty().trim()
        if (host.isEmpty()) {
            Toast.makeText(this, R.string.ping_empty_host_error, Toast.LENGTH_SHORT).show()
            return
        }
        val protocol = selectedProtocol()
        val port = binding.editPort.text?.toString()?.toIntOrNull()
            ?: if (protocol == PingProtocol.UDP) 53 else 443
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
        binding.cardEmptyState.visibility = View.GONE
        binding.cardMetrics.visibility = View.VISIBLE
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
            publishPingSummary()
            binding.progressIndicator.visibility = View.GONE
            binding.btnStartStop.setText(R.string.ping_start)
        }
    }

    private fun publishPingSummary() {
        if (samples.isEmpty()) return
        val finalStats = LocalPingEngine.computeStats(samples)
        HomeTool.PING.record(
            toolLatency(finalStats.avgMs.takeIf { finalStats.received > 0 }),
            String.format("%.0f%%", finalStats.lossPercent),
            finalStats.received.toString() + "/" + finalStats.sent,
        )
    }

    private fun stopPing() {
        pingJob?.cancel()
        pingJob = null
        binding.progressIndicator.visibility = View.GONE
        binding.btnStartStop.setText(R.string.ping_start)
    }

    private fun refreshStatsAndLog() {
        val hasSamples = samples.isNotEmpty()
        val showMetrics = hasSamples || pingJob?.isActive == true
        binding.cardEmptyState.visibility = if (showMetrics) View.GONE else View.VISIBLE
        binding.cardMetrics.visibility = if (showMetrics) View.VISIBLE else View.GONE
        copyAction?.container?.visibility = if (hasSamples) View.VISIBLE else View.GONE
        clearAction?.container?.visibility = if (hasSamples) View.VISIBLE else View.GONE

        binding.chartRtt.setSamples(samples)
        val stats = LocalPingEngine.computeStats(samples)
        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorWarning = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)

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
            binding.textStatLoss.text = String.format("%.0f%% (%d/%d)", stats.lossPercent, stats.received, stats.sent)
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
