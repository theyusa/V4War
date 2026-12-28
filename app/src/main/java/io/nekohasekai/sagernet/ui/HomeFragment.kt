package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.ui.profiles.cardTitle
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.RemoteException
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.Formatter
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.GravityCompat
import androidx.core.view.MenuCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.LiveStatsBatch
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.RouteManager
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SettingsMapper
import io.nekohasekai.sagernet.group.SubscriptionClient
import io.nekohasekai.sagernet.hotspotshare.HotspotShareStateStore
import io.nekohasekai.sagernet.hotspotshare.ShareMethod
import io.nekohasekai.sagernet.hotspotshare.SharePreference
import io.nekohasekai.sagernet.hotspotshare.ShareState
import io.nekohasekai.sagernet.hotspotshare.TetherWatchService
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.appUserAgent
import io.nekohasekai.sagernet.ktx.confirmAction
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.newHttpClient
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.snackbar
import io.nekohasekai.sagernet.ktx.startFilesForResult
import io.nekohasekai.sagernet.outbound.Outbound
import io.nekohasekai.sagernet.outbound.`import`.ImportReport
import io.nekohasekai.sagernet.outbound.`import`.ProfileImport
import io.nekohasekai.sagernet.route.OutboundIds
import io.nekohasekai.sagernet.ui.profile.AutoSelectorSettingsActivity
import io.nekohasekai.sagernet.ui.profile.ChainSettingsActivity
import io.nekohasekai.sagernet.ui.profile.CustomSettingsActivity
import io.nekohasekai.sagernet.ui.profile.DirectSettingsActivity
import io.nekohasekai.sagernet.ui.profile.ShadowsocksSettingsActivity
import io.nekohasekai.sagernet.ui.profile.SocksSettingsActivity
import io.nekohasekai.sagernet.ui.profile.AnyTlsSettingsActivity
import io.nekohasekai.sagernet.ui.profile.HttpSettingsActivity
import io.nekohasekai.sagernet.ui.profile.ShadowTlsSettingsActivity
import io.nekohasekai.sagernet.ui.profile.SnellSettingsActivity
import io.nekohasekai.sagernet.ui.profile.SshSettingsActivity
import io.nekohasekai.sagernet.ui.profile.WireGuardSettingsActivity
import io.nekohasekai.sagernet.ui.profile.MasqueSettingsActivity
import io.nekohasekai.sagernet.ui.profile.MasqueClientSettingsActivity
import io.nekohasekai.sagernet.ui.profile.OpenConnectSettingsActivity
import io.nekohasekai.sagernet.ui.profile.OpenVpnSettingsActivity
import io.nekohasekai.sagernet.ui.profile.TrustTunnelSettingsActivity
import io.nekohasekai.sagernet.ui.profile.Hysteria2SettingsActivity
import io.nekohasekai.sagernet.ui.profile.HysteriaSettingsActivity
import io.nekohasekai.sagernet.ui.profile.TrojanSettingsActivity
import io.nekohasekai.sagernet.ui.profile.TuicSettingsActivity
import io.nekohasekai.sagernet.ui.profile.VMessSettingsActivity
import io.nekohasekai.sagernet.ui.profile.VlessSettingsActivity
import io.nekohasekai.sagernet.ui.profile.profileSettingsIntent
import io.nekohasekai.sagernet.ui.profiles.SubscriptionInfoCard
import io.nekohasekai.sagernet.ui.route.RouteQuickSwitch
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.settings.ExpressiveShape
import io.nekohasekai.sagernet.ui.test.TestFormat
import io.nekohasekai.sagernet.ui.widget.TrafficRingView
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.HotspotGatewayState
import io.nekohasekai.sagernet.utils.HotspotGatewayStatus
import io.nekohasekai.sagernet.utils.HotspotKind
import io.nekohasekai.sagernet.utils.InterfaceIp
import io.nekohasekai.sagernet.utils.InterfaceKind
import io.nekohasekai.sagernet.utils.LanSharingLogics
import io.nekohasekai.sagernet.utils.NetworkInterfaceInfo
import io.nekohasekai.sagernet.utils.NetworkInterfacesRepository
import io.nekohasekai.sagernet.utils.NetworkInterfacesSnapshot
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.stun.DefaultStunSocketFactory
import io.nekohasekai.sagernet.utils.stun.StunAssessmentKind
import io.nekohasekai.sagernet.utils.stun.StunAssessmentPolicy
import io.nekohasekai.sagernet.utils.stun.StunNatTester
import io.nekohasekai.sagernet.utils.stun.StunPreset
import io.nekohasekai.sagernet.utils.stun.StunProtocolCodes
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityChecker
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityStatus
import io.nekohasekai.sagernet.utils.toolbox.ServiceProbeResult
import io.nekohasekai.sagernet.widget.ExitIp
import io.nekohasekai.sagernet.widget.LiveChartView
import io.nekohasekai.sagernet.widget.StatsBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.util.zip.ZipInputStream
import kotlin.math.hypot

/**
 * Ultra-compact Bento Home dashboard: Interactive Status Hero + URL test strip, Active Group /
 * Subscription + Quick Switcher, Network Speed (2x4), Traffic Usage + Network (2x2),
 * compact 2x1 CPU & RAM sparklines, compact Routing + Apps VPN Mode, and Hotspot & Proxy Share.
 */
class HomeFragment : ToolbarFragment(R.layout.layout_home) {

    companion object {
        private const val LIVE_POLL_MS = 1000L
        private const val CHART_WINDOW_MS = 60_000L
        private const val CHART_TICK_MS = 15_000L
        private const val STALE_MS = 3000L
        private const val PREFS_HOME_UI = "home_ui_prefs"
        private const val PREF_MASK_NETWORK_IP = "mask_network_ip"
        private const val MASKED_IP = "•••.•••.•••.•••"

        data class ManualProfileOption(
            val itemId: Int,
            val titleRes: Int,
            val iconRes: Int,
            val activityClass: Class<*>,
        )

        val MANUAL_PROFILE_OPTIONS: List<ManualProfileOption> = listOf(
            ManualProfileOption(R.id.action_new_auto_selector, R.string.smart_connect_title, R.drawable.ic_baseline_compare_arrows_24, AutoSelectorSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_socks, R.string.action_socks, R.drawable.ic_protocol_socks, SocksSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_ss, R.string.action_shadowsocks, R.drawable.ic_protocol_shadowsocks, ShadowsocksSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_vmess, R.string.action_vmess, R.drawable.ic_protocol_vmess, VMessSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_vless, R.string.action_vless, R.drawable.ic_protocol_vless, VlessSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_trojan, R.string.action_trojan, R.drawable.ic_protocol_trojan, TrojanSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_hysteria, R.string.action_hysteria, R.drawable.ic_protocol_hysteria, HysteriaSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_hysteria2, R.string.action_hysteria2, R.drawable.ic_protocol_hysteria2, Hysteria2SettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_tuic, R.string.action_tuic, R.drawable.ic_protocol_tuic, TuicSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_anytls, R.string.action_anytls, R.drawable.ic_protocol_tls, AnyTlsSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_http, R.string.action_http, R.drawable.ic_baseline_http_24, HttpSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_shadowtls, R.string.action_shadowtls, R.drawable.ic_baseline_https_24, ShadowTlsSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_ssh, R.string.action_ssh, R.drawable.ic_baseline_vpn_key_24, SshSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_wireguard, R.string.action_wireguard, R.drawable.ic_protocol_wireguard, WireGuardSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_tailscale, R.string.action_tailscale, R.drawable.ic_protocol_tailscale, io.nekohasekai.sagernet.ui.profile.TailscaleSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_ikev2, R.string.action_ikev2, R.drawable.ic_protocol_ikev2, io.nekohasekai.sagernet.ui.profile.IkeV2SettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_snell, R.string.action_snell, R.drawable.ic_protocol_snell, SnellSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_masque, R.string.action_masque, R.drawable.ic_protocol_masque, MasqueSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_masque_client, R.string.action_masque_client, R.drawable.ic_protocol_masque, MasqueClientSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_trusttunnel, R.string.action_trusttunnel, R.drawable.ic_protocol_tunnel, TrustTunnelSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_openvpn, R.string.action_openvpn, R.drawable.ic_protocol_openvpn, OpenVpnSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_openconnect, R.string.action_openconnect, R.drawable.ic_protocol_openconnect, OpenConnectSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_byedpi, R.string.action_byedpi, R.drawable.ic_protocol_broken_eye, io.nekohasekai.sagernet.ui.profile.ByeDpiSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_direct, R.string.action_direct, R.drawable.baseline_public_24, DirectSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_config, R.string.custom_config, R.drawable.ic_baseline_code_24, CustomSettingsActivity::class.java),
            ManualProfileOption(R.id.action_new_chain, R.string.proxy_chain, R.drawable.ic_baseline_link_24, ChainSettingsActivity::class.java),
        )
    }

