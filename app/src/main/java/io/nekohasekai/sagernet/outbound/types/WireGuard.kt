package io.nekohasekai.sagernet.outbound.types

import io.nekohasekai.sagernet.validation.Empty

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.BuildResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.QtStrings
import io.nekohasekai.sagernet.outbound.SecurityInfo
import io.nekohasekai.sagernet.outbound.SecurityLevel
import io.nekohasekai.sagernet.outbound.import.ClashProxy
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.JsonValues
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.link.LinkBuilder
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.validation.addIssue
import io.nekohasekai.sagernet.validation.jsonStringList
import io.nekohasekai.sagernet.validation.vtr

/**
 * WireGuard / AmneziaWG endpoint aligned with v4war-sing-box/option/wireguard.go (`WireGuardEndpointOptions`)
 * and v4war-sing-box/option/wireguard_awg.go (`AmneziaWGOptions` embedded flat at the endpoint root).
 */
class WireGuard : Outbound("wireguard") {
    @JvmField var system: Boolean = false
    @JvmField var mtu: Int = 1408
    @JvmField var address: MutableList<String> = ArrayList()
    @JvmField var private_key: String = ""
    @JvmField var listen_port: Int = 0
    // The editor exposes the primary peer. Keep the other peers and split routes intact.
    private var remainingPeers = emptyList<JsonObject>()
    private var primaryRoutes: Any? = null
    @JvmField var peer_public_key: String = ""
    @JvmField var pre_shared_key: String = ""
    /** Comma-separated 3 bytes (e.g. "12,34,56") or base64 3-byte value. */
    @JvmField var reserved: String = ""
    /** Single integer seconds or AWG 3.x "min-max" range string. */
    @JvmField var persistent_keepalive_interval: String = ""
    @JvmField var workers: Int = 0
    @JvmField var udp_timeout: String = ""

    // AmneziaWG 2.0 / 3.x root fields
    @JvmField var enable_amnezia: Boolean = false
    @JvmField var jc: Int = 0
    @JvmField var jmin: Int = 0
    @JvmField var jmax: Int = 0
    @JvmField var s1: Int = 0
    @JvmField var s2: Int = 0
    @JvmField var s3: Int = 0
    @JvmField var s4: Int = 0
    @JvmField var h1: String = ""
    @JvmField var h2: String = ""
    @JvmField var h3: String = ""
    @JvmField var h4: String = ""
    @JvmField var i1: String = ""
    @JvmField var i2: String = ""
    @JvmField var i3: String = ""
    @JvmField var i4: String = ""
    @JvmField var i5: String = ""
    @JvmField var id: String = ""
    @JvmField var ip: String = ""
    @JvmField var ib: String = ""
    @JvmField var header_protection_key: String = ""
    @JvmField var content_padding_addition: String = ""
    @JvmField var rekey_after_time: String = ""
    @JvmField var rekey_timeout: String = ""
    @JvmField var reject_after_time: String = ""
    @JvmField var keepalive_timeout: String = ""
    @JvmField var max_handshake_attempts: String = ""
    @JvmField var random_trailers: Boolean = false
    @JvmField var disable_cookies: Boolean = false

    override fun isEndpoint(): Boolean = true
    override fun displayType(): String = if (hasAmnezia()) "AmneziaWG" else "WireGuard"
    override fun security(): SecurityInfo =
        SecurityInfo("Encrypted", if (hasAmnezia()) "AmneziaWG" else "", SecurityLevel.Secure)

    fun hasAmnezia(): Boolean = enable_amnezia ||
        jc > 0 || jmin > 0 || jmax > 0 ||
        s1 > 0 || s2 > 0 || s3 > 0 || s4 > 0 ||
        h1.isNotEmpty() || h2.isNotEmpty() || h3.isNotEmpty() || h4.isNotEmpty() ||
        i1.isNotEmpty() || i2.isNotEmpty() || i3.isNotEmpty() || i4.isNotEmpty() || i5.isNotEmpty() ||
        id.isNotEmpty() || ip.isNotEmpty() || ib.isNotEmpty() ||
        header_protection_key.isNotEmpty() || content_padding_addition.isNotEmpty() ||
        rekey_after_time.isNotEmpty() || rekey_timeout.isNotEmpty() ||
        reject_after_time.isNotEmpty() || keepalive_timeout.isNotEmpty() ||
        max_handshake_attempts.isNotEmpty() || random_trailers || disable_cookies

