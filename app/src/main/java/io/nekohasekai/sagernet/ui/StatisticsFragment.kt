package io.nekohasekai.sagernet.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.os.Looper
import android.os.SystemClock
import android.text.format.Formatter
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.adblock.AdBlockDatabase
import io.nekohasekai.sagernet.aidl.LiveStatsBatch
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SingBoxApiClient
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ConnectionHistory
import com.google.android.material.materialswitch.MaterialSwitch
import io.nekohasekai.sagernet.databinding.ItemAppPickerRowBinding
import io.nekohasekai.sagernet.databinding.ItemStatRowBinding
import io.nekohasekai.sagernet.databinding.ItemStatRuleCardBinding
import io.nekohasekai.sagernet.databinding.LayoutStatisticsBinding
import io.nekohasekai.sagernet.databinding.SheetAppPickerBinding
import io.nekohasekai.sagernet.databinding.SheetProfilerFilterBinding
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.safeSnackbar
import io.nekohasekai.sagernet.ui.widget.TrafficSpeedChartView
import io.nekohasekai.sagernet.widget.LiveChartView
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Dedicated Statistics screen modeled directly after LxBox's `StatsScreen`:
 * - Stats: 4-column summary card + expandable Traffic by Rule cards + By Routing Rule hits card + Memory bottom sheet.
 * - Conns: History toggle, sort, search, active/closed dimming, per-row close, structured Connection Detail sheet.
 * - Profiler: Recording card with status dot + START/STOP pill, Keep 1m/10m/1h, Stream/Domain/IP, 4-tab Filter sheet.
 */
class StatisticsFragment : ToolbarFragment(R.layout.layout_statistics) {

