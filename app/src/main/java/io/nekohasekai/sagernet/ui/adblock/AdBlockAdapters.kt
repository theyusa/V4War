package io.nekohasekai.sagernet.ui.adblock

import android.graphics.drawable.Drawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.adblock.CustomRuleEntity
import io.nekohasekai.sagernet.adblock.CustomRuleType
import io.nekohasekai.sagernet.adblock.DnsLogEntity
import io.nekohasekai.sagernet.adblock.AdblockLogDetails
import io.nekohasekai.sagernet.adblock.FilterCategory
import io.nekohasekai.sagernet.adblock.FilterListEntity
import io.nekohasekai.sagernet.adblock.FilterListUpdater
import io.nekohasekai.sagernet.adblock.WhitelistDomainEntity
import io.nekohasekai.sagernet.databinding.ItemAdblockAppBinding
import io.nekohasekai.sagernet.databinding.ItemAdblockDnsLogBinding
import io.nekohasekai.sagernet.databinding.ItemAdblockFilterListBinding
import io.nekohasekai.sagernet.databinding.ItemAdblockRuleBinding
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.HapticHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun FilterCategory.labelRes() = when (this) {
    FilterCategory.ADS -> R.string.adblock_cat_ads
    FilterCategory.PRIVACY -> R.string.adblock_cat_trackers
    FilterCategory.SECURITY -> R.string.adblock_cat_security
    FilterCategory.ANNOYANCES -> R.string.adblock_cat_annoyances
    FilterCategory.SOCIAL -> R.string.adblock_cat_social
    FilterCategory.REGIONAL -> R.string.adblock_cat_regional
    FilterCategory.OTHER -> R.string.adblock_cat_other
    FilterCategory.CUSTOM -> R.string.adblock_cat_custom
}

internal fun android.content.Context.reasonLabel(reason: String): String = when (reason) {
    "ad" -> getString(R.string.adblock_cat_ads)
    "security" -> getString(R.string.adblock_cat_security)
    "custom" -> getString(R.string.adblock_cat_custom)
    "temporary_allow" -> getString(R.string.adblock_temporary_title)
    else -> reason
}