    override fun parseFromLink(link: String): Boolean {
        val url = LinkParser.parse(link)
        if (!url.isValid && !url.invalidPortOnly) return false
        super.parseFromLink(url)
        private_key = url.userName
        val q = url.query
        if (q.has("address")) {
            address = QtStrings.splitSkipEmpty(q.valueFully("address"), ",").mapTo(ArrayList()) { it.trim() }
        }
        val pub = q.valueFully("publickey").ifEmpty { q.valueFully("public_key") }
        if (pub.isNotEmpty()) peer_public_key = pub
        val psk = q.valueFully("presharedkey").ifEmpty { q.valueFully("pre_shared_key") }
        if (psk.isNotEmpty()) pre_shared_key = psk
        if (q.has("listen_port")) {
            listen_port = q.value("listen_port").toIntOrNull()?.takeIf { it in 0..65535 } ?: return false
        }
        if (q.has("mtu")) mtu = QtStrings.toInt(q.value("mtu"))
        if (q.has("reserved")) reserved = q.valueFully("reserved").trim()
        val keepalive = q.value("persistent_keepalive_interval").ifEmpty { q.value("keepalive") }
        if (keepalive.isNotEmpty()) persistent_keepalive_interval = keepalive.trim()
        if (q.has("workers")) workers = QtStrings.toInt(q.value("workers"))
        if (q.has("udp_timeout")) udp_timeout = q.value("udp_timeout").trim()
        if (q.has("system")) system = q.value("system") == "true" || q.value("system") == "1"

        // AmneziaWG query params
        if (q.has("jc")) jc = QtStrings.toInt(q.value("jc"))
        if (q.has("jmin")) jmin = QtStrings.toInt(q.value("jmin"))
        if (q.has("jmax")) jmax = QtStrings.toInt(q.value("jmax"))
        if (q.has("s1")) s1 = QtStrings.toInt(q.value("s1"))
        if (q.has("s2")) s2 = QtStrings.toInt(q.value("s2"))
        if (q.has("s3")) s3 = QtStrings.toInt(q.value("s3"))
        if (q.has("s4")) s4 = QtStrings.toInt(q.value("s4"))
        if (q.has("h1")) h1 = q.value("h1").trim()
        if (q.has("h2")) h2 = q.value("h2").trim()
        if (q.has("h3")) h3 = q.value("h3").trim()
        if (q.has("h4")) h4 = q.value("h4").trim()
        // Form encoders write the space inside <b 0x...> as '+', which no tag uses itself.
        if (q.has("i1")) i1 = q.valueFully("i1").replace('+', ' ')
        if (q.has("i2")) i2 = q.valueFully("i2").replace('+', ' ')
        if (q.has("i3")) i3 = q.valueFully("i3").replace('+', ' ')
        if (q.has("i4")) i4 = q.valueFully("i4").replace('+', ' ')
        if (q.has("i5")) i5 = q.valueFully("i5").replace('+', ' ')
        if (q.has("id")) id = q.value("id").trim()
        if (q.has("ip")) ip = q.value("ip").trim()
        if (q.has("ib")) ib = q.value("ib").trim()
        if (q.has("header_protection_key")) header_protection_key = q.valueFully("header_protection_key").trim()
        if (q.has("content_padding_addition")) content_padding_addition = q.value("content_padding_addition").trim()
        if (q.has("rekey_after_time")) rekey_after_time = q.value("rekey_after_time").trim()
        if (q.has("rekey_timeout")) rekey_timeout = q.value("rekey_timeout").trim()
        if (q.has("reject_after_time")) reject_after_time = q.value("reject_after_time").trim()
        if (q.has("keepalive_timeout")) keepalive_timeout = q.value("keepalive_timeout").trim()
        if (q.has("max_handshake_attempts")) max_handshake_attempts = q.value("max_handshake_attempts").trim()
        if (q.has("random_trailers")) random_trailers = q.value("random_trailers") == "true" || q.value("random_trailers") == "1"
        if (q.has("disable_cookies")) disable_cookies = q.value("disable_cookies") == "true" || q.value("disable_cookies") == "1"
        if (url.scheme.equals("awg", true) || url.scheme.equals("amneziawg", true) || hasAmnezia()) enable_amnezia = true

        if (serverPort == 0) serverPort = 51820
        return server.isNotEmpty()
    }

