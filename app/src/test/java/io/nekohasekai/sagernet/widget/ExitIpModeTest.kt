package io.nekohasekai.sagernet.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class ExitIpModeTest {

    @Test
    fun effectiveModeRespectsLegacyBooleanAndAllThreeModes() {
        assertEquals(ExitIp.MODE_IP_AND_COUNTRY, ExitIp.effectiveMode(lookupEnabled = true, rawMode = ExitIp.MODE_IP_AND_COUNTRY))
        assertEquals(ExitIp.MODE_COUNTRY_ONLY, ExitIp.effectiveMode(lookupEnabled = true, rawMode = ExitIp.MODE_COUNTRY_ONLY))
        assertEquals(ExitIp.MODE_OFF, ExitIp.effectiveMode(lookupEnabled = true, rawMode = ExitIp.MODE_OFF))
        assertEquals(ExitIp.MODE_OFF, ExitIp.effectiveMode(lookupEnabled = false, rawMode = ExitIp.MODE_IP_AND_COUNTRY))
        assertEquals(ExitIp.MODE_OFF, ExitIp.effectiveMode(lookupEnabled = false, rawMode = ExitIp.MODE_COUNTRY_ONLY))
        assertEquals(ExitIp.MODE_IP_AND_COUNTRY, ExitIp.effectiveMode(lookupEnabled = true, rawMode = "unknown"))
    }
}
