package io.nekohasekai.sagernet.ui.adblock

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.proto.RuleSetPrefetcher
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.outbound.config.AdSrs
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

internal class AdSrsPicker(private val host: AdBlockActivity, private val onSaved: () -> Unit) {
    private var draft: MutableSet<String>? = null
    private fun selection() = draft ?: DataStore.adblockSrs.toMutableSet().also { draft = it }

    private val picker = host.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        host.lifecycleScope.launch {
            if (uri != null) {
                withContext(Dispatchers.IO) { runCatching { importFile(uri) } }
                    .onSuccess { selection().add(AdSrs.LOCAL + it) }
                    .onFailure {
                        Toast.makeText(host, host.getString(R.string.ruleset_import_failed, it.localizedMessage), Toast.LENGTH_LONG).show()
                    }
            }
            show()
        }
    }

    fun open() {
        draft = null
        show()
    }

    private fun importFile(uri: Uri): String {
        val resolver = host.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }.orEmpty().substringBeforeLast('.').take(50).ifBlank { "custom" }
        val bytes = requireNotNull(resolver.openInputStream(uri)).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(32768)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                require(out.size() + n <= RuleSetPrefetcher.MAX_SRS_BYTES) { "32 MiB" }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        // A correct magic header alone cannot prove that the core can load the set.
        require(RuleSetPrefetcher.isValidSrsBytes(bytes)) { "SRS" }
        val temp = java.io.File.createTempFile("adblock-", ".srs", host.cacheDir)
        try {
            temp.writeBytes(bytes)
            val path = org.json.JSONObject.quote(temp.absolutePath)
            io.v4war.mobile.Mobile.checkConfig(
                """{"route":{"rule_set":[{"type":"local","tag":"ad-check","format":"binary","path":$path}],"rules":[{"rule_set":["ad-check"],"action":"reject"}]}}"""
            )
        } finally {
            temp.delete()
        }
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }
        return RuleSetPrefetcher.importLocal("$name-$id", bytes).tag
    }

    private fun addUrl() {
        val input = TextInputEditText(host).apply {
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setHint(R.string.rule_set_add_url_hint)
        }
        val dialog = MaterialAlertDialogBuilder(host)
            .setTitle("HTTPS · SRS")
            .setView(LinearLayout(host).apply {
                val inset = (20 * resources.displayMetrics.density).toInt()
                setPadding(inset, inset / 2, inset, 0)
                addView(input, LinearLayout.LayoutParams(-1, -2))
            })
            .setPositiveButton(R.string.rule_set_add_url, null)
            .setNegativeButton(android.R.string.cancel, null)
            .present()
        dialog.setOnDismissListener { show() }
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val value = input.text.toString().trim()
            if (AdSrs.validUrl(value)) {
                selection().add(if (value == AdSrs.ALL_URL) AdSrs.ALL else value)
                dialog.dismiss()
            } else input.error = host.getString(R.string.rule_set_add_url_hint)
        }
    }

    private fun show() {
        host.lifecycleScope.launch {
            val cache = withContext(Dispatchers.IO) { RuleSetPrefetcher.listCached().associateBy { it.tag } }
            if (host.isFinishing || host.isDestroyed) return@launch
            val selected = selection()
            val dialog = BottomSheetDialog(host)
            fun dp(n: Int) = (host.resources.displayMetrics.density * n).toInt()
            val content = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(20), dp(18), dp(30))
            }
            val count = TextView(host).apply {
                setTextColor(ExpressiveSettingsHelper.resolveAccentColor(host))
                setPadding(0, dp(12), 0, dp(8))
            }
            fun refreshCount() {
                count.text = host.getString(R.string.adblock_categories_summary_title) + " · " + selected.size
            }
            refreshCount()
            val list = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
            ExpressiveSettingsHelper.styleExpressiveNestedBox(list, cornerRadiusDp = 18f, strokeAlpha = 90)
            val items = linkedSetOf(AdSrs.ALL).apply {
                addAll(selected)
                addAll(cache.keys.map { AdSrs.LOCAL + it })
            }
            for (item in items) {
                val tag = item.removePrefix(AdSrs.LOCAL)
                val label = when {
                    item == AdSrs.ALL -> "GeoSite · Ads All\ngeosite-category-ads-all.srs"
                    item.startsWith(AdSrs.LOCAL) -> cache[tag]?.let {
                        val name = tag.replace(Regex("-[0-9a-f]{16}$"), "")
                        val suffix = if (name != tag) " · " + tag.takeLast(4) else ""
                        "$name.srs · " + (it.bytes + 1023) / 1024 + " KiB" + suffix
                    }
                        ?: host.getString(R.string.start_info_missing, "$tag.srs")
                    else -> Uri.parse(item).let { uri -> uri.host.orEmpty() + " · " + uri.lastPathSegment }
                }
                list.addView(MaterialCheckBox(host).apply {
                    text = label
                    textSize = 14f
                    minHeight = dp(54)
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    isChecked = item in selected
                    setOnCheckedChangeListener { _, on ->
                        if (on) selected.add(item) else selected.remove(item)
                        refreshCount()
                    }
                }, LinearLayout.LayoutParams(-1, -2))
            }
            fun button(res: Int, action: () -> Unit) = MaterialButton(host, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setText(res)
                isAllCaps = false
                setOnClickListener { dialog.dismiss(); action() }
            }
            content.addView(TextView(host).apply {
                text = "AdBlock · SRS"
                textSize = 22f
                setTextColor(host.getColorAttr(android.R.attr.textColorPrimary))
                typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            })
            content.addView(TextView(host).apply {
                setTextColor(host.getColorAttr(android.R.attr.textColorPrimary))
                setText(R.string.ad_srs_scope)
                textSize = 14f
                setPadding(0, dp(8), 0, dp(14))
            })
            content.addView(LinearLayout(host).apply {
                addView(button(R.string.ruleset_import_local) {
                    try { picker.launch(arrayOf("*/*")) } catch (_: android.content.ActivityNotFoundException) {
                        Toast.makeText(host, R.string.file_manager_missing, Toast.LENGTH_LONG).show()
                        show()
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(button(R.string.rule_set_add_url, ::addUrl), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
            })
            content.addView(count)
            content.addView(list)
            val save = MaterialButton(host).apply {
                setText(R.string.apply)
                isAllCaps = false
                setOnClickListener {
                    val values = selected.toList()
                    val missing = values.firstOrNull { it.startsWith(AdSrs.LOCAL) && it.removePrefix(AdSrs.LOCAL) !in cache }
                    if (missing != null) {
                        Toast.makeText(host, host.getString(R.string.start_info_missing, missing.removePrefix(AdSrs.LOCAL)), Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    if (values != DataStore.adblockSrs) {
                        DataStore.adblockSrs = values
                        onSaved()
                    }
                    dialog.dismiss()
                }
            }
            content.addView(save, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            dialog.setContentView(NestedScrollView(host).apply { addView(content) })
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dialog.show()
        }
    }
}
