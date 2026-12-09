package io.nekohasekai.sagernet.outbound.config

import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.SecurityLevel
import io.nekohasekai.sagernet.outbound.common.QuicFields
import io.nekohasekai.sagernet.outbound.common.Tls
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues

/**
 * The built-in WARP hop of generate.cpp: the synthetic profile id (generate.h:98), the WireGuard or MASQUE endpoint
 * built from the warp_* settings (getWarpProfile, :475-524) and the missing-identity check of calculatePrerequisites
 * (:559-571). With enable_warp the main chain becomes [WARP as `proxy`, exit hop as `warp-bypass`, ...].
 */
object WarpHop {
    const val PROFILE_ID = -2408L

    const val MISSING_ERROR =
        "Warp is enabled but its config has not been generated. Please generate the Warp config first in Routing Settings."

    /** Whether the identity of the active warp_mode is incomplete (:559-567); amnezia also needs its packets. */
    @JvmStatic
    fun missing(settings: GeneratorSettings): Boolean =
        if (settings.warpMode == "masque") {
            settings.warpMasquePrivateKey.isEmpty() || settings.warpMasquePeerPublicKey.isEmpty() ||
                settings.warpMasqueEp.isEmpty() || settings.warpMasqueIfcAddrs.isEmpty()
        } else {
            settings.warpPrivateKey.isEmpty() || settings.warpPublicKey.isEmpty() ||
                settings.warpEp.isEmpty() || settings.warpIfcAddrs.isEmpty() ||
                (settings.warpMode == "amnezia" && settings.warpAmneziaPackets.isEmpty())
        }

    /** getWarpProfile (:475-524): named "warp", MTU 1280, an endpoint either way; amnezia turns AmneziaWG on. */
    @JvmStatic
    fun outbound(settings: GeneratorSettings): Outbound {
        if (settings.warpMode == "masque") {
            val (host, port) = splitEndpoint(settings.warpMasqueEp, 443)
            return WarpMasqueEndpoint().apply {
                name = "warp"
                server = host
                serverPort = port
                privateKey = settings.warpMasquePrivateKey
                peerPublicKey = settings.warpMasquePeerPublicKey
                address = settings.warpMasqueIfcAddrs.toMutableList()
                mtu = 1280
                if (settings.warpMasqueSni.isNotEmpty()) tls.server_name = settings.warpMasqueSni
                when (settings.warpMasqueHttpMode) {
                    1 -> {
                        httpVersion = 3
                        disableVersionFallback = true
                    }

                    2 -> httpVersion = 2
                }
            }
        }

        val (host, port) = splitEndpoint(settings.warpEp, 2408)
        return WarpWireGuardEndpoint().apply {
            name = "warp"
            server = host
            serverPort = port
            privateKey = settings.warpPrivateKey
            address = settings.warpIfcAddrs.toMutableList()
            peerPublicKey = settings.warpPublicKey
            peerAddress = host
            peerPort = port
            reserved = settings.warpReserved.mapTo(ArrayList()) { QtStrings.toInt(it) }
            persistentKeepalive = 10
            mtu = 1280
            if (settings.warpMode == "amnezia") {
                enableAmnezia = true
                jc = 4
                jmin = 40
                jmax = 70
                // Cloudflare expects the standard WireGuard headers.
                h1 = "1"
                h2 = "2"
                h3 = "3"
                h4 = "4"
                val packets = settings.warpAmneziaPackets
                i1 = packets.getOrElse(0) { "" }
                i2 = packets.getOrElse(1) { "" }
                i3 = packets.getOrElse(2) { "" }
                i4 = packets.getOrElse(3) { "" }
                i5 = packets.getOrElse(4) { "" }
            }
        }
    }

    /** splitWarpEndpoint (:457-473): host, host:port, [v6] or [v6]:port; a bare IPv6 address has no port. */
    @JvmStatic
    fun splitEndpoint(endpoint: String, defaultPort: Int): Pair<String, Int> {
        val ep = endpoint.trim()
        var host = ep
        var portText = ""
        if (ep.startsWith('[')) {
            val close = ep.indexOf(']')
            if (close < 0) return host to defaultPort
            host = ep.substring(1, close)
            if (ep.substring(close + 1).startsWith(':')) portText = ep.substring(close + 2)
        } else if (ep.count { it == ':' } == 1) {
            val separator = ep.lastIndexOf(':')
            host = ep.substring(0, separator)
            portText = ep.substring(separator + 1)
        }
        val parsed = QtStrings.toInt(portText)
        return host to if (parsed in 1..65535) parsed else defaultPort
    }

    /** Internal sing-box MASQUE endpoint used exclusively by built-in WARP mode. */
    internal class WarpMasqueEndpoint : Outbound("masque") {
        var privateKey: String = ""
        var peerPublicKey: String = ""
        var address: MutableList<String> = ArrayList()
        var mtu: Int = 1280
        var httpVersion: Int = 0
        var disableVersionFallback: Boolean = false
        @JvmField val tls: Tls = Tls().apply {
            enabled = true
            server_name = "consumer-masque.cloudflareclient.com"
        }
        @JvmField val quic: QuicFields = QuicFields()

