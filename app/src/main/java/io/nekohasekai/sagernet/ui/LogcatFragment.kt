package io.nekohasekai.sagernet.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.google.android.material.tabs.TabLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.adblock.AdBlockController
import io.nekohasekai.sagernet.adblock.AdBlockDatabase
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.ItemUnifiedLogEntryBinding
import io.nekohasekai.sagernet.databinding.LayoutLogcatBinding
import io.nekohasekai.sagernet.hotspotshare.HotspotShareLogger
import io.nekohasekai.sagernet.hotspotshare.ShizukuBackend
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.safeSnackbar
import io.nekohasekai.sagernet.ui.settings.CoreSettingsFragment
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.matsuri.nb4a.utils.AppLog
import moe.matsuri.nb4a.utils.CoreLog
import moe.matsuri.nb4a.utils.CrashReports
import moe.matsuri.nb4a.utils.LogExport
import moe.matsuri.nb4a.utils.SendLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.regex.PatternSyntaxException

/**
 * Unified Material 3 Expressive Log & Diagnostics center modeled after LxBox's DebugScreen:
 * - Permanent tabs: Log (All / sing-box / Xray / App), DNS (AdBlock), Share (Shizuku/Root/Proxy), Crashes.
 * - Level FilterChips, live text/regex search with match highlights, previous-session tags, and quick dump share.
 */
