package io.nekohasekai.sagernet.adblock

import java.io.BufferedReader
import java.io.File
import java.net.IDN

object FilterParser {

    data class ParsedLine(
        val domain: String,
        val isAllow: Boolean,
        val important: Boolean = false,
    )

    data class ParsedCustomRule(
        val canonicalPattern: String,
        val domain: String,
        val type: CustomRuleType,
    )

    data class ParsedFilterFile(
        val blockDomains: LinkedHashSet<String>,
        val allowDomains: LinkedHashSet<String>,
        val importantBlocks: Set<String> = emptySet(),
        val importantAllows: Set<String> = emptySet(),
        val dataLines: Int = 0,
        val supportedLines: Int = 0,
        val skipped: Map<String, Int> = emptyMap(),
        val duplicateRules: Int = 0,
    ) {
        val totalRules: Int get() = blockDomains.size + allowDomains.size
    }

    private val IGNORED_HOSTS = setOf(
        "localhost",
        "localhost.localdomain",
        "local",
        "broadcasthost",
        "ip6-localhost",
        "ip6-loopback",
        "ip6-localnet",
        "ip6-mcastprefix",
        "ip6-allnodes",
        "ip6-allrouters",
        "ip6-allhosts",
    )

    private val HOSTS_PREFIXES = setOf("0.0.0.0", "127.0.0.1", "::1", "::")

    private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val DOMAIN_LABEL_REGEX = Regex("""^[a-z0-9_](?:[a-z0-9_-]{0,61}[a-z0-9_])?$""")
    private val ALLOWED_ABP_MODIFIERS = setOf("important", "all")

    fun normalizeDomain(raw: String): String? {
        var s = raw.trim().removePrefix("\uFEFF").lowercase()
        if (s.isEmpty()) return null
        if (s.startsWith("*.")) s = s.substring(2)
        if (s.startsWith(".")) s = s.substring(1)
        while (s.endsWith(".")) s = s.dropLast(1)
        if (s.any { it.code > 127 }) {
            s = runCatching { IDN.toASCII(s, IDN.USE_STD3_ASCII_RULES).lowercase() }.getOrNull() ?: return null
        }
        if (s.isEmpty() || s.length > 253) return null
        if (s in IGNORED_HOSTS) return null
        if (IPV4_REGEX.matches(s) || s.contains(':')) return null
        if (!s.contains('.')) return null

        val labels = s.split('.')
        if (labels.any { it.isEmpty() || !DOMAIN_LABEL_REGEX.matches(it) }) return null
        // TLD must not be all-numeric
        if (labels.last().all { it.isDigit() }) return null
        return s
    }

    fun parseLine(rawLine: String): List<ParsedLine> {
        val trimmed = rawLine.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("#") || trimmed.startsWith("!") || trimmed.startsWith("[")) {
            return emptyList()
        }
        // Ignore cosmetic / HTML / scriptlet rules
        if (trimmed.contains("##") || trimmed.contains("#@#") || trimmed.contains("#?#") || trimmed.contains("#$#")) {
            return emptyList()
        }
        // Ignore regex rules
        if (trimmed.startsWith("/") && trimmed.endsWith("/")) {
            return emptyList()
        }

        // AdBlock Plus / AdGuard DNS syntax: @@||domain^ or ||domain^
        if (trimmed.startsWith("@@||") || trimmed.startsWith("||")) {
            val isAllow = trimmed.startsWith("@@||")
            var body = if (isAllow) trimmed.substring(4) else trimmed.substring(2)
            var important = false
            val dollarIdx = body.indexOf('$')
            if (dollarIdx >= 0) {
                val modifiersRaw = body.substring(dollarIdx + 1)
                body = body.substring(0, dollarIdx)
                val modifiers = modifiersRaw.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                if (modifiers.isEmpty() || modifiers.any { it !in ALLOWED_ABP_MODIFIERS }) {
                    return emptyList()
                }
                important = "important" in modifiers
            }
            // An ABP domain anchor without a separator can also match a longer hostname.
            if (!body.endsWith("^")) return emptyList()
            if (body.endsWith("^")) body = body.dropLast(1)
            // Skip path/query/port rules since DNS blocker matches domains only
            if (body.contains('/') || body.contains('?') || body.contains('*') || body.contains('^')) {
                return emptyList()
            }
            val domain = normalizeDomain(body) ?: return emptyList()
            return listOf(ParsedLine(domain = domain, isAllow = isAllow, important = important))
        }

        // Ignore URL anchor rules such as |http://...
        if (trimmed.startsWith("|") || trimmed.startsWith("@@|")) {
            return emptyList()
        }

        // Strip inline # comment for hosts / plain domain lines
        val withoutComment = trimmed.substringBefore('#').trim()
        if (withoutComment.isEmpty()) return emptyList()

        val tokens = withoutComment.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        if (tokens[0] in HOSTS_PREFIXES) {
            if (tokens.size < 2) return emptyList()
            return tokens.drop(1).mapNotNull { token ->
                normalizeDomain(token)?.let { ParsedLine(domain = it, isAllow = false) }
            }
        }

        if (tokens.size == 1) {
            val token = tokens[0]
            if (token.contains('/') || token.contains('$')) return emptyList()
            val domain = normalizeDomain(token) ?: return emptyList()
            return listOf(ParsedLine(domain = domain, isAllow = false))
        }

