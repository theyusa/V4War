package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.types.Direct
import io.nekohasekai.sagernet.outbound.types.Socks

/** Synthetic profiles only: documentation-range server literals, no credentials, no live probe action. */
enum class DiagnosticConfigFixture(val wireName: String) {
    DIRECT("direct"), TCP_ONLY("tcp_only"), UDP_CAPABLE("udp_capable");

    internal fun outbound(): Outbound = when (this) {
        DIRECT -> Direct().apply { name = "Diagnostics Direct" }
        TCP_ONLY, UDP_CAPABLE -> Socks().apply {
            name = "Diagnostics synthetic SOCKS"
            server = "198.51.100.11"
            serverPort = 1080
            version = if (this@DiagnosticConfigFixture == TCP_ONLY) 4 else 5
            socks4a = false
        }
    }

    companion object {
        fun parse(value: Any?): DiagnosticConfigFixture = entries.firstOrNull { it.wireName == value } ?: error("Unsupported diagnostic profile fixture")
    }
}
