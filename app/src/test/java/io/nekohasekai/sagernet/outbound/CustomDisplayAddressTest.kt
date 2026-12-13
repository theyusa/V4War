package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.types.Custom
import org.junit.Assert.assertEquals
import org.junit.Test

class CustomDisplayAddressTest {

    @Test
    fun xrayFullConfigDisplaysFirstProxyOutboundAddressAndPort() {
        val custom = Custom().apply {
            name = "My Xray Full"
            subtype = Custom.CUSTOM_XRAY_FULL_CONFIG
            config = """
                {
                  "outbounds": [
                    { "tag": "direct", "protocol": "freedom" },
                    { "tag": "block", "protocol": "blackhole" },
                    {
                      "tag": "proxy",
                      "protocol": "vless",
                      "settings": {
                        "vnext": [
                          { "address": "185.157.217.124", "port": 443, "users": [{ "id": "11111111-1111-1111-1111-111111111111" }] }
                        ]
                      }
                    }
                  ]
                }
            """.trimIndent()
        }

        assertEquals("185.157.217.124", custom.getAddress())
        assertEquals("185.157.217.124:443", custom.displayAddress())
    }

    @Test
    fun xrayFullConfigSupportsServersArrayAndInlinePeer() {
        val trojan = Custom().apply {
            name = "Xray Trojan"
            subtype = Custom.CUSTOM_XRAY_FULL_CONFIG
            config = """
                {
                  "outbounds": [
                    {
                      "tag": "proxy",
                      "protocol": "trojan",
                      "settings": {
                        "servers": [
                          { "address": "edge.example.com", "port": 8443, "password": "secret" }
                        ]
                      }
                    }
                  ]
                }
            """.trimIndent()
        }
        assertEquals("edge.example.com", trojan.getAddress())
        assertEquals("edge.example.com:8443", trojan.displayAddress())

        val inlineVless = Custom().apply {
            name = "Xray Inline"
            subtype = Custom.CUSTOM_XRAY_FULL_CONFIG
            config = """
                {
                  "outbounds": [
                    {
                      "tag": "proxy",
                      "protocol": "vless",
                      "settings": {
                        "address": "2001:db8::1",
                        "port": 443
                      }
                    }
                  ]
                }
            """.trimIndent()
        }
        assertEquals("2001:db8::1", inlineVless.getAddress())
        assertEquals("[2001:db8::1]:443", inlineVless.displayAddress())
    }

    @Test
    fun singBoxFullConfigDisplaysEgressAddressAndPort() {
        val singBoxFull = Custom().apply {
            name = "Sing-box Full"
            subtype = Custom.CUSTOM_FULL_CONFIG
            config = """
                {
                  "outbounds": [
                    { "type": "direct", "tag": "direct" },
                    { "type": "trojan", "tag": "proxy", "server": "203.0.113.10", "server_port": 443 }
                  ],
                  "route": { "final": "proxy" }
                }
            """.trimIndent()
        }
        assertEquals("203.0.113.10", singBoxFull.getAddress())
        assertEquals("203.0.113.10:443", singBoxFull.displayAddress())
    }
}
