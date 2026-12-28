package io.nekohasekai.sagernet.widget

/** Brings the rows of [block], in its order, next to its member [anchor], which stays; [moved] hears of each step. */
fun <T> gatherRows(rows: MutableList<T>, block: List<T>, anchor: T, moved: (from: Int, to: Int) -> Unit) {
    fun put(row: T, beside: T, above: Boolean) {
        val from = rows.indexOf(row)
        val target = rows.indexOf(beside)
        val to = if (above) target else target + 1
        // Taking a row out from above its new place shifts that place up.
        val at = if (from < target) to - 1 else to
        if (from == at) return
        rows.add(at, rows.removeAt(from))
        moved(from, at)
    }
    val middle = block.indexOf(anchor)
    for (i in middle - 1 downTo 0) put(block[i], beside = block[i + 1], above = true)
    for (i in middle + 1 until block.size) put(block[i], beside = block[i - 1], above = false)
}
