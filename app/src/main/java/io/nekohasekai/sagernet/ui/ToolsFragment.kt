package io.nekohasekai.sagernet.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.backup.BackupEntry
import io.nekohasekai.sagernet.databinding.LayoutToolsBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.MorphCategoryShapeView

class ToolsFragment : ToolbarFragment(R.layout.layout_tools) {

    companion object {
        const val ARG_TAB = "initial_tab"
        const val TAB_NETWORK = 0
        const val TAB_BACKUP = 1

        private const val CAT_INDEX_SYSTEM = 5

        fun newInstance(tab: Int = TAB_NETWORK): ToolsFragment {
            return ToolsFragment().apply {
                arguments = Bundle().apply {
                    putInt(ARG_TAB, tab)
                }
            }
        }
    }

    private data class ToolItem(
        val iconRes: Int,
        val titleRes: Int,
        val summaryRes: Int,
        val helpRes: Int,
        val destinationClassName: String? = null,
        val isBackup: Boolean = false,
    )

    private data class CategorySpec(
        val key: String,
        val shortLabelRes: Int,
        val titleRes: Int,
        val iconRes: Int,
        val accentDark: Int,
        val accentLight: Int,
        val badgeBgDark: Int,
        val badgeFgDark: Int,
        val items: List<ToolItem>,
    )

    private data class ShapeTabViews(
        val root: LinearLayout,
        val shapeContainer: FrameLayout,
        val shape: MorphCategoryShapeView,
        val icon: ImageView,
        val label: TextView,
    )

