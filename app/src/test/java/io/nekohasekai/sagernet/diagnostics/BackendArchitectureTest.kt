package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.utils.AlwaysOnVpn
import io.nekohasekai.sagernet.database.ProfileVersionStore
import io.nekohasekai.sagernet.database.ServerQualityHistory
import io.nekohasekai.sagernet.route.RouteInspector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BackendArchitectureTest {

    private class FakeHooks : AndroidDiagnosticSessionRuntime.Hooks {
        var state: BaseService.State = BaseService.State.Connected
        var alwaysOn: AlwaysOnVpn.State = AlwaysOnVpn.State.OFF
        var selected: Long = 10L
        var started: Long = 10L
        var reloads = 0
        var stops = 0
        var starts = 0

        override fun serviceState(): BaseService.State = state
        override fun alwaysOnState(): AlwaysOnVpn.State = alwaysOn
        override fun selectedProfileId(): Long = selected
        override fun setSelectedProfileId(id: Long) { selected = id }
        override fun startedProfileId(): Long = started
        override fun startService() { starts++; state = BaseService.State.Connected; started = selected }
        override fun reloadService() { reloads++; state = BaseService.State.Connected; started = selected }
        override fun stopService() { stops++; state = BaseService.State.Stopped; started = 0L }
    }

    private class MemoryJournal : DiagnosticSessionJournal {
        private var stored: DiagnosticRestorePoint? = null
        override suspend fun <T> exclusive(block: suspend () -> T): T = block()
        override fun read(): DiagnosticRestorePoint? = stored
        override fun write(point: DiagnosticRestorePoint) { stored = point }
        override fun clear() { stored = null }
    }

    @Test
    fun diagnosticRuntimeRestoresProfileAfterException() = runBlocking {
        val hooks = FakeHooks()
        val journal = MemoryJournal()
        val runtime = AndroidDiagnosticSessionRuntime(hooks, pollIntervalMs = 5L, maxPollAttempts = 20)
        val session = DiagnosticSession(journal, runtime, restoreTimeoutMillis = 2_000L)

        var caught = false
        try {
            session.run(confirmed = true) {
                hooks.selected = 99L
                hooks.started = 99L
                throw IllegalStateException("simulated probe failure")
            }
        } catch (_: IllegalStateException) {
            caught = true
        }
        assertTrue(caught)
        assertEquals(10L, hooks.selected)
        assertEquals(10L, hooks.started)
        assertEquals(1, hooks.reloads)
        assertEquals(null, journal.read())
    }

    @Test(expected = DiagnosticSessionBusy::class)
    fun diagnosticRuntimeRejectsConnectingState() {
        runBlocking {
            val hooks = FakeHooks().apply { state = BaseService.State.Connecting }
            AndroidDiagnosticSessionRuntime(hooks, pollIntervalMs = 5L).capture()
        }
    }

    @Test
    fun serverQualityHistoryComputesScoreTrendAndPersists() {
        val tmp = Files.createTempDirectory("v4war-quality").toFile()
        try {
            val file = File(tmp, "quality.json")
            val history = ServerQualityHistory(file, maxSamplesPerProfile = 6)
            history.record(1L, 300, ok = true)
            history.record(1L, 280, ok = true)
            history.record(1L, 120, ok = true)
            history.record(1L, 90, ok = true)

            val reloaded = ServerQualityHistory(file, maxSamplesPerProfile = 6)
            val summary = reloaded.summary(1L)
            assertNotNull(summary)
            assertEquals(4, summary!!.sampleCount)
            assertEquals(100, summary.successRatePct)
            assertEquals(ServerQualityHistory.Trend.IMPROVING, summary.trend)
            assertTrue(summary.score >= 75)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun profileVersionStoreDeduplicatesCapsAndPersists() {
        val tmp = Files.createTempDirectory("v4war-versions").toFile()
        try {
            val store = ProfileVersionStore(tmp, maxVersionsPerProfile = 3)
            val v1 = store.recordSnapshot(7L, "DE-1", "vless", """{"server":"1.1.1.1"}""", "initial")
            val dup = store.recordSnapshot(7L, "DE-1", "vless", """{"server":"1.1.1.1"}""", "same")
            assertEquals(v1.versionId, dup.versionId)

            store.recordSnapshot(7L, "DE-1", "vless", """{"server":"2.2.2.2"}""", "edit 2")
            store.recordSnapshot(7L, "DE-1", "vless", """{"server":"3.3.3.3"}""", "edit 3")
            store.recordSnapshot(7L, "DE-1", "vless", """{"server":"4.4.4.4"}""", "edit 4")

            val reloaded = ProfileVersionStore(tmp, maxVersionsPerProfile = 3)
            val versions = reloaded.listVersions(7L)
            assertEquals(3, versions.size)
            assertEquals("""{"server":"4.4.4.4"}""", versions.first().outboundJson)
            assertEquals("""{"server":"2.2.2.2"}""", versions.last().outboundJson)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun routeInspectorFiltersAndAggregatesByRule() {
        val entries = listOf(
            RouteInspector.ConnectionEntry("1", "bankmellat.ir", "5.200.200.200", 443, "tcp", "tls", "direct", "Iran (.ir)", "com.browser", 100, 500, 1000L, active = true),
            RouteInspector.ConnectionEntry("2", "digikala.ir", "5.200.200.201", 443, "tcp", "tls", "direct", "Iran (.ir)", "com.browser", 200, 700, 2000L, active = false),
            RouteInspector.ConnectionEntry("3", "google.com", "142.250.1.1", 443, "udp", "quic", "proxy", "", "com.youtube", 300, 4000, 3000L, active = true),
        )
        val filtered = RouteInspector.filterConnections(entries, RouteInspector.Filter(query = "iran", onlyActive = true))
        assertEquals(1, filtered.size)
        assertEquals("bankmellat.ir", filtered.single().host)

        val stats = RouteInspector.aggregateByRule(entries)
        assertEquals(2, stats.size)
        assertEquals("Iran (.ir)", stats[0].ruleName)
        assertEquals(2, stats[0].hitCount)
        assertEquals(1, stats[0].activeCount)
        assertEquals(1200L, stats[0].totalDownloadBytes)
        assertEquals("default", stats[1].ruleName)
    }

    @Test
    fun routeInspectorParsesClashConnectionsJson() {
        val sample = """
            {
              "connections": [
                {
                  "id": "c-1",
                  "upload": 1200,
                  "download": 4800,
                  "chains": ["proxy"],
                  "rule": "domain_suffix",
                  "rulePayload": ".google.com",
                  "metadata": {
                    "network": "tcp",
                    "type": "tls",
                    "host": "www.google.com",
                    "destinationIP": "142.250.1.1",
                    "destinationPort": "443",
                    "processPath": "com.android.chrome"
                  }
                },
                {
                  "id": "c-2",
                  "upload": 300,
                  "download": 900,
                  "chains": ["direct"],
                  "rule": "Match",
                  "rulePayload": "",
                  "metadata": {
                    "network": "udp",
                    "host": "",
                    "destinationIP": "1.1.1.1",
                    "destinationPort": 53
                  }
                }
              ]
            }
        """.trimIndent()

        val parsed = RouteInspector.parseClashConnections(sample)
        assertEquals(2, parsed.size)
        assertEquals("www.google.com", parsed[0].host)
        assertEquals("proxy", parsed[0].outbound)
        assertEquals("domain_suffix (.google.com)", parsed[0].matchedRule)
        assertEquals(443, parsed[0].port)
        assertEquals("com.android.chrome", parsed[0].processOrApp)
        assertEquals("direct", parsed[1].outbound)
        assertEquals("Match", parsed[1].matchedRule)
        assertEquals(53, parsed[1].port)

        val stats = RouteInspector.aggregateByRule(parsed)
        assertEquals(2, stats.size)
        assertTrue(RouteInspector.parseClashConnections("not-json").isEmpty())
    }

    @Test
    fun http3ProbeCompatSupportsApi33And34ViaCoreFallback() {
        assertEquals(Http3ProbeCompat.Engine.PLATFORM_HTTP_ENGINE, Http3ProbeCompat.selectEngine(35, coreAvailable = false))
        assertEquals(Http3ProbeCompat.Engine.CORE_QUIC_FALLBACK, Http3ProbeCompat.selectEngine(33, coreAvailable = true))
        assertEquals(Http3ProbeCompat.Engine.CORE_QUIC_FALLBACK, Http3ProbeCompat.selectEngine(34, coreAvailable = true))
        assertEquals(Http3ProbeCompat.Engine.UNAVAILABLE, Http3ProbeCompat.selectEngine(33, coreAvailable = false))
    }

    @Test
    fun coreSupportAcceptsXrayHysteriaOutboundAndWireGuardExportsConf() {
        val custom = io.nekohasekai.sagernet.outbound.types.Custom().apply {
            subtype = io.nekohasekai.sagernet.outbound.types.Custom.CUSTOM_XRAY_FULL_CONFIG
            config = """{"outbounds":[
                {"tag":"hy","protocol":"hysteria","settings":{"version":2},"streamSettings":{"network":"hysteria","security":"tls"}},
                {"tag":"mq","protocol":"masque","streamSettings":{"network":"masque","security":"none"}},
                {"tag":"wg","protocol":"wireguard"},
                {"tag":"hp","protocol":"http"},
                {"tag":"lb","protocol":"loopback"}
            ]}"""
        }
        assertEquals(null, io.nekohasekai.sagernet.outbound.import.CoreSupport.problem(custom))

        val wg = io.nekohasekai.sagernet.outbound.types.WireGuard().apply {
            name = "DE WireGuard"
            private_key = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
            address = mutableListOf("10.0.0.2/32")
            mtu = 1408
            server = "1.2.3.4"
            serverPort = 51820
            peer_public_key = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB="
            enable_amnezia = true
            jc = 4
            h1 = "12345"
        }
        val conf = wg.exportToConf(listOf("8.8.8.8", "8.8.4.4"))
        assertTrue(conf.contains("[Interface]"))
        assertTrue(conf.contains("PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="))
        assertTrue(conf.contains("DNS = 8.8.8.8, 8.8.4.4"))
        assertTrue(conf.contains("Jc = 4"))
        assertTrue(conf.contains("H1 = 12345"))
        assertTrue(conf.contains("[Peer]"))
        assertTrue(conf.contains("Endpoint = 1.2.3.4:51820"))
    }

    @Test
    fun clashNaiveImportsAsNaivePluginOutbound() {
        assertEquals("plugin", io.nekohasekai.sagernet.outbound.OutboundFactory.typeForClash("naive"))
        val node = io.nekohasekai.sagernet.outbound.json.JsonInput.parseObject(
            """{"name":"Naive RU","type":"naive","server":"naive.example.com","port":443,"username":"u1","password":"p@1","sni":"cdn.example.com","udp-over-tcp":true,"insecure-concurrency":2}"""
        )
        val out = io.nekohasekai.sagernet.outbound.OutboundFactory.newByType("plugin") as io.nekohasekai.sagernet.plugin.PluginOutbound
        assertTrue(out.parseFromClash(node))
        assertEquals("naive", out.protocolType)
        assertEquals("Naive RU", out.name)
        assertEquals("naive.example.com", out.server)
        assertEquals(443, out.serverPort)
        assertTrue(out.supportsUdp())
        assertTrue(out.linkUri.startsWith("naive+https://u1:p%401@naive.example.com:443?"))
        assertTrue(out.linkUri.contains("sni=cdn.example.com"))
        assertTrue(out.linkUri.contains("uot=1"))
    }
}
