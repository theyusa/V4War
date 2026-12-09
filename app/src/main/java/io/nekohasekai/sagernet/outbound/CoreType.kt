package io.nekohasekai.sagernet.outbound

/**
 * Core backend choice for dual-core proxy protocols (`socks`, `trojan`, `vless`, `vmess`, `shadowsocks`).
 */
enum class CoreType(val value: String) {
    AUTO("auto"),
    SING_BOX("sing-box"),
    XRAY("xray");

    companion object {
        @JvmField
        val VALUES = entries.map { it.value }

        @JvmStatic
        fun parse(raw: String?): CoreType = when (raw?.trim()?.lowercase()) {
            "sing-box", "singbox" -> SING_BOX
            "xray" -> XRAY
            else -> AUTO
        }
    }
}