class LogcatFragment : ToolbarFragment(R.layout.layout_logcat),
    Toolbar.OnMenuItemClickListener {

    companion object {
        private var hideDestinations = false
        private const val POLL_MS = 1000L
        private const val SEARCH_DEBOUNCE_MS = 150L
        private const val MAX_LINE_HITS = 64

        private const val TAB_LOG = 0
        private const val TAB_DNS = 1
        private const val TAB_SHARE = 2
        private const val TAB_CRASHES = 3
        private const val TAB_SETTINGS = 4

        private const val COLOR_DEBUG = 0xFF8E8E93.toInt()
        private const val COLOR_INFO = 0xFF3B82F6.toInt()
        private const val COLOR_WARNING = 0xFFF59E0B.toInt()
        private const val COLOR_ERROR = 0xFFEF4444.toInt()
        private const val COLOR_ALLOWED = 0xFF10B981.toInt()

        internal fun defaultLevelsForLogLevel(logLevel: String, verbose: Boolean): Set<AppLog.Level> {
            if (verbose) return AppLog.Level.entries.toSet()
            return when (logLevel.trim().lowercase(Locale.US)) {
                "trace", "debug" -> setOf(AppLog.Level.DEBUG, AppLog.Level.INFO, AppLog.Level.WARNING, AppLog.Level.ERROR)
                "info" -> setOf(AppLog.Level.INFO, AppLog.Level.WARNING, AppLog.Level.ERROR)
                else -> setOf(AppLog.Level.WARNING, AppLog.Level.ERROR)
            }
        }
    }

    private enum class LogSourceFilter { ALL, SINGBOX, XRAY, APP }
    private enum class DnsVerdictFilter { ALL, BLOCKED, ALLOWED }

    private data class DisplayRow(
        val id: String,
        val message: String,
        val meta: String,
        val dotColor: Int,
        val italic: Boolean = false,
        val crashReport: CrashReports.Report? = null,
    )

    private lateinit var binding: LayoutLogcatBinding
    private lateinit var adapter: UnifiedLogAdapter

    private var activeTab = TAB_LOG
    private var logSourceFilter = LogSourceFilter.ALL
    private var dnsVerdictFilter = DnsVerdictFilter.ALL
    private var shareSourceFilter = HotspotShareLogger.LogSource.ALL
    private val selectedLevels = mutableSetOf(
        AppLog.Level.WARNING,
        AppLog.Level.ERROR,
    )

    private var follow = true
    private var searchQuery = ""
    private var searchRegex: Regex? = null
    private var caseSensitive = false
    private var regexMode = false
    private var searchTextColors: ColorStateList? = null
    private var hitBackground = 0
    private var hitForeground = 0
    private val applySearchRunnable = Runnable { compileSearchAndRefresh() }

    private var currentRows: List<DisplayRow> = emptyList()
    private var lastLogStamp = Long.MIN_VALUE
    private var refreshJob: Job? = null
    private var syncingSettings = false
    private var syncingChips = false

    private val saveLogs = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val context = requireContext().applicationContext
        val redact = DataStore.logExportRedact
        val destinations = hideDestinations
        runOnDefaultDispatcher {
            val error = try {
                val file = LogExport.build(context, redact, destinations)
                try {
                    context.contentResolver.openOutputStream(uri)!!.use { out ->
                        file.inputStream().use { it.copyTo(out) }
                    }
                } finally {
                    file.delete()
                }
                null
            } catch (e: Exception) {
                Logs.w(e)
                e.readableMessage
            }
            onMainDispatcher {
                safeSnackbar(
                    if (error == null) context.getString(R.string.log_saved)
                    else context.getString(R.string.log_export_failed, error),
                )
            }
        }
    }

    @SuppressLint("RestrictedApi")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding = LayoutLogcatBinding.bind(view)
        toolbar?.setTitle(R.string.menu_log)
        toolbar?.inflateMenu(R.menu.logcat_menu)
        toolbar?.stylePillActions()
        toolbar?.menu?.findItem(R.id.action_log_more)?.let { more ->
            more.actionView?.setHapticClickListener { anchor ->
                more.subMenu?.let { showLogOverflow(anchor, it) }
            }
        }
        toolbar?.setOnMenuItemClickListener(this)
        toolbar?.menu?.findItem(R.id.action_hide_sensitive)?.isChecked = DataStore.logExportRedact
        toolbar?.menu?.findItem(R.id.action_hide_destinations)?.isChecked = hideDestinations

        searchTextColors = binding.logSearch.textColors
        val ctx = requireContext()
        hitBackground = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorPrimaryContainer, COLOR_INFO)
        hitForeground = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOnPrimaryContainer, 0xFF000000.toInt())

        adapter = UnifiedLogAdapter { row ->
            val crash = row.crashReport
            if (crash != null) {
                showCrashReportDialog(crash)
            } else {
                copyTextToClipboard(row.message)
                safeSnackbar(getString(R.string.grp_copied))
            }
        }

        binding.logRecycler.layoutManager = LinearLayoutManager(ctx)
        binding.logRecycler.itemAnimator = null
        binding.logRecycler.adapter = adapter
        binding.logRecycler.applyListInsets()

        setupTabs()
        setupControls()
        setupSettingsPanel()

        AppLog.markErrorsSeen()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppLog.markErrorsSeen()
                refreshNow()
                while (isActive) {
                    delay(POLL_MS)
                    if (follow && activeTab != TAB_CRASHES && activeTab != TAB_SETTINGS) {
                        refreshNow(force = false)
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        binding.logSearch.removeCallbacks(applySearchRunnable)
        AppLog.markErrorsSeen()
        super.onDestroyView()
    }

    private fun setupTabs() {
        binding.logTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val previous = activeTab
                activeTab = tab.position
                updateControlsForTab()
                refreshNow()
                if (isResumed) binding.logContent.switchSection(tab.view, previous, activeTab)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) {
                binding.logRecycler.scrollToPosition(0)
            }
        })
    }

    private fun setupControls() {
        fun filterSelected(group: View) {
            if (isResumed && group.isShown) HapticHelper.perform(context, group, HapticHelper.HapticKind.SELECTION)
        }
        binding.logSourceGroup.addOnButtonCheckedListener { group, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            filterSelected(group)
            logSourceFilter = when (checkedId) {
                R.id.btn_source_singbox -> LogSourceFilter.SINGBOX
                R.id.btn_source_xray -> LogSourceFilter.XRAY
                R.id.btn_source_app -> LogSourceFilter.APP
                else -> LogSourceFilter.ALL
            }
            refreshNow()
        }

        binding.dnsVerdictGroup.addOnButtonCheckedListener { group, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            filterSelected(group)
            dnsVerdictFilter = when (checkedId) {
                R.id.btn_dns_blocked -> DnsVerdictFilter.BLOCKED
                R.id.btn_dns_allowed -> DnsVerdictFilter.ALLOWED
                else -> DnsVerdictFilter.ALL
            }
            refreshNow()
        }

        binding.shareSourceGroup.addOnButtonCheckedListener { group, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            filterSelected(group)
            shareSourceFilter = when (checkedId) {
                R.id.btn_share_shizuku -> HotspotShareLogger.LogSource.SHIZUKU
                R.id.btn_share_root -> HotspotShareLogger.LogSource.ROOT
                R.id.btn_share_proxy -> HotspotShareLogger.LogSource.PROXY
                else -> HotspotShareLogger.LogSource.ALL
            }
            refreshNow()
        }

        fun bindLevelChip(chipId: Int, level: AppLog.Level) {
            binding.logLevelChips.findViewById<com.google.android.material.chip.Chip>(chipId)
                .setOnCheckedChangeListener { chip, checked ->
                    if (syncingChips) return@setOnCheckedChangeListener
                    if (isResumed) HapticHelper.switchChanged(chip, checked)
                    if (checked) selectedLevels.add(level) else selectedLevels.remove(level)
                    refreshNow()
                }
        }
        bindLevelChip(R.id.chip_level_debug, AppLog.Level.DEBUG)
        bindLevelChip(R.id.chip_level_info, AppLog.Level.INFO)
        bindLevelChip(R.id.chip_level_warning, AppLog.Level.WARNING)
        bindLevelChip(R.id.chip_level_error, AppLog.Level.ERROR)
        syncLevelChipsFromSettings()

        binding.logSearch.doAfterTextChanged {
            binding.logSearch.removeCallbacks(applySearchRunnable)
            binding.logSearch.postDelayed(applySearchRunnable, SEARCH_DEBOUNCE_MS)
        }

        binding.logSearchOptions.addOnButtonCheckedListener { _, checkedId, isChecked ->
            when (checkedId) {
                R.id.log_search_case -> caseSensitive = isChecked
                R.id.log_search_regex -> regexMode = isChecked
            }
            compileSearchAndRefresh()
        }

        binding.logFollowFab.setOnClickListener {
            if (activeTab == TAB_CRASHES) {
                HapticHelper.perform(context, it)
                refreshNow()
            } else {
                follow = !follow
                HapticHelper.switchChanged(it, follow)
                updateFabIcon()
                if (follow) {
                    refreshNow()
                    binding.logRecycler.scrollToPosition(0)
                }
            }
        }

        updateControlsForTab()
        updateFabIcon()
    }

    private fun updateControlsForTab() {
        val isSettings = activeTab == TAB_SETTINGS
        binding.logSourceGroup.isVisible = activeTab == TAB_LOG
        binding.dnsVerdictGroup.isVisible = activeTab == TAB_DNS
        binding.shareSourceGroup.isVisible = activeTab == TAB_SHARE
        binding.logLevelChips.isVisible = activeTab == TAB_LOG || activeTab == TAB_SHARE
        binding.logFilterBar.isVisible = activeTab != TAB_CRASHES && !isSettings
        binding.logSearchOptions.isVisible = activeTab == TAB_LOG
        binding.logControlsContainer.isVisible = activeTab != TAB_CRASHES && !isSettings
        binding.logRecycler.isVisible = !isSettings
        binding.logSettingsPanel.root.isVisible = isSettings
        if (isSettings) {
            binding.logEmptyState.isVisible = false
            syncSettingsPanel()
        }
        updateFabIcon()
    }

    private fun updateFabIcon() {
        binding.logFollowFab.isVisible = activeTab != TAB_SETTINGS
        if (activeTab == TAB_CRASHES) {
            binding.logFollowFab.setImageResource(R.drawable.ic_baseline_refresh_24)
            binding.logFollowFab.contentDescription = getString(R.string.group_update)
        } else if (follow) {
            binding.logFollowFab.setImageResource(R.drawable.ic_baseline_pause_24)
            binding.logFollowFab.contentDescription = getString(R.string.log_pause_follow)
        } else {
            binding.logFollowFab.setImageResource(R.drawable.ic_baseline_play_arrow_24)
            binding.logFollowFab.contentDescription = getString(R.string.log_resume_follow)
        }
    }

    private fun setupSettingsPanel() {
        val panel = binding.logSettingsPanel
        panel.switchForwardCoreLogs.setOnCheckedChangeListener { _, checked ->
            if (syncingSettings) return@setOnCheckedChangeListener
            DataStore.forwardCoreLogs = checked
            CoreLog.refreshSettings()
            panel.switchCoreLogsVerbose.isEnabled = checked
        }
        panel.switchCoreLogsVerbose.setOnCheckedChangeListener { _, checked ->
            if (syncingSettings) return@setOnCheckedChangeListener
            DataStore.coreLogsVerbose = checked
            CoreLog.refreshSettings()
            syncLevelChipsFromSettings()
        }
        panel.switchDnsLogging.setOnCheckedChangeListener { _, checked ->
            if (syncingSettings) return@setOnCheckedChangeListener
            AdBlockController.setLoggingEnabled(checked)
        }
        val openLogLevelPicker = View.OnClickListener {
            val ctx = context ?: return@OnClickListener
            val levels = io.nekohasekai.sagernet.database.SettingsRegistry.LOG_LEVELS
            val currentIdx = levels.indexOf(DataStore.logLevel).coerceAtLeast(0)
            val options = levels.map { lvl ->
                val dotAttr = when (lvl) {
                    "trace", "debug" -> com.google.android.material.R.attr.colorOutline
                    "info" -> androidx.appcompat.R.attr.colorPrimary
                    "warn" -> com.google.android.material.R.attr.colorTertiary
                    "error", "fatal", "panic" -> androidx.appcompat.R.attr.colorError
                    else -> com.google.android.material.R.attr.colorOnSurfaceVariant
                }
                val descRes = when (lvl) {
                    "trace" -> R.string.log_level_desc_trace
                    "debug" -> R.string.log_level_desc_debug
                    "info" -> R.string.log_level_desc_info
                    "warn" -> R.string.log_level_desc_warn
                    "error" -> R.string.log_level_desc_error
                    "fatal" -> R.string.log_level_desc_fatal
                    "panic" -> R.string.log_level_desc_panic
                    else -> R.string.log_level_desc_info
                }
                ExpressiveChoiceOption(
                    label = lvl,
                    description = getString(descRes),
                    badgeColorAttr = dotAttr,
                )
            }
            showExpressiveChoiceSheet(
                context = ctx,
                title = getString(R.string.log_level),
                subtitle = getString(R.string.log_level_subtitle),
                options = options,
                selectedIndex = currentIdx,
            ) { which ->
                val chosen = levels[which]
                DataStore.logLevel = chosen
                DataStore.xrayLogLevel = when (chosen) {
                    "trace", "debug" -> "debug"
                    "info" -> "info"
                    "warn" -> "warning"
                    "error" -> "error"
                    "fatal", "panic" -> "none"
                    else -> "warning"
                }
                CoreLog.refreshSettings()
                syncLevelChipsFromSettings()
                syncSettingsPanel()
            }
        }
        panel.rowLogLevel.setOnClickListener(openLogLevelPicker)
        panel.btnChangeLogLevel.setOnClickListener(openLogLevelPicker)

        panel.switchHideSensitive.setOnCheckedChangeListener { _, checked ->
            if (syncingSettings) return@setOnCheckedChangeListener
            DataStore.logExportRedact = checked
            toolbar?.menu?.findItem(R.id.action_hide_sensitive)?.isChecked = checked
        }
        panel.switchHideDestinations.setOnCheckedChangeListener { _, checked ->
            if (syncingSettings) return@setOnCheckedChangeListener
            hideDestinations = checked
            toolbar?.menu?.findItem(R.id.action_hide_destinations)?.isChecked = checked
        }
        panel.btnSettingsShareDump.setHapticClickListener { shareDiagnosticDump() }
        panel.btnSettingsSaveDump.setHapticClickListener { saveLogs.launch(LogExport.fileName()) }
        panel.btnSettingsClearAll.setHapticClickListener {
            val ctx = requireContext().applicationContext
            runOnDefaultDispatcher {
                CoreLog.clear()
                runCatching { AdBlockDatabase.getInstance(ctx).dnsLogDao().clearAll() }
                HotspotShareLogger.clearAll()
                CrashReports.clearAll()
                onMainDispatcher {
                    safeSnackbar(getString(R.string.log_settings_cleared_all))
                    refreshNow()
                }
            }
        }
        panel.switchDebugApi.setOnCheckedChangeListener { _, checked ->
            if (syncingSettings) return@setOnCheckedChangeListener
            DataStore.debugApiEnabled = checked
            runOnDefaultDispatcher {
                moe.matsuri.nb4a.utils.DebugApiServer.syncFromSettings()
                onMainDispatcher { if (isAdded && view != null) syncSettingsPanel() }
            }
        }
        panel.btnCopyDebugCurl.setOnClickListener {
            val port = DataStore.debugApiPort
            val token = DataStore.debugApiToken
            val cmd = "adb forward tcp:$port tcp:$port && curl -H \"Authorization: Bearer $token\" http://127.0.0.1:$port/logs"
            copyTextToClipboard(cmd)
            safeSnackbar(getString(R.string.grp_copied))
        }
        panel.btnRegenDebugToken.setOnClickListener {
            DataStore.debugApiToken = java.util.UUID.randomUUID().toString().replace("-", "")
            runOnDefaultDispatcher {
                moe.matsuri.nb4a.utils.DebugApiServer.syncFromSettings()
                onMainDispatcher {
                    syncSettingsPanel()
                    safeSnackbar(getString(R.string.debug_api_token_regenerated))
                }
            }
        }
        panel.btnOpenCoreSettings.setHapticClickListener {
            (activity as? MainActivity)?.openSettingsScreen(
                CoreSettingsFragment::class.java.name,
                getString(R.string.settings_core),
            )
        }
    }

    private fun syncLevelChipsFromSettings() {
        val levels = defaultLevelsForLogLevel(DataStore.logLevel, DataStore.coreLogsVerbose)
        selectedLevels.clear()
        selectedLevels.addAll(levels)
        syncingChips = true
        try {
            binding.chipLevelDebug.isChecked = AppLog.Level.DEBUG in levels
            binding.chipLevelInfo.isChecked = AppLog.Level.INFO in levels
            binding.chipLevelWarning.isChecked = AppLog.Level.WARNING in levels
            binding.chipLevelError.isChecked = AppLog.Level.ERROR in levels
        } finally {
            syncingChips = false
        }
    }

    private fun syncSettingsPanel() {
        syncingSettings = true
        try {
            val panel = binding.logSettingsPanel
            panel.switchForwardCoreLogs.isChecked = DataStore.forwardCoreLogs
            panel.switchCoreLogsVerbose.isEnabled = DataStore.forwardCoreLogs
            panel.switchCoreLogsVerbose.isChecked = DataStore.coreLogsVerbose
            panel.switchDnsLogging.isChecked = AdBlockController.isLoggingEnabled()
            panel.textCurrentLogLevel.text = DataStore.logLevel
            panel.switchHideSensitive.isChecked = DataStore.logExportRedact
            panel.switchHideDestinations.isChecked = hideDestinations
            val apiEnabled = DataStore.debugApiEnabled
            panel.switchDebugApi.isChecked = apiEnabled
            panel.textDebugApiStatus.text = if (apiEnabled) {
                getString(R.string.log_settings_api_running, DataStore.debugApiPort)
            } else {
                getString(R.string.log_settings_api_stopped)
            }
        } finally {
            syncingSettings = false
        }
    }

    private fun shareDiagnosticDump() {
        val context = requireContext().applicationContext
        val redact = DataStore.logExportRedact
        val destinations = hideDestinations
        runOnDefaultDispatcher {
            val result = runCatching { LogExport.build(context, redact, destinations) }
            onMainDispatcher {
                result.onSuccess { file ->
                    if (isAdded) SendLog.share(requireContext(), file, file.name)
                }.onFailure { e ->
                    Logs.w(e)
                    safeSnackbar(getString(R.string.log_export_failed, e.readableMessage))
                }
            }
        }
    }

    private fun compileSearchAndRefresh() {
        val raw = binding.logSearch.text?.toString().orEmpty()
        searchQuery = raw.trim()
        if (regexMode && searchQuery.isNotEmpty()) {
            try {
                val opts = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                searchRegex = Regex(searchQuery, opts)
                searchTextColors?.let { binding.logSearch.setTextColor(it) }
            } catch (_: PatternSyntaxException) {
                searchRegex = null
                binding.logSearch.setTextColor(COLOR_ERROR)
            }
        } else {
            searchRegex = null
            searchTextColors?.let { binding.logSearch.setTextColor(it) }
        }
        refreshNow()
    }

    private fun logStamp(srcFilter: LogSourceFilter): Long {
        val sources = when (srcFilter) {
            LogSourceFilter.ALL -> AppLog.Source.entries
            LogSourceFilter.SINGBOX -> listOf(AppLog.Source.SINGBOX)
            LogSourceFilter.XRAY -> listOf(AppLog.Source.XRAY)
            LogSourceFilter.APP -> listOf(AppLog.Source.APP)
        }
        var stamp = 17L
        for (source in sources) {
            val file = AppLog.fileFor(source)
            val persist = AppLog.persistFileFor(source)
            stamp = stamp * 31L + file.length()
            stamp = stamp * 31L + file.lastModified()
            stamp = stamp * 31L + persist.length()
            stamp = stamp * 31L + persist.lastModified()
        }
        return stamp
    }

    private fun refreshNow(force: Boolean = true) {
        val ctx = context?.applicationContext ?: return
        val tab = activeTab
        refreshJob?.cancel()
        if (tab == TAB_SETTINGS) {
            syncSettingsPanel()
            return
        }
        val srcFilter = logSourceFilter
        val dnsFilter = dnsVerdictFilter
        val shareFilter = shareSourceFilter
        val levels = selectedLevels.toSet()
        val q = searchQuery
        val regex = searchRegex
        val sensitive = caseSensitive

        refreshJob = viewLifecycleOwner.lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                when (tab) {
                    TAB_LOG -> {
                        val stamp = logStamp(srcFilter)
                        if (!force && stamp == lastLogStamp) return@withContext null
                        lastLogStamp = stamp
                        loadLogRows(srcFilter, levels, q, regex, sensitive)
                    }
                    TAB_DNS -> loadDnsRows(ctx, dnsFilter, q)
                    TAB_SHARE -> loadShareRows(shareFilter, levels, q)
                    TAB_CRASHES -> loadCrashRows()
                    else -> emptyList()
                }
            } ?: return@launch
            if (!isAdded || view == null || tab != activeTab) return@launch
            val searchChanged = adapter.submitSearch(q, regex, sensitive, hitBackground, hitForeground)
            if (rows != currentRows) {
                val lm = binding.logRecycler.layoutManager as? LinearLayoutManager
                val nearTop = (lm?.findFirstVisibleItemPosition() ?: 0) <= 2
                currentRows = rows
                adapter.submitList(rows) {
                    if (isAdded && view != null && follow && nearTop) {
                        binding.logRecycler.scrollToPosition(0)
                    }
                }
            } else if (searchChanged) {
                adapter.notifyDataSetChanged()
            }
            binding.logMatchCount.text = rows.size.toString()
            updateEmptyState(tab, rows.isEmpty(), q)
        }
    }

    private fun loadLogRows(
        srcFilter: LogSourceFilter,
        levels: Set<AppLog.Level>,
        query: String,
        regex: Regex?,
        caseSensitive: Boolean,
    ): List<DisplayRow> {
        val sources = when (srcFilter) {
            LogSourceFilter.ALL -> AppLog.Source.entries.toSet()
            LogSourceFilter.SINGBOX -> setOf(AppLog.Source.SINGBOX)
            LogSourceFilter.XRAY -> setOf(AppLog.Source.XRAY)
            LogSourceFilter.APP -> setOf(AppLog.Source.APP)
        }
        val entries = AppLog.readEntries(
            sources = sources,
            levels = levels,
            query = if (regex == null && !caseSensitive) query else "",
            regex = regex,
            includePreviousSession = true,
            newestFirst = true,
            limit = 1500,
        )
        val prevSuffix = " · " + getString(R.string.log_prev_session_tag)
        val seenCounts = HashMap<String, Int>(entries.size)
        return entries.mapNotNull { e ->
            if (regex == null && caseSensitive && query.isNotEmpty() && !e.message.contains(query, ignoreCase = false)) {
                return@mapNotNull null
            }
            val meta = buildString {
                if (e.timestampText.isNotEmpty()) append(e.timestampText).append(" · ")
                append(e.level.id)
                append(" · ")
                append(e.source.label)
                if (e.fromPreviousSession) append(prevSuffix)
            }
            val baseKey = "${e.source.id}_${e.timestampText}_${e.level.id}_${e.fromPreviousSession}_${e.message.hashCode()}"
            val occ = (seenCounts[baseKey] ?: 0) + 1
            seenCounts[baseKey] = occ
            DisplayRow(
                id = "log_${baseKey}_$occ",
                message = e.message,
                meta = meta,
                dotColor = levelColor(e.level),
                italic = e.fromPreviousSession,
            )
        }
    }

    private fun loadDnsRows(ctx: Context, filter: DnsVerdictFilter, query: String): List<DisplayRow> {
        val entries = runCatching { AdBlockDatabase.getInstance(ctx).dnsLogDao().getRecent(500) }.getOrDefault(emptyList())
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return entries.mapNotNull { item ->
            if (filter == DnsVerdictFilter.BLOCKED && !item.blocked) return@mapNotNull null
            if (filter == DnsVerdictFilter.ALLOWED && item.blocked) return@mapNotNull null
            if (query.isNotEmpty() && !item.domain.contains(query, ignoreCase = true) && !item.blockReason.contains(query, ignoreCase = true)) {
                return@mapNotNull null
            }
            val status = if (item.blocked) getString(R.string.log_dns_blocked) else getString(R.string.log_dns_allowed)
            val reason = item.blockReason.takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
            val meta = "${fmt.format(Date(item.timestampMs))} · $status$reason"
            DisplayRow(
                id = "dns_${item.id}",
                message = item.domain,
                meta = meta,
                dotColor = if (item.blocked) COLOR_ERROR else COLOR_ALLOWED,
            )
        }
    }

    private fun loadShareRows(
        sourceFilter: HotspotShareLogger.LogSource,
        levels: Set<AppLog.Level>,
        query: String,
    ): List<DisplayRow> {
        val raw = runCatching { HotspotShareLogger.readMergedLogs(ShizukuBackend.fetchServiceLogs()) }.getOrDefault("")
        if (raw.isBlank()) return emptyList()
        val levelFilter = when {
            levels.size == 1 && AppLog.Level.ERROR in levels -> HotspotShareLogger.LogLevelFilter.ERROR_ONLY
            AppLog.Level.INFO !in levels && AppLog.Level.DEBUG !in levels -> HotspotShareLogger.LogLevelFilter.WARN_PLUS
            else -> HotspotShareLogger.LogLevelFilter.ALL
        }
        val filtered = HotspotShareLogger.filterAndSortLogs(
            rawLogs = raw,
            source = sourceFilter,
            levelFilter = levelFilter,
            newestFirst = true,
        )
        val seenShare = HashMap<Int, Int>()
        return filtered.lineSequence().mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            if (query.isNotEmpty() && !line.contains(query, ignoreCase = true)) return@mapNotNull null
            val parsed = HotspotShareLogger.parseLogLine(line)
            val lvl = when (parsed?.level) {
                "ERROR" -> AppLog.Level.ERROR
                "WARN" -> AppLog.Level.WARNING
                "DEBUG" -> AppLog.Level.DEBUG
                else -> AppLog.Level.INFO
            }
            if (lvl !in levels) return@mapNotNull null
            val msg = parsed?.message ?: line
            val meta = if (parsed != null) {
                "${parsed.fullTimestamp} · ${parsed.level.lowercase(Locale.US)} · ${parsed.tag}"
            } else {
                "share"
            }
            val h = line.hashCode()
            val occ = (seenShare[h] ?: 0) + 1
            seenShare[h] = occ
            DisplayRow(
                id = "share_${h}_$occ",
                message = msg,
                meta = meta,
                dotColor = levelColor(lvl),
            )
        }.toList()
    }

    private fun loadCrashRows(): List<DisplayRow> {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return CrashReports.list().map { report ->
            val kb = String.format(Locale.US, "%.1f KB", report.sizeBytes / 1024.0)
            val title = report.summary.ifEmpty { report.name }
            DisplayRow(
                id = "crash_${report.name}",
                message = title,
                meta = "${fmt.format(Date(report.timestampMs))} · $kb · ${report.name}",
                dotColor = COLOR_ERROR,
                crashReport = report,
            )
        }
    }

    private fun updateEmptyState(tab: Int, empty: Boolean, query: String) {
        binding.logEmptyState.isVisible = empty
        if (!empty) return
        if (tab == TAB_CRASHES) {
            binding.logEmptyIcon.setImageResource(R.drawable.ic_baseline_check_circle_24)
            binding.logEmptyTitle.setText(R.string.log_empty_crashes_title)
            binding.logEmptySubtitle.setText(R.string.log_empty_crashes_desc)
            binding.logEmptySubtitle.isVisible = true
        } else if (tab == TAB_DNS && query.isEmpty() && !AdBlockController.isLoggingEnabled()) {
            binding.logEmptyIcon.setImageResource(R.drawable.ic_ui_terminal)
            binding.logEmptyTitle.setText(R.string.log_empty_dns_disabled_title)
            binding.logEmptySubtitle.setText(R.string.log_empty_dns_disabled_desc)
            binding.logEmptySubtitle.isVisible = true
        } else {
            binding.logEmptyIcon.setImageResource(R.drawable.ic_ui_terminal)
            binding.logEmptyTitle.text = if (query.isNotEmpty()) {
                getString(R.string.log_empty_matches, query)
            } else {
                getString(R.string.log_empty_events)
            }
            binding.logEmptySubtitle.isVisible = false
        }
    }

    private fun showCrashReportDialog(report: CrashReports.Report) {
        val ctx = context ?: return
        val content = runCatching { report.file.readText(Charsets.UTF_8) }.getOrDefault("")
        showExpressiveInfoSheet(
            context = ctx,
            title = report.name,
            body = content,
            monospaceBody = true,
            actions = listOf(
                ExpressiveSheetAction(label = getString(android.R.string.cancel), primary = false),
                ExpressiveSheetAction(label = getString(R.string.action_copy), primary = false) {
                    copyTextToClipboard(content)
                    safeSnackbar(getString(R.string.grp_copied))
                },
                ExpressiveSheetAction(label = getString(R.string.log_share), primary = true) {
                    SendLog.share(ctx, report.file, report.name)
                },
            ),
        )
    }

    private fun levelColor(level: AppLog.Level): Int = when (level) {
        AppLog.Level.DEBUG -> COLOR_DEBUG
        AppLog.Level.INFO -> COLOR_INFO
        AppLog.Level.WARNING -> COLOR_WARNING
        AppLog.Level.ERROR -> COLOR_ERROR
    }

    private fun copyTextToClipboard(text: String) {
        val cm = context?.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Logs", text))
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_refresh -> refreshNow()

            R.id.action_share_logs -> shareDiagnosticDump()

            R.id.action_copy_logs -> {
                val rows = currentRows
                val text = rows.joinToString("\n") { "[${it.meta}] ${it.message}" }
                copyTextToClipboard(text)
                safeSnackbar(getString(R.string.log_copied_count, rows.size))
            }

            R.id.action_clear_logcat -> {
                val tab = activeTab
                val ctx = requireContext().applicationContext
                runOnDefaultDispatcher {
                    when (tab) {
                        TAB_LOG -> CoreLog.clear()
                        TAB_DNS -> runCatching { AdBlockDatabase.getInstance(ctx).dnsLogDao().clearAll() }
                        TAB_SHARE -> HotspotShareLogger.clearAll()
                        TAB_CRASHES -> CrashReports.clearAll()
                    }
                    onMainDispatcher { refreshNow() }
                }
            }

            R.id.action_save_logs -> saveLogs.launch(LogExport.fileName())

            R.id.action_diagnostics_settings -> {
                (activity as? MainActivity)?.openSettingsScreen(
                    CoreSettingsFragment::class.java.name,
                    getString(R.string.settings_core),
                )
            }

            R.id.action_hide_sensitive -> {
                val next = !item.isChecked
                item.isChecked = next
                DataStore.logExportRedact = next
                if (activeTab == TAB_SETTINGS) syncSettingsPanel()
            }

            R.id.action_hide_destinations -> {
                val next = !item.isChecked
                item.isChecked = next
                hideDestinations = next
                if (activeTab == TAB_SETTINGS) syncSettingsPanel()
            }

            else -> return false
        }
        return true
    }

    private fun showLogOverflow(anchor: View, menu: Menu) {
        if (!anchor.isAttachedToWindow) return
        val items = (0 until menu.size()).map { menu.getItem(it) }.filter { it.isVisible }
        val choices = items.map { item ->
            AtlasChoice(
                name = item.title ?: "",
                destructive = item.itemId == R.id.action_clear_logcat,
                divider = item.itemId == R.id.action_hide_sensitive,
                menuItem = item,
            )
        }
        anchor.atlasOverflow(choices) { index ->
            val item = items[index]
            onMenuItemClick(item)
            if (item.isCheckable) {
                showLogOverflow(anchor, menu)
            }
        }
    }

    private class UnifiedLogAdapter(
        private val onClick: (DisplayRow) -> Unit,
    ) : ListAdapter<DisplayRow, UnifiedLogAdapter.Holder>(DIFF) {

        private var query: String = ""
        private var regex: Regex? = null
        private var caseSensitive: Boolean = false
        private var hitBg: Int = 0
        private var hitFg: Int = 0

        fun submitSearch(q: String, r: Regex?, sensitive: Boolean, bg: Int, fg: Int): Boolean {
            val changed = query != q || regex?.pattern != r?.pattern || caseSensitive != sensitive
            query = q
            regex = r
            caseSensitive = sensitive
            hitBg = bg
            hitFg = fg
            return changed
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemUnifiedLogEntryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(binding, onClick)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(getItem(position), query, regex, caseSensitive, hitBg, hitFg)
        }

        class Holder(
            private val binding: ItemUnifiedLogEntryBinding,
            private val onClick: (DisplayRow) -> Unit,
        ) : RecyclerView.ViewHolder(binding.root) {

            fun bind(
                row: DisplayRow,
                query: String,
                regex: Regex?,
                caseSensitive: Boolean,
                hitBg: Int,
                hitFg: Int,
            ) {
                binding.logLevelDot.backgroundTintList = ColorStateList.valueOf(row.dotColor)
                binding.logEntryMessage.setTypeface(
                    Typeface.MONOSPACE,
                    if (row.italic) Typeface.ITALIC else Typeface.NORMAL,
                )
                binding.logEntryMessage.text = highlight(row.message, query, regex, caseSensitive, hitBg, hitFg)
                binding.logEntryMeta.text = row.meta
                binding.root.setHapticClickListener { onClick(row) }
            }

            private fun highlight(
                text: String,
                query: String,
                regex: Regex?,
                caseSensitive: Boolean,
                hitBg: Int,
                hitFg: Int,
            ): CharSequence {
                if (regex == null && query.isEmpty()) return text
                val sb = SpannableStringBuilder(text)
                var count = 0
                if (regex != null) {
                    for (m in regex.findAll(text)) {
                        if (m.range.isEmpty()) continue
                        sb.setSpan(BackgroundColorSpan(hitBg), m.range.first, m.range.last + 1, SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(ForegroundColorSpan(hitFg), m.range.first, m.range.last + 1, SPAN_EXCLUSIVE_EXCLUSIVE)
                        if (++count >= MAX_LINE_HITS) break
                    }
                } else {
                    var idx = text.indexOf(query, 0, ignoreCase = !caseSensitive)
                    while (idx >= 0) {
                        val end = idx + query.length
                        sb.setSpan(BackgroundColorSpan(hitBg), idx, end, SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(ForegroundColorSpan(hitFg), idx, end, SPAN_EXCLUSIVE_EXCLUSIVE)
                        if (++count >= MAX_LINE_HITS) break
                        idx = text.indexOf(query, end, ignoreCase = !caseSensitive)
                    }
                }
                return sb
            }
        }

        companion object {
            private val DIFF = object : DiffUtil.ItemCallback<DisplayRow>() {
                override fun areItemsTheSame(oldItem: DisplayRow, newItem: DisplayRow): Boolean = oldItem.id == newItem.id
                override fun areContentsTheSame(oldItem: DisplayRow, newItem: DisplayRow): Boolean = oldItem == newItem
            }
        }
    }
}
