package io.nekohasekai.sagernet.outbound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P1ProtocolBoundaryTest {

    @Test
    fun nativeProtocolsAreNotInPluginRequiredSchemes() {
        val nativeSchemes = listOf(
            "http", "https",
            "hysteria", "hysteria2", "hy2",
            "tuic",
            "shadowtls",
            "anytls",
            "ssh",
            "wg", "wireguard", "awg",
        )
        for (scheme in nativeSchemes) {
            assertFalse(
                "Native protocol scheme '$scheme' must not be listed in PLUGIN_REQUIRED_SCHEMES",
                scheme in OutboundFactory.PLUGIN_REQUIRED_SCHEMES,
            )
        }
    }

    @Test
    fun externalPluginProtocolsIncludingMasqueAreInPluginRequiredSchemes() {
        assertEquals("MASQUE", OutboundFactory.PLUGIN_REQUIRED_SCHEMES["masque"])
        val pluginSchemes = listOf(
            "naive+https", "naive+quic",
            "juicity", "tt",
            "mieru", "mierus",
            "snell", "masque",
            "dnst", "masterdns", "stormdns",
        )
        for (scheme in pluginSchemes) {
            assertTrue(
                "External plugin scheme '$scheme' must be listed in PLUGIN_REQUIRED_SCHEMES",
                scheme in OutboundFactory.PLUGIN_REQUIRED_SCHEMES,
            )
        }
    }
}
