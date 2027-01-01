package io.nekohasekai.sagernet.database

internal data class ConnectionHistory(val enabled: Boolean = true, val minutes: Int = 10, val limit: Int = 500) {
    val capacity get() = if (enabled) limit else 0
    val encoded get() = "$enabled,$minutes,$limit"

    companion object {
        val durations = listOf(1, 5, 10, 30, 60, 180, 360, 720, 1440)
        val limits = listOf(50, 100, 250, 500, 1000, 2000)

        fun parse(raw: String): ConnectionHistory? {
            val values = raw.split(',')
            if (values.size != 3) return null
            val enabled = values[0].toBooleanStrictOrNull() ?: return null
            val minutes = values[1].toIntOrNull()?.takeIf { it in durations } ?: return null
            val limit = values[2].toIntOrNull()?.takeIf { it in limits } ?: return null
            return ConnectionHistory(enabled, minutes, limit)
        }
    }
}
