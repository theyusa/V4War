package io.nekohasekai.sagernet.plugin

import android.content.Context
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.outbound.link.Hosts
import java.net.InetAddress
import java.net.URI
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Supervises external protocol plugin native child processes running on loopback SOCKS5 ports,
 * supporting reference-counted leases across concurrent VPN sessions and URL/IP/Chain probes
 * while preventing port collisions when multiple profiles use the same plugin protocol.
 */
object PluginProcessGuard {

    private const val LOOPBACK = "127.0.0.1"
    private const val POLL_INTERVAL_MS = 40L

    private class RunningPlugin(
        val key: String,
        val port: Int,
        @Volatile var process: Process,
        val configFile: File,
        val cmd: List<String>,
        val env: Map<String, String>,
        val label: String,
        val protocolType: String,
        val timeoutMs: Long,
        val stopping: AtomicBoolean = AtomicBoolean(false),
        @Volatile var refCount: Int = 0,
    )

    private val portAssignments = ConcurrentHashMap<String, Int>()
    private val processes = ConcurrentHashMap<String, RunningPlugin>()
    private val bootstrapRegex = Regex("""Bootstrapped\s+(\d+)%(?:\s*\([^)]+\))?:\s*(.+)""")

    @Volatile
    var lastBootstrapStatus: String = ""
        private set

    /** Stable lookup key for [outbound] within a session so config build and launch share the same port. */
    private fun keyFor(outbound: PluginOutbound): String =
        "${outbound.protocolType}|${outbound.pluginPackage}|${outbound.localPort}|" +
            "${outbound.linkUri.ifEmpty { "${outbound.server}:${outbound.serverPort}" }}|${outbound.extraConfig.toCompact()}"

    /**
     * Reserves or returns the loopback SOCKS5 port assigned to [outbound], honoring explicit/default port
     * when unclaimed and automatically allocating an ephemeral port on collision.
     */
    @JvmStatic
    @Synchronized
    fun portFor(outbound: PluginOutbound): Int {
        val key = keyFor(outbound)
        portAssignments[key]?.let { return it }
        val preferred = outbound.localPort.takeIf { it in 1..65535 }
            ?: PluginPreferences.defaultLocalPort(outbound.protocolType).takeIf { it in 1..65535 }
            ?: 0
        val port = if (preferred > 0 && preferred !in portAssignments.values && isLoopbackPortAvailable(preferred)) {
            preferred
        } else {
            allocateFreePortExcluding(portAssignments.values)
        }
        portAssignments[key] = port
        return port
    }

    /**
     * Acquires a reference-counted lease for every [PluginOutbound] in [outbounds], starting any missing
     * plugin processes and returning an [AutoCloseable] that tears down only processes whose refcount drops to 0.
     */
    @JvmStatic
    fun acquireForOutbounds(context: Context, outbounds: List<Outbound>): AutoCloseable {
        val pluginOutbounds = outbounds.filterIsInstance<PluginOutbound>()
        if (pluginOutbounds.isEmpty()) return AutoCloseable {}
        // Resolve outside the process lock. The signed 1.2.0 wrapper disables Mieru endpoint DNS.
        val resolved = mutableMapOf<String, String>()
        if (pluginOutbounds.any { it.canonicalProtocol() == "mieru" }) {
            val plugin = PluginManager.findByProtocol(context, "mieru")
            if (plugin?.packageName == "tr.theyusa.v4war.plugin.mieru" &&
                plugin.versionCode == 10200L
            ) {
                val network = SagerNet.underlyingNetwork
                val cache = mutableMapOf<String, String?>()
                for (outbound in pluginOutbounds.filter { it.canonicalProtocol() == "mieru" }) {
                    val uri = outbound.linkUri
                    resolved[uri] = mieruLaunchUri(uri) { host ->
                        cache.getOrPut(host) {
                            try {
                                val ips = network?.getAllByName(host) ?: InetAddress.getAllByName(host)
                                ips.firstOrNull { it is java.net.Inet4Address }?.hostAddress
                                    ?: ips.firstOrNull()?.hostAddress
                            } catch (_: java.net.UnknownHostException) {
                                null
                            }
                        }
                    }
                }
            }
        }
        return acquireResolved(context, pluginOutbounds, resolved)
    }

