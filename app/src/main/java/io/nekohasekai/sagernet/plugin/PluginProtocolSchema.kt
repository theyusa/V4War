package io.nekohasekai.sagernet.plugin

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject

/** Typed field schema for structured per-protocol plugin settings (shared by global defaults and profile editor). */
sealed class PluginFieldSpec(
    val key: String,
    @StringRes val titleRes: Int,
    @DrawableRes val iconRes: Int,
) {
    class ChoiceField(
        key: String,
        @StringRes titleRes: Int,
        @DrawableRes iconRes: Int,
        val options: List<Pair<String, String>>,
        val defaultValue: String,
    ) : PluginFieldSpec(key, titleRes, iconRes)

    class TextField(
        key: String,
        @StringRes titleRes: Int,
        @DrawableRes iconRes: Int,
        val defaultValue: String = "",
        val isNumber: Boolean = false,
        val multiline: Boolean = false,
        val asLinesArray: Boolean = false,
        @StringRes val emptyHintRes: Int = 0,
    ) : PluginFieldSpec(key, titleRes, iconRes)

    class SwitchField(
        key: String,
        @StringRes titleRes: Int,
        @DrawableRes iconRes: Int,
        val defaultValue: Boolean = false,
        @StringRes val summaryRes: Int = 0,
    ) : PluginFieldSpec(key, titleRes, iconRes)
}

/** Descriptor for one external protocol plugin supported by V4War. */
data class PluginProtocolSpec(
    val protocolType: String,
    val engineName: String,
    val usesDynamicEndpoint: Boolean,
    val supportsAutoSelector: Boolean,
    val fields: List<PluginFieldSpec>,
)

/** Single source of truth for structured plugin protocol schemas across UI, validation, and runtime config. */
object PluginProtocolSchema {

    private val PROTO_ALIASES = mapOf(
        "dnst" to "dnstt",
        "stormdns" to "masterdns",
        "slipnet-enc" to "slipnet",
        "slipnet-bundle-enc" to "slipnet",
        "mierus" to "mieru",
        "naive+https" to "naive",
        "naive+quic" to "naive",
    )

