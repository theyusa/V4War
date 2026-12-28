package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.onCompletion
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
            getString(R.string.radar_title),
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

        savedInstanceState?.getIntArray("ports")?.let {
            ports = it.toList()
            selectedProfile = profiles.indexOf(ports)
            directPhysicalEnabled = savedInstanceState.getBoolean("direct", true)
            selectedProtocol = ScanProtocol.valueOf(savedInstanceState.getString("protocol", "TCP"))
        }
        styleUi()
        setupTracks()
        resetDisplay()

        binding.btnStartStop.setOnClickListener {
            if (scanJob?.isActive == true) stopScan() else startScan()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putIntArray("ports", ports.toIntArray())
        outState.putBoolean("direct", directPhysicalEnabled)
        outState.putString("protocol", selectedProtocol.name)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        super.onDestroy()
        scanJob?.cancel()
    }

    private val accent get() = ExpressiveSettingsHelper.resolveAccentColor(this)
    private val surface get() = Theme.resolveCardBackground(this)
    private val ink get() = getColorAttr(android.R.attr.textColorPrimary)
    private val muted get() = getColorAttr(android.R.attr.textColorSecondary)
    private val profiles = listOf(PortScannerEngine.COMMON_PORTS, PortScannerEngine.VPN_QUIC_PORTS, PortScannerEngine.WEB_PORTS)
        .map { it.toList() }
    private var ports = profiles.first()
    private var running = false
    private var stopped = false
    private val controls = mutableListOf<TextView>()
    private val counts = mutableListOf<TextView>()
    private lateinit var custom: TextView

    private fun shape(fill: Int, stroke: Int, radius: Int = 16) = GradientDrawable().apply {
        cornerRadius = dp2px(radius).toFloat()
        setColor(fill)
        setStroke(dp2px(1), ColorUtils.setAlphaComponent(stroke, 75))
    }

    private fun cell(value: String, size: Int, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        gravity = Gravity.CENTER
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun flex(gap: Int = 0, weight: Float = 1f) = LinearLayout.LayoutParams(0, -2, weight).apply {
        marginStart = dp2px(gap)
    }

    private fun track(labels: List<String>, selected: Int, separate: Boolean = false, select: (Int) -> Unit): LinearLayout {
        val group = row()
        val buttons = labels.map { label ->
            cell(label, 12, muted, true).apply {
                minimumHeight = dp2px(if (separate) 44 else 40)
                setPadding(dp2px(3), dp2px(4), dp2px(3), dp2px(4))
                isFocusable = true
                controls.add(this)
            }
        }
        fun highlight(active: Int, animate: Boolean = false) {
            buttons.forEachIndexed { i, button ->
                val chosen = active == i
                if (animate && button.isSelected == chosen) return@forEachIndexed
                val old = button.background ?: android.graphics.drawable.ColorDrawable(0)
                button.isSelected = chosen
                button.setTextColor(if (chosen) accent else muted)
                val target = when {
                    chosen -> shape(ColorUtils.blendARGB(surface, accent, .21f), accent, if (separate) 14 else 24)
                    separate -> shape(surface, muted, 14)
                    else -> android.graphics.drawable.ColorDrawable(0)
                }
                if (animate) {
                    val start = (old as? android.graphics.drawable.TransitionDrawable)?.getDrawable(1) ?: old
                    button.background = android.graphics.drawable.TransitionDrawable(arrayOf(start, target)).apply {
                        isCrossFadeEnabled = true
                        startTransition(240)
                    }
                    if (chosen) pulse(button)
                } else button.background = target
            }
        }
        if (!separate) {
            group.background = shape(surface, muted, 26)
            val pad = dp2px(4)
            group.setPadding(pad,pad,pad,pad)
        }
        buttons.forEachIndexed { i, button ->
            group.addView(button, flex(if (separate && i > 0) 5 else 0))
            button.setOnClickListener {
                if (button.isSelected) return@setOnClickListener
                highlight(i, animate = true)
                select(i)
                resetDisplay()
            }
        }
        highlight(selected)
        return group
    }

    private fun setupTracks() {
        val protocol = track(listOf("TCP","UDP",getString(R.string.radar_both)),
            listOf(ScanProtocol.TCP, ScanProtocol.UDP, ScanProtocol.BOTH).indexOf(selectedProtocol)) {
            selectedProtocol = listOf(ScanProtocol.TCP, ScanProtocol.UDP, ScanProtocol.BOTH)[it]
        }
        val route = track(listOf(getString(R.string.sni_direct), getString(R.string.sni_default_route)),
            if (directPhysicalEnabled) 0 else 1) { directPhysicalEnabled = it == 0 }
        val small = resources.configuration.run { screenWidthDp < 380 || fontScale > 1.12f }
        val top = row()
        if (small) top.orientation = LinearLayout.VERTICAL
        top.addView(protocol, if (small) LinearLayout.LayoutParams(-1,-2) else flex())
        top.addView(route, if (small) LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp2px(6) } else flex(6))
        binding.choices.addView(top)
        val profilesRow = row()
        val presets = track(listOf(getString(R.string.port_prof_common),"VPN / QUIC","Web / CDN"), selectedProfile, true) {
            selectedProfile = it
            ports = profiles[it]
        }
        profilesRow.addView(presets, flex())
        custom = cell("", 13, accent, true).apply {
            minimumHeight = dp2px(44)
            isFocusable = true
            contentDescription = getString(R.string.radar_edit)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_image_edit,0,0,0)
            compoundDrawableTintList = ColorStateList.valueOf(accent)
            setPadding(dp2px(6),0,dp2px(6),0)
            setOnClickListener { editPorts() }
        }
        controls.add(custom)
        profilesRow.addView(custom, LinearLayout.LayoutParams(dp2px(66),-2).apply { marginStart = dp2px(5) })
        binding.choices.addView(profilesRow, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp2px(8) })
    }

    private fun editPorts() {
        val field = android.widget.EditText(this).apply {
            hint = getString(R.string.port_scanner_ports_hint)
            setText(ports.joinToString(", "))
            setSelection(length())
            minLines = 2
            maxLines = 5
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val panel = row().apply {
            setPadding(dp2px(22),dp2px(10),dp2px(22),0)
            addView(field, -1,-2)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.radar_edit)
            .setView(panel)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(android.R.string.ok,null)
            .show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val parsed = PortScannerEngine.parsePorts(field.text.toString())
            if (parsed.isEmpty()) {
                field.error = getString(R.string.port_empty_error)
                return@setOnClickListener
            }
            ports = parsed
            selectedProfile = profiles.indexOf(ports)
            binding.choices.removeAllViews()
            controls.clear()
            setupTracks()
            resetDisplay()
            dialog.dismiss()
        }
    }

    private fun styleUi() {
        binding.scrollPortScanner.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.hostBox, cornerRadiusDp = 26f)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)
        binding.btnStartStop.text = ""
        binding.clearHost.setOnClickListener { binding.editHost.text.clear(); binding.editHost.requestFocus() }
        binding.editHost.doAfterTextChanged {
            binding.clearHost.isVisible = !it.isNullOrEmpty()
            if (!running && results.isNotEmpty()) resetDisplay()
        }
        binding.radar.onDensityChanged = ::updateHint
        binding.progressIndicator.setIndicatorColor(accent)
        binding.containerResults.background = shape(surface, muted, 20)
        RadarState.entries.take(4).forEachIndexed { i, state ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = shape(ColorUtils.blendARGB(surface,state.tint,.10f),state.tint)
                setPadding(0,dp2px(9),0,dp2px(9))
            }
            val count = cell("0",18,readable(state),true)
            counts.add(count)
            col.addView(count)
            col.addView(cell(getString(state.caption),11,muted))
            binding.stats.addView(col,flex(if (i == 0) 0 else 5).apply { height = -1 })
        }
    }

    private fun readable(state: RadarState) = if (Theme.usingNightMode(this)) state.tint
        else ColorUtils.blendARGB(state.tint, android.graphics.Color.BLACK, .53f)

    private fun updateHint() {
        binding.radarHint.setText(when {
            binding.radar.compact -> R.string.radar_compact
            results.isNotEmpty() -> R.string.radar_legend
            else -> R.string.radar_hint
        })
    }

    private fun resetDisplay() {
        stopped = false
        results.clear()
        binding.containerResults.removeAllViews()
        custom.text = ports.size.toString()
        custom.background = shape(surface, if (selectedProfile < 0) accent else muted)
        renderResults()
    }

    private fun pulse(view: View) {
        view.animate().cancel()
        view.scaleX = .9f
        view.scaleY = .9f
        view.animate().scaleX(1f).scaleY(1f).setDuration(260)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.2f)).start()
    }

    private fun reveal(view: View) {
        view.alpha = 0f
        view.translationY = dp2px(12).toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(280)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun setRunning(value: Boolean) {
        pulse(binding.btnStartStop)
        running = value
        controls.forEach { it.isEnabled = !value }
        binding.editHost.isEnabled = !value
        binding.clearHost.isEnabled = !value
        binding.progressIndicator.isVisible = value
        binding.btnStartStop.setIconResource(if (value) R.drawable.ic_notification_stop else R.drawable.ic_baseline_play_arrow_24)
        binding.btnStartStop.contentDescription = getString(if (value) R.string.ping_stop else R.string.port_scan_start)
        renderResults()
    }

    private fun startScan() {
        val host = binding.editHost.text?.toString().orEmpty().trim()
        if (host.isEmpty()) {
            showUserMessage(this, R.string.ping_empty_host_error, Toast.LENGTH_SHORT)
            return
        }
        if (ports.isEmpty()) {
            showUserMessage(this, R.string.port_empty_error, Toast.LENGTH_SHORT)
            return
        }

        resetDisplay()
        setRunning(true)
        scanJob?.cancel()
        val cm = getSystemService(ConnectivityManager::class.java)
        scanJob = lifecycleScope.launch {
            PortScannerEngine.scan(
                rawHost = host,
                ports = ports,
                protocol = selectedProtocol,
                directPhysical = directPhysicalEnabled,
                connectivity = cm,
            ).onCompletion { cause ->
                if (cause == null) setRunning(false)
            }.collect { res ->
                results.add(res)
                renderResults()
            }
        }
    }

    private fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        stopped = true
        setRunning(false)
    }

    private fun renderResults() {
        val checks = ports.size * if (selectedProtocol == ScanProtocol.BOTH) 2 else 1
        binding.radar.display(radarRings(ports, results), running, stopped, results.size, checks)
        updateHint()
        val hasData = results.isNotEmpty()
        copyAction?.container?.isVisible = hasData
        if (hasData && !binding.stats.isVisible) reveal(binding.stats)
        binding.stats.isVisible = hasData
        binding.containerResults.isVisible = hasData
        counts.forEachIndexed { i, view ->
            val number = results.count { it.radarState().ordinal == i }.toString()
            if (view.text != number) {
                view.text = number
                if (hasData) pulse(view)
            }
        }
        val list = binding.containerResults
        while (list.childCount < results.size) {
            val item = results[list.childCount]
            val state = item.radarState()
            val color = readable(state)
            val line = row().apply {
                setPadding(dp2px(12), dp2px(10), dp2px(12), dp2px(10))
                addView(cell(item.port.toString(), 13, color, true).apply {
                    background = shape(ColorUtils.blendARGB(surface, state.tint, .10f), state.tint, 12)
                    minimumHeight = dp2px(36)
                    minimumWidth = dp2px(58)
                })
                val info = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(cell(item.service.ifBlank { item.protocol }, 14, ink, true).apply { gravity = Gravity.START })
                    val timing = item.rttMs?.let { " · $it ms" }.orEmpty()
                    val detail = item.detail.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
                    addView(cell(item.protocol + timing + detail, 12, muted).apply { gravity = Gravity.START })
                }
                addView(info, flex(10, 2f))
                addView(cell(getString(state.caption), 12, color, true).apply {
                    gravity = Gravity.END
                }, flex(4))
            }
            list.addView(line, -1, -2)
            if (list.childCount <= 12) reveal(line)
        }
    }
}