    override fun parseFromClash(node: JsonObject): Boolean {
        val proxy = ClashProxy(node)
        if (proxy.type != "wireguard") return false
        baseParseFromClash(proxy)
        private_key = proxy.string("private-key").ifEmpty { proxy.string("private_key") }
        peer_public_key = proxy.string("public-key").ifEmpty { proxy.string("public_key") }
        pre_shared_key = proxy.string("pre-shared-key").ifEmpty { proxy.string("pre_shared_key") }
        val addrs = ArrayList<String>()
        val ip4 = proxy.string("ip").trim()
        if (ip4.isNotEmpty()) addrs.add(if ('/' in ip4) ip4 else "$ip4/32")
        val ip6 = proxy.string("ipv6").trim()
        if (ip6.isNotEmpty()) addrs.add(if ('/' in ip6) ip6 else "$ip6/128")
        if (addrs.isNotEmpty()) address = addrs
        val m = proxy.int("mtu")
        if (m > 0) mtu = m
        val res = proxy.reserved("reserved")
        if (res.isNotEmpty()) reserved = res
        val ka = proxy.string("persistent-keepalive").ifEmpty { proxy.string("persistent_keepalive_interval") }
        if (ka.isNotEmpty()) persistent_keepalive_interval = ka
        val awg = proxy.obj("amnezia-wg-option")
        if (awg.node.isNotEmpty()) {
            jc = awg.int("jc")
            jmin = awg.int("jmin")
            jmax = awg.int("jmax")
            s1 = awg.int("s1")
            s2 = awg.int("s2")
            s3 = awg.int("s3")
            s4 = awg.int("s4")
            h1 = awg.string("h1")
            h2 = awg.string("h2")
            h3 = awg.string("h3")
            h4 = awg.string("h4")
            i1 = awg.string("i1")
            i2 = awg.string("i2")
            i3 = awg.string("i3")
            i4 = awg.string("i4")
            i5 = awg.string("i5")
            if (hasAmnezia()) enable_amnezia = true
        }
        return server.isNotEmpty()
    }

