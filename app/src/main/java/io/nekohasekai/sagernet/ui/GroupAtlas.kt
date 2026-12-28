package io.nekohasekai.sagernet.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.R as M
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.ui.profiles.SubscriptionInfoCard
import io.nekohasekai.sagernet.ui.test.TestFormat
import java.util.Locale

internal class AtlasDetails(val group: ProxyGroup, val servers: List<AtlasServer>, val world: AtlasWorld)

internal class GroupAtlas(
    ctx: Context, val data: AtlasDetails, private val open: (String) -> Unit,
    private val summary: (String) -> String
) : NestedScrollView(ctx) {
    private val primary = ctx.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
    private val muted = ctx.getColorAttr(M.attr.colorOnSurfaceVariant)
    private val ink = ctx.getColorAttr(M.attr.colorOnSurface)
    private val card = ctx.getColorAttr(M.attr.colorSurfaceContainer)
    private val accents = listOf(primary, ctx.getColorAttr(M.attr.colorTertiary), ctx.getColorAttr(M.attr.colorSecondary))
    private val prefs = ctx.getSharedPreferences("group_atlas", Context.MODE_PRIVATE)
    private val summaries = mutableListOf<Pair<TextView, String>>()
    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private fun str(id: Int) = context.getString(id)
    private fun shape(color: Int, radius: Int = 18) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
    }
    private fun View.action(block: () -> Unit) {
        isFocusable = true
        setOnClickListener { block() }
        foreground = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 45)), null, shape(-1))
    }
    private fun box(vertical: Boolean = true, pad: Int = 0) = LinearLayout(context).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }
    private fun LinearLayout.put(child: View, gap: Int = 0, weight: Float = 0f) {
        val row = orientation == LinearLayout.HORIZONTAL
        addView(child, LinearLayout.LayoutParams(if (!row) -1 else if (weight > 0) 0 else -2, -2, weight).apply {
            if (row) marginStart = dp(gap) else topMargin = dp(gap)
        })
    }
    private fun label(value: String, size: Int = 14, color: Int = ink, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
    private fun icon(id: Int, color: Int, size: Int) = ImageView(context).apply {
        setImageResource(id)
        setColorFilter(color)
        minimumHeight = dp(size)
        minimumWidth = dp(size)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
    }
    private fun code(s: AtlasServer) = s.country.orEmpty().uppercase(Locale.ROOT).takeIf {
        it.length == 2 && it.all { c -> c in 'A'..'Z' } && it != "ZZ"
    }.orEmpty()
    private val countries = data.servers.map(::code).distinct().sortedBy { TestFormat.countryName(it) }
    private var chosen: String? = countries.firstOrNull { it in data.world.centers }
    private fun countryName(c: String?) = when (c) {
        null -> str(R.string.atlas_every)
        "" -> str(R.string.atlas_unknown)
        else -> ProxyEntity.countryFlag(c) + "  " + TestFormat.countryName(c)
    }
    private val body = box(pad = 14)
    private val settings = box()
    private val servers = box()
    private val results = box()
    private val search = EditText(ctx)
    private val map: AtlasMap = AtlasMap(ctx, data.world, countries) { selectCountry(it) }
    private val picker = label("", 14, primary, true)
    private val tabs = box(false, 4)
    private val chipRow = box(false)
    private val sortChip = label("", 12, ink, true)
    private val onlineChip = label("", 12, muted, true)
    private val chipViews = mutableListOf<Pair<String?, TextView>>()
    private var serverSort = 0
    private var onlineOnly = false
    private var limit = 40

    init {
        addView(body, LayoutParams(-1, -2))
        body.setPadding(dp(14), dp(8), dp(14), dp(108))
        val hero = box(pad = 12)
        hero.background = shape(ColorUtils.blendARGB(card, primary, .055f), 24)
        val top = box(false)
        top.put(icon(R.drawable.ic_action_dns, primary, 26))
        top.put(label(str(R.string.atlas_map), 15, ink, true), 8, 1f)
        val pause = icon(R.drawable.ic_baseline_pause_24, primary, 48)
        pause.background = shape(ColorUtils.blendARGB(card, primary, .12f))
        fun motion(on: Boolean) {
            map.moving = on
            pause.setImageResource(if (on) R.drawable.ic_baseline_pause_24 else R.drawable.ic_baseline_play_arrow_24)
            pause.contentDescription = str(if (on) R.string.atlas_pause else R.string.atlas_play)
        }
        motion(prefs.getBoolean("motion", true))
        pause.action {
            motion(!map.moving)
            prefs.edit().putBoolean("motion", map.moving).apply()
        }
        pause.isVisible = chosen != null
        top.put(pause)
        hero.put(top)
        map.chosen = chosen.orEmpty()
        map.contentDescription = str(R.string.atlas_region)
        hero.put(map)
        if (chosen == null && data.servers.isNotEmpty()) hero.put(label(str(R.string.atlas_missing), 13, muted))
        val bottom = box(false)
        picker.minHeight = dp(48)
        picker.gravity = Gravity.CENTER_VERTICAL
        picker.action {
            val options = listOf(null) + countries
            MaterialAlertDialogBuilder(context).setTitle(R.string.cag_exit_country)
                .setItems(options.map(::countryName).toTypedArray()) { _, i -> selectCountry(options[i]) }
                .showExpressive()
        }
        bottom.put(picker, weight = 1f)
        bottom.put(label(context.getString(R.string.atlas_countries, countries.count { it.isNotEmpty() }, data.servers.size), 12, muted), 4)
        hero.put(bottom)
        body.put(hero)
        val info = data.group.subInfo
        val quota = SubscriptionInfoCard.summary(ctx, info)
        if (data.group.isSubscription && quota.isNotBlank()) {
            val meter = box(pad = 14)
            meter.background = shape(card)
            if (info.total > 0) {
                val meterTop = box(false)
                meterTop.put(label(ctx.getString(R.string.atlas_quota, SubscriptionInfoCard.readableSize(info.remaining)), 16, ink, true), weight = 1f)
                if (info.expire > 0) {
                    val days = ((info.expire - System.currentTimeMillis() / 1000) / 86400).toInt().coerceAtLeast(0)
                    val dayColor = if (days <= 3) 0xffffb454.toInt() else muted
                    meterTop.put(label(ctx.getString(R.string.atlas_days_left, days), 12, dayColor, true), 8)
                }
                meter.put(meterTop)
                meter.put(LinearProgressIndicator(ctx).apply {
                    max = 100
                    setProgressCompat(info.percentUsed.toInt().coerceIn(0, 100), false)
                    trackThickness = dp(6)
                    trackCornerRadius = dp(3)
                    setIndicatorColor(
                        if (info.isExpired() || info.percentUsed >= 90f) ctx.getColorAttr(androidx.appcompat.R.attr.colorError)
                        else primary,
                    )
                }, 8)
            }
            meter.put(label(quota, 13, muted), 6)
            body.put(meter, 10)
        }
        tabs.background = shape(card)
        listOf(str(R.string.settings), ctx.getString(R.string.atlas_servers, data.servers.size)).forEachIndexed { i, title ->
            tabs.put(label(title, 14, ink, true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                action { showTab(i) }
            }, weight = 1f)
        }
        body.put(tabs, 12)
        body.put(settings, 12)
        body.put(servers, 12)
        buildSettings()

        val searchBox = box(false).apply {
            background = shape(card, 16).apply { setStroke(dp(1), ColorUtils.setAlphaComponent(primary, 38)) }
            setPadding(dp(10), 0, dp(4), 0)
            minimumHeight = dp(48)
        }
        searchBox.put(icon(R.drawable.ic_baseline_manage_search_24, primary, 24))
        search.background = null
        search.hint = str(R.string.atlas_filter)
        search.textSize = 14f
        search.setTextColor(ink)
        search.setHintTextColor(muted)
        search.setSingleLine()
        searchBox.put(search, 8, 1f)
        val clearBtn = icon(R.drawable.ic_navigation_close, muted, 40).apply {
            isVisible = false
            contentDescription = str(android.R.string.cancel)
            action { search.text.clear() }
        }
        searchBox.put(clearBtn)
        search.doAfterTextChanged {
            clearBtn.isVisible = !it.isNullOrEmpty()
            limit = 40
            renderServers()
        }
        servers.put(searchBox)

        if (countries.isNotEmpty()) {
            val strip = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
            strip.addView(chipRow)
            (listOf(null) + countries).forEach { c ->
                val chip = label(countryName(c), 12, muted, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    minHeight = dp(34)
                    action {
                        chosen = if (c == chosen) null else c
                        map.chosen = chosen.orEmpty()
                        picker.text = countryName(chosen) + "  ▾"
                        limit = 40
                        updateChips()
                        renderServers()
                    }
                }
                chipViews.add(c to chip)
                chipRow.put(chip, if (chipViews.size == 1) 0 else 6)
            }
            servers.put(strip, 8)
        }

        val controlsRow = box(false)
        sortChip.apply {
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = shape(card, 14).apply { setStroke(dp(1), ColorUtils.setAlphaComponent(primary, 36)) }
            action {
                val labels = arrayOf(str(R.string.atlas_sort_latency), str(R.string.atlas_sort_name), str(R.string.atlas_sort_country))
                MaterialAlertDialogBuilder(context).setTitle(R.string.atlas_sort_servers)
                    .setSingleChoiceItems(labels, serverSort) { d, i ->
                        serverSort = i
                        updateFilterChips()
                        limit = 40
                        renderServers()
                        d.dismiss()
                    }.showExpressive()
            }
        }
        onlineChip.apply {
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            action {
                onlineOnly = !onlineOnly
                updateFilterChips()
                limit = 40
                renderServers()
            }
        }
        controlsRow.put(sortChip)
        controlsRow.put(onlineChip, 8)
        servers.put(controlsRow, 8)
        updateChips()
        updateFilterChips()

        servers.put(results, 6)
        showTab(0)
    }

    private fun updateChips() {
        val onPrimary = context.getColorAttr(M.attr.colorOnPrimary)
        chipViews.forEach { (c, view) ->
            val selected = c == chosen
            view.background = shape(if (selected) primary else card, 14).apply {
                if (!selected) setStroke(dp(1), ColorUtils.setAlphaComponent(primary, 28))
            }
            view.setTextColor(if (selected) onPrimary else muted)
        }
    }

    private fun updateFilterChips() {
        val sortLabel = when (serverSort) {
            1 -> str(R.string.atlas_sort_name)
            2 -> str(R.string.atlas_sort_country)
            else -> str(R.string.atlas_sort_latency)
        }
        sortChip.text = sortLabel + "  ▾"
        onlineChip.text = str(if (onlineOnly) R.string.atlas_online_only else R.string.atlas_all_states)
        onlineChip.background = shape(if (onlineOnly) ColorUtils.blendARGB(card, primary, .18f) else card, 14).apply {
            setStroke(dp(1), ColorUtils.setAlphaComponent(primary, if (onlineOnly) 120 else 28))
        }
        onlineChip.setTextColor(if (onlineOnly) primary else muted)
    }

    private fun selectCountry(value: String?) {
        chosen = value
        map.chosen = value.orEmpty()
        search.text.clear()
        limit = 40
        updateChips()
        showTab(1)
    }

    private fun showTab(index: Int) {
        picker.text = countryName(chosen) + "  ▾"
        settings.isVisible = index == 0
        servers.isVisible = index == 1
        repeat(2) { i ->
            val tab = tabs.getChildAt(i) as TextView
            tab.isSelected = index == i
            tab.background = if (tab.isSelected) shape(primary, 15) else null
            tab.setTextColor(if (tab.isSelected) context.getColorAttr(M.attr.colorOnPrimary) else muted)
        }
        if (index == 1) renderServers()
    }
    private fun renderServers() {
        results.removeAllViews()
        val q = search.text.toString().trim()
        val filtered = data.servers.filter {
            (chosen == null || code(it) == chosen) &&
                (!onlineOnly || it.latency > 0) &&
                (it.name.orEmpty().contains(q, true) || it.type.contains(q, true) || countryName(code(it)).contains(q, true))
        }
        val list = when (serverSort) {
            1 -> filtered.sortedBy { (it.name ?: it.type).lowercase(Locale.getDefault()) }
            2 -> filtered.sortedBy { TestFormat.countryName(code(it)).lowercase(Locale.getDefault()) }
            else -> filtered.sortedBy { if (it.latency > 0) it.latency else Int.MAX_VALUE }
        }
        if (list.isEmpty()) results.put(label(str(R.string.atlas_empty), 14, muted), 12)
        list.take(limit).forEach { item ->
            val row = box(false, 12)
            row.background = shape(card, 16).apply { setStroke(dp(1), ColorUtils.setAlphaComponent(primary, 24)) }
            val names = box()
            names.put(label(item.name?.takeIf { it.isNotBlank() } ?: item.type, 15, ink, true))
            names.put(label(countryName(code(item)) + " · " + item.type, 12, muted), 3)
            row.put(names, weight = 1f)
            val latencyColor = when {
                item.latency <= 0 -> muted
                item.latency < 100 -> primary
                item.latency <= 250 -> 0xffffb454.toInt()
                else -> 0xffff7b8a.toInt()
            }
            val speed = listOfNotNull(
                item.latency.takeIf { it > 0 }?.let { "$it ms" } ?: str(R.string.atlas_untested),
                item.speed,
            ).joinToString("\n")
            row.put(label(speed, 13, latencyColor, item.latency > 0).apply { gravity = Gravity.END }, 6)
            results.put(row, 7)
        }
        if (list.size > limit) results.put(label(str(R.string.atlas_more), 14, primary, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            action { limit += 40; renderServers() }
        }, 6)
    }

    private fun buildSettings() {
        settings.put(label(str(if (data.group.isSubscription) R.string.atlas_detail else R.string.grp_edit_group), 18, ink, true))
        val keys = listOf("groupName", "groupFrontProxyId", "groupAdvancedUpdate", "groupAdvancedAfterUpdate", "groupFilter", "groupAdvancedRequest")
        val titles = listOf(R.string.atlas_general, R.string.atlas_path, R.string.atlas_updates,
            R.string.atlas_after, R.string.grp_filter, R.string.atlas_request)
        val descriptions = listOf(R.string.atlas_desc0, R.string.atlas_desc1, R.string.atlas_desc2,
            R.string.atlas_desc3, R.string.atlas_desc4, R.string.atlas_desc5)
        val icons = listOf(R.drawable.ic_baseline_tune_24, R.drawable.ic_baseline_alt_route_24,
            R.drawable.ic_baseline_refresh_24, R.drawable.ic_adblock_shield_24,
            R.drawable.ic_baseline_filter_list_24, R.drawable.ic_device_developer_mode)
        val summaryKeys = listOf("groupName", "groupRouteId", "groupSubUpdateInterval",
            "groupSubUrlTest", "groupSubCountryFilter", "groupSubTlsVersion")
        val columns = if (resources.configuration.fontScale > 1.3f) 1 else 2
        keys.indices.take(if (data.group.isSubscription) 6 else 2).chunked(columns).forEach { indices ->
            val row = box(false)
            indices.forEachIndexed { position, i ->
                val tile = box(pad = 13)
                tile.gravity = Gravity.TOP
                val accent = accents[i % accents.size]
                tile.background = shape(ColorUtils.blendARGB(card, accent, .045f)).apply {
                    setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 42))
                }
                val head = box(false)
                head.put(icon(icons[i], accent, 38).apply {
                    background = shape(ColorUtils.blendARGB(card, accent, .14f), 13)
                })
                head.addView(Space(context), LinearLayout.LayoutParams(0, 1, 1f))
                head.put(icon(R.drawable.ic_chevron_right_24, muted, 24))
                tile.put(head)
                tile.put(label(str(titles[i]), 15, ink, true), 8)
                tile.put(label(str(descriptions[i]), 12, muted), 3)
                val value = label("", 12, accent, true)
                value.maxLines = 2
                value.ellipsize = android.text.TextUtils.TruncateAt.END
                summaries.add(value to summaryKeys[i])
                tile.put(value, 7)
                tile.action { open(keys[i]) }
                row.put(tile, position * 10, 1f)
                tile.layoutParams.height = -1
            }
            settings.put(row, 10)
        }
        refreshSummaries()
    }

    fun refreshSummaries() {
        summaries.forEach { (view, key) ->
            view.text = when (key) {
                "groupName" -> DataStore.groupName.ifBlank { data.group.displayName() }
                "groupSubUrlTest" -> {
                    val boolKeys = listOf(
                        "groupSubKeepWorking",
                        "groupSubRemoveDuplicates",
                        "groupSubRemoveInsecure",
                        "groupSubRemoveInvalid",
                        "groupSubUrlTest",
                        "groupSubRemoveUnavailable",
                        "groupSubSortByLatency",
                    )
                    val enabledCount = boolKeys.count { DataStore.profileCacheStore.getBoolean(it, false) }
                    context.getString(R.string.atlas_enabled_count, enabledCount)
                }
                else -> summary(key).substringBefore('\n')
            }
            view.isVisible = view.text.isNotBlank()
        }
    }
}
