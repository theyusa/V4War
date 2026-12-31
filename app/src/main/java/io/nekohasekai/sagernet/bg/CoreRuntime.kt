package io.nekohasekai.sagernet.bg

import android.app.Application
import go.Seq
import io.nekohasekai.sagernet.adblock.AdBlockController
import io.nekohasekai.sagernet.adblock.AdBlockEngineBridge
import io.nekohasekai.sagernet.adblock.MobileReflectionBridge
import io.nekohasekai.sagernet.bg.test.TestEngine
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.v4war.mobile.AdBlockLogCallback
import io.v4war.mobile.Instance
import io.v4war.mobile.LogSink
import io.v4war.mobile.Mobile
import io.v4war.mobile.SetupOptions
import moe.matsuri.nb4a.NativeInterface
import moe.matsuri.nb4a.utils.AppLog
import moe.matsuri.nb4a.utils.CoreLog
import java.io.File

// Loaded only in the :bg process: everything here pulls the V4WarLiteCore AAR (libv4war.so) in.
object CoreRuntime {
    @Volatile private var onSetFetch: ((String) -> Unit)? = null

    internal fun withRuleSetProgress(tags: List<String>, report: (String) -> Unit, start: () -> Unit) {
        val listener: (String) -> Unit = { message ->
            RuleSetProgress.downloadTag(message, tags)?.let(report)
        }
        onSetFetch = listener
        try {
            start()
        } finally {
            if (onSetFetch === listener) onSetFetch = null
        }
    }


    /** The core's working dir under filesDir, which relative paths of its config resolve against. */
    const val WORKING_DIR = "core"

    private const val LOG_QUEUE_LINES = 1024

    val platform: NativeInterface by lazy { NativeInterface() }

    /** The started main instance and the profile it runs, from box start to close (test-current). */
    class RunningCore(val instance: Instance, val profileId: Long, val routeRules: RunningRouteRules? = null)

    @Volatile
    var running: RunningCore? = null
        private set

    @Synchronized
    fun attachRunning(instance: Instance, profileId: Long, routeRules: RunningRouteRules? = null) {
        running = RunningCore(instance, profileId, routeRules)
    }

    fun detachRunning(instance: Instance) {
        val detached = synchronized(this) {
            (running?.instance === instance).also { if (it) running = null }
        }
        if (detached) TestEngine.onRunningClosed()
    }

    /**
     * The sing-box level lines must reach to be written. The main box already drops its own lines above the config's
     * `log.level`, but probe boxes filter by their own config and Go std-log and Xray lines arrive at a fixed level, so
     * the sink still applies the running config's `log.level` (unset = trace, like sing-box).
     */
    @Volatile
    private var logLevel = Mobile.LogLevelInfo

    @Volatile
    private var usingCustomLogLevel = false

    private val singBoxPseudoVersionRegex = Regex("""v1\.14\.9-0\.\d+-([0-9a-f]+)""")

    fun formatSingBoxVersion(raw: String): String {
        val match = singBoxPseudoVersionRegex.matchEntire(raw.trim()) ?: return raw
        return "1.15.0-lx.1-rc.14 (${match.groupValues[1].take(7)})"
    }

    fun normalizeCoreVersionsSummary(summary: String): String =
        singBoxPseudoVersionRegex.replace(summary) { match ->
            "1.15.0-lx.1-rc.14 (${match.groupValues[1].take(7)})"
        }

    fun coreVersionsSummary(): String =
        "sing-box ${formatSingBoxVersion(Mobile.version())} · xray ${Mobile.xrayVersion()} · ${Mobile.goVersion()}"

    fun setup(app: Application) {
        Seq.setContext(app)
        CoreLog.newSession()
        runCatching { Mobile.setCrashOutput(CoreLog.crashFile.absolutePath) }
            .onFailure { CoreLog.write("[Warning] core crash output unavailable") }
        AppLog.newSession()
        logLevel = CoreLog.logLevel?.let(::levelOf) ?: Mobile.LogLevelInfo
        CoreLog.onSettingsChanged = {
            if (!usingCustomLogLevel) {
                logLevel = CoreLog.logLevel?.let(::levelOf) ?: Mobile.LogLevelInfo
            }
        }
        Mobile.setup(SetupOptions().apply {
            basePath = app.filesDir.absolutePath
            workingPath = File(app.filesDir, WORKING_DIR).absolutePath
            tempPath = app.cacheDir.absolutePath
            logMaxLines = LOG_QUEUE_LINES
            // The mobile core's debug switch dumps complete startup configs, including credentials.
            debug = false
        })
        val coreSummary = coreVersionsSummary()
        CoreLog.write("[Info] core: $coreSummary")
        AppLog.write(AppLog.Source.APP, AppLog.Level.INFO, "core: $coreSummary")
        runCatching { File(app.filesDir, "core_versions.txt").writeText(coreSummary) }
        Mobile.setLogSink(CoreLogSink)
        AdBlockController.attachCoreRuntime(app, CoreAdBlockBridge)
    }

    /**
     * Direct in-process Go AdBlock bridge for `:bg` — avoids reflection overhead and logs directly to CoreLog.
     */
    private object CoreAdBlockBridge : AdBlockEngineBridge by MobileReflectionBridge {
        override val isAvailable: Boolean = true

        override fun setBypassPackages(packages: List<String>) {
            val values = packages.toList()
            val iterator = values.iterator()
            Mobile.adblockSetBypassPackages(
                object : io.v4war.mobile.StringIterator {
                    override fun hasNext(): Boolean = iterator.hasNext()
                    override fun next(): String = iterator.next()
                    override fun len(): Int = values.size
                }
            )
        }

