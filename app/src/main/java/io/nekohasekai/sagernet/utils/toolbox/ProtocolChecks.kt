package io.nekohasekai.sagernet.utils.toolbox

import android.net.ConnectivityManager
import android.net.Network
import io.nekohasekai.sagernet.ktx.app
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal class UnexpectedDnsAnswer(message: String) : IOException(message)

internal object ProtocolChecks {
    private const val TIMEOUT = 3000
    private val random = SecureRandom()

    private suspend fun exchange(net: Network, host: String, port: Int, query: ByteArray): ByteArray {
        val address = net.getAllByName(host).first()
        return DatagramSocket().use { socket ->
            net.bindSocket(socket)
            socket.connect(address, port)
            socket.soTimeout = TIMEOUT
            withImmediateCancel({ socket.close() }) {
                socket.send(DatagramPacket(query, query.size, address, port))
                val reply = DatagramPacket(ByteArray(4096), 4096)
                socket.receive(reply)
                reply.data.copyOf(reply.length)
            }
        }
    }

    internal fun validateAddresses(addresses: List<InetAddress>): String {
        if (addresses.isEmpty()) throw IOException("DNS · 0 A")
        if (addresses.any { it.isAnyLocalAddress || it.isLoopbackAddress || it.isSiteLocalAddress ||
                it.isLinkLocalAddress || it.isMulticastAddress }) {
            throw UnexpectedDnsAnswer("DNS · " + addresses.joinToString { it.hostAddress.orEmpty() })
        }
        return addresses.joinToString { it.hostAddress.orEmpty() }
    }

    internal fun answer(query: ByteArray, reply: ByteArray): String {
        require(reply.size >= 12 && reply[2].toInt() and 128 != 0 && reply[0] == query[0] &&
            reply[1] == query[1] && reply.size >= query.size &&
            reply.copyOfRange(12, query.size).contentEquals(query.copyOfRange(12, query.size))) { "DNS ID / QNAME" }
        val decoded = DnsWireCodec.decodeResponse(reply)
        if (decoded.truncated || decoded.rcode != 0) throw IOException("DNS · ${decoded.rcodeName}")
        val addresses = decoded.answers.filter { it.typeCode == 1 }.map {
            require(it.value.count { char -> char == '.' } == 3)
            InetAddress.getByName(it.value)
        }
        return "RCODE 0 · ${addresses.size} A · " + validateAddresses(addresses)
    }

    suspend fun dns(net: Network, resolver: String, domain: String): String {
        if (resolver == "system") return validateAddresses(net.getAllByName(domain).filterIsInstance<Inet4Address>())
        val query = DnsWireCodec.encodeQuery(domain, DnsRecordType.A)
        return "UDP 53 · " + answer(query, exchange(net, resolver, 53, query))
    }

    suspend fun doh(client: OkHttpClient, host: String): String {
        val query = DnsWireCodec.encodeQuery("example.com", DnsRecordType.A, 0)
        val type = "application/dns-message"
        val request = Request.Builder().url("https://$host/dns-query").header("Accept", type)
            .post(query.toRequestBody(type.toMediaType())).build()
        return client.newCall(request).executeCancellable {
            check(it.isSuccessful) { "HTTP ${it.code}" }
            answer(query, it.peekBody(65535).bytes())
        }
    }

    suspend fun dot(net: Network, host: String): String {
        val query = DnsWireCodec.encodeQuery("example.com", DnsRecordType.A)
        val address = net.getAllByName(host).first()
        return net.socketFactory.createSocket().use { raw ->
            withImmediateCancel({ raw.close() }) {
                raw.connect(InetSocketAddress(address, 853), TIMEOUT)
                raw.soTimeout = TIMEOUT
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                (factory.createSocket(raw, host, 853, true) as SSLSocket).use { tls ->
                    tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    tls.startHandshake()
                    DataOutputStream(tls.outputStream).apply { writeShort(query.size); write(query); flush() }
                    val input = DataInputStream(tls.inputStream)
                    answer(query, ByteArray(input.readUnsignedShort()).also { input.readFully(it) })
                }
            }
        }
    }

    suspend fun ntp(net: Network, host: String): String {
        val query = ByteArray(48)
        query[0] = 0x23
        val nonce = ByteArray(8).also { random.nextBytes(it) }
        nonce.copyInto(query, 40)
        val reply = exchange(net, host, 123, query)
        check(reply.size >= 48 && reply[0].toInt() and 7 == 4 && reply[1].toInt() in 1..15 &&
            reply.copyOfRange(24, 32).contentEquals(nonce)) { "NTP · UDP 123 ?" }
        return "NTP · UDP 123"
    }

    suspend fun quic(net: Network, host: String): String {
        val ids = ByteArray(16).also { random.nextBytes(it) }
        val request = ByteBuffer.allocate(1200).put(0xc0.toByte()).putInt(0x0a0a0a0a)
            .put(8).put(ids, 0, 8).put(8).put(ids, 8, 8).array()
        val reply = exchange(net, host, 443, request)
        check(versionReply(reply, ids)) { "QUIC VN ?" }
        return "QUIC VN · UDP 443"
    }

    internal fun versionReply(reply: ByteArray, ids: ByteArray) =
        reply.size >= 27 && (reply.size - 23) % 4 == 0 && reply[0] < 0 &&
            ByteBuffer.wrap(reply).getInt(1) == 0 && reply[5].toInt() == 8 && reply[14].toInt() == 8 &&
            reply.copyOfRange(6, 14).contentEquals(ids.copyOfRange(8, 16)) &&
            reply.copyOfRange(15, 23).contentEquals(ids.copyOfRange(0, 8))

    suspend fun ping(net: Network, host: String): String {
        val iface = requireNotNull(app.getSystemService(ConnectivityManager::class.java)
            ?.getLinkProperties(net)?.interfaceName)
        val ip = net.getAllByName(host).filterIsInstance<Inet4Address>().first().hostAddress
        val proc = ProcessBuilder("/system/bin/ping", "-I", iface, "-c", "1", "-W", "3", ip)
            .redirectErrorStream(true).start()
        return withImmediateCancel({ proc.destroy() }) {
            val output = proc.inputStream.bufferedReader().use { it.readText() }
            check(proc.waitFor() == 0) { "ICMP · $ip ?" }
            "ICMP Echo · $ip"
        }
    }
}
