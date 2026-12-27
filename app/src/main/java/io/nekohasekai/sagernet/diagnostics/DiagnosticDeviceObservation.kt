package io.nekohasekai.sagernet.diagnostics

/** Redacted device facts only: never includes an address, network name, package or profile identifier. */
data class DiagnosticVpnObservation(
    val connected: Boolean,
    val transitioning: Boolean,
    val blockedByKillSwitch: Boolean,
    val coreMatchesService: Boolean,
    val vpnOwnerVerified: Boolean,
    val linkAvailable: Boolean,
    val addressCount: Int,
    val dnsServerCount: Int,
    val interfacePresent: Boolean,
    val mtu: Int,
)

object DiagnosticDeviceVerdict {
    fun vpn(observation: DiagnosticVpnObservation, unchanged: Boolean): DiagnosticProbeResult {
        if (!unchanged || observation.transitioning) return result(DiagnosticStatus.INCONCLUSIVE, "VPN state changed or is transitioning")
        if (observation.blockedByKillSwitch) return result(DiagnosticStatus.BLOCKED, "Kill switch is holding traffic")
        if (!observation.connected) return result(DiagnosticStatus.BLOCKED, "Connect a V4War VPN first")
        if (!observation.coreMatchesService) return result(DiagnosticStatus.FAIL, "Connected service has no matching running core")
        if (!observation.vpnOwnerVerified) return result(DiagnosticStatus.BLOCKED, "Android does not expose a verified V4War VPN to this app UID")
        if (!observation.linkAvailable) return result(DiagnosticStatus.INCONCLUSIVE, "Android VPN link properties unavailable")
        val details = "addresses=${observation.addressCount}, DNS servers=${observation.dnsServerCount}, MTU=${observation.mtu} (metadata only)"
        if (!observation.interfacePresent || observation.addressCount <= 0 || observation.dnsServerCount <= 0)
            return result(DiagnosticStatus.WARN, "VPN link metadata incomplete: $details")
        return result(DiagnosticStatus.PASS, "Connected core and Android VPN link agree: $details")
    }

    fun resources(elapsedMs: Long, cpuMs: Long, pssBeforeKb: Long, pssAfterKb: Long): DiagnosticProbeResult {
        if (elapsedMs <= 0 || cpuMs < 0 || pssBeforeKb <= 0 || pssAfterKb <= 0)
            return result(DiagnosticStatus.INCONCLUSIVE, "Process resource measurements unavailable")
        return result(DiagnosticStatus.PASS, "Background process sampled: CPU ${cpuMs}ms / ${elapsedMs}ms; PSS ${pssBeforeKb} to ${pssAfterKb} KiB (no performance threshold)")
    }

    private fun result(status: DiagnosticStatus, message: String) = DiagnosticProbeResult(status, message)
}
