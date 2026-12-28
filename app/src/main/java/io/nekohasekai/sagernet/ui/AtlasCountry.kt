package io.nekohasekai.sagernet.ui

import android.content.Context
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.ui.test.TestFormat

/** A display preference only. Null selects everything, the empty string selects untested/unknown exits. */
internal object AtlasCountry {
    fun code(value: String?): String = value?.trim()?.uppercase()?.takeIf {
        it.length == 2 && it != "ZZ" && it.all { c -> c in 'A'..'Z' }
    }.orEmpty()

    fun name(ctx: Context, code: String?) = when (code) {
        null -> ctx.getString(R.string.atlas_every)
        "" -> ctx.getString(R.string.atlas_unknown)
        else -> ProxyEntity.countryFlag(code) + "  " + TestFormat.countryName(code)
    }

    fun ordered(codes: Collection<String>): List<String> {
        val collator = java.text.Collator.getInstance()
        val names = codes.distinct().associateWith { TestFormat.countryName(it) }
        return names.keys.sortedWith(compareBy<String> { it.isEmpty() }
            .thenComparator { a, b -> collator.compare(names.getValue(a), names.getValue(b)) })
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("group_atlas", Context.MODE_PRIVATE)
    fun read(ctx: Context, group: Long) = prefs(ctx).getString("country_$group", null)
    fun save(ctx: Context, group: Long, value: String?) {
        prefs(ctx).edit().putString("country_$group", value).apply()
    }
}
