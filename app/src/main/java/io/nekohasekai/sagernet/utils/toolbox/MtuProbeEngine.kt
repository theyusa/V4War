package io.nekohasekai.sagernet.utils.toolbox

import io.nekohasekai.sagernet.bg.AutoMtuResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.coroutines.resume

/**
 * Live Path MTU Discovery (PMTU) engine using ICMP Don't Fragment (`ping -M do -s <payload>`).
 * Binary-searches the largest unfragmented IPv4 MTU between [MIN_MTU] (1280) and [MAX_MTU] (1500)
 * in ~7 probes (1-2 seconds) and produces protocol-aware TUN MTU recommendations.
 */
object MtuProbeEngine {

    const val IP_ICMP_HEADER_BYTES = 28
    const val MIN_MTU = 1280
    const val MAX_MTU = 1500
    const val JUMBO_MTU = 9000

    data class ProbeStep(
        val mtu: Int,
        val payloadBytes: Int,
        val passed: Boolean,
        val rttMs: Double?,
        val detail: String,
    )

    data class Recommendation(
        val recommendedMtu: Int,
        val measuredPathMtu: Int,
        val maxLineMtu: Int,
        val jumboMtu: Int,
        val protocolOverhead: Int,
        val icmpBlocked: Boolean,
        val host: String,
    )

    private val RTT_REGEX = Regex("""time[=<]\s*([0-9]+(?:\.[0-9]+)?)\s*ms""", RegexOption.IGNORE_CASE)

    fun parseRttMs(output: String): Double? =
        RTT_REGEX.find(output)?.groupValues?.getOrNull(1)?.toDoubleOrNull()

    fun isProbeSuccess(exitCode: Int, output: String): Boolean {
        if (exitCode != 0) return false
        val lower = output.lowercase()
        if (lower.contains("message too long") || lower.contains("frag needed") || lower.contains("100% packet loss")) {
            return false
        }
        return lower.contains("bytes from") || lower.contains("1 received") || lower.contains("1 packets received")
    }

    fun buildRecommendation(
        measuredPathMtu: Int,
        icmpBlocked: Boolean,
        host: String,
        networkKind: AutoMtuResolver.NetworkKind,
        profileType: String?,
        ipv6Enabled: Boolean,
    ): Recommendation {
        val resolved = AutoMtuResolver.resolveFor(
            linkMtu = if (icmpBlocked) 0 else measuredPathMtu,
            networkKind = networkKind,
            profileType = profileType,
            ipv6Enabled = ipv6Enabled,
        )
        val lineMtu = if (icmpBlocked) resolved.baseMtu else measuredPathMtu.coerceIn(MIN_MTU, MAX_MTU)
        return Recommendation(
            recommendedMtu = resolved.mtu,
            measuredPathMtu = if (icmpBlocked) 0 else lineMtu,
            maxLineMtu = lineMtu,
            jumboMtu = JUMBO_MTU,
            protocolOverhead = resolved.overhead,
            icmpBlocked = icmpBlocked,
            host = host,
        )
    }

    /**
     * Runs binary search over `[MIN_MTU, MAX_MTU]` (2-byte granularity) and streams every [ProbeStep] via [onStep].
     * Optional [onAttempt] fires immediately before each ping starts so the UI needle can jump to the candidate MTU.
     */
    suspend fun discover(
        host: String,
        networkKind: AutoMtuResolver.NetworkKind,
        profileType: String?,
        ipv6Enabled: Boolean,
        onAttempt: (suspend (Int) -> Unit)? = null,
        onStep: suspend (ProbeStep) -> Unit,
    ): Recommendation = withContext(Dispatchers.IO) {
        val target = host.trim().ifEmpty { "1.1.1.1" }

        // First probe MAX_MTU (1500) directly: on clean 1500 Wi-Fi this finishes in a single fast probe!
        onAttempt?.invoke(MAX_MTU)
        val topStep = probeOnce(target, MAX_MTU)
        currentCoroutineContext().ensureActive()
        onStep(topStep)
        if (topStep.passed) {
            return@withContext buildRecommendation(MAX_MTU, false, target, networkKind, profileType, ipv6Enabled)
        }

        // Next verify MIN_MTU (1280) to detect networks that block ICMP entirely.
        currentCoroutineContext().ensureActive()
        onAttempt?.invoke(MIN_MTU)
        val floorStep = probeOnce(target, MIN_MTU)
        currentCoroutineContext().ensureActive()
        onStep(floorStep)
        if (!floorStep.passed) {
            return@withContext buildRecommendation(0, true, target, networkKind, profileType, ipv6Enabled)
        }

        // Binary search between MIN_MTU and MAX_MTU - 2 (even step size).
        var low = MIN_MTU
        var high = MAX_MTU - 2
        while (low + 2 <= high) {
            currentCoroutineContext().ensureActive()
            val mid = ((low + high + 2) / 4) * 2
            onAttempt?.invoke(mid)
            val step = probeOnce(target, mid)
            currentCoroutineContext().ensureActive()
            onStep(step)
            if (step.passed) {
                low = mid
            } else {
                high = mid - 2
            }
        }
        buildRecommendation(low, false, target, networkKind, profileType, ipv6Enabled)
    }

    private suspend fun probeOnce(host: String, mtu: Int): ProbeStep {
        val payload = (mtu - IP_ICMP_HEADER_BYTES).coerceAtLeast(64)
        var process: Process? = null
        return try {
            val started = ProcessBuilder("ping", "-c", "1", "-W", "2", "-M", "do", "-s", payload.toString(), host)
                .redirectErrorStream(true)
                .start()
            process = started
            val result = suspendCancellableCoroutine<Pair<Int, String>> { cont ->
                cont.invokeOnCancellation {
                    runCatching { started.destroyForcibly() }
                }
                try {
                    val output = BufferedReader(InputStreamReader(started.inputStream)).use { it.readText() }
                    val exitCode = started.waitFor()
                    if (cont.isActive) cont.resume(exitCode to output)
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(-1 to e.message.orEmpty())
                }
            }
            val (exitCode, output) = result
            val passed = isProbeSuccess(exitCode, output)
            val rtt = if (passed) parseRttMs(output) else null
            val detail = when {
                passed -> ""
                output.contains("Message too long", ignoreCase = true) ||
                    output.contains("Frag needed", ignoreCase = true) -> "DF_TOO_LARGE"
                else -> "TIMEOUT"
            }
            ProbeStep(mtu = mtu, payloadBytes = payload, passed = passed, rttMs = rtt, detail = detail)
        } catch (e: CancellationException) {
            runCatching { process?.destroyForcibly() }
            throw e
        } catch (e: Exception) {
            runCatching { process?.destroyForcibly() }
            ProbeStep(mtu = mtu, payloadBytes = payload, passed = false, rttMs = null, detail = e.message.orEmpty())
        }
    }
}
