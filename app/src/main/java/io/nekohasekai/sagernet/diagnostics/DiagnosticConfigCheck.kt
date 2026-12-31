package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratedConfig
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput

import org.json.JSONArray
import org.json.JSONObject

/** Synthetic profile fixtures: generate configuration, never start a core or send traffic. */
object DiagnosticConfigCheck {
    fun generate(settings: GeneratorSettings, routing: RoutingInput = RoutingInput.DEFAULT, fixture: DiagnosticConfigFixture = DiagnosticConfigFixture.DIRECT): JSONObject {
        return JSONObject(build(settings, routing, fixture).coreConfig)
    }

    internal fun build(settings: GeneratorSettings, routing: RoutingInput, fixture: DiagnosticConfigFixture): GeneratedConfig {
        val direct = fixture.outbound()
        val result = ConfigGenerator(ProfileProvider { id -> if (id == 1L) direct else null }, settings, routing = routing).build(1L)
        check(result.error.isNullOrEmpty()) { "Configuration generation failed" }
        return result
    }

    private fun value(config: JSONObject, path: String): Any? {
        val parts = path.split('.')
        var node = config
        for (part in parts.dropLast(1)) {
            if (part == "tun") {
                val inbounds = node.optJSONArray("inbounds") ?: error("Missing inbounds")
                node = (0 until inbounds.length()).mapNotNull { inbounds.optJSONObject(it) }
                    .singleOrNull { it.optString("type") == "tun" } ?: error("Expected one TUN inbound")
            } else {
                if (!node.has(part)) {
                    if (part == "dns") error("Missing DNS configuration")
                    return null
                }
                node = node.optJSONObject(part) ?: error("Invalid configuration field type")
            }
        }
        return node.opt(parts.last())
    }

    fun matches(config: JSONObject, path: String, expected: Boolean): Boolean {
        require(path in allowedPaths) { "Unsupported configuration assertion" }
        if (path in DiagnosticDnsConfigEvidence.paths) return DiagnosticDnsConfigEvidence.evaluate(config, path) == expected
        if (path in DiagnosticTransportConfigEvidence.paths) return DiagnosticTransportConfigEvidence.evaluate(config, path) == expected
        return try {
            val actual = value(config, path)
            val enabled = when (path) {
                "lx.fast_fail" -> when (actual) {
                    null -> false
                    is Boolean -> actual
                    is JSONObject -> true // explicit object form; subfields are separately asserted
                    else -> return false
                }
                "dns.optimistic", "tun.platform.http_proxy" -> when (actual) {
                    null -> false
                    is Boolean -> if (path == "dns.optimistic") actual else return false
                    is JSONObject -> when (val flag = actual.opt("enabled")) {
                        null -> false
                        is Boolean -> flag
                        else -> return false
                    }
                    else -> return false
                }
                in packagePaths, "dns.adaptive_direct_servers" -> when (actual) {
                    null -> false
                    is JSONArray -> strings(actual).isNotEmpty()
                    else -> return false
                }
                else -> when (actual) {
                    null -> false
                    is Boolean -> actual
                    else -> return false
                }
            }
            enabled == expected
        } catch (_: Exception) { false }
    }

    fun matchesScalar(config: JSONObject, key: DiagnosticScalarSetting, expected: DiagnosticScalarValue): Boolean {
        key.requireValid(expected)
        return try {
            val actual = value(config, key.configPath)
            when (expected) {
                is DiagnosticScalarValue.Integer -> when (actual) {
                    is Int -> actual == expected.value
                    is Long -> actual == expected.value.toLong()
                    else -> false
                }
                is DiagnosticScalarValue.Choice -> if (expected.value == "auto") actual == null else actual == expected.value
            }
        } catch (_: Exception) { false }
    }

    fun matchesPackages(config: JSONObject, path: String, expected: List<String>): Boolean {
        require(path in packagePaths)
        return try {
            when (val actual = value(config, path)) {
                null -> expected.isEmpty()
                is JSONArray -> strings(actual) == expected
                else -> false
            }
        } catch (_: Exception) { false }
    }

    private fun strings(array: JSONArray): List<String> = (0 until array.length()).map {
        (array.get(it) as? String)?.takeIf(String::isNotBlank) ?: error("Invalid string array")
    }

    val packagePaths = setOf("tun.include_package", "tun.exclude_package")
    val allowedPaths: Set<String> = packagePaths + DiagnosticDnsConfigEvidence.paths + DiagnosticTransportConfigEvidence.paths + setOf(
        "lx.fast_fail", "lx.fast_fail.ipv6_only", "lx.fast_fail.ipv6_probe.confirmed_only",
        "dns.disable_cache", "dns.disable_expire", "dns.reverse_mapping", "dns.optimistic",
        "dns.adaptive_direct_servers", "tun.strict_route", "tun.auto_route", "tun.platform.http_proxy"
    )
}
