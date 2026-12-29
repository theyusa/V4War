package io.nekohasekai.sagernet.hotspotshare

import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.hotspotshare.root.LibsuShellExecutor
import io.nekohasekai.sagernet.hotspotshare.root.RootRules
import io.nekohasekai.sagernet.hotspotshare.root.ShellExecutor
import io.nekohasekai.sagernet.hotspotshare.shizuku.IShareUserService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Carrier Hotspot Quota / Tethering Bypass controller.
 *
 * Carriers distinguish hotspot traffic from native handset traffic via three main signals:
 * 1. Separate DUN APN (`tether_dun_required=1`) -> bypassed on both Root and Shizuku (`tether_dun_required=0`).
 * 2. Decremented IPv4 TTL (63/127) & IPv6 Hop Limit -> normalized to 64 (or 65) via `iptables -t mangle` on Root,
 *    or inherently masked at TTL=64 when routed through the phone's own userspace VPN socket (Shizuku + VPN / LAN proxy).
 * 3. IPv6/DNS hotspot leaks -> already prevented by [RootRules] (`throne_fwd6`, `throne_dns`) and [ShizukuBackend] TUN.
 */
object TetheringBypass {

    private const val TAG = "TetheringBypass"
    private const val TAG_ROOT = "TetheringBypass-Root"
    private const val TAG_SHIZUKU = "TetheringBypass-Shizuku"

    data class BypassStatus(
        val enabled: Boolean,
        val dunBypassActive: Boolean,
        val ttlMangled: Boolean,
        val vpnMaskingActive: Boolean,
        val effectiveTtl: Int,
    )

    /** Applies DUN APN bypass + IPv4/IPv6 TTL normalization via Root shell. */
    suspend fun applyRoot(
        ttl: Int = DataStore.hotspotBypassTtl,
        shellExecutor: ShellExecutor = LibsuShellExecutor,
    ): Boolean = withContext(Dispatchers.IO) {
        val safeTtl = ttl.coerceIn(RootRules.MIN_BYPASS_TTL, RootRules.MAX_BYPASS_TTL)
        val cmds = RootRules.buildDunBypassCommands(enable = true) +
            RootRules.buildTtlBypassCommands(safeTtl)
        val res = shellExecutor.exec(cmds)
        if (res.isSuccess) {
            HotspotShareLogger.info(TAG_ROOT, "Root quota bypass applied (dun=0, ttl=$safeTtl)")
        } else {
            HotspotShareLogger.warn(
                TAG_ROOT,
                "Root quota bypass failed (ttl=$safeTtl, err=${res.err.joinToString("; ")})",
            )
        }
        res.isSuccess
    }

    /** Tears down mangle TTL/HL chains and restores DUN APN settings via Root shell. */
    suspend fun restoreRoot(
        shellExecutor: ShellExecutor = LibsuShellExecutor,
    ): Boolean = withContext(Dispatchers.IO) {
        val cmds = RootRules.buildTtlTeardownCommands() +
            RootRules.buildDunBypassCommands(enable = false)
        val res = shellExecutor.exec(cmds)
        HotspotShareLogger.info(TAG_ROOT, "Root quota bypass restored (ok=${res.isSuccess})")
        res.isSuccess
    }

    /** Applies DUN APN bypass via Shizuku UID 2000 service (no root required). */
    fun applyShizuku(service: IShareUserService?): Boolean {
        if (service == null) return false
        return runCatching {
            val ok = service.setTetherDunBypass(true)
            HotspotShareLogger.info(TAG_SHIZUKU, "Shizuku DUN quota bypass applied (ok=$ok)")
            ok
        }.getOrElse {
            HotspotShareLogger.warn(TAG_SHIZUKU, "Shizuku DUN bypass apply failed: ${it.message}")
            false
        }
    }

    /** Restores DUN APN settings via Shizuku UID 2000 service. */
    fun restoreShizuku(service: IShareUserService?): Boolean {
        if (service == null) return false
        return runCatching {
            val ok = service.setTetherDunBypass(false)
            HotspotShareLogger.info(TAG_SHIZUKU, "Shizuku DUN quota bypass restored (ok=$ok)")
            ok
        }.getOrElse {
            HotspotShareLogger.warn(TAG_SHIZUKU, "Shizuku DUN bypass restore failed: ${it.message}")
            false
        }
    }

    /** Probes current carrier bypass protection layers for UI status display. */
    suspend fun probeStatus(
        isVpnConnected: Boolean,
        shizukuService: IShareUserService? = null,
        shellExecutor: ShellExecutor = LibsuShellExecutor,
    ): BypassStatus = withContext(Dispatchers.IO) {
        val enabled = DataStore.hotspotQuotaBypass
        val ttl = DataStore.hotspotBypassTtl.coerceIn(RootRules.MIN_BYPASS_TTL, RootRules.MAX_BYPASS_TTL)
        var dunActive = runCatching { shizukuService?.isTetherDunBypassActive() == true }.getOrDefault(false)
        var ttlMangled = false
        if (shellExecutor.isRoot()) {
            if (!dunActive) {
                val dunOut = shellExecutor.exec("settings get global tether_dun_required 2>/dev/null").out
                    .firstOrNull()?.trim()
                dunActive = dunOut == "0"
            }
            ttlMangled = shellExecutor.exec("iptables -t mangle -C POSTROUTING -j ${RootRules.CHAIN_TTL} 2>/dev/null").isSuccess
        }
        BypassStatus(
            enabled = enabled,
            dunBypassActive = dunActive,
            ttlMangled = ttlMangled,
            vpnMaskingActive = isVpnConnected,
            effectiveTtl = ttl,
        )
    }
}
