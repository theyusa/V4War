package io.nekohasekai.sagernet.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.warp.WarpClient
import io.nekohasekai.sagernet.utils.toolbox.WarpEndpointResult
import io.nekohasekai.sagernet.utils.toolbox.WarpEndpointScanner
import io.nekohasekai.sagernet.utils.toolbox.WarpScanMode
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Benchmarks Cloudflare WARP edge endpoints across WireGuard/AmneziaWG and MASQUE ranges using real
 * QUIC/UDP probes and lets the user inspect, copy, or apply any reachable endpoint to WARP settings.
 */
class WarpEndpointFinderActivity : ThemedActivity() {

    companion object {
        const val EXTRA_PICK_MODE = "pick_mode"
        const val EXTRA_SCAN_MODE = "scan_mode"
        const val EXTRA_CURRENT_ENDPOINT = "current_endpoint"
        const val EXTRA_RESULT_IP = "result_ip"
        const val EXTRA_RESULT_PORT = "result_port"
        const val EXTRA_RESULT_ENDPOINT = "result_endpoint"
    }

    private var scanJob: Job? = null
    private var pickMode: Boolean = false
    private var pickCurrentEndpoint: String = ""
    private var mode: WarpScanMode = if (DataStore.warpMode == "masque") WarpScanMode.MASQUE else WarpScanMode.WIREGUARD
    private var results: List<WarpEndpointResult> = emptyList()

