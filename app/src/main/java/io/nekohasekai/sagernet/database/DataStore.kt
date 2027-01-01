package io.nekohasekai.sagernet.database

import android.os.Binder
import android.os.Build
import android.provider.Settings
import androidx.preference.PreferenceDataStore
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.VpnService
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.database.preference.SettingsStore
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.boolean
import io.nekohasekai.sagernet.ktx.int
import io.nekohasekai.sagernet.ktx.long
import io.nekohasekai.sagernet.ktx.string
import io.nekohasekai.sagernet.ktx.stringToInt
import moe.matsuri.nb4a.TempDatabase
import java.util.UUID

internal const val FRAGMENT_DEFAULT_RESET_V1_KEY = "fragment_default_reset_v1"

/**
 * One-time migration for installs affected by earlier commit ed8e2d05 where
 * `fragment_default_on` defaulted to `true`, which crippled TLS throughput.
 * Preserves later user opt-in once [FRAGMENT_DEFAULT_RESET_V1_KEY] is recorded.
 */
internal fun migrateFragmentDefaultReset(store: PreferenceDataStore) {
    if (!store.getBoolean(FRAGMENT_DEFAULT_RESET_V1_KEY, false)) {
        store.putBoolean(SettingsRegistry.FRAGMENT_DEFAULT_ON.key, false)
        store.putBoolean(FRAGMENT_DEFAULT_RESET_V1_KEY, true)
    }
}

internal const val VPN_MTU_RESET_1500_V1_KEY = "vpn_mtu_reset_1500_v1"

/**
 * One-time migration: the Android default MTU used to be 9000 and is now 1500. A stored value of exactly 9000 is
 * almost certainly the old default persisted by the UI, so it is reset once; any other custom MTU (e.g. 1400) is
 * kept, and an explicit 9000 chosen after [VPN_MTU_RESET_1500_V1_KEY] is recorded survives later passes.
 */
internal fun migrateVpnMtuDefaultReset(store: PreferenceDataStore) {
    if (!store.getBoolean(VPN_MTU_RESET_1500_V1_KEY, false)) {
        val key = SettingsRegistry.VPN_MTU.key
        val legacy = store.getInt(key, 1500) == 9000 || store.getString(key, null)?.trim() == "9000"
        if (legacy) store.putString(key, "1500")
        store.putBoolean(VPN_MTU_RESET_1500_V1_KEY, true)
    }
}

object DataStore : OnPreferenceDataStoreChangeListener {

    // share service state in main & bg process
    @Volatile
    var serviceState = BaseService.State.Idle

    val configurationStore = SettingsStore({ SagerDatabase.instance }, SettingsRegistry::defaultOf)
    val profileCacheStore = RoomPreferenceDataStore(TempDatabase.profileCacheDao)

    // last used, but may not be running
    var currentProfile by configurationStore.long(Key.PROFILE_CURRENT)

    /** The involvedProfileIds of the config [currentProfile] last started with, for ProfileManager.runningUses. */
    var runningProfiles by configurationStore.stringList(Key.RUNNING_PROFILES)

    /** The routing profile the config [currentProfile] last started with was built with, 0 for a custom full config; read it through RouteManager.runningRouteId. */
    var runningRouteId by configurationStore.long(Key.RUNNING_ROUTE)

    var favoriteProfiles by configurationStore.stringList("favorite_profiles")
    var recentProfiles by configurationStore.stringList("recent_profiles")
    var homeCardLayout by configurationStore.string("home_card_layout")
    var selectedProxy by configurationStore.long(Key.PROFILE_ID)

    // only in bg process
    var vpnService: VpnService? = null
    var baseService: BaseService.Interface? = null

    fun currentGroupId(): Long = GroupRepo.currentId()

    fun currentGroup(): ProxyGroup = GroupRepo.current()

    // ------------------------------------------------------------------------------------------------ Android-only

