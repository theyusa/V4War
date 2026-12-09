package io.nekohasekai.sagernet.tools.gps

import android.content.Context
import org.json.JSONArray
import java.util.Locale

/**
 * Lightweight offline quick index of world capitals and major cities loaded from `assets/gps/cities_min.json`.
 */
object CityQuickIndex {

    @Volatile
    private var cachedEntries: List<CityIndexEntry>? = null

    fun load(context: Context): List<CityIndexEntry> {
        cachedEntries?.let { return it }
        return synchronized(this) {
            cachedEntries?.let { return it }
            val parsed = runCatching {
                context.assets.open("gps/cities_min.json").bufferedReader().use { it.readText() }
            }.mapCatching { parseJson(it) }.getOrDefault(emptyList())
            cachedEntries = parsed
            parsed
        }
    }

    internal fun parseJson(raw: String): List<CityIndexEntry> {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val lat = obj.optDouble("lat", Double.NaN)
                val lon = obj.optDouble("lon", Double.NaN)
                if (!GeoMath.isValidCoordinate(lat, lon)) continue
                add(
                    CityIndexEntry(
                        name = obj.optString("name"),
                        country = obj.optString("country"),
                        countryCode = obj.optString("code"),
                        latitude = lat,
                        longitude = lon,
                        isCapital = obj.optBoolean("capital", false),
                    ),
                )
            }
        }
    }

    fun search(context: Context, query: String, limit: Int = 25): List<GeoSearchResult> {
        val entries = load(context)
        val q = query.trim().lowercase(Locale.US)
        val matched = if (q.isEmpty()) {
            entries.filter { it.isCapital }.take(limit)
        } else {
            entries.asSequence()
                .mapNotNull { entry ->
                    val nameLower = entry.name.lowercase(Locale.US)
                    val countryLower = entry.country.lowercase(Locale.US)
                    val codeLower = entry.countryCode.lowercase(Locale.US)
                    val score = when {
                        nameLower == q || codeLower == q -> 100
                        nameLower.startsWith(q) -> 80
                        countryLower.startsWith(q) -> 60
                        nameLower.contains(q) -> 40
                        countryLower.contains(q) -> 20
                        else -> return@mapNotNull null
                    }
                    entry to score
                }
                .sortedWith(compareByDescending<Pair<CityIndexEntry, Int>> { it.second }.thenBy { it.first.name })
                .take(limit)
                .map { it.first }
                .toList()
        }
        return matched.map { entry ->
            GeoSearchResult(
                displayName = entry.name,
                subtitle = buildString {
                    append(entry.country)
                    if (entry.countryCode.isNotBlank()) append(" (${entry.countryCode})")
                    if (entry.isCapital) append(" · Capital")
                },
                latitude = entry.latitude,
                longitude = entry.longitude,
                isOffline = true,
            )
        }
    }

    fun findByCityOrCountry(context: Context, city: String, countryCode: String, country: String): CityIndexEntry? {
        val entries = load(context)
        val cNorm = city.trim().lowercase(Locale.US)
        val codeNorm = countryCode.trim().lowercase(Locale.US)
        val countryNorm = country.trim().lowercase(Locale.US)

        if (cNorm.isNotEmpty()) {
            entries.firstOrNull {
                it.name.lowercase(Locale.US) == cNorm &&
                    (codeNorm.isEmpty() || it.countryCode.lowercase(Locale.US) == codeNorm)
            }?.let { return it }

            entries.firstOrNull { it.name.lowercase(Locale.US).contains(cNorm) }?.let { return it }
        }
        if (codeNorm.isNotEmpty()) {
            entries.firstOrNull { it.countryCode.lowercase(Locale.US) == codeNorm && it.isCapital }?.let { return it }
            entries.firstOrNull { it.countryCode.lowercase(Locale.US) == codeNorm }?.let { return it }
        }
        if (countryNorm.isNotEmpty()) {
            entries.firstOrNull { it.country.lowercase(Locale.US) == countryNorm && it.isCapital }?.let { return it }
            entries.firstOrNull { it.country.lowercase(Locale.US).contains(countryNorm) }?.let { return it }
        }
        return null
    }
}