    private val SPECS: Map<String, PluginProtocolSpec> = listOf(
        PluginProtocolSpec(
            protocolType = "dnstt",
            engineName = "Mygod/dnstt (dnstt-client)",
            usesDynamicEndpoint = false,
            supportsAutoSelector = true,
            fields = listOf(
                PluginFieldSpec.ChoiceField(
                    key = "transport",
                    titleRes = R.string.plugin_set_transport,
                    iconRes = R.drawable.ic_action_dns,
                    options = listOf("doh" to "DoH", "dot" to "DoT", "udp" to "UDP"),
                    defaultValue = "doh",
                ),
                PluginFieldSpec.TextField(
                    key = "resolver",
                    titleRes = R.string.plugin_set_resolver,
                    iconRes = R.drawable.ic_baseline_tune_24,
                ),
                PluginFieldSpec.ChoiceField(
                    key = "utls",
                    titleRes = R.string.plugin_set_utls,
                    iconRes = R.drawable.ic_baseline_security_24,
                    options = listOf("chrome" to "Chrome", "firefox" to "Firefox", "random" to "Random", "none" to "None"),
                    defaultValue = "chrome",
                ),
                PluginFieldSpec.TextField(
                    key = "mtu",
                    titleRes = R.string.plugin_set_mtu,
                    iconRes = R.drawable.ic_baseline_compare_arrows_24,
                    defaultValue = "1232",
                    isNumber = true,
                ),
            ),
        ),
        PluginProtocolSpec(
            protocolType = "masterdns",
            engineName = "MasterDnsVPN",
            usesDynamicEndpoint = false,
            supportsAutoSelector = true,
            fields = listOf(
                PluginFieldSpec.TextField(
                    key = "resolvers",
                    titleRes = R.string.plugin_set_resolvers,
                    iconRes = R.drawable.ic_action_dns,
                    multiline = true,
                    asLinesArray = true,
                ),
                PluginFieldSpec.ChoiceField(
                    key = "strategy",
                    titleRes = R.string.plugin_set_strategy,
                    iconRes = R.drawable.ic_baseline_tune_24,
                    options = listOf("fastest" to "Fastest", "round-robin" to "Round Robin", "random" to "Random"),
                    defaultValue = "fastest",
                ),
                PluginFieldSpec.TextField(
                    key = "workers",
                    titleRes = R.string.plugin_set_workers,
                    iconRes = R.drawable.ic_baseline_layers_24,
                    defaultValue = "4",
                    isNumber = true,
                ),
            ),
        ),
        PluginProtocolSpec(
            protocolType = "slipnet",
            engineName = "Slipstream-Rust (picoquic)",
            usesDynamicEndpoint = false,
            supportsAutoSelector = true,
            fields = listOf(
                PluginFieldSpec.ChoiceField(
                    key = "transport",
                    titleRes = R.string.plugin_set_transport,
                    iconRes = R.drawable.ic_action_dns,
                    options = listOf("udp" to "UDP", "doh" to "DoH", "dot" to "DoT"),
                    defaultValue = "udp",
                ),
                PluginFieldSpec.TextField(
                    key = "resolver",
                    titleRes = R.string.plugin_set_resolver,
                    iconRes = R.drawable.ic_baseline_tune_24,
                ),
                PluginFieldSpec.TextField(
                    key = "keepalive",
                    titleRes = R.string.plugin_set_keepalive,
                    iconRes = R.drawable.ic_baseline_compare_arrows_24,
                    defaultValue = "15",
                    isNumber = true,
                ),
            ),
        ),
        PluginProtocolSpec(
            protocolType = "juicity",
            engineName = "Juicity v0.5.0",
            usesDynamicEndpoint = false,
            supportsAutoSelector = true,
            fields = listOf(
                PluginFieldSpec.ChoiceField(
                    key = "congestion_control",
                    titleRes = R.string.plugin_set_congestion,
                    iconRes = R.drawable.ic_baseline_speed_24,
                    options = listOf("bbr" to "BBR", "cubic" to "CUBIC", "new_reno" to "New Reno"),
                    defaultValue = "bbr",
                ),
                PluginFieldSpec.ChoiceField(
                    key = "udp_relay_mode",
                    titleRes = R.string.plugin_set_udp_relay,
                    iconRes = R.drawable.ic_baseline_compare_arrows_24,
                    options = listOf("native" to "Native", "quic" to "QUIC"),
                    defaultValue = "native",
                ),
                PluginFieldSpec.SwitchField(
                    key = "allow_insecure",
                    titleRes = R.string.plugin_set_allow_insecure,
                    iconRes = R.drawable.ic_baseline_security_24,
                    defaultValue = false,
                ),
            ),
        ),
        PluginProtocolSpec(
            protocolType = "mieru",
            engineName = "enfein/mieru v3.41",
            usesDynamicEndpoint = false,
            supportsAutoSelector = true,
            fields = listOf(
                PluginFieldSpec.ChoiceField(
                    key = "transport",
                    titleRes = R.string.plugin_set_transport,
                    iconRes = R.drawable.ic_baseline_compare_arrows_24,
                    options = listOf("TCP" to "TCP", "UDP" to "UDP"),
                    defaultValue = "TCP",
                ),
                PluginFieldSpec.ChoiceField(
                    key = "multiplexing",
                    titleRes = R.string.plugin_set_multiplexing,
                    iconRes = R.drawable.ic_baseline_layers_24,
                    options = listOf("LOW" to "Low", "MIDDLE" to "Middle", "HIGH" to "High", "OFF" to "Off"),
                    defaultValue = "LOW",
                ),
                PluginFieldSpec.TextField(
                    key = "mtu",
                    titleRes = R.string.plugin_set_mtu,
                    iconRes = R.drawable.ic_baseline_tune_24,
                    defaultValue = "1400",
                    isNumber = true,
                ),
            ),
        ),
        PluginProtocolSpec(
            protocolType = "naive",
            engineName = "NaiveProxy (Chromium)",
            usesDynamicEndpoint = false,
            supportsAutoSelector = true,
            fields = listOf(
                PluginFieldSpec.TextField(
                    key = "concurrency",
                    titleRes = R.string.plugin_set_concurrency,
                    iconRes = R.drawable.ic_baseline_speed_24,
                    defaultValue = "1",
                    isNumber = true,
                ),
                PluginFieldSpec.TextField(
                    key = "extra_headers",
                    titleRes = R.string.plugin_set_extra_headers,
                    iconRes = R.drawable.ic_baseline_code_24,
                ),
                PluginFieldSpec.SwitchField(
                    key = "insecure_concurrency",
                    titleRes = R.string.plugin_set_insecure_concurrency,
                    iconRes = R.drawable.ic_baseline_security_24,
                    defaultValue = false,
                ),
            ),
        ),
        PluginProtocolSpec(
            protocolType = "tor",
            engineName = "Tor 0.4.9.18 (GuardianProject)",
            usesDynamicEndpoint = true,
            supportsAutoSelector = false,
            fields = listOf(
                PluginFieldSpec.ChoiceField(
                    key = "transport",
                    titleRes = R.string.plugin_set_pluggable_transport,
                    iconRes = R.drawable.ic_baseline_security_24,
                    options = listOf("none" to "Direct", "obfs4" to "obfs4", "snowflake" to "Snowflake", "webtunnel" to "WebTunnel"),
                    defaultValue = "none",
                ),
                PluginFieldSpec.TextField(
                    key = "bridges",
                    titleRes = R.string.plugin_set_bridges,
                    iconRes = R.drawable.ic_baseline_layers_24,
                    multiline = true,
                    asLinesArray = true,
                ),
                PluginFieldSpec.SwitchField(
                    key = "use_ipv6",
                    titleRes = R.string.plugin_set_use_ipv6,
                    iconRes = R.drawable.baseline_public_24,
                    defaultValue = false,
                ),
            ),
        ),
    ).associateBy { it.protocolType }

