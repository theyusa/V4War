package io.nekohasekai.sagernet.group

import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.types.Custom

/** Resolve each server once per refresh. Raw custom configurations own their nested addresses. */
internal fun resolveSubscriptionDomains(
    servers: Collection<Outbound>,
    lookup: (List<String>) -> Map<String, String>,
) {
    val targets = servers.filter {
        !it.invalid && it !is Custom && it.server.isNotBlank() && !Hosts.isIpAddress(it.server)
    }.groupBy { it.server }
    if (targets.isEmpty()) return
    val answers = lookup(targets.keys.toList())
    for ((domain, profiles) in targets) {
        val ip = answers[domain]?.takeIf { Hosts.isIpAddress(it) } ?: continue
        for (profile in profiles) {
            // Preserve implicit names before the dial address becomes numeric.
            if (profile.hasTls()) with(profile.getTls()) {
                if ((enabled || profile.mustTls()) && server_name.isBlank()) server_name = domain
            }
            if (profile.hasTransport()) with(profile.getTransport()) {
                if (type in HTTP_TRANSPORTS && needsHost(host, headers)) host = domain
            }
            if (profile.hasXrayStream()) with(profile.getXrayStream()) {
                if (security == "tls" && tls.serverName.isBlank()) tls.serverName = domain
                if (security == "reality" && reality.serverName.isBlank()) reality.serverName = domain
                when (network) {
                    "ws" -> if (needsHost(ws.host, ws.headers)) ws.host = domain
                    "httpupgrade" -> if (needsHost(httpupgrade.host, httpupgrade.headers)) httpupgrade.host = domain
                    "xhttp" -> if (needsHost(xhttp.host, xhttp.headers)) xhttp.host = domain
                }
            }
            profile.setAddress(ip)
        }
    }
}

private val HTTP_TRANSPORTS = setOf("http", "ws", "httpupgrade", "xhttp")

private fun needsHost(host: String, headers: List<String>) =
    host.isBlank() && headers.none { it.substringBefore(':').trim().equals("Host", ignoreCase = true) }
