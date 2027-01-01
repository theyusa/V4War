package io.nekohasekai.sagernet.bg

import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.database.ConnectionHistory
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Connects to sing-box's `type: "api"` service (`daemon.StartedService`) via `application/grpc-web+proto`
 * HTTP streaming (`SubscribeConnections`) and unary calls (`CloseConnection`, `CloseAllConnections`).
 */
class SingBoxApiClient(
    private val port: Int,
    private val secret: String,
    private val onConnectionsUpdated: (List<ConnectionInfo>, totalSeen: Int) -> Unit,
    private val onConnectionEvent: (EventType, ConnectionInfo) -> Unit,
) {

    enum class EventType { NEW, UPDATE, CLOSED }

    data class ProcessInfo(
        val processId: Int = 0,
        val userId: Int = 0,
        val userName: String = "",
        val processPath: String = "",
        val packageNames: List<String> = emptyList(),
    )

    data class ConnectionInfo(
        val id: String,
        val inbound: String = "",
        val inboundType: String = "",
        val ipVersion: Int = 0,
        val network: String = "",
        val source: String = "",
        val destination: String = "",
        val domain: String = "",
        val protocol: String = "",
        val user: String = "",
        val fromOutbound: String = "",
        val createdAtMs: Long = 0L,
        val closedAtMs: Long = 0L,
        val uplink: Long = 0L,
        val downlink: Long = 0L,
        val uplinkTotal: Long = 0L,
        val downlinkTotal: Long = 0L,
        val rule: String = "",
        val outbound: String = "",
        val outboundType: String = "",
        val chainList: List<String> = emptyList(),
        val processInfo: ProcessInfo? = null,
    ) {
        val displayTarget: String
            get() {
                val portPart = extractPort(destination)
                return if (domain.isNotEmpty()) {
                    if (portPart.isNotEmpty()) "$domain:$portPart" else domain
                } else {
                    destination.ifEmpty { id }
                }
            }

        val primaryPackage: String
            get() = processInfo?.packageNames?.firstOrNull().orEmpty()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    companion object {
        private const val MIN_RECONNECT_DELAY_MS = 1500L
        private const val MAX_RECONNECT_DELAY_MS = 15_000L

        internal fun extractPort(destination: String): String {
            if (destination.isEmpty()) return ""
            if (destination.startsWith("[")) {
                val closeIdx = destination.indexOf(']')
                if (closeIdx > 0 && closeIdx + 1 < destination.length && destination[closeIdx + 1] == ':') {
                    return destination.substring(closeIdx + 2)
                }
                return ""
            }
            val firstColon = destination.indexOf(':')
            val lastColon = destination.lastIndexOf(':')
            return if (firstColon > 0 && firstColon == lastColon) {
                destination.substring(lastColon + 1)
            } else {
                ""
            }
        }

        internal fun addClamped(base: Long, delta: Long): Long {
            val safeBase = base.coerceAtLeast(0L)
            val safeDelta = delta.coerceAtLeast(0L)
            return if (Long.MAX_VALUE - safeBase < safeDelta) Long.MAX_VALUE else safeBase + safeDelta
        }

        /**
         * Fetches one live snapshot of active connections from sing-box's `type: "api"` gRPC-web service.
         * Returns `null` if the API endpoint is unreachable or does not respond within [timeoutMs].
         */
        fun fetchSnapshot(port: Int, secret: String, timeoutMs: Long = 2500L): List<ConnectionInfo>? {
            if (port !in 1..65535) return null
            val latch = java.util.concurrent.CountDownLatch(1)
            val result = java.util.concurrent.atomic.AtomicReference<List<ConnectionInfo>?>(null)
            val api = SingBoxApiClient(
                port = port,
                secret = secret,
                onConnectionsUpdated = { list, _ ->
                    if (result.compareAndSet(null, list)) latch.countDown()
                },
                onConnectionEvent = { _, _ -> },
            )
            return try {
                api.start()
                if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) result.get() else null
            } finally {
                api.stop()
            }
        }
    }

    private val rows = ConcurrentHashMap<String, ConnectionInfo>()
    private var history = ConnectionHistory()
    private var clearedThrough = 0L
    private var totalSeen = 0

    @Synchronized
    internal fun updateHistory(policy: ConnectionHistory, clear: Boolean = false, now: Long = System.currentTimeMillis()) {
        if (clear || !policy.enabled || !history.enabled) clearedThrough = now
        history = policy
        if (trimHistory(now)) onConnectionsUpdated(rows.values.toList(), totalSeen)
    }

    @Synchronized
    internal fun expireHistory(now: Long = System.currentTimeMillis()) {
        if (trimHistory(now)) onConnectionsUpdated(rows.values.toList(), totalSeen)
    }

    private fun trimHistory(now: Long): Boolean {
        val cutoff = maxOf(clearedThrough, now - history.minutes * 60_000L)
        val before = rows.size
        val closed = rows.values.filter { it.closedAtMs > 0L }
        for (row in closed) {
            if (!history.enabled || row.closedAtMs <= cutoff) rows.remove(row.id)
        }
        val excess = closed.size - (before - rows.size) - history.capacity
        if (excess > 0) {
            closed.filter { it.closedAtMs > cutoff }.sortedBy { it.closedAtMs }
                .take(excess).forEach { rows.remove(it.id) }
        }
        return before != rows.size
    }
    private var streamCall: Call? = null
    private var workerThread: Thread? = null

    @Volatile
    private var closed = false

    @Synchronized
    fun start() {
        if (workerThread?.isAlive == true && !closed) return
        if (client.dispatcher.executorService.isShutdown) return
        closed = false
        workerThread = thread(isDaemon = true, name = "SingBoxApiStream") {
            var backoffMs = MIN_RECONNECT_DELAY_MS
            while (!closed) {
                val connected = runCatching {
                    streamConnections()
                }.onFailure {
                    if (!closed) Logs.d("SingBoxApiClient stream ended: ${it.message}")
                }.getOrDefault(false)
                if (connected) {
                    backoffMs = MIN_RECONNECT_DELAY_MS
                }
                if (!closed) {
                    runCatching { Thread.sleep(backoffMs) }
                    if (!connected) {
                        backoffMs = (backoffMs * 2L).coerceAtMost(MAX_RECONNECT_DELAY_MS)
                    }
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        closed = true
        runCatching { streamCall?.cancel() }
        streamCall = null
        workerThread?.interrupt()
        workerThread = null
        rows.clear()
        runCatching { client.connectionPool.evictAll() }
        runCatching { client.dispatcher.executorService.shutdown() }
    }

    private fun streamConnections(): Boolean {
        // SubscribeConnectionsRequest { int64 interval = 1; } -> 1_000_000_000 ns (1s)
        val proto = buildProtoBytes { out ->
            out.write(0x08)
            writeVarint(out, 1_000_000_000L)
        }
        val frame = wrapGrpcWebFrame(proto)
        val builder = Request.Builder()
            .url("http://127.0.0.1:$port/daemon.StartedService/SubscribeConnections")
            .header("X-Grpc-Web", "1")
            .post(frame.toRequestBody("application/grpc-web+proto".toMediaType()))
        if (secret.isNotEmpty()) builder.header("Authorization", "Bearer $secret")

        val call = client.newCall(builder.build())
        streamCall = call
        call.execute().use { resp ->
            if (!resp.isSuccessful) {
                Logs.d("SingBoxApiClient HTTP ${resp.code}")
                return false
            }
            val body = resp.body ?: return false
            readGrpcWebFrames(body.byteStream())
            return true
        }
    }

    private fun readGrpcWebFrames(input: InputStream) {
        val header = ByteArray(5)
        while (!closed) {
            if (!readFully(input, header)) break
            val flags = header[0].toInt() and 0xFF
            val len = ((header[1].toInt() and 0xFF) shl 24) or
                ((header[2].toInt() and 0xFF) shl 16) or
                ((header[3].toInt() and 0xFF) shl 8) or
                (header[4].toInt() and 0xFF)
            if (len < 0 || len > 16 * 1024 * 1024) break
            val payload = ByteArray(len)
            if (len > 0 && !readFully(input, payload)) break
            if ((flags and 0x80) == 0 && payload.isNotEmpty()) {
                parseConnectionEvents(payload)
            }
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = try {
                input.read(buf, off, buf.size - off)
            } catch (_: EOFException) {
                -1
            }
            if (n < 0) return false
            off += n
        }
        return true
    }

    fun closeConnection(id: String): Boolean {
        val idBytes = id.toByteArray(Charsets.UTF_8)
        val proto = buildProtoBytes { out ->
            out.write(0x0A) // field 1, wire type 2 (string)
            writeVarint(out, idBytes.size.toLong())
            out.write(idBytes)
        }
        return postGrpcWeb("CloseConnection", proto)
    }

    fun closeAllConnections(): Boolean {
        return postGrpcWeb("CloseAllConnections", ByteArray(0))
    }

    private fun postGrpcWeb(method: String, proto: ByteArray): Boolean {
        return runCatching {
            val frame = wrapGrpcWebFrame(proto)
            val builder = Request.Builder()
                .url("http://127.0.0.1:$port/daemon.StartedService/$method")
                .header("X-Grpc-Web", "1")
                .post(frame.toRequestBody("application/grpc-web+proto".toMediaType()))
            if (secret.isNotEmpty()) builder.header("Authorization", "Bearer $secret")
            client.newCall(builder.build()).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    private fun wrapGrpcWebFrame(proto: ByteArray): ByteArray {
        val frame = ByteArray(5 + proto.size)
        frame[0] = 0
        frame[1] = ((proto.size ushr 24) and 0xFF).toByte()
        frame[2] = ((proto.size ushr 16) and 0xFF).toByte()
        frame[3] = ((proto.size ushr 8) and 0xFF).toByte()
        frame[4] = (proto.size and 0xFF).toByte()
        System.arraycopy(proto, 0, frame, 5, proto.size)
        return frame
    }

    private inline fun buildProtoBytes(block: (ByteArrayOutputStream) -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        block(out)
        return out.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            val b = (v and 0x7FL).toInt()
            v = v ushr 7
            if (v == 0L) {
                out.write(b)
                break
            } else {
                out.write(b or 0x80)
            }
        }
    }

    internal fun processEventsPayloadForTest(buf: ByteArray) {
        parseConnectionEvents(buf)
    }

    @Synchronized
    private fun parseConnectionEvents(buf: ByteArray) {
        var reset = false
        val events = ArrayList<ParsedEvent>()
        var i = 0
        while (i < buf.size) {
            val (tag, nextI) = readVarint(buf, i)
            i = nextI
            val fn = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                fn == 1 && wt == 2 -> {
                    val (len, afterLen) = readVarint(buf, i)
                    val end = (afterLen + len.toInt()).coerceAtMost(buf.size)
                    events.add(parseEvent(buf, afterLen, end))
                    i = end
                }
                fn == 2 && wt == 0 -> {
                    val (v, afterV) = readVarint(buf, i)
                    reset = v != 0L
                    i = afterV
                }
                else -> i = skipField(buf, i, wt)
            }
        }

        if (reset) {
            rows.clear()
            totalSeen = 0
        }
        for (ev in events) {
            when (ev.type) {
                EventType.NEW -> {
                    val rawConn = ev.connection ?: continue
                    val conn = rawConn.copy(
                        uplink = rawConn.uplink.coerceAtLeast(0L),
                        downlink = rawConn.downlink.coerceAtLeast(0L),
                        uplinkTotal = rawConn.uplinkTotal.coerceAtLeast(0L),
                        downlinkTotal = rawConn.downlinkTotal.coerceAtLeast(0L),
                    )
                    if (rows.put(conn.id, conn) == null) {
                        totalSeen++
                    }
                    onConnectionEvent(EventType.NEW, conn)
                }
                EventType.UPDATE -> {
                    val existing = rows[ev.id] ?: continue
                    val upDelta = ev.uplinkDelta.coerceAtLeast(0L)
                    val downDelta = ev.downlinkDelta.coerceAtLeast(0L)
                    val updated = existing.copy(
                        uplink = upDelta,
                        downlink = downDelta,
                        uplinkTotal = addClamped(existing.uplinkTotal, upDelta),
                        downlinkTotal = addClamped(existing.downlinkTotal, downDelta),
                    )
                    rows[ev.id] = updated
                }
                EventType.CLOSED -> {
                    val existing = rows[ev.id]
                    if (existing != null) {
                        val closedAt = if (ev.closedAtMs > 0L) ev.closedAtMs else System.currentTimeMillis()
                        val closedItem = existing.copy(
                            closedAtMs = closedAt,
                            uplink = 0L,
                            downlink = 0L,
                        )
                        rows[ev.id] = closedItem
                        onConnectionEvent(EventType.CLOSED, closedItem)
                    }
                }
            }
        }
        trimHistory(System.currentTimeMillis())
        onConnectionsUpdated(rows.values.toList(), totalSeen)
    }

    private data class ParsedEvent(
        val type: EventType,
        val id: String,
        val connection: ConnectionInfo?,
        val uplinkDelta: Long,
        val downlinkDelta: Long,
        val closedAtMs: Long,
    )

    private fun parseEvent(buf: ByteArray, start: Int, end: Int): ParsedEvent {
        var type = EventType.NEW
        var id = ""
        var conn: ConnectionInfo? = null
        var upDelta = 0L
        var downDelta = 0L
        var closedAt = 0L
        var i = start
        while (i < end) {
            val (tag, nextI) = readVarint(buf, i)
            i = nextI
            val fn = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            when {
                fn == 1 && wt == 0 -> {
                    val (v, a) = readVarint(buf, i); i = a
                    type = when (v.toInt()) {
                        1 -> EventType.UPDATE
                        2 -> EventType.CLOSED
                        else -> EventType.NEW
                    }
                }
                fn == 2 && wt == 2 -> {
                    val (l, a) = readVarint(buf, i)
                    val sEnd = (a + l.toInt()).coerceAtMost(end)
                    id = String(buf, a, sEnd - a, Charsets.UTF_8)
                    i = sEnd
                }
                fn == 3 && wt == 2 -> {
                    val (l, a) = readVarint(buf, i)
                    val cEnd = (a + l.toInt()).coerceAtMost(end)
                    conn = parseConnection(buf, a, cEnd)
                    i = cEnd
                }
                fn == 4 && wt == 0 -> {
                    val (v, a) = readVarint(buf, i); i = a; upDelta = v
                }
                fn == 5 && wt == 0 -> {
                    val (v, a) = readVarint(buf, i); i = a; downDelta = v
                }
                fn == 6 && wt == 0 -> {
                    val (v, a) = readVarint(buf, i); i = a; closedAt = v
                }
                else -> i = skipField(buf, i, wt)
            }
        }
        return ParsedEvent(type, id, conn, upDelta, downDelta, closedAt)
    }

    private fun parseConnection(buf: ByteArray, start: Int, end: Int): ConnectionInfo {
        var id = ""
        var inbound = ""
        var inboundType = ""
        var ipVersion = 0
        var network = ""
        var source = ""
        var destination = ""
        var domain = ""
        var protocol = ""
        var user = ""
        var fromOutbound = ""
        var createdAt = 0L
        var closedAt = 0L
        var uplink = 0L
        var downlink = 0L
        var uplinkTotal = 0L
        var downlinkTotal = 0L
        var rule = ""
        var outbound = ""
        var outboundType = ""
        val chainList = ArrayList<String>()
        var processInfo: ProcessInfo? = null

        var i = start
        while (i < end) {
            val (tag, nextI) = readVarint(buf, i)
            i = nextI
            val fn = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            if (wt == 2) {
                val (l, a) = readVarint(buf, i)
                val sEnd = (a + l.toInt()).coerceAtMost(end)
                if (fn == 22) {
                    processInfo = parseProcessInfo(buf, a, sEnd)
                } else {
                    val str = String(buf, a, sEnd - a, Charsets.UTF_8)
                    when (fn) {
                        1 -> id = str
                        2 -> inbound = str
                        3 -> inboundType = str
                        5 -> network = str
                        6 -> source = str
                        7 -> destination = str
                        8 -> domain = str
                        9 -> protocol = str
                        10 -> user = str
                        11 -> fromOutbound = str
                        18 -> rule = str
                        19 -> outbound = str
                        20 -> outboundType = str
                        21 -> chainList.add(str)
                    }
                }
                i = sEnd
            } else if (wt == 0) {
                val (v, a) = readVarint(buf, i)
                i = a
                when (fn) {
                    4 -> ipVersion = v.toInt()
                    12 -> createdAt = v
                    13 -> closedAt = v
                    14 -> uplink = v
                    15 -> downlink = v
                    16 -> uplinkTotal = v
                    17 -> downlinkTotal = v
                }
            } else {
                i = skipField(buf, i, wt)
            }
        }
        return ConnectionInfo(
            id = id,
            inbound = inbound,
            inboundType = inboundType,
            ipVersion = ipVersion,
            network = network,
            source = source,
            destination = destination,
            domain = domain,
            protocol = protocol,
            user = user,
            fromOutbound = fromOutbound,
            createdAtMs = createdAt,
            closedAtMs = closedAt,
            uplink = uplink,
            downlink = downlink,
            uplinkTotal = uplinkTotal,
            downlinkTotal = downlinkTotal,
            rule = rule,
            outbound = outbound,
            outboundType = outboundType,
            chainList = chainList,
            processInfo = processInfo,
        )
    }

    private fun parseProcessInfo(buf: ByteArray, start: Int, end: Int): ProcessInfo {
        var pid = 0
        var uid = 0
        var userName = ""
        var processPath = ""
        val packages = ArrayList<String>()
        var i = start
        while (i < end) {
            val (tag, nextI) = readVarint(buf, i)
            i = nextI
            val fn = (tag ushr 3).toInt()
            val wt = (tag and 7).toInt()
            if (wt == 2) {
                val (l, a) = readVarint(buf, i)
                val sEnd = (a + l.toInt()).coerceAtMost(end)
                val str = String(buf, a, sEnd - a, Charsets.UTF_8)
                when (fn) {
                    3 -> userName = str
                    4 -> processPath = str
                    5 -> packages.add(str)
                }
                i = sEnd
            } else if (wt == 0) {
                val (v, a) = readVarint(buf, i)
                i = a
                when (fn) {
                    1 -> pid = v.toInt()
                    2 -> uid = v.toInt()
                }
            } else {
                i = skipField(buf, i, wt)
            }
        }
        return ProcessInfo(pid, uid, userName, processPath, packages)
    }

    private fun readVarint(buf: ByteArray, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var i = start
        while (i < buf.size) {
            val b = buf[i++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
        }
        return result to i
    }

    private fun skipField(buf: ByteArray, start: Int, wt: Int): Int = when (wt) {
        0 -> readVarint(buf, start).second
        1 -> (start + 8).coerceAtMost(buf.size)
        2 -> {
            val (l, a) = readVarint(buf, start)
            (a + l.toInt()).coerceAtMost(buf.size)
        }
        5 -> (start + 4).coerceAtMost(buf.size)
        else -> buf.size
    }
}
