package io.nekohasekai.sagernet.database

/** Protocol classification for DNS preset badges and filter chips. */
enum class DnsProtocol(val label: String) {
    DOH("DoH"),
    DOT("DoT"),
    DOQ("DoQ"),
    UDP("UDP"),
    SYSTEM("System"),
    MULTI("Multi"),
}

/** Rich DNS preset entry for the expressive DNS server picker popup. */
data class DnsPreset(
    val address: String,
    val name: String,
    val protocol: DnsProtocol,
    val note: String = "",
)

/**
 * DnsServerHistory (RouteDnsEditor.cpp): the servers typed into the remote / direct DNS fields (remote_dns_history,
 * direct_dns_history), newest first, offered together with fixed presets.
 */
object DnsServerHistory {

    private const val MAX_ENTRIES = 8

    val REMOTE_OPTION_PRESETS: List<DnsPreset> = listOf(
        DnsPreset("https://1.1.1.1/dns-query", "Cloudflare", DnsProtocol.DOH, "Fast & private"),
        DnsPreset("tls://1.1.1.1", "Cloudflare", DnsProtocol.DOT, "Encrypted TLS"),
        DnsPreset("1.1.1.1", "Cloudflare", DnsProtocol.UDP, "Low-latency IPv4"),
        DnsPreset("https://security.cloudflare-dns.com/dns-query", "Cloudflare Security", DnsProtocol.DOH, "Blocks malware"),
        DnsPreset("https://family.cloudflare-dns.com/dns-query", "Cloudflare Family", DnsProtocol.DOH, "Malware & adult filter"),
        DnsPreset("https://8.8.8.8/dns-query", "Google Public DNS", DnsProtocol.DOH, "Reliable global"),
        DnsPreset("tls://8.8.8.8", "Google Public DNS", DnsProtocol.DOT, "Encrypted TLS"),
        DnsPreset("8.8.8.8", "Google Public DNS", DnsProtocol.UDP, "Standard IPv4"),
        DnsPreset("https://dns.adguard-dns.com/dns-query", "AdGuard DNS", DnsProtocol.DOH, "Blocks ads & trackers"),
        DnsPreset("tls://dns.adguard-dns.com", "AdGuard DNS", DnsProtocol.DOT, "Blocks ads & trackers"),
        DnsPreset("quic://dns.adguard-dns.com", "AdGuard DNS", DnsProtocol.DOQ, "DNS over QUIC"),
        DnsPreset("https://family.adguard-dns.com/dns-query", "AdGuard Family", DnsProtocol.DOH, "Ads & adult filter"),
        DnsPreset("https://unfiltered.adguard-dns.com/dns-query", "AdGuard Unfiltered", DnsProtocol.DOH, "No filtering"),
        DnsPreset("https://dns.quad9.net/dns-query", "Quad9", DnsProtocol.DOH, "Threat & malware blocking"),
        DnsPreset("tls://dns.quad9.net", "Quad9", DnsProtocol.DOT, "Threat & malware blocking"),
        DnsPreset("9.9.9.9", "Quad9", DnsProtocol.UDP, "Threat & malware blocking"),
        DnsPreset("https://dns.mullvad.net/dns-query", "Mullvad DNS", DnsProtocol.DOH, "Strict no-logging"),
        DnsPreset("https://adblock.dns.mullvad.net/dns-query", "Mullvad Adblock", DnsProtocol.DOH, "Privacy + ad & tracker block"),
        DnsPreset("https://freedns.controld.com/p0", "Control D", DnsProtocol.DOH, "Unfiltered"),
        DnsPreset("https://freedns.controld.com/p2", "Control D Adblock", DnsProtocol.DOH, "Blocks ads & trackers"),
        DnsPreset("https://dns.nextdns.io", "NextDNS", DnsProtocol.DOH, "Cloud DNS (append /your-id)"),
        DnsPreset("https://doh.opendns.com/dns-query", "OpenDNS", DnsProtocol.DOH, "Cisco security"),
        DnsPreset("https://1.1.1.1/dns-query, https://8.8.8.8/dns-query", "Cloudflare + Google", DnsProtocol.MULTI, "Redundant fallback pair"),
    )

