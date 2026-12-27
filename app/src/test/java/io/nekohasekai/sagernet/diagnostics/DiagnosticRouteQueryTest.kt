package io.nekohasekai.sagernet.diagnostics

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticRouteQueryTest {
    private fun plan(steps: String) = DiagnosticScenarioParser.parse(
        """{"schema_version":1,"id":"metadata","name":"Metadata","category":"ROUTING","steps":[$steps]}""")
    private fun query(fields: String) = """{"action":"assert_route_query","key":$fields,"value":"direct"}"""
    private fun rule(value: String) = """{"action":"add_route_rule","key":"$value","value":"direct"}"""

    @Test fun acceptsCanonicalLiteralMetadataWithoutResolving() {
        val scenario = plan(rule("ip:198.51.100.42/24") + "," + query("""{"domain":"EXAMPLE.INVALID","ip":"2001:0DB8:0:0:0:0:0:42","port":8443,"network":"tcp","protocol":"tls","package_name":"example.alpha"}"""))
        assertEquals("ip:198.51.100.0/24", (scenario.steps[0] as DiagnosticStep.AddRouteRule).rule)
        val metadata = (scenario.steps[1] as DiagnosticStep.AssertRouteQuery).query
        assertEquals(DiagnosticRouteQuery("example.invalid", "2001:db8::42", 8443, "tcp", "tls", "example.alpha"), metadata)
        assertEquals(DiagnosticStatus.BLOCKED, DiagnosticScenarioRunner.run(scenario).last().status)
    }

    @Test fun invalidMetadataAndRulesAreRejected() {
        val invalid = listOf(
            query("{}"), query("""{"ip":"example.invalid"}"""), query("""{"ip":"127.1"}"""),
            query("""{"ip":"010.0.0.1"}"""), query("""{"ip":"fe80::1%wlan0"}"""),
            query("""{"ip":"::ffff:198.51.100.1"}"""), query("""{"ip":"198.51.100.1/24"}"""),
            query("""{"domain":"example.invalid","port":65536}"""), query("""{"domain":"example.invalid","port":"443"}"""),
            query("""{"domain":"example.invalid","network":"icmp"}"""), query("""{"domain":"example.invalid","protocol":"arbitrary"}"""),
            query("""{"domain":"example.invalid","package_name":"*"}"""), query("""{"domain":"example.invalid","extra":true}"""),
            rule("ip:198.51.100.0/33"), rule("ip:2001:db8::/129"), rule("port:0"), rule("network:icmp"), rule("package:*")
        )
        for (item in invalid) assertTrue(item, runCatching { plan(item) }.isFailure)
        assertTrue(runCatching { plan(List(9) { query("""{"domain":"example.invalid"}""") }.joinToString(",")) }.isFailure)
    }

    @Test fun generatorProducesRealOrderedRulesForMetadataBackend() {
        val seen = mutableListOf<DiagnosticRouteQuery>()
        val backend = object : DiagnosticNativeChecks {
            override fun checkConfig(config: JSONObject) = error("Unexpected call")
            override fun checkRoute(config: JSONObject, domain: String, expected: DiagnosticRouteTarget) = error("Unexpected call")
            override fun checkRoute(config: JSONObject, query: DiagnosticRouteQuery, expected: DiagnosticRouteTarget): DiagnosticStatus {
                val raw = config.getJSONObject("route").getJSONArray("rules")
                val rules = (0 until raw.length()).map { raw.getJSONObject(it) }
                fun index(predicate: (JSONObject) -> Boolean) = rules.indexOfFirst(predicate).also { assertTrue(rules.toString(), it >= 0) }
                val ipv4 = index { it.optJSONArray("ip_cidr")?.optString(0) == "198.51.100.0/24" && it.optString("action") == "reject" }
                val ipv6 = index { it.optJSONArray("ip_cidr")?.optString(0) == "2001:db8::/32" && it.optString("outbound") == "direct" }
                val quic = index { it.optString("protocol") == "quic" && it.optString("action") == "reject" }
                val port = index { it.optJSONArray("port")?.optInt(0) == 8443 && it.optString("outbound") == "direct" }
                val udp = index { it.optString("network") == "udp" && it.optString("action") == "reject" }
                assertTrue(ipv4 < ipv6 && ipv6 < quic && quic < port && port < udp)
                assertTrue(rules.toString(), rules.any { it.toString().contains("example.diagnostics.alpha") })
                seen.add(query)
                return DiagnosticStatus.PASS
            }
        }
        val scenario = DiagnosticBuiltIns.nativeScenarios().single { it.id == "route-metadata" }
        val results = DiagnosticScenarioRunner.run(scenario, nativeChecks = backend)
        assertTrue(results.toString(), results.all { it.status == DiagnosticStatus.PASS })
        assertEquals(7, seen.size)
        assertEquals("example.diagnostics.alpha", seen.first().packageName)
        assertTrue(results.none { it.trafficAttempted })
        assertTrue(results.none { it.message.contains("example.diagnostics.alpha") })
    }
}
