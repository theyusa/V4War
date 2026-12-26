package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.types.Direct
import org.json.JSONObject

/** Synthetic Direct profile: generates configuration, never starts a core or sends traffic. */
object DiagnosticConfigCheck {
    fun generate(settings: GeneratorSettings): JSONObject {
        val direct = Direct().apply { name = "Diagnostics Direct" }
        val result = ConfigGenerator(ProfileProvider { id -> if (id == 1L) direct else null }, settings).build(1L)
        check(result.error.isNullOrEmpty()) { "Configuration generation failed" }
        return JSONObject(result.coreConfig)
    }

    fun matches(config: JSONObject, path: String, expected: Boolean): Boolean {
        require(path in allowedPaths) { "Unsupported configuration assertion" }
        val parts = path.split('.')
        var node = config
        for (part in parts.dropLast(1)) {
            node = if (part == "tun") {
                val inbounds = node.optJSONArray("inbounds") ?: return false
                (0 until inbounds.length()).mapNotNull { inbounds.optJSONObject(it) }
                    .firstOrNull { it.optString("type") == "tun" } ?: return false
            } else node.optJSONObject(part) ?: return !expected
        }
        val actual = node.opt(parts.last())
        return when (actual) {
            null -> !expected
            is Boolean -> actual == expected
            else -> expected
        }
    }

    val allowedPaths: Set<String> = setOf(
        "lx.fast_fail", "dns.disable_cache", "dns.reverse_mapping", "dns.optimistic",
        "tun.include_package", "tun.exclude_package", "tun.strict_route", "tun.auto_route",
        "tun.platform.http_proxy"
    )
}