class FilterListAdapter(
    private val onToggle: (FilterListEntity, Boolean) -> Unit,
    private val onDelete: (FilterListEntity) -> Unit,
    private val onAcceptSmaller: (FilterListEntity, Int) -> Unit,
) : ListAdapter<FilterListEntity, FilterListAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAdblockFilterListBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemAdblockFilterListBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: FilterListEntity) {
            val ctx = binding.root.context
            ExpressiveSettingsHelper.styleExpressiveCard(binding.cardFilterListItem, cornerRadiusDp = 18f)

            val accent = ExpressiveSettingsHelper.resolveAccentColor(ctx)
            val rounding = ctx.resources.displayMetrics.density * 18
            val position = bindingAdapterPosition
            val first = currentList.getOrNull(position - 1)?.enabled != item.enabled
            val last = currentList.getOrNull(position + 1)?.enabled != item.enabled
            binding.cardFilterListItem.shapeAppearanceModel = binding.cardFilterListItem.shapeAppearanceModel.toBuilder()
                .setTopLeftCornerSize(if (first) rounding else 0f)
                .setTopRightCornerSize(if (first) rounding else 0f)
                .setBottomLeftCornerSize(if (last) rounding else 0f)
                .setBottomRightCornerSize(if (last) rounding else 0f)
                .build()
            binding.cardFilterListItem.setCardBackgroundColor(androidx.core.graphics.ColorUtils.blendARGB(
                io.nekohasekai.sagernet.utils.Theme.resolveCardBackground(ctx), accent, if (item.enabled) .055f else 0f))
            binding.cardFilterListItem.strokeWidth = 0
            binding.textListName.setTextColor(if (item.enabled) accent else binding.textListMeta.currentTextColor)
            binding.switchListEnabled.contentDescription = item.name
            binding.textListName.text = item.name
            binding.badgeListCategory.setText(item.category.labelRes())
            val badgeAccent = when (item.category) {
                FilterCategory.SECURITY -> ExpressiveSettingsHelper.resolveSemanticColor(
                    ctx,
                    ExpressiveSettingsHelper.SemanticRole.ERROR,
                )
                FilterCategory.PRIVACY -> ExpressiveSettingsHelper.resolveSemanticColor(
                    ctx,
                    ExpressiveSettingsHelper.SemanticRole.WARNING,
                )
                FilterCategory.REGIONAL, FilterCategory.SOCIAL -> ExpressiveSettingsHelper.resolveSemanticColor(
                    ctx,
                    ExpressiveSettingsHelper.SemanticRole.INFO,
                )
                else -> ExpressiveSettingsHelper.resolveAccentColor(ctx)
            }
            ExpressiveSettingsHelper.styleExpressiveBadge(binding.badgeListCategory, badgeAccent, cornerRadiusDp = 8f)

            val rulesText = ctx.getString(R.string.adblock_list_rules_fmt, java.text.NumberFormat.getIntegerInstance().format(item.ruleCount))
            val updatedText = if (item.lastUpdated > 0L) {
                DateUtils.getRelativeTimeSpanString(
                    item.lastUpdated,
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS,
                ).toString()
            } else {
                ctx.getString(R.string.adblock_never_updated)
            }
            val quality = runCatching { org.json.JSONObject(item.qualityJson) }.getOrNull()
            val details = buildList {
                add("$rulesText • $updatedText")
                if (quality != null) {
                    val total = quality.optInt("dataLines")
                    val supported = quality.optInt("supportedLines")
                    add(ctx.getString(R.string.adblock_list_quality_fmt, supported, total,
                        quality.optInt("duplicateRules")))
                    if (item.enabled && quality.has("uniqueContribution")) {
                        add(ctx.getString(R.string.adblock_list_unique_fmt, quality.optInt("uniqueContribution")))
                    }
                } else if (item.lastUpdated > 0) {
                    add(ctx.getString(R.string.adblock_list_quality_legacy))
                }
                if (item.lastError.isNotBlank()) add(ctx.getString(R.string.adblock_list_update_failed))
            }
            binding.textListMeta.text = details.first() + if (item.lastError.isBlank()) "" else
                "\n" + ctx.getString(R.string.adblock_list_update_failed)
            binding.root.setOnClickListener {
                val reviewedCount = FilterListUpdater.reviewedRuleCount(item.lastError)
                val breakdown = buildList {
                    add(item.description.ifBlank { item.url })
                    addAll(details)
                    if (item.lastChecked > 0) add(ctx.getString(R.string.adblock_list_checked_fmt,
                        DateUtils.getRelativeTimeSpanString(item.lastChecked, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)))
                    quality?.optJSONObject("skipped")?.let { skipped ->
                        val labels = mapOf(
                            "cosmetic" to R.string.adblock_quality_cosmetic,
                            "regex" to R.string.adblock_quality_regex,
                            "modifier" to R.string.adblock_quality_modifier,
                            "pattern" to R.string.adblock_quality_pattern,
                            "invalid_domain" to R.string.adblock_quality_invalid,
                        )
                        labels.forEach { (reason, label) ->
                            val count = skipped.optInt(reason)
                            if (count > 0) add(ctx.getString(label, count))
                        }
                    }
                    if (reviewedCount != null) {
                        add(ctx.getString(R.string.adblock_list_shrink_fmt, item.ruleCount, reviewedCount))
                    } else if (item.lastError.isNotBlank()) add(item.lastError)
                }
                val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                    .setTitle(item.name).setMessage(breakdown.joinToString("\n"))
                    .setPositiveButton(android.R.string.ok, null)
                if (reviewedCount != null && item.enabled) {
                    dialog.setNeutralButton(R.string.adblock_list_accept_smaller) { _, _ ->
                        onAcceptSmaller(item, reviewedCount)
                    }
                }
                dialog.present()
            }

            binding.btnDeleteList.visibility = if (item.isBuiltIn) View.GONE else View.VISIBLE
            binding.btnDeleteList.setOnClickListener {
                HapticHelper.perform(ctx, it, HapticHelper.HapticKind.TAP)
                onDelete(item)
            }

            binding.switchListEnabled.setOnCheckedChangeListener(null)
            binding.switchListEnabled.isChecked = item.enabled
            binding.switchListEnabled.setOnCheckedChangeListener { buttonView, isChecked ->
                onToggle(item, isChecked)
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<FilterListEntity>() {
            override fun areItemsTheSame(oldItem: FilterListEntity, newItem: FilterListEntity) =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: FilterListEntity, newItem: FilterListEntity) =
                oldItem == newItem
        }
    }
}

