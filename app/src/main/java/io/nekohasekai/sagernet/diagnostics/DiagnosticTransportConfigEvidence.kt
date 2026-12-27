package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.WarpHop
import org.json.JSONObject

internal object DiagnosticTransportConfigEvidence {
    val paths = setOf("route.unqualified_quic_reject", "route.tcp_lookahead")

    fun evaluate(config: JSONObject, path: String): Boolean? = runCatching {
        val array = config.getJSONObject("route").getJSONArray("rules")
        val rules = (0 until array.length()).map { array.getJSONObject(it) }
        require(rules.all { it.get("action") is String })
        when (path) {
            "route.unqualified_quic_reject" -> {
                val rejects = rules.filter { it.opt("protocol") == "quic" && it.opt("action") == "reject" && it.keys().asSequence().toSet() == setOf("protocol", "action") }
                require(rejects.size <= 1)
                rejects.isNotEmpty()
            }
            "route.tcp_lookahead" -> {
                val sniff = rules.single { it.opt("action") == "sniff" }
                if (!sniff.has("tcp_lookahead")) false else {
                    val versions = sniff.getJSONObject("tcp_lookahead").getJSONArray("ip_version")
                    require(versions.length() == 1 && versions.get(0) == 6)
                    true
                }
            }
            else -> error("Unsupported transport assertion")
        }
    }.getOrNull()
}

/** Fixed builder fixtures; these assert configuration, never an actual MASQUE negotiation. */
enum class DiagnosticMasquePolicy(val requestedMode: Int, val tcpOnlyDetour: Boolean, val version: Int, val fallbackDisabled: Boolean) {
    AUTO_UDP(0, false, 3, false), AUTO_TCP(0, true, 2, true),
    H2_UDP(2, false, 2, true), H2_TCP(2, true, 2, true),
    H3_UDP(1, false, 3, true), H3_TCP(1, true, 3, true);

    internal fun verify(): Boolean {
        val settings = GeneratorSettings(enableWarp = true, warpMode = "masque", warpMasqueEp = "198.51.100.11:443",
            warpMasquePrivateKey = "MIIBAgEAMA==", warpMasquePeerPublicKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest==",
            warpMasqueIfcAddrs = listOf("172.16.0.2/32"), warpMasqueHttpMode = requestedMode)
        val built = WarpHop.outbound(settings, forceMasqueH2 = tcpOnlyDetour).build(BuildContext.DEFAULT)
        return built.ok && built.json.string("type") == "masque-client" && built.json.int("version") == version && built.json.bool("disable_version_fallback") == fallbackDisabled
    }
}
