package io.nekohasekai.sagernet.bg.proto

import android.os.Handler
import android.os.Looper
import android.widget.Toast
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.adblock.AdBlockController
import io.nekohasekai.sagernet.bg.AbstractInstance
import io.nekohasekai.sagernet.bg.CoreRuntime
import io.nekohasekai.sagernet.bg.RunningRouteRules
import io.nekohasekai.sagernet.bg.SingBoxDashboard
import io.nekohasekai.sagernet.bg.XrayGeoAssets
import io.nekohasekai.sagernet.bg.test.TestTags
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.RouteManager
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.isLoopbackPortFree
import io.nekohasekai.sagernet.ktx.mkPort
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.config.AutoSelectorBuild
import io.nekohasekai.sagernet.outbound.config.GeneratedConfig
import io.nekohasekai.sagernet.outbound.config.PortLease
import io.nekohasekai.sagernet.outbound.types.Custom
import io.nekohasekai.sagernet.plugin.PluginOutbound
import io.nekohasekai.sagernet.plugin.PluginProcessGuard
import io.nekohasekai.sagernet.utils.HotspotGatewayManager
import io.v4war.mobile.Instance
import io.v4war.mobile.Mobile
import io.v4war.mobile.StartOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

abstract class BoxInstance(
    var profile: ProxyEntity
) : AbstractInstance {

    lateinit var config: GeneratedConfig
    lateinit var core: CoreConfig
    lateinit var box: Instance

    val boxOrNull: Instance? get() = if (::box.isInitialized) box else null

    /** This start does not wait for remote rule-sets the core has no copy of ([DeferredRuleSets]). */
    var deferRuleSets = false

    /** The routing profile [config] was built with (BuildConfigResult::routeId), 0 for a custom full config. */
    var routeId = 0L
        private set

    /** The bridge ports [config] listens on (Xray may bind them late), no other box's until [close]. */
    private val ports = PortLease()

    /** Reference-counted lease for external plugin binaries spawned by this instance. */
    private var pluginLease: AutoCloseable? = null
    private var pcapLease: PcapStorage.Lease? = null
    private val pcapLifecycleLock = Any()

    fun isInitialized(): Boolean {
        return ::config.isInitialized && ::box.isInitialized
    }

    protected open fun buildConfig() {
        // random_inbound_port: a fresh port per start, saved so the app's own requests reach it (mainwindow_setup.cpp:193-196).
        if (DataStore.randomInboundPort) DataStore.inboundSocksPort = mkPort()
        // The dashboard is on by default, so another app holding its port must not fail the start: it moves, and the
        // dashboard screen follows the saved port.
        if (DataStore.apiDashboardEnabled && !isLoopbackPortFree(DataStore.coreBoxApiPort)) {
            val port = mkPort()
            Logs.w("sing-box API port ${DataStore.coreBoxApiPort} is in use, the dashboard moves to $port")
            DataStore.coreBoxApiPort = port
        }
        // A custom full config keeps its own rule-sets as written.
        if (isCustomFullConfig()) deferRuleSets = false
        val route = RouteManager.routeFor(profile.groupId)
        routeId = if (isCustomFullConfig()) 0L else route.id
        config = CoreConfigs.buildMain(profile, deferRuleSets, ports, route)
    }

    protected open suspend fun loadConfig() {
        box = Mobile.newInstance(CoreRuntime.platform, core.toStartOptions(config.autoSelector))
        DataStore.connectionHistory.let { box.setConnectionHistory(it.minutes, it.capacity, false) }
    }

    open suspend fun init() {
        // The managed hotspot profile may have been rewritten while this process slept: only the root managed
        // profile is ever replaced, and only with a row read *after* the verification/auth check - so the config
        // built right below is never the stale outbound JSON captured when the service object was created. A chain
        // hop, route or selector that merely uses the managed profile gets null back and starts normally.
        HotspotGatewayManager.beforeCoreConnect(profile.id)?.let { profile = it }
        buildConfig()
        val outboundTags = if (isCustomFullConfig()) emptyList() else listOf(TestTags.ofCurrent(config.coreConfig))
        core = CoreConfig.from(config, outboundTags)
        CoreRuntime.applyLogLevel(config.coreConfig)
        ensureXrayAssets()
        // Before the start: the core downloads the dashboard itself when it finds the dir empty.
        if (DataStore.apiDashboardEnabled) withContext(Dispatchers.IO) { SingBoxDashboard.install() }
        if (deferRuleSets) {
            // The sets' initial_path; without the file the core falls back to fetching during the start.
            withContext(Dispatchers.IO) {
                runCatching { DeferredRuleSets.writeEmptySet() }.onFailure { Logs.w("rule-sets: ${it.readableMessage}") }
            }
        }
        loadConfig()
    }

    /** Only the main service instance displays startup work. */
    protected open fun showStartProgress(title: Int, detail: String, percent: Int = -1) {}

    private fun connecting() {
        showStartProgress(R.string.start_info_vpn, SagerNet.application.getString(R.string.start_info_connecting))
    }

    /**
     * Fetches the data files the Xray configs about to start read (geoip: / geosite: rules) and that are missing;
     * throws [XrayGeoAssets.DownloadException] naming what could not be had.
     */
    private suspend fun ensureXrayAssets() {
        val configs = listOfNotNull(config.xrayConfig) + config.xrayFullConfigs
        if (configs.isEmpty()) return
        val missing = withContext(Dispatchers.IO) { XrayGeoAssets.missing(XrayGeoAssets.needed(configs)) }
        if (missing.isEmpty()) return
        val app = SagerNet.application
        showStartProgress(R.string.start_info_routing, app.getString(R.string.start_info_missing, missing.joinToString()))
        val failures = XrayGeoAssets.ensure(missing) {
            val size = if (it.total > 0) {
                val written = android.text.format.Formatter.formatShortFileSize(app, it.bytes)
                val total = android.text.format.Formatter.formatShortFileSize(app, it.total)
                "\n$written / $total"
            } else ""
            showStartProgress(R.string.start_info_routing, XrayGeoAssets.progressText(it) + size, it.percent)
        }
        connecting()
        if (failures.isNotEmpty()) {
            throw XrayGeoAssets.DownloadException(
                failures.values.joinToString("\n"),
                fetchable = failures.keys.any { it in XrayGeoAssets.FILES },
            )
        }
    }

    override fun launch() {
        val app = SagerNet.application
        runCatching {
            AdBlockController.prepareForStart(app, result = { message ->
                showStartProgress(R.string.start_info_adblock, message, 100)
            }) { message ->
                showStartProgress(R.string.start_info_adblock, message)
            }
        }
            .onFailure {
                Logs.w("AdBlock startup failed", it)
                showStartProgress(R.string.start_info_adblock, app.getString(R.string.adblock_rule_load_failed), 100)
            }
        pluginLease?.close()
        val involvedPlugins = collectInvolvedOutbounds()
        Logs.i("Starting profile '${profile.displayName()}' (id=${profile.id}, type=${profile.type}, plugins=${involvedPlugins.size})")
        pluginLease = PluginProcessGuard.acquireForOutbounds(SagerNet.application, involvedPlugins)
        val tags = if (deferRuleSets || !config.coreConfig.contains("\"rule_set\"")) emptyList() else runCatching {
            DeferredRuleSets.remoteTags(config.coreConfig, binaryOnly = true)
        }.getOrDefault(emptyList())
        if (tags.isNotEmpty()) {
            val names = tags.filter { io.nekohasekai.sagernet.bg.RuleSetProgress.safeTag.matches(it) }
                .take(3).joinToString(" · ")
            showStartProgress(R.string.start_info_routing, app.getString(R.string.start_info_sets, tags.size) +
                if (names.isBlank()) "" else "\n$names")
        }
        try {
            synchronized(pcapLifecycleLock) {
                synchronized(pcapStartLock) {
                    if (DataStore.enablePcap && pcapLease == null) {
                        if (PcapCompatibility.supportsCapture(core.coreConfig)) {
                            pcapLease = runCatching { PcapStorage.beginCapture(app) }
                                .onFailure { Logs.w("PCAP capture skipped: storage reservation failed", it) }
                                .getOrNull()
                            if (pcapLease == null) Logs.w("PCAP capture skipped: no storage reservation available")
                        } else {
                            Logs.w("PCAP capture skipped: requires one system TUN inbound")
                            Handler(Looper.getMainLooper()).post {
                                Toast.makeText(app, R.string.pcap_stack_requirement, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    try {
                        val lease = pcapLease
                        if (lease != null) {
                            val path = lease.file.absolutePath
                            Mobile.setPcapCapture(path, lease.maxFileMiB)
                            Logs.i("PCAP capture enabled: $path (limit ${lease.maxFileMiB} MiB)")
                        } else {
                            Mobile.setPcapPath("")
                        }
                        if (tags.isEmpty()) box.start() else CoreRuntime.withRuleSetProgress(tags, { tag ->
                            showStartProgress(R.string.start_info_routing, app.getString(R.string.start_info_downloading, tag))
                        }) { box.start() }
                    } catch (error: Throwable) {
                        // Native start failure closes the instance before returning.
                        releasePcapLease()
                        throw error
                    } finally {
                        Mobile.setPcapPath("")
                    }
                }
            }
        } catch (error: Throwable) {
            pluginLease?.close()
            pluginLease = null
            Logs.w("box start failed for profile ${profile.id}: ${error.message}")
            box.localDNSFailure()?.let { throw LocalDnsFailedException(it.servers, error) }
            // Not offered again by a start that went without them, nor for a custom full config.
            if (!deferRuleSets && DeferredRuleSets.isStartFailure(error.message) && !isCustomFullConfig()) {
                throw RuleSetDownloadFailedException(error)
            }
            throw error
        }
        CoreRuntime.attachRunning(box, profile.id, RunningRouteRules(config.routeRuleOrigins, config.outboundNames, routeId))
        Logs.i("Profile '${profile.displayName()}' started")
        if (deferRuleSets) DeferredRuleSets.afterStart(box, config.coreConfig)
    }

    private fun collectInvolvedOutbounds(): List<Outbound> {
        val rejectedIds = config.autoSelector?.rejected?.keys ?: emptySet()
        val outbounds = ArrayList<Outbound>()
        if (profile.id !in rejectedIds) {
            outbounds.add(profile.outbound)
        }
        for (id in config.involvedProfileIds) {
            if (id != profile.id && id !in rejectedIds) {
                SagerDatabase.proxyDao.getById(id)?.outbound?.let { outbounds.add(it) }
            }
        }
        return outbounds.filterIsInstance<PluginOutbound>()
    }

    private fun isCustomFullConfig(): Boolean = (profile.outbound as? Custom)?.isFullConfig() == true

    override fun close() {
        try {
            if (boxOrNull != null) {
                Logs.i("Stopping profile '${profile.displayName()}' (id=${profile.id})")
            }
            try {
                boxOrNull?.let(CoreRuntime::detachRunning)
            } finally {
                synchronized(pcapLifecycleLock) {
                    try {
                        boxOrNull?.close()
                    } finally {
                        // Native close waits for the box to finish, including the TUN writer.
                        releasePcapLease()
                    }
                }
            }
        } finally {
            runCatching { pluginLease?.close() }
            pluginLease = null
            ports.close()
        }
    }

    private fun releasePcapLease() {
        val lease = pcapLease
        pcapLease = null
        runCatching { lease?.close() }.onFailure { Logs.w("PCAP reservation release failed", it) }
    }

    private companion object {
        val pcapStartLock = Any()
    }

}

/** A start that failed on the local DNS server; [servers] are the network's DNS servers it asked, empty for Android's resolver. */
class LocalDnsFailedException(val servers: String, cause: Throwable) : Exception(cause.message, cause)

/** A start that failed on a remote rule-set without a cached copy that could not be downloaded. */
class RuleSetDownloadFailedException(cause: Throwable) : Exception(cause.message, cause)

internal fun CoreConfig.toStartOptions(autoSelector: AutoSelectorBuild? = null): StartOptions = StartOptions().apply {
    coreConfig = this@toStartOptions.coreConfig
    val policy = this@toStartOptions.adblockRoutingPolicy
    if (policy.isNotEmpty()) {
        val version = runCatching { (Mobile::class.java.getMethod("adblockPolicyVersion").invoke(null) as Number).toInt() }.getOrDefault(0)
        require(version >= 5) { "This core does not support routing AdBlock. Update the core before enabling routing policies." }
        javaClass.getMethod("setAdblockRoutingPolicy", String::class.java).invoke(this, policy)
    }
    needXray = this@toStartOptions.needXray
    xrayConfig = this@toStartOptions.xrayConfig ?: ""
    xrayOutboundDNSStrategy = xrayDnsStrategy
    this@toStartOptions.xrayFullConfigs.forEach(::addXrayFullConfig)
    // mainwindow_profile_lifecycle.cpp:231-239: the idle window must outlast the probe interval, or the sidecar
    // restarts every round; full configs stay resident (0).
    if (autoSelector != null && (needXray || this@toStartOptions.xrayFullConfigs.isNotEmpty())) {
        xrayLazyStart = true
        xrayIdleSeconds = maxOf(120, autoSelector.intervalSec * 2)
        xrayFullIdleSeconds = 0
    }
}
