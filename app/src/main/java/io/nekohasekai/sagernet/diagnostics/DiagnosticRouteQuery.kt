package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.Cidrs
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RouteRule

/** Synthetic metadata for a stripped route walk: never resolves a host or opens a connection. */
data class DiagnosticRouteQuery(
    val domain: String = "",
    val ip: String = "",
    val port: Int = 443,
    val network: String = "tcp",
    val protocol: String = "auto",
    val packageName: String = "",
) {
    init {
        require(domain.isNotEmpty() || ip.isNotEmpty()) { "Missing destination" }
        require(domain.isEmpty() || DiagnosticRouteInput.domain(domain) == domain)
        require(ip.isEmpty() || DiagnosticRouteMetadata.ip(ip) == ip)
        require(port in 1..65535)
        require(network in DiagnosticRouteMetadata.networks)
        require(protocol in DiagnosticRouteMetadata.protocols || protocol == "auto" || protocol == "none")
        if (packageName.isNotEmpty()) DiagnosticPackages.parse(listOf(packageName))
    }

    companion object {
        fun parse(raw: Any?): DiagnosticRouteQuery {
            val fields = raw as? Map<*, *> ?: error("Expected route metadata object")
            require(fields.keys.all { it in setOf("domain", "ip", "port", "network", "protocol", "package_name") })
            fun text(name: String, default: String = "") = if (fields.containsKey(name))
                fields[name] as? String ?: error("Expected route metadata string") else default
            val port = if (fields.containsKey("port")) fields["port"] as? Long ?: error("Expected port integer") else 443L
            require(port in 1L..65535L)
            return DiagnosticRouteQuery(
                domain = text("domain").takeIf { it.isNotEmpty() }?.let(DiagnosticRouteInput::domain).orEmpty(),
                ip = text("ip").takeIf { it.isNotEmpty() }?.let(DiagnosticRouteMetadata::ip).orEmpty(),
                port = port.toInt(), network = text("network", "tcp"), protocol = text("protocol", "auto"), packageName = text("package_name"),
            )
        }
    }
}

object DiagnosticRouteMetadata {
    val networks = setOf("tcp", "udp")
    val protocols = setOf("tls", "http", "quic", "dns", "ssh", "ntp", "stun", "rdp")

    fun ip(value: String): String {
        require(value.length in 2..45 && value.all { it in "0123456789abcdefABCDEF:." }) { "Expected literal IP address" }
        return if (':' in value) {
            if ('.' in value) strictIpv4(value.substringAfterLast(':'))
            val address = Hosts.parseIpv6(value) ?: error("Invalid IPv6 address")
            require(!(address.take(10).all { it == 0.toByte() } && address[10] == 0xff.toByte() && address[11] == 0xff.toByte())) {
                "Use an IPv4 literal instead of an IPv4-mapped IPv6 address"
            }
            Hosts.formatIpv6(address)
        } else strictIpv4(value)
    }

    private fun strictIpv4(value: String): String {
        val parts = value.split('.')
        require(parts.size == 4 && parts.all { part ->
            part.length in 1..3 && part.all { it in '0'..'9' } && (part == "0" || part[0] != '0') && part.toInt() <= 255
        }) { "Expected dotted-decimal IPv4 address" }
        return value
    }

    fun cidr(value: String): String {
        val address = ip(value.substringBefore('/'))
        val bits = if (':' in address) 128 else 32
        val prefix = if ('/' in value) value.substringAfter('/').takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toIntOrNull()
            ?: error("Invalid prefix length") else bits
        require(prefix in 0..bits)
        return Cidrs.format(Cidrs.parse("$address/$prefix") ?: error("Invalid CIDR"))
    }

    fun port(value: String): String {
        require(value.length in 1..5 && value.all { it in '0'..'9' })
        val number = value.toInt()
        require(number in 1..65535)
        return number.toString()
    }

    /** Use the ordinary RouteProfile/RouteRule generator, not a separate pretend router. */
    fun append(profile: RouteProfile, raw: String, target: DiagnosticRouteTarget): Boolean {
        val rule = DiagnosticRouteInput.rule(raw)
        val kind = rule.substringBefore(':')
        val value = rule.substringAfter(':')
        if (kind in setOf("domain", "suffix", "ip")) {
            val single = RouteProfile()
            if (!single.appendSimpleAddressRule(rule, target.outboundId)) return false
            profile.rules.add(single.rules.single())
        } else {
            profile.rules.add(RouteRule().apply {
                name = "Diagnostic match"
                if (target == DiagnosticRouteTarget.BLOCK) action = "reject" else outbound_id = target.outboundId
                when (kind) {
                    "network" -> network = value
                    "protocol" -> protocol = value
                    "port" -> port.add(value)
                    "package" -> package_name.add(value)
                    else -> error("Unsupported route rule")
                }
            })
        }
        return true
    }
}
