package io.nekohasekai.sagernet.hotspotshare

import io.nekohasekai.sagernet.hotspotshare.root.RootRules
import io.nekohasekai.sagernet.hotspotshare.root.ShellExecutor
import io.nekohasekai.sagernet.hotspotshare.root.ShellResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TetheringBypassTest {

    private class FakeShell(private val root: Boolean = true) : ShellExecutor {
        val commands = mutableListOf<String>()
        override fun isRoot(): Boolean = root
        override fun exec(command: String): ShellResult {
            commands.add(command)
            return ShellResult(isSuccess = true, out = emptyList(), err = emptyList(), code = 0)
        }
        override fun exec(commands: List<String>): ShellResult {
            this.commands.addAll(commands)
            return ShellResult(isSuccess = true, out = emptyList(), err = emptyList(), code = 0)
        }
    }

    @Test
    fun ttlBypassCommandsNormalizeIpv4AndIpv6AndClampRange() {
        val cmds64 = RootRules.buildTtlBypassCommands(64)
        assertTrue(cmds64.any { it.contains("iptables -t mangle -A ${RootRules.CHAIN_TTL} -j TTL --ttl-set 64") })
        assertTrue(cmds64.any { it.contains("ip6tables -t mangle -A ${RootRules.CHAIN_TTL_V6} -j HL --hl-set 64") })

        val cmdsHigh = RootRules.buildTtlBypassCommands(128)
        assertTrue(cmdsHigh.any { it.contains("--ttl-set 65") })
        assertTrue(cmdsHigh.any { it.contains("--hl-set 65") })

        val cmdsLow = RootRules.buildTtlBypassCommands(10)
        assertTrue(cmdsLow.any { it.contains("--ttl-set 64") })
    }

    @Test
    fun teardownIncludesTtlChains() {
        val cmds = RootRules.buildTeardownCommands()
        assertTrue(cmds.any { it.contains("iptables -t mangle -D POSTROUTING -j ${RootRules.CHAIN_TTL}") })
        assertTrue(cmds.any { it.contains("iptables -t mangle -X ${RootRules.CHAIN_TTL}") })
        assertTrue(cmds.any { it.contains("ip6tables -t mangle -D POSTROUTING -j ${RootRules.CHAIN_TTL_V6}") })
        assertTrue(cmds.any { it.contains("ip6tables -t mangle -X ${RootRules.CHAIN_TTL_V6}") })
    }

    @Test
    fun dunBypassEnableAndRestoreCommands() {
        val enable = RootRules.buildDunBypassCommands(true)
        assertTrue(enable.any { it.contains("settings put global tether_dun_required 0") })
        assertTrue(enable.any { it.contains("settings put global tether_entitlement_check_state 0") })

        val restore = RootRules.buildDunBypassCommands(false)
        assertTrue(restore.any { it.contains("settings delete global tether_dun_required") })
        assertTrue(restore.any { it.contains("settings delete global tether_entitlement_check_state") })
    }

    @Test
    fun applyAndRestoreRootExecuteExpectedChains() = runBlocking {
        val shell = FakeShell(root = true)
        assertTrue(TetheringBypass.applyRoot(ttl = 65, shellExecutor = shell))
        assertTrue(shell.commands.any { it.contains("tether_dun_required 0") })
        assertTrue(shell.commands.any { it.contains("--ttl-set 65") })

        shell.commands.clear()
        assertTrue(TetheringBypass.restoreRoot(shellExecutor = shell))
        assertTrue(shell.commands.any { it.contains("iptables -t mangle -X ${RootRules.CHAIN_TTL}") })
        assertTrue(shell.commands.any { it.contains("settings delete global tether_dun_required") })
        assertFalse(shell.commands.any { it.contains("--ttl-set") })
    }
}