    companion object {
        private const val TAB_OVERVIEW = 0
        private const val TAB_CONNS = 1
        private const val TAB_PROFILER = 2
        private const val POLL_MS = 1000L
        private const val STALE_MS = 3000L
        private const val RENDER_THROTTLE_MS = 250L
        private const val MAX_PROFILER_EVENTS = 500
        private const val MAX_ICON_CACHE = 256
        private const val MAX_LABEL_CACHE = 256
        private const val MAX_MISSING_ICONS = 512

        internal fun bindRowIcon(view: ImageView, icon: Drawable?) {
            view.isVisible = true
            if (icon != null) {
                view.background = null
                view.setPadding(0, 0, 0, 0)
                view.imageTintList = null
                view.setImageDrawable(icon)
            } else {
                val ctx = view.context
                val dp = ctx.resources.displayMetrics.density
                val pad = (6 * dp).toInt()
                val bgColor = MaterialColors.getColor(
                    ctx,
                    com.google.android.material.R.attr.colorSurfaceContainerHighest,
                    0x33888888,
                )
                val tintColor = MaterialColors.getColor(
                    ctx,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                    0xFF999999.toInt(),
                )
                view.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * dp
                    setColor(bgColor)
                }
                view.setPadding(pad, pad, pad, pad)
                view.imageTintList = ColorStateList.valueOf(tintColor)
                view.setImageResource(R.drawable.ic_baseline_grid_view_24)
            }
        }
    }

    private enum class ProfilerMode(val label: String) {
        STREAM("Stream ▾"),
        DOMAIN("Domain ▾"),
        IP("IP ▾"),
    }

    internal data class ProfilerEvent(
        val id: String,
        val timestampMs: Long,
        val timeText: String,
        val proto: String,
        val title: String,
        val subtitle: String,
        val badge: String,
        val pkgName: String,
        val domain: String,
        val destIp: String,
        val rule: String,
        val outbound: String,
        val conn: SingBoxApiClient.ConnectionInfo? = null,
    )

    private data class StatRow(
        val id: String,
        val title: String,
        val subtitle: String,
        val badge: String,
        val timeText: String = "",
        val proto: String = "",
        val pkgName: String = "",
        val icon: Drawable? = null,
        val dimmed: Boolean = false,
        val closeConnId: String? = null,
        val conn: SingBoxApiClient.ConnectionInfo? = null,
    )

    private lateinit var binding: LayoutStatisticsBinding
    private lateinit var listAdapter: StatRowAdapter

    private var apiClient: SingBoxApiClient? = null
    private var apiPortBound = 0
    private var apiSecretBound = ""

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastRenderMs = 0L
    private var renderScheduled = false
    private val renderRunnable = Runnable {
        renderScheduled = false
        lastRenderMs = SystemClock.elapsedRealtime()
        if (isAdded && view != null) {
            renderActiveTab()
        }
    }

    private var activeTab = TAB_OVERVIEW
    private var sortByTraffic = true
    private var showClosedConns = true
    private var historyPolicy = ConnectionHistory()
    class ProfilerState : ViewModel() {
        internal val session = ProfilerSession()
        internal val events = ArrayDeque<ProfilerEvent>()
        internal var export: String? = null
    }

    private val profiler by viewModels<ProfilerState>()
    private val profilerEvents get() = profiler.events
    private val session get() = profiler.session
    private val profilerRecording get() = session.recording
    private var clientIdentity: Any? = null

    private var profilerKeepMinutes = 10
    private var profilerMode = ProfilerMode.STREAM

    private val profilerProtoFilter = mutableSetOf("DNS", "TCP", "UDP")
    private val profilerAppFilters = mutableSetOf<String>()
    private var profilerRuleFilter: String = ""
    private var profilerOutboundFilter: String = ""
    private var searchQuery = ""

    @Volatile
    private var latestConns: List<SingBoxApiClient.ConnectionInfo> = emptyList()

    @Volatile
    private var totalConnsSeen = 0

    private var sessionStartedTimeStr = ""


    private val expandedRules = HashSet<String>()
    private val chartDownBuf = FloatArray(TrafficSpeedChartView.MAX_POINTS)
    private val chartUpBuf = FloatArray(TrafficSpeedChartView.MAX_POINTS)

    private val profilerTimeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val hmFmt = SimpleDateFormat("HH:mm", Locale.US)
    private val fullTimeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val iconCache = LruCache<String, Drawable>(MAX_ICON_CACHE)
    private val iconMissing = ConcurrentHashMap.newKeySet<String>()
    private val pendingIcons = ConcurrentHashMap.newKeySet<String>()
    private val labelCache = LruCache<String, String>(MAX_LABEL_CACHE)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding = LayoutStatisticsBinding.bind(view)
        toolbar?.setTitle(R.string.menu_statistics)
        toolbar?.stylePillActions()
        sessionStartedTimeStr = hmFmt.format(Date())

        listAdapter = StatRowAdapter(
            onClick = { row -> row.conn?.let(::showConnDetailsSheet) },
            onCloseClick = { id -> closeConnection(id) },
        )

        binding.statsListRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.statsListRecycler.itemAnimator = null
        binding.statsListRecycler.adapter = listAdapter
        binding.statsListRecycler.applyListInsets()
        binding.statsOverviewScroll.applyListInsets()
        binding.pcapRecordings.setOnClickListener {
            PcapDialog().show(childFragmentManager, "pcap")
        }

        setupControls()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    historyPolicy = withContext(Dispatchers.IO) { DataStore.connectionHistory }
                    updateHistoryButtonTint()
                    while (isActive) {
                        ensureApiClient()
                        apiClient?.expireHistory()
                        pullLiveStatsAndDns()
                        renderActiveTab()
                        delay(POLL_MS)
                    }
                } finally {
                    stopApiClient()
                }
            }
        }
    }

    override fun onDestroyView() {
        stopApiClient()
        iconCache.evictAll()
        iconMissing.clear()
        pendingIcons.clear()
        super.onDestroyView()
    }

    private fun stopApiClient() {
        mainHandler.removeCallbacks(renderRunnable)
        renderScheduled = false
        apiClient?.stop()
        clientIdentity = null
        apiClient = null
        apiPortBound = 0
        apiSecretBound = ""
        latestConns = emptyList()
        totalConnsSeen = 0
    }

    private fun scheduleRender() {
        mainHandler.post {
            if (!isAdded || view == null || renderScheduled) return@post
            val elapsed = SystemClock.elapsedRealtime() - lastRenderMs
            val wait = (RENDER_THROTTLE_MS - elapsed).coerceAtLeast(0L)
            renderScheduled = true
            if (wait == 0L) {
                mainHandler.post(renderRunnable)
            } else {
                mainHandler.postDelayed(renderRunnable, wait)
            }
        }
    }

    private fun formatProfilerTime(ms: Long): String = synchronized(profilerTimeFmt) {
        profilerTimeFmt.format(Date(ms))
    }

    private suspend fun ensureApiClient() {
        val connected = DataStore.serviceState == BaseService.State.Connected
        val (port, secret) = if (connected) withContext(Dispatchers.IO) {
            DataStore.coreBoxApiPort to DataStore.coreBoxApiSecret
        } else 0 to ""
        if (!connected || port <= 0) {
            if (apiClient != null) {
                stopApiClient()
            }
            return
        }
        if (apiClient != null && apiPortBound == port && apiSecretBound == secret) return
        apiClient?.stop()
        apiPortBound = port
        apiSecretBound = secret
        sessionStartedTimeStr = hmFmt.format(Date())
        val identity = Any()
        clientIdentity = identity
        val capture = session
        apiClient = SingBoxApiClient(
            port = port,
            secret = secret,
            onConnectionsUpdated = { list, seen ->
                latestConns = list
                totalConnsSeen = seen
                scheduleRender()
            },
            onConnectionEvent = { evType, conn ->
                capture.token?.let { batch ->
                    mainHandler.post {
                        val time = if (evType == SingBoxApiClient.EventType.CLOSED) conn.closedAtMs else conn.createdAtMs
                        if (clientIdentity === identity && capture.acceptsConnection(batch, time) && view != null) {
                            recordProfilerEvent(evType, conn)
                            if (activeTab == TAB_PROFILER) scheduleRender()
                        }
                    }
                }
            },
        ).also {
            it.updateHistory(historyPolicy)
            it.start()
        }
    }

    private fun recordProfilerEvent(evType: SingBoxApiClient.EventType, conn: SingBoxApiClient.ConnectionInfo) {
        val nowMs = System.currentTimeMillis()
        val timeStr = formatProfilerTime(nowMs)
        val closedSuffix = if (evType == SingBoxApiClient.EventType.CLOSED) " closed" else ""
        val chain = conn.chainList.joinToString(" → ").ifEmpty { conn.outbound.ifEmpty { "direct" } }
        val pkg = conn.primaryPackage
        val proto = conn.network.uppercase(Locale.US).ifEmpty { "TCP" }
        val ev = ProfilerEvent(
            id = "prof_${evType.name}_${conn.id}_${System.nanoTime()}",
            timestampMs = nowMs,
            timeText = timeStr,
            proto = proto,
            title = "${conn.displayTarget}$closedSuffix",
            subtitle = "${conn.rule.ifEmpty { "final" }} → $chain",
            badge = if (evType == SingBoxApiClient.EventType.CLOSED) {
                "↑${fmtShort(conn.uplinkTotal)} ↓${fmtShort(conn.downlinkTotal)}"
            } else {
                ""
            },
            pkgName = pkg,
            domain = conn.domain.ifEmpty { conn.displayTarget.substringBeforeLast(':') },
            destIp = conn.destination.substringBeforeLast(':'),
            rule = conn.rule.ifEmpty { "final" },
            outbound = conn.outbound.ifEmpty { "direct" },
            conn = conn,
        )
        addProfilerEvent(ev)
    }

    private fun addProfilerEvent(ev: ProfilerEvent) {
        profilerEvents.addFirst(ev)
        while (profilerEvents.size > MAX_PROFILER_EVENTS) profilerEvents.removeLast()
    }

    private fun pruneProfilerEvents() {
        val cutoff = System.currentTimeMillis() - profilerKeepMinutes * 60_000L
        profilerEvents.removeAll { it.timestampMs < cutoff }
    }

    private fun setupControls() {
        binding.statsTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val previous = activeTab
                activeTab = tab.position
                updateTabVisibility()
                val content = if (activeTab == TAB_OVERVIEW) binding.statsOverviewScroll else binding.statsListContainer
                if (isResumed) content.switchSection(tab.view, previous, activeTab)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        binding.statsCardConnsTap.setOnClickListener { binding.statsTabs.getTabAt(TAB_CONNS)?.select() }
        binding.statsCardMemoryTap.setHapticClickListener { showMemorySheet() }

        binding.btnConnsHistory.setHapticClickListener { showHistorySettings() }
        updateHistoryButtonTint()

        binding.statsConnsSort.addOnButtonCheckedListener { group, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            if (isResumed) HapticHelper.perform(context, group, HapticHelper.HapticKind.SELECTION)
            sortByTraffic = checkedId == R.id.btn_sort_traffic
            renderActiveTab()
        }

        binding.statsSearch.doAfterTextChanged {
            searchQuery = it?.toString()?.trim().orEmpty()
            renderActiveTab()
        }

        binding.btnCloseAllConns.setHapticClickListener { closeAllConnections() }

        binding.btnProfilerToggle.setOnClickListener {
            session.transition(!profilerRecording, false, SystemClock.elapsedRealtime(), System.currentTimeMillis())
            HapticHelper.switchChanged(it, profilerRecording)
            renderActiveTab()
        }

        binding.btnProfilerPause.setOnClickListener {
            if (profilerRecording) {
                session.transition(true, !session.paused, SystemClock.elapsedRealtime(), System.currentTimeMillis())
                HapticHelper.switchChanged(it, session.paused)
                renderActiveTab()
            }
        }

        binding.btnProfilerWindow.setOnClickListener {
            val ctx = context ?: return@setOnClickListener
            val windowMinutes = listOf(1, 10, 60)
            val options = listOf(
                ExpressiveChoiceOption(
                    label = getString(R.string.stats_keep_1m),
                    description = getString(R.string.stats_keep_1m_desc),
                    iconRes = R.drawable.ic_baseline_timelapse_24,
                ),
                ExpressiveChoiceOption(
                    label = getString(R.string.stats_keep_10m),
                    description = getString(R.string.stats_keep_10m_desc),
                    iconRes = R.drawable.ic_baseline_alarm_24,
                ),
                ExpressiveChoiceOption(
                    label = getString(R.string.stats_keep_1h),
                    description = getString(R.string.stats_keep_1h_desc),
                    iconRes = R.drawable.ic_baseline_hourglass_empty_24,
                ),
            )
            val currentIdx = windowMinutes.indexOf(profilerKeepMinutes).coerceAtLeast(0)
            showExpressiveChoiceSheet(
                context = ctx,
                title = getString(R.string.stats_profiler_window_title),
                subtitle = getString(R.string.stats_profiler_window_subtitle),
                options = options,
                selectedIndex = currentIdx,
            ) { idx ->
                val minutes = windowMinutes[idx]
                profilerKeepMinutes = minutes
                binding.btnProfilerWindow.text = if (minutes == 60) "1h" else "${minutes}m"
                pruneProfilerEvents()
                renderActiveTab()
            }
        }

        binding.btnProfilerMode.setOnClickListener {
            val ctx = context ?: return@setOnClickListener
            val options = listOf(
                ExpressiveChoiceOption(
                    label = getString(R.string.stats_mode_stream),
                    description = getString(R.string.stats_mode_stream_desc),
                    iconRes = R.drawable.ic_baseline_format_align_left_24,
                ),
                ExpressiveChoiceOption(
                    label = getString(R.string.stats_mode_domain),
                    description = getString(R.string.stats_mode_domain_desc),
                    iconRes = R.drawable.baseline_public_24,
                ),
                ExpressiveChoiceOption(
                    label = getString(R.string.stats_mode_ip),
                    description = getString(R.string.stats_mode_ip_desc),
                    iconRes = R.drawable.ic_baseline_grid_3x3_24,
                ),
            )
            showExpressiveChoiceSheet(
                context = ctx,
                title = getString(R.string.stats_profiler_mode_title),
                subtitle = getString(R.string.stats_profiler_mode_subtitle),
                options = options,
                selectedIndex = profilerMode.ordinal,
            ) { idx ->
                profilerMode = ProfilerMode.entries[idx]
                updateProfilerModeLabel()
                renderActiveTab()
            }
        }
        updateProfilerModeLabel()

        binding.btnProfilerFilter.setHapticClickListener { showProfilerFilterSheet() }

        binding.btnProfilerExport.setHapticClickListener {
            val rows = filteredProfilerEvents()
            if (rows.isNotEmpty() && profiler.export == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.action_export_file)
                    .setMessage(R.string.profiler_export_hint)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.action_export_file) { _, _ ->
                        profiler.export = rows.joinToString("\n") { row ->
                            profilerLine(row.timestampMs, row.timeText, row.proto, row.badge, row.title,
                                row.pkgName, row.subtitle, row.domain, row.destIp, row.rule, row.outbound)
                        }
                        try {
                            exportDocument.launch("V4War-profiler-${System.currentTimeMillis()}.txt")
                        } catch (_: android.content.ActivityNotFoundException) {
                            profiler.export = null
                            safeSnackbar(getString(R.string.profiler_export_failed))
                        }
                    }.show()
            }
        }
        binding.btnProfilerClear.setHapticClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setMessage(R.string.profiler_clear_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clear_logcat) { _, _ ->
                    session.transition(profilerRecording, session.paused, SystemClock.elapsedRealtime(),
                        System.currentTimeMillis(), reset = true)
                    profilerEvents.clear()
                    renderActiveTab()
                }.show()
        }

        styleChartLegendDots()
        updateTabVisibility()
    }

    private fun styleChartLegendDots() {
        val ctx = context ?: return
        val downColor = resolveThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary, Color.GRAY)
        val upColor = resolveThemeColor(
            ctx,
            com.google.android.material.R.attr.colorTertiary,
            resolveThemeColor(ctx, com.google.android.material.R.attr.colorSecondary, downColor),
        )
        binding.statsLegendDownDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(downColor)
        }
        binding.statsLegendUpDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(upColor)
        }
    }

    private fun resolveThemeColor(ctx: Context, attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (ctx.theme.resolveAttribute(attr, tv, true)) tv.data else fallback
    }

    private fun showHistorySettings() {
        val ctx = requireContext()
        val policy = historyPolicy
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (24 * resources.displayMetrics.density).toInt()
            setPadding(inset, inset / 2, inset, 0)
        }
        fun toggle(label: Int, checked: Boolean) = MaterialSwitch(ctx).apply {
            setText(label)
            isChecked = checked
            content.addView(this, -1, -2)
        }
        fun picker(label: Int, choices: List<Int>, value: Int): android.widget.Spinner {
            val title = android.widget.TextView(ctx).apply { setText(label) }
            content.addView(title)
            return android.widget.Spinner(ctx).apply {
                id = View.generateViewId()
                title.labelFor = id
                adapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, choices)
                setSelection(choices.indexOf(value))
                minimumHeight = (48 * resources.displayMetrics.density).toInt()
                content.addView(this, -1, -2)
            }
        }
        val keep = toggle(R.string.conn_history_keep, policy.enabled)
        val show = toggle(R.string.stats_show_closed, showClosedConns)
        val minutes = picker(R.string.conn_history_minutes, ConnectionHistory.durations, policy.minutes)
        val limit = picker(R.string.conn_history_limit, ConnectionHistory.limits, policy.limit)
        fun refresh() {
            show.isEnabled = keep.isChecked
            minutes.isEnabled = keep.isChecked
            limit.isEnabled = keep.isChecked
        }
        refresh()
        keep.setOnCheckedChangeListener { _, _ -> refresh() }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.conn_history_title)
            .setView(android.widget.ScrollView(ctx).apply { addView(content) })
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.conn_history_clear) { _, _ ->
                MaterialAlertDialogBuilder(ctx)
                    .setMessage(R.string.conn_history_clear_confirm)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.conn_history_clear) { _, _ ->
                        applyHistory(policy, showClosedConns, clear = true)
                    }.show()
            }
            .setPositiveButton(R.string.apply) { _, _ ->
                val next = ConnectionHistory(keep.isChecked, minutes.selectedItem as Int, limit.selectedItem as Int)
                applyHistory(next, show.isChecked, clear = false)
            }.show()
    }

    private fun applyHistory(next: ConnectionHistory, show: Boolean, clear: Boolean) {
        val service = (activity as? MainActivity)?.connection?.service
        val running = DataStore.serviceState == BaseService.State.Connected
        viewLifecycleOwner.lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    if (running && service?.setConnectionHistory(next.minutes, next.capacity, clear) != true) {
                        return@runCatching false
                    }
                    if (!clear) DataStore.connectionHistory = next
                    true
                }.getOrDefault(false)
            }
            if (!success) {
                safeSnackbar(getString(R.string.conn_history_error))
                return@launch
            }
            historyPolicy = next
            showClosedConns = show
            apiClient?.updateHistory(next, clear)
            updateHistoryButtonTint()
            renderActiveTab()
            if (clear) safeSnackbar(getString(R.string.conn_history_cleared))
        }
    }

    private fun updateHistoryButtonTint() {
        val ctx = context ?: return
        val color = if (showClosedConns && historyPolicy.enabled) {
            resolveThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary, Color.GRAY)
        } else {
            resolveThemeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
        }
        binding.btnConnsHistory.imageTintList = ColorStateList.valueOf(color)
    }

    private fun updateTabVisibility() {
        binding.statsOverviewScroll.isVisible = activeTab == TAB_OVERVIEW
        binding.statsListContainer.isVisible = activeTab != TAB_OVERVIEW
        binding.statsProfilerHeader.isVisible = activeTab == TAB_PROFILER
        binding.statsConnsControls.isVisible = activeTab == TAB_CONNS
        if (activeTab == TAB_PROFILER) updateProfilerBanner()
        renderActiveTab()
    }

    private fun updateProfilerModeLabel() {
        binding.btnProfilerMode.setText(
            when (profilerMode) {
                ProfilerMode.STREAM -> R.string.stats_mode_stream_short
                ProfilerMode.DOMAIN -> R.string.stats_mode_domain_short
                ProfilerMode.IP -> R.string.stats_mode_ip_short
            }
        )
    }

    private fun countActiveProfilerFilters(): Int {
        var n = 0
        if (searchQuery.isNotEmpty()) n++
        if (profilerProtoFilter.size < 3) n++
        if (profilerAppFilters.isNotEmpty()) n++
        if (profilerRuleFilter.isNotEmpty()) n++
        if (profilerOutboundFilter.isNotEmpty()) n++
        return n
    }

    private fun formatElapsedDuration(totalSec: Long): String {
        val m = totalSec / 60L
        val s = totalSec % 60L
        return if (m > 0L) "${m}m ${s}s" else "${s}s"
    }

    private val exportDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val state = profiler
        val content = state.export
        val resolver = requireContext().contentResolver
        lifecycleScope.launch {
            try {
                if (uri != null) {
                    val success = withContext(Dispatchers.IO) {
                        runCatching {
                            checkNotNull(content)
                            checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use {
                                it.write(content)
                            }
                        }.isSuccess
                    }
                    if (view != null) safeSnackbar(getString(if (success) R.string.action_export_msg else R.string.profiler_export_failed))
                }
            } finally {
                state.export = null
                if (view != null) renderActiveTab()
            }
        }
    }

    private fun filteredProfilerEvents(): List<ProfilerEvent> {
        val q = searchQuery
        val snapshot = profilerEvents.toList()
        return snapshot.filter { ev ->
            (profilerProtoFilter.isEmpty() || ev.proto in profilerProtoFilter) &&
                (profilerAppFilters.isEmpty() || ev.pkgName in profilerAppFilters) &&
                (profilerRuleFilter.isEmpty() || ev.rule.equals(profilerRuleFilter, ignoreCase = true)) &&
                (profilerOutboundFilter.isEmpty() || ev.outbound.equals(profilerOutboundFilter, ignoreCase = true)) &&
                (q.isEmpty() || ev.title.contains(q, ignoreCase = true) ||
                    ev.subtitle.contains(q, ignoreCase = true) || ev.pkgName.contains(q, ignoreCase = true) ||
                    ev.destIp.contains(q, ignoreCase = true))
        }
    }

    private fun updateProfilerBanner() {
        binding.btnProfilerPause.isEnabled = profilerRecording
        binding.btnProfilerPause.setImageResource(
            if (session.paused) R.drawable.ic_baseline_play_arrow_24 else R.drawable.ic_baseline_pause_24
        )
        binding.btnProfilerPause.contentDescription = getString(
            if (session.paused) R.string.network_actions_resume else R.string.gps_ui_play_pause
        )
        val sec = session.elapsed(SystemClock.elapsedRealtime()) / 1000L
        val ctx = context ?: return
        val count = profilerEvents.size
        val activeFilters = countActiveProfilerFilters()
        binding.btnProfilerFilter.text = if (activeFilters > 0) {
            getString(R.string.stats_filter_count, activeFilters)
        } else {
            getString(R.string.log_filter)
        }
        if (profilerRecording) {
            val errDot = resolveThemeColor(ctx, androidx.appcompat.R.attr.colorError, Color.RED)
            binding.statsProfilerDot.backgroundTintList = ColorStateList.valueOf(errDot)
            binding.statsProfilerStatusTitle.setText(if (session.paused) R.string.adblock_status_paused else R.string.stats_profiler_recording)
            binding.statsProfilerStatusSub.text = "${formatElapsedDuration(sec)} · $count"
            binding.btnProfilerToggle.text = "■ " + getString(R.string.stats_profiler_stop)
            val errBg = resolveThemeColor(ctx, com.google.android.material.R.attr.colorErrorContainer, errDot)
            val errFg = resolveThemeColor(ctx, com.google.android.material.R.attr.colorOnErrorContainer, Color.WHITE)
            binding.btnProfilerToggle.backgroundTintList = ColorStateList.valueOf(errBg)
            binding.btnProfilerToggle.setTextColor(errFg)
        } else {
            val muted = resolveThemeColor(ctx, com.google.android.material.R.attr.colorOutline, Color.GRAY)
            binding.statsProfilerDot.backgroundTintList = ColorStateList.valueOf(muted)
            binding.statsProfilerStatusTitle.setText(R.string.stats_profiler_idle)
            binding.statsProfilerStatusSub.text = if (count == 0) getString(R.string.stats_profiler_idle_sub)
                else getString(R.string.stats_profiler_events_sub, sec, count)
            binding.btnProfilerToggle.text = "● " + getString(R.string.stats_profiler_start)
            val priBg = resolveThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary, Color.GRAY)
            val priFg = resolveThemeColor(ctx, com.google.android.material.R.attr.colorOnPrimary, Color.WHITE)
            binding.btnProfilerToggle.backgroundTintList = ColorStateList.valueOf(priBg)
            binding.btnProfilerToggle.setTextColor(priFg)
        }
    }

    private suspend fun pullLiveStatsAndDns() {
        val ctx = context?.applicationContext
        val service = (activity as? MainActivity)?.connection?.service
        if (service != null) {
            val batch = withContext(Dispatchers.IO) {
                runCatching { service.liveStats(LiveHistory.session, LiveHistory.serial) }.getOrNull()
            }
            if (batch != null) LiveHistory.merge(batch)
        }
        val batch = session.token
        if (batch != null && ctx != null) {
            pruneProfilerEvents()
            val since = session.dnsTime
            val dnsLogs = withContext(Dispatchers.IO) {
                runCatching {
                    AdBlockDatabase.getInstance(ctx).dnsLogDao().recentForProfiler(since, MAX_PROFILER_EVENTS)
                }.getOrDefault(emptyList())
            }
            for (d in dnsLogs.asReversed()) {
                if (session.acceptDns(batch, d.timestampMs, d.id.toLong())) {
                    val verdict = if (d.blocked) "blocked (${d.blockReason})" else "allowed"
                    addProfilerEvent(
                        ProfilerEvent(
                            id = "dns_${d.id}_${d.timestampMs}",
                            timestampMs = d.timestampMs,
                            timeText = formatProfilerTime(d.timestampMs),
                            proto = "DNS",
                            title = d.domain,
                            subtitle = "dns : $verdict",
                            badge = if (d.blocked) "BLOCK" else "OK",
                            pkgName = "",
                            domain = d.domain,
                            destIp = "",
                            rule = if (d.blocked) "adblock" else "dns",
                            outbound = "dns",
                        )
                    )
                }
            }
        }
    }

    private fun renderActiveTab() {
        if (!isAdded || view == null) return
        val ctx = requireContext()
        val running = DataStore.serviceState == BaseService.State.Connected
        val series = LiveHistory.series
        val last = if (series.size > 0 && SystemClock.elapsedRealtime() - series.latestTime <= STALE_MS) {
            series.size - 1
        } else {
            -1
        }
        val rateAxis = LiveChartView.rateAxis(ctx)
        val bytesAxis = LiveChartView.bytesAxis(ctx)

        val connsSnapshot = latestConns
        val activeConns = connsSnapshot.filter { it.closedAtMs == 0L }

        if (activeTab == TAB_OVERVIEW) {
            if (last < 0) {
                binding.statsSpeedDown.setText(R.string.stats_download)
                binding.statsSpeedUp.setText(R.string.stats_upload)
                binding.statsMemoryValue.text = "—"
                binding.statsCpuValue.text = "RAM ›"
            } else {
                val downRate = (series.value(LiveStatsBatch.PROXY_DOWN, last).takeIf { it.isFinite() && it >= 0f } ?: 0f) +
                    (series.value(LiveStatsBatch.DIRECT_DOWN, last).takeIf { it.isFinite() && it >= 0f } ?: 0f)
                val upRate = (series.value(LiveStatsBatch.PROXY_UP, last).takeIf { it.isFinite() && it >= 0f } ?: 0f) +
                    (series.value(LiveStatsBatch.DIRECT_UP, last).takeIf { it.isFinite() && it >= 0f } ?: 0f)
                binding.statsSpeedDown.text = if (downRate > 0f) rateAxis.format(downRate.toDouble()) else getString(R.string.stats_download)
                binding.statsSpeedUp.text = if (upRate > 0f) rateAxis.format(upRate.toDouble()) else getString(R.string.stats_upload)

                val mem = series.value(LiveStatsBatch.MEMORY, last)
                binding.statsMemoryValue.text = if (!mem.isFinite() || mem < 0f) "—" else bytesAxis.format(mem.toDouble())
                val cpu = series.value(LiveStatsBatch.CPU, last)
                binding.statsCpuValue.text = if (!cpu.isFinite() || cpu < 0f) "RAM ›" else "CPU ${cpu.toInt()}% ›"
            }

            val connCount = if (activeConns.isNotEmpty()) {
                activeConns.size
            } else if (last >= 0) {
                series.value(LiveStatsBatch.CONNECTIONS, last).takeIf { !it.isNaN() }?.toInt() ?: 0
            } else {
                0
            }
            binding.statsConnsCount.text = if (running) connCount.toString() else "—"
            binding.statsConnsState.text = if (running) "${getString(R.string.stats_tab_conns)} ›" else getString(R.string.stats_state_stopped)

            var totalDown = 0.0
            var totalUp = 0.0
            for (i in 1 until series.size) {
                val dt = ((series.time(i) - series.time(i - 1)).coerceIn(0L, 5000L)) / 1000.0
                val d = (series.value(LiveStatsBatch.PROXY_DOWN, i).takeIf { it.isFinite() && it >= 0f } ?: 0f) +
                    (series.value(LiveStatsBatch.DIRECT_DOWN, i).takeIf { it.isFinite() && it >= 0f } ?: 0f)
                val u = (series.value(LiveStatsBatch.PROXY_UP, i).takeIf { it.isFinite() && it >= 0f } ?: 0f) +
                    (series.value(LiveStatsBatch.DIRECT_UP, i).takeIf { it.isFinite() && it >= 0f } ?: 0f)
                totalDown += d * dt
                totalUp += u * dt
            }
            binding.statsTrafficDown.text = bytesAxis.format(totalDown)
            binding.statsTrafficUp.text = bytesAxis.format(totalUp)

            // Empty-state text and chart axes must never occupy the same space.
            binding.statsSpeedChart.visibility = if (running && series.size > 0) View.VISIBLE else View.INVISIBLE
            if (!running) {
                binding.statsSpeedChart.clear()
                binding.statsChartEmptyHint.setText(R.string.stats_chart_empty_disconnected)
                binding.statsChartEmptyHint.isVisible = true
                binding.statsChartPeakLabel.isVisible = false
            } else if (series.size <= 0) {
                binding.statsSpeedChart.clear()
                binding.statsChartEmptyHint.setText(R.string.stats_chart_empty_waiting)
                binding.statsChartEmptyHint.isVisible = true
                binding.statsChartPeakLabel.isVisible = false
            } else {
                val count = series.size.coerceAtMost(TrafficSpeedChartView.MAX_POINTS)
                val startIdx = series.size - count
                var peakDown = 0f
                var peakUp = 0f
                for (i in 0 until count) {
                    val idx = startIdx + i
                    val d = (series.value(LiveStatsBatch.PROXY_DOWN, idx).takeIf { it.isFinite() && it >= 0f } ?: 0f) +
                        (series.value(LiveStatsBatch.DIRECT_DOWN, idx).takeIf { it.isFinite() && it >= 0f } ?: 0f)
                    val u = (series.value(LiveStatsBatch.PROXY_UP, idx).takeIf { it.isFinite() && it >= 0f } ?: 0f) +
                        (series.value(LiveStatsBatch.DIRECT_UP, idx).takeIf { it.isFinite() && it >= 0f } ?: 0f)
                    chartDownBuf[i] = d
                    chartUpBuf[i] = u
                    if (d > peakDown) peakDown = d
                    if (u > peakUp) peakUp = u
                }
                binding.statsSpeedChart.setSeries(chartDownBuf, chartUpBuf, count)
                binding.statsChartEmptyHint.isVisible = false
                binding.statsChartPeakLabel.text = getString(
                    R.string.stats_chart_peak,
                    rateAxis.format(peakDown.toDouble()),
                    rateAxis.format(peakUp.toDouble()),
                )
                binding.statsChartPeakLabel.isVisible = true
            }

            // 1. Expandable Traffic by Rule cards (LxBox rounded cards)
            val grouped = activeConns.groupBy { it.rule.ifEmpty { "final" } }
            binding.statsRuleCardsContainer.removeAllViews()
            binding.statsOverviewRulesEmpty.setText(
                if (!running) R.string.stats_vpn_disconnected_hint else R.string.stats_no_active_conns,
            )
            binding.statsOverviewRulesEmpty.isVisible = grouped.isEmpty()
            grouped.entries
                .sortedByDescending { e -> e.value.sumOf { it.uplinkTotal + it.downlinkTotal } }
                .forEach { (ruleName, items) ->
                    val cardBinding = ItemStatRuleCardBinding.inflate(layoutInflater, binding.statsRuleCardsContainer, false)
                    val sumUp = items.sumOf { it.uplinkTotal }
                    val sumDown = items.sumOf { it.downlinkTotal }
                    val expanded = ruleName in expandedRules

                    cardBinding.ruleCardTitle.text = ruleName
                    cardBinding.ruleCardCount.text = getString(R.string.stats_conns_count_label, items.size)
                    cardBinding.ruleCardUp.text = "↑ ${fmtShort(sumUp)}"
                    cardBinding.ruleCardDown.text = "↓ ${fmtShort(sumDown)}"
                    cardBinding.ruleCardChevron.text = if (expanded) "⌃" else "⌄"
                    cardBinding.ruleCardDivider.isVisible = expanded
                    cardBinding.ruleCardChildren.isVisible = expanded

                    cardBinding.ruleCardHeader.setHapticClickListener {
                        if (!expandedRules.add(ruleName)) expandedRules.remove(ruleName)
                        renderActiveTab()
                    }

                    if (expanded) {
                        for (c in items.sortedByDescending { it.uplinkTotal + it.downlinkTotal }) {
                            val rowBinding = ItemStatRowBinding.inflate(layoutInflater, cardBinding.ruleCardChildren, false)
                            val pkg = c.primaryPackage
                            rowBinding.statRowTitle.text = c.displayTarget
                            rowBinding.statRowSubtitle.text = "${c.network.uppercase(Locale.US)} · ${c.outbound.ifEmpty { "proxy" }}"
                            rowBinding.statRowBadge.text = "↑ ${fmtShort(c.uplinkTotal)} ↓ ${fmtShort(c.downlinkTotal)}"
                            rowBinding.statRowPkg.isVisible = pkg.isNotEmpty()
                            rowBinding.statRowPkg.text = pkg
                            bindRowIcon(rowBinding.statRowIcon, loadAppIcon(pkg))
                            rowBinding.root.setHapticClickListener { showConnDetailsSheet(c) }
                            cardBinding.ruleCardChildren.addView(rowBinding.root)
                        }
                    }
                    binding.statsRuleCardsContainer.addView(cardBinding.root)
                }

            // 2. By routing rule hits card (LxBox style)
            binding.statsHitsSince.text = getString(R.string.stats_hits_since, sessionStartedTimeStr)
            binding.statsRoutingHitsList.removeAllViews()
            val allByRule = connsSnapshot.groupBy { it.rule.ifEmpty { "final" } }
            binding.statsRoutingHitsCard.isVisible = allByRule.isNotEmpty()
            allByRule.entries
                .sortedByDescending { it.value.size }
                .forEach { (ruleName, items) ->
                    val sumUp = items.sumOf { it.uplinkTotal }
                    val sumDown = items.sumOf { it.downlinkTotal }
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, 12, 0, 12)
                    }
                    val left = TextView(ctx).apply {
                        text = if (ruleName == "final") "Default traffic (final)" else ruleName
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    }
                    val hits = TextView(ctx).apply {
                        text = "⚡ ${items.size}   "
                        typeface = Typeface.MONOSPACE
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTextColor(0xFFF59E0B.toInt())
                    }
                    val traffic = TextView(ctx).apply {
                        text = "↑${fmtShort(sumUp)} ↓${fmtShort(sumDown)}"
                        typeface = Typeface.MONOSPACE
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTextColor(MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFFAAAAAA.toInt()))
                    }
                    row.addView(left)
                    row.addView(hits)
                    row.addView(traffic)
                    binding.statsRoutingHitsList.addView(row)
                }
        } else if (activeTab == TAB_CONNS) {
            val q = searchQuery
            val baseList = if (showClosedConns && historyPolicy.enabled) connsSnapshot else activeConns
            val filtered = baseList.filter { c ->
                q.isEmpty() ||
                    c.displayTarget.contains(q, ignoreCase = true) ||
                    c.destination.contains(q, ignoreCase = true) ||
                    c.rule.contains(q, ignoreCase = true) ||
                    c.outbound.contains(q, ignoreCase = true) ||
                    c.primaryPackage.contains(q, ignoreCase = true)
            }
            val sorted = if (sortByTraffic) {
                filtered.sortedWith(
                    compareBy<SingBoxApiClient.ConnectionInfo> { it.closedAtMs != 0L }
                        .thenByDescending { it.uplinkTotal + it.downlinkTotal }
                )
            } else {
                filtered.sortedWith(
                    compareBy<SingBoxApiClient.ConnectionInfo> { it.closedAtMs != 0L }
                        .thenByDescending { it.createdAtMs }
                )
            }
            binding.statsConnsSummary.text = getString(
                R.string.stats_active_total,
                activeConns.size,
                totalConnsSeen.coerceAtLeast(connsSnapshot.size),
            )
            val nowMs = System.currentTimeMillis()
            val rows = sorted.map { c ->
                val pkg = c.primaryPackage
                val chain = c.chainList.joinToString(" → ").ifEmpty { c.outbound.ifEmpty { "direct" } }
                val durSec = if (c.createdAtMs > 0L) ((nowMs - c.createdAtMs) / 1000L).coerceAtLeast(0L) else 0L
                val isClosed = c.closedAtMs > 0L
                val statusStr = if (isClosed) "closed" else "${durSec}s"
                StatRow(
                    id = "conn_${c.id}",
                    title = c.displayTarget,
                    subtitle = "${c.rule.ifEmpty { "final" }} → $chain · $statusStr",
                    badge = "↑ ${fmtShort(c.uplinkTotal)} ↓ ${fmtShort(c.downlinkTotal)}",
                    pkgName = pkg,
                    icon = loadAppIcon(pkg),
                    dimmed = isClosed,
                    closeConnId = if (!isClosed) c.id else null,
                    conn = c,
                )
            }
            listAdapter.submitList(rows)
            val hasRows = rows.isNotEmpty()
            binding.statsListRecycler.isVisible = hasRows
            binding.statsListRecycler.isVerticalScrollBarEnabled = hasRows
            binding.statsListEmpty.setText(
                if (!running) R.string.stats_vpn_disconnected_hint else R.string.stats_no_active_conns,
            )
            binding.statsListEmpty.isVisible = !hasRows
        } else if (activeTab == TAB_PROFILER) {
            updateProfilerBanner()
            val filtered = filteredProfilerEvents()
            binding.btnProfilerExport.isEnabled = filtered.isNotEmpty() && profiler.export == null
            binding.btnProfilerClear.isEnabled = profilerEvents.isNotEmpty() && profiler.export == null
            val rows = when (profilerMode) {
                ProfilerMode.STREAM -> filtered.map { ev ->
                    StatRow(
                        id = ev.id,
                        title = ev.title,
                        subtitle = ev.subtitle,
                        badge = ev.badge,
                        timeText = ev.timeText,
                        proto = ev.proto,
                        pkgName = ev.pkgName,
                        icon = loadAppIcon(ev.pkgName),
                        conn = ev.conn,
                    )
                }
                ProfilerMode.DOMAIN -> filtered.groupBy { it.domain.ifEmpty { it.title } }.entries
                    .sortedByDescending { it.value.size }
                    .map { (dom, items) ->
                        val first = items.first()
                        StatRow(
                            id = "dom_$dom",
                            title = dom,
                            subtitle = "${items.size} events · ${first.pkgName.ifEmpty { first.rule }}",
                            badge = "${items.size}x",
                            proto = first.proto,
                            icon = loadAppIcon(first.pkgName),
                            conn = first.conn,
                        )
                    }
                ProfilerMode.IP -> filtered.groupBy { it.destIp.ifEmpty { it.title } }.entries
                    .sortedByDescending { it.value.size }
                    .map { (ip, items) ->
                        val first = items.first()
                        StatRow(
                            id = "ip_$ip",
                            title = ip,
                            subtitle = "${items.size} events · ${first.domain}",
                            badge = "${items.size}x",
                            proto = first.proto,
                            icon = loadAppIcon(first.pkgName),
                            conn = first.conn,
                        )
                    }
            }
            listAdapter.submitList(rows)
            val hasRows = rows.isNotEmpty()
            binding.statsListRecycler.isVisible = hasRows
            binding.statsListRecycler.isVerticalScrollBarEnabled = hasRows
            binding.statsListEmpty.setText(
                when {
                    !running -> R.string.stats_vpn_disconnected_hint
                    !profilerRecording -> R.string.stats_profiler_idle_sub
                    else -> R.string.stats_profiler_empty
                },
            )
            binding.statsListEmpty.isVisible = !hasRows
        }
    }


    private fun addSectionHeader(container: LinearLayout, ctx: Context, title: String) {
        val tv = TextView(ctx).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(MaterialColors.getColor(ctx, androidx.appcompat.R.attr.colorPrimary, 0xFF3B82F6.toInt()))
            setPadding(0, 28, 0, 8)
        }
        container.addView(tv)
    }

    private fun addKeyValueRow(
        container: LinearLayout,
        ctx: Context,
        label: String,
        value: String,
        onQuickFilter: (() -> Unit)? = null,
    ) {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 8)
        }
        val lTv = TextView(ctx).apply {
            text = label
            layoutParams = LinearLayout.LayoutParams((116 * resources.displayMetrics.density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFFAAAAAA.toInt()))
        }
        val vTv = TextView(ctx).apply {
            text = value.ifEmpty { "—" }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextIsSelectable(true)
            setTextColor(
                if (onQuickFilter != null) {
                    MaterialColors.getColor(ctx, androidx.appcompat.R.attr.colorPrimary, 0xFF3B82F6.toInt())
                } else {
                    MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOnSurface, 0xFFFFFFFF.toInt())
                }
            )
        }
        row.addView(lTv)
        row.addView(vTv)
        if (onQuickFilter != null) {
            val btn = ImageButton(ctx).apply {
                setImageResource(R.drawable.ic_baseline_manage_search_24)
                background = null
                setPadding(12, 4, 4, 4)
                setHapticClickListener { onQuickFilter() }
            }
            row.addView(btn)
        }
        container.addView(row)
    }

    private fun showProfilerFilterSheet() {
        val ctx = context ?: return
        val sb = SheetProfilerFilterBinding.inflate(layoutInflater)
        val sheet = createExpressiveFloatingDialog(ctx, sb.root)
        sb.btnFilterDone.setHapticClickListener { sheet.dismiss() }

        sb.filterSearchInput.setText(searchQuery)
        sb.filterSearchInput.doAfterTextChanged {
            searchQuery = it?.toString()?.trim().orEmpty()
            renderActiveTab()
        }

        sb.btnFilterReset.setHapticClickListener {
            searchQuery = ""
            profilerProtoFilter.clear()
            profilerProtoFilter.addAll(listOf("DNS", "TCP", "UDP"))
            profilerAppFilters.clear()
            profilerRuleFilter = ""
            profilerOutboundFilter = ""
            renderActiveTab()
            sheet.dismiss()
        }

        val snapshot = profilerEvents.toList()

        fun refreshTabDots() {
            sb.filterTabs.getTabAt(0)?.text = getString(R.string.stats_filter_protocol) + if (profilerProtoFilter.size < 3) " •" else ""
            sb.filterTabs.getTabAt(1)?.text = getString(R.string.stats_filter_app) + if (profilerAppFilters.isNotEmpty()) " •" else ""
            sb.filterTabs.getTabAt(2)?.text = getString(R.string.stats_filter_rule) + if (profilerRuleFilter.isNotEmpty()) " •" else ""
            sb.filterTabs.getTabAt(3)?.text = getString(R.string.stats_filter_outbound) + if (profilerOutboundFilter.isNotEmpty()) " •" else ""
        }

        fun populateChips(tabIdx: Int) {
            sb.filterChipGroup.removeAllViews()
            sb.btnAddAppFullList.isVisible = tabIdx == 1
            sb.filterEmptyHint.isVisible = false
            refreshTabDots()
            when (tabIdx) {
                0 -> for (proto in listOf("DNS", "TCP", "UDP")) {
                    sb.filterChipGroup.addView(Chip(ctx).apply {
                        text = proto
                        isCheckable = true
                        isChecked = proto in profilerProtoFilter
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) profilerProtoFilter.add(proto) else profilerProtoFilter.remove(proto)
                            refreshTabDots()
                            renderActiveTab()
                        }
                    })
                }
                1 -> {
                    val seenApps = (snapshot.mapNotNull { it.pkgName.takeIf { p -> p.isNotEmpty() } } + profilerAppFilters)
                        .distinct()
                        .sorted()
                    sb.filterEmptyHint.setText(R.string.stats_no_apps_seen)
                    sb.filterEmptyHint.isVisible = seenApps.isEmpty()
                    for (pkg in seenApps) {
                        sb.filterChipGroup.addView(Chip(ctx).apply {
                            text = loadAppLabel(pkg).ifEmpty { pkg }
                            isCheckable = true
                            isChecked = pkg in profilerAppFilters
                            setOnCheckedChangeListener { _, checked ->
                                if (checked) profilerAppFilters.add(pkg) else profilerAppFilters.remove(pkg)
                                refreshTabDots()
                                renderActiveTab()
                            }
                        })
                    }
                }
                2 -> {
                    val rules = snapshot.map { it.rule }.distinct().sorted()
                    sb.filterEmptyHint.setText(R.string.stats_no_rules_seen)
                    sb.filterEmptyHint.isVisible = rules.isEmpty()
                    for (rule in rules) {
                        sb.filterChipGroup.addView(Chip(ctx).apply {
                            text = rule
                            isCheckable = true
                            isChecked = profilerRuleFilter == rule
                            setOnCheckedChangeListener { _, checked ->
                                profilerRuleFilter = if (checked) rule else ""
                                refreshTabDots()
                                renderActiveTab()
                            }
                        })
                    }
                }
                3 -> {
                    val outbounds = snapshot.map { it.outbound }.distinct().sorted()
                    sb.filterEmptyHint.setText(R.string.stats_no_outbounds_seen)
                    sb.filterEmptyHint.isVisible = outbounds.isEmpty()
                    for (ob in outbounds) {
                        sb.filterChipGroup.addView(Chip(ctx).apply {
                            text = ob
                            isCheckable = true
                            isChecked = profilerOutboundFilter == ob
                            setOnCheckedChangeListener { _, checked ->
                                profilerOutboundFilter = if (checked) ob else ""
                                refreshTabDots()
                                renderActiveTab()
                            }
                        })
                    }
                }
            }
        }

        sb.btnAddAppFullList.setHapticClickListener {
            showAppPickerSheet {
                populateChips(1)
                renderActiveTab()
            }
        }

        populateChips(0)
        sb.filterTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = populateChips(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        sheet.show()
    }

    private fun showAppPickerSheet(onSelectionChanged: () -> Unit) {
        val ctx = context ?: return
        val pb = SheetAppPickerBinding.inflate(layoutInflater)
        val sheet = createExpressiveFloatingDialog(ctx, pb.root)
        pb.btnAppPickerDone.setHapticClickListener { sheet.dismiss() }
        var showSystem = false
        var query = ""

        data class AppEntry(val label: String, val pkg: String, val isSystem: Boolean)

        var allApps: List<AppEntry> = emptyList()

        val pickerAdapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            var items: List<AppEntry> = emptyList()

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val rb = ItemAppPickerRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                return object : RecyclerView.ViewHolder(rb.root) {
                    val b = rb
                }.apply { itemView.tag = rb }
            }

            override fun getItemCount(): Int = items.size

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val rb = holder.itemView.tag as ItemAppPickerRowBinding
                val item = items[position]
                rb.appPickerName.text = item.label
                rb.appPickerPkg.text = item.pkg
                rb.appPickerCheckbox.isChecked = item.pkg in profilerAppFilters
                val icon = loadAppIcon(item.pkg) {
                    if (sheet.isShowing && isAdded && view != null) {
                        val pos = holder.bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
                    }
                }
                bindRowIcon(rb.appPickerIcon, icon)
                rb.root.setOnClickListener {
                    if (!profilerAppFilters.add(item.pkg)) profilerAppFilters.remove(item.pkg)
                    rb.appPickerCheckbox.isChecked = item.pkg in profilerAppFilters
                    onSelectionChanged()
                }
            }
        }

        fun applyFilter() {
            val q = query.trim()
            pickerAdapter.items = allApps.filter { app ->
                (showSystem || !app.isSystem) &&
                    (q.isEmpty() || app.label.contains(q, ignoreCase = true) || app.pkg.contains(q, ignoreCase = true))
            }
            pickerAdapter.notifyDataSetChanged()
        }

        pb.appPickerRecycler.layoutManager = LinearLayoutManager(ctx)
        pb.appPickerRecycler.adapter = pickerAdapter

        pb.appPickerSearch.doAfterTextChanged {
            query = it?.toString().orEmpty()
            applyFilter()
        }

        pb.btnToggleSystemApps.setHapticClickListener {
            showSystem = !showSystem
            val tint = if (showSystem) {
                resolveThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary, Color.GRAY)
            } else {
                resolveThemeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
            }
            pb.btnToggleSystemApps.imageTintList = ColorStateList.valueOf(tint)
            applyFilter()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val pm = ctx.packageManager
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(PackageManager.GET_META_DATA).map { ai ->
                    val isSys = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                    val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName)
                    AppEntry(label, ai.packageName, isSys)
                }.sortedBy { it.label.lowercase(Locale.getDefault()) }
            }
            if (!sheet.isShowing || !isAdded || view == null) return@launch
            allApps = loaded
            applyFilter()
        }

        sheet.show()
    }

    private fun showMemorySheet() {
        val ctx = context ?: return
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)

        val series = LiveHistory.series
        val last = if (series.size > 0) series.size - 1 else -1
        val coreMem = if (last >= 0) series.value(LiveStatsBatch.MEMORY, last) else Float.NaN

        val totalPss = memInfo.totalPss.toLong() * 1024L
        val swap = memInfo.totalSwappablePss.toLong() * 1024L
        val nativePss = memInfo.nativePss.toLong() * 1024L
        val dalvikPss = memInfo.dalvikPss.toLong() * 1024L
        val otherPss = memInfo.otherPss.toLong() * 1024L

        val dp = ctx.resources.displayMetrics.density
        val px = { v: Int -> (v * dp).toInt() }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(20), px(20), px(18))
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(ctx).apply {
            text = getString(R.string.stats_memory_title)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(null, Typeface.BOLD)
        }
        val totalTv = TextView(ctx).apply {
            text = if (!coreMem.isNaN()) Formatter.formatFileSize(ctx, coreMem.toLong()) else Formatter.formatFileSize(ctx, totalPss)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        }
        header.addView(title)
        header.addView(totalTv)
        root.addView(header)

        root.addView(MaterialDivider(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 20
            }
        })

        addSectionHeader(root, ctx, "PROCESS")
        if (!coreMem.isNaN()) addKeyValueRow(root, ctx, "Core memory", Formatter.formatFileSize(ctx, coreMem.toLong()))
        addKeyValueRow(root, ctx, "Total PSS", Formatter.formatFileSize(ctx, totalPss))
        addKeyValueRow(root, ctx, "Swappable", Formatter.formatFileSize(ctx, swap))

        addSectionHeader(root, ctx, "BREAKDOWN")
        addKeyValueRow(root, ctx, "Native heap", Formatter.formatFileSize(ctx, nativePss))
        addKeyValueRow(root, ctx, "Java/Dalvik", Formatter.formatFileSize(ctx, dalvikPss))
        addKeyValueRow(root, ctx, "Other", Formatter.formatFileSize(ctx, otherPss))

        addSectionHeader(root, ctx, "NATIVE HEAP")
        addKeyValueRow(root, ctx, "Allocated", Formatter.formatFileSize(ctx, Debug.getNativeHeapAllocatedSize()))
        addKeyValueRow(root, ctx, "Reserved", Formatter.formatFileSize(ctx, Debug.getNativeHeapSize()))

        val sheet = createExpressiveFloatingDialog(ctx, root)
        val memFooter = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, px(16), 0, 0)
        }
        memFooter.addView(
            createExpressiveActionButton(ctx, getString(android.R.string.ok), primary = true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setOnClickListener { sheet.dismiss() }
            },
        )
        root.addView(memFooter)
        sheet.show()
    }

    private fun showConnDetailsSheet(conn: SingBoxApiClient.ConnectionInfo) {
        val ctx = context ?: return
        val pkg = conn.primaryPackage
        val appLabel = if (pkg.isNotEmpty()) loadAppLabel(pkg) else ""
        val appIcon = loadAppIcon(pkg)
        val hostOnly = conn.domain.ifEmpty { conn.destination.substringBeforeLast(':') }
        val addrOnly = conn.destination.substringBeforeLast(':')
        val portOnly = conn.destination.substringAfterLast(':', "")

        val dp = ctx.resources.displayMetrics.density
        val px = { v: Int -> (v * dp).toInt() }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(20), px(20), px(18))
        }
        lateinit var sheet: android.app.Dialog

        // Header: App icon + host:port + TCP pill
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerIcon = ImageView(ctx).apply {
            val sz = (32 * resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = 20 }
        }
        bindRowIcon(headerIcon, appIcon)
        header.addView(headerIcon)
        val titleTv = TextView(ctx).apply {
            text = conn.displayTarget
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
        }
        val protoPill = TextView(ctx).apply {
            text = conn.network.uppercase(Locale.US).ifEmpty { "TCP" }
            setBackgroundResource(R.drawable.bg_pill_outline)
            setPadding(16, 4, 16, 4)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(resolveThemeColor(ctx, androidx.appcompat.R.attr.colorPrimary))
        }
        header.addView(titleTv)
        header.addView(protoPill)
        root.addView(header)

        root.addView(MaterialDivider(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 20
            }
        })

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        if (pkg.isNotEmpty()) {
            addSectionHeader(content, ctx, "APP")
            val appRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 6, 0, 10)
            }
            if (appIcon != null) {
                appRow.addView(ImageView(ctx).apply {
                    val sz = (32 * resources.displayMetrics.density).toInt()
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = 24 }
                    setImageDrawable(appIcon)
                })
            }
            val appTextCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            appTextCol.addView(TextView(ctx).apply {
                text = appLabel.ifEmpty { pkg }
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTypeface(null, Typeface.BOLD)
            })
            appTextCol.addView(TextView(ctx).apply {
                text = pkg
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(resolveThemeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant, com.google.android.material.R.attr.colorOnSurface))
            })
            appRow.addView(appTextCol)
            appRow.addView(ImageButton(ctx).apply {
                setImageResource(R.drawable.ic_baseline_manage_search_24)
                background = null
                setOnClickListener {
                    searchQuery = pkg
                    binding.statsSearch.setText(pkg)
                    renderActiveTab()
                    sheet.dismiss()
                }
            })
            content.addView(appRow)
        }

        addSectionHeader(content, ctx, "SOURCE")
        addKeyValueRow(content, ctx, "Source", conn.source)
        addKeyValueRow(content, ctx, "Inbound", conn.inbound)
        addKeyValueRow(content, ctx, "Inbound type", conn.inboundType)

        addSectionHeader(content, ctx, "DESTINATION")
        addKeyValueRow(content, ctx, "Host", hostOnly) {
            searchQuery = hostOnly
            binding.statsSearch.setText(hostOnly)
            renderActiveTab()
            sheet.dismiss()
        }
        addKeyValueRow(content, ctx, "Address", addrOnly) {
            searchQuery = addrOnly
            binding.statsSearch.setText(addrOnly)
            renderActiveTab()
            sheet.dismiss()
        }
        addKeyValueRow(content, ctx, "Port", portOnly)

        addSectionHeader(content, ctx, "NETWORK")
        addKeyValueRow(content, ctx, "Network", conn.network)
        addKeyValueRow(content, ctx, "Protocol", conn.protocol)

        addSectionHeader(content, ctx, "ROUTING")
        addKeyValueRow(content, ctx, "Rule", conn.rule.ifEmpty { "final" })
        addKeyValueRow(content, ctx, "Outbound", conn.outbound)
        addKeyValueRow(content, ctx, "Outbound type", conn.outboundType)
        if (conn.chainList.isNotEmpty()) {
            addKeyValueRow(content, ctx, "Chain", conn.chainList.joinToString(" → "))
        }

        addSectionHeader(content, ctx, "TRAFFIC")
        addKeyValueRow(content, ctx, "Upload", "${Formatter.formatFileSize(ctx, conn.uplinkTotal)} (${conn.uplinkTotal} B)")
        addKeyValueRow(content, ctx, "Download", "${Formatter.formatFileSize(ctx, conn.downlinkTotal)} (${conn.downlinkTotal} B)")

        if (conn.createdAtMs > 0L) {
            addSectionHeader(content, ctx, "TIMING")
            addKeyValueRow(content, ctx, "Started", fullTimeFmt.format(Date(conn.createdAtMs)))
        }

        addSectionHeader(content, ctx, "ID")
        addKeyValueRow(content, ctx, "ID", conn.id)

        scroll.addView(content)
        root.addView(scroll)

        sheet = createExpressiveFloatingDialog(ctx, root)
        val gapHalf = (4 * dp).toInt()
        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (14 * dp).toInt(), 0, 0)
        }
        val copyBtn = createExpressiveActionButton(ctx, getString(R.string.stats_copy_json), primary = false).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = gapHalf }
            setOnClickListener {
                val json = JSONObject().apply {
                    put("id", conn.id)
                    put("inbound", conn.inbound)
                    put("inboundType", conn.inboundType)
                    put("network", conn.network)
                    put("protocol", conn.protocol)
                    put("source", conn.source)
                    put("destination", conn.destination)
                    put("domain", conn.domain)
                    put("rule", conn.rule)
                    put("outbound", conn.outbound)
                    put("chainList", JSONArray(conn.chainList))
                    put("uplinkTotal", conn.uplinkTotal)
                    put("downlinkTotal", conn.downlinkTotal)
                    if (pkg.isNotEmpty()) put("package", pkg)
                }.toString(2)
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Connection JSON", json))
                safeSnackbar(getString(R.string.grp_copied))
            }
        }
        val closeBtn = createExpressiveActionButton(ctx, getString(R.string.stats_close_conn), primary = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = gapHalf }
            setOnClickListener {
                closeConnection(conn.id)
                sheet.dismiss()
            }
        }
        btnRow.addView(copyBtn)
        btnRow.addView(closeBtn)
        root.addView(btnRow)

        sheet.show()
    }

    private fun closeConnection(id: String) {
        val client = apiClient ?: return
        runOnDefaultDispatcher {
            val ok = client.closeConnection(id)
            onMainDispatcher {
                if (ok) safeSnackbar(getString(R.string.stats_conn_closed))
            }
        }
    }

    private fun closeAllConnections() {
        val client = apiClient ?: return
        runOnDefaultDispatcher {
            val ok = client.closeAllConnections()
            onMainDispatcher {
                if (ok) {
                    latestConns = emptyList()
                    renderActiveTab()
                    safeSnackbar(getString(R.string.stats_conns_closed_all))
                }
            }
        }
    }

    private fun loadAppIcon(pkg: String, onLoaded: (() -> Unit)? = null): Drawable? {
        if (pkg.isEmpty()) return null
        iconCache.get(pkg)?.let { return it }
        if (pkg in iconMissing || !pendingIcons.add(pkg)) return null
        val pm = context?.applicationContext?.packageManager ?: run {
            pendingIcons.remove(pkg)
            return null
        }
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val icon = runCatching { pm.getApplicationIcon(pkg) }.getOrNull()
            pendingIcons.remove(pkg)
            if (icon != null) {
                iconCache.put(pkg, icon)
                if (onLoaded != null) {
                    withContext(Dispatchers.Main) { onLoaded() }
                } else {
                    scheduleRender()
                }
            } else {
                if (iconMissing.size > MAX_MISSING_ICONS) iconMissing.clear()
                iconMissing.add(pkg)
            }
        }
        return null
    }

    private fun loadAppLabel(pkg: String): String {
        if (pkg.isEmpty()) return ""
        labelCache.get(pkg)?.let { return it }
        val pm = context?.packageManager ?: return pkg
        val label = runCatching {
            val ai = pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            pm.getApplicationLabel(ai).toString()
        }.getOrElse {
            runCatching {
                @Suppress("DEPRECATION")
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
        }
        labelCache.put(pkg, label)
        return label
    }

    private fun fmtShort(bytes: Long): String {
        val ctx = context ?: return "$bytes B"
        return Formatter.formatShortFileSize(ctx, bytes)
    }

    private class StatRowAdapter(
        private val onClick: (StatRow) -> Unit,
        private val onCloseClick: (String) -> Unit,
    ) : ListAdapter<StatRow, StatRowAdapter.Holder>(DIFF) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemStatRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(binding, onClick, onCloseClick)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(getItem(position))
        }

        class Holder(
            private val binding: ItemStatRowBinding,
            private val onClick: (StatRow) -> Unit,
            private val onCloseClick: (String) -> Unit,
        ) : RecyclerView.ViewHolder(binding.root) {

            fun bind(row: StatRow) {
                binding.root.alpha = if (row.dimmed) 0.48f else 1.0f
                binding.statRowTitle.text = row.title
                binding.statRowSubtitle.text = row.subtitle
                binding.statRowBadge.text = row.badge
                binding.statRowProgress.isVisible = false

                if (row.timeText.isNotEmpty()) {
                    binding.statRowTime.isVisible = true
                    binding.statRowTime.text = row.timeText
                } else {
                    binding.statRowTime.isVisible = false
                }

                bindRowIcon(binding.statRowIcon, row.icon)

                if (row.proto.isNotEmpty()) {
                    binding.statRowProto.isVisible = true
                    binding.statRowProto.text = row.proto
                } else {
                    binding.statRowProto.isVisible = false
                }

                if (row.pkgName.isNotEmpty()) {
                    binding.statRowPkg.isVisible = true
                    binding.statRowPkg.text = row.pkgName
                } else {
                    binding.statRowPkg.isVisible = false
                }

                if (row.closeConnId != null) {
                    binding.statRowClose.isVisible = true
                    binding.statRowClose.setHapticClickListener { onCloseClick(row.closeConnId) }
                } else {
                    binding.statRowClose.isVisible = false
                }

                binding.root.setHapticClickListener { onClick(row) }
            }
        }

        companion object {
            private val DIFF = object : DiffUtil.ItemCallback<StatRow>() {
                override fun areItemsTheSame(oldItem: StatRow, newItem: StatRow): Boolean = oldItem.id == newItem.id
                override fun areContentsTheSame(oldItem: StatRow, newItem: StatRow): Boolean = oldItem == newItem
            }
        }
    }
}
