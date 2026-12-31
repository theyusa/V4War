package io.nekohasekai.sagernet.adblock

import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

class FilterUpdateTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `conditional request returns 304 once with valid cache and retries without validators if missing`() {
        val requests = AtomicInteger()
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 5000
        val failure = AtomicReference<Throwable?>()
        val serverThread = thread(isDaemon = true) {
            try {
                repeat(3) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val reader = socket.getInputStream().bufferedReader()
                        reader.readLine()
                        val headers = generateSequence { reader.readLine()?.takeUnless { it.isEmpty() } }.toList()
                        requests.incrementAndGet()
                        val cached = headers.any { it.equals("If-None-Match: \"v1\"", ignoreCase = true) }
                        val body = if (cached) "" else "ads.example.org\n"
                        val status = if (cached) "304 Not Modified" else "200 OK"
                        val response = "HTTP/1.1 $status\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
                        socket.getOutputStream().write(response.toByteArray())
                    }
                }
            } catch (error: Throwable) {
                failure.set(error)
            }
        }
        try {
            val request = FilterListUpdater.conditionalRequest(
                "http://127.0.0.1:${server.localPort}/filter", "test",
                JSONObject().put("etag", "\"v1\"").put("lastModified", "Thu, 01 Jan 1970 00:00:00 GMT"),
            )
            assertEquals("Thu, 01 Jan 1970 00:00:00 GMT", request.header("If-Modified-Since"))
            val client = OkHttpClient()
            FilterListUpdater.validateResponse(request, { true }) { client.newCall(it).execute() }.use {
                assertEquals(304, it.code)
            }
            assertEquals(1, requests.get())
            FilterListUpdater.validateResponse(request, { false }) { client.newCall(it).execute() }.use {
                assertEquals(200, it.code)
            }
            assertEquals(3, requests.get())
        } finally {
            server.close()
            serverThread.join(5000)
            failure.get()?.let { throw AssertionError(it) }
        }
    }

    @Test
    fun `cache validates source URL and body digest`() {
        val raw = "ads.example.org\n"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val url = "https://example.org/filters"
        val metadata = JSONObject().put("url", url).put("sha256", digest).put("etag", "v1")
        val file = temp.newFile()
        file.writeText("# V4War filter cache 2 $metadata\n$raw")
        assertNotNull(FilterListUpdater.cacheMetadata(file, url))
        assertNull(FilterListUpdater.cacheMetadata(file, "https://example.net/filters"))
        file.appendText("changed.example.org\n")
        assertNull(FilterListUpdater.cacheMetadata(file, url))
    }

    @Test(expected = IOException::class)
    fun `oversized individual filter line is rejected`() {
        val file = temp.newFile().apply { writeText("x".repeat(65_537)) }
        FilterListUpdater.parseDownload(file)
    }
}
