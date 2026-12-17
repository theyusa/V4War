package io.nekohasekai.sagernet.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.FragmentActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.database.backup.EncryptedBackup
import io.nekohasekai.sagernet.database.backup.EncryptedShareLink
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.databinding.LayoutRouteRemotePromptBinding
import io.nekohasekai.sagernet.databinding.LayoutSubscribeChoiceBinding
import io.nekohasekai.sagernet.group.SubscriptionClient
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.outbound.link.Base64Strict
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.ui.route.RouteImports
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

/**
 * The desktop's import entry points (mainwindow_deeplink.cpp): pasted, scanned or shared text
 * (import_or_handle_deeplink, import_text), the throne:// deep links and the "Add this subscription?" prompt.
 * Imports go to group [gid] of each call, the current group when it is negative.
 */
object SubscribeFlows {

    /** A subscription to add: the URL and the group name the link suggests (may be empty). */
    class SubscribeLink(val url: String, val name: String)

    private const val MAX_IMPORT_FILE_SIZE = 50L * 1024 * 1024

    private fun isAppDeepLink(text: String): Boolean =
        text.startsWith("v4war://", ignoreCase = true) || text.startsWith("throne://", ignoreCase = true)

    /** Text from the clipboard, a scan or a share: http(s) URL → the desktop's 3-way choice, links/documents → import into [gid] (current group when negative). */
    fun importText(activity: FragmentActivity, text: String, gid: Long = -1L) {
        val content = text.trim()
        if (content.isEmpty()) return
        if (EncryptedShareLink.isEncryptedLink(content)) {
            promptDecryptAndImport(activity, content, gid)
            return
        }
        if (isAppDeepLink(content)) {
            openDeepLink(activity, content, gid)
            return
        }
        subscribeLink(content)?.let {
            addSubscription(activity, it.url, it.name)
            return
        }
        if (content.startsWith("http://") || content.startsWith("https://")) {
            chooseUrlImport(activity, content, gid)
            return
        }
        PluginManager.isOnlyMissingPluginLinks(activity, content)?.let { match ->
            PluginManagerActivity.openForMissingPlugin(
                activity,
                match.entry.protocolType,
                match.scheme,
            )
            return
        }
        importInto(activity, content, gid)
    }