    @JvmStatic
    fun canonicalProtocolType(protocolType: String): String {
        val raw = protocolType.trim().lowercase()
        return PROTO_ALIASES[raw] ?: raw
    }

    @JvmStatic
    fun specFor(protocolType: String): PluginProtocolSpec? = SPECS[canonicalProtocolType(protocolType)]

    @JvmStatic
    fun readString(json: JsonObject, field: PluginFieldSpec): String {
        if (!json.contains(field.key)) return ""
        return when (field) {
            is PluginFieldSpec.ChoiceField -> json.string(field.key).trim()
            is PluginFieldSpec.TextField -> {
                if (field.asLinesArray && json.isArray(field.key)) {
                    val arr = json.array(field.key)
                    (0 until arr.size)
                        .mapNotNull { idx -> (arr[idx] as? String)?.trim()?.takeIf { it.isNotEmpty() } }
                        .joinToString("\n")
                } else if (field.isNumber) {
                    val s = json.string(field.key).trim()
                    s.ifEmpty { json.int(field.key).takeIf { it > 0 }?.toString().orEmpty() }
                } else {
                    json.string(field.key).trim()
                }
            }
            is PluginFieldSpec.SwitchField -> if (json.bool(field.key)) "true" else "false"
        }
    }

    @JvmStatic
    fun readBool(json: JsonObject, field: PluginFieldSpec.SwitchField): Boolean =
        if (json.contains(field.key)) json.bool(field.key) else field.defaultValue

    @JvmStatic
    fun writeValue(json: JsonObject, field: PluginFieldSpec, rawValue: Any?) {
        when (field) {
            is PluginFieldSpec.ChoiceField -> {
                val text = rawValue?.toString()?.trim().orEmpty()
                if (text.isEmpty()) json.remove(field.key) else json[field.key] = text
            }
            is PluginFieldSpec.TextField -> {
                val text = rawValue?.toString()?.trim().orEmpty()
                if (field.asLinesArray) {
                    val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                    if (lines.isEmpty()) {
                        json.remove(field.key)
                    } else {
                        json[field.key] = JsonArray().apply { lines.forEach { add(it) } }
                    }
                } else if (field.isNumber) {
                    val num = text.toIntOrNull()
                    if (num == null || num <= 0) json.remove(field.key) else json[field.key] = num
                } else {
                    if (text.isEmpty()) json.remove(field.key) else json[field.key] = text
                }
            }
            is PluginFieldSpec.SwitchField -> {
                when (rawValue) {
                    null -> json.remove(field.key)
                    is Boolean -> json[field.key] = rawValue
                    is String -> when (rawValue.trim().lowercase()) {
                        "true", "1", "yes" -> json[field.key] = true
                        "false", "0", "no" -> json[field.key] = false
                        else -> json.remove(field.key)
                    }
                    else -> json.remove(field.key)
                }
            }
        }
    }
}
