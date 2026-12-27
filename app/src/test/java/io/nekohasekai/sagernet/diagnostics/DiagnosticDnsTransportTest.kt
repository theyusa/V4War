package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.utils.toolbox.DnsRecordType
import io.nekohasekai.sagernet.utils.toolbox.DnsWireCodec
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticDnsTransportTest {
    private val query = DnsWireCodec.encodeQuery(DiagnosticProbeTargets.VPN_DNS_HOST, DnsRecordType.A, 1234)
    private fun answer(): ByteArray = query.copyOf().apply {
        this[2] = 0x81.toByte(); this[3] = 0x80.toByte(); this[7] = 1
    } + byteArrayOf(0xc0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 1, 2, 3, 4)

    @Test fun matchingDnsAnswerPassesWithoutExposingAddress() {
        for (transport in DiagnosticDnsTransport.entries) {
            val result = DiagnosticDnsTransportVerdict.response(transport, query, answer())
            assertEquals(DiagnosticStatus.PASS, result.status)
            assertTrue(result.trafficAttempted)
            assertFalse(result.message.contains("1.2.3.4"))
        }
    }

    @Test fun rejectsMismatchedMalformedOrUnsolicitedPacket() {
        val candidates = listOf(answer().apply { this[1] = 0 }, answer().apply { this[2] = 1 }, answer().apply { this[13] = 'z'.code.toByte() }, answer().apply { this[7] = 2 }, answer().copyOf(query.size + 9), answer().copyOf(4097))
        for (packet in candidates) assertEquals(DiagnosticStatus.INCONCLUSIVE, DiagnosticDnsTransportVerdict.response(DiagnosticDnsTransport.UDP, query, packet).status)
    }

    @Test fun truncatedOrErrorResponseCannotPass() {
        assertEquals(DiagnosticStatus.WARN, DiagnosticDnsTransportVerdict.response(DiagnosticDnsTransport.UDP, query, answer().apply { this[2] = 0x83.toByte() }).status)
        assertEquals(DiagnosticStatus.FAIL, DiagnosticDnsTransportVerdict.response(DiagnosticDnsTransport.DOT, query, answer().apply { this[3] = 0x82.toByte() }).status)
    }

    @Test fun rejectsFalsePositiveRecordsAndMalformedNames() {
        fun status(packet: ByteArray) = DiagnosticDnsTransportVerdict.response(DiagnosticDnsTransport.UDP, query, packet).status
        assertEquals(DiagnosticStatus.WARN, status(answer().apply { this[query.size + 5] = 3 })) // CHAOS, not IN
        assertEquals(DiagnosticStatus.WARN, status(answer().apply { this[7] = 0; this[11] = 1 })) // additional, not answer
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(answer() + byteArrayOf(0)))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(answer().apply { this[query.size + 1] = query.size.toByte() }))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(answer().apply { this[query.size + 11] = 3 }.copyOf(query.size + 15)))
    }

    @Test fun followsOnlyValidInClassCnameChains() {
        val alias = byteArrayOf(3, 97, 98, 99, 0)
        val cname = byteArrayOf(0xc0.toByte(), 12, 0, 5, 0, 1, 0, 0, 0, 60, 0, alias.size.toByte()) + alias
        val original = answer().apply { this[7] = 2 }.copyOf(query.size)
        val targetA = alias + byteArrayOf(0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 1, 2, 3, 4)
        fun status(packet: ByteArray) = DiagnosticDnsTransportVerdict.response(DiagnosticDnsTransport.TCP, query, packet).status
        assertEquals(DiagnosticStatus.PASS, status(original + cname + targetA))
        assertEquals(DiagnosticStatus.WARN, status(original + cname.copyOf().apply { this[5] = 3 } + targetA))
        assertEquals(DiagnosticStatus.INCONCLUSIVE, status(original + cname.copyOf().apply { this[11] = 4 } + targetA))
    }

    @Test fun extendedDnsErrorCannotPass() {
        val opt = byteArrayOf(0, 0, 41, 4, 0, 1, 0, 0, 0, 0, 0)
        val packet = answer().apply { this[11] = 1 } + opt
        val result = DiagnosticDnsTransportVerdict.response(DiagnosticDnsTransport.DOH, query, packet)
        assertEquals(DiagnosticStatus.FAIL, result.status)
        assertTrue(result.message.contains("16"))
    }

    @Test fun transportsRequireConsentAndKeepDnsEvidenceSeparate() {
        for (scenario in DiagnosticBuiltIns.liveScenarios().filter { it.id.startsWith("vpn-dns-transport-") }) {
            var calls = 0
            val backend = object : DiagnosticNativeChecks {
                override fun checkConfig(config: JSONObject) = error("Unexpected check")
                override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected check")
                override fun checkVpnDnsTransport(transport: DiagnosticDnsTransport): DiagnosticProbeResult {
                    calls++
                    return DiagnosticDnsTransportVerdict.response(transport, query, answer())
                }
            }
            assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario, nativeChecks = backend).single().status)
            assertEquals(0, calls)
            val result = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend, allowLiveTraffic = true).single()
            assertEquals(DiagnosticStatus.PASS, result.status)
            assertEquals(DiagnosticEvidence.DNS_RESOLUTION, result.evidence)
            assertEquals(1, calls)
        }
    }
}
