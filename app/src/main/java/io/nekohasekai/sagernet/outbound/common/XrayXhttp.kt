package io.nekohasekai.sagernet.outbound.common

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.outbound.link.ParsedLink
import io.nekohasekai.sagernet.validation.ParseDiag
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.acceptOptional
import kotlin.reflect.KMutableProperty1

/** xrayXHTTP (xrayStreamSetting.h, xrayStreamSetting.cpp). Unknown `extra`/`xmux` keys survive in rawExtra/rawXmux. */
class XrayXhttp {
    @JvmField var host: String = ""
    @JvmField var path: String = ""
    @JvmField var mode: String = "auto"
    @JvmField var rawExtra: JsonObject = JsonObject()
    @JvmField var headers: MutableList<String> = ArrayList()
    @JvmField var xPaddingBytes: String = ""
    @JvmField var xPaddingObfsMode: Boolean = false
    @JvmField var xPaddingKey: String = ""
    @JvmField var xPaddingHeader: String = ""
    @JvmField var xPaddingPlacement: String = ""
    @JvmField var xPaddingMethod: String = ""
    @JvmField var uplinkHTTPMethod: String = ""
    @JvmField var sessionIDPlacement: String = ""
    @JvmField var sessionIDKey: String = ""
    @JvmField var sessionIDTable: String = ""
    @JvmField var sessionIDLength: String = ""
    @JvmField var seqPlacement: String = ""
    @JvmField var seqKey: String = ""
    @JvmField var uplinkDataPlacement: String = ""
    @JvmField var uplinkDataKey: String = ""
    @JvmField var uplinkChunkSize: String = ""
    @JvmField var noGRPCHeader: Boolean = false
    @JvmField var noSSEHeader: Boolean = false
    @JvmField var scMaxEachPostBytes: String = ""
    @JvmField var scMinPostsIntervalMs: String = ""
    @JvmField var scMaxBufferedPosts: Long = 0
    @JvmField var scStreamUpServerSecs: String = ""
    @JvmField var serverMaxHeaderBytes: Int = 0
    @JvmField var rawXmux: JsonObject = JsonObject()
    @JvmField var maxConcurrency: String = ""
    @JvmField var maxConnections: String = ""
    @JvmField var cMaxReuseTimes: String = ""
    @JvmField var hMaxRequestTimes: String = ""
    @JvmField var hMaxReusableSecs: String = ""
    @JvmField var hKeepAlivePeriod: Long = 0
    @JvmField var downloadSettings: String = ""

