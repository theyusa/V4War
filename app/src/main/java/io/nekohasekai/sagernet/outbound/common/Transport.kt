package io.nekohasekai.sagernet.outbound.common

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.outbound.link.ParsedLink
import io.nekohasekai.sagernet.validation.CommonChecks
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.ParseDiag
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.acceptOptional
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.readQueryInt
import io.nekohasekai.sagernet.validation.vtr

/** singBoxTransports (transport.h): sing-box V2RayTransportOptions types; raw/tcp (or empty) means no transport. */
val SING_BOX_TRANSPORTS = listOf("raw", "tcp", "ws", "httpupgrade", "http", "grpc", "xhttp")

/** Xray-only transports carried in [Transport] and routed to Xray by [DualCoreBuilder]. */
val XRAY_ONLY_TRANSPORTS = setOf("kcp", "xdrive")

/** SingBoxTransportType (transport.h): maps aliases (websocket -> ws, splithttp -> xhttp, mkcp -> kcp) to canonical lower case. */
fun singBoxTransportType(type: String): String = when (val t = type.trim().lowercase()) {
    "websocket" -> "ws"
    "splithttp" -> "xhttp"
    "mkcp" -> "kcp"
    else -> t
}

/**
 * TlsForTransport (transport.cpp): returns [tls] untouched for the supported dual-core transports.
 */
fun tlsForTransport(tls: JsonObject, @Suppress("UNUSED_PARAMETER") transportType: String): JsonObject = tls

/** The core decodes each type strictly, so a key kept from another type in the editor would refuse to start. */
private val TRANSPORT_KEYS = mapOf(
    "http" to listOf("host", "path", "method", "headers", "idle_timeout", "ping_timeout"),
    "ws" to listOf("path", "headers", "max_early_data", "early_data_header_name"),
    "grpc" to listOf("service_name", "idle_timeout", "ping_timeout", "permit_without_stream"),
    "httpupgrade" to listOf("host", "path", "headers"),
    "xhttp" to listOf(
        "host", "path", "mode", "headers", "x_padding_bytes", "no_grpc_header", "xmux",
        "session_placement", "session_key", "seq_placement", "seq_key", "session_table", "session_length",
        "uplink_data_placement", "uplink_data_key", "uplink_chunk_size", "uplink_http_method",
        "x_padding_obfs_mode", "x_padding_key", "x_padding_header", "x_padding_placement", "x_padding_method",
        "sc_max_each_post_bytes", "sc_min_posts_interval_ms", "sc_max_concurrent_posts",
    ),
)

/** The Checks of transport.h. */
object TransportChecks {
    @JvmStatic
    fun transportType(type: String): String {
        val t = type.trim()
        if (t.isEmpty() || t in SING_BOX_TRANSPORTS || t in XRAY_ONLY_TRANSPORTS) return ""
        return vtr(R.string.validation_transport_type, t)
    }

    /** A warning: the Host header may carry a port; http takes a comma list. */
    @JvmStatic
    fun transportHost(host: String, type: String): String = CommonChecks.hostHeader(host, type == "http")

    /** [tls]: TLS is on; [reality]: the Reality key is set. [utls] is not an error: see [quicTransportUtls]. */
    @Suppress("UNUSED_PARAMETER")
    @JvmStatic
    fun quicTransport(tls: Boolean, utls: Boolean, reality: Boolean): String = when {
        !tls -> vtr(R.string.validation_transport_quic_tls)
        reality -> vtr(R.string.validation_transport_quic_reality)
        else -> ""
    }

    /** A warning: [utls] is the profile's own fingerprint (not unsafe), which [tlsForTransport] drops. */
    @JvmStatic
    fun quicTransportUtls(utls: Boolean): String = if (utls) vtr(R.string.validation_transport_quic_utls) else ""
}

/** TlsNameFromHost (utils.cpp): the first host of a Host value without its port, empty unless that is a domain name. */
private fun tlsNameFromHost(host: String): String {
    val first = QtStrings.splitSkipEmpty(host, ",").firstOrNull()?.trim() ?: return ""
    val name = if (first.count { it == ':' } == 1 && '/' !in first) first.substringBefore(':') else first
    return if (name.isEmpty() || Hosts.isIpAddress(name) || Validation.host(name).isNotEmpty()) "" else Hosts.toAceHost(name)
}

