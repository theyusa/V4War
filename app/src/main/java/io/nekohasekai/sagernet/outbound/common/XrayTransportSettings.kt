package io.nekohasekai.sagernet.outbound.common

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.outbound.link.ParsedLink
import io.nekohasekai.sagernet.validation.ParseDiag
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.acceptOptional
import io.nekohasekai.sagernet.validation.jsonStringList
import io.nekohasekai.sagernet.validation.readQueryInt
import kotlin.reflect.KMutableProperty1

/** xrayWS (xrayStreamSetting.h, xrayStreamSetting.cpp). */
class XrayWs {
    @JvmField var path: String = ""
    @JvmField var host: String = ""
    @JvmField var ed: Int = 0
    @JvmField var headers: MutableList<String> = ArrayList()
    @JvmField var heartbeatPeriod: Int = 0

    fun parseFromLink(link: String): Boolean = parseFromLink(LinkParser.parse(link))

    /** xrayWS::ParseFromLink. */
    fun parseFromLink(url: ParsedLink): Boolean {
        if (!url.isValid) return false
        val q = url.query
        if (q.has("host")) host = q.value("host")
        if (q.has("path")) path = q.valueFully("path")
        ed = readQueryInt(q, "ed", ed)
        if (q.has("headers")) headers = xrayLinkHeaders(q)
        heartbeatPeriod = readQueryInt(q, "heartbeat_period", heartbeatPeriod)
        return true
    }

    /** xrayWS::ParseFromJson. */
    fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty()) return false
        if (obj.contains("path")) {
            val (cleanPath, parsedEd) = splitEarlyDataFromPath(obj.string("path"))
            path = cleanPath
            if (parsedEd != null) ed = parsedEd
        }
        if (obj.contains("host")) host = obj.string("host")
        if (obj.contains("headers") && obj.isObject("headers")) headers = JsonValues.objectToPairList(obj.obj("headers"))
        if (obj.contains("heartbeatPeriod")) heartbeatPeriod = obj.int("heartbeatPeriod")
        return true
    }

    /** xrayWS::ParseFromClash. */
    fun parseFromClash(proxy: ClashProxy): Boolean {
        val opts = ClashWsOptions(proxy)
        opts.path?.let { path = it }
        opts.ed?.let { ed = it }
        opts.host?.let { host = it }
        headers.addAll(opts.headers)
        return true
    }

    /** xrayWS::ExportToLink: a bare "/" path is not written. */
    fun exportToLink(): List<Pair<String, String>> {
        val q = ArrayList<Pair<String, String>>()
        if (host.isNotEmpty()) q.add("host" to host)
        if (path.isNotEmpty() && path != "/") q.add("path" to path)
        if (ed > 0) q.add("ed" to ed.toString())
        if (headers.isNotEmpty()) q.add("headers" to headers.joinToString("|"))
        if (heartbeatPeriod > 0) q.add("heartbeat_period" to heartbeatPeriod.toString())
        return q
    }

    /** xrayWS::ExportToJson. */
    fun exportToJson(): JsonObject {
        val obj = JsonObject()
        if (path.isNotEmpty()) {
            var fullPath = path
            if (ed > 0) fullPath += if (fullPath.contains('?')) "&ed=$ed" else "?ed=$ed"
            obj["path"] = fullPath
        }
        if (host.isNotEmpty()) obj["host"] = Hosts.toAceHost(host)
        if (headers.isNotEmpty()) obj["headers"] = JsonValues.pairListToObject(headers)
        if (heartbeatPeriod > 0) obj["heartbeatPeriod"] = heartbeatPeriod
        return obj
    }

    /** xrayWS::Build. */
    fun build(ctx: BuildContext): JsonObject = exportToJson()
}

/** xrayHttpUpgrade (xrayStreamSetting.h, xrayStreamSetting.cpp). */
class XrayHttpUpgrade {
    @JvmField var path: String = ""
    @JvmField var ed: Int = 0
    @JvmField var host: String = ""
    @JvmField var headers: MutableList<String> = ArrayList()

    fun parseFromLink(link: String): Boolean = parseFromLink(LinkParser.parse(link))

    /** xrayHttpUpgrade::ParseFromLink. */
    fun parseFromLink(url: ParsedLink): Boolean {
        if (!url.isValid) return false
        val q = url.query
        if (q.has("host")) host = q.value("host")
        if (q.has("path")) path = q.valueFully("path")
        ed = readQueryInt(q, "ed", ed)
        if (q.has("headers")) headers = xrayLinkHeaders(q)
        return true
    }