    internal fun mieruLaunchUri(uri: String, resolve: (String) -> String?): String {
        val scheme = "mierus://"
        if (!uri.startsWith(scheme, true)) return uri
        val authority = uri.substring(scheme.length).takeWhile { it !in "/?#" }
        val host = runCatching { URI("mierus://$authority").host }.getOrNull() ?: return uri
        if (host.contains(':') || Hosts.isIpAddress(host)) return uri
        val ip = resolve(host)?.takeIf { Hosts.isIpAddress(it) } ?: return uri
        val offset = scheme.length + authority.lastIndexOf('@') + 1
        return uri.replaceRange(offset, offset + host.length, if (':' in ip) "[$ip]" else ip)
    }

    @Synchronized
    private fun acquireResolved(
        context: Context, pluginOutbounds: List<PluginOutbound>, resolved: Map<String, String>,
    ): AutoCloseable {

        val acquired = ArrayList<RunningPlugin>(pluginOutbounds.size)
        val cacheDir = File(context.cacheDir, "plugins").apply { mkdirs() }
        val persistentDataDir = File(context.noBackupFilesDir, "plugin-data").apply { mkdirs() }
        sweepStaleConfigFiles(cacheDir)
        try {
            for (outbound in pluginOutbounds) {
                val key = keyFor(outbound)
                val existing = processes[key]
                if (existing != null) {
                    check(existing.process.isAlive) { "Plugin ${existing.label} is restarting" }
                    existing.refCount++
                    acquired.add(existing)
                    continue
                }

                val plugin = PluginManager.findByProtocol(context, outbound.protocolType)
                    ?: throw IllegalStateException("${outbound.protocolType.ifEmpty { "Plugin" }} requires an installed protocol plugin.")
                val binary = resolveBinary(plugin)
                val port = outbound.resolvedListenPort()
                val mergedExtra = mergedExtraConfig(outbound)
                val timeoutMs = PluginPreferences.startupTimeoutMs(outbound.protocolType)

                if (!isLoopbackPortAvailable(port)) {
                    portAssignments.remove(key)
                    error("Plugin ${plugin.label} port $port is already in use")
                }
                val configFile = writePluginConfigFile(cacheDir, outbound, port, mergedExtra,
                    resolved[outbound.linkUri] ?: outbound.linkUri)
                val (cmd, extraEnv) = buildProcessInvocation(
                    plugin = plugin,
                    binary = binary,
                    outbound = outbound,
                    port = port,
                    configFile = configFile,
                    persistentDataDir = persistentDataDir,
                    mergedExtra = mergedExtra,
                )
                val pb = ProcessBuilder(cmd).redirectErrorStream(true)
                pb.environment().putAll(extraEnv)

                val proc = try {
                    pb.start()
                } catch (e: IOException) {
                    runCatching { configFile.delete() }
                    throw IllegalStateException("Failed to start plugin ${plugin.label}: ${e.message}", e)
                }
                drainAsync(plugin.protocolType, proc)
                val entry = RunningPlugin(
                    key = key,
                    port = port,
                    process = proc,
                    configFile = configFile,
                    cmd = cmd,
                    env = extraEnv,
                    label = plugin.label,
                    protocolType = outbound.protocolType,
                    timeoutMs = timeoutMs,
                    refCount = 1,
                )
                try {
                    waitForListener(plugin.label, port, proc, timeoutMs)
                } catch (err: Throwable) {
                    destroyEntry(entry)
                    portAssignments.remove(key)
                    throw err
                }
                processes[key] = entry
                acquired.add(entry)
                watchProcess(entry)
            }
        } catch (t: Throwable) {
            releaseEntries(acquired)
            throw t
        }

        val closed = AtomicBoolean(false)
        return AutoCloseable {
            if (closed.compareAndSet(false, true)) {
                releaseEntries(acquired)
            }
        }
    }

    @Synchronized
    private fun releaseEntries(entries: List<RunningPlugin>) {
        for (entry in entries) {
            val key = entry.key
            if (processes[key] !== entry) continue
            entry.refCount = (entry.refCount - 1).coerceAtLeast(0)
            if (entry.refCount == 0) {
                processes.remove(key)
                portAssignments.remove(key)
                if (entry.protocolType.equals("tor", ignoreCase = true)) {
                    lastBootstrapStatus = ""
                }
                destroyEntry(entry)
            }
        }
    }

