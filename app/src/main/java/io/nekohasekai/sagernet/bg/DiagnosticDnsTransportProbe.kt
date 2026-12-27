package io.nekohasekai.sagernet.bg

import android.net.Network
import android.os.SystemClock
import io.nekohasekai.sagernet.diagnostics.DiagnosticDnsTransport
import io.nekohasekai.sagernet.diagnostics.DiagnosticDnsTransportVerdict
import io.nekohasekai.sagernet.diagnostics.DiagnosticProbeResult
import io.nekohasekai.sagernet.diagnostics.DiagnosticStatus
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ConnectException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLProtocolException
import java.net.SocketException
import javax.net.ssl.SSLPeerUnverifiedException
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
        var stage = "SOCKET_CREATION"
        fun result(status: DiagnosticStatus, message: String) = DiagnosticProbeResult(status, "${transport.label}: $message", attempted.get())
        fun failure(code: String, status: DiagnosticStatus = DiagnosticStatus.INCONCLUSIVE) =
            result(status, "$code (stage=$stage)")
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
                    stage = "VPN_BIND"
                    network.bindSocket(socket)
                    socket.soTimeout = TIMEOUT_MS
                    stage = "UDP_CONNECT"
                    socket.connect(InetSocketAddress(address, 53))
                    bounded({ socket.close() }) {
                        attempted.set(true)
                        stage = "DNS_SEND"
                        socket.send(DatagramPacket(query, query.size))
                        val buffer = ByteArray(DiagnosticDnsTransportVerdict.MAX_PACKET + 1)
                        val received = DatagramPacket(buffer, buffer.size)
                        stage = "DNS_RECEIVE"
                        socket.receive(received)
                        buffer.copyOf(received.length)
                    }
                }
                DiagnosticDnsTransport.TCP, DiagnosticDnsTransport.DOT -> network.socketFactory.createSocket().use { socket ->
                    val port = if (transport == DiagnosticDnsTransport.DOT) 853 else 53
                    bounded({ socket.close() }) {
                        attempted.set(true)
                        stage = "TCP_CONNECT"
                        socket.connect(InetSocketAddress(address, port), TIMEOUT_MS)
                        socket.soTimeout = TIMEOUT_MS
                        if (transport == DiagnosticDnsTransport.DOT) {
                            stage = "TLS_INITIALIZATION"
                            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                            (factory.createSocket(socket, HOST, port, true) as SSLSocket).use { tls ->
                                tls.soTimeout = TIMEOUT_MS
                                stage = "TLS_SNI"
                                tls.sslParameters = tls.sslParameters.apply { serverNames = listOf(SNIHostName(HOST)); endpointIdentificationAlgorithm = "HTTPS" }
                                stage = "TLS_HANDSHAKE"
                                tls.startHandshake()
                                stage = "DNS_EXCHANGE"
                                exchange(tls.getInputStream(), DataOutputStream(tls.getOutputStream()), query)
                            }
                        } else {
                            stage = "DNS_EXCHANGE"
                            exchange(socket.getInputStream(), DataOutputStream(socket.getOutputStream()), query)
                        }
                    }
                }
                DiagnosticDnsTransport.DOH -> {
                    stage = "HTTP_INITIALIZATION"
                    val client = OkHttpClient.Builder().eventListener(object : EventListener() {
                        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) { stage = "TCP_CONNECT" }
                        override fun secureConnectStart(call: Call) { stage = "TLS_HANDSHAKE" }
                        override fun requestHeadersStart(call: Call) { stage = "HTTP_REQUEST" }
                        override fun responseHeadersStart(call: Call) { stage = "HTTP_RESPONSE" }
                    }).socketFactory(network.socketFactory).proxy(Proxy.NO_PROXY)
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
                                stage = "HTTP_STATUS"
                                require(response.code == 200)
                                stage = "CONTENT_TYPE"
                                val body = response.body ?: error("Missing DNS response")
                                require(body.contentType()?.toString()?.substringBefore(';') == DNS_MEDIA)
                                stage = "DNS_RECEIVE"
                                readBounded(body.byteStream())
                            }
                        }
                    } finally { client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
                }
            }
            DiagnosticDnsTransportVerdict.response(transport, query, response)
        } catch (e: Exception) {
            val (code, status) = classifyFailure(stage, e)
            failure(code, status)
        }
        return when {
            stopped.get() || shouldStop() -> result(DiagnosticStatus.CANCELLED, "Request cancelled")
            (timeout.get() || SystemClock.elapsedRealtime() >= deadline) -> result(DiagnosticStatus.TIMEOUT, "Request deadline expired")
            else -> verdict
        }
    }

    /** Use exception types only. Platform TLS exception text can contain addresses or certificates. */
    internal fun classifyFailure(stage: String, error: Exception): Pair<String, DiagnosticStatus> {
        val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
        if (causes.any { it is SocketTimeoutException }) return "REQUEST_TIMEOUT" to DiagnosticStatus.TIMEOUT
        if (stage == "HTTP_STATUS") return "HTTP_STATUS_UNEXPECTED" to DiagnosticStatus.FAIL
        if (stage == "CONTENT_TYPE") return "CONTENT_TYPE_INVALID" to DiagnosticStatus.FAIL
        val reason = when {
            causes.any { it is SSLPeerUnverifiedException } -> "PEER_VERIFICATION_FAILED"
            causes.any { it is CertificateException } -> "CERTIFICATE_VALIDATION_FAILED"
            stage == "TLS_HANDSHAKE" -> when {
                causes.any { it is EOFException } -> "TLS_UNEXPECTED_EOF"
                causes.any { it is SSLProtocolException } -> "TLS_PROTOCOL_ERROR"
                causes.any { it is SocketException } -> "TLS_SOCKET_ERROR"
                else -> "TLS_HANDSHAKE_FAILED"
            }
            stage == "VPN_BIND" -> "VPN_BIND_FAILED"
            stage == "TCP_CONNECT" || error is ConnectException -> "TCP_CONNECT_FAILED"
            stage == "TLS_INITIALIZATION" || stage == "TLS_SNI" -> "TLS_INITIALIZATION_FAILED"
            error is SSLException -> "TLS_IO_ERROR"
            stage == "DNS_RECEIVE" || stage == "DNS_EXCHANGE" -> "DNS_RESPONSE_UNAVAILABLE_OR_INVALID"
            else -> "PROBE_ERROR"
        }
        return reason to DiagnosticStatus.INCONCLUSIVE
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