    var appTLSVersion by configurationStore.string(Key.APP_TLS_VERSION)
    var showProfileCountries by configurationStore.boolean(Key.SHOW_PROFILE_COUNTRIES) { true }
    var showSmartConnect by configurationStore.boolean(Key.SHOW_SMART_CONNECT) { false }
    var updateCheckAuto by configurationStore.boolean(Key.UPDATE_CHECK_AUTO) { true }
    var lastAutoUpdateCheck by configurationStore.long("last_auto_update_check") { 0L }
    var updateSkippedVersionCode by configurationStore.long(Key.UPDATE_SKIPPED_VERSION_CODE)
    /** The profile id to restart once after an in-app update, 0 = none. */
    var resumeAfterUpdate by configurationStore.long(Key.RESUME_AFTER_UPDATE)
    var batteryPromptShown by configurationStore.boolean(Key.BATTERY_PROMPT_SHOWN)
    var logExportRedact by configurationStore.boolean(Key.LOG_EXPORT_REDACT) { true }
    /** The generated HWID used when ANDROID_ID is unavailable. */
    var hwidFallback by configurationStore.string(Key.HWID_FALLBACK)
    var wifiPermissionAsked by configurationStore.boolean(Key.WIFI_PERMISSION_ASKED)
    /** Why the last start failed, until the next start or until the user dismisses it. */
    var serviceError by configurationStore.string(Key.SERVICE_ERROR)
    /** [serviceError] asks for a working Direct DNS, so it offers the DNS settings instead of the logs. */
    var serviceErrorDns by configurationStore.boolean(Key.SERVICE_ERROR_DNS)
    /** [serviceError] is about Xray's geoip.dat / geosite.dat, so it offers the geo asset settings instead. */
    var serviceErrorGeo by configurationStore.boolean(Key.SERVICE_ERROR_GEO)
    /** [serviceError] is about remote rule-sets that could not be downloaded, so it offers to start without them. */
    var serviceErrorRuleSets by configurationStore.boolean(Key.SERVICE_ERROR_RULE_SETS)
    /** When (epoch ms) the user agreed to start without those rule-sets; the next start spends it, 0 = none. */
    var startWithoutRuleSets by configurationStore.long(Key.START_WITHOUT_RULE_SETS)
    var networkActions by configurationStore.string(Key.NETWORK_ACTIONS)
    var networkActionsOwn by configurationStore.long(Key.NETWORK_ACTIONS_OWN)
    var networkActionsSeen by configurationStore.long(Key.NETWORK_ACTIONS_SEEN)
    var networkActionsHold by configurationStore.string(Key.NETWORK_ACTIONS_HOLD)
    var groupLayoutMode by configurationStore.stringToInt(Key.GROUP_LAYOUT_MODE) { 0 }

    var networkChangeResetConnections by configurationStore.boolean(Key.NETWORK_CHANGE_RESET_CONNECTIONS) { true }
    // A wake on the same network can already have DNS and TLS requests in flight.
    var wakeResetConnections by configurationStore.boolean(Key.WAKE_RESET_CONNECTIONS) { false }
    var acquireWakeLock by configurationStore.boolean(Key.ACQUIRE_WAKE_LOCK) { false }

    var appTheme by configurationStore.int(Key.APP_THEME)
    var dockStyle by configurationStore.stringToInt(Key.DOCK_STYLE) { 3 }
    var liveBackground by configurationStore.stringToInt(Key.LIVE_BACKGROUND) { 0 }
    var useSystemTheme by configurationStore.boolean(Key.USE_SYSTEM_THEME)
    var nightTheme by configurationStore.stringToInt(Key.NIGHT_THEME)
    var amoledTheme by configurationStore.boolean(Key.AMOLED_THEME)
    var tintPreferenceIcons by configurationStore.boolean(Key.TINT_PREFERENCE_ICONS) { true }
    var hapticEnabled by configurationStore.boolean("haptic_enabled") { true }
    var hapticStrength by configurationStore.stringToInt("haptic_strength") { 2 }
    var appearancePreviewExpanded by configurationStore.boolean(Key.APPEARANCE_PREVIEW_EXPANDED) { true }
    var appearanceModeExpanded by configurationStore.boolean(Key.APPEARANCE_MODE_EXPANDED) { false }
    var appearancePaletteExpanded by configurationStore.boolean(Key.APPEARANCE_PALETTE_EXPANDED) { false }
    var updateGithubToken by configurationStore.string(Key.UPDATE_GITHUB_TOKEN) { "" }
    var updateInstallShizuku by configurationStore.boolean(Key.UPDATE_INSTALL_SHIZUKU) { false }
    var updateLastCheckTime by configurationStore.long(Key.UPDATE_LAST_CHECK_TIME)
    var customThemeColor by configurationStore.int("custom_theme_color") { 0x00E676 }
    var lastSeedTheme by configurationStore.int("last_seed_theme") { 22 }
    var materialPaletteStyle by configurationStore.int("material_palette_style") { 0 }
    var materialSeedColor by configurationStore.int("material_seed_color") { 0xFF30A370.toInt() }
    var appLanguage by configurationStore.string(Key.APP_LANGUAGE) { "" }
    var serviceMode by configurationStore.string(Key.SERVICE_MODE) { Key.MODE_VPN }
    val rootMode: Boolean get() = serviceMode == Key.MODE_ROOT

    var rootHideInterface by configurationStore.boolean(Key.ROOT_HIDE_INTERFACE) { true }
    var rootInterfaceName by configurationStore.string(Key.ROOT_INTERFACE_NAME) { "ifb9" }
    var rootPortLock by configurationStore.boolean(Key.ROOT_PORT_LOCK) { true }
    var rootDnsAllApps by configurationStore.boolean(Key.ROOT_DNS_ALL_APPS) { true }
    var rootOtherUsers by configurationStore.boolean(Key.ROOT_OTHER_USERS)
    var rootTether by configurationStore.boolean(Key.ROOT_TETHER)
    var rootHotspotOnly by configurationStore.boolean(Key.ROOT_HOTSPOT_ONLY)
    var rootVpnRedirect by configurationStore.boolean(Key.ROOT_VPN_REDIRECT)
    var rootTproxy by configurationStore.boolean(Key.ROOT_TPROXY)
    var rootHideVpnService by configurationStore.boolean(Key.ROOT_HIDE_VPN_SERVICE)

