package io.nekohasekai.sagernet.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AtlasCountryTest {
    @Test fun normalizeStoredExitCodes() {
        assertEquals("DE", AtlasCountry.code(" de "))
        assertEquals("IT", AtlasCountry.code("it"))
    }

    @Test fun malformedCodesStayInUnknownSection() {
        for (value in listOf(null, "", "ZZ", "DEU", "1A", "🇩🇪")) {
            assertEquals("", AtlasCountry.code(value))
        }
    }

    @Test fun countriesAppearOnceAndUnknownComesLast() {
        assertEquals(listOf("DE", ""), AtlasCountry.ordered(listOf("", "DE", "DE", "")))
    }
}
