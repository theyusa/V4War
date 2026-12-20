package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.ktx.showExpressive
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.databinding.ItemToolsRowBinding
import io.nekohasekai.sagernet.databinding.LayoutNetworkBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.Theme
import java.util.Locale

class NetworkFragment : Fragment(R.layout.layout_network) {

    private enum class ToolCategory {
        SHARING,
        DIAGNOSTICS,
        LOOKUP,
        NETWORK_SYSTEM,
    }

    private data class ToolRowSpec(
        val row: ItemToolsRowBinding,
        val category: ToolCategory,
        val iconRes: Int,
        val titleRes: Int,
        val summaryRes: Int,
        val helpRes: Int,
        val destinationClassName: String,
    )

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val ctx = requireContext()
        val isNight = Theme.usingNightMode(ctx)
        val isAmoled = Theme.isBlackTheme(ctx)
        val screenBg = if (io.nekohasekai.sagernet.database.DataStore.liveBackground != 0) Color.TRANSPARENT
        else if (isAmoled) Color.BLACK
        else ctx.getColorAttr(android.R.attr.colorBackground)
        view.setBackgroundColor(screenBg)

        val binding = LayoutNetworkBinding.bind(view)
        binding.root.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                val dy = scrollY - oldScrollY
                if (dy != 0) (activity as? MainActivity)?.driveBottomBar(dy)
            },
        )
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(bottom = bars.bottom + dp2px(104))
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        val onSurfaceVariant = resolveAttrColor(
            ctx,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            android.R.attr.textColorSecondary,
        )
        val outlineVariant = resolveAttrColor(
            ctx,
            com.google.android.material.R.attr.colorOutlineVariant,
            android.R.attr.textColorSecondary,
        )
        val dividerColor = ColorUtils.setAlphaComponent(outlineVariant, 89) // ~35% alpha
        val chevronTint = ColorUtils.setAlphaComponent(onSurfaceVariant, 128) // 50% alpha
        val containerSurface = resolveGroupContainerColor(ctx)
        val isBorderTheme = Theme.isAnyAmoled(ctx) || Theme.isMonochromeBlack(ctx)
        val strokeColor = if (isBorderTheme) Theme.resolveCardStrokeColor(ctx, selected = false) else Color.TRANSPARENT
        val strokeWidth = if (isBorderTheme) Theme.resolveCardStrokeWidthPx(ctx, selected = false).toInt().coerceAtLeast(1) else 0

        listOf(
            binding.headerSharing,
            binding.headerDiagnostics,
            binding.headerLookup,
            binding.headerNetworkSystem,
        ).forEach { header ->
            header.setTextColor(onSurfaceVariant)
        }

        listOf(
            binding.groupSharingCard,
            binding.groupDiagnosticsCard,
            binding.groupLookupCard,
            binding.groupNetworkSystemCard,
        ).forEach { card: MaterialCardView ->
            card.radius = dp2px(20).toFloat()
            card.cardElevation = 0f
            card.setCardBackgroundColor(containerSurface)
            card.strokeColor = strokeColor
            card.strokeWidth = strokeWidth
        }

        listOf(
            binding.dividerSharing1,
            binding.dividerDiagnostics1,
            binding.dividerDiagnostics2,
            binding.dividerDiagnostics3,
            binding.dividerDiagnostics4,
            binding.dividerDiagnostics5,
            binding.dividerDiagnostics6,
            binding.dividerDiagnostics7,
            binding.dividerDiagnostics8,
            binding.dividerDiagnostics9,
            binding.dividerDiagnostics10,
            binding.dividerLookup1,
            binding.dividerNetworkSystem1,
            binding.dividerNetworkSystem2,
        ).forEach { divider ->
            divider.setBackgroundColor(dividerColor)
        }

        val categoryColors = ToolCategory.entries.associateWith { category ->
            resolveCategoryBadgeColors(ctx, category, isNight)
        }

        val specs = listOf(
            // Sharing & Monitoring
            ToolRowSpec(
                binding.rowLanSharing,
                ToolCategory.SHARING,
                R.drawable.ic_hardware_router,
                R.string.lan_sharing,
                R.string.tools_row_lan_sharing_summary,
                R.string.help_lan_sharing,
                LanSharingActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowTrafficUsage,
                ToolCategory.SHARING,
                R.drawable.ic_baseline_multiline_chart_24,
                R.string.tools_traffic_usage,
                R.string.tools_row_traffic_usage_summary,
                R.string.help_traffic_usage,
                TrafficUsageActivity::class.java.name,
            ),
            // Diagnostics & Testing
            ToolRowSpec(
                binding.rowDnsLeak,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_action_dns,
                R.string.tools_dns_leak,
                R.string.tools_row_dns_leak_summary,
                R.string.help_dns_leak,
                DnsLeakActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowNatDiscovery,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_baseline_nat_24,
                R.string.stun_test,
                R.string.tools_row_nat_discovery_summary,
                R.string.help_nat_discovery,
                StunActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowLocalPing,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_test_latency_24,
                R.string.tools_local_ping,
                R.string.tools_row_local_ping_summary,
                R.string.help_local_ping,
                LocalPingActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowConnectivityTest,
                ToolCategory.DIAGNOSTICS,
                R.drawable.baseline_public_24,
                R.string.tools_connectivity_test,
                R.string.tools_row_connectivity_test_summary,
                R.string.help_connectivity_test,
                ConnectivityTestActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowTraceroute,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_baseline_alt_route_24,
                R.string.tools_traceroute,
                R.string.tools_row_traceroute_summary,
                R.string.help_traceroute,
                TracerouteActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowIperf3,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_baseline_multiline_chart_24,
                R.string.tools_iperf3,
                R.string.tools_row_iperf3_summary,
                R.string.help_iperf3,
                IperfActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowDnsBenchmark,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_action_dns,
                R.string.tools_dns_benchmark,
                R.string.tools_row_dns_benchmark_summary,
                R.string.help_dns_benchmark,
                DnsBenchmarkActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowSniZeroRating,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_baseline_security_24,
                R.string.tools_sni_scanner,
                R.string.tools_row_sni_scanner_summary,
                R.string.help_sni_scanner,
                SniZeroRatingActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowPortScanner,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_baseline_speed_24,
                R.string.tools_port_scanner,
                R.string.tools_row_port_scanner_summary,
                R.string.help_port_scanner,
                PortScannerActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowResolverScanner,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_action_dns,
                R.string.tools_resolver_scanner,
                R.string.tools_row_resolver_scanner_summary,
                R.string.help_resolver_scanner,
                ResolverScannerActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowWarpFinder,
                ToolCategory.DIAGNOSTICS,
                R.drawable.ic_baseline_speed_24,
                R.string.tools_warp_finder,
                R.string.tools_row_warp_finder_summary,
                R.string.help_warp_finder,
                WarpEndpointFinderActivity::class.java.name,
            ),
            // Lookup
            ToolRowSpec(
                binding.rowIpLookup,
                ToolCategory.LOOKUP,
                R.drawable.ic_test_ip_24,
                R.string.tools_ip_lookup,
                R.string.tools_row_ip_lookup_summary,
                R.string.help_ip_lookup,
                IpLookupActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowDnsLookup,
                ToolCategory.LOOKUP,
                R.drawable.ic_baseline_manage_search_24,
                R.string.tools_dns_lookup,
                R.string.tools_row_dns_lookup_summary,
                R.string.help_dns_lookup,
                DnsLookupActivity::class.java.name,
            ),
            // Network & System
            ToolRowSpec(
                binding.rowCellularNetwork,
                ToolCategory.NETWORK_SYSTEM,
                R.drawable.ic_device_data_usage,
                R.string.cellular_network_title,
                R.string.tools_row_cellular_network_summary,
                R.string.help_cellular_network,
                CellularNetworkActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowNetworkInterfaces,
                ToolCategory.NETWORK_SYSTEM,
                R.drawable.ic_baseline_layers_24,
                R.string.network_interfaces_title,
                R.string.tools_row_network_interfaces_summary,
                R.string.help_network_interfaces,
                NetworkInterfacesActivity::class.java.name,
            ),
            ToolRowSpec(
                binding.rowGpsLocator,
                ToolCategory.NETWORK_SYSTEM,
                R.drawable.ic_baseline_location_on_24,
                R.string.tools_gps_locator,
                R.string.tools_row_gps_locator_summary,
                R.string.help_gps_locator,
                "io.nekohasekai.sagernet.ui.gps.GpsLocatorActivity",
            ),
        )

        val locale = Locale.getDefault()
        for (spec in specs) {
            val (badgeBg, badgeIconTint) = categoryColors.getValue(spec.category)
            spec.row.toolTitle.text = formatTitleCase(getString(spec.titleRes), locale)
            spec.row.toolSummary.text = getString(spec.summaryRes)
            spec.row.toolSummary.setTextColor(onSurfaceVariant)

            ResourcesCompat.getDrawable(ctx.resources, spec.iconRes, null)?.let { raw ->
                spec.row.toolIcon.setImageDrawable(
                    createRoundedIconBadge(ctx, raw, badgeBg, badgeIconTint),
                )
            }
            spec.row.toolChevron.drawable?.mutate()?.let { d ->
                DrawableCompat.setTint(d, chevronTint)
                spec.row.toolChevron.setImageDrawable(d)
            }
            spec.row.toolInfo.contentDescription = getString(R.string.tool_about, getString(spec.titleRes))
            spec.row.toolInfo.setOnClickListener {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                    .setTitle(spec.titleRes)
                    .setMessage(spec.helpRes)
                    .setPositiveButton(android.R.string.ok, null)
                    .showExpressive()
            }
            spec.row.root.setOnClickListener {
                val clickCtx = context ?: return@setOnClickListener
                startActivity(Intent().setClassName(clickCtx, spec.destinationClassName))
            }
        }
    }

    private fun resolveGroupContainerColor(ctx: Context): Int {
        if (Theme.isMonochromeBlack(ctx) || Theme.isPureAmoled(ctx)) {
            return Theme.resolveCardBackground(ctx)
        }
        val scLow = ctx.getColorAttr(com.google.android.material.R.attr.colorSurfaceContainerLow)
        if (scLow != 0) return scLow
        val sc = ctx.getColorAttr(com.google.android.material.R.attr.colorSurfaceContainer)
        if (sc != 0) return sc
        return Theme.resolveCardBackground(ctx)
    }

    private fun resolveAttrColor(ctx: Context, primaryAttr: Int, fallbackAttr: Int): Int {
        val c = ctx.getColorAttr(primaryAttr)
        return if (c != 0) c else ctx.getColorAttr(fallbackAttr)
    }

    private fun resolveCategoryBadgeColors(
        ctx: Context,
        category: ToolCategory,
        isNight: Boolean,
    ): Pair<Int, Int> {
        if (Theme.isMonochromeBlack(ctx)) {
            return Color.parseColor("#1EFFFFFF") to Color.WHITE
        }
        val bgAlpha = if (isNight) 42 else 28
        return when (category) {
            ToolCategory.SHARING -> {
                val primary = ExpressiveSettingsHelper.resolveAccentColor(ctx)
                val container = ctx.getColorAttr(com.google.android.material.R.attr.colorPrimaryContainer)
                val onContainer = ctx.getColorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer)
                if (container != 0 && onContainer != 0 && Theme.isMaterialTheme(Theme.activeThemeId())) {
                    container to onContainer
                } else {
                    ColorUtils.setAlphaComponent(primary, bgAlpha) to primary
                }
            }

            ToolCategory.DIAGNOSTICS -> {
                val teal = if (isNight) 0xFF2DD4BF.toInt() else 0xFF0D9488.toInt()
                val container = ctx.getColorAttr(com.google.android.material.R.attr.colorTertiaryContainer)
                val onContainer = ctx.getColorAttr(com.google.android.material.R.attr.colorOnTertiaryContainer)
                if (container != 0 && onContainer != 0 && Theme.isMaterialTheme(Theme.activeThemeId())) {
                    container to onContainer
                } else {
                    ColorUtils.setAlphaComponent(teal, bgAlpha) to teal
                }
            }

            ToolCategory.LOOKUP -> {
                val blue = if (isNight) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()
                val container = ctx.getColorAttr(com.google.android.material.R.attr.colorSecondaryContainer)
                val onContainer = ctx.getColorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer)
                if (container != 0 && onContainer != 0 && Theme.isMaterialTheme(Theme.activeThemeId())) {
                    container to onContainer
                } else {
                    ColorUtils.setAlphaComponent(blue, bgAlpha) to blue
                }
            }

            ToolCategory.NETWORK_SYSTEM -> {
                val amber = ExpressiveSettingsHelper.resolveSemanticColor(
                    ctx,
                    ExpressiveSettingsHelper.SemanticRole.WARNING,
                )
                ColorUtils.setAlphaComponent(amber, bgAlpha) to amber
            }
        }
    }

    private fun createRoundedIconBadge(
        ctx: Context,
        originalDrawable: Drawable,
        containerColor: Int,
        iconColor: Int,
    ): Drawable {
        val size = dp2px(40)
        val iconSize = dp2px(20)
        val inset = (size - iconSize) / 2

        val background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(12).toFloat()
            setColor(containerColor)
            setSize(size, size)
        }
        val rawIcon = ExpressiveSettingsHelper.unwrapOriginalIcon(originalDrawable)
        val iconCopy = (rawIcon.constantState?.newDrawable(ctx.resources) ?: rawIcon).mutate()
        iconCopy.clearColorFilter()
        DrawableCompat.setTint(iconCopy, iconColor)

        return LayerDrawable(arrayOf(background, iconCopy)).apply {
            setLayerInset(1, inset, inset, inset, inset)
            setBounds(0, 0, size, size)
        }
    }

    private fun formatTitleCase(text: String, locale: Locale): String {
        return text.split(" ").joinToString(" ") { word ->
            if (word.isEmpty() || word.all { !it.isLetter() || it.isUpperCase() }) {
                word
            } else {
                word.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
                }
            }
        }
    }
}
