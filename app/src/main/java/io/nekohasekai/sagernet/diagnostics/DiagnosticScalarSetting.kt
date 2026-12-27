package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.outbound.config.GeneratorSettings

/** Bounded scalar overlays; imported values never become arbitrary preferences or JSON paths. */
sealed class DiagnosticScalarValue {
    data class Integer(val value: Int) : DiagnosticScalarValue()
    data class Choice(val value: String) : DiagnosticScalarValue()

    val display: String get() = when (this) {
        is Integer -> value.toString()
        is Choice -> value
    }
}

enum class DiagnosticScalarSetting(val wireName: String, val configPath: String) {
    TUN_MTU("tun_mtu", "tun.mtu"),
    TUN_STACK("tun_stack", "tun.stack"),
    DNS_CACHE_CAPACITY("dns_cache_capacity", "dns.cache_capacity");

    fun parse(raw: Any?): DiagnosticScalarValue = when (this) {
        TUN_MTU -> parseInteger(raw, 1280..9000)
        DNS_CACHE_CAPACITY -> parseInteger(raw, 1024..262144)
        TUN_STACK -> DiagnosticScalarValue.Choice((raw as? String)?.takeIf {
            it in setOf("auto", "gvisor", "mixed", "system")
        } ?: error("Unsupported TUN stack"))
    }

    fun apply(settings: GeneratorSettings, value: DiagnosticScalarValue): GeneratorSettings {
        requireValid(value)
        return when (this) {
            TUN_MTU -> settings.copy(tunMtu = (value as DiagnosticScalarValue.Integer).value)
            DNS_CACHE_CAPACITY -> settings.copy(dnsCacheCapacity = (value as DiagnosticScalarValue.Integer).value)
            TUN_STACK -> settings.copy(tunStack = (value as DiagnosticScalarValue.Choice).value.takeUnless { it == "auto" }.orEmpty())
        }
    }

    fun read(settings: GeneratorSettings): DiagnosticScalarValue = when (this) {
        TUN_MTU -> DiagnosticScalarValue.Integer(settings.tunMtu)
        DNS_CACHE_CAPACITY -> DiagnosticScalarValue.Integer(settings.dnsCacheCapacity)
        TUN_STACK -> DiagnosticScalarValue.Choice(settings.tunStack.ifEmpty { "auto" })
    }

    fun requireValid(value: DiagnosticScalarValue) {
        val raw = when (value) {
            is DiagnosticScalarValue.Integer -> value.value.toLong()
            is DiagnosticScalarValue.Choice -> value.value
        }
        require(parse(raw) == value)
    }

    private fun parseInteger(raw: Any?, bounds: IntRange): DiagnosticScalarValue.Integer {
        val value = raw as? Long ?: error("Expected integer")
        require(value >= bounds.first && value <= bounds.last) { "Diagnostic setting out of range" }
        return DiagnosticScalarValue.Integer(value.toInt())
    }

    companion object {
        fun fromWireName(name: String) = entries.firstOrNull { it.wireName == name }
        fun fromConfigPath(path: String) = entries.firstOrNull { it.configPath == path }
    }
}
