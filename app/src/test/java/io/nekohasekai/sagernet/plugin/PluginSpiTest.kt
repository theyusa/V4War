package io.nekohasekai.sagernet.plugin

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.CoreType
import io.nekohasekai.sagernet.outbound.OutboundFactory
import io.nekohasekai.sagernet.outbound.SecurityLevel
import io.nekohasekai.sagernet.outbound.config.AutoSelectorPlanner
import io.nekohasekai.sagernet.outbound.config.AutoSelectorSkip
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Chain
import io.nekohasekai.sagernet.outbound.types.Shadowsocks
import io.nekohasekai.sagernet.ui.profile.PluginSettingsActivity
import io.nekohasekai.sagernet.ui.profile.settingsActivityFor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSpiTest {
    @Test
    fun mieruLaunchChangesOnlyServerLiteral() {
        val uri = "mierus://user:p%40ss@node.example:443?protocol=UDP&port=4000#node.example IP4"
        assertEquals("mierus://user:p%40ss@192.0.2.1:443?protocol=UDP&port=4000#node.example IP4",
            PluginProcessGuard.mieruLaunchUri(uri) { "192.0.2.1" })
        assertEquals(uri, PluginProcessGuard.mieruLaunchUri(uri) { null })
        val ip = "mierus://user:p@192.0.2.1?protocol=TCP&port=4000"
        assertEquals(ip, PluginProcessGuard.mieruLaunchUri(ip) { error("literal") })
        val opaque = "mieru://opaque"
        assertEquals(opaque, PluginProcessGuard.mieruLaunchUri(opaque) { error("opaque") })
    }

    @Test
    fun mieruTransportUsesExplicitSettingThenLink() {
        val plugin = PluginOutbound().apply {
            protocolType = "mieru"
            linkUri = "mierus://demo@example.com:443?protocol=udp"
        }
        assertEquals("UDP", plugin.security().transport)
        plugin.extraConfig["transport"] = "tcp"
        assertEquals("TCP", plugin.security().transport)
        plugin.extraConfig = io.nekohasekai.sagernet.outbound.json.JsonObject()
        plugin.linkUri = "mieru://opaque"
        assertEquals("", plugin.security().transport)
    }


    @After
    fun tearDown() {
        PluginProcessGuard.stopAll()
        PluginManager.setPluginsForTest(null)
        PluginPreferences.clearMemoryForTest()
    }

    @Test
    fun unsupportedPluginSchemeWithoutInstalledPluginGivesClearMessage() {
        PluginManager.setPluginsForTest(emptyList())
        val result = ProfileImport.parse("mieru://token@example.com:443#MieruNode")
        assertTrue(result.outbounds.isEmpty())
        assertTrue(result.reports.isNotEmpty())
        val msg = result.reports.first().issues.joinToString { it.message }
        assertTrue("Expected installable plugin message, got: $msg", msg.contains("installable protocol plugin"))
    }

    @Test
    fun installedPluginImportsAndBridgesToSingBoxAndXray() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin(
                    packageName = "io.v4war.plugin.juicity",
                    label = "Juicity Plugin",
                    protocolType = "juicity",
                    schemes = listOf("juicity"),
                    binaryName = "libjuicity.so",
                    versionName = "1.0.0",
                ),
            ),
        )

        val imported = ProfileImport.parse("juicity://uuid:password@example.com:443#JuicityNode")
        assertEquals(1, imported.outbounds.size)
        val outbound = imported.outbounds.first() as PluginOutbound
        assertEquals("juicity", outbound.protocolType)
        assertEquals("JuicityNode", outbound.name)

        outbound.localPort = 41234
        val sb = outbound.build(BuildContext.DEFAULT)
        assertTrue(sb.ok)
        assertEquals("socks", sb.json.string("type"))
        assertEquals("127.0.0.1", sb.json.string("server"))
        assertEquals(41234, sb.json.int("server_port"))

        val xray = outbound.buildXray(BuildContext.DEFAULT)
        assertTrue(xray.ok)
        assertEquals("socks", xray.json.string("protocol"))
        val server0 = xray.json.obj("settings").array("servers")[0] as io.nekohasekai.sagernet.outbound.json.JsonObject
        assertEquals("127.0.0.1", server0.string("address"))
        assertEquals(41234, server0.int("port"))
        assertFalse(server0.contains("users"))
    }

    @Test
    fun missingPluginRefusesBuildWithHelpfulError() {
        PluginManager.setPluginsForTest(emptyList())
        val outbound = PluginOutbound().apply {
            protocolType = "mieru"
            server = "example.com"
            serverPort = 443
            localPort = 41235
        }
        val sb = outbound.build(BuildContext.DEFAULT)
        assertFalse(sb.ok)
        assertTrue(sb.error.contains("installed protocol plugin"))
    }

    @Test
    fun metadataParserSupportsV4WarLiteAndSagernetManifestFormats() {
        val v4war = PluginManager.parsePluginMetadata(
            packageName = "tr.theyusa.v4war.plugin.mieru",
            label = "Mieru",
            values = mapOf(
                PluginManager.META_V4WAR_PROTOCOL_TYPE to "mieru",
                PluginManager.META_V4WAR_SCHEMES to "mieru,mierus",
                PluginManager.META_V4WAR_BINARY_NAME to "libmieru.so",
            ),
            versionName = "2.0.0",
        )
        assertNotNull(v4war)
        assertEquals("mieru", v4war!!.protocolType)
        assertEquals(listOf("mieru", "mierus"), v4war.schemes)
        assertEquals("libmieru.so", v4war.binaryName)

        val lite = PluginManager.parsePluginMetadata(
            packageName = "io.v4war.lite.plugin.dnstt",
            label = "DNSTT",
            values = mapOf(
                PluginManager.META_PROTOCOL_TYPE to "dnstt",
                PluginManager.META_SCHEMES to "dnst dnstt",
                PluginManager.META_BINARY_NAME to "libdnstt.so",
            ),
        )
        assertNotNull(lite)
        assertEquals("dnstt", lite!!.protocolType)
        assertEquals(listOf("dnst", "dnstt"), lite.schemes)

        val sagernet = PluginManager.parsePluginMetadata(
            packageName = "io.nekohasekai.sagernet.plugin.juicity",
            label = "Juicity (SagerNet)",
            values = mapOf(
                PluginManager.META_SAGERNET_ID to "juicity-plugin",
                PluginManager.META_SAGERNET_EXECUTABLE to "libjuicity.so",
            ),
        )
        assertNotNull(sagernet)
        assertEquals("juicity", sagernet!!.protocolType)
        assertEquals(listOf("juicity"), sagernet.schemes)
        assertEquals("libjuicity.so", sagernet.binaryName)
    }

    @Test
    fun missingPluginCatalogSchemesReportHelpfulPluginError() {
        PluginManager.setPluginsForTest(emptyList())
        val uris = listOf(
            "dnstt://dns.example.com:53#DnsttNode" to "DNSTT",
            "tor://snowflake?url=https://example.com#TorNode" to "Tor",
            "naive://user:pass@example.com:443#NaiveNode" to "NaiveProxy",
            "slipnet://example.com:53#SlipNode" to "SlipNet",
            "masterdns://example.com:53#MasterNode" to "MasterDNS",
        )
        for ((uri, expectedName) in uris) {
            val result = ProfileImport.parse(uri)
            assertTrue("Expected empty outbounds for uninstalled $uri", result.outbounds.isEmpty())
            val msg = result.reports.first().issues.joinToString { it.message }
            assertTrue("Expected $expectedName plugin notice for $uri, got: $msg", msg.contains(expectedName))
            assertTrue("Expected installable protocol plugin notice for $uri, got: $msg", msg.contains("installable protocol plugin"))
        }
    }

    @Test
    fun installedCatalogPluginsImportRoundTripJsonAndBuildViaConfigGenerator() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin(
                    packageName = "tr.theyusa.v4war.plugin.dnstt",
                    label = "DNSTT",
                    protocolType = "dnstt",
                    schemes = listOf("dnst", "dnstt"),
                    binaryName = "libdnstt.so",
                    versionName = "1.0.0",
                ),
                ProtocolPlugin(
                    packageName = "tr.theyusa.v4war.plugin.tor",
                    label = "Tor",
                    protocolType = "tor",
                    schemes = listOf("tor"),
                    binaryName = "libtor.so",
                    versionName = "1.0.0",
                ),
                ProtocolPlugin(
                    packageName = "tr.theyusa.v4war.plugin.naive",
                    label = "NaiveProxy",
                    protocolType = "naive",
                    schemes = listOf("naive", "naive+https", "naive+quic"),
                    binaryName = "libnaive.so",
                    versionName = "1.0.0",
                ),
            ),
        )

        val dnsttImport = ProfileImport.parse("dnstt://resolver.example.com:53?pubkey=abcd#DnsttNode")
        assertEquals(1, dnsttImport.outbounds.size)
        val torImport = ProfileImport.parse("tor://bridge#TorNode")
        assertEquals(1, torImport.outbounds.size)

        val naiveImport = ProfileImport.parse("naive://user:pass@example.com:443#NaiveNode")
        assertEquals(1, naiveImport.outbounds.size)
        val outbound = (naiveImport.outbounds.first() as PluginOutbound).apply {
            localPort = 42345
            extraConfig = jsonObjectOf("concurrency" to 2)
        }

        val json = outbound.exportToJson()
        val parsed = OutboundFactory.fromJson(json) as? PluginOutbound
        assertNotNull(parsed)
        assertEquals("naive", parsed!!.protocolType)
        assertEquals("tr.theyusa.v4war.plugin.naive", parsed.pluginPackage)
        assertEquals(42345, parsed.localPort)
        assertEquals(2, parsed.extraConfig.int("concurrency"))

        val sbConfig = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) parsed else null },
            settings = GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue("Expected sing-box ConfigGenerator success, got: ${sbConfig.error}", sbConfig.ok)
        val sbCore = JSONObject(sbConfig.coreConfig)
        val sbOutbounds = sbCore.getJSONArray("outbounds")
        val proxyOut = (0 until sbOutbounds.length())
            .map { sbOutbounds.getJSONObject(it) }
            .firstOrNull { it.optString("tag") == "proxy" }
        assertNotNull(proxyOut)
        assertEquals("socks", proxyOut!!.getString("type"))
        assertEquals("127.0.0.1", proxyOut.getString("server"))
        assertEquals(42345, proxyOut.getInt("server_port"))

        parsed.coreType = CoreType.XRAY.value
        val xrayConfig = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) parsed else null },
            settings = GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue("Expected Xray ConfigGenerator success, got: ${xrayConfig.error}", xrayConfig.ok)
        assertTrue(xrayConfig.needXray)
        val xrayRoot = JSONObject(xrayConfig.xrayConfig!!)
        val xrayOutbounds = xrayRoot.getJSONArray("outbounds")
        val socksOut = (0 until xrayOutbounds.length())
            .map { xrayOutbounds.getJSONObject(it) }
            .firstOrNull { it.optString("protocol") == "socks" }
        assertNotNull(socksOut)
        val server0 = socksOut!!.getJSONObject("settings").getJSONArray("servers").getJSONObject(0)
        assertEquals("127.0.0.1", server0.getString("address"))
        assertEquals(42345, server0.getInt("port"))

        assertEquals(PluginSettingsActivity::class.java, settingsActivityFor("plugin"))
    }

    @Test
    fun catalogEntriesProvideCategoriesAndLookup() {
        assertTrue(PluginManager.SUPPORTED_CATALOG.isNotEmpty())
        for (entry in PluginManager.SUPPORTED_CATALOG) {
            assertTrue("Missing category for ${entry.protocolType}", entry.category.isNotBlank())
            assertTrue("Missing schemes for ${entry.protocolType}", entry.schemes.isNotEmpty())
            assertTrue("Missing displayName for ${entry.protocolType}", entry.displayName.isNotBlank())
        }
        assertEquals("DNSTT", PluginManager.findCatalogEntry("dnstt")?.displayName)
        assertEquals("Juicity", PluginManager.findCatalogEntry("JUICITY")?.displayName)
        assertEquals(null, PluginManager.findCatalogEntry("nonexistent"))
    }

    @Test
    fun updateCheckerDetectsNotInstalledInstalledAndUpdateAvailable() {
        val catalog = PluginManager.findCatalogEntry("mieru")!!
        val notInstalled = PluginUpdateChecker.resolveStatus(catalog, null, null)
        assertEquals(PluginInstallState.NOT_INSTALLED, notInstalled.state)

        val oldInstalled = ProtocolPlugin(
            packageName = "tr.theyusa.v4war.plugin.mieru",
            label = "Mieru",
            protocolType = "mieru",
            schemes = listOf("mieru"),
            binaryName = "libmieru.so",
            versionName = "0.9.0",
        )
        // Without a remote release, even older local builds report INSTALLED (no dummy update badge).
        val withoutRemote = PluginUpdateChecker.resolveStatus(catalog, oldInstalled, null)
        assertEquals(PluginInstallState.INSTALLED, withoutRemote.state)

        val matchingRemote = PluginRemoteRelease("mieru", "0.9.0", "https://example.com/mieru-0.9.0.apk")
        val upToDate = PluginUpdateChecker.resolveStatus(catalog, oldInstalled, matchingRemote)
        assertEquals(PluginInstallState.INSTALLED, upToDate.state)

        val newerRemote = PluginRemoteRelease("mieru", "1.2.0", "https://example.com/mieru-1.2.0.apk")
        val remoteUpdate = PluginUpdateChecker.resolveStatus(catalog, oldInstalled, newerRemote)
        assertEquals(PluginInstallState.UPDATE_AVAILABLE, remoteUpdate.state)
        assertEquals("1.2.0", remoteUpdate.targetVersion)
        assertEquals("https://example.com/mieru-1.2.0.apk", remoteUpdate.downloadUrl)
    }

    @Test
    fun protocolPreferencesProvideDefaultPortUnlessOverridden() {
        PluginPreferences.setDefaultLocalPort("dnstt", 43123)
        PluginPreferences.setStartupTimeoutMs("dnstt", 5000L)
        PluginPreferences.setDefaultExtraConfig("dnstt", """{"mtu":1200}""")

        assertEquals(43123, PluginPreferences.defaultLocalPort("dnstt"))
        assertEquals(5000L, PluginPreferences.startupTimeoutMs("dnstt"))
        assertEquals("""{"mtu":1200}""", PluginPreferences.defaultExtraConfig("dnstt"))

        val autoOutbound = PluginOutbound().apply { protocolType = "dnstt" }
        assertEquals(43123, autoOutbound.resolvedListenPort())

        val explicitOutbound = PluginOutbound().apply {
            protocolType = "dnstt"
            localPort = 44556
        }
        assertEquals(44556, explicitOutbound.resolvedListenPort())

        PluginPreferences.resetProtocol("dnstt")
        assertEquals(0, PluginPreferences.defaultLocalPort("dnstt"))
        assertEquals(PluginPreferences.DEFAULT_STARTUP_TIMEOUT_MS, PluginPreferences.startupTimeoutMs("dnstt"))
    }

    @Test
    fun missingPluginMatcherIdentifiesUninstalledLinkAndSkipsInstalledOne() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin(
                    packageName = "tr.theyusa.v4war.plugin.dnstt",
                    label = "DNSTT",
                    protocolType = "dnstt",
                    schemes = listOf("dnst", "dnstt"),
                    binaryName = "libdnstt.so",
                    versionName = "1.0.0",
                ),
            ),
        )

        val missing = PluginManager.isOnlyMissingPluginLinks(null, "juicity://uuid:pass@example.com:443#J")
        assertNotNull(missing)
        assertEquals("juicity", missing!!.entry.protocolType)
        assertEquals("juicity", missing.scheme)

        val installed = PluginManager.isOnlyMissingPluginLinks(null, "dnstt://resolver.example.com:53#D")
        assertEquals(null, installed)

        val mixed = PluginManager.isOnlyMissingPluginLinks(null, "vless://uuid@example.com:443\njuicity://u:p@ex.com:443")
        assertEquals(null, mixed)
        val firstMissingInMixed = PluginManager.findMissingPluginMatch(null, "vless://uuid@example.com:443\njuicity://u:p@ex.com:443")
        assertNotNull(firstMissingInMixed)
        assertEquals("juicity", firstMissingInMixed!!.entry.protocolType)
    }

    @Test
    fun pluginDisplayAddressAndSecurityCoverDynamicAndEndpointProtocols() {
        val torDefault = PluginOutbound().apply {
            protocolType = "tor"
            linkUri = "tor://default#MyTor"
        }
        assertEquals("Dynamic (Onion)", torDefault.displayAddress())
        assertEquals(SecurityLevel.Secure, torDefault.security().level)
        assertEquals("Onion", torDefault.security().label)

        val torBridges = PluginOutbound().apply {
            protocolType = "tor"
            extraConfig = JsonObject().apply {
                PluginProtocolSchema.writeValue(
                    this,
                    PluginProtocolSchema.specFor("tor")!!.fields.first { it.key == "bridges" },
                    "obfs4 1.2.3.4:443\nobfs4 5.6.7.8:443",
                )
            }
        }
        assertEquals("Tor · Bridges (2)", torBridges.displayAddress())

        val dnstt = PluginOutbound().apply {
            protocolType = "dnstt"
            server = "t.example.com"
            serverPort = 0
            extraConfig = jsonObjectOf("transport" to "doh")
        }
        assertEquals("t.example.com", dnstt.displayAddress())
        assertEquals("DNS Tunnel", dnstt.security().label)
        assertEquals("DOH", dnstt.security().transport)

        val juicity = PluginOutbound().apply {
            protocolType = "juicity"
            linkUri = "juicity://u:p@j.example.com:8443#J"
            extraConfig = jsonObjectOf("allow_insecure" to true)
        }
        assertEquals("j.example.com:8443", juicity.displayAddress())
        assertEquals(SecurityLevel.Weak, juicity.security().level)
        assertEquals("QUIC", juicity.security().transport)
    }

    @Test
    fun protocolSchemaRoundTripsAllCatalogProtocols() {
        for (entry in PluginManager.SUPPORTED_CATALOG) {
            val spec = PluginProtocolSchema.specFor(entry.protocolType)
            assertNotNull("Missing schema spec for ${entry.protocolType}", spec)
            val json = JsonObject()
            for (field in spec!!.fields) {
                when (field) {
                    is PluginFieldSpec.ChoiceField -> {
                        val last = field.options.last().first
                        PluginProtocolSchema.writeValue(json, field, last)
                        assertEquals(last, PluginProtocolSchema.readString(json, field))
                    }
                    is PluginFieldSpec.TextField -> {
                        val sample = when {
                            field.asLinesArray -> "line1\nline2"
                            field.isNumber -> "1350"
                            else -> "value-${field.key}"
                        }
                        PluginProtocolSchema.writeValue(json, field, sample)
                        assertEquals(sample, PluginProtocolSchema.readString(json, field))
                    }
                    is PluginFieldSpec.SwitchField -> {
                        PluginProtocolSchema.writeValue(json, field, true)
                        assertTrue(PluginProtocolSchema.readBool(json, field))
                        PluginProtocolSchema.writeValue(json, field, false)
                        assertFalse(PluginProtocolSchema.readBool(json, field))
                    }
                }
            }
        }
    }

    @Test
    fun processGuardAvoidsPortCollisionsForMultipleProfilesSharingDefaultPort() {
        PluginPreferences.setDefaultLocalPort("dnstt", 45123)
        val first = PluginOutbound().apply {
            protocolType = "dnstt"
            server = "one.example.com"
        }
        val second = PluginOutbound().apply {
            protocolType = "dnstt"
            server = "two.example.com"
        }
        val port1 = PluginProcessGuard.portFor(first)
        val port2 = PluginProcessGuard.portFor(second)
        assertEquals(45123, port1)
        assertTrue(port2 in 1..65535)
        assertNotEquals(port1, port2)
        assertEquals(port1, first.resolvedListenPort())
        assertEquals(port2, second.resolvedListenPort())
        assertFalse(PluginProcessGuard.hasActivePlugins())
    }

    @Test
    fun autoSelectorPlannerSkipsTorAndUninstalledPluginsButAllowsInstalledOnes() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin("tr.theyusa.v4war.plugin.dnstt", "DNSTT", "dnstt", listOf("dnstt"), "libdnstt.so", "1.1.0"),
                ProtocolPlugin("tr.theyusa.v4war.plugin.tor", "Tor", "tor", listOf("tor"), "libtor.so", "1.1.0"),
            ),
        )
        val tor = PluginOutbound().apply { protocolType = "tor"; name = "TorNode" }
        val uninstalled = PluginOutbound().apply { protocolType = "juicity"; name = "JuicityNode"; server = "j.example.com"; serverPort = 443 }
        val dnstt = PluginOutbound().apply { protocolType = "dnstt"; name = "DnsttNode"; server = "d.example.com" }
        val ss = Shadowsocks().apply { name = "SS"; server = "s.example.com"; serverPort = 443; method = "aes-128-gcm"; password = "pw" }

        val group = SelectorGroup(
            id = 1L,
            name = "Default",
            landingProxyId = -1L,
            frontProxyId = -1L,
            landingProxy = null,
            frontProxy = null,
            members = listOf(
                SelectorMember(10L, tor, 100, 1000L, ""),
                SelectorMember(11L, uninstalled, 100, 1000L, ""),
                SelectorMember(12L, dnstt, 120, 1000L, ""),
                SelectorMember(13L, ss, 80, 1000L, ""),
            ),
        )
        val planner = AutoSelectorPlanner(SelectorStore { gid -> if (gid == 1L) group else null }, clock = { 1010L })
        val selector = AutoSelector().apply { gids = arrayListOf(1L) }
        val plan = planner.plan(99L, selector)
        assertTrue(plan.ok)
        assertEquals(listOf(13L, 12L), plan.build)
        val skipMap = plan.skipped.toMap()
        assertEquals(1, skipMap[AutoSelectorSkip.Tor])
        assertEquals(1, skipMap[AutoSelectorSkip.MissingPlugin])

        // Behind a group front proxy, local plugins are skipped because they cannot dial through the front proxy.
        val proxiedGroup = SelectorGroup(
            id = 2L,
            name = "Proxied",
            landingProxyId = -1L,
            frontProxyId = 13L,
            landingProxy = null,
            frontProxy = ss,
            members = listOf(
                SelectorMember(12L, dnstt, 120, 1000L, ""),
                SelectorMember(14L, Shadowsocks().apply { name = "SS2"; server = "s2.example.com"; serverPort = 443; method = "aes-128-gcm"; password = "pw" }, 90, 1000L, ""),
            ),
        )
        val proxiedPlanner = AutoSelectorPlanner(SelectorStore { gid -> if (gid == 2L) proxiedGroup else null }, clock = { 1010L })
        val proxiedPlan = proxiedPlanner.plan(100L, AutoSelector().apply { gids = arrayListOf(2L) })
        assertTrue(proxiedPlan.ok)
        assertEquals(listOf(14L), proxiedPlan.build)
        assertEquals(1, proxiedPlan.skipped.toMap()[AutoSelectorSkip.PluginBehindProxy])
    }

    @Test
    fun chainBuilderAllowsPluginAsEntryHopAndRejectsNonEntryOrMultiplePlugins() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin("tr.theyusa.v4war.plugin.tor", "Tor", "tor", listOf("tor"), "libtor.so", "1.1.0"),
                ProtocolPlugin("tr.theyusa.v4war.plugin.dnstt", "DNSTT", "dnstt", listOf("dnstt"), "libdnstt.so", "1.1.0"),
            ),
        )
        val tor = PluginOutbound().apply { protocolType = "tor"; name = "Tor"; localPort = 46001 }
        val dnstt = PluginOutbound().apply { protocolType = "dnstt"; name = "DNSTT"; server = "d.example.com"; localPort = 46002 }
        val ss = Shadowsocks().apply { name = "ExitSS"; server = "exit.example.com"; serverPort = 443; method = "aes-128-gcm"; password = "pw" }

        // Valid: [Tor (Entry, index 0), ExitSS (Exit, index 1)] -> proxy(ExitSS) detours into config-1(Tor socks)
        val validChain = Chain().apply { name = "TorThenSS"; list = arrayListOf(1L, 2L) }
        val genOk = ConfigGenerator(
            profiles = ProfileProvider { id ->
                when (id) {
                    1L -> tor
                    2L -> ss
                    10L -> validChain
                    else -> null
                }
            },
            settings = GeneratorSettings(),
        ).build(10L)
        assertTrue("Expected valid chain [Plugin -> SS], got: ${genOk.error}", genOk.ok)
        val outbounds = JSONObject(genOk.coreConfig).getJSONArray("outbounds")
        val proxyOut = findTag(outbounds, "proxy")!!
        val entryOut = findTag(outbounds, "config-1")!!
        assertEquals("shadowsocks", proxyOut.getString("type"))
        assertEquals("config-1", proxyOut.getString("detour"))
        assertEquals("socks", entryOut.getString("type"))
        assertEquals(46001, entryOut.getInt("server_port"))
        assertFalse(entryOut.has("detour"))

        // Invalid: [ExitSS (Entry), Tor (Exit)] -> Tor cannot detour through ExitSS
        val reversedChain = Chain().apply { name = "SSThenTor"; list = arrayListOf(2L, 1L) }
        val genBadOrder = ConfigGenerator(
            profiles = ProfileProvider { id ->
                when (id) {
                    1L -> tor
                    2L -> ss
                    11L -> reversedChain
                    else -> null
                }
            },
            settings = GeneratorSettings(),
        ).build(11L)
        assertFalse(genBadOrder.ok)
        assertTrue("Expected entry hop error, got: ${genBadOrder.error}", genBadOrder.error!!.contains("entry hop"))

        // Invalid: two plugins in one chain
        val doublePluginChain = Chain().apply { name = "TwoPlugins"; list = arrayListOf(1L, 3L) }
        val genTwoPlugins = ConfigGenerator(
            profiles = ProfileProvider { id ->
                when (id) {
                    1L -> tor
                    3L -> dnstt
                    12L -> doublePluginChain
                    else -> null
                }
            },
            settings = GeneratorSettings(),
        ).build(12L)
        assertFalse(genTwoPlugins.ok)
        assertTrue("Expected single plugin error, got: ${genTwoPlugins.error}", genTwoPlugins.error!!.contains("Only one external plugin"))

        // Valid: [Tor (Entry), AutoSelector] -> upstream-0 is Tor, selector detours through upstream-0
        val ss2 = Shadowsocks().apply { name = "MemberSS"; server = "m.example.com"; serverPort = 443; method = "aes-128-gcm"; password = "pw" }
        val group = SelectorGroup(1L, "Default", -1L, -1L, null, null, listOf(SelectorMember(20L, ss2, 50, 1000L, "")))
        val selector = AutoSelector().apply { name = "Sel"; gids = arrayListOf(1L) }
        val chainWithSelector = Chain().apply { name = "TorBeforeSel"; list = arrayListOf(1L, 30L) }
        val genSel = ConfigGenerator(
            profiles = ProfileProvider { id ->
                when (id) {
                    1L -> tor
                    20L -> ss2
                    30L -> selector
                    40L -> chainWithSelector
                    else -> null
                }
            },
            settings = GeneratorSettings(),
            routing = RoutingInput(
                profile = RoutingInput.DEFAULT.profile,
                catalog = RoutingInput.DEFAULT.catalog,
                selectors = SelectorStore { gid -> if (gid == 1L) group else null },
            ),
            clock = { 1010L },
        ).build(40L)
        assertTrue("Expected valid [Tor -> AutoSelector] chain, got: ${genSel.error}", genSel.ok)
        val selOutbounds = JSONObject(genSel.coreConfig).getJSONArray("outbounds")
        val upstream0 = findTag(selOutbounds, "upstream-0")!!
        val member0 = findTag(selOutbounds, "pool-0-0")!!
        assertEquals("socks", upstream0.getString("type"))
        assertEquals("upstream-0", member0.getString("detour"))
    }

    @Test
    fun manifestParserExtractsSizeSha256AndUrlValidationWorks() {
        val sample = """
            {
              "schema": 1,
              "version": "1.1.0",
              "tag": "plugins-v1.1.0",
              "plugins": {
                "juicity": {
                  "package": "tr.theyusa.v4war.plugin.juicity",
                  "version": "1.1.0",
                  "versionCode": 11000,
                  "downloadUrl": "https://github.com/theyusa/v4war-plugins/releases/download/plugins-v1.1.0/v4war-plugin-juicity-1.1.0.apk",
                  "size": 12345678,
                  "sha256": "ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789"
                }
              }
            }
        """.trimIndent()
        val parsed = PluginUpdateChecker.parseManifestJson(sample)
        val juicity = parsed["juicity"]
        assertNotNull(juicity)
        assertEquals("tr.theyusa.v4war.plugin.juicity", juicity!!.packageName)
        assertEquals("1.1.0", juicity.latestVersion)
        assertEquals(12345678L, juicity.size)
        assertEquals("abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789", juicity.sha256)

        val status = PluginUpdateChecker.resolveStatus(
            PluginManager.findCatalogEntry("juicity"),
            installed = null,
            remote = juicity,
        )
        assertEquals(PluginInstallState.NOT_INSTALLED, status.state)
        assertEquals("tr.theyusa.v4war.plugin.juicity", status.packageName)
        assertEquals(12345678L, status.apkSize)
        assertEquals(juicity.sha256, status.apkSha256)

        assertTrue(PluginDownloadManager.isDirectApkUrl(status.downloadUrl))
        assertFalse(PluginDownloadManager.isDirectApkUrl(PluginManager.PLUGIN_RELEASES_URL))
        assertFalse(PluginDownloadManager.isDirectApkUrl("http://example.com/plugin.apk"))
        assertFalse(PluginDownloadManager.isDirectApkUrl(""))
    }

    @Test
    fun torOutboundForcesTcpOnlyAndKeepaliveOnLoopbackSocks() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin("tr.theyusa.v4war.plugin.tor", "Tor", "tor", listOf("tor"), "libtor.so", "1.1.1"),
                ProtocolPlugin("tr.theyusa.v4war.plugin.juicity", "Juicity", "juicity", listOf("juicity"), "libjuicity.so", "1.1.1"),
            ),
        )
        val tor = PluginOutbound().apply {
            protocolType = "tor"
            localPort = 46101
        }.build(BuildContext.DEFAULT)
        assertTrue(tor.ok)
        assertEquals("tcp", tor.json.string("network"))
        assertEquals("30s", tor.json.string("tcp_keep_alive"))
        assertEquals("15s", tor.json.string("tcp_keep_alive_interval"))

        val juicity = PluginOutbound().apply {
            protocolType = "juicity"
            server = "j.example.com"
            serverPort = 443
            localPort = 46102
        }.build(BuildContext.DEFAULT)
        assertTrue(juicity.ok)
        assertFalse(juicity.json.contains("network"))
    }

    @Test
    fun torConfigForcesGvisorStackUpgradesDoqToDohRejectsQuicAndRoutesOnion() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin("tr.theyusa.v4war.plugin.tor", "Tor", "tor", listOf("tor"), "libtor.so", "1.1.1"),
            ),
        )
        val tor = PluginOutbound().apply {
            protocolType = "tor"
            localPort = 46201
        }
        val gen = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) tor else null },
            settings = GeneratorSettings(
                vpnMode = true,
                fakeDns = false,
                remoteDns = "quic://dns.adguard-dns.com",
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue("Expected Tor config to build cleanly, got: ${gen.error}", gen.ok)

        val root = JSONObject(gen.coreConfig)

        // 1. TUN stack forced to gvisor because plugin excludes own UID from VPN.
        val inbounds = root.getJSONArray("inbounds")
        val tunIn = findTag(inbounds, "tun-in")!!
        assertEquals("gvisor", tunIn.getString("stack"))

        // 2. DoQ dns-remote upgraded to HTTPS DoH preserving dns.adguard-dns.com.
        val dns = root.getJSONObject("dns")
        val dnsRemote = findTag(dns.getJSONArray("servers"), "dns-remote")!!
        assertEquals("https", dnsRemote.getString("type"))
        assertEquals("dns.adguard-dns.com", dnsRemote.getString("server"))
        assertEquals("/dns-query", dnsRemote.getString("path"))

        // 3. Even with FakeIP disabled, dns-fake and .onion rules are injected + store_fakeip enabled.
        val dnsFake = findTag(dns.getJSONArray("servers"), "dns-fake")
        assertNotNull(dnsFake)
        val dnsRules = (0 until dns.getJSONArray("rules").length()).map { dns.getJSONArray("rules").getJSONObject(it) }
        assertTrue(dnsRules.any { r ->
            r.optString("action") == "route" && r.optString("server") == "dns-fake" &&
                r.optJSONArray("domain_suffix")?.toString()?.contains(".onion") == true
        })
        assertTrue(dnsRules.any { r ->
            r.optString("action") == "predefined" &&
                r.optJSONArray("domain_suffix")?.toString()?.contains(".onion") == true
        })
        assertTrue(root.getJSONObject("experimental").getJSONObject("cache_file").getBoolean("store_fakeip"))

        // 4. Route rules include .onion -> proxy and protocol=quic -> reject.
        val routeRules = (0 until root.getJSONObject("route").getJSONArray("rules").length())
            .map { root.getJSONObject("route").getJSONArray("rules").getJSONObject(it) }
        assertTrue(routeRules.any { r ->
            r.optString("action") == "route" && r.optString("outbound") == "proxy" &&
                r.optJSONArray("domain_suffix")?.toString()?.contains(".onion") == true
        })
        assertTrue(routeRules.any { r ->
            r.optString("protocol") == "quic" && r.optString("action") == "reject"
        })
    }

    @Test
    fun udpCapablePluginsKeepUdpWhileTcpOnlyPluginsAndSelfBypassRulesAreHandled() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin("tr.theyusa.v4war.plugin.juicity", "Juicity", "juicity", listOf("juicity"), "libjuicity.so", "1.1.1"),
                ProtocolPlugin("tr.theyusa.v4war.plugin.mieru", "Mieru", "mieru", listOf("mieru"), "libmieru.so", "1.1.1"),
                ProtocolPlugin("tr.theyusa.v4war.plugin.dnstt", "DNSTT", "dnstt", listOf("dnstt"), "libdnstt.so", "1.1.1"),
                ProtocolPlugin("tr.theyusa.v4war.plugin.naive", "Naive", "naive", listOf("naive"), "libnaive.so", "1.1.1"),
            ),
        )

        // Juicity & Mieru support UDP: force gvisor TUN, but preserve DoQ/H3 DNS and do NOT reject QUIC.
        val juicity = PluginOutbound().apply {
            protocolType = "juicity"
            server = "j.example.com"
            serverPort = 443
            localPort = 46202
        }
        val jGen = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) juicity else null },
            settings = GeneratorSettings(vpnMode = true, remoteDns = "quic://dns.adguard-dns.com"),
        ).build(1L)
        assertTrue(jGen.ok)
        val jRoot = JSONObject(jGen.coreConfig)
        assertEquals("gvisor", findTag(jRoot.getJSONArray("inbounds"), "tun-in")!!.getString("stack"))
        assertEquals("quic", findTag(jRoot.getJSONObject("dns").getJSONArray("servers"), "dns-remote")!!.getString("type"))
        val jRoutes = (0 until jRoot.getJSONObject("route").getJSONArray("rules").length())
            .map { jRoot.getJSONObject("route").getJSONArray("rules").getJSONObject(it) }
        assertFalse(jRoutes.any { it.optString("protocol") == "quic" && it.optString("action") == "reject" })

        val mieru = PluginOutbound().apply {
            protocolType = "mieru"
            server = "m.example.com"
            serverPort = 443
            localPort = 46203
        }
        assertTrue(mieru.supportsUdp())

        // DNSTT and Naive (without UoT) are TCP-only and upgrade h3/udp/ip DNS to HTTPS DoH + reject QUIC.
        val dnstt = PluginOutbound().apply {
            protocolType = "dnstt"
            server = "t.example.com"
            localPort = 46204
            extraConfig = jsonObjectOf("socks_username" to "u1", "socks_password" to "p1")
        }
        assertFalse(dnstt.supportsUdp())
        val dGen = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) dnstt else null },
            settings = GeneratorSettings(vpnMode = true, remoteDns = "1.1.1.1"),
        ).build(1L)
        assertTrue(dGen.ok)
        val dRoot = JSONObject(dGen.coreConfig)
        val dProxy = findTag(dRoot.getJSONArray("outbounds"), "proxy")!!
        assertEquals("tcp", dProxy.getString("network"))
        assertEquals("u1", dProxy.getString("username"))
        assertEquals("p1", dProxy.getString("password"))
        val dXray = dnstt.buildXray(BuildContext.DEFAULT)
        assertTrue(dXray.ok)
        val dServer = dXray.json.obj("settings").array("servers")[0] as JsonObject
        val dUser = dServer.array("users")[0] as JsonObject
        assertEquals("u1", dUser.string("user"))
        assertEquals("p1", dUser.string("pass"))
        val dRemote = findTag(dRoot.getJSONObject("dns").getJSONArray("servers"), "dns-remote")!!
        assertEquals("https", dRemote.getString("type"))
        assertEquals("1.1.1.1", dRemote.getString("server"))

        val naiveTcp = PluginOutbound().apply { protocolType = "naive"; server = "n.example.com"; serverPort = 443 }
        val naiveUot = PluginOutbound().apply {
            protocolType = "naive"; server = "n.example.com"; serverPort = 443
            extraConfig = jsonObjectOf("uot" to true)
        }
        assertFalse(naiveTcp.supportsUdp())
        assertTrue(naiveUot.supportsUdp())

        // Non-plugin profile leaves stack unset unless own package is in bypass list or tunStack is configured.
        val ss = Shadowsocks().apply { server = "s.example.com"; serverPort = 443; method = "aes-128-gcm"; password = "pw" }
        val ssNormal = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) ss else null },
            settings = GeneratorSettings(vpnMode = true, ownPackageName = "tr.theyusa.v4war"),
        ).build(1L)
        assertTrue(ssNormal.ok)
        assertFalse(findTag(JSONObject(ssNormal.coreConfig).getJSONArray("inbounds"), "tun-in")!!.has("stack"))

        val ssBypassSelf = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) ss else null },
            settings = GeneratorSettings(
                vpnMode = true,
                perAppEnabled = true,
                perAppBypass = true,
                perAppPackages = listOf("tr.theyusa.v4war"),
                ownPackageName = "tr.theyusa.v4war",
            ),
        ).build(1L)
        assertTrue(ssBypassSelf.ok)
        assertEquals("gvisor", findTag(JSONObject(ssBypassSelf.coreConfig).getJSONArray("inbounds"), "tun-in")!!.getString("stack"))
    }

    @Test
    fun tcpOnlyProxyQuicRejectRespectsExplicitAppRoutes() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin(
                    "tr.theyusa.v4war.plugin.tor",
                    "Tor", "tor", listOf("tor"),
                    "libtor.so", "1.1.1",
                ),
            ),
        )

        val tor = PluginOutbound().apply {
            protocolType = "tor"
            localPort = 46211
        }

        val profile = io.nekohasekai.sagernet.route.RouteProfile().apply {
            default_outbound_id = io.nekohasekai.sagernet.route.OutboundIds.PROXY

            rules.add(io.nekohasekai.sagernet.route.RouteRule().apply {
                name = "Direct app"
                package_name.add("com.example.direct")
                outbound_id = io.nekohasekai.sagernet.route.OutboundIds.DIRECT
            })

            rules.add(io.nekohasekai.sagernet.route.RouteRule().apply {
                name = "Proxy app"
                package_name.add("com.example.proxy")
                outbound_id = io.nekohasekai.sagernet.route.OutboundIds.PROXY
            })
        }

        val gen = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) tor else null },
            settings = GeneratorSettings(vpnMode = true),
            routing = RoutingInput(
                profile = profile,
                catalog = RoutingInput.DEFAULT.catalog,
                selectors = RoutingInput.DEFAULT.selectors,
            ),
        ).build(1L)

        assertTrue("Config build failed: ${gen.error}", gen.ok)

        val arr = JSONObject(gen.coreConfig)
            .getJSONObject("route").getJSONArray("rules")
        val rules = (0 until arr.length()).map { arr.getJSONObject(it) }

        val directIndex = rules.indexOfFirst {
            it.optString("outbound") == "direct" &&
                it.optJSONArray("package_name")?.toString()?.contains("com.example.direct") == true
        }

        val proxyIndex = rules.indexOfFirst {
            it.optString("outbound") == "proxy" &&
                it.optJSONArray("package_name")?.toString()?.contains("com.example.proxy") == true
        }

        val defaultRejectIndex = rules.indexOfFirst {
            it.optString("protocol") == "quic" &&
                it.optString("action") == "reject"
        }

        assertTrue("Direct app rule missing", directIndex >= 0)
        assertTrue("Proxy app rule missing", proxyIndex > directIndex)
        assertTrue("Default QUIC reject must follow app rules", defaultRejectIndex > proxyIndex)

        val scopedReject = rules[proxyIndex - 1]
        assertEquals("logical", scopedReject.optString("type"))
        assertEquals("and", scopedReject.optString("mode"))
        assertEquals("reject", scopedReject.optString("action"))
        assertFalse(scopedReject.has("outbound"))

        val conditions = scopedReject.getJSONArray("rules")
        assertEquals(2, conditions.length())
        assertTrue(conditions.getJSONObject(0)
            .getJSONArray("package_name").toString().contains("com.example.proxy"))
        assertEquals("quic", conditions.getJSONObject(1).getString("protocol"))
    }

    @Test
    fun alternativeTcpOnlyOutboundRejectsQuicWithoutBlockingUdpOutbound() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin(
                    "tr.theyusa.v4war.plugin.dnstt",
                    "DNSTT", "dnstt", listOf("dnstt"),
                    "libdnstt.so", "1.1.1",
                ),
            ),
        )

        val main = Shadowsocks().apply {
            name = "Main UDP"
            server = "main.example.com"
            serverPort = 443
            method = "aes-128-gcm"
            password = "pw"
        }

        val tcp = PluginOutbound().apply {
            name = "Alternative TCP"
            protocolType = "dnstt"
            server = "tcp.example.com"
            localPort = 46212
        }

        val udp = Shadowsocks().apply {
            name = "Alternative UDP"
            server = "udp.example.com"
            serverPort = 443
            method = "aes-128-gcm"
            password = "pw"
        }

        val profile = io.nekohasekai.sagernet.route.RouteProfile().apply {
            default_outbound_id = io.nekohasekai.sagernet.route.OutboundIds.PROXY

            rules.add(io.nekohasekai.sagernet.route.RouteRule().apply {
                name = "UDP app"
                package_name.add("com.example.udp")
                outbound_id = 3L
            })

            rules.add(io.nekohasekai.sagernet.route.RouteRule().apply {
                name = "TCP app"
                package_name.add("com.example.tcp")
                outbound_id = 2L
            })
        }

        val gen = ConfigGenerator(
            profiles = ProfileProvider { id ->
                when (id) {
                    1L -> main
                    2L -> tcp
                    3L -> udp
                    else -> null
                }
            },
            settings = GeneratorSettings(vpnMode = true),
            routing = RoutingInput(
                profile = profile,
                catalog = RoutingInput.DEFAULT.catalog,
                selectors = RoutingInput.DEFAULT.selectors,
            ),
        ).build(1L)

        assertTrue("Config build failed: ${gen.error}", gen.ok)

        val root = JSONObject(gen.coreConfig)
        val arr = root.getJSONObject("route").getJSONArray("rules")
        val rules = (0 until arr.length()).map { arr.getJSONObject(it) }

        val udpIndex = rules.indexOfFirst {
            it.optString("action") == "route" &&
                it.optJSONArray("package_name")?.toString()?.contains("com.example.udp") == true
        }

        val tcpIndex = rules.indexOfFirst {
            it.optString("action") == "route" &&
                it.optJSONArray("package_name")?.toString()?.contains("com.example.tcp") == true
        }

        assertTrue("UDP route missing", udpIndex >= 0)
        assertTrue("TCP route missing", tcpIndex > udpIndex)

        val outbounds = root.getJSONArray("outbounds")
        val tcpTag = rules[tcpIndex].getString("outbound")
        val udpTag = rules[udpIndex].getString("outbound")

        assertNotEquals("proxy", tcpTag)
        assertNotEquals("proxy", udpTag)
        assertNotEquals(tcpTag, udpTag)

        assertEquals("tcp", findTag(outbounds, tcpTag)!!.getString("network"))
        assertEquals("shadowsocks", findTag(outbounds, udpTag)!!.getString("type"))

        val rejects = rules.filter {
            it.optString("action") == "reject" &&
                (it.optString("protocol") == "quic" ||
                    it.optJSONArray("rules")?.toString()?.contains("quic") == true)
        }

        assertEquals("Only TCP route should reject QUIC", 1, rejects.size)

        val reject = rules[tcpIndex - 1]
        assertEquals(rejects.single(), reject)
        assertEquals("logical", reject.getString("type"))
        assertEquals("and", reject.getString("mode"))

        val conditions = reject.getJSONArray("rules")
        assertTrue(conditions.getJSONObject(0)
            .getJSONArray("package_name").toString().contains("com.example.tcp"))
        assertEquals("quic", conditions.getJSONObject(1).getString("protocol"))
    }

    @Test
    fun tcpOnlyQuicRejectPreservesLogicalInvertAndCatchAll() {
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin(
                    "tr.theyusa.v4war.plugin.tor",
                    "Tor", "tor", listOf("tor"),
                    "libtor.so", "1.1.1",
                ),
            ),
        )

        val tor = PluginOutbound().apply {
            protocolType = "tor"
            localPort = 46213
        }

        val profile = io.nekohasekai.sagernet.route.RouteProfile().apply {
            default_outbound_id = io.nekohasekai.sagernet.route.OutboundIds.DIRECT

            rules.add(io.nekohasekai.sagernet.route.RouteRule().apply {
                name = "Inverted app match"
                package_name.add("com.example.app")
                package_name_regex.add("com.example.*")
                invert = true
                outbound_id = io.nekohasekai.sagernet.route.OutboundIds.PROXY
            })

            rules.add(io.nekohasekai.sagernet.route.RouteRule().apply {
                name = "Catch all"
                outbound_id = io.nekohasekai.sagernet.route.OutboundIds.PROXY
            })
        }

        val gen = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) tor else null },
            settings = GeneratorSettings(vpnMode = true),
            routing = RoutingInput(
                profile = profile,
                catalog = RoutingInput.DEFAULT.catalog,
                selectors = RoutingInput.DEFAULT.selectors,
            ),
        ).build(1L)

        assertTrue("Config build failed: ${gen.error}", gen.ok)

        val route = JSONObject(gen.coreConfig).getJSONObject("route")
        val arr = route.getJSONArray("rules")
        val rules = (0 until arr.length()).map { arr.getJSONObject(it) }

        val logicalIndex = rules.indexOfFirst {
            it.optString("action") == "route" &&
                it.optString("outbound") == "proxy" &&
                it.optString("type") == "logical" &&
                it.optBoolean("invert")
        }

        assertTrue("Inverted logical route missing", logicalIndex > 0)

        val scoped = rules[logicalIndex - 1]
        assertEquals("logical", scoped.getString("type"))
        assertEquals("and", scoped.getString("mode"))
        assertEquals("reject", scoped.getString("action"))
        assertFalse(scoped.optBoolean("invert"))

        val children = scoped.getJSONArray("rules")
        val original = children.getJSONObject(0)

        assertTrue(original.getBoolean("invert"))
        assertFalse(original.has("action"))
        assertFalse(original.has("outbound"))
        assertEquals("quic", children.getJSONObject(1).getString("protocol"))

        val catchAllIndex = rules.indexOfFirst {
            it.optString("action") == "route" &&
                it.optString("outbound") == "proxy" &&
                it.length() == 2
        }

        assertTrue("Catch-all route missing", catchAllIndex > logicalIndex)

        val catchAllReject = rules[catchAllIndex - 1]
        assertEquals("reject", catchAllReject.getString("action"))
        assertEquals("quic", catchAllReject.getString("protocol"))
        assertEquals("direct", route.getString("final"))
    }

    private fun findTag(arr: JSONArray, tag: String): JSONObject? {
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            if (obj.optString("tag") == tag) return obj
        }
        return null
    }

    @Test
    fun dnstAndOpaquePluginLinksRouteAndSchemaExposesOverhaulFields() {
        val slipJson = """{"tag":"SlipJ","transport":{"type":"slipstream","domain":"s.example.org"}}"""
        val slipB64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(slipJson.toByteArray(Charsets.UTF_8))

        // 1) Missing MasterDNS plugin is accurately identified for dnst://.../masterdns/...
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin("tr.theyusa.v4war.plugin.dnstt", "DNSTT", "dnstt", listOf("dnst", "dnstt"), "libdnstt.so", "1.1.1"),
            ),
        )
        val missingMaster = PluginManager.findMissingPluginMatch(null, "dnst://m.example.com/masterdns/socks#M1")
        assertNotNull(missingMaster)
        assertEquals("masterdns", missingMaster!!.entry.protocolType)

        // 2) Installed plugins route dnst:// readable & JSON links + opaque mieru://<b64> & slipnet-enc://
        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin("tr.theyusa.v4war.plugin.dnstt", "DNSTT", "dnstt", listOf("dnst", "dnstt"), "libdnstt.so", "1.2.0"),
                ProtocolPlugin("tr.theyusa.v4war.plugin.masterdns", "MasterDNS", "masterdns", listOf("masterdns", "stormdns", "dnst"), "libmasterdns.so", "1.2.0"),
                ProtocolPlugin("tr.theyusa.v4war.plugin.slipnet", "SlipNet", "slipnet", listOf("slipnet", "slipnet-enc", "dnst"), "libslipnet.so", "1.2.0"),
                ProtocolPlugin("tr.theyusa.v4war.plugin.mieru", "Mieru", "mieru", listOf("mieru", "mierus"), "libmieru.so", "1.2.0"),
            ),
        )

        val masterImp = ProfileImport.parse("dnst://m.example.com/masterdns/socks#MasterDnst")
        assertEquals(1, masterImp.outbounds.size)
        val masterOut = masterImp.outbounds.first() as PluginOutbound
        assertEquals("masterdns", masterOut.protocolType)
        assertEquals("tr.theyusa.v4war.plugin.masterdns", masterOut.pluginPackage)
        assertEquals("m.example.com", masterOut.server)
        assertEquals("MasterDnst", masterOut.name)

        val slipImp = ProfileImport.parse("dnst://$slipB64")
        assertEquals(1, slipImp.outbounds.size)
        val slipOut = slipImp.outbounds.first() as PluginOutbound
        assertEquals("slipnet", slipOut.protocolType)
        assertEquals("tr.theyusa.v4war.plugin.slipnet", slipOut.pluginPackage)
        assertEquals("SlipJ", slipOut.name)

        val mieruB64Imp = ProfileImport.parse("mieru://CgUKA3YxGhBjb25maWc=#MieruProto")
        assertEquals(1, mieruB64Imp.outbounds.size)
        val mieruOut = mieruB64Imp.outbounds.first() as PluginOutbound
        assertEquals("mieru", mieruOut.protocolType)
        assertEquals("MieruProto", mieruOut.name)

        val slipEncImp = ProfileImport.parse("slipnet-enc://opaquePayloadHere#SlipEnc")
        assertEquals(1, slipEncImp.outbounds.size)
        assertEquals("SlipEnc", slipEncImp.outbounds.first().name)

        // 3) Verify new Phase 2 structured fields in PluginProtocolSchema
        fun keys(proto: String): Set<String> = PluginProtocolSchema.specFor(proto)!!.fields.map { it.key }.toSet()
        assertTrue("pubkey" in keys("dnstt"))
        assertTrue(setOf("encryption_method", "encryption_key", "upload_compression", "download_compression").all { it in keys("masterdns") })
        assertTrue(setOf("congestion_control", "authoritative", "cert").all { it in keys("slipnet") })
        assertTrue(setOf("sni", "pinned_certchain_sha256").all { it in keys("juicity") })
        assertTrue(setOf("handshake_mode", "port_bindings", "traffic_pattern").all { it in keys("mieru") })
        assertTrue(setOf("sni", "quic", "padding").all { it in keys("naive") })
        assertTrue(setOf("exit_nodes", "exclude_nodes").all { it in keys("tor") })
    }
}
