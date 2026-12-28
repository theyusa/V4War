package io.nekohasekai.sagernet.utils.toolbox

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object SniDomainList {
    private val separators = Regex("[,;\\s]+")
    private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

    class InvalidEntry(val position: Int) : IllegalArgumentException()

    // Keep only the hostname. Paths, query parameters and credentials never enter the list.
    fun parse(input: String): List<String> {
        val domains = linkedSetOf<String>()
        for ((index, entry) in input.splitToSequence(separators).filter(String::isNotBlank).withIndex()) {
            val url = (if ("://" in entry) entry else "https://$entry").toHttpUrlOrNull()
            val host = url?.host?.removeSuffix(".").orEmpty()
            if (url == null || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                host.length !in 1..253 || !host.split('.').all(label::matches)
            ) throw InvalidEntry(index + 1)
            domains.add(host)
        }
        return domains.toList()
    }
}
