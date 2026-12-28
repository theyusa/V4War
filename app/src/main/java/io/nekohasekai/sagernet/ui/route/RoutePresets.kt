package io.nekohasekai.sagernet.ui.route

import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.route.*
import java.util.Locale

/** UI drafts only. Nothing here saves profiles or changes the active route. */
internal object RoutePresets {
    data class Option(
        val title: String,
        val detail: String,
        val rule: RouteRule,
        val badgeText: String = "",
        val companionRules: List<Pair<String, RouteRule>> = emptyList(),
    )
    private val iso = Locale.getISOCountries().toSet()
    private val countries = Regex("geoip-([a-z]{2})", RegexOption.IGNORE_CASE)
    private val services = listOf("youtube", "telegram", "google", "netflix", "spotify",
        "instagram", "discord", "whatsapp", "openai", "github", "tiktok", "steam", "microsoft", "apple")
    /** Offline TLD suffixes bundled into regional country presets so local domains bypass even before remote .srs sets download. */
    private val REGIONAL_TLDS = mapOf(
        "IR" to listOf(".ir"),
        "CN" to listOf(".cn"),
        "RU" to listOf(".ru", ".xn--p1ai"),
        "TR" to listOf(".tr"),
    )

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
            val detailParts = ArrayList<String>()
            val rule = RouteRule().apply { rule_set.add(tag) }
            val companionRules = ArrayList<Pair<String, RouteRule>>()
            if (country) {
                val code = countries.matchEntire(tag)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
                    ?: return@mapNotNull null
                if (code !in iso) return@mapNotNull null
                title = Locale.Builder().setRegion(code).build().getDisplayCountry(locale)
                badgeText = ProxyEntity.countryFlag(code)
                detailParts.add(tag)
                val geositeTag = "geosite-${code.lowercase(Locale.ROOT)}"
                if (!catalog.urlOf(geositeTag).isNullOrBlank()) {
                    rule.rule_set.add(geositeTag)
                    detailParts.add(geositeTag)
                }
                REGIONAL_TLDS[code]?.let { tlds ->
                    // Separate rule so sing-box does NOT AND domain_suffix with rule_set.
                    val tldTitle = "$title (${tlds.joinToString(", ")})"
                    companionRules.add(tldTitle to RouteRule().apply { domain_suffix.addAll(tlds) })
                    detailParts.addAll(tlds)
                }
            } else {
                if (!tag.startsWith("geosite-") || tag.length <= 8) return@mapNotNull null
                title = tag.substring(8).replace('-', ' ').replaceFirstChar { it.uppercase() }
                badgeText = ""
                detailParts.add(tag)
            }
            Option(title, detailParts.joinToString(" · "), rule, badgeText = badgeText, companionRules = companionRules)
        }.sortedWith(compareBy<Option> {
            if (country) {
                val code = it.rule.rule_set.first().substringAfter('-').uppercase(Locale.ROOT)
                if (pinnedCountry.isNotEmpty() && code == pinnedCountry) 0 else 1
            } else services.indexOf(it.rule.rule_set.first().substringAfter('-')).let { i -> if (i < 0) services.size else i }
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

    /**
     * Expands an [Option] into one or more independent sing-box rules.
     * Companion rules (such as offline regional TLDs) are emitted BEFORE the rule-set rule
     * as separate rules so sing-box evaluates them as OR rather than AND.
     */
    fun drafts(option: Option, target: Long): List<RouteRule> {
        require(target in listOf(OutboundIds.PROXY, OutboundIds.DIRECT, OutboundIds.BLOCK))
        val out = ArrayList<RouteRule>(option.companionRules.size + 1)
        for ((companionTitle, companionRule) in option.companionRules) {
            out.add(companionRule.copy().apply {
                require(hasMatchConditions())
                name = companionTitle
                outbound_id = target
                action = if (target == OutboundIds.BLOCK) "reject" else "route"
            })
        }
        out.add(draft(option, target))
        return out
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
