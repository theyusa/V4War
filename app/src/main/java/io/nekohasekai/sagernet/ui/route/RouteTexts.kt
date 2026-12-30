package io.nekohasekai.sagernet.ui.route

import android.content.Context
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import androidx.room.InvalidationTracker
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.outbound.OutboundFactory
import io.nekohasekai.sagernet.route.OutboundIds
import io.nekohasekai.sagernet.route.RouteRule
import io.nekohasekai.sagernet.route.RuleSets

/** Display texts shared by the routing screens. Action and field tokens are the sing-box / desktop names. */
internal object RouteTexts {

    const val WARP_BYPASS = "warp-bypass"

    /** proxy, direct, block, warp-bypass, the server's name from [servers], or "missing server". */
    fun outboundName(context: Context, id: Long, servers: Map<Long, String>): String = when (id) {
        OutboundIds.PROXY, OutboundIds.DIRECT, OutboundIds.BLOCK, OutboundIds.WARP_BYPASS -> OutboundIds.toName(id)
        OutboundIds.HIJACK_DNS -> "hijack-dns"
        else -> servers[id] ?: context.getString(R.string.route_rule_missing_server, id)
    }

    fun actionLabel(context: Context, rule: RouteRule, servers: Map<Long, String>? = null): String {
        fun detail(value: String) = if (value.isBlank()) "" else " (${value.trim()})"
        return when (val action = rule.effectiveAction()) {
            "route", "bypass" -> {
                val out = FlowExit.outbound(rule.outbound_id)
                val destination = when {
                    out != FlowExit.OTHER -> out.title(context)
                    servers != null -> outboundName(context, rule.outbound_id, servers)
                    else -> context.getString(R.string.route_flow_server)
                }
                if (action == "bypass") context.getString(R.string.home_route_bypass) + " → " + destination else destination
            }
            "reject" -> FlowExit.BLOCK.title(context) + detail(rule.reject_method)
            "hijack-dns" -> context.getString(R.string.route_flow_hijack)
            "resolve" -> context.getString(R.string.route_tester_action_resolve) + detail(rule.strategy)
            "sniff" -> context.getString(R.string.route_tester_action_sniff)
            "route-options" -> context.getString(R.string.route_tester_action_route_options)
            else -> action
        }
    }

    fun actionColor(context: Context, rule: RouteRule): Int =
        if (rule.effectiveAction() == "hijack-dns") context.getColor(R.color.color_route_config)
        else rule.flowExit().color(context)

    fun ruleAction(context: Context, rule: RouteRule, servers: Map<Long, String>): CharSequence =
        SpannableStringBuilder(actionLabel(context, rule, servers)).apply {
            setSpan(ForegroundColorSpan(actionColor(context,rule)), 0, length, 0)
        }

    /** The main conditions, e.g. "suffix: google.com +2 · rule-set: geosite-ir". */
    fun ruleConditions(context: Context, rule: RouteRule, appLabels: Map<String, String> = emptyMap()): String {
        val parts = ArrayList<String>()
        fun list(label: String, values: List<String>, show: (String) -> String = { it }) {
            val items = values.map { it.trim() }.filter { it.isNotEmpty() }
            if (items.isEmpty()) return
            parts.add(label + ": " + show(items[0]) + if (items.size > 1) " +" + (items.size - 1) else "")
        }

        fun scalar(label: String, value: String) {
            if (value.isNotBlank()) parts.add(label + ": " + value.trim())
        }

        list(context.getString(R.string.route_rule_domain_suffix), rule.domain_suffix)
        list(context.getString(R.string.route_rule_domain), rule.domain)
        list(context.getString(R.string.route_rule_domain_keyword), rule.domain_keyword)
        list(context.getString(R.string.route_rule_domain_regex), rule.domain_regex)
        list(context.getString(R.string.route_rule_rule_sets), rule.rule_set) { RuleSetLabels.shortName(it) }
        list(context.getString(R.string.route_rule_ip_cidr), rule.ip_cidr)
        if (rule.ip_is_private) parts.add(context.getString(R.string.route_summary_private_ip))
        list(context.getString(R.string.route_rule_apps), rule.package_name) {
            if (it == RouteRule.UNKNOWN_PACKAGE) context.getString(R.string.route_rule_unknown_apps) else appLabels[it] ?: it
        }
        list(context.getString(R.string.route_rule_package_name_regex), rule.package_name_regex)
        list(context.getString(R.string.route_rule_process_name), rule.process_name)
        list(context.getString(R.string.route_rule_process_path), rule.process_path)
        list(context.getString(R.string.route_rule_process_path_regex), rule.process_path_regex)
        list(context.getString(R.string.route_rule_port), rule.port)
        list(context.getString(R.string.route_rule_port_range), rule.port_range)
        scalar(context.getString(R.string.route_rule_protocol), rule.protocol)
        scalar(context.getString(R.string.route_rule_network), rule.network)
        scalar(context.getString(R.string.route_rule_ip_version), rule.ip_version)
        list(context.getString(R.string.route_rule_source_ip_cidr), rule.source_ip_cidr)
        if (rule.source_ip_is_private) parts.add(context.getString(R.string.route_summary_private_source_ip))
        list("source port", rule.source_port)
        list("source port range", rule.source_port_range)
        list("inbound", rule.inbound)
        list("network type", rule.network_type)
        if (rule.network_is_expensive) parts.add(context.getString(R.string.route_summary_metered))
        list(context.getString(R.string.route_rule_wifi_ssid), rule.wifi_ssid)
        list(context.getString(R.string.route_rule_wifi_bssid), rule.wifi_bssid)
        if (parts.isEmpty()) {
            parts.add(context.getString(R.string.route_summary_no_conditions))
        }
        when (rule.adblock_policy) {
            "apply" -> parts.add(context.getString(R.string.route_adblock_apply))
            "bypass" -> parts.add(context.getString(R.string.route_adblock_bypass))
        }
        if (rule.match_any) parts.add(context.getString(R.string.route_summary_match_any))
        if (rule.invert) parts.add(context.getString(R.string.route_summary_inverted))
        return parts.joinToString(" · ")
    }

