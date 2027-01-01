package io.nekohasekai.sagernet.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.text.TextUtils
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.databinding.ActivityNetworkInterfacesBinding
import io.nekohasekai.sagernet.databinding.ItemNetworkInterfaceBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.HotspotKind
import io.nekohasekai.sagernet.utils.InterfaceKind
import io.nekohasekai.sagernet.utils.InterfaceRoute
import io.nekohasekai.sagernet.utils.NetworkInterfaceInfo
import io.nekohasekai.sagernet.utils.NetworkInterfacesRepository
import io.nekohasekai.sagernet.utils.NetworkInterfacesSnapshot
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NetworkInterfacesActivity : ThemedActivity() {

    private enum class DetailTab { ADDRESS, ROUTE, DNS }

    private enum class InterfaceFilter {
        ALL, VPN, WIFI, CELLULAR, ETHERNET, HOTSPOT, LOOPBACK, OTHER
    }

    private data class KindStyle(
        val filter: InterfaceFilter,
        val color: Int,
        val iconRes: Int,
        val labelRes: Int,
        val filterLabelRes: Int,
    )

    private lateinit var binding: ActivityNetworkInterfacesBinding
    private val repository by lazy {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        NetworkInterfacesRepository(cm)
    }

    private val activeAdapter = InterfacesAdapter()
    private val idleAdapter = InterfacesAdapter()

    private var refreshAction: ExpressiveSettingsHelper.FloatingPillAction? = null
    private var refreshSpinner: ObjectAnimator? = null
    private var livePulseAnimator: ObjectAnimator? = null
    private var skeletonPulseAnimator: ValueAnimator? = null
    private val skeletonBoneViews = mutableListOf<View>()

    private var refreshJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastSnapshot: NetworkInterfacesSnapshot? = null

    private var currentFilter: InterfaceFilter = InterfaceFilter.ALL
    private var expandedInterfaceName: String? = null
    private var hasInitializedExpansion: Boolean = false
    private var idleExpanded: Boolean = false
    private val selectedTabs = mutableMapOf<String, DetailTab>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNetworkInterfacesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val header = ExpressiveSettingsHelper.attachActivityFloatingHeader(
            this,
            binding.root,
            getString(R.string.network_interfaces_title),
        )
        header?.addActionButton(
            this,
            R.drawable.ic_baseline_info_24,
            getString(R.string.network_interfaces_info_cd),
        ) {
            showInfoSheet()
        }
        refreshAction = header?.addActionButton(
            this,
            R.drawable.ic_baseline_refresh_24,
            getString(R.string.network_interfaces_refresh),
        ) {
            refresh(showToastOnComplete = true)
        }

        setupStaticStyling()
        setupListeners()

        binding.recyclerInterfaces.apply {
            layoutManager = LinearLayoutManager(this@NetworkInterfacesActivity)
            adapter = activeAdapter
            itemAnimator = null
        }
        binding.recyclerIdleInterfaces.apply {
            layoutManager = LinearLayoutManager(this@NetworkInterfacesActivity)
            adapter = idleAdapter
            itemAnimator = null
        }
    }

    private fun setupStaticStyling() {
        binding.scrollNetworkInterfaces.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(binding.cardPartialWarning, cornerRadiusDp = 18f)

        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val isNight = Theme.usingNightMode(this)

        binding.swipeRefresh.apply {
            setColorSchemeColors(accent)
            setProgressBackgroundColorSchemeColor(
                MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurface),
            )
            setOnRefreshListener {
                HapticHelper.perform(context, this, HapticHelper.HapticKind.HEADER)
                isRefreshing = false
                refresh(showToastOnComplete = true)
            }
        }

        // Live pulsing dot
        val liveGreen = if (isNight) Color.parseColor("#34D399") else Color.parseColor("#10B981")
        binding.dotLive.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(liveGreen)
        }
        livePulseAnimator = ObjectAnimator.ofFloat(binding.dotLive, View.ALPHA, 1f, 0.35f).apply {
            duration = 950L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }

        // Idle toggle dashed button
        val textSecondary = getColorAttr(android.R.attr.textColorSecondary)
        val strokeColor = Theme.resolveCardStrokeColor(this, selected = false)
        val rippleColor = ColorUtils.setAlphaComponent(
            getColorAttr(android.R.attr.textColorPrimary),
            if (isNight) 32 else 22,
        )
        val idleShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(16).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(dp2px(1), strokeColor, dp2px(5).toFloat(), dp2px(4).toFloat())
        }
        val idleMask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(16).toFloat()
            setColor(Color.WHITE)
        }
        binding.btnIdleToggle.background = RippleDrawable(ColorStateList.valueOf(rippleColor), idleShape, idleMask)
        DrawableCompat.setTint(binding.iconIdleChevron.drawable.mutate(), textSecondary)

        // Bottom copy report pill button
        binding.btnCopyReport.apply {
            backgroundTintList = ColorStateList.valueOf(accent)
            val ink = if (ColorUtils.calculateLuminance(accent) > 0.45) Color.BLACK else Color.WHITE
            setTextColor(ink)
            iconTint = ColorStateList.valueOf(ink)
        }

        setupSkeleton()
    }

    private fun setupSkeleton() {
        val isNight = Theme.usingNightMode(this)
        val isAmoled = Theme.isBlackTheme(this)
        val cardSurface = Theme.resolveCardBackground(this)
        val strokeColor = Theme.resolveCardStrokeColor(this, selected = false)
        val boneColor = ColorUtils.setAlphaComponent(
            getColorAttr(android.R.attr.textColorPrimary),
            if (isNight) 38 else 26,
        )
        val boxColor = resolveRecessedBackground(isNight, isAmoled)

        fun styleSkeletonCard(view: View, cornerDp: Int) {
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(cornerDp).toFloat()
                setColor(cardSurface)
                setStroke(dp2px(1), strokeColor)
            }
        }

        styleSkeletonCard(binding.skeletonNowCard, 26)
        styleSkeletonCard(binding.skeletonCard1, 22)
        styleSkeletonCard(binding.skeletonCard2, 22)
        styleSkeletonCard(binding.skeletonCard3, 22)

        skeletonBoneViews.clear()
        fun styleTaggedChildren(group: ViewGroup) {
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                when (child.tag) {
                    "skeleton_bar" -> {
                        child.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp2px(6).toFloat()
                            setColor(boneColor)
                        }
                        skeletonBoneViews.add(child)
                    }
                    "skeleton_pill" -> {
                        child.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp2px(99).toFloat()
                            setColor(boneColor)
                        }
                        skeletonBoneViews.add(child)
                    }
                    "skeleton_squircle" -> {
                        child.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp2px(15).toFloat()
                            setColor(boneColor)
                        }
                        skeletonBoneViews.add(child)
                    }
                    "skeleton_box" -> {
                        child.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp2px(14).toFloat()
                            setColor(boxColor)
                        }
                    }
                }
                if (child is ViewGroup) styleTaggedChildren(child)
            }
        }

        styleTaggedChildren(binding.layoutSkeleton)

        // Pulse ONLY the inner bone shapes — keep card surfaces solid so live background never bleeds/flickers
        skeletonPulseAnimator = ValueAnimator.ofFloat(1f, 0.42f).apply {
            duration = 650L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                val a = anim.animatedValue as Float
                for (v in skeletonBoneViews) {
                    v.alpha = a
                }
            }
            start()
        }
    }

    private fun hideSkeleton() {
        skeletonPulseAnimator?.cancel()
        skeletonPulseAnimator = null
        skeletonBoneViews.forEach { it.alpha = 1f }
        if (binding.layoutSkeleton.visibility != View.GONE) {
            binding.layoutSkeleton.visibility = View.GONE
        }
    }

    private fun setupListeners() {
        binding.btnIdleToggle.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            idleExpanded = !idleExpanded
            TransitionManager.beginDelayedTransition(binding.scrollNetworkInterfaces.getChildAt(0) as ViewGroup, AutoTransition().apply {
                duration = 180L
            })
            binding.recyclerIdleInterfaces.visibility = if (idleExpanded) View.VISIBLE else View.GONE
            binding.iconIdleChevron.animate().rotation(if (idleExpanded) 180f else 0f).setDuration(180L).start()
        }

        binding.btnCopyReport.setOnClickListener {
            HapticHelper.perform(this, it, HapticHelper.HapticKind.TAP)
            val list = lastSnapshot?.interfaces.orEmpty()
            if (list.isEmpty()) return@setOnClickListener
            copyToClipboard(
                getString(R.string.network_interfaces_title),
                buildReportText(list),
                getString(R.string.network_interfaces_report_copied),
            )
        }
    }

    override fun onStart() {
        super.onStart()
        requestRefresh(debounceMs = 0L, showLoading = true)
        registerLiveMonitoring()
    }

    override fun onStop() {
        super.onStop()
        unregisterLiveMonitoring()
        refreshJob?.cancel()
        refreshJob = null
        stopRefreshSpinner()
    }

    override fun onDestroy() {
        livePulseAnimator?.cancel()
        livePulseAnimator = null
        skeletonPulseAnimator?.cancel()
        skeletonPulseAnimator = null
        super.onDestroy()
    }

    private fun startRefreshSpinner() {
        val icon = refreshAction?.icon ?: return
        if (refreshSpinner?.isRunning == true) return
        refreshSpinner = ObjectAnimator.ofFloat(icon, View.ROTATION, 0f, 360f).apply {
            duration = 750L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun stopRefreshSpinner() {
        refreshSpinner?.cancel()
        refreshSpinner = null
        refreshAction?.icon?.rotation = 0f
    }

    private fun registerLiveMonitoring() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleRefreshFromCallback()
            override fun onLost(network: Network) = scheduleRefreshFromCallback()
            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) =
                scheduleRefreshFromCallback()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                scheduleRefreshFromCallback()
        }
        runCatching {
            cm.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
        }.onSuccess {
            networkCallback = callback
        }
    }

    private fun scheduleRefreshFromCallback() {
        lifecycleScope.launch(Dispatchers.Main) {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || isFinishing || isDestroyed) {
                return@launch
            }
            requestRefresh(debounceMs = 500L, showLoading = false)
        }
    }

    private fun unregisterLiveMonitoring() {
        val callback = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    private fun requestRefresh(
        debounceMs: Long = 0L,
        showLoading: Boolean = false,
        showToastOnComplete: Boolean = false,
    ) {
        if (isFinishing || isDestroyed) return
        if (showLoading) {
            startRefreshSpinner()
        }
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            val snapshot = withContext(Dispatchers.IO) { repository.collect() }
            if (isFinishing || isDestroyed) return@launch
            stopRefreshSpinner()
            if (snapshot != lastSnapshot) {
                lastSnapshot = snapshot
                renderSnapshot(snapshot)
            }
            if (showToastOnComplete) {
                Toast.makeText(
                    this@NetworkInterfacesActivity,
                    R.string.network_interfaces_refreshed,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun refresh(showToastOnComplete: Boolean = false) {
        requestRefresh(debounceMs = 0L, showLoading = true, showToastOnComplete = showToastOnComplete)
    }

    private fun isIdleInterface(info: NetworkInterfaceInfo, activeIfaceName: String?): Boolean {
        return !info.isDefaultRoute && info.hotspot != HotspotKind.CONFIRMED && info.name != activeIfaceName
    }

    private fun renderSnapshot(snapshot: NetworkInterfacesSnapshot) {
        hideSkeleton()
        binding.cardPartialWarning.visibility = if (snapshot.partial) View.VISIBLE else View.GONE
        binding.textEmpty.visibility = if (snapshot.interfaces.isEmpty()) View.VISIBLE else View.GONE
        binding.btnCopyReport.visibility = if (snapshot.interfaces.isEmpty()) View.GONE else View.VISIBLE

        renderNowCard(snapshot)

        val activeIfaceName = snapshot.activeNetwork?.interfaceName
        val primaryList = snapshot.interfaces.filter { !isIdleInterface(it, activeIfaceName) }
        val idleList = snapshot.interfaces.filter { isIdleInterface(it, activeIfaceName) }

        if (!hasInitializedExpansion && snapshot.interfaces.isNotEmpty()) {
            hasInitializedExpansion = true
            expandedInterfaceName = primaryList.firstOrNull { it.isVpn && it.up == true }?.name
                ?: primaryList.firstOrNull()?.name
                ?: snapshot.interfaces.first().name
        }

        // Reset filter if that kind is no longer present in primaryList
        val availableFilters = primaryList.map { styleFor(it).filter }.distinct()
        if (currentFilter != InterfaceFilter.ALL && currentFilter !in availableFilters) {
            currentFilter = InterfaceFilter.ALL
        }

        renderFilterChips(availableFilters)

        val filteredPrimary = if (currentFilter == InterfaceFilter.ALL) {
            primaryList
        } else {
            primaryList.filter { styleFor(it).filter == currentFilter }
        }

        activeAdapter.submitList(filteredPrimary)

        val showIdleToggle = currentFilter == InterfaceFilter.ALL && idleList.isNotEmpty()
        binding.btnIdleToggle.visibility = if (showIdleToggle) View.VISIBLE else View.GONE
        if (showIdleToggle) {
            binding.textIdleToggle.text = if (idleList.size == 1) {
                getString(R.string.network_interfaces_idle_count_one)
            } else {
                getString(R.string.network_interfaces_idle_count, idleList.size)
            }
            binding.recyclerIdleInterfaces.visibility = if (idleExpanded) View.VISIBLE else View.GONE
            binding.iconIdleChevron.rotation = if (idleExpanded) 180f else 0f
            idleAdapter.submitList(idleList)
        } else {
            binding.recyclerIdleInterfaces.visibility = View.GONE
            idleAdapter.submitList(emptyList())
        }
    }

    private fun renderNowCard(snapshot: NetworkInterfacesSnapshot) {
        val active = snapshot.activeNetwork
        if (active == null) {
            binding.cardActiveOverview.visibility = View.GONE
            return
        }
        binding.cardActiveOverview.visibility = View.VISIBLE

        val isNight = Theme.usingNightMode(this)
        val isAmoled = Theme.isBlackTheme(this)
        val surface = Theme.resolveCardBackground(this)
        val kindColor = when {
            active.isVpnActive -> Color.parseColor(if (isNight) "#A78BFA" else "#7C3AED")
            active.kind == InterfaceKind.WIFI -> Color.parseColor(if (isNight) "#38BDF8" else "#0284C7")
            active.kind == InterfaceKind.CELLULAR -> Color.parseColor(if (isNight) "#FB923C" else "#EA580C")
            active.kind == InterfaceKind.ETHERNET -> Color.parseColor(if (isNight) "#34D399" else "#059669")
            else -> ExpressiveSettingsHelper.resolveAccentColor(this)
        }

        val gradStart = ColorUtils.blendARGB(surface, kindColor, if (isNight) 0.24f else 0.14f)
        val gradEnd = if (isAmoled) Color.BLACK else surface
        binding.cardActiveOverview.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(gradStart, gradEnd),
        ).apply {
            cornerRadius = dp2px(26).toFloat()
            setStroke(dp2px(1), ColorUtils.setAlphaComponent(kindColor, if (isNight) 115 else 90))
        }
        binding.cardActiveOverview.strokeWidth = 0

        val ifaceName = active.interfaceName ?: getString(R.string.network_interfaces_unavailable)
        binding.textActiveDefaultIface.text = getString(R.string.network_interfaces_via_iface, ifaceName)

        // Status pill
        val statusColor = if (active.isVpnActive) {
            Color.parseColor(if (isNight) "#34D399" else "#059669")
        } else {
            kindColor
        }
        binding.pillActiveStatus.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(99).toFloat()
            setColor(ColorUtils.setAlphaComponent(statusColor, if (isNight) 36 else 26))
            setStroke(dp2px(1), ColorUtils.setAlphaComponent(statusColor, if (isNight) 96 else 80))
        }
        binding.iconActiveStatus.setImageResource(
            if (active.isVpnActive) R.drawable.ic_adblock_shield_24
            else when (active.kind) {
                InterfaceKind.WIFI -> R.drawable.ic_baseline_wifi_24
                InterfaceKind.CELLULAR -> R.drawable.ic_baseline_signal_cellular_alt_24
                InterfaceKind.ETHERNET -> R.drawable.ic_iface_ethernet_24
                else -> R.drawable.ic_iface_chip_24
            },
        )
        DrawableCompat.setTint(binding.iconActiveStatus.drawable.mutate(), statusColor)
        binding.badgeActiveMode.setTextColor(statusColor)
        binding.badgeActiveMode.text = if (active.isVpnActive) {
            getString(R.string.network_interfaces_vpn_on)
        } else {
            getString(R.string.network_interfaces_direct_mode)
        }

        // Recessed boxes
        val recessedBg = resolveRecessedBackground(isNight, isAmoled)
        val dnsTextColor = blendLabelTextColor(kindColor, isNight)
        val dnsValue = if (active.dnsServers.isNotEmpty()) {
            active.dnsServers.joinToString(", ")
        } else {
            getString(R.string.network_interfaces_unavailable)
        }
        binding.rowSystemDns.background = makeRippleBox(recessedBg, cornerDp = 14, isNight = isNight)
        binding.textActiveDns.text = dnsValue
        binding.textActiveDns.setTextColor(dnsTextColor)
        DrawableCompat.setTint(binding.iconCopySystemDns.drawable.mutate(), getColorAttr(android.R.attr.textColorPrimary))
        binding.rowSystemDns.setOnClickListener {
            if (active.dnsServers.isNotEmpty()) {
                copyToClipboard(
                    getString(R.string.network_interfaces_system_dns),
                    dnsValue,
                    getString(R.string.network_interfaces_copied_value, dnsValue),
                )
            }
        }

        binding.rowPrivateDns.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(14).toFloat()
            setColor(recessedBg)
        }
        val privateDnsText = if (active.isPrivateDnsActive) {
            active.privateDnsServerName ?: getString(R.string.stun_preset_fast)
        } else {
            getString(R.string.network_interfaces_private_dns_off)
        }
        binding.textActivePrivateDns.text = privateDnsText
        binding.textActivePrivateDns.setTextColor(
            if (active.isPrivateDnsActive) dnsTextColor else getColorAttr(android.R.attr.textColorSecondary),
        )
    }

    private fun renderFilterChips(availableFilters: List<InterfaceFilter>) {
        val container = binding.layoutFilters
        container.removeAllViews()
        if (availableFilters.size <= 1) {
            binding.scrollFilters.visibility = View.GONE
            return
        }
        binding.scrollFilters.visibility = View.VISIBLE

        val isNight = Theme.usingNightMode(this)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val allFilters = listOf(InterfaceFilter.ALL) + availableFilters

        allFilters.forEachIndexed { index, filter ->
            val selected = currentFilter == filter
            val style = filterStyle(filter, accent, isNight)
            val chipColor = style.color
            val labelText = getString(style.filterLabelRes)

            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp2px(12), dp2px(7), dp2px(12), dp2px(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) marginStart = dp2px(6)
                }

                val fillColor = if (selected) {
                    ColorUtils.blendARGB(Theme.resolveCardBackground(this@NetworkInterfacesActivity), chipColor, if (isNight) 0.24f else 0.16f)
                } else {
                    Theme.resolveCardBackground(this@NetworkInterfacesActivity)
                }
                val strokeColor = if (selected) chipColor else Theme.resolveCardStrokeColor(this@NetworkInterfacesActivity, selected = false)
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(99).toFloat()
                    setColor(fillColor)
                    setStroke(dp2px(1), strokeColor)
                }
                val mask = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(99).toFloat()
                    setColor(Color.WHITE)
                }
                val ripple = ColorUtils.setAlphaComponent(chipColor, 40)
                background = RippleDrawable(ColorStateList.valueOf(ripple), bg, mask)

                setOnClickListener {
                    HapticHelper.perform(this@NetworkInterfacesActivity, it, HapticHelper.HapticKind.TAP)
                    currentFilter = if (filter != InterfaceFilter.ALL && currentFilter == filter) {
                        InterfaceFilter.ALL
                    } else {
                        filter
                    }
                    lastSnapshot?.let { snap -> renderSnapshot(snap) }
                }
            }

            if (filter != InterfaceFilter.ALL) {
                val dot = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp2px(8), dp2px(8)).apply {
                        marginEnd = dp2px(6)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(chipColor)
                    }
                }
                chip.addView(dot)
            }

            val text = TextView(this).apply {
                text = labelText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(
                    if (selected) getColorAttr(android.R.attr.textColorPrimary)
                    else getColorAttr(android.R.attr.textColorSecondary),
                )
            }
            chip.addView(text)
            container.addView(chip)
        }
    }

    private fun styleFor(info: NetworkInterfaceInfo): KindStyle {
        val isNight = Theme.usingNightMode(this)
        return when {
            info.hotspot == HotspotKind.CONFIRMED -> KindStyle(
                filter = InterfaceFilter.HOTSPOT,
                color = Color.parseColor(if (isNight) "#34D399" else "#059669"),
                iconRes = R.drawable.ic_iface_hotspot_24,
                labelRes = R.string.network_interfaces_tag_hotspot,
                filterLabelRes = R.string.network_interfaces_filter_hotspot,
            )
            info.kind == InterfaceKind.VPN || info.isVpn -> KindStyle(
                filter = InterfaceFilter.VPN,
                color = Color.parseColor(if (isNight) "#A78BFA" else "#7C3AED"),
                iconRes = R.drawable.ic_adblock_shield_24,
                labelRes = R.string.network_interfaces_vpn,
                filterLabelRes = R.string.network_interfaces_filter_vpn,
            )
            info.kind == InterfaceKind.WIFI -> KindStyle(
                filter = InterfaceFilter.WIFI,
                color = Color.parseColor(if (isNight) "#38BDF8" else "#0284C7"),
                iconRes = R.drawable.ic_baseline_wifi_24,
                labelRes = R.string.network_interfaces_wifi,
                filterLabelRes = R.string.network_interfaces_wifi,
            )
            info.kind == InterfaceKind.CELLULAR -> KindStyle(
                filter = InterfaceFilter.CELLULAR,
                color = Color.parseColor(if (isNight) "#FB923C" else "#EA580C"),
                iconRes = R.drawable.ic_baseline_signal_cellular_alt_24,
                labelRes = R.string.network_interfaces_cellular,
                filterLabelRes = R.string.network_interfaces_cellular,
            )
            info.kind == InterfaceKind.ETHERNET -> KindStyle(
                filter = InterfaceFilter.ETHERNET,
                color = Color.parseColor(if (isNight) "#34D399" else "#059669"),
                iconRes = R.drawable.ic_iface_ethernet_24,
                labelRes = R.string.network_interfaces_ethernet,
                filterLabelRes = R.string.network_interfaces_ethernet,
            )
            info.loopback -> KindStyle(
                filter = InterfaceFilter.LOOPBACK,
                color = Color.parseColor(if (isNight) "#94A3B8" else "#64748B"),
                iconRes = R.drawable.ic_iface_loop_24,
                labelRes = R.string.network_interfaces_loopback,
                filterLabelRes = R.string.network_interfaces_loopback,
            )
            else -> KindStyle(
                filter = InterfaceFilter.OTHER,
                color = Color.parseColor(if (isNight) "#94A3B8" else "#64748B"),
                iconRes = R.drawable.ic_iface_chip_24,
                labelRes = R.string.network_interfaces_other,
                filterLabelRes = R.string.network_interfaces_other,
            )
        }
    }

    private fun filterStyle(filter: InterfaceFilter, accent: Int, isNight: Boolean): KindStyle = when (filter) {
        InterfaceFilter.ALL -> KindStyle(filter, accent, R.drawable.ic_ui_interfaces, R.string.network_interfaces_filter_all, R.string.network_interfaces_filter_all)
        InterfaceFilter.VPN -> KindStyle(filter, Color.parseColor(if (isNight) "#A78BFA" else "#7C3AED"), R.drawable.ic_adblock_shield_24, R.string.network_interfaces_vpn, R.string.network_interfaces_filter_vpn)
        InterfaceFilter.WIFI -> KindStyle(filter, Color.parseColor(if (isNight) "#38BDF8" else "#0284C7"), R.drawable.ic_baseline_wifi_24, R.string.network_interfaces_wifi, R.string.network_interfaces_wifi)
        InterfaceFilter.CELLULAR -> KindStyle(filter, Color.parseColor(if (isNight) "#FB923C" else "#EA580C"), R.drawable.ic_baseline_signal_cellular_alt_24, R.string.network_interfaces_cellular, R.string.network_interfaces_cellular)
        InterfaceFilter.ETHERNET -> KindStyle(filter, Color.parseColor(if (isNight) "#34D399" else "#059669"), R.drawable.ic_iface_ethernet_24, R.string.network_interfaces_ethernet, R.string.network_interfaces_ethernet)
        InterfaceFilter.HOTSPOT -> KindStyle(filter, Color.parseColor(if (isNight) "#34D399" else "#059669"), R.drawable.ic_iface_hotspot_24, R.string.network_interfaces_tag_hotspot, R.string.network_interfaces_filter_hotspot)
        InterfaceFilter.LOOPBACK -> KindStyle(filter, Color.parseColor(if (isNight) "#94A3B8" else "#64748B"), R.drawable.ic_iface_loop_24, R.string.network_interfaces_loopback, R.string.network_interfaces_loopback)
        InterfaceFilter.OTHER -> KindStyle(filter, Color.parseColor(if (isNight) "#94A3B8" else "#64748B"), R.drawable.ic_iface_chip_24, R.string.network_interfaces_other, R.string.network_interfaces_other)
    }

    private fun resolveRecessedBackground(isNight: Boolean, isAmoled: Boolean): Int = when {
        isAmoled -> Color.parseColor("#0A0D10")
        isNight -> Color.parseColor("#0C1217")
        else -> ColorUtils.setAlphaComponent(getColorAttr(android.R.attr.textColorPrimary), 14)
    }

    private fun blendLabelTextColor(kindColor: Int, isNight: Boolean): Int = if (isNight) {
        ColorUtils.blendARGB(kindColor, Color.WHITE, 0.35f)
    } else {
        ColorUtils.blendARGB(kindColor, Color.BLACK, 0.25f)
    }

    private fun makeRippleBox(fillColor: Int, cornerDp: Int, isNight: Boolean): RippleDrawable {
        val bgShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(cornerDp).toFloat()
            setColor(fillColor)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(cornerDp).toFloat()
            setColor(Color.WHITE)
        }
        val rippleColor = ColorUtils.setAlphaComponent(
            getColorAttr(android.R.attr.textColorPrimary),
            if (isNight) 32 else 22,
        )
        return RippleDrawable(ColorStateList.valueOf(rippleColor), bgShape, mask)
    }

    private fun primaryDisplayAddress(info: NetworkInterfaceInfo): String {
        val first = info.addresses.firstOrNull { !it.ipv6 } ?: info.addresses.firstOrNull()
        return first?.address?.substringBefore('%') ?: getString(R.string.network_interfaces_unavailable)
    }

    private fun buildReportText(list: List<NetworkInterfaceInfo>): String {
        return list.joinToString("\n\n") { info ->
            val kindLabel = getString(styleFor(info).labelRes)
            val lines = mutableListOf<String>()
            lines += "${info.name} ($kindLabel) MTU ${info.mtu ?: "-"}"
            info.addresses.forEach { ip ->
                val prefix = ip.prefixLength?.let { "/$it" }.orEmpty()
                lines += "  IP ${ip.address}$prefix"
            }
            info.routes.forEach { route ->
                val destPrefix = route.destination.prefixLength?.let { "/$it" }.orEmpty()
                val gw = route.gateway?.let { " → $it" }.orEmpty()
                lines += "  ${getString(R.string.network_interfaces_tab_route)} ${route.destination.address}$destPrefix$gw"
            }
            if (info.dns.isNotEmpty()) {
                lines += "  DNS ${info.dns.joinToString(", ")}"
            }
            lines.joinToString("\n")
        }
    }

    private fun copyToClipboard(label: String, value: String, toastMessage: String? = null) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(
            this,
            toastMessage ?: getString(R.string.network_interfaces_copied_value, value),
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun showInfoSheet() {
        val dialog = BottomSheetDialog(this)
        val isNight = Theme.usingNightMode(this)
        val surface = Theme.resolveCardBackground(this)
        val textPrimary = getColorAttr(android.R.attr.textColorPrimary)
        val textSecondary = getColorAttr(android.R.attr.textColorSecondary)

        val root = LinearLayout(this).apply {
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

        val handle = View(this).apply {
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

        val title = TextView(this).apply {
            text = getString(R.string.network_interfaces_info_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(textPrimary)
        }
        root.addView(title)

        val body = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp2px(10)
            }
            text = getString(R.string.network_interfaces_info_body)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp2px(3).toFloat(), 1.0f)
            setTextColor(textSecondary)
        }
        root.addView(body)

        dialog.setContentView(root)
        dialog.show()
    }

    private fun toggleExpanded(name: String) {
        val next = if (expandedInterfaceName == name) null else name
        expandedInterfaceName = next
        TransitionManager.beginDelayedTransition(binding.scrollNetworkInterfaces.getChildAt(0) as ViewGroup, AutoTransition().apply {
            duration = 190L
        })
        activeAdapter.notifyDataSetChanged()
        idleAdapter.notifyDataSetChanged()
    }

    private inner class InterfacesAdapter : ListAdapter<NetworkInterfaceInfo, InterfaceViewHolder>(
        object : DiffUtil.ItemCallback<NetworkInterfaceInfo>() {
            override fun areItemsTheSame(oldItem: NetworkInterfaceInfo, newItem: NetworkInterfaceInfo): Boolean =
                oldItem.name == newItem.name

            override fun areContentsTheSame(oldItem: NetworkInterfaceInfo, newItem: NetworkInterfaceInfo): Boolean =
                oldItem == newItem
        },
    ) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): InterfaceViewHolder {
            val itemBinding = ItemNetworkInterfaceBinding.inflate(layoutInflater, parent, false)
            return InterfaceViewHolder(itemBinding)
        }

        override fun onBindViewHolder(holder: InterfaceViewHolder, position: Int) {
            holder.bind(getItem(position))
        }
    }

    private inner class InterfaceViewHolder(
        private val itemBinding: ItemNetworkInterfaceBinding,
    ) : RecyclerView.ViewHolder(itemBinding.root) {

        fun bind(info: NetworkInterfaceInfo) {
            val ctx = this@NetworkInterfacesActivity
            val isNight = Theme.usingNightMode(ctx)
            val isAmoled = Theme.isBlackTheme(ctx)
            val style = styleFor(info)
            val kindColor = style.color
            val expanded = expandedInterfaceName == info.name

            // Card container with kind-tinted border (subtle when collapsed, bright when expanded)
            itemBinding.cardInterfaceItem.setCardBackgroundColor(Theme.resolveCardBackground(ctx))
            itemBinding.cardInterfaceItem.strokeColor = if (expanded) {
                kindColor
            } else {
                ColorUtils.setAlphaComponent(kindColor, if (isNight) 84 else 72)
            }
            itemBinding.cardInterfaceItem.strokeWidth = dp2px(1)

            // Icon squircle (15dp radius, filled with kind color, dark crisp icon)
            itemBinding.frameKindIcon.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(15).toFloat()
                setColor(kindColor)
            }
            itemBinding.iconKind.setImageResource(style.iconRes)
            val iconInk = if (ColorUtils.calculateLuminance(kindColor) > 0.35) {
                Color.parseColor("#04161D")
            } else {
                Color.WHITE
            }
            DrawableCompat.setTint(itemBinding.iconKind.drawable.mutate(), iconInk)

            // Header text
            val kindLabel = getString(style.labelRes)
            itemBinding.textKindAndName.text = "$kindLabel · ${info.name}"
            itemBinding.textPrimaryIp.text = primaryDisplayAddress(info)

            // Role badge (Etkin / Fiziksel / Hotspot / Beklemede)
            val roleText = when {
                info.hotspot == HotspotKind.CONFIRMED -> getString(R.string.network_interfaces_tag_hotspot)
                info.isVpn && info.up == true -> getString(R.string.network_interfaces_tag_active)
                info.isVpn && info.up == false -> getString(R.string.network_interfaces_tag_standby)
                info.isDefaultRoute -> getString(R.string.network_interfaces_tag_physical)
                else -> null
            }
            if (roleText != null) {
                itemBinding.badgeRole.visibility = View.VISIBLE
                itemBinding.badgeRole.text = roleText
                itemBinding.badgeRole.setTextColor(kindColor)
                itemBinding.badgeRole.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(99).toFloat()
                    setColor(ColorUtils.setAlphaComponent(kindColor, if (isNight) 28 else 20))
                    setStroke(dp2px(1), ColorUtils.setAlphaComponent(kindColor, if (isNight) 115 else 95))
                }
            } else {
                itemBinding.badgeRole.visibility = View.GONE
            }

            // Chevron rotation + expand toggle
            DrawableCompat.setTint(
                itemBinding.iconChevron.drawable.mutate(),
                getColorAttr(android.R.attr.textColorPrimary),
            )
            itemBinding.iconChevron.rotation = if (expanded) 180f else 0f
            itemBinding.layoutHeader.setOnClickListener {
                HapticHelper.perform(ctx, it, HapticHelper.HapticKind.TAP)
                toggleExpanded(info.name)
            }

            itemBinding.layoutBody.visibility = if (expanded) View.VISIBLE else View.GONE
            if (!expanded) return

            // Segmented control (Adres | Rota | DNS)
            val availableTabs = buildList {
                add(DetailTab.ADDRESS)
                if (info.routes.isNotEmpty()) add(DetailTab.ROUTE)
                if (info.dns.isNotEmpty()) add(DetailTab.DNS)
            }
            var activeTab = selectedTabs[info.name] ?: DetailTab.ADDRESS
            if (activeTab !in availableTabs) {
                activeTab = DetailTab.ADDRESS
                selectedTabs[info.name] = activeTab
            }

            val recessedBg = resolveRecessedBackground(isNight, isAmoled)
            val textValueColor = blendLabelTextColor(kindColor, isNight)

            if (availableTabs.size <= 1) {
                itemBinding.layoutSegmentTabs.visibility = View.GONE
            } else {
                itemBinding.layoutSegmentTabs.visibility = View.VISIBLE
                itemBinding.layoutSegmentTabs.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(99).toFloat()
                    setColor(recessedBg)
                }

                fun bindTabButton(view: TextView, tab: DetailTab) {
                    val visible = tab in availableTabs
                    view.visibility = if (visible) View.VISIBLE else View.GONE
                    if (!visible) return
                    val selected = tab == activeTab
                    if (selected) {
                        view.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp2px(99).toFloat()
                            setColor(ColorUtils.setAlphaComponent(kindColor, if (isNight) 76 else 52))
                        }
                        view.setTextColor(if (isNight) Color.WHITE else ColorUtils.blendARGB(kindColor, Color.BLACK, 0.35f))
                    } else {
                        view.background = null
                        view.setTextColor(getColorAttr(android.R.attr.textColorSecondary))
                    }
                    view.setOnClickListener {
                        if (selectedTabs[info.name] != tab) {
                            HapticHelper.perform(ctx, it, HapticHelper.HapticKind.TAP)
                            selectedTabs[info.name] = tab
                            bind(info)
                        }
                    }
                }

                bindTabButton(itemBinding.tabAddress, DetailTab.ADDRESS)
                bindTabButton(itemBinding.tabRoute, DetailTab.ROUTE)
                bindTabButton(itemBinding.tabDns, DetailTab.DNS)
            }

            // Tab content rows
            val content = itemBinding.layoutTabContent
            content.removeAllViews()
            when (activeTab) {
                DetailTab.ADDRESS -> renderAddressTab(content, info, recessedBg, textValueColor, isNight)
                DetailTab.ROUTE -> renderRouteTab(content, info, recessedBg, kindColor, textValueColor)
                DetailTab.DNS -> renderDnsTab(content, info, recessedBg, textValueColor, isNight)
            }

            // Meta pills (Index, MTU, flags)
            renderMetaPills(info)
        }

        private fun renderAddressTab(
            container: LinearLayout,
            info: NetworkInterfaceInfo,
            recessedBg: Int,
            textValueColor: Int,
            isNight: Boolean,
        ) {
            if (info.addresses.isEmpty()) {
                val empty = TextView(this@NetworkInterfacesActivity).apply {
                    text = getString(R.string.network_interfaces_unavailable)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(getColorAttr(android.R.attr.textColorSecondary))
                    setPadding(dp2px(4), dp2px(4), dp2px(4), dp2px(4))
                }
                container.addView(empty)
                return
            }

            info.addresses.forEachIndexed { idx, ip ->
                val rawFull = buildString {
                    append(ip.address)
                    ip.prefixLength?.let { append("/$it") }
                }
                val displayAddr = buildString {
                    append(ip.address.substringBefore('%'))
                    ip.prefixLength?.let { append("/$it") }
                }
                val label = when {
                    ip.ipv6 && ip.address.startsWith("fe80", ignoreCase = true) ->
                        getString(R.string.network_interfaces_ipv6_link_local)
                    ip.ipv6 -> getString(R.string.network_interfaces_ipv6)
                    ip.netmask != null -> getString(R.string.network_interfaces_ipv4_mask, ip.netmask)
                    else -> getString(R.string.network_interfaces_ipv4)
                }
                container.addView(
                    createCopyBox(
                        label = label,
                        value = displayAddr,
                        copyValue = rawFull,
                        recessedBg = recessedBg,
                        valueColor = textValueColor,
                        isNight = isNight,
                        topMarginDp = if (idx == 0) 0 else 6,
                    ),
                )

                ip.broadcast?.let { bcast ->
                    container.addView(
                        createCopyBox(
                            label = getString(R.string.network_interfaces_broadcast),
                            value = bcast,
                            copyValue = bcast,
                            recessedBg = recessedBg,
                            valueColor = textValueColor,
                            isNight = isNight,
                            topMarginDp = 6,
                        ),
                    )
                }
            }
        }

        private fun renderRouteTab(
            container: LinearLayout,
            info: NetworkInterfaceInfo,
            recessedBg: Int,
            kindColor: Int,
            textValueColor: Int,
        ) {
            info.routes.forEachIndexed { idx, route ->
                container.addView(
                    createRouteBox(
                        route = route,
                        recessedBg = recessedBg,
                        kindColor = kindColor,
                        valueColor = textValueColor,
                        topMarginDp = if (idx == 0) 0 else 6,
                    ),
                )
            }
        }

        private fun renderDnsTab(
            container: LinearLayout,
            info: NetworkInterfaceInfo,
            recessedBg: Int,
            textValueColor: Int,
            isNight: Boolean,
        ) {
            info.dns.forEachIndexed { idx, dns ->
                container.addView(
                    createCopyBox(
                        label = null,
                        value = dns,
                        copyValue = dns,
                        recessedBg = recessedBg,
                        valueColor = textValueColor,
                        isNight = isNight,
                        topMarginDp = if (idx == 0) 0 else 6,
                    ),
                )
            }
            val hint = when {
                info.isVpn -> getString(R.string.network_interfaces_vpn_dns_hint)
                info.kind == InterfaceKind.WIFI || info.kind == InterfaceKind.CELLULAR ->
                    getString(R.string.network_interfaces_underlying_dns_hint)
                else -> null
            }
            if (hint != null) {
                val hintView = TextView(this@NetworkInterfacesActivity).apply {
                    text = hint
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(getColorAttr(android.R.attr.textColorSecondary))
                    setPadding(dp2px(4), dp2px(6), dp2px(4), 0)
                }
                container.addView(hintView)
            }
        }

        private fun createCopyBox(
            label: String?,
            value: String,
            copyValue: String,
            recessedBg: Int,
            valueColor: Int,
            isNight: Boolean,
            topMarginDp: Int,
        ): View {
            val ctx = this@NetworkInterfacesActivity
            return LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                background = makeRippleBox(recessedBg, cornerDp = 14, isNight = isNight)
                setPadding(dp2px(12), dp2px(9), dp2px(12), dp2px(9))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp2px(topMarginDp)
                }

                val col = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                if (label != null) {
                    col.addView(TextView(ctx).apply {
                        text = label
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(getColorAttr(android.R.attr.textColorSecondary))
                    })
                }
                col.addView(TextView(ctx).apply {
                    text = value
                    typeface = Typeface.MONOSPACE
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(valueColor)
                })
                addView(col)

                addView(ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp2px(15), dp2px(15)).apply {
                        marginStart = dp2px(8)
                    }
                    alpha = 0.55f
                    val drawable = ContextCompat.getDrawable(ctx, R.drawable.ic_content_copy)?.mutate()
                    if (drawable != null) {
                        DrawableCompat.setTint(drawable, getColorAttr(android.R.attr.textColorPrimary))
                        setImageDrawable(drawable)
                    }
                })

                setOnClickListener {
                    HapticHelper.perform(ctx, it, HapticHelper.HapticKind.TAP)
                    copyToClipboard(
                        label ?: value,
                        copyValue,
                        getString(R.string.network_interfaces_copied_value, value),
                    )
                }
            }
        }

        private fun createRouteBox(
            route: InterfaceRoute,
            recessedBg: Int,
            kindColor: Int,
            valueColor: Int,
            topMarginDp: Int,
        ): View {
            val ctx = this@NetworkInterfacesActivity
            val rawCidr = buildString {
                append(route.destination.address)
                route.destination.prefixLength?.let { append("/$it") }
            }
            val destLabel = if (rawCidr == "0.0.0.0/0" || rawCidr == "::/0") {
                getString(R.string.network_interfaces_route_anywhere)
            } else {
                rawCidr
            }

            return LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(14).toFloat()
                    setColor(recessedBg)
                }
                setPadding(dp2px(12), dp2px(8), dp2px(12), dp2px(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp2px(topMarginDp)
                }

                val topRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topRow.addView(TextView(ctx).apply {
                    text = destLabel
                    typeface = Typeface.MONOSPACE
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(valueColor)
                })

                // Visual arrow line matching .route i in the mockup
                topRow.addView(View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp2px(2), 1f).apply {
                        marginStart = dp2px(8)
                        marginEnd = dp2px(4)
                    }
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(Color.TRANSPARENT, kindColor),
                    )
                })
                topRow.addView(TextView(ctx).apply {
                    text = "▸"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(kindColor)
                    setPadding(0, 0, dp2px(6), 0)
                })

                topRow.addView(TextView(ctx).apply {
                    text = route.gateway ?: getString(R.string.network_interfaces_route_direct)
                    typeface = if (route.gateway != null) Typeface.MONOSPACE else Typeface.DEFAULT
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(
                        if (route.gateway != null) valueColor
                        else getColorAttr(android.R.attr.textColorSecondary),
                    )
                })
                addView(topRow)

                addView(TextView(ctx).apply {
                    text = rawCidr
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    alpha = 0.7f
                    setTextColor(getColorAttr(android.R.attr.textColorSecondary))
                    setPadding(0, dp2px(2), 0, 0)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
        }

        private fun renderMetaPills(info: NetworkInterfaceInfo) {
            val ctx = this@NetworkInterfacesActivity
            val group = itemBinding.chipGroupMeta
            group.removeAllViews()

            val strokeColor = Theme.resolveCardStrokeColor(ctx, selected = false)
            val textSecondary = getColorAttr(android.R.attr.textColorSecondary)

            fun addPill(label: String) {
                val pill = TextView(ctx).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(textSecondary)
                    setPadding(dp2px(9), dp2px(3), dp2px(9), dp2px(3))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp2px(99).toFloat()
                        setStroke(dp2px(1), strokeColor)
                    }
                }
                group.addView(pill)
            }

            info.index?.let { addPill("${getString(R.string.network_interfaces_index)} $it") }
            info.mtu?.let { addPill("${getString(R.string.network_interfaces_mtu)} $it") }
            if (info.loopback) addPill(getString(R.string.network_interfaces_loopback))
            if (info.pointToPoint == true) addPill(getString(R.string.network_interfaces_point_to_point))
            if (info.multicast == true) addPill(getString(R.string.network_interfaces_multicast))
            if (info.virtual == true) addPill(getString(R.string.network_interfaces_virtual))
        }
    }
}
