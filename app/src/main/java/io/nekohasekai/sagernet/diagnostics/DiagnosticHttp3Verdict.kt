package io.nekohasekai.sagernet.diagnostics

/** The negotiated protocol is required evidence. A successful TCP fallback cannot pass HTTP/3. */
internal object DiagnosticHttp3Verdict {
    fun response(code: Int, protocol: String): DiagnosticProbeResult {
        if (code != 204) return DiagnosticProbeResult(DiagnosticStatus.FAIL, "Expected HTTP 204, received HTTP $code", true)
        val normalized = protocol.lowercase(java.util.Locale.ROOT)
        return when {
            normalized == "h3" || normalized.matches(Regex("h3-[0-9]+")) -> DiagnosticProbeResult(DiagnosticStatus.PASS, "HTTP 204 negotiated over HTTP/3 on the VPN network", true)
            normalized == "h2" || normalized == "http/1.1" -> DiagnosticProbeResult(DiagnosticStatus.WARN, "HTTP 204 received via TCP fallback ($normalized), HTTP/3 unverified", true)
            else -> DiagnosticProbeResult(DiagnosticStatus.INCONCLUSIVE, "HTTP 204 received without recognized negotiated protocol", true)
        }
    }
}
