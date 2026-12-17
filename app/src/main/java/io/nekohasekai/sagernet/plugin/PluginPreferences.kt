package io.nekohasekai.sagernet.plugin

import android.content.Context
import android.content.SharedPreferences
import io.nekohasekai.sagernet.SagerNet
import java.util.concurrent.ConcurrentHashMap

/**
 * Per-protocol default preferences for installed external protocol plugins.
 * Stores protocol-wide defaults (local SOCKS5 port, startup timeout, extra JSON) cleanly
 * separate from per-profile settings. Falls back to in-memory storage on bare JVM tests.
 */
object PluginPreferences {

    private const val PREF_FILE = "v4war_plugin_prefs"
    const val DEFAULT_STARTUP_TIMEOUT_MS = 2500L
    const val MIN_STARTUP_TIMEOUT_MS = 500L
    const val MAX_STARTUP_TIMEOUT_MS = 30_000L

    private val memoryFallback = ConcurrentHashMap<String, String>()

    private fun norm(protocolType: String): String = protocolType.trim().lowercase()

    private fun keyPort(protocolType: String) = "port:${norm(protocolType)}"
    private fun keyTimeout(protocolType: String) = "timeout:${norm(protocolType)}"
    private fun keyExtraJson(protocolType: String) = "extra:${norm(protocolType)}"

    private fun prefs(): SharedPreferences? = runCatching {
        SagerNet.application.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
    }.getOrNull()

    private fun getString(key: String): String? {
        val sp = prefs() ?: return memoryFallback[key]
        return sp.getString(key, null)
    }

    private fun putString(key: String, value: String?) {
        val sp = prefs()
        if (sp == null) {
            if (value == null) memoryFallback.remove(key) else memoryFallback[key] = value
            return
        }
        sp.edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.apply()
    }

    @JvmStatic
    fun defaultLocalPort(protocolType: String): Int {
        if (norm(protocolType).isEmpty()) return 0
        val parsed = getString(keyPort(protocolType))?.toIntOrNull() ?: 0
        return if (parsed in 1..65535) parsed else 0
    }

    @JvmStatic
    fun setDefaultLocalPort(protocolType: String, port: Int) {
        if (norm(protocolType).isEmpty()) return
        val clamped = if (port in 1..65535) port else 0
        putString(keyPort(protocolType), if (clamped == 0) null else clamped.toString())
    }

    @JvmStatic
    fun startupTimeoutMs(protocolType: String): Long {
        if (norm(protocolType).isEmpty()) return DEFAULT_STARTUP_TIMEOUT_MS
        val parsed = getString(keyTimeout(protocolType))?.toLongOrNull() ?: DEFAULT_STARTUP_TIMEOUT_MS
        return parsed.coerceIn(MIN_STARTUP_TIMEOUT_MS, MAX_STARTUP_TIMEOUT_MS)
    }

    @JvmStatic
    fun setStartupTimeoutMs(protocolType: String, timeoutMs: Long) {
        if (norm(protocolType).isEmpty()) return
        val clamped = timeoutMs.coerceIn(MIN_STARTUP_TIMEOUT_MS, MAX_STARTUP_TIMEOUT_MS)
        putString(keyTimeout(protocolType), if (clamped == DEFAULT_STARTUP_TIMEOUT_MS) null else clamped.toString())
    }

    @JvmStatic
    fun defaultExtraConfig(protocolType: String): String {
        if (norm(protocolType).isEmpty()) return ""
        return getString(keyExtraJson(protocolType)).orEmpty()
    }

    @JvmStatic
    fun setDefaultExtraConfig(protocolType: String, json: String) {
        if (norm(protocolType).isEmpty()) return
        val trimmed = json.trim()
        putString(keyExtraJson(protocolType), trimmed.ifEmpty { null })
    }

    @JvmStatic
    fun resetProtocol(protocolType: String) {
        if (norm(protocolType).isEmpty()) return
        putString(keyPort(protocolType), null)
        putString(keyTimeout(protocolType), null)
        putString(keyExtraJson(protocolType), null)
    }

    internal fun clearMemoryForTest() {
        memoryFallback.clear()
    }
}
