package io.nekohasekai.sagernet.ui.adblock

import io.nekohasekai.sagernet.adblock.FilterCategory
import io.nekohasekai.sagernet.adblock.FilterListEntity

/** Keep the provider order inside each group, also after searching and toggling lists. */
internal fun List<FilterListEntity>.visibleFilters(
    category: FilterCategory?,
    query: String,
    activeOnly: Boolean,
): List<FilterListEntity> {
    val needle = query.trim()
    return filter { list ->
        (!activeOnly || list.enabled) && (category == null || list.category == category) &&
            (needle.isEmpty() || list.name.contains(needle, ignoreCase = true) ||
                list.description.contains(needle, ignoreCase = true) || list.url.contains(needle, ignoreCase = true))
    }.sortedByDescending { it.enabled }
}
