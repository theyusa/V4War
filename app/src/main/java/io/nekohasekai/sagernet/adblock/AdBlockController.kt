package io.nekohasekai.sagernet.adblock

import android.content.BroadcastReceiver
import android.content.Context
import io.nekohasekai.sagernet.R
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.bg.CoreServiceClient
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.Logs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.reflect.Proxy
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class BlockReasonSummary(
    val reason: String,
    val count: Long,
)

enum class DomainMatchVerdict {
    ALLOWED_WHITELIST,
    ALLOWED_CUSTOM,
    BLOCKED_CUSTOM,
    BLOCKED_SECURITY,
    BLOCKED_AD,
    ALLOWED_CLEAN,
}

data class DomainTestResult(
    val normalizedDomain: String,
    val blocked: Boolean,
    val verdict: DomainMatchVerdict,
    val matchedRule: String?,
    val sourceLists: List<String> = emptyList(),
)

data class AdBlockStats(
    val enabled: Boolean = false,
    val totalQueries: Long = 0L,
    val blockedQueries: Long = 0L,
    val adRuleCount: Int = 0,
    val securityRuleCount: Int = 0,
    val whitelistCount: Int = 0,
    val customAllowCount: Int = 0,
    val customBlockCount: Int = 0,
    val lastUpdatedMs: Long = 0L,
    val coreBound: Boolean = false,
    val rulesPending: Boolean = false,
    val ruleLoadFailed: Boolean = false,
) {
    val activeBlockRuleCount: Int get() = adRuleCount + securityRuleCount + customBlockCount
    val blockRatePercent: Int
        get() = if (totalQueries <= 0L) 0 else ((blockedQueries * 100L) / totalQueries).toInt().coerceIn(0, 100)
}

interface AdBlockEngineBridge {
    val isAvailable: Boolean
    val policyVersion: Int get() = 4
    fun setEnabled(enabled: Boolean)
    fun setCnameEnabled(enabled: Boolean) = Unit
    fun setDetailedLogging(enabled: Boolean) = Unit
    fun setBypassPackages(packages: List<String>)
    fun loadLists(
        adFile: String,
        securityFile: String,
        whitelistFile: String,
        customAllowFile: String,
        customBlockFile: String,
    )
    fun setLogCallback(callback: ((domain: String, blocked: Boolean, reason: String, timestampMs: Long) -> Unit)?)
    fun statsJson(): String?
    fun clearStats()
}

/**
 * Compile-safe reflection bridge to `io.v4war.mobile.Mobile` (V4WarLiteCore.aar).
 * Falls back gracefully when running in unit tests, main process, or before the AAR is dropped into app/libs.
 */
object MobileReflectionBridge : AdBlockEngineBridge {

    private const val MOBILE_CLASS = "io.v4war.mobile.Mobile"
    private const val CALLBACK_CLASS = "io.v4war.mobile.AdBlockLogCallback"

    private val mobileClass: Class<*>? by lazy {
        runCatching { Class.forName(MOBILE_CLASS) }.getOrNull()
    }

    private val callbackClass: Class<*>? by lazy {
        runCatching { Class.forName(CALLBACK_CLASS) }.getOrNull()
    }

    override val isAvailable: Boolean
        get() = mobileClass != null

    override val policyVersion: Int
        get() = runCatching {
            (mobileClass?.getMethod("adblockPolicyVersion")?.invoke(null) as? Number)?.toInt() ?: 0
        }.getOrDefault(0)

    override fun setCnameEnabled(enabled: Boolean) {
        val cls = mobileClass ?: return
        if (policyVersion < 6) return
        runCatching { cls.getMethod("adblockSetCNAMEEnabled", Boolean::class.javaPrimitiveType).invoke(null, enabled) }
            .onFailure { Logs.w("AdBlock CNAME setting could not be applied", it) }
    }

    override fun setDetailedLogging(enabled: Boolean) {
        val cls = mobileClass ?: return
        if (policyVersion < 7) return
        runCatching { cls.getMethod("adblockSetDetailedLogging", Boolean::class.javaPrimitiveType).invoke(null, enabled) }
            .onFailure { Logs.w("AdBlock log detail setting could not be applied", it) }
    }

    override fun setBypassPackages(packages: List<String>) {
        val cls = mobileClass ?: return
        runCatching {
            val iteratorClass = Class.forName("io.v4war.mobile.StringIterator")
            val values = packages.toList()
            val iterator = values.iterator()
            val proxy = java.lang.reflect.Proxy.newProxyInstance(
                iteratorClass.classLoader,
                arrayOf(iteratorClass),
            ) { _, method, _ ->
                when (method.name) {
                    "hasNext" -> iterator.hasNext()
                    "next" -> iterator.next()
                    "len" -> values.size
                    else -> null
                }
            }
            cls.getMethod("adblockSetBypassPackages", iteratorClass)
                .invoke(null, proxy)
        }.onFailure { Logs.w("Mobile.adblockSetBypassPackages failed", it) }
    }

    override fun setEnabled(enabled: Boolean) {
        val cls = mobileClass ?: return
        runCatching {
            val method = cls.getMethod("adblockSetEnabled", Boolean::class.javaPrimitiveType)
            method.invoke(null, enabled)
        }.onFailure { Logs.w("Mobile.adblockSetEnabled failed", it) }
    }

    override fun loadLists(
        adFile: String,
        securityFile: String,
        whitelistFile: String,
        customAllowFile: String,
        customBlockFile: String,
    ) {
        val cls = mobileClass ?: return
        runCatching {
            val method = cls.getMethod(
                "adblockLoadLists",
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
            )
            method.invoke(null, adFile, securityFile, whitelistFile, customAllowFile, customBlockFile)
        }.getOrThrow()
    }

    override fun setLogCallback(
        callback: ((domain: String, blocked: Boolean, reason: String, timestampMs: Long) -> Unit)?,
    ) {
        val cls = mobileClass ?: return
        val cbInterface = callbackClass ?: return
        runCatching {
            val method = cls.getMethod("adblockSetLogCallback", cbInterface)
            if (callback == null) {
                method.invoke(null, null)
                return
            }
            val proxy = Proxy.newProxyInstance(
                cbInterface.classLoader,
                arrayOf(cbInterface),
            ) { _, calledMethod, args ->
                if (calledMethod.name == "onDnsQuery" && args != null && args.size >= 4) {
                    val domain = args[0]?.toString().orEmpty()
                    val blocked = (args[1] as? Boolean) ?: false
                    val reason = args[2]?.toString().orEmpty()
                    val timestampMs = (args[3] as? Long) ?: System.currentTimeMillis()
                    callback(domain, blocked, reason, timestampMs)
                }
                null
            }
            method.invoke(null, proxy)
        }.onFailure { Logs.w("Mobile.adblockSetLogCallback failed", it) }
    }

    override fun statsJson(): String? {
        val cls = mobileClass ?: return null
        return runCatching {
            val method = cls.getMethod("adblockStatsJson")
            method.invoke(null) as? String
        }.getOrNull()
    }

