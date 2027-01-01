package io.nekohasekai.sagernet.adblock

import android.content.Context
import io.nekohasekai.sagernet.database.DataStore
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Only the UI process owns this preference. VPN restarts must not reset it. */
internal object AdBlockStartCard {
    private const val KEY = "last_inputs"

    private fun prefs(context: Context) =
        context.getSharedPreferences("adblock_start_card", Context.MODE_PRIVATE)

    internal fun signature(inputs: String, settings: List<Any>): String {
        val bytes = (inputs + settings.joinToString("\u0000")).toByteArray()
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun current(context: Context): String? = runCatching {
        if (!DataStore.adblockEnable) return "disabled"
        // The compiler hashes list contents, custom rules and exceptions. A scheduled
        // check, a new generation directory or a new timestamp alone is not a change.
        val manifest = File(FilterListUpdater.compiledDir(context), "manifest.json")
        val inputs = JSONObject(manifest.readText()).optString("inputs").ifBlank { return null }
        signature(inputs, listOf(
            DataStore.adblockSrs.sorted(), DataStore.adblockRoutingOnly, DataStore.adblockCname,
            DataStore.adblockProtectionLevel, DataStore.adblockBlockDohBypass,
            DataStore.adblockBypassApps.sorted(), DataStore.adblockLoggingEnabled,
            DataStore.adblockLogRetentionDays, DataStore.adblockUpdateIntervalHours,
            DataStore.adblockUpdateWifiOnly,
        ))
    }.getOrNull()

    @Synchronized
    fun initialize(context: Context) {
        if (!prefs(context).contains(KEY)) current(context)?.let { remember(context, it) }
    }

    internal fun changed(previous: String?, current: String): Boolean =
        previous != null && current != "disabled" && previous != current

    @Synchronized
    fun pending(context: Context): String? {
        val signature = current(context) ?: return null
        val previous = prefs(context).getString(KEY, null)
        if (previous == null || signature == "disabled") remember(context, signature)
        return signature.takeIf { changed(previous, signature) }
    }

    fun remember(context: Context, signature: String) {
        prefs(context).edit().putString(KEY, signature).apply()
    }
}
