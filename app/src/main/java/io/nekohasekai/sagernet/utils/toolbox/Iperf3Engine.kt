package io.nekohasekai.sagernet.utils.toolbox

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

enum class Iperf3Protocol { TCP, UDP }

enum class Iperf3Direction { UPLOAD, DOWNLOAD }

enum class Iperf3Phase { CONNECTING, RUNNING, DONE, ERROR }

enum class Iperf3ErrorCode {
    NONE,
    INVALID_HOST,
    DNS_FAILED,
    SERVER_BUSY,
    CONNECTION_REFUSED,
    TIMEOUT,
    SERVER_ERROR,
    CONNECTION_CLOSED,
    UNKNOWN,
}

data class Iperf3Interval(
    val second: Int,
    val mbps: Double,
    val bytes: Long,
)

data class Iperf3Progress(
    val phase: Iperf3Phase,
    val host: String,
    val port: Int,
    val protocol: Iperf3Protocol,
    val direction: Iperf3Direction,
    val parallel: Int,
    val durationSec: Int,
    val elapsedSec: Double = 0.0,
    val currentMbps: Double = 0.0,
    val avgMbps: Double = 0.0,
    val peakMbps: Double = 0.0,
    val totalBytes: Long = 0L,
    val samples: List<Double> = emptyList(),
    val intervals: List<Iperf3Interval> = emptyList(),
    val error: String = "",
    val errorCode: Iperf3ErrorCode = Iperf3ErrorCode.NONE,
)

/**
 * Pure-Kotlin ESnet iPerf3 client wire-protocol engine (no native .so or Go libcore dependency).
 * Speaks directly to standard `iperf3 -s` servers over TCP control + parallel TCP/UDP data streams.
 */
object Iperf3Engine {

    // Standard iPerf3 control state codes
    internal const val STATE_TEST_START: Byte = 1
    internal const val STATE_TEST_RUNNING: Byte = 2
    internal const val STATE_TEST_END: Byte = 4
    internal const val STATE_PARAM_EXCHANGE: Byte = 9
    internal const val STATE_CREATE_STREAMS: Byte = 10
    internal const val STATE_EXCHANGE_RESULTS: Byte = 13
    internal const val STATE_DISPLAY_RESULTS: Byte = 14
    internal const val STATE_IPERF_DONE: Byte = 16
    internal const val STATE_ACCESS_DENIED: Byte = -1
    internal const val STATE_SERVER_ERROR: Byte = -2

    private const val COOKIE_SIZE = 37
    private const val TCP_BLOCK_SIZE = 65_536
    private const val UDP_BLOCK_SIZE = 1_200
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val COOKIE_CHARS = "abcdefghijklmnopqrstuvwxyz234567"

    private val random = SecureRandom()

    fun generateCookie(): ByteArray {
        val out = ByteArray(COOKIE_SIZE)
        for (i in 0 until COOKIE_SIZE - 1) {
            out[i] = COOKIE_CHARS[random.nextInt(COOKIE_CHARS.length)].code.toByte()
        }
        out[COOKIE_SIZE - 1] = 0
        return out
    }

    fun buildParamsJson(
        protocol: Iperf3Protocol,
        direction: Iperf3Direction,
        parallel: Int,
        durationSec: Int,
        udpBandwidthMbps: Int = 50,
    ): String {
        val obj = JSONObject()
        if (protocol == Iperf3Protocol.UDP) {
            obj.put("udp", true)
            obj.put("bandwidth", udpBandwidthMbps.coerceIn(1, 1000).toLong() * 1_000_000L)
            obj.put("len", UDP_BLOCK_SIZE)
        } else {
            obj.put("tcp", true)
            obj.put("len", TCP_BLOCK_SIZE)
        }
        obj.put("omit", 0)
        obj.put("time", durationSec.coerceIn(1, 60))
        obj.put("parallel", parallel.coerceIn(1, 16))
        if (direction == Iperf3Direction.DOWNLOAD) {
            obj.put("reverse", true)
        }
        obj.put("client_version", "3.16")
        return obj.toString()
    }