    private var statusBannerCard: MaterialCardView? = null
    private var statusPowerBtn: FrameLayout? = null
    private var statusIconBox: FrameLayout? = null
    private var statusIcon: ImageView? = null
    private var statusProgress: CircularProgressIndicator? = null
    private var statusTypeChip: TextView? = null
    private var statusSubtitle: TextView? = null
    private var statusModeTag: TextView? = null
    private var statusEditBtn: FrameLayout? = null
    private val importFileLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) importFileUri(uri)
    }
    private var statusTestBar: LinearLayout? = null
    private var statusTestIcon: ImageView? = null
    private var statusTestProgress: CircularProgressIndicator? = null
    private var statusTestText: TextView? = null
    private var statusExitCountry: TextView? = null

    private var cardNetworkSpeed: MaterialCardView? = null
    private var speedHeader: HomeSpeedHeader? = null
    private var speedChart: LiveChartView? = null

    private var cardTrafficUsage: MaterialCardView? = null
    private var trafficRing: TrafficRingView? = null
    private var trafficUpIcon: ImageView? = null
    private var trafficDownIcon: ImageView? = null
    private var trafficUpValue: TextView? = null
    private var trafficUpUnit: TextView? = null
    private var trafficDownValue: TextView? = null
    private var trafficDownUnit: TextView? = null
    private var trafficTotalValue: TextView? = null
    private var trafficTotalUnit: TextView? = null

    private var cardNetworkEgress: MaterialCardView? = null
    private var networkPrivacyBtn: View? = null
    private var networkPrivacyIcon: ImageView? = null
    private var networkLatencyText: TextView? = null
    private var networkIpText: TextView? = null
    private var networkMetaText: TextView? = null

    private var cardCpuChart: MaterialCardView? = null
    private var cpuValueText: TextView? = null
    private var cpuChart: LiveChartView? = null

    private var cardRamChart: MaterialCardView? = null
    private var ramValueText: TextView? = null
    private var ramChart: LiveChartView? = null

    private var cardConnChart: MaterialCardView? = null
    private var connValueText: TextView? = null
    private var connChart: LiveChartView? = null

    private var cardRouting: MaterialCardView? = null
    private var routeIcon: ImageView? = null
    private var routeModeBadge: TextView? = null
    private var pillRuleText: TextView? = null
    private var routeSummaryText: TextView? = null

    private var cardAppProxy: MaterialCardView? = null
    private var appProxyBadge: TextView? = null
    private var appProxyModeText: TextView? = null
    private var appProxyMetaText: TextView? = null

    private var cardSmartConnect: MaterialCardView? = null
    private var smartConnectIcon: ImageView? = null
    private var smartConnectValue: TextView? = null
    private var smartConnectSubtitle: TextView? = null
    private var smartConnectBadge: TextView? = null

    private var cardHotspotShare: MaterialCardView? = null
    private var hotspotIcon: ImageView? = null
    private var hotspotSubtitle: TextView? = null
    private var hotspotBadge: TextView? = null
    private var hotspotChevron: ImageView? = null
    private var hotspotChipMode: LinearLayout? = null
    private var hotspotChipModeValue: TextView? = null
    private var hotspotChipPort: LinearLayout? = null
    private var hotspotChipPortValue: TextView? = null
    private var hotspotChipLan: LinearLayout? = null
    private var hotspotChipLanValue: TextView? = null

    private var cardSubscription: View? = null
    private var subIcon: ImageView? = null
    private var subTitleText: TextView? = null
    private var subExpiryText: TextView? = null
    private var subPortalBtn: MaterialButton? = null
    private var subSwitchBtn: MaterialButton? = null
    private var subQuotaContainer: LinearLayout? = null
    private var subProgressBar: LinearProgressIndicator? = null
    private var subRefillText: TextView? = null
    private var subQuotaText: TextView? = null
    private var subRemainingText: TextView? = null

    private var cardDiagStun: MaterialCardView? = null
    private var diagStunProgress: CircularProgressIndicator? = null
    private var diagStunOpenBtn: FrameLayout? = null
    private var diagStunValue: TextView? = null
    private var diagStunMeta: TextView? = null
    private var cardDiagDnsLeak: MaterialCardView? = null
    private var diagDnsProgress: CircularProgressIndicator? = null
    private var diagDnsOpenBtn: FrameLayout? = null
    private var diagDnsValue: TextView? = null
    private var diagDnsMeta: TextView? = null
    private var cardDiagConnectivity: MaterialCardView? = null
    private var diagConnProgress: CircularProgressIndicator? = null
    private var diagConnOpenBtn: FrameLayout? = null
    private var diagConnValue: TextView? = null
    private var diagConnMeta: TextView? = null

    private val percentAxis = LiveChartView.percentAxis()
    private var bytesAxis: LiveChartView.Axis? = null
    private var portalUri: Uri? = null
    private var currentSubGroupId: Long = 0L
    private var lastUrlTestLatencyMs: Int = 0
    private var connectionTestJob: Job? = null
    private var statusProfileLoadJob: Job? = null
    private var runningModeLoadJob: Job? = null
    private var networkEgressLoadJob: Job? = null
    private var subscriptionLoadJob: Job? = null
    private var stunDiagJob: Job? = null
    private var dnsDiagJob: Job? = null
    private var connDiagJob: Job? = null
    private var hasTestStatus: Boolean = false
    private var lastTestStatusText: CharSequence? = null
    private val exitIpListener: () -> Unit = {
        updateExitCountryUi()
        refreshNetworkEgressCard()
    }

    private var currentState: BaseService.State = DataStore.serviceState
    private var latestSpeed: SpeedDisplayData = SpeedDisplayData()
    private var recordedRx: Long = 0L
    private var recordedTx: Long = 0L
    private var trafficLoadJob: Job? = null
    private var isNetworkIpMasked: Boolean = false
    private var lastExitIpRetryElapsedMs: Long = 0L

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
        val pillHeader = ExpressiveSettingsHelper.attachFloatingPillHeader(appbar, ctx)?.apply {
            update(
                context = ctx,
                title = getString(R.string.app_name),
                iconRes = R.drawable.ic_navigation_menu,
                contentDescription = getString(R.string.navigation_open_drawer),
            ) {
                (activity as? MainActivity)?.binding?.drawerLayout?.openDrawer(GravityCompat.START)
            }
        }
        attachHeaderActions(pillHeader?.root, ctx)

        bytesAxis = LiveChartView.bytesAxis(ctx)
        bindViews(view)
        styleCards(ctx)
        setupCharts(ctx)
        wireClicks()
        cardDiagConnectivity?.findViewById<HomePanel>(R.id.home_panel_access)?.onSpanChanged = { _, _ -> resetAccess() }
        cardDiagStun?.findViewById<HomePanel>(R.id.home_panel_stun)?.onSpanChanged = { old, new ->
            if ((old == 6) != (new == 6)) resetStun()
        }
        resetPanels()
        val editor = HomeCardEditor(view.findViewById(R.id.home_content_container)) { editing ->
            if (editing) {
                (activity as? MainActivity)?.driveBottomBar(1)
            } else {
                view.doOnPreDraw {
                    (activity as? MainActivity)?.restoreHomeControls(this)
                }
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, editor.back)
        editor.restore()
        view.findViewById<View>(R.id.home_edit_layout)?.setHapticClickListener { editor.show() }
        ExitIp.listener = exitIpListener

        lastObservedProfileId = activeTargetProfileId()
        refreshAllCards()
        startLivePollLoop()

        val scroll = view.findViewById<NestedScrollView>(R.id.home_scroll)
        scroll?.clipToPadding = false
        scroll?.let { target ->
            ViewCompat.setOnApplyWindowInsetsListener(target) { v, insets ->
                val bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
                v.updatePadding(bottom = bars.bottom + dp2px(68))
                insets
            }
            target.setOnScrollChangeListener(
                NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                    val dy = scrollY - oldScrollY
                    if (dy != 0 && !editor.back.isEnabled) (activity as? MainActivity)?.driveBottomBar(dy)
                },
            )
            ViewCompat.requestApplyInsets(target)
        }
        isNetworkIpMasked = ctx.getSharedPreferences(PREFS_HOME_UI, Context.MODE_PRIVATE)
            .getBoolean(PREF_MASK_NETWORK_IP, false)
        syncNetworkPrivacyIcon()
    }

    private var lastObservedProfileId: Long = -1L

    override fun onResume() {
        super.onResume()
        currentState = DataStore.serviceState
        ExitIp.listener = exitIpListener
        val activeId = activeTargetProfileId()
        if (lastObservedProfileId != -1L && lastObservedProfileId != activeId) {
            onProfileSelected()
        } else {
            lastObservedProfileId = activeId
        }
        lastObservedProfileId = activeTargetProfileId()
        refreshAllCards()
    }

    override fun onDestroyView() {
        connectionTestJob?.cancel()
        connectionTestJob = null
        statusProfileLoadJob?.cancel()
        statusProfileLoadJob = null
        runningModeLoadJob?.cancel()
        runningModeLoadJob = null
        networkEgressLoadJob?.cancel()
        networkEgressLoadJob = null
        subscriptionLoadJob?.cancel()
        subscriptionLoadJob = null
        trafficLoadJob?.cancel()
        trafficLoadJob = null
        stunDiagJob?.cancel()
        stunDiagJob = null
        dnsDiagJob?.cancel()
        dnsDiagJob = null
        connDiagJob?.cancel()
        connDiagJob = null
        if (ExitIp.listener === exitIpListener) ExitIp.listener = null
        hasTestStatus = false
        lastTestStatusText = null
        lastUrlTestLatencyMs = 0
        currentSubGroupId = 0L

        statusBannerCard = null
        statusPowerBtn = null
        statusIconBox = null
        statusIcon = null
        statusProgress = null
        statusTypeChip = null
        statusSubtitle = null
        statusModeTag = null
        statusEditBtn = null
        statusTestBar = null
        statusTestIcon = null
        statusTestProgress = null
        statusTestText = null
        statusExitCountry = null
        cardNetworkSpeed = null
        speedHeader = null
        speedChart = null
        cardTrafficUsage = null
        trafficRing = null
        trafficUpIcon = null
        trafficDownIcon = null
        trafficUpValue = null
        trafficUpUnit = null
        trafficDownValue = null
        trafficDownUnit = null
        trafficTotalValue = null
        trafficTotalUnit = null
        cardNetworkEgress = null
        networkPrivacyBtn = null
        networkPrivacyIcon = null
        networkLatencyText = null
        networkIpText = null
        networkMetaText = null
        cardCpuChart = null
        cpuValueText = null
        cpuChart = null
        cardRamChart = null
        ramValueText = null
        ramChart = null
        cardConnChart = null
        connValueText = null
        connChart = null
        cardRouting = null
        routeIcon = null
        routeModeBadge = null
        pillRuleText = null
        routeSummaryText = null
        cardAppProxy = null
        appProxyBadge = null
        appProxyModeText = null
        appProxyMetaText = null
        cardSmartConnect = null
        smartConnectIcon = null
        smartConnectValue = null
        smartConnectSubtitle = null
        smartConnectBadge = null
        cardHotspotShare = null
        hotspotIcon = null
        hotspotSubtitle = null
        hotspotBadge = null
        hotspotChevron = null
        hotspotChipMode = null
        hotspotChipModeValue = null
        hotspotChipPort = null
        hotspotChipPortValue = null
        hotspotChipLan = null
        hotspotChipLanValue = null
        cardSubscription = null
        subIcon = null
        subTitleText = null
        subExpiryText = null
        subPortalBtn = null
        subSwitchBtn = null
        subQuotaContainer = null
        subProgressBar = null
        subRefillText = null
        subQuotaText = null
        subRemainingText = null
        cardDiagStun = null
        diagStunProgress = null
        diagStunOpenBtn = null
        diagStunValue = null
        diagStunMeta = null
        cardDiagDnsLeak = null
        diagDnsProgress = null
        diagDnsOpenBtn = null
        diagDnsValue = null
        diagDnsMeta = null
        cardDiagConnectivity = null
        diagConnProgress = null
        diagConnOpenBtn = null
        diagConnValue = null
        diagConnMeta = null
        bytesAxis = null
        portalUri = null
        super.onDestroyView()
    }

    private val accessServices by lazy {
        val catalog = ConnectivityChecker.SERVICES.associateBy { it.id }
        listOf("openai", "gemini", "claude", "youtube", "netflix", "telegram",
            "google", "github", "discord", "spotify", "reddit", "cloudflare").mapNotNull(catalog::get)
    }
    private val quickTargets get() = accessServices.take(
        when (cardDiagConnectivity?.findViewById<HomePanel>(R.id.home_panel_access)?.diagnosticSpan) {
            2 -> 3
            3 -> 4
            4 -> 6
            else -> 12
        }
    )
    private val stunServers get() =
        if (cardDiagStun?.findViewById<HomePanel>(R.id.home_panel_stun)?.diagnosticSpan == 6)
            StunPreset.BALANCED.servers else StunPreset.FAST.servers

    private fun dnsPlaceholders(mark: String) {
        cardDiagDnsLeak?.findViewById<HomePanel>(R.id.home_panel_dns)?.rows(
            listOf(R.string.panel_iface, R.string.panel_resolver, R.string.panel_physical).map { getString(it) to mark }
        )
    }

    private fun resetPanels() {
        resetStun()
        resetAccess()
        dnsPlaceholders("—")
    }

    private fun resetStun() {
        stunDiagJob?.cancel()
        stunDiagJob = null
        diagStunProgress?.isVisible = false
        diagStunValue?.apply {
            val play = context.getDrawable(R.drawable.ic_baseline_play_arrow_24)?.mutate()?.apply {
                setTint(ExpressiveSettingsHelper.resolveAccentColor(context))
                setBounds(0, 0, dp2px(16), dp2px(16))
            }
            compoundDrawablePadding = dp2px(3)
            setCompoundDrawablesRelative(play, null, null, null)
            setText(R.string.home_diag_tap_to_test)
            setTextColor(context.getColorAttr(android.R.attr.textColorPrimary))
        }
        diagStunMeta?.setText(R.string.home_diag_stun_idle_meta)
        cardDiagStun?.findViewById<HomePanel>(R.id.home_panel_stun)?.rows(stunServers.map { it to "—" })
    }

    private fun resetAccess() {
        connDiagJob?.cancel()
        connDiagJob = null
        diagConnProgress?.isVisible = false
        diagConnValue?.apply {
            setText(R.string.home_diag_tap_to_test)
            setTextColor(context.getColorAttr(android.R.attr.textColorPrimary))
        }
        diagConnMeta?.text = getString(R.string.home_diag_conn_idle_meta, quickTargets.size)
        showAccessResults(emptyMap())
    }

    private fun showAccessResults(results: Map<String, ServiceProbeResult>) {
        cardDiagConnectivity?.findViewById<HomePanel>(R.id.home_panel_access)?.rows(quickTargets.map { target ->
            val result = results[target.id]
            val label = when (result?.status) {
                ConnectivityStatus.AVAILABLE -> if (result.rttMs > 0) "${result.rttMs} ms" else getString(R.string.service_status_available)
                ConnectivityStatus.PARTIAL -> getString(R.string.service_status_partial)
                ConnectivityStatus.BLOCKED -> getString(R.string.service_status_blocked)
                ConnectivityStatus.ERROR -> getString(R.string.service_status_failed)
                ConnectivityStatus.TESTING -> "…"
                else -> "—"
            }
            target.id to label
        })
    }

    private fun resetQuickDiagTiles() {
        resetPanels()
        dnsDiagJob?.cancel()
        dnsDiagJob = null
        val primaryInk = context?.getColorAttr(android.R.attr.textColorPrimary)
        diagDnsProgress?.isVisible = false
        diagDnsValue?.apply {
            setText(R.string.home_diag_tap_to_test)
            if (primaryInk != null) setTextColor(primaryInk)
        }
        diagDnsMeta?.setText(R.string.home_diag_dns_idle_meta)
    }

    private fun resetProfileTransientState(clearCharts: Boolean) {
        connectionTestJob?.cancel()
        connectionTestJob = null
        statusProfileLoadJob?.cancel()
        statusProfileLoadJob = null
        runningModeLoadJob?.cancel()
        runningModeLoadJob = null
        networkEgressLoadJob?.cancel()
        networkEgressLoadJob = null
        subscriptionLoadJob?.cancel()
        subscriptionLoadJob = null
        trafficLoadJob?.cancel()
        trafficLoadJob = null

        hasTestStatus = false
        lastTestStatusText = null
        lastUrlTestLatencyMs = 0
        lastExitIpRetryElapsedMs = 0L
        recordedRx = 0L
        recordedTx = 0L
        latestSpeed = SpeedDisplayData()

        if (view != null) {
            statusModeTag?.isVisible = false
            statusExitCountry?.isVisible = false
            resetQuickDiagTiles()
            updateSpeedReadout()
            updateTrafficTotalsUi()
        }
        if (clearCharts) {
            LiveHistory.clear()
            if (view != null) {
                speedChart?.invalidate()
                cpuChart?.invalidate()
                ramChart?.invalidate()
                connChart?.invalidate()
                updateCpuRamUi(false)
            }
        }
    }

    fun onServiceStateChanged(state: BaseService.State) {
        val wasConnected = currentState == BaseService.State.Connected
        currentState = state
        val activeId = activeTargetProfileId()
        val profileChanged = lastObservedProfileId != -1L && lastObservedProfileId != activeId
        if (profileChanged) {
            lastObservedProfileId = activeId
        }
        if (state == BaseService.State.Connected) {
            if (profileChanged) {
                resetProfileTransientState(clearCharts = true)
                ExitIp.clear()
            } else if (!wasConnected) {
                lastExitIpRetryElapsedMs = 0L
                if (view != null) resetQuickDiagTiles()
            }
            ExitIp.ensure()
        } else {
            resetProfileTransientState(clearCharts = state == BaseService.State.Connecting)
            ExitIp.clear()
        }
        if (view == null) return
        val running = DataStore.serviceState == BaseService.State.Connected
        if (state == BaseService.State.Connected && !wasConnected && !hasTestStatus) {
            lastTestStatusText = getString(R.string.vpn_connected)
        }
        updateStatusBanner()
        updateTestBarUi()
        updateExitCountryUi()
        refreshRunningModeCard()
        refreshNetworkEgressCard()
        refreshAppProxyCard()
        updateSpeedChart(running)
        updateCpuRamUi(running)
        refreshHotspotShareCard()
        refreshSubscriptionCard()
        refreshTrafficTotals()
        if (!state.connected) {
            latestSpeed = SpeedDisplayData()
            updateSpeedReadout()
            updateTrafficTotalsUi()
        }
    }

    fun onSpeedUpdate(stats: SpeedDisplayData) {
        latestSpeed = stats
        if (view == null) return
        updateSpeedReadout()
        updateTrafficTotalsUi()
    }

    fun onTrafficUpdated() {
        if (view == null) return
        refreshTrafficTotals()
    }

    fun onProfileSelected() {
        lastObservedProfileId = activeTargetProfileId()
        resetProfileTransientState(clearCharts = true)
        ExitIp.clear()
        if (view == null) return
        refreshAllCards()
        if (currentState == BaseService.State.Connected && activeTargetProfileId() > 0L) {
            runConnectionTest()
        }
    }

    private fun bindViews(view: View) {
        statusBannerCard = view.findViewById(R.id.home_card_status_banner)
        statusPowerBtn = view.findViewById(R.id.home_status_power_btn)
        statusIconBox = view.findViewById(R.id.home_status_icon_box)
        statusIcon = view.findViewById(R.id.home_status_icon)
        statusProgress = view.findViewById(R.id.home_status_progress)
        statusTypeChip = view.findViewById(R.id.home_status_type_chip)
        statusSubtitle = view.findViewById(R.id.home_status_subtitle)
        statusModeTag = view.findViewById(R.id.home_status_mode_tag)
        statusEditBtn = view.findViewById(R.id.home_status_edit_btn)
        statusTestBar = view.findViewById(R.id.home_status_test_bar)
        statusTestIcon = view.findViewById(R.id.home_status_test_icon)
        statusTestProgress = view.findViewById(R.id.home_status_test_progress)
        statusTestText = view.findViewById(R.id.home_status_test_text)
        statusExitCountry = view.findViewById(R.id.home_status_exit_country)

        cardNetworkSpeed = view.findViewById(R.id.home_card_network_speed)
        speedHeader = view.findViewById(R.id.home_speed_header)
        speedChart = view.findViewById(R.id.home_speed_chart)

        cardTrafficUsage = view.findViewById(R.id.home_card_traffic_usage)
        trafficRing = view.findViewById(R.id.home_traffic_ring)
        trafficUpIcon = view.findViewById(R.id.home_traffic_up_icon)
        trafficDownIcon = view.findViewById(R.id.home_traffic_down_icon)
        trafficUpValue = view.findViewById(R.id.home_traffic_up_value)
        trafficUpUnit = view.findViewById(R.id.home_traffic_up_unit)
        trafficDownValue = view.findViewById(R.id.home_traffic_down_value)
        trafficDownUnit = view.findViewById(R.id.home_traffic_down_unit)
        trafficTotalValue = view.findViewById(R.id.home_traffic_total_value)
        trafficTotalUnit = view.findViewById(R.id.home_traffic_total_unit)

        cardNetworkEgress = view.findViewById(R.id.home_card_network_egress)
        networkPrivacyBtn = view.findViewById(R.id.home_network_privacy_btn)
        networkPrivacyIcon = view.findViewById(R.id.home_network_privacy_icon)
        networkLatencyText = view.findViewById(R.id.home_network_latency_text)
        networkIpText = view.findViewById(R.id.home_network_ip_text)
        networkMetaText = view.findViewById(R.id.home_network_meta_text)

        cardCpuChart = view.findViewById(R.id.home_card_cpu_chart)
        cpuValueText = view.findViewById(R.id.home_cpu_value_text)
        cpuChart = view.findViewById(R.id.home_cpu_chart)

        cardRamChart = view.findViewById(R.id.home_card_ram_chart)
        ramValueText = view.findViewById(R.id.home_ram_value_text)
        ramChart = view.findViewById(R.id.home_ram_chart)

        cardConnChart = view.findViewById(R.id.home_card_conn_chart)
        connValueText = view.findViewById(R.id.home_conn_value_text)
        connChart = view.findViewById(R.id.home_conn_chart)

        cardRouting = view.findViewById(R.id.home_card_running_mode)
        routeIcon = view.findViewById(R.id.home_icon_running_mode)
        routeModeBadge = view.findViewById(R.id.home_route_mode_badge)
        pillRuleText = view.findViewById(R.id.home_mode_pill_rule_text)
        routeSummaryText = view.findViewById(R.id.home_route_summary_text)

        cardAppProxy = view.findViewById(R.id.home_card_app_proxy)
        appProxyBadge = view.findViewById(R.id.home_app_proxy_badge)
        appProxyModeText = view.findViewById(R.id.home_app_proxy_mode_text)
        appProxyMetaText = view.findViewById(R.id.home_app_proxy_meta_text)

        cardSmartConnect = view.findViewById(R.id.home_card_smart_connect)
        smartConnectIcon = view.findViewById(R.id.home_smart_connect_icon)
        smartConnectValue = view.findViewById(R.id.home_smart_connect_value)
        smartConnectSubtitle = view.findViewById(R.id.home_smart_connect_subtitle)
        smartConnectBadge = view.findViewById(R.id.home_smart_connect_badge)

        cardHotspotShare = view.findViewById(R.id.home_card_hotspot_share)
        hotspotIcon = view.findViewById(R.id.home_hotspot_icon)
        hotspotSubtitle = view.findViewById(R.id.home_hotspot_subtitle)
        hotspotBadge = view.findViewById(R.id.home_hotspot_badge)
        hotspotChevron = view.findViewById(R.id.home_hotspot_chevron)
        hotspotChipMode = view.findViewById(R.id.home_hotspot_chip_mode)
        hotspotChipModeValue = view.findViewById(R.id.home_hotspot_chip_mode_value)
        hotspotChipPort = view.findViewById(R.id.home_hotspot_chip_port)
        hotspotChipPortValue = view.findViewById(R.id.home_hotspot_chip_port_value)
        hotspotChipLan = view.findViewById(R.id.home_hotspot_chip_lan)
        hotspotChipLanValue = view.findViewById(R.id.home_hotspot_chip_lan_value)

        cardSubscription = view.findViewById(R.id.home_card_subscription)
        subIcon = view.findViewById(R.id.home_sub_icon)
        subTitleText = view.findViewById(R.id.home_sub_title)
        subExpiryText = view.findViewById(R.id.home_sub_expiry)
        subPortalBtn = view.findViewById(R.id.home_sub_portal_btn)
        subSwitchBtn = view.findViewById(R.id.home_sub_switch_btn)
        subQuotaContainer = view.findViewById(R.id.home_sub_quota_container)
        subProgressBar = view.findViewById(R.id.home_sub_progress)
        subRefillText = view.findViewById(R.id.home_sub_refill)
        subQuotaText = view.findViewById(R.id.home_sub_quota_text)
        subRemainingText = view.findViewById(R.id.home_sub_remaining_text)

        cardDiagStun = view.findViewById(R.id.home_card_diag_stun)
        diagStunProgress = view.findViewById(R.id.home_diag_stun_progress)
        diagStunOpenBtn = view.findViewById(R.id.home_diag_stun_open_btn)
        diagStunValue = view.findViewById(R.id.home_diag_stun_value)
        diagStunMeta = view.findViewById(R.id.home_diag_stun_meta)

        cardDiagDnsLeak = view.findViewById(R.id.home_card_diag_dns_leak)
        diagDnsProgress = view.findViewById(R.id.home_diag_dns_progress)
        diagDnsOpenBtn = view.findViewById(R.id.home_diag_dns_open_btn)
        diagDnsValue = view.findViewById(R.id.home_diag_dns_value)
        diagDnsMeta = view.findViewById(R.id.home_diag_dns_meta)

        cardDiagConnectivity = view.findViewById(R.id.home_card_diag_connectivity)
        diagConnProgress = view.findViewById(R.id.home_diag_conn_progress)
        diagConnOpenBtn = view.findViewById(R.id.home_diag_conn_open_btn)
        diagConnValue = view.findViewById(R.id.home_diag_conn_value)
        diagConnMeta = view.findViewById(R.id.home_diag_conn_meta)
    }

    private fun styleCards(ctx: Context) {
        listOfNotNull(
            statusBannerCard,
            cardNetworkSpeed,
            cardTrafficUsage,
            cardNetworkEgress,
            cardCpuChart,
            cardRamChart,
            cardConnChart,
            cardRouting,
            cardAppProxy,
            cardSmartConnect,
            cardHotspotShare,
            cardDiagStun,
            cardDiagDnsLeak,
            cardDiagConnectivity,
        ).forEach { ExpressiveSettingsHelper.styleExpressiveCard(it, cornerRadiusDp = 16f) }

        cardSubscription?.let {
            ExpressiveSettingsHelper.styleExpressiveNestedBox(it, cornerRadiusDp = 11f, strokeAlpha = 115)
        }

        val (_, downloadColor, uploadColor) = TrafficRingView.resolveSegmentColors(ctx)
        trafficUpIcon?.setColorFilter(uploadColor)
        trafficDownIcon?.setColorFilter(downloadColor)

        listOfNotNull(hotspotChipMode, hotspotChipPort, hotspotChipLan).forEach { chipBox ->
            ExpressiveSettingsHelper.styleExpressiveNestedBox(chipBox, cornerRadiusDp = 10f, strokeAlpha = 110)
        }

        val nestedBg = Theme.resolveNestedBoxBackground(ctx)
        val primaryInk = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(ctx)
        val iconAccent = if (Theme.isMonochromeBlack(ctx)) Color.WHITE else accent
        val strokeColor = Theme.resolveCardStrokeColor(ctx, selected = false)
        val isAnyAmoled = Theme.isAnyAmoled(ctx) || Theme.isMonochromeBlack(ctx)

        listOfNotNull(
            view?.findViewById<ImageView>(R.id.home_icon_network_speed),
            view?.findViewById<ImageView>(R.id.home_icon_traffic_usage),
            view?.findViewById<ImageView>(R.id.home_icon_network_egress),
            view?.findViewById<ImageView>(R.id.home_icon_cpu),
            view?.findViewById<ImageView>(R.id.home_icon_ram),
            view?.findViewById<ImageView>(R.id.home_icon_conn),
            routeIcon,
            view?.findViewById<ImageView>(R.id.home_icon_app_proxy),
            view?.findViewById<ImageView>(R.id.home_icon_diag_stun),
            view?.findViewById<ImageView>(R.id.home_icon_diag_dns),
            view?.findViewById<ImageView>(R.id.home_icon_diag_conn),
        ).forEach { it.setColorFilter(iconAccent) }

        listOfNotNull(subPortalBtn, subSwitchBtn).forEach { button ->
            styleTonalActionButton(button, nestedBg, primaryInk, accent, strokeColor, isAnyAmoled)
        }
        listOfNotNull(statusEditBtn, diagStunOpenBtn, diagDnsOpenBtn, diagConnOpenBtn).forEach { btn ->
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(nestedBg)
                if (isAnyAmoled) {
                    setStroke(dp2px(1), strokeColor)
                }
            }
        }
        listOfNotNull(diagStunProgress, diagDnsProgress, diagConnProgress).forEach { progress ->
            progress.setIndicatorColor(accent)
        }
    }

    private fun styleTonalActionButton(
        button: MaterialButton,
        nestedBg: Int,
        primaryInk: Int,
        accent: Int,
        strokeColor: Int,
        isAnyAmoled: Boolean,
    ) {
        button.backgroundTintList = ColorStateList.valueOf(nestedBg)
        button.setTextColor(primaryInk)
        button.iconTint = ColorStateList.valueOf(accent)
        if (isAnyAmoled) {
            button.strokeWidth = dp2px(1)
            button.strokeColor = ColorStateList.valueOf(strokeColor)
        } else {
            button.strokeWidth = 0
        }
    }

    private fun resolveDistinctDirectColor(ctx: Context, proxyColor: Int): Int {
        if (Theme.isMonochromeBlack(ctx)) return LiveChartView.directColor(ctx)
        val surface = ColorUtils.setAlphaComponent(
            MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSurface, Color.WHITE),
            255,
        )
        val isNight = Theme.usingNightMode(ctx)
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(proxyColor, hsl)
        hsl[0] = (hsl[0] + 205f) % 360f
        hsl[1] = hsl[1].coerceIn(0.55f, 0.78f)
        hsl[2] = if (isNight) 0.66f else 0.44f
        val darker = ColorUtils.calculateLuminance(surface) > 0.5
        var c = ColorUtils.HSLToColor(hsl)
        repeat(24) {
            if (ColorUtils.calculateContrast(c, surface) >= 3.2) return c
            val next = (hsl[2] + if (darker) -10f / 255f else 10f / 255f).coerceIn(0f, 1f)
            if (next == hsl[2]) return c
            hsl[2] = next
            c = ColorUtils.HSLToColor(hsl)
        }
        return c
    }

    private fun setupCharts(ctx: Context) {
        val (_, downloadColor, _) = TrafficRingView.resolveSegmentColors(ctx)
        val uploadColor = resolveDistinctDirectColor(ctx, downloadColor)
        speedHeader?.setColors(downloadColor, uploadColor)
        speedChart?.let { chart ->
            val rows = listOf(
                LiveChartView.Row(
                    key = "down",
                    label = getString(R.string.live_graph_down),
                    color = downloadColor,
                    wash = true,
                    fields = intArrayOf(LiveStatsBatch.PROXY_DOWN),
                    addField = LiveStatsBatch.DIRECT_DOWN,
                ),
                LiveChartView.Row(
                    key = "up",
                    label = getString(R.string.live_graph_up),
                    color = uploadColor,
                    wash = false,
                    fields = intArrayOf(LiveStatsBatch.PROXY_UP),
                    addField = LiveStatsBatch.DIRECT_UP,
                ),
            )
            val columns = listOf(
                LiveChartView.Column(key = "v", arrow = "", dashed = false, wash = true),
            )
            chart.setup(rows, columns, LiveChartView.rateAxis(ctx), compact = true, events = false)
            chart.sparkline = true
            chart.windowMs = CHART_WINDOW_MS
            chart.tickMs = CHART_TICK_MS
            chart.data = LiveHistory.series
        }

        val memoryAxis = bytesAxis ?: LiveChartView.bytesAxis(ctx).also { bytesAxis = it }
        setupMetricChart(cpuChart, LiveChartView.coreColor(ctx), LiveStatsBatch.CPU, percentAxis)
        setupMetricChart(ramChart, downloadColor, LiveStatsBatch.MEMORY, memoryAxis)
        setupMetricChart(connChart, uploadColor, LiveStatsBatch.CONNECTIONS, LiveChartView.countAxis())
    }

    private fun setupMetricChart(
        chart: LiveChartView?,
        color: Int,
        field: Int,
        axis: LiveChartView.Axis,
    ) {
        val target = chart ?: return
        val rows = listOf(
            LiveChartView.Row(
                key = "core",
                label = getString(R.string.live_graph_core),
                color = color,
                wash = true,
                fields = intArrayOf(field),
            ),
        )
        val columns = listOf(LiveChartView.Column(key = "v", arrow = "", dashed = false, wash = true))
        target.setup(rows, columns, axis, compact = true, events = false)
        target.sparkline = true
        target.windowMs = CHART_WINDOW_MS
        target.tickMs = CHART_TICK_MS
        target.data = LiveHistory.series
    }

    private fun wireClicks() {
        statusPowerBtn?.setOnClickListener { v ->
            context?.let { c -> HapticHelper.perform(c, v, HapticHelper.HapticKind.HEAVY) }
            (activity as? MainActivity)?.toggleService()
        }
        statusEditBtn?.setOnClickListener { v ->
            context?.let { c -> HapticHelper.perform(c, v, HapticHelper.HapticKind.TAP) }
            openActiveProfileEditor()
        }
        statusBannerCard?.setOnClickListener { v ->
            context?.let { c -> HapticHelper.perform(c, v, HapticHelper.HapticKind.TAP) }
            (activity as? MainActivity)?.displayFragmentWithId(R.id.nav_configuration)
        }
        statusTestBar?.setOnClickListener { v ->
            context?.let { c -> HapticHelper.perform(c, v, HapticHelper.HapticKind.TAP) }
            when {
                currentState == BaseService.State.Connected -> runConnectionTest()
                activeTargetProfileId() > 0L -> (activity as? MainActivity)?.toggleService()
                else -> (activity as? MainActivity)?.displayFragmentWithId(R.id.nav_configuration)
            }
        }

        val openLiveGraphs = View.OnClickListener { v ->
            context?.let { c -> HapticHelper.perform(c, v, HapticHelper.HapticKind.TAP) }
            (activity as? MainActivity)?.displayFragmentWithId(R.id.nav_live_graphs)
        }
        cardNetworkSpeed?.setOnClickListener(openLiveGraphs)
        cardCpuChart?.setOnClickListener(openLiveGraphs)
        cardRamChart?.setOnClickListener(openLiveGraphs)
        cardConnChart?.setOnClickListener(openLiveGraphs)

        attachCardChartTapForwarder(speedChart, cardNetworkSpeed)
        attachCardChartTapForwarder(cpuChart, cardCpuChart)
        attachCardChartTapForwarder(ramChart, cardRamChart)
        attachCardChartTapForwarder(connChart, cardConnChart)

        cardTrafficUsage?.setOnClickListener { v -> launchActivity(v, TrafficUsageActivity::class.java) }
        cardRouting?.setOnClickListener { v ->
            context?.let { c -> HapticHelper.perform(c, v, HapticHelper.HapticKind.SELECTION) }
            RouteQuickSwitch.show(this) {
                refreshRunningModeCard()
            }
        }
        cardNetworkEgress?.setOnClickListener { v -> launchActivity(v, IpLookupActivity::class.java) }
        networkPrivacyBtn?.setHapticClickListener(HapticHelper.HapticKind.TOGGLE) {
            val ctx = context ?: return@setHapticClickListener
            isNetworkIpMasked = !isNetworkIpMasked
            ctx.getSharedPreferences(PREFS_HOME_UI, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_MASK_NETWORK_IP, isNetworkIpMasked)
                .apply()
            syncNetworkPrivacyIcon()
            refreshNetworkEgressCard()
        }
        cardAppProxy?.setOnClickListener { v -> launchActivity(v, AppManagerActivity::class.java) }
        cardSmartConnect?.setOnClickListener { v ->
            context?.let { c -> HapticHelper.perform(c, v, HapticHelper.HapticKind.TAP) }
            activity?.let { act -> SmartConnectHelper.open(act) }
        }
        cardHotspotShare?.setOnClickListener { v -> launchActivity(v, LanSharingActivity::class.java) }

        val openProfiles = View.OnClickListener { v ->
            context?.let { c -> HapticHelper.perform(c, v, HapticHelper.HapticKind.TAP) }
            val mainActivity = activity as? MainActivity ?: return@OnClickListener
            mainActivity.displayFragmentWithId(R.id.nav_configuration)
            val groupId = currentSubGroupId
            if (groupId > 0L) {
                mainActivity.showGroup(groupId)
                v.post { mainActivity.showGroup(groupId) }
            }
        }
        cardSubscription?.setOnClickListener(openProfiles)
        subSwitchBtn?.setOnClickListener(openProfiles)
        subPortalBtn?.setOnClickListener { v ->
            val ctx = context ?: return@setOnClickListener
            val uri = portalUri ?: return@setOnClickListener
            HapticHelper.perform(ctx, v, HapticHelper.HapticKind.TAP)
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (_: ActivityNotFoundException) {
                showUserMessage(ctx, getString(R.string.subinfo_no_app, uri.toString()), Toast.LENGTH_SHORT)
            }
        }

        wireDiagTile(cardDiagStun, diagStunOpenBtn, StunActivity::class.java) { runQuickStunTest() }
        wireDiagTile(cardDiagDnsLeak, diagDnsOpenBtn, DnsLeakActivity::class.java) { runQuickDnsLeakTest() }
        wireDiagTile(cardDiagConnectivity, diagConnOpenBtn, ConnectivityTestActivity::class.java) { runQuickConnectivityTest() }
    }

    private fun wireDiagTile(
        card: View?,
        openBtn: View?,
        destination: Class<*>,
        onRunInline: () -> Unit,
    ) {
        card?.setOnClickListener { v ->
            context?.let { c -> HapticHelper.perform(c, v, HapticHelper.HapticKind.TAP) }
            onRunInline()
        }
        card?.setOnLongClickListener { v ->
            launchActivity(v, destination)
            true
        }
        openBtn?.setOnClickListener { v -> launchActivity(v, destination) }
    }

    private fun launchActivity(view: View, destination: Class<*>) {
        val ctx = context ?: return
        HapticHelper.perform(ctx, view, HapticHelper.HapticKind.TAP)
        startActivity(Intent(ctx, destination))
    }

    // Forward taps on compact sparklines straight to the parent card instead of entering crosshair scrub mode.
    private fun attachCardChartTapForwarder(chart: LiveChartView?, card: View?) {
        if (chart == null || card == null) return
        val touchSlop = ViewConfiguration.get(chart.context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var moved = false
        chart.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    moved = false
                    card.isPressed = true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) > touchSlop) {
                        moved = true
                        card.isPressed = false
                    }
                }

                MotionEvent.ACTION_UP -> {
                    card.isPressed = false
                    if (!moved) card.performClick()
                }

                MotionEvent.ACTION_CANCEL -> {
                    card.isPressed = false
                }
            }
            true
        }
    }

    private fun refreshAllCards() {
        val running = DataStore.serviceState == BaseService.State.Connected
        if (running) ExitIp.ensure() else ExitIp.clear()
        updateStatusBanner()
        updateTestBarUi()
        updateExitCountryUi()
        refreshSubscriptionCard()
        refreshRunningModeCard()
        refreshAppProxyCard()
        refreshNetworkEgressCard()
        updateSpeedReadout()
        updateSpeedChart(running)
        updateCpuRamUi(running)
        refreshTrafficTotals()
        refreshSmartConnectCard()
        refreshHotspotShareCard()
    }

    private fun refreshSmartConnectCard() {
        val ctx = context ?: return
        val valueTv = smartConnectValue ?: return
        val subtitle = smartConnectSubtitle ?: return
        val badge = smartConnectBadge ?: return
        val icon = smartConnectIcon

        val accent = ExpressiveSettingsHelper.resolveAccentColor(ctx)
        val iconAccent = if (Theme.isMonochromeBlack(ctx)) Color.WHITE else accent
        val secondaryInk = ctx.getColorAttr(android.R.attr.textColorSecondary)
        val nestedBg = Theme.resolveNestedBoxBackground(ctx)
        val isNight = Theme.usingNightMode(ctx)
        val isAnyAmoled = Theme.isAnyAmoled(ctx) || Theme.isMonochromeBlack(ctx)

        icon?.setColorFilter(iconAccent)

        fun styleBadge(active: Boolean) {
            badge.setTextColor(if (active) iconAccent else secondaryInk)
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(6).toFloat()
                setColor(
                    if (active) ColorUtils.setAlphaComponent(iconAccent, if (isNight) 42 else 28)
                    else nestedBg
                )
                if (active) {
                    setStroke(dp2px(1), ColorUtils.setAlphaComponent(iconAccent, if (isAnyAmoled) 140 else 88))
                }
            }
        }

        val detail = cardSmartConnect?.findViewById<HomePanel>(R.id.home_smart_connect_subtitle_detail)
        val live = AutoSelectorClient.status.value
        if (live.phase != AutoSelectorStatus.PHASE_IDLE && live.selectorId > 0) {
            detail?.readings(listOf(
                getString(R.string.panel_alive) to "${live.membersAlive}/${live.membersTotal}",
                getString(R.string.panel_probed) to live.membersProbed.toString(),
                getString(R.string.panel_cooldown) to live.membersCooldown.toString(),
            ))
            valueTv.text = live.selectedName.ifBlank { getString(R.string.smart_connect_tile_auto) }
            subtitle.text = if (live.membersTotal > 0) {
                getString(R.string.smart_connect_tile_alive, live.membersAlive, live.membersTotal)
            } else {
                getString(R.string.smart_connect_badge_probing)
            }
            badge.text = if (live.corePhase == "probing" || live.phase == AutoSelectorStatus.PHASE_MEASURING) {
                getString(R.string.smart_connect_badge_probing)
            } else {
                getString(R.string.smart_connect_badge_active)
            }
            styleBadge(true)
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val snap = SmartConnectHelper.loadSnapshot()
            if (view == null) return@launch
            if (AutoSelectorClient.status.value != live) return@launch
            detail?.readings(listOf(
                getString(R.string.panel_profiles) to snap.serverCountInGroup.toString(),
                getString(R.string.panel_selectors) to snap.selectors.size.toString(),
                getString(R.string.panel_group) to snap.targetGroupName.ifBlank { "—" },
            ))
            val first = snap.selectors.firstOrNull { it.id == snap.selectedSelectorId } ?: snap.selectors.firstOrNull()
            if (first != null) {
                val isSelected = first.id == snap.selectedSelectorId
                valueTv.text = AutoSelectorTexts.shortName(first.displayName())
                subtitle.text = getString(if (isSelected) R.string.autosel_idle_hint else R.string.smart_connect_configure)
                badge.text = if (isSelected) {
                    getString(R.string.autosel_selected_badge)
                } else {
                    getString(R.string.smart_connect_badge_ready)
                }
                styleBadge(false)
            } else {
                valueTv.text = getString(R.string.smart_connect_tile_auto)
                subtitle.text = getString(R.string.smart_connect_tile_hint)
                badge.text = getString(R.string.smart_connect_badge_setup)
                styleBadge(false)
            }
        }
    }

    private fun activeTargetProfileId(): Long =
        DataStore.selectedProxy.takeIf { it > 0L } ?: DataStore.currentProfile

    private fun resolveErrorColor(ctx: Context, fallback: Int): Int =
        ctx.getColorAttr(androidx.appcompat.R.attr.colorError).takeIf { it != 0 } ?: fallback

    private fun updateStatusBanner() {
        val ctx = context ?: return
        val card = statusBannerCard ?: return
        val iconBox = statusIconBox ?: return
        val icon = statusIcon ?: return
        val progress = statusProgress
        val typeChip = statusTypeChip
        val subtitleTv = statusSubtitle ?: return

        val isNight = Theme.usingNightMode(ctx)
        val cardBg = Theme.resolveCardBackground(ctx)
        val strokeBase = Theme.resolveCardStrokeColor(ctx, selected = false)
        val strokeWidth = Theme.resolveCardStrokeWidthPx(ctx, selected = false).toInt().coerceAtLeast(1)

        val active = currentState == BaseService.State.Connected
        val transitional = currentState == BaseService.State.Connecting ||
            currentState == BaseService.State.Stopping

        val statusColor = ContextCompat.getColor(
            ctx,
            when {
                active -> R.color.material_green_500
                transitional -> R.color.material_amber_500
                else -> R.color.material_red_500
            },
        )

        card.setCardBackgroundColor(cardBg)
        card.strokeColor = strokeBase
        card.strokeWidth = strokeWidth

        val badgeFill = ColorUtils.setAlphaComponent(statusColor, if (isNight) 54 else 38)
        val iconInk = statusColor

        statusPowerBtn?.contentDescription = getString(
            if (currentState.canStop) R.string.disconnect else R.string.connect,
        )
        iconBox.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(badgeFill)
            setStroke(
                dp2px(1),
                ColorUtils.setAlphaComponent(statusColor, if (active || transitional) 190 else 145),
            )
        }
        val d = ResourcesCompat.getDrawable(resources, R.drawable.ic_power_settings_new_24, null)?.mutate()
        if (d != null) {
            DrawableCompat.setTint(d, iconInk)
            icon.setImageDrawable(d)
        }
        progress?.apply {
            visibility = if (transitional) View.VISIBLE else View.INVISIBLE
            setIndicatorColor(statusColor)
        }

        statusProfileLoadJob?.cancel()
        val targetId = activeTargetProfileId()
        if (targetId <= 0L) {
            typeChip?.isVisible = false
            statusEditBtn?.isVisible = false
            subtitleTv.text = getString(R.string.home_status_tap_to_select)
            updateLatencyBadge(ctx, null)
            return
        }
        statusProfileLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val entity = withContext(Dispatchers.IO) {
                SagerDatabase.proxyDao.getById(targetId)
            }
            val currentCtx = context ?: return@launch
            if (entity == null) {
                typeChip?.isVisible = false
                statusEditBtn?.isVisible = false
                subtitleTv.text = getString(R.string.home_status_tap_to_select)
                updateLatencyBadge(currentCtx, null)
                return@launch
            }
            statusEditBtn?.isVisible = true
            val liveSel = AutoSelectorClient.status.value
            val activeSmartServer = if (
                entity.type == "autoselector" &&
                liveSel.phase != AutoSelectorStatus.PHASE_IDLE &&
                liveSel.selectedName.isNotBlank()
            ) {
                liveSel.selectedName
            } else {
                null
            }
            subtitleTv.text = activeSmartServer ?: entity.cardTitle()
            val typeLabel = entity.displayType().trim()
            if (typeLabel.isNotEmpty()) {
                val chipAccent = if (Theme.isMonochromeBlack(currentCtx)) {
                    Color.WHITE
                } else {
                    ExpressiveSettingsHelper.resolveAccentColor(currentCtx)
                }
                typeChip?.isVisible = true
                typeChip?.text = typeLabel
                typeChip?.setTextColor(chipAccent)
                typeChip?.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(6).toFloat()
                    setColor(
                        ColorUtils.setAlphaComponent(
                            chipAccent,
                            if (Theme.usingNightMode(currentCtx)) 36 else 22,
                        ),
                    )
                    setStroke(
                        dp2px(1),
                        ColorUtils.setAlphaComponent(
                            chipAccent,
                            if (Theme.isAnyAmoled(currentCtx) || Theme.isMonochromeBlack(currentCtx)) 110 else 65,
                        ),
                    )
                }
            } else {
                typeChip?.isVisible = false
            }
            updateLatencyBadge(currentCtx, entity)
        }
    }

    private fun updateLatencyBadge(ctx: Context, entity: ProxyEntity?) {
        val modeTv = statusModeTag ?: return
        val secondaryInk = ctx.getColorAttr(android.R.attr.textColorSecondary)
        val displayLatency = if (currentState == BaseService.State.Connected && lastUrlTestLatencyMs > 0) {
            lastUrlTestLatencyMs
        } else {
            entity?.latency ?: 0
        }
        if (displayLatency == 0) {
            modeTv.isVisible = false
            return
        }
        val colorRes = when {
            displayLatency < 0 -> R.color.material_red_500
            displayLatency < 300 -> R.color.material_green_500
            displayLatency < 800 -> R.color.material_amber_500
            else -> R.color.material_red_500
        }
        val badgeInk = ContextCompat.getColor(ctx, colorRes)
        modeTv.isVisible = true
        modeTv.text = if (displayLatency > 0) {
            "$displayLatency ms"
        } else {
            getString(R.string.unavailable)
        }
        modeTv.setTextColor(badgeInk.takeIf { it != 0 } ?: secondaryInk)
        modeTv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(8).toFloat()
            setColor(Theme.resolveNestedBoxBackground(ctx))
        }
    }

    private fun updateTestBarUi() {
        val ctx = context ?: return
        val bar = statusTestBar ?: return
        val testIcon = statusTestIcon
        val testProgress = statusTestProgress
        val testText = statusTestText

        val isAnyAmoled = Theme.isAnyAmoled(ctx) || Theme.isMonochromeBlack(ctx)
        val accent = ExpressiveSettingsHelper.resolveAccentColor(ctx)
        val activeInk = if (Theme.isMonochromeBlack(ctx)) Color.WHITE else accent
        val primaryInk = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val secondaryInk = ctx.getColorAttr(android.R.attr.textColorSecondary)
        val nestedBg = Theme.resolveNestedBoxBackground(ctx)
        val connected = currentState == BaseService.State.Connected

        bar.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp2px(12).toFloat()
            setColor(nestedBg)
            if (isAnyAmoled) {
                setStroke(
                    dp2px(1),
                    ColorUtils.setAlphaComponent(
                        if (connected) activeInk else Theme.resolveCardStrokeColor(ctx, selected = false),
                        if (connected) 90 else 160,
                    ),
                )
            }
        }

        val testing = connectionTestJob?.isActive == true
        testIcon?.isVisible = !testing
        testProgress?.isVisible = testing
        testIcon?.setColorFilter(if (connected) activeInk else secondaryInk)
        testProgress?.setIndicatorColor(activeInk)

        val message: CharSequence = when (currentState) {
            BaseService.State.Connected -> when {
                testing -> getString(R.string.connection_test_testing)
                hasTestStatus && !lastTestStatusText.isNullOrBlank() -> lastTestStatusText!!
                else -> getString(R.string.vpn_connected)
            }
            BaseService.State.Connecting -> getString(R.string.connecting)
            BaseService.State.Stopping -> getString(R.string.stopping)
            else -> if (activeTargetProfileId() > 0L) {
                getString(R.string.home_status_ready_to_connect)
            } else {
                getString(R.string.home_status_tap_to_select)
            }
        }
        testText?.text = message
        testText?.setTextColor(if (connected) primaryInk else secondaryInk)
    }

    private fun updateExitCountryUi() {
        val exitTv = statusExitCountry ?: return
        val connected = currentState == BaseService.State.Connected
        val info = ExitIp.info?.takeIf { connected }
        val refreshing = connected && ExitIp.refreshing
        exitTv.alpha = if (refreshing) 0.5f else 1f
        if (info == null) {
            exitTv.text = "…"
            exitTv.contentDescription = null
            exitTv.isVisible = refreshing
        } else {
            val country = if (TestFormat.isCountryCode(info.countryCode)) {
                TestFormat.countryName(info.countryCode)
            } else {
                info.country
            }
            val flag = TestFormat.flag(info.countryCode)
            exitTv.text = if (flag.isEmpty()) country else "$flag\u00A0$country"
            exitTv.contentDescription = country
            exitTv.isVisible = true
        }
    }

    private fun runConnectionTest() {
        if (connectionTestJob?.isActive == true || currentState != BaseService.State.Connected) return
        val mainActivity = activity as? MainActivity ?: return
        hasTestStatus = true
        lastTestStatusText = getString(R.string.connection_test_testing)
        val clientTimeoutMs = StatsBar.computeClientUrlTestTimeoutMs(DataStore.urlTestTimeoutMs)
        connectionTestJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Main.immediate) {
            try {
                val elapsed = withTimeout(clientTimeoutMs) {
                    mainActivity.urlTest()
                }
                hasTestStatus = true
                if (elapsed > 0) {
                    lastUrlTestLatencyMs = elapsed
                    updateStatusBanner()
                }
                lastTestStatusText = if (elapsed == ProxyEntity.LATENCY_CONNECT_ONLY) {
                    getString(R.string.test_connect_ok)
                } else {
                    getString(
                        if (DataStore.testUrl.startsWith("https://")) {
                            R.string.connection_test_available
                        } else {
                            R.string.connection_test_available_http
                        },
                        elapsed,
                    )
                }
                ExitIp.refresh()
            } catch (_: TimeoutCancellationException) {
                hasTestStatus = true
                val timeoutText = getString(R.string.connection_test_timeout_error)
                val status = getString(R.string.connection_test_error, timeoutText)
                lastTestStatusText = status
                if (isAdded) snackbar(status).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logs.w(e)
                hasTestStatus = true
                val reason = e.readableMessage.ifBlank {
                    getString(R.string.connection_test_timeout_error)
                }
                val status = getString(R.string.connection_test_error, reason)
                lastTestStatusText = status
                if (isAdded) snackbar(status).show()
            } finally {
                connectionTestJob = null
                if (view != null) updateTestBarUi()
            }
        }
        updateTestBarUi()
    }

    private fun refreshRunningModeCard() {
        context ?: return
        val targetId = activeTargetProfileId()
        runningModeLoadJob?.cancel()
        runningModeLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val (route, warpEnabled) = withContext(Dispatchers.IO) {
                val runningRouteId = RouteManager.runningRouteId()
                val resolvedRoute = if (runningRouteId > 0L) {
                    RouteManager.get(runningRouteId)?.takeIf { !it.is_raw }
                } else {
                    val gid = if (targetId > 0L) SagerDatabase.proxyDao.getById(targetId)?.groupId ?: 0L else 0L
                    if (gid > 0L) RouteManager.routeFor(gid) else null
                } ?: RouteManager.current()
                resolvedRoute to DataStore.enableWarp
            }
            val currentCtx = context ?: return@launch
            val accent = ExpressiveSettingsHelper.resolveAccentColor(currentCtx)
            val activeInk = if (Theme.isMonochromeBlack(currentCtx)) Color.WHITE else accent

            val routeTitle = route.name.trim().ifEmpty { getString(R.string.group_default_name) }
            pillRuleText?.text = routeTitle
            pillRuleText?.setTextColor(currentCtx.getColorAttr(android.R.attr.textColorPrimary))
            routeIcon?.setColorFilter(activeInk)

            val outboundLabel = when (route.default_outbound_id) {
                OutboundIds.DIRECT -> getString(R.string.home_route_direct)
                OutboundIds.BLOCK -> getString(R.string.home_route_block)
                else -> getString(R.string.route_proxy)
            }
            routeModeBadge?.apply {
                text = outboundLabel
                setTextColor(currentCtx.getColorAttr(android.R.attr.textColorSecondary))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(7).toFloat()
                    setColor(Theme.resolveNestedBoxBackground(currentCtx))
                }
            }

            val activeRules = route.rules.filter { !it.disabled && !it.isEmpty() }
            val activeRuleCount = activeRules.size
            val disabledCount = route.rules.count { it.disabled }
            val totalRules = activeRuleCount + disabledCount
            cardRouting?.findViewById<android.widget.ProgressBar>(R.id.home_route_ring)?.apply {
                max = totalRules.coerceAtLeast(1)
                progress = activeRuleCount
            }
            cardRouting?.findViewById<TextView>(R.id.home_route_ratio)?.text = when {
                totalRules == 0 -> "\u2014"
                totalRules < 1000 -> "$activeRuleCount/$totalRules"
                else -> java.text.NumberFormat.getPercentInstance().format(activeRuleCount.toDouble() / totalRules)
            }
            cardRouting?.findViewById<HomePanel>(R.id.home_panel_rules)?.rows(
                activeRules.take(2).mapIndexed { i, rule ->
                    val action = rule.effectiveAction()
                    val destination = when {
                        action == "hijack-dns" -> "DNS"
                        action == "reject" -> getString(R.string.home_route_block)
                        action != "route" -> action
                        rule.outbound_id == OutboundIds.DIRECT -> getString(R.string.home_route_direct)
                        rule.outbound_id == OutboundIds.PROXY -> getString(R.string.route_proxy)
                        rule.outbound_id == OutboundIds.WARP_BYPASS -> "WARP bypass"
                        else -> "#${rule.outbound_id}"
                    }
                    rule.name.ifBlank { getString(R.string.panel_rule, i + 1) } to destination
                }
            )
            cardRouting?.findViewById<HomePanel>(R.id.home_route_detail)?.readings(listOf(
                getString(R.string.home_hotspot_active) to activeRuleCount.toString(),
                getString(R.string.home_status_disabled) to disabledCount.toString(),
                getString(R.string.home_fallback) to (outboundLabel + if (warpEnabled) " · WARP" else ""),
            ))
            val ruleSummary = if (activeRuleCount > 0) {
                getString(if (activeRuleCount == 1) R.string.home_one_rule else R.string.home_route_rules_short, activeRuleCount)
            } else {
                getString(R.string.home_route_default_only)
            }
            routeSummaryText?.text = if (warpEnabled) "$ruleSummary · WARP" else ruleSummary
        }
    }

    private fun refreshNetworkEgressCard() {
        val appCtx = context?.applicationContext ?: return
        val targetId = activeTargetProfileId()
        networkEgressLoadJob?.cancel()
        networkEgressLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val entity = if (targetId > 0L) {
                    SagerDatabase.proxyDao.getById(targetId)
                } else {
                    null
                }
                val cm = appCtx.getSystemService(ConnectivityManager::class.java)
                val snapshot = cm?.let { runCatching { NetworkInterfacesRepository(it).collect() }.getOrNull() }
                entity to snapshot
            }
            val ctx = context ?: return@launch
            val entity = loaded.first
            val snapshot = loaded.second
            val picked = snapshot?.let(::selectPrimaryLocalIp)
            val secondary = ctx.getColorAttr(android.R.attr.textColorSecondary)

            if (picked != null) {
                val iface = picked.first
                val kindLabel = when (iface.kind) {
                    InterfaceKind.WIFI -> getString(R.string.home_iface_wifi)
                    InterfaceKind.ETHERNET -> getString(R.string.home_iface_ethernet)
                    InterfaceKind.CELLULAR -> getString(R.string.home_iface_cellular)
                    InterfaceKind.VPN -> getString(R.string.home_iface_vpn)
                    InterfaceKind.OTHER -> getString(R.string.home_iface_other)
                }
                networkLatencyText?.isVisible = true
                networkLatencyText?.text = kindLabel
                networkLatencyText?.setTextColor(secondary)
                networkLatencyText?.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp2px(6).toFloat()
                    setColor(Theme.resolveNestedBoxBackground(ctx))
                }
            } else {
                networkLatencyText?.isVisible = false
            }

            val exitInfo = ExitIp.info?.takeIf { currentState == BaseService.State.Connected && ExitIp.isLookupEnabled() }
            if (currentState == BaseService.State.Connected && ExitIp.isLookupEnabled() && exitInfo == null && !ExitIp.refreshing) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastExitIpRetryElapsedMs >= 10_000L) {
                    lastExitIpRetryElapsedMs = now
                    ExitIp.ensure()
                }
            }
            val localIp = picked?.second?.address?.substringBefore('%')
            fun address(value: String?) = when {
                value.isNullOrBlank() -> "—"
                isNetworkIpMasked -> MASKED_IP
                else -> value.substringBefore('%')
            }
            val link = picked?.first
            val ipv6 = picked?.second?.ipv6 == true
            val gateway = link?.routes?.firstOrNull {
                it.destination.prefixLength == 0 && it.destination.ipv6 == ipv6 && !it.gateway.isNullOrBlank()
            }?.gateway
            val dns = link?.dns?.firstOrNull { it.contains(':') == ipv6 } ?: link?.dns?.firstOrNull()
            cardNetworkEgress?.findViewById<HomeDetailRow>(R.id.home_link_detail)?.bind(
                getString(R.string.home_gateway) to address(gateway),
                "DNS" to address(dns),
                "MTU" to (link?.mtu?.toString() ?: "—"),
            )
            val displayLocalIp = if (isNetworkIpMasked && localIp != null) MASKED_IP else localIp

            if (exitInfo != null) {
                val flag = TestFormat.flag(exitInfo.countryCode)
                val countryName = if (TestFormat.isCountryCode(exitInfo.countryCode)) {
                    TestFormat.countryName(exitInfo.countryCode)
                } else {
                    exitInfo.country
                }
                val showIp = ExitIp.showsIp()
                if (showIp) {
                    val exitIpRaw = exitInfo.ip.ifBlank { exitInfo.country }
                    val exitIpStr = if (isNetworkIpMasked && exitInfo.ip.isNotBlank()) MASKED_IP else exitIpRaw
                    networkIpText?.text = exitIpStr
                    networkMetaText?.showNetworkMeta((if (flag.isBlank()) "" else "$flag\u00a0") + when {
                        picked != null && displayLocalIp != null && countryName.isNotEmpty() ->
                            "$countryName · ${picked.first.name} ($displayLocalIp)"
                        countryName.isNotEmpty() -> countryName
                        picked != null && displayLocalIp != null -> "${picked.first.name} ($displayLocalIp)"
                        else -> getString(R.string.home_network)
                    })
                } else {
                    val label = countryName.ifBlank { getString(R.string.home_network) }
                    networkIpText?.text = if (flag.isBlank()) label else "$flag\u00a0$label"
                    networkMetaText?.showNetworkMeta(when {
                        picked != null && displayLocalIp != null -> "${picked.first.name} ($displayLocalIp)"
                        else -> getString(R.string.home_network)
                    })
                }
                return@launch
            }

            val storedIpOut = entity?.ipOut?.trim()?.takeIf {
                currentState == BaseService.State.Connected &&
                    ExitIp.isLookupEnabled() &&
                    targetId == activeTargetProfileId() &&
                    !ExitIp.refreshing &&
                    it.isNotEmpty()
            }
            if (storedIpOut != null) {
                val country = entity.testCountry?.trim().orEmpty()
                val flagPrefix = if (country.length == 2 && country.all { it in 'A'..'Z' || it in 'a'..'z' }) {
                    "${ProxyEntity.countryFlag(country)}\u00A0"
                } else {
                    ""
                }
                if (ExitIp.showsIp()) {
                    val shownStoredIp = if (isNetworkIpMasked) MASKED_IP else storedIpOut
                    networkIpText?.text = shownStoredIp
                    networkMetaText?.showNetworkMeta(flagPrefix + if (picked != null && displayLocalIp != null) {
                        "${picked.first.name} · $displayLocalIp"
                    } else {
                        country.ifEmpty { getString(R.string.home_network) }
                    })
                } else {
                    val countryLabel = country.takeIf { it.isNotEmpty() }?.let {
                        if (TestFormat.isCountryCode(it)) TestFormat.countryName(it) else it
                    } ?: getString(R.string.home_network)
                    networkIpText?.text = flagPrefix + countryLabel
                    networkMetaText?.showNetworkMeta(if (picked != null && displayLocalIp != null) {
                        "${picked.first.name} · $displayLocalIp"
                    } else {
                        getString(R.string.home_network)
                    })
                }
                return@launch
            }

            if (picked != null && displayLocalIp != null) {
                networkIpText?.text = displayLocalIp
                networkMetaText?.showNetworkMeta(picked.second.prefixLength?.let {
                    "${picked.first.name} · /$it"
                } ?: picked.first.name)
            } else {
                networkIpText?.text = getString(R.string.not_connected)
                networkMetaText?.showNetworkMeta(getString(R.string.home_local_ip_none))
            }
        }
    }

    private fun selectPrimaryLocalIp(snapshot: NetworkInterfacesSnapshot): Pair<NetworkInterfaceInfo, InterfaceIp>? {
        val activeName = snapshot.activeNetwork?.interfaceName
        fun usableIp(iface: NetworkInterfaceInfo, wantIpv4: Boolean): InterfaceIp? =
            iface.addresses.firstOrNull { ip ->
                val raw = ip.address.substringBefore('%')
                val isV4 = !ip.ipv6
                isV4 == wantIpv4 &&
                    !raw.startsWith("127.") &&
                    !raw.startsWith("169.254.") &&
                    !raw.startsWith("fe80:", ignoreCase = true) &&
                    raw != "::1"
            }

        fun rank(iface: NetworkInterfaceInfo): Int = when {
            !iface.isVpn && iface.name == activeName -> 0
            !iface.isVpn && iface.isDefaultRoute -> 1
            !iface.isVpn && iface.kind == InterfaceKind.WIFI -> 2
            !iface.isVpn && iface.kind == InterfaceKind.ETHERNET -> 3
            !iface.isVpn && iface.hotspot == HotspotKind.CONFIRMED -> 4
            !iface.isVpn && iface.kind == InterfaceKind.CELLULAR -> 5
            !iface.isVpn -> 6
            else -> 7
        }

        val candidates = snapshot.interfaces
            .filter { it.up != false && !it.loopback }
            .sortedWith(compareBy<NetworkInterfaceInfo> { rank(it) }.thenBy { it.name })

        for (iface in candidates) {
            usableIp(iface, wantIpv4 = true)?.let { return iface to it }
        }
        for (iface in candidates) {
            usableIp(iface, wantIpv4 = false)?.let { return iface to it }
        }
        return null
    }

    private fun refreshAppProxyCard() {
        context ?: return
        val badgeTv = appProxyBadge
        val modeTv = appProxyModeText
        val metaTv = appProxyMetaText
        viewLifecycleOwner.lifecycleScope.launch {
            val (enabled, bypass, saved) = withContext(Dispatchers.IO) {
                val packages = DataStore.individual.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
                val installed = if (packages.isEmpty()) 0 else {
                    val apps = io.nekohasekai.sagernet.utils.PackageCache.snapshot().installedApps
                    packages.count { it in apps }
                }
                Triple(DataStore.proxyApps, DataStore.bypass, packages.size to installed)
            }
            val (total, count) = saved
            val currentCtx = context ?: return@launch
            val isAnyAmoled = Theme.isAnyAmoled(currentCtx) || Theme.isMonochromeBlack(currentCtx)
            val accent = ExpressiveSettingsHelper.resolveAccentColor(currentCtx)
            val primaryInk = currentCtx.getColorAttr(android.R.attr.textColorPrimary)
            val secondaryInk = currentCtx.getColorAttr(android.R.attr.textColorSecondary)
            val activeInk = if (Theme.isMonochromeBlack(currentCtx)) Color.WHITE else accent

            badgeTv?.text = getString(
                when {
                    !enabled -> R.string.hotspot_share_status_off
                    count == 0 -> R.string.apps_none
                    else -> R.string.home_hotspot_active
                },
            )
            badgeTv?.setTextColor(if (enabled) activeInk else secondaryInk)
            badgeTv?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(6).toFloat()
                setColor(
                    if (enabled) {
                        ColorUtils.setAlphaComponent(activeInk, if (Theme.usingNightMode(currentCtx)) 42 else 28)
                    } else {
                        Theme.resolveNestedBoxBackground(currentCtx)
                    },
                )
                if (enabled) {
                    setStroke(dp2px(1), ColorUtils.setAlphaComponent(activeInk, if (isAnyAmoled) 140 else 88))
                }
            }

            modeTv?.text = when {
                !enabled -> getString(R.string.home_app_proxy_all)
                bypass -> getString(R.string.home_app_proxy_bypass)
                else -> getString(R.string.home_app_proxy_only)
            }
            modeTv?.setTextColor(primaryInk)

            cardAppProxy?.findViewById<HomePanel>(R.id.home_app_proxy_meta_text_detail)?.readings(listOf(
                getString(R.string.panel_saved) to total.toString(),
                getString(R.string.panel_installed) to count.toString(),
                getString(R.string.panel_missing) to (total - count).toString(),
            ))
            metaTv?.text = if (enabled) {
                getString(if (count == 1) R.string.home_one_app else R.string.home_app_proxy_count, count)
            } else {
                getString(R.string.home_app_proxy_all_sub)
            }
        }
    }

    private data class HotspotCardSnapshot(
        val shareState: ShareState,
        val hotspotEnabled: Boolean,
        val preference: SharePreference,
        val lanOpen: Boolean,
        val port: Int,
        val hasAuth: Boolean,
        val inboundUser: String,
        val gatewayEnabled: Boolean,
        val gatewayStatus: HotspotGatewayStatus,
        val gatewayPort: Int,
    )

    private fun refreshHotspotShareCard() {
        context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                HotspotShareStateStore.reconcileIfServiceDead(TetherWatchService.isRunningOrStarting())
                val gw = HotspotGatewayState.snapshot()
                HotspotCardSnapshot(
                    shareState = HotspotShareStateStore.snapshot(),
                    hotspotEnabled = DataStore.hotspotShareEnabled,
                    preference = SharePreference.fromCode(DataStore.hotspotShareMethod),
                    lanOpen = DataStore.allowLanAccess,
                    port = DataStore.inboundSocksPort,
                    hasAuth = DataStore.inboundAuth,
                    inboundUser = DataStore.inboundUser,
                    gatewayEnabled = DataStore.hotspotGatewayEnabled,
                    gatewayStatus = gw.status,
                    gatewayPort = gw.port,
                )
            }
            val currentCtx = context ?: return@launch
            val state = loaded.shareState
            val iconView = hotspotIcon ?: return@launch
            val subtitleTv = hotspotSubtitle ?: return@launch
            val badgeTv = hotspotBadge ?: return@launch
            val chevron = hotspotChevron

            val isNight = Theme.usingNightMode(currentCtx)
            val isAnyAmoled = Theme.isAnyAmoled(currentCtx) || Theme.isMonochromeBlack(currentCtx)
            val accent = ExpressiveSettingsHelper.resolveAccentColor(currentCtx)
            val primaryInk = currentCtx.getColorAttr(android.R.attr.textColorPrimary)
            val secondaryInk = currentCtx.getColorAttr(android.R.attr.textColorSecondary)
            val errorColor = resolveErrorColor(currentCtx, accent)

            fun methodLabel(method: ShareMethod): String = when (method) {
                ShareMethod.SHIZUKU -> getString(R.string.hotspot_share_tile_method_shizuku)
                ShareMethod.ROOT -> getString(R.string.hotspot_share_tile_method_root)
                ShareMethod.LAN_PROXY -> getString(R.string.hotspot_share_tile_method_proxy)
            }

            val configuredMode = when (loaded.preference) {
                SharePreference.AUTO -> getString(R.string.home_hotspot_method_auto)
                SharePreference.SHIZUKU -> getString(R.string.hotspot_share_tile_method_shizuku)
                SharePreference.ROOT -> getString(R.string.hotspot_share_tile_method_root)
                SharePreference.LAN_PROXY -> getString(R.string.hotspot_share_tile_method_proxy)
            }

            val activeMethod = (state as? ShareState.Active)?.method
            val heroMode = LanSharingLogics.resolveHeroBannerMode(loaded.lanOpen, activeMethod)
            val anySharingActive = heroMode != LanSharingLogics.HeroBannerMode.INACTIVE
            val isStarting = state is ShareState.Starting
            val isFailure = state is ShareState.Error || state is ShareState.Stopped

            val authShort = if (loaded.hasAuth) {
                getString(R.string.lan_sharing_auth_enabled, loaded.inboundUser.ifBlank { "***" })
            } else {
                getString(R.string.lan_sharing_auth_none)
            }

            subtitleTv.text = when {
                state is ShareState.Active && !loaded.lanOpen ->
                    getString(R.string.home_hotspot_sharing_via, methodLabel(state.method))
                isStarting -> getString(R.string.hotspot_share_status_starting)
                else -> getString(R.string.lan_sharing_status_sub, loaded.port, authShort)
            }

            badgeTv.text = when {
                heroMode == LanSharingLogics.HeroBannerMode.BOTH_ACTIVE && activeMethod != null ->
                    getString(R.string.lan_hero_both_active_badge, activeMethod.code.uppercase())
                state is ShareState.Active ->
                    getString(R.string.hotspot_share_status_active, methodLabel(state.method))
                isStarting -> getString(R.string.hotspot_share_status_starting)
                state is ShareState.Error -> getString(R.string.home_hotspot_error)
                state is ShareState.Stopped -> getString(R.string.home_hotspot_stopped)
                loaded.lanOpen -> getString(R.string.lan_sharing_status_running)
                loaded.hotspotEnabled || loaded.gatewayEnabled -> getString(R.string.home_hotspot_standby)
                else -> getString(R.string.hotspot_share_status_off)
            }

            val offLabel = getString(R.string.hotspot_share_status_off)
            hotspotChipModeValue?.text = when {
                state is ShareState.Active -> methodLabel(state.method)
                loaded.hotspotEnabled -> configuredMode
                else -> offLabel
            }
            hotspotChipPortValue?.text = if (loaded.lanOpen) ":${loaded.port}" else offLabel
            hotspotChipLanValue?.text = if (loaded.gatewayEnabled) {
                if (loaded.gatewayStatus == HotspotGatewayStatus.FOUND && loaded.gatewayPort > 0) {
                    ":${loaded.gatewayPort}"
                } else {
                    getString(R.string.home_hotspot_active)
                }
            } else {
                offLabel
            }

            val highlightColor = when {
                isFailure -> errorColor
                anySharingActive -> if (Theme.isMonochromeBlack(currentCtx)) Color.WHITE else accent
                else -> secondaryInk
            }
            val badgeFill = when {
                anySharingActive || isFailure ->
                    ColorUtils.setAlphaComponent(highlightColor, if (isNight) 42 else 28)
                else -> Theme.resolveNestedBoxBackground(currentCtx)
            }
            val iconInk = when {
                anySharingActive || isFailure -> highlightColor
                else -> primaryInk
            }

            ResourcesCompat.getDrawable(resources, R.drawable.ic_hardware_router, null)?.let { raw ->
                iconView.setImageDrawable(
                    ExpressiveSettingsHelper.createMaskedIcon(
                        currentCtx,
                        raw,
                        badgeFill,
                        iconInk,
                        sizeDp = 34,
                        iconSizeDp = 17,
                        shape = ExpressiveShape.SQUIRCLE,
                    ),
                )
            }

            badgeTv.setTextColor(highlightColor)
            badgeTv.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp2px(7).toFloat()
                setColor(badgeFill)
                if (anySharingActive || isFailure) {
                    setStroke(dp2px(1), ColorUtils.setAlphaComponent(highlightColor, if (isAnyAmoled) 150 else 96))
                }
            }

            chevron?.drawable?.mutate()?.let { d ->
                DrawableCompat.setTint(d, ColorUtils.setAlphaComponent(secondaryInk, 185))
                chevron.setImageDrawable(d)
            }
        }
    }

    private fun refreshSubscriptionCard() {
        val targetId = activeTargetProfileId()
        subscriptionLoadJob?.cancel()
        subscriptionLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val group = if (targetId > 0L) {
                    SagerDatabase.proxyDao.getById(targetId)?.groupId
                        ?.takeIf { it > 0L }
                        ?.let { SagerDatabase.groupDao.getById(it) }
                } else {
                    null
                } ?: SagerDatabase.groupDao.getById(DataStore.currentGroupId())
                    ?: SagerDatabase.groupDao.allGroups().firstOrNull()
                val memberCount = group?.let { SagerDatabase.proxyDao.countByGroup(it.id).toInt() } ?: 0
                group to memberCount
            }
            val ctx = context ?: return@launch
            val card = cardSubscription ?: return@launch
            val subGroup = loaded.first
            val memberCount = loaded.second
            currentSubGroupId = subGroup?.id ?: 0L
            if (subGroup == null) {
                portalUri = null
                subPortalBtn?.isVisible = false
                subQuotaContainer?.isVisible = false
                card.isVisible = false
                return@launch
            }

            val info = subGroup.subInfo
            val hasSubMeta = subGroup.isSubscription && info.valid
            val now = System.currentTimeMillis() / 1000L
            val accent = ExpressiveSettingsHelper.resolveAccentColor(ctx)
            val primaryInk = ctx.getColorAttr(android.R.attr.textColorPrimary)
            val secondaryInk = ctx.getColorAttr(android.R.attr.textColorSecondary)
            val errorColor = resolveErrorColor(ctx, accent)

            subIcon?.setImageResource(
                if (subGroup.isSubscription) {
                    R.drawable.ic_baseline_link_24
                } else {
                    R.drawable.ic_baseline_folder_open_24
                },
            )
            subIcon?.setColorFilter(if (Theme.isMonochromeBlack(ctx)) Color.WHITE else accent)

            val groupName = subGroup.displayName()
            val provider = if (hasSubMeta) {
                info.title.trim().takeIf { it.isNotEmpty() && it != groupName }
            } else {
                null
            }
            subTitleText?.text = if (provider == null) {
                groupName
            } else {
                SpannableStringBuilder(groupName).append(" · ")
                    .append(provider, ForegroundColorSpan(secondaryInk), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }

            val countLabel = getString(R.string.home_group_profiles_count, memberCount)
            subExpiryText?.isVisible = true
            when {
                hasSubMeta && info.expire > 0L -> {
                    val urgent = (info.expire - now) / 86400L <= 3L
                    subExpiryText?.text = "${SubscriptionInfoCard.expiryText(ctx, info.expire, now)} · $countLabel"
                    subExpiryText?.setTextColor(if (urgent) errorColor else secondaryInk)
                }
                subGroup.isSubscription -> {
                    subExpiryText?.text = "${getString(R.string.home_group_label_subscription)} · $countLabel"
                    subExpiryText?.setTextColor(secondaryInk)
                }
                else -> {
                    subExpiryText?.text = "${getString(R.string.home_group_label_local)} · $countLabel"
                    subExpiryText?.setTextColor(secondaryInk)
                }
            }

            portalUri = if (hasSubMeta) parseHttpUri(info.webUrl) else null
            subPortalBtn?.isVisible = portalUri != null

            subRefillText?.apply {
                isVisible = hasSubMeta && info.refill > 0L
                if (isVisible) text = getString(R.string.subinfo_traffic_resets_on, SubscriptionInfoCard.displayTime(info.refill))
            }
            val showQuota = hasSubMeta && info.hasQuota
            subQuotaContainer?.isVisible = showQuota
            if (showQuota) {
                val percent = info.percentUsed.toInt().coerceIn(0, 100)
                val barProgress = if (info.total > 0L) {
                    if (info.used > 0L && percent == 0) 2 else percent
                } else {
                    100
                }
                subProgressBar?.setProgressCompat(barProgress, false)
                subProgressBar?.setIndicatorColor(
                    if (info.isExpired(now) || (info.total > 0L && percent >= 90)) errorColor else accent,
                )
                subProgressBar?.trackColor = ColorUtils.setAlphaComponent(primaryInk, 0x1F)

                val usedStr = SubscriptionInfoCard.readableSize(info.used)
                subQuotaText?.text = if (info.total > 0L) {
                    getString(R.string.subinfo_quota, usedStr, SubscriptionInfoCard.readableSize(info.total), percent)
                } else {
                    getString(R.string.subinfo_quota_unlimited, usedStr)
                }

                val remStr = if (info.total > 0L) SubscriptionInfoCard.readableSize(info.remaining) else "∞"
                subRemainingText?.text = getString(R.string.home_sub_remaining, remStr)
            }

            card.isVisible = true
        }
    }

    private fun parseHttpUri(raw: String): Uri? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val uri = Uri.parse(text)
        return uri.takeIf {
            val scheme = it.scheme?.lowercase()
            (scheme == "http" || scheme == "https") && !it.host.isNullOrEmpty()
        }
    }

    private fun refreshTrafficTotals() {
        val targetId = activeTargetProfileId()
        trafficLoadJob?.cancel()
        trafficLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val (rxSum, txSum) = if (targetId <= 0L) {
                0L to 0L
            } else {
                withContext(Dispatchers.IO) {
                    val entity = SagerDatabase.proxyDao.getById(targetId)
                    (entity?.rx?.coerceAtLeast(0L) ?: 0L) to (entity?.tx?.coerceAtLeast(0L) ?: 0L)
                }
            }
            if (view == null) return@launch
            recordedRx = rxSum
            recordedTx = txSum
            updateTrafficTotalsUi()
        }
    }

    private fun withSmallUnit(value: String): CharSequence {
        val unit = value.indexOfLast { it.isDigit() } + 1
        if (unit <= 0 || unit == value.length) return value
        return SpannableStringBuilder(value).apply {
            setSpan(android.text.style.RelativeSizeSpan(0.72f), unit, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            context?.let { ctx ->
                setSpan(ForegroundColorSpan(ctx.getColorAttr(android.R.attr.textColorSecondary)),
                    unit, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private fun updateSpeedReadout() {
        val ctx = context ?: return
        val upRate = latestSpeed.txRateProxy.coerceAtLeast(0L) + latestSpeed.txRateDirect.coerceAtLeast(0L)
        val downRate = latestSpeed.rxRateProxy.coerceAtLeast(0L) + latestSpeed.rxRateDirect.coerceAtLeast(0L)
        val upStr = ctx.getString(R.string.speed, Formatter.formatFileSize(ctx, upRate))
        val downStr = ctx.getString(R.string.speed, Formatter.formatFileSize(ctx, downRate))
        speedHeader?.showRates(withSmallUnit(downStr), withSmallUnit(upStr))
    }

    private fun updateCpuRamUi(running: Boolean) {
        cpuChart?.let {
            it.running = running
            it.invalidate()
        }
        ramChart?.let {
            it.running = running
            it.invalidate()
        }
        connChart?.let {
            it.running = running
            it.invalidate()
        }

        val cpuTv = cpuValueText
        val ramTv = ramValueText
        val connTv = connValueText
        val zeroBytes = context?.let { Formatter.formatFileSize(it, 0L) } ?: (bytesAxis?.format(0.0) ?: "0 B")
        val series = LiveHistory.series
        val last = if (running && series.size > 0 && SystemClock.elapsedRealtime() - series.latestTime <= STALE_MS) {
            series.size - 1
        } else {
            -1
        }
        fun summary(card: View?, id: Int, field: Int, format: (Double) -> String) {
            val panel = card?.findViewById<HomePanel>(id) ?: return
            if (!panel.isVisible || !card.isAttachedToWindow) return
            val sample = if (last >= 0) HomeRates.summary(series, field, SystemClock.elapsedRealtime()) else null
            panel.readings(listOf(
                getString(R.string.panel_mean) to (sample?.first?.let(format) ?: "—"),
                getString(R.string.panel_peak) to (sample?.second?.let(format) ?: "—"),
            ))
        }
        summary(cardCpuChart, R.id.home_panel_cpu, LiveStatsBatch.CPU) { percentAxis.format(it) }
        summary(cardRamChart, R.id.home_panel_ram, LiveStatsBatch.MEMORY) { bytesAxis?.format(it) ?: "—" }
        summary(cardConnChart, R.id.home_panel_connections, LiveStatsBatch.CONNECTIONS) { it.toInt().toString() }
        if (last < 0) {
            cpuTv?.text = "—"
            ramTv?.text = "—"
            connTv?.text = "—"
            return
        }

        val cpu = series.value(LiveStatsBatch.CPU, last)
        cpuTv?.text = if (cpu.isNaN()) "—" else withSmallUnit(percentAxis.format(cpu.toDouble()))

        val mem = series.value(LiveStatsBatch.MEMORY, last)
        ramTv?.text = if (mem.isNaN()) "—" else withSmallUnit(bytesAxis?.format(mem.toDouble()) ?: zeroBytes)

        val connRaw = series.value(LiveStatsBatch.CONNECTIONS, last)
        connTv?.text = if (connRaw.isNaN()) "—" else connRaw.toInt().coerceAtLeast(0).toString()
    }

    private fun updateTrafficTotalsUi() {
        val ctx = context ?: return
        val targetId = activeTargetProfileId()
        val isActiveRunningProfile = DataStore.serviceState.connected &&
            targetId > 0L &&
            targetId == DataStore.currentProfile
        val sessionDl = if (isActiveRunningProfile) latestSpeed.rxTotal.coerceAtLeast(0L) else 0L
        val sessionUl = if (isActiveRunningProfile) latestSpeed.txTotal.coerceAtLeast(0L) else 0L
        val totalDl = maxOf(recordedRx, sessionDl)
        val totalUl = maxOf(recordedTx, sessionUl)

        trafficRing?.setTraffic(totalDl, totalUl)

        val (ulVal, ulUnit) = splitFormattedSize(ctx, totalUl)
        val (dlVal, dlUnit) = splitFormattedSize(ctx, totalDl)
        trafficUpValue?.text = ulVal
        trafficUpUnit?.text = ulUnit
        trafficDownValue?.text = dlVal
        trafficDownUnit?.text = dlUnit
        val (totalVal, totalUnit) = splitFormattedSize(ctx, totalDl + totalUl)
        trafficTotalValue?.text = totalVal
        trafficTotalUnit?.text = totalUnit
    }

    private fun splitFormattedSize(context: Context, bytes: Long): Pair<String, String> {
        val formatted = Formatter.formatFileSize(context, bytes.coerceAtLeast(0L)).trim()
        val idx = formatted.lastIndexOf(' ')
        return if (idx in 1 until formatted.lastIndex) {
            formatted.substring(0, idx).trim() to formatted.substring(idx + 1).trim()
        } else {
            formatted to ""
        }
    }

    private fun updateSpeedChart(running: Boolean) {
        val chart = speedChart ?: return
        chart.running = running
        chart.invalidate()
    }

    private fun startLivePollLoop() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AutoSelectorClient.status.collect {
                        refreshSmartConnectCard()
                        updateStatusBanner()
                    }
                }
                while (true) {
                    val service = (activity as? MainActivity)?.connection?.service
                    if (service != null) {
                        val batch = withContext(Dispatchers.IO) {
                            try {
                                service.liveStats(LiveHistory.session, LiveHistory.serial)
                            } catch (_: RemoteException) {
                                null
                            } catch (e: Exception) {
                                Logs.w(e)
                                null
                            }
                        }
                        if (batch != null) LiveHistory.merge(batch)
                    }
                    val running = DataStore.serviceState == BaseService.State.Connected
                    updateSpeedChart(running)
                    updateCpuRamUi(running)
                    delay(LIVE_POLL_MS)
                }
            }
        }
    }

    private fun attachHeaderActions(headerRoot: LinearLayout?, ctx: Context) {
        headerRoot ?: return
        if (headerRoot.findViewById<View>(R.id.home_header_add_btn) != null) return

        val isNight = Theme.usingNightMode(ctx)
        val pillSize = dp2px(36)
        val pillBg = Theme.resolveCardBackground(ctx)
        val pillStroke = Theme.resolveCardStrokeColor(ctx, selected = false)
        val strokePx = Theme.resolveCardStrokeWidthPx(ctx, selected = false).toInt().coerceAtLeast(1)
        val textPrimary = ctx.getColorAttr(android.R.attr.textColorPrimary)
        val rippleColor = ColorUtils.setAlphaComponent(textPrimary, if (isNight) 38 else 28)

        headerRoot.addView(
            View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
            },
        )

        val addBtn = createHeaderPillButton(
            ctx = ctx,
            id = R.id.home_header_add_btn,
            iconRes = R.drawable.ic_action_note_add,
            descRes = R.string.add_profile,
            pillSize = pillSize,
            pillBg = pillBg,
            pillStroke = pillStroke,
            strokePx = strokePx,
            iconTint = textPrimary,
            rippleColor = rippleColor,
            marginStartPx = 0,
        ).apply {
            setOnClickListener { v ->
                context?.let { HapticHelper.perform(it, v, HapticHelper.HapticKind.TAP) }
                showAddConfigMenu(v)
            }
        }

        val moreBtn = createHeaderPillButton(
            ctx = ctx,
            id = R.id.home_header_more_btn,
            iconRes = R.drawable.ic_baseline_more_vert_24,
            descRes = R.string.profiles_more_options,
            pillSize = pillSize,
            pillBg = pillBg,
            pillStroke = pillStroke,
            strokePx = strokePx,
            iconTint = textPrimary,
            rippleColor = rippleColor,
            marginStartPx = dp2px(8),
        ).apply {
            setOnClickListener { v ->
                context?.let { HapticHelper.perform(it, v, HapticHelper.HapticKind.TAP) }
                showHomeMoreMenu(v)
            }
        }

        headerRoot.addView(createHeaderPillButton(
            ctx, R.id.home_edit_layout, R.drawable.ic_image_edit, R.string.home_customize,
            pillSize, pillBg, pillStroke, strokePx, textPrimary, rippleColor, 0,
        ))
        (addBtn.layoutParams as LinearLayout.LayoutParams).marginStart = dp2px(8)
        headerRoot.addView(addBtn)
        headerRoot.addView(moreBtn)
    }

    private fun createHeaderPillButton(
        ctx: Context,
        id: Int,
        iconRes: Int,
        descRes: Int,
        pillSize: Int,
        pillBg: Int,
        pillStroke: Int,
        strokePx: Int,
        iconTint: Int,
        rippleColor: Int,
        marginStartPx: Int,
    ): FrameLayout {
        val bgShape = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(pillBg)
            setStroke(strokePx, pillStroke)
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(iconTint)
        }
        return FrameLayout(ctx).apply {
            this.id = id
            layoutParams = LinearLayout.LayoutParams(pillSize, pillSize).apply {
                marginStart = marginStartPx
            }
            isClickable = true
            isFocusable = true
            contentDescription = ctx.getString(descRes)
            background = RippleDrawable(ColorStateList.valueOf(rippleColor), bgShape, mask)
            addView(
                ImageView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dp2px(18), dp2px(18), Gravity.CENTER)
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(iconTint)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
            )
        }
    }

    private fun enableMenuIcons(menu: Menu) {
        try {
            val method = menu.javaClass.getMethod("setOptionalIconsVisible", Boolean::class.javaPrimitiveType)
            method.isAccessible = true
            method.invoke(menu, true)
        } catch (_: Exception) {}
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            if (item.hasSubMenu()) {
                item.subMenu?.let { enableMenuIcons(it) }
            }
        }
    }

    private fun resolveHomeTargetGroupId(): Long =
        currentSubGroupId.takeIf { it > 0L } ?: DataStore.currentGroupId()

    private suspend fun resolveActiveGroup(): ProxyGroup? {
        val targetId = activeTargetProfileId()
        return if (targetId > 0L) {
            SagerDatabase.proxyDao.getById(targetId)?.groupId
                ?.takeIf { it > 0L }
                ?.let { SagerDatabase.groupDao.getById(it) }
        } else {
            null
        } ?: currentSubGroupId.takeIf { it > 0L }?.let { SagerDatabase.groupDao.getById(it) }
            ?: SagerDatabase.groupDao.getById(DataStore.currentGroupId())
            ?: SagerDatabase.groupDao.allGroups().firstOrNull()
    }

    private fun showAddConfigMenu(anchor: View) {
        val ctx = context ?: return
        val popup = PopupMenu(ctx, anchor, Gravity.END)
        val scanItem = popup.menu.add(
            Menu.NONE,
            R.id.action_scan_qr_code,
            0,
            R.string.add_profile_methods_scan_qr_code,
        ).setIcon(R.drawable.ic_baseline_camera_24)
        val cachedHasCamera = SagerNet.cachedHasCamera()
        if (cachedHasCamera != null) {
            scanItem.isVisible = cachedHasCamera && !SagerNet.isTv
        } else {
            scanItem.isVisible = !SagerNet.isTv
            viewLifecycleOwner.lifecycleScope.launch {
                val available = SagerNet.hasCamera()
                if (view != null) {
                    scanItem.isVisible = available && !SagerNet.isTv
                }
            }
        }
        popup.menu.add(
            Menu.NONE,
            R.id.action_import_clipboard,
            1,
            R.string.action_import,
        ).setIcon(R.drawable.ic_content_copy)
        popup.menu.add(
            Menu.NONE,
            R.id.action_import_file,
            2,
            R.string.action_import_file,
        ).setIcon(R.drawable.ic_baseline_folder_open_24)

        val manualSub = popup.menu.addSubMenu(
            Menu.NONE,
            Menu.NONE,
            3,
            R.string.add_profile_methods_manual_settings,
        ).setIcon(R.drawable.ic_baseline_tune_24)
        val dynamicPlugins = io.nekohasekai.sagernet.ui.profiles.ManualProfileMenu.populate(ctx, manualSub)

        popup.setForceShowIcon(true)
        enableMenuIcons(popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_scan_qr_code -> {
                    startActivity(Intent(ctx, ScannerActivity::class.java))
                    true
                }

                R.id.action_import_clipboard -> {
                    importClipboardText()
                    true
                }

                R.id.action_import_file -> {
                    startFilesForResult(importFileLauncher, "*/*")
                    true
                }

                else -> {
                    dynamicPlugins[item.itemId]?.let { plugin ->
                        io.nekohasekai.sagernet.ui.profiles.ManualProfileMenu.launchForPlugin(ctx, plugin)
                        return@setOnMenuItemClickListener true
                    }
                    val option = MANUAL_PROFILE_OPTIONS.firstOrNull { it.itemId == item.itemId } ?: return@setOnMenuItemClickListener false
                    startActivity(Intent(ctx, option.activityClass))
                    true
                }
            }
        }
        popup.show()
    }

    private fun showHomeMoreMenu(anchor: View) {
        val ctx = context ?: return
        val popup = PopupMenu(ctx, anchor, Gravity.END)
        val groupOps = 1
        val navOps = 2

        popup.menu.add(
            groupOps,
            R.id.action_update_subscription,
            0,
            R.string.profiles_update_subscription,
        ).setIcon(R.drawable.ic_baseline_refresh_24)
        popup.menu.add(
            groupOps,
            R.id.action_test_url,
            1,
            R.string.profiles_test_url,
        ).setIcon(R.drawable.ic_test_latency_24)
        popup.menu.add(
            groupOps,
            R.id.action_edit,
            2,
            R.string.home_menu_edit_active_profile,
        ).setIcon(R.drawable.ic_image_edit)
        popup.menu.add(
            groupOps,
            R.id.action_clear_traffic_statistics,
            3,
            R.string.clear_traffic_statistics,
        ).setIcon(R.drawable.ic_device_data_usage)

        popup.menu.add(
            navOps,
            R.id.profile_favorites,
            4,
            R.string.profile_favorites,
        ).setIcon(R.drawable.ic_baseline_favorite_24)
        popup.menu.add(
            navOps,
            R.id.profile_recents,
            5,
            R.string.profile_recents,
        ).setIcon(R.drawable.ic_profile_history_24)
        popup.menu.add(
            navOps,
            R.id.nav_route,
            6,
            R.string.menu_route,
        ).setIcon(R.drawable.ic_maps_directions)
        popup.menu.add(
            navOps,
            R.id.nav_group,
            7,
            R.string.menu_group,
        ).setIcon(R.drawable.ic_baseline_view_list_24)

        MenuCompat.setGroupDividerEnabled(popup.menu, true)
        enableMenuIcons(popup.menu)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_update_subscription -> {
                    updateActiveSubscription()
                    true
                }

                R.id.action_test_url -> {
                    if (currentState == BaseService.State.Connected) {
                        runConnectionTest()
                    } else {
                        snackbar(R.string.not_connected).show()
                    }
                    true
                }

                R.id.action_edit -> {
                    openActiveProfileEditor()
                    true
                }

                R.id.action_clear_traffic_statistics -> {
                    clearActiveGroupTraffic()
                    true
                }

                R.id.profile_favorites, R.id.profile_recents -> {
                    showSavedProfiles(item.itemId == R.id.profile_favorites)
                    true
                }

                R.id.nav_route, R.id.nav_group -> {
                    (activity as? MainActivity)?.displayFragmentWithId(item.itemId)
                    true
                }

                else -> false
            }
        }
        popup.show()
    }

    private fun showSavedProfiles(favorites: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            val (rows, groupNames) = withContext(Dispatchers.IO) {
                val keys = if (favorites) DataStore.favoriteProfiles else DataStore.recentProfiles
                val ids = keys.mapNotNull { it.toLongOrNull() }.distinct()
                val profiles = ProfileManager.getProfiles(ids).associateBy { it.id }
                val names = io.nekohasekai.sagernet.database.SagerDatabase.groupDao.allGroups()
                    .associate { it.id to it.displayName() }
                ids.mapNotNull(profiles::get) to names
            }
            val ctx = context ?: return@launch
            val selectedId = DataStore.selectedProxy
            val iconRes = if (favorites) R.drawable.ic_baseline_favorite_24 else R.drawable.ic_profile_history_24
            val options = rows.map { row ->
                ExpressiveChoiceOption(
                    label = row.cardTitle(),
                    description = listOfNotNull(groupNames[row.groupId], row.displayType()).joinToString(" · "),
                    iconRes = iconRes,
                )
            }
            showExpressiveActionListSheet(
                context = ctx,
                title = getString(if (favorites) R.string.profile_favorites else R.string.profile_recents),
                options = options,
                selectedIndex = rows.indexOfFirst { it.id == selectedId },
                emptyMessage = getString(if (favorites) R.string.favorite_empty else R.string.recent_empty),
            ) { index ->
                val chosen = rows[index]
                (activity as? MainActivity)?.cbSelectorUpdate(chosen.id)
                if (DataStore.serviceState.started) SagerNet.reloadService()
                refreshAllCards()
            }
        }
    }

    private fun importClipboardText() {
        val act = activity ?: return
        val text = SagerNet.getClipboardText()
        if (text.isBlank()) {
            snackbar(R.string.clipboard_empty).show()
        } else {
            SubscribeFlows.importText(act, text, resolveHomeTargetGroupId())
        }
    }

    private fun importFileUri(uri: Uri) {
        val act = activity ?: return
        val ctx = context ?: return
        val groupId = resolveHomeTargetGroupId()
        val resolver = ctx.contentResolver
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val handledNonZip = withContext(Dispatchers.IO) {
                    val fileName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                    fileName?.endsWith(".zip", ignoreCase = true) != true
                }
                if (handledNonZip) {
                    SubscribeFlows.importUri(act, uri, groupId)
                    return@launch
                }

                val (outbounds, report) = withContext(Dispatchers.IO) {
                    val list = mutableListOf<Outbound>()
                    val impReport = ImportReport()
                    val preference = SettingsMapper.xrayVlessPreference()
                    val importCtx = SettingsMapper.buildContext()
                    ZipInputStream(resolver.openInputStream(uri)!!).use { zip ->
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            if (entry.isDirectory) continue
                            val result = ProfileImport.parse(zip.bufferedReader().readText(), preference, importCtx)
                            for (message in result.messages) Logs.w(message)
                            impReport.addAll(result.reports)
                            list.addAll(result.outbounds)
                            zip.closeEntry()
                        }
                    }
                    if (list.isNotEmpty()) ProfileManager.addProfileBatch(list, groupId)
                    impReport.setImported(list.size)
                    list to impReport
                }
                if (view == null) return@launch
                val currentCtx = context ?: return@launch
                when {
                    report.hasProblems() -> {
                        report.offerLinkedSubscriptions()
                        SubscriptionReportDialog.show(currentCtx, getString(R.string.validation_import_title), report.text(), report.actions)
                    }

                    outbounds.isEmpty() -> snackbar(R.string.no_proxies_found_in_file).show()
                    else -> snackbar(resources.getQuantityString(R.plurals.added, outbounds.size, outbounds.size)).show()
                }
                lastObservedProfileId = activeTargetProfileId()
        refreshAllCards()
            } catch (e: Exception) {
                Logs.w(e)
                if (view != null) snackbar(e.readableMessage).show()
            }
        }
    }

    private fun openActiveProfileEditor() {
        val targetId = activeTargetProfileId()
        if (targetId <= 0L) {
            snackbar(R.string.home_status_tap_to_select).show()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val entity = SagerDatabase.proxyDao.getById(targetId) ?: return@withContext null
                val isSub = SagerDatabase.groupDao.getById(entity.groupId)?.isSubscription == true
                entity to isSub
            }
            val ctx = context ?: return@launch
            if (loaded == null) {
                snackbar(R.string.home_status_tap_to_select).show()
                return@launch
            }
            startActivity(loaded.first.profileSettingsIntent(ctx, loaded.second))
        }
    }

    private fun updateActiveSubscription() {
        viewLifecycleOwner.lifecycleScope.launch {
            val group = withContext(Dispatchers.IO) { resolveActiveGroup() }
            if (group != null && group.isSubscription) {
                SubscriptionClient.refreshGroup(group.id, showDiff = true)
            } else {
                snackbar(R.string.grp_no_subscription_url).show()
            }
        }
    }

    private fun clearActiveGroupTraffic() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val group = withContext(Dispatchers.IO) { resolveActiveGroup() } ?: return@launch
            if (view == null) return@launch
            ctx.confirmAction(
                getString(R.string.confirm_clear_traffic),
                group.displayName(),
                R.string.confirm_clear,
            ) {
                val service = (activity as? MainActivity)?.connection?.service
                viewLifecycleOwner.lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        val ids = ProfileManager.memberIds(group.id).toLongArray()
                        try {
                            service?.resetTraffic(ids)
                        } catch (e: Exception) {
                            Logs.w(e)
                        }
                        ProfileManager.resetTraffic(ids)
                    }
                    refreshTrafficTotals()
                }
            }
        }
    }

    private fun runQuickStunTest() {
        val ctx = context ?: return
        stunDiagJob?.cancel()
        diagStunProgress?.isVisible = true
        diagStunValue?.setCompoundDrawablesRelative(null, null, null, null)
        diagStunValue?.text = getString(R.string.connection_test_testing)
        diagStunValue?.setTextColor(ctx.getColorAttr(android.R.attr.textColorPrimary))
        diagStunMeta?.text = getString(R.string.home_diag_stun_idle_meta)

        cardDiagStun?.findViewById<HomePanel>(R.id.home_panel_stun)?.rows(
            stunServers.map { it to "…" }
        )
        val tester = StunNatTester(DefaultStunSocketFactory())
        stunDiagJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val results = tester.test(
                    servers = stunServers,
                    ipv6Mode = if (DataStore.vpnIpv6) 1 else 0,
                    enableQualityBurst = false,
                    enableCrossServerFallback = true,
                )
                if (view == null) return@launch
                val currentCtx = context ?: return@launch
                cardDiagStun?.findViewById<HomePanel>(R.id.home_panel_stun)?.rows(results.map {
                    val result = when {
                        !it.bindingSuccess -> getString(R.string.service_status_failed)
                        it.rttMs > 0 -> "${it.rttMs} ms"
                        else -> getString(R.string.service_status_available)
                    }
                    it.server to result
                })
                val assessment = StunAssessmentPolicy.assess(results)
                val rep = assessment.representative ?: results.firstOrNull { it.bindingSuccess }
                val errLabel = getString(R.string.home_diag_error)
                val code = when (rep?.natType) {
                    StunProtocolCodes.NAT_NONE -> "OPEN"
                    StunProtocolCodes.NAT_FULL -> "NAT1"
                    StunProtocolCodes.NAT_RESTRICTED -> "NAT2"
                    StunProtocolCodes.NAT_PORT_RESTRICTED -> "NAT3"
                    StunProtocolCodes.NAT_SYMMETRIC -> "NAT4"
                    StunProtocolCodes.NAT_CONE -> "NAT1-3"
                    StunProtocolCodes.NAT_BLOCKED -> "BLOCKED"
                    StunProtocolCodes.NAT_SYMMETRIC_UDP_FIREWALL -> "FW"
                    else -> when (assessment.kind) {
                        StunAssessmentKind.INCONSISTENT -> "MIXED"
                        StunAssessmentKind.BASIC_ONLY -> "UDP"
                        else -> errLabel
                    }
                }
                val rtt = when {
                    rep != null && rep.medianRttMs >= 0.0 -> rep.medianRttMs.toInt().coerceAtLeast(1)
                    rep != null && rep.rttMs > 0L -> rep.rttMs.toInt()
                    else -> 0
                }
                diagStunValue?.text = if (rtt > 0 && code != errLabel) "$code · ${rtt}ms" else code
                val role = when (rep?.natType) {
                    StunProtocolCodes.NAT_NONE,
                    StunProtocolCodes.NAT_FULL,
                    StunProtocolCodes.NAT_RESTRICTED,
                    -> ExpressiveSettingsHelper.SemanticRole.SUCCESS

                    StunProtocolCodes.NAT_PORT_RESTRICTED,
                    StunProtocolCodes.NAT_CONE,
                    -> ExpressiveSettingsHelper.SemanticRole.WARNING

                    StunProtocolCodes.NAT_SYMMETRIC,
                    StunProtocolCodes.NAT_BLOCKED,
                    StunProtocolCodes.NAT_SYMMETRIC_UDP_FIREWALL,
                    -> ExpressiveSettingsHelper.SemanticRole.ERROR

                    else -> when (assessment.kind) {
                        StunAssessmentKind.BASIC_ONLY,
                        StunAssessmentKind.INCONSISTENT,
                        -> ExpressiveSettingsHelper.SemanticRole.WARNING

                        else -> ExpressiveSettingsHelper.SemanticRole.ERROR
                    }
                }
                diagStunValue?.setTextColor(ExpressiveSettingsHelper.resolveSemanticColor(currentCtx, role))
                diagStunMeta?.text = rep?.externalAddress?.takeIf { it.isNotEmpty() }
                    ?: getString(stunAssessmentLabelRes(assessment.kind))
            } catch (e: CancellationException) {
                tester.cancel()
                throw e
            } catch (_: Throwable) {
                if (view != null) {
                    context?.let { currentCtx ->
                        cardDiagStun?.findViewById<HomePanel>(R.id.home_panel_stun)?.rows(stunServers.map { it to "—" })
                        diagStunValue?.text = getString(R.string.home_diag_error)
                        diagStunValue?.setTextColor(
                            ExpressiveSettingsHelper.resolveSemanticColor(
                                currentCtx,
                                ExpressiveSettingsHelper.SemanticRole.ERROR,
                            ),
                        )
                    }
                }
            } finally {
                if (view != null) diagStunProgress?.isVisible = false
            }
        }
    }

    private fun stunAssessmentLabelRes(kind: StunAssessmentKind): Int = when (kind) {
        StunAssessmentKind.FAVORABLE -> R.string.stun_assessment_favorable
        StunAssessmentKind.MODERATE -> R.string.stun_assessment_moderate
        StunAssessmentKind.RESTRICTIVE -> R.string.stun_assessment_restrictive
        StunAssessmentKind.OPEN -> R.string.stun_assessment_open
        StunAssessmentKind.INCONSISTENT -> R.string.stun_assessment_inconsistent
        StunAssessmentKind.BASIC_ONLY -> R.string.stun_assessment_basic
        StunAssessmentKind.FAILED -> R.string.stun_assessment_failed
        StunAssessmentKind.CANCELLED -> R.string.stun_assessment_cancelled
    }

    private fun runQuickDnsLeakTest() {
        val ctx = context ?: return
        val appCtx = ctx.applicationContext
        dnsDiagJob?.cancel()
        dnsPlaceholders("…")
        diagDnsProgress?.isVisible = true
        diagDnsValue?.text = getString(R.string.connection_test_testing)
        diagDnsValue?.setTextColor(ctx.getColorAttr(android.R.attr.textColorPrimary))
        diagDnsMeta?.text = getString(R.string.home_diag_dns_idle_meta)

        dnsDiagJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val probe = withContext(Dispatchers.IO) {
                    val cm = appCtx.getSystemService(ConnectivityManager::class.java)
                    val activeNet = cm?.activeNetwork
                    val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
                    val link = activeNet?.let { cm.getLinkProperties(it) }
                    val isVpnConnected = DataStore.serviceState.connected &&
                        (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true ||
                            link?.interfaceName?.startsWith("tun") == true)
                    val activeIface = link?.interfaceName ?: "—"

                    val physicalDns = mutableListOf<String>()
                    @Suppress("DEPRECATION")
                    cm?.allNetworks?.forEach { net ->
                        val c = cm.getNetworkCapabilities(net)
                        if (c != null && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                            cm.getLinkProperties(net)?.dnsServers?.forEach { dns ->
                                val host = dns.hostAddress.orEmpty()
                                if (host.isNotBlank()) physicalDns.add(host)
                            }
                        }
                    }

                    val sampleIp = runCatching {
                        InetAddress.getAllByName("www.google.com").firstOrNull()?.hostAddress
                    }.getOrNull()
                    val fakeIpDetected = sampleIp != null &&
                        (sampleIp.startsWith("198.18.") || sampleIp.startsWith("198.19."))

                    var resolverIp: String? = null
                    var resolverGeo: String? = null
                    runCatching {
                        val req = Request.Builder()
                            .url("https://edns.ip-api.com/json")
                            .header("User-Agent", appUserAgent())
                            .build()
                        val client = newHttpClient(viaProxy = false, timeoutSeconds = 8)
                            .newBuilder()
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .build()
                        client.newCall(req).execute().use { resp ->
                            val json = JSONObject(resp.body?.string().orEmpty())
                            val dnsObj = json.optJSONObject("dns")
                            if (dnsObj != null) {
                                resolverIp = dnsObj.optString("ip").takeIf { it.isNotBlank() }
                                resolverGeo = dnsObj.optString("geo").takeIf { it.isNotBlank() }
                            }
                        }
                    }

                    arrayOf<Any?>(
                        isVpnConnected,
                        activeIface,
                        physicalDns,
                        fakeIpDetected,
                        sampleIp,
                        resolverIp,
                        resolverGeo,
                    )
                }

                if (view == null) return@launch
                val currentCtx = context ?: return@launch
                val isVpnConnected = probe[0] as Boolean
                val activeIface = probe[1] as String
                @Suppress("UNCHECKED_CAST")
                val physicalDns = probe[2] as List<String>
                val fakeIpDetected = probe[3] as Boolean
                val sampleIp = probe[4] as String?
                val resolverIp = probe[5] as String?
                val rawGeo = probe[6] as String?
                val resolverGeo = rawGeo
                    ?.substringAfter(" - ", rawGeo)
                    ?.replace(", Inc.", "")
                    ?.replace(", LLC", "")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }

                val (labelRes, role, metaText) = when {
                    !isVpnConnected -> Triple(
                        R.string.home_diag_dns_direct,
                        ExpressiveSettingsHelper.SemanticRole.INFO,
                        resolverGeo ?: resolverIp ?: activeIface,
                    )

                    resolverIp != null && physicalDns.contains(resolverIp) -> Triple(
                        R.string.home_diag_dns_leak,
                        ExpressiveSettingsHelper.SemanticRole.ERROR,
                        resolverGeo ?: resolverIp,
                    )

                    fakeIpDetected && resolverIp != null && physicalDns.isNotEmpty() -> Triple(
                        R.string.home_diag_dns_fakeip,
                        ExpressiveSettingsHelper.SemanticRole.SUCCESS,
                        "198.18.0.0/15",
                    )

                    resolverIp != null && physicalDns.isNotEmpty() -> Triple(
                        R.string.reach_unverified,
                        ExpressiveSettingsHelper.SemanticRole.INFO,
                        resolverGeo ?: resolverIp,
                    )

                    else -> Triple(
                        R.string.home_diag_error,
                        ExpressiveSettingsHelper.SemanticRole.ERROR,
                        activeIface,
                    )
                }

                cardDiagDnsLeak?.findViewById<HomePanel>(R.id.home_panel_dns)?.rows(listOf(
                    getString(R.string.panel_iface) to activeIface,
                    getString(R.string.panel_resolver) to (resolverGeo ?: if (resolverIp == null) "—" else getString(R.string.service_status_available)),
                    getString(R.string.panel_physical) to physicalDns.distinct().size.toString(),
                ))
                diagDnsValue?.text = getString(labelRes)
                diagDnsValue?.setTextColor(ExpressiveSettingsHelper.resolveSemanticColor(currentCtx, role))
                diagDnsMeta?.text = metaText
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (view != null) {
                    context?.let { currentCtx ->
                        dnsPlaceholders("—")
                        diagDnsValue?.text = getString(R.string.home_diag_error)
                        diagDnsValue?.setTextColor(
                            ExpressiveSettingsHelper.resolveSemanticColor(
                                currentCtx,
                                ExpressiveSettingsHelper.SemanticRole.ERROR,
                            ),
                        )
                    }
                }
            } finally {
                if (view != null) diagDnsProgress?.isVisible = false
            }
        }
    }

    private fun runQuickConnectivityTest() {
        val ctx = context ?: return
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
        val targets = quickTargets
        showAccessResults(emptyMap())
        if (targets.isEmpty()) return

        connDiagJob?.cancel()
        diagConnProgress?.isVisible = true
        diagConnValue?.text = getString(R.string.connection_test_testing)
        diagConnValue?.setTextColor(ctx.getColorAttr(android.R.attr.textColorPrimary))
        diagConnMeta?.text = "0/${targets.size}"

        connDiagJob = viewLifecycleOwner.lifecycleScope.launch {
            val resultsMap = LinkedHashMap<String, ServiceProbeResult>()
            try {
                ConnectivityChecker.runChecks(
                    targets,
                    viaProxy = DataStore.serviceState.connected,
                    cm,
                ).collect { res ->
                    resultsMap[res.spec.id] = res
                    showAccessResults(resultsMap)
                    if (view != null) {
                        val doneCount = resultsMap.values.count {
                            it.status != ConnectivityStatus.PENDING && it.status != ConnectivityStatus.TESTING
                        }
                        diagConnMeta?.text = "$doneCount/${targets.size}"
                    }
                }
                if (view == null) return@launch
                val currentCtx = context ?: return@launch
                val okResults = resultsMap.values.filter {
                    it.status == ConnectivityStatus.AVAILABLE || it.status == ConnectivityStatus.PARTIAL
                }
                val okCount = okResults.size
                val avgRtt = okResults.map { it.rttMs }.filter { it > 0L }
                    .takeIf { it.isNotEmpty() }?.average()?.toLong() ?: 0L

                diagConnValue?.text = getString(R.string.home_diag_conn_ok, okCount, targets.size)
                val role = when {
                    okCount == targets.size -> ExpressiveSettingsHelper.SemanticRole.SUCCESS
                    okCount > 0 -> ExpressiveSettingsHelper.SemanticRole.WARNING
                    else -> ExpressiveSettingsHelper.SemanticRole.ERROR
                }
                diagConnValue?.setTextColor(ExpressiveSettingsHelper.resolveSemanticColor(currentCtx, role))
                diagConnMeta?.text = if (avgRtt > 0L) {
                    "~${avgRtt} ms"
                } else {
                    getString(R.string.home_diag_conn_idle_meta, targets.size)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (view != null) {
                    context?.let { currentCtx ->
                        diagConnValue?.text = getString(R.string.home_diag_error)
                        diagConnValue?.setTextColor(
                            ExpressiveSettingsHelper.resolveSemanticColor(
                                currentCtx,
                                ExpressiveSettingsHelper.SemanticRole.ERROR,
                            ),
                        )
                    }
                }
            } finally {
                if (view != null) diagConnProgress?.isVisible = false
            }
        }
    }

    private fun syncNetworkPrivacyIcon() {
        val ctx = context ?: return
        val iconRes = if (isNetworkIpMasked) {
            R.drawable.ic_baseline_visibility_off_24
        } else {
            R.drawable.ic_baseline_visibility_24
        }
        networkPrivacyIcon?.setImageResource(iconRes)
        networkPrivacyIcon?.setColorFilter(ctx.getColorAttr(android.R.attr.textColorSecondary))
        networkPrivacyBtn?.contentDescription = getString(
            if (isNetworkIpMasked) R.string.home_network_show_ip else R.string.home_network_hide_ip,
        )
    }
}