    override fun parseFromJson(obj: JsonObject): Boolean {
        if (obj.isEmpty() || obj.string("type") != "wireguard") return false
        super.parseFromJson(obj)
        if (obj.contains("system")) system = obj.bool("system")
        if (obj.contains("mtu")) mtu = obj.int("mtu")
        if (obj.contains("address")) address = jsonStringList(obj["address"], "address")
        if (obj.contains("private_key")) private_key = obj.string("private_key")
        if (obj.contains("listen_port")) listen_port = obj.int("listen_port")
        if (obj.contains("workers")) workers = obj.int("workers")
        if (obj.contains("udp_timeout")) udp_timeout = obj.string("udp_timeout")

        val peers = obj.array("peers")
        if (peers.any { it !is JsonObject }) return false
        remainingPeers = peers.drop(1).map { (it as JsonObject).copy() }
        primaryRoutes = (peers.firstOrNull() as? JsonObject)?.get("allowed_ips")?.let(JsonValues::deepCopy)
        if (obj.isArray("peers") && obj.array("peers").isNotEmpty()) {
            val peer = obj.array("peers")[0] as? JsonObject
            if (peer != null) {
                if (peer.contains("address")) server = Hosts.toAceHost(peer.string("address"))
                if (peer.contains("port")) serverPort = peer.int("port")
                if (peer.contains("public_key")) peer_public_key = peer.string("public_key")
                if (peer.contains("pre_shared_key")) pre_shared_key = peer.string("pre_shared_key")
                if (peer.contains("persistent_keepalive_interval")) {
                    persistent_keepalive_interval = peer.variantString("persistent_keepalive_interval")
                }
                if (peer.contains("reserved")) reserved = parseReservedFromJson(peer["reserved"])
            }
        } else {
            if (obj.contains("peer_public_key")) peer_public_key = obj.string("peer_public_key")
            if (obj.contains("pre_shared_key")) pre_shared_key = obj.string("pre_shared_key")
            if (obj.contains("reserved")) reserved = parseReservedFromJson(obj["reserved"])
        }

        // Flat AmneziaWG root fields
        if (obj.contains("jc")) jc = obj.int("jc")
        if (obj.contains("jmin")) jmin = obj.int("jmin")
        if (obj.contains("jmax")) jmax = obj.int("jmax")
        if (obj.contains("s1")) s1 = obj.int("s1")
        if (obj.contains("s2")) s2 = obj.int("s2")
        if (obj.contains("s3")) s3 = obj.int("s3")
        if (obj.contains("s4")) s4 = obj.int("s4")
        if (obj.contains("h1")) h1 = obj.variantString("h1")
        if (obj.contains("h2")) h2 = obj.variantString("h2")
        if (obj.contains("h3")) h3 = obj.variantString("h3")
        if (obj.contains("h4")) h4 = obj.variantString("h4")
        if (obj.contains("i1")) i1 = obj.string("i1")
        if (obj.contains("i2")) i2 = obj.string("i2")
        if (obj.contains("i3")) i3 = obj.string("i3")
        if (obj.contains("i4")) i4 = obj.string("i4")
        if (obj.contains("i5")) i5 = obj.string("i5")
        if (obj.contains("id")) id = obj.string("id")
        if (obj.contains("ip")) ip = obj.string("ip")
        if (obj.contains("ib")) ib = obj.string("ib")
        if (obj.contains("header_protection_key")) header_protection_key = obj.string("header_protection_key")
        if (obj.contains("content_padding_addition")) content_padding_addition = obj.variantString("content_padding_addition")
        if (obj.contains("rekey_after_time")) rekey_after_time = obj.variantString("rekey_after_time")
        if (obj.contains("rekey_timeout")) rekey_timeout = obj.variantString("rekey_timeout")
        if (obj.contains("reject_after_time")) reject_after_time = obj.variantString("reject_after_time")
        if (obj.contains("keepalive_timeout")) keepalive_timeout = obj.variantString("keepalive_timeout")
        if (obj.contains("max_handshake_attempts")) max_handshake_attempts = obj.variantString("max_handshake_attempts")
        if (obj.contains("random_trailers")) random_trailers = obj.bool("random_trailers")
        if (obj.contains("disable_cookies")) disable_cookies = obj.bool("disable_cookies")
        if (hasAmnezia()) enable_amnezia = true
        return true
    }

