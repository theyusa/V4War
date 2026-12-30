package io.nekohasekai.sagernet.outbound.common

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.CoreType
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.types.Shadowsocks
import io.nekohasekai.sagernet.outbound.types.Socks
import io.nekohasekai.sagernet.outbound.types.Vless

/**
 * Shared dual-core resolution and Xray outbound JSON builders for `socks`, `shadowsocks`, `trojan`, `vmess`, and
 * `vless`. Eliminates duplicated streamSettings / TLS / REALITY / mux assembly across the 5 protocols.
 */
object DualCoreBuilder {

    /**
     * Resolves whether a dual-core outbound runs on `sing-box` or `xray` given its [Outbound.coreType] and [ctx].
     * In `auto` mode:
     * - VLESS encryption (!= none) or `xtls-rprx-vision-udp443` requires Xray.
     * - Legacy TLS `h2` (`transport.type == "http"` with TLS enabled) requires sing-box (Option A).
     * - SOCKS4 and Shadowsocks SIP003 plugins require sing-box.
     * - Otherwise defers to [ctx.defaultCore], defaulting to sing-box when global is also `auto`.
     */
    fun resolveCore(outbound: Outbound, ctx: BuildContext): CoreType {
        val explicit = CoreType.parse(outbound.coreType)
        if (explicit != CoreType.AUTO) return explicit

        if (outbound is Vless) {
            if (outbound.flow == "xtls-rprx-vision-udp443") {
                return CoreType.XRAY
            }
        }
        val tlsOn = outbound.hasTls() && outbound.getTls().enabled
        if (outbound.hasTransport()) {
            val t = outbound.getTransport()
            if (t.type == "xhttp" && t.xhttp.downloadSettings.isNotEmpty()) return CoreType.XRAY
            if (t.type == "kcp" || t.type == "xdrive" || t.finalmask.isNotEmpty()) return CoreType.XRAY
            if (t.type == "http" && tlsOn && !t.rawHttpHeader) return CoreType.SING_BOX
        }
        if (outbound.hasXrayStream() && outbound.getXrayStream().finalmask.isNotEmpty()) {
            return CoreType.XRAY
        }
        if (outbound is Socks && outbound.version == 4) return CoreType.SING_BOX
        if (outbound is Shadowsocks && (outbound.plugin.isNotEmpty() || outbound.shadowTls != null || outbound.needsShadowTls)) return CoreType.SING_BOX

        if (tlsOn) {
            val tls = outbound.getTls()
            if (tls.certificate_public_key_sha256.isNotEmpty()) return CoreType.SING_BOX
            if (tls.certificate_sha256.isNotEmpty() && !tls.reality.enabled && tls.reality.public_key.isEmpty()) {
                return CoreType.XRAY
            }
        }
        return when (CoreType.parse(ctx.defaultCore)) {
            CoreType.XRAY -> CoreType.XRAY
            else -> CoreType.SING_BOX
        }
    }

    /**
     * Builds a complete Xray outbound JSON object (`protocol`, `settings`, `streamSettings`, optional `mux`).
     */
    fun buildOutbound(
        protocol: String,
        settings: JsonObject,
        transport: Transport?,
        tls: Tls?,
        multiplex: Multiplex?,
        dial: DialFields?,
        ctx: BuildContext,
        flow: String = "",
    ): BuildResult {
        val streamResult = buildStreamSettings(transport, tls, dial, ctx)
        if (!streamResult.ok) return streamResult

        val out = JsonObject()
        out["protocol"] = protocol
        out["settings"] = settings
        out["streamSettings"] = streamResult.json

        if (multiplex != null && flow.isEmpty()) {
            val muxEnabled = if (multiplex.unspecified) ctx.xrayMuxDefaultOn || ctx.muxDefaultOn else multiplex.enabled
            if (muxEnabled) {
                val concurrency = if (multiplex.max_streams > 0) multiplex.max_streams else ctx.xrayMuxConcurrency
                if (concurrency != 0) {
                    val mux = jsonObjectOf("enabled" to true, "concurrency" to concurrency)
                    if (ctx.xrayMuxXudpConcurrency != 0) mux["xudpConcurrency"] = ctx.xrayMuxXudpConcurrency
                    if (ctx.xrayMuxXudpProxyUDP443.isNotEmpty()) mux["xudpProxyUDP443"] = ctx.xrayMuxXudpProxyUDP443
                    out["mux"] = mux
                }
            }
        }
        return BuildResult(out)
    }

