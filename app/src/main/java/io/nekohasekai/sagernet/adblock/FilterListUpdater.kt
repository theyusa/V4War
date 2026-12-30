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
    )

    fun rawDir(context: Context): File =
        File(context.filesDir, "adblock/raw").apply { mkdirs() }

    fun compiledDir(context: Context): File =
        File(context.filesDir, "adblock/compiled-v2").apply { mkdirs() }

    fun rawFileForList(context: Context, listId: Long): File =
        File(rawDir(context), "list_$listId.txt")

    fun ensureCompiledFilesExist(context: Context, db: AdBlockDatabase = AdBlockDatabase.getInstance(context)): CompiledFiles {
        val dir = compiledDir(context)
        val required = listOf(AD_DOMAINS_FILE, SECURITY_DOMAINS_FILE, WHITELIST_FILE, CUSTOM_ALLOW_FILE, CUSTOM_BLOCK_FILE)
        val allExist = required.all { File(dir, it).exists() }
        val adNonEmpty = File(dir, AD_DOMAINS_FILE).length() > 0L
        if (allExist && adNonEmpty) {
            return readCompiledSummary(dir)
        }
        return recompileFromDatabase(context, db)
    }

    fun readCompiledSummary(compiledDirectory: File): CompiledFiles {
        val adFile = File(compiledDirectory, AD_DOMAINS_FILE)
        val secFile = File(compiledDirectory, SECURITY_DOMAINS_FILE)
        val wlFile = File(compiledDirectory, WHITELIST_FILE)
        val allowFile = File(compiledDirectory, CUSTOM_ALLOW_FILE)
        val blockFile = File(compiledDirectory, CUSTOM_BLOCK_FILE)
        return CompiledFiles(
            adFile = adFile,
            securityFile = secFile,
            whitelistFile = wlFile,
            customAllowFile = allowFile,
            customBlockFile = blockFile,
            adCount = countLines(adFile),
            securityCount = countLines(secFile),
            whitelistCount = countLines(wlFile),
            customAllowCount = countLines(allowFile),
            customBlockCount = countLines(blockFile),
        )
    }

    fun updateAllEnabled(
        context: Context,
        db: AdBlockDatabase = AdBlockDatabase.getInstance(context),
    ): UpdateSummary {
        FilterListSeeder.seedIfNeeded(context, db)
        val enabledLists = db.filterListDao().getEnabled()
        var updatedCount = 0
        val failures = ArrayList<Pair<String, String>>()

        for (list in enabledLists) {
            try {
                updateSingleList(context, db, list)
                updatedCount++
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                Logs.w("AdBlock list update failed for ${list.name}: $msg")
                failures.add(list.name to msg)
            }
        }

        val compiled = recompileFromDatabase(context, db)
        return UpdateSummary(
            updatedCount = updatedCount,
            failedLists = failures,
            compiled = compiled,
        )
    }

    fun updateSingleList(
        context: Context,
        db: AdBlockDatabase,
        list: FilterListEntity,
    ): Int {
        val url = list.url.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw IllegalArgumentException("Unsupported filter URL scheme")
        }

        val primaryViaProxy = runCatching { appRequestsViaProxy() }.getOrDefault(false)
        val rawFile = rawFileForList(context, list.id)
        val tmpFile = File(rawFile.parentFile, "${rawFile.name}.tmp")
        var totalRules = 0

        executeWithFallback(url, primaryViaProxy).use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("Empty response body")
            val contentLength = body.contentLength()
            if (contentLength > MAX_FILTER_BYTES) {
                throw IOException("Filter list exceeds ${MAX_FILTER_BYTES / (1024 * 1024)} MB limit")
            }

            var bytesRead = 0L
            val parsedBlocks = LinkedHashSet<String>()
            val parsedAllows = LinkedHashSet<String>()

            body.byteStream().bufferedReader(Charsets.UTF_8).use { reader ->
                reader.forEachLine { line ->
                    bytesRead += line.length + 1
                    if (bytesRead > MAX_FILTER_BYTES) {
                        throw IOException("Filter list stream exceeds size limit")
                    }
                    for (entry in FilterParser.parseLine(line)) {
                        if (entry.isAllow) parsedAllows.add(entry.domain)
                        else parsedBlocks.add(entry.domain)
                    }
                }
            }

            totalRules = parsedBlocks.size + parsedAllows.size
            if (totalRules == 0) throw IOException("Filter list contains no supported rules")
            if (list.ruleCount >= 1000 && totalRules.toLong() * 10 < list.ruleCount.toLong() * 3) {
                throw IOException("Filter list unexpectedly lost more than 70% of its rules")
            }

            tmpFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                for (domain in parsedBlocks) {
                    writer.write(domain)
                    writer.newLine()
                }
                for (domain in parsedAllows) {
                    writer.write("@@||")
                    writer.write(domain)
                    writer.write("^")
                    writer.newLine()
                }
            }
        }

        if (!tmpFile.renameTo(rawFile)) {
            tmpFile.copyTo(rawFile, overwrite = true)
            tmpFile.delete()
        }

        db.filterListDao().updateSyncStats(
            id = list.id,
            ruleCount = totalRules,
            lastUpdated = System.currentTimeMillis(),
        )
        return totalRules
    }

    fun recompileFromDatabase(
        context: Context,
        db: AdBlockDatabase = AdBlockDatabase.getInstance(context),
    ): CompiledFiles {
        val enabledLists = db.filterListDao().getEnabled()
        val customRules = db.customRuleDao().getEnabled()
        val activeWhitelist = db.whitelistDao().getAll().filter { it.enabled }
        val whitelistDomains = activeWhitelist.filterNot { it.isCuratedPassthrough }.map { it.domain }
        val includeDoh = runCatching { DataStore.adblockBlockDohBypass }.getOrDefault(true)
        val dohDomains = if (includeDoh) loadAssetDomains(context, DOH_BYPASS_ASSET_PATH) else emptyList()
        val baselineAds = loadAssetDomains(context, BASELINE_ADS_ASSET_PATH)
        return compileLists(
            compiledDirectory = compiledDir(context),
            enabledLists = enabledLists,
            rawFileProvider = { list -> rawFileForList(context, list.id) },
            customRules = customRules,
            whitelistDomains = whitelistDomains,
            dohBypassDomains = dohDomains,
            baselineAdsDomains = if (enabledLists.any { it.category != FilterCategory.SECURITY }) baselineAds else emptyList(),
            curatedWhitelistDomains = activeWhitelist.filter { it.isCuratedPassthrough }.map { it.domain },
        )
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
    ): CompiledFiles {
        compiledDirectory.mkdirs()

        val adDomains = TreeSet<String>()
        val securityDomains = TreeSet<String>()
        val whitelist = TreeSet<String>()
        val customAllow = TreeSet<String>()
        val customBlock = TreeSet<String>()

        for (list in enabledLists) {
            if (!list.enabled) continue
            val rawFile = rawFileProvider(list)
            val parsed = FilterParser.parseFile(rawFile)
            val targetSet = if (list.category == FilterCategory.SECURITY) securityDomains else adDomains
            if (list.category == FilterCategory.SECURITY) {
                // Exceptions from a security list may only remove entries in that list.
                targetSet.addAll(parsed.blockDomains.filterNot { domain ->
                    generateSequence(domain) { it.substringAfter('.', "").ifEmpty { null } }
                        .any { it in parsed.allowDomains }
                })
            } else {
                targetSet.addAll(parsed.blockDomains)
                whitelist.addAll(parsed.allowDomains.map { "@@||$it^" })
            }
        }

        // Fall back to curated baseline ad/tracker domains before remote lists finish downloading.
        if (adDomains.isEmpty() && baselineAdsDomains.isNotEmpty()) {
            for (domain in baselineAdsDomains) {
                FilterParser.normalizeDomain(domain)?.let { adDomains.add(it) }
            }
        }

        if (dohBypassDomains.isNotEmpty()) {
            for (domain in dohBypassDomains) {
                FilterParser.normalizeDomain(domain)?.let { adDomains.add(it) }
            }
        }

        for (rawDomain in curatedWhitelistDomains) {
            FilterParser.normalizeDomain(rawDomain)?.let { whitelist.add("@@||$it^") }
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

        writeSetAtomically(adFile, adDomains)
        writeSetAtomically(securityFile, securityDomains)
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
            securityCount = securityDomains.size,
            whitelistCount = whitelist.size,
            customAllowCount = customAllow.size,
            customBlockCount = customBlock.size,
        )
    }

    private fun writeSetAtomically(target: File, domains: Collection<String>) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
            for (domain in domains) {
                writer.write(domain)
                writer.newLine()
            }
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun executeWithFallback(url: String, primaryViaProxy: Boolean): Response {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", io.nekohasekai.sagernet.ktx.appUserAgent())
            .build()
        return try {
            val primary = newHttpClient(viaProxy = primaryViaProxy, timeoutSeconds = 45)
                .newCall(request)
                .execute()
            if (primary.isSuccessful) {
                primary
            } else {
                primary.close()
                newHttpClient(viaProxy = !primaryViaProxy, timeoutSeconds = 45)
                    .newCall(request)
                    .execute()
            }
        } catch (e: IOException) {
            Logs.w("AdBlock download failed viaProxy=$primaryViaProxy for $url, retrying direct/proxy: ${e.message}")
            newHttpClient(viaProxy = !primaryViaProxy, timeoutSeconds = 45)
                .newCall(request)
                .execute()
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

    private fun countLines(file: File): Int {
        if (!file.exists() || !file.isFile) return 0
        var count = 0
        file.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { if (it.isNotBlank()) count++ }
        }
        return count
    }
}
