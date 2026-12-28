package io.nekohasekai.sagernet.utils.toolbox

import io.nekohasekai.sagernet.bg.test.ServiceWebChecks
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

class ServiceWebChecksTest {
    @Test fun informationalResponseIsNotTheVerdict() {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val writer = thread(isDaemon = true) {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) Unit
                    socket.getOutputStream().write(
                        ("HTTP/1.1 103 Early Hints\r\n\r\n" +
                            "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray()
                    )
                }
            }
            val service = ConnectivityChecker.SERVICES.single { it.id == "twitch" }
                .copy(url = "http://127.0.0.1:" + server.localPort)
            val result = runBlocking { ConnectivityChecker.probeHttpGet(service, OkHttpClient(), System.nanoTime()) }
            writer.join(2000)
            assertEquals(ConnectivityStatus.AVAILABLE, result.status)
            assertEquals("HTTP 200", result.detail)
        }
    }

    @Test fun bothCatalogsUseTheSameUrlsAndRedditPolicy() {
        val document = ServiceWebChecks.document(JsonInput.parseObject("""{"version":1,"revision":1}"""))
        val checks = JsonInput.parseObject(document).array("checks").filterIsInstance<JsonObject>()
        assertEquals(ConnectivityChecker.SERVICES.size, checks.size)
        for (service in ConnectivityChecker.SERVICES) {
            val check = checks.single { it.string("id") == service.profileId }
            assertEquals(service.url, (check.array("requests")[0] as JsonObject).string("url"))
        }
        val reddit = ConnectivityChecker.SERVICES.single { it.id == "reddit" }
        assertEquals(ConnectivityStatus.PARTIAL, ConnectivityChecker.httpStatus(reddit, 403))
        assertEquals(ConnectivityStatus.BLOCKED, ConnectivityChecker.httpStatus(reddit, 451))
        val rules = checks.single { it.string("id") == "reddit" }.array("rules")
        assertTrue(rules.filterIsInstance<JsonObject>().any {
            it.string("result") == "partial" && it.string("note") == "HTTP 403"
        })
    }
}
