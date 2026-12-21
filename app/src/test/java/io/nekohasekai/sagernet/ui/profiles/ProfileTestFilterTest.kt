package io.nekohasekai.sagernet.ui.profiles

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTestFilterTest {
    private fun accepts(query: String, state: Int, region: String = "us", disabled: Set<String> = emptySet()): Boolean {
        val service = ProfileTestFilter.Service("netflix", listOf("netflix"), listOf("netflix"), region, state)
        val key = ProfileTestFilter.Key("DE", listOf(service))
        return ProfileTestFilter(query).matches("berlin", key, disabled) { false }
    }

    @Test
    fun fullAccessAndBlockedAreDistinct() {
        assertTrue(accepts("Netflix", 1))
        assertFalse(accepts("=Netflix", 1))
        assertTrue(accepts("=Netflix", 2))
        assertTrue(accepts("!Netflix", -1))
        assertFalse(accepts("!Netflix", 0))
        assertFalse(accepts("Netflix", 2, disabled = setOf("netflix")))
    }

    @Test
    fun regionAndExitCountryAreIndependent() {
        assertTrue(accepts("DE Netflix+US", 2))
        assertFalse(accepts("Netflix+!US", 2))
        assertFalse(accepts("Netflix+!US", 2, ""))
    }
}
