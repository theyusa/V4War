package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.group.SubscriptionNameFilter
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.OutboundFactory
import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ByeDpiTest {

    @Test
    fun linkParseExportJsonAndConfigGeneratorRoundTrip() {
        val link = "byedpi://?args=--split%201%2Bs%20--fake%20-1%20--ttl%203&tcp_fast_open=true&tcp_multi_path=true&udp_fragment=true&disable_tcp_keep_alive=true&tcp_keep_alive=5m&tcp_keep_alive_interval=30s#DPI%20Bypass"
        val parsed = OutboundFactory.parseLink(link) as? ByeDpi
        assertNotNull(parsed)
        parsed!!
        assertEquals("DPI Bypass", parsed.name)
        assertEquals("--split 1+s --fake -1 --ttl 3", parsed.args)
        assertFalse(parsed.hasServerEndpoint())
        assertEquals("ByeDPI", parsed.displayType())
        assertTrue(parsed.dial.tcp_fast_open)
        assertTrue(parsed.dial.tcp_multi_path)
        assertTrue(parsed.dial.udp_fragment)
        assertTrue(parsed.dial.disable_tcp_keep_alive)
        assertEquals("5m", parsed.dial.tcp_keep_alive)
        assertEquals("30s", parsed.dial.tcp_keep_alive_interval)

        val reparsed = OutboundFactory.parseLink(parsed.exportToLink()) as? ByeDpi
        assertNotNull(reparsed)
        assertEquals(parsed.args, reparsed!!.args)
        assertTrue(reparsed.dial.disable_tcp_keep_alive)
        assertEquals("5m", reparsed.dial.tcp_keep_alive)
        assertEquals("30s", reparsed.dial.tcp_keep_alive_interval)

        val built = parsed.buildChecked(BuildContext.DEFAULT)
        assertTrue(built.error, built.ok)
        assertEquals("byedpi", built.json.string("type"))
        assertEquals("--split 1+s --fake -1 --ttl 3", built.json.string("args"))
        assertTrue(built.json.bool("tcp_fast_open"))
        assertTrue(built.json.bool("tcp_multi_path"))
        assertTrue(built.json.bool("udp_fragment"))
        assertTrue(built.json.bool("disable_tcp_keep_alive"))
        assertEquals("5m", built.json.string("tcp_keep_alive"))
        assertEquals("30s", built.json.string("tcp_keep_alive_interval"))

        val fromJson = OutboundFactory.fromJson(parsed.exportToJson()) as? ByeDpi
        assertNotNull(fromJson)
        assertEquals(parsed.args, fromJson!!.args)
        assertEquals("30s", fromJson.dial.tcp_keep_alive_interval)

        val cfgResult = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 9L) parsed else null },
            settings = GeneratorSettings(vpnMode = false),
            buildContext = BuildContext.DEFAULT,
        ).build(9L)
        assertTrue(cfgResult.error, cfgResult.ok)
        val coreJson = JsonInput.parseObject(cfgResult.coreConfig)
        val outbounds = coreJson.array("outbounds").filterIsInstance<JsonObject>()
        val proxyOut = outbounds.firstOrNull { it.string("tag") == "proxy" }
        assertNotNull(proxyOut)
        assertEquals("byedpi", proxyOut!!.string("type"))
        assertEquals("--split 1+s --fake -1 --ttl 3", proxyOut.string("args"))
        assertEquals("5m", proxyOut.string("tcp_keep_alive"))
    }

    @Test
    fun validationRejectsListenerFlagsBrokenQuotesAndInvalidKeepAliveDurations() {
        val badListener = ByeDpi().apply { args = "--port 1080 --split 1+s" }
        val listenerIssues = ArrayList<Issue>()
        badListener.validate(listenerIssues, BuildContext.DEFAULT)
        assertTrue(listenerIssues.any { it.severity == Severity.Error && it.field == "args" })

        val badQuotes = ByeDpi().apply { args = "--fake-sni \"unclosed" }
        val quoteIssues = ArrayList<Issue>()
        badQuotes.validate(quoteIssues, BuildContext.DEFAULT)
        assertTrue(quoteIssues.any { it.severity == Severity.Error && it.field == "args" })

        val badDuration = ByeDpi().apply {
            args = "--split 1+s"
            dial.tcp_keep_alive = "invalid_dur"
        }
        val durIssues = ArrayList<Issue>()
        badDuration.validate(durIssues, BuildContext.DEFAULT)
        assertTrue(durIssues.any { it.severity == Severity.Error && it.field == "tcp_keep_alive" })

        val good = ByeDpi().apply {
            args = "--auto t,r --split 1+s --fake -1 --ttl 3"
            dial.tcp_keep_alive = "5m"
            dial.tcp_keep_alive_interval = "30s"
        }
        val goodIssues = ArrayList<Issue>()
        good.validate(goodIssues, BuildContext.DEFAULT)
        assertTrue(goodIssues.none { it.severity == Severity.Error })

        assertTrue(SubscriptionNameFilter.PROTOCOLS.any { it.id == "byedpi" })
    }

    @Test
    fun byedpiWorksAsGroupFrontProxyLandingProxyAndInChainsAcrossSingBoxAndXray() {
        val byedpi = ByeDpi().apply {
            name = "ByeDPI-Entry"
            args = "--split 1+s --fake -1 --ttl 3"
        }
        val upstreamSocks = Socks().apply {
            name = "UpstreamSocks"
            server = "upstream.example.com"
            serverPort = 1080
        }
        val xrayVless = Vless().apply {
            name = "XrayXhttp"
            server = "cdn.example.com"
            serverPort = 443
            uuid = "11111111-1111-1111-1111-111111111111"
            transport.type = "xhttp"
            transport.host = "cdn.example.com"
            transport.path = "/xh"
            coreType = "xray"
        }
        val chainEntry = Chain().apply {
            name = "ChainWithByeDpiFront"
            // Chain.list is entry-first; unwrapChain puts exit first: index 0 (byedpi) enters, index 1 (socks) exits
            list = arrayListOf(1L, 2L)
        }
        val chainExit = Chain().apply {
            name = "ChainWithByeDpiLanding"
            // index 0 (socks) enters, index 1 (byedpi) exits
            list = arrayListOf(2L, 1L)
        }

        val provider = object : ProfileProvider {
            override fun get(id: Long): Outbound? = when (id) {
                1L -> byedpi
                2L -> upstreamSocks
                3L -> xrayVless
                4L -> chainEntry
                5L -> chainExit
                else -> null
            }
        }

        // 1. Group Front Proxy: upstreamSocks -> detour into ByeDPI (with domain_resolver to avoid DNS loops)
        val asFront = ConfigGenerator(provider, GeneratorSettings(vpnMode = false), BuildContext.DEFAULT)
            .build(profileId = 2L, landingProxyId = -1L, frontProxyId = 1L)
        assertTrue(asFront.error, asFront.ok)
        val frontOutbounds = JsonInput.parseObject(asFront.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
        val frontProxy = frontOutbounds.firstOrNull { it.string("tag") == "proxy" }
        val frontHop1 = frontOutbounds.firstOrNull { it.string("tag") == "config-1" }
        assertNotNull(frontProxy)
        assertNotNull(frontHop1)
        assertEquals("socks", frontProxy!!.string("type"))
        assertEquals("config-1", frontProxy.string("detour"))
        assertTrue("domain_resolver must be attached when detouring via byedpi", frontProxy.contains("domain_resolver"))
        assertEquals("byedpi", frontHop1!!.string("type"))
        assertEquals("--split 1+s --fake -1 --ttl 3", frontHop1.string("args"))

        // 2. Group Landing Proxy: ByeDPI -> detour into upstreamSocks
        val asLanding = ConfigGenerator(provider, GeneratorSettings(vpnMode = false), BuildContext.DEFAULT)
            .build(profileId = 2L, landingProxyId = 1L, frontProxyId = -1L)
        assertTrue(asLanding.error, asLanding.ok)
        val landingOutbounds = JsonInput.parseObject(asLanding.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
        val landingExit = landingOutbounds.firstOrNull { it.string("tag") == "proxy" }
        val landingEntry = landingOutbounds.firstOrNull { it.string("tag") == "config-1" }
        assertEquals("byedpi", landingExit?.string("type"))
        assertEquals("config-1", landingExit?.string("detour"))
        assertEquals("socks", landingEntry?.string("type"))

        // 3. Multi-hop Chains (both entry and exit positions)
        val chain1Res = ConfigGenerator(provider, GeneratorSettings(vpnMode = false), BuildContext.DEFAULT).build(4L)
        assertTrue(chain1Res.error, chain1Res.ok)
        val chain1Outs = JsonInput.parseObject(chain1Res.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
        assertEquals("socks", chain1Outs.firstOrNull { it.string("tag") == "proxy" }?.string("type"))
        assertEquals("byedpi", chain1Outs.firstOrNull { it.string("tag") == "config-1" }?.string("type"))

        val chain2Res = ConfigGenerator(provider, GeneratorSettings(vpnMode = false), BuildContext.DEFAULT).build(5L)
        assertTrue(chain2Res.error, chain2Res.ok)
        val chain2Outs = JsonInput.parseObject(chain2Res.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
        assertEquals("byedpi", chain2Outs.firstOrNull { it.string("tag") == "proxy" }?.string("type"))
        assertEquals("socks", chain2Outs.firstOrNull { it.string("tag") == "config-1" }?.string("type"))

        // 4. Xray VLESS profile with ByeDPI as Front Proxy bridges xray -> sing-box -> byedpi
        val xrayFrontRes = ConfigGenerator(provider, GeneratorSettings(vpnMode = false), BuildContext.DEFAULT)
            .build(profileId = 3L, landingProxyId = -1L, frontProxyId = 1L)
        assertTrue(xrayFrontRes.error, xrayFrontRes.ok)
        assertTrue(xrayFrontRes.needXray)
        assertNotNull(xrayFrontRes.xrayConfig)
        val xrayJson = JsonInput.parseObject(xrayFrontRes.xrayConfig!!)
        assertTrue(xrayJson.array("outbounds").filterIsInstance<JsonObject>().any { it.string("protocol") == "socks" })
        val xrayFrontOuts = JsonInput.parseObject(xrayFrontRes.coreConfig).array("outbounds").filterIsInstance<JsonObject>()
        assertTrue(xrayFrontOuts.any { it.string("type") == "byedpi" })
    }
}
