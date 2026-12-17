package io.nekohasekai.sagernet.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.databinding.ActivityPluginManagerBinding
import io.nekohasekai.sagernet.databinding.ItemPluginCardBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.plugin.PluginCatalogEntry
import io.nekohasekai.sagernet.plugin.PluginDownloadManager
import io.nekohasekai.sagernet.plugin.PluginInstallState
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.plugin.PluginRemoteRelease
import io.nekohasekai.sagernet.plugin.PluginResolvedStatus
import io.nekohasekai.sagernet.plugin.PluginUpdateChecker
import io.nekohasekai.sagernet.plugin.ProtocolPlugin
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Material 3 Expressive hub for discovering, updating, and configuring external protocol plugins.
 * Supports deep-linking from missing-plugin URI imports ([openForMissingPlugin]) with
 * auto-scroll + highlight banner, live version/update detection, and per-protocol plugin settings.
 */
class PluginManagerActivity : ThemedActivity() {

    companion object {
        const val EXTRA_HIGHLIGHT_PROTOCOL = "highlight_protocol"
        const val EXTRA_REQUIRED_FOR_SCHEME = "required_for_scheme"

        fun openForMissingPlugin(context: Context, protocolType: String, scheme: String) {
            val intent = Intent(context, PluginManagerActivity::class.java).apply {
                putExtra(EXTRA_HIGHLIGHT_PROTOCOL, protocolType)
                putExtra(EXTRA_REQUIRED_FOR_SCHEME, scheme)
            }
            context.startActivity(intent)
        }
    }

    private enum class FilterMode {
        ALL,
        INSTALLED,
        AVAILABLE,
    }

    private data class PluginDisplayItem(
        val protocolType: String,
        val displayName: String,
        val category: String,
        val description: String,
        val schemes: List<String>,
        val installed: ProtocolPlugin?,
        val status: PluginResolvedStatus,
        val highlightForScheme: String?,
    )

