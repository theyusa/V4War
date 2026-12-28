package io.nekohasekai.sagernet.ui.route

import android.content.pm.ApplicationInfo
import android.os.Build
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.route.*
import io.nekohasekai.sagernet.utils.PackageCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal fun RouteProfileActivity.pickPreset(profile: RouteProfile, catalog: RuleSetCatalog, add: (List<RouteRule>) -> Unit) {
    val ctx = this
    val mint = FlowExit.PROXY.color(ctx)
    val blue = FlowExit.DIRECT.color(ctx)
    val globe = R.drawable.baseline_public_24
    val apps = R.drawable.ic_baseline_grid_view_24
    val site = R.drawable.ic_file_cloud_queue
    fun show(title: Int, icon: Int, options: List<RoutePresets.Option>, empty: Int) {
        val destinations = listOf(OutboundIds.DIRECT, OutboundIds.PROXY, OutboundIds.BLOCK)
        var target = if (profile.default_outbound_id == OutboundIds.DIRECT) OutboundIds.PROXY else OutboundIds.DIRECT
        val controls = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(ctx)
        val note = TextView(ctx).apply {
            textSize = 12f
            setPadding(0, dp2px(6), 0, 0)
        }
        controls.addView(bar, -1, -2)
        controls.addView(note)
        val buttons = destinations.map { id ->
            TextView(ctx).apply {
                text = FlowExit.outbound(id).title(ctx)
                gravity = Gravity.CENTER
                minimumHeight = dp2px(46)
                textSize = 13f
                isFocusable = true
                bar.addView(this, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp2px(3), dp2px(4), dp2px(3), 0) })
            }
        }
        fun render() {
            buttons.forEachIndexed { i, b ->
                val color = FlowExit.outbound(destinations[i]).color(ctx)
                b.isSelected = destinations[i] == target
                b.setTextColor(color)
                b.background = roundedRouteSurface(color, 14,
                    ColorUtils.setAlphaComponent(color, if (b.isSelected) 48 else 10), if (b.isSelected) 180 else 0)
            }
            note.text = if (target == OutboundIds.DIRECT) getString(R.string.preset_direct)
                else getString(R.string.preset_other)
        }
        buttons.forEachIndexed { i, b -> b.setOnClickListener { target = destinations[i]; render() } }
        render()
        val rows = options.map { item ->
            RouteChoice(item.title, item.detail, icon, if (icon == apps) blue else mint, badgeText = item.badgeText) {
                add(RoutePresets.drafts(item, target))
            }
        }
        routeChoices(getString(title), rows, if (rows.isEmpty()) empty else R.string.preset_none,
            searchable = rows.size > 6, controls = controls, hintRes = R.string.preset_find)
    }
    fun sets(country: Boolean) {
        val locale = resources.configuration.locales[0]
        lifecycleScope.launch {
            val options = withContext(Dispatchers.Default) { RoutePresets.sets(catalog, country, locale) }
            show(if (country) R.string.preset_countries else R.string.preset_sites,
                if (country) globe else site, options, R.string.preset_missing)
        }
    }
    routeChoices(getString(R.string.preset_title), listOf(
        RouteChoice(getString(R.string.preset_countries), getString(R.string.preset_country_note), globe, mint) { sets(true) },
        RouteChoice(getString(R.string.preset_apps), getString(R.string.preset_apps_note), apps, blue) {
            lifecycleScope.launch {
                val options = withContext(Dispatchers.IO) { installedPresets() }
                show(R.string.preset_apps, apps, options, R.string.preset_no_apps)
            }
        },
        RouteChoice(getString(R.string.preset_sites), getString(R.string.preset_sites_note), site, FlowExit.OTHER.color(ctx)) { sets(false) },
        RouteChoice(getString(R.string.preset_lan), getString(R.string.preset_lan_note), FlowExit.DIRECT.icon, blue) {
            val option = RoutePresets.Option(getString(R.string.preset_lan), getString(R.string.preset_lan_note),
                RouteRule().apply { ip_is_private = true })
            show(R.string.preset_lan, FlowExit.DIRECT.icon, listOf(option), R.string.preset_none)
        }
    ), R.string.preset_none)
}

private fun RouteProfileActivity.installedPresets(): List<RoutePresets.Option> {
    val snapshot = PackageCache.snapshot()
    val installed = snapshot.installedApps.values.filter {
        it.enabled && it.packageName != packageName && it.packageName in snapshot.installedPackages
    }
    val names = installed.associate { it.packageName to snapshot.loadLabel(it.packageName) }
    val groups = mutableListOf<RoutePresets.Option>()
    if (Build.VERSION.SDK_INT >= 26) {
        for ((category, label) in listOf(ApplicationInfo.CATEGORY_GAME to R.string.preset_games,
            ApplicationInfo.CATEGORY_VIDEO to R.string.preset_video, ApplicationInfo.CATEGORY_SOCIAL to R.string.preset_social,
            ApplicationInfo.CATEGORY_AUDIO to R.string.preset_music)) {
            val packages = installed.filter { it.category == category }.map { it.packageName }.sortedBy { names[it] }
            if (packages.size < 2) continue
            val title = getString(label) + " (" + packages.size + ")"
            groups.add(RoutePresets.app(title, packages).copy(detail = packages.joinToString(", ") { names.getValue(it) }))
        }
    }
    return groups + names.map { (pkg, name) -> RoutePresets.app(name, listOf(pkg)) }
        .sortedBy { it.title.lowercase(Locale.ROOT) }
}
