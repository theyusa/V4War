package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.config.ConfigGenerator
import io.nekohasekai.sagernet.outbound.config.GeneratorSettings
import io.nekohasekai.sagernet.outbound.config.ProfileProvider
import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.types.Tailscale
import io.nekohasekai.sagernet.ui.profile.TailscaleSettingsActivity
import io.nekohasekai.sagernet.ui.profile.settingsActivityFor
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TailscaleTest {

    private fun locateSingBoxSchema(): File {
        val candidates = listOf(
            File("app/src/main/assets/schema/sing-box.json"),
            File("src/main/assets/schema/sing-box.json"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("sing-box.json schema not found from cwd=${File(".").absolutePath}")
    }

    private fun findTailscaleEndpointSchema(): JSONObject {
        val root = JSONObject(locateSingBoxSchema().readText())
        val endpointOneOf = root.getJSONObject("\$defs").getJSONObject("Endpoint").getJSONArray("oneOf")
        for (i in 0 until endpointOneOf.length()) {
            val candidate = endpointOneOf.getJSONObject(i)
            val props = candidate.optJSONObject("properties") ?: continue
            val typeObj = props.optJSONObject("type") ?: continue
            if (typeObj.optString("const") == "tailscale") return candidate
        }
        error("Tailscale endpoint definition not found in sing-box.json")
    }

    @Test
    fun tailscaleLinkImportsAndRoundTrips() {
        val link = "tailscale://tskey-auth-secret@phone-node?control_url=https%3A%2F%2Fhs.example.com&accept_routes=1&exit_node=exit-box&exit_node_allow_lan_access=1&ephemeral=1&listen_port=41641&udp_timeout=5m&disable_taildrop=1#OfficeTailnet"
        val imported = ProfileImport.parse(link)
        assertEquals(1, imported.outbounds.size)
        val ts = imported.outbounds.first() as? Tailscale
        assertNotNull(ts)
        assertTrue(ts!!.isEndpoint())
        assertEquals("OfficeTailnet", ts.name)
        assertEquals("tskey-auth-secret", ts.auth_key)
        assertEquals("phone-node", ts.hostname)
        assertEquals("https://hs.example.com", ts.control_url)
        assertTrue(ts.accept_routes)
        assertEquals("exit-box", ts.exit_node)
        assertTrue(ts.exit_node_allow_lan_access)
        assertTrue(ts.ephemeral)
        assertEquals(41641, ts.listen_port)
        assertEquals("5m", ts.udp_timeout)
        assertTrue(ts.disable_taildrop)

        val reExported = ts.exportToLink()
        val reParsed = Tailscale().apply { assertTrue(parseFromLink(reExported)) }
        assertEquals(ts.auth_key, reParsed.auth_key)
        assertEquals(ts.hostname, reParsed.hostname)
        assertEquals(ts.control_url, reParsed.control_url)
        assertEquals(ts.exit_node, reParsed.exit_node)
        assertEquals(ts.listen_port, reParsed.listen_port)
    }

    @Test
    fun jsonRoundTripAndBuildMatchSingBoxSchema() {
        val ts = Tailscale().apply {
            name = "MeshNode"
            auth_key = "tskey-auth-123"
            control_url = "https://controlplane.tailscale.com"
            state_directory = "ts-state"
            hostname = "v4war-android"
            ephemeral = true
            accept_routes = true
            advertise_routes = mutableListOf("10.10.0.0/16")
            advertise_tags = mutableListOf("tag:mobile")
            listen_port = 41641
            udp_timeout = "5m"
            disable_taildrop = true
        }

        val exported = ts.exportToJson()
        val fromJson = OutboundFactory.fromJson(exported) as? Tailscale
        assertNotNull(fromJson)
        assertEquals("MeshNode", fromJson!!.name)
        assertEquals("tskey-auth-123", fromJson.auth_key)
        assertEquals(listOf("10.10.0.0/16"), fromJson.advertise_routes)
        assertEquals(listOf("tag:mobile"), fromJson.advertise_tags)

        val built = fromJson.build(BuildContext.DEFAULT)
        assertTrue("Expected Tailscale build success, got: ${built.error}", built.ok)
        val jsonObj = JSONObject(built.json.toCompact())
        assertEquals("tailscale", jsonObj.getString("type"))

        val schema = findTailscaleEndpointSchema()
        val schemaProps = schema.getJSONObject("properties")
        val keys = jsonObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            assertTrue("Key '$k' missing from sing-box.json tailscale schema", schemaProps.has(k))
        }
    }

    @Test
    fun validationRejectsConflictingExitAndBadRoutesOrControlUrl() {
        val bad = Tailscale().apply {
            control_url = "ftp://bad.example.com"
            exit_node = "exit-1"
            advertise_exit_node = true
            advertise_routes = mutableListOf("0.0.0.0/0", "not-a-cidr")
            udp_timeout = "invalid-dur"
        }
        val issues = ArrayList<Issue>()
        bad.validate(issues, BuildContext.DEFAULT)
        val errors = issues.filter { it.severity == Severity.Error }
        assertTrue(errors.any { it.field == "control_url" })
        assertTrue(errors.any { it.field == "exit_node" })
        assertTrue(errors.any { it.field == "advertise_routes" && it.value == "0.0.0.0/0" })
        assertTrue(errors.any { it.field == "advertise_routes" && it.value == "not-a-cidr" })
        assertTrue(errors.any { it.field == "udp_timeout" })
    }

    @Test
    fun configGeneratorPlacesTailscaleInEndpointsNotOutbounds() {
        val ts = Tailscale().apply {
            name = "MyTailnet"
            auth_key = "tskey-auth-xyz"
            hostname = "v4war-node"
            accept_routes = true
        }
        val generated = ConfigGenerator(
            profiles = ProfileProvider { id -> if (id == 1L) ts else null },
            settings = GeneratorSettings(),
            buildContext = BuildContext.DEFAULT,
        ).build(1L)

        assertTrue("Expected ConfigGenerator success, got: ${generated.error}", generated.ok)
        val root = JSONObject(generated.coreConfig)
        val endpoints: JSONArray = root.getJSONArray("endpoints")
        val proxyEndpoint = (0 until endpoints.length())
            .map { endpoints.getJSONObject(it) }
            .firstOrNull { it.optString("tag") == "proxy" }
        assertNotNull("Expected 'proxy' tag in top-level endpoints", proxyEndpoint)
        assertEquals("tailscale", proxyEndpoint!!.getString("type"))
        assertEquals("tskey-auth-xyz", proxyEndpoint.getString("auth_key"))

        val outbounds = root.getJSONArray("outbounds")
        val outboundTypes = (0 until outbounds.length()).map { outbounds.getJSONObject(it).optString("type") }
        assertFalse(outboundTypes.contains("tailscale"))

        assertEquals(TailscaleSettingsActivity::class.java, settingsActivityFor("tailscale"))
    }
}
