package io.nekohasekai.sagernet.ui.adblock

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.adblock.AdBlockController
import io.nekohasekai.sagernet.adblock.AdBlockDatabase
import io.nekohasekai.sagernet.adblock.AdBlockStats
import io.nekohasekai.sagernet.adblock.CustomRuleEntity
import io.nekohasekai.sagernet.adblock.CustomRuleType
import io.nekohasekai.sagernet.adblock.DnsLogEntity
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
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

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

    private lateinit var binding: ActivityAdblockBinding
    private lateinit var db: AdBlockDatabase

    private lateinit var filterListAdapter: FilterListAdapter
    private lateinit var rulesAdapter: RuleOrWhitelistAdapter
    private lateinit var dnsLogAdapter: DnsLogAdapter

    private var allFilterLists: List<FilterListEntity> = emptyList()
    private var selectedListCategory: FilterCategory? = null

    private var allCustomRules: List<CustomRuleEntity> = emptyList()
    private var allWhitelistDomains: List<WhitelistDomainEntity> = emptyList()
    private var rulesFilterMode: RulesFilterMode = RulesFilterMode.ALL

    private var allDnsLogs: List<DnsLogEntity> = emptyList()
    private var logSearchQuery: String = ""
    private var logFilterMode: LogFilterMode = LogFilterMode.ALL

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
        setupLogsTab()

        lifecycleScope.launch(Dispatchers.IO) {
            FilterListSeeder.seedIfNeeded(applicationContext, db)
            FilterListUpdater.ensureCompiledFilesExist(applicationContext, db)
            AdBlockController.refreshStats(applicationContext)
        }

        observeState()
    }

    private fun styleUi() {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        binding.progressAdBlock.setIndicatorColor(accent)
        binding.progressAdBlock.trackColor = ColorUtils.setAlphaComponent(accent, 45)

        ExpressiveSettingsHelper.styleExpressiveTabs(binding.adblockTabContainer, binding.tabAdBlock)

        // Overview tab
        val ov = binding.tabOverview
        ov.scrollOverview.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardHeroStatus, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardStatsBento, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(ov.cardCategories, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.applySquircleIcon(ov.iconAdBlockHero, R.drawable.ic_baseline_security_24, sizeDp = 42, iconSizeDp = 22)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(ov.boxStatBlocked, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(ov.boxStatQueries, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(ov.boxStatRules, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(ov.boxStatWhitelist, cornerRadiusDp = 14f, strokeAlpha = 160)
        ExpressiveSettingsHelper.stylePrimaryButton(ov.btnUpdateNow)
        ExpressiveSettingsHelper.styleOutlinedButton(ov.btnResetStats)

        // Lists tab
        val lt = binding.tabLists
        lt.recyclerFilterLists.applyListInsets()
        ExpressiveSettingsHelper.stylePrimaryButton(lt.btnAddFilterUrl)
        ExpressiveSettingsHelper.styleExpressiveChips(lt.chipGroupListCategory)

        // Rules tab
        val rt = binding.tabRules
        rt.recyclerRules.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(rt.cardCuratedPassthrough, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(rt.cardAddRule, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.applySquircleIcon(rt.iconCuratedPassthrough, R.drawable.ic_baseline_check_circle_24, sizeDp = 38, iconSizeDp = 20)
        ExpressiveSettingsHelper.stylePrimaryButton(rt.btnAddRule)
        ExpressiveSettingsHelper.styleExpressiveChips(rt.chipGroupAddMode)
        ExpressiveSettingsHelper.styleExpressiveChips(rt.chipGroupRulesFilter)

        // Logs tab
        val lg = binding.tabLogs
        lg.recyclerDnsLogs.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(lg.cardLogSearch, cornerRadiusDp = 18f)
        ExpressiveSettingsHelper.styleOutlinedButton(lg.btnClearLogs)
        ExpressiveSettingsHelper.styleExpressiveChips(lg.chipGroupLogFilter)
    }

    private fun setupTabs() {
        val tabs = binding.tabAdBlock
        tabs.addTab(tabs.newTab().setText(R.string.adblock_tab_overview))
        tabs.addTab(tabs.newTab().setText(R.string.adblock_tab_lists))
        tabs.addTab(tabs.newTab().setText(R.string.adblock_tab_rules))
        tabs.addTab(tabs.newTab().setText(R.string.adblock_tab_logs))
        ExpressiveSettingsHelper.fitTabsToContainer(tabs)

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                HapticHelper.perform(this@AdBlockActivity, tabs, HapticHelper.HapticKind.SELECTION)
                showTab(tab.position)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        showTab(0)
    }

    private fun showTab(position: Int) {
        binding.tabOverview.root.visibility = if (position == 0) View.VISIBLE else View.GONE
        binding.tabLists.root.visibility = if (position == 1) View.VISIBLE else View.GONE
        binding.tabRules.root.visibility = if (position == 2) View.VISIBLE else View.GONE
        binding.tabLogs.root.visibility = if (position == 3) View.VISIBLE else View.GONE
    }

    private fun setupOverviewTab() {
        val ov = binding.tabOverview
        ov.switchAdBlockMaster.isChecked = AdBlockController.isEnabled()
        ov.switchAdBlockMaster.setOnCheckedChangeListener { buttonView, isChecked ->
            HapticHelper.perform(this, buttonView, HapticHelper.HapticKind.TOGGLE)
            lifecycleScope.launch(Dispatchers.IO) {
                AdBlockController.setEnabled(applicationContext, isChecked)
            }
        }

        ov.btnUpdateNow.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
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

        ov.btnResetStats.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            lifecycleScope.launch(Dispatchers.IO) {
                AdBlockController.clearStats(applicationContext)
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
        )
        lt.recyclerFilterLists.layoutManager = LinearLayoutManager(this)
        lt.recyclerFilterLists.adapter = filterListAdapter

        lt.chipGroupListCategory.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull()
            selectedListCategory = when (id) {
                R.id.chipListAds -> FilterCategory.ADS
                R.id.chipListTrackers -> FilterCategory.TRACKERS
                R.id.chipListSecurity -> FilterCategory.SECURITY
                R.id.chipListRegional -> FilterCategory.REGIONAL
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
                    R.id.chipDialogTrackers -> FilterCategory.TRACKERS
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
            HapticHelper.perform(this, btn, HapticHelper.HapticKind.TOGGLE)
            AdBlockController.toggleCuratedPassthrough(applicationContext, checked)
        }

        rt.btnAddRule.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            val pattern = rt.inputRulePattern.text?.toString().orEmpty().trim()
            val modeChip = rt.chipGroupAddMode.checkedChipId
            lifecycleScope.launch(Dispatchers.IO) {
                val ok = when (modeChip) {
                    R.id.chipAddWhitelist -> AdBlockController.addWhitelistDomain(applicationContext, pattern)
                    R.id.chipAddAllow -> AdBlockController.addCustomRule(applicationContext, pattern, CustomRuleType.ALLOW)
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

        rt.chipGroupRulesFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            rulesFilterMode = when (checkedIds.firstOrNull()) {
                R.id.chipRuleFilterBlock -> RulesFilterMode.BLOCK
                R.id.chipRuleFilterAllow -> RulesFilterMode.ALLOW
                R.id.chipRuleFilterWhitelist -> RulesFilterMode.WHITELIST
                else -> RulesFilterMode.ALL
            }
            renderRulesList()
        }
    }

    private fun setupLogsTab() {
        val lg = binding.tabLogs
        dnsLogAdapter = DnsLogAdapter(
            onQuickToggle = { log ->
                lifecycleScope.launch(Dispatchers.IO) {
                    if (log.blocked) {
                        AdBlockController.quickAllowDomain(applicationContext, log.domain)
                    } else {
                        AdBlockController.quickBlockDomain(applicationContext, log.domain)
                    }
                    withContext(Dispatchers.Main) {
                        snackbar(R.string.adblock_rule_added).show()
                    }
                }
            },
            onCopyDomain = { domain ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Domain", domain))
                snackbar(R.string.adblock_domain_copied).show()
            },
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

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AdBlockController.isUpdating.collectLatest { updating ->
                        binding.progressAdBlock.visibility = if (updating) View.VISIBLE else View.GONE
                        binding.tabOverview.btnUpdateNow.isEnabled = !updating
                    }
                }
                launch {
                    AdBlockController.stats.collectLatest { stats ->
                        renderOverviewStats(stats)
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
                HapticHelper.perform(this, buttonView, HapticHelper.HapticKind.TOGGLE)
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

        ov.textBlockedCount.text = numFmt.format(stats.blockedQueries)
        ov.textBlockRate.text = getString(R.string.adblock_stat_block_rate, stats.blockRatePercent)
        ov.textTotalQueries.text = numFmt.format(stats.totalQueries)
        ov.textCoreEngineStatus.text = if (stats.coreBound && vpnConnected) {
            "sing-box & Xray DNS Guard"
        } else if (vpnConnected) {
            "VPN Connected"
        } else {
            "VPN Standby"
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

    private fun renderCategorySummary(lists: List<FilterListEntity>) {
        val enabledByCat = lists.filter { it.enabled }.groupBy { it.category }
        val parts = listOf(
            "Ads" to (enabledByCat[FilterCategory.ADS]?.size ?: 0),
            "Trackers" to (enabledByCat[FilterCategory.TRACKERS]?.size ?: 0),
            "Security" to (enabledByCat[FilterCategory.SECURITY]?.size ?: 0),
            "Regional" to (enabledByCat[FilterCategory.REGIONAL]?.size ?: 0),
            "Custom" to (enabledByCat[FilterCategory.CUSTOM]?.size ?: 0),
        ).joinToString(" • ") { (label, count) -> "$label: $count" }
        binding.tabOverview.textCategoryBreakdown.text = parts
    }

    private fun renderFilterLists() {
        val cat = selectedListCategory
        val filtered = if (cat == null) allFilterLists else allFilterLists.filter { it.category == cat }
        filterListAdapter.submitList(filtered)
    }

    private fun renderCuratedPassthroughCard(whitelist: List<WhitelistDomainEntity>) {
        val rt = binding.tabRules
        val curated = whitelist.filter { it.isCuratedPassthrough }
        val anyEnabled = curated.any { it.enabled }
        rt.textCuratedDesc.text = getString(R.string.adblock_curated_desc, curated.size)

        rt.switchCuratedPassthrough.setOnCheckedChangeListener(null)
        rt.switchCuratedPassthrough.isChecked = anyEnabled
        rt.switchCuratedPassthrough.setOnCheckedChangeListener { btn, checked ->
            HapticHelper.perform(this, btn, HapticHelper.HapticKind.TOGGLE)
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
}
