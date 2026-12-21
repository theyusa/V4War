package io.nekohasekai.sagernet.utils.toolbox

import io.nekohasekai.sagernet.byedpi.TargetSet
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscordProbeTest {
    private val spec = ConnectivityChecker.SERVICES.single { it.id == "discord" }

    private fun probe(code: Int, finalUrl: String = spec.url): ConnectivityStatus {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request().newBuilder().url(finalUrl).build())
                .protocol(Protocol.HTTP_1_1).code(code).message("Test")
                .body("<html>Discord</html>".toResponseBody()).build()
        }.build()
        return runBlocking { ConnectivityChecker.probeHttpGet(spec, client, System.nanoTime()).status }
    }

    @Test fun accessAndStrategiesUseTheSameWebsite() {
        assertEquals(ServiceProbeSpec.ProbeKind.HTTP_GET, spec.probeType)
        assertEquals("https://discord.com/", spec.url)
        assertTrue(spec.url in TargetSet.general.optional)
        assertEquals(ConnectivityStatus.AVAILABLE, probe(200))
    }

    @Test fun blockedOrRedirectedPagesAreNotSuccesses() {
        assertEquals(ConnectivityStatus.BLOCKED, probe(451))
        assertEquals(ConnectivityStatus.PARTIAL, probe(302))
        assertEquals(ConnectivityStatus.PARTIAL, probe(200, "https://example.org/block"))
    }
}
