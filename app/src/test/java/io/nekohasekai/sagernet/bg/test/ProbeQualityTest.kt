package io.nekohasekai.sagernet.bg.test

import io.nekohasekai.sagernet.ui.profiles.needsClockHint
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeQualityTest {
    @Test fun networkChangesAndSkippedTestsDoNotPenalizeServers() {
        assertFalse(ProbeResult(1, measured = false, error = "network changed").isQualitySample())
        assertFalse(ProbeResult(1, measured = false, error = "Skipping subscription timestamp").isQualitySample())
        assertFalse(ProbeResult(1, error = "context canceled").isQualitySample())
        assertFalse(ProbeResult(1, error = "EOF", connectOnly = true).isQualitySample())
        assertTrue(ProbeResult(1, error = "EOF").isQualitySample())
        assertTrue(ProbeResult(1, latency = 55).isQualitySample())
        assertTrue(ProbeResult(1, stalled = true).isQualitySample())
    }

    @Test fun clockHintIsSpecificToShadowsocks2022() {
        val method = "2022-blake3-aes-256-gcm"
        assertTrue(needsClockHint(method, "connection reset by peer"))
        assertTrue(needsClockHint(method, "unexpected EOF"))
        assertFalse(needsClockHint(method, "missing settings"))
        assertFalse(needsClockHint("aes-256-gcm", "EOF"))
    }
}
