package io.nekohasekai.sagernet.ui

import android.graphics.Typeface
import android.net.ConnectivityManager
import android.os.Bundle
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.databinding.ActivityIperfBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.toolbox.Iperf3Direction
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
    private var testJob: Job? = null
    private var lastProgress: Iperf3Progress? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityIperfBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_iperf3),
        )
        styleUi()

        binding.btnStartStop.setOnClickListener {
            if (testJob?.isActive == true) {
                stopTest()
            } else {
                startTest()
            }
        }

        binding.btnPresets.setOnClickListener {
            val presets = listOf(
                Triple("iperf3.moji.fr", 5201, "France (Public iPerf3)"),
                Triple("speedtest.uztelecom.uz", 5200, "Uztelecom (Public iPerf3)"),
                Triple("bouygues.iperf.fr", 5201, "Bouygues Telecom (FR)"),
                Triple("192.168.1.1", 5201, "Local LAN Server"),
            )
            val current = binding.editHost.text?.toString().orEmpty().trim()
            val selectedIdx = presets.indexOfFirst { it.first.equals(current, ignoreCase = true) }
            showExpressiveChoiceSheet(
                context = this,
                title = getString(R.string.iperf3_presets),
                options = presets.map { (host, port, desc) ->
                    ExpressiveChoiceOption(
                        label = "$host:$port",
                        description = desc,
                        iconRes = R.drawable.ic_baseline_multiline_chart_24,
                    )
                },
                selectedIndex = selectedIdx,
            ) { idx ->
                val (host, port, _) = presets[idx]
                binding.editHost.setText(host)
                binding.editHost.setSelection(host.length)
                binding.editPort.setText(port.toString())
            }
        }

        binding.btnCopyReport.setOnClickListener {
            val state = lastProgress ?: return@setOnClickListener
            val ok = SagerNet.trySetPrimaryClip(Iperf3Engine.formatReport(state))
            Toast.makeText(
                this,
                if (ok) R.string.grp_copied else R.string.action_export_err,
                Toast.LENGTH_SHORT,
            ).show()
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
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnCopyReport)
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

    private fun selectedParallel(): Int = when {
        binding.chipP1.isChecked -> 1
        binding.chipP8.isChecked -> 8
        else -> 4
    }

    private fun selectedDuration(): Int = when {
        binding.chipDur5.isChecked -> 5
        binding.chipDur20.isChecked -> 20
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
        val direct = binding.chipBypassVpn.isChecked
        val cm = getSystemService(ConnectivityManager::class.java)

        binding.textError.visibility = View.GONE
        binding.containerIntervals.removeAllViews()
        binding.chartSpeed.setSamples(emptyList(), resolveThemeColor(this, androidx.appcompat.R.attr.colorPrimary))
        binding.progressIndicator.visibility = View.VISIBLE
        binding.btnStartStop.setText(R.string.ping_stop)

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

        if (p.error.isNotBlank()) {
            binding.textError.visibility = View.VISIBLE
            binding.textError.text = p.error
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
}
