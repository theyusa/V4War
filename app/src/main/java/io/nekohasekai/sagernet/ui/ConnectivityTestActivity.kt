package io.nekohasekai.sagernet.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.CircularProgressIndicator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.ActivityConnectivityTestBinding
import io.nekohasekai.sagernet.ktx.animationsEnabled
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.SemanticRole
import io.nekohasekai.sagernet.ui.test.ReadableColors
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.HapticHelper.HapticKind
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityCategory
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityChecker
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityStatus
import io.nekohasekai.sagernet.utils.toolbox.NetworkChecks
import io.nekohasekai.sagernet.utils.toolbox.ServiceProbeResult
import io.nekohasekai.sagernet.utils.toolbox.ServiceProbeSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

class ConnectivityTestActivity : ThemedActivity(), SagerConnection.Callback {
    private lateinit var binding: ActivityConnectivityTestBinding
    private val connection = SagerConnection(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
    private val services = ConnectivityChecker.SERVICES + NetworkChecks.extras
    private val refresh = mutableMapOf<ConnectivityCategory, ImageButton>()
    private val progress by lazy { label(13f, ink, true) }
    private val dnsSummary by lazy { label(13f, muted) }
    private val notice by lazy { label(12f, muted) }
    private val dark by lazy { Theme.usingNightMode(this) }
    private val ink by lazy { getColorAttr(android.R.attr.textColorPrimary) }
    private val muted by lazy { getColorAttr(android.R.attr.textColorSecondary) }
    private val surface by lazy { Theme.resolveCardBackground(this) }
    private val nested by lazy { Theme.resolveNestedBoxBackground(this) }
    private val border by lazy { Theme.resolveCardStrokeColor(this) }
    private val strokeWidth by lazy { Theme.resolveCardStrokeWidthPx(this).toInt() }
    private val accent by lazy { ExpressiveSettingsHelper.resolveAccentColor(this) }
    private val onAccent by lazy { ExpressiveSettingsHelper.contrastOnColor(accent) }
    private val selected by lazy { ColorUtils.blendARGB(surface, accent, 0.18f) }
    private val success by lazy { statusColor(SemanticRole.SUCCESS) }
    private val warning by lazy { statusColor(SemanticRole.WARNING) }
    private val failure by lazy { statusColor(SemanticRole.ERROR) }

    private fun statusColor(role: SemanticRole): Int {
        val color = ExpressiveSettingsHelper.resolveSemanticColor(this, role)
        return ReadableColors.separate(color, ColorUtils.blendARGB(surface, color, 0.1f), ReadableColors.TEXT)
    }

    private val groups = ConnectivityCategory.entries
    private val buckets = listOf(ConnectivityStatus.AVAILABLE, ConnectivityStatus.PARTIAL, ConnectivityStatus.ERROR)
    private val routes = listOf(false, true)
    private var proxy = true
    private var category: ConnectivityCategory? = null
    private var filter: ConnectivityStatus? = null
    private val results = routes.associateWith { mutableMapOf<String, ServiceProbeResult>() }
    private val jobs = mutableMapOf<Boolean, Job>()
    private val rows = mutableMapOf<String, ResultRow>()
    private val sections = mutableMapOf<ConnectivityCategory, LinearLayout>()
    private val totals = mutableMapOf<ConnectivityCategory, TextView>()
    private val counters = mutableMapOf<ConnectivityStatus, TextView>()
    private var sheet: BottomSheetDialog? = null
    private var updateSheet: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityConnectivityTestBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left + dp2px(16), bars.top, bars.right + dp2px(16), bars.bottom)
            insets
        }
        binding.back.background = box(surface, 22)
        binding.back.setColorFilter(accent)
        binding.back.setHapticClickListener { finish() }
        binding.btnCopyReport.setColorFilter(accent)
        binding.btnCopyReport.setHapticClickListener { copyReport() }
        binding.btnShareReport.setColorFilter(accent)
        binding.btnShareReport.setHapticClickListener {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report())
            startActivity(Intent.createChooser(send, getString(R.string.share)))
        }
        binding.summary.addView(progress.apply { gravity = Gravity.CENTER }, 0)
        binding.groups.addView(notice.apply {
            setPadding(dp2px(6), dp2px(10), dp2px(6), 0)
            setText(R.string.reach_limit)
        })
        buildControls()
        groups.forEach { buildGroup(it) }
        render()
    }

    override fun onStart() {
        super.onStart()
        connection.connect(this, this)
    }

    override fun onStop() {
        connection.disconnect(this)
        super.onStop()
    }

    override fun onDestroy() {
        sheet?.dismiss()
        jobs.values.forEach { it.cancel() }
        super.onDestroy()
    }

    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
        if (!state.connected && jobs.containsKey(true)) stopTests()
    }

    override fun onServiceConnected(service: ISagerNetService) = Unit

    private fun box(color: Int, radius: Int, outline: Int = border) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp2px(radius).toFloat()
        setStroke(strokeWidth, outline)
    }

    private fun label(size: Float, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }

    private fun horizontal() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun flex() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun routeName(viaProxy: Boolean) = getString(if (viaProxy) R.string.reach_proxy else R.string.reach_direct)
    private fun categoryName(value: ConnectivityCategory?): String = when (value) {
        ConnectivityCategory.CDN -> "CDN"
        ConnectivityCategory.DNS -> "DNS"
        ConnectivityCategory.WEB -> getString(R.string.reach_web)
        ConnectivityCategory.PROTOCOL -> getString(R.string.reach_protocol)
        null -> getString(R.string.connectivity_cat_all)
        ConnectivityCategory.AI -> getString(R.string.connectivity_cat_ai)
        ConnectivityCategory.STREAMING -> getString(R.string.connectivity_cat_streaming)
        ConnectivityCategory.SOCIAL -> getString(R.string.connectivity_cat_social)
        ConnectivityCategory.DEVELOPER -> getString(R.string.connectivity_cat_developer)
    }

    private fun ServiceProbeSpec.title() = if (id == "system") getString(R.string.reach_system) else name
    private fun ServiceProbeSpec.subtitle() = if (id == "system") "DNS" else url.substringAfter("://").substringBefore("/")
        .let { if (category == ConnectivityCategory.PROTOCOL) url else it }

    private fun tone(status: ConnectivityStatus) = when (status) {
        ConnectivityStatus.AVAILABLE -> success
        ConnectivityStatus.PARTIAL -> warning
        ConnectivityStatus.BLOCKED, ConnectivityStatus.ERROR -> failure
        else -> muted
    }

    private fun statusName(status: ConnectivityStatus) = getString(when (status) {
        ConnectivityStatus.AVAILABLE -> R.string.reach_ok
        ConnectivityStatus.PARTIAL -> R.string.reach_partial
        ConnectivityStatus.BLOCKED, ConnectivityStatus.ERROR -> R.string.reach_error
        ConnectivityStatus.TESTING -> R.string.reach_busy
        ConnectivityStatus.PENDING -> R.string.reach_ready
    })

    private fun ServiceProbeResult.bucket() = when (status) {
        ConnectivityStatus.BLOCKED -> ConnectivityStatus.ERROR
        ConnectivityStatus.PENDING, ConnectivityStatus.TESTING -> null
        else -> status
    }

    private fun ServiceProbeResult.description() = listOfNotNull(
        if (rttMs > 0) "$rttMs ms" else null,
        region.takeIf { it.isNotBlank() },
        when {
            spec.id == "reddit" && detail == "HTTP 403" -> getString(R.string.reach_denied_probe)
            detail.startsWith("Region restricted") -> getString(R.string.reach_restricted)
            else -> detail.takeIf { it.isNotBlank() }
        },
    ).joinToString(" · ")

    private fun buildControls() {
        (listOf(null) + groups).forEachIndexed { index, item ->
            val chip = label(12.5f, muted, true).apply {
                text = categoryName(item)
                gravity = Gravity.CENTER
                setPadding(dp2px(9), dp2px(9), dp2px(9), dp2px(9))
                setOnClickListener {
                    if (category != item) {
                        HapticHelper.perform(context, this, HapticKind.HEADER)
                        category = item
                        resetScope()
                    }
                }
            }
            binding.categories.addView(chip, LinearLayout.LayoutParams(-2, -2, 1f).apply {
                if (index > 0) marginStart = dp2px(4)
            })
        }
        binding.summary.background = box(surface, 18)
        binding.testWave.setIndicatorColor(accent)
        binding.testWave.trackColor = border
        binding.meter.background = box(border, 2)
        binding.meter.clipToOutline = true
        buckets.forEach { bucket ->
            val count = label(18f, tone(bucket), true)
            counters[bucket] = count
            binding.counts.addView(horizontal().apply {
                gravity = Gravity.CENTER
                minimumHeight = dp2px(36)
                addView(count)
                addView(label(12.5f, muted).apply {
                    text = statusName(bucket)
                    setPaddingRelative(dp2px(6), 0, 0, 0)
                })
                setHapticClickListener(HapticKind.SELECTION) {
                    filter = if (filter == bucket) null else bucket
                    binding.scrollConnectivity.scrollTo(0, 0)
                    render()
                }
            }, flex())
            binding.meter.addView(View(this).apply { setBackgroundColor(tone(bucket)) }, 0, -1)
        }
        binding.routes.background = box(surface, 28)
        routes.forEach { route ->
            binding.routes.addView(label(13f, muted, true).apply {
                gravity = Gravity.CENTER
                text = routeName(route)
                minimumWidth = dp2px(64)
                minimumHeight = dp2px(42)
                setPadding(dp2px(8), 0, dp2px(8), 0)
                setOnClickListener {
                    if (route != proxy) {
                        HapticHelper.perform(context, this, HapticKind.SELECTION)
                        proxy = route
                        resetScope()
                    }
                }
            }, LinearLayout.LayoutParams(-2, -2, 1f))
        }
        binding.btnRun.setOnClickListener {
            HapticHelper.perform(this, it, if (jobs.isEmpty()) HapticKind.CONFIRM else HapticKind.TAP)
            if (jobs.isEmpty()) startTests(scope(), listOf(proxy)) else stopTests()
        }
    }

    private fun resetScope() {
        filter = null
        binding.scrollConnectivity.scrollTo(0, 0)
        stopTests()
    }

    private fun logo(spec: ServiceProbeSpec) = ImageView(this).apply {
        background = box(nested, 14)
        setPadding(dp2px(7), dp2px(7), dp2px(7), dp2px(7))
        setImageResource(spec.iconRes)
        if (dark && spec.adaptDarkTint) setColorFilter(ink)
    }

    private fun buildGroup(group: ConnectivityCategory) {
        val section = column()
        sections[group] = section
        val total = label(12.5f, muted)
        totals[group] = total
        section.addView(horizontal().apply {
            setPadding(dp2px(6), dp2px(14), dp2px(6), dp2px(6))
            addView(label(13f, muted, true).apply { text = categoryName(group) }, flex())
            addView(total)
            val button = ImageButton(context).apply {
                setImageResource(R.drawable.ic_baseline_refresh_24)
                setColorFilter(accent)
                setBackgroundResource(R.drawable.expressive_pill_ripple)
                contentDescription = getString(R.string.reach_refresh, categoryName(group))
                setHapticClickListener {
                    filter = null
                    startTests(scope().filter { it.category == group }, listOf(proxy))
                }
            }
            refresh[group] = button
            addView(button, dp2px(44), dp2px(44))
        })
        if (group == ConnectivityCategory.DNS) section.addView(dnsSummary.apply {
            setPadding(dp2px(12), dp2px(10), dp2px(12), dp2px(10))
            background = box(nested, 16)
        })
        val card = column().apply {
            background = box(surface, 24)
            clipToOutline = true
        }
        services.filter { it.category == group }.forEach { spec ->
            val row = ResultRow(spec.title(), spec)
            rows[spec.id] = row
            row.root.setHapticClickListener { showService(spec) }
            card.addView(row.root)
        }
        section.addView(card)
        binding.groups.addView(section)
    }
    private inner class ResultRow(title: String, val spec: ServiceProbeSpec? = null) {
        val root = column()
        val divider = View(this@ConnectivityTestActivity).apply { setBackgroundColor(border) }
        val detail = label(12.5f, muted)
        val badge = label(12f, muted, true).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp2px(26)
            minimumWidth = dp2px(54)
            setPadding(dp2px(9), dp2px(3), dp2px(9), dp2px(3))
        }
        val spinner = CircularProgressIndicator(this@ConnectivityTestActivity).apply {
            trackThickness = dp2px(3)
            indicatorSize = dp2px(22)
            indicatorInset = 0
            setIndicatorColor(accent)
            isIndeterminate = true
            isVisible = false
        }
        private var previous: ServiceProbeResult? = null
        private var initialized = false

        init {
            root.addView(divider, -1, 1)
            root.addView(horizontal().apply {
                minimumHeight = dp2px(60)
                setPadding(dp2px(12), dp2px(10), dp2px(12), dp2px(10))
                if (spec != null) addView(logo(spec), dp2px(38), dp2px(38))
                addView(column().apply {
                    setPaddingRelative(if (spec == null) 0 else dp2px(12), 0, dp2px(8), 0)
                    addView(label(15f, ink, true).apply { text = title })
                    addView(detail)
                }, flex())
                addView(badge)
                addView(spinner, dp2px(54), dp2px(26))
            })
        }

        fun bind(result: ServiceProbeResult?) {
            if (initialized && result == previous) return
            initialized = true
            previous = result
            val status = result?.status ?: ConnectivityStatus.PENDING
            val color = tone(status)
            detail.text = when {
                result?.bucket() != null -> result.description()
                spec != null -> spec.subtitle()
                status == ConnectivityStatus.TESTING -> getString(R.string.reach_busy)
                else -> getString(R.string.reach_untested)
            }
            spinner.isVisible = status == ConnectivityStatus.TESTING
            badge.isVisible = !spinner.isVisible
            badge.text = statusName(status)
            badge.setTextColor(color)
            badge.background = box(ColorUtils.setAlphaComponent(color, 24), 20, ColorUtils.setAlphaComponent(color, 85))
        }
    }

    private fun scope() = services.filter {
        (category == null || it.category == category) && (!proxy || !NetworkChecks.directOnly(it))
    }

    private fun select(parent: LinearLayout, index: Int) {
        for (i in 0 until parent.childCount) {
            val chip = parent.getChildAt(i) as TextView
            val active = i == index
            if (chip.background != null && chip.isSelected == active) continue
            chip.isSelected = active
            chip.setTextColor(if (active) ink else muted)
            chip.background = if (active) box(selected, 28, ColorUtils.setAlphaComponent(accent, 85))
                else box(surface, 28, if (parent == binding.routes) surface else border)
        }
    }

    private fun render() {
        select(binding.categories, (category?.ordinal ?: -1) + 1)
        select(binding.routes, routes.indexOf(proxy))
        val resultsForRoute = results.getValue(proxy)
        val scope = scope()
        val counts = scope.mapNotNull { resultsForRoute[it.id]?.bucket() }.groupingBy { it }.eachCount()
        val done = counts.values.sum()
        val passed = counts[ConnectivityStatus.AVAILABLE] ?: 0
        progress.isVisible = done > 0 || jobs.isNotEmpty()
        progress.text = getString(R.string.reach_progress, done, scope.size,
            done * 100 / scope.size.coerceAtLeast(1), passed * 100 / done.coerceAtLeast(1))
        notice.isVisible = proxy && category in listOf(null, ConnectivityCategory.CDN, ConnectivityCategory.DNS, ConnectivityCategory.PROTOCOL)
        dnsSummary.text = dnsReport()
        dnsSummary.isVisible = dnsSummary.text.isNotBlank()
        if (filter !in counts) filter = null
        val testing = jobs.isNotEmpty()
        binding.meter.isVisible = !testing
        binding.testWave.apply {
            isVisible = testing
            if (testing) {
                val percent = done * 100 / scope.size.coerceAtLeast(1)
                setProgressCompat(percent, percent > this.progress && animationsEnabled())
            }
        }
        binding.meter.weightSum = scope.size.toFloat()
        buckets.forEachIndexed { i, bucket ->
            val count = counts[bucket] ?: 0
            counters.getValue(bucket).text = count.toString()
            val stat = binding.counts.getChildAt(i)
            stat.isEnabled = count > 0
            stat.alpha = if (count > 0) 1f else 0.85f
            if (stat.isSelected != (filter == bucket)) {
                stat.isSelected = filter == bucket
                stat.background = if (stat.isSelected) box(selected, 12, accent) else null
            }
            val segment = binding.meter.getChildAt(i)
            segment.updateLayoutParams<LinearLayout.LayoutParams> { weight = count.toFloat() }
        }
        groups.forEach { group ->
            var visible = 0
            services.filter { it.category == group }.forEach { spec ->
                val result = resultsForRoute[spec.id]
                val row = rows.getValue(spec.id)
                row.root.isVisible = (category == null || category == group) &&
                    (filter == null || filter == result?.bucket())
                if (row.root.isVisible) {
                    row.divider.isVisible = visible++ > 0
                    row.bind(result)
                    if (result == null) row.badge.setText(if (proxy && NetworkChecks.directOnly(spec)) R.string.reach_only else R.string.reach_ready)
                }
            }
            sections.getValue(group).isVisible = visible > 0
            val targets = scope.filter { it.category == group }
            val successes = targets.count { resultsForRoute[it.id]?.status == ConnectivityStatus.AVAILABLE }
            totals.getValue(group).text = if (targets.isEmpty()) "" else "$successes/${targets.size}"
            refresh.getValue(group).apply {
                isEnabled = jobs.isEmpty() && targets.isNotEmpty()
                alpha = if (isEnabled) 1f else 0.35f
            }
        }
        binding.btnCopyReport.isEnabled = done > 0
        binding.btnCopyReport.alpha = if (binding.btnCopyReport.isEnabled) 1f else 0.35f
        binding.btnShareReport.isEnabled = binding.btnCopyReport.isEnabled
        binding.btnShareReport.alpha = binding.btnCopyReport.alpha
        binding.btnRun.isEnabled = jobs.isNotEmpty() || scope.isNotEmpty()
        binding.btnRun.alpha = if (binding.btnRun.isEnabled) 1f else 0.5f
        val busy = jobs.isNotEmpty()
        val action = when {
            busy -> R.string.ping_stop
            counts.isNotEmpty() -> R.string.reach_again
            else -> R.string.reach_start
        }
        if (binding.btnRun.tag != action) {
            binding.btnRun.tag = action
            binding.btnRun.setText(action)
            binding.btnRun.backgroundTintList = ColorStateList.valueOf(if (busy) ColorUtils.blendARGB(surface, failure, 0.10f) else accent)
            val foreground = if (busy) failure else onAccent
            binding.btnRun.setTextColor(foreground)
            binding.btnRun.iconTint = ColorStateList.valueOf(foreground)
            binding.btnRun.setIconResource(if (busy) R.drawable.ic_navigation_close else R.drawable.ic_baseline_play_arrow_24)
            binding.btnRun.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        }
        updateSheet?.invoke()
    }

    private fun stopTests() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        results.values.forEach { route -> route.entries.removeAll { it.value.status == ConnectivityStatus.TESTING } }
        render()
    }

    private fun startTests(targets: List<ServiceProbeSpec>, paths: List<Boolean>) {
        if (jobs.isNotEmpty() || targets.isEmpty()) return
        val manager = getSystemService(ConnectivityManager::class.java)
        for (route in paths) {
            val blocked = when {
                route && !DataStore.serviceState.connected -> R.string.reach_offline
                !route && DataStore.killSwitch -> R.string.reach_blocked
                else -> null
            }
            if (blocked != null) {
                showUserMessage(this, blocked, Toast.LENGTH_SHORT)
                continue
            }
            val table = results.getValue(route)
            targets.forEach { table.remove(it.id) }
            jobs[route] = lifecycleScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                try {
                    ConnectivityChecker.runChecks(targets, route, manager).flowOn(Dispatchers.IO).collect { result ->
                        table[result.spec.id] = result
                        rows.getValue(result.spec.id).takeIf { route == proxy }?.bind(result)
                        if (result.bucket() != null) render() else updateSheet?.invoke()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    targets.filter { table[it.id]?.bucket() == null }.forEach {
                        table[it.id] = ServiceProbeResult(it, ConnectivityStatus.ERROR, detail = e.message.orEmpty())
                    }
                } finally {
                    if (jobs[route] == coroutineContext[Job]) {
                        jobs.remove(route)
                        render()
                    }
                }
            }
        }
        render()
        jobs.values.toList().forEach { it.start() }
    }

    private fun showService(spec: ServiceProbeSpec) {
        val dialog = BottomSheetDialog(this)
        sheet = dialog
        val content = column().apply {
            background = box(surface, 26)
            setPadding(dp2px(16), dp2px(18), dp2px(16), dp2px(24))
        }
        content.addView(horizontal().apply {
            addView(logo(spec), dp2px(42), dp2px(42))
            addView(column().apply {
                setPaddingRelative(dp2px(12), 0, dp2px(8), 0)
                addView(label(20f, ink, true).apply { text = spec.title() })
                addView(label(12.5f, muted).apply { text = spec.subtitle() })
            }, flex())
            addView(ImageButton(context).apply {
                background = box(surface, 21)
                setImageResource(R.drawable.ic_navigation_close)
                setColorFilter(ink)
                contentDescription = getString(R.string.navigation_close)
                setHapticClickListener { dialog.dismiss() }
            }, dp2px(42), dp2px(42))
        })
        val card = column().apply { background = box(surface, 20) }
        val directOnly = NetworkChecks.directOnly(spec)
        val paths = if (directOnly) listOf(false) else routes
        val panels = paths.associateWith { column() }
        val lines = paths.associateWith { route ->
            ResultRow(routeName(route)).also {
                it.divider.isVisible = route
                card.addView(it.root)
                card.addView(panels.getValue(route))
            }
        }
        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp2px(16)
            bottomMargin = dp2px(12)
        })
        if (spec.id == "quic" || (proxy && (directOnly || spec.category == ConnectivityCategory.CDN))) {
            content.addView(label(13f, muted).apply {
                setText(if (spec.id == "quic") R.string.reach_quic else R.string.reach_limit)
            })
        }
        val copy = MaterialButton(this).apply {
            setText(R.string.action_copy)
            backgroundTintList = ColorStateList.valueOf(selected)
            setTextColor(ink)
            setHapticClickListener { copyReport(paths.joinToString("\n") { report(it, listOf(spec)) }.trim()) }
        }
        content.addView(copy, -1, -2)
        val test = MaterialButton(this).apply {
            backgroundTintList = ColorStateList.valueOf(accent)
            setTextColor(onAccent)
            setHapticClickListener {
                if (directOnly && proxy) {
                    dialog.dismiss()
                    proxy = false
                    resetScope()
                } else {
                    startTests(listOf(spec), listOf(proxy))
                }
            }
        }
        content.addView(test, -1, -2)
        val compare = MaterialButton(this).apply {
            setText(R.string.reach_compare)
            backgroundTintList = ColorStateList.valueOf(nested)
            setTextColor(ink)
            setHapticClickListener { startTests(listOf(spec), routes) }
        }
        content.addView(compare, -1, -2)
        updateSheet = {
            lines.forEach { (route, line) ->
                val result = results.getValue(route)[spec.id]
                line.bind(result)
                val panel = panels.getValue(route)
                if (panel.tag != result) {
                    panel.tag = result
                    panel.removeAllViews()
                    if (result?.bucket() != null) renderDetails(panel, result, route)
                }
            }
            copy.isVisible = paths.any { results.getValue(it)[spec.id]?.bucket() != null }
            test.isEnabled = jobs.isEmpty()
            test.alpha = if (test.isEnabled) 1f else 0.6f
            compare.isVisible = !directOnly && DataStore.serviceState.connected && !DataStore.killSwitch
            compare.isEnabled = jobs.isEmpty()
            test.text = when {
                !test.isEnabled -> getString(R.string.reach_busy)
                directOnly && proxy -> getString(R.string.reach_switch)
                else -> "${getString(R.string.reach_one)} · ${routeName(proxy)}"
            }
        }
        updateSheet?.invoke()
        dialog.setContentView(ScrollView(this).apply { addView(content) })
        dialog.setOnDismissListener {
            updateSheet = null
            sheet = null
        }
        dialog.show()
        dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
    }

    private fun dnsReport(): String {
        if (proxy || category !in listOf(null, ConnectivityCategory.DNS)) return ""
        val dns = results.getValue(false).values.filter { it.spec.category == ConnectivityCategory.DNS && it.bucket() != null }
        if (dns.isEmpty()) return ""
        val samples = dns.flatMap { it.samples }
        val suspicious = samples.count { it.suspicious }
        val replies = samples.count { it.ok } + suspicious
        if (replies == 0) return getString(R.string.reach_dns_empty)
        return getString(R.string.reach_dns_score, suspicious * 100 / replies, suspicious, samples.size - replies) +
            "\n" + getString(R.string.reach_dns_note)
    }

    private fun ServiceProbeResult.metrics(route: Boolean) = buildList {
        trace?.let { t ->
            add(t.host)
            if (route) add(getString(R.string.reach_proxy_note))
            t.ip?.let { add("IP  $it") }
            t.code?.let { add("HTTP  $it") }
            t.security?.let { add(it) }
            t.subject?.let { add("${getString(R.string.reach_cert)}  $it") }
            t.issuer?.let { add("${getString(R.string.reach_issuer)}  $it") }
        }
        if (spec.category == ConnectivityCategory.CDN) {
            samples.filter { it.ok }.minOfOrNull { it.ms }?.let { add("${getString(R.string.reach_time)}  $it ms") }
        }
    }

    private fun ServiceProbeResult.timings() = trace?.let {
        listOf("DNS" to it.dns, "TCP" to it.tcp, "TLS" to it.tls, "HTTP" to it.http)
    }.orEmpty()

    private fun renderDetails(panel: LinearLayout, result: ServiceProbeResult, route: Boolean) {
        panel.setPadding(dp2px(10), 0, dp2px(10), dp2px(12))
        if (result.trace != null) panel.addView(horizontal().apply {
            result.timings().forEach { (stage, ms) ->
                addView(label(12f, if (ms == null) muted else ink, true).apply {
                    gravity = Gravity.CENTER
                    background = box(if (ms == null) nested else selected, 12)
                    setPadding(0, dp2px(8), 0, dp2px(8))
                    text = "$stage\n" + (ms?.let { "$it ms" } ?: "—")
                }, flex().apply { marginEnd = dp2px(3) })
            }
        })
        result.metrics(route).forEach { value ->
            panel.addView(label(13f, muted).apply {
                text = value
                setPadding(0, dp2px(6), 0, 0)
            })
        }
        result.samples.forEach { sample ->
            panel.addView(horizontal().apply {
                setPadding(0, dp2px(8), 0, dp2px(6))
                addView(column().apply {
                    addView(label(14f, ink, true).apply { text = sample.target })
                    addView(label(12f, muted).apply { text = sample.info })
                }, flex())
                addView(label(13f, if (sample.ok) success else failure, true).apply {
                    text = if (sample.ok) "✓ ${sample.ms} ms" else getString(R.string.reach_error)
                })
            })
        }
    }

    private fun report(route: Boolean = proxy, specs: List<ServiceProbeSpec> = scope()) = buildString {
        val table = results.getValue(route)
        val completed = specs.mapNotNull { table[it.id] }.filter { it.bucket() != null }
        if (completed.isEmpty()) return@buildString
        appendLine("${getString(R.string.reach_title)} · ${routeName(route)}")
        if (specs.size > 1 && !route) appendLine(dnsReport())
        completed.forEach { result ->
            appendLine("${result.spec.title()} · ${result.spec.subtitle()} · ${statusName(result.status)} (${result.description()})")
            if (result.trace != null) appendLine(result.timings().joinToString(" · ") { (name, ms) ->
                "$name " + (ms?.let { "$it ms" } ?: "—")
            })
            result.metrics(route).forEach { appendLine(it) }
            result.samples.forEach { appendLine("${if (it.ok) "✓" else "×"} ${it.target} · ${it.ms} ms · ${it.info}") }
            if (result.spec.id == "quic") appendLine(getString(R.string.reach_quic))
            appendLine()
        }
    }

    private fun copyReport(report: String = report()) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.reach_title), report))
        if (android.os.Build.VERSION.SDK_INT < 33) {
            Toast.makeText(this, R.string.network_interfaces_copied, Toast.LENGTH_SHORT).show()
        }
    }
}
