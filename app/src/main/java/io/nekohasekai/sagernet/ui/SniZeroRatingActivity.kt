package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import androidx.core.view.isVisible
import com.google.android.material.chip.Chip
import io.nekohasekai.sagernet.utils.toolbox.HttpsChecks
import io.nekohasekai.sagernet.utils.toolbox.HttpsChecks.Status
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.databinding.ActivitySniZeroRatingBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.toolbox.SniHttpMethod
import io.nekohasekai.sagernet.utils.toolbox.SniInspectionReport
import io.nekohasekai.sagernet.utils.toolbox.SniZeroRatingEngine
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SniZeroRatingActivity : ThemedActivity() {

    private lateinit var binding: ActivitySniZeroRatingBinding
    private var inspectJob: Job? = null
    private var currentReport: SniInspectionReport? = null
    private var selectedMethod = SniHttpMethod.GET
    private var selectedPortOption = PortOption.PORT_443
    private var customPort: Int? = null
    private var directPhysicalEnabled = true
    private val expandedSections = mutableSetOf<String>()

    private enum class PortOption { PORT_443, PORT_80, PORT_8443, PORT_CUSTOM }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySniZeroRatingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_sni_scanner),
        )

        styleUi()
        setupTracks()
        setupInspectionModes()
        setupDirectPhysicalButton()

        binding.btnStartStop.setOnClickListener {
            if (inspectJob?.isActive == true) stopInspection() else startInspection()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        inspectJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollSniScanner.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardControls, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardEmptyState, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconSniScanner, R.drawable.ic_baseline_security_24)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconEmptySni, R.drawable.ic_action_lock)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)

        val pad = dp2px(14)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.editHost, cornerRadiusDp = 16f)
        binding.editHost.setPadding(pad, 0, pad, 0)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(
            binding.boxParamsContainer,
            cornerRadiusDp = 20f,
            strokeAlpha = 140,
        )

        val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
        val trackTint = ColorStateList.valueOf(trackBgColor)
        listOf(binding.trackMethod, binding.trackPort).forEach { it.backgroundTintList = trackTint }

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        updateDirectPhysicalButton()
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
    }

    private fun setupTracks() {
        binding.optMethodGet.setOnClickListener { selectedMethod = SniHttpMethod.GET; updateMethodTrack() }
        binding.optMethodHead.setOnClickListener { selectedMethod = SniHttpMethod.HEAD; updateMethodTrack() }

        binding.optPort443.setOnClickListener { selectedPortOption = PortOption.PORT_443; updatePortTrack() }
        binding.optPort80.setOnClickListener { selectedPortOption = PortOption.PORT_80; updatePortTrack() }
        binding.optPort8443.setOnClickListener { selectedPortOption = PortOption.PORT_8443; updatePortTrack() }
        binding.optPortCustom.setOnClickListener {
            showNumericInputDialog(
                title = getString(R.string.ping_port_hint),
                initialValue = (customPort ?: selectedPort()).toString(),
                min = 1,
                max = 65535,
            ) { value ->
                customPort = value
                selectedPortOption = PortOption.PORT_CUSTOM
                updatePortTrack()
            }
        }

        updateMethodTrack()
        updatePortTrack()
    }

    private fun updateMethodTrack() {
        val views = listOf(binding.optMethodGet, binding.optMethodHead)
        val selected = if (selectedMethod == SniHttpMethod.HEAD) binding.optMethodHead else binding.optMethodGet
        updatePillTrackSelection(views, selected)
    }

    private fun updatePortTrack() {
        val views = listOf(binding.optPort443, binding.optPort80, binding.optPort8443, binding.optPortCustom)
        val selected = when (selectedPortOption) {
            PortOption.PORT_443 -> binding.optPort443
            PortOption.PORT_80 -> binding.optPort80
            PortOption.PORT_8443 -> binding.optPort8443
            PortOption.PORT_CUSTOM -> binding.optPortCustom
        }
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
                v.backgroundTintList = ColorStateList.valueOf(selectedBgColor)
                if (v is TextView) {
                    v.setTextColor(accent)
                    v.setTypeface(null, Typeface.BOLD)
                } else if (v is ImageView) {
                    v.imageTintList = ColorStateList.valueOf(accent)
                }
            } else {
                v.background = null
                v.backgroundTintList = null
                if (v is TextView) {
                    v.setTextColor(secondaryInk)
                    v.setTypeface(null, Typeface.NORMAL)
                } else if (v is ImageView) {
                    v.imageTintList = ColorStateList.valueOf(secondaryInk)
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

    private fun selectedPort(): Int = when (selectedPortOption) {
        PortOption.PORT_443 -> 443
        PortOption.PORT_80 -> 80
        PortOption.PORT_8443 -> 8443
        PortOption.PORT_CUSTOM -> customPort ?: 443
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

    private fun setupInspectionModes() = with(binding) {
        val chips = HttpsChecks.ports.map { port ->
            Chip(this@SniZeroRatingActivity).apply {
                isCheckable = true
                text = port.toString()
                tag = port
                isChecked = port == 443
                batchPorts.addView(this)
            }
        }
        allPorts.setOnClickListener {
            val checked = allPorts.isChecked
            chips.forEach { it.isChecked = checked }
        }
        batchPorts.setOnCheckedStateChangeListener { _, ids -> allPorts.isChecked = ids.size == chips.size }
        resetBatch.setOnClickListener {
            batchHosts.text.clear()
            chips.forEach { it.isChecked = it.tag == 443 }
            verifyIp.isChecked = false
        }
        useHeaders.setOnCheckedChangeListener { _, enabled -> customHeaders.isVisible = enabled && !batchMode.isChecked }
        batchMode.setOnCheckedChangeListener { _, batch ->
            stopInspection()
            batchOptions.isVisible = batch
            editHost.isVisible = !batch
            boxParamsContainer.isVisible = !batch
            useCertSpotter.isVisible = !batch
            useHeaders.isVisible = !batch
            customHeaders.isVisible = !batch && useHeaders.isChecked
            containerSections.removeAllViews()
            cardEmptyState.isVisible = !batch
        }
    }

    private fun startInspection() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val direct = directPhysicalEnabled
        if (binding.batchMode.isChecked) {
            val hosts = runCatching { HttpsChecks.targets(binding.batchHosts.text.toString()) }.getOrNull()
            if (hosts == null) {
                binding.batchHosts.error = getString(R.string.sni_targets)
                return
            }
            val ports = binding.batchPorts.checkedChipIds.map { binding.batchPorts.findViewById<Chip>(it).tag as Int }
            if (ports.isEmpty()) {
                Toast.makeText(this, R.string.sni_pick, Toast.LENGTH_SHORT).show()
                return
            }
            val verify = binding.verifyIp.isChecked
            val client = SniZeroRatingEngine.buildHttpClient(direct, cm)
            inspect {
                val appendResult = startChecks(hosts.size * ports.size)
                HttpsChecks.run(client, hosts, ports, verify).collect {
                    appendResult(it)
                }
            }
            return
        }

        val url = SniZeroRatingEngine.targetUrl(binding.editHost.text.toString(), selectedPort())
        if (url == null) {
            binding.editHost.error = getString(R.string.sni_bad_target)
            return
        }
        val headers = try {
            SniZeroRatingEngine.requestHeaders(if (binding.useHeaders.isChecked) binding.customHeaders.text.toString() else "")
        } catch (_: IllegalArgumentException) {
            binding.customHeaders.error = getString(R.string.sni_bad_headers)
            return
        }
        inspect {
            SniZeroRatingEngine.inspect(url, headers, selectedMethod, direct, cm, binding.useCertSpotter.isChecked).collect { report ->
                currentReport = report
                renderReport(report)
            }
        }
    }

    private fun inspect(action: suspend () -> Unit) {
        currentReport = null
        binding.cardEmptyState.isVisible = false
        binding.containerSections.isVisible = true
        binding.progressIndicator.isVisible = true
        binding.btnStartStop.setText(R.string.ping_stop)
        inspectJob = lifecycleScope.launch {
            try {
                action()
            } finally {
                if (kotlinx.coroutines.currentCoroutineContext()[Job]?.isActive == true) finishInspection()
            }
        }
    }

    private fun stopInspection() {
        inspectJob?.cancel()
        inspectJob = null
        finishInspection()
    }

    private fun finishInspection() {
        binding.progressIndicator.isVisible = false
        binding.btnStartStop.setText(R.string.sni_scan_start)
    }

    private fun startChecks(total: Int): (HttpsChecks.Result) -> Unit {
        val success = mutableListOf<String>()
        var completed = 0
        val root = binding.containerSections
        root.removeAllViews()
        val pad = dp2px(12)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val summary = TextView(this).apply {
            text = getString(R.string.sni_summary, 0, total, 0)
            setPadding(pad, pad, pad, pad)
            setTypeface(null, Typeface.BOLD)
        }
        root.addView(summary)
        val copy = MaterialButton(this).apply {
            setText(R.string.sni_copy)
            ExpressiveSettingsHelper.styleOutlinedButton(this)
            isEnabled = false
            setOnClickListener { SagerNet.trySetPrimaryClip(success.joinToString("\n")) }
        }
        root.addView(copy)
        return { result ->
            val ok = result.status == Status.CONNECTED || result.status == Status.MATCH
            if (ok) success.add(result.url.host + ":" + result.url.port)
            copy.isEnabled = success.isNotEmpty()
            summary.text = getString(R.string.sni_summary, ++completed, total, success.size)
            result.reference?.let { summary.append("\n" + getString(R.string.sni_reference, it)) }
            val label = when (result.status) {
                Status.CONNECTED -> R.string.sni_connected
                Status.MATCH -> R.string.sni_match
                Status.MISMATCH -> R.string.sni_mismatch
                Status.UNAVAILABLE -> R.string.sni_unknown
                Status.DNS_ERROR -> R.string.sni_dns
                Status.FAILED -> R.string.sni_failed
            }
            val card = MaterialCardView(this)
            ExpressiveSettingsHelper.styleExpressiveCard(card, cornerRadiusDp = 16f)
            card.addView(TextView(this).apply {
                setPadding(pad, pad, pad, pad)
                text = buildString {
                    appendLine(result.url.host + ":" + result.url.port)
                    append(getString(label))
                    result.code?.let { append(" · HTTP " + it) }
                    result.trace?.let { trace ->
                        append("\n" + trace.ip)
                        trace.colo?.let { append(" · " + it) }
                    }
                }
                if (ok) setTextColor(accent)
                setTextIsSelectable(true)
            })
            root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp2px(6) })
        }
    }

    private fun renderReport(report: SniInspectionReport) {
        binding.containerSections.removeAllViews()

        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorWarning = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val colorInfo = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)

        // 1. Response Headers
        report.httpInfo?.let { http ->
            val ok = http.error.isBlank() && http.statusCode in 100..499
            val tags = buildList {
                if (http.statusCode > 0) add(http.statusCode.toString())
                if (http.serverHeader.isNotBlank()) add(http.serverHeader.take(24))
                if (http.contentType.isNotBlank()) add(http.contentType.take(24))
            }
            val rows = buildList {
                add(Triple("Route", http.routeLabel, false))
                add(Triple("Request", http.requestUrl, false))
                add(Triple("Status", if (http.error.isBlank()) http.statusLine else http.error, ok))
                http.headers.forEach { (k, v) -> add(Triple(k, v, false)) }
            }
            addSectionCard(
                key = "http",
                iconRes = R.drawable.baseline_public_24,
                iconTint = colorInfo,
                title = getString(R.string.sni_sec_http),
                ok = ok,
                subtitle = if (http.error.isBlank()) http.statusLine else http.error,
                tags = tags,
                tagColor = colorInfo,
                rttText = "${http.rttMs} ms",
                rows = rows,
                copyText = buildString {
                    appendLine("Response Headers (${report.host})")
                    rows.forEach { appendLine("${it.first}: ${it.second}") }
                }.trimEnd(),
            )
        }

        // 2. TLS / SNI
        report.tlsInfo?.let { tls ->
            val ok = tls.error.isBlank()
            val tags = buildList {
                if (tls.protocol != "-") add(tls.protocol)
                if (tls.issuer != "-") add(tls.issuer.take(28))
            }
            val rows = if (ok) {
                listOf(
                    Triple("SNI host", tls.sniHost, false),
                    Triple("Port", tls.port.toString(), false),
                    Triple("Protocol", tls.protocol, true),
                    Triple("Cipher", tls.cipher, false),
                    Triple("Peer", tls.peer, false),
                    Triple("Subject", tls.subject, false),
                    Triple("Issuer", tls.issuer, false),
                    Triple("Valid from", tls.validFrom, false),
                    Triple("Expires", tls.expires, (tls.daysLeft ?: 0L) > 14L),
                    Triple("Signature", tls.signatureAlg, false),
                    Triple("Public key", tls.publicKeyInfo, false),
                    Triple("Serial", tls.serialHex, false),
                    Triple("Chain", "${tls.chainCount} certificate(s)", false),
                    Triple("SAN (${tls.sanList.size})", tls.sanList.take(8).joinToString(",\n").ifEmpty { "-" }, false),
                )
            } else {
                listOf(
                    Triple("SNI host", tls.sniHost, false),
                    Triple("Port", tls.port.toString(), false),
                    Triple("Error", tls.error, false),
                )
            }
            addSectionCard(
                key = "tls",
                iconRes = R.drawable.ic_action_lock,
                iconTint = accent,
                title = "TLS / SNI",
                ok = ok,
                subtitle = if (ok) "${tls.protocol} · ${tls.cipher}" else tls.error,
                tags = tags,
                tagColor = accent,
                rttText = "${tls.rttMs} ms",
                rows = rows,
                copyText = buildString {
                    appendLine("TLS / SNI (${tls.sniHost}:${tls.port})")
                    rows.forEach { appendLine("${it.first}: ${it.second}") }
                }.trimEnd(),
            )
        }

        // 3. IP Addresses
        report.ipInfo?.let { ip ->
            val ok = ip.error.isBlank() && (ip.ipv4.isNotEmpty() || ip.ipv6.isNotEmpty())
            val tags = buildList {
                if (ip.ipv4.isNotEmpty()) add("IPv4 ×${ip.ipv4.size}")
                if (ip.ipv6.isNotEmpty()) add("IPv6 ×${ip.ipv6.size}")
            }
            val allIps = (ip.ipv4.map { "IPv4" to it } + ip.ipv6.map { "IPv6" to it })
            val rows = buildList {
                add(Triple("Hostname", ip.hostname, false))
                if (ip.error.isNotBlank()) add(Triple("Error", ip.error, false))
                allIps.forEach { (label, addr) -> add(Triple(label, addr, true)) }
            }
            addSectionCard(
                key = "ips",
                iconRes = R.drawable.ic_test_ip_24,
                iconTint = colorWarning,
                title = getString(R.string.sni_sec_ips),
                ok = ok,
                subtitle = if (ok) "${allIps.size} address(es) · ${(ip.ipv4 + ip.ipv6).firstOrNull().orEmpty()}" else ip.error,
                tags = tags,
                tagColor = colorWarning,
                rttText = "${ip.rttMs} ms",
                rows = rows,
                copyText = (ip.ipv4 + ip.ipv6).joinToString("\n").ifEmpty { ip.error },
            )
        }

        // 4. CDN
        report.cdnInfo?.let { cdn ->
            val rows = buildList {
                add(Triple("CDN", getString(R.string.sni_hosts, cdn.entries.size), false))
                cdn.entries.forEach { entry ->
                    val ipStr = if (entry.ips.isNotEmpty()) "\n↳ ${entry.ips.joinToString("; ")}" else ""
                    add(Triple(entry.provider, "${entry.hostname} [${entry.source}]$ipStr", true))
                }
            }
            addSectionCard(
                key = "cdn",
                iconRes = R.drawable.ic_file_cloud_queue,
                iconTint = colorError,
                title = "CDN",
                ok = cdn.error.isBlank(),
                subtitle = cdn.error.ifBlank { cdn.primaryProvider + " [" + cdn.entries.first().source + "]" },
                tags = cdn.providers.take(4),
                tagColor = colorError,
                rttText = "${cdn.rttMs} ms",
                rows = rows,
                copyText = buildString {
                    cdn.entries.forEach { appendLine("${it.provider}: ${it.hostname} (${it.ips.joinToString(", ")})") }
                }.trimEnd(),
            )
        }

        // 5. Certificate Transparency
        report.ctInfo?.let { ct ->
            val ok = ct.error.isBlank() && ct.certCount > 0
            val status = when {
                ok -> getString(R.string.sni_ct_summary, ct.certCount, ct.hostnames.size)
                ct.error.isBlank() -> getString(R.string.sni_ct_empty)
                ct.error.contains("timeout", ignoreCase = true) ||
                    ct.error.contains("timed out", ignoreCase = true) -> getString(R.string.sni_ct_timeout, ct.source)
                else -> ct.error
            }
            val leaf = report.tlsInfo?.takeIf { !ok && it.error.isBlank() && it.chainCount > 0 }
            val rows = buildList {
                add(Triple(getString(R.string.sni_ct_domain), ct.domain, false))
                add(Triple(ct.source, status, false))
                ct.hostnames.forEach { add(Triple("Host", it, false)) }
                if (leaf != null) {
                    add(Triple("TLS", leaf.subject, false))
                    add(Triple(getString(R.string.sni_ct_issuer), leaf.issuer, false))
                    add(Triple(getString(R.string.sni_ct_expiry), leaf.expires, false))
                    add(Triple("TLS SAN", leaf.sanList.joinToString(",\n").ifEmpty { "-" }, false))
                }
            }
            addSectionCard(
                key = "ct",
                iconRes = R.drawable.ic_baseline_manage_search_24,
                iconTint = colorSuccess,
                title = getString(R.string.sni_ct_title) + " · " + ct.source,
                ok = ok,
                subtitle = status,
                tags = if (leaf != null) listOf(getString(R.string.sni_ct_tls)) else emptyList(),
                tagColor = colorSuccess,
                rttText = if (ct.rttMs >= 1000) String.format(java.util.Locale.US, "%.1f s", ct.rttMs / 1000.0) else "${ct.rttMs} ms",
                rows = rows,
                copyText = if (ok) ct.hostnames.joinToString("\n") else rows.joinToString("\n") { it.first + ": " + it.second },
            )
        }
    }

    private fun addSectionCard(
        key: String,
        iconRes: Int,
        iconTint: Int,
        title: String,
        ok: Boolean,
        subtitle: String,
        tags: List<String>,
        tagColor: Int,
        rttText: String,
        rows: List<Triple<String, String, Boolean>>,
        copyText: String,
    ) {
        val isNight = Theme.usingNightMode(this)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val isExpanded = expandedSections.contains(key)

        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp2px(12) }
        }
        ExpressiveSettingsHelper.styleExpressiveCard(card, cornerRadiusDp = 20f)

        val rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(16), dp2px(14), dp2px(16), dp2px(14))
        }

        // Header Row
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
        }
        val iconView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(36), dp2px(36)).apply { marginEnd = dp2px(12) }
        }
        ExpressiveSettingsHelper.applySquircleIcon(
            iconView,
            iconRes,
            sizeDp = 36,
            iconSizeDp = 18,
            customContainerColor = ColorUtils.setAlphaComponent(iconTint, if (isNight) 54 else 32),
            customIconColor = iconTint,
        )

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLine.addView(TextView(this).apply {
            text = title
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryInk)
        })
        titleLine.addView(ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(15), dp2px(15)).apply { marginStart = dp2px(6) }
            setImageResource(if (ok) R.drawable.ic_baseline_check_circle_24 else R.drawable.ic_baseline_running_with_errors_24)
            imageTintList = ColorStateList.valueOf(if (ok) colorSuccess else colorError)
        })
        titleCol.addView(titleLine)
        titleCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(if (ok) colorSuccess else colorError)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        val rttTv = TextView(this).apply {
            text = rttText
            textSize = 12f
            fontFeatureSettings = "tnum"
            setTextColor(secondaryInk)
            setPadding(dp2px(8), 0, dp2px(6), 0)
        }
        val chevron = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(20), dp2px(20))
            setImageResource(if (isExpanded) R.drawable.ic_baseline_expand_less_24 else R.drawable.ic_baseline_expand_more_24)
            imageTintList = ColorStateList.valueOf(secondaryInk)
        }

        headerRow.addView(iconView)
        headerRow.addView(titleCol)
        headerRow.addView(rttTv)
        headerRow.addView(chevron)
        rootCol.addView(headerRow)

        // Tags Row
        if (tags.isNotEmpty()) {
            val tagsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp2px(8) }
            }
            tags.forEachIndexed { i, tag ->
                tagsRow.addView(TextView(this).apply {
                    text = tag
                    textSize = 11f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setPadding(dp2px(8), dp2px(3), dp2px(8), dp2px(3))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { if (i > 0) marginStart = dp2px(6) }
                    ExpressiveSettingsHelper.styleExpressiveBadge(this, tagColor)
                })
            }
            rootCol.addView(tagsRow)
        }

        // Collapsible Body
        val bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (isExpanded) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp2px(12) }
        }
        rows.forEachIndexed { idx, (label, value, highlight) ->
            val kvRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp2px(5), 0, dp2px(5))
                isClickable = true
                setOnClickListener {
                    SagerNet.trySetPrimaryClip(value)
                    Toast.makeText(this@SniZeroRatingActivity, R.string.grp_copied, Toast.LENGTH_SHORT).show()
                }
            }
            kvRow.addView(TextView(this).apply {
                text = label
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, 0, dp2px(10), 0)
                setTextColor(secondaryInk)
                layoutParams = LinearLayout.LayoutParams(dp2px(132), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            val displayVal = if (value.length > 180) value.take(180) + "…" else value
            kvRow.addView(TextView(this).apply {
                text = displayVal
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextColor(if (highlight) colorSuccess else primaryInk)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            bodyCol.addView(kvRow)
            if (idx < rows.lastIndex) {
                bodyCol.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1,
                    )
                    setBackgroundColor(ColorUtils.setAlphaComponent(secondaryInk, 24))
                })
            }
        }

        // Copy Button Row
        val copyBtn = TextView(this).apply {
            text = getString(R.string.action_copy)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(accent)
            gravity = Gravity.END
            setPadding(dp2px(8), dp2px(10), dp2px(4), dp2px(2))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                SagerNet.trySetPrimaryClip(copyText)
                Toast.makeText(this@SniZeroRatingActivity, R.string.grp_copied, Toast.LENGTH_SHORT).show()
            }
        }
        bodyCol.addView(copyBtn)
        rootCol.addView(bodyCol)

        headerRow.setOnClickListener {
            val nowExpanded = bodyCol.visibility != View.VISIBLE
            if (nowExpanded) expandedSections.add(key) else expandedSections.remove(key)
            bodyCol.visibility = if (nowExpanded) View.VISIBLE else View.GONE
            chevron.setImageResource(if (nowExpanded) R.drawable.ic_baseline_expand_less_24 else R.drawable.ic_baseline_expand_more_24)
        }

        card.addView(rootCol)
        binding.containerSections.addView(card)
    }
}
