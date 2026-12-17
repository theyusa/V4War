package io.nekohasekai.sagernet.ui

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.plugin.PluginPreferences
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.toolbox.ResolverScanResult
import io.nekohasekai.sagernet.utils.toolbox.ResolverScannerEngine
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Scans recursive DNS resolvers for UDP + EDNS0 + TXT tunnel suitability (`DNSTT`, `SlipNet`, `MasterDNS`)
 * and lets the user copy or apply top resolvers directly to plugin defaults.
 */
class ResolverScannerActivity : ThemedActivity() {

    private var scanJob: Job? = null
    private var results: List<ResolverScanResult> = emptyList()

    private lateinit var domainInput: TextInputEditText
    private lateinit var customInput: TextInputEditText
    private lateinit var btnStartStop: MaterialButton
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView
    private lateinit var actionRow: LinearLayout
    private lateinit var resultsContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

        domainInput = TextInputEditText(this).apply {
            setText("cloudflare.com")
            hint = getString(R.string.resolver_scanner_domain_hint)
            isSingleLine = true
        }
        controlsInner.addView(TextInputLayout(this).apply {
            hint = getString(R.string.resolver_scanner_domain_hint)
            addView(domainInput)
        })

        customInput = TextInputEditText(this).apply {
            hint = getString(R.string.resolver_scanner_custom_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
            maxLines = 4
        }
        controlsInner.addView(TextInputLayout(this).apply {
            hint = getString(R.string.resolver_scanner_custom_hint)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp2px(10)
            layoutParams = lp
            addView(customInput)
        })

        btnStartStop = MaterialButton(this).apply {
            text = getString(R.string.resolver_scanner_start)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp2px(12)
            layoutParams = lp
        }
        controlsInner.addView(btnStartStop)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isVisible = false
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp2px(10)
            layoutParams = lp
        }
        controlsInner.addView(progressBar)