sealed class RuleListEntry {
    abstract val stableId: String

    data class CustomRuleItem(val rule: CustomRuleEntity) : RuleListEntry() {
        override val stableId: String = "rule:${rule.id}"
    }

    data class WhitelistItem(val entry: WhitelistDomainEntity) : RuleListEntry() {
        override val stableId: String = "wl:${entry.domain}"
    }
}

class RuleOrWhitelistAdapter(
    private val onToggleRule: (CustomRuleEntity, Boolean) -> Unit,
    private val onDeleteRule: (CustomRuleEntity) -> Unit,
    private val onToggleWhitelist: (WhitelistDomainEntity, Boolean) -> Unit,
    private val onDeleteWhitelist: (WhitelistDomainEntity) -> Unit,
) : ListAdapter<RuleListEntry, RuleOrWhitelistAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAdblockRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemAdblockRuleBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: RuleListEntry) {
            val ctx = binding.root.context
            ExpressiveSettingsHelper.styleExpressiveCard(binding.cardRuleItem, cornerRadiusDp = 16f)

            when (item) {
                is RuleListEntry.CustomRuleItem -> {
                    val rule = item.rule
                    val isAllow = rule.type == CustomRuleType.ALLOW
                    binding.badgeRuleType.setText(if (isAllow) R.string.adblock_rule_mode_allow else R.string.adblock_rule_mode_block)
                    val role = if (isAllow) {
                        ExpressiveSettingsHelper.SemanticRole.SUCCESS
                    } else {
                        ExpressiveSettingsHelper.SemanticRole.ERROR
                    }
                    ExpressiveSettingsHelper.styleExpressiveBadge(
                        binding.badgeRuleType,
                        ExpressiveSettingsHelper.resolveSemanticColor(ctx, role),
                        cornerRadiusDp = 8f,
                    )
                    binding.textRulePattern.text = rule.pattern
                    binding.textRuleNote.visibility = View.GONE
                    binding.btnDeleteRule.visibility = View.VISIBLE

                    binding.switchRuleEnabled.setOnCheckedChangeListener(null)
                    binding.switchRuleEnabled.isChecked = rule.enabled
                    binding.switchRuleEnabled.setOnCheckedChangeListener { btn, checked ->
                        onToggleRule(rule, checked)
                    }
                    binding.btnDeleteRule.setOnClickListener {
                        HapticHelper.perform(ctx, it, HapticHelper.HapticKind.TAP)
                        onDeleteRule(rule)
                    }
                }

                is RuleListEntry.WhitelistItem -> {
                    val wl = item.entry
                    binding.badgeRuleType.setText(if (wl.isCuratedPassthrough) R.string.adblock_list_builtin else R.string.adblock_rule_mode_whitelist)
                    val role = if (wl.isCuratedPassthrough) {
                        ExpressiveSettingsHelper.SemanticRole.INFO
                    } else {
                        ExpressiveSettingsHelper.SemanticRole.SUCCESS
                    }
                    ExpressiveSettingsHelper.styleExpressiveBadge(
                        binding.badgeRuleType,
                        ExpressiveSettingsHelper.resolveSemanticColor(ctx, role),
                        cornerRadiusDp = 8f,
                    )
                    binding.textRulePattern.text = wl.domain
                    if (wl.note.isNotBlank()) {
                        binding.textRuleNote.text = wl.note
                        binding.textRuleNote.visibility = View.VISIBLE
                    } else {
                        binding.textRuleNote.visibility = View.GONE
                    }
                    binding.btnDeleteRule.visibility = if (wl.isCuratedPassthrough) View.GONE else View.VISIBLE

                    binding.switchRuleEnabled.setOnCheckedChangeListener(null)
                    binding.switchRuleEnabled.isChecked = wl.enabled
                    binding.switchRuleEnabled.setOnCheckedChangeListener { btn, checked ->
                        onToggleWhitelist(wl, checked)
                    }
                    binding.btnDeleteRule.setOnClickListener {
                        HapticHelper.perform(ctx, it, HapticHelper.HapticKind.TAP)
                        onDeleteWhitelist(wl)
                    }
                }
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<RuleListEntry>() {
            override fun areItemsTheSame(oldItem: RuleListEntry, newItem: RuleListEntry) =
                oldItem.stableId == newItem.stableId

            override fun areContentsTheSame(oldItem: RuleListEntry, newItem: RuleListEntry) =
                oldItem == newItem
        }
    }
}

