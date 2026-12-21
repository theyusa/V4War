package io.nekohasekai.sagernet.byedpi

import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.outbound.types.ByeDpi
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityChecker
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** Optional targets are offered in the picker but never included implicitly. */
internal data class TargetSet(val defaults: List<String>, val optional: List<String> = emptyList()) {
    val urls = (defaults + optional).distinct()
    fun initial(quick: Boolean) = if (quick) defaults.take(2) else defaults
    fun selected(checked: Set<String>) = urls.filter { it in checked }

    companion object {
        val general = TargetSet(
            listOf("https://example.org/", "https://www.google.com/generate_204", "https://www.wikipedia.org/"),
            listOf(ConnectivityChecker.DISCORD_WEB),
        )
    }
}

internal object Library {
    val dao get() = SagerDatabase.instance.strategyDao()
    private val portable = setOf("favorite","import","targets")
    private const val LIMIT = 1024 * 1024
    fun read(stream: InputStream): String = stream.bufferedReader().use { reader ->
        val text = StringBuilder()
        val buffer = CharArray(4096)
        while (true) {
            val n = reader.read(buffer)
            if (n < 0) break
            require(text.length + n <= LIMIT) { "1 MiB" }
            text.append(buffer,0,n)
        }
        text.toString().removePrefix("\uFEFF")
    }

    fun https(target: String): String {
        val uri = URI(target.trim())
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null)
        return uri.toASCIIString()
    }

    fun targets(text: String): List<String> = text.lines().filter { it.isNotBlank() }
        .map { https(if (it.trim().contains("://")) it.trim() else "https://" + it.trim()) }
        .distinct().also { require(it.size in 1..50) }

    fun parse(text: String): List<String> {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map {
            val args = if (it.startsWith("byedpi://",true)) ByeDpi().apply { require(parseFromLink(it)) }.args else it
            require(args.startsWith("-") && args.length <= 4096 && '\n' !in args && ByeDpi.validateArgsSyntax(args).isEmpty())
            args
        }.distinct().toList()
        require(lines.size in 1..2000)
        return lines
    }

    const val COMMUNITY = "https://raw.githubusercontent.com/BDManual/ByeByeDPI-Manual/main/static/downloads/ALL.TXT"

    fun communityEntries(text: String) = text.lineSequence().map { it.trim() }
        .filter { it.startsWith("-") && it.length <= 4096 }
        .distinct().take(2000).toList().also { require(it.isNotEmpty()) }

    private fun download(url: String): String {
        val conn = URI(https(url)).toURL().openConnection() as HttpsURLConnection
        try {
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.instanceFollowRedirects = false
            require(conn.responseCode in 200..299) { "HTTP " + conn.responseCode }
            return read(conn.inputStream)
        } finally { conn.disconnect() }
    }

    fun community() = communityEntries(download(COMMUNITY))

    fun refresh(url: String) {
        val entries = parse(download(url))
        require(entries.all { Strategy.warnings(it).isEmpty() }) { "Unsupported options" }
        dao.put(StrategyRecord("source",url,entries.joinToString("\n")))
    }

    fun candidates(): List<String> = buildList {
        addAll(Strategy.presets)
        addAll(dao.list("favorite").map { it.payload })
        for (kind in listOf("import","source")) dao.list(kind).forEach { addAll(it.payload.lines()) }
        dao.profiles().forEach {
            (it.outbound as? ByeDpi)?.args?.let { args -> add(args) }
        }
    }.filter { it.isNotBlank() }.distinct()

    fun export(): String {
        val entries = JSONArray()
        for (kind in portable) dao.list(kind).forEach {
            entries.put(JSONObject().put("kind",kind).put("label",it.label).put("payload",it.payload))
        }
        // Include cached subscription strategies without disclosing subscription credentials.
        dao.list("source").forEach { entries.put(JSONObject().put("kind","import")
            .put("label","URL-" + it.updated).put("payload",it.payload)) }
        return JSONObject().put("byedpi",1).put("entries",entries).toString().also { require(it.length <= LIMIT) }
    }

    fun restore(text: String) {
        val records = if (text.trimStart().startsWith("{")) {
            val root = JSONObject(text)
            require(root.getInt("byedpi")==1)
            val entries = root.getJSONArray("entries")
            List(entries.length()) { i ->
                val row = entries.getJSONObject(i)
                val kind = row.getString("kind")
                require(kind in portable)
                val body = row.getString("payload")
                val lines = if (kind=="targets") targets(body) else parse(body)
                if (kind=="favorite") require(lines.size==1)
                StrategyRecord(kind,if (kind=="favorite") lines.single() else row.getString("label"),lines.joinToString("\n"))
            }
        } else listOf(StrategyRecord("import",System.currentTimeMillis().toString(),parse(text).joinToString("\n")))
        SagerDatabase.instance.runInTransaction {
            for (row in records) {
                var item = row
                var suffix = 1
                while (true) {
                    val old = dao.find(item.kind,item.label) ?: break
                    if (old.payload == item.payload) break
                    item = row.copy(label = row.label + " (" + suffix++ + ")")
                }
                dao.put(item)
            }
        }
    }
}
