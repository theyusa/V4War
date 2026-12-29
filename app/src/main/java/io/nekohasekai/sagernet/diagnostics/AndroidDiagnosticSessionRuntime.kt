package io.nekohasekai.sagernet.diagnostics

import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.utils.AlwaysOnVpn
import kotlinx.coroutines.delay

/**
 * Production [DiagnosticSessionRuntime] adapter for Android.
 *
 * Rejects transitional (`Connecting`/`Stopping`) and Always-On Lockdown VPN states before capture,
 * and awaits confirmed service state after dispatching start/reload/stop during restoration.
 */
class AndroidDiagnosticSessionRuntime(
    private val hooks: Hooks = DefaultHooks,
    private val pollIntervalMs: Long = 150L,
    private val maxPollAttempts: Int = 200,
) : DiagnosticSessionRuntime {

    interface Hooks {
        fun serviceState(): BaseService.State
        fun alwaysOnState(): AlwaysOnVpn.State
        fun selectedProfileId(): Long
        fun setSelectedProfileId(id: Long)
        fun startedProfileId(): Long
        fun startService()
        fun reloadService()
        fun stopService()
    }

    object DefaultHooks : Hooks {
        override fun serviceState(): BaseService.State = DataStore.serviceState
        override fun alwaysOnState(): AlwaysOnVpn.State = AlwaysOnVpn.state()
        override fun selectedProfileId(): Long = DataStore.selectedProxy
        override fun setSelectedProfileId(id: Long) {
            DataStore.selectedProxy = id
        }
        override fun startedProfileId(): Long = DataStore.currentProfile
        override fun startService() = SagerNet.startService()
        override fun reloadService() = SagerNet.reloadService()
        override fun stopService() = SagerNet.stopService()
    }

    override suspend fun capture(): DiagnosticRestorePoint {
        val state = hooks.serviceState()
        if (state == BaseService.State.Connecting || state == BaseService.State.Stopping) {
            throw DiagnosticSessionBusy()
        }
        if (hooks.alwaysOnState() == AlwaysOnVpn.State.LOCKDOWN) {
            throw IllegalStateException("Cannot capture diagnostic session while Always-On VPN lockdown is active")
        }
        val selected = hooks.selectedProfileId().coerceAtLeast(0L)
        val running = if (state == BaseService.State.Connected) {
            hooks.startedProfileId().takeIf { it > 0L }
        } else {
            null
        }
        return DiagnosticRestorePoint(selectedProfileId = selected, runningProfileId = running)
    }

    override suspend fun restore(point: DiagnosticRestorePoint) {
        if (hooks.selectedProfileId() != point.selectedProfileId) {
            hooks.setSelectedProfileId(point.selectedProfileId)
        }
        val targetRunning = point.runningProfileId
        if (targetRunning == null) {
            if (hooks.serviceState().canStop) {
                hooks.stopService()
            }
            awaitCondition {
                val s = hooks.serviceState()
                s == BaseService.State.Stopped || s == BaseService.State.Idle
            }
        } else {
            val current = hooks.serviceState()
            if (current == BaseService.State.Connected) {
                if (hooks.startedProfileId() != targetRunning) {
                    hooks.setSelectedProfileId(targetRunning)
                    hooks.reloadService()
                }
            } else if (current != BaseService.State.Connecting) {
                hooks.setSelectedProfileId(targetRunning)
                hooks.startService()
            }
            awaitCondition {
                hooks.serviceState() == BaseService.State.Connected && hooks.startedProfileId() == targetRunning
            }
            if (hooks.selectedProfileId() != point.selectedProfileId) {
                hooks.setSelectedProfileId(point.selectedProfileId)
            }
        }
    }

    private suspend fun awaitCondition(predicate: () -> Boolean) {
        repeat(maxPollAttempts) {
            if (predicate()) return
            delay(pollIntervalMs)
        }
        if (!predicate()) {
            throw DiagnosticRestoreFailed()
        }
    }
}
