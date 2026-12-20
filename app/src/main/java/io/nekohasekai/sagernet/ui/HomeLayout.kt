package io.nekohasekai.sagernet.ui

/** Six units accommodate both two- and three-column rows. Keys survive resource ID changes. */
internal object HomeLayout {
    data class Tile(val key: String, var width: Int, var visible: Boolean = true)

    // Only offer the last step where the card has a distinct detail view.
    private val optional = setOf("route", "apps", "dns")
    private val compact = listOf(2, 3, 4)
    private val expanded = compact + 6
    private fun widthsFor(key: String) = if (key.startsWith("tool_")) compact else when (key) {
        "usage", "apps", "smart", "share", "route", "network", "dns" -> compact
        else -> expanded
    }

    fun encode(items: List<Tile>) = items.joinToString(",") {
        listOf(it.key, it.width, it.visible).joinToString(":")
    }

    fun decode(saved: String, defaults: Map<String, Int>): List<Tile> {
        val remaining = defaults.toMutableMap()
        val result = mutableListOf<Tile>()
        for (entry in saved.split(',')) {
            val parts = entry.split(':')
            val key = parts.first()
            val initial = remaining.remove(key) ?: continue
            val savedWidth = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in expanded }
            val width = (savedWidth ?: initial).coerceAtMost(widthsFor(key).last())
            result += Tile(key, width, key == "status" || parts.getOrNull(2) != "false")
        }
        return result + remaining.map { (key, initial) ->
            val limit = widthsFor(key).last()
            Tile(key, initial.coerceAtMost(limit), visible = key !in optional && !key.startsWith("tool_"))
        }
    }

    fun resize(tile: Tile) {
        val widths = widthsFor(tile.key)
        tile.width = widths[(widths.indexOf(tile.width) + 1) % widths.size]
    }

    fun move(items: MutableList<Tile>, source: String, target: String) {
        val from = items.indexOfFirst { it.key == source && it.visible }
        val to = items.indexOfFirst { it.key == target && it.visible }
        if (from >= 0 && to >= 0 && from != to) items.add(to, items.removeAt(from))
    }

    // The marker describes a gap, independent of which direction the drag started in.
    fun insert(items: MutableList<Tile>, source: String, anchor: String, after: Boolean) {
        val from = items.indexOfFirst { it.key == source && it.visible }
        val to = items.indexOfFirst { it.key == anchor && it.visible }
        if (from < 0 || to < 0 || from == to) return
        val gap = to + (if (after) 1 else 0)
        val position = if (from < gap) gap - 1 else gap
        if (position != from) items.add(position, items.removeAt(from))
    }

    fun rows(items: List<Tile>): List<List<Tile>> {
        val lines = mutableListOf<MutableList<Tile>>()
        for (tile in items.filter { it.visible }) {
            if (lines.isEmpty() || lines.last().sumOf { it.width } + tile.width > 6) lines.add(mutableListOf())
            lines.last().add(tile)
        }
        return lines
    }
}
