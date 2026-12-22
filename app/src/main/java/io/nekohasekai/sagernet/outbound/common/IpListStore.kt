package io.nekohasekai.sagernet.outbound.common

import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject

/**
 * Lightweight, Room-free model for named IP / resolver lists referenced by [ResolverSource.ipListId]
 * and reused by the WARP Endpoint Finder and DNS Resolver Scanner tools.
 */
data class IpListEntry(
    val id: Int,
    val name: String,
    val entries: List<String>,
    val sourceUrl: String = "",
    val updatedAtMs: Long = 0L,
)

object IpListStore {

    /**
     * Parses raw text containing IPs, CIDRs, or `ip:port` entries separated by newlines, commas,
     * semicolons, or whitespace. Blank lines and `#` comment lines are ignored; duplicates are removed
     * while preserving insertion order.
     */
    fun parseEntries(raw: String): List<String> {
        val out = LinkedHashSet<String>()
        for (rawLine in raw.lineSequence()) {
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) continue
            for (token in line.split(',', ';', ' ', '\t')) {
                val entry = token.trim()
                if (entry.isNotEmpty()) out.add(entry)
            }
        }
        return ArrayList(out)
    }

    /** Serializes a list of [IpListEntry] records to compact JSON for storage in settings. */
    fun toJson(lists: List<IpListEntry>): String {
        val array = JsonArray()
        for (item in lists) {
            val obj = JsonObject()
            obj["id"] = item.id
            obj["name"] = item.name
            obj["source_url"] = item.sourceUrl
            obj["updated_at_ms"] = item.updatedAtMs
            val entries = JsonArray()
            for (entry in item.entries) entries.add(entry)
            obj["entries"] = entries
            array.add(obj)
        }
        return array.toCompact()
    }

    /** Parses JSON produced by [toJson]; returns an empty list on blank or malformed input. */
    fun fromJson(json: String): List<IpListEntry> {
        if (json.isBlank()) return emptyList()
        val parsed = runCatching { JsonInput.parseValue(json) }.getOrNull() as? JsonArray ?: return emptyList()
        val out = ArrayList<IpListEntry>(parsed.size)
        for (element in parsed) {
            val obj = element as? JsonObject ?: continue
            val id = obj.int("id")
            if (id < 0) continue
            val name = obj.string("name").trim()
            if (name.isEmpty()) continue
            val entries = obj.array("entries").mapNotNull {
                it?.toString()?.trim()?.takeIf(String::isNotEmpty)
            }
            out.add(
                IpListEntry(
                    id = id,
                    name = name,
                    entries = entries,
                    sourceUrl = obj.string("source_url").trim(),
                    updatedAtMs = obj.integer("updated_at_ms"),
                )
            )
        }
        return out
    }

    /** Resolves lines from [source], optionally merging entries from [lists] when [ResolverSource.ipListId] matches. */
    fun resolveLines(source: ResolverSource, lists: List<IpListEntry>): List<String> {
        val out = LinkedHashSet<String>()
        for (line in source.lines) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith('#')) out.add(trimmed)
        }
        if (source.ipListId >= 0) {
            val matched = lists.firstOrNull { it.id == source.ipListId }
            if (matched != null) {
                for (entry in matched.entries) {
                    val trimmed = entry.trim()
                    if (trimmed.isNotEmpty() && !trimmed.startsWith('#')) out.add(trimmed)
                }
            }
        }
        return ArrayList(out)
    }
}
