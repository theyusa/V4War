package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.AutoSelectorBuild
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.RoutingInput
import io.nekohasekai.sagernet.outbound.config.SelectorGroup
import io.nekohasekai.sagernet.outbound.config.SelectorMember
import io.nekohasekai.sagernet.outbound.config.SelectorStore
import io.nekohasekai.sagernet.outbound.config.TestCandidate
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.AnyTls
import io.nekohasekai.sagernet.outbound.types.AutoSelector
import io.nekohasekai.sagernet.outbound.types.Chain
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.outbound.types.Http
import io.nekohasekai.sagernet.outbound.types.Hysteria
import io.nekohasekai.sagernet.outbound.types.Hysteria2
import io.nekohasekai.sagernet.outbound.types.ShadowTls
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Ssh
import io.nekohasekai.sagernet.outbound.types.Trojan
import io.nekohasekai.sagernet.outbound.types.Tuic
import io.nekohasekai.sagernet.outbound.types.WireGuard
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RuleSetCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM CI regression matrix covering:
 * 1. All 8 native lite protocols (Hysteria, Hysteria2 with pinSHA256, TUIC, AnyTLS, ShadowTLS, HTTP, SSH,
 *    WireGuard & AmneziaWG) across both [ConfigGenerator.build] and [ConfigGenerator.buildTest].
 * 2. Front Proxy & Landing Proxy matrices (native, Custom Xray Outbound, and Custom Xray Config).
 * 3. Multi-hop [Chain] detour ordering and [AutoSelector] hybrid pinning / tag reference integrity.
 */
class LiteProtocolAndChainMatrixTest {

    // ------------------------------------------------------------------------------------ fixtures

    private fun makeHysteria(): Hysteria = Hysteria().apply {
        name = "hy1-node"
        server = "hy1.example.com"
        serverPort = 443
        up_mbps = 50
        down_mbps = 100
        auth_type = "string"
        auth = "secret-hy1"
        tls.enabled = true
        tls.server_name = "hy1.example.com"
    }

    private fun makeHysteria2WithPin(): Hysteria2 = Hysteria2().apply {
        val ok = parseFromLink(
            "hy2://secret-hy2@hy2.example.com:443/?sni=hy2.example.com&pinSHA256=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef#hy2-node",
        )
        assertTrue("Expected hy2 URI with pinSHA256 to parse cleanly", ok)
        assertTrue(
            "Model should retain certificate_sha256 even though sing-box TLS omits it",
            tls.certificate_sha256.isNotEmpty(),
        )
    }

    private fun makeTuic(): Tuic = Tuic().apply {
        name = "tuic-node"
        server = "tuic.example.com"
        serverPort = 443
        uuid = "11111111-2222-3333-4444-555555555555"
        password = "secret-tuic"
        congestion_control = "bbr"
        udp_relay_mode = "native"
        tls.enabled = true
        tls.server_name = "tuic.example.com"
    }

    private fun makeAnyTls(): AnyTls = AnyTls().apply {
        name = "anytls-node"
        server = "anytls.example.com"
        serverPort = 443
        password = "secret-anytls"
        idle_session_check_interval = "30s"
        idle_session_timeout = "30s"
        min_idle_session = 2
        tls.enabled = true
        tls.server_name = "anytls.example.com"
    }

    private fun makeShadowTls(): ShadowTls = ShadowTls().apply {
        name = "shadowtls-node"
        server = "stls.example.com"
        serverPort = 443
        version = 3
        password = "secret-stls"
        tls.enabled = true
        tls.server_name = "stls.example.com"
    }

    private fun makeHttp(host: String = "http.example.com", port: Int = 8443): Http = Http().apply {
        name = "http-node"
        server = host
        serverPort = port
        username = "alice"
        password = "secret-http"
        tls.enabled = true
        tls.server_name = host
    }

    private fun makeSsh(host: String = "ssh.example.com", port: Int = 22): Ssh = Ssh().apply {
        name = "ssh-node"
        server = host
        serverPort = port
        user = "tunnel"
        password = "secret-ssh"
    }

    private fun makeWireGuard(): WireGuard = WireGuard().apply {
        name = "wg-node"
        server = "198.51.100.10"
        serverPort = 51820
        address = mutableListOf("10.0.0.2/32")
        private_key = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        peer_public_key = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB="
        mtu = 1408
    }