    override fun clearStats() {
        val cls = mobileClass ?: return
        runCatching {
            val method = cls.getMethod("adblockClearStats")
            method.invoke(null)
        }.onFailure { Logs.w("Mobile.adblockClearStats failed", it) }
    }
}

object AdBlockController {

    const val ACTION_ADBLOCK_RELOAD = "io.nekohasekai.sagernet.adblock.RELOAD"
    const val ACTION_ADBLOCK_CLEAR_STATS = "io.nekohasekai.sagernet.adblock.CLEAR_STATS"
    const val EXTRA_ENABLED = "enabled"

    const val PROTECTION_BASIC = "BASIC"
    const val PROTECTION_STANDARD = "STANDARD"
    const val PROTECTION_STRICT = "STRICT"

    private const val LIVE_LOG_MEMORY_CAP = 500
    private const val DB_TRIM_INTERVAL = 50
    private const val RUNTIME_STATS_FILE = "adblock/runtime_stats.json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var bridge: AdBlockEngineBridge = MobileReflectionBridge

    @Volatile
    private var coreAttached = false

    @Volatile
    private var receiverRegistered = false

    internal var broadcastSenderForTesting: ((Context, String, Boolean) -> Unit)? = null

    internal var statsRefresherForTesting: ((Context) -> Unit)? = null

    internal val isCoreProcessBound: Boolean
        get() = coreAttached && bridge.isAvailable

    private val liveBufferLock = Any()
    private val liveBuffer = ArrayDeque<DnsLogEntity>(LIVE_LOG_MEMORY_CAP)
    private val pendingTrimCount = AtomicInteger(0)
    private val diskLogQueue = BoundedLogQueue<DnsLogEntity>(2048)
    private val diskLogWriteLock = Any()
    private val localTotalQueries = AtomicLong(0L)
    private val localBlockedQueries = AtomicLong(0L)
    private val lastStatsWriteMs = AtomicLong(0L)

    private val _stats = MutableStateFlow(AdBlockStats())
    val stats: StateFlow<AdBlockStats> = _stats.asStateFlow()

    private val _liveLogs = MutableStateFlow<List<DnsLogEntity>>(emptyList())
    val liveLogs: StateFlow<List<DnsLogEntity>> = _liveLogs.asStateFlow()

    private val _isUpdating = MutableStateFlow(false)
    val isUpdating: StateFlow<Boolean> = _isUpdating.asStateFlow()

    private val _lastUpdateMessage = MutableStateFlow<String?>(null)
    val lastUpdateMessage: StateFlow<String?> = _lastUpdateMessage.asStateFlow()


    private val _pausedUntilMs = MutableStateFlow(0L)
    val pausedUntilMs: StateFlow<Long> = _pausedUntilMs.asStateFlow()

    @Volatile
    private var temporaryPauseJob: Job? = null

    /**
     * Replaces the Go engine bridge (for JUnit tests).
     */
    fun setEngineBridgeForTesting(testBridge: AdBlockEngineBridge) {
        bridge = testBridge
    }

    internal fun setCoreAttachedForTesting(attached: Boolean) {
        coreAttached = attached
    }

    fun resetForTesting() {
        bridge = MobileReflectionBridge
        coreAttached = false
        broadcastSenderForTesting = null
        statsRefresherForTesting = null
        localTotalQueries.set(0L)
        localBlockedQueries.set(0L)
        diskLogQueue.reset()
        appliedGeneration = ""
        ruleLoadFailed = false
        lastStatsWriteMs.set(0L)
        synchronized(liveBufferLock) { liveBuffer.clear() }
        _liveLogs.value = emptyList()
        _stats.value = AdBlockStats()
        _isUpdating.value = false
        _lastUpdateMessage.value = null
        temporaryPauseJob?.cancel()
        temporaryPauseJob = null
        _pausedUntilMs.value = 0L
    }

    /**
     * Runs on the :bg main thread before Android can bind the VPN or deliver widget updates.
     * Keep database work off this thread. BoxInstance prepares rules before accepting traffic.
     */
    fun attachCoreRuntime(context: Context, engineBridge: AdBlockEngineBridge? = null) {
        val appContext = context.applicationContext
        engineBridge?.let {
            if (bridge !== it) appliedGeneration = ""
            bridge = it
        }
        coreAttached = true
        registerCoreReceiver(appContext)
        bridge.setLogCallback { domain, blocked, reason, timestampMs ->
            onCoreDnsQuery(appContext, domain, blocked, reason, timestampMs)
        }
        scope.launch {
            runCatching {
                val db = AdBlockDatabase.getInstance(appContext)
                FilterListSeeder.seedIfNeeded(appContext, db)
                AdBlockUpdateWorker.schedulePeriodic(appContext)
                if (isEnabled() && db.filterListDao().getEnabled().any { it.lastUpdated == 0L }) {
                    AdBlockUpdateWorker.enqueueNow(appContext)
                } else if (isEnabled()) {
                    // Warm only once per compiler revision. Startup still validates live inputs under the same lock.
                    val prefs = appContext.getSharedPreferences("adblock_warmup", Context.MODE_PRIVATE)
                    if (prefs.getString("compiler", null) != FilterListUpdater.COMPILER_VERSION) {
                        FilterListUpdater.ensureCompiledFilesExist(appContext, db) { index, total, name ->
                            compileProgress(appContext, index, total, name)
                        }
                        prefs.edit().putString("compiler", FilterListUpdater.COMPILER_VERSION).apply()
                    }
                }
            }.onFailure { Logs.w("AdBlock scheduling or warmup failed", it) }
        }
    }

