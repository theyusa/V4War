package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.ActivityDnsBenchmarkBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.toolbox.DnsBenchmarkEngine
import io.nekohasekai.sagernet.utils.toolbox.DnsBenchmarkProtocolFilter
import io.nekohasekai.sagernet.utils.toolbox.DnsBenchmarkResult
import io.nekohasekai.sagernet.utils.toolbox.DnsBenchmarkSource
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

class DnsBenchmarkActivity : ThemedActivity() {

    private lateinit var binding: ActivityDnsBenchmarkBinding
    private var benchJob: Job? = null
    private val results = mutableListOf<DnsBenchmarkResult>()
    private val customEndpoints = mutableListOf<String>()
    private var selectedFilter = DnsBenchmarkProtocolFilter.ALL
    private var selectedSource = DnsBenchmarkSource.ALL
    private var directPhysicalEnabled = true
    private var bestResult: DnsBenchmarkResult? = null
    private var copyAction: ExpressiveSettingsHelper.FloatingPillAction? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDnsBenchmarkBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_dns_benchmark),
        )
        copyAction = header?.addActionButton(
            this,
            R.drawable.ic_content_copy,
            getString(R.string.action_copy),
        ) {
            if (results.isEmpty()) return@addActionButton
            val domain = binding.editDomain.text?.toString().orEmpty().trim().ifEmpty { "cloudflare.com" }
            val report = DnsBenchmarkEngine.formatReport(domain, results)
            val ok = SagerNet.trySetPrimaryClip(report)
            Toast.makeText(
                this,
                if (ok) R.string.grp_copied else R.string.action_export_err,
                Toast.LENGTH_SHORT,
            ).show()
        }
        copyAction?.container?.visibility = View.GONE

        styleUi()
        refreshActiveDnsBanner()
        setupTracks()
        setupDirectPhysicalButton()

        binding.btnAddCustom.setOnClickListener { showCustomDnsDialog() }
        binding.btnStartStop.setOnClickListener {
            if (benchJob?.isActive == true) stopBenchmark() else startBenchmark()
        }
        binding.btnApplyBestRemote.setOnClickListener {
            bestResult?.let { applyDns(it.target.address, toRemote = true, toDirect = false) }
        }
        binding.btnApplyBestDirect.setOnClickListener {
            bestResult?.let { applyDns(it.target.address, toRemote = false, toDirect = true) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        benchJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollDnsBenchmark.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardControls, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardBestResult, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardResults, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconDnsBenchmark, R.drawable.ic_action_dns)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnAddCustom)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnApplyBestRemote)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnApplyBestDirect)

        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.boxActiveDns, cornerRadiusDp = 16f, strokeAlpha = 140)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.editDomain, cornerRadiusDp = 16f)
        binding.editDomain.setPadding(dp2px(14), 0, dp2px(14), 0)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(
            binding.boxParamsContainer,
            cornerRadiusDp = 20f,
            strokeAlpha = 140,
        )

        val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
        val trackTint = ColorStateList.valueOf(trackBgColor)
        listOf(binding.trackProtocol, binding.trackSource).forEach { it.backgroundTintList = trackTint }

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        updateDirectPhysicalButton()
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
    }

    private fun refreshActiveDnsBanner() {
        binding.textActiveRemote.text = "${getString(R.string.remote_dns)}: ${DataStore.remoteDns}"
        binding.textActiveDirect.text = "${getString(R.string.direct_dns)}: ${DataStore.directDns}"
    }

    private fun setupTracks() {
        binding.optProtoAll.setOnClickListener { selectedFilter = DnsBenchmarkProtocolFilter.ALL; updateProtocolTrack() }
        binding.optProtoDoh.setOnClickListener { selectedFilter = DnsBenchmarkProtocolFilter.DOH; updateProtocolTrack() }
        binding.optProtoDot.setOnClickListener { selectedFilter = DnsBenchmarkProtocolFilter.DOT; updateProtocolTrack() }
        binding.optProtoDoq.setOnClickListener { selectedFilter = DnsBenchmarkProtocolFilter.DOQ; updateProtocolTrack() }
        binding.optProtoUdp.setOnClickListener { selectedFilter = DnsBenchmarkProtocolFilter.UDP_TCP; updateProtocolTrack() }

        binding.optSrcAll.setOnClickListener { selectedSource = DnsBenchmarkSource.ALL; updateSourceTrack() }
        binding.optSrcRemote.setOnClickListener { selectedSource = DnsBenchmarkSource.REMOTE; updateSourceTrack() }
        binding.optSrcDirect.setOnClickListener { selectedSource = DnsBenchmarkSource.DIRECT; updateSourceTrack() }

        updateProtocolTrack()
        updateSourceTrack()
    }

    private fun updateProtocolTrack() {
        val views = listOf(
            binding.optProtoAll,
            binding.optProtoDoh,
            binding.optProtoDot,
            binding.optProtoDoq,
            binding.optProtoUdp,
        )
        val selected = when (selectedFilter) {
            DnsBenchmarkProtocolFilter.ALL -> binding.optProtoAll
            DnsBenchmarkProtocolFilter.DOH -> binding.optProtoDoh
            DnsBenchmarkProtocolFilter.DOT -> binding.optProtoDot
            DnsBenchmarkProtocolFilter.DOQ -> binding.optProtoDoq
            DnsBenchmarkProtocolFilter.UDP_TCP -> binding.optProtoUdp
        }
        updatePillTrackSelection(views, selected)
    }

    private fun updateSourceTrack() {
        val views = listOf(binding.optSrcAll, binding.optSrcRemote, binding.optSrcDirect)
        val selected = when (selectedSource) {
            DnsBenchmarkSource.ALL -> binding.optSrcAll
            DnsBenchmarkSource.REMOTE -> binding.optSrcRemote
            DnsBenchmarkSource.DIRECT -> binding.optSrcDirect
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

    private fun showCustomDnsDialog() {
        val primaryText = getColorAttr(android.R.attr.textColorPrimary)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp2px(20)
            setPadding(p, p, p, dp2px(16))
        }
        container.addView(TextView(this).apply {
            text = getString(R.string.dns_bench_add_custom)
            textSize = 18f
            setTextColor(primaryText)
        })
        val edit = TextInputEditText(this).apply {
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 1
        }
        val til = TextInputLayout(this).apply {
            hint = "DoH / DoT / DoQ / TCP / UDP"
            placeholderText = "https://1.1.1.1/dns-query"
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
            val raw = edit.text?.toString()?.trim().orEmpty()
            if (DnsBenchmarkEngine.classifyProtocol(raw) == null) {
                til.error = getString(R.string.invalid_dns_address)
                return@setOnClickListener
            }
            if (!customEndpoints.contains(raw)) customEndpoints.add(0, raw)
            Toast.makeText(this, raw, Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun startBenchmark() {
        val domain = binding.editDomain.text?.toString().orEmpty().trim().ifEmpty { "cloudflare.com" }
        val targets = DnsBenchmarkEngine.buildTargets(selectedSource, selectedFilter, customEndpoints)
        if (targets.isEmpty()) {
            Toast.makeText(this, R.string.dns_bench_results_empty, Toast.LENGTH_SHORT).show()
            return
        }

        results.clear()
        bestResult = null
        renderResults()
        binding.progressIndicator.visibility = View.VISIBLE
        binding.btnStartStop.setText(R.string.ping_stop)

        benchJob?.cancel()
        val cm = getSystemService(ConnectivityManager::class.java)
        benchJob = lifecycleScope.launch {
            DnsBenchmarkEngine.benchmark(
                targets = targets,
                domain = domain,
                directPhysical = directPhysicalEnabled,
                connectivity = cm,
            ).collect { result ->
                results.add(result)
                renderResults()
            }
            val working = results.filter { it.success }
            val times = working.mapNotNull { it.rttMs }
            HomeTool.BENCHMARK.record(
                toolLatency(times.minOrNull()), working.size.toString() + "/" + results.size,
                toolLatency(times.average()),
            )
            binding.progressIndicator.visibility = View.GONE
            binding.btnStartStop.setText(R.string.dns_benchmark_start)
        }
    }

    private fun stopBenchmark() {
        benchJob?.cancel()
        benchJob = null
        binding.progressIndicator.visibility = View.GONE
        binding.btnStartStop.setText(R.string.dns_benchmark_start)
    }

    private fun renderResults() {
        binding.containerResults.removeAllViews()
        if (results.isEmpty()) {
            copyAction?.container?.visibility = View.GONE
            binding.cardBestResult.visibility = View.GONE
            binding.textResultsEmpty.visibility = View.VISIBLE
            binding.containerResults.visibility = View.GONE
            binding.textResultsHeader.text = getString(R.string.dns_bench_results_title)
            return
        }

        copyAction?.container?.visibility = View.VISIBLE
        binding.textResultsEmpty.visibility = View.GONE
        binding.containerResults.visibility = View.VISIBLE

        val sorted = results.sortedWith(
            compareBy<DnsBenchmarkResult> { !it.success }.thenBy { it.rttMs ?: Double.MAX_VALUE },
        )
        val okCount = sorted.count { it.success }
        binding.textResultsHeader.text = getString(R.string.dns_bench_results_count, okCount, sorted.size)

        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorWarning = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        val isNight = Theme.usingNightMode(this)

        val fastest = sorted.firstOrNull { it.success }
        bestResult = fastest
        if (fastest != null) {
            binding.cardBestResult.visibility = View.VISIBLE
            ExpressiveSettingsHelper.applySquircleIcon(
                binding.iconBestDns,
                R.drawable.ic_baseline_check_circle_24,
                sizeDp = 36,
                iconSizeDp = 20,
                customContainerColor = ColorUtils.setAlphaComponent(colorSuccess, if (isNight) 54 else 34),
                customIconColor = colorSuccess,
            )
            binding.textBestTitle.text = "${fastest.target.name} · ${fastest.target.protocol.label}"
            binding.textBestAddress.text = fastest.target.address
            binding.textBestRtt.text = String.format(Locale.US, "%.1f ms", fastest.rttMs ?: 0.0)
            binding.textBestRtt.setTextColor(rttSemanticColor(fastest.rttMs, colorSuccess, colorWarning, colorError, primaryInk))
        } else {
            binding.cardBestResult.visibility = View.GONE
        }

        val rowBg = Theme.resolveNestedBoxBackground(this)
        val outlineVar = resolveThemeColor(this, com.google.android.material.R.attr.colorOutlineVariant)

        sorted.forEachIndexed { idx, res ->
            val isFastest = (res == fastest)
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
                    setStroke(dp2px(1).coerceAtLeast(1), if (isFastest) accent else outlineVar)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { showApplySheet(res) }
            }

            val badge = TextView(this).apply {
                text = res.target.protocol.label
                textSize = 11f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp2px(8), dp2px(3), dp2px(8), dp2px(3))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp2px(10) }
                val badgeColor = if (res.success) accent else colorError
                ExpressiveSettingsHelper.styleExpressiveBadge(this, badgeColor)
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(TextView(this).apply {
                text = res.target.name
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", if (isFastest) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(primaryInk)
                maxLines = 1
            })
            infoCol.addView(TextView(this).apply {
                text = res.target.address
                textSize = 11.5f
                setTextColor(secondaryInk)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            if (!res.success && res.error.isNotBlank()) {
                infoCol.addView(TextView(this).apply {
                    text = res.error
                    textSize = 11f
                    setTextColor(colorError)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            } else if (res.resolvedIp.isNotBlank()) {
                infoCol.addView(TextView(this).apply {
                    text = "${res.rcodeName} · ${res.resolvedIp}"
                    textSize = 11f
                    fontFeatureSettings = "tnum"
                    setTextColor(secondaryInk)
                    maxLines = 1
                })
            }

            val rttTv = TextView(this).apply {
                text = res.rttMs?.let { String.format(Locale.US, "%.1f ms", it) } ?: "ERR"
                textSize = 13f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp2px(8), 0, 0, 0)
                setTextColor(
                    if (res.success) rttSemanticColor(res.rttMs, colorSuccess, colorWarning, colorError, primaryInk)
                    else colorError,
                )
            }

            row.addView(badge)
            row.addView(infoCol)
            row.addView(rttTv)
            binding.containerResults.addView(row)
        }
    }

    private fun showApplySheet(res: DnsBenchmarkResult) {
        val options = listOf(
            ExpressiveChoiceOption(
                label = getString(R.string.dns_bench_apply_remote),
                description = res.target.address,
                iconRes = R.drawable.ic_action_dns,
            ),
            ExpressiveChoiceOption(
                label = getString(R.string.dns_bench_apply_direct),
                description = res.target.address,
                iconRes = R.drawable.ic_baseline_alt_route_24,
            ),
            ExpressiveChoiceOption(
                label = getString(R.string.dns_bench_apply_both),
                description = res.target.address,
                iconRes = R.drawable.ic_baseline_check_circle_24,
            ),
            ExpressiveChoiceOption(
                label = getString(R.string.action_copy),
                description = res.target.address,
                iconRes = R.drawable.ic_content_copy,
            ),
        )
        showExpressiveChoiceSheet(
            context = this,
            title = "${res.target.name} (${res.target.protocol.label})",
            options = options,
            selectedIndex = -1,
        ) { idx ->
            when (idx) {
                0 -> applyDns(res.target.address, toRemote = true, toDirect = false)
                1 -> applyDns(res.target.address, toRemote = false, toDirect = true)
                2 -> applyDns(res.target.address, toRemote = true, toDirect = true)
                3 -> {
                    SagerNet.trySetPrimaryClip(res.target.address)
                    Toast.makeText(this, R.string.grp_copied, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun applyDns(address: String, toRemote: Boolean, toDirect: Boolean) {
        if (toRemote) DnsBenchmarkEngine.applyToRemoteDns(address)
        if (toDirect) DnsBenchmarkEngine.applyToDirectDns(address)
        refreshActiveDnsBanner()
        needReload()
        Toast.makeText(this, getString(R.string.dns_bench_applied, address), Toast.LENGTH_SHORT).show()
    }

    private fun rttSemanticColor(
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
}