    /** Stops and reaps all running plugin processes and clears assigned loopback ports. */
    @JvmStatic
    @Synchronized
    fun stopAll() {
        val snapshot = processes.values.toList()
        processes.clear()
        portAssignments.clear()
        lastBootstrapStatus = ""
        for (entry in snapshot) {
            destroyEntry(entry)
        }
    }

    /**
     * Notifies running plugin child processes of an underlying network change or device wake so Tor
     * reloads circuits cleanly (`SIGHUP`) and stalled processes are logged immediately. Non-blocking.
     */
    @JvmStatic
    @Synchronized
    fun onNetworkChanged() {
        if (processes.isEmpty()) return
        for (entry in processes.values) {
            if (entry.stopping.get() || entry.refCount <= 0) continue
            if (!entry.process.isAlive) {
                Logs.w("plugin[${entry.protocolType}]: detected dead process on network/wake event")
                continue
            }
            if (entry.protocolType.equals("tor", ignoreCase = true)) {
                val pid = processPidOrNull(entry.process)
                if (pid != null && pid > 0) {
                    runCatching {
                        android.os.Process.sendSignal(pid, 1) // SIGHUP reloads Tor circuits / network state
                    }.onSuccess {
                        Logs.d("plugin[tor]: sent SIGHUP to pid=$pid on network change")
                    }.onFailure { err ->
                        Logs.w("plugin[tor]: failed to send SIGHUP to pid=$pid on network change", err)
                    }
                }
            }
        }
    }

    private fun processPidOrNull(process: Process): Int? = runCatching {
        runCatching {
            val pidMethod = Process::class.java.getMethod("pid")
            (pidMethod.invoke(process) as? Long)?.toInt()
        }.getOrNull() ?: run {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            field.getInt(process)
        }
    }.getOrNull()

    private fun destroyEntry(entry: RunningPlugin) {
        entry.stopping.set(true)
        runCatching {
            entry.process.destroy()
            if (!entry.process.waitFor(300, TimeUnit.MILLISECONDS)) {
                entry.process.destroyForcibly()
            }
        }
        runCatching { entry.configFile.delete() }
    }

