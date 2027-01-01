package io.nekohasekai.sagernet.ui

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.RemoteException
import android.view.FocusFinder
import android.view.KeyEvent
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import androidx.activity.addCallback
import android.content.res.ColorStateList
import android.graphics.Color
import com.google.android.material.color.MaterialColors
import androidx.annotation.IdRes
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePaddingRelative
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceDataStore
import com.google.android.material.behavior.HideViewOnScrollBehavior
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.ktx.showExpressive
import com.google.android.material.navigation.NavigationView
import io.nekohasekai.sagernet.widget.DockController
import io.nekohasekai.sagernet.widget.DockStyle
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficDataBatch
import io.nekohasekai.sagernet.bg.VpnAuthClient
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.adblock.AdBlockStartCard
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SettingsRegistry
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.database.backup.BackupEntry
import io.nekohasekai.sagernet.databinding.LayoutMainBinding
import io.nekohasekai.sagernet.ktx.alert
import io.nekohasekai.sagernet.ktx.animationsEnabled
import io.nekohasekai.sagernet.ktx.closeNavigation
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.ktx.isPreview
import io.nekohasekai.sagernet.ktx.launchCustomTab
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.openNavigation
import io.nekohasekai.sagernet.database.SettingsMapper
import io.nekohasekai.sagernet.outbound.`import`.ProfileImport
import io.nekohasekai.sagernet.ui.route.RouteImports
import io.nekohasekai.sagernet.ui.settings.CoreSettingsFragment
import io.nekohasekai.sagernet.ui.settings.DnsSettingsFragment
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.ui.MessageStore
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.database.RouteManager
import io.nekohasekai.sagernet.utils.AppLocale
import io.nekohasekai.sagernet.utils.AppShortcuts
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.PlatformNotifications
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.WifiStateAccess
import io.nekohasekai.sagernet.widget.ExitIp
import io.nekohasekai.sagernet.widget.bars
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.drawerlayout.widget.DrawerLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class MainActivity : ThemedActivity(),
    SagerConnection.Callback,
    OnPreferenceDataStoreChangeListener,
    NavigationView.OnNavigationItemSelectedListener {

    companion object {
        /** Texts to import (the QR scanner): URLs and deep links one by one, the rest as one import. */
        const val EXTRA_IMPORT_TEXTS = "importTexts"

        @Volatile
        private var lastAppliedHideFromRecentApps: Boolean? = null

        @Volatile
        private var lastAppliedHideTaskId: Int = -1
    }

    private lateinit var dock: DockController
    private val controls get() = binding.floatingToolbar
    lateinit var binding: LayoutMainBinding
    lateinit var navigation: NavigationView
    private var currentMainFragment: ToolbarFragment? = null
    private var screenCommitInFlight = false
    private val screensBeingRemoved = mutableSetOf<Fragment>()
    private var discardDockCache = false
    private var resumeCheckJob: Job? = null
    private var appliedLocaleTags: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch(Dispatchers.IO) { AdBlockStartCard.initialize(applicationContext) }
        appliedLocaleTags = resources.configuration.locales.toLanguageTags()
        MessageStore.setCurrentActivity(this)
        val animateInitialControls = savedInstanceState == null

        binding = LayoutMainBinding.inflate(layoutInflater)
        val isAmoled = Theme.isAnyAmoled(this)
        val isBlackTheme = Theme.isBlackTheme(this)
        dock = DockController(controls, DockStyle.saved(), binding.navigationRail != null)
        dock.connection(DataStore.serviceState, animate = false)
        if (DataStore.liveBackground != 0) {
            binding.drawerLayout.setBackgroundColor(Color.TRANSPARENT)
        }
        if (themeResId !in intArrayOf(
                R.style.Theme_SagerNet_Black,
                // The White theme and its night fallback read ?itemShapeFillColor too, so the selection stays visible
                R.style.Theme_SagerNet_White,
                R.style.Theme_SagerNet_LightGray
            )
        ) {
            navigation = binding.navView
            binding.drawerLayout.removeView(binding.navViewBlack)
        } else {
            navigation = binding.navViewBlack
            binding.drawerLayout.removeView(binding.navView)
        }
        val drawerBgColor = when {
            isAmoled || isBlackTheme -> Color.BLACK
            else -> MaterialColors.getColor(binding.root, android.R.attr.colorBackground, Color.BLACK)
        }
        navigation.setBackgroundColor(drawerBgColor)
        navigation.backgroundTintList = ColorStateList.valueOf(drawerBgColor)
        syncMainLiveBackgroundSurfaces()
        ExpressiveSettingsHelper.applyDrawerMaskedIcons(navigation, this)
        navigation.getHeaderView(0)?.findViewById<android.widget.TextView>(R.id.drawerVersionBadge)?.text = "v${BuildConfig.VERSION_NAME}"
        navigation.setNavigationItemSelectedListener(this)
        binding.root.findViewById<com.google.android.material.navigationrail.NavigationRailView>(R.id.navigation_rail)?.let { rail ->
            rail.setOnItemSelectedListener { item ->
                when (item.itemId) {
                    R.id.nav_home, R.id.nav_configuration, R.id.nav_route, R.id.nav_tools ->
                        selectDockDestination(item.itemId, rail.findViewById<View>(item.itemId) ?: rail)
                    else -> false
                }
            }
        }
        // Keep the status bar clear even when the drawer header scrolls off screen.
        ViewCompat.setOnApplyWindowInsetsListener(binding.drawerLayout) { _, insets ->
            val bars = insets.bars()
            val rtl = navigation.layoutDirection == View.LAYOUT_DIRECTION_RTL
            navigation.updatePaddingRelative(start = if (rtl) bars.right else bars.left, top = bars.top)
            insets
        }
        // The drawer's surface runs under the status bar: the icons follow it while the drawer is mostly open.
        binding.drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            private var overDrawer = false
            override fun onDrawerOpened(drawerView: View) {
                syncDrawerLiveBackground(drawerVisible = true)
                syncDrawerCheckedItem(
                    visibleScreen()
                        ?: currentMainFragment,
                )
            }

            override fun onDrawerClosed(drawerView: View) {
                syncDrawerLiveBackground(drawerVisible = false)
            }

            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                if (slideOffset > 0f) {
                    syncDrawerLiveBackground(drawerVisible = true)
                }
                if ((slideOffset > 0.5f) == overDrawer) return
                overDrawer = !overDrawer
                WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
                    if (overDrawer) !Theme.usingNightMode() else lightStatusBar
            }
        })

        if (savedInstanceState == null) {
            displayFragmentWithId(R.id.nav_home)
        } else {
            currentMainFragment =
                visibleScreen() as? ToolbarFragment
            syncDrawerCheckedItem(currentMainFragment)
            syncMainControls(currentMainFragment, showWhenConnected = false, animate = false)
        }
        onBackPressedDispatcher.addCallback {
            when {
                binding.drawerLayout.isOpen -> binding.drawerLayout.closeNavigation()
                (currentMainFragment ?: visibleScreen()) is HomeFragment -> moveTaskToBack(true)
                else -> displayFragmentWithId(R.id.nav_home)
            }
        }

        TooltipCompat.setTooltipText(controls.toolbarNavHome, getString(R.string.menu_home))
        TooltipCompat.setTooltipText(controls.toolbarNavProfiles, getString(R.string.menu_configuration))
        TooltipCompat.setTooltipText(controls.toolbarNavRoute, getString(R.string.menu_route))
        TooltipCompat.setTooltipText(controls.toolbarNavTools, getString(R.string.menu_tools))
        controls.toolbarNavHome.setOnClickListener {
            selectDockDestination(R.id.nav_home, it)
        }
        controls.toolbarNavProfiles.setOnClickListener {
            selectDockDestination(R.id.nav_configuration, it)
        }
        controls.toolbarNavRoute.setOnClickListener {
            selectDockDestination(R.id.nav_route, it)
        }
        controls.toolbarNavTools.setOnClickListener {
            selectDockDestination(R.id.nav_tools, it)
        }
        controls.fab.setOnClickListener {
            toggleService(it)
        }

        setContentView(binding.root)
        currentMainFragment =
            visibleScreen() as? ToolbarFragment
                ?: currentMainFragment
        if (!animateInitialControls) {
            syncMainControls(showWhenConnected = false, animate = false)
        }
        changeState(
            BaseService.State.Idle,
            animate = false,
            animateControls = animateInitialControls,
        )
        connection.connect(this, this)
        DataStore.configurationStore.registerChangeListener(this)

        if (savedInstanceState == null) intent?.let(::handleImportIntent)
        SubscriptionReportDialog.observe(this)

        lifecycleScope.launch {
            val dashboardEnabled = withContext(Dispatchers.IO) { DataStore.apiDashboardEnabled }
            if (!isFinishing && !isDestroyed) refreshNavMenu(dashboardEnabled)
        }

        if (savedInstanceState == null) {
            firstStart.start()
            if (intent?.getBooleanExtra(PlatformNotifications.EXTRA_WIFI_PERMISSION, false) == true) wifiFlow.run()
        }
        runOnDefaultDispatcher { AppShortcuts.publish(applicationContext) }

        if (isPreview) {
            lifecycleScope.launch {
                val dismissedVersion = withContext(Dispatchers.IO) { DataStore.previewHintDismissedVersion }
                if (!isFinishing && !isDestroyed && dismissedVersion != BuildConfig.VERSION_NAME) {
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle(BuildConfig.VERSION_NAME)
                        .setMessage(R.string.preview_version_hint)
                        .setPositiveButton(android.R.string.ok, null)
                        .setNeutralButton(R.string.preview_hint_dont_show_again) { _, _ ->
                            runOnIoDispatcher { DataStore.previewHintDismissedVersion = BuildConfig.VERSION_NAME }
                        }
                        .showExpressive()
                }
            }
        }
    }

    private data class ResumeStateSnapshot(
        val serviceError: String,
        val serviceErrorDns: Boolean,
        val serviceErrorGeo: Boolean,
        val serviceErrorRuleSets: Boolean,
        val hideFromRecentApps: Boolean,
    )

    private fun syncDrawerLiveBackground(drawerVisible: Boolean) {
        val style = DataStore.liveBackground
        io.nekohasekai.sagernet.widget.LiveBackgroundView.syncOverlay(
            container = navigation,
            style = style,
            visibleWhenActive = drawerVisible,
        )
    }

    private fun syncMainLiveBackgroundSurfaces() {
        val liveEnabled = DataStore.liveBackground != io.nekohasekai.sagernet.widget.LiveBackgroundView.STYLE_OFF
        val fallbackBg = if (Theme.isBlackTheme(this)) {
            Color.BLACK
        } else {
            MaterialColors.getColor(
                binding.drawerLayout,
                android.R.attr.colorBackground,
                Color.BLACK,
            )
        }
        val surfaceBg = if (liveEnabled) Color.TRANSPARENT else fallbackBg
        binding.drawerLayout.setBackgroundColor(surfaceBg)
        binding.root.findViewById<View>(R.id.navigation_rail)?.setBackgroundColor(surfaceBg)
        syncDrawerLiveBackground(drawerVisible = binding.drawerLayout.isDrawerOpen(GravityCompat.START))
        val fragmentView = visibleScreen()?.view
        if (fragmentView != null) {
            fragmentView.setBackgroundColor(surfaceBg)
            fragmentView.findViewById<View>(R.id.appbar)?.setBackgroundColor(surfaceBg)
        }
    }

    override fun onResume() {
        super.onResume()
        syncMainLiveBackgroundSurfaces()
        MessageStore.setCurrentActivity(this)
        val currentTaskId = taskId
        resumeCheckJob?.cancel()
        resumeCheckJob = lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val error = DataStore.serviceError
                val hide = DataStore.hideFromRecentApps
                if (error.isNotEmpty()) {
                    ResumeStateSnapshot(
                        serviceError = error,
                        serviceErrorDns = DataStore.serviceErrorDns,
                        serviceErrorGeo = DataStore.serviceErrorGeo,
                        serviceErrorRuleSets = DataStore.serviceErrorRuleSets,
                        hideFromRecentApps = hide,
                    )
                } else {
                    ResumeStateSnapshot(
                        serviceError = "",
                        serviceErrorDns = false,
                        serviceErrorGeo = false,
                        serviceErrorRuleSets = false,
                        hideFromRecentApps = hide,
                    )
                }
            }
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || isFinishing || isDestroyed) {
                return@launch
            }
            if (snapshot.serviceError.isNotEmpty()) {
                showServiceError(
                    snapshot.serviceError,
                    dns = snapshot.serviceErrorDns,
                    geo = snapshot.serviceErrorGeo,
                    ruleSets = snapshot.serviceErrorRuleSets,
                )
            }
            val hide = snapshot.hideFromRecentApps
            val lastHide = lastAppliedHideFromRecentApps
            if (lastHide == null && !hide) {
                lastAppliedHideFromRecentApps = false
                lastAppliedHideTaskId = currentTaskId
            } else if (lastHide != hide || lastAppliedHideTaskId != currentTaskId) {
                applyHideFromRecentApps(hide)
            }
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        val restoredFragment =
            visibleScreen() as? ToolbarFragment
        if (!screenCommitInFlight && restoredFragment != null && restoredFragment !== currentMainFragment) {
            currentMainFragment = restoredFragment
            syncMainControls(
                fragment = restoredFragment,
                showWhenConnected = DataStore.serviceState == BaseService.State.Connected,
                animate = false,
            )
        }
        syncDrawerCheckedItem()
    }

    fun applyHideFromRecentApps(hide: Boolean) {
        val currentTaskId = taskId
        lastAppliedHideFromRecentApps = hide
        lastAppliedHideTaskId = currentTaskId
        val appContext = applicationContext
        runOnIoDispatcher {
            try {
                val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val tasks = activityManager.appTasks
                if (tasks.isNotEmpty()) {
                    tasks[0].setExcludeFromRecents(hide)
                }
            } catch (e: Exception) {
                Logs.w("Failed to set excludeFromRecents: ${e.message}")
            }
        }
    }

    /** The dashboard item follows the sing-box API (core_box_api_port), which serves the dashboard. */
    fun refreshNavMenu(dashboard: Boolean) {
        if (::navigation.isInitialized) {
            navigation.menu.findItem(R.id.nav_traffic)?.isVisible = dashboard
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val newLocaleTags = newConfig.locales.toLanguageTags()
        if (newLocaleTags != appliedLocaleTags) {
            appliedLocaleTags = newLocaleTags
            applyLocaleChangeInPlace(newConfig)
        }
    }

    private fun applyLocaleChangeInPlace(newConfig: Configuration) {
        val decor = window?.decorView as? ViewGroup
        val snapshot = AppLocale.consumeTransitionSnapshot()
            ?: decor?.let { AppLocale.captureScaledSnapshot(it) }
        val overlay = if (decor != null && snapshot != null) {
            ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_XY
                setImageBitmap(snapshot)
                isClickable = false
                isFocusable = false
            }.also {
                decor.addView(
                    it,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
        } else {
            null
        }

        window?.decorView?.layoutDirection = newConfig.layoutDirection

        if (::navigation.isInitialized) {
            navigation.post {
                if (isFinishing || isDestroyed) return@post
                val dashboardVisible = navigation.menu.findItem(R.id.nav_traffic)?.isVisible ?: false
                navigation.menu.clear()
                navigation.inflateMenu(R.menu.main_drawer_menu)
                ExpressiveSettingsHelper.applyDrawerMaskedIcons(navigation, this)
                refreshNavMenu(dashboardVisible)
                syncDrawerCheckedItem(currentMainFragment)
            }
        }

        if (::binding.isInitialized) {
            TooltipCompat.setTooltipText(controls.toolbarNavHome, getString(R.string.menu_home))
            TooltipCompat.setTooltipText(controls.toolbarNavProfiles, getString(R.string.menu_configuration))
            TooltipCompat.setTooltipText(controls.toolbarNavRoute, getString(R.string.menu_route))
            TooltipCompat.setTooltipText(controls.toolbarNavTools, getString(R.string.menu_tools))
        }

        val screen = visibleScreen()
        discardDockCache = screen is ToolbarFragment && screen.isDockScreen()
        when (val current = screen) {
            is SettingsFragment -> current.reloadForLocale()
            is HomeFragment -> displayFragmentWithId(R.id.nav_home)
            is ConfigurationFragment -> displayFragmentWithId(R.id.nav_configuration)
            is GroupFragment -> displayFragmentWithId(R.id.nav_group)
            is RouteFragment -> displayFragmentWithId(R.id.nav_route)
            is ToolsFragment -> displayFragmentWithId(R.id.nav_tools)
            is LogcatFragment -> displayFragmentWithId(R.id.nav_logcat)
            is DashboardFragment -> displayFragmentWithId(R.id.nav_traffic)
            is LiveGraphsFragment -> displayFragmentWithId(R.id.nav_live_graphs)
            is StatisticsFragment -> displayFragmentWithId(R.id.nav_statistics)
            is AboutFragment -> displayFragmentWithId(R.id.nav_about)
        }

        if (overlay != null && decor != null && snapshot != null) {
            // Wait for the newly inflated locale content to complete layout + first draw pass
            // before fading out the snapshot (eliminates the cold-load black flash on first switch).
            decor.post {
                overlay.postOnAnimation {
                    overlay.postOnAnimation {
                        overlay.animate()
                            .withLayer()
                            .alpha(0f)
                            .setDuration(220L)
                            .setInterpolator(DecelerateInterpolator())
                            .withEndAction {
                                decor.removeView(overlay)
                                if (!snapshot.isRecycled) snapshot.recycle()
                            }
                            .start()
                    }
                }
            }
        } else if (snapshot != null && !snapshot.isRecycled) {
            snapshot.recycle()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        if (intent.getBooleanExtra(PlatformNotifications.EXTRA_WIFI_PERMISSION, false)) {
            wifiFlow.run()
            return
        }

        handleImportIntent(intent)
    }

    /** VIEW links and files, SEND / SEND_MULTIPLE streams and texts, and the texts of the QR scanner ([EXTRA_IMPORT_TEXTS]). */
    private fun handleImportIntent(intent: Intent) {
        intent.getStringArrayListExtra(EXTRA_IMPORT_TEXTS)?.let {
            SubscribeFlows.importTexts(this, it)
            return
        }
        when (intent.action) {
            Intent.ACTION_VIEW -> openLink(intent.data ?: return)
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                if (stream != null) {
                    openFile(stream)
                } else {
                    intent.getStringExtra(Intent.EXTRA_TEXT)?.let { SubscribeFlows.importText(this, it) }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val streams = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                if (streams.size == 1) openFile(streams[0]) else SubscribeFlows.importUris(this, streams)
            }
        }
    }

    /**
     * Files go to the backup restore or the text import; subscription links show the Groups screen and ask; route and
     * other deep-link commands follow V4War deep links; profile links are confirmed before the import.
     */
    private fun openLink(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        if (scheme == "content" || scheme == "file") return openFile(uri)
        val link = uri.toString()
        if (SubscribeFlows.subscribeLink(link) != null) displayFragmentWithId(R.id.nav_group)
        if (scheme == "clash" || (scheme == "v4war" || scheme == "throne") && !uri.host.equals("add", ignoreCase = true)) {
            SubscribeFlows.importText(this, link)
        } else {
            runOnDefaultDispatcher { importProfile(uri) }
        }
    }

    private fun openFile(uri: Uri) {
        // Sniffing the backup magic may read a cloud file over the network.
        runOnDefaultDispatcher {
            if (!BackupEntry.open(this@MainActivity, uri)) SubscribeFlows.importUris(this@MainActivity, listOf(uri))
        }
    }

    /** Deep-link route and remote-route imports (deep link, QR code, clipboard); the Routes screen shows the result. */
    fun importRouteLink(text: String) {
        RouteImports.importLink(this, text) { displayFragmentWithId(R.id.nav_route) }
    }

    /** Opens one settings sub-screen, e.g. Settings › Routing, optionally returning to [returnNavId] on back. */
    fun openSettingsScreen(fragmentClass: String, title: CharSequence, returnNavId: Int = 0) {
        displayFragment(SettingsFragment.forScreen(fragmentClass, title, returnNavId))
        navigation.menu.findItem(if (returnNavId != 0) returnNavId else R.id.nav_settings).isChecked = true
    }

    private val nextUrlTestRequestId = AtomicInteger(1)
    private val pendingUrlTests = ConcurrentHashMap<Int, CompletableDeferred<Result<Int>>>()

    suspend fun urlTest(): Int {
        val service = connection.service
        if (!DataStore.serviceState.connected || service == null) {
            error("not started")
        }
        val requestId = nextUrlTestRequestId.getAndIncrement()
        val deferred = CompletableDeferred<Result<Int>>()
        pendingUrlTests[requestId] = deferred
        try {
            service.startUrlTest(requestId)
            return deferred.await().getOrThrow()
        } finally {
            pendingUrlTests.remove(requestId, deferred)
        }
    }

    override fun cbUrlTestResult(requestId: Int, latencyMs: Int, error: String?) {
        val deferred = pendingUrlTests.remove(requestId) ?: return
        if (error.isNullOrEmpty()) {
            deferred.complete(Result.success(latencyMs))
        } else {
            deferred.complete(Result.failure(IllegalStateException(error)))
        }
    }

    private fun failPendingUrlTests(cause: Throwable) {
        val keys = pendingUrlTests.keys.toList()
        for (key in keys) {
            pendingUrlTests.remove(key)?.complete(Result.failure(cause))
        }
    }

    /** A profile link opened from outside: confirmed, then imported into the current group. */
    suspend fun importProfile(uri: Uri) {
        val link = uri.toString()
        val result = try {
            ProfileImport.parse(link, SettingsMapper.xrayVlessPreference(), SettingsMapper.buildContext())
        } catch (e: Exception) {
            onMainDispatcher {
                alert(e.readableMessage).show()
            }
            return
        }
        for (message in result.messages) Logs.w(message)
        val profile = result.outbounds.firstOrNull()
        if (profile == null) {
            val missingPlugin = PluginManager.isOnlyMissingPluginLinks(this@MainActivity, link)
            if (missingPlugin != null) {
                onMainDispatcher {
                    PluginManagerActivity.openForMissingPlugin(
                        this@MainActivity,
                        missingPlugin.entry.protocolType,
                        missingPlugin.scheme,
                    )
                }
                return
            }
            val report = result.report()
            onMainDispatcher {
                if (report.hasProblems()) {
                    report.offerLinkedSubscriptions()
                    SubscriptionReportDialog.show(this@MainActivity, getString(R.string.validation_import_title), report.text(), report.actions)
                } else {
                    alert(getString(R.string.no_proxies_found)).show()
                }
            }
            return
        }

        onMainDispatcher {
            ImportGroupPicker.pick(
                activity = this@MainActivity,
                title = getString(R.string.profile_import),
                message = getString(R.string.import_choose_group_single, profile.displayName()),
                suggestedNewGroupName = profile.displayType(),
            ) { targetGid, _ ->
                SubscribeFlows.importIntoGroup(
                    activity = this@MainActivity,
                    files = listOf(link),
                    gid = targetGid,
                    switchToGroup = true,
                )
            }
        }
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        if (item.isChecked) {
            binding.drawerLayout.closeNavigation()
            return true
        }
        val source = navigation.findViewById<View>(item.itemId) ?: navigation
        HapticHelper.perform(this, source, HapticHelper.HapticKind.SELECTION)
        return displayFragmentWithId(item.itemId)
    }

    internal fun selectDockDestination(@IdRes id: Int, source: View): Boolean {
        if (drawerMenuIdForFragment(currentMainFragment ?: visibleScreen()) == id) return true
        HapticHelper.perform(this, source, HapticHelper.HapticKind.SELECTION)
        return displayFragmentWithId(id)
    }


    // findFragmentById can return the last added tab even while it is hidden.
    private fun visibleScreen() = supportFragmentManager.fragments.lastOrNull {
        it.id == R.id.fragment_holder && !it.isHidden
    }

    private fun dockIndex(fragment: Any?) = when (fragment) {
        is HomeFragment -> 0
        is ConfigurationFragment -> 1
        is RouteFragment -> 2
        is ToolsFragment -> 3
        else -> -1
    }

    private fun ToolbarFragment.isDockScreen() = dockIndex(this) >= 0

    private fun commitScreen(target: ToolbarFragment) {
        val manager = supportFragmentManager
        if (screenCommitInFlight || isFinishing || isDestroyed || manager.isDestroyed) return
        val previous = visibleScreen()
        if (previous === target) return

        val transaction = manager.beginTransaction().setReorderingAllowed(true)
        if (previous != null) {
            val forward = when {
                !target.isDockScreen() -> true
                dockIndex(previous) < 0 -> false
                else -> dockIndex(target) > dockIndex(previous)
            }
            transaction.setCustomAnimations(binding.root.screenEnter(forward), 0)
        }

        val retainTabs = target.isDockScreen() && !discardDockCache
        discardDockCache = false
        for (fragment in manager.fragments) {
            if (fragment.id != R.id.fragment_holder || fragment === target) continue
            val canKeep = retainTabs && fragment is ToolbarFragment && fragment.isDockScreen() &&
                fragment.javaClass != target.javaClass &&
                (fragment !is HomeFragment || !fragment.editingCards) &&
                (fragment !is ConfigurationFragment || !fragment.selection.active)
            if (canKeep) {
                if (!fragment.isHidden) transaction.hide(fragment).setMaxLifecycle(fragment, Lifecycle.State.STARTED)
            } else {
                transaction.remove(fragment)
                screensBeingRemoved.add(fragment)
            }
        }
        if (target.isAdded) {
            transaction.show(target).setMaxLifecycle(target, Lifecycle.State.RESUMED)
        } else {
            transaction.add(R.id.fragment_holder, target)
        }
        screenCommitInFlight = true
        transaction.runOnCommit {
            screenCommitInFlight = false
            screensBeingRemoved.clear()
            val next = currentMainFragment
            if (next != null && next !== target) commitScreen(next)
        }.commitAllowingStateLoss()
    }

    fun displayFragment(fragment: ToolbarFragment) {
        currentMainFragment = fragment
        syncDrawerCheckedItem(fragment)
        if (::binding.isInitialized) {
            syncMainControls(fragment, showWhenConnected = false, animate = visibleScreen() != null)
            val drawer = binding.drawerLayout
            for (edge in intArrayOf(GravityCompat.START, GravityCompat.END)) {
                if (drawer.isDrawerVisible(edge)) drawer.closeDrawer(edge, animationsEnabled())
            }
        }
        commitScreen(fragment)
    }

    private fun clearMenuChecks(menu: android.view.Menu) {
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            if (item.isCheckable) item.isChecked = false
            item.subMenu?.let { clearMenuChecks(it) }
        }
    }

    private fun drawerMenuIdForFragment(fragment: Any?): Int? = when (fragment) {
        is HomeFragment -> R.id.nav_home
        is ConfigurationFragment -> R.id.nav_configuration
        is GroupFragment -> R.id.nav_group
        is RouteFragment -> R.id.nav_route
        is SettingsFragment -> R.id.nav_settings
        is DashboardFragment -> R.id.nav_traffic
        is ToolsFragment -> R.id.nav_tools
        is LogcatFragment -> R.id.nav_logcat
        is LiveGraphsFragment -> R.id.nav_live_graphs
        is StatisticsFragment -> R.id.nav_statistics
        is AboutFragment -> R.id.nav_about
        else -> null
    }

    private fun syncDrawerCheckedItem(fragment: Any? = currentMainFragment) {
        if (!::navigation.isInitialized) return
        clearMenuChecks(navigation.menu)
        val targetId = drawerMenuIdForFragment(fragment) ?: return
        navigation.setCheckedItem(targetId)
        navigation.menu.findItem(targetId)?.isChecked = true
    }

    private fun syncFloatingToolbarSelection(fragment: Any?) {
        controls.fab.setHomeActionMode(false)
        val index = dockIndex(fragment)
        if (index >= 0) dock.select(index)
    }

    private fun syncMainControls(
        fragment: Any? = currentMainFragment
            ?: visibleScreen(),
        @Suppress("UNUSED_PARAMETER") showWhenConnected: Boolean,
        animate: Boolean,
    ) {
        val showToolbar = dockIndex(fragment) >= 0
        syncFloatingToolbarSelection(fragment)
        binding.root.findViewById<com.google.android.material.navigationrail.NavigationRailView>(R.id.navigation_rail)?.let { rail ->
            val targetId = when (fragment) {
                is HomeFragment -> R.id.nav_home
                is ConfigurationFragment -> R.id.nav_configuration
                is RouteFragment -> R.id.nav_route
                is ToolsFragment -> R.id.nav_tools
                else -> null
            }
            if (targetId != null && rail.selectedItemId != targetId) {
                rail.menu.findItem(targetId)?.isChecked = true
            }
        }
        controls.fab.animate().cancel()
        if (showToolbar) {
            controls.root.visibility = View.VISIBLE
            controls.fab.show()
            runCatching {
                HideViewOnScrollBehavior.from(controls.root).slideIn(controls.root, animate)
            }
            // A start error shown on another screen sits at the bottom; re-anchor above the floating toolbar when it returns.
            errorBar?.takeIf { it.isShown && it.anchorView == null }?.anchorAboveToolbar()
        } else {
            controls.fab.hideProgress()
            controls.fabProgress.hide()
            controls.fabProgress.visibility = View.INVISIBLE
            controls.root.visibility = View.GONE
        }
    }

    private fun refreshConfigurationProfileState() {
        val fragment = currentMainFragment
            ?: visibleScreen()
        (fragment as? ConfigurationFragment)?.refreshProfileState()
    }

    internal fun restoreHomeControls(home: HomeFragment) {
        if (currentMainFragment !== home && visibleScreen() !== home) return
        syncMainControls(home, showWhenConnected = false, animate = false)
    }

    fun driveBottomBar(scrollDy: Int) {
        if (!controls.root.isVisible || scrollDy == 0) return
        runCatching {
            val behavior = HideViewOnScrollBehavior.from(controls.root)
            if (scrollDy > 0) {
                behavior.slideOut(controls.root)
            } else {
                behavior.slideIn(controls.root)
            }
        }
    }

    fun displayTools(tab: Int = ToolsFragment.TAB_NETWORK) {
        displayFragmentWithId(R.id.nav_tools, tab)
    }

    private inline fun <reified T : ToolbarFragment> cachedTab(): T? {
        if (discardDockCache) return null
        return supportFragmentManager.fragments.filterIsInstance<T>().firstOrNull {
            it.id == R.id.fragment_holder && it.isAdded && !it.isRemoving && it !in screensBeingRemoved
        }
    }

    fun displayFragmentWithId(@IdRes id: Int, tab: Int = -1): Boolean {
        when (id) {
            R.id.nav_home -> displayFragment(cachedTab<HomeFragment>() ?: HomeFragment())
            R.id.nav_configuration -> displayFragment(cachedTab<ConfigurationFragment>() ?: ConfigurationFragment())
            R.id.nav_group -> displayFragment(GroupFragment())
            R.id.nav_route -> displayFragment(cachedTab<RouteFragment>() ?: RouteFragment())
            R.id.nav_adblock -> {
                if (::binding.isInitialized) binding.drawerLayout.closeNavigation()
                startActivity(Intent().setClassName(this, "io.nekohasekai.sagernet.ui.adblock.AdBlockActivity"))
                return false
            }
            R.id.nav_settings -> displayFragment(SettingsFragment())
            R.id.nav_traffic -> displayFragment(DashboardFragment())
            R.id.nav_tools -> displayFragment(
                if (tab >= 0) ToolsFragment.newInstance(tab) else cachedTab<ToolsFragment>() ?: ToolsFragment(),
            )
            R.id.nav_logcat -> displayFragment(LogcatFragment())
            R.id.nav_live_graphs -> displayFragment(LiveGraphsFragment())
            R.id.nav_statistics -> displayFragment(StatisticsFragment())
            R.id.nav_faq -> {
                launchCustomTab("https://v4war.theyusa.tr")
                return false
            }

            R.id.nav_about -> displayFragment(AboutFragment())

            else -> return false
        }
        return true
    }

    private fun changeState(
        state: BaseService.State,
        msg: String? = null,
        animate: Boolean = false,
        animateControls: Boolean = animate,
    ) {
        val previousState = DataStore.serviceState
        DataStore.serviceState = state
        if (state != BaseService.State.Connected) {
            ExitIp.clear()
        }
        if (state == BaseService.State.Connecting) {
            LiveHistory.clear()
        }
        refreshConfigurationProfileState()
        when (val fragment = currentMainFragment ?: visibleScreen()) {
            is HomeFragment -> fragment.onServiceStateChanged(state)
            is RouteFragment -> fragment.onServiceStateChanged()
            is DashboardFragment -> fragment.onServiceStateChanged()
        }

        controls.fab.changeState(state, previousState, animate)
        dock.connection(state, animate)
        syncMainControls(
            showWhenConnected = state == BaseService.State.Connected,
            animate = animateControls,
        )
        when {
            state == BaseService.State.Connecting -> {
                if (previousState != state) hideStartProgress()
                errorBar?.dismiss()
            }
            state == BaseService.State.Connected && msg == null -> finishStartProgress()
            else -> hideStartProgress()
        }
        if (msg == null) return
        lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val err = DataStore.serviceError
                if (msg == err) {
                    ResumeStateSnapshot(
                        serviceError = err,
                        serviceErrorDns = DataStore.serviceErrorDns,
                        serviceErrorGeo = DataStore.serviceErrorGeo,
                        serviceErrorRuleSets = DataStore.serviceErrorRuleSets,
                        hideFromRecentApps = false,
                    )
                } else {
                    ResumeStateSnapshot(err, false, false, false, false)
                }
            }
            if (isFinishing || isDestroyed) return@launch
            if (msg == snapshot.serviceError) {
                showServiceError(
                    msg,
                    dns = snapshot.serviceErrorDns,
                    geo = snapshot.serviceErrorGeo,
                    ruleSets = snapshot.serviceErrorRuleSets,
                )
            } else {
                snackbar(getString(R.string.vpn_error, msg)).show()
            }
        }
    }

    private var startBar: Snackbar? = null
    private var adblockSummary: String? = null
    private var summaryDismiss: Job? = null
    private var pendingProgress: Job? = null
    private var lastProgressAt = 0L
    private var startClock: Job? = null
    private var progressTitle = ""
    private var progressDetail = ""
    private var progressSince = 0L
    private var startIndicator: com.google.android.material.progressindicator.LinearProgressIndicator? = null

    override fun cbStartProgress(title: String, detail: String, percent: Int) {
        if (!::binding.isInitialized || isFinishing || isDestroyed ||
            DataStore.serviceState != BaseService.State.Connecting) return
        val adblock = title == getString(R.string.start_info_adblock)
        if (adblock) {
            if (percent == 100) adblockSummary = detail
            return
        }
        pendingProgress?.cancel()
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastProgressAt == 0L) lastProgressAt = now
        val wait = lastProgressAt + (if (startBar == null) 300L else 1600L) - now
        pendingProgress = lifecycleScope.launch {
            if (wait > 0) kotlinx.coroutines.delay(wait)
            if (DataStore.serviceState == BaseService.State.Connecting) renderStartProgress(title, detail, percent, false)
        }
    }

    private fun renderStartProgress(title: String, detail: String, percent: Int, isFinal: Boolean) {
        lastProgressAt = android.os.SystemClock.elapsedRealtime()
        progressTitle = title
        progressDetail = detail
        if (isFinal) {
            startClock?.cancel()
            startClock = null
            progressSince = lastProgressAt
        } else if (startClock == null) {
            progressSince = android.os.SystemClock.elapsedRealtime()
            startClock = lifecycleScope.launch {
                while (true) {
                    kotlinx.coroutines.delay(1000)
                    startBar?.setText(startLabel())
                }
            }
        }
        val label = startLabel(isFinal)
        val surface = androidx.core.graphics.ColorUtils.setAlphaComponent(
            MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface, Color.DKGRAY), 255,
        )
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val bar = startBar ?: snackbarInternal(label).apply {
            duration = Snackbar.LENGTH_INDEFINITE
            setTextMaxLines(7)
            val indicator = com.google.android.material.progressindicator.LinearProgressIndicator(this@MainActivity)
            val dp = resources.displayMetrics.density
            view.backgroundTintList = null
            setTextColor(MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface, Color.WHITE))
            view.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface)
                cornerRadius = 18 * dp
                setStroke(dp.toInt().coerceAtLeast(1), androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 85))
            }
            val inset = (10 * dp).toInt()
            view.setPadding(inset, (3 * dp).toInt(), inset, inset)
            indicator.setIndicatorColor(accent)
            indicator.trackColor = androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 45)
            indicator.trackCornerRadius = (2 * dp).toInt()
            val params = android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM)
            indicator.setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
            params.bottomMargin = (2 * dp).toInt()
            (view as android.widget.FrameLayout).addView(indicator, params)
            startIndicator = indicator
            startBar = this
        }
        bar.setText(label)
        startIndicator?.let {
            it.visibility = if (isFinal) View.GONE else View.VISIBLE
            if (!isFinal) {
                it.isIndeterminate = percent < 0
                if (percent >= 0) it.setProgressCompat(percent.coerceIn(0, 100), true)
            }
        }
        if (!bar.isShownOrQueued) bar.show()
    }

    private fun startLabel(isFinal: Boolean = false): CharSequence {
        val elapsed = (android.os.SystemClock.elapsedRealtime() - progressSince) / 1000
        val title = if (elapsed == 0L) progressTitle else getString(R.string.automated_running_elapsed, progressTitle, elapsed)
        val waiting = if (isFinal || progressTitle == getString(R.string.start_info_vpn) ||
            progressDetail == getString(R.string.adblock_rule_load_failed)) "" else "\n" + getString(R.string.start_info_wait)
        val surface = androidx.core.graphics.ColorUtils.setAlphaComponent(
            MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorSurface, Color.DKGRAY), 255,
        )
        val contrast = if (androidx.core.graphics.ColorUtils.calculateLuminance(surface) > 0.18) Color.BLACK else Color.WHITE
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val heading = if (androidx.core.graphics.ColorUtils.calculateContrast(accent, surface) >= 4.5) accent
            else androidx.core.graphics.ColorUtils.blendARGB(accent, contrast, 0.4f)
        return android.text.SpannableString("$title\n$progressDetail$waiting").apply {
            setSpan(android.text.style.ForegroundColorSpan(heading), 0, title.length, 0)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, title.length, 0)
            if (waiting.isNotEmpty()) setSpan(android.text.style.RelativeSizeSpan(.9f), length - waiting.length, length, 0)
        }
    }

    private fun finishStartProgress() {
        if (summaryDismiss != null) return
        val summary = adblockSummary ?: return hideStartProgress()
        pendingProgress?.cancel()
        startClock?.cancel()
        summaryDismiss = lifecycleScope.launch {
            val failure = summary == getString(R.string.adblock_rule_load_failed)
            val change = if (failure) null else withContext(Dispatchers.IO) {
                AdBlockStartCard.pending(applicationContext)
            }
            if (!failure && change == null) {
                hideStartProgress()
                return@launch
            }
            if (startBar != null) {
                kotlinx.coroutines.delay(lastProgressAt + 1600L - android.os.SystemClock.elapsedRealtime())
            }
            renderStartProgress(getString(R.string.start_info_adblock), summary, 100, true)
            if (change != null) AdBlockStartCard.remember(applicationContext, change)
            kotlinx.coroutines.delay(6000)
            hideStartProgress()
        }
    }

    private fun hideStartProgress() {
        pendingProgress?.cancel()
        pendingProgress = null
        summaryDismiss?.cancel()
        summaryDismiss = null
        adblockSummary = null
        lastProgressAt = 0L
        startClock?.cancel()
        startClock = null
        startBar?.dismiss()
        startBar = null
        startIndicator = null
    }

    private var errorBar: Snackbar? = null
    private var errorShown = ""

    /** A failed start stays until the next start, its action or a swipe; the service keeps it for a later visit. */
    private fun showServiceError(
        message: String,
        dns: Boolean,
        geo: Boolean,
        ruleSets: Boolean,
    ) {
        if (errorBar?.isShownOrQueued == true && errorShown == message) return
        errorShown = message
        val hint = when {
            dns || geo || ruleSets -> null
            message.contains(getString(R.string.vpn_app_list_no_installed)) -> R.string.error_apps
            message.contains(getString(R.string.vpn_app_lists_conflict)) -> R.string.vpn_app_lists_conflict
            message.contains(getString(R.string.connection_test_refused), true) ||
                message.contains("connection refused", true) -> R.string.error_refused
            message.contains("authentication failed", true) -> R.string.error_auth
            message.contains("address already in use", true) ||
                Regex("port [0-9]+ is already in use", RegexOption.IGNORE_CASE).containsMatchIn(message) -> R.string.error_port_busy
            message.contains("requires an installed protocol plugin", true) -> R.string.error_plugin_missing
            message.endsWith(getString(R.string.connection_test_timeout_error), true) ||
                message.contains("i/o timeout", true) || message.contains("timed out", true) -> R.string.error_timeout
            else -> null
        }
        val bar = snackbar(hint?.let { getString(it) } ?: message).setDuration(Snackbar.LENGTH_INDEFINITE)
        if (hint == R.string.error_apps) {
            bar.setAction(R.string.error_edit_apps) { startActivity(Intent(this, AppManagerActivity::class.java)) }
        } else if (hint != null) {
            bar.setAction(R.string.error_technical) {
                MaterialAlertDialogBuilder(this).setTitle(hint).setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                    .setNeutralButton(R.string.menu_log) { _, _ -> displayFragmentWithId(R.id.nav_logcat) }
                    .showExpressive()
            }
        } else if (dns) {
            bar.setAction(R.string.settings_dns) {
                openSettingsScreen(DnsSettingsFragment::class.java.name, getString(R.string.settings_dns))
            }
        } else if (geo) {
            bar.setAction(R.string.settings_core) {
                openSettingsScreen(CoreSettingsFragment::class.java.name, getString(R.string.settings_core))
            }
        } else if (ruleSets) {
            bar.setAction(R.string.rule_set_deferred_action) { confirmStartWithoutRuleSets() }
        } else {
            bar.setAction(R.string.menu_log) { displayFragmentWithId(R.id.nav_logcat) }
        }
        errorBar = bar.addCallback(object : Snackbar.Callback() {
            override fun onDismissed(transientBottomBar: Snackbar, event: Int) {
                if (event == DISMISS_EVENT_SWIPE || event == DISMISS_EVENT_ACTION) {
                    runOnIoDispatcher {
                        DataStore.serviceError = ""
                        DataStore.serviceErrorDns = false
                        DataStore.serviceErrorGeo = false
                        DataStore.serviceErrorRuleSets = false
                    }
                }
            }
        }).also { it.show() }
    }

    /** The next start, within a few minutes, goes without the rule-sets it could not download (DeferredRuleSets). */
    private fun confirmStartWithoutRuleSets() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.rule_set_deferred_title)
            .setMessage(R.string.rule_set_deferred_message)
            .setPositiveButton(R.string.connect) { _, _ ->
                if (DataStore.serviceState.canStop) return@setPositiveButton
                DataStore.startWithoutRuleSets = System.currentTimeMillis()
                startFromUi()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showExpressive()
    }

    /** Shows group [id] when the profiles screen is open; otherwise it opens there next, being the current group. */
    fun showGroup(id: Long) {
        (visibleScreen() as? ConfigurationFragment)?.showGroup(id)
    }

    override fun snackbarInternal(text: CharSequence): Snackbar {
        return Snackbar.make(binding.coordinator, text, Snackbar.LENGTH_LONG).apply {
            if (controls.root.visibility == View.VISIBLE) anchorAboveToolbar()
        }
    }

    // Visibility, not isShown: the saved start error is shown from the first onResume, before the window is attached.
    // The layout listener places the bar once the floating toolbar has been laid out.
    private fun Snackbar.anchorAboveToolbar() {
        anchorView = controls.root
        isAnchorViewLayoutListenerEnabled = true
    }

    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
        changeState(state, msg, true)
        io.nekohasekai.sagernet.byedpi.ManagedProfile.onState(state, msg)
    }

    val connection = SagerConnection(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND, true)
    override fun onServiceConnected(service: ISagerNetService) = changeState(
        try {
            BaseService.State.values()[service.state]
        } catch (_: RemoteException) {
            BaseService.State.Idle
        }
    )

    override fun onServiceDisconnected() {
        failPendingUrlTests(IllegalStateException("service disconnected"))
        changeState(BaseService.State.Idle)
    }

    override fun onBinderDied() {
        failPendingUrlTests(IllegalStateException("service disconnected"))
        changeState(BaseService.State.Idle)
        connection.disconnect(this)
        connection.connect(this, this)
    }

    private val connect = registerForActivityResult(VpnRequestActivity.StartService()) {
        if (it) snackbar(R.string.vpn_permission_denied).show()
    }

    private val firstStart = FirstStartPrompts(this)
    private val wifiFlow = WifiPermissionFlow(this)

    internal fun toggleService(source: View? = null) {
        val state = DataStore.serviceState
        val stopping = state.canStop || state == BaseService.State.Stopping
        if (!stopping && startFromUiJob?.isActive == true) return
        if (source != null) HapticHelper.switchChanged(source, checked = !stopping)
        when {
            state.canStop -> SagerNet.stopService()
            state == BaseService.State.Stopping -> {
                SagerNet.stopService()
                changeState(BaseService.State.Idle)
            }
            else -> startFromUi()
        }
    }

    private var startFromUiJob: kotlinx.coroutines.Job? = null

    /** Wi-Fi rules of the routing profile the selected profile starts with ask for location access once before a start from here. */
    private fun startFromUi() {
        if (startFromUiJob?.isActive == true) return
        if (DataStore.selectedProxy > 0L &&
            (DataStore.wifiPermissionAsked || WifiStateAccess.status(this) == WifiStateAccess.Status.OK)
        ) {
            return launchConnect()
        }
        startFromUiJob = lifecycleScope.launch {
            if (DataStore.selectedProxy <= 0L) {
                val fallback = withContext(Dispatchers.IO) {
                    SagerDatabase.proxyDao.getAll().firstOrNull()
                }
                if (isFinishing || isDestroyed) return@launch
                if (fallback != null) {
                    DataStore.selectedProxy = fallback.id
                    DataStore.currentProfile = fallback.id
                    refreshConfigurationProfileState()
                } else {
                    if (::binding.isInitialized) snackbar(R.string.profile_empty).show()
                    return@launch
                }
            }
            proceedStartFromUi()
        }
    }

    private suspend fun proceedStartFromUi() {
        if (isFinishing || isDestroyed) return
        if (DataStore.wifiPermissionAsked || WifiStateAccess.status(this) == WifiStateAccess.Status.OK) {
            return launchConnect()
        }
        val usesWifi = withContext(Dispatchers.IO) {
            runCatching {
                val groupId = ProfileManager.getProfile(DataStore.selectedProxy)?.groupId ?: -1L
                RouteManager.routeFor(groupId).rules.any { rule ->
                    !rule.disabled && (rule.wifi_ssid.any { it.isNotBlank() } || rule.wifi_bssid.any { it.isNotBlank() })
                }
            }.getOrDefault(false)
        }
        if (isFinishing || isDestroyed) return
        if (usesWifi) {
            DataStore.wifiPermissionAsked = true
            wifiFlow.run {
                if (!isFinishing && !isDestroyed) launchConnect()
            }
        } else {
            launchConnect()
        }
    }

    private fun launchConnect() {
        try {
            connect.launch(null)
        } catch (_: ActivityNotFoundException) {
            VpnRequestActivity.showConsentUnavailable(this)
        } catch (_: SecurityException) {
            VpnRequestActivity.showConsentUnavailable(this)
        }
    }

    // may NOT called when app is in background
    // ONLY do UI update here, write DB in bg process
    override fun cbSpeedUpdate(stats: SpeedDisplayData) {
        val fragment = currentMainFragment ?: visibleScreen()
        (fragment as? HomeFragment)?.onSpeedUpdate(stats)
    }

    override suspend fun cbTrafficUpdate(data: TrafficDataBatch) {
        ProfileManager.postUpdate(data.items)
        withContext(Dispatchers.Main) {
            if (!isFinishing && !isDestroyed) {
                val fragment = currentMainFragment
                    ?: visibleScreen()
                (fragment as? HomeFragment)?.onTrafficUpdated()
            }
        }
    }

    override fun cbSelectorUpdate(id: Long) {
        val old = DataStore.selectedProxy
        DataStore.selectedProxy = id
        DataStore.currentProfile = id
        if (id != old) {
            ExitIp.clear()
            LiveHistory.clear()
        }
        refreshConfigurationProfileState()
        lifecycleScope.launch(Dispatchers.Main.immediate) {
            if (!isFinishing && !isDestroyed) {
                val fragment = currentMainFragment
                    ?: visibleScreen()
                (fragment as? HomeFragment)?.onProfileSelected()
            }
        }
        runOnDefaultDispatcher {
            ProfileManager.postUpdate(old, true)
            ProfileManager.postUpdate(id, true)
        }
    }

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        if (key == SettingsRegistry.ADBLOCK_ENABLE.key && !DataStore.adblockEnable) {
            AdBlockStartCard.remember(applicationContext, "disabled")
        }
        when (key) {
            Key.DOCK_STYLE -> lifecycleScope.launch(Dispatchers.Main.immediate) {
                if (!isDestroyed && !isFinishing) dock.applyStyle(DockStyle.saved())
            }
            Key.SERVICE_MODE -> lifecycleScope.launch(Dispatchers.Main.immediate) {
                if (!isFinishing && !isDestroyed) onBinderDied()
            }
            // The JSON editors of custom_inbound and dns_object write here from their own activity.
            Key.PROXY_APPS, Key.BYPASS_MODE, Key.INDIVIDUAL, Key.BLOCK_EXCLUDED_APPS,
            SettingsRegistry.CUSTOM_INBOUND.key, SettingsRegistry.DNS_OBJECT.key -> {
                if (DataStore.serviceState.canStop) {
                    lifecycleScope.launch(Dispatchers.Main.immediate) {
                        if (!isFinishing && !isDestroyed && ::binding.isInitialized && DataStore.serviceState.canStop) {
                            snackbar(getString(R.string.need_reload)).setAction(R.string.apply) {
                                SagerNet.reloadService()
                            }.show()
                        }
                    }
                }
            }
        }
    }

    override fun cbVpnAuthUpdate() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val challenge = VpnAuthClient.unprompted() ?: return
        VpnAuthClient.markPrompted(challenge)
        startActivity(VpnAuthActivity.intent(this, challenge.tag))
    }

    override fun onStart() {
        connection.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND)
        super.onStart()
        cbVpnAuthUpdate()
    }

    override fun onStop() {
        connection.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
        super.onStop()
    }

    override fun onDestroy() {
        hideStartProgress()
        super.onDestroy()
        failPendingUrlTests(IllegalStateException("activity destroyed"))
        DataStore.configurationStore.unregisterChangeListener(this)
        connection.disconnect(this)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // the drawer sits at the start edge: the right one in RTL layouts
        val rtl = binding.root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val towardsDrawer = if (rtl) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        val awayFromDrawer = if (rtl) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        when (keyCode) {
            towardsDrawer -> {
                if (super.onKeyDown(keyCode, event)) return true
                // Row buttons, grid columns, tabs and toolbar items come first; the drawer opens at the edge.
                val direction = if (rtl) View.FOCUS_RIGHT else View.FOCUS_LEFT
                if (!binding.drawerLayout.isOpen && screenFocusTarget(direction) == null) {
                    binding.drawerLayout.openNavigation()
                    navigation.requestFocus()
                    return true
                }
            }

            awayFromDrawer -> {
                if (binding.drawerLayout.isOpen) {
                    binding.drawerLayout.closeNavigation()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> if (!binding.drawerLayout.isOpen && focusMainControls()) return true

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (SagerNet.isTv) {
                toggleService()
                return true
            }
        }

        if (super.onKeyDown(keyCode, event)) return true
        if (binding.drawerLayout.isOpen) return false

        val fragment =
            visibleScreen() as? ToolbarFragment
        return fragment != null && fragment.onKeyDown(keyCode, event)
    }

    /** Where focus would move inside the current screen, when that view is on screen (other tabs' pages are not). */
    private fun screenFocusTarget(direction: Int): View? {
        val focused = currentFocus ?: return null
        val root = visibleScreen()?.view as? ViewGroup ?: return null
        if (!focused.isInside(root)) return null
        return FocusFinder.getInstance().findNextFocus(root, focused, direction)
            ?.takeIf { it.getGlobalVisibleRect(Rect()) }
    }

    /** D-pad down past the end of the screen's content reaches the floating toolbar controls. */
    private fun focusMainControls(): Boolean {
        val focused = currentFocus ?: return false
        val root = visibleScreen()?.view ?: return false
        if (!focused.isInside(root)) return false
        var parent = focused.parent
        while (parent is View && parent !== root) {
            if (parent.canScrollVertically(1)) return false
            parent = parent.parent
        }
        // Other tabs' pages beside the pager are focusable too: go to what is visible below, if anything.
        screenFocusTarget(View.FOCUS_DOWN)?.let { return it.requestFocus() }
        return if (controls.root.isShown) {
            when {
                controls.fab.isShown && controls.fab.isFocusable -> controls.fab.requestFocus()
                controls.toolbarNavProfiles.isShown && controls.toolbarNavProfiles.isFocusable ->
                    controls.toolbarNavProfiles.requestFocus()
                controls.toolbarNavTools.isShown && controls.toolbarNavTools.isFocusable ->
                    controls.toolbarNavTools.requestFocus()
                else -> false
            }
        } else {
            false
        }
    }

    private fun View.isInside(root: View): Boolean {
        var view: View? = this
        while (view != null) {
            if (view === root) return true
            view = view.parent as? View
        }
        return false
    }

}
