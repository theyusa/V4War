package io.nekohasekai.sagernet.diagnostics

import java.security.MessageDigest

/** A local-only profile reference. Neither the ID nor the content stamp is included in reports. */
internal class DiagnosticProfileTarget(val id: Long, val stamp: String) {
    init { require(id > 0 && stamp.matches(Regex("[a-f0-9]{64}"))) }

    companion object {
        fun stamp(id: Long, group: Long, type: String, json: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            for (field in listOf(id.toString(), group.toString(), type, json)) {
                val bytes = field.toByteArray(Charsets.UTF_8)
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
                digest.update(bytes)
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
    }
}

internal object DiagnosticProfileMatrix {
    const val SCENARIO_ID = "profile-matrix-https"
    const val MAX_PROFILES = 8
    data class Row(val reportId: String, val target: DiagnosticProfileTarget)

    fun rows(targets: List<DiagnosticProfileTarget>): List<Row> {
        require(targets.size in 2..MAX_PROFILES && targets.map { it.id }.distinct().size == targets.size)
        return targets.mapIndexed { index, target -> Row("profile-alias-${index + 1}", target) }
    }

    fun aliasNumber(reportId: String): Int? = reportId.removePrefix("profile-alias-").toIntOrNull()
        ?.takeIf { reportId == "profile-alias-$it" && it in 1..MAX_PROFILES }
}