    /** xrayHttpUpgrade::ParseFromJson. */
    fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty()) return false
        if (obj.contains("path")) {
            val (cleanPath, parsedEd) = splitEarlyDataFromPath(obj.string("path"))
            path = cleanPath
            if (parsedEd != null) ed = parsedEd
        }
        if (obj.contains("host")) host = obj.string("host")
        if (obj.contains("headers") && obj.isObject("headers")) headers = JsonValues.objectToPairList(obj.obj("headers"))
        return true
    }

    /** xrayHttpUpgrade::ParseFromClash. */
    fun parseFromClash(proxy: ClashProxy): Boolean {
        val opts = ClashWsOptions(proxy)
        opts.path?.let { path = it }
        opts.ed?.let { ed = it }
        opts.host?.let { host = it }
        headers.addAll(opts.headers)
        return true
    }

    /** xrayHttpUpgrade::ExportToLink. */
    fun exportToLink(): List<Pair<String, String>> {
        val q = ArrayList<Pair<String, String>>()
        if (host.isNotEmpty()) q.add("host" to host)
        if (path.isNotEmpty() && path != "/") q.add("path" to path)
        if (ed > 0) q.add("ed" to ed.toString())
        if (headers.isNotEmpty()) q.add("headers" to headers.joinToString("|"))
        return q
    }

    /** xrayHttpUpgrade::ExportToJson. */
    fun exportToJson(): JsonObject {
        val obj = JsonObject()
        if (path.isNotEmpty()) {
            var fullPath = path
            if (ed > 0) fullPath += if (fullPath.contains('?')) "&ed=$ed" else "?ed=$ed"
            obj["path"] = fullPath
        }
        if (host.isNotEmpty()) obj["host"] = Hosts.toAceHost(host)
        if (headers.isNotEmpty()) obj["headers"] = JsonValues.pairListToObject(headers)
        return obj
    }

    /** xrayHttpUpgrade::Build. */
    fun build(ctx: BuildContext): JsonObject = exportToJson()
}

/** xrayGRPC (xrayStreamSetting.h, xrayStreamSetting.cpp). */
class XrayGrpc {
    @JvmField var authority: String = ""
    @JvmField var serviceName: String = ""
    @JvmField var multiMode: Boolean = false

    fun parseFromLink(link: String): Boolean = parseFromLink(LinkParser.parse(link))

    /** xrayGRPC::ParseFromLink. */
    fun parseFromLink(url: ParsedLink): Boolean {
        if (!url.isValid) return false
        val q = url.query
        if (q.has("authority")) authority = q.valueFully("authority")
        if (q.has("serviceName")) serviceName = q.valueFully("serviceName")
        if (q.has("mode") && q.value("mode") == "multi") multiMode = true
        return true
    }

    /** xrayGRPC::ParseFromJson. */
    fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty()) return false
        if (obj.contains("authority")) authority = obj.string("authority")
        if (obj.contains("serviceName")) serviceName = obj.string("serviceName")
        if (obj.contains("multiMode")) multiMode = obj.bool("multiMode")
        return true
    }

    /** xrayGRPC::ParseFromClash. */
    fun parseFromClash(proxy: ClashProxy): Boolean {
        val name = proxy.obj("grpc-opts").string("grpc-service-name")
        if (name.isNotEmpty()) serviceName = name
        return true
    }

    /** xrayGRPC::ExportToLink. */
    fun exportToLink(): List<Pair<String, String>> {
        val q = ArrayList<Pair<String, String>>()
        if (authority.isNotEmpty()) q.add("authority" to authority)
        if (serviceName.isNotEmpty()) q.add("serviceName" to serviceName)
        if (multiMode) q.add("mode" to "multi")
        return q
    }

    /** xrayGRPC::ExportToJson. */
    fun exportToJson(): JsonObject {
        val obj = JsonObject()
        if (authority.isNotEmpty()) obj["authority"] = Hosts.toAceHost(authority)
        if (serviceName.isNotEmpty()) obj["serviceName"] = serviceName
        if (multiMode) obj["multiMode"] = multiMode
        return obj
    }

    /** xrayGRPC::Build. */
    fun build(ctx: BuildContext): JsonObject = exportToJson()
}

/** xrayKCP (xrayStreamSetting.h, xrayStreamSetting.cpp): mKCP; its old header and seed live in finalmask as mkcp-legacy masks. */
class XrayKcp {
    @JvmField var mtu: Long = DEFAULT_MTU
    @JvmField var tti: Long = DEFAULT_TTI
    @JvmField var uplinkCapacity: Long = DEFAULT_UPLINK_CAPACITY
    @JvmField var downlinkCapacity: Long = DEFAULT_DOWNLINK_CAPACITY
    @JvmField var cwndMultiplier: Long = DEFAULT_CWND_MULTIPLIER
    @JvmField var maxSendingWindow: Long = DEFAULT_MAX_SENDING_WINDOW

