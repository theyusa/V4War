package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.utils.toolbox.PortScanResult
import io.nekohasekai.sagernet.utils.toolbox.PortStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class PortRadarTest {
    @Test fun mixedProtocolsCountOnceRegardlessOfArrivalOrder() {
        val results = listOf(
            PortScanResult(443, "TCP", PortStatus.CLOSED, "", null),
            PortScanResult(443, "UDP", PortStatus.OPEN, "", 5L)
        )
        val expected = mapOf(RadarState.OPEN to listOf(443), RadarState.PENDING to listOf(80))
        for (order in listOf(results, results.reversed())) {
            assertEquals(expected, radarRings(listOf(443, 80, 443), order))
        }
    }

    @Test fun separatesSilenceFromOtherUncertainResults() {
        val results = listOf("Timeout", "No reply / filtered", "Other").mapIndexed { i, detail ->
            PortScanResult(i+1, "UDP", PortStatus.OPEN_FILTERED, "", null, detail)
        }
        val rings = radarRings(listOf(1, 2, 3), results)
        assertEquals(listOf(1, 2), rings[RadarState.SILENT])
        assertEquals(listOf(3), rings[RadarState.UNCERTAIN])
    }
}