/**
 * LinkTlsName (utils.cpp): the TLS name a share link without one takes from its [host]; empty also when the server
 * address is that name already. [ipServerOnly]: a link format whose missing name means the server address, so only an
 * IP address gives way.
 */
internal fun linkTlsName(server: String, host: String, ipServerOnly: Boolean): String {
    if (ipServerOnly && !Hosts.isIpAddress(server)) return ""
    return tlsNameFromHost(host).takeUnless { it.equals(server, ignoreCase = true) }.orEmpty()
}

/** Transport (include/configs/common/transport.h, src/configs/common/transport.cpp): the sing-box V2Ray transport. */
class Transport {
    @JvmField var type: String = ""
    @JvmField var host: String = ""
    @JvmField var path: String = ""
    @JvmField var method: String = ""
    @JvmField var headers: MutableList<String> = ArrayList()
    @JvmField var idle_timeout: String = ""
    @JvmField var ping_timeout: String = ""
    @JvmField var max_early_data: Int = 0
    @JvmField var early_data_header_name: String = ""
    @JvmField var service_name: String = ""

    /** Never persisted: the parsed source asked for the raw TCP HTTP header, which sing-box reproduces only without TLS. */
    @JvmField var rawHttpHeader: Boolean = false

    /** XHTTP options shared across sing-box (`transport.type == "xhttp"`) and Xray (`streamSettings.xhttpSettings`). */
    @JvmField var xhttp: XrayXhttp = XrayXhttp()

    /** Xray mKCP transport options (`type == "kcp"`). */
    @JvmField var kcp: XrayKcp = XrayKcp()

    /** Xray XDRIVE transport options (`type == "xdrive"`). */
    @JvmField var xdrive: XrayXDrive = XrayXDrive()

    /** Xray Finalmask object (`streamSettings.finalmask`), routed to Xray automatically when non-empty. */
    @JvmField var finalmask: JsonObject = JsonObject()

    fun isRaw(): Boolean = type.isEmpty() || type == "tcp" || type == "raw"

    /** Transport::SentHost (transport.cpp): the host that ws, httpupgrade and http send; empty for the other types. */
    fun sentHost(): String = when (type) {
        "ws" -> host.ifEmpty {
            var found = ""
            for (i in 0 until headers.size - 1 step 2) {
                if (headers[i].equals("host", ignoreCase = true) && headers[i + 1].isNotEmpty()) {
                    found = headers[i + 1]
                    break
                }
            }
            found
        }
        "httpupgrade", "http" -> host
        else -> ""
    }

    /** Transport::LinkHost (transport.cpp): the same for the link it was read from; for gRPC the authority, which sing-box cannot send. */
    fun linkHost(query: io.nekohasekai.sagernet.outbound.link.LinkQuery): String =
        if (type == "grpc") query.valueFully("authority") else sentHost()

    fun parseFromLink(link: String): Boolean = parseFromLink(LinkParser.parse(link))

