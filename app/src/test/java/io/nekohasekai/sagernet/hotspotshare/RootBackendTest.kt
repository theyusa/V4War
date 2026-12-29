package io.nekohasekai.sagernet.hotspotshare

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import io.nekohasekai.sagernet.hotspotshare.root.ShellExecutor
import io.nekohasekai.sagernet.hotspotshare.root.ShellResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RootBackendTest {

    private class FakeContext : ContextWrapper(null) {
        val registeredReceivers = mutableListOf<BroadcastReceiver>()
        override fun getSystemService(name: String): Any? = null
        override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?): Intent? {
            if (receiver != null) registeredReceivers += receiver
            return null
        }

        override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter?, flags: Int): Intent? {
            if (receiver != null) registeredReceivers += receiver
            return null
        }

        override fun registerReceiver(
            receiver: BroadcastReceiver?,
            filter: IntentFilter?,
            broadcastPermission: String?,
            scheduler: Handler?,
        ): Intent? {
            if (receiver != null) registeredReceivers += receiver
            return null
        }

        override fun registerReceiver(
            receiver: BroadcastReceiver?,
            filter: IntentFilter?,
            broadcastPermission: String?,
            scheduler: Handler?,
            flags: Int,
        ): Intent? {
            if (receiver != null) registeredReceivers += receiver
            return null
        }

        override fun unregisterReceiver(receiver: BroadcastReceiver?) {
            if (receiver != null) registeredReceivers -= receiver
        }
    }

    private class FakeShellExecutor : ShellExecutor {
        var root: Boolean = true
        var failExecution: Boolean = false
        var routeOutput: List<String> = listOf(
            "192.168.43.0/24 dev ap0 proto kernel scope link src 192.168.43.1",
            "default dev tun0 table 102 proto static scope link",
            "198.18.0.0/15 dev tun0 proto kernel scope link src 198.18.0.1",
        )
        val executedCommands = mutableListOf<String>()

        override fun isRoot(): Boolean = root

        override fun exec(command: String): ShellResult {
            executedCommands.add(command)
            return when {
                command.contains("ip route show table all") ->
                    ShellResult(isSuccess = true, code = 0, out = routeOutput, err = emptyList())
                command.contains("dumpsys tethering") ->
                    ShellResult(isSuccess = true, code = 0, out = listOf("  ap0 - TetheredState - Tethered"), err = emptyList())
                else ->
                    ShellResult(isSuccess = !failExecution, code = if (failExecution) 1 else 0, out = emptyList(), err = emptyList())
            }
        }

        override fun exec(commands: List<String>): ShellResult {
            executedCommands.addAll(commands)
            return ShellResult(
                isSuccess = !failExecution,
                code = if (failExecution) 1 else 0,
                out = emptyList(),
                err = if (failExecution) listOf("Simulated iptables failure") else emptyList(),
            )
        }
    }

    @Test
    fun isAvailable_returnsFalseWhenNotRoot() = runBlocking {
        val fakeExecutor = FakeShellExecutor().apply { root = false }
        val backend = RootBackend(FakeContext(), shellExecutor = fakeExecutor)

        assertFalse(backend.isAvailable())
    }

    @Test
    fun start_failsWhenNotRoot() = runBlocking {
        val fakeExecutor = FakeShellExecutor().apply { root = false }
        val backend = RootBackend(FakeContext(), shellExecutor = fakeExecutor)

        backend.start()
        assertTrue(backend.state.value is ShareState.Error)
        assertEquals(ShareFailure.ROOT_UNAVAILABLE, (backend.state.value as ShareState.Error).reason)
    }

    @Test
    fun start_failsWhenNoVpnRoute() = runBlocking {
        val fakeExecutor = FakeShellExecutor().apply {
            routeOutput = listOf("10.0.2.0/24 dev wlan0 proto kernel scope link")
        }
        val backend = RootBackend(FakeContext(), shellExecutor = fakeExecutor)

        backend.start()
        assertTrue(backend.state.value is ShareState.Error)
    }

    @Test
    fun stop_flushesRulesAndSetsStateToOff() = runBlocking {
        val fakeExecutor = FakeShellExecutor()
        val backend = RootBackend(FakeContext(), shellExecutor = fakeExecutor)

        backend.stop()

        assertEquals(ShareState.Off, backend.state.value)
        assertTrue(fakeExecutor.executedCommands.any { it.contains("iptables -F throne_fwd") })
        assertTrue(fakeExecutor.executedCommands.any { it.contains("ip rule del pref 10100") })
    }

    @Test
    fun cleanupLegacyRules_executesTeardownWhenRoot() {
        val fakeExecutor = FakeShellExecutor()
        RootBackend.cleanupLegacyRules(fakeExecutor)

        assertTrue(fakeExecutor.executedCommands.any { it.contains("throne_fwd") })
        assertTrue(fakeExecutor.executedCommands.any { it.contains("throne_nat") })
    }

    @Test
    fun failClosed_blockTrafficExecutesDropCommands() = runBlocking {
        val fakeExecutor = FakeShellExecutor()
        val backend = RootBackend(
            FakeContext(),
            shellExecutor = fakeExecutor,
            failClosedAction = { FailClosedAction.BLOCK_TRAFFIC },
        )

        backend.stop() // cleanup base
        // Verify block command generation works
        val blockCmds = io.nekohasekai.sagernet.hotspotshare.root.RootRules.buildBlockTrafficCommands(listOf("ap0"))
        fakeExecutor.exec(blockCmds)

        assertTrue(fakeExecutor.executedCommands.any { it.contains("iptables -A throne_fwd -i ap0 -j DROP") })
    }

    @Test
    fun failClosed_blockTrafficPreservesDropAcrossStopUntilExplicitCleanup() = runBlocking {
        val fakeExecutor = FakeShellExecutor()
        val backend = RootBackend(
            FakeContext(),
            shellExecutor = fakeExecutor,
            failClosedAction = { FailClosedAction.BLOCK_TRAFFIC },
        )

        backend.start()
        assertTrue(backend.state.value is ShareState.Active)
        fakeExecutor.executedCommands.clear()

        runCatching { backend.handleVpnDropped(FailClosedAction.BLOCK_TRAFFIC) }
        assertTrue(fakeExecutor.executedCommands.any { it.contains("-j DROP") })
        fakeExecutor.executedCommands.clear()

        // Controller mirror stop should preserve the armed DROP rules instead of tearing them down
        backend.stop()
        assertFalse(fakeExecutor.executedCommands.any { it.contains("iptables -X throne_fwd") })

        // Explicit legacy cleanup strips the armed DROP rules when user turns sharing off
        RootBackend.cleanupLegacyRules(fakeExecutor)
        assertTrue(fakeExecutor.executedCommands.any { it.contains("iptables -X throne_fwd") })
    }

    @Test
    fun failClosed_blockTrafficKeepsTetherReceiverUntilStop() = runBlocking {
        val fakeContext = FakeContext()
        val fakeExecutor = FakeShellExecutor()
        val backend = RootBackend(
            fakeContext,
            shellExecutor = fakeExecutor,
            failClosedAction = { FailClosedAction.BLOCK_TRAFFIC },
        )

        backend.start()
        assertEquals(1, fakeContext.registeredReceivers.size)

        runCatching { backend.handleVpnDropped(FailClosedAction.BLOCK_TRAFFIC) }
        assertEquals(ShareState.Stopped(ShareFailure.VPN_LOST), backend.state.value)
        // Receiver must stay registered during paused VPN drop so tether loss is still observed.
        assertEquals(1, fakeContext.registeredReceivers.size)

        backend.stop()
        assertTrue(fakeContext.registeredReceivers.isEmpty())
    }

    @Test
    fun failClosed_stopHotspotTearsDownAndStopsHotspotOnPause() = runBlocking {
        val fakeContext = FakeContext()
        val fakeExecutor = FakeShellExecutor()
        val backend = RootBackend(
            fakeContext,
            shellExecutor = fakeExecutor,
            failClosedAction = { FailClosedAction.STOP_HOTSPOT },
        )

        backend.start()
        assertTrue(backend.state.value is ShareState.Active)
        fakeExecutor.executedCommands.clear()

        backend.pauseForVpnDrop()
        assertEquals(ShareState.Stopped(ShareFailure.VPN_LOST), backend.state.value)
        assertTrue(fakeExecutor.executedCommands.any { it.contains("iptables -X throne_fwd") })
        assertTrue(fakeExecutor.executedCommands.any { it.contains("stop-softap") || it.contains("disable-hotspot") })
        assertFalse(backend.resumeAfterVpnDrop())
    }

    @Test
    fun queryActiveTetherKinds_detectsWifiUsbAndEthernetFromRootDumpsys() {
        val fakeExecutor = object : ShellExecutor {
            override fun isRoot(): Boolean = true
            override fun exec(command: String): ShellResult {
                return if (command.contains("dumpsys tethering")) {
                    ShellResult(
                        isSuccess = true,
                        code = 0,
                        out = listOf(
                            "  ap0 - TetheredState - lastError = 0",
                            "  rndis0 - TetheredState - lastError = 0",
                            "  eth0 - TetheredState - lastError = 0",
                        ),
                        err = emptyList(),
                    )
                } else {
                    ShellResult(true, 0, emptyList(), emptyList())
                }
            }
            override fun exec(commands: List<String>): ShellResult = ShellResult(true, 0, emptyList(), emptyList())
        }
        val kinds = RootBackend.queryActiveTetherKinds(FakeContext(), fakeExecutor)
        assertTrue(io.nekohasekai.sagernet.utils.TetherKind.WIFI in kinds)
        assertTrue(io.nekohasekai.sagernet.utils.TetherKind.USB in kinds)
        assertTrue(io.nekohasekai.sagernet.utils.TetherKind.ETHERNET in kinds)
    }

    @Test
    fun buildRootTetherFallbackCommands_preservesAdbOnUsbAndSupportsEthernet() {
        val adbExecutor = object : ShellExecutor {
            override fun isRoot(): Boolean = true
            override fun exec(command: String): ShellResult =
                ShellResult(true, 0, listOf("mtp,adb"), emptyList())
            override fun exec(commands: List<String>): ShellResult = ShellResult(true, 0, emptyList(), emptyList())
        }
        val usbStartCmds = RootBackend.buildRootTetherFallbackCommands(RootBackend.TETHERING_USB, true, adbExecutor)
        assertTrue(usbStartCmds.any { it.contains("svc usb setFunctions rndis,adb") })

        val usbStopCmds = RootBackend.buildRootTetherFallbackCommands(RootBackend.TETHERING_USB, false, adbExecutor)
        assertTrue(usbStopCmds.any { it.contains("svc usb setFunctions adb") })

        val ethStartCmds = RootBackend.buildRootTetherFallbackCommands(RootBackend.TETHERING_ETHERNET, true, adbExecutor)
        assertTrue(ethStartCmds.any { it.contains("start-tethering ethernet") })
    }

    @Test
    fun failClosed_doNothingClearsRulesWithoutStoppingHotspotAndAllowsResume() = runBlocking {
        val fakeContext = FakeContext()
        val fakeExecutor = FakeShellExecutor()
        val backend = RootBackend(
            fakeContext,
            shellExecutor = fakeExecutor,
            failClosedAction = { FailClosedAction.DO_NOTHING },
        )

        backend.start()
        assertTrue(backend.state.value is ShareState.Active)
        fakeExecutor.executedCommands.clear()

        backend.pauseForVpnDrop()
        assertEquals(ShareState.Stopped(ShareFailure.VPN_LOST), backend.state.value)
        assertTrue(fakeExecutor.executedCommands.any { it.contains("iptables -X throne_fwd") })
        assertFalse(fakeExecutor.executedCommands.any { it.contains("stop-softap") || it.contains("disable-hotspot") })
        assertFalse(fakeExecutor.executedCommands.any { it.contains("-j DROP") })
        assertEquals(1, fakeContext.registeredReceivers.size)

        assertTrue(backend.resumeAfterVpnDrop())
        assertTrue(backend.state.value is ShareState.Active)
    }
}