class DnsLogAdapter(
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val onQuickToggle: (DnsLogEntity) -> Unit,
    private val onDetails: (DnsLogEntity) -> Unit,
) : ListAdapter<DnsLogEntity, DnsLogAdapter.ViewHolder>(DIFF) {

    private val apps = android.util.LruCache<String, Pair<String, Drawable?>>(64)
    override fun onViewRecycled(holder: ViewHolder) {
        holder.loading?.cancel()
        super.onViewRecycled(holder)
    }

    private val timeFormat = SimpleDateFormat("d MMM · HH:mm:ss", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAdblockDnsLogBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemAdblockDnsLogBinding) :
        RecyclerView.ViewHolder(binding.root) {

        var loading: kotlinx.coroutines.Job? = null

        fun bind(item: DnsLogEntity) {
            loading?.cancel()
            val ctx = binding.root.context
            ExpressiveSettingsHelper.styleExpressiveCard(binding.cardDnsLogItem, cornerRadiusDp = 16f)

            binding.textLogDomain.text = item.domain
            val role = if (item.blocked) {
                ExpressiveSettingsHelper.SemanticRole.ERROR
            } else {
                ExpressiveSettingsHelper.SemanticRole.SUCCESS
            }
            binding.badgeLogStatus.text = ctx.getString(
                if (item.blocked) R.string.adblock_log_badge_blocked else R.string.adblock_log_badge_allowed,
            )
            ExpressiveSettingsHelper.styleExpressiveBadge(
                binding.badgeLogStatus,
                ExpressiveSettingsHelper.resolveSemanticColor(ctx, role),
                cornerRadiusDp = 8f,
            )

            val formattedTime = synchronized(timeFormat) { timeFormat.format(Date(item.timestampMs)) }
            val details = AdblockLogDetails.fromLog(item)
            val reason = when {
                !details?.cnameTarget.isNullOrBlank() -> ctx.getString(R.string.adblock_cname_log_fmt, details?.cnameTarget, details?.reason)
                item.blockReason == "temporary_allow" -> ctx.getString(R.string.adblock_temporary_title)
                else -> item.blockReason
            }
            binding.textLogMeta.text = listOf(formattedTime, details?.stage?.uppercase().orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")

            val pkg = details?.packageName.orEmpty()
            val reasonText = ctx.reasonLabel(reason)
            fun showApp(name: String, icon: Drawable?) {
                binding.logPackage.text = listOf(name, reasonText).filter { it.isNotBlank() }.joinToString(" · ")
                if (icon != null) {
                    binding.logAppIcon.clearColorFilter()
                    binding.logAppIcon.setImageDrawable(icon.constantState?.newDrawable(ctx.resources) ?: icon)
                } else {
                    binding.logAppIcon.setImageResource(R.drawable.ic_action_dns)
                    binding.logAppIcon.setColorFilter(ExpressiveSettingsHelper.resolveAccentColor(ctx))
                }
            }
            val cached = apps.get(pkg)
            showApp(cached?.first ?: pkg.ifBlank { ctx.getString(R.string.route_rule_unknown_apps) }, cached?.second)
            if (pkg.isNotBlank() && cached == null) {
                loading = scope.launch {
                    val resolved = withContext(Dispatchers.IO) {
                        val pm = ctx.packageManager
                        runCatching {
                            val info = pm.getApplicationInfo(pkg, 0)
                            info.loadLabel(pm).toString() to info.loadIcon(pm)
                        }.getOrElse { pkg to null }
                    }
                    apps.put(pkg, resolved)
                    showApp(resolved.first, resolved.second)
                }
            }
            binding.root.setOnLongClickListener {
                onQuickToggle(item)
                true
            }
            binding.root.setOnClickListener {
                HapticHelper.perform(ctx, it, HapticHelper.HapticKind.TAP)
                onDetails(item)
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<DnsLogEntity>() {
            override fun areItemsTheSame(oldItem: DnsLogEntity, newItem: DnsLogEntity): Boolean {
                return if (oldItem.id != 0L && newItem.id != 0L) {
                    oldItem.id == newItem.id
                } else {
                    oldItem.timestampMs == newItem.timestampMs && oldItem.domain == newItem.domain
                }
            }

            override fun areContentsTheSame(oldItem: DnsLogEntity, newItem: DnsLogEntity) =
                oldItem == newItem
        }
    }
}

data class AdBlockAppItem(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val isSystemApp: Boolean,
    val isBypassed: Boolean,
)

class AdBlockAppAdapter(
    private val onToggleBypass: (AdBlockAppItem, Boolean) -> Unit,
) : ListAdapter<AdBlockAppItem, AdBlockAppAdapter.ViewHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAdblockAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(private val binding: ItemAdblockAppBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: AdBlockAppItem) {
            val ctx = binding.root.context
            ExpressiveSettingsHelper.styleExpressiveCard(binding.cardAppItem, cornerRadiusDp = 18f)

            binding.iconApp.setImageDrawable(item.icon)
            binding.textAppName.text = item.label
            binding.textAppPackage.text = item.packageName
            binding.badgeAppType.text = ctx.getString(
                if (item.isSystemApp) R.string.adblock_apps_badge_system else R.string.adblock_apps_badge_user,
            )
            val role = if (item.isSystemApp) {
                ExpressiveSettingsHelper.SemanticRole.NEUTRAL
            } else {
                ExpressiveSettingsHelper.SemanticRole.INFO
            }
            ExpressiveSettingsHelper.styleExpressiveBadge(
                binding.badgeAppType,
                ExpressiveSettingsHelper.resolveSemanticColor(ctx, role),
                cornerRadiusDp = 8f,
            )

            binding.switchAppBypass.setOnCheckedChangeListener(null)
            binding.switchAppBypass.isChecked = item.isBypassed
            binding.switchAppBypass.setOnCheckedChangeListener { btn, checked ->
                onToggleBypass(item, checked)
            }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<AdBlockAppItem>() {
            override fun areItemsTheSame(oldItem: AdBlockAppItem, newItem: AdBlockAppItem) =
                oldItem.packageName == newItem.packageName

            override fun areContentsTheSame(oldItem: AdBlockAppItem, newItem: AdBlockAppItem) =
                oldItem == newItem
        }
    }
}
