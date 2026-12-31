package io.nekohasekai.sagernet.ui.adblock

import io.nekohasekai.sagernet.adblock.FilterCategory
import io.nekohasekai.sagernet.adblock.FilterListEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class AdBlockCatalogTest {
    private val off = FilterListEntity(1, "Disabled", "https://one.example", FilterCategory.ADS, false)
    private val privacy = FilterListEntity(2, "Privacy", "https://two.example", FilterCategory.PRIVACY)
    private val ads = FilterListEntity(3, "Ads", "https://three.example", FilterCategory.ADS, description = "Mobile")
    private val catalog = listOf(off, privacy, ads)

    @Test fun enabledFirstWithoutReorderingPeers() {
        assertEquals(listOf(privacy, ads, off), catalog.visibleFilters(null, "", false))
    }

    @Test fun combineActiveCategoryAndSearch() {
        assertEquals(listOf(ads), catalog.visibleFilters(FilterCategory.ADS, "EXAMPLE", true))
        assertEquals(listOf(ads), catalog.visibleFilters(null, " mobile ", true))
        assertEquals(emptyList<FilterListEntity>(), catalog.visibleFilters(FilterCategory.PRIVACY, "ads", false))
    }

    @Test fun disablingTheLastMatchEmptiesTheView() {
        val changed = catalog.map { it.copy(enabled = false) }
        assertEquals(emptyList<FilterListEntity>(), changed.visibleFilters(null, "", true))
        assertEquals(changed, changed.visibleFilters(null, "", false))
    }
}
