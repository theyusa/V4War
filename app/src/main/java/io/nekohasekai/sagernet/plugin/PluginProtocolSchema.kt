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
                PluginFieldSpec.TextField(
                    key = "pubkey",
                    titleRes = R.string.plugin_set_pubkey,
                    iconRes = R.drawable.ic_baseline_security_24,
                ),
                PluginFieldSpec.TextField(
                    key = "socks_username",
                    titleRes = R.string.username_opt,
                    iconRes = R.drawable.ic_baseline_security_24,
                ),
                PluginFieldSpec.TextField(
                    key = "socks_password",
                    titleRes = R.string.password_opt,
                    iconRes = R.drawable.ic_baseline_security_24,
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
                    key = "encryption_method",
                    titleRes = R.string.plugin_set_enc_method,
                    iconRes = R.drawable.ic_baseline_security_24,
                    options = listOf(
                        "xor" to "XOR",
                        "chacha20" to "ChaCha20",
                        "aes-128-gcm" to "AES-128-GCM",
                        "aes-192-gcm" to "AES-192-GCM",
                        "aes-256-gcm" to "AES-256-GCM",
                        "none" to "None",
                    ),
                    defaultValue = "xor",
                ),
                PluginFieldSpec.TextField(
                    key = "encryption_key",
                    titleRes = R.string.plugin_set_enc_key,
                    iconRes = R.drawable.ic_baseline_code_24,
                ),
                PluginFieldSpec.ChoiceField(
                    key = "upload_compression",
                    titleRes = R.string.plugin_set_upload_comp,
                    iconRes = R.drawable.ic_baseline_compare_arrows_24,
                    options = listOf("off" to "Off", "zstd" to "Zstd", "lz4" to "LZ4", "zlib" to "Zlib"),
                    defaultValue = "off",
                ),
                PluginFieldSpec.ChoiceField(
                    key = "download_compression",
                    titleRes = R.string.plugin_set_download_comp,
                    iconRes = R.drawable.ic_baseline_compare_arrows_24,
                    options = listOf("off" to "Off", "zstd" to "Zstd", "lz4" to "LZ4", "zlib" to "Zlib"),
                    defaultValue = "off",
                ),
                PluginFieldSpec.ChoiceField(
                    key = "strategy",
                    titleRes = R.string.plugin_set_strategy,
                    iconRes = R.drawable.ic_baseline_tune_24,
                    options = listOf(
                        "lowest_latency" to "Lowest Latency",
                        "least_loss" to "Least Loss",
                        "hybrid" to "Hybrid",
                        "round_robin" to "Round Robin",
                        "random" to "Random",
                        "loss_then_latency" to "Loss Then Latency",
                    ),
                    defaultValue = "lowest_latency",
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
                PluginFieldSpec.ChoiceField(
                    key = "congestion_control",
                    titleRes = R.string.plugin_set_congestion,
                    iconRes = R.drawable.ic_baseline_speed_24,
                    options = listOf("bbr" to "BBR", "dcubic" to "dCUBIC"),
                    defaultValue = "bbr",
                ),
                PluginFieldSpec.SwitchField(
                    key = "authoritative",
                    titleRes = R.string.plugin_set_authoritative,
                    iconRes = R.drawable.ic_baseline_tune_24,
                    defaultValue = false,
                ),
                PluginFieldSpec.TextField(
                    key = "cert",
                    titleRes = R.string.plugin_set_cert,
                    iconRes = R.drawable.ic_baseline_security_24,
                    multiline = true,
                ),
                PluginFieldSpec.TextField(
                    key = "socks_username",
                    titleRes = R.string.username_opt,
                    iconRes = R.drawable.ic_baseline_security_24,
                ),
                PluginFieldSpec.TextField(
                    key = "socks_password",
                    titleRes = R.string.password_opt,
                    iconRes = R.drawable.ic_baseline_security_24,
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
                PluginFieldSpec.TextField(
                    key = "sni",
                    titleRes = R.string.plugin_set_sni,
                    iconRes = R.drawable.baseline_public_24,
                ),
                PluginFieldSpec.TextField(
                    key = "pinned_certchain_sha256",
                    titleRes = R.string.plugin_set_pinned_sha256,
                    iconRes = R.drawable.ic_baseline_security_24,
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
                PluginFieldSpec.ChoiceField(
                    key = "handshake_mode",
                    titleRes = R.string.plugin_set_handshake_mode,
                    iconRes = R.drawable.ic_baseline_speed_24,
                    options = listOf(
                        "" to "Auto",
                        "HANDSHAKE_STANDARD" to "Standard (1-RTT)",
                        "HANDSHAKE_NO_WAIT" to "No Wait (0-RTT)",
                    ),
                    defaultValue = "",
                ),
                PluginFieldSpec.TextField(
                    key = "mtu",
                    titleRes = R.string.plugin_set_mtu,
                    iconRes = R.drawable.ic_baseline_tune_24,
                    defaultValue = "1400",
                    isNumber = true,
                ),
                PluginFieldSpec.TextField(
                    key = "port_bindings",
                    titleRes = R.string.plugin_set_port_bindings,
                    iconRes = R.drawable.ic_baseline_layers_24,
                ),
                PluginFieldSpec.TextField(
                    key = "traffic_pattern",
                    titleRes = R.string.plugin_set_traffic_pattern,
                    iconRes = R.drawable.ic_baseline_code_24,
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
                    key = "sni",
                    titleRes = R.string.plugin_set_sni,
                    iconRes = R.drawable.baseline_public_24,
                ),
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
                    key = "quic",
                    titleRes = R.string.plugin_set_quic,
                    iconRes = R.drawable.ic_baseline_compare_arrows_24,
                    defaultValue = false,
                ),
                PluginFieldSpec.SwitchField(
                    key = "padding",
                    titleRes = R.string.plugin_set_padding,
                    iconRes = R.drawable.ic_baseline_security_24,
                    defaultValue = true,
                ),
                PluginFieldSpec.SwitchField(
                    key = "insecure_concurrency",
                    titleRes = R.string.plugin_set_insecure_concurrency,
                    iconRes = R.drawable.ic_baseline_security_24,
                    defaultValue = false,
                ),
                PluginFieldSpec.SwitchField(
                    key = "uot",
                    titleRes = R.string.hotspot_gateway_uot,
                    iconRes = R.drawable.ic_baseline_compare_arrows_24,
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
                PluginFieldSpec.TextField(
                    key = "exit_nodes",
                    titleRes = R.string.plugin_set_exit_nodes,
                    iconRes = R.drawable.baseline_public_24,
                ),
                PluginFieldSpec.TextField(
                    key = "exclude_nodes",
                    titleRes = R.string.plugin_set_exclude_nodes,
                    iconRes = R.drawable.ic_baseline_tune_24,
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