    /**
     * Builds Xray `streamSettings` for any of the 6 unified transports (`raw`, `grpc`, `xhttp`, `httpupgrade`, `ws`,
     * plaintext `http` -> `raw`+HTTP header) plus `tls` (with `allowInsecure`) or `reality` security.
     */
    fun buildStreamSettings(
        transport: Transport?,
        tls: Tls?,
        dial: DialFields?,
        ctx: BuildContext,
    ): BuildResult {
        val stream = JsonObject()
        val tlsOn = tls?.enabled == true

        val t = transport
        val rawType = t?.type?.trim()?.lowercase().orEmpty()
        when (rawType) {
            "", "tcp", "raw" -> stream["network"] = "raw"

            "http" -> {
                if (tlsOn && !t!!.rawHttpHeader) {
                    return BuildResult(
                        JsonObject(),
                        "TLS HTTP/2 (h2) transport is only supported on sing-box; switch Core to Auto or sing-box.",
                    )
                }
                stream["network"] = "raw"
                stream["rawSettings"] = buildRawHttpHeaderSettings(t!!)
            }

            "ws" -> {
                stream["network"] = "ws"
                stream["wsSettings"] = buildWsSettings(t!!)
            }

            "httpupgrade" -> {
                stream["network"] = "httpupgrade"
                stream["httpupgradeSettings"] = buildHttpUpgradeSettings(t!!)
            }

            "grpc" -> {
                stream["network"] = "grpc"
                stream["grpcSettings"] = buildGrpcSettings(t!!)
            }

            "xhttp" -> {
                stream["network"] = "xhttp"
                t!!.xhttp.host = t.host
                t.xhttp.path = t.path
                stream["xhttpSettings"] = t.xhttp.build(ctx)
            }

            "kcp", "mkcp" -> {
                stream["network"] = "kcp"
                stream["kcpSettings"] = t!!.kcp.build(ctx)
            }

            "xdrive" -> {
                stream["network"] = "xdrive"
                stream["xdriveSettings"] = t!!.xdrive.build(ctx)
                if (t.xdrive.frontAddress.isNotEmpty()) stream["address"] = Hosts.toAceHost(t.xdrive.frontAddress)
                if (t.xdrive.frontPort > 0) stream["port"] = t.xdrive.frontPort
            }

            else -> return BuildResult(JsonObject(), "Xray does not support \"$rawType\" transport.")
        }

        if (t != null && t.finalmask.isNotEmpty()) {
            val mask = t.finalmask.copy()
            upgradeXrayFinalmask(mask)
            if (mask.isNotEmpty()) stream["finalmask"] = mask
        }

        if (tls != null && tls.enabled) {
            val reality = tls.reality.enabled || tls.reality.public_key.isNotEmpty()
            if (tls.certificate_public_key_sha256.isNotEmpty()) {
                return BuildResult(JsonObject(), "Xray cannot enforce certificate_public_key_sha256")
            }
            if (tls.certificate_sha256.isNotEmpty()) {
                if (reality) return BuildResult(JsonObject(), "REALITY cannot enforce certificate_sha256")
                if (tls.certificate_sha256.any { pcsFromSha256List(listOf(it)).isEmpty() }) {
                    return BuildResult(JsonObject(), "Invalid certificate_sha256")
                }
            }
            if (reality) {
                val realityError = tls.reality.buildError()
                if (realityError.isNotEmpty()) return BuildResult(JsonObject(), realityError)
                stream["security"] = "reality"
                stream["realitySettings"] = buildRealitySettings(tls, ctx)
            } else {
                stream["security"] = "tls"
                stream["tlsSettings"] = buildTlsSettings(tls, ctx)
            }
        } else {
            stream["security"] = "none"
        }

        if (dial != null && dial.tcp_fast_open) {
            stream["sockopt"] = jsonObjectOf("tcpFastOpen" to true)
        }
        return BuildResult(stream)
    }

    private fun buildRawHttpHeaderSettings(t: Transport): JsonObject {
        val headers = JsonObject()
        if (t.host.isNotEmpty()) {
            val hosts = QtStrings.splitSkipEmpty(t.host, ",").map { Hosts.toAceHost(it.trim()) }
            headers["Host"] = JsonValues.stringArray(hosts)
        }
        val extraPairs = JsonValues.pairListToObject(t.headers)
        for (key in extraPairs.keys()) headers[key] = extraPairs[key]
        val request = jsonObjectOf(
            "version" to "1.1",
            "method" to t.method.ifEmpty { "GET" },
            "path" to JsonArray.of(t.path.ifEmpty { "/" }),
        )
        if (headers.isNotEmpty()) request["headers"] = headers
        return jsonObjectOf("header" to jsonObjectOf("type" to "http", "request" to request))
    }

