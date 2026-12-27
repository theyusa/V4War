package io.nekohasekai.sagernet.diagnostics

import org.json.JSONArray
import org.json.JSONObject

/** Fixed, structural generated-DNS assertions. Null means malformed or contradictory evidence, never false. */
internal object DiagnosticDnsConfigEvidence {
    const val SINGLE = "https://8.8.8.8/dns-query"
    const val PAIR = "$SINGLE, https://1.1.1.1/dns-query"
    val paths = setOf("dns.fakeip", "dns.fakeip.ipv6", "dns.hosts", "dns.group", "experimental.cache_file.store_dns", "experimental.cache_file.store_fakeip")

    fun evaluate(config: JSONObject, path: String): Boolean? = runCatching {
        if (path.startsWith("experimental.")) {
            val cache = config.getJSONObject("experimental").getJSONObject("cache_file")
            require(cache.get("enabled") == true)
            return@runCatching cache.get(path.substringAfterLast('.')) as? Boolean
        }
        val dns = config.getJSONObject("dns")
        val servers = objects(dns.getJSONArray("servers"))
        val rules = objects(dns.getJSONArray("rules"))
        val byTag = servers.associateBy { it.get("tag") as? String ?: error("Invalid DNS tag") }
        require(byTag.size == servers.size && byTag.keys.none { it.isBlank() })
        fun routed(tag: String) = rules.filter { it.opt("server") == tag }
        fun absent(tag: String, type: String): Boolean {
            require(servers.none { it.opt("type") == type } && routed(tag).isEmpty())
            return false
        }
        when (path) {
            "dns.fakeip", "dns.fakeip.ipv6" -> {
                val server = byTag["dns-fake"] ?: return@runCatching absent("dns-fake", "fakeip")
                require(server.get("type") == "fakeip" && server.get("inet4_range") == "198.18.0.0/15")
                val rule = routed("dns-fake").single()
                require(rule.get("action") == "route" && strings(rule.getJSONArray("query_type")) == listOf("A", "AAAA"))
                val v6 = if (server.has("inet6_range")) { require(server.get("inet6_range") == "2001:db8::/32"); true } else false
                if (path == "dns.fakeip") true else v6
            }
            "dns.hosts" -> {
                val server = byTag["dns-hosts"] ?: return@runCatching absent("dns-hosts", "hosts")
                require(server.get("type") == "hosts")
                val rule = routed("dns-hosts").single()
                require(rule.get("action") == "route" && rule.get("disable_cache") == true && strings(rule.getJSONArray("preferred_by")) == listOf("dns-hosts") && strings(rule.getJSONArray("query_type")) == listOf("A", "AAAA"))
                true
            }
            "dns.group" -> {
                val groups = servers.filter { it.opt("type") == "group" }
                if (groups.isEmpty()) return@runCatching false
                val group = groups.single()
                require(group.get("tag") == "dns-remote" && group.get("mode") == "fastest")
                val tags = strings(group.getJSONArray("servers"))
                require(tags.size == 2 && tags.distinct().size == 2 && "dns-remote" !in tags)
                val hosts = tags.map { tag ->
                    val child = byTag.getValue(tag)
                    require(child.get("type") == "https" && child.get("path") == "/dns-query")
                    child.get("server") as? String ?: error("Invalid group member")
                }
                require(hosts.toSet() == setOf("8.8.8.8", "1.1.1.1"))
                require(routed("dns-remote").any { it.opt("action") == "route" })
                true
            }
            else -> error("Unsupported DNS assertion")
        }
    }.getOrNull()

    private fun objects(array: JSONArray): List<JSONObject> = (0 until array.length()).map { array.getJSONObject(it) }
    private fun strings(array: JSONArray): List<String> = (0 until array.length()).map { array.get(it) as? String ?: error("Invalid string array") }
}