    override fun exportToLink(): String {
        // A single-endpoint URI would silently lose the other peers or widen split routes.
        if (remainingPeers.isNotEmpty() || (primaryRoutes != null &&
            primaryRoutes != JsonValues.stringArray(listOf("0.0.0.0/0", "::/0")))) return ""
        val url = LinkBuilder(if (hasAmnezia()) "awg" else "wireguard")
        url.host = server
        url.port = if (serverPort > 0) serverPort else 51820
        if (name.isNotEmpty()) url.fragment = name
        if (private_key.isNotEmpty()) url.setUserName(private_key)
        if (address.isNotEmpty()) url.addQueryItem("address", address.joinToString(","))
        if (peer_public_key.isNotEmpty()) url.addQueryItem("publickey", peer_public_key)
        if (pre_shared_key.isNotEmpty()) url.addQueryItem("presharedkey", pre_shared_key)
        if (listen_port > 0) url.addQueryItem("listen_port", listen_port.toString())
        if (mtu > 0) url.addQueryItem("mtu", mtu.toString())
        if (reserved.isNotEmpty()) url.addQueryItem("reserved", reserved)
        if (persistent_keepalive_interval.isNotEmpty()) url.addQueryItem("keepalive", persistent_keepalive_interval)
        if (workers > 0) url.addQueryItem("workers", workers.toString())
        if (udp_timeout.isNotEmpty()) url.addQueryItem("udp_timeout", udp_timeout)
        if (system) url.addQueryItem("system", "true")
        if (hasAmnezia()) {
            if (jc > 0) url.addQueryItem("jc", jc.toString())
            if (jmin > 0) url.addQueryItem("jmin", jmin.toString())
            if (jmax > 0) url.addQueryItem("jmax", jmax.toString())
            if (s1 > 0) url.addQueryItem("s1", s1.toString())
            if (s2 > 0) url.addQueryItem("s2", s2.toString())
            if (s3 > 0) url.addQueryItem("s3", s3.toString())
            if (s4 > 0) url.addQueryItem("s4", s4.toString())
            if (h1.isNotEmpty()) url.addQueryItem("h1", h1)
            if (h2.isNotEmpty()) url.addQueryItem("h2", h2)
            if (h3.isNotEmpty()) url.addQueryItem("h3", h3)
            if (h4.isNotEmpty()) url.addQueryItem("h4", h4)
            if (i1.isNotEmpty()) url.addQueryItem("i1", i1)
            if (i2.isNotEmpty()) url.addQueryItem("i2", i2)
            if (i3.isNotEmpty()) url.addQueryItem("i3", i3)
            if (i4.isNotEmpty()) url.addQueryItem("i4", i4)
            if (i5.isNotEmpty()) url.addQueryItem("i5", i5)
            if (id.isNotEmpty()) url.addQueryItem("id", id)
            if (ip.isNotEmpty()) url.addQueryItem("ip", ip)
            if (ib.isNotEmpty()) url.addQueryItem("ib", ib)
            if (header_protection_key.isNotEmpty()) url.addQueryItem("header_protection_key", header_protection_key)
            if (content_padding_addition.isNotEmpty()) url.addQueryItem("content_padding_addition", content_padding_addition)
            if (rekey_after_time.isNotEmpty()) url.addQueryItem("rekey_after_time", rekey_after_time)
            if (rekey_timeout.isNotEmpty()) url.addQueryItem("rekey_timeout", rekey_timeout)
            if (reject_after_time.isNotEmpty()) url.addQueryItem("reject_after_time", reject_after_time)
            if (keepalive_timeout.isNotEmpty()) url.addQueryItem("keepalive_timeout", keepalive_timeout)
            if (max_handshake_attempts.isNotEmpty()) url.addQueryItem("max_handshake_attempts", max_handshake_attempts)
            if (random_trailers) url.addQueryItem("random_trailers", "true")
            if (disable_cookies) url.addQueryItem("disable_cookies", "true")
        }
        url.addQueryItems(baseLinkQuery())
        return url.build()
    }