    /** Transport::ParseFromLink (transport.cpp). */
    fun parseFromLink(url: ParsedLink): Boolean {
        if (!url.isValid) return false
        val q = url.query
        fun checked(key: String, current: String, rule: (String) -> String): String {
            if (!q.has(key)) return current
            val value = q.value(key).trim()
            return if (acceptOptional(key, rule(value), value)) value else current
        }
        val linkType = singBoxTransportType(q.value("type"))
        val rawHttp = (linkType.isEmpty() || linkType == "tcp" || linkType == "raw") && q.value("headerType") == "http"
        if (q.has("type")) type = if (linkType == "tcp") "raw" else linkType
        if (rawHttp || type == "h2") {
            type = "http"
            method = "GET"
        }
        parseXrayFinalmaskFromQuery(q)?.let { finalmask = it }
        upgradeXrayFinalmask(finalmask)
        if (type == "xhttp") {
            xhttp.parseFromLink(url)
        }
        if (type == "kcp") {
            kcp.parseFromLink(url)
            if (q.has("headerType") || q.has("seed")) {
                xrayKcpImportLegacy(finalmask, "headerType", q.valueFully("headerType"), "", q.valueFully("seed"))
            }
        }
        // a link naming no transport (the throneExtra of a V2RayN link) keeps what the first parse found
        if (q.has("type") || rawHttp) rawHttpHeader = rawHttp
        if (q.has("host")) host = q.valueFully("host")
        if (q.has("path")) path = q.valueFully("path")
        // the raw header's server accepts any of its comma-listed paths, while sing-box sends exactly one
        if (rawHttp) path = QtStrings.sectionFirstSkipEmpty(path, ',').trim()
        method = checked("method", method) { Validation.httpToken(it) }
        val rawHeaders = q.valueFully("headers")
        if (rawHeaders.isNotEmpty()) {
            headers = QtStrings.split(rawHeaders, "|")
            if (headers.size % 2 != 0) {
                ParseDiag.warn("headers", vtr(R.string.validation_transport_headers_pairs))
                headers.clear()
            }
        }
        idle_timeout = checked("idle_timeout", idle_timeout) { Validation.duration(it) }
        ping_timeout = checked("ping_timeout", ping_timeout) { Validation.duration(it) }
        max_early_data = readQueryInt(q, "max_early_data", max_early_data)
        if (q.has("early_data_header_name")) early_data_header_name = q.value("early_data_header_name")
        if (q.has("serviceName")) service_name = q.valueFully("serviceName")
        if (type == "xhttp") {
            if (host.isEmpty() && xhttp.host.isNotEmpty()) host = xhttp.host
            if (path.isEmpty() && xhttp.path.isNotEmpty()) path = xhttp.path
        }
        return true
    }

