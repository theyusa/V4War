package io.nekohasekai.sagernet.bg.test

import io.nekohasekai.sagernet.database.ProxyEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class ProbeBatchesTest {
    @Test fun wireGuardAndMasqueDoNotStartBeforeTheirWave() {
        val profiles = List(36) { ProxyEntity(id = it.toLong(), type = if (it == 35) "masque" else "wireguard") }
        val waves = probeBatches(profiles, 100, 4).toList()
        assertEquals(List(9) { 4 }, waves.map { it.size })
        assertEquals(profiles.map { it.id }, waves.flatten().map { it.id })
    }

    @Test fun regularProfilesKeepSharedBoxAndMixedBatchesKeepOrder() {
        val profiles = List(105) { ProxyEntity(id = it.toLong(), type = if (it == 103) "masque-client" else "vless") }
        val waves = probeBatches(profiles, 100, 4).toList()
        assertEquals(listOf(100, 4, 1), waves.map { it.size })
        assertEquals(profiles.map { it.id }, waves.flatten().map { it.id })
    }
}
