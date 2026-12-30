package io.nekohasekai.sagernet.ui.adblock

import android.content.ClipData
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
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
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

    private enum class ChartRange {
        HOURS_24,
        DAYS_7,
        DAYS_30,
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
    private var selectedListCategory: FilterCategory? = null
    private var filterSearchQuery: String = ""

    private var allCustomRules: List<CustomRuleEntity> = emptyList()
    private var allWhitelistDomains: List<WhitelistDomainEntity> = emptyList()
    private var rulesFilterMode: RulesFilterMode = RulesFilterMode.ALL

    private var allDnsLogs: List<DnsLogEntity> = emptyList()
    private var logSearchQuery: String = ""
    private var logFilterMode: LogFilterMode = LogFilterMode.ALL

    private var chartRange: ChartRange = ChartRange.HOURS_24
    private var latestAnalytics: AdBlockAnalytics = AdBlockAnalytics()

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
        )
        styleUi()
        setupTabs()
        setupOverviewTab()
        setupListsTab()
        setupRulesTab()
        setupAppsTab()
        setupLogsTab()
        setupSettingsTab()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isShowingAppsSubView) {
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

    private fun styleUi() {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val errorColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        binding.progressAdBlock.setIndicatorColor(accent)
        binding.progressAdBlock.trackColor = ColorUtils.setAlphaComponent(accent, 45)

        ExpressiveSettingsHelper.styleExpressiveTabs(binding.adblockTabContainer, binding.tabAdBlock)

        // Overview tab
        val ov = binding.tabOverview
        ov.scrollOverview.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardHeroStatus, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardStatsBento, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardCategories, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardActivityChart, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardBlockReasons, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardTopDomains, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.applySquircleIcon(ov.iconAdBlockHero, R.drawable.ic_baseline_security_24, sizeDp = 46, iconSizeDp = 24)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(ov.boxStatBlocked, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(ov.boxStatQueries, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(ov.boxStatRules, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(ov.boxStatWhitelist, cornerRadiusDp = 14f, strokeAlpha = 160)
        val successColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.SUCCESS)
        val infoColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)
        ov.iconStatBlocked.setColorFilter(errorColor)
        ov.iconStatQueries.setColorFilter(accent)
        ov.iconStatRules.setColorFilter(infoColor)
        ov.iconStatWhitelist.setColorFilter(successColor)
        ov.progressBlockRate.progressTintList = ColorStateList.valueOf(errorColor)
        ov.progressBlockRate.progressBackgroundTintList = ColorStateList.valueOf(
            ColorUtils.setAlphaComponent(accent, 36),
        )
        ExpressiveSettingsHelper.styleOutlinedButton(ov.btnPauseTemp)
        ExpressiveSettingsHelper.stylePrimaryButton(ov.btnUpdateNow)
        ExpressiveSettingsHelper.styleOutlinedButton(ov.btnResetStats)
        styleSegmentedToggleGroup(ov.toggleChartRange)
        ov.textLegendTotal.setTextColor(accent)
        ov.textLegendBlocked.setTextColor(errorColor)

        // Filters sub-toggle (Lists vs Rules)
        styleSegmentedToggleGroup(binding.toggleFiltersSubTab)

        // Lists tab
        val lt = binding.tabLists
        lt.recyclerFilterLists.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(lt.cardFilterSearch, cornerRadiusDp = 18f)
        ExpressiveSettingsHelper.stylePrimaryButton(lt.btnAddFilterUrl)
        ExpressiveSettingsHelper.styleExpressiveChips(lt.chipGroupListCategory)

        // Rules tab
        val rt = binding.tabRules
        rt.recyclerRules.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(rt.cardCuratedPassthrough, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(rt.cardAddRule, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.applySquircleIcon(rt.iconCuratedPassthrough, R.drawable.ic_baseline_check_circle_24, sizeDp = 38, iconSizeDp = 20)
        ExpressiveSettingsHelper.stylePrimaryButton(rt.btnAddRule)
        styleSegmentedToggleGroup(rt.toggleAddMode)
        styleSegmentedToggleGroup(rt.toggleRulesFilter)

        // Apps sub-view
        val ap = binding.tabApps
        ap.recyclerApps.applyListInsets()
        ExpressiveSettingsHelper.styleOutlinedButton(ap.btnAppsBackToSettings)
        ExpressiveSettingsHelper.styleExpressiveCard(ap.cardAppsSearch, cornerRadiusDp = 18f)
        ExpressiveSettingsHelper.styleOutlinedButton(ap.btnAppSortToggle)
        ExpressiveSettingsHelper.styleExpressiveChips(ap.chipGroupAppsFilter)
        ap.progressAppsLoading.setIndicatorColor(accent)
        ap.progressAppsLoading.trackColor = ColorUtils.setAlphaComponent(accent, 45)

        // Logs tab
        val lg = binding.tabLogs
        lg.recyclerDnsLogs.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(lg.cardLogSearch, cornerRadiusDp = 18f)
        ExpressiveSettingsHelper.styleOutlinedButton(lg.btnClearLogs)
        ExpressiveSettingsHelper.styleExpressiveChips(lg.chipGroupLogFilter)

        // Settings tab
        val st = binding.tabSettings
        st.scrollAdBlockSettings.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardProtectionLevel, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardAppManagement, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardAdvancedSettings, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardDomainTester, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardAutoUpdate, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(st.cardBackupTools, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.applySquircleIcon(st.iconAppManagement, R.drawable.ic_navigation_apps, sizeDp = 38, iconSizeDp = 20)
        ExpressiveSettingsHelper.applySquircleIcon(st.iconDohBypass, R.drawable.ic_baseline_https_24, sizeDp = 36, iconSizeDp = 18)
        ExpressiveSettingsHelper.applySquircleIcon(st.iconDnsLogging, R.drawable.ic_action_dns, sizeDp = 36, iconSizeDp = 18)
        styleSegmentedToggleGroup(st.toggleProtection)
        styleSegmentedToggleGroup(st.toggleLogRetention)
        styleSegmentedToggleGroup(st.toggleUpdateInterval)
        ExpressiveSettingsHelper.stylePrimaryButton(st.btnTestDomain)
        ExpressiveSettingsHelper.stylePrimaryButton(st.btnSyncCatalogNow)
        ExpressiveSettingsHelper.styleOutlinedButton(st.btnBulkImport)
        ExpressiveSettingsHelper.styleOutlinedButton(st.btnExportRules)
        ExpressiveSettingsHelper.styleOutlinedButton(st.btnResetAdBlock)
        st.btnResetAdBlock.setTextColor(errorColor)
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
        tabs.addTab(tabs.newTab().setText(R.string.adblock_tab_overview))
        tabs.addTab(tabs.newTab().setText(R.string.adblock_tab_lists))
        tabs.addTab(tabs.newTab().setText(R.string.adblock_tab_logs))
        tabs.addTab(tabs.newTab().setText(R.string.adblock_tab_settings))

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
            lifecycleScope.launch(Dispatchers.IO) {
                AdBlockController.clearStats(applicationContext)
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

        ov.toggleChartRange.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            HapticHelper.perform(this, ov.toggleChartRange, HapticHelper.HapticKind.SELECTION)
            chartRange = when (checkedId) {
                R.id.btnChart7d -> ChartRange.DAYS_7
                R.id.btnChart30d -> ChartRange.DAYS_30
                else -> ChartRange.HOURS_24
            }
            renderAnalytics(latestAnalytics)
        }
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
            .setItems(options) { _, which ->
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
                    snackbar("Filter update failed").show()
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
                AdBlockController.deleteCustomFilterList(applicationContext, item.id)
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

        lt.chipGroupListCategory.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull()
            selectedListCategory = when (id) {
                R.id.chipListAds -> FilterCategory.ADS
                R.id.chipListTrackers -> FilterCategory.PRIVACY
                R.id.chipListSecurity -> FilterCategory.SECURITY
                R.id.chipListAnnoyances -> FilterCategory.ANNOYANCES
                R.id.chipListSocial -> FilterCategory.SOCIAL
                R.id.chipListRegional -> FilterCategory.REGIONAL
                R.id.chipListOther -> FilterCategory.OTHER
                R.id.chipListCustom -> FilterCategory.CUSTOM
                else -> null
            }
            renderFilterLists()
        }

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
            .setPositiveButton(R.string.adblock_rule_add_btn) { _, _ ->
                val name = dialogBinding.inputCustomListName.text?.toString().orEmpty().trim()
                val url = dialogBinding.inputCustomListUrl.text?.toString().orEmpty().trim()
                val category = when (dialogBinding.chipGroupCustomCategory.checkedChipId) {
                    R.id.chipDialogAds -> FilterCategory.ADS
                    R.id.chipDialogTrackers -> FilterCategory.PRIVACY
                    R.id.chipDialogSecurity -> FilterCategory.SECURITY
                    R.id.chipDialogRegional -> FilterCategory.REGIONAL
                    else -> FilterCategory.CUSTOM
                }
                if (name.isEmpty() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
                    snackbar(R.string.adblock_list_invalid).show()
                    return@setPositiveButton
                }
                AdBlockController.addCustomFilterList(applicationContext, name, url, category) { result ->
                    runOnUiThread {
                        if (result.isSuccess) {
                            snackbar(R.string.adblock_list_added).show()
                        } else {
                            snackbar(result.exceptionOrNull()?.message ?: getString(R.string.adblock_list_invalid)).show()
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener { ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog) }
        dialog.show()
    }

    private fun setupRulesTab() {
        val rt = binding.tabRules
        rulesAdapter = RuleOrWhitelistAdapter(
            onToggleRule = { rule, enabled ->
                AdBlockController.toggleCustomRule(applicationContext, rule.id, enabled)
            },
            onDeleteRule = { rule ->
                AdBlockController.deleteCustomRule(applicationContext, rule.id)
            },
            onToggleWhitelist = { entry, enabled ->
                AdBlockController.toggleWhitelistDomain(applicationContext, entry.domain, enabled)
            },
            onDeleteWhitelist = { entry ->
                AdBlockController.deleteWhitelistDomain(applicationContext, entry.domain)
            },
        )
        rt.recyclerRules.layoutManager = LinearLayoutManager(this)
        rt.recyclerRules.adapter = rulesAdapter

        rt.switchCuratedPassthrough.setOnCheckedChangeListener { btn, checked ->
            AdBlockController.toggleCuratedPassthrough(applicationContext, checked)
        }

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

        ap.chipGroupAppsFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            appsFilterMode = when (checkedIds.firstOrNull()) {
                R.id.chipAppsSystem -> AppsFilterMode.SYSTEM
                R.id.chipAppsBypassed -> AppsFilterMode.BYPASSED
                R.id.chipAppsAll -> AppsFilterMode.ALL
                else -> AppsFilterMode.USER
            }
            renderAppsList()
        }

        ap.btnAppSortToggle.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            sortAppsByBypassed = !sortAppsByBypassed
            ap.btnAppSortToggle.setText(
                if (sortAppsByBypassed) R.string.adblock_apps_sort_bypassed else R.string.adblock_apps_sort_name,
            )
            renderAppsList()
        }
    }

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
            .setItems(choices.map { getString(it) }.toTypedArray()) { _, which ->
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
                            .show()
                    } else {
                        MaterialAlertDialogBuilder(this)
                            .setTitle(log.domain)
                            .setItems(arrayOf(getString(R.string.adblock_allow_this_app, pkg), getString(R.string.adblock_allow_all_apps))) { _, scope ->
                                grant(if (scope == 0) pkg else "")
                            }
                            .show()
                    }
                }
            }.show()
    }

    private fun showLogDetails(log: DnsLogEntity) {
        lifecycleScope.launch {
            val details = AdblockLogDetails.fromLog(log)
            val sources = if (details == null) emptyList() else withContext(Dispatchers.IO) {
                FilterListUpdater.sourcesForLoggedRule(applicationContext, details, log.domain)
            }
            val lines = buildList {
                val reason = details?.reason ?: log.blockReason
                if (reason.isNotBlank()) add(getString(R.string.adblock_log_reason_detail,
                    if (reason == "temporary_allow") getString(R.string.adblock_temporary_title) else reason))
                details?.let {
                    val stage = when (it.stage) {
                        "dns" -> R.string.adblock_log_stage_dns
                        "tcp" -> R.string.adblock_log_stage_tcp
                        "udp" -> R.string.adblock_log_stage_udp
                        else -> null
                    }
                    if (stage != null) add(getString(stage))
                    if (it.cnameTarget.isNotBlank()) add(getString(R.string.adblock_cname_log_fmt, it.cnameTarget, it.reason))
                    if (it.rule.isNotBlank()) add(getString(R.string.adblock_log_rule_detail, it.rule))
                    if (it.packageName.isNotBlank()) add(getString(R.string.adblock_log_app_detail, it.packageName))
                    if (it.routePolicy.isNotBlank()) add(getString(R.string.adblock_log_route_detail, it.routePolicy))
                    if (it.outbound.isNotBlank()) add(getString(R.string.adblock_log_outbound_detail, it.outbound))
                    if (sources == null) add(getString(R.string.adblock_log_source_expired))
                    else if (sources.isNotEmpty()) add(getString(R.string.adblock_log_source_detail, sources.joinToString(", ")))
                }
            }
            MaterialAlertDialogBuilder(this@AdBlockActivity).setTitle(log.domain)
                .setMessage(lines.joinToString("\n"))
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.adblock_log_copy_domain) { _, _ ->
                    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Domain", log.domain))
                    snackbar(R.string.adblock_domain_copied).show()
                }.show()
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
            val labels = android.widget.ArrayAdapter<String>(this@AdBlockActivity, android.R.layout.simple_list_item_1)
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
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
            val dialog = builder.show()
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
            onQuickToggle = { log ->
                if (log.blocked) showAllowOptions(log)
                else setPermanentLogRule(log)
            },
            onDetails = ::showLogDetails,
        )
        lg.recyclerDnsLogs.layoutManager = LinearLayoutManager(this)
        lg.recyclerDnsLogs.adapter = dnsLogAdapter

        lg.inputLogSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                logSearchQuery = s?.toString()?.trim()?.lowercase().orEmpty()
                renderDnsLogs()
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        lg.chipGroupLogFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            logFilterMode = when (checkedIds.firstOrNull()) {
                R.id.chipLogBlocked -> LogFilterMode.BLOCKED
                R.id.chipLogAllowed -> LogFilterMode.ALLOWED
                else -> LogFilterMode.ALL
            }
            renderDnsLogs()
        }

        lg.btnClearLogs.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            AdBlockController.clearLogs(applicationContext)
        }
    }

    private fun setupSettingsTab() {
        val st = binding.tabSettings

        st.cardAppManagement.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            openAppsSubView()
        }
        updateAppsBypassBadge()

        val currentLevel = runCatching { DataStore.adblockProtectionLevel }.getOrDefault(AdBlockController.PROTECTION_STANDARD)
        val protectionBtnId = when (currentLevel) {
            AdBlockController.PROTECTION_BASIC -> R.id.btnProtectBasic
            AdBlockController.PROTECTION_STRICT -> R.id.btnProtectStrict
            else -> R.id.btnProtectStandard
        }
        st.toggleProtection.check(protectionBtnId)
        updateProtectionDescription(currentLevel)

        st.toggleProtection.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            HapticHelper.perform(this, st.toggleProtection, HapticHelper.HapticKind.SELECTION)
            val newLevel = when (checkedId) {
                R.id.btnProtectBasic -> AdBlockController.PROTECTION_BASIC
                R.id.btnProtectStrict -> AdBlockController.PROTECTION_STRICT
                else -> AdBlockController.PROTECTION_STANDARD
            }
            updateProtectionDescription(newLevel)
            renderProtectionBadge(newLevel)
            if (newLevel != DataStore.adblockProtectionLevel) {
                AdBlockController.applyProtectionLevel(applicationContext, newLevel) {
                    runOnUiThread {
                        snackbar(getString(R.string.adblock_settings_protection_applied, newLevel)).show()
                    }
                }
            }
        }

        st.switchDohBypass.isChecked = runCatching { DataStore.adblockBlockDohBypass }.getOrDefault(true)
        st.switchDohBypass.setOnCheckedChangeListener { btn, checked ->
            AdBlockController.setBlockDohBypass(applicationContext, checked)
        }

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
                    .show()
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
            AdBlockController.setLoggingEnabled(checked)
        }

        val retentionDays = runCatching { DataStore.adblockLogRetentionDays }.getOrDefault(7)
        val retentionBtnId = when (retentionDays) {
            1 -> R.id.btnRetention24h
            30 -> R.id.btnRetention30d
            0 -> R.id.btnRetentionOff
            else -> R.id.btnRetention7d
        }
        st.toggleLogRetention.check(retentionBtnId)
        st.toggleLogRetention.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            HapticHelper.perform(this, st.toggleLogRetention, HapticHelper.HapticKind.SELECTION)
            val days = when (checkedId) {
                R.id.btnRetention24h -> 1
                R.id.btnRetention30d -> 30
                R.id.btnRetentionOff -> 0
                else -> 7
            }
            AdBlockController.setLogRetentionDays(applicationContext, days)
        }

        st.btnTestDomain.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            runDomainRuleTest()
        }

        val currentInterval = runCatching { DataStore.adblockUpdateIntervalHours }.getOrDefault(24)
        val intervalBtnId = when (currentInterval) {
            6 -> R.id.btnUpdate6h
            12 -> R.id.btnUpdate12h
            48 -> R.id.btnUpdate48h
            0 -> R.id.btnUpdateManual
            else -> R.id.btnUpdate24h
        }
        st.toggleUpdateInterval.check(intervalBtnId)

        st.switchWifiOnly.isChecked = runCatching { DataStore.adblockUpdateWifiOnly }.getOrDefault(false)

        val saveSchedule: () -> Unit = {
            val hours = when (st.toggleUpdateInterval.checkedButtonId) {
                R.id.btnUpdate6h -> 6
                R.id.btnUpdate12h -> 12
                R.id.btnUpdate48h -> 48
                R.id.btnUpdateManual -> 0
                else -> 24
            }
            AdBlockController.setUpdateSchedule(applicationContext, hours, st.switchWifiOnly.isChecked)
        }

        st.toggleUpdateInterval.addOnButtonCheckedListener { _, _, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            HapticHelper.perform(this, st.toggleUpdateInterval, HapticHelper.HapticKind.SELECTION)
            saveSchedule()
        }
        st.switchWifiOnly.setOnCheckedChangeListener { btn, _ ->
            saveSchedule()
        }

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
        lifecycleScope.launch(Dispatchers.IO) {
            val result = AdBlockController.testDomain(applicationContext, raw)
            withContext(Dispatchers.Main) {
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
            .setView(input)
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
                        val st = binding.tabSettings
                        st.toggleProtection.check(R.id.btnProtectStandard)
                        st.switchDohBypass.isChecked = true
                        st.switchDnsLogging.isChecked = true
                        st.toggleLogRetention.check(R.id.btnRetention7d)
                        st.toggleUpdateInterval.check(R.id.btnUpdate24h)
                        st.switchWifiOnly.isChecked = false
                        updateAppsBypassBadge()
                        snackbar(R.string.adblock_reset_done).show()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog) }
        dialog.show()
    }

    private fun updateProtectionDescription(level: String) {
        val descRes = when (level) {
            AdBlockController.PROTECTION_BASIC -> R.string.adblock_settings_protection_basic_desc
            AdBlockController.PROTECTION_STRICT -> R.string.adblock_settings_protection_strict_desc
            else -> R.string.adblock_settings_protection_standard_desc
        }
        binding.tabSettings.textProtectionDesc.setText(descRes)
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
        binding.tabOverview.badgeProtectionLevel.text = getString(R.string.adblock_hero_level_fmt, levelLabel)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        ExpressiveSettingsHelper.styleExpressiveBadge(binding.tabOverview.badgeProtectionLevel, accent, cornerRadiusDp = 10f)
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AdBlockController.isUpdating.collectLatest { updating ->
                        binding.progressAdBlock.visibility = if (updating) View.VISIBLE else View.GONE
                        binding.tabOverview.btnUpdateNow.isEnabled = !updating
                        binding.tabSettings.btnSyncCatalogNow.isEnabled = !updating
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
                    AdBlockController.analytics.collectLatest { analytics ->
                        latestAnalytics = analytics
                        renderAnalytics(analytics)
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
                    db.dnsLogDao().observeRecent(500).collectLatest { logs ->
                        allDnsLogs = logs
                        renderDnsLogs()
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

        val vpnConnected = DataStore.serviceState.connected
        val (badgeRes, role) = when {
            stats.enabled && vpnConnected -> R.string.adblock_status_active to ExpressiveSettingsHelper.SemanticRole.SUCCESS
            stats.enabled -> R.string.adblock_status_standby to ExpressiveSettingsHelper.SemanticRole.INFO
            else -> R.string.adblock_status_paused to ExpressiveSettingsHelper.SemanticRole.NEUTRAL
        }
        ov.badgeAdBlockState.text = getString(badgeRes)
        val badgeColor = ExpressiveSettingsHelper.resolveSemanticColor(this, role)
        ExpressiveSettingsHelper.styleExpressiveBadge(ov.badgeAdBlockState, badgeColor, cornerRadiusDp = 10f)
        val currentLevel = runCatching { DataStore.adblockProtectionLevel }.getOrDefault(AdBlockController.PROTECTION_STANDARD)
        renderProtectionBadge(currentLevel)

        val pausedUntil = AdBlockController.pausedUntilMs.value
        val now = System.currentTimeMillis()
        when {
            pausedUntil > now -> {
                val timeStr = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(pausedUntil))
                ov.btnPauseTemp.text = getString(R.string.adblock_paused_until_fmt, timeStr)
                ov.layoutHeroPauseAction.visibility = View.VISIBLE
            }
            stats.enabled -> {
                ov.btnPauseTemp.setText(R.string.adblock_pause_btn)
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

    private fun renderAnalytics(analytics: AdBlockAnalytics) {
        val ov = binding.tabOverview
        val numFmt = NumberFormat.getIntegerInstance()
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val errorColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
        val secondaryColor = ov.textBlockRate.currentTextColor

        ov.textTodaySummary.text = getString(
            R.string.adblock_stat_today_fmt,
            numFmt.format(analytics.todayBlocked),
            numFmt.format(analytics.todayTotal),
        )

        val (buckets, isHourly) = when (chartRange) {
            ChartRange.HOURS_24 -> analytics.hourlyStats24h to true
            ChartRange.DAYS_7 -> analytics.dailyStats7d to false
            ChartRange.DAYS_30 -> analytics.dailyStats30d to false
        }
        ov.chartActivity.setChartData(
            buckets = buckets,
            isHourly = isHourly,
            accentColor = accent,
            blockedColor = errorColor,
            labelColor = secondaryColor,
            emptyMessage = getString(R.string.adblock_chart_empty),
        )

        // Render Block Reasons bars
        ov.containerBlockReasons.removeAllViews()
        val reasons = analytics.blockReasons
        ov.textBlockReasonsEmpty.visibility = if (reasons.isEmpty()) View.VISIBLE else View.GONE
        val reasonSum = reasons.sumOf { it.count }.coerceAtLeast(1)
        val warningColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
        val infoColor = ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)

        for (stat in reasons.take(5)) {
            val pct = ((stat.count * 100f) / reasonSum).toInt().coerceIn(0, 100)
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
                text = "${numFmt.format(stat.count)} ($pct%)"
                textSize = 12f
                setTextColor(secondaryColor)
            }
            header.addView(titleTv)
            header.addView(countTv)
            row.addView(header)

            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = pct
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
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }
            val rankTv = TextView(this).apply {
                text = "${idx + 1}."
                textSize = 12f
                setTextColor(secondaryColor)
                width = dp(24)
            }
            val domainTv = TextView(this).apply {
                text = item.domain
                textSize = 12.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(ov.textActiveRules.currentTextColor)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val countTv = TextView(this).apply {
                text = numFmt.format(item.count)
                textSize = 12f
                setTextColor(errorColor)
            }
            row.addView(rankTv)
            row.addView(domainTv)
            row.addView(countTv)
            ov.containerTopDomains.addView(row)
        }
    }

    private fun renderCategorySummary(lists: List<FilterListEntity>) {
        val enabledByCat = lists.filter { it.enabled }.groupBy { it.category }
        val parts = listOf(
            getString(R.string.adblock_cat_ads) to (enabledByCat[FilterCategory.ADS]?.size ?: 0),
            getString(R.string.adblock_cat_trackers) to (enabledByCat[FilterCategory.PRIVACY]?.size ?: 0),
            getString(R.string.adblock_cat_security) to (enabledByCat[FilterCategory.SECURITY]?.size ?: 0),
            getString(R.string.adblock_cat_annoyances) to (enabledByCat[FilterCategory.ANNOYANCES]?.size ?: 0),
            getString(R.string.adblock_cat_social) to (enabledByCat[FilterCategory.SOCIAL]?.size ?: 0),
            getString(R.string.adblock_cat_regional) to (enabledByCat[FilterCategory.REGIONAL]?.size ?: 0),
            getString(R.string.adblock_cat_other) to (enabledByCat[FilterCategory.OTHER]?.size ?: 0),
            getString(R.string.adblock_cat_custom) to (enabledByCat[FilterCategory.CUSTOM]?.size ?: 0),
        ).filter { it.second > 0 || it.first == getString(R.string.adblock_cat_ads) }
            .joinToString(" • ") { (label, count) -> "$label: $count" }
        binding.tabOverview.textCategoryBreakdown.text = parts
    }

    private fun renderFilterLists() {
        val lt = binding.tabLists
        lt.layoutFilterSearch.hint = getString(R.string.adblock_list_search_hint, allFilterLists.size)
        val cat = selectedListCategory
        val q = filterSearchQuery
        val filtered = allFilterLists.filter { list ->
            val catMatch = cat == null || list.category == cat
            val searchMatch = q.isEmpty() ||
                list.name.lowercase().contains(q) ||
                list.description.lowercase().contains(q) ||
                list.url.lowercase().contains(q)
            catMatch && searchMatch
        }
        filterListAdapter.submitList(filtered)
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

    private fun renderDnsLogs() {
        val q = logSearchQuery
        val filtered = allDnsLogs.filter { entry ->
            val modeMatch = when (logFilterMode) {
                LogFilterMode.ALL -> true
                LogFilterMode.BLOCKED -> entry.blocked
                LogFilterMode.ALLOWED -> !entry.blocked
            }
            val queryMatch = q.isEmpty() || entry.domain.lowercase().contains(q) || entry.blockReason.lowercase().contains(q)
            modeMatch && queryMatch
        }
        dnsLogAdapter.submitList(filtered)
        binding.tabLogs.textLogsEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
