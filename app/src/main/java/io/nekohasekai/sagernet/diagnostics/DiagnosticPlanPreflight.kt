package io.nekohasekai.sagernet.diagnostics

internal object DiagnosticPlanPreflight {
    enum class Connection { UNKNOWN, OFF, VPN, OTHER }
    enum class SelectorState { UNKNOWN, NONE, SINGLE_OR_BALANCING, READY_MULTI }
    enum class Exclusion(val status: DiagnosticStatus, val code: String) {
        VPN_REQUIRED(DiagnosticStatus.BLOCKED, "RUNNING_VPN_REQUIRED"),
        CORE_RUNNING(DiagnosticStatus.BLOCKED, "CORE_MUST_BE_STOPPED"),
        CORE_REQUIRED(DiagnosticStatus.BLOCKED, "RUNNING_CORE_REQUIRED"),
        SMART_CONNECT_REQUIRED(DiagnosticStatus.BLOCKED, "SMART_CONNECT_REQUIRED"),
        SMART_CONNECT_MULTI_REQUIRED(DiagnosticStatus.BLOCKED, "SMART_CONNECT_MULTI_REQUIRED"),
        ANDROID_VERSION(DiagnosticStatus.BLOCKED, "ANDROID_VERSION_UNSUPPORTED"),
        PROFILE_REQUIRED(DiagnosticStatus.BLOCKED, "SELECTED_PROFILE_UNAVAILABLE"),
        SEPARATE_RUN(DiagnosticStatus.SKIP, "REQUIRES_SEPARATE_RUN"),
    }

    private val standaloneIds = setOf("network-recovery")
    private val vpnIds = setOf("network-recovery", "selector-transition", "core-restart", "current-outbound-https", "device-vpn-state")
    private val coreObservationIds = setOf("selector-health", "resource-history", "resource-timed")
    private val offlineIds = setOf(DiagnosticProfileMatrix.SCENARIO_ID, "direct-https", "direct-doq", "selected-profile-https")

    fun evaluate(
        plan: List<DiagnosticPlanItem>,
        connection: Connection,
        androidApi: Int,
        selector: SelectorState = SelectorState.UNKNOWN,
    ): Map<DiagnosticPlanItem, Exclusion> =
        buildMap {
            for (item in plan) {
                val id = item.reportId
                val requiresVpn = id.startsWith("vpn-") || id in vpnIds
                val exclusion = when {
                    id == "vpn-http3" && androidApi < 35 -> Exclusion.ANDROID_VERSION
                    id.startsWith("vpn-") && androidApi < 30 -> Exclusion.ANDROID_VERSION
                    requiresVpn && (connection == Connection.OFF || connection == Connection.OTHER) -> Exclusion.VPN_REQUIRED
                    id in coreObservationIds && connection == Connection.OFF -> Exclusion.CORE_REQUIRED
                    id in offlineIds && (connection == Connection.VPN || connection == Connection.OTHER) -> Exclusion.CORE_RUNNING
                    id == "selector-health" && selector == SelectorState.NONE -> Exclusion.SMART_CONNECT_REQUIRED
                    id == "selector-transition" && (selector == SelectorState.NONE || selector == SelectorState.SINGLE_OR_BALANCING) -> Exclusion.SMART_CONNECT_MULTI_REQUIRED
                    plan.size > 1 && id in standaloneIds -> Exclusion.SEPARATE_RUN
                    else -> null
                }
                if (exclusion != null) put(item, exclusion)
            }
        }
}
