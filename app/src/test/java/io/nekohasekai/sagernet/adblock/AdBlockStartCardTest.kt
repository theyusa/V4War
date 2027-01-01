package io.nekohasekai.sagernet.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockStartCardTest {
    @Test fun silentOnFirstLaunchRestartAndUnchangedRefresh() {
        val saved = AdBlockStartCard.signature("rules", listOf(true, 24))
        assertFalse(AdBlockStartCard.changed(null, saved))
        assertFalse(AdBlockStartCard.changed(saved, AdBlockStartCard.signature("rules", listOf(true, 24))))
    }

    @Test fun changedRulesOrSettingsAreShownOnce() {
        val saved = AdBlockStartCard.signature("rules", listOf(true))
        val updated = AdBlockStartCard.signature("other rules", listOf(true))
        assertTrue(AdBlockStartCard.changed(saved, updated))
        assertFalse(AdBlockStartCard.changed(updated, updated))
        assertTrue(AdBlockStartCard.changed(saved, AdBlockStartCard.signature("rules", listOf(false))))
        assertFalse(AdBlockStartCard.changed(saved, "disabled"))
        assertTrue(AdBlockStartCard.changed("disabled", saved))
    }
}