    /** Transport::ParseFromJson (transport.cpp); also the DB loader, so only an import ([ParseDiag.active]) drops values. */
    fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty()) return false
        if (obj.contains("type")) type = singBoxTransportType(obj.string("type"))
        if (obj.contains("host")) {
            host = if (obj.isArray("host")) obj.array("host").strings().joinToString(",") else obj.string("host")
        }
        if (obj.contains("path")) path = obj.string("path")
        val importing = ParseDiag.active()
        fun checked(key: String, current: String, rule: (String) -> String): String {
            if (!obj.contains(key)) return current
            val value = obj.string(key).trim()
            return if (!importing || acceptOptional("transport.$key", rule(value), value)) value else current
        }
        method = checked("method", method) { Validation.httpToken(it) }
        if (obj.contains("headers") && obj.isObject("headers")) {
            val headerObj = obj.obj("headers").copy()
            if (type == "ws") {
                if (headerObj.contains("Host")) {
                    if (headerObj.isString("Host")) {
                        host = headerObj.string("Host")
                    } else if (headerObj.isArray("Host")) {
                        for (v in headerObj.array("Host")) {
                            if (v is String) {
                                host = v
                                break
                            }
                        }
                    }
                    headerObj.remove("Host")
                }
            }
            headers = JsonValues.objectToPairList(headerObj)
        }
        idle_timeout = checked("idle_timeout", idle_timeout) { Validation.duration(it) }
        ping_timeout = checked("ping_timeout", ping_timeout) { Validation.duration(it) }
        if (obj.contains("max_early_data")) max_early_data = obj.int("max_early_data")
        if (obj.contains("early_data_header_name")) early_data_header_name = obj.string("early_data_header_name")
        if (obj.contains("service_name")) service_name = obj.string("service_name")
        if (obj.contains("finalmask") && obj.isObject("finalmask")) {
            finalmask = obj.obj("finalmask").copy()
            if (importing) upgradeXrayFinalmask(finalmask)
        }
        if (type == "xhttp") {
            xhttp.parseFromJson(obj)
            if (host.isEmpty() && xhttp.host.isNotEmpty()) host = xhttp.host
            if (path.isEmpty() && xhttp.path.isNotEmpty()) path = xhttp.path
        } else if (type == "kcp") {
            val kcpObj = when {
                obj.isObject("kcp") -> obj.obj("kcp")
                obj.isObject("kcpSettings") -> obj.obj("kcpSettings")
                else -> null
            }
            if (kcpObj != null) kcp.parseFromJson(kcpObj)
        } else if (type == "xdrive") {
            val xdObj = when {
                obj.isObject("xdrive") -> obj.obj("xdrive")
                obj.isObject("xdriveSettings") -> obj.obj("xdriveSettings")
                else -> null
            }
            if (xdObj != null) {
                xdrive.parseFromJson(xdObj)
                if (xdObj.contains("front_address")) xdrive.frontAddress = xdObj.string("front_address")
                if (xdObj.contains("front_port")) xdrive.frontPort = xdObj.int("front_port")
            }
        }
        return true
    }

    /**
     * Transport::ParseFromClash (transport.cpp): ws / httpupgrade, grpc, h2 and http-opts in that priority; false when
     * none applies. mihomo sends the ws-opts Host header as the HTTP Host and uses servername only for the SNI.
     * Android also maps `network: grpc` without a service name and `network: http` without a method, which Clash
     * sends as GET.
     */
    fun parseFromClash(proxy: ClashProxy): Boolean {
        val network = proxy.string("network")
        if (network == "xhttp" || network == "splithttp" || proxy.present("xhttp-opts")) {
            type = "xhttp"
            xhttp.parseFromClash(proxy)
            host = xhttp.host
            path = xhttp.path
            return true
        }
        val ws = proxy.obj("ws-opts")
        val wsPath = ws.string("path")
        if (wsPath.isNotEmpty() || network == "ws") {
            if (ws.bool("v2ray-http-upgrade")) {
                type = "httpupgrade"
            } else {
                type = "ws"
                early_data_header_name = ws.string("early-data-header-name")
                max_early_data = ws.int("max-early-data")
            }
            var headerHost = ""
            for ((key, value) in ws.stringMap("headers")) {
                // Host belongs in the host field, which exportToJson writes back as the ws Host header.
                if (key.equals("host", ignoreCase = true)) {
                    if (headerHost.isEmpty()) headerHost = value
                    continue
                }
                headers.add(key)
                headers.add(value)
            }
            val servername = proxy.string("servername")
            if (headerHost.isNotEmpty()) host = headerHost else if (servername.isNotEmpty()) host = servername
            path = wsPath
            return true
        }
        val grpcServiceName = proxy.obj("grpc-opts").string("grpc-service-name")
        if (grpcServiceName.isNotEmpty() || network == "grpc") {
            type = "grpc"
            service_name = grpcServiceName
            return true
        }
        val h2 = proxy.obj("h2-opts")
        val h2Path = h2.string("path")
        if (h2Path.isNotEmpty() || network == "h2") {
            type = "http"
            h2.strings("host").firstOrNull()?.let { host = it }
            path = h2Path
            return true
        }
        val http = proxy.obj("http-opts")
        val httpMethod = http.string("method")
        if (httpMethod.isNotEmpty() || network == "http") {
            type = "http"
            http.stringListMap("headers")["Host"]?.firstOrNull()?.let { host = it }
            http.strings("path").firstOrNull()?.let { path = it }
            method = httpMethod.ifEmpty { "GET" }
            rawHttpHeader = true
            return true
        }
        return false
    }

    /** Transport::ExportToLink (transport.cpp). */
    fun exportToLink(): List<Pair<String, String>> = exportToLink(true)

    /** In plaintext the http transport is the raw HTTP header, which other clients spell type=tcp&headerType=http. */
    fun exportToLink(tlsEnabled: Boolean): List<Pair<String, String>> {
        if (isRaw() && finalmask.isEmpty()) return emptyList()
        val q = ArrayList<Pair<String, String>>()
        fun appendFinalmask() {
            val shared = xrayShareFinalmask(finalmask)
            if (shared.isNotEmpty()) q.add("fm" to shared.toCompact())
        }
        if (isRaw()) {
            appendFinalmask()
            return q
        }
        if (type == "xhttp") {
            q.add("type" to "xhttp")
            xhttp.host = host
            xhttp.path = path
            q.addAll(xhttp.exportToLink())
            appendFinalmask()
            return q
        }
        if (type == "kcp") {
            q.add("type" to "kcp")
            q.addAll(kcp.exportToLink())
            appendFinalmask()
            return q
        }
        if (type == "xdrive") {
            q.add("type" to "xdrive")
            appendFinalmask()
            return q
        }
        if (type == "http" && !tlsEnabled) {
            q.add("type" to "tcp")
            q.add("headerType" to "http")
        } else {
            q.add("type" to type)
        }
        if (host.isNotEmpty()) q.add("host" to host)
        if (path.isNotEmpty()) q.add("path" to path)
        if (method.isNotEmpty()) q.add("method" to method)
        if (headers.isNotEmpty()) q.add("headers" to headers.joinToString("|"))
        if (idle_timeout.isNotEmpty()) q.add("idle_timeout" to idle_timeout)
        if (ping_timeout.isNotEmpty()) q.add("ping_timeout" to ping_timeout)
        if (max_early_data > 0) q.add("max_early_data" to max_early_data.toString())
        if (early_data_header_name.isNotEmpty()) q.add("early_data_header_name" to early_data_header_name)
        if (service_name.isNotEmpty()) q.add("serviceName" to service_name)
        appendFinalmask()
        return q
    }

    /** Transport::ExportToJson (transport.cpp). */
    fun exportToJson(): JsonObject {
        val obj = JsonObject()
        if (isRaw() && finalmask.isEmpty()) return obj
        if (type == "xhttp") {
            xhttp.host = host
            xhttp.path = path
            obj["type"] = "xhttp"
            obj.merge(xhttp.exportToJson())
            if (finalmask.isNotEmpty()) obj["finalmask"] = finalmask.copy()
            return obj
        }
        if (type == "kcp") {
            obj["type"] = "kcp"
            obj["kcp"] = kcp.exportToJson()
            if (finalmask.isNotEmpty()) obj["finalmask"] = finalmask.copy()
            return obj
        }
        if (type == "xdrive") {
            obj["type"] = "xdrive"
            val xd = xdrive.exportToJson()
            if (xdrive.frontAddress.isNotEmpty()) xd["front_address"] = xdrive.frontAddress
            if (xdrive.frontPort > 0) xd["front_port"] = xdrive.frontPort
            obj["xdrive"] = xd
            if (finalmask.isNotEmpty()) obj["finalmask"] = finalmask.copy()
            return obj
        }
        if (!isRaw()) {
            obj["type"] = type
            if (path.contains("?ed=")) {
                val spl = path.split("?ed=")
                obj["path"] = spl[0]
                obj["max_early_data"] = QtStrings.toInt(spl[1])
                obj["early_data_header_name"] = "Sec-WebSocket-Protocol"
            } else {
                if (path.isNotEmpty()) obj["path"] = path
                if (max_early_data > 0) obj["max_early_data"] = max_early_data
                if (early_data_header_name.isNotEmpty()) obj["early_data_header_name"] = early_data_header_name
            }
            if (method.isNotEmpty()) obj["method"] = method
            if (headers.isNotEmpty()) obj["headers"] = JsonValues.pairListToObject(headers)
            if (host.isNotEmpty()) {
                if (type == "http" || type == "httpupgrade") obj["host"] = Hosts.toAceHost(host)
                if (type == "ws") {
                    val headersObj = obj["headers"] as? JsonObject ?: JsonObject()
                    headersObj["Host"] = Hosts.toAceHost(host)
                    obj["headers"] = headersObj
                }
            }
            if (idle_timeout.isNotEmpty()) obj["idle_timeout"] = idle_timeout
            if (ping_timeout.isNotEmpty()) obj["ping_timeout"] = ping_timeout
            if (service_name.isNotEmpty()) obj["service_name"] = service_name
        }
        if (finalmask.isNotEmpty()) obj["finalmask"] = finalmask.copy()
        return obj
    }

    /** Transport::ExportIdentity (transport.cpp). */
    fun exportIdentity(): JsonObject {
        val obj = JsonObject()
        if (isRaw()) return obj
        obj["type"] = type
        return obj
    }

    /** Transport::Build (transport.cpp): a comma list of http hosts becomes an array of trimmed hosts; xhttp maps to sing-box V2RayXHTTPOptions; keys of other types are dropped. */
    fun build(ctx: BuildContext): JsonObject {
        if (isRaw()) return JsonObject()
        if (type == "xhttp") return buildSingBoxXhttp()
        val obj = exportToJson()
        if (type == "grpc" || type == "http") {
            if (!obj.contains("idle_timeout")) {
                obj["idle_timeout"] = ctx.h2IdleTimeout.trim().ifEmpty { "15s" }
            }
            if (!obj.contains("ping_timeout")) {
                obj["ping_timeout"] = "10s"
            }
        }
        val exported = obj.string("host")
        if (type == "http" && exported.contains(',')) {
            val hosts = QtStrings.splitSkipEmpty(exported, ",").map { it.trim() }
            obj["host"] = JsonValues.stringArray(hosts)
        }
        TRANSPORT_KEYS[type]?.let { keys ->
            for (key in obj.keys()) if (key != "type" && key !in keys) obj.remove(key)
        }
        return obj
    }

    private fun buildSingBoxXhttp(): JsonObject {
        val obj = jsonObjectOf("type" to "xhttp")
        if (host.isNotEmpty()) obj["host"] = Hosts.toAceHost(host)
        if (path.isNotEmpty()) obj["path"] = path
        val x = xhttp
        if (x.mode.isNotEmpty()) obj["mode"] = x.mode
        if (x.headers.isNotEmpty()) obj["headers"] = JsonValues.pairListToObject(x.headers)
        if (x.xPaddingBytes.isNotEmpty()) obj["x_padding_bytes"] = x.xPaddingBytes
        if (x.noGRPCHeader) obj["no_grpc_header"] = true
        if (x.xPaddingObfsMode) obj["x_padding_obfs_mode"] = true
        if (x.xPaddingKey.isNotEmpty()) obj["x_padding_key"] = x.xPaddingKey
        if (x.xPaddingHeader.isNotEmpty()) obj["x_padding_header"] = x.xPaddingHeader
        if (x.xPaddingPlacement.isNotEmpty()) obj["x_padding_placement"] = x.xPaddingPlacement
        if (x.xPaddingMethod.isNotEmpty()) obj["x_padding_method"] = x.xPaddingMethod
        if (x.uplinkHTTPMethod.isNotEmpty()) obj["uplink_http_method"] = x.uplinkHTTPMethod
        if (x.sessionIDPlacement.isNotEmpty()) obj["session_placement"] = x.sessionIDPlacement
        if (x.sessionIDKey.isNotEmpty()) obj["session_key"] = x.sessionIDKey
        if (x.sessionIDTable.isNotEmpty()) obj["session_table"] = x.sessionIDTable
        if (x.sessionIDLength.isNotEmpty()) obj["session_length"] = x.sessionIDLength
        if (x.seqPlacement.isNotEmpty()) obj["seq_placement"] = x.seqPlacement
        if (x.seqKey.isNotEmpty()) obj["seq_key"] = x.seqKey
        if (x.uplinkDataPlacement.isNotEmpty()) obj["uplink_data_placement"] = x.uplinkDataPlacement
        if (x.uplinkDataKey.isNotEmpty()) obj["uplink_data_key"] = x.uplinkDataKey
        if (x.uplinkChunkSize.isNotEmpty()) obj["uplink_chunk_size"] = x.uplinkChunkSize
        if (x.scMaxEachPostBytes.isNotEmpty()) obj["sc_max_each_post_bytes"] = x.scMaxEachPostBytes
        if (x.scMinPostsIntervalMs.isNotEmpty()) obj["sc_min_posts_interval_ms"] = x.scMinPostsIntervalMs
        if (x.scMaxBufferedPosts != 0L) obj["sc_max_concurrent_posts"] = x.scMaxBufferedPosts
        val xmux = JsonObject()
        if (x.maxConcurrency.isNotEmpty()) xmux["max_concurrency"] = x.maxConcurrency
        if (x.maxConnections.isNotEmpty()) xmux["max_connections"] = x.maxConnections
        if (x.cMaxReuseTimes.isNotEmpty()) xmux["c_max_reuse_times"] = x.cMaxReuseTimes
        if (x.hMaxRequestTimes.isNotEmpty()) xmux["h_max_request_times"] = x.hMaxRequestTimes
        if (x.hMaxReusableSecs.isNotEmpty()) xmux["h_max_reusable_secs"] = x.hMaxReusableSecs
        if (x.hKeepAlivePeriod != 0L) xmux["h_keep_alive_period"] = x.hKeepAlivePeriod
        if (xmux.isNotEmpty()) obj["xmux"] = xmux
        return obj
    }

    /** Transport::Validate (transport.cpp). */
    @Suppress("UNUSED_PARAMETER")
    fun validate(issues: MutableList<Issue>, tls: Boolean, utls: Boolean, reality: Boolean) {
        issues.addIssue(Severity.Error, "transport.type", TransportChecks.transportType(type), type)
        if (type == "http" || type == "ws" || type == "httpupgrade" || type == "xhttp") {
            issues.addIssue(Severity.Warning, "transport.host", TransportChecks.transportHost(host, type), host)
        }
        if (type == "http") issues.addIssue(Severity.Warning, "transport.method", Validation.httpToken(method), method)
        if (type == "http" || type == "grpc") {
            issues.addIssue(Severity.Error, "transport.idle_timeout", Validation.duration(idle_timeout), idle_timeout)
            issues.addIssue(Severity.Error, "transport.ping_timeout", Validation.duration(ping_timeout), ping_timeout)
        }
        if (type == "xhttp") {
            issues.addIssue(Severity.Error, "transport.xhttp.mode", XrayChecks.xrayXHTTPMode(xhttp.mode), xhttp.mode)
            issues.addIssue(Severity.Error, "transport.xhttp.xPaddingBytes", XrayChecks.xrayXPaddingBytes(xhttp.xPaddingBytes), xhttp.xPaddingBytes)
        }
        if (finalmask.isNotEmpty()) {
            XrayChecks.xrayFinalmask(issues, "transport.finalmask.", finalmask)
        }
        if (type == "kcp") {
            for ((key, property) in XrayKcp.VALUES) {
                val text = property.get(kcp).toString()
                issues.addIssue(Severity.Error, "transport.kcp.$key", xrayKcpCheck(key, text, kcp.mtu), text)
            }
        }
        if (type == "xdrive") {
            val d = xdrive
            val base = "transport.xdrive."
            val frontPort = if (d.frontPort == 0) "" else d.frontPort.toString()
            issues.addIssue(Severity.Error, base + "service", XrayChecks.xrayXDriveService(d.service), d.service)
            issues.addIssue(Severity.Error, base + "remoteFolder", XrayChecks.xrayXDriveFolder(d.service, d.remoteFolder))
            issues.addIssue(Severity.Error, base + "secrets", XrayChecks.xrayXDriveSecrets(d.service, d.secrets))
            issues.addIssue(Severity.Error, base + "templateSpec", XrayChecks.xrayXDriveTemplate(d.service, d.templateSpec))
            issues.addIssue(Severity.Error, base + "s3Endpoint", XrayChecks.xrayXDriveS3Endpoint(d.service, d.s3Endpoint), d.s3Endpoint)
            issues.addIssue(Severity.Error, base + "s3Region", XrayChecks.xrayXDriveS3Region(d.service, d.s3Region), d.s3Region)
            issues.addIssue(
                Severity.Error, base + "s3Bucket",
                XrayChecks.xrayXDriveS3Bucket(d.service, d.s3Bucket, d.s3Endpoint, d.s3PathStyle), d.s3Bucket,
            )
            issues.addIssue(Severity.Error, base + "frontPort", XrayChecks.xrayXDriveFrontPort(frontPort), frontPort)
            issues.addIssue(Severity.Warning, base + "frontPort", XrayChecks.xrayXDriveFrontPortAlone(d.frontAddress, frontPort), frontPort)
        }
    }
}