    companion object {
        /** knownXHTTPExtraKeys (xrayStreamSetting.cpp). */
        private val KNOWN_EXTRA_KEYS = setOf(
            "headers", "xPaddingBytes", "xPaddingObfsMode", "xPaddingKey", "xPaddingHeader", "xPaddingPlacement",
            "xPaddingMethod", "uplinkHTTPMethod", "sessionPlacement", "sessionKey", "sessionIDPlacement", "sessionIDKey",
            "sessionIDTable", "sessionIDLength", "seqPlacement", "seqKey", "uplinkDataPlacement", "uplinkDataKey",
            "uplinkChunkSize", "noGRPCHeader", "noSSEHeader", "scMaxEachPostBytes", "scMinPostsIntervalMs",
            "scMaxBufferedPosts", "scStreamUpServerSecs", "serverMaxHeaderBytes", "xmux", "downloadSettings",
        )

        /** knownXHTTPXmuxKeys (xrayStreamSetting.cpp). */
        private val KNOWN_XMUX_KEYS = setOf(
            "maxConcurrency", "maxConnections", "cMaxReuseTimes", "hMaxRequestTimes", "hMaxReusableSecs", "hKeepAlivePeriod",
        )

        private val EXTRA_KEY_FOLDS = KNOWN_EXTRA_KEYS.associateBy(::foldKey)
        private val XMUX_KEY_FOLDS = KNOWN_XMUX_KEYS.associateBy(::foldKey)

        /** foldXHTTPKey (xrayStreamSetting.cpp). */
        private fun foldKey(key: String): String = buildString {
            for (c in key) if (c != '_' && c != '-') append(c.lowercaseChar())
        }

        /**
         * canonicalXHTTPKeys (xrayStreamSetting.cpp): Go folds case, and sing-box forks write snake_case: every spelling
         * becomes Xray's name, an exact one outranking a case-folded one, then an underscored one.
         */
        private fun canonicalKeys(obj: JsonObject, known: Map<String, String>): JsonObject {
            val result = JsonObject()
            val rank = HashMap<String, Int>()
            for (key in obj.sortedKeys()) {
                val match = known[foldKey(key)]
                if (match == null) {
                    result[key] = obj[key]
                    continue
                }
                val r = if (key == match) 2 else if (key.equals(match, ignoreCase = true)) 1 else 0
                if ((rank[match] ?: -1) > r) continue
                rank[match] = r
                result[match] = obj[key]
            }
            return result
        }

        /** parseRange (xrayStreamSetting.cpp): Xray reads a range as "a-b" or a number; sing-box forks also write {"from": a, "to": b}. */
        private fun JsonObject.range(key: String): String {
            if (!isObject(key)) return variantString(key)
            val value = obj(key)
            val from = value.variantString("from")
            val to = value.variantString("to")
            return if (from.isEmpty() || to.isEmpty() || from == to) from.ifEmpty { to } else "$from-$to"
        }

        /** parseBool (xrayStreamSetting.cpp): loose generators write 1 or "true", which Xray would refuse. */
        private fun JsonObject.looseBool(key: String): Boolean = when (val value = this[key]) {
            is Long -> value != 0L
            is Double -> value != 0.0
            is String -> value.trim().let { it.equals("true", ignoreCase = true) || it == "1" }
            else -> bool(key)
        }

        /** pythonReprToJson (xrayStreamSetting.cpp): a Python dict repr (str() instead of json.dumps); quotes and True/False/None are rewritten outside strings only. */
        private fun pythonReprToJson(text: String): String {
            val out = StringBuilder(text.length)
            var quote: Char? = null
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (quote != null) {
                    if (c == '\\' && i + 1 < text.length) {
                        val next = text[++i]
                        if (next != '\'') out.append(c)
                        out.append(next)
                    } else if (c == quote) {
                        out.append('"')
                        quote = null
                    } else {
                        if (c == '"') out.append('\\')
                        out.append(c)
                    }
                } else if (c == '\'' || c == '"') {
                    quote = c
                    out.append('"')
                } else if (c.isLetter()) {
                    var end = i
                    while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_')) end++
                    when (val word = text.substring(i, end)) {
                        "True" -> out.append("true")
                        "False" -> out.append("false")
                        "None" -> out.append("null")
                        else -> out.append(word)
                    }
                    i = end
                    continue
                } else {
                    out.append(c)
                }
                i++
            }
            return out.toString()
        }

        /** The Int32Range fields dropUnusableXHTTPValues (xrayStreamSetting.cpp) checks, by import field name. */
        private val INT32_RANGE_FIELDS: List<Pair<String, KMutableProperty1<XrayXhttp, String>>> = listOf(
            "sessionIDLength" to XrayXhttp::sessionIDLength,
            "uplinkChunkSize" to XrayXhttp::uplinkChunkSize,
            "scMaxEachPostBytes" to XrayXhttp::scMaxEachPostBytes,
            "scMinPostsIntervalMs" to XrayXhttp::scMinPostsIntervalMs,
            "scStreamUpServerSecs" to XrayXhttp::scStreamUpServerSecs,
            "xmux.maxConcurrency" to XrayXhttp::maxConcurrency,
            "xmux.maxConnections" to XrayXhttp::maxConnections,
            "xmux.cMaxReuseTimes" to XrayXhttp::cMaxReuseTimes,
            "xmux.hMaxRequestTimes" to XrayXhttp::hMaxRequestTimes,
            "xmux.hMaxReusableSecs" to XrayXhttp::hMaxReusableSecs,
        )

        private fun exportString(obj: JsonObject, key: String, value: String) {
            if (value.isEmpty()) obj.remove(key) else obj[key] = value
        }

        private fun exportBool(obj: JsonObject, key: String, value: Boolean) {
            if (value) obj[key] = true else obj.remove(key)
        }

        private fun exportLong(obj: JsonObject, key: String, value: Long) {
            if (value != 0L) obj[key] = value else obj.remove(key)
        }