    var showGroupInNotification by configurationStore.boolean(Key.SHOW_GROUP_IN_NOTIFICATION)
    var showDirectSpeed by configurationStore.boolean(Key.SHOW_DIRECT_SPEED) { true }
    var alwaysShowAddress by configurationStore.boolean(Key.ALWAYS_SHOW_ADDRESS)
    var compactProfileRows by configurationStore.boolean(Key.COMPACT_PROFILE_ROWS)
    var compactGroupCards by configurationStore.boolean(Key.COMPACT_GROUP_CARDS)
    var uiDisplayScale by configurationStore.string(Key.UI_DISPLAY_SCALE) { "100" }
    var uiFontScale by configurationStore.string(Key.UI_FONT_SCALE) { "100" }

    var logBufSize by configurationStore.int(Key.LOG_BUF_SIZE) { 0 }
    var hideFromRecentApps by configurationStore.boolean(Key.HIDE_FROM_RECENT_APPS)
    // The preview version whose hint was dismissed; the hint stays hidden for that version only
    var previewHintDismissedVersion by configurationStore.string(Key.PREVIEW_HINT_DISMISSED_VERSION) { "" }

    var meteredNetwork by configurationStore.boolean(Key.METERED_NETWORK)
    var allowBypass by configurationStore.boolean(Key.ALLOW_BYPASS)
    var proxyApps by configurationStore.boolean(Key.PROXY_APPS)
    var bypass by configurationStore.boolean(Key.BYPASS_MODE) { true }
    var individual by configurationStore.string(Key.INDIVIDUAL)
    var blockExcludedApps by configurationStore.boolean(Key.BLOCK_EXCLUDED_APPS) { true }
    /** The VPN hands the mixed inbound to apps as the system HTTP proxy (only without inbound_auth). */
    var appendHttpProxy by configurationStore.boolean(Key.APPEND_HTTP_PROXY)
    var httpProxyBypass by configurationStore.string(Key.HTTP_PROXY_BYPASS) { "" }

    var webdavServer: String?
        get() = configurationStore.getString(Key.WEBDAV_SERVER)
        set(value) = configurationStore.putString(Key.WEBDAV_SERVER, value)

    var webdavUsername: String?
        get() = configurationStore.getString(Key.WEBDAV_USERNAME)
        set(value) = configurationStore.putString(Key.WEBDAV_USERNAME, value)

    var webdavPassword: String?
        get() = configurationStore.getString(Key.WEBDAV_PASSWORD)
        set(value) = configurationStore.putString(Key.WEBDAV_PASSWORD, value)

    var webdavPath: String?
        get() = configurationStore.getString(Key.WEBDAV_PATH) ?: "V4War"
        set(value) = configurationStore.putString(Key.WEBDAV_PATH, value)

    /** This device in the WebDAV backup list: a random UUID made on first use, never backed up or restored. */
    val deviceId: String
        @Synchronized get() = configurationStore.getString(Key.DEVICE_ID)?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString().also { configurationStore.putString(Key.DEVICE_ID, it) }

    /** The name the user gave this device for WebDAV backups; empty = [defaultDeviceName]. */
    var deviceName by configurationStore.string(Key.DEVICE_NAME) { "" }

    fun effectiveDeviceName(): String = deviceName.trim().ifEmpty { defaultDeviceName() }

