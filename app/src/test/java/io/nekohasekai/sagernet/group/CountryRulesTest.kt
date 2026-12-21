package io.nekohasekai.sagernet.group

import org.junit.Assert.*
import org.junit.Test

class CountryRulesTest {
    @Test
    fun keepsUnknownExitsAndRespectsExplicitExclusions() {
        val rules = CountryRules.parse("DE,NL,!NL")
        assertTrue(rules.accepts(null))
        assertTrue(rules.accepts(""))
        assertTrue(rules.accepts("de"))
        assertFalse(rules.accepts("NL"))
        assertFalse(rules.accepts("US"))
        assertEquals("GB,DE,!RU", CountryRules.normalize("uk,DE,DE,!ru"))
    }
}
