package moe.matsuri.nb4a.utils

import io.nekohasekai.sagernet.ktx.app
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-source structured log store modeled after LxBox's AppLog:
 * - Separate per-source files (`singbox.log`, `xray.log`, `app.log`) so busy core traffic never evicts app logs.
 * - Persistent `warning` + `error` ring-buffer slices (`*.persist.jsonl`, 200 lines / 64 KB per source)
 *   reloaded as `fromPreviousSession = true` across restarts.
 * - Cross-process safe (`:bg` and `main` append with O_APPEND and rotate under FileChannel.lock).
 */
object AppLog {

    enum class Source(val id: String, val label: String) {
        SINGBOX("singbox", "sing-box"),
        XRAY("xray", "Xray"),
        APP("app", "App");

        companion object {
            fun fromId(id: String?): Source? = entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) }
        }
    }

    enum class Level(val id: String, val label: String, val priority: Int) {
        DEBUG("debug", "Debug", 0),
        INFO("info", "Info", 1),
        WARNING("warning", "Warning", 2),
        ERROR("error", "Error", 3);

        companion object {
            fun fromId(id: String?): Level = when (id?.trim()?.lowercase()) {
                "trace", "debug" -> DEBUG
                "info" -> INFO
                "warn", "warning" -> WARNING
                "error", "fatal", "panic" -> ERROR
                else -> INFO
            }
        }
    }

    data class Entry(
        val id: Long,
        val timestampMs: Long,
        val timestampText: String,
        val source: Source,
        val level: Level,
        val message: String,
        val fromPreviousSession: Boolean = false,
    )

    private const val LOGS_DIR = "logs"
    private const val PERSIST_MAX_LINES = 200
    private const val PERSIST_MAX_BYTES = 64 * 1024L
    private const val MAX_ENTRY_MESSAGE_CHARS = 16_000
    private const val DEFAULT_TAIL_BYTES = 96 * 1024L

    private val lock = Any()
    private val streams = mutableMapOf<Source, FileOutputStream>()
    private val ansiColor = Regex("\u001B\\[[0-9;]*m")
    private val timestampFormat = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }
    private val lineRegex = Regex(
        """^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})\|(singbox|xray|app)\|(debug|info|warning|error)\|(.*)$"""
    )

    private val nextId = AtomicLong(1L)

    @Volatile
    var coreTeardown: Boolean = false

    private val errorsTotal = AtomicLong(0L)
    private val errorsSeenAt = AtomicLong(0L)

    @Volatile
    internal var logsDirOverride: File? = null

    val errorsSinceSeen: Long
        get() = (errorsTotal.get() - errorsSeenAt.get()).coerceAtLeast(0L)

    fun markErrorsSeen() {
        errorsSeenAt.set(errorsTotal.get())
    }

    internal fun resetForTest(dir: File?) {
        synchronized(lock) {
            streams.values.forEach { runCatching { it.close() } }
            streams.clear()
            logsDirOverride = dir
            coreTeardown = false
            errorsTotal.set(0L)
            errorsSeenAt.set(0L)
        }
    }

    private fun logsDir(): File = (logsDirOverride ?: File(app.filesDir, LOGS_DIR)).apply { mkdirs() }

    fun fileFor(source: Source): File = File(logsDir(), "${source.id}.log")

    fun persistFileFor(source: Source): File = File(logsDir(), "${source.id}.persist.jsonl")

    private fun streamFor(source: Source): FileOutputStream {
        streams[source]?.let { return it }
        val file = fileFor(source)
        return FileOutputStream(file, true).also { streams[source] = it }
    }

    /** Writes a structured entry to the source's log file (and persistent slice if warning/error). */
    fun write(source: Source, level: Level, rawMessage: String, maxFileBytes: Long = CoreLog.maxSizeBytesPublic()) {
        val clean = (if (rawMessage.indexOf('\u001B') >= 0) ansiColor.replace(rawMessage, "") else rawMessage)
            .replace("\r\n", "\n")
            .trimEnd('\n')
        if (clean.isEmpty()) return

        if (level == Level.ERROR && !(coreTeardown && source != Source.APP)) {
            errorsTotal.incrementAndGet()
        }

        val nowMs = System.currentTimeMillis()
        val stamp = timestampFormat.get()!!.format(Date(nowMs))
        val singleLine = clean.replace("\n", "\\n").let {
            if (it.length > MAX_ENTRY_MESSAGE_CHARS) it.take(MAX_ENTRY_MESSAGE_CHARS) + "… [truncated]" else it
        }
        val encodedLine = "$stamp|${source.id}|${level.id}|$singleLine\n".toByteArray(Charsets.UTF_8)

        synchronized(lock) {
            runCatching {
                val file = fileFor(source)
                if (file.exists() && file.length() + encodedLine.size > maxFileBytes) {
                    runCatching { streams.remove(source)?.close() }
                    rotateFile(file, maxFileBytes, encodedLine.size)
                }
                val out = streamFor(source)
                out.write(encodedLine)
            }.onFailure {
                runCatching { streams.remove(source)?.close() }
            }

            if (level == Level.WARNING || level == Level.ERROR) {
                appendPersistent(source, nowMs, stamp, level, clean)
            }
        }
    }

    /** Rotates current session logs on `:bg` startup: promotes current warn/error entries into previous-session store. */
    fun newSession() {
        synchronized(lock) {
            for (source in Source.entries) {
                runCatching {
                    val file = fileFor(source)
                    val channel = streamFor(source).channel
                    val fileLock = channel.lock()
                    try {
                        if (channel.size() > 0) {
                            channel.truncate(0)
                        }
                    } finally {
                        fileLock.release()
                    }
                    if (!file.exists()) file.createNewFile()
                }.onFailure {
                    runCatching { streams.remove(source)?.close() }
                }
            }
        }
    }

    fun clearSource(source: Source) {
        synchronized(lock) {
            runCatching { streamFor(source).channel.truncate(0) }.onFailure {
                runCatching { streams.remove(source)?.close() }
            }
            runCatching { persistFileFor(source).delete() }
        }
    }

    fun clearAll() {
        for (source in Source.entries) {
            clearSource(source)
        }
        errorsSeenAt.set(errorsTotal.get())
    }

    /**
     * Reads entries for [sources], optionally including persisted `warning`/`error` lines from previous sessions,
     * merged and sorted by timestamp (newest-first when [newestFirst] is true).
     */
    fun readEntries(
        sources: Set<Source> = Source.entries.toSet(),
        levels: Set<Level> = Level.entries.toSet(),
        query: String = "",
        regex: Regex? = null,
        includePreviousSession: Boolean = true,
        newestFirst: Boolean = true,
        limit: Int = 1500,
    ): List<Entry> {
        val q = query.trim()
        val result = ArrayList<Entry>(256)

        for (source in sources) {
            val fileEntries = readLiveFile(source)
            val liveKeys = if (includePreviousSession && fileEntries.isNotEmpty()) {
                HashSet<String>(fileEntries.size).apply {
                    for (entry in fileEntries) {
                        if (entry.level == Level.WARNING || entry.level == Level.ERROR) {
                            add(persistDedupKey(entry.timestampText, entry.level, entry.message))
                        }
                    }
                }
            } else {
                emptySet()
            }
            for (entry in fileEntries) {
                if (matches(entry, levels, q, regex)) result.add(entry)
            }
            if (includePreviousSession) {
                val prevEntries = readPersistentFile(source)
                for (entry in prevEntries) {
                    if (persistDedupKey(entry.timestampText, entry.level, entry.message) in liveKeys) continue
                    if (matches(entry, levels, q, regex)) result.add(entry)
                }
            }
        }

        if (newestFirst) {
            result.sortWith(compareByDescending<Entry> { it.timestampMs }.thenByDescending { it.id })
            return if (result.size > limit) result.subList(0, limit) else result
        } else {
            result.sortWith(compareBy<Entry> { it.timestampMs }.thenBy { it.id })
            return if (result.size > limit) result.subList(result.size - limit, result.size) else result
        }
    }

    private fun matches(entry: Entry, levels: Set<Level>, query: String, regex: Regex?): Boolean {
        if (entry.level !in levels) return false
        if (regex != null) return regex.containsMatchIn(entry.message)
        if (query.isNotEmpty()) return entry.message.contains(query, ignoreCase = true)
        return true
    }

    private fun readLiveFile(source: Source): List<Entry> {
        val file = fileFor(source)
        if (!file.exists() || file.length() == 0L) return emptyList()
        val raw = runCatching {
            val len = file.length()
            RandomAccessFile(file, "r").use { raf ->
                if (len > DEFAULT_TAIL_BYTES) {
                    raf.seek(len - DEFAULT_TAIL_BYTES)
                    val buf = ByteArray(DEFAULT_TAIL_BYTES.toInt())
                    raf.readFully(buf)
                    val firstNl = buf.indexOf('\n'.code.toByte())
                    if (firstNl >= 0 && firstNl + 1 < buf.size) {
                        String(buf, firstNl + 1, buf.size - firstNl - 1, Charsets.UTF_8)
                    } else {
                        String(buf, Charsets.UTF_8)
                    }
                } else {
                    val buf = ByteArray(len.toInt())
                    raf.readFully(buf)
                    String(buf, Charsets.UTF_8)
                }
            }
        }.getOrDefault("")

        if (raw.isEmpty()) return emptyList()
        val list = ArrayList<Entry>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val m = lineRegex.matchEntire(line)
            if (m != null) {
                val stamp = m.groupValues[1]
                val lvl = Level.fromId(m.groupValues[3])
                val msg = m.groupValues[4].replace("\\n", "\n")
                val ms = parseTimestampMs(stamp)
                list.add(Entry(nextId.getAndIncrement(), ms, stamp, source, lvl, msg, false))
            } else {
                list.add(Entry(nextId.getAndIncrement(), 0L, "", source, Level.INFO, line, false))
            }
        }
        return list
    }

    private fun readPersistentFile(source: Source): List<Entry> {
        val file = persistFileFor(source)
        if (!file.exists() || file.length() == 0L) return emptyList()
        val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrDefault(emptyList())
        if (lines.isEmpty()) return emptyList()
        val out = ArrayList<Entry>(lines.size)
        for (line in lines) {
            if (line.isBlank()) continue
            runCatching {
                val obj = JSONObject(line)
                val ts = obj.optLong("ts", 0L)
                val stamp = obj.optString("stamp", "")
                val lvl = Level.fromId(obj.optString("level", "warning"))
                val msg = obj.optString("message", "")
                if (msg.isNotEmpty()) {
                    out.add(Entry(nextId.getAndIncrement(), ts, stamp, source, lvl, msg, fromPreviousSession = true))
                }
            }
        }
        return out
    }

    private fun persistDedupKey(stamp: String, level: Level, message: String): String {
        val truncated = if (message.length > 4000) message.take(4000) + "…" else message
        return "$stamp|${level.id}|$truncated"
    }

    private fun appendPersistent(source: Source, tsMs: Long, stamp: String, level: Level, message: String) {
        runCatching {
            val file = persistFileFor(source)
            val json = JSONObject().apply {
                put("ts", tsMs)
                put("stamp", stamp)
                put("level", level.id)
                put("message", if (message.length > 4000) message.take(4000) + "…" else message)
            }.toString()
            val encoded = (json + "\n").toByteArray(Charsets.UTF_8)
            FileOutputStream(file, true).use { fos ->
                val ch = fos.channel
                val fileLock = ch.lock()
                try {
                    fos.write(encoded)
                    if (ch.size() > PERSIST_MAX_BYTES) {
                        val kept = file.readLines(Charsets.UTF_8).takeLast(PERSIST_MAX_LINES)
                        val trimmed = kept.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8)
                        ch.truncate(0)
                        ch.write(ByteBuffer.wrap(trimmed))
                    }
                } finally {
                    fileLock.release()
                }
            }
        }
    }

    private fun parseTimestampMs(stamp: String): Long {
        return runCatching { timestampFormat.get()!!.parse(stamp)?.time ?: 0L }.getOrDefault(0L)
    }

    private fun rotateFile(file: File, max: Long, incoming: Int) {
        val size = file.length()
        if (size + incoming <= max) return
        val keep = minOf(size, max / 2).toInt().coerceAtLeast(0)
        if (keep == 0) {
            runCatching { file.writeBytes(ByteArray(0)) }
            return
        }
        val tail = ByteArray(keep)
        val ok = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(size - keep)
                raf.readFully(tail)
            }
            true
        }.getOrDefault(false)
        if (!ok) return
        var start = 0
        if (keep.toLong() < size) {
            while (start < tail.size && tail[start] != '\n'.code.toByte()) {
                start++
            }
            if (start < tail.size && tail[start] == '\n'.code.toByte()) {
                start++
            }
        }
        val trimmed = if (start < tail.size) tail.copyOfRange(start, tail.size) else ByteArray(0)
        runCatching { file.writeBytes(trimmed) }
    }

    fun formatEntriesAsText(entries: List<Entry>): String = buildString {
        for (e in entries) {
            val prev = if (e.fromPreviousSession) " [PREV]" else ""
            append('[')
            append(e.timestampText.ifEmpty { "unknown-time" })
            append("] ")
            append(e.level.id.uppercase().padEnd(7))
            append(' ')
            append(e.source.label.padEnd(8))
            append(prev)
            append("  ")
            appendLine(e.message)
        }
    }
}
