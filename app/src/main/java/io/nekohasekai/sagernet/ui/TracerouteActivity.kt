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
    private var currentTargetHost: String = "1.1.1.1"
    private var copyAction: ExpressiveSettingsHelper.FloatingPillAction? = null
    private var selectedMaxHopsValue: Int = 20
    private var selectedProbesCount: Int = 1
    private var directPhysicalEnabled: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTracerouteBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_traceroute),
        )
        copyAction = header?.addActionButton(
            this,
            R.drawable.ic_content_copy,
            getString(R.string.action_copy),
        ) {
            if (hops.isEmpty()) return@addActionButton
            val host = TracerouteEngine.sanitizeHost(binding.editHost.text?.toString().orEmpty()).ifEmpty { "1.1.1.1" }
            val textReport = TracerouteEngine.formatReport(host, hops)
            val ok = SagerNet.trySetPrimaryClip(textReport)
            Toast.makeText(
                this,
                if (ok) R.string.grp_copied else R.string.action_export_err,
                Toast.LENGTH_SHORT,
            ).show()
        }
        copyAction?.container?.visibility = View.GONE
        styleUi()
        setupParamPills()
        setupDirectPhysicalButton()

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

    }

    override fun onDestroy() {
        super.onDestroy()
        traceJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollTraceroute.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardControls, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardHops, cornerRadiusDp = 20f)
        listOf(
            binding.boxTraceStatus,
            binding.tileTraceHops,
            binding.tileTraceAvg,
            binding.tileTraceLoss,
            binding.tileTracePeak,
        ).forEach { ExpressiveSettingsHelper.styleExpressiveNestedBox(it, cornerRadiusDp = 14f, strokeAlpha = 160) }
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconTraceroute, R.drawable.ic_baseline_alt_route_24)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnPresets)

        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.editHost, cornerRadiusDp = 16f)
        binding.editHost.setPadding(dp2px(14), 0, dp2px(14), 0)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(
            binding.boxParamsContainer,
            cornerRadiusDp = 20f,
            strokeAlpha = 140,
        )

        val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
        val trackTint = android.content.res.ColorStateList.valueOf(trackBgColor)
        listOf(binding.trackHops, binding.trackProbes).forEach { track ->
            track.backgroundTintList = trackTint
        }

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        updateDirectPhysicalButton()
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
    }

    private fun setupParamPills() {
        binding.optHops15.setOnClickListener { selectedMaxHopsValue = 15; updateHopsPills() }
        binding.optHops20.setOnClickListener { selectedMaxHopsValue = 20; updateHopsPills() }
        binding.optHops30.setOnClickListener { selectedMaxHopsValue = 30; updateHopsPills() }

        binding.optProbes1.setOnClickListener { selectedProbesCount = 1; updateProbesPills() }
        binding.optProbes3.setOnClickListener { selectedProbesCount = 3; updateProbesPills() }

        updateHopsPills()
        updateProbesPills()
    }

    private fun updateHopsPills() {
        val views = listOf(binding.optHops15, binding.optHops20, binding.optHops30)
        val selected = when (selectedMaxHopsValue) {
            15 -> binding.optHops15
            30 -> binding.optHops30
            else -> binding.optHops20
        }
        updatePillTrackSelection(views, selected)
    }

    private fun updateProbesPills() {
        val views = listOf(binding.optProbes1, binding.optProbes3)
        val selected = if (selectedProbesCount == 3) binding.optProbes3 else binding.optProbes1
        updatePillTrackSelection(views, selected)
    }

    private fun updatePillTrackSelection(views: List<View>, selectedView: View) {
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
                    v.setTypeface(null, Typeface.BOLD)
                }
            } else {
                v.background = null
                v.backgroundTintList = null
                if (v is TextView) {
                    v.setTextColor(secondaryInk)
                    v.setTypeface(null, Typeface.NORMAL)
                }
            }
        }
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

    private fun selectedMaxHops(): Int = selectedMaxHopsValue

    private fun startTrace() {
        val host = TracerouteEngine.sanitizeHost(binding.editHost.text?.toString().orEmpty())
        if (host.isEmpty()) {
            Toast.makeText(this, R.string.ping_empty_host_error, Toast.LENGTH_SHORT).show()
            return
        }
        currentTargetHost = host
        hops.clear()
        renderHops()
        binding.progressIndicator.visibility = View.VISIBLE
        binding.btnStartStop.setText(R.string.ping_stop)

        traceJob?.cancel()
        val connectivity = getSystemService(ConnectivityManager::class.java)
        traceJob = lifecycleScope.launch {
            val probesPerHop = selectedProbesCount
            TracerouteEngine.trace(
                host = host,
                maxHops = selectedMaxHops(),
                connectivity = connectivity,
                directPhysical = directPhysicalEnabled,
                probesPerHop = probesPerHop,
            ).collect { hop ->
                hops.add(hop)
                renderHops()
            }
            val summary = TracerouteEngine.computeSummary(hops)
            HomeTool.TRACE.record(
                summary.totalHops.toString(), toolLatency(summary.avgRttMs), summary.respondingHops.toString()
            )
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
            copyAction?.container?.visibility = View.GONE
            binding.textHopsHeader.text = getString(R.string.traceroute_hops_title)
            binding.boxTraceSummary.visibility = View.GONE
            binding.textHopsEmpty.visibility = View.VISIBLE
            binding.containerHops.visibility = View.GONE
            return
        }
        copyAction?.container?.visibility = View.VISIBLE
        binding.textHopsEmpty.visibility = View.GONE
        binding.containerHops.visibility = View.VISIBLE
        binding.textHopsHeader.text = getString(R.string.traceroute_hops_count, hops.size)

        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorWarning = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val colorInfo = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)
        val isNight = io.nekohasekai.sagernet.utils.Theme.usingNightMode(this)

        val summary = TracerouteEngine.computeSummary(hops)
        val totalSent = hops.sumOf { it.sent.coerceAtLeast(1) }
        val totalLost = hops.sumOf { if (it.timedOut) it.sent.coerceAtLeast(1) else ((it.lossPercent / 100.0) * it.sent.coerceAtLeast(1)).toInt() }
        val overallLoss = if (totalSent > 0) (totalLost * 100.0) / totalSent else 0.0

        binding.boxTraceSummary.visibility = View.VISIBLE
        val isActiveTrace = traceJob?.isActive == true
        val statusColor = when {
            summary.reachedTarget -> colorSuccess
            isActiveTrace -> colorInfo
            else -> colorWarning
        }
        val statusIcon = if (summary.reachedTarget) R.drawable.ic_baseline_check_circle_24 else R.drawable.ic_baseline_alt_route_24
        ExpressiveSettingsHelper.applySquircleIcon(
            binding.iconTraceStatus,
            statusIcon,
            sizeDp = 36,
            iconSizeDp = 20,
            customContainerColor = ColorUtils.setAlphaComponent(statusColor, if (isNight) 54 else 34),
            customIconColor = statusColor,
        )
        binding.textSummaryStatus.text = when {
            summary.reachedTarget -> getString(R.string.traceroute_status_reached)
            isActiveTrace -> getString(R.string.traceroute_status_tracing)
            else -> getString(R.string.traceroute_status_incomplete)
        }
        val targetDisplay = hops.lastOrNull { it.reachedTarget }?.address ?: currentTargetHost
        binding.textSummarySubtitle.text = "$targetDisplay · ${selectedProbesCount}x"

        binding.textSummaryHops.text = hops.size.toString()
        binding.textSummaryAvg.text = summary.avgRttMs?.let { String.format("%.1f ms", it) } ?: "-"
        binding.textSummaryAvg.setTextColor(latencySemanticColor(summary.avgRttMs, colorSuccess, colorWarning, colorError, getColorAttr(android.R.attr.textColorPrimary)))
        binding.textSummaryLoss.text = String.format("%.0f%%", overallLoss)
        binding.textSummaryLoss.setTextColor(lossSemanticColor(overallLoss, colorSuccess, colorWarning, colorError))
        binding.textSummaryPeak.text = summary.peakRttMs?.let { String.format("%.1f ms", it) } ?: "-"
        binding.textSummaryPeak.setTextColor(latencySemanticColor(summary.peakRttMs, colorSuccess, colorWarning, colorError, getColorAttr(android.R.attr.textColorPrimary)))

        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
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
                            "min %.1f · max %.1f ms",
                            hop.bestMs ?: hop.rttMs ?: 0.0,
                            hop.worstMs ?: hop.rttMs ?: 0.0,
                        )
                        textSize = 11f
                        fontFeatureSettings = "tnum"
                        setTextColor(secondaryInk)
                    },
                )
            }

            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
                setPadding(dp2px(8), 0, 0, 0)
            }
            val hopLoss = if (hop.timedOut) 100.0 else hop.lossPercent
            val rttColor = when {
                hop.timedOut -> colorError
                else -> latencySemanticColor(hop.rttMs, colorSuccess, colorWarning, colorError, primaryInk)
            }
            rightCol.addView(
                TextView(this).apply {
                    text = hop.rttMs?.let { String.format("%.1f ms", it) } ?: "*"
                    textSize = 12.5f
                    fontFeatureSettings = "tnum"
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(rttColor)
                },
            )
            rightCol.addView(
                TextView(this).apply {
                    text = String.format("%.0f%%", hopLoss)
                    textSize = 11f
                    fontFeatureSettings = "tnum"
                    setTextColor(lossSemanticColor(hopLoss, colorSuccess, colorWarning, colorError))
                },
            )

            row.addView(ttlTv)
            row.addView(addrCol)
            row.addView(rightCol)
            binding.containerHops.addView(row)
        }
    }

    private fun latencySemanticColor(
        ms: Double?,
        success: Int,
        warning: Int,
        error: Int,
        fallback: Int,
    ): Int = when {
        ms == null -> fallback
        ms < 100.0 -> success
        ms < 250.0 -> warning
        else -> error
    }

    private fun lossSemanticColor(
        lossPercent: Double,
        success: Int,
        warning: Int,
        error: Int,
    ): Int = when {
        lossPercent <= 0.0 -> success
        lossPercent < 50.0 -> warning
        else -> error
    }
}
