package io.nekohasekai.sagernet.ui.adblock

import android.content.ClipData
import androidx.core.view.doOnLayout
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.adblock.AdBlockAnalytics
import io.nekohasekai.sagernet.adblock.AdBlockController
import io.nekohasekai.sagernet.adblock.AdBlockDatabase
import io.nekohasekai.sagernet.adblock.AdBlockStats
import io.nekohasekai.sagernet.adblock.CustomRuleEntity
import io.nekohasekai.sagernet.adblock.CustomRuleType
import io.nekohasekai.sagernet.adblock.DnsLogEntity
import io.nekohasekai.sagernet.adblock.AdblockLogDetails
import io.nekohasekai.sagernet.adblock.DomainMatchVerdict
import io.nekohasekai.sagernet.adblock.FilterCategory
import io.nekohasekai.sagernet.adblock.FilterListEntity
import io.nekohasekai.sagernet.adblock.FilterListSeeder
import io.nekohasekai.sagernet.adblock.FilterListUpdater
import io.nekohasekai.sagernet.adblock.WhitelistDomainEntity
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.ActivityAdblockBinding
import io.nekohasekai.sagernet.databinding.ActivityAdblockDialogAddListBinding
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.ui.revealSection
import io.nekohasekai.sagernet.ui.switchSection
import io.nekohasekai.sagernet.widget.applyInsetMargin
import io.nekohasekai.sagernet.widget.applyInsetPadding
import io.nekohasekai.sagernet.adblock.ActivityHistory
import io.nekohasekai.sagernet.adblock.ChartRange
import io.nekohasekai.sagernet.adblock.AppBlocks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

class AdBlockActivity : ThemedActivity() {

    private enum class RulesFilterMode {
        ALL,
        BLOCK,
        ALLOW,
        WHITELIST,
    }

    private enum class LogFilterMode {
        ALL,
        BLOCKED,
        ALLOWED,
    }


    private enum class AppsFilterMode {
        USER,
        SYSTEM,
        BYPASSED,
        ALL,
    }

    private lateinit var binding: ActivityAdblockBinding
    private lateinit var db: AdBlockDatabase

    private lateinit var filterListAdapter: FilterListAdapter
    private lateinit var rulesAdapter: RuleOrWhitelistAdapter
    private lateinit var appAdapter: AdBlockAppAdapter
    private lateinit var dnsLogAdapter: DnsLogAdapter

    private var allFilterLists: List<FilterListEntity> = emptyList()
    private val srsPicker = AdSrsPicker(this) {
        renderSrsCount()
        snackbar(R.string.adblock_routing_reconnect).show()
    }

    private fun renderSrsCount() {
        val count = DataStore.adblockSrs.size
        val status = if (count == 0) getString(R.string.off) else count.toString()
        binding.tabSettings.srsSummary.text = "AdBlock · SRS  ·  $status"
        binding.tabLists.manageSrs.text = "SRS · $status"
    }

    private var activeOnly = false
    private var selectedListCategory: FilterCategory? = null
    private var filterSearchQuery: String = ""

    private var allCustomRules: List<CustomRuleEntity> = emptyList()
    private var allWhitelistDomains: List<WhitelistDomainEntity> = emptyList()
    private var rulesFilterMode: RulesFilterMode = RulesFilterMode.ALL

    private var logRevision = 0L
    private var allDnsLogs: List<IndexedLog> = emptyList()
    private val showingLogs = MutableStateFlow(false)
    private var logScope: LogScope? = null
    private var logJob: kotlinx.coroutines.Job? = null
    private var chartSummary = AdBlockAnalytics()
    private val sourceLock = kotlinx.coroutines.sync.Mutex()
    private val logSources = android.util.LruCache<String, String>(64)
    private var logSearchQuery: String = ""
    private var logFilterMode: LogFilterMode = LogFilterMode.ALL

    private val showingAnalysis = MutableStateFlow(true)
    private val chartRange = MutableStateFlow(ChartRange.HOURS_24)
    private val displayPrefs by lazy { getSharedPreferences("adblock_display", MODE_PRIVATE) }

