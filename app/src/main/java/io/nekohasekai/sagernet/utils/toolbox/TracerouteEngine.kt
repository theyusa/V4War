package io.nekohasekai.sagernet.utils.toolbox

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.CancellationException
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
        // Ignore the initial "PING <dest> (<ip>) from <src> <iface>: ..." banner line so `-I <iface>`
        // does not match the local source IP as the hop address.
        val replyText = output.lineSequence()
            .filterNot { it.trimStart().startsWith("PING ", ignoreCase = true) }
            .joinToString("\n")
        val fromMatch = FROM_REGEX.find(replyText)
        val ipFromParens = fromMatch?.groupValues?.getOrNull(2)?.trim().orEmpty()
        val hostOrIp = fromMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val address = ipFromParens.ifEmpty { hostOrIp }

        val timeMatch = TIME_REGEX.find(replyText)
        val parsedRtt = timeMatch?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val isTtlExceeded = TTL_EXCEEDED_REGEX.containsMatchIn(replyText)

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

    fun trace(
        host: String,
        maxHops: Int = 20,
        timeoutSec: Int = 2,
        connectivity: ConnectivityManager? = null,
        directPhysical: Boolean = true,
    ): Flow<TracerouteHop> = flow {
        val cleanHost = sanitizeHost(host)
        if (cleanHost.isEmpty()) return@flow

        var physicalNet: Network? = null
        var resolvedAddress: InetAddress? = null
        if (directPhysical && connectivity != null) {
            val candidates = IpLookupEngine.candidatePhysicalNetworks(connectivity)
            for (net in candidates) {
                val addr = runCatching { net.getAllByName(cleanHost).firstOrNull() }.getOrNull()
                if (addr != null) {
                    physicalNet = net
                    resolvedAddress = addr
                    break
                }
            }
            if (physicalNet == null) {
                physicalNet = candidates.firstOrNull()
            }
        }
        if (resolvedAddress == null) {
            resolvedAddress = runCatching { InetAddress.getByName(cleanHost) }.getOrNull()
        }

        val targetIp = resolvedAddress?.hostAddress
        val destination = targetIp ?: cleanHost
        val physicalIface = if (physicalNet != null && connectivity != null) {
            runCatching { connectivity.getLinkProperties(physicalNet)?.interfaceName }.getOrNull()
        } else {
            null
        }

        for (ttl in 1..maxHops.coerceIn(1, 64)) {
            if (!currentCoroutineContext().isActive) break
            val startNs = System.nanoTime()
            val output = runPingProbe(destination, ttl, timeoutSec, physicalIface)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            val hop = parsePingOutput(ttl, output, elapsedMs, targetIp)
            emit(hop)
            if (hop.reachedTarget) break
        }
    }.flowOn(Dispatchers.IO)

    internal fun buildPingCommand(
        destination: String,
        ttl: Int,
        timeoutSec: Int,
        physicalIface: String?,
    ): List<String> = buildList {
        add(if (destination.contains(':')) "/system/bin/ping6" else "/system/bin/ping")
        if (!physicalIface.isNullOrBlank()) {
            add("-I")
            add(physicalIface)
        }
        add("-c")
        add("1")
        add("-t")
        add(ttl.toString())
        add("-W")
        add(timeoutSec.coerceAtLeast(1).toString())
        add(destination)
    }

    private suspend fun runPingProbe(
        destination: String,
        ttl: Int,
        timeoutSec: Int,
        physicalIface: String?,
    ): String {
        val process = try {
            ProcessBuilder(buildPingCommand(destination, ttl, timeoutSec, physicalIface))
                .redirectErrorStream(true)
                .start()
        } catch (_: Exception) {
            return ""
        }
        return try {
            withImmediateCancel(onCancel = { process.destroyForcibly() }) {
                val text = process.inputStream.bufferedReader().use { it.readText() }
                process.waitFor()
                text
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }
}