    /** The system's device name (Settings › About phone), else manufacturer and model. */
    fun defaultDeviceName(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            runCatching { Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) }
                .getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return "${Build.MANUFACTURER} ${Build.MODEL}".trim()
    }

    // ------------------------------------------------------------------------------------------------ desktop keys
    // SettingsRegistry: property = lowerCamelCase of the desktop key.

    // general
    var rememberEnable by SettingsRegistry.REMEMBER_ENABLE
    var skipDeleteConfirmation by SettingsRegistry.SKIP_DELETE_CONFIRMATION
    var showRootOptions by SettingsRegistry.SHOW_ROOT_OPTIONS
    var allowBetaUpdate by SettingsRegistry.ALLOW_BETA_UPDATE

    // inbound

    // hopefully hashCode = mHandle doesn't change, currently this is true from KitKat to Nougat
    private val userIndex by lazy { Binder.getCallingUserHandle().hashCode() }

    /** inbound_socks_port; a missing row means 2080 plus the Android user index. */
    var inboundSocksPort: Int
        get() = configurationStore.getRaw(SettingsRegistry.INBOUND_SOCKS_PORT.key)
            ?.let(SettingsRegistry.INBOUND_SOCKS_PORT::decode)
            ?: (SettingsRegistry.INBOUND_SOCKS_PORT.default + userIndex)
        set(value) = SettingsRegistry.INBOUND_SOCKS_PORT.write(configurationStore, value)

    var inboundAddress by SettingsRegistry.INBOUND_ADDRESS
    var disableMixedInbound by SettingsRegistry.DISABLE_MIXED_INBOUND
    var randomInboundPort by SettingsRegistry.RANDOM_INBOUND_PORT
    var inboundAuth by SettingsRegistry.INBOUND_AUTH
    var inboundUser by SettingsRegistry.INBOUND_USER
    var inboundPass by SettingsRegistry.INBOUND_PASS
    var customInbound by SettingsRegistry.CUSTOM_INBOUND
    var hotspotGatewayEnabled by SettingsRegistry.HOTSPOT_GATEWAY_ENABLED
    var hotspotGatewayPort by SettingsRegistry.HOTSPOT_GATEWAY_PORT
    var hotspotGatewayUser by SettingsRegistry.HOTSPOT_GATEWAY_USER
    var hotspotGatewayPass by SettingsRegistry.HOTSPOT_GATEWAY_PASS
    var hotspotGatewayLast by SettingsRegistry.HOTSPOT_GATEWAY_LAST
    var hotspotGatewayProfileId by SettingsRegistry.HOTSPOT_GATEWAY_PROFILE_ID
    /** The dedicated group's id (HotspotGatewayProfiles.ensureDedicatedGroup); 0 = not resolved yet. */
    var hotspotGatewayGroupId by SettingsRegistry.HOTSPOT_GATEWAY_GROUP_ID
    var hotspotGatewayUot by SettingsRegistry.HOTSPOT_GATEWAY_UOT
    /** The shared status record the settings summary renders (HotspotGatewayState), written by both processes. */
    var hotspotGatewayStatus by SettingsRegistry.HOTSPOT_GATEWAY_STATUS
    var hotspotGatewayStatusGateway by SettingsRegistry.HOTSPOT_GATEWAY_STATUS_GATEWAY
    var hotspotGatewayStatusPort by SettingsRegistry.HOTSPOT_GATEWAY_STATUS_PORT
    var hotspotGatewayStatusUpdatedAt by SettingsRegistry.HOTSPOT_GATEWAY_STATUS_UPDATED_AT
    /** The last *verified* gateway port; a failed probe keeps the stored value. */
    var hotspotGatewayLastPort by SettingsRegistry.HOTSPOT_GATEWAY_LAST_PORT
    /** The selection before the automatic takeover: -1 sentinel, 0 "no profile", else a profile id. */
    var hotspotGatewayPrevSelected by SettingsRegistry.HOTSPOT_GATEWAY_PREV_SELECTED
    /** The fingerprint of the config the core last applied; a reload is claimed exactly once per value. */
    var hotspotGatewayConfigFingerprint by SettingsRegistry.HOTSPOT_GATEWAY_CONFIG_FINGERPRINT
    /** The fingerprint of the config last written to the managed profile; the revisit fast-path compares against it. */
    var hotspotGatewayAppliedFingerprint by SettingsRegistry.HOTSPOT_GATEWAY_APPLIED_FINGERPRINT
    /** Epoch-ms of the last applied config; the 5000 ms reload floor and the wall-clock guard read it. */
    var hotspotGatewayLastReloadAt by SettingsRegistry.HOTSPOT_GATEWAY_LAST_RELOAD_AT
    /** Default off: without it a lost hotspot with no previous profile only warns. */
    var hotspotGatewayStopOnLoss by SettingsRegistry.HOTSPOT_GATEWAY_STOP_ON_LOSS
    var hotspotGatewayAutoSwitch by SettingsRegistry.HOTSPOT_GATEWAY_AUTO_SWITCH

    // hotspot share (server side): the switch, the method choice and the state record the :bg process publishes
    var hotspotShareEnabled by SettingsRegistry.HOTSPOT_SHARE_ENABLED
    var hotspotShareMethod by SettingsRegistry.HOTSPOT_SHARE_METHOD
    var hotspotShareFailClosed by SettingsRegistry.HOTSPOT_SHARE_FAIL_CLOSED
    var hotspotShareStatus by SettingsRegistry.HOTSPOT_SHARE_STATUS
    var hotspotShareStatusMethod by SettingsRegistry.HOTSPOT_SHARE_STATUS_METHOD
    var hotspotShareStatusReason by SettingsRegistry.HOTSPOT_SHARE_STATUS_REASON
    var hotspotShareStatusUpdatedAt by SettingsRegistry.HOTSPOT_SHARE_STATUS_UPDATED_AT
    var hotspotShareLogEnabled by SettingsRegistry.HOTSPOT_SHARE_LOG_ENABLED
    var hotspotQuotaBypass by SettingsRegistry.HOTSPOT_QUOTA_BYPASS
    var hotspotBypassTtl by SettingsRegistry.HOTSPOT_BYPASS_TTL

    /** disable_mixed_inbound only applies in VPN mode: the proxy-only and Root service modes need the mixed inbound. */
    val mixedInboundDisabled: Boolean
        get() = disableMixedInbound && serviceMode == Key.MODE_VPN

    /** inbound_address is anything but a loopback address (the desktop's "Allow other devices to connect"). */
    val allowLanAccess: Boolean
        get() = !SettingsRegistry.isLoopbackAddress(inboundAddress)

    @Volatile
    private var globalInitialized = false

    fun initGlobal() {
        if (globalInitialized) return
        synchronized(this) {
            if (globalInitialized) return
            if (!configurationStore.contains(SettingsRegistry.INBOUND_SOCKS_PORT.key)) {
                inboundSocksPort = inboundSocksPort
            }
            migrateFragmentDefaultReset(configurationStore)
            migrateVpnMtuDefaultReset(configurationStore)
            io.nekohasekai.sagernet.hotspotshare.HotspotShareLogger.ensureDefaultOffMigration()
            globalInitialized = true
        }
    }

    // tun
    var vpnAutoMtu by SettingsRegistry.VPN_AUTO_MTU
    var vpnMeasuredPathMtu by SettingsRegistry.VPN_MEASURED_PATH_MTU
    var vpnMtu by SettingsRegistry.VPN_MTU
    var vpnTunStack by SettingsRegistry.VPN_TUN_STACK
    var vpnIpv6 by SettingsRegistry.VPN_IPV6
    var vpnTunIpv4Cidr by SettingsRegistry.VPN_TUN_IPV4_CIDR
    var vpnTunIpv6Cidr by SettingsRegistry.VPN_TUN_IPV6_CIDR
    var disablePrivateRangeBypass by SettingsRegistry.DISABLE_PRIVATE_RANGE_BYPASS
    var vpnPrivateRanges by SettingsRegistry.VPN_PRIVATE_RANGES
    var enableTunRouting by SettingsRegistry.ENABLE_TUN_ROUTING
    var killSwitch by SettingsRegistry.KILL_SWITCH

    // routing
    var currentRouteId by SettingsRegistry.CURRENT_ROUTE_ID
    var outboundDomainStrategy by SettingsRegistry.OUTBOUND_DOMAIN_STRATEGY
    var domainStrategy by SettingsRegistry.DOMAIN_STRATEGY
    var rulesetMirror by SettingsRegistry.RULESET_MIRROR
    var rulesetDownloadAfterVpn by SettingsRegistry.RULESET_DOWNLOAD_AFTER_VPN
    var blockQuic by SettingsRegistry.BLOCK_QUIC
    var rulesetUpdateInterval by SettingsRegistry.RULESET_UPDATE_INTERVAL
    var adblockEnable by SettingsRegistry.ADBLOCK_ENABLE
    var adblockSrs by SettingsRegistry.ADBLOCK_SRS
    var adblockRoutingOnly by SettingsRegistry.ADBLOCK_ROUTING_ONLY
    var adblockCname by SettingsRegistry.ADBLOCK_CNAME
    var adblockProtectionLevel by SettingsRegistry.ADBLOCK_PROTECTION_LEVEL
    var adblockBlockDohBypass by SettingsRegistry.ADBLOCK_BLOCK_DOH_BYPASS
    var adblockUpdateIntervalHours by SettingsRegistry.ADBLOCK_UPDATE_INTERVAL_HOURS
    var adblockUpdateWifiOnly by SettingsRegistry.ADBLOCK_UPDATE_WIFI_ONLY
    var adblockBypassApps by SettingsRegistry.ADBLOCK_BYPASS_APPS
    var adblockLoggingEnabled by SettingsRegistry.ADBLOCK_LOGGING_ENABLED
    var adblockLogRetentionDays by SettingsRegistry.ADBLOCK_LOG_RETENTION_DAYS
    var routeAutoUpdate by SettingsRegistry.ROUTE_AUTO_UPDATE
    var routeAutoUpdateLast by SettingsRegistry.ROUTE_AUTO_UPDATE_LAST

    // dns
    var remoteDns by SettingsRegistry.REMOTE_DNS
    var remoteDnsDisableIpv6 by SettingsRegistry.REMOTE_DNS_DISABLE_IPV6
    var directDns by SettingsRegistry.DIRECT_DNS
    var directDnsDisableIpv6 by SettingsRegistry.DIRECT_DNS_DISABLE_IPV6
    var remoteDnsHistory by SettingsRegistry.REMOTE_DNS_HISTORY
    var directDnsHistory by SettingsRegistry.DIRECT_DNS_HISTORY
    var coreBoxUnderlyingDns by SettingsRegistry.CORE_BOX_UNDERLYING_DNS
    var dnsFinalOut by SettingsRegistry.DNS_FINAL_OUT
    var enableDnsRouting by SettingsRegistry.ENABLE_DNS_ROUTING
    var fakedns by SettingsRegistry.FAKEDNS
    var fakeipDisableIpv6 by SettingsRegistry.FAKEIP_DISABLE_IPV6
    var dnsUseHosts by SettingsRegistry.DNS_USE_HOSTS
    var dnsPredefinedEnable by SettingsRegistry.DNS_PREDEFINED_ENABLE
    var dnsPredefinedRules by SettingsRegistry.DNS_PREDEFINED_RULES
    var dnsCacheCapacity by SettingsRegistry.DNS_CACHE_CAPACITY
    var dnsQueryTimeout by SettingsRegistry.DNS_QUERY_TIMEOUT
    var dnsOptimistic by SettingsRegistry.DNS_OPTIMISTIC
    var dnsOptimisticTimeout by SettingsRegistry.DNS_OPTIMISTIC_TIMEOUT
    var dnsDisableCache by SettingsRegistry.DNS_DISABLE_CACHE
    var dnsDisableExpire by SettingsRegistry.DNS_DISABLE_EXPIRE
    var dnsPersistCache by SettingsRegistry.DNS_PERSIST_CACHE
    var dnsReverseMapping by SettingsRegistry.DNS_REVERSE_MAPPING
    var useDnsObject by SettingsRegistry.USE_DNS_OBJECT
    var dnsObject by SettingsRegistry.DNS_OBJECT
    var dnsGroupEnable by SettingsRegistry.DNS_GROUP_ENABLE
    var dnsGroupMode by SettingsRegistry.DNS_GROUP_MODE
    var dnsGroupWinTtl by SettingsRegistry.DNS_GROUP_WIN_TTL
    var dnsGroupErrorTtl by SettingsRegistry.DNS_GROUP_ERROR_TTL
    var dnsMdnsEnable by SettingsRegistry.DNS_MDNS_ENABLE
    var dnsMdnsInterface by SettingsRegistry.DNS_MDNS_INTERFACE

    // presets
    var muxProtocol by SettingsRegistry.MUX_PROTOCOL
    var muxMode by SettingsRegistry.MUX_MODE
    var muxConcurrency by SettingsRegistry.MUX_CONCURRENCY
    var muxMaxConnections by SettingsRegistry.MUX_MAX_CONNECTIONS
    var muxMinStreams by SettingsRegistry.MUX_MIN_STREAMS
    var muxPadding by SettingsRegistry.MUX_PADDING
    var muxBrutal by SettingsRegistry.MUX_BRUTAL
    var muxBrutalUpMbps by SettingsRegistry.MUX_BRUTAL_UP_MBPS
    var muxBrutalDownMbps by SettingsRegistry.MUX_BRUTAL_DOWN_MBPS
    var muxDefaultOn by SettingsRegistry.MUX_DEFAULT_ON
    var xrayMuxConcurrency by SettingsRegistry.XRAY_MUX_CONCURRENCY
    var xrayMuxMaxConnections by SettingsRegistry.XRAY_MUX_MAX_CONNECTIONS
    var xrayMuxXudpConcurrency by SettingsRegistry.XRAY_MUX_XUDP_CONCURRENCY
    var xrayMuxXudpProxyUdp443 by SettingsRegistry.XRAY_MUX_XUDP_PROXY_UDP443
    var xrayMuxDefaultOn by SettingsRegistry.XRAY_MUX_DEFAULT_ON
    var fragmentDefaultOn by SettingsRegistry.FRAGMENT_DEFAULT_ON
    var fragmentImplementation by SettingsRegistry.FRAGMENT_IMPLEMENTATION
    var fragmentSize by SettingsRegistry.FRAGMENT_SIZE
    var fragmentSleep by SettingsRegistry.FRAGMENT_SLEEP
    var tlsTricksDefaultOn by SettingsRegistry.TLS_TRICKS_DEFAULT_ON
    var utlsFingerprint by SettingsRegistry.UTLS_FINGERPRINT
    var tlsSpoof by SettingsRegistry.TLS_SPOOF
    var tlsSpoofMethod by SettingsRegistry.TLS_SPOOF_METHOD
    var h2IdleTimeout by SettingsRegistry.H2_IDLE_TIMEOUT
    var h2KeepAlivePeriod by SettingsRegistry.H2_KEEP_ALIVE_PERIOD
    var h2StreamReceiveWindow by SettingsRegistry.H2_STREAM_RECEIVE_WINDOW
    var h2ConnectionReceiveWindow by SettingsRegistry.H2_CONNECTION_RECEIVE_WINDOW
    var h2MaxConcurrentStreams by SettingsRegistry.H2_MAX_CONCURRENT_STREAMS
    var quicInitialPacketSize by SettingsRegistry.QUIC_INITIAL_PACKET_SIZE
    var quicDisablePathMtuDiscovery by SettingsRegistry.QUIC_DISABLE_PATH_MTU_DISCOVERY

    // testing
    var testUrl by SettingsRegistry.TEST_URL
    var urlTestTimeoutMs by SettingsRegistry.URL_TEST_TIMEOUT_MS
    var urlTestCheckStall by SettingsRegistry.URL_TEST_CHECK_STALL
    var testConcurrent by SettingsRegistry.TEST_CONCURRENT
    var directTestUrl by SettingsRegistry.DIRECT_TEST_URL
    var exitCountryLookup by SettingsRegistry.EXIT_COUNTRY_LOOKUP
    var exitIpDisplayMode by SettingsRegistry.EXIT_IP_DISPLAY_MODE
    var exitLookupProvider by SettingsRegistry.EXIT_LOOKUP_PROVIDER
    var speedTestMode by SettingsRegistry.SPEED_TEST_MODE
    var speedTestTimeoutMs by SettingsRegistry.SPEED_TEST_TIMEOUT_MS
    var simpleDlUrl by SettingsRegistry.SIMPLE_DL_URL

    // subscriptions (network)
    var userAgent2 by SettingsRegistry.USER_AGENT2
    var netUseProxy by SettingsRegistry.NET_USE_PROXY
    var netInsecure by SettingsRegistry.NET_INSECURE
    var subAutoUpdate by SettingsRegistry.SUB_AUTO_UPDATE
    var subAutoUpdateLast by SettingsRegistry.SUB_AUTO_UPDATE_LAST
    var subClear by SettingsRegistry.SUB_CLEAR
    var subShowChangePopup by SettingsRegistry.SUB_SHOW_CHANGE_POPUP
    var subSendHwid by SettingsRegistry.SUB_SEND_HWID
    var subCustomHwidParams by SettingsRegistry.SUB_CUSTOM_HWID_PARAMS
    var allowStoppingActiveProfile by SettingsRegistry.ALLOW_STOPPING_ACTIVE_PROFILE
    var subTlsVersion by SettingsRegistry.SUB_TLS_VERSION
    var subHttpVersion by SettingsRegistry.SUB_HTTP_VERSION
    var subRespectServerInterval by SettingsRegistry.SUB_RESPECT_SERVER_INTERVAL

    // warp
    var enableWarp by SettingsRegistry.ENABLE_WARP
    var enableTor by SettingsRegistry.ENABLE_TOR
    var warpMode by SettingsRegistry.WARP_MODE
    var warpEp by SettingsRegistry.WARP_EP
    var warpPrivateKey by SettingsRegistry.WARP_PRIVATE_KEY
    var warpPublicKey by SettingsRegistry.WARP_PUBLIC_KEY
    var warpIfcAddrs by SettingsRegistry.WARP_IFC_ADDRS
    var warpReserved by SettingsRegistry.WARP_RESERVED
    var warpAmneziaPackets by SettingsRegistry.WARP_AMNEZIA_PACKETS
    var warpTosAccepted by SettingsRegistry.WARP_TOS_ACCEPTED
    var warpMasqueEp by SettingsRegistry.WARP_MASQUE_EP
    var warpMasquePrivateKey by SettingsRegistry.WARP_MASQUE_PRIVATE_KEY
    var warpMasquePeerPublicKey by SettingsRegistry.WARP_MASQUE_PEER_PUBLIC_KEY
    var warpMasqueIfcAddrs by SettingsRegistry.WARP_MASQUE_IFC_ADDRS
    var warpMasqueSni by SettingsRegistry.WARP_MASQUE_SNI
    var warpMasqueHttpMode by SettingsRegistry.WARP_MASQUE_HTTP_MODE
    var warpApiHosts by SettingsRegistry.WARP_API_HOSTS
    var warpApiTlsFragment by SettingsRegistry.WARP_API_TLS_FRAGMENT
    var warpApiTlsRecordFragment by SettingsRegistry.WARP_API_TLS_RECORD_FRAGMENT
    var warpApiTlsFragmentFallbackDelay by SettingsRegistry.WARP_API_TLS_FRAGMENT_FALLBACK_DELAY

    // core
    var logLevel by SettingsRegistry.LOG_LEVEL
    var xrayLogLevel by SettingsRegistry.XRAY_LOG_LEVEL
    var forwardCoreLogs by SettingsRegistry.FORWARD_CORE_LOGS
    var coreLogsVerbose by SettingsRegistry.CORE_LOGS_VERBOSE
    var debugApiEnabled by SettingsRegistry.DEBUG_API_ENABLED
    var debugApiPort by SettingsRegistry.DEBUG_API_PORT
    var debugApiToken: String
        get() = SettingsRegistry.DEBUG_API_TOKEN.read(configurationStore).ifEmpty {
            UUID.randomUUID().toString().replace("-", "").also { debugApiToken = it }
        }
        set(value) = SettingsRegistry.DEBUG_API_TOKEN.write(configurationStore, value)
    var enableStats by SettingsRegistry.ENABLE_STATS
    var disableTrafficStats by SettingsRegistry.DISABLE_TRAFFIC_STATS
    var coreBoxClashApi by SettingsRegistry.CORE_BOX_CLASH_API
    var coreBoxClashListenAddr by SettingsRegistry.CORE_BOX_CLASH_LISTEN_ADDR
    var coreBoxClashApiSecret by SettingsRegistry.CORE_BOX_CLASH_API_SECRET

    /** core_box_api_secret; an empty one is replaced by a random one and saved, as SettingsRepo.cpp:15-19 does. */
    var coreBoxApiSecret: String
        get() = SettingsRegistry.CORE_BOX_API_SECRET.read(configurationStore).ifEmpty {
            UUID.randomUUID().toString().replace("-", "").also { coreBoxApiSecret = it }
        }
        set(value) = SettingsRegistry.CORE_BOX_API_SECRET.write(configurationStore, value)

    var coreBoxApiPort by SettingsRegistry.CORE_BOX_API_PORT
    var coreDnsInPort by SettingsRegistry.CORE_DNS_IN_PORT
    var defaultCore by SettingsRegistry.DEFAULT_CORE
    var xrayVlessPreference by SettingsRegistry.XRAY_VLESS_PREFERENCE
    var xrayGeoipUrl by SettingsRegistry.XRAY_GEOIP_URL
    var xrayGeositeUrl by SettingsRegistry.XRAY_GEOSITE_URL
    var skipCert by SettingsRegistry.SKIP_CERT
    var useMozillaCerts by SettingsRegistry.USE_MOZILLA_CERTS
    private var historySetting by SettingsRegistry.CONNECTION_HISTORY
    internal var connectionHistory: ConnectionHistory
        get() = ConnectionHistory.parse(historySetting) ?: ConnectionHistory()
        set(value) { historySetting = value.encoded }

    var enablePcap by SettingsRegistry.ENABLE_PCAP
    private var pcapLimitPair by SettingsRegistry.PCAP_LIMITS
    internal var pcapLimits: PcapLimits
        get() = PcapLimits.parse(pcapLimitPair) ?: PcapLimits()
        set(value) { pcapLimitPair = value.encoded }
    var showConfigSecurity by SettingsRegistry.SHOW_CONFIG_SECURITY
    var showConfigCore by SettingsRegistry.SHOW_CONFIG_CORE
    var xrayUseSystemCa by SettingsRegistry.XRAY_USE_SYSTEM_CA
    var enableNtp by SettingsRegistry.ENABLE_NTP
    var ntpServerAddress by SettingsRegistry.NTP_SERVER_ADDRESS
    var ntpServerPort by SettingsRegistry.NTP_SERVER_PORT
    var ntpInterval by SettingsRegistry.NTP_INTERVAL
    var ntpOutbound by SettingsRegistry.NTP_OUTBOUND

    // Root Transparent Inbounds & lx engine
    var tproxyInboundEnable by SettingsRegistry.TPROXY_INBOUND_ENABLE
    var tproxyInboundPort by SettingsRegistry.TPROXY_INBOUND_PORT
    var tproxyInboundNetwork by SettingsRegistry.TPROXY_INBOUND_NETWORK
    var redirectInboundEnable by SettingsRegistry.REDIRECT_INBOUND_ENABLE
    var redirectInboundPort by SettingsRegistry.REDIRECT_INBOUND_PORT
    var lxWgIdleSuspend by SettingsRegistry.LX_WG_IDLE_SUSPEND
    var lxWgIdleTeardown by SettingsRegistry.LX_WG_IDLE_TEARDOWN
    var lxWgLazyBuild by SettingsRegistry.LX_WG_LAZY_BUILD
    var lxWgConnectedSocket by SettingsRegistry.LX_WG_CONNECTED_SOCKET
    var lxMasqueIdleTimeout by SettingsRegistry.LX_MASQUE_IDLE_TIMEOUT
    var lxFastFail by SettingsRegistry.LX_FAST_FAIL
    var lxTrustTunnelIdleTimeout by SettingsRegistry.LX_TRUSTTUNNEL_IDLE_TIMEOUT
    var lxSniffGuardTlsMethod by SettingsRegistry.LX_SNIFF_GUARD_TLS_METHOD
    var lxCustomJson by SettingsRegistry.LX_CUSTOM_JSON

    /** core_box_clash_api is on: a positive port. */
    val clashApiEnabled: Boolean get() = coreBoxClashApi > 0

    /** core_box_api_port is on: the sing-box API serves the dashboard on that loopback port. */
    val apiDashboardEnabled: Boolean get() = coreBoxApiPort > 0

    // ------------------------------------------------------------------------------------------------ old cache, DO NOT ADD

    var dirty by profileCacheStore.boolean(Key.PROFILE_DIRTY)
    var editingId by profileCacheStore.long(Key.PROFILE_ID)
    var editingGroup by profileCacheStore.long(Key.PROFILE_GROUP)

    var serverConfig by profileCacheStore.string(Key.SERVER_CONFIG)

    var groupName by profileCacheStore.string(Key.GROUP_NAME)
    /** 0 basic, 1 subscription: only chosen while creating a group. */
    var groupType by profileCacheStore.stringToInt(Key.GROUP_TYPE)

    var subscriptionLink by profileCacheStore.string(Key.SUBSCRIPTION_LINK)

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
    }
}
