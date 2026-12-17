package io.nekohasekai.sagernet.plugin

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.hotspotshare.ShizukuBackend
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.USER_AGENT
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.update.UpdateChecker
import io.nekohasekai.sagernet.update.UpdateInstaller
import io.nekohasekai.sagernet.update.UpdateVerifier
import io.nekohasekai.sagernet.utils.toolbox.withImmediateCancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import kotlin.coroutines.coroutineContext

/**
 * In-app downloader, SHA-256 verifier, and Shizuku / system PackageInstaller bridge
 * for external V4War protocol plugin APKs.
 */
object PluginDownloadManager {

    data class InstallRequest(
        val protocolType: String,
        val displayName: String,
        val version: String,
        val downloadUrl: String,
        val expectedPackageName: String = "",
        val expectedSize: Long = 0L,
        val expectedSha256: String = "",
    )

    sealed class State {
        object Idle : State()
        class Downloading(val request: InstallRequest, val done: Long, val total: Long) : State()
        class Verifying(val request: InstallRequest) : State()
        class Installing(val request: InstallRequest, val viaShizuku: Boolean) : State()
        class Succeeded(val request: InstallRequest) : State()
        class Failed(val request: InstallRequest, val message: String) : State()

        val busy: Boolean
            get() = this is Downloading || this is Verifying || this is Installing
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> get() = _state

    @Volatile
    private var job: Job? = null

    @Volatile
    private var call: Call? = null

    @Volatile
    private var activeFile: File? = null

