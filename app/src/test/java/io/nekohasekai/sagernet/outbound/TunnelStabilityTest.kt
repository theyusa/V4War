package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.common.Transport
import io.nekohasekai.sagernet.outbound.types.ByeDpi
import io.nekohasekai.sagernet.outbound.types.Trojan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TunnelStabilityTest {

    @Test
    fun grpcAndHttpTransportsEnableDefaultKeepaliveWhenUnset() {
        val grpc = Transport().apply {
            type = "grpc"
            service_name = "gun"
        }
        val builtGrpc = grpc.build(BuildContext.DEFAULT)
        assertEquals("15s", builtGrpc.string("idle_timeout"))
        assertEquals("10s", builtGrpc.string("ping_timeout"))

        val http = Transport().apply {
            type = "http"
            path = "/h2"
        }
        val builtHttp = http.build(BuildContext.DEFAULT)
        assertEquals("15s", builtHttp.string("idle_timeout"))
        assertEquals("10s", builtHttp.string("ping_timeout"))

        // Explicit profile values and BuildContext.h2IdleTimeout must still win.
        val customCtx = BuildContext(h2IdleTimeout = "25s")
        assertEquals("25s", grpc.build(customCtx).string("idle_timeout"))

        grpc.idle_timeout = "40s"
        grpc.ping_timeout = "20s"
        val explicit = grpc.build(customCtx)
        assertEquals("40s", explicit.string("idle_timeout"))
        assertEquals("20s", explicit.string("ping_timeout"))
    }

    @Test
    fun xrayGrpcEnablesDefaultHealthCheckKeepalive() {
        val trojan = Trojan().apply {
            server = "example.com"
            serverPort = 443
            password = "secret"
            transport.type = "grpc"
            transport.service_name = "gun"
            tls.enabled = true
        }
        val built = trojan.buildXray(BuildContext(defaultCore = "xray")).json
        val grpcSettings = built.obj("streamSettings").obj("grpcSettings")
        assertEquals(15, grpcSettings.int("idle_timeout"))
        assertEquals(10, grpcSettings.int("health_check_timeout"))
    }

    @Test
    fun byeDpiDefaultsToPreferIpv4WhenDomainStrategyUnset() {
        val byedpi = ByeDpi().apply { args = "-o 1 -r 1+s" }
        val built = byedpi.build(BuildContext.DEFAULT).json
        assertFalse(built.contains("domain_strategy"))
        assertEquals("prefer_ipv4", built.obj("domain_resolver").string("strategy"))
        val ipv4Only = byedpi.build(BuildContext(directDnsDisableIpv6 = true)).json
        assertEquals("ipv4_only", ipv4Only.obj("domain_resolver").string("strategy"))

        val explicitCtx = BuildContext(defaultDomainStrategy = "prefer_ipv6")
        assertFalse(byedpi.build(explicitCtx).json.contains("domain_strategy"))
    }
}
