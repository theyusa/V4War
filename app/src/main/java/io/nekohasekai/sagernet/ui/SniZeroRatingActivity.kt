package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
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
import io.nekohasekai.sagernet.databinding.ActivitySniZeroRatingBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.toolbox.SniProbeMode
import io.nekohasekai.sagernet.utils.toolbox.SniProbeResult
import io.nekohasekai.sagernet.utils.toolbox.SniZeroRatingEngine
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SniZeroRatingActivity : ThemedActivity() {

    private lateinit var binding: ActivitySniZeroRatingBinding
    private var scanJob: Job? = null
    private val results = mutableListOf<SniProbeResult>()
    private var selectedMode = SniProbeMode.TLS_SNI
    private var selectedPortOption = PortOption.PORT_443
    private var customPort: Int? = null
    private var directPhysicalEnabled = true
    private var copyAction: ExpressiveSettingsHelper.FloatingPillAction? = null

    private enum class PortOption { PORT_443, PORT_80, PORT_8443, PORT_CUSTOM }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySniZeroRatingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_sni_scanner),
        )
        copyAction = header?.addActionButton(
            this,
            R.drawable.ic_content_copy,
            getString(R.string.action_copy),
        ) {
            if (results.isEmpty()) return@addActionButton
            val report = SniZeroRatingEngine.formatReachableReport(selectedMode, selectedPort(), results)
            val ok = SagerNet.trySetPrimaryClip(report)
            Toast.makeText(
                this,
                if (ok) R.string.grp_copied else R.string.action_export_err,
                Toast.LENGTH_SHORT,
            ).show()
        }
        copyAction?.container?.visibility = View.GONE

        binding.editDomains.setText(SniZeroRatingEngine.defaultDomainText())
        styleUi()
        setupTracks()
        setupDirectPhysicalButton()

        binding.btnPresets.setOnClickListener {
            showExpressiveChoiceSheet(
                context = this,
                title = getString(R.string.tools_quick_presets),
                options = SniZeroRatingEngine.PRESET_PACKS.map { pack ->
                    ExpressiveChoiceOption(
                        label = pack.title,
                        description = pack.description,
                        iconRes = R.drawable.ic_baseline_security_24,
                    )
                },
                selectedIndex = -1,
            ) { idx ->
                val text = SniZeroRatingEngine.PRESET_PACKS[idx].domains.joinToString("\n")
                binding.editDomains.setText(text)
                binding.editDomains.setSelection(text.length)
            }
        }

        binding.btnStartStop.setOnClickListener {
            if (scanJob?.isActive == true) stopScan() else startScan()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scanJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollSniScanner.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardControls, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardSummary, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardResults, cornerRadiusDp = 20f)
        listOf(
            binding.tileSniScanned,
            binding.tileSniReachable,
            binding.tileSniFastest,
        ).forEach { ExpressiveSettingsHelper.styleExpressiveNestedBox(it, cornerRadiusDp = 14f, strokeAlpha = 160) }
        ExpressiveSettingsHelper.applySquircleIcon(binding.iconSniScanner, R.drawable.ic_baseline_security_24)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnPresets)

        val pad = dp2px(14)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.editDomains, cornerRadiusDp = 16f)
        binding.editDomains.setPadding(pad, pad, pad, pad)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(
            binding.boxParamsContainer,
            cornerRadiusDp = 20f,
            strokeAlpha = 140,
        )

        val trackBgColor = ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 16)
        val trackTint = ColorStateList.valueOf(trackBgColor)
        listOf(binding.trackMode, binding.trackPort).forEach { it.backgroundTintList = trackTint }

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        updateDirectPhysicalButton()
        binding.progressIndicator.setIndicatorColor(accent)
        binding.progressIndicator.trackColor = ColorUtils.setAlphaComponent(accent, 45)
    }

    private fun setupTracks() {
        binding.optModeTls.setOnClickListener {
            selectedMode = SniProbeMode.TLS_SNI
            if (selectedPortOption == PortOption.PORT_80) {
                selectedPortOption = PortOption.PORT_443
                updatePortTrack()
            }
            updateModeTrack()
        }
        binding.optModeHttps.setOnClickListener {
            selectedMode = SniProbeMode.HTTPS
            if (selectedPortOption == PortOption.PORT_80) {
                selectedPortOption = PortOption.PORT_443
                updatePortTrack()
            }
            updateModeTrack()
        }
        binding.optModeHttp.setOnClickListener {
            selectedMode = SniProbeMode.HTTP
            if (selectedPortOption == PortOption.PORT_443) {
                selectedPortOption = PortOption.PORT_80
                updatePortTrack()
            }
            updateModeTrack()
        }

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

        updateModeTrack()
        updatePortTrack()
    }

    private fun updateModeTrack() {
        val views = listOf(binding.optModeTls, binding.optModeHttps, binding.optModeHttp)
        val selected = when (selectedMode) {
            SniProbeMode.TLS_SNI -> binding.optModeTls
            SniProbeMode.HTTPS -> binding.optModeHttps
            SniProbeMode.HTTP -> binding.optModeHttp
        }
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

    private fun startScan() {
        val domains = SniZeroRatingEngine.parseDomains(binding.editDomains.text?.toString().orEmpty())
        if (domains.isEmpty()) {
            Toast.makeText(this, R.string.ping_empty_host_error, Toast.LENGTH_SHORT).show()
            return
        }

        results.clear()
        renderResults()
        binding.progressIndicator.visibility = View.VISIBLE
        binding.btnStartStop.setText(R.string.ping_stop)

        scanJob?.cancel()
        val cm = getSystemService(ConnectivityManager::class.java)
        scanJob = lifecycleScope.launch {
            SniZeroRatingEngine.scan(
                domains = domains,
                mode = selectedMode,
                port = selectedPort(),
                directPhysical = directPhysicalEnabled,
                connectivity = cm,
            ).collect { res ->
                results.add(res)
                renderResults()
            }
            binding.progressIndicator.visibility = View.GONE
            binding.btnStartStop.setText(R.string.sni_scan_start)
        }
    }

    private fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        binding.progressIndicator.visibility = View.GONE
        binding.btnStartStop.setText(R.string.sni_scan_start)
    }

    private fun renderResults() {
        binding.containerResults.removeAllViews()
        if (results.isEmpty()) {
            copyAction?.container?.visibility = View.GONE
            binding.cardSummary.visibility = View.GONE
            binding.textResultsEmpty.visibility = View.VISIBLE
            binding.containerResults.visibility = View.GONE
            binding.textResultsHeader.text = getString(R.string.sni_results_title)
            return
        }

        copyAction?.container?.visibility = View.VISIBLE
        binding.cardSummary.visibility = View.VISIBLE
        binding.textResultsEmpty.visibility = View.GONE
        binding.containerResults.visibility = View.VISIBLE

        val sorted = results.sortedWith(
            compareBy<SniProbeResult> { !it.reachable }.thenBy { it.rttMs ?: Long.MAX_VALUE },
        )
        val reachableList = sorted.filter { it.reachable }
        val fastest = reachableList.firstOrNull()

        binding.textResultsHeader.text = getString(R.string.sni_results_count, reachableList.size, sorted.size)
        binding.textStatScanned.text = sorted.size.toString()
        binding.textStatReachable.text = reachableList.size.toString()
        binding.textStatFastest.text = fastest?.rttMs?.let { "$it ms" } ?: "-"

        val colorSuccess = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val colorWarning = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val colorError = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val rowBg = Theme.resolveNestedBoxBackground(this)
        val outlineVar = resolveThemeColor(this, com.google.android.material.R.attr.colorOutlineVariant)

        binding.textStatReachable.setTextColor(if (reachableList.isNotEmpty()) colorSuccess else colorError)
        binding.textStatFastest.setTextColor(if (fastest != null) colorSuccess else primaryInk)

        sorted.forEachIndexed { idx, res ->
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
                    setStroke(dp2px(1).coerceAtLeast(1), if (res.reachable) accent else outlineVar)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    SagerNet.trySetPrimaryClip(res.domain)
                    Toast.makeText(this@SniZeroRatingActivity, R.string.grp_copied, Toast.LENGTH_SHORT).show()
                }
            }

            val badge = TextView(this).apply {
                text = res.statusLabel
                textSize = 11f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp2px(8), dp2px(3), dp2px(8), dp2px(3))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp2px(10) }
                val badgeColor = when {
                    res.reachable -> colorSuccess
                    res.statusLabel == "TIMEOUT" -> colorWarning
                    else -> colorError
                }
                ExpressiveSettingsHelper.styleExpressiveBadge(this, badgeColor)
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(TextView(this).apply {
                text = res.domain
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", if (res.reachable) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (res.reachable) primaryInk else secondaryInk)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (res.detail.isNotBlank()) {
                infoCol.addView(TextView(this).apply {
                    text = res.detail
                    textSize = 11f
                    setTextColor(secondaryInk)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }

            val rttTv = TextView(this).apply {
                text = res.rttMs?.let { "$it ms" } ?: "-"
                textSize = 13f
                fontFeatureSettings = "tnum"
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setPadding(dp2px(8), 0, 0, 0)
                setTextColor(if (res.reachable) colorSuccess else secondaryInk)
            }

            row.addView(badge)
            row.addView(infoCol)
            row.addView(rttTv)
            binding.containerResults.addView(row)
        }
    }
}
