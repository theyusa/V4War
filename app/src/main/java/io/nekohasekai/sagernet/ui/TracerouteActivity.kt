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
        binding.btnCopy.setOnClickListener {
            if (hops.isEmpty()) return@setOnClickListener
            val text = hops.joinToString("\n") { hop ->
                val rtt = hop.rttMs?.let { String.format("%.1f ms", it) } ?: "*"
                "${hop.ttl}. ${hop.address} ($rtt)"
            }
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
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconTraceroute, R.drawable.ic_baseline_alt_route_24)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)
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
            TracerouteEngine.trace(
                host = host,
                maxHops = selectedMaxHops(),
                connectivity = connectivity,
            ).collect { hop ->
                hops.add(hop)
                renderHops()
            }
            binding.progressIndicator.visibility = View.GONE
            binding.btnStartStop.setText(R.string.ping_start)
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
        binding.btnStartStop.setText(R.string.ping_start)
    }

    private fun renderHops() {
        binding.containerHops.removeAllViews()
        if (hops.isEmpty()) {
            binding.textHopsHeader.text = getString(R.string.traceroute_hops_title)
            return
        }
        binding.textHopsHeader.text = getString(R.string.traceroute_hops_count, hops.size)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)

        for (hop in hops) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp2px(5), 0, dp2px(5))
            }
            val ttlTv = TextView(this).apply {
                text = String.format("%2d", hop.ttl)
                textSize = 12.5f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(if (hop.reachedTarget) accent else secondaryInk)
                setPadding(0, 0, dp2px(12), 0)
            }
            val addrTv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = hop.address
                textSize = 13f
                setTextColor(if (hop.timedOut) secondaryInk else primaryInk)
            }
            val rttTv = TextView(this).apply {
                text = hop.rttMs?.let { String.format("%.1f ms", it) } ?: "*"
                textSize = 12.5f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(
                    when {
                        hop.timedOut -> secondaryInk
                        hop.reachedTarget -> accent
                        else -> primaryInk
                    }
                )
            }
            row.addView(ttlTv)
            row.addView(addrTv)
            row.addView(rttTv)
            binding.containerHops.addView(row)
        }
    }
}
