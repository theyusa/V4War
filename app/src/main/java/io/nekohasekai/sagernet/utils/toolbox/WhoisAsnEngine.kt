package io.nekohasekai.sagernet.utils.toolbox

import android.net.ConnectivityManager
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.newHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.UnknownHostException

data class WhoisAsnReport(
    val query: String,
    val resolvedIp: String,
    val hostname: String,
    val asn: String,
    val asOrg: String,
    val isp: String,
    val bgpPrefix: String,
    val bgpAnnounced: Boolean?,
    val netType: String,
    val isDatacenter: Boolean?,
    val registry: String,
    val netName: String,
    val ipRange: String,
    val country: String,
    val city: String,
    val registeredDate: String,
    val updatedDate: String,
    val abuseContact: String,
    val rttMs: Long,
    val error: String = "",
) {
    fun formatReport(): String = buildString {
        appendLine("WHOIS & ASN / BGP: $resolvedIp ($query)")
        if (asn.isNotBlank()) appendLine("ASN: $asn ($asOrg)")
        if (bgpPrefix.isNotBlank()) appendLine("BGP Prefix: $bgpPrefix")
        if (netType.isNotBlank()) appendLine("Network Type: $netType")
        if (isp.isNotBlank()) appendLine("ISP: $isp")
        if (registry.isNotBlank()) appendLine("Registry: $registry")
        if (netName.isNotBlank()) appendLine("NetName: $netName")
        if (ipRange.isNotBlank()) appendLine("IP Range: $ipRange")
        if (country.isNotBlank()) appendLine("Location: ${listOf(city, country).filter { it.isNotBlank() }.joinToString(", ")}")
        if (hostname.isNotBlank()) appendLine("rDNS: $hostname")
        if (abuseContact.isNotBlank()) appendLine("Abuse: $abuseContact")
    }.trimEnd()
}

object WhoisAsnEngine {

    suspend fun lookup(
        rawInput: String,
        viaProxy: Boolean,
        connectivity: ConnectivityManager?,
    ): WhoisAsnReport = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        val client = buildClient(viaProxy, connectivity)
        val cleaned = IpLookupEngine.normalizeTarget(rawInput)

