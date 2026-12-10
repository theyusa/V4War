package io.nekohasekai.sagernet.utils.toolbox

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.net.InetAddress

data class TracerouteHop(
    val ttl: Int,
    val address: String,
    val rttMs: Double?,
    val reachedTarget: Boolean,
    val timedOut: Boolean,
)

object TracerouteEngine {

    private val FROM_REGEX = Regex("""(?i)\bfrom\s+([^\s:(]+)(?:\s*\(([^)]+)\))?""")
    private val TIME_REGEX = Regex("""(?i)\btime[=<]\s*([0-9]+(?:\.[0-9]+)?)\s*ms""")
    private val TTL_EXCEEDED_REGEX = Regex("""(?i)time to live exceeded|ttl exceeded""")

    fun sanitizeHost(raw: String): String =
        raw.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')

    internal fun parsePingOutput(ttl: Int, output: String, elapsedMs: Double, targetIp: String?): TracerouteHop {
        val fromMatch = FROM_REGEX.find(output)
        val ipFromParens = fromMatch?.groupValues?.getOrNull(2)?.trim().orEmpty()
        val hostOrIp = fromMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val address = ipFromParens.ifEmpty { hostOrIp }

        val timeMatch = TIME_REGEX.find(output)
        val parsedRtt = timeMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val isTtlExceeded = TTL_EXCEEDED_REGEX.containsMatchIn(output)

        if (address.isEmpty()) {
            return TracerouteHop(ttl = ttl, address = "*", rttMs = null, reachedTarget = false, timedOut = true)
        }

        val reached = !isTtlExceeded && (parsedRtt != null || (targetIp != null && address == targetIp))
        val rtt = parsedRtt ?: elapsedMs
        return TracerouteHop(
            ttl = ttl,
            address = address,
            rttMs = rtt,
            reachedTarget = reached,
            timedOut = false,
        )
    }

    fun trace(host: String, maxHops: Int = 20, timeoutSec: Int = 2): Flow<TracerouteHop> = flow {
        val cleanHost = sanitizeHost(host)
        if (cleanHost.isEmpty()) return@flow

        val targetIp = runCatching { InetAddress.getByName(cleanHost).hostAddress }.getOrNull()
        val destination = targetIp ?: cleanHost

        for (ttl in 1..maxHops.coerceIn(1, 64)) {
            if (!currentCoroutineContext().isActive) break
            val startNs = System.nanoTime()
            val output = runPingProbe(destination, ttl, timeoutSec)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            val hop = parsePingOutput(ttl, output, elapsedMs, targetIp)
            emit(hop)
            if (hop.reachedTarget) break
        }
    }.flowOn(Dispatchers.IO)

    private fun runPingProbe(destination: String, ttl: Int, timeoutSec: Int): String {
        val process = try {
            ProcessBuilder(
                "/system/bin/ping",
                "-c", "1",
                "-t", ttl.toString(),
                "-W", timeoutSec.toString(),
                destination,
            ).redirectErrorStream(true).start()
        } catch (_: Exception) {
            return ""
        }
        return try {
            val text = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            text
        } catch (_: Exception) {
            process.destroy()
            ""
        }
    }
}