    private val categories: List<CategorySpec> by lazy {
        listOf(
            CategorySpec(
                key = "test",
                shortLabelRes = R.string.tools_cat_short_test,
                titleRes = R.string.tools_cat_title_test,
                iconRes = R.drawable.ic_ui_ping,
                accentDark = Color.parseColor("#8FA6FF"),
                accentLight = Color.parseColor("#4F62C9"),
                badgeBgDark = Color.parseColor("#34436E"),
                badgeFgDark = Color.parseColor("#DBE3FF"),
                items = listOf(
                    ToolItem(R.drawable.ic_ui_ping, R.string.tools_local_ping, R.string.tools_row_local_ping_summary, R.string.help_local_ping, LocalPingActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_access, R.string.tools_connectivity_test, R.string.tools_row_connectivity_test_summary, R.string.help_connectivity_test, ConnectivityTestActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_iperf, R.string.tools_iperf3, R.string.tools_row_iperf3_summary, R.string.help_iperf3, IperfActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_trace, R.string.tools_traceroute, R.string.tools_row_traceroute_summary, R.string.help_traceroute, TracerouteActivity::class.java.name),
                ),
            ),
            CategorySpec(
                key = "dns",
                shortLabelRes = R.string.tools_cat_short_dns,
                titleRes = R.string.tools_cat_title_dns,
                iconRes = R.drawable.ic_action_dns,
                accentDark = Color.parseColor("#B79CFF"),
                accentLight = Color.parseColor("#7353C7"),
                badgeBgDark = Color.parseColor("#4A3A72"),
                badgeFgDark = Color.parseColor("#E8DDFF"),
                items = listOf(
                    ToolItem(R.drawable.ic_ui_dns_leak, R.string.tools_dns_leak, R.string.tools_row_dns_leak_summary, R.string.help_dns_leak, DnsLeakActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_dns_speed, R.string.tools_dns_benchmark, R.string.tools_row_dns_benchmark_summary, R.string.help_dns_benchmark, DnsBenchmarkActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_dns_lookup, R.string.tools_dns_lookup, R.string.tools_row_dns_lookup_summary, R.string.help_dns_lookup, DnsLookupActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_resolver, R.string.tools_resolver_scanner, R.string.tools_row_resolver_scanner_summary, R.string.help_resolver_scanner, ResolverScannerActivity::class.java.name),
                ),
            ),
            CategorySpec(
                key = "analiz",
                shortLabelRes = R.string.tools_cat_short_analysis,
                titleRes = R.string.tools_cat_title_analysis,
                iconRes = R.drawable.ic_ui_ports,
                accentDark = Color.parseColor("#3FD6E8"),
                accentLight = Color.parseColor("#0284A7"),
                badgeBgDark = Color.parseColor("#0A4A66"),
                badgeFgDark = Color.parseColor("#BFE9FF"),
                items = listOf(
                    ToolItem(R.drawable.ic_ui_ip, R.string.tools_ip_lookup, R.string.tools_row_ip_lookup_summary, R.string.help_ip_lookup, IpLookupActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_sni, R.string.tools_sni_scanner, R.string.tools_row_sni_scanner_summary, R.string.help_sni_scanner, SniZeroRatingActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_ports, R.string.tools_port_scanner, R.string.tools_row_port_scanner_summary, R.string.help_port_scanner, PortScannerActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_stun, R.string.stun_test, R.string.tools_row_nat_discovery_summary, R.string.help_nat_discovery, StunActivity::class.java.name),
                ),
            ),
            CategorySpec(
                key = "pay",
                shortLabelRes = R.string.tools_cat_short_share,
                titleRes = R.string.tools_cat_title_share,
                iconRes = R.drawable.ic_ui_lan,
                accentDark = Color.parseColor("#5FE0B0"),
                accentLight = Color.parseColor("#059669"),
                badgeBgDark = Color.parseColor("#1D4A40"),
                badgeFgDark = Color.parseColor("#B9F3DF"),
                items = listOf(
                    ToolItem(R.drawable.ic_ui_lan, R.string.lan_sharing, R.string.tools_row_lan_sharing_summary, R.string.help_lan_sharing, LanSharingActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_traffic, R.string.tools_traffic_usage, R.string.tools_row_traffic_usage_summary, R.string.help_traffic_usage, TrafficUsageActivity::class.java.name),
                ),
            ),
            CategorySpec(
                key = "opt",
                shortLabelRes = R.string.tools_cat_short_opt,
                titleRes = R.string.tools_cat_title_opt,
                iconRes = R.drawable.ic_mtu_bolt_24,
                accentDark = Color.parseColor("#FF8FB4"),
                accentLight = Color.parseColor("#D63C74"),
                badgeBgDark = Color.parseColor("#55243A"),
                badgeFgDark = Color.parseColor("#FFD3E2"),
                items = listOf(
                    ToolItem(R.drawable.ic_ui_warp, R.string.tools_warp_finder, R.string.tools_row_warp_finder_summary, R.string.help_warp_finder, WarpEndpointFinderActivity::class.java.name),
                    ToolItem(R.drawable.ic_mtu_ruler_24, R.string.tools_mtu_optimizer, R.string.tools_row_mtu_optimizer_summary, R.string.help_mtu_optimizer, MtuOptimizerActivity::class.java.name),
                ),
            ),
            CategorySpec(
                key = "sys",
                shortLabelRes = R.string.tools_cat_short_system,
                titleRes = R.string.tools_cat_title_system,
                iconRes = R.drawable.ic_ui_mobile,
                accentDark = Color.parseColor("#F5A524"),
                accentLight = Color.parseColor("#C27600"),
                badgeBgDark = Color.parseColor("#342D18"),
                badgeFgDark = Color.parseColor("#F5A524"),
                items = listOf(
                    ToolItem(R.drawable.ic_ui_mobile, R.string.cellular_network_title, R.string.tools_row_cellular_network_summary, R.string.help_cellular_network, CellularNetworkActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_interfaces, R.string.network_interfaces_title, R.string.tools_row_network_interfaces_summary, R.string.help_network_interfaces, NetworkInterfacesActivity::class.java.name),
                    ToolItem(R.drawable.ic_ui_location, R.string.tools_gps_locator, R.string.tools_row_gps_locator_summary, R.string.help_gps_locator, "io.nekohasekai.sagernet.ui.gps.GpsLocatorActivity"),
                    ToolItem(R.drawable.ic_ui_backup, R.string.tools_tab_backup, R.string.tools_row_backup_summary, R.string.help_backup, isBackup = true),
                ),
            ),
        )
    }

    private var toolsBinding: LayoutToolsBinding? = null
    private val shapeTabViews = mutableListOf<ShapeTabViews>()
    private var currentCategory = 0
    private var pendingBackup: Uri? = null
    private var pageCallback: ViewPager2.OnPageChangeCallback? = null
    private var searchOpen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            pendingBackup = BackupEntry.takePending()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val ctx = requireContext()
        val isAmoled = Theme.isBlackTheme(ctx)
        val screenBg = if (DataStore.liveBackground != 0) Color.TRANSPARENT
        else if (isAmoled) Color.BLACK
        else ctx.getColorAttr(android.R.attr.colorBackground)
        view.setBackgroundColor(screenBg)