        override fun hasTls(): Boolean = true
        override fun mustTls(): Boolean = true
        override fun hasQuic(): Boolean = true
        override fun getTls(): Tls = tls
        override fun getQuic(): QuicFields = quic
        override fun isEndpoint(): Boolean = true
        override fun displayType(): String = "WARP (MASQUE)"

        override fun security(): SecurityInfo =
            if (peerPublicKey.isNotEmpty()) SecurityInfo("TLS", "", SecurityLevel.Secure) else securityFromTls("")

        override fun build(ctx: BuildContext): BuildResult {
            if (privateKey.isEmpty()) return BuildResult(JsonObject(), "${displayTypeAndName()}: the private key is empty")
            if (address.isEmpty()) return BuildResult(JsonObject(), "${displayTypeAndName()}: no address is set")
            tls.enabled = true
            val obj = JsonObject()
            obj["type"] = "masque"
            if (name.isNotEmpty()) obj["tag"] = name
            obj.merge(baseBuild(ctx))
            obj["private_key"] = privateKey
            if (peerPublicKey.isNotEmpty()) obj["peer_public_key"] = peerPublicKey
            obj["address"] = JsonValues.stringArray(address)
            if (mtu > 0) obj["mtu"] = mtu
            if (httpVersion != 0) obj["http_version"] = httpVersion
            if (disableVersionFallback) obj["disable_version_fallback"] = true
            val tlsObject = tls.build(ctx)
            tlsObject.remove("reality")
            obj["tls"] = tlsObject
            obj.merge(quic.build(ctx))
            return BuildResult(obj)
        }
    }

    /** Internal sing-box WireGuard / AmneziaWG endpoint used exclusively by built-in WARP mode. */
    internal class WarpWireGuardEndpoint : Outbound("wireguard") {
        var privateKey: String = ""
        var address: MutableList<String> = ArrayList()
        var mtu: Int = 1280
        var peerAddress: String = ""
        var peerPort: Int = 2408
        var peerPublicKey: String = ""
        var reserved: MutableList<Int> = ArrayList()
        var persistentKeepalive: Int = 10
        var enableAmnezia: Boolean = false
        var jc: Int = 0
        var jmin: Int = 0
        var jmax: Int = 0
        var h1: String = ""
        var h2: String = ""
        var h3: String = ""
        var h4: String = ""
        var i1: String = ""
        var i2: String = ""
        var i3: String = ""
        var i4: String = ""
        var i5: String = ""

        override fun isEndpoint(): Boolean = true
        override fun displayType(): String = if (enableAmnezia) "WARP (AmneziaWG)" else "WARP (WireGuard)"
        override fun security(): SecurityInfo =
            SecurityInfo("Encrypted", if (enableAmnezia) "AmneziaWG" else "", SecurityLevel.Secure)

        override fun build(ctx: BuildContext): BuildResult {
            val obj = JsonObject()
            obj["type"] = "wireguard"
            if (name.isNotEmpty()) obj["tag"] = name
            obj.merge(dial.build(ctx))
            if (privateKey.isNotEmpty()) obj["private_key"] = privateKey
            if (address.isNotEmpty()) obj["address"] = JsonValues.stringArray(address)
            if (mtu > 0) obj["mtu"] = mtu
            if (enableAmnezia) {
                val awg = JsonObject()
                if (jc > 0) awg["jc"] = jc
                if (jmin > 0) awg["jmin"] = jmin
                if (jmax > 0) awg["jmax"] = jmax
                if (h1.isNotEmpty()) awg["h1"] = h1
                if (h2.isNotEmpty()) awg["h2"] = h2
                if (h3.isNotEmpty()) awg["h3"] = h3
                if (h4.isNotEmpty()) awg["h4"] = h4
                if (i1.isNotEmpty()) awg["i1"] = i1
                if (i2.isNotEmpty()) awg["i2"] = i2
                if (i3.isNotEmpty()) awg["i3"] = i3
                if (i4.isNotEmpty()) awg["i4"] = i4
                if (i5.isNotEmpty()) awg["i5"] = i5
                if (awg.isNotEmpty()) obj["amnezia_wg"] = awg
            }
            val peer = JsonObject()
            if (peerAddress.isNotEmpty()) peer["address"] = peerAddress
            if (peerPort > 0) peer["port"] = peerPort
            if (peerPublicKey.isNotEmpty()) peer["public_key"] = peerPublicKey
            if (reserved.isNotEmpty()) peer["reserved"] = JsonArray().also { arr -> reserved.forEach { arr.add(it) } }
            if (persistentKeepalive > 0) peer["persistent_keepalive_interval"] = persistentKeepalive
            peer["allowed_ips"] = JsonValues.stringArray(listOf("0.0.0.0/0", "::/0"))
            obj["peers"] = JsonArray.of(peer)
            return BuildResult(obj)
        }
    }
}