        statusText = TextView(this).apply {
            text = getString(R.string.resolver_scanner_idle)
            setTextColor(getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(0, dp2px(8), 0, 0)
        }
        controlsInner.addView(statusText)

        controlsCard.addView(controlsInner)
        body.addView(controlsCard)

        actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = false
            setPadding(0, dp2px(12), 0, 0)
        }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnApplyDnstt = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.resolver_scanner_apply_dnstt)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp2px(6) }
            setOnClickListener { applyToPlugin("dnstt", asArray = false) }
        }
        val btnApplySlip = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.resolver_scanner_apply_slipnet)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { applyToPlugin("slipnet", asArray = false) }
        }
        row1.addView(btnApplyDnstt)
        row1.addView(btnApplySlip)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp2px(6), 0, 0)
        }
        val btnApplyMaster = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.resolver_scanner_apply_masterdns)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp2px(6) }
            setOnClickListener { applyToPlugin("masterdns", asArray = true) }
        }
        val btnCopyTop = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = getString(R.string.resolver_scanner_copy_top)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { copyTopResolvers() }
        }
        row2.addView(btnApplyMaster)
        row2.addView(btnCopyTop)

        actionRow.addView(row1)
        actionRow.addView(row2)
        body.addView(actionRow)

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
            getString(R.string.tools_resolver_scanner),
        )

        btnStartStop.setOnClickListener {
            if (scanJob?.isActive == true) stopScan() else startScan()
        }
    }

    override fun onDestroy() {
        scanJob?.cancel()
        super.onDestroy()
    }

    private fun startScan() {
        val domain = domainInput.text?.toString()?.trim().orEmpty().ifEmpty { "cloudflare.com" }
        val customRaw = customInput.text?.toString().orEmpty()
        val candidates = if (customRaw.isNotBlank()) {
            ResolverScannerEngine.expandCandidates(customRaw, maxHosts = 256)
        } else {
            ResolverScannerEngine.CURATED_RESOLVERS.map(ResolverScannerEngine::normalizeResolverHostPort)
        }
        if (candidates.isEmpty()) {
            Toast.makeText(this, R.string.resolver_scanner_no_candidates, Toast.LENGTH_SHORT).show()
            return
        }

        results = emptyList()
        resultsContainer.removeAllViews()
        actionRow.isVisible = false
        progressBar.max = candidates.size
        progressBar.progress = 0
        progressBar.isVisible = true
        btnStartStop.setText(R.string.resolver_scanner_stop)
        statusText.text = getString(R.string.resolver_scanner_progress, 0, candidates.size)

        val liveMap = LinkedHashMap<String, ResolverScanResult>(candidates.size)
        scanJob = lifecycleScope.launch {
            val ranked = ResolverScannerEngine.scan(
                domain = domain,
                candidates = candidates,
                bindNetwork = SagerNet.underlyingNetwork,
            ) { done, total, res ->
                runOnUiThread {
                    if (scanJob?.isActive != true || isDestroyed) return@runOnUiThread
                    liveMap[res.address] = res
                    progressBar.progress = done
                    val readyCount = liveMap.values.count { it.tunnelReady }
                    statusText.text = "${getString(R.string.resolver_scanner_progress, done, total)} · $readyCount ready"
                }
            }
            results = ranked
            progressBar.isVisible = false
            btnStartStop.setText(R.string.resolver_scanner_start)
            val ready = ranked.count { it.tunnelReady }
            val reachable = ranked.count { it.ok }
            statusText.text = getString(R.string.resolver_scanner_done, ready, reachable, ranked.size)
            actionRow.isVisible = ranked.any { it.ok }
            renderResults(ranked)
        }
    }

    private fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        progressBar.isVisible = false
        btnStartStop.setText(R.string.resolver_scanner_start)
        statusText.text = getString(R.string.resolver_scanner_stopped)
    }

    private fun renderResults(items: List<ResolverScanResult>) {
        resultsContainer.removeAllViews()
        for (item in items) {
            val card = MaterialCardView(this).apply {
                radius = dp2px(14).toFloat()
                cardElevation = 0f
                ExpressiveSettingsHelper.styleExpressiveCard(this, cornerRadiusDp = 14f)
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
                text = item.address
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = 15f
                setTextColor(getColorAttr(com.google.android.material.R.attr.colorOnSurface))
            }
            val subtitle = TextView(this).apply {
                text = when {
                    item.tunnelReady -> "${item.rttMs} ms · EDNS0 + TXT OK (ans=${item.answers})"
                    item.ok -> "${item.rttMs} ms · Reachable (RA=${item.recursionAvailable}, TC=${item.truncated})"
                    else -> "Failed · ${item.error}"
                }
                textSize = 13f
                setTextColor(
                    when {
                        item.tunnelReady -> Color.parseColor("#10B981")
                        item.ok -> Color.parseColor("#F59E0B")
                        else -> getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant)
                    },
                )
            }
            row.addView(title)
            row.addView(subtitle)
            card.addView(row)
            card.setOnClickListener {
                SagerNet.trySetPrimaryClip(item.address)
                Toast.makeText(this, R.string.grp_copied, Toast.LENGTH_SHORT).show()
            }
            resultsContainer.addView(card)
        }
    }

    private fun topWorking(): List<String> =
        results.filter { it.tunnelReady }.ifEmpty { results.filter { it.ok } }.take(10).map { it.address }

    private fun copyTopResolvers() {
        val top = topWorking()
        if (top.isEmpty()) return
        SagerNet.trySetPrimaryClip(top.joinToString("\n"))
        Toast.makeText(this, R.string.grp_copied, Toast.LENGTH_SHORT).show()
    }

    private fun applyToPlugin(proto: String, asArray: Boolean) {
        val top = topWorking()
        if (top.isEmpty()) return
        val existingRaw = PluginPreferences.defaultExtraConfig(proto)
        val json = JsonInput.parseObjectOrNull(existingRaw)?.copy() ?: JsonObject()
        if (asArray) {
            json["resolvers"] = JsonArray().apply { top.forEach { add(it) } }
        } else {
            if (proto == "dnstt" || proto == "slipnet") json["transport"] = "udp"
            json["resolver"] = top.first()
        }
        PluginPreferences.setDefaultExtraConfig(proto, json.toCompact())
        Toast.makeText(this, getString(R.string.resolver_scanner_applied, proto.uppercase(), top.first()), Toast.LENGTH_SHORT).show()
    }
}
