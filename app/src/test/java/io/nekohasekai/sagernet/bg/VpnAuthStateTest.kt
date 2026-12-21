package io.nekohasekai.sagernet.bg

import org.junit.Assert.*
import org.junit.Test

class VpnAuthStateTest {
    @Test
    fun challengeIsShownOnceAndClearedWhenCancelled() {
        val state = VpnAuthState.fromCore("""[{"tag":"vpn","challenge":{"id":"42","kind":"credentials"}}]""") { "Work" }
        VpnAuthClient.reset()
        try {
            VpnAuthClient.update(state.toJson())
            val challenge = requireNotNull(VpnAuthClient.unprompted())
            assertEquals("vpn", challenge.tag)
            VpnAuthClient.markPrompted(challenge)
            VpnAuthClient.update(state.toJson())
            assertNull(VpnAuthClient.unprompted())
            VpnAuthClient.update(VpnAuthState.EMPTY.toJson())
            assertNull(VpnAuthClient.unprompted())
            VpnAuthClient.update(state.toJson())
            assertNotNull(VpnAuthClient.unprompted())
        } finally {
            VpnAuthClient.reset()
        }
    }
}
