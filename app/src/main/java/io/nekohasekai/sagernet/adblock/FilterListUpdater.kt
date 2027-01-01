package io.nekohasekai.sagernet.adblock

import android.content.Context
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.appRequestsViaProxy
import io.nekohasekai.sagernet.ktx.newHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import okio.buffer
import okio.source
import org.json.JSONObject
import java.util.TreeSet

object FilterListUpdater {

    const val AD_DOMAINS_FILE = "ad_domains.txt"
    const val SECURITY_DOMAINS_FILE = "security_domains.txt"
    const val WHITELIST_FILE = "whitelist.txt"
    const val CUSTOM_ALLOW_FILE = "custom_allow.txt"
    const val CUSTOM_BLOCK_FILE = "custom_block.txt"

    const val DOH_BYPASS_ASSET_PATH = "adblock/blocklist_doh.txt"
    const val BASELINE_ADS_ASSET_PATH = "adblock/baseline_ads.txt"

    private const val MAX_FILTER_BYTES = 50L * 1024L * 1024L
    private const val MAX_LINE_BYTES = 64L * 1024L
    private const val SUSPICIOUS_DROP_PREFIX = "LIST_SHRINK:"
    internal fun reviewedRuleCount(error: String): Int? =
        error.takeIf { it.startsWith(SUSPICIOUS_DROP_PREFIX) }
            ?.removePrefix(SUSPICIOUS_DROP_PREFIX)?.substringBefore('/')?.toIntOrNull()?.takeIf { it > 0 }

    internal const val COMPILER_VERSION = "compiler-6"
    private const val CACHE_HEADER = "# V4War filter cache 2 "
    private val requiredFiles = listOf(AD_DOMAINS_FILE, SECURITY_DOMAINS_FILE, WHITELIST_FILE, CUSTOM_ALLOW_FILE, CUSTOM_BLOCK_FILE)
    private val lockDepth = ThreadLocal<Int>()
    private val generationPattern = Regex("gen-[a-f0-9-]+")

    @Synchronized
    internal fun <T> withRuleLock(context: Context, action: () -> T): T {
        if ((lockDepth.get() ?: 0) > 0) return action()
        val file = File(context.filesDir, "adblock/write.lock")
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { access ->
            access.channel.lock().use {
                lockDepth.set(1)
                try {
                    return action()
                } finally {
                    lockDepth.remove()
                }
            }
        }
    }

    private fun compiledRoot(context: Context): File =
        File(context.filesDir, "adblock/compiled-v2").apply { mkdirs() }

    private fun generationNames(root: File): List<String> =
        File(root, "current").takeIf { it.isFile }?.readLines().orEmpty()
            .filter { it.matches(generationPattern) }.take(2)

    // The caller has verified the active generation (or just published it) under the write lock.
    // A malformed pointer or fallback to the previous generation must not trigger deletion.
    internal fun cleanupObsoleteGenerations(context: Context, verifiedActive: File) {
        check((lockDepth.get() ?: 0) > 0)
        val root = compiledRoot(context)
        val names = runCatching { File(root, "current").readLines() }.getOrNull() ?: return
        if (names.size !in 1..2 || names.distinct().size != names.size ||
            names.any { !it.matches(generationPattern) } || File(root, names.first()) != verifiedActive) return

        runCatching {
            File(context.filesDir, "adblock/compiled").deleteRecursively()
            root.listFiles()?.filter { it.isDirectory && it.name.matches(generationPattern) && it.name !in names }
                ?.forEach { it.deleteRecursively() }
        }
    }

