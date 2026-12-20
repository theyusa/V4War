package io.nekohasekai.sagernet.ui

import android.net.ConnectivityManager
import io.nekohasekai.sagernet.utils.toolbox.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.net.IDN

internal fun homeToolHost(input: String): String? {
    val value = input.trim().removeSuffix(".")
    val host = runCatching { IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES) }.getOrNull() ?: return null
    if (host.length !in 1..253 || host.split('.').any { it.isBlank() }) return null
    if (host.all { it.isDigit() || it == '.' }) {
        val octets = host.split('.')
        if (octets.size != 4 || octets.any { it.toIntOrNull() !in 0..255 }) return null
    }
    return host
}

internal data class ToolReading(
    val values: List<String>,
    val lines: List<String>,
    val total: Int,
    val success: Boolean,
    val reached: Boolean = false,
)

/** Each emission is a complete snapshot. No test changes DNS settings or requests a physical bypass. */
internal fun HomeTool.measure(host: String, cm: ConnectivityManager?): Flow<ToolReading> = flow {
    val lines = mutableListOf<String>()
    when (this@measure) {
        HomeTool.PING -> {
            val samples = mutableListOf<PingSample>()
            val count = 5
            LocalPingEngine.startPing(host, 443, PingProtocol.TCP, count, 500L, 2500,
                directPhysical = false, connectivity = cm).collect { sample ->
                samples.add(sample)
                val stats = LocalPingEngine.computeStats(samples)
                lines += "#" + sample.seq + "   " + if (sample.success) toolLatency(sample.rttMs) else sample.detail.ifBlank { "\u2014" }
                emit(ToolReading(listOf(
                    toolLatency(stats.avgMs.takeIf { stats.received > 0 }),
                    String.format("%.0f%%", stats.lossPercent),
                    stats.received.toString() + "/" + stats.sent
                ), lines.toList(), count, stats.received > 0))
            }
        }
        HomeTool.TRACE -> {
            val hops = mutableListOf<TracerouteHop>()
            val limit = 20
            TracerouteEngine.trace(host, maxHops = limit, connectivity = cm, directPhysical = false).collect { hop ->
                hops.add(hop)
                val summary = TracerouteEngine.computeSummary(hops)
                lines += hop.ttl.toString() + "   " + hop.address + "   " + toolLatency(hop.rttMs)
                emit(ToolReading(listOf(hops.size.toString(), toolLatency(summary.avgRttMs),
                    summary.respondingHops.toString()), lines.toList(), limit, summary.respondingHops > 0, summary.reachedTarget))
            }
        }
        HomeTool.LOOKUP -> {
            val results = mutableListOf<DnsServerResult>()
            val types = listOf(DnsRecordType.A, DnsRecordType.AAAA)
            for (type in types) {
                val report = DnsLookupEngine.lookup(host, type, DnsResolverMode.FOLLOW_CORE, "",
                    compareMode = false, viaProxy = true, connectivity = cm)
                results.addAll(report.results)
                val answers = report.results.flatMap { it.answers }.joinToString("\n") { it.value }
                val status = report.results.joinToString { it.error.ifBlank { it.rcodeName } }
                lines += type.label + "   " + status + if (answers.isEmpty()) "" else "\n" + answers
                val ok = results.filter { it.error.isBlank() }
                emit(ToolReading(listOf(ok.sumOf { it.answers.size }.toString(),
                    toolLatency(ok.minOfOrNull { it.rttMs }?.toDouble()), ok.size.toString() + "/" + lines.size),
                    lines.toList(), types.size, ok.any { it.answers.isNotEmpty() }))
            }
        }
        HomeTool.BENCHMARK -> {
            val targets = DnsLookupEngine.PRESETS.filter { it.endpoint.startsWith("https://") }.map {
                DnsBenchmarkTarget(it.endpoint, it.label, DnsBenchProto.DOH)
            }
            val times = mutableListOf<Double>()
            DnsBenchmarkEngine.benchmark(targets, host, directPhysical = false, connectivity = cm).collect { result ->
                if (result.success) result.rttMs?.let(times::add)
                lines += result.target.name + "   " + result.error.ifBlank { toolLatency(result.rttMs) }
                emit(ToolReading(listOf(toolLatency(times.minOrNull()), times.size.toString() + "/" + targets.size,
                    toolLatency(times.average())), lines.toList(), targets.size, times.isNotEmpty()))
            }
        }
    }
}
