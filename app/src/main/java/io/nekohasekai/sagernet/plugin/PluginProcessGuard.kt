package io.nekohasekai.sagernet.plugin

import android.content.Context
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Supervises external protocol plugin native child processes running on loopback SOCKS5 ports
 * and ensures clean teardown on VPN stop or startup error.
 */
object PluginProcessGuard {

    private const val LOOPBACK = "127.0.0.1"
    private const val STARTUP_WAIT_MS = 2500L
    private const val POLL_INTERVAL_MS = 40L

    private class RunningPlugin(
        val key: String,
        val port: Int,
        val process: Process,
    )

    private val portAssignments = ConcurrentHashMap<String, Int>()
    private val processes = ConcurrentHashMap<String, RunningPlugin>()
    private val tempConfigFiles = Collections.synchronizedList(ArrayList<File>())

    /** Stable lookup key for [outbound] within a session so config build and launch share the same port. */
    private fun keyFor(outbound: PluginOutbound): String =
        "${outbound.protocolType}|${outbound.pluginPackage}|${outbound.linkUri.ifEmpty { "${outbound.server}:${outbound.serverPort}" }}"

    /** Reserves or returns the loopback SOCKS5 port assigned to [outbound]. */
    @JvmStatic
    fun portFor(outbound: PluginOutbound): Int =
        portAssignments.computeIfAbsent(keyFor(outbound)) { allocateFreePort() }

    /**
     * Starts plugin binaries for every [PluginOutbound] in [outbounds] and waits briefly for their SOCKS5
     * listeners to bind. Tears down already-started processes if any plugin fails to start.
     */
    @JvmStatic
    @Synchronized
    fun startForOutbounds(context: Context, outbounds: List<Outbound>) {
        val pluginOutbounds = outbounds.filterIsInstance<PluginOutbound>()
        if (pluginOutbounds.isEmpty()) return

        val cacheDir = File(context.cacheDir, "plugins").apply { mkdirs() }
        for (outbound in pluginOutbounds) {
            val key = keyFor(outbound)
            val existing = processes[key]
            if (existing != null && existing.process.isAlive) continue

            val plugin = PluginManager.findByProtocol(context, outbound.protocolType)
                ?: throw IllegalStateException("${outbound.protocolType.ifEmpty { "Plugin" }} requires an installed protocol plugin.")
            val binary = resolveBinary(plugin)
            val port = outbound.resolvedListenPort()
            val configFile = writePluginConfigFile(cacheDir, outbound, port)

            val cmd = ArrayList<String>().apply {
                add(binary.absolutePath)
                add("--listen")
                add("$LOOPBACK:$port")
                if (outbound.linkUri.isNotEmpty()) {
                    add("--uri")
                    add(outbound.linkUri)
                }
                add("--config")
                add(configFile.absolutePath)
            }
            val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            pb.environment()["V4WAR_PLUGIN_PORT"] = port.toString()
            pb.environment()["V4WAR_PLUGIN_PROTOCOL"] = outbound.protocolType
            if (outbound.server.isNotEmpty()) pb.environment()["V4WAR_PLUGIN_SERVER"] = outbound.server
            if (outbound.serverPort > 0) pb.environment()["V4WAR_PLUGIN_SERVER_PORT"] = outbound.serverPort.toString()
            if (outbound.linkUri.isNotEmpty()) pb.environment()["V4WAR_PLUGIN_URI"] = outbound.linkUri
            if (outbound.extraConfig.isNotEmpty()) {
                pb.environment()["V4WAR_PLUGIN_EXTRA_CONFIG"] = outbound.extraConfig.toCompact()
            }

            val proc = try {
                pb.start()
            } catch (e: IOException) {
                stopAll()
                throw IllegalStateException("Failed to start plugin ${plugin.label}: ${e.message}", e)
            }
            drainAsync(plugin.protocolType, proc)
            processes[key] = RunningPlugin(key, port, proc)
            waitForListener(plugin.label, port, proc)
        }
    }

    /** Stops and reaps all running plugin processes and clears assigned loopback ports. */
    @JvmStatic
    @Synchronized
    fun stopAll() {
        val snapshot = processes.values.toList()
        processes.clear()
        portAssignments.clear()
        for (entry in snapshot) {
            runCatching {
                entry.process.destroy()
                if (!entry.process.waitFor(300, TimeUnit.MILLISECONDS)) {
                    entry.process.destroyForcibly()
                }
            }
        }
        val files = synchronized(tempConfigFiles) {
            tempConfigFiles.toList().also { tempConfigFiles.clear() }
        }
        for (file in files) {
            runCatching { file.delete() }
        }
    }

    private fun writePluginConfigFile(cacheDir: File, outbound: PluginOutbound, port: Int): File {
        val cfg: JsonObject = jsonObjectOf(
            "listen" to "$LOOPBACK:$port",
            "protocol" to outbound.protocolType,
        )
        if (outbound.server.isNotEmpty()) cfg["server"] = outbound.server
        if (outbound.serverPort > 0) cfg["server_port"] = outbound.serverPort
        if (outbound.linkUri.isNotEmpty()) cfg["link_uri"] = outbound.linkUri
        if (outbound.extraConfig.isNotEmpty()) cfg["extra_config"] = outbound.extraConfig.copy()
        val file = File.createTempFile("plugin-", ".json", cacheDir)
        file.writeText(cfg.toCompact(), Charsets.UTF_8)
        tempConfigFiles.add(file)
        return file
    }

    @JvmStatic
    fun activeCount(): Int = processes.values.count { it.process.isAlive }

    private fun resolveBinary(plugin: ProtocolPlugin): File {
        val dir = plugin.nativeLibraryDir
        if (dir.isEmpty()) {
            throw IllegalStateException("Plugin ${plugin.label} has no nativeLibraryDir.")
        }
        val candidates = listOf(
            File(dir, plugin.binaryName),
            File(dir, "lib${plugin.binaryName}.so"),
        )
        return candidates.firstOrNull { it.isFile && it.canExecute() }
            ?: candidates.firstOrNull { it.isFile }
            ?: throw IllegalStateException("Plugin binary ${plugin.binaryName} not found in $dir")
    }

    private fun waitForListener(label: String, port: Int, process: Process) {
        val deadline = System.currentTimeMillis() + STARTUP_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive) {
                stopAll()
                throw IllegalStateException("Plugin $label exited early (code ${process.exitValue()}).")
            }
            if (isLoopbackListening(port)) return
            try {
                Thread.sleep(POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        Logs.w("plugin $label did not bind 127.0.0.1:$port within ${STARTUP_WAIT_MS}ms; continuing anyway")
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
                    lines.forEach { line -> Logs.d("plugin[$tag]: $line") }
                }
            }
        }, "v4war-plugin-$tag").apply { isDaemon = true }.start()
    }

    private fun allocateFreePort(): Int = ServerSocket(0).use { it.localPort }
}
