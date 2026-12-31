package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.adblock.FilterParser
import io.nekohasekai.sagernet.outbound.config.GeneratedConfig
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RoutingAdblockPolicy
import io.nekohasekai.sagernet.route.RuleSetCatalog
import org.json.JSONObject

/** Synthetic fixtures only. Never replace a running core's lists or exception state. */
enum class DiagnosticAdblockCheck {
    FILTER_SYNTAX, GLOBAL, SELECTED_EMPTY, VPN_CACHE, VPN_NO_CACHE, PROXY;

    fun verify(): Boolean {
        if (this == FILTER_SYNTAX) {
            val parsed = FilterParser.parseLines(sequenceOf(
                "0.0.0.0 ads.example.invalid # ignored",
                "@@||safe.example.invalid^",
                "||tracker.example.invalid^\$important",
                "||removed.example.invalid^\$badfilter",
                "||removed.example.invalid^",
                "||page.example.invalid^\$script",
                "site.example.invalid##.banner",
            ))
            return parsed.blockDomains == setOf("ads.example.invalid", "tracker.example.invalid") &&
                parsed.importantBlocks == setOf("tracker.example.invalid") &&
                parsed.allowDomains == setOf("safe.example.invalid")
        }

        val generated = generate()
        val config = JSONObject(generated.coreConfig)
        if (config.getJSONObject("route").get("find_process") != true ||
            !DiagnosticConfigCheck.matches(config, "dns.disable_cache", this == VPN_NO_CACHE)) return false
        if (this == GLOBAL) return generated.adblockRoutingPolicy.isEmpty()
        val policy = JSONObject(generated.adblockRoutingPolicy)
        if (policy.get("selected_only") != true) return false
        val rules = policy.getJSONArray("rules")
        if (this == SELECTED_EMPTY) return rules.length() == 0
        if (rules.length() != 2) return false
        fun matches(index: Int, mode: String, key: String, value: String): Boolean {
            val rule = rules.getJSONObject(index)
            val conditions = rule.getJSONArray(key)
            return rule.get("mode") == mode && conditions.length() == 1 && conditions.get(0) == value
        }
        return matches(0, "bypass", "domain", "safe.example.invalid") &&
            matches(1, "apply", "package_name", "example.diagnostics.alpha")
    }

    internal fun generate(): GeneratedConfig {
        val scoped = this == VPN_CACHE || this == VPN_NO_CACHE || this == PROXY
        val profile = RouteProfile.defaultProfile()
        if (scoped) {
            fun add(rule: String, mode: String) {
                check(DiagnosticRouteMetadata.append(profile, rule, DiagnosticRouteTarget.DIRECT))
                profile.rules.last().adblock_policy = mode
            }
            add("domain:safe.example.invalid", RoutingAdblockPolicy.BYPASS)
            add("package:example.diagnostics.alpha", RoutingAdblockPolicy.APPLY)
            add("domain:off.example.invalid", RoutingAdblockPolicy.BYPASS)
            profile.rules.last().disabled = true
        }
        val settings = GeneratorSettings(
            adblockEnable = true, trafficStats = false, vpnMode = this != PROXY,
            adblockRoutingOnly = this != GLOBAL, dnsDisableCache = this == VPN_NO_CACHE,
        )
        return DiagnosticConfigCheck.build(settings, RoutingInput(profile, RuleSetCatalog(emptyList())),
            DiagnosticConfigFixture.DIRECT)
    }
}
