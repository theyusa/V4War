package io.nekohasekai.sagernet.bg.proto

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcapCompatibilityTest {
    private fun supports(inbounds: String) =
        PcapCompatibility.supportsCapture("""{"inbounds":[$inbounds]}""")

    @Test fun singleSystemTunWorksAlongsideOtherInbounds() {
        assertTrue(supports("""{"type":"mixed"},{"type":"tun","stack":"system"}"""))
    }

    @Test fun autoAndSpecializedStacksStayUnwrapped() {
        assertFalse(supports("""{"type":"tun"}"""))
        for (stack in listOf("", "go", "mixed", "gvisor", "unknown")) {
            assertFalse(stack, supports("""{"type":"tun","stack":"$stack"}"""))
        }
    }

    @Test fun unsupportedOrAmbiguousConfigsDoNotReserveCaptureFiles() {
        val system = """{"type":"tun","stack":"system"}"""
        assertFalse(supports("$system,$system"))
        assertFalse(supports("""$system,{"type":"tun","stack":"mixed"}"""))
        assertFalse(supports("""{"type":"socks"}"""))
        assertFalse(PcapCompatibility.supportsCapture("{"))
    }
}