        override fun setEnabled(enabled: Boolean) {
            Mobile.adblockSetEnabled(enabled)
            CoreLog.write("[Info] adblock: setEnabled=$enabled")
            AppLog.write(AppLog.Source.APP, AppLog.Level.INFO, "adblock: setEnabled=$enabled")
        }

        override fun loadLists(
            adFile: String,
            securityFile: String,
            whitelistFile: String,
            customAllowFile: String,
            customBlockFile: String,
        ) {
            runCatching {
                Mobile.adblockLoadLists(adFile, securityFile, whitelistFile, customAllowFile, customBlockFile)
                val stats = Mobile.adblockStatsJson()
                CoreLog.write("[Info] adblock: lists loaded -> $stats")
                AppLog.write(AppLog.Source.APP, AppLog.Level.INFO, "adblock: lists loaded -> $stats")
            }.onFailure {
                CoreLog.write("[Warning] adblock: loadLists failed: ${it.message}")
                AppLog.write(AppLog.Source.APP, AppLog.Level.WARNING, "adblock: loadLists failed: ${it.message}")
            }.getOrThrow()
        }

        override fun setLogCallback(
            callback: ((domain: String, blocked: Boolean, reason: String, timestampMs: Long) -> Unit)?,
        ) {
            if (callback == null) {
                Mobile.adblockSetLogCallback(null)
                return
            }
            Mobile.adblockSetLogCallback(
                AdBlockLogCallback { domain, blocked, reason, timestampMs ->
                    callback(domain, blocked, reason, timestampMs)
                },
            )
        }

        override fun statsJson(): String = runCatching { Mobile.adblockStatsJson() }.getOrDefault("{}")

        override fun clearStats() {
            Mobile.adblockClearStats()
        }
    }

    /**
     * Follows the `log.level` of [coreConfig], the config the main instance is about to run. Only its `log` object is
     * parsed: a custom full config sets a level of its own, and the rest of the config can be megabytes.
     */
    fun applyLogLevel(coreConfig: String) {
        CoreLog.refreshSettings()
        val parsed = topLevelObject(coreConfig, "log")?.let { JsonInput.parseObject(it).string("level") }
        usingCustomLogLevel = parsed != null && parsed != CoreLog.logLevel
        logLevel = levelOf(parsed ?: "")
    }

    /** The text of the object under top-level [key] of the JSON object [json]; null when there is no such object. */
    private fun topLevelObject(json: String, key: String): String? {
        var depth = 0
        var objectStart = -1
        var i = 0
        while (i < json.length) {
            when (json[i]) {
                '"' -> {
                    val start = i + 1
                    i = start
                    while (i < json.length && json[i] != '"') i += if (json[i] == '\\') 2 else 1
                    if (depth == 1 && objectStart < 0 && i - start == key.length && json.startsWith(key, start)) {
                        var j = i + 1
                        while (j < json.length && json[j].isWhitespace()) j++
                        // A string followed by ':' is a key; a value is followed by ',' or '}'.
                        if (j < json.length && json[j] == ':') {
                            j++
                            while (j < json.length && json[j].isWhitespace()) j++
                            if (j >= json.length || json[j] != '{') return null
                            objectStart = j
                            i = j - 1
                        }
                    }
                }
                '{', '[' -> depth++
                '}', ']' -> if (--depth == 1 && objectStart >= 0) return json.substring(objectStart, i + 1)
            }
            i++
        }
        return null
    }

    private fun levelOf(level: String): Int = when (level.trim().lowercase()) {
        "panic" -> Mobile.LogLevelPanic
        "fatal" -> Mobile.LogLevelFatal
        "error" -> Mobile.LogLevelError
        "warn", "warning" -> Mobile.LogLevelWarn
        "info" -> Mobile.LogLevelInfo
        "debug" -> Mobile.LogLevelDebug
        else -> Mobile.LogLevelTrace
    }

    private object CoreLogSink : LogSink {
        private val xrayMarkers = Regex(
            """(?i)(\[xray\]|\bxray\b|v2ray|app/dispatcher|app/proxyman|transport/internet|proxy/(vless|vmess|trojan|shadowsocks|freedom|blackhole))"""
        )

        override fun write(level: Int, message: String) {
            onSetFetch?.let { report -> runCatching { report(message) } }
            if (!CoreLog.forwardCoreLogs) return
            if (!CoreLog.coreLogsVerbose && level > logLevel) return

            val source = if (xrayMarkers.containsMatchIn(message)) AppLog.Source.XRAY else AppLog.Source.SINGBOX
            AppLog.write(source, appLevel(level), message)
            CoreLog.write("[${levelName(level)}] $message")
        }

        private fun appLevel(level: Int): AppLog.Level = when (level) {
            Mobile.LogLevelPanic, Mobile.LogLevelFatal, Mobile.LogLevelError -> AppLog.Level.ERROR
            Mobile.LogLevelWarn -> AppLog.Level.WARNING
            Mobile.LogLevelInfo -> AppLog.Level.INFO
            else -> AppLog.Level.DEBUG
        }

        private fun levelName(level: Int): String = when (level) {
            Mobile.LogLevelPanic -> "Panic"
            Mobile.LogLevelFatal -> "Fatal"
            Mobile.LogLevelError -> "Error"
            Mobile.LogLevelWarn -> "Warning"
            Mobile.LogLevelInfo -> "Info"
            Mobile.LogLevelDebug -> "Debug"
            Mobile.LogLevelTrace -> "Trace"
            else -> "Info"
        }
    }
}
