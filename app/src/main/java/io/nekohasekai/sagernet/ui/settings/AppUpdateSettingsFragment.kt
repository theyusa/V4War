package io.nekohasekai.sagernet.ui.settings

import io.nekohasekai.sagernet.ui.showUserMessage
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.SwitchPreference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.hotspotshare.ShizukuBackend
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.launchCustomTab
import io.nekohasekai.sagernet.update.UpdateActivity
import io.nekohasekai.sagernet.update.UpdateChecker
import io.nekohasekai.sagernet.update.UpdateManager
import io.nekohasekai.sagernet.update.UpdateScheduler
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shared binder for App Update preferences (auto-check, pre-release, GitHub token, unknown sources,
 * Shizuku silent install, instant check, and Obtainium tracking), reused by both
 * [AppearanceSettingsFragment] (Screen 5) and [AppUpdateSettingsFragment] (deep-linked from About).
 * Must be constructed as a property of the host fragment so [unknownSourcesLauncher] registers before start.
 */
internal class AppUpdatePreferenceBinder(private val fragment: SettingsScreenFragment) {

    private lateinit var autoCheckPref: SwitchPreference
    private lateinit var betaPref: SwitchPreference
    private lateinit var githubTokenPref: Preference
    private lateinit var allowInstallPref: Preference
    private lateinit var shizukuPref: SwitchPreference
    private lateinit var checkNowPref: Preference
    private lateinit var obtainiumPref: Preference

