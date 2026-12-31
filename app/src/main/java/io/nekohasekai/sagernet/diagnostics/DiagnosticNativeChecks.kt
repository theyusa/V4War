package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.route.OutboundIds
import org.json.JSONObject

/** Native operations are limited to a generated configuration and synthetic routing metadata. */
interface DiagnosticNativeChecks {
    fun checkDeviceVpnState(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Device state unavailable")
    fun checkResourceHistory() = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Resource history unavailable")
    fun checkTimedResources() = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Timed resource observation unavailable")
    fun checkSelectorHealth() = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Selector state unavailable")
    fun checkResources(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Resource sample unavailable")
    fun checkDirectHttps(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Direct probe unavailable")
    fun checkSelectedProfileHttps(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Selected profile probe unavailable")
    fun checkCurrentOutboundHttps(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Current outbound probe unavailable")
    fun checkVpnDnsTransport(transport: DiagnosticDnsTransport): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "VPN DNS transport probe unavailable")
    fun checkDirectDoq(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Direct DoQ unavailable")
    fun checkVpnDnsAaaa(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "VPN DNS AAAA probe unavailable")
    fun checkVpnDnsA(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "VPN DNS probe unavailable")
    fun checkCoreRestart(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Core restart observation unavailable")
    fun checkSelectorTransition(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Selector transition probe unavailable")
    fun checkNetworkRecovery(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Network recovery probe unavailable")
    fun checkVpnHttp3(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "HTTP/3 probe unavailable")
    fun checkVpnHttps(): DiagnosticProbeResult = DiagnosticProbeResult(DiagnosticStatus.BLOCKED, "Live VPN probe unavailable")
    fun checkAdblockEngine(): DiagnosticStatus = DiagnosticStatus.BLOCKED
    fun checkConfig(config: JSONObject): DiagnosticStatus
    fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget): DiagnosticStatus
    fun checkRoute(config: JSONObject, query: DiagnosticRouteQuery, expected: DiagnosticRouteTarget): DiagnosticStatus = DiagnosticStatus.BLOCKED
}

data class DiagnosticProbeResult(val status: DiagnosticStatus, val message: String, val trafficAttempted: Boolean = false)

object DiagnosticDnsVerdict {
    fun responseAaaa(rcode: Int, ipv6Count: Int): DiagnosticProbeResult {
        val status = when {
            rcode != 0 -> DiagnosticStatus.FAIL
            ipv6Count > 0 -> DiagnosticStatus.PASS
            else -> DiagnosticStatus.WARN
        }
        return DiagnosticProbeResult(status, "Android VPN DNS AAAA: rcode=$rcode, IPv6 answers=$ipv6Count (zero may be intentional; not IPv6 reachability or DNS leak proof)", true)
    }

    fun response(rcode: Int, ipv4Count: Int): DiagnosticProbeResult {
        val status = if (rcode == 0 && ipv4Count > 0) DiagnosticStatus.PASS else DiagnosticStatus.FAIL
        return DiagnosticProbeResult(status, "Android VPN DNS A: rcode=$rcode, IPv4 answers=$ipv4Count (resolver result, not DNS leak proof)", true)
    }
}

object DiagnosticProbeTargets {
    const val VPN_DNS_HOST = "connectivitycheck.gstatic.com"
    const val VPN_HTTPS = "https://connectivitycheck.gstatic.com/generate_204"
}

enum class DiagnosticRouteTarget(val wireName: String, val outboundId: Long) {
    DIRECT("direct", OutboundIds.DIRECT), PROXY("proxy", OutboundIds.PROXY), BLOCK("block", OutboundIds.BLOCK);
    companion object {
        fun parse(value: Any?): DiagnosticRouteTarget = values().firstOrNull { it.wireName == value }
            ?: error("Unsupported route target")
    }
}

object DiagnosticRouteInput {
    private val label = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")
    fun domain(value: String): String {
        require(value.length in 3..253 && value.contains('.') && value.split('.').all { label.matches(it) }) { "Invalid domain" }
        require(value.substringAfterLast('.').any { it.isLetter() }) { "Expected domain, not an IP address" }
        return value.lowercase(java.util.Locale.ROOT)
    }
    fun rule(value: String): String {
        val kind = value.substringBefore(':')
        require(kind in setOf("domain", "suffix", "ip", "network", "protocol", "port", "package")) { "Unsupported route rule" }
        val raw = value.substringAfter(':', "")
        val normalized = when (kind) {
            "domain", "suffix" -> domain(raw)
            "ip" -> DiagnosticRouteMetadata.cidr(raw)
            "network" -> raw.also { require(it in DiagnosticRouteMetadata.networks) }
            "protocol" -> raw.also { require(it in DiagnosticRouteMetadata.protocols) }
            "port" -> DiagnosticRouteMetadata.port(raw)
            "package" -> DiagnosticPackages.parse(listOf(raw)).single()
            else -> error("Unsupported route rule")
        }
        return "$kind:$normalized"
    }
}

/** Evaluate a core route-walk response without interpreting missing fields as success. */
object DiagnosticRouteVerdict {
    fun evaluate(response: JSONObject, expected: DiagnosticRouteTarget): DiagnosticStatus {
        if (response.has("error") && response.opt("error") != "") return DiagnosticStatus.INCONCLUSIVE
        val skipped = response.opt("skipped")
        if (skipped != null && (skipped !is org.json.JSONArray || skipped.length() != 0)) return DiagnosticStatus.INCONCLUSIVE
        val action = response.opt("action") as? String ?: return DiagnosticStatus.INCONCLUSIVE
        if (action !in setOf("route", "reject")) return DiagnosticStatus.INCONCLUSIVE
        if (action == "route" && (response.opt("outbound") as? String).isNullOrEmpty()) return DiagnosticStatus.INCONCLUSIVE
        val matches = when (expected) {
            DiagnosticRouteTarget.BLOCK -> action == "reject"
            else -> action == "route" && response.opt("outbound") == expected.wireName
        }
        return if (matches) DiagnosticStatus.PASS else DiagnosticStatus.FAIL
    }
}