    private fun watchProcess(entry: RunningPlugin) {
        Thread({
            var rapidCrashes = 0
            while (true) {
                val activeProcess = synchronized(this@PluginProcessGuard) {
                    if (entry.stopping.get() || entry.refCount <= 0 || processes[entry.key] !== entry) null else entry.process
                } ?: break
                val startedAt = System.currentTimeMillis()
                val exitCode = runCatching { activeProcess.waitFor() }.getOrDefault(-1)
                val stillActive = synchronized(this@PluginProcessGuard) {
                    !entry.stopping.get() && entry.refCount > 0 && processes[entry.key] === entry
                }
                if (!stillActive) break

                val uptimeMs = System.currentTimeMillis() - startedAt
                if (uptimeMs >= 30_000L) {
                    rapidCrashes = 0
                } else {
                    rapidCrashes++
                    if (rapidCrashes > 5) {
                        Logs.w("plugin[${entry.protocolType}]: exited repeatedly ($exitCode); stopping watchdog")
                        cleanupAbandonedEntry(entry)
                        break
                    }
                }

                val backoffMs = minOf(500L shl (rapidCrashes - 1).coerceIn(0, 3), 5_000L)
                Logs.w("plugin[${entry.protocolType}]: exited unexpectedly (code=$exitCode, uptime=${uptimeMs}ms); restarting in ${backoffMs}ms")
                try {
                    Thread.sleep(backoffMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }

                var restartFailed = false
                val nextProc = synchronized(this@PluginProcessGuard) {
                    if (entry.stopping.get() || entry.refCount <= 0 || processes[entry.key] !== entry) {
                        null
                    } else {
                        val started = try {
                            ProcessBuilder(entry.cmd).redirectErrorStream(true).apply {
                                environment().putAll(entry.env)
                            }.start()
                        } catch (err: Throwable) {
                            Logs.w("plugin[${entry.protocolType}]: restart failed: ${err.message}")
                            restartFailed = true
                            null
                        }
                        if (started != null) {
                            if (entry.stopping.get()) {
                                runCatching { started.destroyForcibly() }
                                null
                            } else {
                                entry.process = started
                                started
                            }
                        } else {
                            null
                        }
                    }
                }
                if (restartFailed) {
                    cleanupAbandonedEntry(entry)
                    break
                }
                if (nextProc == null) break
                drainAsync(entry.protocolType, nextProc)
                try {
                    awaitListenerOrCleanup(entry.label, entry.port, nextProc, entry.timeoutMs)
                } catch (err: Exception) {
                    if (!entry.stopping.get()) {
                        Logs.w("plugin[${entry.protocolType}]: restarted process did not become ready: ${err.message}")
                    }
                    cleanupAbandonedEntry(entry)
                    break
                }
            }
        }, "v4war-plugin-watch-${entry.protocolType}").apply { isDaemon = true }.start()
    }

    @Synchronized
    private fun cleanupAbandonedEntry(entry: RunningPlugin) {
        if (processes[entry.key] === entry) {
            processes.remove(entry.key)
            portAssignments.remove(entry.key)
            if (entry.protocolType.equals("tor", ignoreCase = true)) {
                lastBootstrapStatus = ""
            }
            destroyEntry(entry)
        }
    }

    private fun mergedExtraConfig(outbound: PluginOutbound): JsonObject {
        val defaultRaw = PluginPreferences.defaultExtraConfig(outbound.protocolType)
        val merged = JsonObject()
        if (defaultRaw.isNotBlank()) {
            JsonInput.parseObjectOrNull(defaultRaw)?.let { merged.merge(it) }
        }
        if (outbound.extraConfig.isNotEmpty()) {
            merged.merge(outbound.extraConfig)
        }
        return merged
    }

    internal fun supportsConfigOnlySecrets(plugin: ProtocolPlugin): Boolean =
        plugin.trustedSigner && (
            plugin.packageName.startsWith("tr.theyusa.v4war.plugin.") ||
                plugin.packageName.startsWith("io.v4war.lite.plugin.")
            )

    internal fun buildProcessInvocation(
        plugin: ProtocolPlugin,
        binary: File,
        outbound: PluginOutbound,
        port: Int,
        configFile: File,
        persistentDataDir: File,
        mergedExtra: JsonObject,
    ): Pair<List<String>, Map<String, String>> {
        val configOnly = supportsConfigOnlySecrets(plugin)
        val cmd = ArrayList<String>().apply {
            add(binary.absolutePath)
            add("--listen")
            add("$LOOPBACK:$port")
            if (!configOnly && outbound.linkUri.isNotEmpty()) {
                add("--uri")
                add(outbound.linkUri)
            }
            add("--config")
            add(configFile.absolutePath)
        }
        val extraEnv = LinkedHashMap<String, String>().apply {
            put("V4WAR_PLUGIN_PORT", port.toString())
            put("V4WAR_PLUGIN_PROTOCOL", outbound.protocolType)
            put("V4WAR_PLUGIN_DATA_DIR", persistentDataDir.absolutePath)
            put("V4WAR_PLUGIN_CONFIG", configFile.absolutePath)
            if (outbound.server.isNotEmpty()) put("V4WAR_PLUGIN_SERVER", outbound.server)
            if (outbound.serverPort > 0) put("V4WAR_PLUGIN_SERVER_PORT", outbound.serverPort.toString())
            if (!configOnly && outbound.linkUri.isNotEmpty()) put("V4WAR_PLUGIN_URI", outbound.linkUri)
            if (!configOnly && mergedExtra.isNotEmpty()) put("V4WAR_PLUGIN_EXTRA_CONFIG", mergedExtra.toCompact())
        }
        return cmd to extraEnv
    }

    internal fun writePluginConfigFile(
        cacheDir: File,
        outbound: PluginOutbound,
        port: Int,
        mergedExtra: JsonObject,
        launchUri: String = outbound.linkUri,
    ): File {
        val cfg: JsonObject = jsonObjectOf(
            "listen" to "$LOOPBACK:$port",
            "protocol" to outbound.protocolType,
        )
        if (outbound.server.isNotEmpty()) cfg["server"] = outbound.server
        if (outbound.serverPort > 0) cfg["server_port"] = outbound.serverPort
        if (launchUri.isNotEmpty()) cfg["link_uri"] = launchUri
        if (mergedExtra.isNotEmpty()) cfg["extra_config"] = mergedExtra.copy()
        val file = File.createTempFile("plugin-", ".json", cacheDir)
        restrictToOwnerOnly(file)
        file.writeText(cfg.toCompact(), Charsets.UTF_8)
        return file
    }

    private fun restrictToOwnerOnly(file: File) {
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setExecutable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
    }

    internal fun sweepStaleConfigFiles(cacheDir: File) {
        val activePaths = processes.values.mapTo(HashSet()) { entry ->
            runCatching { entry.configFile.canonicalPath }.getOrDefault(entry.configFile.absolutePath)
        }
        cacheDir.listFiles { f -> f.isFile && f.name.startsWith("plugin-") && f.name.endsWith(".json") }
            ?.forEach { file ->
                val path = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                if (path !in activePaths) {
                    runCatching { file.delete() }
                }
            }
    }

    @JvmStatic
    fun activeCount(): Int = processes.values.count { it.process.isAlive }

    @JvmStatic
    fun hasActivePlugins(): Boolean = processes.isNotEmpty()

    @JvmStatic
    fun binaryFileOrNull(plugin: ProtocolPlugin): File? {
        val dir = plugin.nativeLibraryDir
        if (dir.isEmpty() || !PluginManager.isSafeBinaryName(plugin.binaryName)) return null
        val canonicalDir = runCatching { File(dir).canonicalFile }.getOrNull() ?: return null
        val candidates = listOf(
            File(dir, plugin.binaryName),
            File(dir, "lib${plugin.binaryName}.so"),
        ).filter { candidate ->
            runCatching { candidate.canonicalFile.parentFile == canonicalDir }.getOrDefault(false)
        }
        return candidates.firstOrNull { it.isFile && it.canExecute() }
            ?: candidates.firstOrNull { it.isFile }
    }

    private fun resolveBinary(plugin: ProtocolPlugin): File {
        if (plugin.nativeLibraryDir.isEmpty()) {
            throw IllegalStateException("Plugin ${plugin.label} has no nativeLibraryDir.")
        }
        return binaryFileOrNull(plugin)
            ?: throw IllegalStateException("Plugin binary ${plugin.binaryName} not found in ${plugin.nativeLibraryDir}")
    }

    internal fun waitForListener(label: String, port: Int, process: Process, timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive) {
                throw IllegalStateException("Plugin $label exited early (code ${process.exitValue()}).")
            }
            if (isLoopbackListening(port)) return
            try {
                Thread.sleep(POLL_INTERVAL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException("Interrupted while waiting for plugin $label on 127.0.0.1:$port", e)
            }
        }
        throw IllegalStateException("Plugin $label did not bind 127.0.0.1:$port within ${timeoutMs}ms.")
    }

