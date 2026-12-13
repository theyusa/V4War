package io.nekohasekai.sagernet.ui

import android.graphics.Typeface
import android.net.ConnectivityManager
import android.os.Bundle
import android.text.format.Formatter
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
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.utils.toolbox.IpLookupEngine
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.databinding.ActivityIperfBinding
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.toolbox.Iperf3Direction
import io.nekohasekai.sagernet.utils.toolbox.Iperf3ErrorCode
import io.nekohasekai.sagernet.utils.toolbox.Iperf3Engine
import io.nekohasekai.sagernet.utils.toolbox.Iperf3Phase
import io.nekohasekai.sagernet.utils.toolbox.Iperf3Progress
import io.nekohasekai.sagernet.utils.toolbox.Iperf3Protocol
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class IperfActivity : ThemedActivity() {

    private lateinit var binding: ActivityIperfBinding
    private data class IperfPresetServer(
        val host: String,
        val defaultPort: Int,
        val portRange: IntRange,
        val description: String,
    )

    private val presetServers = listOf(
        IperfPresetServer("iperf3.moji.fr", 5201, 5200..5209, "France · Moji (5200–5209)"),
        IperfPresetServer("bouygues.iperf.fr", 5201, 5200..5209, "France · Bouygues (5200–5209)"),
        IperfPresetServer("ping.online.net", 5201, 5200..5209, "France · Scaleway (5200–5209)"),
        IperfPresetServer("speedtest.uztelecom.uz", 5200, 5200..5209, "Uzbekistan · Uztelecom (5200–5209)"),
        IperfPresetServer("iperf.biznetnetworks.com", 5201, 5201..5203, "Indonesia · Biznet (5201–5203)"),
        IperfPresetServer("speedtest.serverius.net", 5002, 5002..5002, "Netherlands · Serverius (5002)"),
    )

    private var testJob: Job? = null
    private var lastProgress: Iperf3Progress? = null
    private var customParallel: Int? = null
    private var customDurationSec: Int? = null
    private var copyAction: ExpressiveSettingsHelper.FloatingPillAction? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityIperfBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_iperf3),
        )
        copyAction = header?.addActionButton(
            this,
            R.drawable.ic_content_copy,
            getString(R.string.action_copy),
        ) {
            val state = lastProgress ?: return@addActionButton
            val ok = SagerNet.trySetPrimaryClip(Iperf3Engine.formatReport(state))
            Toast.makeText(
                this,
                if (ok) R.string.grp_copied else R.string.action_export_err,
                Toast.LENGTH_SHORT,
            ).show()
        }
        copyAction?.container?.visibility = View.GONE
        styleUi()
        renderQuickTargets()
        setupCustomChips()

        binding.btnStartStop.setOnClickListener {
            if (testJob?.isActive == true) {
                stopTest()
            } else {
                startTest()
            }
        }

        binding.btnPresets.setOnClickListener {
            val current = binding.editHost.text?.toString().orEmpty().trim()
            val selectedIdx = presetServers.indexOfFirst { it.host.equals(current, ignoreCase = true) }
            showExpressiveChoiceSheet(
                context = this,
                title = getString(R.string.iperf3_presets),
                options = presetServers.map { preset ->
                    ExpressiveChoiceOption(
                        label = "${preset.host}:${preset.defaultPort}",
                        description = preset.description,
                        iconRes = R.drawable.ic_baseline_multiline_chart_24,
                    )
                },
                selectedIndex = selectedIdx,
            ) { idx ->
                val preset = presetServers[idx]
                binding.editHost.setText(preset.host)
                binding.editHost.setSelection(preset.host.length)
                binding.editPort.setText(preset.defaultPort.toString())
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        testJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollIperf.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardControls, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardMetrics, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardIntervals, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.boxStats, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconIperf, R.drawable.ic_baseline_multiline_chart_24)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnPresets)
        ExpressiveSettingsHelper.styleExpressiveChips(binding.root)

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.textStatusBadge, accent)
    }

    private fun selectedProtocol(): Iperf3Protocol =
        if (binding.chipProtoUdp.isChecked) Iperf3Protocol.UDP else Iperf3Protocol.TCP

    private fun selectedDirection(): Iperf3Direction =
        if (binding.chipDirDownload.isChecked) Iperf3Direction.DOWNLOAD else Iperf3Direction.UPLOAD

    private fun renderQuickTargets() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val localInfo = IpLookupEngine.detectLocalNetworkInfo(cm)
        val targets = buildList {
            if (localInfo.gateway.isNotBlank()) {
                add(localInfo.gateway to "${getString(R.string.ip_lookup_local_gateway)} ${localInfo.gateway}")
            }
            add("127.0.0.1" to "127.0.0.1")
        }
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

    private fun setupCustomChips() {
        binding.chipPCustom.setOnClickListener {
            showNumericInputDialog(
                title = getString(R.string.iperf3_streams_label),
                initialValue = (customParallel ?: selectedParallel()).toString(),
                min = 1,
                max = 32,
            ) { value ->
                customParallel = value
                binding.chipPCustom.text = "${value}x"
                binding.chipPCustom.isChecked = true
            }
        }
        binding.chipDurCustom.setOnClickListener {
            showNumericInputDialog(
                title = getString(R.string.iperf3_duration_label),
                initialValue = (customDurationSec ?: selectedDuration()).toString(),
                min = 1,
                max = 60,
            ) { value ->
                customDurationSec = value
                binding.chipDurCustom.text = "${value}s"
                binding.chipDurCustom.isChecked = true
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

    private fun selectedParallel(): Int = when {
        binding.chipP1.isChecked -> 1
        binding.chipP8.isChecked -> 8
        binding.chipPCustom.isChecked -> customParallel ?: 4
        else -> 4
    }

    private fun selectedDuration(): Int = when {
        binding.chipDur5.isChecked -> 5
        binding.chipDur30.isChecked -> 30
        binding.chipDurCustom.isChecked -> customDurationSec ?: 10
        else -> 10
    }

    private fun startTest() {
        val rawHost = binding.editHost.text?.toString().orEmpty().trim()
        if (rawHost.isEmpty()) {
            Toast.makeText(this, R.string.ping_empty_host_error, Toast.LENGTH_SHORT).show()
            return
        }
        val (host, parsedPort) = Iperf3Engine.parseHostPort(rawHost, 5201)
        val port = binding.editPort.text?.toString()?.toIntOrNull()?.coerceIn(1, 65535) ?: parsedPort
        val protocol = selectedProtocol()
        val direction = selectedDirection()
        val parallel = selectedParallel()
        val duration = selectedDuration()
        val direct = binding.switchBypassVpn.isChecked
        val cm = getSystemService(ConnectivityManager::class.java)
        val matchedPreset = presetServers.firstOrNull { it.host.equals(host, ignoreCase = true) }
        val fallbackRange = matchedPreset?.portRange ?: if (port in 5200..5209) 5200..5209 else null

        binding.textError.visibility = View.GONE
        binding.containerIntervals.removeAllViews()
        binding.chartSpeed.setSamples(emptyList(), resolveThemeColor(this, androidx.appcompat.R.attr.colorPrimary))
        binding.progressIndicator.visibility = View.VISIBLE
        binding.btnStartStop.setText(R.string.ping_stop)
        copyAction?.container?.visibility = View.GONE

        testJob?.cancel()
        testJob = lifecycleScope.launch {
            Iperf3Engine.runClient(
                host = host,
                port = port,
                protocol = protocol,
                direction = direction,
                parallel = parallel,
                durationSec = duration,
                directPhysical = direct,
                connectivity = cm,
                portFallbackRange = fallbackRange,
            ).collect { progress ->
                lastProgress = progress
                renderProgress(progress)
            }
            binding.progressIndicator.visibility = View.GONE
            binding.btnStartStop.setText(R.string.iperf3_start)
        }
    }

    private fun stopTest() {
        testJob?.cancel()
        testJob = null
        binding.progressIndicator.visibility = View.GONE
        binding.btnStartStop.setText(R.string.iperf3_start)
        binding.textStatusBadge.setText(R.string.iperf3_status_stopped)
    }

    private fun renderProgress(p: Iperf3Progress) {
        val primary = resolveThemeColor(this, androidx.appcompat.R.attr.colorPrimary)
        val tertiary = resolveThemeColor(this, com.google.android.material.R.attr.colorTertiary, androidx.appcompat.R.attr.colorPrimary)
        val errorColor = resolveThemeColor(this, androidx.appcompat.R.attr.colorError)
        val accent = if (p.direction == Iperf3Direction.DOWNLOAD) primary else tertiary

        binding.textLiveSpeed.text = String.format(Locale.US, "%.2f Mbps", p.currentMbps)
        binding.textLiveSpeed.setTextColor(accent)
        binding.chartSpeed.setSamples(p.samples, accent)

        when (p.phase) {
            Iperf3Phase.CONNECTING -> {
                binding.textStatusBadge.setText(R.string.iperf3_status_connecting)
                ExpressiveSettingsHelper.styleExpressiveBadge(binding.textStatusBadge, primary)
            }
            Iperf3Phase.RUNNING -> {
                binding.textStatusBadge.setText(R.string.iperf3_status_running)
                ExpressiveSettingsHelper.styleExpressiveBadge(binding.textStatusBadge, accent)
            }
            Iperf3Phase.DONE -> {
                binding.textStatusBadge.setText(R.string.iperf3_status_done)
                ExpressiveSettingsHelper.styleExpressiveBadge(binding.textStatusBadge, primary)
            }
            Iperf3Phase.ERROR -> {
                binding.textStatusBadge.setText(R.string.iperf3_status_error)
                ExpressiveSettingsHelper.styleExpressiveBadge(binding.textStatusBadge, errorColor)
            }
        }

        copyAction?.container?.visibility = View.VISIBLE
        if (binding.editPort.text?.toString()?.toIntOrNull() != p.port) {
            binding.editPort.setText(p.port.toString())
        }
        if (p.error.isNotBlank()) {
            binding.textError.visibility = View.VISIBLE
            binding.textError.text = formatFriendlyError(p)
        } else {
            binding.textError.visibility = View.GONE
        }

        binding.textStatAvg.text = if (p.avgMbps > 0.0) String.format(Locale.US, "%.2f Mbps", p.avgMbps) else "-"
        binding.textStatPeak.text = if (p.peakMbps > 0.0) String.format(Locale.US, "%.2f Mbps", p.peakMbps) else "-"
        binding.textStatBytes.text = if (p.totalBytes > 0L) Formatter.formatShortFileSize(this, p.totalBytes) else "-"

        binding.containerIntervals.removeAllViews()
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        p.intervals.asReversed().take(20).forEach { iv ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp2px(4), 0, dp2px(4))
            }
            row.addView(
                TextView(this).apply {
                    text = "${iv.second}s"
                    textSize = 12.5f
                    fontFeatureSettings = "tnum"
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(secondaryInk)
                    setPadding(0, 0, dp2px(12), 0)
                },
            )
            row.addView(
                TextView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    text = Formatter.formatShortFileSize(this@IperfActivity, iv.bytes)
                    textSize = 12.5f
                    setTextColor(secondaryInk)
                },
            )
            row.addView(
                TextView(this).apply {
                    text = String.format(Locale.US, "%.2f Mbps", iv.mbps)
                    textSize = 13f
                    fontFeatureSettings = "tnum"
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(primaryInk)
                },
            )
            binding.containerIntervals.addView(row)
        }
    }

    private fun formatFriendlyError(p: Iperf3Progress): String = when (p.errorCode) {
        Iperf3ErrorCode.SERVER_BUSY -> getString(R.string.iperf3_err_busy)
        Iperf3ErrorCode.TIMEOUT -> getString(R.string.iperf3_err_timeout)
        Iperf3ErrorCode.CONNECTION_REFUSED -> getString(R.string.iperf3_err_refused)
        Iperf3ErrorCode.DNS_FAILED -> getString(R.string.iperf3_err_dns)
        Iperf3ErrorCode.SERVER_ERROR -> getString(R.string.iperf3_err_server)
        Iperf3ErrorCode.CONNECTION_CLOSED -> getString(R.string.iperf3_err_closed)
        Iperf3ErrorCode.INVALID_HOST -> getString(R.string.ping_empty_host_error)
        else -> p.error
    }
}