    private var allApps: List<AdBlockAppItem> = emptyList()
    private var appsLoaded: Boolean = false
    private var appsFilterMode: AppsFilterMode = AppsFilterMode.USER
    private var appSearchQuery: String = ""
    private var sortAppsByBypassed: Boolean = false
    private var isShowingAppsSubView: Boolean = false
    private var showRulesSubTab: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAdblockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = AdBlockDatabase.getInstance(this)

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.adblock_title),
        )?.addActionButton(this, R.drawable.ic_baseline_manage_search_24, getString(R.string.adblock_tester_title)) {
            showTester()
        }
        styleUi()
        setupTabs()
        setupOverviewTab()
        savedInstanceState?.let { state ->
            activeOnly = state.getBoolean("activeOnly")
            selectedListCategory = FilterCategory.values().find { it.name == state.getString("category") }
            appsFilterMode = AppsFilterMode.values().find { it.name == state.getString("appFilter") } ?: AppsFilterMode.USER
            sortAppsByBypassed = state.getBoolean("sortByBypass")
        }
        setupListsTab()
        setupRulesTab()
        setupAppsTab()
        savedInstanceState?.getString("scopeLabel")?.let { label ->
            logScope = LogScope(label, chartRange.value, savedInstanceState.getString("scopeApp"),
                savedInstanceState.getString("scopeDomain"))
        }
        setupLogsTab()
        setupSettingsTab()
        savedInstanceState?.let {
            binding.tabAdBlock.getTabAt(it.getInt("tab"))?.select()
            if (it.getBoolean("apps")) openAppsSubView()
            if (it.getBoolean("tester")) {
                binding.tabSettings.cardDomainTester.visibility = View.VISIBLE
                binding.tabSettings.testerChevron.rotation = 180f
            }
            if (it.getBoolean("ruleForm")) binding.tabRules.ruleForm.visibility = View.VISIBLE
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (showingLogs.value && logScope != null) {
                        binding.tabAdBlock.getTabAt(0)?.select()
                    } else if (isShowingAppsSubView) {
                        closeAppsSubView()
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            },
        )

        lifecycleScope.launch(Dispatchers.IO) {
            FilterListSeeder.seedIfNeeded(applicationContext, db)
            FilterListUpdater.ensureCompiledFilesExist(applicationContext, db)
            AdBlockController.refreshStats(applicationContext)
        }

        observeState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", binding.tabAdBlock.selectedTabPosition)
        outState.putBoolean("apps", isShowingAppsSubView)
        outState.putBoolean("activeOnly", activeOnly)
        outState.putString("category", selectedListCategory?.name)
        outState.putString("appFilter", appsFilterMode.name)
        outState.putBoolean("sortByBypass", sortAppsByBypassed)
        outState.putBoolean("tester", binding.tabSettings.cardDomainTester.visibility == View.VISIBLE)
        outState.putBoolean("ruleForm", binding.tabRules.ruleForm.visibility == View.VISIBLE)
        logScope?.let {
            outState.putString("scopeLabel", it.label)
            outState.putString("scopeApp", it.packageName)
            outState.putString("scopeDomain", it.domain)
        }
        super.onSaveInstanceState(outState)
    }

    override fun snackbarInternal(text: CharSequence) =
        super.snackbarInternal(text).setAnchorView(binding.adblockTabContainer)

    private fun confirmAction(title: Int, target: String, action: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(target)
            .setPositiveButton(title) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null)
            .present()
    }

    private fun styleUi() {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val errorColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        binding.progressAdBlock.setIndicatorColor(accent)
        binding.progressAdBlock.trackColor = ColorUtils.setAlphaComponent(accent, 45)

        ExpressiveSettingsHelper.styleExpressiveTabs(binding.adblockTabContainer, binding.tabAdBlock)

        // Overview tab
        val ov = binding.tabOverview
        ov.scrollOverview.applyInsetPadding(horizontal = true)
        binding.adblockTabContainer.applyInsetMargin(bottom = true, horizontal = true, ime = true)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardMetrics, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardAppRanking, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardStatsBento, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardCategories, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardActivityChart, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardBlockReasons, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardTopDomains, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardRatio, cornerRadiusDp = 20f)
        val successColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val infoColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)
        ov.iconStatBlocked.setColorFilter(errorColor)
        ov.iconStatQueries.setColorFilter(accent)
        ov.iconStatRules.setColorFilter(infoColor)
        ov.iconStatWhitelist.setColorFilter(successColor)
        ov.progressBlockRate.progressTintList = ColorStateList.valueOf(accent)
        ov.progressBlockRate.progressBackgroundTintList = ColorStateList.valueOf(
            ColorUtils.setAlphaComponent(accent, 36),
        )
        ExpressiveSettingsHelper.styleOutlinedButton(ov.chartType)
        ExpressiveSettingsHelper.stylePrimaryButton(ov.btnUpdateNow)
        ov.btnResetStats.setTextColor(errorColor)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardFilterHealth, cornerRadiusDp = 20f)
        ov.filterProgress.progressTintList = ColorStateList.valueOf(accent)
        ov.filterProgress.progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 32))
        ov.filterErrors.setTextColor(errorColor)
        ov.periodBlocked.setTextColor(accent)

        // Filters sub-toggle (Lists vs Rules)
        styleSegmentedToggleGroup(binding.toggleFiltersSubTab)

        // Lists tab
        val lt = binding.tabLists
        lt.recyclerFilterLists.applyInsetPadding(horizontal = true)
        ExpressiveSettingsHelper.styleExpressiveCard(lt.filterHealth, cornerRadiusDp = 20f)
        lt.catalogRules.setTextColor(accent)
        ExpressiveSettingsHelper.styleExpressiveCard(lt.cardFilterSearch, cornerRadiusDp = 18f)
        ExpressiveSettingsHelper.stylePrimaryButton(lt.btnAddFilterUrl)
        ExpressiveSettingsHelper.styleOutlinedButton(lt.listFilter)

        // Rules tab
        val rt = binding.tabRules
        rt.recyclerRules.applyInsetPadding(horizontal = true)
        ExpressiveSettingsHelper.styleExpressiveCard(rt.cardCuratedPassthrough, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(rt.cardAddRule, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.applySquircleIcon(rt.iconCuratedPassthrough, R.drawable.ic_baseline_check_circle_24, sizeDp = 38, iconSizeDp = 20)
        ExpressiveSettingsHelper.stylePrimaryButton(rt.btnAddRule)
        styleSegmentedToggleGroup(rt.toggleAddMode)
        styleSegmentedToggleGroup(rt.toggleRulesFilter)

        // Apps sub-view
        val ap = binding.tabApps
        ap.recyclerApps.applyInsetPadding(horizontal = true)
        ExpressiveSettingsHelper.styleOutlinedButton(ap.btnAppsBackToSettings)
        ExpressiveSettingsHelper.styleExpressiveCard(ap.cardAppsSearch, cornerRadiusDp = 18f)
        ExpressiveSettingsHelper.styleOutlinedButton(ap.btnAppSortToggle)
        ExpressiveSettingsHelper.styleOutlinedButton(ap.appFilter)
        ap.progressAppsLoading.setIndicatorColor(accent)
        ap.progressAppsLoading.trackColor = ColorUtils.setAlphaComponent(accent, 45)

        // Logs tab
        val lg = binding.tabLogs
        lg.recyclerDnsLogs.applyInsetPadding(horizontal = true)
        ExpressiveSettingsHelper.styleExpressiveCard(lg.cardLogSearch, cornerRadiusDp = 18f)
        lg.logScope.backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 34))
        lg.logScope.setTextColor(accent)

        // Settings tab
        val st = binding.tabSettings
        st.scrollAdBlockSettings.applyInsetPadding(horizontal = true)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardProtectionLevel, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardPrivacy, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardAdvancedSettings, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardDomainTester, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardAutoUpdate, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardBackupTools, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.stylePrimaryButton(st.btnTestDomain)
        st.resetLabel.setTextColor(errorColor)
        ExpressiveSettingsHelper.styleOutlinedButton(st.viewReport)
    }

    private fun styleSegmentedToggleGroup(group: MaterialButtonToggleGroup) {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val isDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val checkedText = if (isDark && ColorUtils.calculateLuminance(accent) < 0.35) {
            ColorUtils.blendARGB(accent, android.graphics.Color.WHITE, 0.38f)
        } else {
            accent
        }
        val uncheckedText = binding.tabOverview.textActiveRules.currentTextColor
        val secondaryStroke = ColorUtils.setAlphaComponent(binding.tabOverview.textLastUpdated.currentTextColor, 70)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(),
        )
        val bgColors = ColorStateList(
            states,
            intArrayOf(ColorUtils.setAlphaComponent(accent, 36), android.graphics.Color.TRANSPARENT),
        )
        val strokeColors = ColorStateList(
            states,
            intArrayOf(checkedText, secondaryStroke),
        )
        val textColors = ColorStateList(
            states,
            intArrayOf(checkedText, uncheckedText),
        )
        for (i in 0 until group.childCount) {
            val btn = group.getChildAt(i) as? MaterialButton ?: continue
            btn.backgroundTintList = bgColors
            btn.strokeColor = strokeColors
            btn.setTextColor(textColors)
            btn.strokeWidth = dp(1)
            btn.rippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 36))
            btn.isAllCaps = false
            btn.letterSpacing = 0f
        }
    }

    private fun setupTabs() {
        val tabs = binding.tabAdBlock
        tabs.addTab(tabs.newTab().setIcon(R.drawable.ic_baseline_multiline_chart_24).setText(R.string.adblock_analysis))
        tabs.addTab(tabs.newTab().setIcon(R.drawable.ic_baseline_layers_24).setText(R.string.adblock_tab_lists))
        tabs.addTab(tabs.newTab().setIcon(R.drawable.ic_profile_history_24).setText(R.string.adblock_tab_logs))
        tabs.addTab(tabs.newTab().setIcon(R.drawable.ic_baseline_tune_24).setText(R.string.adblock_tab_settings))

        binding.toggleFiltersSubTab.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val previous = showRulesSubTab
            showRulesSubTab = checkedId == R.id.btnSubTabRules
            binding.tabLists.root.visibility = if (showRulesSubTab) View.GONE else View.VISIBLE
            binding.tabRules.root.visibility = if (showRulesSubTab) View.VISIBLE else View.GONE
            if (previous != showRulesSubTab && hasWindowFocus()) {
                HapticHelper.perform(this, binding.toggleFiltersSubTab, HapticHelper.HapticKind.SELECTION)
                val content = if (showRulesSubTab) binding.tabRules.root else binding.tabLists.root
                content.revealSection(showRulesSubTab)
            }
        }

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            private var previous = 0

            override fun onTabSelected(tab: TabLayout.Tab) {
                isShowingAppsSubView = false
                showTab(tab.position)
                val content = when (tab.position) {
                    0 -> binding.tabOverview.root
                    1 -> binding.tabFiltersContainer
                    2 -> binding.tabLogs.root
                    else -> binding.tabSettings.root
                }
                if (hasWindowFocus()) content.switchSection(tab.view, previous, tab.position)
                previous = tab.position
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) {
                if (tab.position == 3 && isShowingAppsSubView) {
                    closeAppsSubView()
                }
            }
        })
        showTab(0)
    }

    private fun showTab(position: Int) {
        val leavingScope = showingLogs.value && position != 2 && logScope != null
        showingLogs.value = position == 2
        if (leavingScope) clearLogScope()
        showingAnalysis.value = position == 0
        binding.tabOverview.root.visibility = if (position == 0) View.VISIBLE else View.GONE
        binding.tabFiltersContainer.visibility = if (position == 1) View.VISIBLE else View.GONE
        if (position == 1) {
            binding.tabLists.root.visibility = if (showRulesSubTab) View.GONE else View.VISIBLE
            binding.tabRules.root.visibility = if (showRulesSubTab) View.VISIBLE else View.GONE
        }
        binding.tabLogs.root.visibility = if (position == 2) View.VISIBLE else View.GONE
        binding.tabSettings.root.visibility = if (position == 3 && !isShowingAppsSubView) View.VISIBLE else View.GONE
        binding.tabApps.root.visibility = if (position == 3 && isShowingAppsSubView) View.VISIBLE else View.GONE
    }

    private fun openAppsSubView() {
        isShowingAppsSubView = true
        showTab(3)
        binding.tabApps.root.revealSection(forward = true)
        if (!appsLoaded) {
            loadInstalledApps()
        }
    }

    private fun closeAppsSubView() {
        isShowingAppsSubView = false
        updateAppsBypassBadge()
        showTab(3)
        binding.tabSettings.root.revealSection(forward = false)
    }

    private fun setupOverviewTab() {
        val ov = binding.tabOverview
        ov.switchAdBlockMaster.isChecked = AdBlockController.isEnabled()
        ov.switchAdBlockMaster.setOnCheckedChangeListener { buttonView, isChecked ->
            lifecycleScope.launch(Dispatchers.IO) {
                AdBlockController.setEnabled(applicationContext, isChecked)
            }
        }

        ov.btnUpdateNow.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            triggerManualSync()
        }

        ov.btnResetStats.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            confirmAction(R.string.adblock_reset_stats, getString(R.string.adblock_engine_stats)) {
                lifecycleScope.launch(Dispatchers.IO) { AdBlockController.clearStats(applicationContext) }
            }
        }

        ov.btnPauseTemp.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            if (AdBlockController.pausedUntilMs.value > System.currentTimeMillis()) {
                lifecycleScope.launch(Dispatchers.IO) {
                    AdBlockController.cancelTemporaryPause(applicationContext)
                }
            } else {
                showTemporaryPauseDialog()
            }
        }

        val number = NumberFormat.getIntegerInstance()
        val percent = NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }
        ov.chartActivity.onBucket = { bucket, hourly ->
            val total = bucket?.total ?: chartSummary.total
            val blocked = bucket?.blocked ?: chartSummary.blocked
            ov.periodBlocked.text = number.format(blocked)
            ov.periodTotal.text = number.format(total)
            val tint = ExpressiveSettingsHelper.resolveAccentColor(this)
            ov.queryTrend.trend(chartSummary.buckets, bucket, tint)
            ov.rateRing.ratio(if (total > 0) blocked.toFloat() / total else 0f, tint)
            ov.periodRate.text = if (total == 0) "—" else percent.format(blocked.toDouble() / total)
            ov.blockedLabel.setText(R.string.adblock_chart_blocked_legend)
            ov.blockedLabel.isClickable = bucket != null
            if (bucket != null) {
                val fmt = if (hourly) DateFormat.getTimeInstance(DateFormat.SHORT)
                    else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                val end = bucket.bucket + chartRange.value.stepMs
                ov.blockedLabel.text = fmt.format(Date(bucket.bucket)) + " – " + fmt.format(Date(end)) + "   ×"
            }
        }
        ov.blockedLabel.setOnClickListener { ov.chartActivity.clearSelection() }
        ov.periodBlocked.setOnClickListener { ov.chartActivity.clearSelection() }
        val periods = listOf(ov.range24h, ov.range7d, ov.range30d)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(ov.rangeControl, cornerRadiusDp = 24f, strokeAlpha = 80)
        fun setPeriod(index: Int) {
            chartRange.value = ChartRange.values()[index]
            ov.chartActivity.clearSelection()
            periods.forEachIndexed { i, button ->
                button.isSelected = i == index
                button.backgroundTintList = ColorStateList.valueOf(if (i == index)
                    ColorUtils.setAlphaComponent(accent, 46) else android.graphics.Color.TRANSPARENT)
                button.setTextColor(if (i == index) accent else ov.textLastUpdated.currentTextColor)
            }
        }
        setPeriod(displayPrefs.getInt("range", 0).coerceIn(periods.indices))
        periods.forEachIndexed { index, button ->
            button.setOnClickListener {
                displayPrefs.edit().putInt("range", index).apply()
                setPeriod(index)
            }
        }
        fun chartStyle(bars: Boolean) {
            ov.chartActivity.bars = bars
            ov.chartType.contentDescription = getString(if (bars) R.string.adblock_lines else R.string.adblock_bars)
            ov.chartType.setIconResource(if (bars) R.drawable.ic_baseline_show_chart_24 else R.drawable.ic_baseline_signal_cellular_alt_24)
        }
        chartStyle(displayPrefs.getBoolean("bars", true))
        ov.chartType.setOnClickListener {
            val bars = !ov.chartActivity.bars
            displayPrefs.edit().putBoolean("bars", bars).apply()
            chartStyle(bars)
        }
        ov.historyScope.text = getString(R.string.adblock_history_scope,
            NumberFormat.getIntegerInstance().format(AdBlockDatabase.DNS_LOG_RING_CAPACITY))
        ov.openLogging.visibility = if (AdBlockController.isLoggingEnabled()) View.GONE else View.VISIBLE
        ov.openLogging.setOnClickListener { openSetting(binding.tabSettings.cardPrivacy) }
        ov.badgeProtectionLevel.setOnClickListener { binding.tabSettings.selectProtection.performClick() }
        ov.cardFilterHealth.setOnClickListener {
            binding.toggleFiltersSubTab.check(R.id.btnSubTabLists)
            binding.tabLists.inputFilterSearch.text?.clear()
            selectedListCategory = null
            activeOnly = true
            renderFilterLists()
            binding.tabLists.recyclerFilterLists.scrollToPosition(0)
            binding.tabAdBlock.getTabAt(1)?.select()
        }
        ov.allApps.setText(R.string.adblock_tab_logs)
        ov.allApps.setOnClickListener {
            openBlockedLogs(LogScope(getString(R.string.adblock_chart_title), chartRange.value))
        }
    }

    private fun showTester() {
        val card = binding.tabSettings.cardDomainTester
        card.visibility = View.VISIBLE
        binding.tabSettings.testerChevron.rotation = 180f
        openSetting(card)
    }

    private fun openSetting(card: View) {
        binding.tabAdBlock.getTabAt(3)?.select()
        val scroll = binding.tabSettings.scrollAdBlockSettings
        card.doOnLayout { scroll.smoothScrollTo(0, card.top) }
    }

    private fun showTemporaryPauseDialog() {
        val options = arrayOf(
            getString(R.string.adblock_pause_5m),
            getString(R.string.adblock_pause_15m),
            getString(R.string.adblock_pause_30m),
        )
        val durations = intArrayOf(5, 15, 30)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.adblock_pause_dialog_title)
            .setAdapter(AdBlockChoices(this, options.toList())) { _, which ->
                val mins = durations[which]
                lifecycleScope.launch(Dispatchers.IO) {
                    AdBlockController.pauseTemporarily(applicationContext, mins)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog) }
        dialog.show()
    }

    private fun triggerManualSync() {
        AdBlockController.updateAllListsNow(applicationContext) { summary ->
            runOnUiThread {
                if (summary != null) {
                    val msg = if (summary.failedLists.isEmpty()) {
                        "Updated ${summary.updatedCount} filter lists"
                    } else {
                        "Updated ${summary.updatedCount} lists (${summary.failedLists.size} failed)"
                    }
                    snackbar(msg).show()
                } else {
                    snackbar(R.string.adblock_list_update_failed).show()
                }
            }
        }
    }

    private fun setupListsTab() {
        val lt = binding.tabLists
        filterListAdapter = FilterListAdapter(
            onToggle = { item, enabled ->
                AdBlockController.toggleFilterList(applicationContext, item.id, enabled)
            },
            onDelete = { item ->
                confirmAction(R.string.delete, item.name) {
                    AdBlockController.deleteCustomFilterList(applicationContext, item.id)
                }
            },
            onAcceptSmaller = { item, count ->
                AdBlockController.acceptSmallerFilterList(applicationContext, item.id, count)
            },
        )
        lt.recyclerFilterLists.layoutManager = LinearLayoutManager(this)
        lt.recyclerFilterLists.adapter = filterListAdapter

        lt.inputFilterSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterSearchQuery = s?.toString()?.trim()?.lowercase().orEmpty()
                renderFilterLists()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        lt.activeOnly.setOnClickListener {
            activeOnly = !activeOnly
            renderFilterLists()
            lt.recyclerFilterLists.scrollToPosition(0)
        }
        lt.syncFilters.setOnClickListener { triggerManualSync() }
        val categories = listOf(null) + FilterCategory.values().toList()
        lt.listFilter.setOnClickListener {
            val labels = categories.map { getString(it?.labelRes() ?: R.string.adblock_cat_all) }
            pickAdBlockOption(getString(R.string.adblock_tab_lists), labels, categories.indexOf(selectedListCategory)) {
                selectedListCategory = categories[it]
                renderFilterLists()
            }
        }
        renderFilterLists()

        lt.btnAddFilterUrl.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            showAddCustomListDialog()
        }
    }

    private fun showAddCustomListDialog() {
        val dialogBinding = ActivityAdblockDialogAddListBinding.inflate(layoutInflater)
        ExpressiveSettingsHelper.styleExpressiveChips(dialogBinding.chipGroupCustomCategory)

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.adblock_rule_add_btn, null)
            .setNegativeButton(android.R.string.cancel, null)
            .present()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener { button ->
            val name = dialogBinding.inputCustomListName.text?.toString().orEmpty().trim()
            val url = dialogBinding.inputCustomListUrl.text?.toString().orEmpty().trim()
            val category = when (dialogBinding.chipGroupCustomCategory.checkedChipId) {
                R.id.chipDialogAds -> FilterCategory.ADS
                R.id.chipDialogTrackers -> FilterCategory.PRIVACY
                R.id.chipDialogSecurity -> FilterCategory.SECURITY
                R.id.chipDialogRegional -> FilterCategory.REGIONAL
                else -> FilterCategory.CUSTOM
            }
            val uri = android.net.Uri.parse(url)
            if (name.isEmpty() || uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) {
                val field = if (name.isEmpty()) dialogBinding.inputCustomListName else dialogBinding.inputCustomListUrl
                field.error = getString(R.string.adblock_list_invalid)
                field.requestFocus()
                return@setOnClickListener
            }
            button.isEnabled = false
            AdBlockController.addCustomFilterList(applicationContext, name, url, category) { result ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    button.isEnabled = true
                    if (result.isSuccess) {
                        dialog.dismiss()
                        snackbar(R.string.adblock_list_added).show()
                    } else {
                        dialogBinding.inputCustomListUrl.error = result.exceptionOrNull()?.message ?: getString(R.string.adblock_list_invalid)
                    }
                }
            }
        }
    }

    private fun setupRulesTab() {
        val rt = binding.tabRules
        rulesAdapter = RuleOrWhitelistAdapter(
            onToggleRule = { rule, enabled ->
                AdBlockController.toggleCustomRule(applicationContext, rule.id, enabled)
            },
            onDeleteRule = { rule ->
                confirmAction(R.string.delete, rule.pattern) {
                    AdBlockController.deleteCustomRule(applicationContext, rule.id)
                }
            },
            onToggleWhitelist = { entry, enabled ->
                AdBlockController.toggleWhitelistDomain(applicationContext, entry.domain, enabled)
            },
            onDeleteWhitelist = { entry ->
                confirmAction(R.string.delete, entry.domain) {
                    AdBlockController.deleteWhitelistDomain(applicationContext, entry.domain)
                }
            },
        )
        rt.recyclerRules.layoutManager = LinearLayoutManager(this)
        rt.recyclerRules.adapter = rulesAdapter

        rt.switchCuratedPassthrough.setOnCheckedChangeListener { btn, checked ->
            AdBlockController.toggleCuratedPassthrough(applicationContext, checked)
        }

        rt.ruleHeader.setOnClickListener {
            rt.ruleForm.visibility = if (rt.ruleForm.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        rt.ruleTester.setOnClickListener { showTester() }
        rt.btnAddRule.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            val pattern = rt.inputRulePattern.text?.toString().orEmpty().trim()
            val modeId = rt.toggleAddMode.checkedButtonId
            lifecycleScope.launch(Dispatchers.IO) {
                val ok = when (modeId) {
                    R.id.btnAddModeWhitelist -> AdBlockController.addWhitelistDomain(applicationContext, pattern)
                    R.id.btnAddModeAllow -> AdBlockController.addCustomRule(applicationContext, pattern, CustomRuleType.ALLOW)
                    else -> AdBlockController.addCustomRule(applicationContext, pattern, CustomRuleType.BLOCK)
                }
                withContext(Dispatchers.Main) {
                    if (ok) {
                        rt.inputRulePattern.setText("")
                        snackbar(R.string.adblock_rule_added).show()
                    } else {
                        snackbar(R.string.adblock_rule_invalid).show()
                    }
                }
            }
        }

        rt.toggleRulesFilter.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            HapticHelper.perform(this, rt.toggleRulesFilter, HapticHelper.HapticKind.SELECTION)
            rulesFilterMode = when (checkedId) {
                R.id.btnRuleFilterBlock -> RulesFilterMode.BLOCK
                R.id.btnRuleFilterAllow -> RulesFilterMode.ALLOW
                R.id.btnRuleFilterWhitelist -> RulesFilterMode.WHITELIST
                else -> RulesFilterMode.ALL
            }
            renderRulesList()
        }
    }

    private fun setupAppsTab() {
        val ap = binding.tabApps
        ap.btnAppsBackToSettings.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            closeAppsSubView()
        }
        appAdapter = AdBlockAppAdapter { app, bypassed ->
            AdBlockController.toggleBypassApp(applicationContext, app.packageName, bypassed)
            allApps = allApps.map {
                if (it.packageName == app.packageName) it.copy(isBypassed = bypassed) else it
            }
            renderAppsList()
            updateAppsBypassBadge()
        }
        ap.recyclerApps.layoutManager = LinearLayoutManager(this)
        ap.recyclerApps.adapter = appAdapter

        ap.inputAppSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                appSearchQuery = s?.toString()?.trim()?.lowercase().orEmpty()
                renderAppsList()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        ap.appFilter.setOnClickListener {
            pickAdBlockOption(getString(R.string.adblock_tab_apps), appFilterNames(), appsFilterMode.ordinal) {
                appsFilterMode = AppsFilterMode.values()[it]
                renderAppsList()
            }
        }
        val sorts = listOf(R.string.adblock_apps_sort_name, R.string.adblock_apps_sort_bypassed).map { getString(it) }
        bindChoice(ap.btnAppSortToggle, R.string.adblock_tab_apps, if (sortAppsByBypassed) 1 else 0, sorts) {
            sortAppsByBypassed = it == 1
            renderAppsList()
        }
        renderAppsList()
    }

    private fun appFilterNames() = listOf(R.string.adblock_apps_filter_user, R.string.adblock_apps_filter_system,
        R.string.adblock_apps_filter_bypassed, R.string.adblock_apps_filter_all).map { getString(it) }

    private fun loadInstalledApps() {
        val ap = binding.tabApps
        ap.progressAppsLoading.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            val pm = packageManager
            val bypassed = runCatching { DataStore.adblockBypassApps.toSet() }.getOrDefault(emptySet())
            val selfPkg = packageName
            val loaded = runCatching {
                pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    .asSequence()
                    .filter { it.packageName != selfPkg }
                    .map { info ->
                        val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(info.packageName)
                        val icon = runCatching { info.loadIcon(pm) }.getOrNull()
                        val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                        AdBlockAppItem(
                            packageName = info.packageName,
                            label = label,
                            icon = icon,
                            isSystemApp = isSystem,
                            isBypassed = info.packageName in bypassed,
                        )
                    }
                    .sortedBy { it.label.lowercase() }
                    .toList()
            }.getOrDefault(emptyList())

            withContext(Dispatchers.Main) {
                allApps = loaded
                appsLoaded = true
                ap.progressAppsLoading.visibility = View.GONE
                renderAppsList()
            }
        }
    }

    private fun renderAppsList() {
        val ap = binding.tabApps
        ap.appFilter.text = appFilterNames()[appsFilterMode.ordinal]
        val q = appSearchQuery
        var filtered = allApps.filter { app ->
            val modeMatch = when (appsFilterMode) {
                AppsFilterMode.USER -> !app.isSystemApp
                AppsFilterMode.SYSTEM -> app.isSystemApp
                AppsFilterMode.BYPASSED -> app.isBypassed
                AppsFilterMode.ALL -> true
            }
            val searchMatch = q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            modeMatch && searchMatch
        }
        if (sortAppsByBypassed) {
            filtered = filtered.sortedWith(
                compareByDescending<AdBlockAppItem> { it.isBypassed }.thenBy { it.label.lowercase() },
            )
        }
        appAdapter.submitList(filtered)
        ap.textAppsEmpty.visibility = if (appsLoaded && filtered.isEmpty()) View.VISIBLE else View.GONE
        val bypassedCount = allApps.count { it.isBypassed }
        ap.textAppsSummary.text = getString(R.string.adblock_apps_summary_fmt, filtered.size, bypassedCount)
    }

    private fun setPermanentLogRule(log: DnsLogEntity) {
        lifecycleScope.launch {
            val added = withContext(Dispatchers.IO) {
                runCatching {
                    if (log.blocked) AdBlockController.quickAllowDomain(applicationContext, log.domain)
                    else AdBlockController.quickBlockDomain(applicationContext, log.domain)
                }.getOrDefault(false)
            }
            snackbar(if (added) R.string.adblock_rule_added else R.string.adblock_rule_action_failed).show()
        }
    }

    private fun showAllowOptions(log: DnsLogEntity) {
        val details = AdblockLogDetails.fromLog(log)
        val reason = details?.reason ?: log.blockReason
        val temporary = AdBlockController.temporaryAllowSupported() && reason == "ad"
        val choices = if (temporary) intArrayOf(
            R.string.adblock_allow_5min, R.string.adblock_allow_30min, R.string.adblock_allow_session,
            R.string.adblock_allow_permanent,
        ) else intArrayOf(R.string.adblock_allow_permanent)
        val title = if (reason == "security") R.string.adblock_security_permanent_only else R.string.adblock_log_action_allow
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setNegativeButton(android.R.string.cancel, null)
            .setAdapter(AdBlockChoices(this, choices.map { getString(it) })) { _, which ->
                if (choices[which] == R.string.adblock_allow_permanent) {
                    setPermanentLogRule(log)
                } else {
                    val seconds = listOf(300, 1800, 0)[which]
                    val pkg = details?.packageName.orEmpty()
                    fun grant(packageName: String) {
                        lifecycleScope.launch {
                            val result = withContext(Dispatchers.IO) {
                                AdBlockController.temporaryAllows("add", log.domain, packageName, seconds)
                            }
                            snackbar(if (result.isSuccess) R.string.adblock_allow_retry_request else R.string.adblock_temporary_unavailable).show()
                        }
                    }
                    if (pkg.isEmpty()) {
                        MaterialAlertDialogBuilder(this)
                            .setTitle(log.domain)
                            .setMessage(R.string.adblock_allow_app_unknown)
                            .setPositiveButton(R.string.adblock_allow_all_apps) { _, _ -> grant("") }
                            .setNegativeButton(android.R.string.cancel, null)
                            .present()
                    } else {
                        MaterialAlertDialogBuilder(this)
                            .setTitle(log.domain)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setAdapter(AdBlockChoices(this, listOf(getString(R.string.adblock_allow_this_app, pkg), getString(R.string.adblock_allow_all_apps)))) { _, scope ->
                                grant(if (scope == 0) pkg else "")
                            }
                            .present()
                    }
                }
            }.present()
    }

    private fun showLogDetails(log: DnsLogEntity) {
        lifecycleScope.launch {
            val details = AdblockLogDetails.fromLog(log)
            if (isFinishing || isDestroyed) return@launch
            val status = getString(if (log.blocked) R.string.adblock_log_badge_blocked else R.string.adblock_log_badge_allowed)
            val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(log.timestampMs))
            val color = ExpressiveSettingsHelper.resolveSemanticColor(this@AdBlockActivity,
                if (log.blocked) ExpressiveSettingsHelper.SemanticRole.ERROR else ExpressiveSettingsHelper.SemanticRole.SUCCESS)
            val fields = buildList<Pair<String, String>> {
                fun detail(label: Int, value: String) {
                    if (value.isNotBlank()) add(getString(label, "").trim().trimEnd('·', ':', '：').trim() to value)
                }
                detail(R.string.adblock_log_app_detail, details?.packageName.orEmpty().ifBlank { getString(R.string.route_rule_unknown_apps) })
                val stage = when (details?.stage) {
                    "dns" -> getString(R.string.adblock_log_stage_dns)
                    "tcp" -> getString(R.string.adblock_log_stage_tcp)
                    "udp" -> getString(R.string.adblock_log_stage_udp)
                    else -> details?.stage.orEmpty()
                }
                if (stage.isNotBlank()) add(getString(R.string.adblock_stage) to stage)
                detail(R.string.adblock_log_reason_detail, reasonLabel(details?.reason?.ifBlank { log.blockReason } ?: log.blockReason))
                details?.let {
                    detail(R.string.adblock_log_route_detail, it.routePolicy)
                    detail(R.string.adblock_log_outbound_detail, it.outbound)
                    if (it.cnameTarget.isNotBlank()) add("CNAME" to it.cnameTarget)
                    detail(R.string.adblock_log_rule_detail, it.rule)
                }
            }
            val action = if (log.blocked) R.string.adblock_log_action_allow else R.string.adblock_log_action_block
            showAdBlockSheet(log.domain, "$status  ·  $time", color, fields, listOf(
                action to {
                    if (log.blocked) showAllowOptions(log)
                    else confirmAction(action, log.domain) { setPermanentLogRule(log) }
                },
                R.string.adblock_log_copy_domain to {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Domain", log.domain))
                    snackbar(R.string.adblock_domain_copied).show()
                },
            ), source = if (details == null || details.rule.isBlank() ||
                details.reason !in setOf("ad", "security")) null else suspend {
                val key = listOf(details.generation, details.rule, details.reason,
                    details.cnameTarget.ifEmpty { log.domain }).joinToString("\u0000")
                withContext(Dispatchers.IO) {
                    sourceLock.withLock {
                        ensureActive()
                        logSources.get(key) ?: try {
                            val names = FilterListUpdater.sourcesForLoggedRule(applicationContext, details, log.domain)
                            names?.joinToString(", ")?.also { logSources.put(key, it) }
                                ?: getString(R.string.adblock_log_source_expired)
                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            getString(R.string.adblock_log_source_expired)
                        }
                    }
                }
            })
        }
    }

    private fun showTemporaryAllows() {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { AdBlockController.temporaryAllows("list") }
            val entries = result.getOrNull()
            if (entries == null) {
                snackbar(R.string.adblock_temporary_unavailable).show()
                return@launch
            }
            val items = (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }
            val shownAt = android.os.SystemClock.elapsedRealtime()
            val labels = AdBlockChoices(this@AdBlockActivity)
            fun render() {
                val elapsed = android.os.SystemClock.elapsedRealtime() - shownAt
                labels.clear()
                labels.addAll(items.map { item ->
                    val remaining = (item.optLong("remaining_ms") - elapsed).coerceAtLeast(0)
                    val duration = when {
                        item.optBoolean("session") -> getString(R.string.adblock_allow_session)
                        remaining == 0L -> getString(R.string.adblock_allow_expired)
                        else -> DateUtils.formatElapsedTime((remaining + 999) / 1000)
                    }
                    val app = item.optString("package").ifBlank { getString(R.string.adblock_allow_all_apps) }
                    "${item.optString("domain")} · $app · $duration"
                })
            }
            render()
            val builder = MaterialAlertDialogBuilder(this@AdBlockActivity)
                .setTitle(R.string.adblock_temporary_title)
                .setPositiveButton(android.R.string.ok, null)
            if (items.isEmpty()) builder.setMessage(R.string.adblock_temporary_empty)
            else builder.setAdapter(labels) { _, which ->
                val item = items[which]
                MaterialAlertDialogBuilder(this@AdBlockActivity)
                    .setTitle(item.optString("domain"))
                    .setMessage(R.string.adblock_temporary_revoke)
                    .setPositiveButton(R.string.adblock_allow_revoke) { _, _ ->
                        lifecycleScope.launch {
                            val revoked = withContext(Dispatchers.IO) {
                                AdBlockController.temporaryAllows("revoke", item.optString("domain"), item.optString("package"))
                            }
                            if (revoked.isSuccess) showTemporaryAllows()
                            else snackbar(R.string.adblock_temporary_unavailable).show()
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null).present()
            }
            val dialog = builder.present()
            if (items.isNotEmpty()) {
                val timer = lifecycleScope.launch {
                    while (dialog.isShowing) {
                        kotlinx.coroutines.delay(1000)
                        render()
                    }
                }
                dialog.setOnDismissListener { timer.cancel() }
            }
        }
    }

    private fun setupLogsTab() {
        val lg = binding.tabLogs
        dnsLogAdapter = DnsLogAdapter(
            scope = lifecycleScope,
            onQuickToggle = { log ->
                if (log.blocked) showAllowOptions(log)
                else confirmAction(R.string.adblock_log_action_block, log.domain) { setPermanentLogRule(log) }
            },
            onDetails = ::showLogDetails,
        )
        lg.recyclerDnsLogs.layoutManager = LinearLayoutManager(this)
        lg.recyclerDnsLogs.adapter = dnsLogAdapter
        lg.logScope.setOnClickListener { clearLogScope() }
        if (logScope != null) {
            logFilterMode = LogFilterMode.BLOCKED
            lg.chipGroupLogFilter.check(R.id.chipLogBlocked)
        }

        lg.inputLogSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                logSearchQuery = s?.toString()?.trim()?.lowercase().orEmpty()
                renderDnsLogs()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        lg.chipGroupLogFilter.setOnCheckedChangeListener { _, checkedId ->
            logFilterMode = when (checkedId) {
                R.id.chipLogBlocked -> LogFilterMode.BLOCKED
                R.id.chipLogAllowed -> LogFilterMode.ALLOWED
                else -> LogFilterMode.ALL
            }
            renderDnsLogs()
        }

        lg.btnClearLogs.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.adblock_clear_confirm)
                .setPositiveButton(android.R.string.ok) { _, _ -> AdBlockController.clearLogs(applicationContext) }
                .setNegativeButton(android.R.string.cancel, null)
                .present()
        }
    }

    private fun bindChoice(
        button: TextView, title: Int, initial: Int, labels: List<String>,
        options: List<String> = labels, onChange: (Int) -> Unit,
    ) {
        var selected = initial
        button.text = labels[selected]
        button.setOnClickListener {
            pickAdBlockOption(getString(title), options, selected) { index ->
                if (index == selected) return@pickAdBlockOption
                HapticHelper.perform(this, button, HapticHelper.HapticKind.SELECTION)
                selected = index
                button.text = labels[index]
                onChange(index)
            }
        }
    }

    private fun setupSettingsTab() {
        val st = binding.tabSettings

        st.settingsMaster.isChecked = binding.tabOverview.switchAdBlockMaster.isChecked
        st.settingsMaster.setOnCheckedChangeListener { _, checked ->
            binding.tabOverview.switchAdBlockMaster.isChecked = checked
        }
        st.levelRow.setOnClickListener { st.selectProtection.performClick() }
        st.retentionRow.setOnClickListener { st.selectLogRetention.performClick() }
        st.updateIntervalRow.setOnClickListener { st.selectUpdateInterval.performClick() }
        st.viewReport.setOnClickListener { binding.tabAdBlock.getTabAt(0)?.select() }
        st.testerRow.setOnClickListener {
            if (st.cardDomainTester.visibility == View.VISIBLE) {
                st.cardDomainTester.visibility = View.GONE
                st.testerChevron.rotation = 0f
            } else showTester()
        }
        st.cardAppManagement.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            openAppsSubView()
        }
        updateAppsBypassBadge()

        val currentLevel = runCatching { DataStore.adblockProtectionLevel }.getOrDefault(AdBlockController.PROTECTION_STANDARD)
        val levels = listOf(AdBlockController.PROTECTION_BASIC, AdBlockController.PROTECTION_STANDARD,
            AdBlockController.PROTECTION_STRICT)
        val names = listOf(R.string.adblock_settings_protection_basic, R.string.adblock_settings_protection_standard,
            R.string.adblock_settings_protection_strict).map { getString(it) }
        val descriptions = listOf(R.string.adblock_settings_protection_basic_desc,
            R.string.adblock_settings_protection_standard_desc, R.string.adblock_settings_protection_strict_desc)
        bindChoice(st.selectProtection, R.string.adblock_settings_protection_title,
            levels.indexOf(currentLevel).takeIf { it >= 0 } ?: 1, names,
            names.mapIndexed { i, name -> name + "\n" + getString(descriptions[i]) }) { index ->
            val newLevel = levels[index]
            renderProtectionBadge(newLevel)
            AdBlockController.applyProtectionLevel(applicationContext, newLevel) {
                runOnUiThread {
                    if (!isDestroyed && !isFinishing && DataStore.adblockProtectionLevel == newLevel) {
                        snackbar(getString(R.string.adblock_settings_protection_applied, names[index])).show()
                    }
                }
            }
        }

        st.switchDohBypass.isChecked = runCatching { DataStore.adblockBlockDohBypass }.getOrDefault(true)
        st.switchDohBypass.setOnCheckedChangeListener { btn, checked ->
            AdBlockController.setBlockDohBypass(applicationContext, checked)
        }

        renderSrsCount()
        st.buttonSrs.setOnClickListener { srsPicker.open() }
        binding.tabLists.manageSrs.setOnClickListener { srsPicker.open() }
        st.switchRoutingOnly.isChecked = DataStore.adblockRoutingOnly
        st.switchRoutingOnly.setOnCheckedChangeListener { _, checked ->
            DataStore.adblockRoutingOnly = checked
            snackbar(R.string.adblock_routing_reconnect).show()
        }

        st.buttonRoutingRules.setOnClickListener {
            lifecycleScope.launch {
                val lines = withContext(Dispatchers.IO) {
                    val routes = io.nekohasekai.sagernet.database.RouteManager
                    val profile = routes.get(routes.activeRouteId()) ?: routes.current()
                    val rules = profile.rules.mapIndexedNotNull { index, rule ->
                        if (rule.disabled) return@mapIndexedNotNull null
                        val mode = when (rule.adblock_policy) {
                            "apply" -> R.string.route_adblock_apply
                            "bypass" -> R.string.route_adblock_bypass
                            else -> return@mapIndexedNotNull null
                        }
                        val state = if (io.nekohasekai.sagernet.route.RoutingAdblockPolicy.supports(rule))
                            getString(mode) else getString(R.string.adblock_routing_unsupported_short)
                        "${index + 1}. ${rule.name.ifBlank { getString(R.string.route_rule_title) }} — $state"
                    }
                    profile.name to rules
                }
                MaterialAlertDialogBuilder(this@AdBlockActivity)
                    .setTitle(lines.first)
                    .setMessage(lines.second.joinToString("\n").ifEmpty { getString(R.string.adblock_routing_none) })
                    .setPositiveButton(android.R.string.ok, null)
                    .present()
            }
        }

        val cnameSupported = AdBlockController.cnameSupported()
        st.switchCname.isEnabled = cnameSupported
        st.switchCname.isChecked = cnameSupported && DataStore.adblockCname
        if (!cnameSupported) st.textCnameDescription.setText(R.string.adblock_cname_core_required)
        st.switchCname.setOnCheckedChangeListener { _, checked ->
            AdBlockController.setCnameUncloaking(applicationContext, checked)
        }

        st.buttonTemporaryAllows.setOnClickListener { showTemporaryAllows() }
        st.buttonTemporaryAllows.isEnabled = AdBlockController.temporaryAllowSupported()

        st.switchDnsLogging.isChecked = AdBlockController.isLoggingEnabled()
        st.switchDnsLogging.setOnCheckedChangeListener { btn, checked ->
            binding.tabOverview.openLogging.visibility = if (checked) View.GONE else View.VISIBLE
            AdBlockController.setLoggingEnabled(checked)
        }

        val retentionDays = runCatching { DataStore.adblockLogRetentionDays }.getOrDefault(7)
        val retention = listOf(1, 7, 30, 0)
        bindChoice(st.selectLogRetention, R.string.adblock_settings_retention_title,
            retention.indexOf(retentionDays).takeIf { it >= 0 } ?: 1,
            listOf(R.string.adblock_settings_retention_24h, R.string.adblock_settings_retention_7d,
                R.string.adblock_settings_retention_30d, R.string.adblock_settings_retention_off).map { getString(it) }) {
            AdBlockController.setLogRetentionDays(applicationContext, retention[it])
        }

        st.btnTestDomain.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            runDomainRuleTest()
        }

        val currentInterval = runCatching { DataStore.adblockUpdateIntervalHours }.getOrDefault(24)
        val intervals = listOf(6, 12, 24, 48, 0)
        var intervalIndex = intervals.indexOf(currentInterval).takeIf { it >= 0 } ?: 2
        st.switchWifiOnly.isChecked = runCatching { DataStore.adblockUpdateWifiOnly }.getOrDefault(false)
        fun saveSchedule() {
            AdBlockController.setUpdateSchedule(applicationContext, intervals[intervalIndex], st.switchWifiOnly.isChecked)
        }
        bindChoice(st.selectUpdateInterval, R.string.adblock_settings_autoupdate_title, intervalIndex,
            listOf(R.string.adblock_settings_interval_6h, R.string.adblock_settings_interval_12h,
                R.string.adblock_settings_interval_24h, R.string.adblock_settings_interval_48h,
                R.string.adblock_settings_interval_manual).map { getString(it) }) {
            intervalIndex = it
            saveSchedule()
        }
        st.switchWifiOnly.setOnCheckedChangeListener { _, _ -> saveSchedule() }

        st.btnSyncCatalogNow.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            triggerManualSync()
        }

        st.btnBulkImport.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            showBulkImportDialog()
        }

        st.btnExportRules.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            lifecycleScope.launch(Dispatchers.IO) {
                val json = AdBlockController.exportConfigJson(applicationContext)
                withContext(Dispatchers.Main) {
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("V4War AdBlock Backup", json))
                    snackbar(R.string.adblock_export_copied).show()
                }
            }
        }

        st.btnResetAdBlock.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            showResetAdBlockDialog()
        }
    }

    private fun runDomainRuleTest() {
        val st = binding.tabSettings
        val raw = st.inputTestDomain.text?.toString().orEmpty().trim()
        st.textDomainTestResult.visibility = View.GONE
        lifecycleScope.launch(Dispatchers.IO) {
            val result = AdBlockController.testDomain(applicationContext, raw)
            withContext(Dispatchers.Main) {
                if (st.inputTestDomain.text?.toString()?.trim() != raw) return@withContext
                if (result == null) {
                    st.textDomainTestResult.visibility = View.GONE
                    snackbar(R.string.adblock_tester_invalid).show()
                    return@withContext
                }
                val ruleLabel = result.matchedRule ?: result.normalizedDomain
                val text = when (result.verdict) {
                    DomainMatchVerdict.ALLOWED_WHITELIST -> getString(R.string.adblock_tester_verdict_whitelist, ruleLabel)
                    DomainMatchVerdict.ALLOWED_CUSTOM -> getString(R.string.adblock_tester_verdict_custom_allow, ruleLabel)
                    DomainMatchVerdict.BLOCKED_CUSTOM -> getString(R.string.adblock_tester_verdict_custom_block, ruleLabel)
                    DomainMatchVerdict.BLOCKED_SECURITY -> getString(R.string.adblock_tester_verdict_security, ruleLabel)
                    DomainMatchVerdict.BLOCKED_AD -> getString(R.string.adblock_tester_verdict_ad, ruleLabel)
                    DomainMatchVerdict.ALLOWED_CLEAN -> getString(R.string.adblock_tester_verdict_clean)
                }
                val role = if (result.blocked) {
                    ExpressiveSettingsHelper.SemanticRole.ERROR
                } else {
                    ExpressiveSettingsHelper.SemanticRole.SUCCESS
                }
                val color = ExpressiveSettingsHelper.resolveSemanticColor(this@AdBlockActivity, role)
                st.textDomainTestResult.text = (listOf(text) + result.sourceLists).joinToString("\n")
                ExpressiveSettingsHelper.styleExpressiveBadge(st.textDomainTestResult, color, cornerRadiusDp = 12f)
                st.textDomainTestResult.visibility = View.VISIBLE
            }
        }
    }

    private fun showBulkImportDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.adblock_bulk_dialog_hint)
            minLines = 5
            maxLines = 10
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.adblock_bulk_dialog_title)
            .setView(android.widget.FrameLayout(this).apply {
                setPadding(dp(20), dp(12), dp(20), dp(8))
                ExpressiveSettingsHelper.styleExpressiveNestedBox(input, cornerRadiusDp = 16f, strokeAlpha = 160)
                input.textSize = 14f
                input.setPadding(dp(16), dp(14), dp(16), dp(14))
                addView(input, -1, -2)
            })
            .setPositiveButton(R.string.adblock_rule_add_btn) { _, _ ->
                val rawText = input.text?.toString().orEmpty()
                lifecycleScope.launch(Dispatchers.IO) {
                    val count = AdBlockController.importBulkRules(applicationContext, rawText)
                    withContext(Dispatchers.Main) {
                        if (count > 0) {
                            snackbar(getString(R.string.adblock_bulk_imported_fmt, count)).show()
                        } else {
                            snackbar(R.string.adblock_bulk_empty).show()
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog) }
        dialog.show()
    }

    private fun showResetAdBlockDialog() {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.adblock_reset_confirm_title)
            .setMessage(R.string.adblock_reset_confirm_msg)
            .setPositiveButton(R.string.adblock_tools_reset) { _, _ ->
                AdBlockController.resetToDefaults(applicationContext) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        displayPrefs.edit().clear().apply()
                        android.widget.Toast.makeText(this, R.string.adblock_reset_done, android.widget.Toast.LENGTH_SHORT).show()
                        finish()
                        startActivity(android.content.Intent(this, AdBlockActivity::class.java))
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog) }
        dialog.show()
    }

    private fun updateAppsBypassBadge() {
        val count = runCatching { DataStore.adblockBypassApps.size }.getOrDefault(0)
        val badge = binding.tabSettings.textAppsBypassBadge
        badge.text = getString(R.string.adblock_settings_apps_badge_fmt, count)
        val role = if (count > 0) {
            ExpressiveSettingsHelper.SemanticRole.INFO
        } else {
            ExpressiveSettingsHelper.SemanticRole.NEUTRAL
        }
        val color = ExpressiveSettingsHelper.resolveSemanticColor(this, role)
        ExpressiveSettingsHelper.styleExpressiveBadge(badge, color, cornerRadiusDp = 10f)
    }

    private fun renderProtectionBadge(level: String) {
        val levelLabel = when (level) {
            AdBlockController.PROTECTION_BASIC -> getString(R.string.adblock_settings_protection_basic)
            AdBlockController.PROTECTION_STRICT -> getString(R.string.adblock_settings_protection_strict)
            else -> getString(R.string.adblock_settings_protection_standard)
        }
        binding.tabOverview.badgeProtectionLevel.text = levelLabel
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        binding.tabOverview.badgeProtectionLevel.setTextColor(accent)
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AdBlockController.isUpdating.collectLatest { updating ->
                        binding.progressAdBlock.visibility = if (updating) View.VISIBLE else View.GONE
                        binding.tabOverview.btnUpdateNow.isEnabled = !updating
                        binding.tabSettings.btnSyncCatalogNow.isEnabled = !updating
                        binding.tabLists.syncFilters.isEnabled = !updating
                    }
                }
                launch {
                    AdBlockController.stats.collectLatest { stats ->
                        renderOverviewStats(stats)
                    }
                }
                launch {
                    AdBlockController.pausedUntilMs.collectLatest {
                        renderOverviewStats(AdBlockController.stats.value)
                    }
                }
                launch {
                    combine(chartRange, showingAnalysis) { range, visible -> range.takeIf { visible } }
                        .collectLatest { range ->
                            if (range == null) return@collectLatest
                            val history = ActivityHistory()
                            var lastRevision = -1L
                            var lastMinute = -1L
                            while (isActive) {
                                val now = System.currentTimeMillis()
                                val revision = logRevision
                                if (lastRevision != revision || lastMinute != now / 60_000) {
                                    val current = withContext(Dispatchers.IO) {
                                        history.read(db.dnsLogDao(), range, now)
                                    }
                                    renderAnalytics(current)
                                    lastRevision = revision
                                    lastMinute = now / 60_000
                                }
                                delay(1500L)
                            }
                        }
                }
                launch {
                    db.filterListDao().observeAll().collectLatest { lists ->
                        allFilterLists = lists
                        renderFilterLists()
                        renderCategorySummary(lists)
                    }
                }
                launch {
                    db.customRuleDao().observeAll().collectLatest { rules ->
                        allCustomRules = rules
                        renderRulesList()
                    }
                }
                launch {
                    db.whitelistDao().observeAll().collectLatest { wl ->
                        allWhitelistDomains = wl
                        renderCuratedPassthroughCard(wl)
                        renderRulesList()
                    }
                }
                launch {
                    db.dnsLogDao().observeRecent(1).collectLatest { logRevision++ }
                }
                launch {
                    showingLogs.collectLatest { visible ->
                        if (!visible) return@collectLatest
                        binding.tabLogs.logLoading.visibility = View.VISIBLE
                        binding.tabLogs.textLogsEmpty.visibility = View.GONE
                        binding.tabLogs.logScope.visibility = if (logScope != null) View.VISIBLE else View.GONE
                        binding.tabLogs.btnClearLogs.visibility = if (logScope == null) View.VISIBLE else View.GONE
                        val index = LogIndex()
                        var previous = -1L
                        var minute = -1L
                        try {
                            while (isActive) {
                                val revision = logRevision
                                val now = System.currentTimeMillis() / 60_000
                                if (previous != revision || minute != now) {
                                    allDnsLogs = withContext(Dispatchers.IO) { index.read(db.dnsLogDao()) }
                                    renderDnsLogs()
                                    previous = revision
                                    minute = now
                                }
                                delay(1200)
                            }
                        } finally {
                            logJob?.cancel()
                            allDnsLogs = emptyList()
                            dnsLogAdapter.submitList(null)
                        }
                    }
                }
                launch {
                    while (isActive) {
                        withContext(Dispatchers.IO) {
                            AdBlockController.refreshStats(applicationContext)
                        }
                        delay(1500L)
                    }
                }
            }
        }
    }

    private fun renderOverviewStats(stats: AdBlockStats) {
        val ov = binding.tabOverview
        val numFmt = NumberFormat.getIntegerInstance()

        if (ov.switchAdBlockMaster.isChecked != stats.enabled) {
            ov.switchAdBlockMaster.setOnCheckedChangeListener(null)
            ov.switchAdBlockMaster.isChecked = stats.enabled
            ov.switchAdBlockMaster.setOnCheckedChangeListener { buttonView, isChecked ->
                lifecycleScope.launch(Dispatchers.IO) {
                    AdBlockController.setEnabled(applicationContext, isChecked)
                }
            }
        }

        binding.tabSettings.settingsMaster.isChecked = stats.enabled
        val vpnConnected = DataStore.serviceState.connected
        val (badgeRes, role) = when {
            stats.enabled && vpnConnected && stats.coreBound && !stats.ruleLoadFailed && !stats.rulesPending -> R.string.adblock_status_active to ExpressiveSettingsHelper.SemanticRole.SUCCESS
            stats.enabled -> R.string.adblock_status_standby to ExpressiveSettingsHelper.SemanticRole.INFO
            else -> R.string.adblock_status_paused to ExpressiveSettingsHelper.SemanticRole.NEUTRAL
        }
        val badgeColor = ExpressiveSettingsHelper.resolveSemanticColor(this, role)
        ov.badgeAdBlockState.setTextColor(badgeColor)
        ov.badgeAdBlockState.text = (if (resources.configuration.screenWidthDp < 360) "" else "●  ") + getString(badgeRes).lowercase(java.util.Locale.getDefault()).replaceFirstChar { it.titlecase() }
        val currentLevel = runCatching { DataStore.adblockProtectionLevel }.getOrDefault(AdBlockController.PROTECTION_STANDARD)
        renderProtectionBadge(currentLevel)

        val pausedUntil = AdBlockController.pausedUntilMs.value
        val now = System.currentTimeMillis()
        when {
            pausedUntil > now -> {
                val timeStr = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(pausedUntil))
                ov.btnPauseTemp.icon = null
                ov.btnPauseTemp.text = timeStr
                ov.btnPauseTemp.contentDescription = getString(R.string.adblock_paused_until_fmt, timeStr)
                ov.layoutHeroPauseAction.visibility = View.VISIBLE
            }
            stats.enabled -> {
                ov.btnPauseTemp.text = null
                ov.btnPauseTemp.setIconResource(R.drawable.ic_baseline_pause_24)
                ov.btnPauseTemp.contentDescription = getString(R.string.adblock_pause_btn)
                ov.layoutHeroPauseAction.visibility = View.VISIBLE
            }
            else -> {
                ov.layoutHeroPauseAction.visibility = View.GONE
            }
        }

        ov.textBlockedCount.text = numFmt.format(stats.blockedQueries)
        ov.textBlockRate.text = getString(R.string.adblock_stat_block_rate, stats.blockRatePercent)
        ov.progressBlockRate.progress = stats.blockRatePercent.coerceIn(0, 100)
        ov.textTotalQueries.text = numFmt.format(stats.totalQueries)
        ov.textCoreEngineStatus.text = if (stats.enabled && vpnConnected && stats.ruleLoadFailed) {
            getString(R.string.adblock_rule_load_failed)
        } else if (stats.enabled && vpnConnected && stats.rulesPending) {
            getString(R.string.adblock_rule_load_pending)
        } else if (stats.enabled && stats.coreBound && vpnConnected) {
            getString(R.string.adblock_vpn_guard)
        } else if (vpnConnected) {
            getString(R.string.adblock_vpn_connected)
        } else {
            getString(R.string.adblock_vpn_idle)
        }
        ov.textActiveRules.text = numFmt.format(stats.activeBlockRuleCount)
        ov.textWhitelistCount.text = numFmt.format(stats.whitelistCount + stats.customAllowCount)

        ov.textLastUpdated.text = if (stats.lastUpdatedMs > 0L) {
            val rel = DateUtils.getRelativeTimeSpanString(
                stats.lastUpdatedMs,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
            )
            getString(R.string.adblock_last_updated_fmt, rel)
        } else {
            getString(R.string.adblock_never_updated)
        }

        val errorColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        ov.textBlockedCount.setTextColor(errorColor)
    }

    private var rankedApps: List<AppBlocks>? = null

    private suspend fun renderRanking(apps: List<AppBlocks>, accent: Int) {
        if (apps == rankedApps) return
        val entries = withContext(Dispatchers.IO) {
            apps.map { app ->
                val info = try {
                    packageManager.getApplicationInfo(app.packageName, 0)
                } catch (_: android.content.pm.PackageManager.NameNotFoundException) { null }
                val name = runCatching { info?.loadLabel(packageManager) }.getOrNull() ?: app.packageName.ifBlank { getString(R.string.route_rule_unknown_apps) }
                Triple(name, runCatching { info?.loadIcon(packageManager) }.getOrNull(), app.count)
            }
        }
        val container = binding.tabOverview.appRanking
        container.removeAllViews()
        val colors = listOf(null, ExpressiveSettingsHelper.SemanticRole.SUCCESS,
            ExpressiveSettingsHelper.SemanticRole.INFO, ExpressiveSettingsHelper.SemanticRole.WARNING,
            ExpressiveSettingsHelper.SemanticRole.NEUTRAL)
        for ((index, entry) in entries.withIndex()) {
            val (name, icon, count) = entry
            val barColor = colors.getOrNull(index)?.let {
                ColorUtils.blendARGB(accent, ExpressiveSettingsHelper.resolveSemanticColor(this, it), .76f)
            } ?: accent
            val row = LinearLayout(this).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            row.addView(android.widget.ImageView(this).apply {
                if (icon != null) setImageDrawable(icon) else {
                    setImageResource(R.drawable.ic_baseline_layers_24)
                    setColorFilter(accent)
                }
            }, dp(32), dp(32))
            val body = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
                addView(android.widget.TextView(context).apply { text = name })
                addView(android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = apps.first().count
                    progress = count
                    progressTintList = ColorStateList.valueOf(barColor)
                    progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 32))
                }, -1, dp(10))
            }
            row.addView(body, android.widget.LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = NumberFormat.getIntegerInstance().format(count)
                gravity = Gravity.END
                minWidth = dp(44)
                setTextColor(binding.tabOverview.textActiveRules.currentTextColor)
            })
            val pkg = apps[index].packageName
            row.setOnClickListener {
                openBlockedLogs(LogScope(name.toString(), chartRange.value, packageName = pkg))
            }
            container.addView(row)
        }
        rankedApps = apps
    }

    private suspend fun renderAnalytics(analytics: AdBlockAnalytics) {
        val ov = binding.tabOverview
        val numFmt = NumberFormat.getIntegerInstance()
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val errorColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val secondaryColor = ov.textBlockRate.currentTextColor

        chartSummary = analytics
        ov.chartActivity.setChartData(
            buckets = analytics.buckets.takeIf { analytics.total > 0 }.orEmpty(),
            isHourly = chartRange.value == ChartRange.HOURS_24,
            accentColor = secondaryColor,
            blockedColor = accent,
            labelColor = secondaryColor,
            emptyMessage = getString(R.string.adblock_chart_empty),
        )
        ov.chartActivity.visibility = if (analytics.total == 0) View.GONE else View.VISIBLE
        ov.chartEmpty.visibility = if (analytics.total == 0) View.VISIBLE else View.GONE
        ov.noApps.setText(R.string.adblock_no_blocks)
        ov.noApps.visibility = if (analytics.apps.isEmpty()) View.VISIBLE else View.GONE
        renderRanking(analytics.apps, accent)
        // Render Block Reasons bars
        ov.containerBlockReasons.removeAllViews()
        val reasons = analytics.blockReasons
        ov.textBlockReasonsEmpty.visibility = if (reasons.isEmpty()) View.VISIBLE else View.GONE
        val reasonSum = reasons.sumOf { it.count }.coerceAtLeast(1)
        val warningColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val infoColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)

        for (stat in reasons.take(5)) {
            val pct = NumberFormat.getPercentInstance().apply { maximumFractionDigits = 2 }
                .format(stat.count.toDouble() / reasonSum)
            val label = when (stat.reason.lowercase()) {
                "security" -> getString(R.string.adblock_cat_security)
                "custom" -> getString(R.string.adblock_cat_custom)
                else -> getString(R.string.adblock_cat_ads)
            }
            val barColor = when (stat.reason.lowercase()) {
                "security" -> errorColor
                "custom" -> infoColor
                else -> warningColor
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(6))
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleTv = TextView(this).apply {
                text = label
                textSize = 12.5f
                setTextColor(ov.textActiveRules.currentTextColor)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val countTv = TextView(this).apply {
                text = "${numFmt.format(stat.count)} ($pct)"
                textSize = 12f
                setTextColor(secondaryColor)
            }
            header.addView(titleTv)
            header.addView(countTv)
            row.addView(header)

            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = reasonSum
                progress = stat.count
                progressTintList = android.content.res.ColorStateList.valueOf(barColor)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(
                    ColorUtils.setAlphaComponent(barColor, 40),
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(6),
                ).apply { topMargin = dp(4) }
            }
            row.addView(bar)
            ov.containerBlockReasons.addView(row)
        }

        // Render Top Blocked Domains
        ov.containerTopDomains.removeAllViews()
        val top = analytics.topBlockedDomains
        ov.textTopDomainsEmpty.visibility = if (top.isEmpty()) View.VISIBLE else View.GONE
        top.forEachIndexed { idx, item ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
            }
            row.addView(TextView(this).apply {
                text = (idx + 1).toString()
                gravity = Gravity.CENTER
                textSize = 12f
                ExpressiveSettingsHelper.styleExpressiveBadge(this, if (idx < 3) accent else secondaryColor, cornerRadiusDp = 10f)
            }, dp(30), dp(30))
            val body = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                addView(TextView(context).apply {
                    text = item.domain
                    textSize = 14f
                    setTextColor(ov.textActiveRules.currentTextColor)
                })
                addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = top.first().count
                    progress = item.count
                    progressTintList = ColorStateList.valueOf(accent)
                    progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 32))
                }, -1, dp(10))
            }
            row.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = numFmt.format(item.count)
                textSize = 14f
                setTextColor(accent)
            })
            row.setOnClickListener {
                openBlockedLogs(LogScope(item.domain, chartRange.value, domain = item.domain))
            }
            ov.containerTopDomains.addView(row)
        }
    }

    private fun renderCategorySummary(lists: List<FilterListEntity>) {
        val active = lists.filter { it.enabled }
        val failures = active.filter { it.lastError.isNotBlank() }
        val ov = binding.tabOverview
        ov.filterTotals.text = getString(R.string.adblock_tab_lists) + " · " +
            getString(R.string.adblock_list_count_fmt, lists.size, active.size)
        ov.filterProgress.max = lists.size.coerceAtLeast(1)
        ov.filterProgress.progress = active.size
        ov.filterErrors.visibility = if (failures.isEmpty()) View.GONE else View.VISIBLE
        ov.filterErrors.text = if (failures.isEmpty()) "" else
            getString(R.string.adblock_list_update_failed) + "\n" + failures.joinToString { it.name }
        ov.categoryRows.removeAllViews()
        val groups = active.groupBy { it.category }
        if (groups.isEmpty()) {
            ov.categoryRows.addView(TextView(this).apply { setText(R.string.adblock_no_filter_results) })
        }
        for ((category, sources) in groups.entries.sortedByDescending { it.value.size }) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(50)
            }
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(9), dp(10), dp(9))
                addView(TextView(context).apply {
                    setText(category.labelRes())
                    textSize = 14f
                    setTextColor(ov.textActiveRules.currentTextColor)
                })
                addView(TextView(context).apply {
                    text = sources.joinToString(" · ") { it.name }
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    textSize = 12f
                    setTextColor(ov.textLastUpdated.currentTextColor)
                })
                addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = active.size
                    progress = sources.size
                    progressTintList = ov.filterProgress.progressTintList
                    progressBackgroundTintList = ov.filterProgress.progressBackgroundTintList
                }, -1, dp(10))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = sources.size.toString()
                setTextColor(ExpressiveSettingsHelper.resolveAccentColor(context))
                setPadding(dp(12), dp(4), dp(12), dp(4))
                ExpressiveSettingsHelper.styleExpressiveBadge(this, currentTextColor, cornerRadiusDp = 12f)
            })
            row.addView(android.widget.ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_right_24)
                setColorFilter(ov.textLastUpdated.currentTextColor)
            }, dp(24), dp(20))
            row.setOnClickListener {
                ov.cardFilterHealth.performClick()
                selectedListCategory = category
                renderFilterLists()
            }
            ov.categoryRows.addView(row)
        }
    }

    private fun renderFilterLists() {
        val lt = binding.tabLists
        lt.layoutFilterSearch.hint = getString(R.string.adblock_list_search_hint, allFilterLists.size)
        lt.listFilter.setText(selectedListCategory?.labelRes() ?: R.string.adblock_cat_all)
        val filtered = allFilterLists.visibleFilters(selectedListCategory, filterSearchQuery, activeOnly)
        val enabled = allFilterLists.filter { it.enabled }
        lt.catalogRules.text = NumberFormat.getIntegerInstance().format(enabled.sumOf { it.ruleCount.toLong() })
        lt.activeOnly.text = getString(R.string.home_hotspot_active) + " · " + enabled.size
        lt.activeOnly.isSelected = activeOnly
        lt.activeOnly.setIconResource(if (activeOnly) R.drawable.ic_baseline_check_circle_24 else 0)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        lt.activeOnly.backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, if (activeOnly) 58 else 22))
        lt.noFilterResults.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        filterListAdapter.submitList(filtered) {
            val boundary = filtered.indexOfFirst { !it.enabled }
            setOf(0, boundary - 1, boundary, filtered.lastIndex).filter { it in filtered.indices }
                .forEach { filterListAdapter.notifyItemChanged(it, "edges") }
        }
        lt.textFilterListCount.text = getString(
            R.string.adblock_list_count_fmt,
            filtered.size,
            filtered.count { it.enabled },
        )
    }

    private fun renderCuratedPassthroughCard(whitelist: List<WhitelistDomainEntity>) {
        val rt = binding.tabRules
        val curated = whitelist.filter { it.isCuratedPassthrough }
        val anyEnabled = curated.any { it.enabled }
        rt.textCuratedDesc.text = getString(R.string.adblock_curated_desc, curated.size)

        rt.switchCuratedPassthrough.setOnCheckedChangeListener(null)
        rt.switchCuratedPassthrough.isChecked = anyEnabled
        rt.switchCuratedPassthrough.setOnCheckedChangeListener { btn, checked ->
            AdBlockController.toggleCuratedPassthrough(applicationContext, checked)
        }
    }

    private fun renderRulesList() {
        val items = buildList {
            when (rulesFilterMode) {
                RulesFilterMode.ALL -> {
                    allCustomRules.forEach { add(RuleListEntry.CustomRuleItem(it)) }
                    allWhitelistDomains.filter { !it.isCuratedPassthrough }.forEach { add(RuleListEntry.WhitelistItem(it)) }
                }
                RulesFilterMode.BLOCK -> {
                    allCustomRules.filter { it.type == CustomRuleType.BLOCK }.forEach { add(RuleListEntry.CustomRuleItem(it)) }
                }
                RulesFilterMode.ALLOW -> {
                    allCustomRules.filter { it.type == CustomRuleType.ALLOW }.forEach { add(RuleListEntry.CustomRuleItem(it)) }
                }
                RulesFilterMode.WHITELIST -> {
                    allWhitelistDomains.forEach { add(RuleListEntry.WhitelistItem(it)) }
                }
            }
        }
        rulesAdapter.submitList(items)
        binding.tabRules.textRulesEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openBlockedLogs(scope: LogScope) {
        val lg = binding.tabLogs
        binding.tabOverview.chartActivity.clearSelection()
        logScope = scope
        lg.inputLogSearch.text?.clear()
        lg.chipGroupLogFilter.check(R.id.chipLogBlocked)
        logFilterMode = LogFilterMode.BLOCKED
        lg.logLoading.visibility = View.VISIBLE
        lg.textLogsEmpty.visibility = View.GONE
        lg.logCount.text = ""
        binding.tabAdBlock.getTabAt(2)?.select()
        lg.recyclerDnsLogs.scrollToPosition(0)
    }

    private fun clearLogScope() {
        logScope = null
        binding.tabLogs.inputLogSearch.text?.clear()
        binding.tabLogs.chipGroupLogFilter.check(R.id.chipLogAll)
        renderDnsLogs()
    }

    private fun renderDnsLogs() {
        if (!showingLogs.value) return
        val lg = binding.tabLogs
        val scope = logScope
        lg.logScope.visibility = if (scope == null) View.GONE else View.VISIBLE
        lg.btnClearLogs.visibility = if (scope == null) View.VISIBLE else View.GONE
        if (scope != null) {
            val period = when (scope.range) {
                ChartRange.HOURS_24 -> R.string.adblock_chart_24h
                ChartRange.DAYS_7 -> R.string.adblock_chart_7d
                ChartRange.DAYS_30 -> R.string.adblock_chart_30d
            }
            lg.logScope.text = scope.label + "  ·  " + getString(period)
        }
        val q = logSearchQuery
        val rows = allDnsLogs
        val blocked = when (logFilterMode) {
            LogFilterMode.BLOCKED -> true
            LogFilterMode.ALLOWED -> false
            LogFilterMode.ALL -> null
        }
        logJob?.cancel()
        logJob = lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val filtered = withContext(Dispatchers.Default) {
                val labels = mutableMapOf<String, String>()
                rows.asSequence().filter { row ->
                    row.matches(scope, blocked, now) && (q.isEmpty() ||
                        row.log.domain.contains(q, true) || row.packageName.contains(q, true) ||
                        row.reason.contains(q, true) ||
                        labels.getOrPut(row.reason) { reasonLabel(row.reason) }.contains(q, true))
                }.map { it.log }.toList()
            }
            lg.logLoading.visibility = View.GONE
            lg.logCount.text = getString(R.string.adblock_tab_logs) + " · " +
                NumberFormat.getIntegerInstance().format(filtered.size)
            lg.textLogsEmpty.setText(if (scope != null || q.isNotEmpty() || blocked != null)
                R.string.adblock_chart_empty else R.string.adblock_log_empty)
            lg.textLogsEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            dnsLogAdapter.submitList(filtered)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}