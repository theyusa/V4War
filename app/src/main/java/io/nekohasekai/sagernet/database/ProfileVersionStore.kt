package io.nekohasekai.sagernet.database

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Stores immutable JSON snapshots of a proxy profile before edits so users can inspect or restore
 * previous versions of any server configuration.
 */
class ProfileVersionStore(
    private val rootDir: File,
    private val maxVersionsPerProfile: Int = 10,
) {
    data class Version(
        val versionId: Long,
        val timestampMs: Long,
        val name: String,
        val type: String,
        val outboundJson: String,
        val note: String = "",
    )

    private val lock = Any()

    /**
     * Records a new snapshot if [outboundJson] or [name] differs from the latest stored snapshot.
     * Returns the saved [Version], or the existing latest version if nothing changed.
     */
    fun recordSnapshot(
        profileId: Long,
        name: String,
        type: String,
        outboundJson: String,
        note: String = "",
        timestampMs: Long = System.currentTimeMillis(),
    ): Version = synchronized(lock) {
        val list = readLocked(profileId)
        val latest = list.firstOrNull()
        if (latest != null && latest.outboundJson == outboundJson && latest.name == name && latest.type == type) {
            return latest
        }
        val nextId = (list.maxOfOrNull { it.versionId } ?: 0L) + 1L
        val version = Version(nextId, timestampMs, name, type, outboundJson, note)
        list.add(0, version)
        while (list.size > maxVersionsPerProfile) list.removeAt(list.lastIndex)
        writeLocked(profileId, list)
        version
    }

    fun listVersions(profileId: Long): List<Version> = synchronized(lock) {
        readLocked(profileId).toList()
    }

    fun getVersion(profileId: Long, versionId: Long): Version? = synchronized(lock) {
        readLocked(profileId).firstOrNull { it.versionId == versionId }
    }

    fun pruneProfile(profileId: Long) = synchronized(lock) {
        fileFor(profileId).delete()
    }

    private fun fileFor(profileId: Long): File = File(rootDir, "profile_$profileId.json")

    private fun readLocked(profileId: Long): MutableList<Version> {
        val file = fileFor(profileId)
        val out = ArrayList<Version>()
        if (!file.isFile) return out
        runCatching {
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                out.add(
                    Version(
                        versionId = obj.optLong("id"),
                        timestampMs = obj.optLong("t"),
                        name = obj.optString("name"),
                        type = obj.optString("type"),
                        outboundJson = obj.optString("json"),
                        note = obj.optString("note"),
                    )
                )
            }
        }
        return out
    }

    private fun writeLocked(profileId: Long, list: List<Version>) {
        val arr = JSONArray()
        for (v in list) {
            arr.put(
                JSONObject()
                    .put("id", v.versionId)
                    .put("t", v.timestampMs)
                    .put("name", v.name)
                    .put("type", v.type)
                    .put("json", v.outboundJson)
                    .put("note", v.note)
            )
        }
        rootDir.mkdirs()
        val dest = fileFor(profileId)
        val tmp = File(rootDir, dest.name + ".tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(dest)) {
            if (!dest.delete() || !tmp.renameTo(dest)) {
                tmp.delete()
            }
        }
    }

    companion object {
        val default: ProfileVersionStore by lazy {
            ProfileVersionStore(File(io.nekohasekai.sagernet.ktx.app.filesDir, "profile_versions"))
        }
    }
}