    private lateinit var currentEndpointText: TextView
    private lateinit var customInput: EditText
    private lateinit var btnStartStop: MaterialButton
    private lateinit var btnApplyFastest: MaterialButton
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var resultsContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        pickMode = intent.getBooleanExtra(EXTRA_PICK_MODE, false)
        pickCurrentEndpoint = intent.getStringExtra(EXTRA_CURRENT_ENDPOINT).orEmpty().trim()
        when (intent.getStringExtra(EXTRA_SCAN_MODE)?.lowercase()) {
            "masque" -> mode = WarpScanMode.MASQUE
            "wireguard" -> mode = WarpScanMode.WIREGUARD
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
            )
        }
        layoutInflater.inflate(R.layout.layout_appbar, root, true)
        val scroll = NestedScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            applyListInsets()
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(16), dp2px(12), dp2px(16), dp2px(24))
        }

        val controlsCard = MaterialCardView(this).apply {
            radius = dp2px(20).toFloat()
            cardElevation = 0f
            ExpressiveSettingsHelper.styleExpressiveCard(this, cornerRadiusDp = 20f)
        }
        val controlsInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(16), dp2px(16), dp2px(16), dp2px(16))
        }

        currentEndpointText = TextView(this).apply {
            setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
            textSize = 13f
            setTextColor(getColorAttr(androidx.appcompat.R.attr.colorPrimary))
            setPadding(0, 0, 0, dp2px(10))
        }
        controlsInner.addView(currentEndpointText)

        val wgBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = android.R.id.button1
            text = getString(R.string.warp_mode_wireguard)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val masqueBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            id = android.R.id.button2
            text = getString(R.string.warp_mode_masque)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val modeGroup = MaterialButtonToggleGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            addView(wgBtn)
            addView(masqueBtn)
            check(if (mode == WarpScanMode.MASQUE) android.R.id.button2 else android.R.id.button1)
            addOnButtonCheckedListener { _, checkedId, isChecked ->
                if (isChecked) {
                    val newMode = if (checkedId == android.R.id.button2) WarpScanMode.MASQUE else WarpScanMode.WIREGUARD
                    if (newMode != mode) {
                        if (scanJob?.isActive == true) stopScan()
                        mode = newMode
                        results = emptyList()
                        resultsContainer.removeAllViews()
                        btnApplyFastest.isVisible = false
                        statusText.text = getString(R.string.warp_finder_idle)
                    }
                    refreshCurrentEndpointBanner()
                }
            }
        }
        controlsInner.addView(modeGroup)

        customInput = EditText(this).apply {
            hint = getString(R.string.warp_finder_custom_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
            textSize = 13f
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp2px(10)
            layoutParams = lp
        }
        controlsInner.addView(customInput)

        btnStartStop = MaterialButton(this).apply {
            text = getString(R.string.warp_finder_start)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp2px(12)
            layoutParams = lp
        }
        controlsInner.addView(btnStartStop)

        btnApplyFastest = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.warp_finder_apply_fastest)
            isVisible = false
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp2px(8)
            layoutParams = lp
            setOnClickListener {
                results.firstOrNull { it.reachable }?.let(::applyEndpoint)
            }
        }
        controlsInner.addView(btnApplyFastest)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isVisible = false
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp2px(10)
            layoutParams = lp
        }
        controlsInner.addView(progressBar)

        statusText = TextView(this).apply {
            text = getString(R.string.warp_finder_idle)
            setTextColor(getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp2px(8), 0, 0)
        }
        controlsInner.addView(statusText)

        controlsCard.addView(controlsInner)
        body.addView(controlsCard)

        resultsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp2px(12), 0, 0)
        }
        body.addView(resultsContainer)

        scroll.addView(body)
        root.addView(scroll)
        setContentView(root)

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            root,
            getString(R.string.tools_warp_finder),
        )

        refreshCurrentEndpointBanner()
        btnStartStop.setOnClickListener {
            if (scanJob?.isActive == true) stopScan() else startScan()
        }
    }

    override fun onDestroy() {
        scanJob?.cancel()
        super.onDestroy()
    }

    private fun currentEndpointForMode(): String =
        if (pickMode) pickCurrentEndpoint
        else if (mode == WarpScanMode.MASQUE) DataStore.warpMasqueEp.trim()
        else DataStore.warpEp.trim()

    private fun refreshCurrentEndpointBanner() {
        val current = currentEndpointForMode().ifEmpty { getString(R.string.warp_finder_current_unset) }
        currentEndpointText.text = getString(R.string.warp_finder_current, current)
    }

    private fun startScan() {
        val scanMode = mode
        val rawCustom = customInput.text?.toString().orEmpty().trim()
        val candidates = if (rawCustom.isNotEmpty()) {
            val parsed = WarpEndpointScanner.parseCustomCandidates(rawCustom, scanMode)
            if (parsed.isEmpty()) {
                showUserMessage(this, getString(R.string.warp_finder_custom_invalid), Toast.LENGTH_SHORT)
                return
            }
            parsed
        } else {
            WarpEndpointScanner.generateCandidates(scanMode, count = 48)
        }
        results = emptyList()
        resultsContainer.removeAllViews()
        btnApplyFastest.isVisible = false
        progressBar.max = candidates.size
        progressBar.progress = 0
        progressBar.isVisible = true
        btnStartStop.setText(R.string.resolver_scanner_stop)
        statusText.text = getString(R.string.resolver_scanner_progress, 0, candidates.size)

        var okCount = 0
        scanJob = lifecycleScope.launch {
            val ranked = WarpEndpointScanner.scan(
                mode = scanMode,
                candidates = candidates,
                bindNetwork = SagerNet.underlyingNetwork,
            ) { done, total, res ->
                runOnUiThread {
                    if (scanJob?.isActive != true || isDestroyed || mode != scanMode) return@runOnUiThread
                    if (res.reachable) okCount++
                    progressBar.progress = done
                    statusText.text = getString(
                        R.string.warp_finder_ok_count,
                        getString(R.string.resolver_scanner_progress, done, total),
                        okCount,
                    )
                }
            }
            if (mode != scanMode || isDestroyed) return@launch
            results = ranked
            progressBar.isVisible = false
            btnStartStop.setText(R.string.warp_finder_start)
            val reachable = ranked.count { it.reachable }
            statusText.text = getString(R.string.warp_finder_done, reachable, ranked.size)
            btnApplyFastest.isVisible = reachable > 0
            renderResults(ranked)
        }
    }

    private fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        progressBar.isVisible = false
        btnStartStop.setText(R.string.warp_finder_start)
        statusText.text = getString(R.string.resolver_scanner_stopped)
    }

    private fun renderResults(items: List<WarpEndpointResult>) {
        resultsContainer.removeAllViews()
        val activeEndpoint = currentEndpointForMode()
        val primaryColor = getColorAttr(androidx.appcompat.R.attr.colorPrimary)
        val onSurfaceColor = getColorAttr(com.google.android.material.R.attr.colorOnSurface)
        val mutedColor = getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant)
        val okColor = Color.parseColor("#10B981")

        for (item in items) {
            val isActive = item.endpoint == activeEndpoint
            val card = MaterialCardView(this).apply {
                radius = dp2px(14).toFloat()
                cardElevation = 0f
                ExpressiveSettingsHelper.styleExpressiveCard(this, cornerRadiusDp = 14f)
                if (isActive) {
                    strokeWidth = dp2px(2)
                    strokeColor = primaryColor
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp2px(8) }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp2px(14), dp2px(12), dp2px(14), dp2px(12))
            }
            val title = TextView(this).apply {
                text = if (isActive) {
                    "${item.endpoint}  ·  ${getString(R.string.warp_finder_active_badge)}"
                } else {
                    item.endpoint
                }
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = 15f
                setTextColor(if (isActive) primaryColor else onSurfaceColor)
            }
            val methodTag = item.probeMethod.ifEmpty { if (mode == WarpScanMode.MASQUE) "QUIC UDP" else "UDP Edge" }
            val sub = TextView(this).apply {
                text = if (item.reachable) {
                    if (isActive) {
                        "${item.avgRttMs} ms · ${item.lossPercent}% loss · $methodTag · ${getString(R.string.warp_finder_active_badge)}"
                    } else {
                        "${item.avgRttMs} ms · ${item.lossPercent}% loss · $methodTag · ${getString(R.string.warp_finder_tap_hint)}"
                    }
                } else {
                    getString(R.string.warp_finder_unreachable, methodTag)
                }
                textSize = 13f
                setTextColor(if (item.reachable) okColor else mutedColor)
            }
            row.addView(title)
            row.addView(sub)
            card.addView(row)
            if (item.reachable) {
                card.setOnClickListener { applyEndpoint(item) }
            }
            card.setOnLongClickListener {
                copyEndpoint(item.endpoint)
                true
            }
            resultsContainer.addView(card)
        }
    }

    private fun copyEndpoint(endpoint: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("WARP Endpoint", endpoint))
        showUserMessage(this, getString(R.string.warp_finder_copied, endpoint), Toast.LENGTH_SHORT)
    }

    private fun applyEndpoint(item: WarpEndpointResult) {
        if (pickMode) {
            setResult(
                RESULT_OK,
                Intent()
                    .putExtra(EXTRA_RESULT_IP, item.ip)
                    .putExtra(EXTRA_RESULT_PORT, item.port)
                    .putExtra(EXTRA_RESULT_ENDPOINT, item.endpoint),
            )
            finish()
            return
        }
        if (mode == WarpScanMode.MASQUE) {
            DataStore.warpMasqueEp = item.endpoint
        } else {
            DataStore.warpEp = item.endpoint
        }
        refreshCurrentEndpointBanner()
        if (results.isNotEmpty()) renderResults(results)
        if (DataStore.enableWarp) needReload()
        showUserMessage(this, getString(R.string.warp_finder_applied, item.endpoint), Toast.LENGTH_SHORT)
        if (DataStore.enableWarp && DataStore.serviceState.connected) {
            statusText.text = getString(R.string.warp_finder_testing_applied, item.endpoint)
            lifecycleScope.launch {
                delay(1500)
                val res = WarpClient.testTrace()
                if (isDestroyed) return@launch
                statusText.text = when {
                    res.ok -> getString(R.string.warp_test_ok, res.warpState, res.colo.ifEmpty { "-" }, res.ip.ifEmpty { "-" })
                    res.error.isEmpty() -> getString(R.string.warp_test_not_active, res.warpState)
                    else -> getString(R.string.warp_test_failed, res.error)
                }
            }
        }
    }
}
