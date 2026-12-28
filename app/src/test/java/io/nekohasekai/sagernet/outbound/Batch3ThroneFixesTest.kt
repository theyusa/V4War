package io.nekohasekai.sagernet.outbound

import io.nekohasekai.sagernet.outbound.types.OpenConnect
import io.nekohasekai.sagernet.outbound.types.OpenConnectChecks
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.widget.gatherRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch3ThroneFixesTest {

    @Test
    fun openConnectAcceptsCamouflageQueryOnlyForAnyConnectAndHidesSecretInDisplayAddress() {
        val oc = OpenConnect().apply {
            flavor = "anyconnect"
            setServerUrl("https://vpn.example.com:8443/?secret123")
        }
        assertEquals("vpn.example.com", oc.server)
        assertEquals(8443, oc.serverPort)
        assertEquals("?secret123", oc.server_path)
        assertEquals("vpn.example.com:8443", oc.displayAddress())
        assertTrue(oc.composeServer().endsWith("?secret123"))
        assertEquals("", OpenConnectChecks.openConnectServerPath(oc.server_path, "anyconnect"))
        assertEquals("", OpenConnectChecks.openConnectServerPath(oc.server_path, ""))
        assertTrue(OpenConnectChecks.openConnectServerPath(oc.server_path, "pulse").isNotEmpty())
        assertTrue(OpenConnectChecks.openConnectServerPath("/vpn#frag", "anyconnect").isNotEmpty())

        val pulse = OpenConnect().apply {
            flavor = "pulse"
            server = "vpn.example.com"
            serverPort = 443
            server_path = "?secret123"
        }
        val issues = mutableListOf<Issue>()
        pulse.validate(issues, BuildContext.DEFAULT)
        assertTrue(issues.any { it.field == "server_path" && it.severity == Severity.Error })
        assertFalse(OpenConnectChecks.takesServerQuery("gp"))
    }

    @Test
    fun gatherRowsMovesNonContiguousSelectionAroundAnchorAndPreservesOrder() {
        val rows = mutableListOf("a", "b", "c", "d", "e")
        val moves = mutableListOf<Pair<Int, Int>>()
        gatherRows(rows, listOf("a", "c", "e"), anchor = "c") { from, to -> moves.add(from to to) }
        assertEquals(listOf("b", "a", "c", "e", "d"), rows)
        assertFalse(moves.isEmpty())

        val topRows = mutableListOf("a", "b", "c", "d")
        gatherRows(topRows, listOf("b", "d", "a"), anchor = "a") { _, _ -> }
        assertEquals(listOf("b", "d", "a", "c"), topRows)

        val bottomRows = mutableListOf("a", "b", "c", "d")
        gatherRows(bottomRows, listOf("d", "a", "c"), anchor = "d") { _, _ -> }
        assertEquals(listOf("b", "d", "a", "c"), bottomRows)
    }
}
