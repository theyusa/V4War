package io.nekohasekai.sagernet.diagnostics

/** Configuration evidence must never be presented as device traffic evidence. */
enum class DiagnosticEvidence { CONFIGURATION, LOCAL_RUNTIME, VPN_TRAFFIC, EXTERNAL_NETWORK, DEVICE_STATE, DNS_RESOLUTION }

enum class DiagnosticStatus { PASS, FAIL, WARN, SKIP, BLOCKED, TIMEOUT, INCONCLUSIVE, CANCELLED }

enum class DiagnosticCategory {
    CORE, DIRECT, DNS, ROUTING, APP_PROXY, VPN, FAST_FAIL, QUIC, NETWORK, SELECTOR, PERF, SETTINGS
}

/** Initial DSL supports isolated configuration checks only. Runtime actions require a session owner. */
sealed class DiagnosticStep {
    data class AssertAdblock(val check: DiagnosticAdblockCheck) : DiagnosticStep()
    object AssertAdblockEngine : DiagnosticStep()
    object AssertCoreConfig : DiagnosticStep()
    object AssertVpnHttps : DiagnosticStep()
    object AssertVpnHttp3 : DiagnosticStep()
    object AssertNetworkRecovery : DiagnosticStep()
    object AssertSelectorTransition : DiagnosticStep()
    object AssertCoreRestart : DiagnosticStep()
    object AssertDirectDoq : DiagnosticStep()
    object AssertVpnDnsA : DiagnosticStep()
    object AssertVpnDnsAaaa : DiagnosticStep()
    data class AssertVpnDnsTransport(val transport: DiagnosticDnsTransport) : DiagnosticStep()
    object AssertCurrentOutboundHttps : DiagnosticStep()
    object AssertSelectedProfileHttps : DiagnosticStep()
    object AssertDirectHttps : DiagnosticStep()
    object AssertDeviceVpnState : DiagnosticStep()
    object AssertResourceSample : DiagnosticStep()
    object AssertResourceHistory : DiagnosticStep()
    object AssertTimedResources : DiagnosticStep()
    object AssertSelectorHealth : DiagnosticStep()
    data class AddRouteRule(val rule: String, val target: DiagnosticRouteTarget) : DiagnosticStep()
    data class AssertRoute(val domain: String, val target: DiagnosticRouteTarget) : DiagnosticStep()
    data class AssertRouteQuery(val query: DiagnosticRouteQuery, val target: DiagnosticRouteTarget) : DiagnosticStep()
    data class ResetOverlay(val caseNumber: Int) : DiagnosticStep()
    data class SetFixture(val fixture: DiagnosticConfigFixture) : DiagnosticStep()
    data class AssertMasquePolicy(val policy: DiagnosticMasquePolicy) : DiagnosticStep()
    data class SetScalar(val key: DiagnosticScalarSetting, val value: DiagnosticScalarValue) : DiagnosticStep()
    data class AssertScalar(val key: DiagnosticScalarSetting, val expected: DiagnosticScalarValue) : DiagnosticStep()
    data class AssertConfigScalar(val key: DiagnosticScalarSetting, val expected: DiagnosticScalarValue) : DiagnosticStep()
    data class SetBoolean(val key: DiagnosticBooleanSetting, val value: Boolean) : DiagnosticStep()
    data class AssertConfig(val path: String, val expected: Boolean) : DiagnosticStep()
    data class SetPackages(val packages: List<String>) : DiagnosticStep()
    data class AssertConfigPackages(val path: String, val expected: List<String>) : DiagnosticStep()
    data class AssertBoolean(val key: DiagnosticBooleanSetting, val expected: Boolean) : DiagnosticStep()
}

enum class DiagnosticBooleanSetting(val wireName: String) {
    VPN_MODE("vpn_mode"), HTTP_PROXY("http_proxy"), IPV6("ipv6"), FAST_FAIL("fast_fail"), FAKE_IP("fake_ip"),
    DNS_ROUTING("dns_routing"), DNS_DISABLE_CACHE("dns_disable_cache"),
    DNS_PERSIST_CACHE("dns_persist_cache"), DNS_OPTIMISTIC("dns_optimistic"),
    DNS_GROUP("dns_group"), DNS_REVERSE_MAPPING("dns_reverse_mapping"),
    DNS_PAIR_FIXTURE("dns_pair_fixture"), DNS_USE_HOSTS("dns_use_hosts"), FAKE_IP_DISABLE_IPV6("fake_ip_disable_ipv6"),
    APP_PROXY("app_proxy"), APP_PROXY_BYPASS("app_proxy_bypass"), LAN_BYPASS("lan_bypass"), TUN_STRICT_ROUTE("tun_strict_route"), DNS_DISABLE_EXPIRE("dns_disable_expire");

    companion object {
        fun fromWireName(name: String): DiagnosticBooleanSetting? = values().firstOrNull { it.wireName == name }
    }
}

data class DiagnosticScenario(
    val id: String,
    val name: String,
    val category: DiagnosticCategory,
    val steps: List<DiagnosticStep>
)

data class DiagnosticStepResult(
    val index: Int,
    val status: DiagnosticStatus,
    val evidence: DiagnosticEvidence,
    val message: String,
    val durationMs: Long = 0,
    val assertion: Boolean = true,
    val trafficAttempted: Boolean = false,
)

val DiagnosticStep.evidence: DiagnosticEvidence
    get() = when (this) {
        DiagnosticStep.AssertDeviceVpnState, DiagnosticStep.AssertResourceSample, DiagnosticStep.AssertResourceHistory, DiagnosticStep.AssertTimedResources, DiagnosticStep.AssertSelectorHealth -> DiagnosticEvidence.DEVICE_STATE
        DiagnosticStep.AssertDirectDoq, DiagnosticStep.AssertVpnDnsA, DiagnosticStep.AssertVpnDnsAaaa, is DiagnosticStep.AssertVpnDnsTransport -> DiagnosticEvidence.DNS_RESOLUTION
        DiagnosticStep.AssertVpnHttps, DiagnosticStep.AssertVpnHttp3, DiagnosticStep.AssertNetworkRecovery, DiagnosticStep.AssertSelectorTransition, DiagnosticStep.AssertCoreRestart -> DiagnosticEvidence.VPN_TRAFFIC
        DiagnosticStep.AssertCurrentOutboundHttps, DiagnosticStep.AssertDirectHttps, DiagnosticStep.AssertSelectedProfileHttps -> DiagnosticEvidence.EXTERNAL_NETWORK
        DiagnosticStep.AssertAdblockEngine, DiagnosticStep.AssertCoreConfig, is DiagnosticStep.AssertRoute, is DiagnosticStep.AssertRouteQuery -> DiagnosticEvidence.LOCAL_RUNTIME
        else -> DiagnosticEvidence.CONFIGURATION
    }

val DiagnosticStep.isAssertion: Boolean
    get() = when (this) {
        is DiagnosticStep.ResetOverlay, is DiagnosticStep.SetFixture, is DiagnosticStep.SetBoolean, is DiagnosticStep.SetScalar, is DiagnosticStep.SetPackages, is DiagnosticStep.AddRouteRule -> false
        else -> true
    }
val DiagnosticScenario.requiresLiveTraffic: Boolean
    get() = steps.any { it.evidence in setOf(DiagnosticEvidence.VPN_TRAFFIC, DiagnosticEvidence.EXTERNAL_NETWORK, DiagnosticEvidence.DNS_RESOLUTION) }
