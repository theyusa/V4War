package io.nekohasekai.sagernet.outbound

import androidx.preference.PreferenceDataStore
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.database.FRAGMENT_DEFAULT_RESET_V1_KEY
import io.nekohasekai.sagernet.database.SettingsMapper
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.VPN_MTU_RESET_1500_V1_KEY
import io.nekohasekai.sagernet.database.migrateFragmentDefaultReset
import io.nekohasekai.sagernet.database.migrateVpnMtuDefaultReset
import io.nekohasekai.sagernet.database.preference.KeyValuePair
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.database.preference.SettingsStore
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.Tags
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.types.Vless
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataStoreMigrationAndRoutingTest {

    private class InMemoryPreferenceStore(
        initialBooleans: Map<String, Boolean> = emptyMap(),
        initialStrings: Map<String, String> = emptyMap(),
    ) : PreferenceDataStore() {
        private val booleans = initialBooleans.toMutableMap()
        private val strings = initialStrings.toMutableMap()

        override fun getBoolean(key: String, defValue: Boolean): Boolean = booleans[key] ?: defValue

        override fun putBoolean(key: String, value: Boolean) {
            booleans[key] = value
        }

        override fun getString(key: String, defValue: String?): String? = strings[key] ?: defValue

        override fun putString(key: String, value: String?) {
            if (value == null) strings.remove(key) else strings[key] = value
        }

        override fun getInt(key: String, defValue: Int): Int =
            strings[key]?.trim()?.toIntOrNull() ?: defValue

        override fun putInt(key: String, value: Int) {
            strings[key] = value.toString()
        }
    }

    private class CountingKeyValuePairDao : KeyValuePair.Dao {
        private val map = LinkedHashMap<String, KeyValuePair>()
        var getCalls = 0

        override fun all(): List<KeyValuePair> = map.values.toList()

        override fun get(key: String): KeyValuePair? {
            getCalls++
            return map[key]
        }

        override fun put(value: KeyValuePair): Long {
            map[value.key] = value
            return 1L
        }

        override fun delete(key: String): Int = if (map.remove(key) != null) 1 else 0

        override fun reset(): Int {
            val count = map.size
            map.clear()
            return count
        }

        override fun insert(list: List<KeyValuePair>) {
            for (item in list) map[item.key] = item
        }
    }

    @Test
    fun fragmentDefaultMigrationResetsLegacyTrueOnceAndPreservesLaterOptIn() {
        assertFalse(SettingsRegistry.FRAGMENT_DEFAULT_ON.default)

        val store = InMemoryPreferenceStore(
            initialBooleans = mapOf(SettingsRegistry.FRAGMENT_DEFAULT_ON.key to true),
        )

        migrateFragmentDefaultReset(store)
        assertFalse(store.getBoolean(SettingsRegistry.FRAGMENT_DEFAULT_ON.key, true))
        assertTrue(store.getBoolean(FRAGMENT_DEFAULT_RESET_V1_KEY, false))

        // Subsequent explicit opt-in must survive later initGlobal / migration passes.
        store.putBoolean(SettingsRegistry.FRAGMENT_DEFAULT_ON.key, true)
        migrateFragmentDefaultReset(store)
        assertTrue(store.getBoolean(SettingsRegistry.FRAGMENT_DEFAULT_ON.key, false))
    }

    @Test
    fun vpnMtuDefaultIs1500AndMigrationResetsLegacy9000OnceWhilePreservingCustomValues() {
        assertEquals(1500, SettingsRegistry.VPN_MTU.default)
        assertEquals(1500, GeneratorSettings().tunMtu)

        // Legacy 9000 default is migrated once to 1500.
        val legacyStore = InMemoryPreferenceStore(
            initialStrings = mapOf(SettingsRegistry.VPN_MTU.key to "9000"),
        )
        migrateVpnMtuDefaultReset(legacyStore)
        assertEquals("1500", legacyStore.getString(SettingsRegistry.VPN_MTU.key, null))
        assertEquals(1500, legacyStore.getInt(SettingsRegistry.VPN_MTU.key, 9000))
        assertTrue(legacyStore.getBoolean(VPN_MTU_RESET_1500_V1_KEY, false))

        // Subsequent explicit 9000 after migration flag is recorded must be preserved.
        legacyStore.putString(SettingsRegistry.VPN_MTU.key, "9000")
        migrateVpnMtuDefaultReset(legacyStore)
        assertEquals("9000", legacyStore.getString(SettingsRegistry.VPN_MTU.key, null))

        // Custom user MTU (e.g. 1400) is preserved on first migration pass.
        val customStore = InMemoryPreferenceStore(
            initialStrings = mapOf(SettingsRegistry.VPN_MTU.key to "1400"),
        )
        migrateVpnMtuDefaultReset(customStore)
        assertEquals("1400", customStore.getString(SettingsRegistry.VPN_MTU.key, null))
        assertTrue(customStore.getBoolean(VPN_MTU_RESET_1500_V1_KEY, false))
    }

    @Test
    fun roomPreferenceDataStoreCachesReadsAndProtectsStringSetSnapshots() {
        val dao = CountingKeyValuePairDao()
        val store = RoomPreferenceDataStore(dao)

        assertNull(store.getString("missing"))
        assertNull(store.getString("missing"))
        assertEquals(1, dao.getCalls)

        store.putString("host", "example.com")
        assertEquals("example.com", store.getString("host"))
        assertEquals("example.com", store.getString("host"))
        assertEquals(1, dao.getCalls)

        val inputSet = mutableSetOf("a", "b")
        store.putStringSet("tags", inputSet)
        inputSet.add("mutated-after-put")

        val firstRead = store.getStringSet("tags", null)
        assertEquals(setOf("a", "b"), firstRead)
        firstRead?.add("mutated-after-get")

        assertEquals(setOf("a", "b"), store.getStringSet("tags", null))
        assertEquals(1, dao.getCalls)

        store.remove("host")
        assertNull(store.getString("host"))
        assertEquals(1, dao.getCalls)
    }

    @Test
    fun settingsStoreBypassCachePolicyCoversCrossProcessVolatileKeys() {
        assertTrue(SettingsStore.shouldBypassCache("hotspot_share_status"))
        assertTrue(SettingsStore.shouldBypassCache("hotspot_gateway_status"))
        assertTrue(SettingsStore.shouldBypassCache("service_error"))
        assertTrue(SettingsStore.shouldBypassCache(Key.SERVICE_ERROR))
        assertTrue(SettingsStore.shouldBypassCache("running_profiles"))
        assertTrue(SettingsStore.shouldBypassCache(Key.RUNNING_PROFILES))
        assertTrue(SettingsStore.shouldBypassCache("profile_id"))
        assertTrue(SettingsStore.shouldBypassCache(Key.PROFILE_ID))
        assertTrue(SettingsStore.shouldBypassCache("profile_current"))
        assertTrue(SettingsStore.shouldBypassCache(Key.PROFILE_CURRENT))
        assertTrue(SettingsStore.shouldBypassCache("service_mode"))
        assertTrue(SettingsStore.shouldBypassCache(Key.SERVICE_MODE))
        assertTrue(SettingsStore.shouldBypassCache("start_without_rule_sets"))
        assertTrue(SettingsStore.shouldBypassCache(Key.START_WITHOUT_RULE_SETS))
        assertTrue(SettingsStore.shouldBypassCache(VPN_MTU_RESET_1500_V1_KEY))
        assertTrue(SettingsStore.shouldBypassCache(FRAGMENT_DEFAULT_RESET_V1_KEY))
        assertTrue(SettingsStore.shouldBypassCache(SettingsRegistry.ADBLOCK_BYPASS_APPS.key))
        assertTrue(SettingsStore.shouldBypassCache(SettingsRegistry.ADBLOCK_ENABLE.key))

        assertFalse(SettingsStore.shouldBypassCache(SettingsRegistry.VPN_MTU.key))
        assertFalse(SettingsStore.shouldBypassCache(SettingsRegistry.REMOTE_DNS.key))
    }

    @Test
    fun shareSocksInboundEnabledWheneverMethodAllowsShizuku() {
        assertTrue(SettingsMapper.isShareSocksInboundNeeded(enabled = false, method = "auto"))
        assertTrue(SettingsMapper.isShareSocksInboundNeeded(enabled = false, method = "shizuku"))
        assertTrue(SettingsMapper.isShareSocksInboundNeeded(enabled = true, method = "auto"))
        assertTrue(SettingsMapper.isShareSocksInboundNeeded(enabled = true, method = "shizuku"))
        assertFalse(SettingsMapper.isShareSocksInboundNeeded(enabled = false, method = "root"))
        assertFalse(SettingsMapper.isShareSocksInboundNeeded(enabled = false, method = "lan_proxy"))
        assertFalse(SettingsMapper.isShareSocksInboundNeeded(enabled = true, method = "root"))
        assertFalse(SettingsMapper.isShareSocksInboundNeeded(enabled = true, method = "lan_proxy"))
    }

    @Test
    fun tunInboundSetsFixedInterfaceNameToSkipNetlinkProbing() {
        val profile = Vless().apply {
            server = "185.157.217.124"
            serverPort = 443
            uuid = "a7c60bce-79c0-4442-9369-7a652b36c625"
            tls.enabled = true
            tls.server_name = "example.com"
        }
        val result = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) profile else null },
            settings = GeneratorSettings(vpnMode = true),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue(result.error, result.ok)

        val json = JsonInput.parseObject(result.coreConfig)
        val tunInbound = json.array("inbounds").filterIsInstance<JsonObject>()
            .firstOrNull { it.string("tag") == Tags.TUN_IN }
        assertEquals("tun", tunInbound?.string("type"))
        assertEquals("tun0", tunInbound?.string("interface_name"))
    }

    @Test
    fun shareSocksInboundAndResolveRuleMatchUpstreamWhenDisabledAndScopeCorrectlyWhenEnabled() {
        val profile = Vless().apply {
            server = "185.157.217.124"
            serverPort = 443
            uuid = "a7c60bce-79c0-4442-9369-7a652b36c625"
            tls.enabled = true
            tls.server_name = "example.com"
        }
        val profiles = ProfileProvider { id -> if (id == 1L) profile else null }

        val withoutShare = ConfigGenerator(
            profiles = profiles,
            settings = GeneratorSettings(
                shareSocksInboundEnabled = false,
                resolveDomainStrategy = "prefer_ipv4",
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue(withoutShare.error, withoutShare.ok)

        val offJson = JsonInput.parseObject(withoutShare.coreConfig)
        val inboundsOff = offJson.array("inbounds").filterIsInstance<JsonObject>()
        assertNull(inboundsOff.firstOrNull { it.string("tag") == Tags.SHARE_SOCKS_IN })

        val resolveOff = offJson.obj("route").array("rules").filterIsInstance<JsonObject>()
            .firstOrNull { it.string("action") == "resolve" }
        assertEquals(listOf(Tags.MIXED_IN, Tags.TUN_IN), resolveOff?.array("inbound")?.strings())

        val withShare = ConfigGenerator(
            profiles = profiles,
            settings = GeneratorSettings(
                shareSocksInboundEnabled = true,
                shareSocksPort = 2088,
                resolveDomainStrategy = "prefer_ipv4",
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue(withShare.error, withShare.ok)

        val onJson = JsonInput.parseObject(withShare.coreConfig)
        val inboundsOn = onJson.array("inbounds").filterIsInstance<JsonObject>()
        val shareInbound = inboundsOn.firstOrNull { it.string("tag") == Tags.SHARE_SOCKS_IN }
        assertEquals("socks", shareInbound?.string("type"))
        assertEquals("127.0.0.1", shareInbound?.string("listen"))
        assertEquals(2088, shareInbound?.int("listen_port"))

        val resolveOn = onJson.obj("route").array("rules").filterIsInstance<JsonObject>()
            .firstOrNull { it.string("action") == "resolve" }
        assertEquals(
            listOf(Tags.MIXED_IN, Tags.TUN_IN, Tags.SHARE_SOCKS_IN),
            resolveOn?.array("inbound")?.strings(),
        )
    }

    @Test
    fun phase1OomKillerAndClashApiCleanupTest() {
        val profile = Vless().apply {
            server = "1.2.3.4"
            serverPort = 443
            uuid = "a7c60bce-79c0-4442-9369-7a652b36c625"
        }
        val result = ConfigGenerator(
            profiles = ProfileProvider { if (it == 1L) profile else null },
            settings = GeneratorSettings(
                trafficStats = true,
                clashApiEnabled = true,
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue(result.error, result.ok)

        val json = JsonInput.parseObject(result.coreConfig)
        val experimental = json.obj("experimental")
        assertFalse("experimental.clash_api should be removed", experimental.contains("clash_api"))
        assertTrue("experimental.cache_file should exist", experimental.contains("cache_file"))

        val services = json.array("services").filterIsInstance<JsonObject>()
        val oomService = services.firstOrNull { it.string("type") == "oom-killer" }
        assertTrue("oom-killer service should exist", oomService != null)
        assertTrue("oom-killer memory_limit should end with MB", oomService?.string("memory_limit")?.endsWith("MB") == true)

        val apiService = services.firstOrNull { it.string("type") == "api" }
        assertTrue("api service should be preserved", apiService != null)
    }

    @Test
    fun phase1UrltestModesTest() {
        val memberProfile = Vless().apply {
            server = "1.2.3.4"
            serverPort = 443
            uuid = "a7c60bce-79c0-4442-9369-7a652b36c625"
        }
        val testGroup = io.nekohasekai.sagernet.outbound.config.SelectorGroup(
            id = 1L,
            name = "Default",
            landingProxyId = -1L,
            frontProxyId = -1L,
            landingProxy = null,
            frontProxy = null,
            members = listOf(io.nekohasekai.sagernet.outbound.config.SelectorMember(100L, memberProfile, 50, System.currentTimeMillis() / 1000, "US")),
        )
        val testStore = io.nekohasekai.sagernet.outbound.config.SelectorStore { id -> if (id == 1L) testGroup else null }
        val routingInput = io.nekohasekai.sagernet.outbound.config.RoutingInput(
            profile = io.nekohasekai.sagernet.route.RouteProfile.defaultProfile(),
            catalog = io.nekohasekai.sagernet.route.RuleSetCatalog(emptyList()),
            selectors = testStore,
        )

        // 1. fastest mode with toleranceHold = true
        val selectorFastest = io.nekohasekai.sagernet.outbound.types.AutoSelector().apply {
            name = "Auto 1"
            gids = arrayListOf(1L)
            urltestMode = "fastest"
            toleranceHold = true
            toleranceMs = 300
        }
        val providerFastest = ProfileProvider { id -> if (id == 1L) selectorFastest else if (id == 100L) memberProfile else null }

        val resFastest = ConfigGenerator(
            profiles = providerFastest,
            settings = GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
            routing = routingInput,
        ).build(1L)
        assertTrue(resFastest.error, resFastest.ok)

        val outboundsFastest = JsonInput.parseObject(resFastest.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
        val urltestFastest = outboundsFastest.firstOrNull { it.string("type") == "urltest" }
        assertNotNull(urltestFastest)
        assertEquals("fastest", urltestFastest?.string("mode"))
        assertEquals(false, urltestFastest?.bool("tolerance"))
        assertFalse("balancer object should not exist in fastest mode", urltestFastest?.contains("balancer") == true)

        // 2. balancer mode
        val selectorBalancer = io.nekohasekai.sagernet.outbound.types.AutoSelector().apply {
            name = "Auto 2"
            gids = arrayListOf(1L)
            urltestMode = "balancer"
            balancerPool = 3
            balancerPoolToleranceMs = 50
            balancerStickyHash = mutableListOf("process", "domain")
        }
        val providerBalancer = ProfileProvider { id -> if (id == 1L) selectorBalancer else if (id == 100L) memberProfile else null }
        val resBalancer = ConfigGenerator(
            profiles = providerBalancer,
            settings = GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
            routing = routingInput,
        ).build(1L)
        assertTrue(resBalancer.error, resBalancer.ok)

        val outboundsBalancer = JsonInput.parseObject(resBalancer.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
        val urltestBalancer = outboundsBalancer.firstOrNull { it.string("type") == "urltest" }
        assertNotNull(urltestBalancer)
        assertEquals("balancer", urltestBalancer?.string("mode"))
        assertFalse("tolerance should not exist in balancer mode", urltestBalancer?.contains("tolerance") == true)
        val balancerObj = urltestBalancer?.obj("balancer")
        assertNotNull(balancerObj)
        assertEquals(3, balancerObj?.int("pool"))
        assertEquals(50, balancerObj?.int("pool_tolerance"))

        // 3. failover mode
        val selectorFailover = io.nekohasekai.sagernet.outbound.types.AutoSelector().apply {
            name = "Auto 3"
            gids = arrayListOf(1L)
            urltestMode = "failover"
        }
        val providerFailover = ProfileProvider { id -> if (id == 1L) selectorFailover else if (id == 100L) memberProfile else null }
        val resFailover = ConfigGenerator(
            profiles = providerFailover,
            settings = GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
            routing = routingInput,
        ).build(1L)
        assertTrue(resFailover.error, resFailover.ok)

        val outboundsFailover = JsonInput.parseObject(resFailover.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
        val urltestFailover = outboundsFailover.firstOrNull { it.string("type") == "urltest" }
        assertNotNull(urltestFailover)
        assertEquals("failover", urltestFailover?.string("mode"))
        assertFalse("balancer object should not exist in failover mode", urltestFailover?.contains("balancer") == true)
        assertFalse("tolerance should not exist in failover mode", urltestFailover?.contains("tolerance") == true)
    }

    @Test
    fun phase1DnsGroupAndMdnsTest() {
        val profile = Vless().apply {
            server = "1.2.3.4"
            serverPort = 443
            uuid = "a7c60bce-79c0-4442-9369-7a652b36c625"
        }
        val provider = ProfileProvider { if (it == 1L) profile else null }

        // 1. dnsGroupEnable = false -> group should not be generated even with 2 addresses
        val resultOff = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(
                remoteDns = "1.1.1.1, 8.8.8.8",
                dnsGroupEnable = false,
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue(resultOff.error, resultOff.ok)
        val dnsServersOff = JsonInput.parseObject(resultOff.coreConfig).obj("dns").array("servers").filterIsInstance<JsonObject>()
        assertNull("Group should NOT be generated when dnsGroupEnable = false", dnsServersOff.firstOrNull { it.string("type") == "group" })

        // 2. dnsGroupEnable = true + 2 addresses -> group SHOULD be generated
        val resultOn = ConfigGenerator(
            profiles = provider,
            settings = GeneratorSettings(
                remoteDns = "1.1.1.1, 8.8.8.8",
                directDns = "1.1.1.1, 8.8.8.8",
                dnsGroupEnable = true,
                dnsGroupMode = "fastest",
                dnsGroupWinTtl = "5m",
                dnsMdnsEnable = true,
                dnsMdnsInterface = "wlan0",
                fakeDns = true,
                dnsUseHosts = true,
            ),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)
        assertTrue(resultOn.error, resultOn.ok)

        val jsonOn = JsonInput.parseObject(resultOn.coreConfig)
        val dnsServersOn = jsonOn.obj("dns").array("servers").filterIsInstance<JsonObject>()
        val groupServer = dnsServersOn.firstOrNull { it.string("type") == "group" && it.string("tag") == Tags.DNS_REMOTE }
        assertTrue("Remote DNS group server should exist", groupServer != null)
        assertEquals(Tags.DNS_REMOTE, groupServer?.string("tag"))
        val directGroupServer = dnsServersOn.firstOrNull { it.string("type") == "group" && it.string("tag") == Tags.DNS_DIRECT }
        assertTrue("Direct DNS group server should exist", directGroupServer != null)
        assertEquals(Tags.DNS_DIRECT, directGroupServer?.string("tag"))
        assertEquals("fastest", groupServer?.string("mode"))
        assertEquals("5m", groupServer?.string("win_ttl"))

        val memberTags = groupServer?.array("servers")?.strings().orEmpty()
        assertEquals(listOf("dns-remote-0", "dns-remote-1"), memberTags)
        assertFalse("Member tags must not contain group tag", memberTags.contains(Tags.DNS_REMOTE))

        val mdnsServer = dnsServersOn.firstOrNull { it.string("type") == "mdns" }
        assertTrue("mDNS server should exist", mdnsServer != null)
        assertEquals("wlan0", mdnsServer?.string("interface"))

        // Rule ordering check: mdns rule should be in headRules before fakeip
        val rules = jsonOn.obj("dns").array("rules").filterIsInstance<JsonObject>()
        val mdnsRuleIdx = rules.indexOfFirst { it.string("server") == "dns-mdns" }
        val fakeipRuleIdx = rules.indexOfFirst { it.string("server") == Tags.DNS_FAKE }
        val hostsRuleIdx = rules.indexOfFirst { it.string("server") == Tags.DNS_HOSTS }

        assertTrue("mdns rule must exist", mdnsRuleIdx >= 0)
        assertTrue("hosts rule must exist", hostsRuleIdx >= 0)
        assertTrue("fakeip rule must exist", fakeipRuleIdx >= 0)
        assertTrue("mdns rule must be after hosts rule", mdnsRuleIdx > hostsRuleIdx)
        assertTrue("mdns rule must be before fakeip rule", mdnsRuleIdx < fakeipRuleIdx)

        // Verify final route rule points to group tag "dns-remote" and no race rules exist
        val finalRouteRule = rules.lastOrNull { it.string("action") == "route" }
        assertEquals(Tags.DNS_REMOTE, finalRouteRule?.string("server"))
        val raceRulesExist = rules.any { rule ->
            rule.string("server").startsWith("race") || rule.keys().any { it.startsWith("race") }
        }
        assertFalse("No race rules should be generated when DNS group is active", raceRulesExist)
    }

    @Test
    fun phase1VlessEncryptionDualCoreTest() {
        val vlessEnc = Vless().apply {
            server = "1.2.3.4"
            serverPort = 443
            uuid = "a7c60bce-79c0-4442-9369-7a652b36c625"
            encryption = "mlkem768x25519plus.native.0rtt.dGVzdGtleQ"
            coreType = "auto"
        }
        // VLESS Encryption in AUTO mode resolves to SING_BOX by default
        assertEquals(CoreType.SING_BOX, vlessEnc.effectiveCore(BuildContext.DEFAULT))

        // VLESS Encryption explicitly on SING_BOX builds sing-box JSON with encryption
        vlessEnc.coreType = "sing-box"
        val sbBuild = vlessEnc.build(BuildContext.DEFAULT)
        assertTrue(sbBuild.error, sbBuild.ok)
        assertEquals("mlkem768x25519plus.native.0rtt.dGVzdGtleQ", sbBuild.json.string("encryption"))

        // VLESS Encryption explicitly on XRAY builds Xray JSON
        vlessEnc.coreType = "xray"
        val xrayBuild = vlessEnc.buildXray(BuildContext.DEFAULT)
        assertTrue(xrayBuild.error, xrayBuild.ok)
        assertEquals("vless", xrayBuild.json.string("protocol"))

        // xtls-rprx-vision-udp443 forces XRAY core
        val vlessUdp443 = Vless().apply {
            server = "1.2.3.4"; serverPort = 443; uuid = "a7c60bce-79c0-4442-9369-7a652b36c625"
            flow = "xtls-rprx-vision-udp443"
            coreType = "auto"
        }
        assertEquals(CoreType.XRAY, vlessUdp443.effectiveCore(BuildContext.DEFAULT))
    }
}