    /** Called synchronously on the core dispatcher, after the service reports Connecting. */
    internal fun prepareForStart(
        context: Context,
        enabled: Boolean = isEnabled(),
        result: ((String) -> Unit)? = null,
        progress: ((String) -> Unit)? = null,
    ) {
        if (!enabled) {
            bridge.setEnabled(false)
            return
        }
        progress?.invoke(context.getString(R.string.start_info_checking))
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            startObserver = progress
            seedAndSyncCore(context.applicationContext, enabledOverride = true, progress = progress, result = result)
        } finally {
            startObserver = null
            Logs.i("AdBlock startup preparation took ${android.os.SystemClock.elapsedRealtime() - started} ms")
        }
    }

    fun syncFromBinder(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        runCatching { DataStore.adblockEnable = enabled }
        seedAndSyncCore(appContext, enabledOverride = enabled)
    }

    fun clearStatsFromBinder(context: Context) {
        val appContext = context.applicationContext
        localTotalQueries.set(0L)
        localBlockedQueries.set(0L)
        if (isCoreProcessBound) {
            bridge.clearStats()
        }
        writeRuntimeStatsSnapshot(appContext)
        refreshStats(appContext)
    }

    fun isEnabled(): Boolean = runCatching { DataStore.adblockEnable }.getOrDefault(_stats.value.enabled)

    fun setEnabled(context: Context, enabled: Boolean) {
        if (enabled) {
            temporaryPauseJob?.cancel()
            temporaryPauseJob = null
            _pausedUntilMs.value = 0L
        }
        val appContext = context.applicationContext
        runCatching { DataStore.adblockEnable = enabled }
        _stats.value = _stats.value.copy(enabled = enabled)

        if (isCoreProcessBound) {
            if (enabled) {
                seedAndSyncCore(appContext, enabledOverride = true)
            } else {
                bridge.setEnabled(false)
                writeRuntimeStatsSnapshot(appContext)
                refreshStats(appContext)
            }
        } else {
            if (enabled) {
                val db = AdBlockDatabase.getInstance(appContext)
                FilterListSeeder.seedIfNeeded(appContext, db)
                FilterListUpdater.ensureCompiledFilesExist(appContext, db)
                sendCoreBroadcast(appContext, ACTION_ADBLOCK_RELOAD, true)
                if (db.filterListDao().getEnabled().any { it.lastUpdated == 0L } && !_isUpdating.value) {
                    updateAllListsNow(appContext)
                }
            } else {
                sendCoreBroadcast(appContext, ACTION_ADBLOCK_RELOAD, false)
            }
            refreshStats(appContext)
        }
    }

    fun presetListNames(level: String): Set<String> = when (level.uppercase()) {
        PROTECTION_BASIC -> setOf(
            "StevenBlack Unified",
            "AdGuard DNS filter",
            "Peter Lowe's Blocklist",
        )
        PROTECTION_STRICT -> setOf(
            "StevenBlack Unified",
            "AdGuard DNS filter",
            "EasyPrivacy",
            "EasyList",
            "Hagezi Pro",
            "Peter Lowe's Blocklist",
            "Dandelion Sprout's Anti-Malware List",
            "Phishing URL Blocklist",
            "URLhaus Malicious URL Blocklist",
            "Fanboy's Social Blocking List",
            "AdGuard Annoyances filter",
        )
        else -> setOf(
            "StevenBlack Unified",
            "AdGuard DNS filter",
            "EasyPrivacy",
            "Hagezi Normal",
            "Dandelion Sprout's Anti-Malware List",
        )
    }

    fun applyProtectionLevel(context: Context, level: String, onComplete: (() -> Unit)? = null) {
        val normalized = when (level.uppercase()) {
            PROTECTION_BASIC -> PROTECTION_BASIC
            PROTECTION_STRICT -> PROTECTION_STRICT
            else -> PROTECTION_STANDARD
        }
        val appContext = context.applicationContext
        runCatching { DataStore.adblockProtectionLevel = normalized }
        scope.launch {
            val db = AdBlockDatabase.getInstance(appContext)
            FilterListSeeder.seedIfNeeded(appContext, db)
            val targets = presetListNames(normalized)
            FilterListUpdater.withRuleLock(appContext) {
                val allLists = db.filterListDao().getAll()
                for (list in allLists) {
                    if (!list.isBuiltIn) continue
                    val shouldEnable = list.name in targets
                    if (list.enabled != shouldEnable) {
                        db.filterListDao().setEnabled(list.id, shouldEnable)
                    }
                }
            }
            val needsDownload = db.filterListDao().getEnabled().any {
                it.lastUpdated == 0L || !FilterListUpdater.rawFileForList(appContext, it.id).exists()
            }
            if (needsDownload && !_isUpdating.value) {
                _isUpdating.value = true
                try {
                    FilterListUpdater.updateAllEnabled(appContext, db)
                } finally {
                    _isUpdating.value = false
                }
            } else {
                FilterListUpdater.recompileFromDatabase(appContext, db)
            }
            hotReload(appContext)
            onComplete?.invoke()
        }
    }

    fun setBlockDohBypass(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        runCatching { DataStore.adblockBlockDohBypass = enabled }
        scope.launch {
            FilterListUpdater.recompileFromDatabase(appContext)
            hotReload(appContext)
        }
    }

    fun setUpdateSchedule(context: Context, intervalHours: Int, wifiOnly: Boolean) {
        val appContext = context.applicationContext
        runCatching {
            DataStore.adblockUpdateIntervalHours = intervalHours
            DataStore.adblockUpdateWifiOnly = wifiOnly
        }
        AdBlockUpdateWorker.schedulePeriodic(
            context = appContext,
            intervalHours = intervalHours.toLong(),
            wifiOnly = wifiOnly,
            replaceExisting = true,
        )
    }

    fun isLoggingEnabled(): Boolean = runCatching { DataStore.adblockLoggingEnabled }.getOrDefault(false)

    fun setLoggingEnabled(enabled: Boolean) {
        runCatching { DataStore.adblockLoggingEnabled = enabled }
        if (isCoreProcessBound) bridge.setDetailedLogging(enabled)
        else if (DataStore.serviceState.connected) scope.launch {
            runCatching { CoreServiceClient.callWithBindTimeout(3000) { it.syncAdblockDetailedLogging() } }
        }
    }

    fun syncDetailedLogging() = bridge.setDetailedLogging(isLoggingEnabled())

    fun temporaryAllowSupported(): Boolean = bridge.policyVersion >= 7

    suspend fun temporaryAllows(action: String, domain: String = "", pkg: String = "", seconds: Int = 0): Result<JSONArray> = try {
        val request = JSONObject().put("action", action).put("domain", domain).put("package", pkg).put("seconds", seconds)
        val reply = CoreServiceClient.callWithBindTimeout(3000) { it.adblockTemporaryAllow(request.toString()) }
        val result = JSONObject(reply)
        if (result.has("error")) error(result.optString("error"))
        Result.success(result.getJSONArray("entries"))
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        Result.failure(e)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    fun setLogRetentionDays(context: Context, days: Int) {
        val appContext = context.applicationContext
        val clamped = if (days in listOf(0, 1, 7, 30)) days else 7
        runCatching { DataStore.adblockLogRetentionDays = clamped }
        if (clamped > 0) {
            val cutoffMs = System.currentTimeMillis() - clamped.toLong() * 86_400_000L
            scope.launch {
                runCatching {
                    AdBlockDatabase.getInstance(appContext).dnsLogDao().deleteOlderThan(cutoffMs)
                }
                refreshStats(appContext)
            }
        }
    }

    fun pauseTemporarily(context: Context, durationMinutes: Int) {
        val appContext = context.applicationContext
        val mins = durationMinutes.coerceIn(1, 180)
        val resumeAt = System.currentTimeMillis() + mins * 60_000L
        temporaryPauseJob?.cancel()
        _pausedUntilMs.value = resumeAt
        setEnabled(appContext, false)
        temporaryPauseJob = scope.launch {
            delay(mins * 60_000L)
            _pausedUntilMs.value = 0L
            setEnabled(appContext, true)
        }
    }

    fun cancelTemporaryPause(context: Context) {
        temporaryPauseJob?.cancel()
        temporaryPauseJob = null
        _pausedUntilMs.value = 0L
        setEnabled(context.applicationContext, true)
    }

    /**
     * Checks whether [domain] matches any normalized domain line in [lines] (exact or parent suffix match).
     * Returns the matched rule or null.
     */
    internal fun matchDomainInLines(domain: String, lines: Sequence<String>): String? {
        val normalized = FilterParser.normalizeDomain(domain) ?: return null
        val candidates = buildList {
            var current = normalized
            while (current.contains('.')) {
                add(current)
                val dot = current.indexOf('.')
                if (dot < 0 || dot + 1 >= current.length) break
                current = current.substring(dot + 1)
            }
        }.toHashSet()
        for (rawLine in lines) {
            val rule = rawLine.trim().lowercase()
            if (rule.isNotEmpty() && !rule.startsWith("#") && rule in candidates) {
                return rule
            }
        }
        return null
    }

    private fun matchDomainInFile(domain: String, file: File, prefix: String = "", suffix: String = ""): String? {
        if (!file.exists()) return null
        return runCatching {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                val rules = reader.lineSequence()
                    .filter { it.startsWith(prefix) && it.endsWith(suffix) }
                    .map { it.removePrefix(prefix).removeSuffix(suffix) }
                matchDomainInLines(domain, rules)
            }
        }.getOrNull()
    }

    fun testDomain(context: Context, rawInput: String): DomainTestResult? {
        val normalized = FilterParser.normalizeDomain(rawInput) ?: return null
        return FilterListUpdater.withRuleLock(context) {
            val compiled = FilterListUpdater.readCompiledSummary(FilterListUpdater.compiledDir(context.applicationContext))
            fun match(file: File, verdict: DomainMatchVerdict, blocked: Boolean, prefix: String = "", suffix: String = ""): DomainTestResult? =
                matchDomainInFile(normalized, file, prefix, suffix)?.let {
                    val sources = if (verdict == DomainMatchVerdict.BLOCKED_AD || verdict == DomainMatchVerdict.BLOCKED_SECURITY) {
                        FilterListUpdater.sourcesForRule(compiled.adFile.parentFile!!, it, verdict == DomainMatchVerdict.BLOCKED_SECURITY)
                    } else emptyList()
                    DomainTestResult(normalized, blocked, verdict, it, sources)
                }

            match(compiled.customAllowFile, DomainMatchVerdict.ALLOWED_CUSTOM, false)
                ?: match(compiled.customBlockFile, DomainMatchVerdict.BLOCKED_CUSTOM, true)
                ?: match(compiled.whitelistFile, DomainMatchVerdict.ALLOWED_WHITELIST, false)
                ?: FilterListUpdater.securityMatch(compiled.securityFile, normalized)?.let {
                    DomainTestResult(normalized, true, DomainMatchVerdict.BLOCKED_SECURITY, it,
                        FilterListUpdater.sourcesForRule(compiled.adFile.parentFile!!, it, true, normalized))
                }
                ?: match(compiled.whitelistFile, DomainMatchVerdict.ALLOWED_WHITELIST, false, "@curated:")
                ?: match(compiled.whitelistFile, DomainMatchVerdict.ALLOWED_WHITELIST, false, "@@||", "^\$important")
                ?: match(compiled.whitelistFile, DomainMatchVerdict.BLOCKED_AD, true, "||", "^\$important")
                ?: match(compiled.whitelistFile, DomainMatchVerdict.ALLOWED_WHITELIST, false, "@@||", "^")
                ?: match(compiled.adFile, DomainMatchVerdict.BLOCKED_AD, true)
                ?: DomainTestResult(normalized, false, DomainMatchVerdict.ALLOWED_CLEAN, null)
        }
    }

    internal fun parseBulkRulesLines(rawText: String): List<CustomRuleEntity> {
        val seen = HashSet<String>()
        return buildList {
            for (rawLine in rawText.lineSequence()) {
                val parsed = FilterParser.parseLine(rawLine)
                for (item in parsed) {
                    val type = if (item.isAllow) CustomRuleType.ALLOW else CustomRuleType.BLOCK
                    val pattern = if (item.isAllow) "@@||${item.domain}^" else "||${item.domain}^"
                    if (seen.add(pattern)) {
                        add(
                            CustomRuleEntity(
                                pattern = pattern,
                                type = type,
                                enabled = true,
                            ),
                        )
                    }
                }
            }
        }
    }

    fun importBulkRules(context: Context, rawText: String): Int {
        val entries = parseBulkRulesLines(rawText)
        if (entries.isEmpty()) return 0
        val appContext = context.applicationContext
        val db = AdBlockDatabase.getInstance(appContext)
        FilterListUpdater.withRuleLock(appContext) {
            val dao = db.customRuleDao()
            for (entry in entries) {
                dao.insert(entry)
            }
            FilterListUpdater.recompileFromDatabase(appContext, db)
        }
        hotReload(appContext)
        return entries.size
    }

    fun exportConfigJson(context: Context): String {
        val appContext = context.applicationContext
        val db = AdBlockDatabase.getInstance(appContext)
        val customRules = db.customRuleDao().getAll()
        val userWhitelist = db.whitelistDao().getAll().filter { !it.isCuratedPassthrough }
        val customLists = db.filterListDao().getAll().filter { !it.isBuiltIn }

        return JSONObject().apply {
            put("version", 1)
            put("exportedAtMs", System.currentTimeMillis())
            put("protectionLevel", runCatching { DataStore.adblockProtectionLevel }.getOrDefault(PROTECTION_STANDARD))
            put("blockDohBypass", runCatching { DataStore.adblockBlockDohBypass }.getOrDefault(true))
            put("routingOnly", runCatching { DataStore.adblockRoutingOnly }.getOrDefault(false))
            put("cname", runCatching { DataStore.adblockCname }.getOrDefault(false))
            put(
                "customRules",
                JSONArray().apply {
                    customRules.forEach { r ->
                        put(
                            JSONObject().apply {
                                put("pattern", r.pattern)
                                put("type", r.type.name)
                                put("enabled", r.enabled)
                            },
                        )
                    }
                },
            )
            put(
                "whitelist",
                JSONArray().apply {
                    userWhitelist.forEach { w ->
                        put(
                            JSONObject().apply {
                                put("domain", w.domain)
                                put("enabled", w.enabled)
                                put("note", w.note)
                            },
                        )
                    }
                },
            )
            put(
                "customLists",
                JSONArray().apply {
                    customLists.forEach { l ->
                        put(
                            JSONObject().apply {
                                put("name", l.name)
                                put("url", l.url)
                                put("category", l.category.name)
                                put("enabled", l.enabled)
                            },
                        )
                    }
                },
            )
        }.toString(2)
    }

    fun resetToDefaults(context: Context, onComplete: (() -> Unit)? = null) {
        val appContext = context.applicationContext
        scope.launch {
            val db = AdBlockDatabase.getInstance(appContext)
            setLoggingEnabled(false)
            clearLogs(appContext)
            FilterListUpdater.withRuleLock(appContext) {
                val removed = db.filterListDao().getAll().filterNot { it.isBuiltIn }
                db.runInTransaction {
                    db.customRuleDao().clearAll()
                    db.whitelistDao().deleteUserWhitelist()
                    db.whitelistDao().setCuratedEnabled(true)
                    db.filterListDao().deleteCustomLists()
                    db.dnsLogDao().clearAll()
                }
                removed.forEach { FilterListUpdater.rawFileForList(appContext, it.id).delete() }
            }
            synchronized(liveBufferLock) { liveBuffer.clear() }
            _liveLogs.value = emptyList()
            localTotalQueries.set(0L)
            localBlockedQueries.set(0L)
            runCatching {
                DataStore.adblockProtectionLevel = PROTECTION_STANDARD
                DataStore.adblockBlockDohBypass = true
                DataStore.adblockRoutingOnly = false
                DataStore.adblockSrs = emptyList()
                DataStore.adblockCname = false
                DataStore.adblockLoggingEnabled = false
                DataStore.adblockLogRetentionDays = 7
                DataStore.adblockUpdateIntervalHours = 24
                DataStore.adblockUpdateWifiOnly = false
                DataStore.adblockBypassApps = emptyList()
            }
            if (isCoreProcessBound) {
                bridge.clearStats()
            } else {
                writeLocalClearedSnapshot(appContext)
                sendCoreBroadcast(appContext, ACTION_ADBLOCK_CLEAR_STATS, isEnabled())
            }
            applyProtectionLevel(appContext, PROTECTION_STANDARD) {
                onComplete?.invoke()
            }
        }
    }

    fun isAppBypassed(packageName: String): Boolean =
        runCatching { packageName in DataStore.adblockBypassApps }.getOrDefault(false)

    fun toggleBypassApp(context: Context, packageName: String, bypassed: Boolean) {
        runCatching {
            val current = DataStore.adblockBypassApps.toMutableSet()
            if (bypassed) current.add(packageName) else current.remove(packageName)
            DataStore.adblockBypassApps = current.toList().sorted()
        }
        hotReload(context.applicationContext)
    }

    fun cnameSupported(): Boolean = bridge.policyVersion >= 6

    fun setCnameUncloaking(context: Context, enabled: Boolean) {
        DataStore.adblockCname = enabled
        val appContext = context.applicationContext
        scope.launch { hotReload(appContext) }
    }

    fun hotReload(context: Context) {
        val appContext = context.applicationContext
        if (isCoreProcessBound) {
            seedAndSyncCore(appContext, enabledOverride = isEnabled())
        } else {
            refreshStats(appContext)
            sendCoreBroadcast(appContext, ACTION_ADBLOCK_RELOAD, isEnabled())
        }
    }

    fun toggleFilterList(context: Context, id: Long, enabled: Boolean) {
        val appContext = context.applicationContext
        scope.launch {
            val db = AdBlockDatabase.getInstance(appContext)
            FilterListUpdater.withRuleLock(appContext) {
                db.filterListDao().setEnabled(id, enabled)
                FilterListUpdater.recompileFromDatabase(appContext, db)
            }
            hotReload(appContext)
        }
    }

    fun addCustomFilterList(
        context: Context,
        name: String,
        url: String,
        category: FilterCategory = FilterCategory.CUSTOM,
        onComplete: ((Result<FilterListEntity>) -> Unit)? = null,
    ) {
        val appContext = context.applicationContext
        val cleanName = name.trim()
        val cleanUrl = url.trim()
        if (cleanName.isEmpty() || (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://"))) {
            onComplete?.invoke(Result.failure(IllegalArgumentException("Invalid filter list name or URL")))
            return
        }

        scope.launch {
            _isUpdating.value = true
            try {
                val db = AdBlockDatabase.getInstance(appContext)
                val entity = FilterListUpdater.withRuleLock(appContext) {
                    val existing = db.filterListDao().getByUrl(cleanUrl)
                    if (existing != null) {
                        val updated = existing.copy(name = cleanName, category = category, enabled = true)
                        db.filterListDao().update(updated)
                        updated
                    } else {
                        val inserted = FilterListEntity(
                            name = cleanName,
                            url = cleanUrl,
                            category = category,
                            enabled = true,
                            isBuiltIn = false,
                            description = "Custom filter list",
                        )
                        val id = db.filterListDao().insert(inserted)
                        inserted.copy(id = id)
                    }
                }

                FilterListUpdater.updateSingleList(appContext, db, entity)
                FilterListUpdater.recompileFromDatabase(appContext, db)
                hotReload(appContext)
                _lastUpdateMessage.value = "Downloaded $cleanName"
                onComplete?.invoke(Result.success(db.filterListDao().getById(entity.id) ?: entity))
            } catch (e: Exception) {
                Logs.w("Failed to add custom filter list", e)
                _lastUpdateMessage.value = e.message ?: "Failed to download filter list"
                onComplete?.invoke(Result.failure(e))
            } finally {
                _isUpdating.value = false
            }
        }
    }

    fun deleteCustomFilterList(context: Context, id: Long) {
        val appContext = context.applicationContext
        scope.launch {
            val db = AdBlockDatabase.getInstance(appContext)
            val target = db.filterListDao().getById(id) ?: return@launch
            if (target.isBuiltIn) return@launch
            FilterListUpdater.withRuleLock(appContext) {
                db.filterListDao().deleteById(id)
                runCatching { FilterListUpdater.rawFileForList(appContext, id).delete() }
                FilterListUpdater.recompileFromDatabase(appContext, db)
            }
            hotReload(appContext)
        }
    }

    fun acceptSmallerFilterList(context: Context, id: Long, reviewedCount: Int) {
        val appContext = context.applicationContext
        if (_isUpdating.value) return
        scope.launch {
            _isUpdating.value = true
            try {
                val db = AdBlockDatabase.getInstance(appContext)
                val current = db.filterListDao().getById(id) ?: return@launch
                if (!current.enabled || FilterListUpdater.reviewedRuleCount(current.lastError) != reviewedCount) return@launch
                FilterListUpdater.updateSingleList(appContext, db, current, reviewedCount)
                FilterListUpdater.ensureCompiledFilesExist(appContext, db)
                hotReload(appContext)
            } catch (e: Exception) {
                Logs.w("Reviewed AdBlock list download failed", e)
            } finally {
                _isUpdating.value = false
            }
        }
    }

    fun updateAllListsNow(context: Context, onComplete: ((FilterListUpdater.UpdateSummary?) -> Unit)? = null) {
        val appContext = context.applicationContext
        if (_isUpdating.value) return
        scope.launch {
            _isUpdating.value = true
            try {
                val summary = FilterListUpdater.updateAllEnabled(appContext)
                hotReload(appContext)
                _lastUpdateMessage.value = if (summary.failedLists.isEmpty()) {
                    "Updated ${summary.updatedCount} lists (${summary.compiled.totalBlockRules} rules)"
                } else {
                    "Updated ${summary.updatedCount}, ${summary.failedLists.size} failed"
                }
                onComplete?.invoke(summary)
            } catch (e: Exception) {
                Logs.w("AdBlock updateAllListsNow failed", e)
                _lastUpdateMessage.value = e.message ?: "Filter update failed"
                onComplete?.invoke(null)
            } finally {
                _isUpdating.value = false
            }
        }
    }

    fun addCustomRule(
        context: Context,
        rawPattern: String,
        requestedType: CustomRuleType = CustomRuleType.BLOCK,
    ): Boolean {
        val parsed = FilterParser.parseCustomRule(rawPattern, requestedType) ?: return false
        val appContext = context.applicationContext
        val db = AdBlockDatabase.getInstance(appContext)
        FilterListUpdater.withRuleLock(appContext) {
            db.customRuleDao().insert(
                CustomRuleEntity(
                    pattern = parsed.canonicalPattern,
                    type = parsed.type,
                    enabled = true,
                ),
            )
            FilterListUpdater.recompileFromDatabase(appContext, db)
        }
        hotReload(appContext)
        return true
    }

    fun toggleCustomRule(context: Context, id: Long, enabled: Boolean) {
        val appContext = context.applicationContext
        scope.launch {
            val db = AdBlockDatabase.getInstance(appContext)
            FilterListUpdater.withRuleLock(appContext) {
                db.customRuleDao().setEnabled(id, enabled)
                FilterListUpdater.recompileFromDatabase(appContext, db)
            }
            hotReload(appContext)
        }
    }

    fun deleteCustomRule(context: Context, id: Long) {
        val appContext = context.applicationContext
        scope.launch {
            val db = AdBlockDatabase.getInstance(appContext)
            FilterListUpdater.withRuleLock(appContext) {
                db.customRuleDao().deleteById(id)
                FilterListUpdater.recompileFromDatabase(appContext, db)
            }
            hotReload(appContext)
        }
    }

    fun addWhitelistDomain(context: Context, rawDomain: String, note: String = ""): Boolean {
        val domain = FilterParser.normalizeDomain(rawDomain) ?: return false
        val appContext = context.applicationContext
        val db = AdBlockDatabase.getInstance(appContext)
        FilterListUpdater.withRuleLock(appContext) {
            db.whitelistDao().upsert(
                WhitelistDomainEntity(
                    domain = domain,
                    isCuratedPassthrough = false,
                    enabled = true,
                    note = note.trim(),
                ),
            )
            FilterListUpdater.recompileFromDatabase(appContext, db)
        }
        hotReload(appContext)
        return true
    }

    fun toggleCuratedPassthrough(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        scope.launch {
            val db = AdBlockDatabase.getInstance(appContext)
            FilterListUpdater.withRuleLock(appContext) {
                db.whitelistDao().setCuratedEnabled(enabled)
                FilterListUpdater.recompileFromDatabase(appContext, db)
            }
            hotReload(appContext)
        }
    }

    fun toggleWhitelistDomain(context: Context, domain: String, enabled: Boolean) {
        val appContext = context.applicationContext
        scope.launch {
            val db = AdBlockDatabase.getInstance(appContext)
            FilterListUpdater.withRuleLock(appContext) {
                db.whitelistDao().setEnabled(domain, enabled)
                FilterListUpdater.recompileFromDatabase(appContext, db)
            }
            hotReload(appContext)
        }
    }

    fun deleteWhitelistDomain(context: Context, domain: String) {
        val appContext = context.applicationContext
        scope.launch {
            val db = AdBlockDatabase.getInstance(appContext)
            FilterListUpdater.withRuleLock(appContext) {
                db.whitelistDao().deleteByDomain(domain)
                FilterListUpdater.recompileFromDatabase(appContext, db)
            }
            hotReload(appContext)
        }
    }

    /**
     * 1-tap Allow from Live DNS Log: removes conflicting block rule (if any), adds `@@||domain^`,
     * recompiles custom_allow.txt, and hot-reloads Go engine immediately.
     */
    fun quickAllowDomain(context: Context, rawDomain: String): Boolean {
        val domain = FilterParser.normalizeDomain(rawDomain) ?: return false
        val appContext = context.applicationContext
        val db = AdBlockDatabase.getInstance(appContext)
        FilterListUpdater.withRuleLock(appContext) {
            db.customRuleDao().deleteByPattern("||$domain^")
            db.customRuleDao().deleteByPattern(domain)
            db.customRuleDao().deleteByPattern("*.$domain")
            db.customRuleDao().insert(
                CustomRuleEntity(
                    pattern = "@@||$domain^",
                    type = CustomRuleType.ALLOW,
                    enabled = true,
                ),
            )
            FilterListUpdater.recompileFromDatabase(appContext, db)
        }
        hotReload(appContext)
        return true
    }

    /**
     * 1-tap Block from Live DNS Log: removes conflicting allow rule/whitelist if any, adds `||domain^`,
     * recompiles custom_block.txt, and hot-reloads Go engine immediately.
     */
    fun quickBlockDomain(context: Context, rawDomain: String): Boolean {
        val domain = FilterParser.normalizeDomain(rawDomain) ?: return false
        val appContext = context.applicationContext
        val db = AdBlockDatabase.getInstance(appContext)
        FilterListUpdater.withRuleLock(appContext) {
            db.customRuleDao().deleteByPattern("@@||$domain^")
            db.whitelistDao().setEnabled(domain, false)
            db.customRuleDao().insert(
                CustomRuleEntity(
                    pattern = "||$domain^",
                    type = CustomRuleType.BLOCK,
                    enabled = true,
                ),
            )
            FilterListUpdater.recompileFromDatabase(appContext, db)
        }
        hotReload(appContext)
        return true
    }

    fun clearLogs(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            if (!isCoreProcessBound && DataStore.serviceState.connected) {
                runCatching {
                    CoreServiceClient.callWithBindTimeout(3000) { it.clearAdblockLogs() }
                }.onFailure { Logs.w("AdBlock log clear failed", it) }
            } else clearLogsInCore(appContext)
        }
    }

    fun clearLogsInCore(context: Context) {
        synchronized(diskLogWriteLock) {
            diskLogQueue.reset()
            synchronized(liveBufferLock) {
                liveBuffer.clear()
                _liveLogs.value = emptyList()
            }
            pendingTrimCount.set(0)
            AdBlockDatabase.getInstance(context).dnsLogDao().clearAll()
        }
    }

    fun clearStats(context: Context) {
        val appContext = context.applicationContext
        localTotalQueries.set(0L)
        localBlockedQueries.set(0L)
        if (isCoreProcessBound) {
            bridge.clearStats()
            writeRuntimeStatsSnapshot(appContext)
        } else {
            writeLocalClearedSnapshot(appContext)
            sendCoreBroadcast(appContext, ACTION_ADBLOCK_CLEAR_STATS, isEnabled())
        }
        refreshStats(appContext)
    }

    fun refreshStats(context: Context) {
        statsRefresherForTesting?.let {
            it(context)
            return
        }
        val appContext = context.applicationContext
        val db = AdBlockDatabase.getInstance(appContext)
        val compiled = FilterListUpdater.withRuleLock(appContext) {
            FilterListUpdater.readCompiledSummary(FilterListUpdater.compiledDir(appContext))
        }
        val lists = db.filterListDao().getAll()
        val lastUpdated = lists.maxOfOrNull { it.lastUpdated } ?: 0L

        val (total, blocked, bound) = readQueryCounters(appContext, db)
        val runtime = if (isCoreProcessBound) null else runCatching {
            JSONObject(File(appContext.filesDir, RUNTIME_STATS_FILE).readText())
        }.getOrNull()
        val loadedGeneration = if (isCoreProcessBound) appliedGeneration else runtime?.optString("generation").orEmpty()
        val failed = if (isCoreProcessBound) ruleLoadFailed else runtime?.optBoolean("rule_load_failed") == true
        _stats.value = AdBlockStats(
            enabled = isEnabled(),
            totalQueries = total,
            blockedQueries = blocked,
            adRuleCount = compiled.adCount,
            securityRuleCount = compiled.securityCount,
            whitelistCount = compiled.whitelistCount,
            customAllowCount = compiled.customAllowCount,
            customBlockCount = compiled.customBlockCount,
            lastUpdatedMs = lastUpdated,
            coreBound = bound || coreAttached,
            rulesPending = compiled.adFile.parentFile?.name != loadedGeneration,
            ruleLoadFailed = failed,
        )
    }

    internal fun onCoreDnsQuery(
        context: Context,
        domain: String,
        blocked: Boolean,
        reason: String,
        timestampMs: Long,
    ) {
        localTotalQueries.incrementAndGet()
        if (blocked) localBlockedQueries.incrementAndGet()

        if (isLoggingEnabled()) {
            val cleanDomain = domain.trim()
            if (cleanDomain.isNotEmpty()) {
                val details = AdblockLogDetails.decode(reason)
                val entry = DnsLogEntity(
                    domain = cleanDomain,
                    blocked = blocked,
                    blockReason = details?.reason ?: reason.trim(),
                    detailsJson = details?.toJson().orEmpty(),
                    timestampMs = if (timestampMs > 0L) timestampMs else System.currentTimeMillis(),
                )
                if (diskLogQueue.offer(entry)) {
                    scope.launch { drainLogs(context.applicationContext) }
                }
            }
        }

        // Throttle before scheduling IO. A native callback should never queue
        // a coroutine for every packet when logging is disabled.
        val now = android.os.SystemClock.elapsedRealtime()
        val previous = lastStatsWriteMs.get()
        if (now - previous >= 500L && lastStatsWriteMs.compareAndSet(previous, now)) {
            scope.launch { writeRuntimeStatsSnapshot(context) }
        }
    }

    private suspend fun drainLogs(context: Context) {
        while (true) {
            delay(25)
            val batch = diskLogQueue.take(128) ?: return
            runCatching {
                synchronized(diskLogWriteLock) {
                    if (!diskLogQueue.isCurrent(batch) || !isLoggingEnabled()) return@synchronized
                    val db = AdBlockDatabase.getInstance(context)
                    db.runInTransaction {
                        db.dnsLogDao().insertAll(batch.entries)
                        if (pendingTrimCount.addAndGet(batch.entries.size) >= DB_TRIM_INTERVAL) {
                            pendingTrimCount.set(0)
                            val retentionDays = runCatching { DataStore.adblockLogRetentionDays }.getOrDefault(7)
                            if (retentionDays > 0) {
                                db.dnsLogDao().deleteOlderThan(System.currentTimeMillis() - retentionDays.toLong() * 86_400_000L)
                            }
                            db.dnsLogDao().trimToCap(AdBlockDatabase.DNS_LOG_RING_CAPACITY)
                        }
                    }
                    synchronized(liveBufferLock) {
                        for (entry in batch.entries) {
                            if (liveBuffer.size >= LIVE_LOG_MEMORY_CAP) liveBuffer.removeLast()
                            liveBuffer.addFirst(entry)
                        }
                        _liveLogs.value = liveBuffer.toList()
                    }
                }
            }.onFailure { Logs.w("AdBlock log batch could not be written", it) }
        }
    }

    internal fun parseStatsJson(json: String?): Pair<Long, Long>? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            val total = when {
                obj.has("total_queries") -> obj.optLong("total_queries", 0L)
                obj.has("totalQueries") -> obj.optLong("totalQueries", 0L)
                obj.has("total") -> obj.optLong("total", 0L)
                obj.has("queries") -> obj.optLong("queries", 0L)
                else -> 0L
            }
            val blocked = when {
                obj.has("blocked_queries") -> obj.optLong("blocked_queries", 0L)
                obj.has("blockedQueries") -> obj.optLong("blockedQueries", 0L)
                obj.has("blocked") -> obj.optLong("blocked", 0L)
                else -> 0L
            }
            total.coerceAtLeast(0L) to blocked.coerceAtLeast(0L)
        }.getOrNull()
    }

    internal fun effectiveBypassPackages(selfPackageName: String, userBypassApps: Collection<String>): List<String> =
        (userBypassApps + selfPackageName).map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()

    internal fun syncEnginePolicy(packages: List<String>, enabled: Boolean) {
        bridge.setBypassPackages(packages)
        bridge.setEnabled(enabled)
    }

    @Volatile private var appliedGeneration: String = ""
    @Volatile private var ruleLoadFailed: Boolean = false

    @Volatile private var startObserver: ((String) -> Unit)? = null

    private fun compileProgress(context: Context, index: Int, total: Int, name: String) {
        startObserver?.invoke(if (index == total) context.getString(R.string.start_info_merging)
            else context.getString(R.string.start_info_processing, index + 1, total) +
                "\n" + name.substringBefore("://").replace('\n', ' ').take(64))
    }

    private fun seedAndSyncCore(context: Context, enabledOverride: Boolean, progress: ((String) -> Unit)? = null,
                                result: ((String) -> Unit)? = null) {
        val db = AdBlockDatabase.getInstance(context)
        FilterListSeeder.seedIfNeeded(context, db)
        _stats.value = _stats.value.copy(enabled = enabledOverride)
        FilterListUpdater.withRuleLock(context) {
            val prepared = runCatching {
                FilterListUpdater.ensureCompiledFilesExist(context, db) { index, total, name ->
                    compileProgress(context, index, total, name)
                }
            }
            ruleLoadFailed = prepared.isFailure
            prepared.exceptionOrNull()?.let { Logs.w("AdBlock compilation failed", it) }
            if (isCoreProcessBound) {
                val compiled = prepared.getOrNull() ?: runCatching {
                    val dir = FilterListUpdater.compiledDir(context, verifyDigest = true)
                    FilterListUpdater.readCompiledSummary(dir).takeIf { it.adFile.isFile && it.securityFile.isFile }
                }.getOrNull()
                val generation = compiled?.adFile?.parentFile?.name.orEmpty()
                val alreadyApplied = generation.startsWith("gen-") && generation == appliedGeneration
                if (compiled != null && !alreadyApplied) {
                    runCatching {
                        progress?.invoke(context.getString(R.string.start_info_loading, compiled.adCount + compiled.securityCount))
                        bridge.loadLists(
                            adFile = compiled.adFile.absolutePath,
                            securityFile = compiled.securityFile.absolutePath,
                            whitelistFile = compiled.whitelistFile.absolutePath,
                            customAllowFile = compiled.customAllowFile.absolutePath,
                            customBlockFile = compiled.customBlockFile.absolutePath,
                        )
                        if (bridge.policyVersion >= 4) {
                            appliedGeneration = compiled.adFile.parentFile?.name.orEmpty()
                        } else {
                            // Legacy cores retain plain block entries but cannot honor scoped/important exceptions.
                            ruleLoadFailed = true
                            Logs.w("AdBlock core needs a policy version 4 update")
                        }
                    }.onFailure {
                        ruleLoadFailed = true
                        Logs.w("AdBlock core rejected new rule generation", it)
                        runCatching {
                            FilterListUpdater.rollbackRejectedGeneration(context, compiled.adFile.parentFile?.name.orEmpty())
                        }.onFailure { error -> Logs.w("AdBlock generation rollback failed", error) }
                    }
                }
                bridge.setCnameEnabled(runCatching { DataStore.adblockCname }.getOrDefault(false))
                syncDetailedLogging()
                syncEnginePolicy(effectiveBypassPackages(context.packageName, DataStore.adblockBypassApps), enabledOverride)
                writeRuntimeStatsSnapshot(context)
                result?.invoke(if (ruleLoadFailed || compiled == null) context.getString(R.string.adblock_rule_load_failed)
                    else context.getString(R.string.start_info_ready_summary, compiled.adCount + compiled.securityCount))
            }
        }
        refreshStats(context)
    }

    private fun readQueryCounters(context: Context, db: AdBlockDatabase): Triple<Long, Long, Boolean> {
        if (isCoreProcessBound) {
            val parsed = parseStatsJson(bridge.statsJson())
            if (parsed != null) {
                val total = maxOf(parsed.first, localTotalQueries.get())
                val blocked = maxOf(parsed.second, localBlockedQueries.get())
                return Triple(total, blocked, true)
            }
            return Triple(localTotalQueries.get(), localBlockedQueries.get(), true)
        }

        val snapshot = readRuntimeStatsSnapshot(context)
        if (snapshot != null) {
            return snapshot
        }

        val total = db.dnsLogDao().countAll().toLong()
        val blocked = db.dnsLogDao().countBlocked().toLong()
        return Triple(total, blocked, false)
    }

    private fun writeRuntimeStatsSnapshot(context: Context) {
        val file = File(context.filesDir, RUNTIME_STATS_FILE).apply { parentFile?.mkdirs() }
        val parsed = parseStatsJson(bridge.statsJson())
        val total = maxOf(parsed?.first ?: 0L, localTotalQueries.get())
        val blocked = maxOf(parsed?.second ?: 0L, localBlockedQueries.get())
        val obj = JSONObject().apply {
            put("total_queries", total)
            put("blocked_queries", blocked)
            put("core_bound", isCoreProcessBound)
            put("generation", appliedGeneration)
            put("rule_load_failed", ruleLoadFailed)
            put("dropped_log_events", diskLogQueue.droppedCount())
            put("updated_at_ms", System.currentTimeMillis())
        }
        runCatching {
            val tmp = File.createTempFile("adblock-stats-", ".tmp", file.parentFile)
            try {
                tmp.writeText(obj.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(file)) android.system.Os.rename(tmp.absolutePath, file.absolutePath)
            } finally {
                tmp.delete()
            }
        }
    }

    private fun writeLocalClearedSnapshot(context: Context) {
        val file = File(context.filesDir, RUNTIME_STATS_FILE).apply { parentFile?.mkdirs() }
        val obj = JSONObject().apply {
            put("total_queries", 0L)
            put("blocked_queries", 0L)
            put("core_bound", false)
            put("updated_at_ms", System.currentTimeMillis())
        }
        runCatching { file.writeText(obj.toString(), Charsets.UTF_8) }
    }

    private fun readRuntimeStatsSnapshot(context: Context): Triple<Long, Long, Boolean>? {
        val file = File(context.filesDir, RUNTIME_STATS_FILE)
        if (!file.exists()) return null
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            Triple(
                obj.optLong("total_queries", 0L).coerceAtLeast(0L),
                obj.optLong("blocked_queries", 0L).coerceAtLeast(0L),
                obj.optBoolean("core_bound", false),
            )
        }.getOrNull()
    }

    private fun sendCoreBroadcast(context: Context, action: String, enabled: Boolean) {
        broadcastSenderForTesting?.let { sender ->
            sender(context, action, enabled)
            return
        }
        val activeBinder = runCatching { SagerConnection.activeService }.getOrNull()
        if (activeBinder != null) {
            val sentViaBinder = runCatching {
                when (action) {
                    ACTION_ADBLOCK_RELOAD -> activeBinder.reloadAdBlock(enabled)
                    ACTION_ADBLOCK_CLEAR_STATS -> activeBinder.clearAdBlockStats()
                }
                true
            }.getOrDefault(false)
            if (sentViaBinder) return
        }
        runCatching {
            val intent = Intent(action).apply {
                setPackage(context.packageName)
                putExtra(EXTRA_ENABLED, enabled)
            }
            context.sendBroadcast(intent)
        }
    }

    private fun registerCoreReceiver(context: Context) {
        if (receiverRegistered) return
        synchronized(this) {
            if (receiverRegistered) return
            receiverRegistered = true
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    when (intent.action) {
                        ACTION_ADBLOCK_RELOAD -> {
                            val enabled = intent.getBooleanExtra(EXTRA_ENABLED, isEnabled())
                            scope.launch {
                                seedAndSyncCore(ctx.applicationContext, enabledOverride = enabled)
                            }
                        }
                        ACTION_ADBLOCK_CLEAR_STATS -> {
                            localTotalQueries.set(0L)
                            localBlockedQueries.set(0L)
                            if (isCoreProcessBound) {
                                bridge.clearStats()
                            }
                            writeRuntimeStatsSnapshot(ctx.applicationContext)
                            refreshStats(ctx.applicationContext)
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(ACTION_ADBLOCK_RELOAD)
                addAction(ACTION_ADBLOCK_CLEAR_STATS)
            }
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
    }
}
