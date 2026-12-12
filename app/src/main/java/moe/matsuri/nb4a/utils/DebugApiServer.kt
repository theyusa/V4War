package moe.matsuri.nb4a.utils

import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.adblock.AdBlockDatabase
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.hotspotshare.HotspotShareLogger
import io.nekohasekai.sagernet.hotspotshare.ShizukuBackend
import io.nekohasekai.sagernet.ktx.app
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Localhost-only Debug HTTP API modeled after LxBox's `DebugServer`:
 * Allows developers and AI assistants (via `adb forward tcp:<port> tcp:<port>`)
 * to inspect separated `singbox`, `xray`, `app`, `dns`, `share` logs, state, and crashes.
 */
object DebugApiServer {

    private const val MAX_HEADER_LINE_BYTES = 8 * 1024
    private const val MAX_HEADERS = 64

    private val startedAtMs = System.currentTimeMillis()
    private val lock = Any()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val workerPool = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "DebugApiWorker").apply { isDaemon = true }
    }

    @Volatile
    private var activePort: Int = 0

    @Volatile
    private var activeToken: String = ""

    val isRunning: Boolean
        get() = serverSocket?.isClosed == false

    fun syncFromSettings() {
        val enabled = runCatching { DataStore.debugApiEnabled }.getOrDefault(false)
        if (!enabled) {
            stop()
            return
        }
        val port = runCatching { DataStore.debugApiPort }.getOrDefault(8111)
        val token = runCatching { DataStore.debugApiToken }.getOrDefault("")
        if (token.isBlank()) {
            AppLog.write(AppLog.Source.APP, AppLog.Level.WARNING, "Debug API: empty token, refusing to start")
            stop()
            return
        }
        if (isRunning && activePort == port && activeToken == token) return
        start(port, token)
    }

    fun start(port: Int, token: String) {
        stop()
        synchronized(lock) {
            runCatching {
                val ss = ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"))
                serverSocket = ss
                activePort = port
                activeToken = token
                AppLog.write(AppLog.Source.APP, AppLog.Level.INFO, "Debug API: listening on 127.0.0.1:$port")
                acceptThread = thread(isDaemon = true, name = "DebugApiAccept") {
                    while (!ss.isClosed) {
                        val client = runCatching { ss.accept() }.getOrNull() ?: break
                        workerPool.execute { handleClient(client, token) }
                    }
                }
            }.onFailure {
                AppLog.write(AppLog.Source.APP, AppLog.Level.ERROR, "Debug API failed to bind 127.0.0.1:$port: ${it.message}")
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            val wasRunning = serverSocket != null
            runCatching { serverSocket?.close() }
            serverSocket = null
            acceptThread = null
            activePort = 0
            if (wasRunning) {
                AppLog.write(AppLog.Source.APP, AppLog.Level.INFO, "Debug API: stopped")
            }
        }
    }

    private fun handleClient(socket: Socket, expectedToken: String) {
        socket.use { sock ->
            runCatching {
                sock.soTimeout = 10_000
                val input = BufferedInputStream(sock.getInputStream())
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.US)
                val rawTarget = parts[1]

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    if (headers.size >= MAX_HEADERS) {
                        writeJson(sock.getOutputStream(), 431, JSONObject().put("error", "headers_too_large"))
                        return
                    }
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase(Locale.US)] =
                            line.substring(idx + 1).trim()
                    }
                }

                // Host check to prevent DNS rebinding
                val host = headers["host"]?.substringBefore(':')?.lowercase(Locale.US)
                if (host != null && host != "127.0.0.1" && host != "localhost") {
                    writeJson(sock.getOutputStream(), 403, JSONObject().put("error", "forbidden_host"))
                    return
                }

                val qIdx = rawTarget.indexOf('?')
                val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
                val queryParams = parseQuery(if (qIdx >= 0) rawTarget.substring(qIdx + 1) else "")

                if (path != "/ping") {
                    val auth = headers["authorization"].orEmpty()
                    val provided = if (auth.startsWith("Bearer ", ignoreCase = true)) auth.substring(7).trim() else ""
                    if (!constantTimeEquals(provided, expectedToken)) {
                        writeJson(sock.getOutputStream(), 401, JSONObject().put("error", "unauthorized"))
                        return
                    }
                }

                dispatch(sock.getOutputStream(), method, path, queryParams)
            }.onFailure { e ->
                runCatching {
                    writeJson(sock.getOutputStream(), 500, JSONObject().put("error", e.message ?: "internal_error"))
                }
            }
        }
    }

    private fun dispatch(out: OutputStream, method: String, path: String, query: Map<String, String>) {
        when {
            method == "GET" && path == "/ping" -> {
                val uptimeSec = (System.currentTimeMillis() - startedAtMs) / 1000L
                writeJson(
                    out,
                    200,
                    JSONObject()
                        .put("ok", true)
                        .put("app", "V4War")
                        .put("version", SagerNet.appVersionNameForDisplay)
                        .put("versionCode", BuildConfig.VERSION_CODE)
                        .put("uptimeSeconds", uptimeSec),
                )
            }

            method == "GET" && path == "/help" -> {
                val endpoints = JSONArray()
                    .put("GET /ping (no auth)")
                    .put("GET /help")
                    .put("GET /state")
                    .put("GET /logs?source=all|singbox|xray|app|dns|share&level=debug,info,warning,error&q=...&limit=200&prev=true")
                    .put("GET /logs/singbox | /logs/xray | /logs/app | /logs/dns | /logs/share")
                    .put("POST /logs/clear?source=all|singbox|xray|app|dns|share")
                    .put("GET /crashes")
                    .put("GET /export")
                writeJson(out, 200, JSONObject().put("endpoints", endpoints))
            }

            method == "GET" && path == "/state" -> {
                val state = DataStore.serviceState
                writeJson(
                    out,
                    200,
                    JSONObject()
                        .put("serviceState", state.name)
                        .put("connected", state == BaseService.State.Connected)
                        .put("selectedProfileId", DataStore.selectedProxy)
                        .put("defaultCore", DataStore.defaultCore)
                        .put("logLevel", DataStore.logLevel)
                        .put("xrayLogLevel", DataStore.xrayLogLevel)
                        .put("forwardCoreLogs", DataStore.forwardCoreLogs)
                        .put("coreLogsVerbose", DataStore.coreLogsVerbose)
                        .put("errorsSinceSeen", AppLog.errorsSinceSeen),
                )
            }

            method == "GET" && (path == "/logs" || path.startsWith("/logs/")) -> {
                val sourceParam = when (path) {
                    "/logs/singbox" -> "singbox"
                    "/logs/xray" -> "xray"
                    "/logs/app" -> "app"
                    "/logs/dns" -> "dns"
                    "/logs/share" -> "share"
                    else -> query["source"]?.lowercase(Locale.US) ?: "all"
                }
                val limit = (query["limit"]?.toIntOrNull() ?: 200).coerceIn(1, 1500)
                val q = query["q"].orEmpty()
                val levelFilter = query["level"]
                    ?.split(',')
                    ?.mapNotNull { part -> part.trim().takeIf { it.isNotEmpty() }?.let { AppLog.Level.fromId(it) } }
                    ?.toSet()
                    ?.takeIf { it.isNotEmpty() }
                    ?: AppLog.Level.entries.toSet()
                val includePrev = query["prev"]?.lowercase(Locale.US) != "false"

                when (sourceParam) {
                    "dns" -> writeJsonArray(out, 200, queryDnsLogs(q, limit))
                    "share" -> writeJsonArray(out, 200, queryShareLogs(q, levelFilter, limit))
                    "singbox", "xray", "app", "all" -> {
                        val sources = if (sourceParam == "all") {
                            AppLog.Source.entries.toSet()
                        } else {
                            setOf(AppLog.Source.fromId(sourceParam)!!)
                        }
                        val entries = AppLog.readEntries(
                            sources = sources,
                            levels = levelFilter,
                            query = q,
                            includePreviousSession = includePrev,
                            newestFirst = true,
                            limit = limit,
                        )
                        val arr = JSONArray()
                        for (e in entries) {
                            arr.put(
                                JSONObject()
                                    .put("ts", isoUtc(e.timestampMs))
                                    .put("stamp", e.timestampText)
                                    .put("source", e.source.id)
                                    .put("level", e.level.id)
                                    .put("fromPreviousSession", e.fromPreviousSession)
                                    .put("message", e.message),
                            )
                        }
                        writeJsonArray(out, 200, arr)
                    }
                    else -> writeJson(out, 400, JSONObject().put("error", "invalid_source"))
                }
            }

            method == "POST" && path == "/logs/clear" -> {
                val src = query["source"]?.lowercase(Locale.US) ?: "all"
                when (src) {
                    "all" -> {
                        CoreLog.clear()
                    }
                    "singbox", "xray", "app" -> {
                        AppLog.clearSource(AppLog.Source.fromId(src)!!)
                    }
                    "dns" -> runCatching { AdBlockDatabase.getInstance(app).dnsLogDao().clearAll() }
                    "share" -> HotspotShareLogger.clearAll()
                    else -> {
                        writeJson(out, 400, JSONObject().put("error", "invalid_source"))
                        return
                    }
                }
                writeJson(out, 200, JSONObject().put("ok", true).put("cleared", src))
            }

            method == "GET" && path == "/crashes" -> {
                val arr = JSONArray()
                for (r in CrashReports.list()) {
                    arr.put(
                        JSONObject()
                            .put("name", r.name)
                            .put("ts", isoUtc(r.timestampMs))
                            .put("sizeBytes", r.sizeBytes)
                            .put("summary", r.summary),
                    )
                }
                writeJsonArray(out, 200, arr)
            }

            method == "GET" && path == "/export" -> {
                val file = LogExport.build(app, redact = DataStore.logExportRedact, hideDestinations = false)
                val text = runCatching { file.readText() }.getOrDefault("")
                runCatching { file.delete() }
                writeText(out, 200, "text/plain; charset=utf-8", text)
            }

            else -> writeJson(out, 404, JSONObject().put("error", "not_found"))
        }
    }

    private fun queryDnsLogs(q: String, limit: Int): JSONArray {
        val arr = JSONArray()
        val logs = runCatching { AdBlockDatabase.getInstance(app).dnsLogDao().getRecent(limit) }.getOrDefault(emptyList())
        val needle = q.trim()
        for (item in logs) {
            if (needle.isNotEmpty() && !item.domain.contains(needle, ignoreCase = true) && !item.blockReason.contains(needle, ignoreCase = true)) {
                continue
            }
            arr.put(
                JSONObject()
                    .put("ts", isoUtc(item.timestampMs))
                    .put("domain", item.domain)
                    .put("blocked", item.blocked)
                    .put("reason", item.blockReason),
            )
        }
        return arr
    }

    private fun queryShareLogs(q: String, levels: Set<AppLog.Level>, limit: Int): JSONArray {
        val arr = JSONArray()
        val raw = runCatching {
            HotspotShareLogger.readMergedLogs(ShizukuBackend.fetchServiceLogs())
        }.getOrDefault("")
        val needle = q.trim()
        var count = 0
        for (line in raw.lineSequence().toList().asReversed()) {
            if (line.isBlank()) continue
            val parsed = HotspotShareLogger.parseLogLine(line)
            val lvl = when (parsed?.level) {
                "ERROR" -> AppLog.Level.ERROR
                "WARN" -> AppLog.Level.WARNING
                "DEBUG" -> AppLog.Level.DEBUG
                else -> AppLog.Level.INFO
            }
            if (lvl !in levels) continue
            if (needle.isNotEmpty() && !line.contains(needle, ignoreCase = true)) continue
            arr.put(
                JSONObject()
                    .put("stamp", parsed?.fullTimestamp.orEmpty())
                    .put("level", lvl.id)
                    .put("tag", parsed?.tag.orEmpty())
                    .put("message", parsed?.message ?: line),
            )
            count++
            if (count >= limit) break
        }
        return arr
    }

    private fun isoUtc(ms: Long): String {
        if (ms <= 0L) return ""
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date(ms))
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val rawK = if (idx >= 0) pair.substring(0, idx) else pair
            val rawV = if (idx >= 0) pair.substring(idx + 1) else ""
            val k = runCatching { URLDecoder.decode(rawK, "UTF-8") }.getOrDefault(rawK)
            val v = runCatching { URLDecoder.decode(rawV, "UTF-8") }.getOrDefault(rawV)
            map[k] = v
        }
        return map
    }

    private fun readLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("UTF-8")
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                if (buf.size() >= MAX_HEADER_LINE_BYTES) {
                    throw IllegalArgumentException("header_line_too_long")
                }
                buf.write(b)
            }
        }
        return buf.toString("UTF-8")
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        return MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
    }

    private fun writeJson(out: OutputStream, status: Int, obj: JSONObject) {
        writeText(out, status, "application/json; charset=utf-8", obj.toString())
    }

    private fun writeJsonArray(out: OutputStream, status: Int, arr: JSONArray) {
        writeText(out, status, "application/json; charset=utf-8", arr.toString())
    }

    private fun writeText(out: OutputStream, status: Int, contentType: String, body: String) {
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            else -> "Error"
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }
}
