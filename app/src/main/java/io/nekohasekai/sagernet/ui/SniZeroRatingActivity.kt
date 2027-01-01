package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.utils.toolbox.SniDomainList
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.os.Bundle
import android.text.InputType
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.utils.toolbox.IpLookupEngine
import android.view.Gravity
import android.view.View
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import android.view.inputmethod.EditorInfo
import com.google.android.material.shape.ShapeAppearanceModel
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.nekohasekai.sagernet.widget.SniMorphBadgeView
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

        domains = savedInstanceState?.getStringArrayList("domains").orEmpty()
        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.tools_sni_scanner),
        )

        domainAction = header?.addActionButton(this, R.drawable.ic_av_playlist_add,
            getString(R.string.sni_list_add)) { openDomains() }
        styleUi()
        setupTracks()
        binding.useHeaders.setOnCheckedChangeListener { _, enabled ->
            binding.customHeaders.isVisible = enabled
        }
        setupDirectPhysicalButton()

        binding.btnStartStop.text = ""
        binding.btnStartStop.setOnClickListener {
            if (inspectJob?.isActive == true) stopInspection() else startInspection()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList("domains", ArrayList(domains))
        outState.putInt("customPort", customPort ?: 0)
        outState.putBoolean("direct", directPhysicalEnabled)
        super.onSaveInstanceState(outState)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        customPort = savedInstanceState.getInt("customPort").takeIf { it > 0 }
        directPhysicalEnabled = savedInstanceState.getBoolean("direct", true)
        selectedMethod = if (binding.optMethodHead.isChecked) SniHttpMethod.HEAD else SniHttpMethod.GET
        selectedPortOption = when {
            binding.optPort80.isChecked -> PortOption.PORT_80
            binding.optPort8443.isChecked -> PortOption.PORT_8443
            binding.optPortCustom.isChecked -> PortOption.PORT_CUSTOM
            else -> PortOption.PORT_443
        }
        updatePortTrack()
        updateMethodTrack()
        updateDirectPhysicalButton()
        (if (binding.useCertSpotter.isChecked) binding.useCertSpotter else binding.useCrt).performClick()
    }

    override fun onDestroy() {
        super.onDestroy()
        inspectJob?.cancel()
    }

    private fun styleUi() {
        binding.scrollSniScanner.applyListInsets()
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnStartStop)

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        binding.hostIcon.imageTintList = ColorStateList.valueOf(accent)
        listOf(binding.hostBox, binding.customHeaders).forEach {
            ExpressiveSettingsHelper.styleExpressiveNestedBox(it, cornerRadiusDp = 18f)
        }
        binding.clearHost.setOnClickListener { binding.editHost.text.clear(); binding.editHost.requestFocus() }
        binding.editHost.doAfterTextChanged { binding.clearHost.isVisible = !it.isNullOrEmpty() }
        binding.editHost.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_GO) false else {
                if (inspectJob?.isActive != true) startInspection()
                true
            }
        }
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

        setupPair(binding.useCrt, binding.useCertSpotter)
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
        binding.optPortCustom.apply {
            text = customPort?.toString().orEmpty()
            if (customPort == null) setIconResource(R.drawable.ic_image_edit) else icon = null
            contentDescription = getString(R.string.mux_state_custom) + " " + text
        }
        updatePillTrackSelection(views, selected)
    }

    private fun setupPair(first: MaterialButton, second: MaterialButton) {
        val buttons = listOf(first, second)
        buttons.forEach { button ->
            button.setOnClickListener { updatePillTrackSelection(buttons, button) }
        }
        updatePillTrackSelection(buttons, first)
    }

    private fun updatePillTrackSelection(
        buttons: List<MaterialButton>,
        selected: MaterialButton,
    ) {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val secondary = getColorAttr(android.R.attr.textColorSecondary)
        val surface = Theme.resolveNestedBoxBackground(this)
        val rtl = binding.root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        buttons.forEachIndexed { index, button ->
            val active = button === selected
            val color = if (active) ColorUtils.blendARGB(surface, accent, 0.22f)
                else ColorUtils.blendARGB(surface, secondary, 0.07f)
            val ink = if (active) accent else secondary
            val outer = dp2px(24).toFloat()
            val inner = dp2px(6).toFloat()
            val left = if (active || index == (if (rtl) buttons.lastIndex else 0)) outer else inner
            val right = if (active || index == (if (rtl) 0 else buttons.lastIndex)) outer else inner
            button.shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setTopLeftCornerSize(left).setBottomLeftCornerSize(left)
                .setTopRightCornerSize(right).setBottomRightCornerSize(right).build()
            button.backgroundTintList = ColorStateList.valueOf(color)
            button.iconTint = ColorStateList.valueOf(ink)
            button.setTextColor(ink)
            button.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            button.isChecked = active
            button.isSelected = active
            if (index != 0) {
                val params = button.layoutParams as LinearLayout.LayoutParams
                params.marginStart = dp2px(3)
                button.layoutParams = params
            }
        }
    }

    private val accent get() = ExpressiveSettingsHelper.resolveAccentColor(this)
    private val ink get() = getColorAttr(android.R.attr.textColorPrimary)
    private val muted get() = getColorAttr(android.R.attr.textColorSecondary)
    private val surface get() = Theme.resolveNestedBoxBackground(this)
    private val recent = mutableListOf<String>()
    private val copies = linkedMapOf<String, String>()
    private var lastInput = emptyList<Any>()
    private var running = false
    private var stopped = false
    private var https = true
    private lateinit var settings: TextView
    private lateinit var routes: LinearLayout
    private val codes = listOf("ips", "tls", "http", "cdn", "ct")
    private val colors = listOf(0xfff59e0b, 0xff2dd4bf, 0xff38bdf8, 0xffef4444, 0xff10b981).map { it.toInt() }
    private val icons = listOf(R.drawable.baseline_public_24, R.drawable.ic_action_lock,
        R.drawable.ic_action_description, R.drawable.ic_file_cloud_queue, R.drawable.ic_baseline_manage_search_24)
    private fun titles() = listOf(getString(R.string.sni_sec_ips), "TLS / SNI", getString(R.string.sni_sec_http),
        "CDN", getString(R.string.sni_ct_title))

    private val passColor get() = if (Theme.usingNightMode(this)) 0xff4fdcc6.toInt() else 0xff059669.toInt()
    private val warnColor get() = if (Theme.usingNightMode(this)) 0xffffc21a.toInt() else 0xffd97706.toInt()
    private val failColor get() = if (Theme.usingNightMode(this)) 0xffff7b72.toInt() else 0xffdc2626.toInt()
    private val lineColor get() = ColorUtils.setAlphaComponent(passColor, 175)
    private val animatedKeys = mutableSetOf<String>()

    private fun box(color: Int, radius: Int, border: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp2px(radius).toFloat()
        if (border != 0) setStroke(dp2px(1), ColorUtils.setAlphaComponent(border, 90))
    }

    private fun label(value: String, size: Int = 13, color: Int = ink, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
        }

    private fun flex(weight: Float = 1f) = LinearLayout.LayoutParams(0, -2, weight)
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun action(value: String, click: () -> Unit) = label(value, 13, accent, true).apply {
        background = box(ColorUtils.blendARGB(surface, accent, .12f), 20)
        minimumHeight = dp2px(48)
        setPadding(dp2px(8), dp2px(6), dp2px(8), dp2px(6))
        isFocusable = true
        setOnClickListener { click() }
    }

    private fun input() = listOf(binding.editHost.text.toString().trim(), selectedMethod, selectedPort(),
        directPhysicalEnabled, binding.useCertSpotter.isChecked,
        if (binding.useHeaders.isChecked) binding.customHeaders.text.toString() else "")

    private fun setupDirectPhysicalButton() {
        settings = action("") { openSettings() }.apply {
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_baseline_tune_24, 0, 0, 0)
            compoundDrawableTintList = ColorStateList.valueOf(muted)
            background = box(surface, 26, muted)
            setTextColor(ink)
        }
        routes = LinearLayout(this).apply {
            background = box(surface, 26, muted)
            setPadding(dp2px(4), dp2px(4), dp2px(4), dp2px(4))
            listOf(getString(R.string.sni_direct), "Proxy").forEachIndexed { i, name ->
                addView(action(name) {
                    directPhysicalEnabled = i == 0
                    updateDirectPhysicalButton()
                }.apply { minimumHeight = dp2px(40) }, flex())
            }
        }
        val narrow = resources.configuration.run { screenWidthDp < 380 || fontScale > 1.1f }
        binding.options.apply {
            if (narrow) orientation = LinearLayout.VERTICAL
            addView(settings, if (narrow) LinearLayout.LayoutParams(-1,-2) else flex(1.1f))
            addView(View(context), dp2px(6), dp2px(6))
            addView(routes, if (narrow) LinearLayout.LayoutParams(-1,-2) else flex())
        }
        updateDirectPhysicalButton()
        binding.editHost.doAfterTextChanged {
            updateSettingsLabel()
            if (currentReport != null) refresh()
        }
    }

    private fun updateSettingsLabel() {
        val port = SniZeroRatingEngine.targetUrl(binding.editHost.text.toString(), selectedPort())?.port ?: selectedPort()
        settings.text = "${selectedMethod.label}  :$port  " + if (binding.useCertSpotter.isChecked) "Cert Spotter" else "crt.sh"
        settings.contentDescription = getString(R.string.sni_check_settings) + ", " + settings.text
    }

    private fun updateDirectPhysicalButton() {
        updateSettingsLabel()
        repeat(2) { i ->
            (routes.getChildAt(i) as TextView).apply {
                isSelected = directPhysicalEnabled == (i == 0)
                background = if (isSelected) box(ColorUtils.blendARGB(surface, accent, .22f), 24) else null
                setTextColor(if (isSelected) accent else muted)
            }
        }
        refresh()
    }

    private fun openSettings() {
        val panel = binding.boxParamsContainer
        (panel.parent as? ViewGroup)?.removeView(panel)
        panel.isVisible = true
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val content = column().apply {
            setPadding(dp2px(16), dp2px(18), dp2px(16), dp2px(24))
            addView(label(getString(R.string.sni_check_settings), 18, ink, true))
            addView(panel)
            addView(action(getString(android.R.string.ok)) { sheet.dismiss() },
                LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp2px(12) })
        }
        sheet.setContentView(android.widget.ScrollView(this).apply { addView(content) })
        sheet.setOnDismissListener {
            content.removeView(panel)
            panel.isVisible = false
            (binding.options.parent as ViewGroup).addView(panel)
            updateDirectPhysicalButton()
        }
        sheet.show()
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
    }

    private fun refresh() {
        val r = currentReport
        val http = r?.httpInfo
        val tls = r?.tlsInfo
        val ct = r?.ctInfo
        val status = http?.statusCode ?: 0
        val stale = r != null && input() != lastInput
        val totalChecks = if (https) 5 else 4
        val doneList = if (https) {
            listOf(r?.ipInfo, tls, http, r?.cdnInfo, ct)
        } else {
            listOf(r?.ipInfo, http, r?.cdnInfo, ct)
        }
        val count = doneList.count { it != null }
        val ctWarning = ct?.error?.isNotBlank() == true
        val tlsWarning = tls?.error?.isNotBlank() == true
        val isOk = r != null && !running && !stopped && !stale && status in 200..299 && !ctWarning && !tlsWarning
        val isFail = r != null && !running && !stopped && !stale && (status == 0 || status >= 400)
        val isWarn = r != null && !running && (stopped || stale || (!isFail && !isOk))

        val tone = when {
            r == null || running -> accent
            isFail -> failColor
            isWarn -> warnColor
            else -> passColor
        }
        val badgeShape = when {
            running -> SniMorphBadgeView.Shape.SOFT_BURST
            r == null -> SniMorphBadgeView.Shape.CIRCLE
            isFail -> SniMorphBadgeView.Shape.BURST
            isWarn -> SniMorphBadgeView.Shape.COOKIE_12
            else -> SniMorphBadgeView.Shape.COOKIE_9
        }
        val badgeIcon = when {
            running || r == null -> R.drawable.ic_baseline_security_24
            isFail -> R.drawable.ic_navigation_close
            isWarn -> R.drawable.ic_baseline_warning_24
            else -> R.drawable.ic_sni_check_24
        }
        val title = when {
            stopped -> R.string.sni_check_stopped
            running -> R.string.sni_check_running
            r == null -> R.string.sni_check_intro
            status == 0 -> R.string.sni_check_fail
            status >= 400 -> R.string.sni_check_denied
            status in 300..399 -> R.string.sni_check_redirect
            else -> R.string.sni_check_ok
        }
        val detail = when {
            r == null -> getString(R.string.sni_check_how)
            stale -> getString(R.string.sni_check_change)
            running || stopped -> getString(R.string.sni_check_done, count, totalChecks)
            !http?.error.isNullOrBlank() -> http?.error.orEmpty()
            tlsWarning -> tls?.error.orEmpty()
            ctWarning -> getString(R.string.sni_check_ctfail, ct?.source)
            else -> http?.statusLine.orEmpty()
        }
        binding.summary.apply {
            removeAllViews()
            val hero = column().apply {
                val bg = Theme.resolveCardBackground(this@SniZeroRatingActivity)
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    intArrayOf(ColorUtils.blendARGB(bg, tone, if (r == null && !running) .14f else .22f), bg)).apply {
                    cornerRadius = dp2px(26).toFloat()
                    setStroke(dp2px(1), ColorUtils.setAlphaComponent(tone, if (r == null && !running) 72 else 118))
                }
                val pad = dp2px(16)
                setPadding(pad, pad, pad, pad)
                val head = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val badgeWrap = FrameLayout(context).apply {
                    val badge = SniMorphBadgeView(context).apply {
                        shape = badgeShape
                        fillColor = ColorUtils.setAlphaComponent(tone, if (Theme.usingNightMode(context)) 58 else 38)
                        setSpinning(running)
                    }
                    addView(badge, FrameLayout.LayoutParams(-1, -1))
                    addView(ImageView(context).apply {
                        setImageResource(badgeIcon)
                        setColorFilter(tone)
                    }, FrameLayout.LayoutParams(dp2px(26), dp2px(26), Gravity.CENTER))
                }
                head.addView(badgeWrap, dp2px(60), dp2px(60))

                val info = column().apply {
                    setPaddingRelative(dp2px(14), 0, 0, 0)
                    if (r != null && !running) addView(label("${r.host}:${r.port}", 11.5f.toInt(), muted, true))
                    addView(label(getString(title), 17, ink, true))
                    addView(label(detail, 13, muted).apply { setPadding(0, dp2px(3), 0, 0) })
                    repeat(childCount) { (getChildAt(it) as TextView).gravity = Gravity.START }
                    if (running) {
                        val bar = (layoutInflater.inflate(
                            R.layout.view_sni_wavy_progress,
                            this,
                            false,
                        ) as LinearProgressIndicator).apply {
                            isIndeterminate = false
                            max = totalChecks
                            setProgressCompat(count, true)
                            setIndicatorColor(tone)
                            trackColor = ColorUtils.setAlphaComponent(tone, 48)
                            trackCornerRadius = dp2px(4)
                        }
                        addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp2px(10) })
                    }
                }
                head.addView(info, flex())
                addView(head)

                if (r != null && !running) {
                    val slow = listOfNotNull(tls?.rttMs, http?.rttMs, r.ipInfo?.rttMs, r.cdnInfo?.rttMs, ct?.rttMs).maxOrNull()
                    val metrics = listOf(
                        tls?.protocol?.removePrefix("TLSv") to "TLS",
                        status.takeIf { it > 0 }?.toString() to "HTTP",
                        tls?.daysLeft?.toString() to getString(R.string.sni_check_left),
                        slow?.let { if (it < 1000) "$it ms" else String.format(java.util.Locale.US, "%.1f s", it / 1000.0) } to getString(R.string.sni_check_slow),
                    )
                    val cols = if (resources.configuration.run { screenWidthDp < 370 || fontScale > 1.1f }) 2 else 4
                    metrics.chunked(cols).forEachIndexed { line, items ->
                        val row = LinearLayout(context)
                        items.forEachIndexed { i, (value, name) ->
                            val color = colors[listOf(1, 2, 4, 0)[line * cols + i]]
                            row.addView(column().apply {
                                background = box(surface, 16, color)
                                setPadding(0, dp2px(9), 0, dp2px(9))
                                addView(label(value?.ifBlank { null } ?: "—", 15, if (Theme.usingNightMode(context)) color else ink, true))
                                addView(label(name, 11, muted))
                            }, flex().apply { height = -1; if (i > 0) marginStart = dp2px(5) })
                        }
                        addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp2px(12) })
                    }
                }
            }
            if (!running && (domains.isNotEmpty() || r == null)) {
                val btnTitle = if (domains.isEmpty()) getString(R.string.sni_list_add)
                    else getString(R.string.sni_list_count, domains.size)
                addView(action(btnTitle) { openDomains() }.apply {
                    background = box(surface, 18)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_av_playlist_add, 0, R.drawable.ic_baseline_expand_more_24, 0)
                    compoundDrawableTintList = ColorStateList.valueOf(accent)
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp2px(10) })
            }
            addView(hero)
            if (recent.isNotEmpty()) {
                if (r == null && !running) addView(caption(R.string.sni_check_recent))
                val row = LinearLayout(context).apply {
                    if (r != null || running) setPadding(0, dp2px(10), 0, dp2px(2))
                }
                recent.forEach { host ->
                    val active = r?.host == host
                    row.addView(action(host) {
                        selectDomain(host)
                        if (!running) startInspection()
                    }.apply {
                        minimumHeight = dp2px(36)
                        setPadding(dp2px(12), dp2px(6), dp2px(12), dp2px(6))
                        background = box(
                            if (active) ColorUtils.blendARGB(surface, accent, .22f) else surface,
                            99,
                            if (active) accent else muted,
                        )
                        setTextColor(if (active) ink else muted)
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp2px(6) })
                }
                addView(android.widget.HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(row)
                })
            }
        }
        // Hide empty step cards on initial launch — only show chain once running or report exists
        if (r == null && !running) {
            binding.containerSections.removeAllViews()
            binding.containerSections.isVisible = false
            binding.footer.removeAllViews()
            return
        }
        binding.containerSections.isVisible = true
        binding.footer.removeAllViews()
        if (r != null && !running) reportActions(r)
    }

    private var domains = emptyList<String>()
    private var domainAction: ExpressiveSettingsHelper.FloatingPillAction? = null

    private fun openDomains() {
        if (running) return
        if (domains.isEmpty()) return editDomains()
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.sni_list_count, domains.size))
            .setItems(domains.toTypedArray()) { _, index -> selectDomain(domains[index]) }
            .setPositiveButton(R.string.sni_list_edit) { _, _ -> editDomains() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun selectDomain(host: String) {
        currentReport = null
        stopped = false
        expandedSections.clear()
        binding.useHeaders.isChecked = false
        binding.editHost.setText(host)
        binding.editHost.setSelection(host.length)
        binding.scrollSniScanner.scrollTo(0, 0)
        refresh()
        if (host.isEmpty()) {
            binding.editHost.requestFocus()
            binding.editHost.post {
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.showSoftInput(binding.editHost, 0)
            }
        }
    }

    private fun editDomains() {
        val field = TextInputEditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 4
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            hint = "example.org\nexample.net"
            setText(domains.joinToString("\n"))
            setSelection(length())
            isSaveEnabled = false
        }
        val content = column().apply {
            setPadding(dp2px(22), dp2px(8), dp2px(22), 0)
            addView(label(getString(R.string.sni_list_help), 13, muted).apply { gravity = Gravity.START })
            addView(field)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (domains.isEmpty()) R.string.sni_list_add else R.string.sni_list_edit)
            .setView(android.widget.ScrollView(this).apply { addView(content) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.sni_list_save, null)
            .show()
        val save = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        fun sync() {
            val empty = field.text.isNullOrBlank()
            save.isEnabled = !empty || domains.isNotEmpty()
            save.setText(if (empty && domains.isNotEmpty()) R.string.sni_list_clear else R.string.sni_list_save)
        }
        field.doAfterTextChanged { sync() }
        sync()
        save.setOnClickListener {
            try {
                domains = SniDomainList.parse(field.text.toString())
            } catch (bad: SniDomainList.InvalidEntry) {
                field.error = getString(R.string.sni_list_invalid, bad.position)
                return@setOnClickListener
            }
            dialog.dismiss()
            refresh()
            if (domains.isNotEmpty()) openDomains()
        }
    }

    private fun reportActions(report: SniInspectionReport) {
        val bar = LinearLayout(this).apply {
            background = box(Theme.resolveCardBackground(this@SniZeroRatingActivity), 22, muted)
            setPadding(dp2px(5), dp2px(5), dp2px(5), dp2px(5))
            gravity = Gravity.CENTER_VERTICAL
        }
        fun item(name: Int, icon: Int, primary: Boolean = false, click: () -> Unit) {
            val button = action(getString(name), click).apply {
                setTextColor(if (primary) accent else ink)
                textSize = 12f
                setPadding(dp2px(3), dp2px(9), dp2px(3), dp2px(9))
                setCompoundDrawablesRelativeWithIntrinsicBounds(0, icon, 0, 0)
                compoundDrawableTintList = ColorStateList.valueOf(if (primary) accent else muted)
                compoundDrawablePadding = dp2px(4)
                val fill = if (primary) box(ColorUtils.blendARGB(surface, accent, .16f), 17) else null
                background = android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 52)), fill, box(-1, 17))
            }
            bar.addView(button, flex().apply { height = -1 })
        }
        if (copies.isNotEmpty()) {
            val all = expandedSections.containsAll(copies.keys)
            item(if (all) R.string.sni_check_none else R.string.sni_check_all,
                if (all) R.drawable.ic_baseline_expand_less_24 else R.drawable.ic_baseline_expand_more_24) {
                expandedSections.clear()
                if (!all) expandedSections.addAll(copies.keys)
                renderReport(report)
            }
            item(R.string.sni_list_copy, R.drawable.ic_content_copy, true) {
                val copied = SagerNet.trySetPrimaryClip(copies.values.joinToString("\n\n"))
                showUserMessage(this, if (copied) R.string.grp_copied else R.string.action_export_err, Toast.LENGTH_SHORT)
            }
        }
        item(R.string.sni_list_new, R.drawable.ic_home_plus) { selectDomain("") }
        binding.footer.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp2px(12) })
    }

    private fun caption(id: Int) = label(getString(id),13,muted,true).apply {
        gravity = Gravity.START
        setPadding(dp2px(4),dp2px(16),0,dp2px(5))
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
            layoutParams = flex()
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

    private fun startInspection() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val direct = directPhysicalEnabled
        if (direct && DataStore.killSwitch) {
            showUserMessage(this, R.string.reach_blocked, Toast.LENGTH_LONG)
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
            openSettings()
            binding.customHeaders.error = getString(R.string.sni_bad_headers)
            return
        }
        val network = if (direct) IpLookupEngine.findPhysicalNetwork(cm) else IpLookupEngine.findVpnNetwork(cm)
        if (network == null) {
            showUserMessage(this, if (direct) R.string.sni_check_direct else R.string.sni_check_vpn, Toast.LENGTH_LONG)
            return
        }
        lastInput = input()
        https = url.isHttps
        recent.remove(url.host)
        recent.add(0, url.host)
        if (recent.size > 5) recent.removeAt(5)
        expandedSections.clear()
        inspect {
            SniZeroRatingEngine.inspect(url, headers, selectedMethod, direct, network, binding.useCertSpotter.isChecked).collect { report ->
                currentReport = report
                renderReport(report)
            }
        }
    }

    private fun inspect(action: suspend () -> Unit) {
        currentReport = null
        animatedKeys.clear()
        running = true
        stopped = false
        setControlsEnabled(false)
        binding.containerSections.isVisible = true
        binding.btnStartStop.setIconResource(R.drawable.ic_notification_stop)
        binding.btnStartStop.contentDescription = getString(R.string.ping_stop)
        refresh()
        renderChain(null)
        inspectJob = lifecycleScope.launch {
            try {
                action()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                stopped = true
                showUserMessage(this@SniZeroRatingActivity, error.message ?: error.toString(), Toast.LENGTH_LONG)
            } finally {
                if (kotlinx.coroutines.currentCoroutineContext()[Job]?.isActive == true) finishInspection()
            }
        }
    }

    private fun setControlsEnabled(enabled: Boolean) {
        domainAction?.container?.isEnabled = enabled
        listOf(binding.editHost, binding.clearHost, settings, routes.getChildAt(0), routes.getChildAt(1))
            .forEach { it.isEnabled = enabled }
    }

    private fun stopInspection() {
        stopped = true
        inspectJob?.cancel()
        inspectJob = null
        finishInspection()
    }

    private fun finishInspection() {
        binding.btnStartStop.setIconResource(R.drawable.ic_baseline_play_arrow_24)
        binding.btnStartStop.contentDescription = getString(R.string.sni_scan_start)
        running = false
        setControlsEnabled(true)
        currentReport?.let { renderReport(it) } ?: refresh()
    }

    private fun renderReport(report: SniInspectionReport) {
        renderChain(report)
        refresh()
    }

    private fun formatRtt(ms: Long): String =
        if (ms >= 1000L) String.format(java.util.Locale.US, "%.1f s", ms / 1000.0) else "$ms ms"

    private fun renderChain(report: SniInspectionReport?) {
        binding.containerSections.removeAllViews()
        copies.clear()
        val maxRtt = maxOf(
            1L,
            listOfNotNull(
                report?.ipInfo?.rttMs,
                report?.tlsInfo?.rttMs,
                report?.httpInfo?.rttMs,
                report?.cdnInfo?.rttMs,
                report?.ctInfo?.rttMs,
            ).maxOrNull() ?: 1L,
        )

        val chainOrder = listOf("ips", "tls", "http", "cdn", "ct")
        chainOrder.forEachIndexed { idx, key ->
            val isFirst = idx == 0
            val isLast = idx == chainOrder.lastIndex
            when (key) {
                "ips" -> {
                    val ip = report?.ipInfo
                    if (ip == null) {
                        addChainNode(key, getString(R.string.sni_sec_ips), null, if (stopped) "skip" else "run",
                            getString(if (stopped) R.string.sni_check_stopped else R.string.sni_check_running),
                            0L, maxRtt, emptyList(), "", isFirst, isLast)
                    } else {
                        val ok = ip.error.isBlank() && (ip.ipv4.isNotEmpty() || ip.ipv6.isNotEmpty())
                        val allIps = (ip.ipv4.map { "IPv4" to it } + ip.ipv6.map { "IPv6" to it })
                        val rows = buildList {
                            add(Triple("Hostname", ip.hostname, false))
                            if (ip.error.isNotBlank()) add(Triple("Error", ip.error, false))
                            allIps.forEach { (label, addr) -> add(Triple(label, addr, true)) }
                        }
                        addChainNode(key, getString(R.string.sni_sec_ips), null, if (ok) "ok" else "fail",
                            if (ok) "${getString(R.string.sni_check_addr, allIps.size)} · ${(ip.ipv4 + ip.ipv6).firstOrNull().orEmpty()}" else ip.error,
                            ip.rttMs, maxRtt, rows, (ip.ipv4 + ip.ipv6).joinToString("\n").ifEmpty { ip.error }, isFirst, isLast)
                    }
                }
                "tls" -> {
                    val tls = report?.tlsInfo
                    if (!https && tls == null) {
                        addChainNode(key, "TLS / SNI", null, "skip", getString(R.string.sni_check_skip),
                            0L, maxRtt, emptyList(), "", isFirst, isLast)
                    } else if (tls == null) {
                        addChainNode(key, "TLS / SNI", null, if (stopped) "skip" else "run",
                            getString(if (stopped) R.string.sni_check_stopped else R.string.sni_check_running),
                            0L, maxRtt, emptyList(), "", isFirst, isLast)
                    } else {
                        val ok = tls.error.isBlank()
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
                                Triple("SAN (${tls.sanList.size})", tls.sanList.joinToString(",\n").ifEmpty { "-" }, false),
                            )
                        } else {
                            listOf(
                                Triple("SNI host", tls.sniHost, false),
                                Triple("Port", tls.port.toString(), false),
                                Triple("Error", tls.error, false),
                            )
                        }
                        addChainNode(key, "TLS / SNI", null, if (ok) "ok" else "fail",
                            if (ok) "${tls.protocol} · ${tls.issuer}" else tls.error,
                            tls.rttMs, maxRtt, rows,
                            buildString {
                                appendLine("TLS / SNI (${tls.sniHost}:${tls.port})")
                                rows.forEach { appendLine("${it.first}: ${it.second}") }
                            }.trimEnd(), isFirst, isLast)
                    }
                }
                "http" -> {
                    val http = report?.httpInfo
                    if (http == null) {
                        addChainNode(key, getString(R.string.sni_sec_http), null, if (stopped) "skip" else "run",
                            getString(if (stopped) R.string.sni_check_stopped else R.string.sni_check_running),
                            0L, maxRtt, emptyList(), "", isFirst, isLast)
                    } else {
                        val status = when {
                            http.error.isNotBlank() || http.statusCode == 0 || http.statusCode >= 400 -> "fail"
                            http.statusCode in 300..399 -> "warn"
                            else -> "ok"
                        }
                        val rows = buildList {
                            add(Triple("Route", http.routeLabel, false))
                            add(Triple("Request", http.requestUrl, false))
                            add(Triple("Status", if (http.error.isBlank()) http.statusLine else http.error, status == "ok"))
                            http.headers.forEach { (k, v) -> add(Triple(k, v, false)) }
                        }
                        addChainNode(key, getString(R.string.sni_sec_http), null, status,
                            if (http.error.isBlank()) http.statusLine else http.error,
                            http.rttMs, maxRtt, rows,
                            buildString {
                                appendLine("Response Headers (${report.host})")
                                rows.forEach { appendLine("${it.first}: ${it.second}") }
                            }.trimEnd(), isFirst, isLast)
                    }
                }
                "cdn" -> {
                    val cdn = report?.cdnInfo
                    if (cdn == null) {
                        addChainNode(key, "CDN", null, if (stopped) "skip" else "run",
                            getString(if (stopped) R.string.sni_check_stopped else R.string.sni_check_running),
                            0L, maxRtt, emptyList(), "", isFirst, isLast)
                    } else {
                        val rows = buildList {
                            add(Triple("CDN", getString(R.string.sni_hosts, cdn.entries.size), false))
                            cdn.entries.forEach { entry ->
                                val ipStr = if (entry.ips.isNotEmpty()) "\n↳ ${entry.ips.joinToString("; ")}" else ""
                                add(Triple(entry.provider, "${entry.hostname} [${entry.source}]$ipStr", true))
                            }
                        }
                        addChainNode(key, "CDN", null, if (cdn.error.isBlank()) "ok" else "fail",
                            cdn.error.ifBlank { if (cdn.primaryProvider == "Direct / Origin") getString(R.string.sni_check_unknown) else cdn.primaryProvider },
                            cdn.rttMs, maxRtt, rows,
                            buildString {
                                cdn.entries.forEach { appendLine("${it.provider}: ${it.hostname} (${it.ips.joinToString(", ")})") }
                            }.trimEnd(), isFirst, isLast)
                    }
                }
                "ct" -> {
                    val ct = report?.ctInfo
                    val ctSourceLabel = if (binding.useCertSpotter.isChecked) "Cert Spotter" else "crt.sh"
                    if (ct == null) {
                        addChainNode(key, getString(R.string.sni_ct_title), ctSourceLabel, if (stopped) "skip" else "run",
                            getString(if (stopped) R.string.sni_check_stopped else R.string.sni_check_running),
                            0L, maxRtt, emptyList(), "", isFirst, isLast)
                    } else {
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
                        val canRetry = !running && !stopped && !ok && SniZeroRatingEngine.certificateDomain(report.host) != null
                        addChainNode(key, getString(R.string.sni_ct_title), ct.source, if (ok) "ok" else "fail",
                            status, ct.rttMs, maxRtt, rows,
                            if (ok) ct.hostnames.joinToString("\n") else rows.joinToString("\n") { it.first + ": " + it.second },
                            isFirst, isLast, showCtRetry = canRetry)
                    }
                }
            }
        }
    }

    private fun addChainNode(
        key: String,
        title: String,
        sourceTag: String?,
        state: String, // "ok" | "warn" | "fail" | "run" | "skip"
        subtitle: String,
        rttMs: Long,
        maxRtt: Long,
        rows: List<Triple<String, String, Boolean>>,
        copyText: String,
        isFirst: Boolean,
        isLast: Boolean,
        showCtRetry: Boolean = false,
    ) {
        if (state != "run" && state != "skip") {
            copies[key] = "$title\n$subtitle\n$copyText"
        }
        val isNight = Theme.usingNightMode(this)
        val primaryInk = getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = getColorAttr(android.R.attr.textColorSecondary)
        val stateColor = when (state) {
            "ok" -> passColor
            "warn" -> warnColor
            "fail" -> failColor
            "run" -> accent
            else -> secondaryInk
        }
        val isExpanded = expandedSections.contains(key) && rows.isNotEmpty()
        val lineClr = if (state == "ok") lineColor else ColorUtils.setAlphaComponent(secondaryInk, if (isNight) 65 else 48)

        val chainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = if (isFirst) dp2px(12) else 0
            }
        }

        // Left Timeline Rail (connecting line + 22dp status node)
        val rail = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(24), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                marginEnd = dp2px(10)
            }
        }
        if (!isFirst) {
            rail.addView(View(this).apply {
                setBackgroundColor(lineClr)
            }, FrameLayout.LayoutParams(dp2px(2), dp2px(29), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        if (!isLast) {
            rail.addView(View(this).apply {
                setBackgroundColor(lineClr)
            }, FrameLayout.LayoutParams(dp2px(2), LinearLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp2px(29)
            })
        }
        val dot = FrameLayout(this).apply {
            val dotSize = dp2px(22)
            layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp2px(18)
            }
            if (state == "run") {
                addView(ProgressBar(this@SniZeroRatingActivity).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(accent)
                }, FrameLayout.LayoutParams(-1, -1))
            } else {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (state == "skip") Theme.resolveCardBackground(this@SniZeroRatingActivity) else stateColor)
                    if (state == "skip") setStroke(dp2px(1), ColorUtils.setAlphaComponent(secondaryInk, 110))
                }
                val iconRes = when (state) {
                    "ok" -> R.drawable.ic_sni_check_24
                    "warn" -> R.drawable.ic_baseline_warning_24
                    "fail" -> R.drawable.ic_navigation_close
                    else -> 0
                }
                if (iconRes != 0) {
                    addView(ImageView(this@SniZeroRatingActivity).apply {
                        setImageResource(iconRes)
                        setColorFilter(if (isNight && state != "skip") 0xff04161d.toInt() else android.graphics.Color.WHITE)
                    }, FrameLayout.LayoutParams(dp2px(13), dp2px(13), Gravity.CENTER))
                } else {
                    addView(TextView(this@SniZeroRatingActivity).apply {
                        text = "–"
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setTextColor(secondaryInk)
                    }, FrameLayout.LayoutParams(-1, -1))
                }
            }
        }
        rail.addView(dot)
        chainRow.addView(rail)

        // Right Node Card (restores our per-step accent color identity + removes ms progress bar)
        val stepIndex = codes.indexOf(key).coerceAtLeast(0)
        val stepAccent = colors[stepIndex]
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                bottomMargin = dp2px(10)
            }
        }
        ExpressiveSettingsHelper.styleExpressiveCard(card, cornerRadiusDp = 20f)
        card.strokeColor = when (state) {
            "fail" -> ColorUtils.setAlphaComponent(failColor, 155)
            "warn" -> ColorUtils.setAlphaComponent(warnColor, 150)
            else -> ColorUtils.setAlphaComponent(stepAccent, if (isNight) 118 else 96)
        }
        card.strokeWidth = dp2px(1)

        val rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(13), dp2px(12), dp2px(13), dp2px(12))
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = rows.isNotEmpty()
            isFocusable = rows.isNotEmpty()
        }

        // Restored per-step colored squircle icon badge
        val iconBadge = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(36), dp2px(36)).apply { marginEnd = dp2px(11) }
        }
        ExpressiveSettingsHelper.applySquircleIcon(
            iconBadge,
            icons[stepIndex],
            sizeDp = 36,
            iconSizeDp = 18,
            customContainerColor = stepAccent,
            customIconColor = 0xff071c22.toInt(),
        )
        headerRow.addView(iconBadge)

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val titleTv = TextView(this).apply {
            text = if (sourceTag != null) "$title · $sourceTag" else title
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryInk)
        }
        titleCol.addView(titleTv)
        titleCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(if (state == "fail") failColor else secondaryInk)
            setPadding(0, dp2px(1), 0, 0)
        })

        headerRow.addView(titleCol)

        if (rttMs > 0L && state != "run") {
            headerRow.addView(TextView(this).apply {
                text = formatRtt(rttMs)
                textSize = 12f
                fontFeatureSettings = "tnum"
                setTextColor(secondaryInk)
                setPadding(dp2px(8), 0, dp2px(4), 0)
            })
        }

        val chevron = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(18), dp2px(18))
            setImageResource(R.drawable.ic_baseline_expand_more_24)
            imageTintList = ColorStateList.valueOf(secondaryInk)
            rotation = if (isExpanded) 180f else 0f
            visibility = if (rows.isNotEmpty()) View.VISIBLE else View.GONE
        }
        headerRow.addView(chevron)
        rootCol.addView(headerRow)

        // Collapsible Key-Value Body
        val bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (isExpanded) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp2px(10) }
        }
        fun populate() {
            if (bodyCol.childCount != 0) return
            bodyCol.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(-1, 1).apply { bottomMargin = dp2px(6) }
                setBackgroundColor(ColorUtils.setAlphaComponent(secondaryInk, 32))
            })
            rows.forEachIndexed { idx, (label, value, highlight) ->
                val kvRow = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp2px(5), 0, dp2px(5))
                    isClickable = true
                    setOnClickListener {
                        SagerNet.trySetPrimaryClip(value)
                        Toast.makeText(this@SniZeroRatingActivity, R.string.grp_copied, Toast.LENGTH_SHORT).show()
                    }
                }
                kvRow.addView(TextView(this).apply {
                    text = label
                    textSize = 11.5f
                    setTextColor(secondaryInk)
                })
                kvRow.addView(TextView(this).apply {
                    text = value
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    setTextColor(if (highlight) passColor else primaryInk)
                })
                bodyCol.addView(kvRow)
                if (idx < rows.lastIndex) {
                    bodyCol.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(-1, 1)
                        setBackgroundColor(ColorUtils.setAlphaComponent(secondaryInk, 22))
                    })
                }
            }
            bodyCol.addView(TextView(this).apply {
                text = getString(R.string.action_copy)
                textSize = 12.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(accent)
                gravity = Gravity.END
                setPadding(dp2px(8), dp2px(8), dp2px(2), dp2px(2))
                isClickable = true
                setOnClickListener {
                    SagerNet.trySetPrimaryClip(copyText)
                    Toast.makeText(this@SniZeroRatingActivity, R.string.grp_copied, Toast.LENGTH_SHORT).show()
                }
            })
        }
        if (isExpanded) populate()
        rootCol.addView(bodyCol)

        if (rows.isNotEmpty()) {
            headerRow.setOnClickListener {
                populate()
                val nowExpanded = bodyCol.visibility != View.VISIBLE
                if (nowExpanded) expandedSections.add(key) else expandedSections.remove(key)
                bodyCol.visibility = if (nowExpanded) View.VISIBLE else View.GONE
                chevron.animate().rotation(if (nowExpanded) 180f else 0f).setDuration(180L).start()
                if (!running) refresh()
            }
        }

        // Inline CT Retry Button (matches .fix in demo screenshot 1)
        if (showCtRetry) {
            val alt = if (binding.useCertSpotter.isChecked) binding.useCrt else binding.useCertSpotter
            val retryBtn = action(getString(R.string.sni_check_retry, alt.text)) {
                alt.performClick()
                updateDirectPhysicalButton()
                startInspection()
            }.apply {
                minimumHeight = dp2px(42)
                background = box(ColorUtils.blendARGB(surface, passColor, .14f), 14, passColor)
                setTextColor(passColor)
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_baseline_refresh_24, 0, 0, 0)
                compoundDrawableTintList = ColorStateList.valueOf(passColor)
                compoundDrawablePadding = dp2px(6)
            }
            rootCol.addView(retryBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp2px(10) })
        }

        card.addView(rootCol)
        chainRow.addView(card)

        // Subtle entrance animation once when a step first transitions to finished
        val animId = "$key:$state"
        if (state != "run" && animatedKeys.add(animId)) {
            chainRow.alpha = 0f
            chainRow.translationY = dp2px(6).toFloat()
            chainRow.animate().alpha(1f).translationY(0f).setDuration(220L).start()
        }

        binding.containerSections.addView(chainRow)
    }
}
