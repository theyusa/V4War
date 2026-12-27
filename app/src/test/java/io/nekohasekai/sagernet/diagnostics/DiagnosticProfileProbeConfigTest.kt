package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratedConfig
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.PortLease
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.config.TestCandidate
import io.nekohasekai.sagernet.outbound.types.Direct
import io.nekohasekai.sagernet.outbound.types.Vless
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticProfileProbeConfigTest {
    private val profileId = 71L
    private val settings = GeneratorSettings(directDns = "localhost", remoteDns = "localhost")
    private fun buildXray(ports: PortLease): GeneratedConfig {
        val outbound = Vless().apply {
            assertTrue(parseFromLink("vless://11111111-1111-1111-1111-111111111111@203.0.113.5:8443?type=kcp&mtu=1280&tti=20#diagnostic"))
        }
        return ConfigGenerator(ProfileProvider { id -> outbound.takeIf { id == profileId } }, settings)
            .buildTest(listOf(TestCandidate(profileId)), ports).also { assertTrue(it.ok); assertTrue(it.needXray) }
    }

    @Test fun ordinarySingBoxProbeRemainsSupported() = PortLease().use { ports ->
        val generated = ConfigGenerator(ProfileProvider { id -> Direct().takeIf { id == profileId } }, settings)
            .buildTest(listOf(TestCandidate(profileId)), ports)
        val prepared = requireNotNull(DiagnosticProfileProbeConfig.prepare(generated, profileId, ports.ports.toSet()))
        assertNull(prepared.xray)
        assertEquals(generated.outboundTags.single(), prepared.tag)
        assertFalse(JSONObject(prepared.core).has("experimental"))
    }

    @Test fun productionXrayBridgeIsAcceptedOnlyForOwnedPorts() = PortLease().use { ports ->
        val generated = buildXray(ports)
        val prepared = requireNotNull(DiagnosticProfileProbeConfig.prepare(generated, profileId, ports.ports.toSet()))
        val xray = JSONObject(requireNotNull(prepared.xray))
        val inbound = xray.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("127.0.0.1", inbound.getString("listen"))
        assertTrue(inbound.getInt("port") in ports.ports)
        assertEquals("password", inbound.getJSONObject("settings").getString("auth"))
        assertEquals("none", xray.getJSONObject("log").getString("loglevel"))
        assertNull(DiagnosticProfileProbeConfig.prepare(generated, profileId, emptySet()))
        assertNull(DiagnosticProfileProbeConfig.prepare(generated, profileId + 1, ports.ports.toSet()))
    }

    @Test fun rejectsUntrustedListenerAndOpaqueRuntimeConfiguration() = PortLease().use { ports ->
        val generated = buildXray(ports)
        fun copy(xray: JSONObject, full: List<String> = emptyList()) = GeneratedConfig(
            generated.coreConfig, xray.toString(), true, generated.xrayDnsStrategy, full,
            generated.outboundTags, generated.tagToProfileId, emptyMap(), emptyMap(), null, null,
        )
        fun config() = JSONObject(requireNotNull(generated.xrayConfig))
        fun rejected(xray: JSONObject) = assertNull(DiagnosticProfileProbeConfig.prepare(copy(xray), profileId, ports.ports.toSet()))
        rejected(config().apply { getJSONArray("inbounds").getJSONObject(0).put("listen", "0.0.0.0") })
        rejected(config().apply { getJSONArray("inbounds").getJSONObject(0).getJSONObject("settings").put("auth", "noauth") })
        rejected(config().apply { getJSONArray("inbounds").getJSONObject(0).getJSONObject("settings").getJSONArray("accounts").getJSONObject(0).put("pass", "weak") })
        rejected(config().apply { put("api", JSONObject()) })
        assertNull(DiagnosticProfileProbeConfig.prepare(copy(config(), listOf("{}")), profileId, ports.ports.toSet()))
        assertTrue(DiagnosticProfileProbeConfig.supportedGeoAssets(setOf("geoip.dat", "geosite.dat")))
        assertFalse(DiagnosticProfileProbeConfig.supportedGeoAssets(setOf("../other.dat")))
    }
}
