package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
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
import io.nekohasekai.sagernet.databinding.ActivityPortScannerBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.toolbox.PortScanResult
import io.nekohasekai.sagernet.utils.toolbox.PortScannerEngine
import io.nekohasekai.sagernet.utils.toolbox.PortStatus
import io.nekohasekai.sagernet.utils.toolbox.ScanProtocol
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class PortScannerActivity : ThemedActivity() {

    private lateinit var binding: ActivityPortScannerBinding
    private var scanJob: Job? = null
    private val results = mutableListOf<PortScanResult>()
    private var selectedProtocol = ScanProtocol.TCP
    private var selectedProfile = 0
    private var directPhysicalEnabled = true
    private var copyAction: ExpressiveSettingsHelper.FloatingPillAction? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPortScannerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_port_scanner),
        )
        copyAction = header?.addActionButton(
            this,
            R.drawable.ic_content_copy,
            getString(R.string.action_copy),
        ) {
            if (results.isEmpty()) return@addActionButton
            val host = binding.editHost.text?.toString().orEmpty().trim().ifEmpty { "1.1.1.1" }
            val ok = SagerNet.trySetPrimaryClip(PortScannerEngine.formatReport(host, results))
            Toast.makeText(
                this,
                if (ok) R.string.grp_copied else R.string.action_export_err,
                Toast.LENGTH_SHORT,
            ).show()
        }
        copyAction?.container?.visibility = View.GONE

        styleUi()
        setupTracks()
        setupDirectPhysicalButton()

        binding.btnStartStop.setOnClickListener {
            if (scanJob?.isActive == true) stopScan() else startScan()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scanJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollPortScanner.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardControls, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardSummary, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardResults, cornerRadiusDp = 20f)
        listOf(
            binding.tileScanTotal,
            binding.tileScanOpen,
            binding.tileScanFiltered,
        ).forEach { ExpressiveSettingsHelper.styleExpressiveNestedBox(it, cornerRadiusDp = 14f, strokeAlpha = 160) }
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconPortScanner, R.drawable.ic_baseline_security_24)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)

        val pad = dp2px(14)
        listOf(binding.editHost, binding.editPorts).forEach { edit ->
            ExpressiveSettingsHelper.styleExpressiveNestedBox(edit, cornerRadiusDp = 16f)
            edit.setPadding(pad, 0, pad, 0)
        }
        ExpressiveSettingsHelper.styleExpressiveNestedBox(
            binding.boxParamsContainer,
            cornerRadiusDp = 20f,
            strokeAlpha = 140,
        )

        val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
        val trackTint = ColorStateList.valueOf(trackBgColor)
        listOf(binding.groupProtocol, binding.trackProfiles).forEach { it.backgroundTintList = trackTint }

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        updateDirectPhysicalButton()
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
    }

    private fun setupTracks() {
        binding.btnProtoTcp.setOnClickListener { selectedProtocol = ScanProtocol.TCP; updateProtocolTrack() }
        binding.btnProtoUdp.setOnClickListener { selectedProtocol = ScanProtocol.UDP; updateProtocolTrack() }
        binding.btnProtoBoth.setOnClickListener { selectedProtocol = ScanProtocol.BOTH; updateProtocolTrack() }

        binding.optProfCommon.setOnClickListener {
            selectedProfile = 0
            binding.editPorts.setText(PortScannerEngine.COMMON_PORTS.joinToString(", "))
            updateProfileTrack()
        }
        binding.optProfVpn.setOnClickListener {
            selectedProfile = 1
            binding.editPorts.setText(PortScannerEngine.VPN_QUIC_PORTS.joinToString(", "))
            updateProfileTrack()
        }
        binding.optProfWeb.setOnClickListener {
            selectedProfile = 2
            binding.editPorts.setText(PortScannerEngine.WEB_PORTS.joinToString(", "))
            updateProfileTrack()
        }

        updateProtocolTrack()
        updateProfileTrack()
    }

    private fun updateProtocolTrack() {
        val views = listOf(binding.btnProtoTcp, binding.btnProtoUdp, binding.btnProtoBoth)
        val selected = when (selectedProtocol) {
            ScanProtocol.TCP -> binding.btnProtoTcp
            ScanProtocol.UDP -> binding.btnProtoUdp
            ScanProtocol.BOTH -> binding.btnProtoBoth
        }
        updatePillTrackSelection(views, selected, boldOnlySelected = false)
    }

    private fun updateProfileTrack() {
        val views = listOf(binding.optProfCommon, binding.optProfVpn, binding.optProfWeb)
        val selected = views.getOrElse(selectedProfile) { binding.optProfCommon }
        updatePillTrackSelection(views, selected)
    }

    private fun updatePillTrackSelection(views: List<View>, selectedView: View, boldOnlySelected: Boolean = true) {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val selectedBgColor = ColorUtils.setAlphaComponent(accent, 45)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)

        views.forEach { v ->
            val isSelected = (v == selectedView)
            if (isSelected) {
                v.setBackgroundResource(R.drawable.bg_ping_pill_selected)
                v.backgroundTintList = ColorStateList.valueOf(selectedBgColor)
                if (v is TextView) {
                    v.setTextColor(accent)
                    if (boldOnlySelected) v.setTypeface(null, Typeface.BOLD)
                }
            } else {
                v.background = null
                v.backgroundTintList = null
                if (v is TextView) {
                    v.setTextColor(secondaryInk)
                    if (boldOnlySelected) v.setTypeface(null, Typeface.NORMAL)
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
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 45))
            binding.iconDirectPhysical.imageTintList = ColorStateList.valueOf(accent)
            binding.textDirectPhysical.setTextColor(accent)
            binding.textDirectPhysical.setTypeface(null, Typeface.BOLD)
        } else {
            val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
            binding.btnDirectPhysical.setBackgroundResource(R.drawable.bg_ping_pill_track)
            binding.btnDirectPhysical.backgroundTintList = ColorStateList.valueOf(trackBgColor)
            binding.iconDirectPhysical.imageTintList = ColorStateList.valueOf(secondaryInk)
            binding.textDirectPhysical.setTextColor(secondaryInk)
            binding.textDirectPhysical.setTypeface(null, Typeface.NORMAL)
        }
    }

    private fun startScan() {
        val host = binding.editHost.text?.toString().orEmpty().trim()
        if (host.isEmpty()) {
            Toast.makeText(this, R.string.ping_empty_host_error, Toast.LENGTH_SHORT).show()
            return
        }
        val ports = PortScannerEngine.parsePorts(binding.editPorts.text?.toString().orEmpty())
        if (ports.isEmpty()) {
            Toast.makeText(this, R.string.port_empty_error, Toast.LENGTH_SHORT).show()
            return
        }

        results.clear()
        renderResults()
        binding.progressIndicator.visibility = View.VISIBLE
        binding.btnStartStop.setText(R.string.ping_stop)

        scanJob?.cancel()
        val cm = getSystemService(ConnectivityManager::class.java)
        scanJob = lifecycleScope.launch {
            PortScannerEngine.scan(
                rawHost = host,
                ports = ports,
                protocol = selectedProtocol,
                directPhysical = directPhysicalEnabled,
                connectivity = cm,
            ).collect { res ->
                results.add(res)
                renderResults()
            }
            binding.progressIndicator.visibility = View.GONE
            binding.btnStartStop.setText(R.string.port_scan_start)
        }
    }

    private fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        binding.progressIndicator.visibility = View.GONE
        binding.btnStartStop.setText(R.string.port_scan_start)
    }

    private fun renderResults() {
        binding.containerResults.removeAllViews()
        if (results.isEmpty()) {
            copyAction?.container?.visibility = View.GONE
            binding.cardSummary.visibility = View.GONE
            binding.textResultsEmpty.visibility = View.VISIBLE
            binding.containerResults.visibility = View.GONE
            binding.textResultsHeader.text = getString(R.string.port_results_title)
            return
        }

        copyAction?.container?.visibility = View.VISIBLE
        binding.cardSummary.visibility = View.VISIBLE
        binding.textResultsEmpty.visibility = View.GONE
        binding.containerResults.visibility = View.VISIBLE

        val sorted = results.sortedWith(
            compareBy<PortScanResult> { it.status.ordinal }.thenBy { it.port }.thenBy { it.protocol },
        )
        val openCount = sorted.count { it.status == PortStatus.OPEN }
        val otherCount = sorted.size - openCount

        binding.textResultsHeader.text = getString(R.string.port_results_count, openCount, sorted.size)
        binding.textStatTotal.text = sorted.size.toString()
        binding.textStatOpen.text = openCount.toString()
        binding.textStatFiltered.text = otherCount.toString()

        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorWarning = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val rowBg = Theme.resolveNestedBoxBackground(this)
        val outlineVar = resolveThemeColor(this, com.google.android.material.R.attr.colorOutlineVariant)

        binding.textStatOpen.setTextColor(if (openCount > 0) colorSuccess else colorError)
        binding.textStatFiltered.setTextColor(if (otherCount > 0) colorWarning else primaryInk)

        sorted.forEachIndexed { idx, res ->
            val statusColor = when (res.status) {
                PortStatus.OPEN -> colorSuccess
                PortStatus.OPEN_FILTERED -> colorWarning
                PortStatus.CLOSED -> colorError
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp2px(12), dp2px(10), dp2px(12), dp2px(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { if (idx > 0) topMargin = dp2px(6) }
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(14).toFloat()
                    setColor(rowBg)
                    setStroke(dp2px(1).coerceAtLeast(1), if (res.status == PortStatus.OPEN) accent else outlineVar)
                }
            }

            val badge = TextView(this).apply {
                text = res.status.label
                textSize = 11f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp2px(8), dp2px(3), dp2px(8), dp2px(3))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp2px(10) }
                ExpressiveSettingsHelper.styleExpressiveBadge(this, statusColor)
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(TextView(this).apply {
                text = "${res.port}/${res.protocol} · ${res.service}"
                textSize = 13.5f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", if (res.status == PortStatus.OPEN) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (res.status == PortStatus.OPEN) primaryInk else secondaryInk)
            })
            if (res.detail.isNotBlank()) {
                infoCol.addView(TextView(this).apply {
                    text = res.detail
                    textSize = 11.5f
                    setTextColor(secondaryInk)
                })
            }

            val rttTv = TextView(this).apply {
                text = res.rttMs?.let { "$it ms" } ?: "-"
                textSize = 13f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(if (res.status == PortStatus.OPEN) colorSuccess else secondaryInk)
            }

            row.addView(badge)
            row.addView(infoCol)
            row.addView(rttTv)
            binding.containerResults.addView(row)
        }
    }
}