    private fun makeAmneziaWg(): WireGuard = WireGuard().apply {
        name = "awg-node"
        server = "198.51.100.11"
        serverPort = 51820
        address = mutableListOf("10.0.0.3/32")
        private_key = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC="
        peer_public_key = "DDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDD="
        mtu = 1280
        enable_amnezia = true
        jc = 4
        jmin = 40
        jmax = 70
        s1 = 15
        s2 = 25
        h1 = "1001"
        h2 = "1002"
        h3 = "1003"
        h4 = "1004"
    }

    private fun makeTrojan(host: String = "trojan.example.com", port: Int = 443): Trojan = Trojan().apply {
        name = "trojan-$host"
        server = host
        serverPort = port
        password = "secret-trojan"
        tls.enabled = true
        tls.server_name = host
    }

    private fun makeSocks(host: String, port: Int = 1080): Socks = Socks().apply {
        name = "socks-$host"
        server = host
        serverPort = port
    }

    private fun makeCustomXrayFullConfig(tag: String = "front-xray"): Custom = Custom().apply {
        name = tag
        subtype = Custom.CUSTOM_XRAY_FULL_CONFIG
        config = """
            {
              "inbounds": [
                {
                  "tag": "socks-in",
                  "listen": "127.0.0.1",
                  "port": 10808,
                  "protocol": "socks",
                  "settings": { "udp": true }
                }
              ],
              "outbounds": [
                {
                  "tag": "proxy",
                  "protocol": "freedom",
                  "settings": {}
                }
              ]
            }
        """.trimIndent()
    }

    private fun makeCustomXrayOutbound(host: String, port: Int = 1080): Custom = Custom().apply {
        name = "xray-out-$host"
        subtype = Custom.CUSTOM_XRAY_OUTBOUND
        config = """
            {
              "protocol": "socks",
              "settings": {
                "servers": [
                  { "address": "$host", "port": $port }
                ]
              }
            }
        """.trimIndent()
    }