    companion object {
        const val DEFAULT_MTU = 1350L
        const val DEFAULT_TTI = 50L
        const val DEFAULT_UPLINK_CAPACITY = 5L
        const val DEFAULT_DOWNLINK_CAPACITY = 20L
        const val DEFAULT_CWND_MULTIPLIER = 1L
        const val DEFAULT_MAX_SENDING_WINDOW = 2097152L

        /** kXrayKCPValues (xrayStreamSetting.cpp): the Xray key of each field. */
        @JvmField
        val VALUES: List<Pair<String, KMutableProperty1<XrayKcp, Long>>> = listOf(
            "mtu" to XrayKcp::mtu,
            "tti" to XrayKcp::tti,
            "uplinkCapacity" to XrayKcp::uplinkCapacity,
            "downlinkCapacity" to XrayKcp::downlinkCapacity,
            "cwndMultiplier" to XrayKcp::cwndMultiplier,
            "maxSendingWindow" to XrayKcp::maxSendingWindow,
        )

        @JvmField
        val DEFAULTS: Map<String, Long> = mapOf(
            "mtu" to DEFAULT_MTU,
            "tti" to DEFAULT_TTI,
            "uplinkCapacity" to DEFAULT_UPLINK_CAPACITY,
            "downlinkCapacity" to DEFAULT_DOWNLINK_CAPACITY,
            "cwndMultiplier" to DEFAULT_CWND_MULTIPLIER,
            "maxSendingWindow" to DEFAULT_MAX_SENDING_WINDOW,
        )
    }

    fun parseFromLink(link: String): Boolean = parseFromLink(LinkParser.parse(link))

    /** xrayKCP::ParseFromLink: links carry only mtu and tti. */
    fun parseFromLink(url: ParsedLink): Boolean {
        val q = url.query
        for ((key, property) in listOf("mtu" to XrayKcp::mtu, "tti" to XrayKcp::tti)) {
            if (!q.has(key)) continue
            val text = q.value(key).trim()
            if (!acceptOptional(key, xrayKcpCheck(key, text, mtu), text)) continue
            Validation.toInt(text)?.let { property.set(this, it) }
        }
        return true
    }

    /** xrayKCP::ParseFromJson: an import drops a value Xray would refuse, with a warning. */
    fun parseFromJson(obj: JsonObject): Boolean {
        val importing = ParseDiag.active()
        for ((key, property) in VALUES) {
            if (!obj.contains(key)) continue
            val text = xrayKcpJsonText(obj[key])
            if (importing && !acceptOptional("kcpSettings.$key", xrayKcpCheck(key, text, mtu), text)) continue
            Validation.toInt(text)?.let { property.set(this, it) }
        }
        return true
    }

    /** xrayKCP::ExportToLink. */
    fun exportToLink(): List<Pair<String, String>> = listOf("mtu" to mtu.toString(), "tti" to tti.toString())

    /** xrayKCP::ExportToJson. */
    fun exportToJson(): JsonObject {
        val obj = JsonObject()
        for ((key, property) in VALUES) obj[key] = property.get(this)
        return obj
    }

    /** xrayKCP::Build. */
    fun build(ctx: BuildContext): JsonObject = exportToJson()
}

/**
 * xrayXDrive (xrayStreamSetting.h, xrayStreamSetting.cpp). XDRIVE has no share-link format: a link would carry the
 * storage secrets, so profiles travel as JSON.
 */
class XrayXDrive {
    @JvmField var service: String = "google-drive"
    @JvmField var remoteFolder: String = ""
    /** google-drive: ClientID, ClientSecret, RefreshToken; s3: AccessKeyID, SecretAccessKey[, SessionToken]; template: read as {secret0}, {secret1}, ... */
    @JvmField var secrets: MutableList<String> = ArrayList()
    @JvmField var templateSpec: JsonObject = JsonObject()
    /** s3 only; Xray addresses the bucket path-style unless s3PathStyle is false. */
    @JvmField var s3Endpoint: String = ""
    @JvmField var s3Region: String = ""
    @JvmField var s3Bucket: String = ""
    @JvmField var s3PathStyle: Boolean = true
    /** The stream's own address and port: a front the storage API is dialed through. */
    @JvmField var frontAddress: String = ""
    @JvmField var frontPort: Int = 0
    // 0 keeps Xray's default.
    @JvmField var segmentBytes: Long = 0
    @JvmField var flushIntervalMs: Long = 0
    @JvmField var pollIntervalMs: Long = 0
    @JvmField var maxPollIntervalMs: Long = 0
    @JvmField var sessionTtlSeconds: Long = 0
    @JvmField var concurrency: Long = 0
    @JvmField var eagerWindowMs: Long = 0
    @JvmField var holeTimeoutMs: Long = 0
    /** Kept as written; the editor has no fields for it. */
    @JvmField var xmux: JsonObject = JsonObject()