    fun parseHostPort(raw: String, defaultPort: Int = 5201): Pair<String, Int> {
        val trimmed = raw.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore('/')
        if (trimmed.startsWith("[")) {
            val end = trimmed.indexOf(']')
            if (end > 0) {
                val host = trimmed.substring(1, end)
                val rest = trimmed.substring(end + 1)
                val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: defaultPort else defaultPort
                return host to port.coerceIn(1, 65535)
            }
        }
        if (trimmed.count { it == ':' } == 1) {
            val host = trimmed.substringBefore(':')
            val port = trimmed.substringAfter(':').toIntOrNull() ?: defaultPort
            return host to port.coerceIn(1, 65535)
        }
        return trimmed to defaultPort.coerceIn(1, 65535)
    }

    fun formatReport(progress: Iperf3Progress): String = buildString {
        appendLine("iPerf3 (${progress.protocol} ${progress.direction}) -> ${progress.host}:${progress.port}")
        appendLine(
            String.format(
                Locale.US,
                "Streams: %d | Duration: %.1fs | Avg: %.2f Mbps | Peak: %.2f Mbps | Bytes: %d",
                progress.parallel,
                progress.elapsedSec,
                progress.avgMbps,
                progress.peakMbps,
                progress.totalBytes,
            ),
        )
        if (progress.error.isNotBlank()) {
            appendLine("Error: ${progress.error}")
        }
        progress.intervals.forEach { iv ->
            appendLine(String.format(Locale.US, "[%2ds] %.2f Mbps (%d B)", iv.second, iv.mbps, iv.bytes))
        }
    }.trimEnd()

