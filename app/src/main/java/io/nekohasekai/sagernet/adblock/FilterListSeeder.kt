package io.nekohasekai.sagernet.adblock

import android.content.Context
import org.json.JSONObject
import java.util.Locale

object FilterListSeeder {

    const val ASSET_PATH = "adblock/default_filters.json"

    data class SeedConfig(
        val filters: List<FilterListEntity>,
        val whitelist: List<WhitelistDomainEntity>,
        val excludedCuratedDomains: List<String> = emptyList(),
    )

    fun parseSeedConfig(
        jsonText: String,
        languageCode: String = Locale.getDefault().language,
    ): SeedConfig {
        val root = JSONObject(jsonText)
        val filtersJson = root.optJSONArray("filters")
        val filters = buildList {
            if (filtersJson != null) {
                for (i in 0 until filtersJson.length()) {
                    val obj = filtersJson.getJSONObject(i)
                    val name = obj.getString("name").trim()
                    val url = obj.getString("url").trim()
                    val categoryStr = obj.optString("category", FilterCategory.CUSTOM.name).trim().uppercase()
                    val category = when (categoryStr) {
                        "TRACKERS" -> FilterCategory.PRIVACY
                        else -> runCatching { FilterCategory.valueOf(categoryStr) }
                            .getOrDefault(FilterCategory.CUSTOM)
                    }
                    val enabled = obj.optBoolean("enabled", false)
                    val ruleCount = obj.optInt("ruleCount", 0).coerceAtLeast(0)
                    val description = obj.optString("description", "").trim()
                    if (name.isNotEmpty() && url.isNotEmpty()) {
                        add(
                            FilterListEntity(
                                name = name,
                                url = url,
                                category = category,
                                enabled = enabled,
                                isBuiltIn = true,
                                ruleCount = ruleCount,
                                lastUpdated = 0L,
                                description = description,
                            ),
                        )
                    }
                }
            }
        }

        val whitelistJson = root.optJSONArray("curatedPassthroughWhitelist")
        val whitelist = mutableListOf<WhitelistDomainEntity>()
        val excludedCuratedDomains = mutableListOf<String>()
        if (whitelistJson != null) {
            for (i in 0 until whitelistJson.length()) {
                val item = whitelistJson.get(i)
                val domain: String
                val note: String
                val region: String
                if (item is JSONObject) {
                    domain = FilterParser.normalizeDomain(item.getString("domain")).orEmpty()
                    note = item.optString("note", "").trim()
                    region = item.optString("region", "").trim()
                } else {
                    domain = FilterParser.normalizeDomain(item.toString()).orEmpty()
                    note = ""
                    region = ""
                }
                if (domain.isNotEmpty()) {
                    val regionMatches = region.isEmpty() || region.equals(languageCode, ignoreCase = true)
                    if (regionMatches) {
                        whitelist.add(
                            WhitelistDomainEntity(
                                domain = domain,
                                isCuratedPassthrough = true,
                                enabled = true,
                                note = note,
                            ),
                        )
                    } else {
                        excludedCuratedDomains.add(domain)
                    }
                }
            }
        }

        return SeedConfig(
            filters = filters,
            whitelist = whitelist,
            excludedCuratedDomains = excludedCuratedDomains,
        )
    }

    fun seedIfNeeded(context: Context, db: AdBlockDatabase = AdBlockDatabase.getInstance(context)) {
        val jsonText = context.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val lang = context.resources.configuration.locales.get(0)?.language ?: Locale.getDefault().language
        val config = parseSeedConfig(jsonText, lang)
        FilterListUpdater.withRuleLock(context) {
            db.runInTransaction {
                db.filterListDao().insertAll(config.filters)
                if (config.excludedCuratedDomains.isNotEmpty()) {
                    db.whitelistDao().deleteCuratedByDomains(config.excludedCuratedDomains)
                }
                db.whitelistDao().insertIgnoreAll(config.whitelist)
            }
        }
    }
}
