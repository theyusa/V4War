package io.nekohasekai.sagernet.utils.toolbox

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

internal object HttpsChecks {
    val ports = listOf(443, 2053, 2083, 2087, 2096, 8443)

    enum class Status { CONNECTED, MATCH, MISMATCH, UNAVAILABLE, DNS_ERROR, FAILED }
    data class Trace(val ip: String, val colo: String?)
    data class Result(
        val url: HttpUrl,
        val status: Status,
        val code: Int? = null,
        val reference: String? = null,
        val trace: Trace? = null,
    )

    fun targets(text: String): List<String> {
        val hosts = text.lineSequence().map { it.substringBefore('#').trim() }
            .filter { it.isNotBlank() }
            .map {
                val host = HttpUrl.Builder().scheme("https").host(it).build().host
                require(host.split('.').all { label -> label.matches(Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")) })
                require(host.length <= 253 && host.contains('.') && host.any(Char::isLetter))
                host
            }.distinct().toList()
        require(hosts.size in 1..8)
        return hosts
    }

    fun parseTrace(body: String): Trace? {
        val fields = body.lineSequence().filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=').trim() }
        val ip = fields["ip"] ?: return null
        if (!IpLookupEngine.isIpLiteral(ip)) return null
        return Trace(InetAddress.getByName(ip).hostAddress ?: return null,
            fields["colo"]?.takeIf { it.matches(Regex("[A-Z]{3}")) })
    }

    fun compare(reference: String?, trace: Trace?) = when {
        reference == null || trace == null -> Status.UNAVAILABLE
        reference == trace.ip -> Status.MATCH
        else -> Status.MISMATCH
    }

    private suspend fun request(client: OkHttpClient, url: HttpUrl, verify: Boolean): Pair<Int, Trace?> {
        val req = Request.Builder().url(url).apply { if (!verify) head() }.build()
        return client.newCall(req).executeCancellable { response ->
            val trace = if (verify && response.isSuccessful) parseTrace(response.peekBody(4096).string()) else null
            response.code to trace
        }
    }

    fun run(client: OkHttpClient, hosts: List<String>, selected: List<Int>, verify: Boolean) = flow {
        val path = "/cdn-cgi/trace"
        val reference = if (verify) {
            try {
                val url = HttpUrl.Builder().scheme("https").host("1.1.1.1").encodedPath(path).build()
                request(client, url, true).second?.ip
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                null
            }
        } else null
        for (host in hosts) for (port in selected) {
            currentCoroutineContext().ensureActive()
            val url = HttpUrl.Builder().scheme("https").host(host).port(port)
                .encodedPath(if (verify) path else "/").build()
            val result = try {
                val (code, trace) = request(client, url, verify)
                Result(url, if (verify) compare(reference, trace) else Status.CONNECTED, code, reference, trace)
            } catch (_: UnknownHostException) {
                Result(url, Status.DNS_ERROR, reference = reference)
            } catch (_: IOException) {
                Result(url, Status.FAILED, reference = reference)
            }
            emit(result)
        }
    }.flowOn(Dispatchers.IO)
}
