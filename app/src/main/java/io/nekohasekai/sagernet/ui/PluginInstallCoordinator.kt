package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.plugin.PluginDownloadManager
import io.nekohasekai.sagernet.plugin.PluginDownloadManager.InstallRequest
import io.nekohasekai.sagernet.plugin.PluginDownloadManager.State
import io.nekohasekai.sagernet.plugin.PluginManager
import kotlinx.coroutines.launch

/**
 * Coordinates in-app downloading, SHA-256 verification, permission prompting,
 * and Shizuku/PackageInstaller installation for plugin APKs across screens.
 */
class PluginInstallCoordinator(
    private val activity: ComponentActivity,
    private val onInstalled: (protocolType: String) -> Unit,
) {

    private var awaitingPermission: InstallRequest? = null
    private var progressDialog: AlertDialog? = null
    private var progressBar: LinearProgressIndicator? = null
    private var progressMessage: TextView? = null
    private var lastSucceededKey: String? = null
    private var lastFailedKey: String? = null

    private val unknownSourcesLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val pending = awaitingPermission ?: return@registerForActivityResult
        if (canRequestPackageInstalls()) {
            awaitingPermission = null
            PluginDownloadManager.downloadAndInstall(pending)
        }
    }

    init {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                PluginDownloadManager.state.collect { render(it) }
            }
        }
    }

    fun startInstallOrOpenBrowser(request: InstallRequest) {
        if (!PluginDownloadManager.canInstallInApp(request.downloadUrl)) {
            openBrowser(request.downloadUrl)
            return
        }
        val usingShizuku = PluginDownloadManager.willUseShizuku(activity)
        if (!usingShizuku && !canRequestPackageInstalls()) {
            awaitingPermission = request
            showPermissionDialog(request)
            return
        }
        lastSucceededKey = null
        lastFailedKey = null
        PluginDownloadManager.downloadAndInstall(request)
    }

    private fun canRequestPackageInstalls(): Boolean =
        Build.VERSION.SDK_INT < 26 || activity.packageManager.canRequestPackageInstalls()

    private fun showPermissionDialog(request: InstallRequest) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.plugin_install_permission_title)
            .setMessage(R.string.plugin_install_permission_msg)
            .setNeutralButton(R.string.update_action_browser) { _, _ ->
                awaitingPermission = null
                openBrowser(request.downloadUrl)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                awaitingPermission = null
            }
            .setPositiveButton(R.string.open_settings) { _, _ ->
                openUnknownSourcesSettings()
            }
            .showExpressive()
    }

    private fun openUnknownSourcesSettings() {
        runCatching {
            unknownSourcesLauncher.launch(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${activity.packageName}".toUri()),
            )
        }.onFailure {
            Toast.makeText(activity, R.string.plugin_install_permission_msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun render(state: State) {
        when (state) {
            State.Idle -> {
                dismissProgressDialog()
            }

            is State.Downloading -> {
                val title = activity.getString(R.string.plugin_downloading_title, state.request.displayName)
                val msg = if (state.total > 0L) {
                    activity.getString(
                        R.string.update_progress,
                        Formatter.formatShortFileSize(activity, state.done),
                        Formatter.formatShortFileSize(activity, state.total),
                    )
                } else {
                    Formatter.formatShortFileSize(activity, state.done)
                }
                val fraction = if (state.total > 0L) {
                    (state.done * 1000L / state.total).toInt().coerceIn(0, 1000)
                } else {
                    null
                }
                ensureProgressDialog(title, msg, progressMax = 1000, progressValue = fraction)
            }

            is State.Verifying -> {
                ensureProgressDialog(
                    activity.getString(R.string.update_verifying),
                    state.request.displayName,
                    progressMax = 1000,
                    progressValue = null,
                )
            }

            is State.Installing -> {
                val msg = if (state.viaShizuku) {
                    activity.getString(R.string.plugin_installing_shizuku, state.request.displayName)
                } else {
                    activity.getString(R.string.update_installing_hint)
                }
                ensureProgressDialog(
                    activity.getString(R.string.update_installing),
                    msg,
                    progressMax = 1000,
                    progressValue = null,
                )
            }

            is State.Succeeded -> {
                dismissProgressDialog()
                val key = "${state.request.protocolType}:${state.request.version}"
                if (lastSucceededKey != key) {
                    lastSucceededKey = key
                    PluginDownloadManager.dismiss()
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.plugin_install_succeeded, state.request.displayName),
                        Toast.LENGTH_SHORT,
                    ).show()
                    onInstalled(state.request.protocolType)
                }
            }

            is State.Failed -> {
                dismissProgressDialog()
                val key = "${state.request.protocolType}:${state.message}"
                if (lastFailedKey != key) {
                    lastFailedKey = key
                    PluginDownloadManager.dismiss()
                    showFailureDialog(state.request, state.message)
                }
            }
        }
    }

    private fun ensureProgressDialog(
        title: String,
        message: String,
        progressMax: Int,
        progressValue: Int?,
    ) {
        val existing = progressDialog
        if (existing != null && existing.isShowing) {
            existing.setTitle(title)
            progressMessage?.text = message
            updateProgressBar(progressMax, progressValue)
            return
        }

        val padH = dp2px(24)
        val padV = dp2px(12)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV / 2)
        }
        val bar = LinearProgressIndicator(activity).apply {
            max = progressMax
        }
        val text = TextView(activity).apply {
            setPadding(0, dp2px(10), 0, 0)
            text = message
        }
        container.addView(bar)
        container.addView(text)

        progressBar = bar
        progressMessage = text
        updateProgressBar(progressMax, progressValue)

        progressDialog = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(container)
            .setCancelable(false)
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                PluginDownloadManager.cancel()
            }
            .showExpressive()
    }

    private fun updateProgressBar(max: Int, value: Int?) {
        val bar = progressBar ?: return
        val shouldIndeterminate = value == null
        if (bar.isIndeterminate != shouldIndeterminate) {
            bar.visibility = View.GONE
            bar.isIndeterminate = shouldIndeterminate
            bar.visibility = View.VISIBLE
        }
        if (value != null) {
            bar.max = max
            bar.progress = value
        }
    }

    private fun dismissProgressDialog() {
        progressDialog?.dismiss()
        progressDialog = null
        progressBar = null
        progressMessage = null
    }

    private fun showFailureDialog(request: InstallRequest, message: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.plugin_install_failed_title, request.displayName))
            .setMessage(message)
            .setNeutralButton(R.string.update_action_browser) { _, _ ->
                openBrowser(request.downloadUrl)
            }
            .setNegativeButton(R.string.update_action_close, null)
            .setPositiveButton(R.string.update_action_retry) { _, _ ->
                startInstallOrOpenBrowser(request)
            }
            .showExpressive()
    }

    fun openBrowser(url: String) {
        val target = url.ifBlank { PluginManager.PLUGIN_RELEASES_URL }
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
        }.onFailure {
            Toast.makeText(
                activity,
                activity.getString(R.string.plugins_open_link_failed, target),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