    private fun buildWsSettings(t: Transport): JsonObject {
        val obj = JsonObject()
        val path = buildString {
            append(t.path.ifEmpty { "/" })
            if (t.max_early_data > 0 && !t.path.contains("?ed=")) {
                append("?ed=")
                append(t.max_early_data)
            }
        }
        obj["path"] = path
        if (t.host.isNotEmpty()) obj["host"] = Hosts.toAceHost(t.host)
        if (t.headers.isNotEmpty()) obj["headers"] = JsonValues.pairListToObject(t.headers)
        return obj
    }

    private fun buildHttpUpgradeSettings(t: Transport): JsonObject {
        val obj = JsonObject()
        obj["path"] = t.path.ifEmpty { "/" }
        if (t.host.isNotEmpty()) obj["host"] = Hosts.toAceHost(t.host)
        if (t.headers.isNotEmpty()) obj["headers"] = JsonValues.pairListToObject(t.headers)
        return obj
    }

    private fun buildGrpcSettings(t: Transport): JsonObject {
        val obj = JsonObject()
        if (t.service_name.isNotEmpty()) obj["serviceName"] = t.service_name
        val idleSecs = durationSeconds(t.idle_timeout)
        obj["idle_timeout"] = if (idleSecs > 0) idleSecs else 15
        val pingSecs = durationSeconds(t.ping_timeout)
        obj["health_check_timeout"] = if (pingSecs > 0) pingSecs else 10
        return obj
    }

    private fun buildTlsSettings(tls: Tls, ctx: BuildContext): JsonObject {
        val obj = JsonObject()
        if (!tls.disable_sni && tls.server_name.isNotEmpty()) obj["serverName"] = Hosts.toAceHost(tls.server_name)
        if (tls.insecure || ctx.skipCert) obj["allowInsecure"] = true
        if (tls.alpn.isNotEmpty()) obj["alpn"] = JsonValues.stringArray(tls.alpn)
        val fp = effectiveFingerprint(tls, ctx)
        if (fp.isNotEmpty()) obj["fingerprint"] = fp
        if (tls.cipher_suites.isNotEmpty()) obj["cipherSuites"] = tls.cipher_suites.joinToString(":")
        val pcs = pcsFromSha256List(tls.certificate_sha256)
        if (pcs.isNotEmpty()) obj["pinnedPeerCertSha256"] = pcs
        if (tls.ech.enabled) {
            val echVal = tls.ech.configBase64().ifEmpty {
                if (tls.ech.serverName.isNotEmpty() && tls.ech.resolver.isNotEmpty()) "${tls.ech.serverName}+${tls.ech.resolver}" else ""
            }
            if (echVal.isNotEmpty()) obj["echConfigList"] = echVal
        }
        if (ctx.xrayUseSystemCA) obj["useSystemCA"] = true
        return obj
    }

    private fun buildRealitySettings(tls: Tls, ctx: BuildContext): JsonObject {
        val obj = jsonObjectOf("show" to false)
        if (!tls.disable_sni && tls.server_name.isNotEmpty()) obj["serverName"] = Hosts.toAceHost(tls.server_name)
        val fp = effectiveFingerprint(tls, ctx)
        if (fp.isNotEmpty() && fp != TLS_UNSAFE_FINGERPRINT) obj["fingerprint"] = fp
        obj["password"] = tls.reality.public_key
        if (tls.reality.short_id.isNotEmpty()) obj["shortId"] = tls.reality.short_id
        return obj
    }

    private fun effectiveFingerprint(tls: Tls, ctx: BuildContext): String = when {
        tls.utls.supported && tls.utls.enabled && tls.utls.fingerPrint.isNotEmpty() -> tls.utls.fingerPrint
        ctx.utlsFingerprint.isNotEmpty() -> ctx.utlsFingerprint
        tls.reality.enabled || tls.reality.public_key.isNotEmpty() -> "random"
        else -> ""
    }

    private fun pcsFromSha256List(list: List<String>): String {
        val out = ArrayList<String>()
        for (raw in list) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val noColons = trimmed.replace(":", "")
            if (noColons.length == 64 && noColons.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                out.add(noColons.lowercase())
            } else {
                val converted = pcsFromCertificateSha256(listOf(trimmed))
                if (converted.isNotEmpty()) out.add(converted)
            }
        }
        return out.joinToString(",")
    }

    private fun durationSeconds(raw: String): Int {
        val t = raw.trim()
        if (t.isEmpty()) return 0
        val plain = t.toIntOrNull()
        if (plain != null) return plain
        if (t.endsWith("s") && !t.endsWith("ms") && !t.endsWith("us") && !t.endsWith("ns")) {
            return t.dropLast(1).toDoubleOrNull()?.toInt() ?: 0
        }
        if (t.endsWith("m")) return ((t.dropLast(1).toDoubleOrNull() ?: 0.0) * 60).toInt()
        return 0
    }
}
