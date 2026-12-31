package io.nekohasekai.sagernet.route

import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import java.util.UUID

/** DNS and connection metadata have a deliberately small common set of conditions. */
object RoutingAdblockPolicy {
    const val INHERIT = "inherit"
    const val APPLY = "apply"
    const val BYPASS = "bypass"
    private val terminalActions = setOf("route", "bypass", "reject")
    private val sharedFields = setOf(
        "domain", "domain_suffix", "domain_keyword", "domain_regex",
        "package_name", "package_name_regex", "inbound", "match_any",
    )
    private val sharedInbounds = setOf("tun-in", "mixed-in")

    fun normalize(mode: String): String = mode.takeIf { it == APPLY || it == BYPASS } ?: INHERIT

    fun ensureId(rule: RouteRule) {
        rule.adblock_policy = normalize(rule.adblock_policy)
        if (rule.adblock_policy != INHERIT && rule.adblock_rule_id.isBlank()) {
            rule.adblock_rule_id = UUID.randomUUID().toString()
        }
    }

    fun supports(rule: RouteRule): Boolean {
        val action = rule.effectiveAction()
        if (action !in terminalActions && action != "route-options") return false
        if (RuleType.ofId(rule.type) == RuleType.ENDPOINT_PREFERRED_BY) return false
        if (rule.invert || rule.override_address.isNotBlank() || rule.override_port.isNotBlank()) return false
        if (rule.package_name.any { it.trim() == RouteRule.UNKNOWN_PACKAGE }) return false
        if (rule.inbound.any { it.isNotBlank() && it.trim() !in sharedInbounds }) return false
        return rule.nonDefaultAttributes().all { it in sharedFields || it in setOf(
            "reject_method", "no_drop", "tls_fragment", "tls_fragment_fallback_delay", "tls_record_fragment",
        ) }
    }

    /**
     * Explicit choices follow profile order. A terminal inherited route which may
     * already have caught traffic is a guard: DNS cannot prove a later route is
     * reachable when an earlier rule depends on port, IP, rule-set, or inversion.
     * In that case retain the configured default rather than widening an exemption.
     */
    fun compile(profile: RouteProfile?, selectedOnly: Boolean, emittedIndexes: List<Int>? = null): String {
        val rules = profile?.rules.orEmpty()
        val included = emittedIndexes?.toSet()
        val lastExplicit = rules.indices.lastOrNull { index ->
            val rule = rules[index]
            !rule.disabled && (included == null || index in included) && normalize(rule.adblock_policy) != INHERIT
        } ?: -1
        if (lastExplicit < 0 && !selectedOnly) return ""
        val out = JsonArray()
        for ((index, rule) in rules.withIndex()) {
            if (index > lastExplicit) break
            if (rule.disabled || (included != null && index !in included)) continue
            val mode = normalize(rule.adblock_policy)
            val action = rule.effectiveAction()
            if (mode == INHERIT && action !in terminalActions) continue
            require(mode == INHERIT || supports(rule)) {
                "Unsupported adblock routing conditions in rule ${rule.name.ifBlank { (index + 1).toString() }}"
            }
            val obj = jsonObjectOf(
                "id" to rule.adblock_rule_id.ifBlank { "${profile?.id ?: 0}:$index" },
                "name" to rule.name.ifBlank { "#${index + 1}" },
                "mode" to mode,
            )
            val supported = supports(rule)
            // Inverted and unsupported OR guards cannot safely be narrowed before DNS.
            if (!rule.invert && (supported || !rule.match_any)) {
                fun put(key: String, values: List<String>) {
                    val normalized = values.map(String::trim).filter(String::isNotEmpty)
                    if (normalized.isNotEmpty()) obj[key] = JsonValues.stringArray(normalized)
                }
                put("domain", rule.domain)
                put("domain_suffix", rule.domain_suffix)
                put("domain_keyword", rule.domain_keyword)
                put("domain_regex", rule.domain_regex)
                // Unknown-app inherited guards must err on scope safety.
                if (RouteRule.UNKNOWN_PACKAGE !in rule.package_name) {
                    put("package_name", rule.package_name)
                    put("package_name_regex", rule.package_name_regex)
                }
                val inbounds = rule.inbound.map(String::trim).filter(String::isNotEmpty)
                // Dropping some inbound alternatives would narrow a conservative guard.
                if (inbounds.all { it in sharedInbounds }) put("inbound", inbounds)
                if (rule.match_any) obj["match_any"] = true
            }
            out.add(obj)
        }
        if (out.isEmpty() && !selectedOnly) return ""
        return JsonObject().also {
            it["selected_only"] = selectedOnly
            it["rules"] = out
        }.toCompact()
    }
}