    /** Epoch seconds as a short date and time. */
    fun dateTime(context: Context, epochSeconds: Long): String = DateUtils.formatDateTime(
        context, epochSeconds * 1000,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
    )
}

/** Server profiles as route targets. Both read the database: call them off the main thread. */
internal object RouteServers {

    /** [list]'s result until the profiles or groups change or [release] drops it. */
    @Volatile
    private var cached: List<Pair<Long, String>>? = null
    private var generation = 0L
    private val registration = Any()
    private var observing = false

    /**
     * Every server profile as (id, "[group] name"), groups and profiles in their list order. Auto selectors are left
     * out: they are not a fixed server, so a rule routing to one fails the build (generate.cpp:1281-1286).
     */
    fun list(): List<Pair<Long, String>> {
        val keep = observe()
        cached?.let { return it }
        val start = synchronized(this) { generation }
        val invalidTypes = HashMap<String, Boolean>()
        val out = ArrayList<Pair<Long, String>>()
        for (group in SagerDatabase.groupDao.allGroups()) {
            val prefix = "[" + group.displayName() + "] "
            val rows = SagerDatabase.proxyDao.getNamesByGroup(group.id).filter { it.type != "autoselector" }
            // The name column is the outbound's name, its display name unless it is blank or the outbound unusable.
            val parsed = names(rows.filter {
                it.name.isNullOrBlank() || invalidTypes.getOrPut(it.type) { OutboundFactory.newByType(it.type).invalid }
            }.map { it.id })
            for (row in rows) {
                val name = parsed[row.id] ?: row.name?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                out.add(row.id to prefix + name)
            }
        }
        if (keep) synchronized(this) { if (generation == start) cached = out }
        return out
    }

    /** Drops [list]'s result; the route profile editor lets go of it when it closes. */
    fun release() {
        synchronized(this) {
            generation++
            cached = null
        }
    }

    /**
     * Whether writes to the profiles and groups drop [list]'s result, so it may be kept. Its own lock: the tracker
     * calls [release] while holding the one [InvalidationTracker.addObserver] takes.
     */
    private fun observe(): Boolean = synchronized(registration) {
        if (!observing) observing = try {
            SagerDatabase.instance.invalidationTracker.addObserver(
                object : InvalidationTracker.Observer(arrayOf(ProxyEntity.TABLE, ProxyGroup.TABLE)) {
                    override fun onInvalidated(tables: Set<String>) = release()
                }
            )
            true
        } catch (e: Exception) {
            Logs.w(e)
            false
        }
        observing
    }

    /** The display names of the server profiles among [ids]; missing ones are left out. */
    fun names(ids: Collection<Long>): Map<Long, String> {
        val wanted = ids.filter { it > 0 }.distinct()
        if (wanted.isEmpty()) return emptyMap()
        return ProfileManager.getProfiles(wanted).associate { it.id to it.displayName() }
    }
}

internal object RuleSetLabels {

    /** A rule-set name as is; an .srs URL as its file name. */
    fun shortName(entry: String): String =
        if (RuleSets.isUrl(entry)) Uri.parse(entry.trim()).lastPathSegment ?: entry else entry

    /** Where a rule-set comes from: "owner/repo" for GitHub files, else the host. */
    fun source(url: String): String {
        val uri = Uri.parse(url.trim())
        val host = uri.host ?: return url
        if (host.equals("raw.githubusercontent.com", true) || host.equals("github.com", true)) {
            val segments = uri.pathSegments
            if (segments.size >= 2) return segments[0] + "/" + segments[1]
        }
        return host
    }
}