    fun runClient(
        host: String,
        port: Int = 5201,
        protocol: Iperf3Protocol = Iperf3Protocol.TCP,
        direction: Iperf3Direction = Iperf3Direction.UPLOAD,
        parallel: Int = 4,
        durationSec: Int = 10,
        udpBandwidthMbps: Int = 50,
        directPhysical: Boolean = false,
        connectivity: ConnectivityManager? = null,
        portFallbackRange: IntRange? = if (port in 5200..5209) 5200..5209 else null,
    ): Flow<Iperf3Progress> = channelFlow {
        val cleanHost = parseHostPort(host, port).first
        val safePort = port.coerceIn(1, 65535)
        val safeParallel = parallel.coerceIn(1, 16)
        val safeDuration = durationSec.coerceIn(1, 60)

        var base = Iperf3Progress(
            phase = Iperf3Phase.CONNECTING,
            host = cleanHost,
            port = safePort,
            protocol = protocol,
            direction = direction,
            parallel = safeParallel,
            durationSec = safeDuration,
        )
        send(base)

        if (cleanHost.isBlank()) {
            send(base.copy(phase = Iperf3Phase.ERROR, error = "Invalid host", errorCode = Iperf3ErrorCode.INVALID_HOST))
            return@channelFlow
        }

        val physicalNet: Network? = if (directPhysical && connectivity != null) {
            IpLookupEngine.findPhysicalNetwork(connectivity)
        } else {
            null
        }

        val resolved: InetAddress = try {
            physicalNet?.getAllByName(cleanHost)?.firstOrNull() ?: InetAddress.getByName(cleanHost)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            send(
                base.copy(
                    phase = Iperf3Phase.ERROR,
                    error = "DNS lookup failed: ${e.message ?: cleanHost}",
                    errorCode = Iperf3ErrorCode.DNS_FAILED,
                ),
            )
            return@channelFlow
        }

        val candidatePorts = buildList {
            add(safePort)
            portFallbackRange?.forEach { p ->
                if (p != safePort && p in 1..65535 && size < 6) add(p)
            }
        }

        for ((attemptIdx, attemptPort) in candidatePorts.withIndex()) {
            val hasNextPort = attemptIdx < candidatePorts.lastIndex
            base = base.copy(port = attemptPort)
            if (attemptIdx > 0) {
                send(base.copy(phase = Iperf3Phase.CONNECTING))
            }

            val controlSocket = physicalNet?.socketFactory?.createSocket() ?: Socket()
            val dataSockets = mutableListOf<Socket>()
            val udpSockets = mutableListOf<DatagramSocket>()
            val runningFlag = AtomicBoolean(false)
            val totalBytes = AtomicLong(0L)
            val intervalBytes = AtomicLong(0L)
            val workerJobs = mutableListOf<Job>()
            val samples = mutableListOf<Double>()
            val intervals = mutableListOf<Iperf3Interval>()
            var peakMbps = 0.0
            var startWallMs = 0L
            var retryNextPort = false

            fun closeAllSockets() {
                runningFlag.set(false)
                runCatching { controlSocket.close() }
                dataSockets.forEach { runCatching { it.close() } }
                udpSockets.forEach { runCatching { it.close() } }
            }

            try {
                withImmediateCancel(onCancel = { closeAllSockets() }) {
                    controlSocket.connect(InetSocketAddress(resolved, attemptPort), CONNECT_TIMEOUT_MS)
                    controlSocket.tcpNoDelay = true
                    controlSocket.soTimeout = 15_000
                }

            val ctrlIn = DataInputStream(controlSocket.getInputStream())
            val ctrlOut = DataOutputStream(controlSocket.getOutputStream())
            val cookie = generateCookie()
            ctrlOut.write(cookie)
            ctrlOut.flush()

            var done = false
            while (currentCoroutineContext().isActive && !done) {
                val state: Byte = withImmediateCancel(onCancel = { closeAllSockets() }) {
                    ctrlIn.readByte()
                }
                when (state) {
                    STATE_PARAM_EXCHANGE -> {
                        val json = buildParamsJson(protocol, direction, safeParallel, safeDuration, udpBandwidthMbps)
                        val bytes = json.toByteArray(Charsets.UTF_8)
                        ctrlOut.writeInt(bytes.size)
                        ctrlOut.write(bytes)
                        ctrlOut.flush()
                    }

                    STATE_CREATE_STREAMS -> {
                        if (protocol == Iperf3Protocol.TCP) {
                            repeat(safeParallel) {
                                val s = physicalNet?.socketFactory?.createSocket() ?: Socket()
                                withImmediateCancel(onCancel = { runCatching { s.close() } }) {
                                    s.connect(InetSocketAddress(resolved, attemptPort), CONNECT_TIMEOUT_MS)
                                    s.soTimeout = 10_000
                                    s.getOutputStream().write(cookie)
                                    s.getOutputStream().flush()
                                }
                                dataSockets.add(s)
                            }
                        } else {
                            repeat(safeParallel) {
                                val ds = DatagramSocket()
                                physicalNet?.let { runCatching { it.bindSocket(ds) } }
                                ds.soTimeout = 3_000
                                ds.connect(resolved, attemptPort)
                                val hello = byteArrayOf(0x12, 0x34, 0x56, 0x78)
                                ds.send(DatagramPacket(hello, hello.size))
                                val ackBuf = ByteArray(16)
                                runCatching { ds.receive(DatagramPacket(ackBuf, ackBuf.size)) }
                                udpSockets.add(ds)
                            }
                        }
                    }

                    STATE_TEST_START -> {
                        // Prepare timers; actual transfer begins on STATE_TEST_RUNNING
                    }

                    STATE_TEST_RUNNING -> {
                        runningFlag.set(true)
                        startWallMs = System.currentTimeMillis()
                        val endWallMs = startWallMs + safeDuration * 1000L

                        coroutineScope {
                            // Launch data stream workers
                            if (protocol == Iperf3Protocol.TCP) {
                                dataSockets.forEach { sock ->
                                    workerJobs += launch(Dispatchers.IO) {
                                        val buf = ByteArray(TCP_BLOCK_SIZE)
                                        if (direction == Iperf3Direction.UPLOAD) {
                                            val out = sock.getOutputStream()
                                            while (isActive && runningFlag.get() && System.currentTimeMillis() < endWallMs) {
                                                if (runCatching {
                                                    out.write(buf)
                                                    totalBytes.addAndGet(buf.size.toLong())
                                                    intervalBytes.addAndGet(buf.size.toLong())
                                                }.isFailure) break
                                            }
                                        } else {
                                            val inp = sock.getInputStream()
                                            while (isActive && runningFlag.get() && System.currentTimeMillis() < endWallMs) {
                                                val n = runCatching { inp.read(buf) }.getOrDefault(-1)
                                                if (n <= 0) break
                                                totalBytes.addAndGet(n.toLong())
                                                intervalBytes.addAndGet(n.toLong())
                                            }
                                        }
                                    }
                                }
                            } else {
                                val perStreamBps = (udpBandwidthMbps.coerceIn(1, 1000) * 1_000_000.0) / safeParallel
                                val pps = max(1.0, perStreamBps / (UDP_BLOCK_SIZE * 8.0))
                                val batchDelayMs = max(1L, (1000.0 / pps).toLong())
                                udpSockets.forEach { ds ->
                                    workerJobs += launch(Dispatchers.IO) {
                                        val buf = ByteArray(UDP_BLOCK_SIZE)
                                        val pkt = DatagramPacket(buf, buf.size)
                                        if (direction == Iperf3Direction.UPLOAD) {
                                            var seq = 1L
                                            while (isActive && runningFlag.get() && System.currentTimeMillis() < endWallMs) {
                                                val sec = (System.currentTimeMillis() / 1000L).toInt()
                                                val usec = ((System.currentTimeMillis() % 1000L) * 1000L).toInt()
                                                putIntBe(buf, 0, sec)
                                                putIntBe(buf, 4, usec)
                                                putIntBe(buf, 8, seq.toInt())
                                                seq++
                                                if (runCatching {
                                                    ds.send(pkt)
                                                    totalBytes.addAndGet(buf.size.toLong())
                                                    intervalBytes.addAndGet(buf.size.toLong())
                                                }.isFailure) break
                                                if (batchDelayMs > 0L) delay(batchDelayMs)
                                            }
                                        } else {
                                            while (isActive && runningFlag.get() && System.currentTimeMillis() < endWallMs) {
                                                val ok = runCatching {
                                                    ds.receive(pkt)
                                                    true
                                                }.getOrDefault(false)
                                                if (!ok) continue
                                                totalBytes.addAndGet(pkt.length.toLong())
                                                intervalBytes.addAndGet(pkt.length.toLong())
                                            }
                                        }
                                    }
                                }
                            }

                            // 1-second progress reporter
                            var secIdx = 0
                            while (isActive && runningFlag.get() && secIdx < safeDuration) {
                                delay(1000L)
                                secIdx++
                                val bSec = intervalBytes.getAndSet(0L)
                                val mbps = (bSec * 8.0) / 1_000_000.0
                                if (mbps > peakMbps) peakMbps = mbps
                                samples.add(mbps)
                                intervals.add(Iperf3Interval(secIdx, mbps, bSec))
                                val elapsed = max(0.1, (System.currentTimeMillis() - startWallMs) / 1000.0)
                                val tot = totalBytes.get()
                                val avg = (tot * 8.0) / (elapsed * 1_000_000.0)
                                send(
                                    base.copy(
                                        phase = Iperf3Phase.RUNNING,
                                        elapsedSec = elapsed,
                                        currentMbps = mbps,
                                        avgMbps = avg,
                                        peakMbps = peakMbps,
                                        totalBytes = tot,
                                        samples = samples.toList(),
                                        intervals = intervals.toList(),
                                    ),
                                )
                            }

                            runningFlag.set(false)
                            workerJobs.forEach { it.cancel() }
                            workerJobs.clear()
                        }

                        // Notify server that test period finished
                        runCatching {
                            ctrlOut.writeByte(STATE_TEST_END.toInt())
                            ctrlOut.flush()
                        }
                    }

                    STATE_EXCHANGE_RESULTS -> {
                        val clientRes = JSONObject().apply {
                            put("cpu_util_total", 0.0)
                            put("cpu_util_user", 0.0)
                            put("cpu_util_system", 0.0)
                            put("sender_has_retransmits", 0)
                            val arr = JSONArray()
                            val perStreamBytes = totalBytes.get() / safeParallel
                            for (i in 1..safeParallel) {
                                arr.put(
                                    JSONObject().apply {
                                        put("id", i)
                                        put("bytes", perStreamBytes)
                                        put("retransmits", -1)
                                        put("jitter", 0.0)
                                        put("errors", 0)
                                        put("packets", 0)
                                    },
                                )
                            }
                            put("streams", arr)
                        }.toString().toByteArray(Charsets.UTF_8)
                        ctrlOut.writeInt(clientRes.size)
                        ctrlOut.write(clientRes)
                        ctrlOut.flush()

                        // Drain server results payload
                        val srvLen = withImmediateCancel(onCancel = { closeAllSockets() }) { ctrlIn.readInt() }
                        if (srvLen in 1..2_000_000) {
                            val srvBuf = ByteArray(srvLen)
                            withImmediateCancel(onCancel = { closeAllSockets() }) { ctrlIn.readFully(srvBuf) }
                        }
                    }

                    STATE_DISPLAY_RESULTS -> {
                        runCatching {
                            ctrlOut.writeByte(STATE_IPERF_DONE.toInt())
                            ctrlOut.flush()
                        }
                        done = true
                    }

                    STATE_IPERF_DONE -> {
                        done = true
                    }

                    STATE_ACCESS_DENIED -> {
                        if (hasNextPort) {
                            retryNextPort = true
                            done = true
                        } else {
                            send(
                                base.copy(
                                    phase = Iperf3Phase.ERROR,
                                    error = "Server busy (access denied by iPerf3 server)",
                                    errorCode = Iperf3ErrorCode.SERVER_BUSY,
                                ),
                            )
                            return@channelFlow
                        }
                    }

                    STATE_SERVER_ERROR -> {
                        if (hasNextPort && totalBytes.get() == 0L) {
                            retryNextPort = true
                            done = true
                        } else {
                            send(
                                base.copy(
                                    phase = Iperf3Phase.ERROR,
                                    error = "iPerf3 server returned an internal error",
                                    errorCode = Iperf3ErrorCode.SERVER_ERROR,
                                ),
                            )
                            return@channelFlow
                        }
                    }

                    else -> {
                        // Ignore transitional states
                    }
                }
            }

            if (!retryNextPort) {
                val elapsed = if (startWallMs > 0L) max(0.1, (System.currentTimeMillis() - startWallMs) / 1000.0) else safeDuration.toDouble()
                val tot = totalBytes.get()
                val avg = (tot * 8.0) / (elapsed * 1_000_000.0)
                send(
                    base.copy(
                        phase = Iperf3Phase.DONE,
                        elapsedSec = elapsed,
                        currentMbps = samples.lastOrNull() ?: avg,
                        avgMbps = avg,
                        peakMbps = max(peakMbps, avg),
                        totalBytes = tot,
                        samples = samples.toList(),
                        intervals = intervals.toList(),
                    ),
                )
                return@channelFlow
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: EOFException) {
            val tot = totalBytes.get()
            if (tot > 0L) {
                val elapsed = if (startWallMs > 0L) max(0.1, (System.currentTimeMillis() - startWallMs) / 1000.0) else safeDuration.toDouble()
                val avg = (tot * 8.0) / (elapsed * 1_000_000.0)
                send(
                    base.copy(
                        phase = Iperf3Phase.DONE,
                        elapsedSec = elapsed,
                        currentMbps = samples.lastOrNull() ?: avg,
                        avgMbps = avg,
                        peakMbps = max(peakMbps, avg),
                        totalBytes = tot,
                        samples = samples.toList(),
                        intervals = intervals.toList(),
                    ),
                )
                return@channelFlow
            } else if (!hasNextPort) {
                send(
                    base.copy(
                        phase = Iperf3Phase.ERROR,
                        error = "Connection closed by server",
                        errorCode = Iperf3ErrorCode.CONNECTION_CLOSED,
                    ),
                )
                return@channelFlow
            }
        } catch (e: Throwable) {
            val isRefused = e is java.net.ConnectException
            val isTimeout = e is java.net.SocketTimeoutException
            if (hasNextPort && totalBytes.get() == 0L && (isRefused || isTimeout)) {
                // Fall through to next port in range
            } else {
                val code = when {
                    isRefused -> Iperf3ErrorCode.CONNECTION_REFUSED
                    isTimeout -> Iperf3ErrorCode.TIMEOUT
                    else -> Iperf3ErrorCode.UNKNOWN
                }
                send(
                    base.copy(
                        phase = Iperf3Phase.ERROR,
                        error = e.message ?: "iPerf3 test failed",
                        errorCode = code,
                    ),
                )
                return@channelFlow
            }
        } finally {
            closeAllSockets()
        }
        }
    }.flowOn(Dispatchers.IO)

    private fun putIntBe(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value ushr 24).toByte()
        buf[offset + 1] = (value ushr 16).toByte()
        buf[offset + 2] = (value ushr 8).toByte()
        buf[offset + 3] = value.toByte()
    }
}