    private lateinit var binding: ActivityPluginManagerBinding
    private lateinit var installCoordinator: PluginInstallCoordinator
    private val adapter = PluginAdapter()
    private var allItems: List<PluginDisplayItem> = emptyList()
    private var remoteReleases: Map<String, PluginRemoteRelease> = emptyMap()
    private var activeFilter: FilterMode = FilterMode.ALL
    private var highlightProtocol: String? = null
    private var requiredForScheme: String? = null
    private var pendingScrollToHighlight: Boolean = false
    private var loadJob: Job? = null
    private var remoteCheckJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPluginManagerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.plugins_manager_title),
        )
        consumeHighlightExtras(intent)
        installCoordinator = PluginInstallCoordinator(this) {
            loadPlugins(showFeedback = false, checkRemote = false)
        }
        styleStaticViews()
        setupListeners()

        binding.recyclerPlugins.apply {
            layoutManager = LinearLayoutManager(this@PluginManagerActivity)
            adapter = this@PluginManagerActivity.adapter
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeHighlightExtras(intent)
        if (allItems.isNotEmpty()) {
            binding.chipFilterAll.isChecked = true
            activeFilter = FilterMode.ALL
            allItems = allItems.map {
                val matched = highlightProtocol != null &&
                    it.protocolType.equals(highlightProtocol, ignoreCase = true)
                it.copy(highlightForScheme = if (matched) requiredForScheme ?: it.schemes.firstOrNull() else null)
            }
            applyFilter()
        }
    }

    override fun onResume() {
        super.onResume()
        loadPlugins(showFeedback = false, checkRemote = true)
    }

    override fun onStop() {
        super.onStop()
        loadJob?.cancel()
        remoteCheckJob?.cancel()
    }

    private fun consumeHighlightExtras(src: Intent?) {
        val proto = src?.getStringExtra(EXTRA_HIGHLIGHT_PROTOCOL)?.trim()?.lowercase().orEmpty()
        val scheme = src?.getStringExtra(EXTRA_REQUIRED_FOR_SCHEME)?.trim()?.lowercase().orEmpty()
        if (proto.isNotEmpty()) {
            highlightProtocol = proto
            requiredForScheme = scheme.ifEmpty { null }
            pendingScrollToHighlight = true
            activeFilter = FilterMode.ALL
        }
    }

    private fun styleStaticViews() {
        binding.scrollPlugins.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardHero, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardEmptyState, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(binding.boxHeroInfo, cornerRadiusDp = 14f)

        ExpressiveSettingsHelper.applySquircleIcon(
            binding.iconHeroBadge,
            R.drawable.ic_baseline_extension_24,
            sizeDp = 42,
            iconSizeDp = 22,
        )
        ExpressiveSettingsHelper.applySquircleIcon(
            binding.iconEmptyBadge,
            R.drawable.ic_baseline_extension_24,
            sizeDp = 48,
            iconSizeDp = 24,
        )

        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnRefreshPlugins)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnOpenPluginRepo)
        ExpressiveSettingsHelper.styleOutlinedButton(binding.btnEmptyShowAll)
        ExpressiveSettingsHelper.stylePrimaryButton(binding.btnEmptyGetPlugins)
    }

    private fun setupListeners() {
        binding.btnRefreshPlugins.setOnClickListener {
            loadPlugins(showFeedback = true, checkRemote = true, forceRemoteRefresh = true)
        }
        binding.btnOpenPluginRepo.setOnClickListener {
            openDownloadUrl(PluginManager.PLUGIN_RELEASES_URL)
        }
        binding.btnEmptyGetPlugins.setOnClickListener {
            openDownloadUrl(PluginManager.PLUGIN_RELEASES_URL)
        }
        binding.btnEmptyShowAll.setOnClickListener {
            binding.chipFilterAll.isChecked = true
        }
        binding.chipGroupPluginFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            activeFilter = when (checkedIds.firstOrNull()) {
                R.id.chipFilterInstalled -> FilterMode.INSTALLED
                R.id.chipFilterAvailable -> FilterMode.AVAILABLE
                else -> FilterMode.ALL
            }
            applyFilter()
        }
    }

    private fun loadPlugins(
        showFeedback: Boolean,
        checkRemote: Boolean = false,
        forceRemoteRefresh: Boolean = false,
    ) {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            val installed = withContext(Dispatchers.IO) {
                runCatching { PluginManager.listInstalledPlugins(applicationContext) }
                    .getOrDefault(emptyList())
            }
            if (isFinishing || isDestroyed) return@launch
            refreshUiFromInstalled(installed)
            if (showFeedback) {
                snackbar(R.string.plugins_refreshed).show()
            }
            if (checkRemote) {
                remoteCheckJob?.cancel()
                remoteCheckJob = lifecycleScope.launch {
                    val fresh = PluginUpdateChecker.fetchLatestReleases(forceRefresh = forceRemoteRefresh)
                    if (isFinishing || isDestroyed) return@launch
                    if (fresh != remoteReleases && fresh.isNotEmpty()) {
                        remoteReleases = fresh
                        refreshUiFromInstalled(installed)
                    }
                }
            }
        }
    }

    private fun refreshUiFromInstalled(installed: List<ProtocolPlugin>) {
        allItems = buildDisplayItems(installed, remoteReleases)
        renderHeaderAndChips(installed)
        applyFilter()
    }

    private fun buildDisplayItems(
        installed: List<ProtocolPlugin>,
        releases: Map<String, PluginRemoteRelease>,
    ): List<PluginDisplayItem> {
        val byProto = installed.associateBy { it.protocolType.lowercase() }
        val installedList = ArrayList<PluginDisplayItem>()
        val availableList = ArrayList<PluginDisplayItem>()
        val seen = HashSet<String>()

        fun makeItem(
            protocolType: String,
            displayName: String,
            category: String,
            description: String,
            schemes: List<String>,
            catalogEntry: PluginCatalogEntry?,
            plugin: ProtocolPlugin?,
        ): PluginDisplayItem {
            val key = protocolType.lowercase()
            val status = PluginUpdateChecker.resolveStatus(catalogEntry, plugin, releases[key])
            val isHighlighted = highlightProtocol != null && key == highlightProtocol
            return PluginDisplayItem(
                protocolType = protocolType,
                displayName = displayName,
                category = category,
                description = description,
                schemes = schemes,
                installed = plugin,
                status = status,
                highlightForScheme = if (isHighlighted) {
                    requiredForScheme ?: schemes.firstOrNull()
                } else {
                    null
                },
            )
        }

        for (entry in PluginManager.SUPPORTED_CATALOG) {
            val key = entry.protocolType.lowercase()
            seen.add(key)
            val plugin = byProto[key]
            val item = makeItem(
                protocolType = entry.protocolType,
                displayName = entry.displayName,
                category = entry.category.ifEmpty { entry.protocolType.uppercase() },
                description = descriptionFor(entry.protocolType, entry.summary),
                schemes = plugin?.schemes?.ifEmpty { entry.schemes } ?: entry.schemes,
                catalogEntry = entry,
                plugin = plugin,
            )
            if (plugin != null) installedList.add(item) else availableList.add(item)
        }

        for (plugin in installed) {
            val key = plugin.protocolType.lowercase()
            if (!seen.add(key)) continue
            installedList.add(
                makeItem(
                    protocolType = plugin.protocolType,
                    displayName = plugin.label.ifBlank { plugin.protocolType.uppercase() },
                    category = getString(R.string.plugins_custom_category),
                    description = plugin.packageName,
                    schemes = plugin.schemes.ifEmpty { listOf(plugin.protocolType) },
                    catalogEntry = null,
                    plugin = plugin,
                ),
            )
        }

        return installedList.sortedBy { it.displayName.lowercase() } + availableList
    }

    private fun renderHeaderAndChips(installed: List<ProtocolPlugin>) {
        val totalCount = allItems.size.coerceAtLeast(PluginManager.SUPPORTED_CATALOG.size)
        val installedCount = installed.size
        val availableCount = allItems.count { it.installed == null }

        binding.textHeroSubtitle.text = if (installedCount == 0) {
            getString(R.string.plugins_hero_subtitle_empty, totalCount)
        } else {
            getString(R.string.plugins_hero_subtitle_installed, installedCount, totalCount)
        }

        binding.chipFilterAll.text = getString(R.string.plugins_filter_all, allItems.size)
        binding.chipFilterInstalled.text = getString(R.string.plugins_filter_installed, installedCount)
        binding.chipFilterAvailable.text = getString(R.string.plugins_filter_available, availableCount)
    }

    private fun applyFilter() {
        val filtered = when (activeFilter) {
            FilterMode.ALL -> allItems
            FilterMode.INSTALLED -> allItems.filter { it.installed != null }
            FilterMode.AVAILABLE -> allItems.filter { it.installed == null }
        }

        adapter.submitList(filtered) {
            if (pendingScrollToHighlight && highlightProtocol != null) {
                val targetIndex = filtered.indexOfFirst {
                    it.protocolType.equals(highlightProtocol, ignoreCase = true)
                }
                if (targetIndex >= 0) {
                    pendingScrollToHighlight = false
                    scrollToCardIndex(targetIndex)
                }
            }
        }

        if (filtered.isEmpty()) {
            binding.recyclerPlugins.visibility = View.GONE
            binding.cardEmptyState.visibility = View.VISIBLE
            when (activeFilter) {
                FilterMode.INSTALLED, FilterMode.ALL -> {
                    binding.textEmptyTitle.setText(R.string.plugins_empty_installed_title)
                    binding.textEmptyDesc.setText(R.string.plugins_empty_installed_desc)
                    binding.btnEmptyGetPlugins.visibility = View.VISIBLE
                }
                FilterMode.AVAILABLE -> {
                    binding.textEmptyTitle.setText(R.string.plugins_empty_available_title)
                    binding.textEmptyDesc.setText(R.string.plugins_empty_available_desc)
                    binding.btnEmptyGetPlugins.visibility = View.GONE
                }
            }
        } else {
            binding.cardEmptyState.visibility = View.GONE
            binding.recyclerPlugins.visibility = View.VISIBLE
        }
    }

    private fun scrollToCardIndex(position: Int) {
        binding.recyclerPlugins.post {
            val child = binding.recyclerPlugins.getChildAt(position)
                ?: binding.recyclerPlugins.findViewHolderForAdapterPosition(position)?.itemView
                ?: return@post
            val targetY = (binding.recyclerPlugins.top + child.top - dp2px(12)).coerceAtLeast(0)
            binding.scrollPlugins.smoothScrollTo(0, targetY)
        }
    }

    private fun descriptionFor(protocolType: String, fallback: String): String = when (protocolType.lowercase()) {
        "juicity" -> getString(R.string.plugin_desc_juicity)
        "mieru" -> getString(R.string.plugin_desc_mieru)
        "naive" -> getString(R.string.plugin_desc_naive)
        "dnstt" -> getString(R.string.plugin_desc_dnstt)
        "masterdns" -> getString(R.string.plugin_desc_masterdns)
        "slipnet" -> getString(R.string.plugin_desc_slipnet)
        "tor" -> getString(R.string.plugin_desc_tor)
        else -> fallback
    }

    private fun openProtocolDefaults(item: PluginDisplayItem) {
        startActivity(
            PluginProtocolDefaultsActivity.intent(
                this,
                protocolType = item.protocolType,
                latestVersion = item.status.targetVersion,
                downloadUrl = item.status.downloadUrl,
            ),
        )
    }

    private fun openDownloadUrl(url: String) {
        installCoordinator.openBrowser(url)
    }

    private fun startPluginInstall(item: PluginDisplayItem) {
        val status = item.status
        installCoordinator.startInstallOrOpenBrowser(
            PluginDownloadManager.InstallRequest(
                protocolType = item.protocolType,
                displayName = item.displayName,
                version = status.targetVersion.orEmpty(),
                downloadUrl = status.downloadUrl,
                expectedPackageName = status.packageName,
                expectedSize = status.apkSize,
                expectedSha256 = status.apkSha256,
            ),
        )
    }

    private inner class PluginAdapter : ListAdapter<PluginDisplayItem, PluginViewHolder>(
        object : DiffUtil.ItemCallback<PluginDisplayItem>() {
            override fun areItemsTheSame(oldItem: PluginDisplayItem, newItem: PluginDisplayItem): Boolean =
                oldItem.protocolType == newItem.protocolType

            override fun areContentsTheSame(oldItem: PluginDisplayItem, newItem: PluginDisplayItem): Boolean =
                oldItem == newItem
        },
    ) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PluginViewHolder {
            val itemBinding = ItemPluginCardBinding.inflate(layoutInflater, parent, false)
            return PluginViewHolder(itemBinding)
        }

        override fun onBindViewHolder(holder: PluginViewHolder, position: Int) {
            holder.bind(getItem(position))
        }
    }

    private inner class PluginViewHolder(
        private val itemBinding: ItemPluginCardBinding,
    ) : RecyclerView.ViewHolder(itemBinding.root) {

        fun bind(item: PluginDisplayItem) {
            val ctx = itemBinding.root.context
            ExpressiveSettingsHelper.styleExpressiveCard(itemBinding.cardPluginItem, cornerRadiusDp = 20f)
            ExpressiveSettingsHelper.styleExpressiveNestedBox(itemBinding.boxPluginMeta, cornerRadiusDp = 12f)
            ExpressiveSettingsHelper.applySquircleIcon(
                itemBinding.iconPluginBadge,
                PluginManager.iconResFor(item.protocolType),
                sizeDp = 42,
                iconSizeDp = 22,
            )

            val schemeHighlight = item.highlightForScheme
            if (!schemeHighlight.isNullOrBlank()) {
                val infoColor = ExpressiveSettingsHelper.resolveSemanticColor(
                    ctx,
                    ExpressiveSettingsHelper.SemanticRole.INFO,
                )
                itemBinding.bannerHighlight.visibility = View.VISIBLE
                itemBinding.bannerHighlight.text = getString(R.string.plugins_required_for_link, schemeHighlight)
                ExpressiveSettingsHelper.styleExpressiveBadge(itemBinding.bannerHighlight, infoColor, cornerRadiusDp = 12f)
                itemBinding.cardPluginItem.strokeColor = ExpressiveSettingsHelper.resolveAccentColor(ctx)
                itemBinding.cardPluginItem.strokeWidth = dp2px(2)
            } else {
                itemBinding.bannerHighlight.visibility = View.GONE
                itemBinding.cardPluginItem.strokeColor = Theme.resolveCardStrokeColor(ctx, selected = false)
                itemBinding.cardPluginItem.strokeWidth = Theme.resolveCardStrokeWidthPx(ctx, selected = false).toInt()
            }

            itemBinding.textPluginName.text = item.displayName
            itemBinding.badgeCategory.text = item.category
            ExpressiveSettingsHelper.styleExpressiveBadge(
                itemBinding.badgeCategory,
                getColorAttr(android.R.attr.textColorSecondary),
            )

            itemBinding.textPluginDesc.text = item.description
            val formattedSchemes = item.schemes.joinToString(", ") { "$it://" }
            itemBinding.textPluginSchemes.text = getString(R.string.plugins_schemes_label, formattedSchemes)

            val installed = item.installed
            val status = item.status
            when (status.state) {
                PluginInstallState.NOT_INSTALLED -> {
                    val neutralColor = ExpressiveSettingsHelper.resolveSemanticColor(
                        ctx,
                        ExpressiveSettingsHelper.SemanticRole.NEUTRAL,
                    )
                    ExpressiveSettingsHelper.styleExpressiveBadge(itemBinding.badgeStatus, neutralColor)
                    itemBinding.badgeStatus.text = getString(R.string.plugin_status_not_installed)
                    itemBinding.textPluginPackage.visibility = View.GONE

                    itemBinding.btnPrimaryAction.strokeWidth = 0
                    itemBinding.btnPrimaryAction.setIconResource(R.drawable.ic_baseline_download_24)
                    ExpressiveSettingsHelper.stylePrimaryButton(itemBinding.btnPrimaryAction)
                    itemBinding.btnPrimaryAction.setText(R.string.plugins_action_get_single)
                    itemBinding.btnPrimaryAction.setOnClickListener {
                        startPluginInstall(item)
                    }

                    itemBinding.spacerActions.visibility = View.GONE
                    itemBinding.btnSecondaryAction.visibility = View.GONE
                    itemBinding.btnSecondaryAction.setOnClickListener(null)
                }

                PluginInstallState.UPDATE_AVAILABLE -> {
                    val warnColor = ExpressiveSettingsHelper.resolveSemanticColor(
                        ctx,
                        ExpressiveSettingsHelper.SemanticRole.WARNING,
                    )
                    val curVer = installed?.versionName?.ifBlank { "1.0" }.orEmpty()
                    val targetVer = status.targetVersion.orEmpty()
                    ExpressiveSettingsHelper.styleExpressiveBadge(itemBinding.badgeStatus, warnColor)
                    itemBinding.badgeStatus.text = getString(R.string.plugins_status_update_badge, targetVer)

                    itemBinding.textPluginPackage.visibility = View.VISIBLE
                    itemBinding.textPluginPackage.text = getString(
                        R.string.plugins_package_update_meta,
                        installed?.packageName.orEmpty(),
                        curVer,
                        targetVer,
                    )

                    itemBinding.btnPrimaryAction.strokeWidth = 0
                    itemBinding.btnPrimaryAction.setIconResource(R.drawable.ic_baseline_download_24)
                    ExpressiveSettingsHelper.stylePrimaryButton(itemBinding.btnPrimaryAction)
                    itemBinding.btnPrimaryAction.setText(R.string.plugins_action_update)
                    itemBinding.btnPrimaryAction.setOnClickListener {
                        startPluginInstall(item)
                    }

                    itemBinding.spacerActions.visibility = View.VISIBLE
                    itemBinding.btnSecondaryAction.visibility = View.VISIBLE
                    ExpressiveSettingsHelper.styleOutlinedButton(itemBinding.btnSecondaryAction)
                    itemBinding.btnSecondaryAction.setText(R.string.plugins_action_settings)
                    itemBinding.btnSecondaryAction.setOnClickListener {
                        openProtocolDefaults(item)
                    }
                }

                PluginInstallState.INSTALLED -> {
                    val successColor = ExpressiveSettingsHelper.resolveSemanticColor(
                        ctx,
                        ExpressiveSettingsHelper.SemanticRole.SUCCESS,
                    )
                    val curVer = installed?.versionName?.ifBlank { "1.0" } ?: "1.0"
                    ExpressiveSettingsHelper.styleExpressiveBadge(itemBinding.badgeStatus, successColor)
                    itemBinding.badgeStatus.text = getString(R.string.plugins_status_installed_ver, curVer)

                    itemBinding.textPluginPackage.visibility = View.VISIBLE
                    itemBinding.textPluginPackage.text = getString(
                        R.string.plugins_package_meta,
                        installed?.packageName.orEmpty(),
                        curVer,
                    )

                    itemBinding.btnPrimaryAction.setIconResource(R.drawable.ic_baseline_check_circle_24)
                    ExpressiveSettingsHelper.styleOutlinedButton(itemBinding.btnPrimaryAction)
                    itemBinding.btnPrimaryAction.setText(R.string.plugins_action_installed)
                    itemBinding.btnPrimaryAction.setTextColor(successColor)
                    itemBinding.btnPrimaryAction.iconTint = ColorStateList.valueOf(successColor)
                    itemBinding.btnPrimaryAction.strokeColor = ColorStateList.valueOf(successColor)
                    itemBinding.btnPrimaryAction.setOnClickListener {
                        snackbar(getString(R.string.plugins_up_to_date_msg, item.displayName, curVer)).show()
                    }

                    itemBinding.spacerActions.visibility = View.VISIBLE
                    itemBinding.btnSecondaryAction.visibility = View.VISIBLE
                    ExpressiveSettingsHelper.styleOutlinedButton(itemBinding.btnSecondaryAction)
                    itemBinding.btnSecondaryAction.setText(R.string.plugins_action_settings)
                    itemBinding.btnSecondaryAction.setOnClickListener {
                        openProtocolDefaults(item)
                    }
                }
            }
        }
    }
}
