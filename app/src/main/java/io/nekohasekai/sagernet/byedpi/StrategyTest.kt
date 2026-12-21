package io.nekohasekai.sagernet.byedpi

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.nekohasekai.sagernet.bg.CoreRuntime
import io.nekohasekai.sagernet.outbound.config.DnsAddress
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.StrategyRecord
import io.v4war.mobile.Mobile
import io.v4war.mobile.StrategyProbe
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

internal data class TestPlan(
    val candidates: List<String>, val targets: List<String>, val repeats: Int,
    val seconds: Int, val concurrency: Int, val staged: Boolean, val network: String, val doh: Boolean,
    val resolver: DnsAddress? = null,
)

internal fun DnsAddress.isCloudflareDoh() = type == "https" && server == "1.1.1.1" &&
    (port == 0 || port == 443) && (path.isEmpty() || path == "/dns-query")

internal fun DnsAddress.probeOptions(): Map<String, Any> = buildMap {
    put("type", type)
    put("server", server)
    if (port > 0) put("server_port", port)
    if (type == "https") put("path", path.ifEmpty { "/dns-query" })
}

internal fun Measurement.onlyDnsErrors() = targets.isNotEmpty() && samples.size == targets.size &&
    samples.all { it.isNotEmpty() && it.all { sample -> sample == "DNS" } }

internal data class Session(
    val network: String, val rows: List<Measurement>, val status: String, val total: Int, val baseline: Measurement? = null,
    val screened: Int = 0,
) {
    val passedCount = rows.count { it.passed > 0 }
    val best = rows.firstOrNull { it.passed > 0 }
    val dnsFailure = if (rows.isEmpty()) status == "dns" && baseline?.onlyDnsErrors() == true
        else rows.all { it.onlyDnsErrors() }

    val tlsFailure = rows.isNotEmpty() && rows.all { row ->
        row.samples.isNotEmpty() && row.samples.all { attempts ->
            attempts.isNotEmpty() && attempts.all { it == "TLS" || it == "TLS timeout" }
        }
    }

    fun json(): String = JSONObject().put("network",network).put("status",status).put("total",total).put("screened",screened)
        .put("rows",JSONArray().also { list ->
            (listOfNotNull(baseline) + rows).forEach { r -> list.put(JSONObject().put("args",r.args)
                .put("sites",JSONArray(r.targets)).put("samples",JSONArray(r.samples))) }
        }).toString()

    companion object {
        fun read(text: String): Session {
            val root = JSONObject(text)
            val list = root.getJSONArray("rows")
            fun JSONArray.strings() = List(length()) { getString(it) }
            val rows = List(list.length()) { i ->
                val r = list.getJSONObject(i)
                val samples = r.getJSONArray("samples")
                Measurement(r.getString("args"),r.getJSONArray("sites").strings(),
                    List(samples.length()) { samples.getJSONArray(it).strings() })
            }
            return Session(
                root.getString("network"), rows.filter { it.args.isNotEmpty() }.sortedWith(Measurement.order),
                root.getString("status"), root.getInt("total"), rows.find { it.args.isEmpty() },
                root.optInt("screened", 0)
            )
        }
    }
}

internal class StrategyTest : ViewModel() {
    var mode = 0
    data class Destination(val args: String, val newName: String? = null)
    var pendingDestination: Destination? = null
    var saving = false
    data class Progress(val done: Int, val total: Int, val stage: Int)
    data class State(val progress: Progress? = null, val result: Session? = null, val error: String? = null)
    val state = MutableStateFlow(State())
    private var lastPlan: TestPlan? = null

    fun retryPlan(session: Session): TestPlan? {
        if (state.value.result !== session || !(session.dnsFailure || session.tlsFailure)) return null
        return lastPlan?.takeUnless { it.doh || it.resolver?.isCloudflareDoh() == true }?.copy(doh = true, resolver = null)
    }
    private var work: Job? = null
    private val probes = ConcurrentHashMap.newKeySet<StrategyProbe>()

    fun stop() {
        work?.cancel()
        probes.forEach { it.cancel() }
    }
    override fun onCleared() = stop()

