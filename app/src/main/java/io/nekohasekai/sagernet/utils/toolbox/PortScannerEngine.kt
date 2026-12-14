package io.nekohasekai.sagernet.utils.toolbox

import android.net.ConnectivityManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom

enum class ScanProtocol(val label: String) {
    TCP("TCP"),
    UDP("UDP"),
    BOTH("TCP+UDP"),
}

enum class PortStatus(val label: String) {
    OPEN("OPEN"),
    OPEN_FILTERED("FILTERED"),
    CLOSED("CLOSED"),
}

data class PortScanResult(
    val port: Int,
    val protocol: String,
    val status: PortStatus,
    val service: String,
    val rttMs: Long?,
    val detail: String = "",
)

object PortScannerEngine {

    private val random = SecureRandom()

    val COMMON_PORTS = listOf(22, 53, 80, 443, 853, 1080, 8080, 8443)
    val VPN_QUIC_PORTS = listOf(443, 853, 1194, 4500, 51820, 3478, 8443, 2053)
    val WEB_PORTS = listOf(80, 443, 8080, 8443, 2052, 2053, 2082, 2083, 2086, 2087, 2095, 2096)

    fun parsePorts(raw: String, maxPorts: Int = 128): List<Int> {
        val out = LinkedHashSet<Int>()
        raw.split(',', ' ', ';', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { token ->
                if ('-' in token) {
                    val parts = token.split('-', limit = 2)
                    val start = parts[0].trim().toIntOrNull()
                    val end = parts[1].trim().toIntOrNull()
                    if (start != null && end != null) {
                        val lo = minOf(start, end).coerceIn(1, 65535)
                        val hi = maxOf(start, end).coerceIn(1, 65535)
                        for (p in lo..hi) {
                            if (out.size >= maxPorts) break
                            out.add(p)
                        }
                    }
                } else {
                    val p = token.toIntOrNull()
                    if (p != null && p in 1..65535 && out.size < maxPorts) {
                        out.add(p)
                    }
                }
            }
        return out.toList()
    }

    fun serviceLabel(port: Int, proto: String): String = when (port) {
        22 -> "SSH"
        53 -> "DNS"
        80 -> "HTTP"
        123 -> "NTP"
        443 -> if (proto == "UDP") "QUIC / HTTP3" else "HTTPS"
        500 -> "IKEv2"
        853 -> if (proto == "UDP") "DoQ" else "DoT"
        1080 -> "SOCKS"
        1194 -> "OpenVPN"
        3478 -> "STUN"
        4500 -> "IPsec NAT-T"
        5201 -> "iPerf3"
        8080 -> "HTTP-Alt"
        8443 -> if (proto == "UDP") "QUIC-Alt" else "HTTPS-Alt"
        51820 -> "WireGuard"
        else -> proto
    }

    fun scan(
        rawHost: String,
        ports: List<Int>,
        protocol: ScanProtocol,
        directPhysical: Boolean,
        connectivity: ConnectivityManager?,
    ): Flow<PortScanResult> = channelFlow {
        val cleanHost = TracerouteEngine.sanitizeHost(rawHost).ifEmpty { "1.1.1.1" }
        val physicalNet = if (directPhysical) IpLookupEngine.findPhysicalNetwork(connectivity) else null
        val targetAddr = runCatching {
            physicalNet?.getAllByName(cleanHost)?.firstOrNull() ?: InetAddress.getByName(cleanHost)
        }.getOrNull() ?: return@channelFlow

        val tasks = buildList {
            for (port in ports) {
                if (protocol == ScanProtocol.TCP || protocol == ScanProtocol.BOTH) add(port to "TCP")
                if (protocol == ScanProtocol.UDP || protocol == ScanProtocol.BOTH) add(port to "UDP")
            }
        }

        val semaphore = Semaphore(12)
        coroutineScope {
            tasks.map { (port, proto) ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        val res = if (proto == "TCP") {
                            probeTcp(targetAddr, port, physicalNet)
                        } else {
                            probeUdp(targetAddr, port, physicalNet)
                        }
                        send(res)
                    }
                }
            }.awaitAll()
        }
    }.flowOn(Dispatchers.IO)

    fun formatReport(host: String, results: List<PortScanResult>): String = buildString {
        val open = results.filter { it.status == PortStatus.OPEN }.sortedBy { it.port }
        appendLine("Port Scan -> $host (${open.size} open / ${results.size} probed)")
        open.forEach { r ->
            appendLine("${r.port}/${r.protocol} OPEN (${r.service}) ${r.rttMs ?: 0} ms")
        }
    }.trimEnd()

    private suspend fun probeTcp(
        addr: InetAddress,
        port: Int,
        physicalNet: android.net.Network?,
    ): PortScanResult {
        val startNs = System.nanoTime()
        val socket = physicalNet?.socketFactory?.createSocket() ?: Socket()
        return try {
            withImmediateCancel(onCancel = { runCatching { socket.close() } }) {
                socket.connect(InetSocketAddress(addr, port), 2_200)
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                PortScanResult(
                    port = port,
                    protocol = "TCP",
                    status = PortStatus.OPEN,
                    service = serviceLabel(port, "TCP"),
                    rttMs = rtt,
                    detail = "Connected",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: ConnectException) {
            PortScanResult(
                port = port,
                protocol = "TCP",
                status = PortStatus.CLOSED,
                service = serviceLabel(port, "TCP"),
                rttMs = null,
                detail = "Refused",
            )
        } catch (_: SocketTimeoutException) {
            PortScanResult(
                port = port,
                protocol = "TCP",
                status = PortStatus.OPEN_FILTERED,
                service = serviceLabel(port, "TCP"),
                rttMs = null,
                detail = "Timeout",
            )
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            PortScanResult(
                port = port,
                protocol = "TCP",
                status = PortStatus.OPEN_FILTERED,
                service = serviceLabel(port, "TCP"),
                rttMs = null,
                detail = e.message?.take(36) ?: "Filtered",
            )
        } finally {
            runCatching { socket.close() }
        }
    }

    private suspend fun probeUdp(
        addr: InetAddress,
        port: Int,
        physicalNet: android.net.Network?,
    ): PortScanResult {
        val startNs = System.nanoTime()
        val socket = DatagramSocket()
        return try {
            physicalNet?.bindSocket(socket)
            socket.connect(InetSocketAddress(addr, port))
            socket.soTimeout = 2_000
            val payload = buildUdpProbePayload(port)
            withImmediateCancel(onCancel = { runCatching { socket.close() } }) {
                socket.send(DatagramPacket(payload, payload.size))
                val recvBuf = ByteArray(1500)
                val resp = DatagramPacket(recvBuf, recvBuf.size)
                socket.receive(resp)
                val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
                PortScanResult(
                    port = port,
                    protocol = "UDP",
                    status = PortStatus.OPEN,
                    service = serviceLabel(port, "UDP"),
                    rttMs = rtt,
                    detail = "${resp.length}B reply",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: PortUnreachableException) {
            PortScanResult(
                port = port,
                protocol = "UDP",
                status = PortStatus.CLOSED,
                service = serviceLabel(port, "UDP"),
                rttMs = null,
                detail = "ICMP unreachable",
            )
        } catch (_: SocketTimeoutException) {
            PortScanResult(
                port = port,
                protocol = "UDP",
                status = PortStatus.OPEN_FILTERED,
                service = serviceLabel(port, "UDP"),
                rttMs = null,
                detail = "No reply / filtered",
            )
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            PortScanResult(
                port = port,
                protocol = "UDP",
                status = PortStatus.OPEN_FILTERED,
                service = serviceLabel(port, "UDP"),
                rttMs = null,
                detail = e.message?.take(36) ?: "Filtered",
            )
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun buildUdpProbePayload(port: Int): ByteArray = when (port) {
        443, 8443, 853 -> {
            // QUIC Version Negotiation trigger packet (1200B)
            val pkt = ByteArray(1200)
            pkt[0] = 0xC0.toByte()
            pkt[1] = 0x0A
            pkt[2] = 0x0A
            pkt[3] = 0x0A
            pkt[4] = 0x0A
            pkt[5] = 8
            random.nextBytes(ByteArray(8).also { System.arraycopy(it, 0, pkt, 6, 8) })
            pkt[14] = 8
            random.nextBytes(ByteArray(8).also { System.arraycopy(it, 0, pkt, 15, 8) })
            pkt
        }
        53 -> DnsWireCodec.encodeQuery("cloudflare.com", DnsRecordType.A)
        3478, 19302 -> {
            // RFC 5389 STUN Binding Request
            ByteArray(20).apply {
                this[0] = 0x00; this[1] = 0x01 // Binding Request
                this[4] = 0x21; this[5] = 0x12; this[6] = 0xA4.toByte(); this[7] = 0x42 // Magic Cookie
                for (i in 8..19) this[i] = random.nextInt(256).toByte()
            }
        }
        else -> byteArrayOf(0x00, 0x00, 0x00, 0x00)
    }
}
