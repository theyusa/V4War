package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.utils.setHapticClickListener

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import io.nekohasekai.sagernet.utils.toolbox.IpLookupEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.R as M
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.profiles.SubscriptionInfoCard
import io.nekohasekai.sagernet.bg.test.TestSpec
import io.nekohasekai.sagernet.ui.test.TestFormat
import io.nekohasekai.sagernet.ui.test.TestFailure
import io.nekohasekai.sagernet.ui.test.TestUiState
import io.nekohasekai.sagernet.ui.test.TestSessionClient
import java.util.Locale

internal class AtlasDetails(val group: ProxyGroup, var servers: List<AtlasServer>, val world: AtlasWorld)

internal enum class AtlasSection(val key: String, val title: Int, val description: Int, val icon: Int) {
    GENERAL("groupName", R.string.atlas_general, R.string.atlas_identity, R.drawable.ic_baseline_tune_24),
    SUBSCRIPTION("groupSubscription", R.string.subscription, R.string.atlas_source, R.drawable.ic_baseline_link_24),
    PATH("groupFrontProxyId", R.string.atlas_path, R.string.atlas_desc1, R.drawable.ic_baseline_alt_route_24),
    REQUEST("groupAdvancedRequest", R.string.atlas_request, R.string.atlas_desc5, R.drawable.ic_device_developer_mode),
    UPDATE("groupAdvancedUpdate", R.string.atlas_updates, R.string.atlas_schedule, R.drawable.ic_baseline_refresh_24),
    AFTER("groupAdvancedAfterUpdate", R.string.atlas_after, R.string.atlas_desc3, R.drawable.ic_adblock_shield_24),
    FILTER("groupFilter", R.string.grp_filter, R.string.atlas_filters, R.drawable.ic_baseline_filter_list_24),
    ALL("atlasAll", R.string.atlas_all_settings, R.string.atlas_all_details, R.drawable.ic_baseline_layers_24);