    private fun digest(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val bytes = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(bytes)
                if (n < 0) break
                md.update(bytes, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun validGeneration(dir: File, verifyDigest: Boolean): Boolean = runCatching {
        val manifest = JSONObject(File(dir, "manifest.json").readText())
        val names = manifest.keys().asSequence().filter { it != "version" && it != "inputs" }.toList()
        manifest.getInt("version") == 1 && requiredFiles.all { it in names } && names.all { name ->
            require(name in requiredFiles || name == "sources.json" || name.matches(Regex("source-[0-9]+[.]txt")))
            val entry = manifest.getJSONObject(name)
            val file = File(dir, name)
            file.isFile && entry.getLong("bytes") == file.length() && (!verifyDigest || entry.getString("sha256") == digest(file))
        }
    }.getOrDefault(false)

    private fun replaceFile(source: File, target: File) {
        if (source.renameTo(target)) return
        if (System.getProperty("java.vm.name") == "Dalvik") {
            android.system.Os.rename(source.absolutePath, target.absolutePath)
        } else {
            java.nio.file.Files.move(source.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    internal fun writeManifest(dir: File): JSONObject = JSONObject().put("version", 1).apply {
        dir.listFiles()?.filter { it.isFile && it.name != "manifest.json" }?.sortedBy { it.name }?.forEach { file ->
            val name = file.name
            val entry = JSONObject().put("bytes", file.length()).put("sha256", digest(file))
            if (name in requiredFiles) entry.put("count", countLines(file, name == WHITELIST_FILE))
            put(name, entry)
        }
    }


    data class CompiledFiles(
        val adFile: File,
        val securityFile: File,
        val whitelistFile: File,
        val customAllowFile: File,
        val customBlockFile: File,
        val adCount: Int,
        val securityCount: Int,
        val whitelistCount: Int,
        val customAllowCount: Int,
        val customBlockCount: Int,
    ) {
        val totalBlockRules: Int get() = adCount + securityCount + customBlockCount
    }

    data class UpdateSummary(
        val updatedCount: Int,
        val failedLists: List<Pair<String, String>>,
        val compiled: CompiledFiles,
        val retryableFailures: Int = 0,
    )

    fun rawDir(context: Context): File =
        File(context.filesDir, "adblock/raw").apply { mkdirs() }

    fun compiledDir(context: Context, verifyDigest: Boolean = false): File {
        val root = compiledRoot(context)
        return generationNames(root).map { File(root, it) }.firstOrNull { validGeneration(it, verifyDigest) } ?: root
    }

    fun rawFileForList(context: Context, listId: Long): File =
        File(rawDir(context), "list_$listId.txt")

    private fun inputFingerprint(
        context: Context,
        lists: List<FilterListEntity>,
        customRules: List<CustomRuleEntity>,
        whitelist: List<WhitelistDomainEntity>,
        includeDoh: Boolean,
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            md.update(value.toByteArray(Charsets.UTF_8))
            md.update(0.toByte())
        }
        add(COMPILER_VERSION)
        add(includeDoh.toString())
        lists.sortedBy { it.id }.forEach { list ->
            add(list.id.toString())
            add(list.name)
            add(list.url)
            add(list.category.name)
            val file = rawFileForList(context, list.id)
            val metadata = cacheMetadata(file, list.url.trim())
            add(metadata?.optString("sha256") ?: if (file.isFile) digest(file) else "missing")
        }
        customRules.sortedBy { it.id }.forEach { add(it.pattern)
            add(it.type.name) }
        whitelist.sortedBy { it.domain }.forEach { add(it.domain)
            add(it.isCuratedPassthrough.toString()) }
        add(loadAssetDomains(context, BASELINE_ADS_ASSET_PATH).joinToString("\n"))
        if (includeDoh) add(loadAssetDomains(context, DOH_BYPASS_ASSET_PATH).joinToString("\n"))
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun ensureCompiledFilesExist(
        context: Context,
        db: AdBlockDatabase = AdBlockDatabase.getInstance(context),
        onList: ((Int, Int, String) -> Unit)? = null,
    ): CompiledFiles =
        withRuleLock(context) {
            val dir = compiledDir(context, verifyDigest = true)
            val fingerprint = inputFingerprint(context, db.filterListDao().getEnabled(), db.customRuleDao().getEnabled(),
                db.whitelistDao().getAll().filter { it.enabled }, runCatching { DataStore.adblockBlockDohBypass }.getOrDefault(true))
            val stored = runCatching { JSONObject(File(dir, "manifest.json").readText()).optString("inputs") }.getOrNull()
            if (dir != compiledRoot(context) && stored == fingerprint) {
                cleanupObsoleteGenerations(context, dir)
                readCompiledSummary(dir)
            } else recompileFromDatabase(context, db, onList)
        }

    internal fun rollbackRejectedGeneration(context: Context, rejected: String) = withRuleLock(context) {
        val root = compiledRoot(context)
        val names = generationNames(root)
        if (names.firstOrNull() != rejected) return@withRuleLock
        val previous = names.getOrNull(1)?.takeIf { validGeneration(File(root, it), true) } ?: return@withRuleLock
        val pointer = File.createTempFile("rollback-", ".tmp", root)
        try {
            pointer.outputStream().use { it.write(previous.toByteArray()); it.fd.sync() }
            replaceFile(pointer, File(root, "current"))
        } finally {
            pointer.delete()
        }
    }

    fun readCompiledSummary(compiledDirectory: File): CompiledFiles {
        val adFile = File(compiledDirectory, AD_DOMAINS_FILE)
        val secFile = File(compiledDirectory, SECURITY_DOMAINS_FILE)
        val wlFile = File(compiledDirectory, WHITELIST_FILE)
        val allowFile = File(compiledDirectory, CUSTOM_ALLOW_FILE)
        val blockFile = File(compiledDirectory, CUSTOM_BLOCK_FILE)
        val manifest = runCatching { JSONObject(File(compiledDirectory, "manifest.json").readText()) }.getOrNull()
        fun count(file: File): Int = manifest?.optJSONObject(file.name)?.takeIf { it.has("count") }?.optInt("count")
            ?: countLines(file, file.name == WHITELIST_FILE)
        return CompiledFiles(
            adFile = adFile,
            securityFile = secFile,
            whitelistFile = wlFile,
            customAllowFile = allowFile,
            customBlockFile = blockFile,
            adCount = count(adFile),
            securityCount = count(secFile),
            whitelistCount = count(wlFile),
            customAllowCount = count(allowFile),
            customBlockCount = count(blockFile),
        )
    }

    fun updateAllEnabled(
        context: Context,
        db: AdBlockDatabase = AdBlockDatabase.getInstance(context),
    ): UpdateSummary {
        FilterListSeeder.seedIfNeeded(context, db)
        val enabledLists = db.filterListDao().getEnabled()
        var updatedCount = 0
        var retryableFailures = 0
        val failures = ArrayList<Pair<String, String>>()

        for (list in enabledLists) {
            try {
                updateSingleList(context, db, list)
                updatedCount++
            } catch (e: Exception) {
                if (e is RetryableFilterException) retryableFailures++
                val msg = safeError(e)
                Logs.w("AdBlock list update failed for ${list.name}: $msg")
                failures.add(list.name to msg)
            }
        }

        val compiled = ensureCompiledFilesExist(context, db)
        return UpdateSummary(
            updatedCount = updatedCount,
            failedLists = failures,
            compiled = compiled,
            retryableFailures = retryableFailures,
        )
    }

    internal fun conditionalRequest(url: String, userAgent: String, metadata: JSONObject?): Request =
        Request.Builder().url(url).header("User-Agent", userAgent).apply {
            metadata?.optString("etag")?.takeIf { it.isNotEmpty() }?.let { header("If-None-Match", it) }
            metadata?.optString("lastModified")?.takeIf { it.isNotEmpty() }?.let { header("If-Modified-Since", it) }
        }.build()

    internal fun validateResponse(request: Request, hasValidCache: () -> Boolean, execute: (Request) -> Response): Response {
        val response = execute(request)
        if (response.code != 304) return response
        val cacheValid = try {
            hasValidCache()
        } catch (e: Exception) {
            response.close()
            throw e
        }
        if (cacheValid) return response
        response.close()
        return execute(request.newBuilder().removeHeader("If-None-Match").removeHeader("If-Modified-Since").build())
    }

    internal fun cacheMetadata(file: File, url: String): JSONObject? = runCatching {
        file.source().buffer().use { source ->
            val header = source.readUtf8LineStrict(MAX_LINE_BYTES)
            if (!header.startsWith(CACHE_HEADER)) return null
            val metadata = JSONObject(header.removePrefix(CACHE_HEADER))
            if (metadata.optString("url") != url) return null
            val md = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(32 * 1024)
            var bytes = 0L
            while (true) {
                val n = source.read(buffer)
                if (n < 0) break
                bytes += n
                if (bytes > MAX_FILTER_BYTES) return null
                md.update(buffer, 0, n)
            }
            val checksum = md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            metadata.takeIf { it.optString("sha256") == checksum && bytes > 0 }
        }
    }.getOrNull()

    internal fun parseDownload(file: File): FilterParser.ParsedFilterFile =
        file.source().buffer().use { source ->
            val lines = sequence {
                while (!source.exhausted()) {
                    val newline = source.indexOf(10.toByte(), 0, MAX_LINE_BYTES + 1)
                    if (newline < 0 && source.buffer.size > MAX_LINE_BYTES) throw IOException("Filter line exceeds 64 KiB")
                    yield(source.readUtf8Line() ?: break)
                }
            }
            FilterParser.parseLines(lines)
        }

    private fun qualityJson(parsed: FilterParser.ParsedFilterFile): String = JSONObject()
        .put("dataLines", parsed.dataLines).put("supportedLines", parsed.supportedLines)
        .put("duplicateRules", parsed.duplicateRules).put("uniqueRules", parsed.totalRules)
        .put("skipped", JSONObject(parsed.skipped)).toString()

    fun updateSingleList(
        context: Context,
        db: AdBlockDatabase,
        list: FilterListEntity,
        reviewedCount: Int? = null,
    ): Int {
        val url = list.url.trim()
        require(url.startsWith("http://") || url.startsWith("https://")) { "Unsupported filter URL scheme" }
        val dao = db.filterListDao()
        val rawFile = rawFileForList(context, list.id)
        val (old, expectedUpdated) = withRuleLock(context) {
            cacheMetadata(rawFile, url) to (dao.getById(list.id)?.lastUpdated ?: list.lastUpdated)
        }
        val request = conditionalRequest(url, io.nekohasekai.sagernet.ktx.appUserAgent(), old)
        val viaProxy = appRequestsViaProxy()
        val bodyFile = File.createTempFile("filter-", ".download", rawFile.parentFile)
        val staged = File.createTempFile("filter-", ".cache", rawFile.parentFile)
        try {
            val response = validateResponse(request, {
                old != null && withRuleLock(context) { cacheMetadata(rawFile, url) != null }
            }) { executeRequest(it, viaProxy) }
            return response.use {
                fun currentList(): FilterListEntity {
                    val current = dao.getById(list.id)
                    if (current == null || current.url.trim() != url || !current.enabled) throw IOException("Filter list changed during download")
                    return current
                }
                val now = System.currentTimeMillis()
                if (it.code == 304 && old != null) {
                    return@use withRuleLock(context) {
                        val current = currentList()
                        if (current.lastUpdated != expectedUpdated || cacheMetadata(rawFile, url) == null) {
                            throw IOException("Filter cache changed during validation")
                        }
                        if (old.has("quality") && current.lastUpdated != old.optLong("downloadedAt")) {
                            val quality = old.getString("quality")
                            val count = old.getInt("ruleCount")
                            dao.updateDownload(list.id, current.url, count, old.getLong("downloadedAt"), now, quality)
                            count
                        } else {
                            dao.updateCheck(list.id, current.url, now, "")
                            current.ruleCount
                        }
                    }
                }
                if (it.code == 429 || it.code in 500..599) throw RetryableFilterException("HTTP ${it.code}")
                if (it.code != 200) throw IOException("HTTP ${it.code}")
                val body = it.body ?: throw IOException("Empty response body")
                if (body.contentLength() > MAX_FILTER_BYTES) throw IOException("Filter list exceeds 50 MiB")
                if (body.contentType()?.subtype?.equals("html", ignoreCase = true) == true) throw IOException("HTML filter response")
                body.byteStream().use { input ->
                    bodyFile.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var bytes = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            bytes += n
                            if (bytes > MAX_FILTER_BYTES) throw IOException("Filter list exceeds 50 MiB")
                            output.write(buffer, 0, n)
                        }
                    }
                }
                val preview = bodyFile.source().buffer().use { source ->
                    source.readByteArray(minOf(bodyFile.length(), 4096)).toString(Charsets.UTF_8).trimStart().lowercase()
                }
                if (preview.startsWith("<!doctype html") || preview.startsWith("<html") || preview.startsWith("<head") ||
                    preview.startsWith("<body")) throw IOException("HTML filter response")
                val parsed = parseDownload(bodyFile)
                val count = parsed.totalRules
                val current = currentList()
                if (count == 0) throw IOException("Filter list contains no supported rules")
                if (current.lastUpdated > 0 && current.ruleCount >= 1000 &&
                    count.toLong() * 10 < current.ruleCount.toLong() * 3 && count != reviewedCount) {
                    throw IOException("$SUSPICIOUS_DROP_PREFIX$count/${current.ruleCount}")
                }
                val bodyDigest = digest(bodyFile)
                val downloadedAt = if (old?.optString("sha256") == bodyDigest && current.lastUpdated > 0) current.lastUpdated else now
                val quality = qualityJson(parsed)
                val metadata = JSONObject().put("url", url).put("etag", it.header("ETag").orEmpty())
                    .put("lastModified", it.header("Last-Modified").orEmpty()).put("sha256", bodyDigest)
                    .put("downloadedAt", downloadedAt).put("ruleCount", count).put("quality", quality)
                staged.outputStream().use { out ->
                    out.write((CACHE_HEADER + metadata.toString() + "\n").toByteArray(Charsets.UTF_8))
                    bodyFile.inputStream().use { input -> input.copyTo(out) }
                    out.fd.sync()
                }
                // Verify the entity again under the database transaction before publishing.
                withRuleLock(context) {
                    db.runInTransaction {
                        val latest = currentList()
                        if (latest.lastUpdated != expectedUpdated) throw IOException("Newer filter update already installed")
                        replaceFile(staged, rawFile)
                        val updatedQuality = if (downloadedAt == current.lastUpdated && current.qualityJson.isNotBlank()) current.qualityJson else quality
                        dao.updateDownload(list.id, current.url, count, downloadedAt, now, updatedQuality)
                    }
                }
                count
            }
        } catch (e: Exception) {
            withRuleLock(context) {
                if (dao.getById(list.id)?.lastUpdated == expectedUpdated) {
                    dao.updateCheck(list.id, list.url, System.currentTimeMillis(), safeError(e))
                }
            }
            throw e
        } finally {
            bodyFile.delete()
            staged.delete()
        }
    }

    fun recompileFromDatabase(
        context: Context,
        db: AdBlockDatabase = AdBlockDatabase.getInstance(context),
        onList: ((Int, Int, String) -> Unit)? = null,
    ): CompiledFiles = withRuleLock(context) {
        val enabledLists = db.filterListDao().getEnabled()
        val customRules = db.customRuleDao().getEnabled()
        val activeWhitelist = db.whitelistDao().getAll().filter { it.enabled }
        val whitelistDomains = activeWhitelist.filterNot { it.isCuratedPassthrough }.map { it.domain }
        val includeDoh = runCatching { DataStore.adblockBlockDohBypass }.getOrDefault(true)
        val dohDomains = if (includeDoh) loadAssetDomains(context, DOH_BYPASS_ASSET_PATH) else emptyList()
        val baselineAds = loadAssetDomains(context, BASELINE_ADS_ASSET_PATH)
        val root = compiledRoot(context)
        val previous = compiledDir(context, verifyDigest = true)
        val fingerprint = inputFingerprint(context, enabledLists, customRules, activeWhitelist, includeDoh)
        val candidate = File(root, "gen-${UUID.randomUUID()}")
        var published = false
        try {
            val compiled = compileLists(
                compiledDirectory = candidate,
                onList = onList,
                enabledLists = enabledLists,
                rawFileProvider = { list ->
                    val file = rawFileForList(context, list.id)
                    if (file.isFile) {
                        val header = file.bufferedReader().use { it.readLine().orEmpty() }
                        if (header.startsWith(CACHE_HEADER) && cacheMetadata(file, list.url.trim()) == null) {
                            throw IOException("Cached filter is invalid: ${list.name}")
                        }
                    }
                    file
                },
                customRules = customRules,
                whitelistDomains = whitelistDomains,
                dohBypassDomains = dohDomains,
                baselineAdsDomains = if (enabledLists.any { it.category != FilterCategory.SECURITY }) baselineAds else emptyList(),
                curatedWhitelistDomains = activeWhitelist.filter { it.isCuratedPassthrough }.map { it.domain },
            )
            val manifest = writeManifest(candidate).put("inputs", fingerprint)
            fun updateContributions() {
                val sources = JSONObject(File(candidate, "sources.json").readText())
                for (list in enabledLists) {
                    val source = sources.optJSONObject(list.id.toString()) ?: continue
                    if (list.qualityJson.isBlank()) continue
                    val quality = JSONObject(list.qualityJson).put("uniqueContribution", source.optInt("uniqueContribution"))
                    db.filterListDao().updateQuality(list.id, list.url, list.lastUpdated, quality.toString())
                }
            }
            if (previous != root && File(previous, "manifest.json").readText() == manifest.toString()) {
                updateContributions()
                candidate.deleteRecursively()
                cleanupObsoleteGenerations(context, previous)
                return@withRuleLock readCompiledSummary(previous)
            }
            File(candidate, "manifest.json").outputStream().use {
                it.write(manifest.toString().toByteArray())
                it.fd.sync()
            }
            val pointer = File.createTempFile("current-", ".tmp", root)
            try {
                pointer.outputStream().use {
                    it.write(listOfNotNull(candidate.name, previous.name.takeIf { previous != root }).joinToString("\n").toByteArray())
                    it.fd.sync()
                }
                replaceFile(pointer, File(root, "current"))
                published = true
            } finally {
                pointer.delete()
            }
            runCatching { updateContributions() }.onFailure { Logs.w("AdBlock contribution update failed", it) }
            cleanupObsoleteGenerations(context, candidate)
            compiled
        } catch (e: Exception) {
            if (!published) candidate.deleteRecursively()
            throw e
        }
    }

    /**
     * Pure JVM compiler: parses raw cached lists, deduplicates across categories, merges custom rules and whitelist,
     * and atomically writes the 5 compiled domain files expected by Go `AdblockLoadLists`.
     */
    fun compileLists(
        compiledDirectory: File,
        enabledLists: List<FilterListEntity>,
        rawFileProvider: (FilterListEntity) -> File,
        customRules: List<CustomRuleEntity>,
        whitelistDomains: List<String>,
        dohBypassDomains: Collection<String> = emptyList(),
        baselineAdsDomains: Collection<String> = emptyList(),
        curatedWhitelistDomains: Collection<String> = emptyList(),
        onList: ((Int, Int, String) -> Unit)? = null,
    ): CompiledFiles {
        compiledDirectory.mkdirs()

        // The common case (a plain ad block) needs just one entry for both
        // engine output and attribution, even across overlapping subscriptions.
        val adOwners = HashMap<String, Long>()
        val adDomains = adOwners.keys
        val importantDomains = HashSet<String>()
        val securityDomains = TreeSet<String>()
        val scopedSecurityDomains = TreeSet<String>()
        val scopedSecurityRules = TreeSet<String>()
        val whitelist = TreeSet<String>()
        val customAllow = TreeSet<String>()
        val customBlock = TreeSet<String>()

        val modifiers = HashMap<String, Long>()
        val securityOwners = HashMap<String, Long>()
        val sources = JSONObject()
        val shared = -1L
        fun recordOwner(owners: HashMap<String, Long>, rule: String, id: Long) {
            val previous = owners.putIfAbsent(rule, id)
            if (previous != null && previous != shared && previous != id) owners[rule] = shared
        }
        val active = enabledLists.filter { it.enabled }.sortedBy { it.id }
        for ((index, list) in active.withIndex()) {
            onList?.invoke(index, active.size, list.name)
            val rawFile = rawFileProvider(list)
            val parsed = FilterParser.parseFile(rawFile)
            val security = list.category == FilterCategory.SECURITY
            val scoped = security && parsed.allowDomains.isNotEmpty()
            // Parser sets are already unique. Sort references once for deterministic output.
            val sourceRules = ArrayList<String>(parsed.blockDomains.size + parsed.allowDomains.size)
            for (domain in parsed.blockDomains) {
                val important = domain in parsed.importantBlocks
                val rule = if (important) "||$domain^\$important" else domain
                sourceRules.add(rule)
                when {
                    security -> {
                        recordOwner(securityOwners, rule, list.id)
                        if (scoped) {
                            scopedSecurityDomains.add(domain)
                            val kind = if (important) "important-block" else "block"
                            scopedSecurityRules.add("@scope:${list.id}:$kind:$domain")
                        } else securityDomains.add(domain)
                    }
                    important -> {
                        recordOwner(modifiers, rule, list.id)
                        importantDomains.add(domain)
                        whitelist.add(rule)
                    }
                    else -> recordOwner(adOwners, domain, list.id)
                }
            }
            for (domain in parsed.allowDomains) {
                val important = domain in parsed.importantAllows
                val rule = "@@||$domain^" + if (important) "\$important" else ""
                sourceRules.add(rule)
                if (security) {
                    recordOwner(securityOwners, rule, list.id)
                    val kind = if (important) "important-allow" else "allow"
                    scopedSecurityRules.add("@scope:${list.id}:$kind:$domain")
                } else {
                    recordOwner(modifiers, rule, list.id)
                    whitelist.add(rule)
                }
            }
            sourceRules.sort()
            writeSetAtomically(File(compiledDirectory, "source-${list.id}.txt"), sourceRules)
            sources.put(list.id.toString(), JSONObject().put("name", list.name).put("category", list.category.name)
                .put("rules", sourceRules.size))
        }
        onList?.invoke(active.size, active.size, "")
        val contributions = sequenceOf(adOwners, modifiers, securityOwners)
            .flatMap { it.values.asSequence() }.filter { it != shared }.groupingBy { it }.eachCount()
        // Important blocks also need a plain engine entry for legacy cores.
        for (domain in importantDomains) adOwners[domain] = shared
        sources.keys().forEach { id ->
            sources.getJSONObject(id).put("uniqueContribution", contributions[id.toLong()] ?: 0)
        }
        writeSetAtomically(File(compiledDirectory, "sources.json"), listOf(sources.toString()))

        // Fall back to curated baseline ad/tracker domains before remote lists finish downloading.
        if (adDomains.isEmpty() && baselineAdsDomains.isNotEmpty()) {
            for (domain in baselineAdsDomains) {
                FilterParser.normalizeDomain(domain)?.let { adOwners[it] = shared }
            }
        }

        if (dohBypassDomains.isNotEmpty()) {
            for (domain in dohBypassDomains) {
                FilterParser.normalizeDomain(domain)?.let { adOwners[it] = shared }
            }
        }

        for (rawDomain in curatedWhitelistDomains) {
            FilterParser.normalizeDomain(rawDomain)?.let { whitelist.add("@curated:$it") }
        }

        for (rawDomain in whitelistDomains) {
            FilterParser.normalizeDomain(rawDomain)?.let { whitelist.add(it) }
        }

        for (rule in customRules) {
            if (!rule.enabled) continue
            val parsed = FilterParser.parseCustomRule(rule.pattern, rule.type) ?: continue
            if (parsed.type == CustomRuleType.ALLOW) {
                customAllow.add(parsed.domain)
            } else {
                customBlock.add(parsed.domain)
            }
        }

        val adFile = File(compiledDirectory, AD_DOMAINS_FILE)
        val securityFile = File(compiledDirectory, SECURITY_DOMAINS_FILE)
        val whitelistFile = File(compiledDirectory, WHITELIST_FILE)
        val customAllowFile = File(compiledDirectory, CUSTOM_ALLOW_FILE)
        val customBlockFile = File(compiledDirectory, CUSTOM_BLOCK_FILE)

        writeSetAtomically(adFile, adDomains.sorted())
        // Plain entries preserve security blocking with older core versions. The new
        // core applies scoped-only markers and then evaluates each source independently.
        val securityEntries = TreeSet(securityDomains)
        securityEntries.addAll(scopedSecurityDomains)
        for (domain in scopedSecurityDomains) {
            if (domain !in securityDomains) scopedSecurityRules.add("@scoped-only:$domain")
        }
        securityEntries.addAll(scopedSecurityRules)
        writeSetAtomically(securityFile, securityEntries)
        writeSetAtomically(whitelistFile, whitelist)
        writeSetAtomically(customAllowFile, customAllow)
        writeSetAtomically(customBlockFile, customBlock)

        return CompiledFiles(
            adFile = adFile,
            securityFile = securityFile,
            whitelistFile = whitelistFile,
            customAllowFile = customAllowFile,
            customBlockFile = customBlockFile,
            adCount = adDomains.size,
            securityCount = securityEntries.count { !it.startsWith('@') },
            whitelistCount = whitelist.count { !it.startsWith("||") },
            customAllowCount = customAllow.size,
            customBlockCount = customBlock.size,
        )
    }

    internal fun securityMatch(file: File, domain: String): String? {
        if (!file.isFile) return null
        val parents = generateSequence(domain) { it.substringAfter('.', "").ifEmpty { null } }.toSet()
        val plain = HashSet<String>()
        val scopedOnly = HashSet<String>()
        val scopes = LinkedHashMap<String, MutableMap<String, MutableSet<String>>>()
        file.useLines { lines ->
            for (line in lines) {
                when {
                    line.startsWith("@scoped-only:") -> {
                        val candidate = line.removePrefix("@scoped-only:")
                        if (candidate in parents) scopedOnly.add(candidate)
                    }
                    line.startsWith("@scope:") -> {
                        val parts = line.split(':', limit = 4)
                        if (parts.size == 4 && parts[3] in parents) {
                            scopes.getOrPut(parts[1]) { linkedMapOf() }
                                .getOrPut(parts[2]) { linkedSetOf() }.add(parts[3])
                        }
                    }
                    line in parents -> plain.add(line)
                }
            }
        }
        parents.firstOrNull { it in plain && it !in scopedOnly }?.let { return it }
        for (rules in scopes.values) {
            if (!rules["important-allow"].isNullOrEmpty()) continue
            parents.firstOrNull { it in rules["important-block"].orEmpty() }?.let { return it }
            if (rules["allow"].isNullOrEmpty()) {
                parents.firstOrNull { it in rules["block"].orEmpty() }?.let { return it }
            }
        }
        return null
    }

    internal fun sourcesForLoggedRule(context: Context, details: AdblockLogDetails, query: String): List<String>? {
        if (details.rule.isEmpty() || details.reason !in setOf("ad", "security")) return emptyList()
        return withRuleLock(context) {
            val root = compiledRoot(context)
            val generation = details.generation.takeIf { it in generationNames(root) } ?: return@withRuleLock null
            val directory = File(root, generation)
            if (!validGeneration(directory, verifyDigest = true)) return@withRuleLock null
            sourcesForRule(directory, details.rule, details.reason == "security", details.cnameTarget.ifEmpty { query })
        }
    }

    internal fun sourcesForRule(directory: File, domain: String, security: Boolean, queryDomain: String = domain): List<String> = runCatching {
        val index = JSONObject(File(directory, "sources.json").readText())
        index.keys().asSequence().mapNotNull { id ->
            val source = index.getJSONObject(id)
            if ((source.getString("category") == FilterCategory.SECURITY.name) != security) return@mapNotNull null
            val parents = generateSequence(queryDomain) { it.substringAfter('.', "").ifEmpty { null } }.toSet()
            val matches = File(directory, "source-$id.txt").useLines { lines ->
                var normalBlock = false
                var importantBlock = false
                var normalAllow = false
                var importantAllow = false
                for (line in lines) {
                    when {
                        line == domain -> normalBlock = true
                        line == "||$domain^\$important" -> importantBlock = true
                        security && line.startsWith("@@||") && line.endsWith("^\$important") ->
                            importantAllow = importantAllow || line.removePrefix("@@||").removeSuffix("^\$important") in parents
                        security && line.startsWith("@@||") && line.endsWith("^") ->
                            normalAllow = normalAllow || line.removePrefix("@@||").removeSuffix("^") in parents
                    }
                }
                !importantAllow && (importantBlock || (normalBlock && !normalAllow))
            }
            source.getString("name").takeIf { matches }
        }.sorted().toList()
    }.getOrDefault(emptyList())

    private fun writeSetAtomically(target: File, domains: Collection<String>) {
        val tmp = File.createTempFile(target.name, ".tmp", target.parentFile)
        try {
            tmp.outputStream().use { output ->
                val writer = output.bufferedWriter(Charsets.UTF_8)
                for (domain in domains) {
                    writer.write(domain)
                    writer.newLine()
                }
                writer.flush()
                output.fd.sync()
            }
            replaceFile(tmp, target)
        } finally {
            tmp.delete()
        }
    }

    private fun safeError(error: Exception): String =
        (error.message ?: error.javaClass.simpleName)
            .replace(Regex("https?://[^\\s]+"), "[URL]").take(200)

    private class RetryableFilterException(message: String, cause: Throwable? = null) : IOException(message, cause)

    private fun executeRequest(request: Request, viaProxy: Boolean): Response {
        if ((DataStore.netUseProxy || DataStore.killSwitch) && !DataStore.serviceState.connected) {
            throw RetryableFilterException("Filter update requires an active proxy")
        }
        return try {
            newHttpClient(viaProxy = viaProxy, timeoutSeconds = 45).newCall(request).execute()
        } catch (e: IOException) {
            throw RetryableFilterException("Filter download failed: ${e.javaClass.simpleName}", e)
        }
    }

    private fun loadAssetDomains(context: Context, assetPath: String): List<String> {
        return runCatching {
            context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { reader ->
                val out = ArrayList<String>()
                reader.forEachLine { line ->
                    for (entry in FilterParser.parseLine(line)) {
                        if (!entry.isAllow) out.add(entry.domain)
                    }
                }
                out
            }
        }.getOrDefault(emptyList())
    }

    private fun countLines(file: File, excludeImportantBlocks: Boolean = false): Int {
        if (!file.exists() || !file.isFile) return 0
        var count = 0
        file.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { if (it.isNotBlank() && (!excludeImportantBlocks || !it.startsWith("||")) &&
                    (file.name != SECURITY_DOMAINS_FILE || !it.startsWith('@'))) count++ }
        }
        return count
    }
}