        private fun exportInt(obj: JsonObject, key: String, value: Int) {
            if (value != 0) obj[key] = value else obj.remove(key)
        }
    }

    /** parseXHTTPXmuxObject (xrayStreamSetting.cpp). */
    private fun parseXmuxObject(source: JsonObject) {
        val obj = canonicalKeys(source, XMUX_KEY_FOLDS)
        for (key in obj.keys()) {
            if (key !in KNOWN_XMUX_KEYS) rawXmux[key] = JsonValues.deepCopy(obj[key]!!)
        }
        if (obj.contains("maxConcurrency")) maxConcurrency = obj.range("maxConcurrency")
        if (obj.contains("maxConnections")) maxConnections = obj.range("maxConnections")
        if (obj.contains("cMaxReuseTimes")) cMaxReuseTimes = obj.range("cMaxReuseTimes")
        if (obj.contains("hMaxRequestTimes")) hMaxRequestTimes = obj.range("hMaxRequestTimes")
        if (obj.contains("hMaxReusableSecs")) hMaxReusableSecs = obj.range("hMaxReusableSecs")
        if (obj.contains("hKeepAlivePeriod")) hKeepAlivePeriod = obj.variantLong("hKeepAlivePeriod")
    }

    /** parseXHTTPExtraObject (xrayStreamSetting.cpp). */
    private fun parseExtraObject(source: JsonObject) {
        val obj = canonicalKeys(source, EXTRA_KEY_FOLDS)
        for (key in obj.keys()) {
            if (key !in KNOWN_EXTRA_KEYS) rawExtra[key] = JsonValues.deepCopy(obj[key]!!)
        }
        if (obj.contains("headers")) {
            if (obj.isObject("headers")) headers = JsonValues.objectToPairList(obj.obj("headers"))
            else if (obj.isArray("headers")) headers = obj.array("headers").strings()
        }
        if (obj.contains("xPaddingBytes")) xPaddingBytes = obj.range("xPaddingBytes")
        if (obj.contains("xPaddingObfsMode")) xPaddingObfsMode = obj.looseBool("xPaddingObfsMode")
        if (obj.contains("xPaddingKey")) xPaddingKey = obj.string("xPaddingKey")
        if (obj.contains("xPaddingHeader")) xPaddingHeader = obj.string("xPaddingHeader")
        if (obj.contains("xPaddingPlacement")) xPaddingPlacement = obj.string("xPaddingPlacement")
        if (obj.contains("xPaddingMethod")) xPaddingMethod = obj.string("xPaddingMethod")
        if (obj.contains("uplinkHTTPMethod")) uplinkHTTPMethod = obj.string("uplinkHTTPMethod")
        // sessionPlacement / sessionKey: legacy aliases (pre-v26.6.22 Xray), overridden by the current names
        if (obj.contains("sessionPlacement")) sessionIDPlacement = obj.string("sessionPlacement")
        if (obj.contains("sessionIDPlacement")) sessionIDPlacement = obj.string("sessionIDPlacement")
        if (obj.contains("sessionKey")) sessionIDKey = obj.string("sessionKey")
        if (obj.contains("sessionIDKey")) sessionIDKey = obj.string("sessionIDKey")
        if (obj.contains("sessionIDTable")) sessionIDTable = obj.string("sessionIDTable")
        if (obj.contains("sessionIDLength")) sessionIDLength = obj.range("sessionIDLength")
        if (obj.contains("seqPlacement")) seqPlacement = obj.string("seqPlacement")
        if (obj.contains("seqKey")) seqKey = obj.string("seqKey")
        if (obj.contains("uplinkDataPlacement")) uplinkDataPlacement = obj.string("uplinkDataPlacement")
        if (obj.contains("uplinkDataKey")) uplinkDataKey = obj.string("uplinkDataKey")
        if (obj.contains("uplinkChunkSize")) uplinkChunkSize = obj.range("uplinkChunkSize")
        if (obj.contains("noGRPCHeader")) noGRPCHeader = obj.looseBool("noGRPCHeader")
        if (obj.contains("noSSEHeader")) noSSEHeader = obj.looseBool("noSSEHeader")
        if (obj.contains("scMaxEachPostBytes")) scMaxEachPostBytes = obj.range("scMaxEachPostBytes")
        if (obj.contains("scMinPostsIntervalMs")) scMinPostsIntervalMs = obj.range("scMinPostsIntervalMs")
        if (obj.contains("scMaxBufferedPosts")) scMaxBufferedPosts = obj.variantLong("scMaxBufferedPosts")
        if (obj.contains("scStreamUpServerSecs")) scStreamUpServerSecs = obj.range("scStreamUpServerSecs")
        if (obj.contains("serverMaxHeaderBytes")) serverMaxHeaderBytes = obj.variantInt("serverMaxHeaderBytes")
        if (obj.contains("downloadSettings")) {
            if (obj.isObject("downloadSettings")) downloadSettings = obj.obj("downloadSettings").toCompact()
            else if (obj.isString("downloadSettings")) downloadSettings = obj.string("downloadSettings")
        }
        val xmuxObj = obj.obj("xmux")
        if (xmuxObj.isNotEmpty()) parseXmuxObject(xmuxObj)
    }

    /** dropUnusableXHTTPValues (xrayStreamSetting.cpp): Xray refuses these at start but picks its own default for an empty one. */
    private fun dropUnusableValues() {
        fun drop(field: String, property: KMutableProperty1<XrayXhttp, String>, check: (String) -> String) {
            val value = property.get(this)
            if (!acceptOptional(field, check(value), value)) property.set(this, "")
        }
        if (!acceptOptional("mode", XrayChecks.xrayXHTTPMode(mode), mode)) mode = "auto"
        // Xray refuses a Host header, which the host field outranks anyway.
        var i = 0
        while (i + 1 < headers.size) {
            if (!headers[i].trim().equals("host", ignoreCase = true)) {
                i += 2
                continue
            }
            if (host.isEmpty()) host = Hosts.toAceHost(headers[i + 1].trim())
            headers.subList(i, i + 2).clear()
        }
        drop("xPaddingBytes", XrayXhttp::xPaddingBytes, XrayChecks::xrayXPaddingBytes)
        drop("xPaddingMethod", XrayXhttp::xPaddingMethod, XrayChecks::xrayPaddingMethod)
        drop("xPaddingPlacement", XrayXhttp::xPaddingPlacement, XrayChecks::xrayPaddingPlacement)
        drop("uplinkDataPlacement", XrayXhttp::uplinkDataPlacement) { Validation.oneOf(it, xrayXhttpUplinkDataPlacements) }
        drop("sessionIDPlacement", XrayXhttp::sessionIDPlacement, XrayChecks::xrayMetaPlacement)
        drop("seqPlacement", XrayXhttp::seqPlacement, XrayChecks::xrayMetaPlacement)
        for ((name, property) in INT32_RANGE_FIELDS) drop(name, property, XrayChecks::xrayInt32Range)
    }

    /** xrayXHTTP::ParseExtraJson: a Python dict repr ('key': True) is rewritten only when the JSON parse fails. */
    fun parseExtraJson(text: String): Boolean {
        var obj = JsonInput.parseObject(text)
        if (obj.isEmpty()) obj = JsonInput.parseObject(pythonReprToJson(text))
        if (obj.isEmpty()) return false
        parseExtraObject(obj)
        return true
    }

    fun parseFromLink(link: String): Boolean = parseFromLink(LinkParser.parse(link))

    /** xrayXHTTP::ParseFromLink. */
    fun parseFromLink(url: ParsedLink): Boolean {
        if (!url.isValid) return false
        val q = url.query
        if (q.has("host")) host = q.value("host")
        if (q.has("path")) path = q.valueFully("path")
        if (q.has("mode")) mode = q.value("mode")
        if (q.has("extra")) {
            // Header values such as a User-Agent make a space likelier than a literal '+'.
            val readings = q.valueDecodings("extra", true)
            if (readings.none { parseExtraJson(it) }) xrayWarnUnparsableExtra(readings.first())
        }
        if (q.has("headers")) headers = xrayLinkHeaders(q)
        if (q.has("x_padding_bytes")) xPaddingBytes = q.value("x_padding_bytes")
        if (q.has("no_grpc_header")) noGRPCHeader = q.value("no_grpc_header").replace("1", "true") == "true"
        if (q.has("sc_max_each_post_bytes")) scMaxEachPostBytes = q.value("sc_max_each_post_bytes")
        if (q.has("sc_min_posts_interval_ms")) scMinPostsIntervalMs = q.value("sc_min_posts_interval_ms")
        if (q.has("max_concurrency")) maxConcurrency = q.value("max_concurrency")
        if (q.has("max_connections")) maxConnections = q.value("max_connections")
        if (q.has("max_reuse_times")) cMaxReuseTimes = q.value("max_reuse_times")
        if (q.has("max_request_times")) hMaxRequestTimes = q.value("max_request_times")
        if (q.has("max_reusable_secs")) hMaxReusableSecs = q.value("max_reusable_secs")
        if (q.has("keep_alive_period")) {
            val value = q.value("keep_alive_period").trim()
            if (acceptOptional("keep_alive_period", Validation.int(value, Long.MIN_VALUE, Long.MAX_VALUE), value)) {
                hKeepAlivePeriod = Validation.toInt(value) ?: 0L
            }
        }
        dropUnusableValues()
        return true
    }

    /** xrayXHTTP::ParseFromJson: every top-level key other than host/path/mode/extra is an extra field. */
    fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty()) return false
        if (obj.contains("host")) host = obj.string("host")
        if (obj.contains("path")) path = obj.string("path")
        if (obj.contains("mode")) mode = obj.string("mode")
        val topLevelExtra = JsonObject()
        for (key in obj.keys()) {
            if (key == "host" || key == "path" || key == "mode" || key == "extra") continue
            topLevelExtra[key] = obj[key]
        }
        if (topLevelExtra.isNotEmpty()) parseExtraObject(topLevelExtra)
        val exObj = obj.obj("extra")
        if (exObj.isNotEmpty()) {
            parseExtraObject(exObj)
        } else if (obj.isString("extra") && !parseExtraJson(obj.string("extra"))) {
            xrayWarnUnparsableExtra(obj.string("extra"))
        }
        if (ParseDiag.active()) dropUnusableValues()
        return true
    }

    /** xrayXHTTP::ParseFromClash: `xhttp-opts` with its reuse and download settings; a null download-settings means none. */
    fun parseFromClash(proxy: ClashProxy): Boolean {
        val opts = proxy.obj("xhttp-opts")
        host = opts.string("host")
        path = opts.string("path")
        mode = opts.string("mode").ifEmpty { "auto" }
        headers = ArrayList()
        for ((key, value) in opts.stringMap("headers")) {
            headers.add(key)
            headers.add(value)
        }
        noGRPCHeader = opts.bool("no-grpc-header")
        xPaddingBytes = opts.string("x-padding-bytes")
        xPaddingObfsMode = opts.bool("x-padding-obfs-mode")
        xPaddingKey = opts.string("x-padding-key")
        xPaddingHeader = opts.string("x-padding-header")
        xPaddingPlacement = opts.string("x-padding-placement")
        xPaddingMethod = opts.string("x-padding-method")
        uplinkHTTPMethod = opts.string("uplink-http-method")
        // 3x-ui writes session-id-*, which mihomo ignores; mihomo's own names win whenever they hold a scalar.
        fun session(name: String): String {
            val own = "session-$name"
            return if (opts.node.isString(own) || opts.string(own).isNotEmpty()) opts.string(own) else opts.string("session-id-$name")
        }
        sessionIDPlacement = session("placement")
        sessionIDKey = session("key")
        sessionIDTable = session("table")
        sessionIDLength = session("length")
        seqPlacement = opts.string("seq-placement")
        seqKey = opts.string("seq-key")
        uplinkDataPlacement = opts.string("uplink-data-placement")
        uplinkDataKey = opts.string("uplink-data-key")
        uplinkChunkSize = opts.string("uplink-chunk-size")
        scMaxEachPostBytes = opts.string("sc-max-each-post-bytes")
        scMinPostsIntervalMs = opts.string("sc-min-posts-interval-ms")
        val reuse = opts.obj("reuse-settings")
        maxConcurrency = reuse.string("max-concurrency")
        maxConnections = reuse.string("max-connections")
        cMaxReuseTimes = reuse.string("c-max-reuse-times")
        hMaxRequestTimes = reuse.string("h-max-request-times")
        hMaxReusableSecs = reuse.string("h-max-reusable-secs")
        val keepAlivePeriod = reuse.string("h-keep-alive-period")
        if (keepAlivePeriod.isNotEmpty()) hKeepAlivePeriod = QtStrings.toLong(keepAlivePeriod)
        // Dropped first, so the download leg inherits only usable values.
        dropUnusableValues()
        if (opts.present("download-settings")) downloadSettings = clashDownloadSettings(proxy, exportToJson().obj("extra")).toCompact()
        return true
    }

    /** xrayXHTTP::ExportToLink. */
    fun exportToLink(): List<Pair<String, String>> {
        val q = ArrayList<Pair<String, String>>()
        if (host.isNotEmpty()) q.add("host" to host)
        if (path.isNotEmpty()) q.add("path" to path)
        if (mode.isNotEmpty()) q.add("mode" to mode)
        val jsonExport = exportToJson()
        if (jsonExport.isObject("extra")) {
            val exObj = jsonExport.obj("extra")
            if (exObj.isNotEmpty()) q.add("extra" to exObj.toCompact())
        }
        if (headers.isNotEmpty()) q.add("headers" to headers.joinToString("|"))
        return q
    }

    /** xrayXHTTP::ExportToJson. */
    fun exportToJson(): JsonObject {
        val obj = JsonObject()
        if (host.isNotEmpty()) obj["host"] = Hosts.toAceHost(host)
        if (path.isNotEmpty()) obj["path"] = path
        if (mode.isNotEmpty()) obj["mode"] = mode

        val extraObj = rawExtra.copy()
        if (headers.isNotEmpty()) extraObj["headers"] = JsonValues.pairListToObject(headers) else extraObj.remove("headers")
        exportString(extraObj, "xPaddingBytes", xPaddingBytes)
        exportBool(extraObj, "xPaddingObfsMode", xPaddingObfsMode)
        exportString(extraObj, "xPaddingKey", xPaddingKey)
        exportString(extraObj, "xPaddingHeader", xPaddingHeader)
        exportString(extraObj, "xPaddingPlacement", xPaddingPlacement)
        exportString(extraObj, "xPaddingMethod", xPaddingMethod)
        exportString(extraObj, "uplinkHTTPMethod", uplinkHTTPMethod)
        exportString(extraObj, "sessionIDPlacement", sessionIDPlacement)
        exportString(extraObj, "sessionIDKey", sessionIDKey)
        exportString(extraObj, "sessionIDTable", sessionIDTable)
        exportString(extraObj, "sessionIDLength", sessionIDLength)
        exportString(extraObj, "seqPlacement", seqPlacement)
        exportString(extraObj, "seqKey", seqKey)
        exportString(extraObj, "uplinkDataPlacement", uplinkDataPlacement)
        exportString(extraObj, "uplinkDataKey", uplinkDataKey)
        exportString(extraObj, "uplinkChunkSize", uplinkChunkSize)
        exportBool(extraObj, "noGRPCHeader", noGRPCHeader)
        exportBool(extraObj, "noSSEHeader", noSSEHeader)
        exportString(extraObj, "scMaxEachPostBytes", scMaxEachPostBytes)
        exportString(extraObj, "scMinPostsIntervalMs", scMinPostsIntervalMs)
        exportLong(extraObj, "scMaxBufferedPosts", scMaxBufferedPosts)
        exportString(extraObj, "scStreamUpServerSecs", scStreamUpServerSecs)
        exportInt(extraObj, "serverMaxHeaderBytes", serverMaxHeaderBytes)
        if (mode == "stream-one") {
            // Xray refuses downloadSettings in stream-one mode under any spelling.
            xrayRemoveNamed(extraObj, "downloadSettings")
        } else if (downloadSettings.isNotEmpty()) {
            val dsObj = JsonInput.parseObject(downloadSettings)
            if (dsObj.isNotEmpty()) extraObj["downloadSettings"] = dsObj
        } else {
            extraObj.remove("downloadSettings")
        }
        val xmuxObj = rawXmux.copy()
        exportString(xmuxObj, "maxConcurrency", maxConcurrency)
        exportString(xmuxObj, "maxConnections", maxConnections)
        exportString(xmuxObj, "cMaxReuseTimes", cMaxReuseTimes)
        exportString(xmuxObj, "hMaxRequestTimes", hMaxRequestTimes)
        exportString(xmuxObj, "hMaxReusableSecs", hMaxReusableSecs)
        exportLong(xmuxObj, "hKeepAlivePeriod", hKeepAlivePeriod)
        if (xmuxObj.isNotEmpty()) extraObj["xmux"] = xmuxObj else extraObj.remove("xmux")
        if (extraObj.isNotEmpty()) obj["extra"] = extraObj
        return obj
    }

    /** xrayXHTTP::Build. */
    fun build(ctx: BuildContext): JsonObject = exportToJson()
}
