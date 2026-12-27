package io.nekohasekai.sagernet.bg

import android.net.Network
import android.os.SystemClock
import io.nekohasekai.sagernet.diagnostics.DiagnosticDnsTransport
import io.nekohasekai.sagernet.diagnostics.DiagnosticDnsTransportVerdict
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeResult
import io.nekohasekai.sagernet.diagnostics.DiagnosticStatus
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** A fixed public DNS endpoint, explicitly bound to the app's already verified VPN network. */
internal object DiagnosticDnsTransportProbe {
    private const val HOST = "dns.google"
    private const val TIMEOUT_MS = 5_000
    private const val DEADLINE_MS = 8_000L
    private const val DNS_MEDIA = "application/dns-message"
    private val address = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))

    fun run(network: Network, transport: DiagnosticDnsTransport, shouldStop: () -> Boolean): DiagnosticProbeResult {
        val query = DiagnosticDnsTransportVerdict.query()
        val deadline = SystemClock.elapsedRealtime() + DEADLINE_MS
        val attempted = AtomicBoolean(false)
        val stopped = AtomicBoolean(false)
        val timeout = AtomicBoolean(false)
        fun result(status: DiagnosticStatus, message: String) = DiagnosticProbeResult(status, "${transport.label}: $message", attempted.get())
        if (shouldStop()) return result(DiagnosticStatus.CANCELLED, "Cancelled before start")
        fun <T> bounded(close: () -> Unit, operation: () -> T): T {
            val watchdog = Executors.newSingleThreadScheduledExecutor()
            val task = watchdog.scheduleAtFixedRate({
                if (shouldStop()) { stopped.set(true); runCatching(close) }
                else if (SystemClock.elapsedRealtime() >= deadline) { timeout.set(true); runCatching(close) }
            }, 0, 100, TimeUnit.MILLISECONDS)
            return try {
                if (shouldStop()) { stopped.set(true); error("Cancelled") }
                if (SystemClock.elapsedRealtime() >= deadline) { timeout.set(true); error("Deadline expired") }
                operation()
            } finally { task.cancel(false); watchdog.shutdownNow(); runCatching(close) }
        }
        val verdict = try {
            val response = when (transport) {
                DiagnosticDnsTransport.UDP -> DatagramSocket().use { socket ->
                    network.bindSocket(socket)
                    socket.soTimeout = TIMEOUT_MS
                    socket.connect(InetSocketAddress(address, 53))
                    bounded({ socket.close() }) {
                        attempted.set(true)
                        socket.send(DatagramPacket(query, query.size))
                        val buffer = ByteArray(DiagnosticDnsTransportVerdict.MAX_PACKET + 1)
                        val received = DatagramPacket(buffer, buffer.size)
                        socket.receive(received)
                        buffer.copyOf(received.length)
                    }
                }
                DiagnosticDnsTransport.TCP, DiagnosticDnsTransport.DOT -> network.socketFactory.createSocket().use { socket ->
                    val port = if (transport == DiagnosticDnsTransport.DOT) 853 else 53
                    bounded({ socket.close() }) {
                        attempted.set(true)
                        socket.connect(InetSocketAddress(address, port), TIMEOUT_MS)
                        socket.soTimeout = TIMEOUT_MS
                        if (transport == DiagnosticDnsTransport.DOT) {
                            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                            (factory.createSocket(socket, HOST, port, true) as SSLSocket).use { tls ->
                                tls.soTimeout = TIMEOUT_MS
                                tls.sslParameters = tls.sslParameters.apply { serverNames = listOf(SNIHostName(HOST)); endpointIdentificationAlgorithm = "HTTPS" }
                                tls.startHandshake()
                                exchange(tls.getInputStream(), DataOutputStream(tls.getOutputStream()), query)
                            }
                        } else exchange(socket.getInputStream(), DataOutputStream(socket.getOutputStream()), query)
                    }
                }
                DiagnosticDnsTransport.DOH -> {
                    val client = OkHttpClient.Builder().socketFactory(network.socketFactory).proxy(Proxy.NO_PROXY)
                        .dns(Dns { name -> if (name == HOST) listOf(address) else throw UnknownHostException() })
                        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                        .callTimeout(DEADLINE_MS, TimeUnit.MILLISECONDS).build()
                    try {
                        val request = Request.Builder().url("https://$HOST/dns-query")
                            .header("Accept", DNS_MEDIA).post(query.toRequestBody(DNS_MEDIA.toMediaType())).build()
                        val call = client.newCall(request)
                        bounded({ call.cancel() }) {
                            attempted.set(true)
                            call.execute().use { response ->
                                val body = response.body ?: error("Missing DNS response")
                                require(response.code == 200 && body.contentType()?.toString()?.substringBefore(';') == DNS_MEDIA)
                                readBounded(body.byteStream())
                            }
                        }
                    } finally { client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
                }
            }
            DiagnosticDnsTransportVerdict.response(transport, query, response)
        } catch (_: SocketTimeoutException) { result(DiagnosticStatus.TIMEOUT, "Request timed out") }
        catch (_: Exception) { result(DiagnosticStatus.INCONCLUSIVE, "DNS transport or TLS verification unavailable") }
        return when {
            stopped.get() || shouldStop() -> result(DiagnosticStatus.CANCELLED, "Request cancelled")
            (timeout.get() || SystemClock.elapsedRealtime() >= deadline) -> result(DiagnosticStatus.TIMEOUT, "Request deadline expired")
            else -> verdict
        }
    }

    private fun exchange(input: InputStream, output: DataOutputStream, query: ByteArray): ByteArray {
        output.writeShort(query.size); output.write(query); output.flush()
        val stream = DataInputStream(input)
        val size = stream.readUnsignedShort()
        require(size in 12..DiagnosticDnsTransportVerdict.MAX_PACKET)
        return ByteArray(size).also { stream.readFully(it) }
    }

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= DiagnosticDnsTransportVerdict.MAX_PACKET)
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }
}
