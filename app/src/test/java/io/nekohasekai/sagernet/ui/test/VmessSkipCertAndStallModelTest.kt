package io.nekohasekai.sagernet.ui.test

import io.nekohasekai.sagernet.bg.test.TestSpec
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.outbound.types.Vmess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VmessSkipCertAndStallModelTest {

    @Test
    fun vmessV2RayNLinkHonorsSkipCertVerify() {
        val rawJson = """{"v":"2","ps":"[openproxylist.com] vmess-DE","add":"64.204.147.42","port":11371,"aid":0,"scy":"auto","net":"tcp","type":"none","tls":"tls","id":"5c040f1d-45db-43bd-8d46-e4950e433735","skip-cert-verify":true}"""
        val link = "vmess://" + Base64Strict.encode(rawJson)

        val vmess = Vmess()
        assertTrue(vmess.parseFromLink(link))
        assertTrue(vmess.tls.enabled)
        assertTrue(vmess.tls.insecure)

        val built = vmess.build(BuildContext.DEFAULT).json
        assertTrue(built.obj("tls").bool("insecure"))
    }

    @Test
    fun tlsParseFromLinkHonorsSkipCertVerifyAliases() {
        val dashed = Tls()
        assertTrue(dashed.parseFromLink("vless://uuid@1.2.3.4:443?security=tls&skip-cert-verify=true"))
        assertTrue(dashed.insecure)

        val underscored = Tls()
        assertTrue(underscored.parseFromLink("vless://uuid@1.2.3.4:443?security=tls&skip_cert_verify=1"))
        assertTrue(underscored.insecure)

        val xrayTls = io.nekohasekai.sagernet.outbound.common.XrayTls()
        assertTrue(xrayTls.parseFromLink("vless://uuid@1.2.3.4:443?security=tls&skip-cert-verify=true"))
        assertTrue(xrayTls.allowInsecure)
    }

    @Test
    fun urlTestSessionTracksStalledSeparatelyFromFailed() {
        val model = TestSessionModel(TestSpec.KIND_URL, "openproxy", groupId = 1L, testCurrent = false)
        model.onStarted(session = 1, total = 3)
        model.onUrlResult(profileId = 10L, latency = 67, error = "")
        model.onUrlResult(profileId = 20L, latency = ProxyEntity.LATENCY_STALLED, error = "")
        model.onUrlResult(profileId = 30L, latency = -1, error = "x509: bad cert")

        val state = model.snapshot()
        assertEquals(3, state.done)
        assertEquals(1, state.ok)
        assertEquals(1, state.stalled)
        assertEquals(1, state.failed)
        assertEquals(0, state.aborted)
        assertEquals(1, state.histogram.stalled)
        assertEquals(1, state.histogram.failed)
        assertEquals(listOf(30L), state.failedIds())
        assertTrue(state.rows[20L]?.stalled == true)
        assertFalse(state.rows[20L]?.failed == true)
    }
}
