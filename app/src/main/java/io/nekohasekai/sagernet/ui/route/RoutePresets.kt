package io.nekohasekai.sagernet.ui.route

import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.route.*
import java.util.Locale

/** UI drafts only. Nothing here saves profiles or changes the active route. */
internal object RoutePresets {
    data class Option(val title: String, val detail: String, val rule: RouteRule, val badgeText: String = "")
    private val iso = Locale.getISOCountries().toSet()
    private val countries = Regex("geoip-([a-z]{2})", RegexOption.IGNORE_CASE)
    private val services = listOf("youtube", "telegram", "google", "netflix", "spotify",
        "instagram", "discord", "whatsapp", "openai", "github", "tiktok", "steam", "microsoft", "apple")

    fun editable(p: RouteProfile) = !p.is_raw && !p.is_remote && p.source_gid < 0 && !p.prevent_modifications

    private fun primaryCountry(locale: Locale): String {
        val region = locale.country.uppercase(Locale.ROOT)
        if (region.isNotBlank()) return region
        return when (locale.language.lowercase(Locale.ROOT)) {
            "tr" -> "TR"
            "en" -> "US"
            "fa" -> "IR"
            "ru" -> "RU"
            "ja" -> "JP"
            "zh" -> "CN"
            "de" -> "DE"
            "fr" -> "FR"
            "es" -> "ES"
            "ko" -> "KR"
            "uk" -> "UA"
            "it" -> "IT"
            "pt" -> "BR"
            "pl" -> "PL"
            "nl" -> "NL"
            "id" -> "ID"
            "vi" -> "VN"
            "th" -> "TH"
            "ar" -> "SA"
            else -> ""
        }
    }

    fun sets(catalog: RuleSetCatalog, country: Boolean, locale: Locale): List<Option> {
        val collator = java.text.Collator.getInstance(locale)
        val pinnedCountry = if (country) primaryCountry(locale) else ""
        return catalog.names().mapNotNull { tag ->
            if (catalog.urlOf(tag).isNullOrBlank()) return@mapNotNull null
            val title: String
            val badgeText: String
            if (country) {
                val code = countries.matchEntire(tag)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
                    ?: return@mapNotNull null
                if (code !in iso) return@mapNotNull null
                title = Locale.Builder().setRegion(code).build().getDisplayCountry(locale)
                badgeText = ProxyEntity.countryFlag(code)
            } else {
                if (!tag.startsWith("geosite-") || tag.length <= 8) return@mapNotNull null
                title = tag.substring(8).replace('-', ' ').replaceFirstChar { it.uppercase() }
                badgeText = ""
            }
            Option(title, tag, RouteRule().apply { rule_set.add(tag) }, badgeText = badgeText)
        }.sortedWith(compareBy<Option> {
            if (country) {
                val code = it.detail.substringAfter('-').uppercase(Locale.ROOT)
                if (pinnedCountry.isNotEmpty() && code == pinnedCountry) 0 else 1
            } else services.indexOf(it.detail.substringAfter('-')).let { i -> if (i < 0) services.size else i }
        }.thenComparator { a, b -> collator.compare(a.title, b.title) })
    }

    fun app(title: String, packages: List<String>) = Option(title, packages.joinToString(", "),
        RouteRule().apply { package_name.addAll(packages.distinct().sorted()) })

    fun draft(option: Option, target: Long): RouteRule {
        require(target in listOf(OutboundIds.PROXY, OutboundIds.DIRECT, OutboundIds.BLOCK))
        return option.rule.copy().apply {
            require(hasMatchConditions())
            name = option.title
            outbound_id = target
            action = if (target == OutboundIds.BLOCK) "reject" else "route"
        }
    }

    // Compare the match independently of its label and destination, including disabled rules.
    private fun match(rule: RouteRule) = rule.nonDefaultAttributes()
        .filter { it == "invert" || RouteRule.isMatchAttribute(it) }
        .associateWith { key -> rule.currentValues(key).map { it.trim() }.toSet() }

    fun conflict(p: RouteProfile, candidate: RouteRule): RouteRule? {
        val key = match(candidate)
        return p.rules.firstOrNull {
            it.effectiveAction() in setOf("route", "reject", "bypass") && match(it) == key
        }
    }
}