    companion object {
        /** xdriveTuning (xrayStreamSetting.cpp): the Xray key of each tuning field. */
        @JvmField
        val TUNING: List<Pair<String, KMutableProperty1<XrayXDrive, Long>>> = listOf(
            "segmentBytes" to XrayXDrive::segmentBytes,
            "flushIntervalMs" to XrayXDrive::flushIntervalMs,
            "pollIntervalMs" to XrayXDrive::pollIntervalMs,
            "maxPollIntervalMs" to XrayXDrive::maxPollIntervalMs,
            "sessionTtlSeconds" to XrayXDrive::sessionTtlSeconds,
            "concurrency" to XrayXDrive::concurrency,
            "eagerWindowMs" to XrayXDrive::eagerWindowMs,
            "holeTimeoutMs" to XrayXDrive::holeTimeoutMs,
        )
    }

    /** xrayXDrive::ParseFromJson. */
    fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty()) return false
        if (obj.contains("service")) {
            service = obj.string("service")
            if (service == "Google Drive") service = "google-drive"
        }
        if (obj.contains("remoteFolder")) remoteFolder = obj.string("remoteFolder")
        if (obj.contains("secrets")) secrets = jsonStringList(obj["secrets"], "xdriveSettings.secrets")
        if (obj.isObject("template")) templateSpec = obj.obj("template").copy()
        if (obj.isObject("s3")) {
            val s3 = obj.obj("s3")
            s3Endpoint = s3.string("endpoint")
            s3Region = s3.string("region")
            s3Bucket = s3.string("bucket")
            s3PathStyle = s3["pathStyle"] as? Boolean ?: true
        }
        for ((key, property) in TUNING) if (obj.contains(key)) property.set(this, obj.integer(key))
        if (obj.isObject("xmux")) xmux = obj.obj("xmux").copy()
        return true
    }

    /** xrayXDrive::ExportToJson. */
    fun exportToJson(): JsonObject {
        val obj = JsonObject()
        obj["service"] = service
        if (remoteFolder.isNotEmpty()) obj["remoteFolder"] = remoteFolder
        if (secrets.isNotEmpty()) obj["secrets"] = JsonValues.stringArray(secrets)
        if (templateSpec.isNotEmpty()) obj["template"] = templateSpec.copy()
        // Xray reads the s3 object only for the s3 service, so another service drops it.
        if (service == "s3") {
            val s3 = JsonObject()
            s3["endpoint"] = s3Endpoint
            if (s3Region.isNotEmpty()) s3["region"] = s3Region
            s3["bucket"] = s3Bucket
            if (!s3PathStyle) s3["pathStyle"] = false
            obj["s3"] = s3
        }
        for ((key, property) in TUNING) {
            val value = property.get(this)
            if (value != 0L) obj[key] = value
        }
        if (xmux.isNotEmpty()) obj["xmux"] = xmux.copy()
        return obj
    }

    /** xrayXDrive::Build. */
    fun build(ctx: BuildContext): JsonObject = exportToJson()
}

private class ClashWsOptions(proxy: ClashProxy) {
    var path: String? = null
    var ed: Int? = null
    var host: String? = null
    val headers = ArrayList<String>()

    init {
        val ws = proxy.obj("ws-opts")
        val wsPath = ws.string("path")
        if (wsPath.isNotEmpty()) {
            val (cleanPath, parsedEd) = splitEarlyDataFromPath(wsPath)
            path = cleanPath
            if (parsedEd != null) ed = parsedEd
        }
        // clashWsHeaders: Host goes to the host field (Xray httpupgrade refuses it inside headers, ws deprecates it
        // there); mihomo sends it as the HTTP Host and uses servername only for the SNI.
        var headerHost = ""
        for ((key, value) in ws.stringMap("headers")) {
            if (key.equals("host", ignoreCase = true)) {
                if (headerHost.isEmpty()) headerHost = value
                continue
            }
            headers.add(key)
            headers.add(value)
        }
        val servername = proxy.string("servername")
        host = if (headerHost.isNotEmpty()) headerHost else servername.ifEmpty { null }
    }
}