    fun start(plan: TestPlan) {
        if (work?.isActive == true) return
        lastPlan = plan
        state.value = State(Progress(0, plan.candidates.size, if (plan.staged) 1 else 0))
        work = viewModelScope.launch(Dispatchers.IO) {
            val deadline = SystemClock.elapsedRealtime() + plan.seconds * 1000L
            val completed = ConcurrentHashMap<String,Measurement>()
            val slots = Semaphore(plan.concurrency)
            var total = plan.candidates.size
            var screened = 0
            var baseline: Measurement? = null
            var screening = plan.staged
            var status = "ok"
            suspend fun runBatch(args: List<String>, targets: List<String>, repeats: Int) = coroutineScope {
                args.map { raw -> async {
                    slots.withPermit {
                        ensureActive()
                        val config = JSONObject().put("log",JSONObject().put("disabled",true))
                            .put("outbounds",JSONArray().put(JSONObject().put("tag","candidate").apply {
                                if (raw.isEmpty()) put("type","direct")
                                else put("type","byedpi").put("args",raw)
                            }))
                        val server = when {
                            plan.resolver != null -> JSONObject(plan.resolver.probeOptions())
                            plan.doh -> JSONObject().put("type","https").put("server","1.1.1.1")
                                .put("server_port",443).put("path","/dns-query")
                                .put("tls",JSONObject().put("enabled",true).put("server_name","cloudflare-dns.com"))
                            else -> JSONObject().put("type","local")
                        }.put("tag","test-dns")
                        config.put("dns",JSONObject().put("servers",JSONArray().put(server)).put("final","test-dns"))
                        config.put("route",JSONObject().put("default_domain_resolver","test-dns"))

                        val probe = try {
                            Mobile.openStrategyProbe(CoreRuntime.platform,config.toString())
                        } catch (e: Exception) { null }
                        val rows = targets.map { mutableListOf<String>() }
                        try {
                            if (probe != null) probes.add(probe)
                            repeat(repeats) {
                                targets.forEachIndexed { index,url ->
                                    ensureActive()
                                    val remaining = deadline - SystemClock.elapsedRealtime()
                                    if (remaining <= 0) throw CancellationException("limit")
                                    rows[index] += probe?.check(url,minOf(remaining,5000L).toInt()) ?: "CONFIG"
                                    ensureActive()
                                }
                            }
                        } finally {
                            if (probe != null) { probes.remove(probe); probe.close() }
                        }
                        completed[raw] = Measurement(raw,targets,rows)
                        if (raw.isNotEmpty()) state.value = State(Progress(
                            completed.size, args.size, if (screening) 1 else if (plan.staged) 2 else 0))
                    }
                } }.awaitAll()
            }
            try {
                withTimeout(plan.seconds * 1000L) {
                    // Same HTTPS checks without any strategy, outside the ranking.
                    runBatch(listOf(""),plan.targets,plan.repeats)
                    baseline = completed.remove("")
                    // DNS resolution precedes every strategy. Confirm transient failures once.
                    if (baseline?.onlyDnsErrors() == true && plan.repeats == 1) {
                        delay(300)
                        runBatch(listOf(""), plan.targets, 1)
                        baseline = completed.remove("")
                    }
                    if (baseline?.onlyDnsErrors() == true) {
                        status = "dns"
                        return@withTimeout
                    }
                    val candidates = if (screening) {
                        runBatch(plan.candidates,plan.targets.take(2),1)
                        val best = completed.values.filter { it.passed > 0 }
                            .sortedWith(Measurement.order.thenBy { it.args }).take(10).map { it.args }
                        if (best.isEmpty()) { status = "screen"; return@withTimeout }
                        screened = completed.size
                        completed.clear()
                        screening = false
                        total = best.size
                        best
                    } else plan.candidates
                    state.value = State(Progress(0, candidates.size, if (plan.staged) 2 else 0))
                    runBatch(candidates,plan.targets,plan.repeats)
                }
            } catch (e: CancellationException) {
                status = if (screening) "screen" else "partial"
            } catch (e: Exception) {
                state.value = State(error = e.message ?: "Test")
                return@launch
            }
            val session = Session(plan.network + (if (plan.doh) " / DoH" else plan.resolver?.let { " / DNS " + it.type.uppercase() + " " + it.server } ?: " / DNS (Android)"),completed.filterKeys { it.isNotEmpty() }.values.sortedWith(Measurement.order.thenBy { it.args }),status,total,baseline,screened)
            withContext(NonCancellable) {
                try {
                    val dao = SagerDatabase.instance.strategyDao()
                    dao.put(StrategyRecord("history",System.currentTimeMillis().toString(),session.json()))
                    dao.prune()
                    state.value = State(result = session)
                } catch (e: Exception) {
                    state.value = State(result = session,error = e.message)
                }
            }
        }
    }
}
