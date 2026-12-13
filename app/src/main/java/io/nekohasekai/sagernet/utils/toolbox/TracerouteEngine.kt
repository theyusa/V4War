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
    val sent: Int = 1,
    val received: Int = if (timedOut) 0 else 1,
    val bestMs: Double? = rttMs,
    val worstMs: Double? = rttMs,
) {
    val lossPercent: Double
        get() = if (sent <= 0) 0.0 else ((sent - received).coerceAtLeast(0) * 100.0) / sent.toDouble()
}

data class TracerouteSummary(
    val totalHops: Int,
    val respondingHops: Int,
    val reachedTarget: Boolean,
    val avgRttMs: Double?,
    val peakRttMs: Double?,
)

object TracerouteEngine {

    private val FROM_REGEX = Regex("""(?i)\bfrom\s+([^\s:(]+)(?:\s*\(([^)]+)\))?""")
    private val TIME_REGEX = Regex("""(?i)\btime[=<]\s*([0-9]+(?:\.[0-9]+)?)\s*ms""")
    private val TTL_EXCEEDED_REGEX = Regex("""(?i)time to live exceeded|ttl exceeded""")

    fun sanitizeHost(raw: String): String =
        raw.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')

    fun computeSummary(hops: List<TracerouteHop>): TracerouteSummary {
        if (hops.isEmpty()) return TracerouteSummary(0, 0, false, null, null)
        val rtts = hops.mapNotNull { it.rttMs }
        return TracerouteSummary(
            totalHops = hops.size,
            respondingHops = hops.count { !it.timedOut },
            reachedTarget = hops.any { it.reachedTarget },
            avgRttMs = if (rtts.isNotEmpty()) rtts.average() else null,
            peakRttMs = rtts.maxOrNull(),
        )
    }

    fun formatReport(host: String, hops: List<TracerouteHop>): String = buildString {
        appendLine("Traceroute -> $host (${hops.size} hops)")
        hops.forEach { hop ->
            val rtt = hop.rttMs?.let { String.format(java.util.Locale.US, "%.1f ms", it) } ?: "*"
            val extra = if (hop.sent > 1 && !hop.timedOut) {
                String.format(
                    java.util.Locale.US,
                    " [loss=%.0f%% best=%.1f worst=%.1f ms]",
                    hop.lossPercent,
                    hop.bestMs ?: hop.rttMs ?: 0.0,
                    hop.worstMs ?: hop.rttMs ?: 0.0,
                )
            } else {
                ""
            }
            appendLine("${hop.ttl}. ${hop.address} ($rtt)$extra")
        }
    }.trimEnd()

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
        probesPerHop: Int = 1,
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

        val probes = probesPerHop.coerceIn(1, 5)
        for (ttl in 1..maxHops.coerceIn(1, 64)) {
            if (!currentCoroutineContext().isActive) break
            var address = "*"
            var reached = false
            val rtts = ArrayList<Double>(probes)
            for (pIdx in 0 until probes) {
                if (!currentCoroutineContext().isActive) break
                val startNs = System.nanoTime()
                val output = runPingProbe(destination, ttl, timeoutSec, physicalIface)
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                val sample = parsePingOutput(ttl, output, elapsedMs, targetIp)
                if (!sample.timedOut) {
                    if (address == "*") address = sample.address
                    sample.rttMs?.let { rtts.add(it) }
                    if (sample.reachedTarget) reached = true
                }
            }
            val hop = if (rtts.isEmpty()) {
                TracerouteHop(
                    ttl = ttl,
                    address = "*",
                    rttMs = null,
                    reachedTarget = false,
                    timedOut = true,
                    sent = probes,
                    received = 0,
                    bestMs = null,
                    worstMs = null,
                )
            } else {
                TracerouteHop(
                    ttl = ttl,
                    address = address,
                    rttMs = rtts.average(),
                    reachedTarget = reached,
                    timedOut = false,
                    sent = probes,
                    received = rtts.size,
                    bestMs = rtts.min(),
                    worstMs = rtts.max(),
                )
            }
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