    private fun buildEndpointObject(includeTag: Boolean, ctx: BuildContext?): JsonObject {
        val obj = JsonObject()
        obj["type"] = "wireguard"
        if (includeTag && name.isNotEmpty()) obj["tag"] = name
        if (ctx != null) obj.merge(dial.build(ctx)) else obj.merge(dial.exportToJson())
        if (system) obj["system"] = true
        if (mtu > 0) obj["mtu"] = mtu
        if (address.isNotEmpty()) obj["address"] = JsonValues.stringArray(address)
        if (private_key.isNotEmpty()) obj["private_key"] = private_key
        if (listen_port > 0) obj["listen_port"] = listen_port
        if (workers > 0) obj["workers"] = workers
        if (udp_timeout.isNotEmpty()) obj["udp_timeout"] = udp_timeout

        if (hasAmnezia()) {
            // AmneziaWGOptions is embedded flat at the endpoint root in v4war-sing-box/option/wireguard.go.
            if (jc > 0) obj["jc"] = jc
            if (jmin > 0) obj["jmin"] = jmin
            if (jmax > 0) obj["jmax"] = jmax
            if (s1 > 0) obj["s1"] = s1
            if (s2 > 0) obj["s2"] = s2
            if (s3 > 0) obj["s3"] = s3
            if (s4 > 0) obj["s4"] = s4
            putAwgRange(obj, "h1", h1)
            putAwgRange(obj, "h2", h2)
            putAwgRange(obj, "h3", h3)
            putAwgRange(obj, "h4", h4)
            if (i1.isNotEmpty()) obj["i1"] = i1
            if (i2.isNotEmpty()) obj["i2"] = i2
            if (i3.isNotEmpty()) obj["i3"] = i3
            if (i4.isNotEmpty()) obj["i4"] = i4
            if (i5.isNotEmpty()) obj["i5"] = i5
            if (id.isNotEmpty()) obj["id"] = id
            if (ip.isNotEmpty()) obj["ip"] = ip
            if (ib.isNotEmpty()) obj["ib"] = ib
            if (header_protection_key.isNotEmpty()) obj["header_protection_key"] = header_protection_key
            putAwgRange(obj, "content_padding_addition", content_padding_addition)
            putAwgRange(obj, "rekey_after_time", rekey_after_time)
            putAwgRange(obj, "rekey_timeout", rekey_timeout)
            putAwgRange(obj, "reject_after_time", reject_after_time)
            putAwgRange(obj, "keepalive_timeout", keepalive_timeout)
            putAwgRange(obj, "max_handshake_attempts", max_handshake_attempts)
            if (random_trailers) obj["random_trailers"] = true
            if (disable_cookies) obj["disable_cookies"] = true
        }

        val peer = JsonObject()
        if (server.isNotEmpty()) peer["address"] = server
        if (serverPort > 0) peer["port"] = serverPort
        if (peer_public_key.isNotEmpty()) peer["public_key"] = peer_public_key
        if (pre_shared_key.isNotEmpty()) peer["pre_shared_key"] = pre_shared_key
        if (primaryRoutes != null) peer["allowed_ips"] = JsonValues.deepCopy(primaryRoutes!!)
        else if (remainingPeers.isEmpty()) peer["allowed_ips"] = JsonValues.stringArray(listOf("0.0.0.0/0", "::/0"))
        putAwgRange(peer, "persistent_keepalive_interval", persistent_keepalive_interval)
        val resBytes = parseReservedBytes(reserved)
        if (resBytes.isNotEmpty()) {
            peer["reserved"] = JsonArray().also { arr -> resBytes.forEach { arr.add(it) } }
        }
        obj["peers"] = JsonArray.of(peer).also { peers -> remainingPeers.forEach { peers.add(it.copy()) } }
        return obj
    }

    override fun exportToJson(): JsonObject = buildEndpointObject(includeTag = true, ctx = null)

    /** Standard wg-quick / AmneziaWG .conf export (f4319968). */
    fun exportToConf(dns: List<String>): String {
        val conf = StringBuilder("[Interface]\n")
        fun add(key: String, value: String) {
            val clean = value.trim().replace(Regex("\\s+"), " ")
            if (clean.isNotEmpty()) conf.append(key).append(" = ").append(clean).append('\n')
        }
        add("# Name", name)
        add("PrivateKey", private_key)
        add("Address", address.joinToString(", "))
        add("DNS", dns.joinToString(", "))
        if (mtu > 0) add("MTU", mtu.toString())
        if (enable_amnezia) {
            if (jc > 0) add("Jc", jc.toString())
            if (jmin > 0) add("Jmin", jmin.toString())
            if (jmax > 0) add("Jmax", jmax.toString())
            if (s1 > 0) add("S1", s1.toString())
            if (s2 > 0) add("S2", s2.toString())
            if (s3 > 0) add("S3", s3.toString())
            if (s4 > 0) add("S4", s4.toString())
            add("H1", h1)
            add("H2", h2)
            add("H3", h3)
            add("H4", h4)
            add("I1", i1)
            add("I2", i2)
            add("I3", i3)
            add("I4", i4)
            add("I5", i5)
            add("Id", id)
            add("Ip", ip)
            add("Ib", ib)
            add("HeaderProtectionKey", header_protection_key)
            add("ContentPaddingAddition", content_padding_addition)
            add("RekeyAfterTime", rekey_after_time)
            add("RekeyTimeout", rekey_timeout)
            add("RejectAfterTime", reject_after_time)
            add("KeepaliveTimeout", keepalive_timeout)
            add("MaxHandshakeAttempts", max_handshake_attempts)
            if (random_trailers) add("RandomTrailers", "on")
            if (disable_cookies) add("DisableCookies", "on")
        }

        conf.append("\n[Peer]\n")
        add("PublicKey", peer_public_key)
        add("PresharedKey", pre_shared_key)
        add("AllowedIPs", "0.0.0.0/0, ::/0")
        if (server.isNotEmpty() && serverPort > 0) {
            add("Endpoint", Hosts.displayAddress(Hosts.toAceHost(server), serverPort))
        }
        val keepalive = if (enable_amnezia) persistent_keepalive_interval else persistent_keepalive_interval.substringBefore('-')
        add("PersistentKeepalive", keepalive)
        val resBytes = parseReservedBytes(reserved)
        if (resBytes.isNotEmpty()) add("# Reserved", resBytes.joinToString(", "))
        return conf.toString()
    }

