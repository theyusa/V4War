package io.nekohasekai.sagernet.ui

import android.graphics.Typeface
import android.net.ConnectivityManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.ActivityTracerouteBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.toolbox.TracerouteEngine
import io.nekohasekai.sagernet.utils.toolbox.TracerouteHop
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class TracerouteActivity : ThemedActivity() {

    private lateinit var binding: ActivityTracerouteBinding
    private var traceJob: Job? = null
    private val hops = mutableListOf<TracerouteHop>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTracerouteBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_traceroute),
        )
        styleUi()

        binding.btnStartStop.setOnClickListener {
            if (traceJob?.isActive == true) {
                stopTrace()
            } else {
                startTrace()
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
            val current = TracerouteEngine.sanitizeHost(binding.editHost.text?.toString().orEmpty())
            val selectedIdx = presets.indexOfFirst { it.first.equals(current, ignoreCase = true) }
            showExpressiveChoiceSheet(
                context = this,
                title = getString(R.string.tools_quick_presets),
                options = presets.map { (host, desc) ->
                    ExpressiveChoiceOption(
                        label = host,
                        description = desc,
                        iconRes = R.drawable.ic_baseline_alt_route_24,
                    )
                },
                selectedIndex = selectedIdx,
            ) { idx ->
                binding.editHost.setText(presets[idx].first)
                binding.editHost.setSelection(presets[idx].first.length)
            }
        }
        binding.btnCopy.setOnClickListener {
            if (hops.isEmpty()) return@setOnClickListener
            val host = TracerouteEngine.sanitizeHost(binding.editHost.text?.toString().orEmpty()).ifEmpty { "1.1.1.1" }
            val text = TracerouteEngine.formatReport(host, hops)
            val ok = SagerNet.trySetPrimaryClip(text)
            Toast.makeText(
                this,
                if (ok) R.string.grp_copied else R.string.action_export_err,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        traceJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollTraceroute.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardControls, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardHops, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.boxTraceSummary, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconTraceroute, R.drawable.ic_baseline_alt_route_24)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnPresets)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnCopy)
        ExpressiveSettingsHelper.styleExpressiveChips(binding.root)

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
    }

    private fun selectedMaxHops(): Int = when {
        binding.chipHops15.isChecked -> 15
        binding.chipHops30.isChecked -> 30
        else -> 20
    }

    private fun startTrace() {
        val host = TracerouteEngine.sanitizeHost(binding.editHost.text?.toString().orEmpty())
        if (host.isEmpty()) {
            Toast.makeText(this, R.string.ping_empty_host_error, Toast.LENGTH_SHORT).show()
            return
        }
        hops.clear()
        renderHops()
        binding.progressIndicator.visibility = View.VISIBLE
        binding.btnStartStop.setText(R.string.ping_stop)

        traceJob?.cancel()
        val connectivity = getSystemService(ConnectivityManager::class.java)
        traceJob = lifecycleScope.launch {
            val probesPerHop = if (binding.chipProbes3.isChecked) 3 else 1
            TracerouteEngine.trace(
                host = host,
                maxHops = selectedMaxHops(),
                connectivity = connectivity,
                directPhysical = binding.chipBypassVpn.isChecked,
                probesPerHop = probesPerHop,
            ).collect { hop ->
                hops.add(hop)
                renderHops()
            }
            binding.progressIndicator.visibility = View.GONE
            binding.btnStartStop.setText(R.string.traceroute_start)
            if (hops.size == 1 && hops[0].reachedTarget && DataStore.serviceState.connected) {
                Toast.makeText(
                    this@TracerouteActivity,
                    R.string.traceroute_vpn_intercepted,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun stopTrace() {
        traceJob?.cancel()
        traceJob = null
        binding.progressIndicator.visibility = View.GONE
        binding.btnStartStop.setText(R.string.traceroute_start)
    }

    private fun renderHops() {
        binding.containerHops.removeAllViews()
        if (hops.isEmpty()) {
            binding.textHopsHeader.text = getString(R.string.traceroute_hops_title)
            binding.boxTraceSummary.visibility = View.GONE
            binding.textHopsEmpty.visibility = View.VISIBLE
            binding.containerHops.visibility = View.GONE
            return
        }
        binding.textHopsEmpty.visibility = View.GONE
        binding.containerHops.visibility = View.VISIBLE
        binding.textHopsHeader.text = getString(R.string.traceroute_hops_count, hops.size)
        val summary = TracerouteEngine.computeSummary(hops)
        binding.boxTraceSummary.visibility = View.VISIBLE
        binding.textSummaryStatus.text = if (summary.reachedTarget) {
            getString(R.string.traceroute_status_reached)
        } else if (traceJob?.isActive == true) {
            getString(R.string.traceroute_status_tracing)
        } else {
            getString(R.string.traceroute_status_incomplete)
        }
        binding.textSummaryAvg.text = summary.avgRttMs?.let { String.format("%.1f ms", it) } ?: "-"
        binding.textSummaryPeak.text = summary.peakRttMs?.let { String.format("%.1f ms", it) } ?: "-"

        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val errorColor = resolveThemeColor(this, androidx.appcompat.R.attr.colorError)
        val rowBg = resolveThemeColor(
            this,
            com.google.android.material.R.attr.colorSurfaceContainerHighest,
            com.google.android.material.R.attr.colorSurfaceContainerHigh,
        )
        val outlineVar = resolveThemeColor(this, com.google.android.material.R.attr.colorOutlineVariant)

        hops.forEachIndexed { idx, hop ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp2px(12), dp2px(8), dp2px(12), dp2px(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (idx > 0) topMargin = dp2px(6)
                }
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(12).toFloat()
                    setColor(rowBg)
                    setStroke(dp2px(1).coerceAtLeast(1), if (hop.reachedTarget) accent else outlineVar)
                }
            }
            val ttlTv = TextView(this).apply {
                text = String.format("%2d", hop.ttl)
                textSize = 12f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(if (hop.reachedTarget) accent else secondaryInk)
                setPadding(0, 0, dp2px(10), 0)
            }
            val addrCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            addrCol.addView(
                TextView(this).apply {
                    text = hop.address
                    textSize = 13f
                    typeface = Typeface.create("sans-serif-medium", if (hop.reachedTarget) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (hop.timedOut) secondaryInk else primaryInk)
                },
            )
            if (hop.sent > 1 && !hop.timedOut) {
                addrCol.addView(
                    TextView(this).apply {
                        text = String.format(
                            "min %.1f · max %.1f ms · loss %.0f%%",
                            hop.bestMs ?: hop.rttMs ?: 0.0,
                            hop.worstMs ?: hop.rttMs ?: 0.0,
                            hop.lossPercent,
                        )
                        textSize = 11f
                        fontFeatureSettings = "tnum"
                        setTextColor(if (hop.lossPercent > 0.0) errorColor else secondaryInk)
                    },
                )
            }
            val rttTv = TextView(this).apply {
                text = hop.rttMs?.let { String.format("%.1f ms", it) } ?: "*"
                textSize = 12.5f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(
                    when {
                        hop.timedOut -> errorColor
                        hop.reachedTarget -> accent
                        else -> primaryInk
                    },
                )
            }
            row.addView(ttlTv)
            row.addView(addrCol)
            row.addView(rttTv)
            binding.containerHops.addView(row)
        }
    }
}