    private fun defaultGenerator(provider: ProfileProvider, selectors: SelectorStore = SelectorStore.NONE): ConfigGenerator =
        ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext.DEFAULT,
            routing = RoutingInput(
                profile = RouteProfile.defaultProfile(),
                catalog = RuleSetCatalog(emptyList()),
                selectors = selectors,
            ),
            clock = { 1010L },
        )

    private fun assertNoKeyRecursive(node: Any?, forbiddenKey: String, path: String = "$") {
        when (node) {
            is JsonObject -> {
                for (key in node.sortedKeys()) {
                    assertFalse("Unexpected forbidden key '$forbiddenKey' at $path.$key", key == forbiddenKey)
                    assertNoKeyRecursive(node[key], forbiddenKey, "$path.$key")
                }
            }
            is JsonArray -> {
                for ((i, item) in node.withIndex()) {
                    assertNoKeyRecursive(item, forbiddenKey, "$path[$i]")
                }
            }
        }
    }

    private fun tagMap(array: JsonArray): Map<String, JsonObject> {
        val map = LinkedHashMap<String, JsonObject>()
        for (item in array) {
            val obj = item as JsonObject
            map[obj.string("tag")] = obj
        }
        return map
    }

    // -------------------------------------------------------------------- 1. Native protocol matrix

    @Test
    fun nativeProtocolMatrixBuildPlacesEndpointsAndOutboundsWithoutCertificateSha256() {
        val entries = linkedMapOf<Long, Pair<Outbound, String>>(
            1L to (makeHysteria() to "hysteria"),
            2L to (makeHysteria2WithPin() to "hysteria2"),
            3L to (makeTuic() to "tuic"),
            4L to (makeAnyTls() to "anytls"),
            5L to (makeShadowTls() to "shadowtls"),
            6L to (makeHttp() to "http"),
            7L to (makeSsh() to "ssh"),
            8L to (makeWireGuard() to "wireguard"),
            9L to (makeAmneziaWg() to "wireguard"),
        )
        val provider = ProfileProvider { id -> entries[id]?.first }
        val generator = defaultGenerator(provider)

        for ((id, pair) in entries) {
            val (outbound, expectedType) = pair
            val generated = generator.build(id)
            assertTrue("Build failed for ${outbound.name}: ${generated.error}", generated.ok)
            assertFalse("Native protocol ${outbound.name} must not require Xray", generated.needXray)
            assertNull(generated.xrayConfig)
            assertTrue(generated.xrayFullConfigs.isEmpty())
            assertFalse("coreConfig must not contain certificate_sha256", generated.coreConfig.contains("certificate_sha256"))

            val root = JsonInput.parseObject(generated.coreConfig)
            assertNoKeyRecursive(root, "certificate_sha256")
            val outboundsByTag = tagMap(root.array("outbounds"))
            val endpointsByTag = tagMap(root.array("endpoints"))

            if (outbound.isEndpoint()) {
                val ep = endpointsByTag["proxy"]
                assertNotNull("Endpoint protocol ${outbound.name} must be placed in endpoints[]", ep)
                assertEquals(expectedType, ep!!.string("type"))
                assertNull("Endpoint protocol ${outbound.name} must not be placed in outbounds[]", outboundsByTag["proxy"])
                if (id == 9L) {
                    assertEquals(4, ep.int("jc"))
                    assertEquals(40, ep.int("jmin"))
                    assertEquals(70, ep.int("jmax"))
                    assertEquals(1001, ep.int("h1"))
                }
            } else {
                val ob = outboundsByTag["proxy"]
                assertNotNull("Outbound protocol ${outbound.name} must be placed in outbounds[]", ob)
                assertEquals(expectedType, ob!!.string("type"))
                assertTrue("Non-endpoint protocol ${outbound.name} should leave endpoints[] empty", endpointsByTag.isEmpty())
            }
        }
    }

    @Test
    fun nativeProtocolMatrixBatchTestBuildsAllNineProfilesCleanly() {
        val entries = linkedMapOf<Long, Pair<Outbound, String>>(
            11L to (makeHysteria() to "hysteria"),
            12L to (makeHysteria2WithPin() to "hysteria2"),
            13L to (makeTuic() to "tuic"),
            14L to (makeAnyTls() to "anytls"),
            15L to (makeShadowTls() to "shadowtls"),
            16L to (makeHttp() to "http"),
            17L to (makeSsh() to "ssh"),
            18L to (makeWireGuard() to "wireguard"),
            19L to (makeAmneziaWg() to "wireguard"),
        )
        val provider = ProfileProvider { id -> entries[id]?.first }
        val generator = defaultGenerator(provider)

        val generated = generator.buildTest(entries.keys.map { TestCandidate(id = it, groupName = "native") })
        assertTrue("Batch test build failed: ${generated.error}", generated.ok)
        assertTrue("Expected zero skipped profiles, got: ${generated.skipped}", generated.skipped.isEmpty())
        assertEquals(entries.size, generated.outboundTags.size)
        assertFalse(generated.needXray)
        assertNull(generated.xrayConfig)
        assertTrue(generated.xrayFullConfigs.isEmpty())
        assertFalse(generated.coreConfig.contains("certificate_sha256"))

        val root = JsonInput.parseObject(generated.coreConfig)
        assertNoKeyRecursive(root, "certificate_sha256")
        val outboundsByTag = tagMap(root.array("outbounds"))
        val endpointsByTag = tagMap(root.array("endpoints"))

        for ((id, pair) in entries) {
            val (outbound, expectedType) = pair
            val tag = "proxy-$id-0"
            assertTrue("Missing outboundTag $tag", tag in generated.outboundTags)
            if (outbound.isEndpoint()) {
                val ep = endpointsByTag[tag]
                assertNotNull("Expected $tag in endpoints[]", ep)
                assertEquals(expectedType, ep!!.string("type"))
                assertNull("Did not expect $tag in outbounds[]", outboundsByTag[tag])
            } else {
                val ob = outboundsByTag[tag]
                assertNotNull("Expected $tag in outbounds[]", ob)
                assertEquals(expectedType, ob!!.string("type"))
                assertNull("Did not expect $tag in endpoints[]", endpointsByTag[tag])
            }
        }
    }

    // -------------------------------------------------------- 2. Front Proxy & Landing Proxy matrix

    @Test
    fun nativeFrontProxyMatrixBuildsAndTestsWithoutUnnecessaryXrayBridges() {
        val frontId = 300L
        val candidateIds = listOf(301L, 302L, 303L)
        val profiles = mapOf<Long, Outbound>(
            frontId to makeTrojan("front-trojan.example.com", 443),
            301L to makeHysteria2WithPin(),
            302L to makeTuic(),
            303L to makeAnyTls(),
        )
        val generator = defaultGenerator(ProfileProvider { profiles[it] })

        // Single build with native front proxy
        val single = generator.build(301L, frontProxyId = frontId, groupName = "native-front")
        assertTrue("Single build failed: ${single.error}", single.ok)
        assertFalse(single.needXray)
        assertNull(single.xrayConfig)
        assertTrue(single.xrayFullConfigs.isEmpty())
        val singleOutbounds = tagMap(JsonInput.parseObject(single.coreConfig).array("outbounds"))
        assertEquals("hysteria2", singleOutbounds["proxy"]!!.string("type"))
        assertEquals("config-1", singleOutbounds["proxy"]!!.string("detour"))
        assertEquals("trojan", singleOutbounds["config-1"]!!.string("type"))
        assertEquals("", singleOutbounds["config-1"]!!.string("detour"))

        // Batch test with native front proxy
        val batch = generator.buildTest(candidateIds.map { TestCandidate(id = it, frontProxyId = frontId, groupName = "native-front") })
        assertTrue("Batch test failed: ${batch.error}", batch.ok)
        assertTrue(batch.skipped.isEmpty())
        assertFalse(batch.needXray)
        assertNull(batch.xrayConfig)
        assertTrue(batch.xrayFullConfigs.isEmpty())

        val batchRoot = JsonInput.parseObject(batch.coreConfig)
        assertTrue("Native front proxy batch must not open bridge inbounds", batchRoot.array("inbounds").isEmpty())
        val batchOutbounds = tagMap(batchRoot.array("outbounds"))
        for (id in candidateIds) {
            val entry = batchOutbounds["proxy-$id-0"]!!
            val front = batchOutbounds["proxy-$id-1"]!!
            assertEquals("proxy-$id-1", entry.string("detour"))
            assertEquals("trojan", front.string("type"))
            assertEquals("", front.string("detour"))
        }
    }

    @Test
    fun customXrayConfigFrontProxyMatrixSharesSingleBridgeAndPreservesXrayConfig() {
        val frontId = 400L
        val singIds = listOf(401L, 402L, 403L)
        val standaloneXrayId = 404L
        val provider = ProfileProvider { id ->
            when (id) {
                frontId -> makeCustomXrayFullConfig("front-xray-custom")
                401L -> makeHysteria2WithPin()
                402L -> makeAnyTls()
                403L -> makeSsh("ssh-front.example.com", 22)
                standaloneXrayId -> makeCustomXrayOutbound("198.51.100.44", 1080)
                else -> null
            }
        }
        val generator = defaultGenerator(provider)

        // Single build with Custom Xray Config front proxy
        val single = generator.build(401L, frontProxyId = frontId, groupName = "xray-front")
        assertTrue("Single build failed: ${single.error}", single.ok)
        assertTrue(single.needXray)
        assertNotNull(single.xrayConfig)
        val singleXrayInbound = JsonInput.parseObject(single.xrayConfig!!).array("inbounds")[0] as JsonObject
        val singlePort = singleXrayInbound.int("port")
        val singleAccount = singleXrayInbound.obj("settings").array("accounts")[0] as JsonObject
        val singleOutbounds = tagMap(JsonInput.parseObject(single.coreConfig).array("outbounds"))
        assertEquals("config-1", singleOutbounds["proxy"]!!.string("detour"))
        assertEquals("socks", singleOutbounds["config-1"]!!.string("type"))
        assertEquals(singlePort, singleOutbounds["config-1"]!!.int("server_port"))
        assertEquals(singleAccount.string("user"), singleOutbounds["config-1"]!!.string("username"))

        // Batch test: 3 sing-box profiles sharing frontId + 1 standalone Xray profile
        val batch = generator.buildTest(
            singIds.map { TestCandidate(id = it, frontProxyId = frontId, groupName = "xray-front") } +
                TestCandidate(id = standaloneXrayId, groupName = "direct-xray"),
        )
        assertTrue("Batch build failed: ${batch.error}", batch.ok)
        assertTrue("Unexpected skipped profiles: ${batch.skipped}", batch.skipped.isEmpty())
        assertEquals(1, batch.xrayFullConfigs.size)
        assertTrue("Standalone Xray profile must preserve generated xrayConfig", batch.needXray)
        assertNotNull(batch.xrayConfig)

        val sharedXrayInbound = JsonInput.parseObject(batch.xrayFullConfigs[0]).array("inbounds")[0] as JsonObject
        val sharedPort = sharedXrayInbound.int("port")
        val sharedAccount = sharedXrayInbound.obj("settings").array("accounts")[0] as JsonObject
        val regularXrayInbound = JsonInput.parseObject(batch.xrayConfig!!).array("inbounds")[0] as JsonObject
        val regularPort = regularXrayInbound.int("port")
        assertTrue("Shared front-proxy bridge and regular Xray bridge must not share a port", sharedPort != regularPort)

        val batchOutbounds = tagMap(JsonInput.parseObject(batch.coreConfig).array("outbounds"))
        for (id in singIds) {
            val entry = batchOutbounds["proxy-$id-0"]!!
            val bridge = batchOutbounds["proxy-$id-1"]!!
            assertEquals("proxy-$id-1", entry.string("detour"))
            assertEquals("socks", bridge.string("type"))
            assertEquals(sharedPort, bridge.int("server_port"))
            assertEquals(sharedAccount.string("user"), bridge.string("username"))
            assertEquals(sharedAccount.string("pass"), bridge.string("password"))
        }
        assertEquals(regularPort, batchOutbounds["proxy-$standaloneXrayId-0"]!!.int("server_port"))
    }

    @Test
    fun landingProxyMatrixCoversNativeXrayOutboundAndRejectsCustomXrayFullConfig() {
        val nativeLandingId = 500L
        val xrayOutboundLandingId = 501L
        val xrayFullLandingId = 502L
        val provider = ProfileProvider { id ->
            when (id) {
                nativeLandingId -> makeTrojan("landing-trojan.example.com", 443)
                xrayOutboundLandingId -> makeCustomXrayOutbound("198.51.100.51", 1080)
                xrayFullLandingId -> makeCustomXrayFullConfig("landing-xray-full")
                511L -> makeSocks("198.51.100.61", 1080)
                512L -> makeHttp("http-entry.example.com", 8443)
                else -> null
            }
        }
        val generator = defaultGenerator(provider)

        // 1) Native Landing Proxy (build + buildTest): exit is landing proxy, detour -> candidate profile
        val nativeSingle = generator.build(511L, landingProxyId = nativeLandingId, groupName = "native-landing")
        assertTrue("Native landing single build failed: ${nativeSingle.error}", nativeSingle.ok)
        assertFalse(nativeSingle.needXray)
        val nativeSingleOut = tagMap(JsonInput.parseObject(nativeSingle.coreConfig).array("outbounds"))
        assertEquals("trojan", nativeSingleOut["proxy"]!!.string("type"))
        assertEquals("config-1", nativeSingleOut["proxy"]!!.string("detour"))
        assertEquals("socks", nativeSingleOut["config-1"]!!.string("type"))
        assertEquals("", nativeSingleOut["config-1"]!!.string("detour"))

        val nativeBatch = generator.buildTest(
            listOf(
                TestCandidate(id = 511L, landingProxyId = nativeLandingId, groupName = "native-landing"),
                TestCandidate(id = 512L, landingProxyId = nativeLandingId, groupName = "native-landing"),
            ),
        )
        assertTrue("Native landing batch failed: ${nativeBatch.error}", nativeBatch.ok)
        assertTrue(nativeBatch.skipped.isEmpty())
        assertFalse(nativeBatch.needXray)
        val nativeBatchOut = tagMap(JsonInput.parseObject(nativeBatch.coreConfig).array("outbounds"))
        for ((id, entryType) in listOf(511L to "socks", 512L to "http")) {
            assertEquals("trojan", nativeBatchOut["proxy-$id-0"]!!.string("type"))
            assertEquals("proxy-$id-1", nativeBatchOut["proxy-$id-0"]!!.string("detour"))
            assertEquals(entryType, nativeBatchOut["proxy-$id-1"]!!.string("type"))
            assertEquals("", nativeBatchOut["proxy-$id-1"]!!.string("detour"))
        }

        // 2) Custom Xray Outbound Landing Proxy (buildTest): distinct non-colliding sing<->xray bridge ports & auths
        val xrayLandingBatch = generator.buildTest(
            listOf(
                TestCandidate(id = 511L, landingProxyId = xrayOutboundLandingId, groupName = "xray-landing"),
                TestCandidate(id = 512L, landingProxyId = xrayOutboundLandingId, groupName = "xray-landing"),
            ),
        )
        assertTrue("Xray outbound landing batch failed: ${xrayLandingBatch.error}", xrayLandingBatch.ok)
        assertTrue(xrayLandingBatch.skipped.isEmpty())
        assertTrue(xrayLandingBatch.needXray)
        assertNotNull(xrayLandingBatch.xrayConfig)

        val coreRoot = JsonInput.parseObject(xrayLandingBatch.coreConfig)
        val xrayRoot = JsonInput.parseObject(xrayLandingBatch.xrayConfig!!)
        val singToXrayPorts = xrayRoot.array("inbounds").map { (it as JsonObject).int("port") }
        val singToXrayAuths = xrayRoot.array("inbounds").map {
            ((it as JsonObject).obj("settings").array("accounts")[0] as JsonObject).string("user")
        }
        val xrayToSingPorts = coreRoot.array("inbounds").map { (it as JsonObject).int("listen_port") }
        assertEquals(2, singToXrayPorts.size)
        assertEquals(2, xrayToSingPorts.size)
        assertEquals(
            "All sing->xray and xray->sing bridge ports must be unique across batch candidates",
            4,
            (singToXrayPorts + xrayToSingPorts).toSet().size,
        )
        assertEquals("Bridge auth credentials must be unique per candidate", 2, singToXrayAuths.toSet().size)

        // 3) Custom Xray Full Config as Landing Proxy must be cleanly rejected (exit hop cannot be xrayfullconfig)
        val invalidSingle = generator.build(511L, landingProxyId = xrayFullLandingId, groupName = "invalid-landing")
        assertFalse("Custom Xray full config cannot act as a landing proxy", invalidSingle.ok)
        assertTrue(invalidSingle.error.orEmpty().contains("final hop in a chain"))

        val mixedLandingBatch = generator.buildTest(
            listOf(
                TestCandidate(id = 511L, landingProxyId = xrayFullLandingId, groupName = "invalid-landing"),
                TestCandidate(id = 512L, groupName = "plain"),
            ),
        )
        assertTrue("Valid siblings must still build when a Custom Xray full landing candidate is skipped", mixedLandingBatch.ok)
        assertTrue(mixedLandingBatch.skipped[511L].orEmpty().contains("final hop in a chain"))
        assertEquals(listOf("proxy-512-0"), mixedLandingBatch.outboundTags)
        assertTrue(mixedLandingBatch.xrayFullConfigs.isEmpty())
    }

    // -------------------------------------------------------- 3. Chain & AutoSelector verification

    @Test
    fun multiHopChainBuildsCorrectExitFirstOrderAndDetourChain() {
        val entryId = 601L
        val middleId = 602L
        val exitId = 603L
        val chainId = 610L
        val chain = Chain().apply {
            name = "three-hop-chain"
            // Chain.list is stored in -> out: client dials entryId first, traffic exits from exitId.
            list = arrayListOf(entryId, middleId, exitId)
        }
        val profiles = mapOf<Long, Outbound>(
            entryId to makeSsh("entry-ssh.example.com", 22),
            middleId to makeTrojan("mid-trojan.example.com", 443),
            exitId to makeHysteria2WithPin(),
            chainId to chain,
        )
        val generator = defaultGenerator(ProfileProvider { profiles[it] })

        val single = generator.build(chainId)
        assertTrue("Chain single build failed: ${single.error}", single.ok)
        val singleOut = tagMap(JsonInput.parseObject(single.coreConfig).array("outbounds"))
        assertEquals("hysteria2", singleOut["proxy"]!!.string("type"))
        assertEquals("config-1", singleOut["proxy"]!!.string("detour"))
        assertEquals("trojan", singleOut["config-1"]!!.string("type"))
        assertEquals("config-2", singleOut["config-1"]!!.string("detour"))
        assertEquals("ssh", singleOut["config-2"]!!.string("type"))
        assertEquals("", singleOut["config-2"]!!.string("detour"))

        val batch = generator.buildTest(listOf(TestCandidate(id = chainId, groupName = "chains")))
        assertTrue("Chain batch build failed: ${batch.error}", batch.ok)
        assertTrue(batch.skipped.isEmpty())
        val batchOut = tagMap(JsonInput.parseObject(batch.coreConfig).array("outbounds"))
        assertEquals("hysteria2", batchOut["proxy-$chainId-0"]!!.string("type"))
        assertEquals("proxy-$chainId-1", batchOut["proxy-$chainId-0"]!!.string("detour"))
        assertEquals("trojan", batchOut["proxy-$chainId-1"]!!.string("type"))
        assertEquals("proxy-$chainId-2", batchOut["proxy-$chainId-1"]!!.string("detour"))
        assertEquals("ssh", batchOut["proxy-$chainId-2"]!!.string("type"))
        assertEquals("", batchOut["proxy-$chainId-2"]!!.string("detour"))
    }

    @Test
    fun autoSelectorHybridPinningAndOutboundReferencesPointToValidTags() {
        val hy2Id = 701L
        val tuicId = 702L
        val anyTlsId = 703L
        val wgId = 704L
        val selectorId = 710L

        val hy2 = makeHysteria2WithPin()
        val tuic = makeTuic()
        val anyTls = makeAnyTls()
        val wg = makeWireGuard()
        val selector = AutoSelector().apply {
            name = "NativePoolAuto"
            gids = mutableListOf(70L)
            pinnedID = tuicId
            intervalSec = 300
            toleranceMs = 50
            interruptOnSwitch = true
        }
        val provider = ProfileProvider { id ->
            when (id) {
                selectorId -> selector
                hy2Id -> hy2
                tuicId -> tuic
                anyTlsId -> anyTls
                wgId -> wg
                else -> null
            }
        }
        val store = SelectorStore { gid ->
            if (gid == 70L) {
                SelectorGroup(
                    id = 70L,
                    name = "NativePool",
                    landingProxyId = -1L,
                    frontProxyId = -1L,
                    landingProxy = null,
                    frontProxy = null,
                    members = listOf(
                        SelectorMember(hy2Id, hy2, latency = 35, latencyAt = 1000L, testCountry = "DE"),
                        SelectorMember(tuicId, tuic, latency = 45, latencyAt = 1000L, testCountry = "NL"),
                        SelectorMember(anyTlsId, anyTls, latency = 55, latencyAt = 1000L, testCountry = "FR"),
                        SelectorMember(wgId, wg, latency = 65, latencyAt = 1000L, testCountry = "US"),
                    ),
                )
            } else {
                null
            }
        }

        val generated = defaultGenerator(provider, store).build(selectorId)
        assertTrue("AutoSelector build failed: ${generated.error}", generated.ok)
        val autoBuild = generated.autoSelector
        assertNotNull(autoBuild)
        assertEquals("proxy", autoBuild!!.groupTag)
        assertEquals(4, autoBuild.members.size)

        val root = JsonInput.parseObject(generated.coreConfig)
        assertNoKeyRecursive(root, "certificate_sha256")
        val outboundsByTag = tagMap(root.array("outbounds"))
        val endpointsByTag = tagMap(root.array("endpoints"))
        val allDefinedTags = outboundsByTag.keys + endpointsByTag.keys

        val wgTag = autoBuild.tagOf(wgId)
        val pinnedTuicTag = autoBuild.tagOf(tuicId)
        assertNotNull("WireGuard member must be registered in AutoSelector", wgTag)
        assertNotNull("Pinned TUIC member must be registered in AutoSelector", pinnedTuicTag)
        assertTrue("WireGuard member must be emitted in endpoints[]", wgTag in endpointsByTag)

        val autoTag = AutoSelectorBuild.urlTestTag(autoBuild.groupTag)
        val urlTest = outboundsByTag[autoTag]
        val outerSelector = outboundsByTag["proxy"]
        assertNotNull("Missing inner urltest outbound $autoTag", urlTest)
        assertNotNull("Missing outer selector outbound proxy", outerSelector)

        val urlTestRefs = urlTest!!.array("outbounds").map { it.toString() }
        assertEquals(4, urlTestRefs.size)
        for (ref in urlTestRefs) {
            assertTrue("urltest references unknown tag '$ref'", ref in allDefinedTags)
        }

        val selectorRefs = outerSelector!!.array("outbounds").map { it.toString() }
        assertEquals(listOf(autoTag) + urlTestRefs, selectorRefs)
        assertEquals("Pinned AutoSelector must default to pinned TUIC tag", pinnedTuicTag, outerSelector.string("default"))
        for (ref in selectorRefs) {
            assertTrue("selector references unknown tag '$ref'", ref in allDefinedTags)
        }
        assertTrue("selector default must reference a defined tag", outerSelector.string("default") in allDefinedTags)
    }
}