    private val unknownSourcesLauncher = fragment.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshRuntimeStates()
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQ_CODE) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                DataStore.updateInstallShizuku = true
            }
            refreshRuntimeStates()
        }
    }

    fun bind() {
        autoCheckPref = fragment.findPreference(Key.UPDATE_CHECK_AUTO)!!
        betaPref = fragment.findPreference(SettingsRegistry.ALLOW_BETA_UPDATE.key)!!
        githubTokenPref = fragment.findPreference(Key.UPDATE_GITHUB_TOKEN)!!
        allowInstallPref = fragment.findPreference(KEY_ALLOW_INSTALLING_APPS)!!
        shizukuPref = fragment.findPreference(Key.UPDATE_INSTALL_SHIZUKU)!!
        checkNowPref = fragment.findPreference(KEY_CHECK_UPDATES_NOW)!!
        obtainiumPref = fragment.findPreference(KEY_TRACK_IN_OBTAINIUM)!!

        if (!BuildConfig.IN_APP_UPDATER) {
            autoCheckPref.isVisible = false
            betaPref.isVisible = false
            allowInstallPref.isVisible = false
            shizukuPref.isVisible = false
            checkNowPref.isVisible = false
        }

        autoCheckPref.setOnPreferenceChangeListener { _, newValue ->
            UpdateScheduler.schedule(enabled = newValue as Boolean)
            true
        }

        githubTokenPref.setOnPreferenceClickListener {
            showGithubTokenDialog()
            true
        }

        allowInstallPref.setOnPreferenceClickListener {
            openUnknownSourcesSettings()
            true
        }

        shizukuPref.setOnPreferenceChangeListener { _, newValue ->
            val target = newValue as Boolean
            if (!target) return@setOnPreferenceChangeListener true

            if (!ShizukuBackend.isShizukuRunning()) {
                refreshRuntimeStates()
                return@setOnPreferenceChangeListener false
            }
            if (!ShizukuBackend.isShizukuGranted(fragment.requireContext())) {
                runCatching { Shizuku.requestPermission(SHIZUKU_PERMISSION_REQ_CODE) }
                return@setOnPreferenceChangeListener false
            }
            true
        }

        checkNowPref.setOnPreferenceClickListener {
            val ctx = fragment.requireContext()
            if (BuildConfig.IN_APP_UPDATER) {
                UpdateActivity.start(ctx)
            } else {
                ctx.launchCustomTab(UpdateChecker.RELEASES_PAGE)
            }
            true
        }

        obtainiumPref.setOnPreferenceClickListener {
            openInObtainium()
            true
        }
    }

    fun onViewCreated() {
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            fragment.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                UpdateManager.state.collect {
                    refreshLastCheckedSummary()
                }
            }
        }
    }

    fun onDestroyView() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
    }

    fun refreshRuntimeStates() {
        if (!::githubTokenPref.isInitialized || !fragment.isAdded) return
        val context = fragment.requireContext()

        val token = DataStore.updateGithubToken.trim()
        githubTokenPref.summary = if (token.isEmpty()) {
            context.getString(R.string.app_update_github_token_not_set)
        } else {
            val suffix = if (token.length >= 4) token.takeLast(4) else token
            context.getString(R.string.app_update_github_token_set, suffix)
        }

        val canInstall = Build.VERSION.SDK_INT < 26 || try {
            context.packageManager.canRequestPackageInstalls()
        } catch (_: SecurityException) {
            false
        }
        if (canInstall) {
            allowInstallPref.setBadgeStatus(R.string.notification_permission_allowed)
        } else {
            allowInstallPref.setBadgeStatus(R.string.settings_badge_blocked, R.string.app_update_allow_install_denied)
        }

        val shizukuInstalled = isAnyPackageInstalled(context, SHIZUKU_PACKAGES)
        val shizukuRunning = shizukuInstalled && ShizukuBackend.isShizukuRunning()
        val shizukuGranted = shizukuRunning && ShizukuBackend.isShizukuGranted(context)
        shizukuPref.isEnabled = shizukuRunning
        shizukuPref.isChecked = if (!shizukuRunning) false else DataStore.updateInstallShizuku && shizukuGranted
        shizukuPref.summary = when {
            !shizukuInstalled -> context.getString(R.string.app_update_shizuku_not_installed)
            !shizukuRunning -> context.getString(R.string.app_update_shizuku_not_running)
            !shizukuGranted -> context.getString(R.string.app_update_shizuku_needs_permission)
            else -> context.getString(R.string.app_update_shizuku_ready)
        }

        val obtainiumPkg = findInstalledPackage(context, OBTAINIUM_PACKAGES)
        obtainiumPref.summary = context.getString(
            if (obtainiumPkg != null) R.string.app_update_obtainium_installed_sum
            else R.string.app_update_obtainium_copy_sum
        )

        refreshLastCheckedSummary()
    }

    private fun refreshLastCheckedSummary() {
        if (!::checkNowPref.isInitialized || !fragment.isAdded) return
        val context = fragment.requireContext()
        val lastCheckMs = DataStore.updateLastCheckTime
        checkNowPref.summary = if (lastCheckMs > 0L) {
            val formatted = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(lastCheckMs))
            context.getString(R.string.app_update_last_checked, formatted)
        } else {
            context.getString(R.string.app_update_never_checked)
        }
    }

    private fun showGithubTokenDialog() {
        val context = fragment.requireContext()
        val editText = EditText(context).apply {
            setText(DataStore.updateGithubToken)
            setSelection(text.length)
            hint = context.getString(R.string.app_update_github_token_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            isSingleLine = true
        }
        val container = FrameLayout(context).apply {
            val padH = dp2px(24)
            val padV = dp2px(12)
            setPadding(padH, padV, padH, dp2px(4))
            addView(
                editText,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.app_update_github_token_title)
            .setMessage(R.string.app_update_github_token_dialog_message)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                DataStore.updateGithubToken = editText.text?.toString()?.trim().orEmpty()
                refreshRuntimeStates()
            }
            .setNeutralButton(R.string.app_update_clear) { _, _ ->
                DataStore.updateGithubToken = ""
                refreshRuntimeStates()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            ExpressiveSettingsHelper.styleExpressiveAlertDialog(dialog)
        }
        dialog.show()
    }

    private fun openUnknownSourcesSettings() {
        val context = fragment.requireContext()
        if (Build.VERSION.SDK_INT < 26) {
            showUserMessage(context, R.string.app_update_allow_install_granted, Toast.LENGTH_SHORT)
            return
        }
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${context.packageName}".toUri(),
        )
        runCatching { unknownSourcesLauncher.launch(intent) }
            .onFailure {
                showUserMessage(context, R.string.update_permission_message, Toast.LENGTH_SHORT)
            }
    }

    private fun openInObtainium() {
        val context = fragment.requireContext()
        val obtainiumPkg = findInstalledPackage(context, OBTAINIUM_PACKAGES)
        if (obtainiumPkg != null) {
            val obtainiumUri = "obtainium://add/${Uri.encode(UpdateChecker.RELEASES_PAGE)}".toUri()
            val intent = Intent(Intent.ACTION_VIEW, obtainiumUri).apply {
                setPackage(obtainiumPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launched = runCatching {
                fragment.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return
        }

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.app_name), UpdateChecker.RELEASES_PAGE))
        Toast.makeText(context, R.string.app_update_obtainium_copied, Toast.LENGTH_SHORT).show()
    }

    private fun isAnyPackageInstalled(context: Context, packages: List<String>): Boolean =
        findInstalledPackage(context, packages) != null

    @Suppress("DEPRECATION")
    private fun findInstalledPackage(context: Context, packages: List<String>): String? {
        val pm = context.packageManager
        for (pkg in packages) {
            val found = runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    pm.getPackageInfo(pkg, 0)
                }
                true
            }.getOrDefault(false)
            if (found) return pkg
        }
        return null
    }

    private companion object {
        const val KEY_ALLOW_INSTALLING_APPS = "allowInstallingApps"
        const val KEY_CHECK_UPDATES_NOW = "checkUpdatesNow"
        const val KEY_TRACK_IN_OBTAINIUM = "trackInObtainium"
        const val SHIZUKU_PERMISSION_REQ_CODE = 4091
        val SHIZUKU_PACKAGES = listOf("moe.shizuku.privileged.api")
        val OBTAINIUM_PACKAGES = listOf("dev.imranr.obtainium", "dev.imranr.obtainium.fdroid")
    }
}

/**
 * Standalone App Update sub-screen kept for direct navigation from [io.nekohasekai.sagernet.ui.AboutFragment].
 */
class AppUpdateSettingsFragment : SettingsScreenFragment(R.xml.settings_app_update) {

    private val appUpdateBinder = AppUpdatePreferenceBinder(this)

    override fun bind() = appUpdateBinder.bind()

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        appUpdateBinder.onViewCreated()
    }

    override fun onDestroyView() {
        appUpdateBinder.onDestroyView()
        super.onDestroyView()
    }

    override fun refreshScreenState() {
        appUpdateBinder.refreshRuntimeStates()
    }
}