        val appbar = view.findViewById<AppBarLayout>(R.id.appbar)
        appbar?.setBackgroundColor(screenBg)
        toolbar?.visibility = View.GONE
        val header = ExpressiveSettingsHelper.attachFloatingPillHeader(appbar, ctx)
        header?.update(
            context = ctx,
            title = getString(R.string.menu_tools),
            iconRes = R.drawable.ic_navigation_menu,
            contentDescription = getString(R.string.navigation_open_drawer),
        ) {
            (activity as? MainActivity)?.binding?.drawerLayout?.openDrawer(GravityCompat.START)
        }

        val binding = LayoutToolsBinding.bind(view)
        toolsBinding = binding

        header?.addActionButton(
            ctx,
            R.drawable.ic_toolbar_search,
            ctx.getString(androidx.appcompat.R.string.abc_search_hint),
        ) {
            toggleSearch(ctx, binding)
        }
        setupSearch(ctx, binding)

        if (pendingBackup == null) {
            pendingBackup = BackupEntry.takePending()
        }
        val openBackupNow = pendingBackup != null || arguments?.getInt(ARG_TAB, -1) == TAB_BACKUP
        currentCategory = if (openBackupNow) CAT_INDEX_SYSTEM else 0

        buildShapeTabs(ctx, binding)

        binding.toolsPager.adapter = CategoryPagerAdapter()
        binding.toolsPager.offscreenPageLimit = 2
        binding.toolsPager.setCurrentItem(currentCategory, false)

        updateCategoryUI(currentCategory, animate = false)

