package io.nekohasekai.sagernet.adblock

import java.io.BufferedReader
import java.io.File

object FilterParser {

    data class ParsedLine(
        val domain: String,
        val isAllow: Boolean,
    )

    data class ParsedCustomRule(
        val canonicalPattern: String,
        val domain: String,
        val type: CustomRuleType,
    )

    data class ParsedFilterFile(
        val blockDomains: LinkedHashSet<String>,
        val allowDomains: LinkedHashSet<String>,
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
    private val ALLOWED_ABP_MODIFIERS = setOf("important", "all", "document")

    fun normalizeDomain(raw: String): String? {
        var s = raw.trim().lowercase()
        if (s.isEmpty()) return null
        if (s.startsWith("*.")) s = s.substring(2)
        if (s.startsWith(".")) s = s.substring(1)
        while (s.endsWith(".")) s = s.dropLast(1)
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
        val trimmed = rawLine.trim()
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
            val dollarIdx = body.indexOf('$')
            if (dollarIdx >= 0) {
                val modifiersRaw = body.substring(dollarIdx + 1)
                body = body.substring(0, dollarIdx)
                val modifiers = modifiersRaw.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                if (modifiers.any { it !in ALLOWED_ABP_MODIFIERS }) {
                    return emptyList()
                }
            }
            if (body.endsWith("^")) body = body.dropLast(1)
            // Skip path/query/port rules since DNS blocker matches domains only
            if (body.contains('/') || body.contains('?') || body.contains('*') || body.contains('^')) {
                return emptyList()
            }
            val domain = normalizeDomain(body) ?: return emptyList()
            return listOf(ParsedLine(domain = domain, isAllow = isAllow))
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

    fun parseStream(reader: BufferedReader): ParsedFilterFile {
        val blockDomains = LinkedHashSet<String>()
        val allowDomains = LinkedHashSet<String>()
        reader.forEachLine { line ->
            val parsed = parseLine(line)
            for (entry in parsed) {
                if (entry.isAllow) {
                    allowDomains.add(entry.domain)
                } else {
                    blockDomains.add(entry.domain)
                }
            }
        }
        return ParsedFilterFile(blockDomains = blockDomains, allowDomains = allowDomains)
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