        return emptyList()
    }

    fun parseStream(reader: BufferedReader): ParsedFilterFile = parseLines(reader.lineSequence())

    internal fun parseLines(lines: Sequence<String>): ParsedFilterFile {
        val blockDomains = LinkedHashSet<String>()
        val allowDomains = LinkedHashSet<String>()
        val importantBlocks = LinkedHashSet<String>()
        val importantAllows = LinkedHashSet<String>()
        val disabled = HashSet<ParsedLine>()
        val skipped = linkedMapOf<String, Int>()
        var dataLines = 0
        var supportedLines = 0
        var duplicates = 0
        for (line in lines) {
            val trimmed = line.trim().removePrefix("\uFEFF")
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!") || trimmed.startsWith("[")) continue
            dataLines++
            val dollar = trimmed.lastIndexOf('$')
            // A hosts comment containing "badfilter" must never cancel a block.
            if (dollar >= 0 && (trimmed.startsWith("||") || trimmed.startsWith("@@||"))) {
                val modifiers = trimmed.substring(dollar + 1).split(',').map { it.trim().lowercase() }
                if ("badfilter" in modifiers) {
                    val activeModifiers = modifiers.filterNot { it == "badfilter" }
                    val target = trimmed.substring(0, dollar) +
                        if (activeModifiers.isEmpty()) "" else "$" + activeModifiers.joinToString(",")
                    val rule = parseLine(target).singleOrNull()
                    if (rule != null) {
                        disabled.add(rule)
                        supportedLines++
                        continue
                    }
                }
            }
            val parsed = parseLine(trimmed)
            if (parsed.isEmpty()) {
                val reason = when {
                    trimmed.contains("##") || trimmed.contains("#@#") || trimmed.contains("#?#") || trimmed.contains("#$#") -> "cosmetic"
                    trimmed.startsWith("/") -> "regex"
                    trimmed.contains('$') -> "modifier"
                    trimmed.contains('/') || trimmed.contains('|') || trimmed.contains('^') -> "pattern"
                    else -> "invalid_domain"
                }
                skipped[reason] = (skipped[reason] ?: 0) + 1
                continue
            }
            supportedLines++
            for (entry in parsed) {
                val target = when {
                    entry.isAllow && entry.important -> importantAllows
                    entry.isAllow -> allowDomains
                    entry.important -> importantBlocks
                    else -> blockDomains
                }
                if (!target.add(entry.domain)) duplicates++
            }
        }
        for (entry in disabled) {
            when {
                entry.isAllow && entry.important -> importantAllows.remove(entry.domain)
                entry.isAllow -> allowDomains.remove(entry.domain)
                entry.important -> importantBlocks.remove(entry.domain)
                else -> blockDomains.remove(entry.domain)
            }
        }
        blockDomains.addAll(importantBlocks)
        allowDomains.addAll(importantAllows)
        return ParsedFilterFile(blockDomains, allowDomains, importantBlocks, importantAllows,
            dataLines, supportedLines, skipped, duplicates)
    }

    fun parseFile(file: File): ParsedFilterFile {
        if (!file.exists() || !file.isFile) {
            return ParsedFilterFile(LinkedHashSet(), LinkedHashSet())
        }
        return file.bufferedReader(Charsets.UTF_8).use { parseStream(it) }
    }

    /**
     * Parses a user-entered custom rule supporting `||domain^`, `@@||domain^`, `*.domain`, and plain `domain`.
     */
    fun parseCustomRule(rawPattern: String, requestedType: CustomRuleType = CustomRuleType.BLOCK): ParsedCustomRule? {
        val trimmed = rawPattern.trim()
        if (trimmed.isEmpty() || trimmed.contains(' ') || trimmed.contains('/') || trimmed.contains('\n')) {
            return null
        }

        val lower = trimmed.lowercase()
        val effectiveType: CustomRuleType
        val canonical: String
        val domainCandidate: String

        when {
            lower.startsWith("@@||") -> {
                effectiveType = CustomRuleType.ALLOW
                var body = lower.substring(4)
                if (body.endsWith("^")) body = body.dropLast(1)
                domainCandidate = body
                val domain = normalizeDomain(domainCandidate) ?: return null
                canonical = "@@||$domain^"
                return ParsedCustomRule(canonical, domain, effectiveType)
            }
            lower.startsWith("||") -> {
                effectiveType = requestedType
                var body = lower.substring(2)
                if (body.endsWith("^")) body = body.dropLast(1)
                domainCandidate = body
                val domain = normalizeDomain(domainCandidate) ?: return null
                canonical = if (effectiveType == CustomRuleType.ALLOW) "@@||$domain^" else "||$domain^"
                return ParsedCustomRule(canonical, domain, effectiveType)
            }
            lower.startsWith("*.") -> {
                effectiveType = requestedType
                domainCandidate = lower.substring(2)
                val domain = normalizeDomain(domainCandidate) ?: return null
                canonical = "*.$domain"
                return ParsedCustomRule(canonical, domain, effectiveType)
            }
            else -> {
                effectiveType = requestedType
                val domain = normalizeDomain(lower) ?: return null
                canonical = domain
                return ParsedCustomRule(canonical, domain, effectiveType)
            }
        }
    }
}
