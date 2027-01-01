package io.nekohasekai.sagernet.database

/** Store both limits together so the VPN process never sees a half-written pair. */
internal data class PcapLimits(val fileMiB: Int = 100, val totalMiB: Int = 200) {
    init {
        require(fileMiB in 1..1024 && totalMiB in fileMiB..4096)
    }

    val encoded get() = "$fileMiB,$totalMiB"

    companion object {
        fun parse(raw: String): PcapLimits? {
            val file = raw.substringBefore(',').toIntOrNull() ?: return null
            val total = raw.substringAfter(',', "").toIntOrNull() ?: return null
            return if (file in 1..1024 && total in file..4096) PcapLimits(file, total) else null
        }
    }
}
