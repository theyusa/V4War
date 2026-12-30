package io.nekohasekai.sagernet.ui

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Interactive Path MTU Discovery (PMTU) optimizer tool.
 * Probes the real network path with Don't Fragment ICMP packets and lets the user apply
 * the recommended protocol-aware TUN MTU, the raw line MTU, or high-throughput Jumbo 9000.
 */
class MtuOptimizerActivity : ThemedActivity() {

    private lateinit var binding: ActivityMtuOptimizerBinding
    private var probeJob: Job? = null
    private var copyAction: ExpressiveSettingsHelper.FloatingPillAction? = null
    private val steps = mutableListOf<MtuProbeEngine.ProbeStep>()
    private var lastRecommendation: MtuProbeEngine.Recommendation? = null
    private var selectedChoice: Choice = Choice.RECOMMENDED

    private enum class Choice { RECOMMENDED, LINE, JUMBO }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMtuOptimizerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val bg = if (DataStore.liveBackground != 0) Color.TRANSPARENT
        else if (Theme.isBlackTheme(this)) Color.BLACK
        else getColorAttr(android.R.attr.colorBackground)
        binding.root.setBackgroundColor(bg)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_mtu_optimizer),
        )
        copyAction = header?.addActionButton(
            this,
            R.drawable.ic_content_copy,
            getString(R.string.action_copy),
        ) {
            copyReport()
        }
        copyAction?.container?.visibility = View.GONE

        setupTargetChips()
        setupOptionCards()
        binding.actionProbe.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.CONFIRM)
            if (probeJob?.isActive == true) stopProbe() else startProbe()
        }
        binding.actionApply.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.CONFIRM)
            applySelectedChoice()
        }
        refreshStatusCard()
    }

    override fun onDestroy() {
        probeJob?.cancel()
        super.onDestroy()
    }

    private fun setupTargetChips() {
        binding.chipCf.setOnClickListener { binding.hostInput.setText("1.1.1.1") }
        binding.chipGoogle.setOnClickListener { binding.hostInput.setText("8.8.8.8") }
        binding.chipQuad9.setOnClickListener { binding.hostInput.setText("9.9.9.9") }
    }

    private fun setupOptionCards() {
        binding.cardRecommended.setOnClickListener { selectChoice(Choice.RECOMMENDED) }
        binding.cardLine.setOnClickListener { selectChoice(Choice.LINE) }
        binding.cardJumbo.setOnClickListener { selectChoice(Choice.JUMBO) }
        updateCardSelectionStyles()
    }

    private fun selectChoice(choice: Choice) {
        selectedChoice = choice
        HapticHelper.perform(this, binding.root, HapticHelper.HapticKind.SELECTION)
        updateCardSelectionStyles()
    }

    private fun updateCardSelectionStyles() {
        val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, Color.CYAN)
        val outline = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant, Color.GRAY)
        val selectedBg = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer, Color.DKGRAY)
        val normalBg = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainer, Color.DKGRAY)

        fun style(card: MaterialCardView, active: Boolean) {
            card.setCardBackgroundColor(if (active) selectedBg else normalBg)
            card.strokeWidth = dp2px(if (active) 2 else 1)
            card.strokeColor = if (active) primary else outline
        }
        style(binding.cardRecommended, selectedChoice == Choice.RECOMMENDED)
        style(binding.cardLine, selectedChoice == Choice.LINE)
        style(binding.cardJumbo, selectedChoice == Choice.JUMBO)

        val rec = lastRecommendation
        if (rec != null) {
            val chosenMtu = when (selectedChoice) {
                Choice.RECOMMENDED -> rec.recommendedMtu
                Choice.LINE -> rec.maxLineMtu
                Choice.JUMBO -> rec.jumboMtu
            }
            binding.actionApply.text = getString(R.string.mtu_tool_apply_value, chosenMtu)
        }
    }

    private fun refreshStatusCard() {
        val profileType = runCatching { ProfileManager.getProfile(DataStore.selectedProxy)?.type }.getOrNull()
        val resolved = AutoMtuResolver.resolveCurrent(profileType = profileType, ipv6Enabled = DataStore.vpnIpv6)
        val activeMtu = AutoMtuResolver.effectiveTunMtu(profileType = profileType, ipv6Enabled = DataStore.vpnIpv6)
        val modeLabel = getString(if (DataStore.vpnAutoMtu) R.string.mtu_tool_mode_auto else R.string.mtu_tool_mode_manual)
        binding.statusSummary.text = getString(R.string.mtu_tool_active_mtu, activeMtu, modeLabel)

        val netLabel = getString(
            when (resolved.networkKind) {
                AutoMtuResolver.NetworkKind.WIFI -> R.string.vpn_auto_mtu_net_wifi
                AutoMtuResolver.NetworkKind.CELLULAR -> R.string.vpn_auto_mtu_net_cellular
                AutoMtuResolver.NetworkKind.ETHERNET -> R.string.vpn_auto_mtu_net_ethernet
                AutoMtuResolver.NetworkKind.OTHER -> R.string.vpn_auto_mtu_net_other
            }
        )
        val protoLabel = profileType?.uppercase(Locale.US)?.ifBlank { null } ?: "TCP"
        binding.statusDetail.text = getString(
            R.string.mtu_tool_status_detail,
            netLabel,
            protoLabel,
            resolved.overhead,
        )
    }

    private fun startProbe() {
        val host = binding.hostInput.text?.toString()?.trim().orEmpty().ifEmpty { "1.1.1.1" }
        val profileType = runCatching { ProfileManager.getProfile(DataStore.selectedProxy)?.type }.getOrNull()
        val currentNet = AutoMtuResolver.resolveCurrent(profileType = profileType, ipv6Enabled = DataStore.vpnIpv6).networkKind

        steps.clear()
        lastRecommendation = null
        binding.stepsList.removeAllViews()
        binding.stepsCard.visibility = View.VISIBLE
        binding.recommendationsContainer.visibility = View.GONE
        binding.progress.visibility = View.VISIBLE
        binding.actionProbe.setText(R.string.mtu_tool_stop)
        copyAction?.container?.visibility = View.GONE

        probeJob = lifecycleScope.launch {
            try {
                val rec = MtuProbeEngine.discover(
                    host = host,
                    networkKind = currentNet,
                    profileType = profileType,
                    ipv6Enabled = DataStore.vpnIpv6,
                ) { step ->
                    steps.add(step)
                    runOnUiThread { appendStepRow(step) }
                }
                lastRecommendation = rec
                showRecommendation(rec)
            } finally {
                binding.progress.visibility = View.GONE
                binding.actionProbe.setText(R.string.mtu_tool_start)
            }
        }
    }

    private fun stopProbe() {
        probeJob?.cancel()
        probeJob = null
        binding.progress.visibility = View.GONE
        binding.actionProbe.setText(R.string.mtu_tool_start)
    }

    private fun appendStepRow(step: MtuProbeEngine.ProbeStep) {
        val green = ContextCompat.getColor(this, R.color.material_green_500)
        val red = ContextCompat.getColor(this, R.color.material_red_500)
        val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val onVariant = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.LTGRAY)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp2px(4), 0, dp2px(4))
        }
        row.addView(TextView(this).apply {
            text = if (step.passed) "✓" else "✕"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (step.passed) green else red)
            layoutParams = LinearLayout.LayoutParams(dp2px(20), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        row.addView(TextView(this).apply {
            text = getString(R.string.mtu_tool_step_size, step.mtu, step.payloadBytes)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(onSurface)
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
            textSize = 12f
            setTextColor(if (step.passed) green else onVariant)
        })
        binding.stepsList.addView(row)
    }

    private fun showRecommendation(rec: MtuProbeEngine.Recommendation) {
        binding.recommendationsContainer.visibility = View.VISIBLE
        copyAction?.container?.visibility = View.VISIBLE

        binding.resultHeadline.text = if (rec.icmpBlocked) {
            getString(R.string.mtu_tool_icmp_blocked, rec.maxLineMtu)
        } else {
            getString(R.string.mtu_tool_measured_headline, rec.measuredPathMtu)
        }
        binding.recValue.text = rec.recommendedMtu.toString()
        binding.recSub.text = getString(R.string.mtu_tool_opt_recommended_sub, rec.protocolOverhead)
        binding.lineValue.text = rec.maxLineMtu.toString()
        binding.jumboValue.text = rec.jumboMtu.toString()

        selectedChoice = Choice.RECOMMENDED
        updateCardSelectionStyles()
    }

    private fun applySelectedChoice() {
        val rec = lastRecommendation ?: return
        val appliedMtu = when (selectedChoice) {
            Choice.RECOMMENDED -> {
                if (!rec.icmpBlocked && rec.measuredPathMtu in 1200..1500) {
                    DataStore.vpnMeasuredPathMtu = rec.measuredPathMtu
                }
                DataStore.vpnAutoMtu = true
                DataStore.vpnMtu = rec.recommendedMtu
                rec.recommendedMtu
            }

            Choice.LINE -> {
                if (!rec.icmpBlocked && rec.measuredPathMtu in 1200..1500) {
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
        refreshStatusCard()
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
        val rec = lastRecommendation ?: return
        val report = buildString {
            appendLine("V4War MTU Optimizer (${rec.host})")
            appendLine("Measured Path MTU: ${if (rec.icmpBlocked) "ICMP blocked (fallback ${rec.maxLineMtu})" else rec.measuredPathMtu}")
            appendLine("Recommended TUN MTU: ${rec.recommendedMtu} (-${rec.protocolOverhead} B)")
            appendLine("Line MTU: ${rec.maxLineMtu} | Jumbo: ${rec.jumboMtu}")
            for (s in steps) {
                val rtt = s.rttMs?.let { String.format(Locale.US, "%.1fms", it) } ?: s.detail
                appendLine("${if (s.passed) "OK" else "FAIL"} mtu=${s.mtu} payload=${s.payloadBytes} $rtt")
            }
        }
        val ok = SagerNet.trySetPrimaryClip(report)
        Toast.makeText(this, if (ok) R.string.grp_copied else R.string.action_export_err, Toast.LENGTH_SHORT).show()
    }
}