    @JvmStatic
    fun isDirectApkUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val uri = URI(trimmed)
            uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.path?.endsWith(".apk", ignoreCase = true) == true
        }.getOrDefault(false)
    }

    fun canInstallInApp(downloadUrl: String): Boolean =
        BuildConfig.IN_APP_UPDATER && isDirectApkUrl(downloadUrl)

    fun willUseShizuku(context: Context): Boolean =
        BuildConfig.IN_APP_UPDATER &&
            DataStore.updateInstallShizuku &&
            ShizukuBackend.isShizukuGranted(context)

    private fun pluginUpdateDir(context: Context) = File(context.noBackupFilesDir, "plugin-updates")

    @Synchronized
    fun downloadAndInstall(request: InstallRequest) {
        if (_state.value.busy || !canInstallInApp(request.downloadUrl)) return
        _state.value = State.Downloading(request, 0L, request.expectedSize.coerceAtLeast(0L))
        job = scope.launch {
            try {
                val file = fetch(request)
                activeFile = file
                _state.value = State.Verifying(request)
                val resolvedPkg = verify(app, file, request)
                val useShizuku = willUseShizuku(app)
                _state.value = State.Installing(request, viaShizuku = useShizuku)

                if (useShizuku) {
                    val shizukuError = UpdateInstaller.installViaShizuku(app, file)
                    if (shizukuError == null) {
                        file.delete()
                        activeFile = null
                        _state.value = State.Succeeded(request)
                        return@launch
                    }
                    Logs.w("PluginDownloadManager: Shizuku install fell back to PackageInstaller: $shizukuError")
                    _state.value = State.Installing(request, viaShizuku = false)
                }

                UpdateInstaller.install(
                    context = app,
                    file = file,
                    targetPackageName = resolvedPkg,
                    statusAction = UpdateInstaller.ACTION_PLUGIN_STATUS,
                )
            } catch (e: Exception) {
                if (e is CancellationException || !isActive) {
                    _state.value = State.Idle
                } else {
                    Logs.w("Plugin download/install failed for ${request.protocolType}", e)
                    val msg = if (e is UpdateVerifier.Rejected) e.message!! else e.readableMessage
                    _state.value = State.Failed(request, msg)
                }
            } finally {
                call = null
            }
        }
    }

    fun cancel() {
        job?.cancel()
        call?.cancel()
        _state.value = State.Idle
    }

    fun dismiss() {
        if (!_state.value.busy) {
            _state.value = State.Idle
        }
    }

    private suspend fun fetch(request: InstallRequest): File {
        val dir = pluginUpdateDir(app).apply { mkdirs() }
        val safeProto = request.protocolType.lowercase().replace(Regex("[^a-z0-9_-]"), "_")
        val safeVer = request.version.ifBlank { "latest" }.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val target = File(dir, "v4war-plugin-$safeProto-$safeVer.apk")

        if (target.isFile && isCachedValid(target, request)) {
            return target
        }

        val part = File(dir, target.name + ".part")
        part.delete()
        val httpReq = Request.Builder()
            .url(request.downloadUrl)
            .header("User-Agent", USER_AGENT)
            .build()
        val httpCall = UpdateChecker.httpClient(timeoutSeconds = 60).newCall(httpReq)
        call = httpCall
        val downloadJob = coroutineContext[Job]

        withImmediateCancel(onCancel = { httpCall.cancel() }) {
            httpCall.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("empty response")
                val expectedTotal = if (request.expectedSize > 0L) {
                    request.expectedSize
                } else {
                    body.contentLength().coerceAtLeast(0L)
                }
                val input = body.byteStream()
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var reported = 0L
                    while (true) {
                        downloadJob?.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (request.expectedSize > 0L && done > request.expectedSize) {
                            throw IOException(app.getString(R.string.update_error_size))
                        }
                        val now = System.currentTimeMillis()
                        if (now - reported >= 250 || (expectedTotal > 0L && done == expectedTotal)) {
                            reported = now
                            _state.value = State.Downloading(request, done, expectedTotal)
                        }
                    }
                }
            }
        }
        target.delete()
        if (!part.renameTo(target)) throw IOException("cannot rename ${part.name}")
        return target
    }

    private fun isCachedValid(file: File, request: InstallRequest): Boolean {
        if (request.expectedSize > 0L && file.length() != request.expectedSize) return false
        if (request.expectedSha256.isNotBlank() &&
            !UpdateVerifier.sha256(file).equals(request.expectedSha256.trim(), ignoreCase = true)
        ) {
            return false
        }
        return request.expectedSize > 0L || request.expectedSha256.isNotBlank()
    }

    @Suppress("DEPRECATION")
    private fun verify(context: Context, file: File, request: InstallRequest): String {
        if (request.expectedSize > 0L && file.length() != request.expectedSize) {
            throw UpdateVerifier.Rejected(context.getString(R.string.update_error_size))
        }
        if (request.expectedSha256.isNotBlank() &&
            !UpdateVerifier.sha256(file).equals(request.expectedSha256.trim(), ignoreCase = true)
        ) {
            throw UpdateVerifier.Rejected(context.getString(R.string.update_error_sha256))
        }
        val pm = context.packageManager
        val archive = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageArchiveInfo(file.path, PackageManager.PackageInfoFlags.of(0L))
        } else {
            pm.getPackageArchiveInfo(file.path, 0)
        } ?: throw UpdateVerifier.Rejected(context.getString(R.string.update_error_parse))

        val pkg = archive.packageName.orEmpty()
        if (pkg.isBlank() ||
            (request.expectedPackageName.isNotBlank() && pkg != request.expectedPackageName)
        ) {
            throw UpdateVerifier.Rejected(context.getString(R.string.update_error_package))
        }
        return pkg
    }

    /** Called by [io.nekohasekai.sagernet.update.UpdateReceiver] for [UpdateInstaller.ACTION_PLUGIN_STATUS]. */
    fun onInstallStatus(context: Context, intent: Intent) {
        val current = _state.value
        val request = (current as? State.Installing)?.request
            ?: InstallRequest("plugin", "Plugin", "", "")
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = (if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }) ?: return
                try {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    Logs.w("PluginDownloadManager: cannot open installer", e)
                    _state.value = State.Failed(
                        request,
                        context.getString(R.string.update_install_failed, e.readableMessage),
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                activeFile?.delete()
                activeFile = null
                _state.value = State.Succeeded(request)
            }

            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                _state.value = State.Failed(request, context.getString(R.string.update_install_cancelled))
            }

            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> {
                _state.value = State.Failed(request, context.getString(R.string.plugin_install_incompatible))
            }

            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                _state.value = State.Failed(request, context.getString(R.string.update_install_failed, message))
            }
        }
    }
}