    override fun build(ctx: BuildContext): BuildResult = BuildResult(buildEndpointObject(includeTag = false, ctx = ctx))

    override fun validate(issues: MutableList<Issue>, ctx: BuildContext) {
        super.validate(issues, ctx)
        if (private_key.isBlank()) {
            issues.addIssue(Severity.Error, "private_key", vtr(R.string.validation_import_wg_no_private_key))
        } else {
            issues.addIssue(
                Severity.Error,
                "private_key",
                Validation.base64Key(private_key, 32, urlAlphabet = false, padded = true, empty = Empty.Required),
                private_key,
            )
        }
        if (peer_public_key.isBlank()) {
            issues.addIssue(Severity.Error, "peer_public_key", vtr(R.string.validation_import_wg_no_public_key))
        } else {
            issues.addIssue(
                Severity.Error,
                "peer_public_key",
                Validation.base64Key(peer_public_key, 32, urlAlphabet = false, padded = true, empty = Empty.Required),
                peer_public_key,
            )
        }
        if (pre_shared_key.isNotBlank()) {
            issues.addIssue(
                Severity.Error,
                "pre_shared_key",
                Validation.base64Key(pre_shared_key, 32, urlAlphabet = false, padded = true, empty = Empty.Allowed),
                pre_shared_key,
            )
        }
        if (address.isEmpty()) {
            issues.addIssue(Severity.Error, "address", vtr(R.string.validation_wg_address_required))
        } else {
            for (addr in address) {
                issues.addIssue(
                    Severity.Error,
                    "address",
                    Validation.cidr(addr, empty = Empty.Required),
                    addr,
                )
            }
        }
        if (mtu != 0) {
            issues.addIssue(
                Severity.Error,
                "mtu",
                Validation.int(mtu.toString(), 576, 65535, empty = Empty.Required),
                mtu.toString(),
            )
        }
        if (reserved.isNotBlank() && parseReservedBytes(reserved).size != 3) {
            issues.addIssue(Severity.Error, "reserved", vtr(R.string.validation_wg_reserved), reserved)
        }
        issues.addIssue(Severity.Error, "udp_timeout", Validation.duration(udp_timeout), udp_timeout)
    }

    companion object {
        internal fun putAwgRange(obj: JsonObject, key: String, raw: String) {
            val t = raw.trim()
            if (t.isEmpty() || t == "0") return
            val single = t.toLongOrNull()
            if (single != null && single > 0) {
                obj[key] = single
            } else {
                obj[key] = t
            }
        }

        internal fun parseReservedBytes(raw: String): List<Int> {
            val t = raw.trim()
            if (t.isEmpty()) return emptyList()
            if (',' in t) {
                val parts = t.split(',').map { it.trim().toIntOrNull() }
                if (parts.size == 3 && parts.all { it != null && it in 0..255 }) {
                    return parts.map { it!! }
                }
                return emptyList()
            }
            val decoded = Base64Strict.decode(t)
            if (decoded != null && decoded.size == 3) {
                return decoded.map { it.toInt() and 0xFF }
            }
            return emptyList()
        }

        internal fun parseReservedFromJson(value: Any?): String = when (value) {
            is JsonArray -> value.mapNotNull { (it as? Number)?.toInt() }.joinToString(",")
            is String -> {
                val bytes = parseReservedBytes(value)
                if (bytes.size == 3) bytes.joinToString(",") else value.trim()
            }
            else -> ""
        }
    }
}