    companion object {
        fun forGroup(subscription: Boolean) = if (subscription) entries.toList() else listOf(GENERAL, PATH)
    }
}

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
    private val summaries = mutableListOf<Pair<TextView, AtlasSection>>()
    private fun dp(n: Int) = (n * resources.displayMetrics.density + .5f).toInt()
    private fun str(id: Int) = context.getString(id)
    private fun shape(color: Int, radius: Int = 18) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
    }
    private fun View.action(block: () -> Unit) {
        isFocusable = true
        setHapticClickListener { block() }
        val radius = (background as? GradientDrawable)?.cornerRadius ?: dp(18).toFloat()
        foreground = io.nekohasekai.sagernet.ktx.shapeRipple(ColorUtils.setAlphaComponent(primary, 45), radius)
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
    private fun code(s: AtlasServer) = AtlasCountry.code(s.country)
    private var countries = AtlasCountry.ordered(data.servers.map(::code))
    private var chosen = AtlasCountry.read(ctx, data.group.id)
    private fun countryName(c: String?) = AtlasCountry.name(context, c)
    private var grouped = prefs.getBoolean("grouped", true)
    private val expanded = mutableSetOf<String>()
    private val countryLimits = mutableMapOf<String, Int>()
    private val groupMode = box(false, 4)
    private val filterNotice = label("", 13, primary, true)
    private val body = box(pad = 14)
    private var quotaCard: View? = null
    private val settings = box()
    private val servers = box()
    private val results = box()
    private val search = EditText(ctx)
    private val map: AtlasMap = AtlasMap(ctx, data.world, countries) { selectCountry(it) }
    private val picker = label("", 14, primary, true)
    private val originLabel = label(str(R.string.atlas_device_origin), 12, muted)
    private val pause = icon(R.drawable.ic_baseline_pause_24, primary, 48)
    private val missing = label(str(R.string.atlas_missing), 13, muted)
    private val countryStats = label("", 12, muted)
    private val testButton = label(str(R.string.atlas_ip_test), 14, primary, true)
    private val testStatus = label("", 13, muted)
    private val tabs = box(false, 4)
    private val sortChip = label("", 12, ink, true)
    private val onlineChip = label("", 12, muted, true)
    private var serverSort = 0
    private var statusFilter = 0
    private val sortOptions = listOf(
        AtlasChoice(str(R.string.atlas_sort_latency), R.drawable.ic_baseline_speed_24),
        AtlasChoice(str(R.string.atlas_sort_name), R.drawable.baseline_wrap_text_24),
        AtlasChoice(str(R.string.atlas_sort_country), R.drawable.baseline_public_24),
    )
    private val statusOptions = listOf(
        AtlasChoice(str(R.string.atlas_all_states), R.drawable.ic_baseline_filter_list_24),
        AtlasChoice(str(R.string.atlas_online_only), R.drawable.ic_baseline_check_circle_24),
        AtlasChoice(str(R.string.atlas_failed), R.drawable.ic_navigation_close),
        AtlasChoice(str(R.string.atlas_untested), R.drawable.ic_baseline_help_outline_24),
    )
    private var limit = 40

    init {
        addView(body, LayoutParams(-1, -2))
        body.setPadding(dp(14), dp(8), dp(14), dp(108))
        val hero = box(pad = 12)
        hero.background = shape(ColorUtils.blendARGB(card, primary, .055f), 24)
        val top = box(false)
        top.put(icon(R.drawable.ic_action_dns, primary, 26))
        top.put(box().apply {
            put(label(str(R.string.atlas_map), 15, ink, true))
            put(originLabel, 2)
        }, 8, 1f)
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
        top.put(pause)
        hero.put(top)
        map.chosen = chosen.orEmpty()
        map.contentDescription = str(R.string.atlas_region)
        hero.put(map)
        hero.put(missing)
        val bottom = box(false)
        picker.minHeight = dp(48)
        picker.gravity = Gravity.CENTER_VERTICAL
        picker.setPaddingRelative(dp(12), dp(6), dp(10), dp(6))
        picker.compoundDrawablePadding = dp(7)
        picker.background = shape(ColorUtils.blendARGB(card, primary, .14f), 16).apply {
            setStroke(dp(1), ColorUtils.setAlphaComponent(primary, 125))
        }
        picker.action {
            context.countrySheet(data.servers.groupingBy(::code).eachCount(), chosen, ::selectCountry)
        }
        bottom.put(picker, weight = 1f)
        bottom.put(countryStats, 10)
        hero.put(bottom, 6)
        hero.put(testButton.apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            background = shape(ColorUtils.blendARGB(card, primary, .14f))
            action { chooseTest() }
        })
        testButton.layoutParams = (testButton.layoutParams as LinearLayout.LayoutParams).apply { topMargin = dp(8) }
        hero.put(testStatus.apply { gravity = Gravity.CENTER; isVisible = false }, 6)
        updateMapLabels()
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
                    val dayColor = if (days <= 3) ctx.getColorAttr(androidx.appcompat.R.attr.colorError) else muted
                    val expiry = SubscriptionInfoCard.expiryText(ctx, info.expire)
                    meterTop.put(label(expiry, 12, dayColor, true), 8)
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
            val usage = if (info.total > 0) ctx.getString(R.string.atlas_used,
                SubscriptionInfoCard.readableSize(info.used), SubscriptionInfoCard.readableSize(info.total)) else quota
            meter.put(label(usage, 13, muted), 6)
            quotaCard = meter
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
        search.hint = str(R.string.atlas_lookup)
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

        filterNotice.gravity = Gravity.CENTER
        filterNotice.minHeight = dp(48)
        filterNotice.background = shape(ColorUtils.blendARGB(card, primary, .10f))
        filterNotice.action { selectCountry(null) }
        servers.put(filterNotice, 8)
        groupMode.background = shape(card)
        listOf(R.string.atlas_grouped, R.string.atlas_flat).forEachIndexed { i, title ->
            groupMode.put(label(str(title), 14, ink, true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(42)
                action {
                    grouped = i == 0
                    prefs.edit().putBoolean("grouped", grouped).apply()
                    limit = 40
                    renderServers()
                }
            }, weight = 1f)
        }
        servers.put(groupMode, 8)

        val controlsRow = box(false)
        fun addControl(chip: TextView, choices: List<AtlasChoice>, sort: Boolean) {
            chip.gravity = Gravity.CENTER
            chip.minHeight = dp(48)
            chip.textSize = 13f
            chip.setPadding(dp(10), dp(6), dp(10), dp(6))
            chip.action {
                chip.atlasOverflow(choices, if (sort) serverSort else statusFilter, matchAnchor = true) { index ->
                    if (sort) serverSort = index else statusFilter = index
                    updateFilterChips()
                    limit = 40
                    renderServers()
                }
            }
            controlsRow.put(chip, if (sort) 0 else 8, 1f)
            chip.layoutParams.height = -1
        }
        addControl(sortChip, sortOptions, true)
        addControl(onlineChip, statusOptions, false)
        servers.put(controlsRow, 8)
        updateFilterChips()

        servers.put(results, 6)
        showTab(0)
    }

    private fun updatePicker() {
        fun glyph(id: Int) = context.getDrawable(id)?.mutate()?.apply {
            setTint(primary)
            setBounds(0, 0, dp(21), dp(21))
        }
        picker.text = countryName(chosen)
        picker.setCompoundDrawablesRelative(
            if (chosen.isNullOrEmpty()) glyph(R.drawable.baseline_public_24) else null,
            null, glyph(R.drawable.ic_baseline_expand_more_24), null
        )
    }

    private fun updateMapOrigin(code: String?) {
        val country = code?.takeIf { it in data.world.centers }
        map.updateOrigin(country)
        originLabel.text = if (country == null) str(R.string.atlas_device_origin) else map.contentDescription
    }

    suspend fun followOrigin() {
        updateMapOrigin(null)
        if (DataStore.killSwitch || !io.nekohasekai.sagernet.widget.ExitIp.isLookupEnabled()) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        callbackFlow {
            val listener = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { trySend(Unit) }
                override fun onLost(network: Network) { trySend(Unit) }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { trySend(Unit) }
            }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
            val registered = runCatching { cm.registerNetworkCallback(request, listener) }.isSuccess
            trySend(Unit)
            awaitClose { if (registered) runCatching { cm.unregisterNetworkCallback(listener) } }
        }.conflate().map {
            withContext(Dispatchers.IO) { runCatching { IpLookupEngine.findPhysicalNetwork(cm) }.getOrNull() }
        }.distinctUntilChanged().collectLatest { network ->
            updateMapOrigin(null)
            if (network != null) {
                val country = try {
                    IpLookupEngine.directCountry(network)
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                updateMapOrigin(AtlasCountry.code(country))
            }
        }
    }

    private fun updateMapLabels() {
        pause.isVisible = countries.any { it in data.world.centers }
        missing.isVisible = !pause.isVisible && data.servers.isNotEmpty()
        testButton.isVisible = data.servers.isNotEmpty()
        countryStats.text = context.getString(R.string.atlas_countries, countries.count { it.isNotEmpty() }, data.servers.size)
    }

    fun refreshServers(rows: List<AtlasServer>) {
        data.servers = rows
        countries = AtlasCountry.ordered(rows.map(::code))
        map.updateCountries(countries)
        map.chosen = chosen.orEmpty()
        updatePicker()
        (tabs.getChildAt(1) as TextView).text = context.getString(R.string.atlas_servers,
            if (chosen == null) rows.size else rows.count { code(it) == chosen })
        updateMapLabels()
        if (servers.isVisible) renderServers()
    }

    private fun TestUiState.forGroup() = groupId == data.group.id && kind == TestSpec.KIND_IP

    private fun chooseTest() {
        val current = TestSessionClient.state.value
        if (current.running) {
            if (current.forGroup() && !current.stopping) TestSessionClient.stop()
            return
        }
        val unknown = data.servers.filter { code(it).isEmpty() }.map { it.id }
        val choices = mutableListOf(AtlasChoice(str(R.string.atlas_test_all),
            R.drawable.baseline_public_24, count = data.servers.size))
        if (unknown.isNotEmpty() && unknown.size < data.servers.size) {
            choices.add(AtlasChoice(str(R.string.atlas_test_missing),
                R.drawable.ic_baseline_help_outline_24, count = unknown.size))
        }
        context.atlasSheet(str(R.string.atlas_ip_test), choices, note = str(R.string.atlas_test_note)) { index ->
            val started = if (index == 0) TestSessionClient.startProfiles(TestSpec.KIND_IP, data.servers.map { it.id }, data.group.id)
                else TestSessionClient.startProfiles(TestSpec.KIND_IP, unknown, data.group.id)
            if (!started) Toast.makeText(context, R.string.profiles_test_busy, Toast.LENGTH_SHORT).show()
        }
    }

    fun bindTest(state: TestUiState) {
        val ours = state.forGroup()
        testButton.isEnabled = !state.running || (ours && !state.stopping)
        testButton.alpha = if (testButton.isEnabled) 1f else .55f
        testButton.text = if (ours && state.running) {
            if (state.stopping) str(R.string.test_panel_stopping)
            else str(R.string.test_panel_stop) + " · ${state.done}/${state.total}"
        } else str(R.string.atlas_ip_test)
        testStatus.text = when {
            !ours -> if (state.running) str(R.string.test_panel_failure_busy) else ""
            state.preparing -> str(R.string.test_panel_preparing)
            state.running -> str(R.string.atlas_ip_test)
            state.cancelled -> str(R.string.test_panel_stage_cancelled)
            state.failure == TestFailure.EMPTY -> str(R.string.test_panel_failure_empty)
            state.failure == TestFailure.BUSY -> str(R.string.test_panel_failure_busy)
            state.failure == TestFailure.UNREACHABLE -> str(R.string.test_panel_failure_unreachable)
            state.failure == TestFailure.CORE_DIED -> str(R.string.test_panel_failure_core_died)
            else -> context.getString(R.string.atlas_test_result, state.ok, state.failed)
        }
        testStatus.isVisible = testStatus.text.isNotEmpty()
    }

    private fun updateFilterChips() {
        fun bind(chip: TextView, choice: AtlasChoice, active: Boolean) {
            chip.text = choice.name
            chip.setTextColor(if (active) primary else ink)
            chip.background = shape(if (active) ColorUtils.blendARGB(card, primary, .14f) else card, 16).apply {
                setStroke(dp(1), ColorUtils.setAlphaComponent(primary, if (active) 120 else 48))
            }
            fun glyph(id: Int) = context.getDrawable(id)?.mutate()?.apply {
                setTint(if (active) primary else muted)
                setBounds(0, 0, dp(18), dp(18))
            }
            chip.compoundDrawablePadding = dp(4)
            chip.setCompoundDrawablesRelative(glyph(choice.icon), null, glyph(R.drawable.ic_baseline_expand_more_24), null)
        }
        bind(sortChip, sortOptions[serverSort], serverSort != 0)
        bind(onlineChip, statusOptions[statusFilter], statusFilter != 0)
    }

    private fun selectCountry(value: String?) {
        chosen = value
        AtlasCountry.save(context, data.group.id, value)
        map.chosen = value.orEmpty()
        if (search.text.isNotEmpty()) search.text.clear()
        limit = 40
        showTab(1)
    }

    private fun showTab(index: Int) {
        updatePicker()
        settings.isVisible = index == 0
        servers.isVisible = index == 1
        repeat(2) { i ->
            val tab = tabs.getChildAt(i) as TextView
            tab.isSelected = index == i
            tab.background = if (tab.isSelected) shape(primary, 15) else null
            tab.setTextColor(if (tab.isSelected) context.getColorAttr(M.attr.colorOnPrimary) else muted)
        }
        if (index == 1) renderServers()
        else (tabs.getChildAt(1) as TextView).text = context.getString(R.string.atlas_servers,
            if (chosen == null) data.servers.size else data.servers.count { code(it) == chosen })
    }
    private fun renderServers() {
        results.removeAllViews()
        filterNotice.isVisible = chosen != null
        filterNotice.text = countryName(chosen) + " · " + str(R.string.atlas_country_reset) + "  ×"
        filterNotice.contentDescription = filterNotice.text.toString() + if (DataStore.showProfileCountries) ". " + str(R.string.atlas_linked) else ""
        groupMode.isVisible = chosen == null && countries.size > 1
        repeat(2) { i ->
            val tab = groupMode.getChildAt(i) as TextView
            tab.isSelected = grouped == (i == 0)
            tab.background = if (tab.isSelected) shape(ColorUtils.blendARGB(card, primary, .18f), 14) else null
            tab.setTextColor(if (tab.isSelected) primary else muted)
        }
        val q = search.text.toString().trim()
        val filtered = data.servers.filter {
            (chosen == null || code(it) == chosen) &&
                (when (statusFilter) {
                    1 -> it.latency > 0
                    2 -> it.latency < 0
                    3 -> it.latency == 0
                    else -> true
                }) &&
                (it.name.orEmpty().contains(q, true) || it.exitIp.orEmpty().contains(q, true) || it.type.contains(q, true) || countryName(code(it)).contains(q, true))
        }
        (tabs.getChildAt(1) as TextView).text = context.getString(R.string.atlas_servers, filtered.size)
        val list = when (serverSort) {
            1 -> filtered.sortedBy { (it.name ?: it.type).lowercase(Locale.getDefault()) }
            2 -> {
                val order = countries.withIndex().associate { it.value to it.index }
                filtered.sortedBy { order[code(it)] }
            }
            else -> filtered.sortedBy { if (it.latency > 0) it.latency else Int.MAX_VALUE }
        }
        if (list.isEmpty()) {
            val empty = if (chosen != null && q.isEmpty() && statusFilter == 0) R.string.atlas_no_country else R.string.atlas_empty
            results.put(label(str(empty), 14, muted), 12)
        }
        if (grouped && chosen == null && countries.size > 1) {
            val groups = list.groupBy(::code)
            for (c in countries) {
                val members = groups[c] ?: continue
                val open = c in expanded || groups.size == 1
                val head = box(false, 12)
                head.minimumHeight = dp(56)
                head.background = shape(if (open) ColorUtils.blendARGB(card, primary, .12f) else card, 16)
                head.put(label(countryName(c), 15, if (open) primary else ink, true), weight = 1f)
                head.put(label(members.size.toString(), 13, primary, true).apply {
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = shape(ColorUtils.blendARGB(card, primary, .15f), 14)
                })
                if (groups.size > 1) {
                    head.put(icon(R.drawable.ic_baseline_expand_more_24, muted, 24).apply {
                        rotation = if (open) 180f else 0f
                    }, 8)
                    head.action {
                        if (!expanded.add(c)) expanded.remove(c)
                        renderServers()
                    }
                }
                results.put(head, 8)
                if (open) {
                    results.put(label(str(R.string.atlas_only), 14, primary, true).apply {
                        minHeight = dp(48)
                        gravity = Gravity.CENTER
                        action {
                            selectCountry(c)
                            this@GroupAtlas.post { this@GroupAtlas.smoothScrollTo(0, tabs.top) }
                        }
                    })
                    val shown = countryLimits[c] ?: 15
                    members.take(shown).forEach { serverRow(it, true) }
                    if (members.size > shown) more { countryLimits[c] = shown + 30 }
                }
            }
        } else {
            list.take(limit).forEach { serverRow(it, false) }
            if (list.size > limit) more { limit += 40 }
        }
    }

    private fun more(increase: () -> Unit) {
        results.put(label(str(R.string.atlas_more), 14, primary, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            action { increase(); renderServers() }
        }, 6)
    }

    private fun serverRow(item: AtlasServer, inGroup: Boolean) {
        val row = box(false, 12)
        row.background = shape(card, 16).apply { setStroke(dp(1), ColorUtils.setAlphaComponent(primary, 24)) }
        val names = box()
        names.put(label(item.name?.takeIf { it.isNotBlank() } ?: item.type, 15, ink, true))
        names.put(label(if (inGroup) item.type else countryName(code(item)) + " · " + item.type, 12, muted), 3)
        item.exitIp?.takeIf { it.isNotBlank() }?.let { names.put(label(it, 12, muted), 3) }
        row.put(names, weight = 1f)
        val metrics = box()
        val latency = item.latency
        if (latency > 0) {
            metrics.put(signal("$latency ms", when {
                latency <= 60 -> 4
                latency <= 130 -> 3
                latency <= 250 -> 2
                else -> 1
            }))
        } else metrics.put(label(str(if (latency == 0) R.string.atlas_untested else R.string.atlas_failed),
            12, muted).apply { maxWidth = dp(100) })
        item.speed?.takeIf { it.isNotBlank() && it != ProxyEntity.SPEED_NA }?.let { speed ->
            val rate = speed.removeSuffix("Mbps").trim().replace(',', '.').toDoubleOrNull()
            if (rate == null) metrics.put(label(speed, 12, muted), 4)
            else metrics.put(signal(speed, when {
                rate >= 100 -> 4
                rate >= 40 -> 3
                rate >= 10 -> 2
                else -> 1
            }), 4)
        }
        row.put(metrics, 6)
        results.put(row, 6)
    }

    private fun signal(value: String, strength: Int): View {
        val color = when (strength) {
            1 -> context.getColorAttr(androidx.appcompat.R.attr.colorError)
            2 -> context.getColorAttr(M.attr.colorTertiary)
            else -> primary
        }
        val line = box(false)
        val bars = box(false).apply { gravity = Gravity.BOTTOM }
        repeat(4) { i ->
            val fill = if (i < strength) color else ColorUtils.setAlphaComponent(muted, 60)
            bars.addView(View(context).apply { background = shape(fill, 2) },
                LinearLayout.LayoutParams(dp(3), dp(5 + 3 * i)).apply { marginStart = dp(2) })
        }
        line.put(bars)
        line.put(label(value, 12, ink, true).apply { maxWidth = dp(88) }, 6)
        return line
    }

    private fun buildSettings() {
        settings.put(label(str(if (data.group.isSubscription) R.string.atlas_detail else R.string.grp_edit_group), 18, ink, true))
        val columns = if (resources.configuration.fontScale > 1.3f || resources.configuration.screenWidthDp < 340) 1 else 2
        AtlasSection.forGroup(data.group.isSubscription).chunked(columns).forEach { sections ->
            val row = box(false)
            sections.forEachIndexed { position, section ->
                val tile = box(pad = 13)
                tile.gravity = Gravity.TOP
                val accent = accents[section.ordinal % accents.size]
                tile.background = shape(ColorUtils.blendARGB(card, accent, .045f)).apply {
                    setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 42))
                }
                val head = box(false)
                head.put(icon(section.icon, accent, 38).apply {
                    background = shape(ColorUtils.blendARGB(card, accent, .14f), 13)
                })
                head.addView(Space(context), LinearLayout.LayoutParams(0, 1, 1f))
                head.put(icon(R.drawable.ic_chevron_right_24, muted, 24))
                tile.put(head)
                tile.put(label(str(section.title), 15, ink, true), 8)
                tile.put(label(str(section.description), 12, muted), 3)
                val value = label("", 12, accent, true)
                value.maxLines = 2
                value.ellipsize = android.text.TextUtils.TruncateAt.END
                summaries.add(value to section)
                tile.put(value, 7)
                tile.action { open(section.key) }
                row.put(tile, position * 10, 1f)
                tile.layoutParams.height = -1
            }
            settings.put(row, 10)
        }
        refreshSummaries()
    }

    fun refreshSummaries() {
        val store = DataStore.profileCacheStore
        fun enabled(key: String) = store.getBoolean(key, false)
        fun count(n: Int) = context.getString(R.string.atlas_enabled_count, n)
        quotaCard?.isVisible = store.getBoolean("groupSubShowInfoCard", true)
        summaries.forEach { (view, section) ->
            view.text = when (section) {
                AtlasSection.GENERAL -> DataStore.groupName.ifBlank { data.group.displayName() }
                AtlasSection.SUBSCRIPTION -> android.net.Uri.parse(DataStore.subscriptionLink).host ?: str(R.string.grp_url)
                AtlasSection.PATH -> summary("groupRouteId")
                AtlasSection.UPDATE -> if (enabled("groupSkipAutoUpdate")) str(R.string.atlas_manual)
                    else summary("groupSubUpdateInterval")
                AtlasSection.AFTER -> {
                    val clean = listOf("groupSubRemoveDuplicates", "groupSubRemoveInsecure", "groupSubRemoveInvalid", "groupSubResolveDomains")
                    val tests = listOf("groupSubUrlTest", "groupSubRemoveUnavailable", "groupSubSortByLatency")
                    count(clean.count(::enabled) + if (enabled("groupSubUrlTest")) tests.count(::enabled) else 0)
                }
                AtlasSection.FILTER -> {
                    val text = listOf("groupSubNameInclude", "groupSubNameExclude", "groupSubCountryFilter")
                    val types = if (store.getStringSet("groupSubTypeExclude").isNullOrEmpty()) 0 else 1
                    count(text.count { !store.getString(it).isNullOrBlank() } + types)
                }
                AtlasSection.REQUEST -> "TLS · " + summary("groupSubTlsVersion")
                AtlasSection.ALL -> str(R.string.grp_advanced)
            }
            view.isVisible = view.text.isNotBlank()
        }
    }
}