    private fun promptDecryptAndImport(
        activity: FragmentActivity,
        encryptedLink: String,
        gid: Long,
        wrongPassword: Boolean = false,
    ) {
        val pad = dp2px(20)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp2px(8), pad, 0)
        }
        val passInput = EditText(activity).apply {
            hint = activity.getString(R.string.backup_password_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            if (wrongPassword) {
                error = activity.getString(R.string.backup_error_wrong_password)
            }
        }
        container.addView(passInput)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.share_encrypted_import_title)
            .setMessage(R.string.share_encrypted_import_prompt)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .showExpressive()

        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val password = passInput.text?.toString().orEmpty()
            if (password.isEmpty()) {
                passInput.error = activity.getString(R.string.backup_password_empty)
                return@setOnClickListener
            }
            dialog.dismiss()
            val chars = password.toCharArray()
            runOnDefaultDispatcher {
                try {
                    val decrypted = EncryptedShareLink.decrypt(encryptedLink, chars)
                    onMainDispatcher {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            importText(activity, decrypted, gid)
                        }
                    }
                } catch (_: EncryptedBackup.WrongPasswordException) {
                    onMainDispatcher {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            promptDecryptAndImport(activity, encryptedLink, gid, wrongPassword = true)
                        }
                    }
                } catch (e: Exception) {
                    Logs.w(e)
                    onMainDispatcher {
                        Toast.makeText(activity, e.readableMessage, Toast.LENGTH_LONG).show()
                    }
                } finally {
                    chars.fill('\u0000')
                }
            }
        }
    }

    /** Several payloads at once (importFromFiles): each URL or deep link on its own, the rest as one import. */
    fun importTexts(activity: FragmentActivity, payloads: List<String>, gid: Long = -1L) {
        val batch = ArrayList<String>()
        for (payload in payloads.map { it.trim() }.filter { it.isNotEmpty() }) {
            val single = payload.startsWith("http://") || payload.startsWith("https://") ||
                EncryptedShareLink.isEncryptedLink(payload) ||
                isAppDeepLink(payload) || subscribeLink(payload) != null
            if (single) importText(activity, payload, gid) else batch.add(payload)
        }
        if (batch.isNotEmpty()) importInto(activity, batch.joinToString("\n"), gid)
    }

    /** "Add this subscription?" with the "Auto update" checkbox (v4war://addsub, throne://addsub, clash://install-config). */
    fun addSubscription(activity: FragmentActivity, url: String, name: String) {
        val link = url.trim()
        if (link.isEmpty()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.grp_add_subscription)
                .setMessage(R.string.grp_no_subscription_url)
                .setPositiveButton(android.R.string.ok, null)
                .showExpressive()
            return
        }
        val groupName = name.trim().ifEmpty { hostOf(link) }
        val binding = LayoutRouteRemotePromptBinding.inflate(activity.layoutInflater)
        binding.message.text = activity.getString(R.string.grp_add_subscription_prompt, groupName, link)
        binding.autoUpdate.setText(R.string.grp_auto_update)
        binding.autoUpdate.isChecked = true
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.grp_add_subscription)
            .setView(binding.root)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                subscribe(activity, link, groupName, binding.autoUpdate.isChecked)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showExpressive()
    }

    /**
     * v4war://addsub/<base64 of "url#name"> or legacy throne://addsub/<base64 of "url#name"> (handle_deeplink_impl)
     * or clash://install-config?url=&name=; null for any other text. An addsub link whose payload does not decode is null too.
     */
    fun subscribeLink(text: String): SubscribeLink? {
        val content = text.trim()
        if (content.contains('\n')) return null
        if (content.startsWith("clash://install-config", ignoreCase = true)) {
            val uri = Uri.parse(content)
            return SubscribeLink(uri.getQueryParameter("url").orEmpty(), uri.getQueryParameter("name").orEmpty())
        }
        if (!isAppDeepLink(content)) return null
        val uri = Uri.parse(content)
        if (!uri.host.equals("addsub", ignoreCase = true)) return null
        val path = uri.path ?: return null
        if (!path.startsWith('/')) return null
        val data = Base64Strict.decode(path.substring(1))?.takeIf { it.isNotEmpty() }?.toString(Charsets.UTF_8)
            ?: return null
        val hash = data.indexOf('#')
        if (hash < 0) return SubscribeLink(data.trim(), "")
        return SubscribeLink(data.substring(0, hash).trim(), Uri.decode(data.substring(hash + 1)))
    }

    fun importUri(activity: FragmentActivity, uri: Uri, gid: Long = -1L) =
        importUris(activity, listOf(uri), gid)

    /**
     * importFromFiles for files picked, opened or shared (backups already taken out): each file's text, or each entry
     * of a zip (Android extra); URLs and deep links on their own, the rest as one import. What cannot be read is
     * logged, and shown only when nothing else is left to import.
     */
    fun importUris(activity: FragmentActivity, uris: List<Uri>, gid: Long = -1L) {
        if (uris.isEmpty()) return
        runOnDefaultDispatcher {
            val payloads = ArrayList<String>()
            val problems = ArrayList<String>()
            for (uri in uris) readPayloads(activity, uri, payloads, problems)
            for (problem in problems) Logs.w(problem)
            onMainDispatcher {
                if (activity.isFinishing || activity.isDestroyed) return@onMainDispatcher
                when {
                    payloads.isNotEmpty() -> importPayloads(activity, payloads, gid)
                    problems.size == 1 -> notify(activity, problems[0])
                    problems.isNotEmpty() -> SubscriptionReportDialog.show(
                        activity, activity.getString(R.string.validation_import_title), problems.joinToString("\n")
                    )
                }
            }
        }
    }

    private fun importPayloads(activity: FragmentActivity, payloads: List<String>, gid: Long) {
        val batch = ArrayList<String>()
        for (text in payloads) {
            val single = text.startsWith("http://") || text.startsWith("https://") ||
                isAppDeepLink(text) || subscribeLink(text) != null
            if (single) importText(activity, text, gid) else batch.add(text)
        }
        if (batch.isNotEmpty()) importInto(activity, batch, gid)
    }

    // ------------------------------------------------------------------------------------------------ flows

    /** handle_deeplink_impl: add → import, route/remoteroute → the route import, addsub → subscribe. */
    private fun openDeepLink(activity: FragmentActivity, link: String, gid: Long) {
        val command = Uri.parse(link).host.orEmpty()
        when {
            command.equals("add", ignoreCase = true) -> importInto(activity, link, gid)
            RouteImports.isRouteLink(link) -> importRoute(activity, link)
            command.equals("addsub", ignoreCase = true) -> {
                val sub = subscribeLink(link) ?: return
                addSubscription(activity, sub.url, sub.name)
            }

            else -> {
                val message = activity.getString(R.string.grp_unknown_deeplink, command)
                Logs.w(message)
                notify(activity, message)
            }
        }
    }

    private fun importRoute(activity: FragmentActivity, link: String) {
        if (activity is MainActivity) {
            activity.importRouteLink(link)
        } else if (activity is AppCompatActivity) {
            RouteImports.importLink(activity, link) {}
        }
    }

    /** import_text: "url detected" → ImportUrl into the group / SubscribeUrl / the URL as an HTTP proxy link. */
    private fun chooseUrlImport(activity: FragmentActivity, url: String, gid: Long) {
        val binding = LayoutSubscribeChoiceBinding.inflate(activity.layoutInflater)
        binding.message.text = activity.getString(R.string.grp_how_to_update, url)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.grp_url_detected)
            .setView(binding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .showExpressive()
        binding.addProfiles.setOnClickListener {
            dialog.dismiss()
            runOnDefaultDispatcher { SubscriptionClient.importUrl(url, gid) }
        }
        binding.newGroup.setOnClickListener {
            dialog.dismiss()
            subscribe(activity, url, hostOf(url), true)
        }
        binding.httpProxy.setOnClickListener {
            dialog.dismiss()
            importInto(activity, url, gid)
        }
    }

    /** SubscribeUrl, then SubscriptionNewGroup(gid): the new group is focused on creation, not when its download ends. */
    private fun subscribe(activity: FragmentActivity, url: String, name: String, autoUpdate: Boolean) {
        runOnDefaultDispatcher {
            try {
                val gid = SubscriptionClient.subscribeUrl(url, name, autoUpdate)
                if (gid > 0) {
                    GroupRepo.setCurrent(gid)
                    onMainDispatcher { (activity as? MainActivity)?.showGroup(gid) }
                }
            } catch (e: Exception) {
                Logs.w(e)
                onMainDispatcher { notify(activity, e.readableMessage) }
            }
        }
    }

    /** ImportText into the chosen group, prompting the user for Default / Current / New group first. */
    private fun importInto(activity: FragmentActivity, content: String, gid: Long) =
        importInto(activity, listOf(content), gid)

    private fun importInto(activity: FragmentActivity, files: List<String>, gid: Long) {
        if (files.size == 1) {
            PluginManager.isOnlyMissingPluginLinks(activity, files[0])?.let { match ->
                PluginManagerActivity.openForMissingPlugin(
                    activity,
                    match.entry.protocolType,
                    match.scheme,
                )
                return
            }
        }
        ImportGroupPicker.pick(
            activity = activity,
            title = activity.getString(R.string.profile_import),
            message = activity.getString(R.string.import_choose_group_prompt),
        ) { targetGid, switchToGroup ->
            importIntoGroup(activity, files, targetGid, switchToGroup)
        }
    }

    /** Executes the profile import directly into [gid], optionally focusing that group's tab on completion. */
    fun importIntoGroup(
        activity: FragmentActivity,
        files: List<String>,
        gid: Long,
        switchToGroup: Boolean = false,
    ) {
        val missingMatch = files.firstNotNullOfOrNull { PluginManager.findMissingPluginMatch(activity, it) }
        runOnDefaultDispatcher {
            val message = try {
                val result = SubscriptionClient.importFiles(files, gid)
                if (result.count == 0 && missingMatch != null) {
                    onMainDispatcher {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            PluginManagerActivity.openForMissingPlugin(
                                activity,
                                missingMatch.entry.protocolType,
                                missingMatch.scheme,
                            )
                        }
                    }
                    return@runOnDefaultDispatcher
                }
                if (result.count > 0 && switchToGroup) {
                    GroupRepo.setCurrent(gid)
                    onMainDispatcher {
                        if (!activity.isFinishing && !activity.isDestroyed && activity is MainActivity) {
                            activity.displayFragmentWithId(R.id.nav_configuration)
                            activity.showGroup(gid)
                        }
                    }
                }
                if (result.reported && activity is MainActivity) return@runOnDefaultDispatcher
                activity.getString(R.string.grp_imported_count, result.count)
            } catch (e: Exception) {
                Logs.w(e)
                e.readableMessage
            }
            onMainDispatcher { notify(activity, message) }
        }
    }

    private fun notify(activity: FragmentActivity, text: CharSequence) {
        if (activity.isFinishing || activity.isDestroyed) {
            Toast.makeText(app, text, Toast.LENGTH_LONG).show()
        } else if (activity is MainActivity) {
            activity.snackbar(text).show()
        } else {
            Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
        }
    }

    private fun hostOf(url: String): String = Uri.parse(url).host.orEmpty()

    // ------------------------------------------------------------------------------------------------ files

    private class ImportFileException(message: String) : Exception(message)

    private fun displayName(uri: Uri): String {
        val name = runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return name ?: uri.lastPathSegment ?: uri.toString()
    }

    /** The documents of [uri] into [payloads], or why not into [problems]. */
    private fun readPayloads(context: Context, uri: Uri, payloads: MutableList<String>, problems: MutableList<String>) {
        val name = displayName(uri)
        try {
            val bytes = app.contentResolver.openInputStream(uri)!!.use { readCapped(context, it, name) }
            if (isZip(bytes)) {
                readZip(context, bytes, name, payloads, problems)
                return
            }
            val text = decodeImportedText(bytes)?.trim()
            if (text.isNullOrEmpty()) problems.add(context.getString(R.string.grp_file_not_readable, name))
            else payloads.add(text)
        } catch (e: Exception) {
            Logs.w(e)
            problems.add((e as? ImportFileException)?.message ?: context.getString(R.string.grp_file_cannot_open, name))
        }
    }

    /** At most [limit] bytes of [input]; more throws, naming [name]. */
    private fun readCapped(context: Context, input: InputStream, name: String, limit: Long = MAX_IMPORT_FILE_SIZE): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw ImportFileException(context.getString(R.string.grp_file_too_large, name))
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /** A local file header, or the end record of an empty archive. */
    private fun isZip(bytes: ByteArray): Boolean = bytes.size >= 4 && bytes[0] == 'P'.code.toByte() &&
        bytes[1] == 'K'.code.toByte() && (bytes[2].toInt() == 3 && bytes[3].toInt() == 4 || bytes[2].toInt() == 5 && bytes[3].toInt() == 6)

    /** Each entry of the zip [name] as a file of its own; macOS metadata is skipped. */
    private fun readZip(context: Context, bytes: ByteArray, name: String, payloads: MutableList<String>, problems: MutableList<String>) {
        val found = ArrayList<String>()
        val unreadable = ArrayList<String>()
        try {
            readZipEntries(context, bytes, name, Charsets.UTF_8, found, unreadable)
        } catch (_: IllegalArgumentException) {
            // Entry names in a legacy code page (no UTF-8 flag) do not decode as UTF-8; a single-byte charset reads any.
            found.clear()
            unreadable.clear()
            readZipEntries(context, bytes, name, Charsets.ISO_8859_1, found, unreadable)
        }
        payloads.addAll(found)
        problems.addAll(unreadable)
        if (found.isEmpty() && unreadable.isEmpty()) problems.add(context.getString(R.string.grp_file_not_readable, name))
    }

    private fun readZipEntries(
        context: Context, bytes: ByteArray, name: String, charset: Charset,
        found: MutableList<String>, unreadable: MutableList<String>,
    ) {
        // The cap covers the inflated total, so a zip bomb stops at it.
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes), charset).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name
                val base = path.substringAfterLast('/').substringAfterLast('\\')
                if (entry.isDirectory || base.isEmpty() || base.startsWith("._") || path.startsWith("__MACOSX/")) continue
                val data = readCapped(context, zip, name, MAX_IMPORT_FILE_SIZE - total)
                total += data.size
                val text = decodeImportedText(data)?.trim()
                if (text.isNullOrEmpty()) unreadable.add(context.getString(R.string.grp_file_not_readable, "$name/$path"))
                else found.add(text)
            }
        }
    }

    /** A BOM names the encoding (and is dropped); otherwise text with NULs or many control bytes is not a config. */
    private fun decodeImportedText(bytes: ByteArray): String? {
        fun startsWith(vararg prefix: Int) = bytes.size >= prefix.size && prefix.indices.all { (bytes[it].toInt() and 0xFF) == prefix[it] }
        val bom = when {
            startsWith(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
            startsWith(0xFF, 0xFE, 0x00, 0x00) -> Charset.forName("UTF-32LE") to 4
            startsWith(0x00, 0x00, 0xFE, 0xFF) -> Charset.forName("UTF-32BE") to 4
            startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
            startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
            else -> null
        }
        if (bom != null) return String(bytes, bom.second, bytes.size - bom.second, bom.first)
        val sample = minOf(bytes.size, 8192)
        var control = 0
        for (i in 0 until sample) {
            val c = bytes[i].toInt() and 0xFF
            if (c == 0) return null
            if (c < 0x20 && c != '\t'.code && c != '\n'.code && c != '\r'.code && c != 0x0B && c != 0x0C && c != 0x1B) control++
        }
        if (control * 20 > sample) return null
        return String(bytes, Charsets.UTF_8)
    }
}
