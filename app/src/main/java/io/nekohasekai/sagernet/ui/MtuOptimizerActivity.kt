package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.AutoMtuResolver
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.databinding.ActivityMtuOptimizerBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.toolbox.MtuProbeEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Path MTU Discovery (PMTU) optimizer using the "Cetvel" (ruler gauge) UI.
 * Binary-searches unfragmented IPv4 MTU via `ping -M do -s <payload>` and lets the user
 * apply the recommended protocol-aware TUN MTU, raw line MTU, or Jumbo 9000.
 */
class MtuOptimizerActivity : ThemedActivity() {

    private lateinit var binding: ActivityMtuOptimizerBinding
    private var probeJob: Job? = null
    private val steps = mutableListOf<MtuProbeEngine.ProbeStep>()
    private var lastRecommendation: MtuProbeEngine.Recommendation? = null
    private var selectedChoice: Choice = Choice.RECOMMENDED
    private var selectedHost: String = "1.1.1.1"
    private var customInputVisible: Boolean = false
    private var stepsExpanded: Boolean = false
    private var activeAttemptMtu: Int? = null

    private enum class Choice { RECOMMENDED, LINE, JUMBO }

    private val passColor by lazy { Color.parseColor(if (Theme.usingNightMode(this)) "#34D399" else "#059669") }
    private val failColor by lazy { Color.parseColor(if (Theme.usingNightMode(this)) "#FB7185" else "#E11D48") }
    private val lineColor by lazy { Color.parseColor(if (Theme.usingNightMode(this)) "#38BDF8" else "#0284C7") }
    private val jumboColor by lazy { Color.parseColor(if (Theme.usingNightMode(this)) "#FBBF24" else "#D97706") }
    private val measuredViolet by lazy { Color.parseColor(if (Theme.usingNightMode(this)) "#A78BFA" else "#7C3AED") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMtuOptimizerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_mtu_optimizer),
        )
        header?.addActionButton(
            this,
            R.drawable.ic_baseline_info_24,
            getString(R.string.network_interfaces_info_cd),
        ) {
            showInfoSheet()
        }
        header?.addActionButton(
            this,
            R.drawable.ic_content_copy,
            getString(R.string.action_copy),
        ) {
            copyReport()
        }

        // Keep sticky apply bar cleanly above navigation bar insets
        ViewCompat.setOnApplyWindowInsetsListener(binding.applyBar) { v, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val lp = v.layoutParams as ViewGroup.MarginLayoutParams
            lp.bottomMargin = dp2px(16) + navBottom
            v.layoutParams = lp
            insets
        }

        setupStaticStyles()
        setupTargetChips()
        setupOptionCards()
        setupListeners()
        refreshConfigLine()
        updateProbeButton(running = false, done = false)
    }

    override fun onDestroy() {
        probeJob?.cancel()
        super.onDestroy()
    }

    private fun setupStaticStyles() {
        val isNight = Theme.usingNightMode(this)
        val isAmoled = Theme.isBlackTheme(this)
        val surface = Theme.resolveCardBackground(this)
        val stroke = Theme.resolveCardStrokeColor(this, selected = false)

        fun styleBox(view: View, cornerDp: Int = 22) {
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(cornerDp).toFloat()
                setColor(surface)
                setStroke(dp2px(1), stroke)
            }
        }

        styleBox(binding.cardTarget)
        styleBox(binding.cardGauge)
        styleBox(binding.stepsCard)

        // Sticky apply bar surface
        val applySurface = if (isAmoled) Color.parseColor("#11161B") else surface
        binding.applyBar.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(22).toFloat()
            setColor(applySurface)
            setStroke(dp2px(1), ColorUtils.setAlphaComponent(ExpressiveSettingsHelper.resolveAccentColor(this@MtuOptimizerActivity), if (isNight) 110 else 80))
        }

        // VPN warning banner
        binding.bannerVpnActive.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(16).toFloat()
            setColor(ColorUtils.setAlphaComponent(jumboColor, if (isNight) 26 else 20))
            setStroke(dp2px(1), ColorUtils.setAlphaComponent(jumboColor, if (isNight) 96 else 72))
        }
        DrawableCompat.setTint(binding.iconVpnWarning.drawable.mutate(), jumboColor)

        // ICMP blocked / no-reply banner
        binding.cardNoreply.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(20).toFloat()
            setColor(surface)
            setStroke(dp2px(1), ColorUtils.setAlphaComponent(jumboColor, if (isNight) 120 else 95))
        }
        DrawableCompat.setTint(binding.iconNoreply.drawable.mutate(), jumboColor)

        // Custom host EditText recessed background
        val recessed = when {
            isAmoled -> Color.parseColor("#0A0D10")
            isNight -> Color.parseColor("#071117")
            else -> ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 14)
        }
        binding.hostInput.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(14).toFloat()
            setColor(recessed)
            setStroke(dp2px(1), stroke)
        }

        // Legend dots
        binding.dotLegendOk.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(passColor)
        }
        binding.dotLegendBad.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(failColor)
        }

        // Tile icons + values
        DrawableCompat.setTint(binding.iconRecommended.drawable.mutate(), passColor)
        binding.recValue.setTextColor(passColor)
        DrawableCompat.setTint(binding.iconLine.drawable.mutate(), lineColor)
        binding.lineValue.setTextColor(lineColor)
        DrawableCompat.setTint(binding.iconJumbo.drawable.mutate(), jumboColor)
        binding.jumboValue.setTextColor(jumboColor)
        DrawableCompat.setTint(binding.iconJumboWarning.drawable.mutate(), jumboColor)
        binding.textJumboWarning.setTextColor(jumboColor)

        DrawableCompat.setTint(binding.stepsChevron.drawable.mutate(), getColorAttr(android.R.attr.textColorSecondary))
        DrawableCompat.setTint(binding.iconCustom.drawable.mutate(), getColorAttr(android.R.attr.textColorPrimary))
    }

    private fun setupTargetChips() {
        binding.chipCf.setOnClickListener {
            selectHost("1.1.1.1", showInput = false)
        }
        binding.chipGoogle.setOnClickListener {
            selectHost("8.8.8.8", showInput = false)
        }
        binding.chipQuad9.setOnClickListener {
            selectHost("9.9.9.9", showInput = false)
        }
        binding.chipCustom.setOnClickListener {
            if (probeJob?.isActive == true) return@setOnClickListener
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            customInputVisible = !customInputVisible
            binding.hostInput.visibility = if (customInputVisible) View.VISIBLE else View.GONE
            if (customInputVisible) {
                binding.hostInput.requestFocus()
            }
            updateTargetChipStyles()
        }
        updateTargetChipStyles()
    }

    private fun selectHost(host: String, showInput: Boolean) {
        if (probeJob?.isActive == true) return
        HapticHelper.perform(this, binding.root, HapticHelper.HapticKind.TAP)
        selectedHost = host
        customInputVisible = showInput
        binding.hostInput.setText(host)
        binding.hostInput.visibility = if (showInput) View.VISIBLE else View.GONE
        if (lastRecommendation != null || steps.isNotEmpty()) {
            resetResults()
        }
        updateTargetChipStyles()
    }

    private fun updateTargetChipStyles() {
        val isNight = Theme.usingNightMode(this)
        val isAmoled = Theme.isBlackTheme(this)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val stroke = Theme.resolveCardStrokeColor(this, selected = false)
        val normalBg = when {
            isAmoled -> Color.parseColor("#0A0D10")
            isNight -> Color.parseColor("#071117")
            else -> ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 12)
        }
        val selectedBg = ColorUtils.blendARGB(Theme.resolveCardBackground(this), accent, if (isNight) 0.24f else 0.16f)
        val rippleColor = ColorUtils.setAlphaComponent(accent, 40)

        fun styleChip(view: View, active: Boolean) {
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(14).toFloat()
                setColor(if (active) selectedBg else normalBg)
                setStroke(dp2px(1), if (active) accent else stroke)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(14).toFloat()
                setColor(Color.WHITE)
            }
            view.background = RippleDrawable(ColorStateList.valueOf(rippleColor), bg, mask)
        }

        val currentInput = binding.hostInput.text?.toString()?.trim().orEmpty()
        val isPreset = !customInputVisible && (currentInput == "1.1.1.1" || currentInput == "8.8.8.8" || currentInput == "9.9.9.9")
        styleChip(binding.chipCf, isPreset && selectedHost == "1.1.1.1")
        styleChip(binding.chipGoogle, isPreset && selectedHost == "8.8.8.8")
        styleChip(binding.chipQuad9, isPreset && selectedHost == "9.9.9.9")
        styleChip(binding.chipCustom, customInputVisible || !isPreset)
    }

    private fun setupOptionCards() {
        binding.cardRecommended.setOnClickListener { selectChoice(Choice.RECOMMENDED) }
        binding.cardLine.setOnClickListener { selectChoice(Choice.LINE) }
        binding.cardJumbo.setOnClickListener { selectChoice(Choice.JUMBO) }
        updateOptionTileStyles()
    }

    private fun setupListeners() {
        binding.actionProbe.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.CONFIRM)
            if (probeJob?.isActive == true) stopProbe() else startProbe()
        }
        binding.actionApply.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.CONFIRM)
            applySelectedChoice()
        }
        binding.stepsHeader.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            stepsExpanded = !stepsExpanded
            binding.stepsList.visibility = if (stepsExpanded) View.VISIBLE else View.GONE
            binding.stepsChevron.animate().rotation(if (stepsExpanded) 180f else 0f).setDuration(180L).start()
        }
    }

    private fun selectChoice(choice: Choice) {
        selectedChoice = choice
        HapticHelper.perform(this, binding.root, HapticHelper.HapticKind.SELECTION)
        updateOptionTileStyles()
        updateApplyBar()
    }

    private fun updateOptionTileStyles() {
        val isNight = Theme.usingNightMode(this)
        val surface = Theme.resolveCardBackground(this)
        val stroke = Theme.resolveCardStrokeColor(this, selected = false)

        fun styleTile(view: View, active: Boolean, color: Int) {
            val fill = if (active) ColorUtils.blendARGB(surface, color, if (isNight) 0.16f else 0.11f) else surface
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(18).toFloat()
                setColor(fill)
                setStroke(dp2px(if (active) 2 else 1), if (active) color else stroke)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(18).toFloat()
                setColor(Color.WHITE)
            }
            view.background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 36)), bg, mask)
        }

        styleTile(binding.cardRecommended, selectedChoice == Choice.RECOMMENDED, passColor)
        styleTile(binding.cardLine, selectedChoice == Choice.LINE, lineColor)
        styleTile(binding.cardJumbo, selectedChoice == Choice.JUMBO, jumboColor)

        binding.layoutJumboWarning.visibility = if (selectedChoice == Choice.JUMBO) View.VISIBLE else View.GONE
    }

    private fun currentEffectiveMtu(): Int {
        val profileType = runCatching { ProfileManager.getProfile(DataStore.selectedProxy)?.type }.getOrNull()
        return AutoMtuResolver.effectiveTunMtu(profileType = profileType, ipv6Enabled = DataStore.vpnIpv6)
    }

    private fun refreshConfigLine() {
        val profileType = runCatching { ProfileManager.getProfile(DataStore.selectedProxy)?.type }.getOrNull()
        val resolved = AutoMtuResolver.resolveCurrent(profileType = profileType, ipv6Enabled = DataStore.vpnIpv6)
        val activeMtu = currentEffectiveMtu()
        val netLabel = getString(
            when (resolved.networkKind) {
                AutoMtuResolver.NetworkKind.WIFI -> R.string.vpn_auto_mtu_net_wifi
                AutoMtuResolver.NetworkKind.CELLULAR -> R.string.vpn_auto_mtu_net_cellular
                AutoMtuResolver.NetworkKind.ETHERNET -> R.string.vpn_auto_mtu_net_ethernet
                AutoMtuResolver.NetworkKind.OTHER -> R.string.vpn_auto_mtu_net_other
            },
        )
        val protoLabel = profileType?.uppercase(Locale.US)?.ifBlank { null } ?: "TCP"
        val modeLabel = getString(if (DataStore.vpnAutoMtu) R.string.mtu_tool_mode_auto else R.string.mtu_tool_mode_manual)
        binding.textConfigLine.text = "$netLabel · $protoLabel · $modeLabel $activeMtu"

        val vpnActive = DataStore.serviceState.started
        binding.bannerVpnActive.visibility = if (vpnActive) View.VISIBLE else View.GONE
        if (vpnActive) {
            binding.textVpnWarning.text = getString(R.string.mtu_tool_vpn_warning, "tun0")
        }
    }

    private fun updateProbeButton(running: Boolean, done: Boolean) {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val ink = if (ColorUtils.calculateLuminance(accent) > 0.45) Color.BLACK else Color.WHITE
        binding.actionProbe.apply {
            if (running) {
                setText(R.string.mtu_tool_stop)
                icon = ContextCompat.getDrawable(this@MtuOptimizerActivity, R.drawable.ic_mtu_stop_24)
                backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                strokeColor = ColorStateList.valueOf(accent)
                strokeWidth = dp2px(1)
                setTextColor(accent)
                iconTint = ColorStateList.valueOf(accent)
            } else {
                text = getString(if (done) R.string.mtu_tool_remeasure else R.string.mtu_tool_start)
                icon = ContextCompat.getDrawable(this@MtuOptimizerActivity, R.drawable.ic_baseline_play_arrow_24)
                backgroundTintList = ColorStateList.valueOf(accent)
                strokeWidth = 0
                setTextColor(ink)
                iconTint = ColorStateList.valueOf(ink)
            }
        }
    }

    private fun resetResults() {
        steps.clear()
        lastRecommendation = null
        activeAttemptMtu = null
        binding.stepsList.removeAllViews()
        binding.stepsCard.visibility = View.GONE
        binding.cardNoreply.visibility = View.GONE
        binding.recommendationsContainer.visibility = View.GONE
        binding.applyBar.visibility = View.GONE
        binding.textLegendRange.visibility = View.GONE
        binding.textGaugeCaption.setText(R.string.mtu_tool_gauge_idle)
        binding.textGaugeValue.text = "----"
        binding.textGaugeValue.setTextColor(getColorAttr(android.R.attr.textColorPrimary))
        binding.mtuRuler.reset()
        updateProbeButton(running = false, done = false)
    }

    private fun startProbe() {
        val hostInputText = binding.hostInput.text?.toString()?.trim().orEmpty()
        val host = if (customInputVisible && hostInputText.isNotEmpty()) hostInputText else selectedHost.ifEmpty { "1.1.1.1" }
        selectedHost = host

        val profileType = runCatching { ProfileManager.getProfile(DataStore.selectedProxy)?.type }.getOrNull()
        val currentNet = AutoMtuResolver.resolveCurrent(profileType = profileType, ipv6Enabled = DataStore.vpnIpv6).networkKind

        steps.clear()
        lastRecommendation = null
        activeAttemptMtu = null
        stepsExpanded = false
        binding.stepsList.removeAllViews()
        binding.stepsList.visibility = View.GONE
        binding.stepsChevron.rotation = 0f
        binding.stepsCard.visibility = View.VISIBLE
        binding.cardNoreply.visibility = View.GONE
        binding.recommendationsContainer.visibility = View.GONE
        binding.applyBar.visibility = View.GONE
        binding.textGaugeCaption.setText(R.string.mtu_tool_gauge_probing)
        binding.textGaugeValue.setTextColor(getColorAttr(android.R.attr.textColorPrimary))
        binding.textLegendRange.visibility = View.VISIBLE
        updateLegendRange()
        updateProbeButton(running = true, done = false)

        probeJob = lifecycleScope.launch {
            try {
                val rec = MtuProbeEngine.discover(
                    host = host,
                    networkKind = currentNet,
                    profileType = profileType,
                    ipv6Enabled = DataStore.vpnIpv6,
                    onAttempt = { candidate ->
                        activeAttemptMtu = candidate
                        runOnUiThread {
                            binding.textGaugeValue.text = candidate.toString()
                            binding.mtuRuler.updateState(steps, activeProbeMtu = candidate)
                        }
                    },
                    onStep = { step ->
                        steps.add(step)
                        runOnUiThread {
                            appendStepRow(step)
                            updateStepsSummary()
                            updateLegendRange()
                            binding.mtuRuler.updateState(steps, activeProbeMtu = activeAttemptMtu)
                        }
                    },
                )
                lastRecommendation = rec
                showRecommendation(rec)
            } catch (_: CancellationException) {
                resetResults()
            }
        }
    }

    private fun stopProbe() {
        probeJob?.cancel()
        probeJob = null
        resetResults()
    }

    private fun updateLegendRange() {
        val lo = steps.filter { it.passed }.maxOfOrNull { it.mtu } ?: 1280
        val hi = steps.filter { !it.passed }.minOfOrNull { it.mtu } ?: 1500
        binding.textLegendRange.text = getString(R.string.mtu_tool_legend_range, lo, hi)
    }

    private fun updateStepsSummary() {
        val passedCount = steps.count { it.passed }
        binding.stepsSummary.text = getString(R.string.mtu_tool_steps_summary, steps.size, passedCount)
    }

    private fun appendStepRow(step: MtuProbeEngine.ProbeStep) {
        val color = if (step.passed) passColor else failColor
        val isNight = Theme.usingNightMode(this)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp2px(6), 0, dp2px(6))
        }

        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp2px(1))
            setBackgroundColor(ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorSecondary), if (isNight) 30 else 22))
        }
        binding.stepsList.addView(divider)

        val badge = TextView(this).apply {
            text = if (step.passed) "✓" else "✕"
            textSize = 11f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ColorUtils.setAlphaComponent(color, if (isNight) 44 else 30))
            }
            layoutParams = LinearLayout.LayoutParams(dp2px(19), dp2px(19)).apply {
                marginEnd = dp2px(10)
            }
        }
        row.addView(badge)

        row.addView(TextView(this).apply {
            text = step.mtu.toString()
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            setTextColor(getColorAttr(android.R.attr.textColorPrimary))
            layoutParams = LinearLayout.LayoutParams(dp2px(48), LinearLayout.LayoutParams.WRAP_CONTENT)
        })

        row.addView(TextView(this).apply {
            text = getString(R.string.mtu_tool_step_payload, step.payloadBytes)
            textSize = 11.5f
            setTextColor(getColorAttr(android.R.attr.textColorSecondary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })

        val statusText = when {
            step.passed && step.rttMs != null -> String.format(Locale.US, "%.1f ms", step.rttMs)
            step.passed -> getString(R.string.mtu_tool_step_ok)
            step.detail == "DF_TOO_LARGE" -> getString(R.string.mtu_tool_step_frag)
            else -> getString(R.string.mtu_tool_step_timeout)
        }
        row.addView(TextView(this).apply {
            text = statusText
            textSize = 12.5f
            setTextColor(color)
        })
        binding.stepsList.addView(row)
    }

    private fun showRecommendation(rec: MtuProbeEngine.Recommendation) {
        activeAttemptMtu = null
        binding.mtuRuler.updateState(steps, activeProbeMtu = null)
        updateProbeButton(running = false, done = true)

        if (rec.icmpBlocked) {
            binding.cardNoreply.visibility = View.VISIBLE
            binding.textNoreplyTitle.text = getString(R.string.mtu_tool_no_reply_title, rec.host)
            binding.textGaugeCaption.text = getString(R.string.mtu_tool_icmp_blocked, rec.maxLineMtu)
            binding.textGaugeValue.text = rec.maxLineMtu.toString()
            binding.textGaugeValue.setTextColor(jumboColor)
        } else {
            binding.cardNoreply.visibility = View.GONE
            binding.textGaugeCaption.setText(R.string.mtu_tool_gauge_done)
            binding.textGaugeValue.text = rec.measuredPathMtu.toString()
            binding.textGaugeValue.setTextColor(measuredViolet)
        }

        binding.recommendationsContainer.visibility = View.VISIBLE
        binding.recValue.text = rec.recommendedMtu.toString()
        binding.recSub.text = getString(R.string.mtu_tool_tile_recommended_sub, rec.protocolOverhead)
        binding.lineValue.text = rec.maxLineMtu.toString()
        binding.jumboValue.text = rec.jumboMtu.toString()

        selectedChoice = Choice.RECOMMENDED
        updateOptionTileStyles()
        updateApplyBar()
    }

    private fun updateApplyBar() {
        val rec = lastRecommendation
        if (rec == null) {
            binding.applyBar.visibility = View.GONE
            return
        }
        binding.applyBar.visibility = View.VISIBLE
        val current = currentEffectiveMtu()
        val chosen = when (selectedChoice) {
            Choice.RECOMMENDED -> rec.recommendedMtu
            Choice.LINE -> rec.maxLineMtu
            Choice.JUMBO -> rec.jumboMtu
        }
        val same = chosen == current

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val ink = if (ColorUtils.calculateLuminance(accent) > 0.45) Color.BLACK else Color.WHITE

        val sb = SpannableStringBuilder("$current")
        if (!same) {
            val start = sb.length
            sb.append(" → $chosen")
            sb.setSpan(ForegroundColorSpan(accent), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        binding.applyBarValue.text = sb

        binding.actionApply.apply {
            isEnabled = !same
            alpha = if (same) 0.55f else 1f
            text = getString(if (same) R.string.mtu_tool_applybar_applied else R.string.mtu_tool_applybar_apply)
            backgroundTintList = ColorStateList.valueOf(accent)
            setTextColor(ink)
        }
    }

    private fun applySelectedChoice() {
        val rec = lastRecommendation ?: return
        val vpnActive = DataStore.serviceState.started
        val appliedMtu = when (selectedChoice) {
            Choice.RECOMMENDED -> {
                // Only persist measured path MTU when not measured through an active TUN tunnel
                if (!vpnActive && !rec.icmpBlocked && rec.measuredPathMtu in 1200..1500) {
                    DataStore.vpnMeasuredPathMtu = rec.measuredPathMtu
                }
                DataStore.vpnAutoMtu = true
                DataStore.vpnMtu = rec.recommendedMtu
                rec.recommendedMtu
            }
            Choice.LINE -> {
                if (!vpnActive && !rec.icmpBlocked && rec.measuredPathMtu in 1200..1500) {
                    DataStore.vpnMeasuredPathMtu = rec.measuredPathMtu
                }
                DataStore.vpnAutoMtu = false
                DataStore.vpnMtu = rec.maxLineMtu
                rec.maxLineMtu
            }
            Choice.JUMBO -> {
                DataStore.vpnAutoMtu = false
                DataStore.vpnMtu = rec.jumboMtu
                rec.jumboMtu
            }
        }
        refreshConfigLine()
        updateApplyBar()
        if (DataStore.serviceState.started) {
            needReload()
        }
        Toast.makeText(
            this,
            getString(R.string.mtu_tool_applied_toast, appliedMtu),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun copyReport() {
        val rec = lastRecommendation
        val activeMtu = currentEffectiveMtu()
        val report = buildString {
            appendLine(getString(R.string.tools_mtu_optimizer))
            appendLine("${getString(R.string.mtu_tool_target_short)}: $selectedHost")
            appendLine("${getString(R.string.mtu_tool_applybar_label)}: $activeMtu")
            if (rec != null) {
                appendLine(
                    if (rec.icmpBlocked) getString(R.string.mtu_tool_icmp_blocked, rec.maxLineMtu)
                    else getString(R.string.mtu_tool_measured_headline, rec.measuredPathMtu),
                )
            } else {
                appendLine(getString(R.string.mtu_tool_gauge_idle))
            }
            for (s in steps) {
                val tail = when {
                    s.passed && s.rttMs != null -> String.format(Locale.US, "%.1f ms", s.rttMs)
                    s.passed -> getString(R.string.mtu_tool_step_ok)
                    s.detail == "DF_TOO_LARGE" -> getString(R.string.mtu_tool_step_frag)
                    else -> s.detail.ifEmpty { getString(R.string.mtu_tool_step_timeout) }
                }
                appendLine("${s.mtu} B: $tail")
            }
        }.trimEnd()
        val ok = SagerNet.trySetPrimaryClip(report)
        Toast.makeText(this, if (ok) R.string.mtu_tool_report_copied else R.string.action_export_err, Toast.LENGTH_SHORT).show()
    }

    private fun showInfoSheet() {
        val dialog = BottomSheetDialog(this)
        val isNight = Theme.usingNightMode(this)
        val surface = Theme.resolveCardBackground(this)
        val textPrimary = getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = getColorAttr(android.R.attr.textColorSecondary)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(20), dp2px(16), dp2px(20), dp2px(28))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    dp2px(26).toFloat(), dp2px(26).toFloat(),
                    dp2px(26).toFloat(), dp2px(26).toFloat(),
                    0f, 0f, 0f, 0f,
                )
                setColor(surface)
            }
        }

        val handle = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(36), dp2px(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp2px(16)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(2).toFloat()
                setColor(ColorUtils.setAlphaComponent(textSecondary, if (isNight) 90 else 65))
            }
        }
        root.addView(handle)

        root.addView(TextView(this).apply {
            text = getString(R.string.mtu_tool_info_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(textPrimary)
        })

        root.addView(TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp2px(10)
            }
            text = getString(R.string.mtu_tool_info_body)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp2px(3).toFloat(), 1.0f)
            setTextColor(textSecondary)
        })

        dialog.setContentView(root)
        dialog.show()
    }
}