        val cb = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                if (position != currentCategory) {
                    currentCategory = position
                    updateCategoryUI(position, animate = true)
                    if (isResumed) {
                        HapticHelper.perform(ctx, binding.toolsShapeBar, HapticHelper.HapticKind.SELECTION)
                    }
                }
            }
        }
        pageCallback = cb
        binding.toolsPager.registerOnPageChangeCallback(cb)

        // Deep link from Settings / backup file intent -> jump to Sistem and open BackupActivity
        if (openBackupNow) {
            val uri = pendingBackup
            pendingBackup = null
            arguments?.remove(ARG_TAB)
            view.post {
                if (isAdded) {
                    startActivity(BackupActivity.createIntent(requireContext(), uri))
                }
            }
        }
    }

    override fun onDestroyView() {
        pageCallback?.let { toolsBinding?.toolsPager?.unregisterOnPageChangeCallback(it) }
        pageCallback = null
        toolsBinding?.toolsPager?.adapter = null
        shapeTabViews.clear()
        toolsBinding = null
        super.onDestroyView()
    }

    private fun setupSearch(ctx: Context, binding: LayoutToolsBinding) {
        val surface = Theme.resolveCardBackground(ctx)
        val stroke = Theme.resolveCardStrokeColor(ctx, selected = false)
        val secondary = ctx.getColorAttr(android.R.attr.textColorSecondary)

        binding.toolsSearchBox.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(99).toFloat()
            setColor(surface)
            setStroke(dp2px(1), stroke)
        }
        binding.toolsSearchIcon.drawable?.mutate()?.let { DrawableCompat.setTint(it, secondary) }
        binding.toolsSearchClear.drawable?.mutate()?.let { DrawableCompat.setTint(it, secondary) }
        binding.toolsSearchInput.hint = ctx.getString(androidx.appcompat.R.string.abc_search_hint)

        binding.toolsSearchClear.setOnClickListener {
            if (binding.toolsSearchInput.text.isNullOrEmpty()) {
                toggleSearch(ctx, binding, forceOpen = false)
            } else {
                binding.toolsSearchInput.text?.clear()
            }
        }
        binding.toolsSearchInput.doAfterTextChanged { editable ->
            val q = editable?.toString().orEmpty()
            renderSearchResults(ctx, binding, q)
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.toolsSearchScroll) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            v.updatePadding(bottom = bars.bottom + dp2px(104))
            insets
        }
    }

    private fun toggleSearch(ctx: Context, binding: LayoutToolsBinding, forceOpen: Boolean? = null) {
        searchOpen = forceOpen ?: !searchOpen
        binding.toolsSearchBox.isVisible = searchOpen
        val imm = ctx.getSystemService(InputMethodManager::class.java)
        if (searchOpen) {
            binding.toolsSearchInput.requestFocus()
            binding.toolsSearchInput.post {
                imm?.showSoftInput(binding.toolsSearchInput, InputMethodManager.SHOW_IMPLICIT)
            }
            renderSearchResults(ctx, binding, binding.toolsSearchInput.text?.toString().orEmpty())
        } else {
            binding.toolsSearchInput.text?.clear()
            binding.toolsSearchInput.clearFocus()
            imm?.hideSoftInputFromWindow(binding.toolsSearchInput.windowToken, 0)
            binding.toolsSearchScroll.isVisible = false
            binding.toolsShapeBar.isVisible = true
            binding.toolsCategoryHeader.isVisible = true
            binding.toolsPager.isVisible = true
        }
    }

    private fun renderSearchResults(ctx: Context, binding: LayoutToolsBinding, rawQuery: String) {
        val query = rawQuery.trim().lowercase(java.util.Locale.getDefault())
        if (!searchOpen || query.isEmpty()) {
            binding.toolsSearchScroll.isVisible = false
            binding.toolsShapeBar.isVisible = true
            binding.toolsCategoryHeader.isVisible = true
            binding.toolsPager.isVisible = true
            return
        }

        binding.toolsShapeBar.isVisible = false
        binding.toolsCategoryHeader.isVisible = false
        binding.toolsPager.isVisible = false
        binding.toolsSearchScroll.isVisible = true

        val matches = categories.flatMap { spec ->
            val catTitle = getString(spec.titleRes).lowercase(java.util.Locale.getDefault())
            spec.items.filter { item ->
                getString(item.titleRes).lowercase(java.util.Locale.getDefault()).contains(query) ||
                    getString(item.summaryRes).lowercase(java.util.Locale.getDefault()).contains(query) ||
                    catTitle.contains(query)
            }.map { spec to it }
        }

        val container = binding.toolsSearchResults
        container.removeAllViews()
        val isNight = Theme.usingNightMode(ctx)
        val surface = Theme.resolveCardBackground(ctx)
        val stroke = Theme.resolveCardStrokeColor(ctx, selected = false)
        val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = ctx.getColorAttr(android.R.attr.textColorSecondary)
        val dividerColor = ColorUtils.setAlphaComponent(textSecondary, if (isNight) 40 else 28)

        if (matches.isEmpty()) {
            container.addView(TextView(ctx).apply {
                text = "—"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(textSecondary)
                setPadding(0, dp2px(32), 0, dp2px(32))
            })
            return
        }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(26).toFloat()
                setColor(surface)
                setStroke(dp2px(1), stroke)
            }
            clipToOutline = true
        }
        val rippleColor = ColorUtils.setAlphaComponent(textPrimary, if (isNight) 28 else 20)

        matches.forEachIndexed { idx, (spec, item) ->
            if (idx > 0) {
                card.addView(View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp2px(1)).apply {
                        marginStart = dp2px(62)
                    }
                    setBackgroundColor(dividerColor)
                })
            }
            val badgeBg = if (isNight) spec.badgeBgDark else ColorUtils.setAlphaComponent(spec.accentLight, 34)
            val badgeFg = if (isNight) spec.badgeFgDark else spec.accentLight
            card.addView(buildToolRow(ctx, item, badgeBg, badgeFg, textPrimary, textSecondary, surface, rippleColor))
        }
        container.addView(card)
    }

    private fun buildToolRow(
        ctx: Context,
        item: ToolItem,
        badgeBg: Int,
        badgeFg: Int,
        textPrimary: Int,
        textSecondary: Int,
        surface: Int,
        rippleColor: Int,
    ): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp2px(12), dp2px(13), dp2px(12), dp2px(13))
            background = RippleDrawable(
                ColorStateList.valueOf(rippleColor),
                null,
                GradientDrawable().apply { setColor(Color.WHITE) },
            )
            setOnClickListener {
                HapticHelper.perform(ctx, it, HapticHelper.HapticKind.HEADER)
                if (item.isBackup) {
                    startActivity(BackupActivity.createIntent(ctx))
                } else if (item.destinationClassName != null) {
                    startActivity(Intent().setClassName(ctx, item.destinationClassName))
                }
            }

            addView(FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(38), dp2px(38)).apply {
                    marginEnd = dp2px(12)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(12).toFloat()
                    setColor(badgeBg)
                }
                addView(ImageView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dp2px(20), dp2px(20), Gravity.CENTER)
                    val d = ContextCompat.getDrawable(ctx, item.iconRes)?.mutate()
                    if (d != null) {
                        DrawableCompat.setTint(d, badgeFg)
                        setImageDrawable(d)
                    }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            })

            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(ctx).apply {
                    text = getString(item.titleRes)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(textPrimary)
                })
                addView(TextView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp2px(2) }
                    text = getString(item.summaryRes)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(textSecondary)
                    setLineSpacing(dp2px(2).toFloat(), 1.0f)
                })
            })

            addView(FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(34), dp2px(34)).apply {
                    marginStart = dp2px(6)
                }
                isClickable = true
                isFocusable = true
                contentDescription = getString(R.string.tool_about, getString(item.titleRes))
                background = RippleDrawable(
                    ColorStateList.valueOf(rippleColor),
                    null,
                    GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) },
                )
                addView(TextView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dp2px(19), dp2px(19), Gravity.CENTER)
                    text = "i"
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (ColorUtils.calculateLuminance(surface) > 0.5) Color.WHITE else Color.parseColor("#09161C"))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ColorUtils.setAlphaComponent(textSecondary, 210))
                    }
                })
                setOnClickListener {
                    HapticHelper.perform(ctx, it, HapticHelper.HapticKind.TAP)
                    showToolInfoSheet(ctx, item)
                }
            })

            addView(ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(17), dp2px(17)).apply {
                    marginStart = dp2px(4)
                }
                val d = ContextCompat.getDrawable(ctx, R.drawable.ic_chevron_right_24)?.mutate()
                if (d != null) {
                    DrawableCompat.setTint(d, ColorUtils.setAlphaComponent(textSecondary, 145))
                    setImageDrawable(d)
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
    }

    private fun buildShapeTabs(ctx: Context, binding: LayoutToolsBinding) {
        val bar = binding.toolsShapeBar
        bar.removeAllViews()
        shapeTabViews.clear()

        categories.forEachIndexed { index, spec ->
            val root = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(dp2px(2), dp2px(4), dp2px(2), dp2px(4))
                setOnClickListener {
                    HapticHelper.perform(ctx, it, HapticHelper.HapticKind.TAP)
                    binding.toolsPager.setCurrentItem(index, true)
                }
            }

            val shapeContainer = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp2px(50), dp2px(50))
            }

            val shapeView = MorphCategoryShapeView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
            }
            val iconView = ImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(dp2px(22), dp2px(22), Gravity.CENTER)
                val d = ContextCompat.getDrawable(ctx, spec.iconRes)?.mutate()
                if (d != null) setImageDrawable(d)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            shapeContainer.addView(shapeView)
            shapeContainer.addView(iconView)

            val labelView = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp2px(4)
                }
                text = getString(spec.shortLabelRes)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            root.addView(shapeContainer)
            root.addView(labelView)
            bar.addView(root)
            shapeTabViews.add(ShapeTabViews(root, shapeContainer, shapeView, iconView, labelView))
        }
    }

    private fun updateCategoryUI(selectedIndex: Int, animate: Boolean) {
        val ctx = context ?: return
        val binding = toolsBinding ?: return
        val isNight = Theme.usingNightMode(ctx)
        val inactiveBg = if (isNight) {
            ColorUtils.setAlphaComponent(Theme.resolveCardBackground(ctx), 255).let {
                if (Theme.isBlackTheme(ctx)) Color.parseColor("#11171D") else it
            }
        } else {
            ColorUtils.setAlphaComponent(ctx.getColorAttr(android.R.attr.textColorPrimary), 18)
        }
        val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = ctx.getColorAttr(android.R.attr.textColorSecondary)

        categories.forEachIndexed { i, spec ->
            val views = shapeTabViews.getOrNull(i) ?: return@forEachIndexed
            val selected = i == selectedIndex
            val accent = if (isNight) spec.accentDark else spec.accentLight

            views.shape.fillColor = if (selected) accent else inactiveBg
            views.shape.setMorphed(selected, animate = animate)

            val iconInk = if (selected) {
                if (ColorUtils.calculateLuminance(accent) > 0.35) Color.parseColor("#04101A") else Color.WHITE
            } else {
                accent
            }
            views.icon.drawable?.mutate()?.let { DrawableCompat.setTint(it, iconInk) }

            val targetLift = if (selected) -dp2px(3).toFloat() else 0f
            if (animate) {
                views.shapeContainer.animate().translationY(targetLift).setDuration(220L).start()
            } else {
                views.shapeContainer.translationY = targetLift
            }

            views.label.setTextColor(if (selected) textPrimary else textSecondary)
        }

        val spec = categories[selectedIndex]
        val titleText = getString(spec.titleRes)
        val countText = getString(R.string.tools_cat_count, spec.items.size)
        if (animate) {
            binding.toolsCategoryTitle.alpha = 0f
            binding.toolsCategoryTitle.translationY = dp2px(6).toFloat()
            binding.toolsCategoryTitle.text = titleText
            binding.toolsCategoryTitle.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(200L)
                .start()
        } else {
            binding.toolsCategoryTitle.text = titleText
        }
        binding.toolsCategoryCount.text = countText
    }

    private fun showToolInfoSheet(ctx: Context, item: ToolItem) {
        val dialog = BottomSheetDialog(ctx)
        val isNight = Theme.usingNightMode(ctx)
        val surface = Theme.resolveCardBackground(ctx)
        val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = ctx.getColorAttr(android.R.attr.textColorSecondary)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(20), dp2px(16), dp2px(20), dp2px(28))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    dp2px(26).toFloat(), dp2px(26).toFloat(),
                    dp2px(26).toFloat(), dp2px(26).toFloat(),
                    0f, 0f, 0f, 0f,
                )
                setColor(surface)
            }
        }

        val handle = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp2px(36), dp2px(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp2px(16)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(2).toFloat()
                setColor(ColorUtils.setAlphaComponent(textSecondary, if (isNight) 90 else 65))
            }
        }
        root.addView(handle)

        root.addView(TextView(ctx).apply {
            text = getString(item.titleRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(textPrimary)
        })

        root.addView(TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp2px(10)
            }
            text = getString(item.helpRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp2px(3).toFloat(), 1.0f)
            setTextColor(textSecondary)
        })

        dialog.setContentView(root)
        dialog.show()
    }

    private inner class CategoryPagerAdapter : RecyclerView.Adapter<CategoryPageHolder>() {
        override fun getItemCount(): Int = categories.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CategoryPageHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_tools_group_page, parent, false)
            return CategoryPageHolder(view)
        }

        override fun onBindViewHolder(holder: CategoryPageHolder, position: Int) {
            holder.bind(categories[position])
        }
    }

    private inner class CategoryPageHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val scroll: NestedScrollView = itemView.findViewById(R.id.page_scroll)
        private val groupCard: LinearLayout = itemView.findViewById(R.id.group_card)

        fun bind(spec: CategorySpec) {
            val ctx = itemView.context
            val isNight = Theme.usingNightMode(ctx)
            val surface = Theme.resolveCardBackground(ctx)
            val stroke = Theme.resolveCardStrokeColor(ctx, selected = false)
            val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
            val textSecondary = ctx.getColorAttr(android.R.attr.textColorSecondary)
            val dividerColor = ColorUtils.setAlphaComponent(textSecondary, if (isNight) 40 else 28)

            scroll.setOnScrollChangeListener(
                NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                    val dy = scrollY - oldScrollY
                    if (dy != 0) (activity as? MainActivity)?.driveBottomBar(dy)
                },
            )
            ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
                v.updatePadding(bottom = bars.bottom + dp2px(104))
                insets
            }
            ViewCompat.requestApplyInsets(scroll)

            groupCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(26).toFloat()
                setColor(surface)
                setStroke(dp2px(1), stroke)
            }
            groupCard.clipToOutline = true
            groupCard.removeAllViews()

            val badgeBg = if (isNight) spec.badgeBgDark else ColorUtils.setAlphaComponent(spec.accentLight, 34)
            val badgeFg = if (isNight) spec.badgeFgDark else spec.accentLight
            val rippleColor = ColorUtils.setAlphaComponent(textPrimary, if (isNight) 28 else 20)

            spec.items.forEachIndexed { idx, item ->
                if (idx > 0) {
                    groupCard.addView(View(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            dp2px(1),
                        ).apply {
                            marginStart = dp2px(62)
                        }
                        setBackgroundColor(dividerColor)
                    })
                }

                groupCard.addView(buildToolRow(ctx, item, badgeBg, badgeFg, textPrimary, textSecondary, surface, rippleColor))
            }
        }
    }
}
