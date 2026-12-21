package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.*
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.json.*
import io.nekohasekai.sagernet.plugin.MieruOptions
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RuleSetCatalog
import io.nekohasekai.sagernet.validation.Issue
import org.junit.Assert.*
import org.junit.Test

class M2ProtocolTest {
    private fun parse(vararg links: Pair<String, String>) = ProfileImport.parse(
        "proxies:\n" + links.joinToString("\n") { (name, via) ->
            "  - {name: $name, type: socks5, server: $name.example.org, port: 1080" +
                (if (via.isEmpty()) "" else ", dialer-proxy: $via") + "}"
        }
    )

    @Test fun forwardReferencesSurviveStorageAndBuildInExitFirstOrder() {
        val result = parse("exit" to "middle", "entry" to "", "middle" to "entry")
        assertEquals(result.messages.toString(), 3, result.outbounds.size)
        val stored = result.outbounds.first().exportToJson()
        val restored = OutboundFactory.fromJson(stored)!!
        val generated = ConfigGenerator(
            profiles = ProfileProvider { if (it == 1L) restored else null },
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput(profile = RouteProfile.defaultProfile(), catalog = RuleSetCatalog(emptyList()), selectors = SelectorStore.NONE),
            clock = { 1010L },
        ).build(1L)
        assertTrue(generated.error, generated.ok)
        assertFalse(generated.coreConfig.contains("v4war_clash_dialers"))
        val objects = JsonInput.parseObject(generated.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
        val byTag = objects.associateBy { it.string("tag") }
        var hop = objects.single { it.string("server") == "exit.example.org" }
        for (host in listOf("middle.example.org", "entry.example.org")) {
            hop = byTag.getValue(hop.string("detour"))
            assertEquals(host, hop.string("server"))
        }
        assertFalse(hop.contains("detour"))
    }

    @Test fun caseFoldingKeepsReferenceValuesCaseSensitive() {
        val result = ProfileImport.parse("""
            proxies:
              - {Name: Exit, Type: socks5, Server: exit.example.org, PORT: 1080, dialerProxy: Entry}
              - {Name: Entry, Type: socks5, Server: entry.example.org, PORT: 1080}
              - {Name: Invalid, Type: socks5, Server: invalid.example.org, PORT: 1080, dialer-proxy: entry}
        """.trimIndent())
        assertEquals(listOf("Exit", "Entry"), result.outbounds.map { it.name })
        assertEquals(1, result.outbounds.first().dial.clashDialers.size)
    }

    @Test fun vmessKeepsCamelCaseAlterId() {
        val result = ProfileImport.parse("""
            proxies:
              - {name: vm, type: vmess, server: vm.example.org, port: 443, uuid: 6ba7b810-9dad-11d1-80b4-00c04fd430c8, alterId: 8, cipher: auto}
        """.trimIndent())
        assertEquals(result.messages.toString(), 1, result.outbounds.size)
        assertEquals(8, result.outbounds.single().exportToJson().int("alter_id"))
    }

    @Test fun badDialersCannotSilentlyBecomeDirect() {
        val result = parse("loop" to "other", "other" to "loop", "broken" to "missing", "ok" to "")
        assertEquals(listOf("ok"), result.outbounds.map { it.name })
        assertTrue(result.messages.size >= 3)
        assertFalse(parse("exit" to "dup", "dup" to "", "dup" to "").outbounds.any { it.name == "exit" })
    }

    @Test fun presetsMergeWithoutDroppingExistingFields() {
        val first = MieruOptions.MIERU_FIRST_PACKET_FRAGMENT_PATTERN
        val nonce = MieruOptions.MIERU_HTTP_NONCE_PATTERN
        val merged = MieruOptions.merge(first, nonce)!!
        assertNotEquals(first, merged)
        assertNotEquals(nonce, merged)
        assertEquals(merged, MieruOptions.merge(merged, nonce))
        assertNull(MieruOptions.merge("GgwI", nonce))
    }

    @Test fun mieruValidatesRepeatedBindingsAndPatterns() {
        fun errors(ports: String, query: String = "", pattern: String = "") = mutableListOf<Issue>().also {
            MieruOptions.validate("mierus://user:pass@example.org:443?$query",
                jsonObjectOf("port_bindings" to ports, "traffic_pattern" to pattern), it)
        }
        assertTrue(errors("8964/UDP,9000-9010/TCP", "port=123&protocol=UDP&port=80-90&protocol=TCP").isEmpty())
        for (bad in listOf("0", "65536", "21-12", "443/QUIC", "1-", "1/UDP/UDP")) assertTrue(errors(bad).isNotEmpty())
        assertTrue(errors("", "port=443&port=0").isNotEmpty())
        assertTrue(errors("", pattern = "!invalid!").isNotEmpty())
    }
}
