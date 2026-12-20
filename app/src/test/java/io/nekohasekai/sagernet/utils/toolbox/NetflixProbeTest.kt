package io.nekohasekai.sagernet.utils.toolbox

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class NetflixProbeTest {
    private val spec = ConnectivityChecker.SERVICES.single { it.id == "netflix" }

    private fun probe(vararg codes: Int, host: String = "www.netflix.com"): ServiceProbeResult {
        val paths = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val code = codes[paths.size]
            paths.add(request.url.encodedPath)
            Response.Builder()
                .request(request.newBuilder().url("https://$host/tr-en/").build())
                .protocol(Protocol.HTTP_1_1).code(code).message("Test")
                .body("".toResponseBody())
                .apply { if (code == 302) header("Location", "intent://www.netflix.com/title/81280792") }
                .build()
        }.build()
        val result = runBlocking { ConnectivityChecker.probeNetflix(spec, client, System.nanoTime()) }
        assertEquals(listOf("/", "/login").take(codes.size), paths)
        return result
    }

    @Test fun homepageIsEnough() {
        val result = probe(200)
        assertEquals(ConnectivityStatus.AVAILABLE, result.status)
        assertEquals("TR", result.region)
    }

    @Test fun appLinksAndMissingPagesDoNotImplyBlocking() {
        assertEquals(ConnectivityStatus.AVAILABLE, probe(302, 200).status)
        assertEquals(ConnectivityStatus.ERROR, probe(302, 302).status)
        assertEquals(ConnectivityStatus.ERROR, probe(404, 404).status)
        assertEquals(ConnectivityStatus.ERROR, probe(429, 503).status)
    }

    @Test fun requireConsistentDenialsAndRejectExternalRedirects() {
        assertEquals(ConnectivityStatus.BLOCKED, probe(403, 451).status)
        assertEquals(ConnectivityStatus.AVAILABLE, probe(403, 200).status)
        assertEquals(ConnectivityStatus.ERROR, probe(503, 403).status)
        assertEquals(ConnectivityStatus.ERROR, probe(200, 200, host = "notnetflix.com").status)
    }
}