    val DIRECT_OPTION_PRESETS: List<DnsPreset> = listOf(
        DnsPreset("localhost", "System / Localhost", DnsProtocol.SYSTEM, "Device network DNS"),
        DnsPreset("dhcp://auto", "DHCP Auto", DnsProtocol.SYSTEM, "Automatic router DNS"),
        DnsPreset("1.1.1.1", "Cloudflare", DnsProtocol.UDP, "Fast direct IPv4"),
        DnsPreset("https://1.1.1.1/dns-query", "Cloudflare", DnsProtocol.DOH, "Encrypted DoH"),
        DnsPreset("8.8.8.8", "Google Public DNS", DnsProtocol.UDP, "Reliable IPv4"),
        DnsPreset("https://8.8.8.8/dns-query", "Google Public DNS", DnsProtocol.DOH, "Encrypted DoH"),
        DnsPreset("9.9.9.9", "Quad9", DnsProtocol.UDP, "Threat blocking"),
        DnsPreset("223.5.5.5", "AliDNS", DnsProtocol.UDP, "China fast resolver"),
        DnsPreset("https://223.5.5.5/dns-query", "AliDNS", DnsProtocol.DOH, "China fast DoH"),
        DnsPreset("119.29.29.29", "DNSPod", DnsProtocol.UDP, "Tencent resolver"),
        DnsPreset("77.88.8.8", "Yandex DNS", DnsProtocol.UDP, "CIS / Eastern Europe"),
        DnsPreset("178.22.122.100", "Shecan", DnsProtocol.UDP, "Anti-sanction resolver"),
    )

    val UNDERLYING_OPTION_PRESETS: List<DnsPreset> = listOf(
        DnsPreset("", "Default (Auto)", DnsProtocol.SYSTEM, "Leave empty to use system / direct DNS"),
        DnsPreset("1.1.1.1", "Cloudflare", DnsProtocol.UDP, "Bootstrap IPv4"),
        DnsPreset("8.8.8.8", "Google Public DNS", DnsProtocol.UDP, "Bootstrap IPv4"),
        DnsPreset("9.9.9.9", "Quad9", DnsProtocol.UDP, "Bootstrap IPv4"),
        DnsPreset("223.5.5.5", "AliDNS", DnsProtocol.UDP, "Bootstrap IPv4"),
        DnsPreset("119.29.29.29", "DNSPod", DnsProtocol.UDP, "Bootstrap IPv4"),
        DnsPreset("local", "Local System DNS", DnsProtocol.SYSTEM, "OS default resolver"),
    )

    val REMOTE_PRESETS: List<String> = REMOTE_OPTION_PRESETS.map { it.address }
    val DIRECT_PRESETS: List<String> = DIRECT_OPTION_PRESETS.map { it.address }

    fun remoteSuggestions(): List<String> = suggestions(DataStore.remoteDnsHistory, REMOTE_PRESETS)

    fun directSuggestions(): List<String> = suggestions(DataStore.directDnsHistory, DIRECT_PRESETS)

    fun remotePresetsWithHistory(): List<DnsPreset> = mergeHistory(DataStore.remoteDnsHistory, REMOTE_OPTION_PRESETS)

    fun directPresetsWithHistory(): List<DnsPreset> = mergeHistory(DataStore.directDnsHistory, DIRECT_OPTION_PRESETS)

    private fun mergeHistory(history: List<String>, presets: List<DnsPreset>): List<DnsPreset> {
        val out = ArrayList<DnsPreset>(history.size + presets.size)
        val seen = HashSet<String>()
        for (addr in history) {
            if (seen.add(addr)) {
                out.add(DnsPreset(addr, addr, inferProtocol(addr), "Recent"))
            }
        }
        for (preset in presets) {
            if (seen.add(preset.address)) out.add(preset)
        }
        return out
    }

    private fun inferProtocol(address: String): DnsProtocol {
        val lower = address.trim().lowercase()
        return when {
            ',' in lower -> DnsProtocol.MULTI
            lower.startsWith("https://") || lower.startsWith("h3://") -> DnsProtocol.DOH
            lower.startsWith("tls://") -> DnsProtocol.DOT
            lower.startsWith("quic://") -> DnsProtocol.DOQ
            lower.startsWith("local") || lower.startsWith("dhcp://") -> DnsProtocol.SYSTEM
            else -> DnsProtocol.UDP
        }
    }

    fun rememberRemote(server: String) {
        remember(DataStore.remoteDnsHistory, REMOTE_PRESETS, server)?.let { DataStore.remoteDnsHistory = it }
    }

    fun rememberDirect(server: String) {
        remember(DataStore.directDnsHistory, DIRECT_PRESETS, server)?.let { DataStore.directDnsHistory = it }
    }

    /** Fill: the history, then the presets it does not repeat. */
    fun suggestions(history: List<String>, presets: List<String>): List<String> {
        val out = ArrayList(history)
        for (preset in presets) if (preset !in out) out.add(preset)
        return out
    }

    /**
     * Remember: [history] with the trimmed [server] moved to the front, at most [MAX_ENTRIES] kept; null when it would
     * not change (an empty server, a preset, or the one already first).
     */
    fun remember(history: List<String>, presets: List<String>, server: String): List<String>? {
        val value = server.trim()
        if (value.isEmpty() || value in presets) return null
        if (history.firstOrNull() == value) return null
        val out = ArrayList<String>(history.size + 1)
        out.add(value)
        history.filterTo(out) { it != value }
        while (out.size > MAX_ENTRIES) out.removeAt(out.size - 1)
        return out
    }
}