    internal fun awaitListenerOrCleanup(label: String, port: Int, process: Process, timeoutMs: Long) {
        try {
            waitForListener(label, port, process, timeoutMs)
        } catch (t: Throwable) {
            runCatching { process.destroyForcibly() }
            throw t
        }
    }

    private fun isLoopbackListening(port: Int): Boolean = try {
        Socket().use { s ->
            s.connect(InetSocketAddress(LOOPBACK, port), 100)
            true
        }
    } catch (_: IOException) {
        false
    }

    private fun drainAsync(tag: String, process: Process) {
        Thread({
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (tag.equals("tor", ignoreCase = true)) {
                            bootstrapRegex.find(line)?.let { match ->
                                val pct = match.groupValues[1]
                                val desc = match.groupValues[2].trim()
                                lastBootstrapStatus = "Tor $pct%: $desc"
                            }
                        }
                        if (line.contains("Bootstrapped", ignoreCase = true) ||
                            line.contains("Opened Socks listener", ignoreCase = true) ||
                            line.contains("[err]", ignoreCase = true) ||
                            line.contains("[warn]", ignoreCase = true) ||
                            line.contains("error", ignoreCase = true) ||
                            line.contains("fatal", ignoreCase = true)
                        ) {
                            Logs.i("plugin[$tag]: $line")
                        } else {
                            Logs.d("plugin[$tag]: $line")
                        }
                    }
                }
            }
        }, "v4war-plugin-$tag").apply { isDaemon = true }.start()
    }

    internal fun isLoopbackPortAvailable(port: Int): Boolean {
        if (port !in 1..65535) return false
        return try {
            ServerSocket().use { s ->
                s.reuseAddress = false
                s.bind(InetSocketAddress(LOOPBACK, port))
                true
            }
        } catch (_: IOException) {
            false
        }
    }

    private fun allocateFreePortExcluding(inUse: Collection<Int>): Int {
        repeat(16) {
            val candidate = ServerSocket(0).use { it.localPort }
            if (candidate !in inUse) return candidate
        }
        return ServerSocket(0).use { it.localPort }
    }
}