        val targetIp = try {
            when {
                cleaned.isBlank() -> fetchExitIp(client) ?: error("Unable to detect exit IP")
                IpLookupEngine.isIpLiteral(cleaned) -> cleaned
                else -> resolveHost(cleaned, viaProxy, connectivity) ?: error("Unable to resolve $cleaned")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            currentCoroutineContext().ensureActive()
            val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
            return@withContext WhoisAsnReport(
                query = rawInput.ifBlank { "Exit IP" },
                resolvedIp = "",
                hostname = "",
                asn = "",
                asOrg = "",
                isp = "",
                bgpPrefix = "",
                bgpAnnounced = null,
                netType = "",
                isDatacenter = null,
                registry = "",
                netName = "",
                ipRange = "",
                country = "",
                city = "",
                registeredDate = "",
                updatedDate = "",
                abuseContact = "",
                rttMs = rtt,
                error = e.message ?: "Lookup failed",
            )
        }

        coroutineScope {
            val ipWhoJob = async { fetchJson(client, "https://ipwho.is/$targetIp") }
            val ripeJob = async { fetchJson(client, "https://stat.ripe.net/data/prefix-overview/data.json?resource=$targetIp") }
            val rdapJob = async { fetchJson(client, "https://rdap.org/ip/$targetIp") }
            val rdnsJob = async { runCatching { InetAddress.getByName(targetIp).canonicalHostName }.getOrDefault("") }

            val ipWho = ipWhoJob.await()
            val ripe = ripeJob.await()
            val rdap = rdapJob.await()
            val rdns = rdnsJob.await().takeIf { it != targetIp }.orEmpty()

            val connObj = ipWho?.optJSONObject("connection")
            val asnNum = connObj?.optInt("asn", 0)?.takeIf { it > 0 }
            val asnStr = asnNum?.let { "AS$it" }
                ?: ripe?.optJSONObject("data")?.optJSONArray("asns")?.optJSONObject(0)?.optInt("asn", 0)
                    ?.takeIf { it > 0 }?.let { "AS$it" }.orEmpty()
            val asOrg = connObj?.optString("org").orEmpty().ifBlank {
                ripe?.optJSONObject("data")?.optJSONArray("asns")?.optJSONObject(0)?.optString("holder").orEmpty()
            }
            val isp = connObj?.optString("isp").orEmpty()
            val country = ipWho?.optString("country").orEmpty().ifBlank { rdap?.optString("country").orEmpty() }
            val city = ipWho?.optString("city").orEmpty()

            val ripeData = ripe?.optJSONObject("data")
            val bgpPrefix = ripeData?.optString("resource").orEmpty().ifBlank { extractRdapCidr(rdap) }
            val bgpAnnounced = if (ripeData?.has("announced") == true) ripeData.optBoolean("announced") else null

            val netName = rdap?.optString("name").orEmpty()
            val startAddr = rdap?.optString("startAddress").orEmpty()
            val endAddr = rdap?.optString("endAddress").orEmpty()
            val ipRange = if (startAddr.isNotBlank() && endAddr.isNotBlank()) "$startAddr – $endAddr" else ""
            val registry = detectRegistry(rdap)

            var registered = ""
            var updated = ""
            val events = rdap?.optJSONArray("events")
            if (events != null) {
                for (i in 0 until events.length()) {
                    val ev = events.optJSONObject(i) ?: continue
                    val action = ev.optString("eventAction")
                    val date = ev.optString("eventDate").take(10)
                    if (action == "registration" && registered.isBlank()) registered = date
                    if (action == "last changed" && updated.isBlank()) updated = date
                }
            }

            val abuse = extractRdapAbuse(rdap)
            val isDc = classifyDatacenter(asOrg, isp, netName)
            val netType = when (isDc) {
                true -> "Datacenter / Hosting"
                false -> "Residential / ISP"
                null -> "Unknown"
            }

            val rtt = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1)
            WhoisAsnReport(
                query = cleaned.ifBlank { targetIp },
                resolvedIp = targetIp,
                hostname = rdns,
                asn = asnStr,
                asOrg = asOrg,
                isp = isp,
                bgpPrefix = bgpPrefix,
                bgpAnnounced = bgpAnnounced,
                netType = netType,
                isDatacenter = isDc,
                registry = registry,
                netName = netName,
                ipRange = ipRange,
                country = country,
                city = city,
                registeredDate = registered,
                updatedDate = updated,
                abuseContact = abuse,
                rttMs = rtt,
            )
        }
    }

    private fun buildClient(viaProxy: Boolean, connectivity: ConnectivityManager?): OkHttpClient {
        val useProxy = viaProxy && DataStore.serviceState.connected
        val base = newHttpClient(viaProxy = useProxy, timeoutSeconds = 8)
        if (viaProxy) return base
        val net = IpLookupEngine.findPhysicalNetwork(connectivity) ?: return base
        return base.newBuilder()
            .socketFactory(net.socketFactory)
            .dns(
                Dns { h ->
                    val addrs = runCatching { net.getAllByName(h).toList() }.getOrDefault(emptyList())
                    if (addrs.isNotEmpty()) addrs else throw UnknownHostException("DNS failed for $h")
                },
            )
            .build()
    }

    private suspend fun fetchExitIp(client: OkHttpClient): String? {
        val req = Request.Builder().url("https://api.ipify.org").header("User-Agent", appUserAgent()).build()
        return runCatching {
            client.newCall(req).executeCancellable { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()?.trim()?.takeIf { IpLookupEngine.isIpLiteral(it) }
            }
        }.getOrNull()
    }

    private fun resolveHost(host: String, viaProxy: Boolean, connectivity: ConnectivityManager?): String? {
        val physicalNet = if (!viaProxy) IpLookupEngine.findPhysicalNetwork(connectivity) else null
        return runCatching {
            (physicalNet?.getAllByName(host)?.firstOrNull() ?: InetAddress.getByName(host)).hostAddress
        }.getOrNull()
    }

    private suspend fun fetchJson(client: OkHttpClient, url: String): JSONObject? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", appUserAgent())
            .build()
        return try {
            client.newCall(req).executeCancellable { resp ->
                if (!resp.isSuccessful) null
                else resp.body?.string()?.let { JSONObject(it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    private fun extractRdapCidr(rdap: JSONObject?): String {
        val cidrs = rdap?.optJSONArray("cidr0_cidrs") ?: return ""
        val first = cidrs.optJSONObject(0) ?: return ""
        val prefix = first.optString("v4prefix").ifBlank { first.optString("v6prefix") }
        val len = first.optInt("length", -1)
        return if (prefix.isNotBlank() && len >= 0) "$prefix/$len" else ""
    }

    private fun detectRegistry(rdap: JSONObject?): String {
        val port43 = rdap?.optString("port43").orEmpty().lowercase()
        return when {
            "arin" in port43 -> "ARIN"
            "ripe" in port43 -> "RIPE NCC"
            "apnic" in port43 -> "APNIC"
            "lacnic" in port43 -> "LACNIC"
            "afrinic" in port43 -> "AFRINIC"
            else -> ""
        }
    }

    private fun extractRdapAbuse(rdap: JSONObject?): String {
        val entities = rdap?.optJSONArray("entities") ?: return ""
        for (i in 0 until entities.length()) {
            val ent = entities.optJSONObject(i) ?: continue
            val vcard = ent.optJSONArray("vcardArray")?.optJSONArray(1) ?: continue
            for (j in 0 until vcard.length()) {
                val item = vcard.optJSONArray(j) ?: continue
                if (item.optString(0) == "email") {
                    val email = item.optString(3)
                    if (email.isNotBlank()) return email
                }
            }
        }
        return ""
    }

    private fun classifyDatacenter(asOrg: String, isp: String, netName: String): Boolean? {
        val text = "$asOrg $isp $netName".lowercase()
        if (text.isBlank()) return null
        val dcKeywords = listOf(
            "cloudflare", "amazon", "aws", "google", "microsoft", "azure", "digitalocean",
            "hetzner", "ovh", "linode", "akamai", "vultr", "oracle", "alibaba", "tencent",
            "datacenter", "hosting", "cloud", "server", "vps", "cdn", "fastly", "leaseweb",
        )
        if (dcKeywords.any { it in text }) return true
        val ispKeywords = listOf("telecom", "telekom", "mobile", "wireless", "broadband", "fiber", "vodafone", "turkcell", "comcast", "verizon")
        if (ispKeywords.any { it in text }) return false
        return null
    }
}
