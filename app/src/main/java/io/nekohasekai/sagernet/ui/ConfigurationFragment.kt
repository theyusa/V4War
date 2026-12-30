package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.ui.profiles.cardTitle
import io.nekohasekai.sagernet.ktx.showExpressive
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnNextLayout
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.preference.PreferenceDataStore
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.group.SubscriptionClient
import io.nekohasekai.sagernet.ktx.animationsEnabled
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.HapticHelper.HapticKind
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.openNavigation
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.ktx.runOnMainDispatcher
import io.nekohasekai.sagernet.ui.profiles.GroupMenu
import io.nekohasekai.sagernet.ui.profiles.ProfileImports
import io.nekohasekai.sagernet.ui.profiles.ProfileItemMenu
import io.nekohasekai.sagernet.ui.profiles.ProfileListFragment
import io.nekohasekai.sagernet.ui.profiles.ProfilesDbWatcher
import io.nekohasekai.sagernet.ui.profiles.ProfilesHeader
import io.nekohasekai.sagernet.ui.profiles.ProfilesPagerAdapter
import io.nekohasekai.sagernet.ui.profiles.SelectionMode
import io.nekohasekai.sagernet.ui.profiles.SubscriptionInfoCard
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.test.TestPanelController
import io.nekohasekai.sagernet.ui.test.TestSessionClient
import io.nekohasekai.sagernet.ui.test.TestUiState
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.ExitIp
import io.nekohasekai.sagernet.widget.applyInsetMargin
import io.nekohasekai.sagernet.widget.applyInsetPadding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The profiles screen: one tab per group in `display_order` (the desktop main window's group tabs), the current tab is
 * `current_group`. Also the profile picker of [ProfileSelectActivity] / [SwitchActivity] ([forSelection]).
 * The pieces live in `ui/profiles`: pages and rows, the group menu, the multi-selection, the row menu, imports.
 */
class ConfigurationFragment : ToolbarFragment(R.layout.layout_group_list),
    Toolbar.OnMenuItemClickListener,
    SearchView.OnQueryTextListener,
    GroupRepo.Listener,
    ProfileManager.Listener {

    interface SelectCallback {
        fun returnProfile(profileId: Long)
    }

    companion object {
        private const val ARG_SELECT = "select"
        private const val ARG_PICKED_ID = "picked_id"
        private const val ARG_PICKED_GROUP = "picked_group"
        private const val ARG_TITLE = "title"
        private const val ARG_HIDE_AUTO_SELECTORS = "hide_auto_selectors"

        /** Below this height (a phone in landscape) the header hides while the list scrolls down. */
        private const val COMPACT_HEIGHT_DP = 480

        /** SubscriptionInfoCard.cpp:174-178: the time left is redrawn every minute. */
        private const val INFO_CARD_TICK_MS = 60_000L

        /** From this width in landscape the test panel stands beside the list: 40 % of the width, 320 to 420 dp. */
        private const val SIDE_PANEL_MIN_WINDOW_DP = 600
        private const val SIDE_PANEL_FRACTION = 0.4f
        private const val SIDE_PANEL_MIN_DP = 320
        private const val SIDE_PANEL_MAX_DP = 420

        /**
         * The picker: a tap returns the profile to the activity, a [SelectCallback]; [selected] is highlighted.
         * [hideAutoSelectors] for slots that need a fixed server (front / landing proxy).
         */
        fun forSelection(selected: ProxyEntity?, @StringRes titleRes: Int, hideAutoSelectors: Boolean = false) =
            ConfigurationFragment().apply {
                arguments = bundleOf(
                    ARG_SELECT to true,
                    ARG_PICKED_ID to (selected?.id ?: 0L),
                    ARG_PICKED_GROUP to (selected?.groupId ?: 0L),
                    ARG_TITLE to titleRes,
                    ARG_HIDE_AUTO_SELECTORS to hideAutoSelectors,
                )
            }
    }

    val select: Boolean get() = arguments?.getBoolean(ARG_SELECT) == true
    internal val switching get() = activity is SwitchActivity
    internal val hasProfileControls get() = !select || switching
    val hideAutoSelectors: Boolean get() = arguments?.getBoolean(ARG_HIDE_AUTO_SELECTORS) == true
    private val pickedId: Long get() = arguments?.getLong(ARG_PICKED_ID) ?: 0L
    private val pickedGroup: Long get() = arguments?.getLong(ARG_PICKED_GROUP) ?: 0L

    private var _alwaysShowAddress: Boolean? = null
    val alwaysShowAddress: Boolean
        get() = _alwaysShowAddress ?: DataStore.alwaysShowAddress.also { _alwaysShowAddress = it }

    private var _compactRows: Boolean? = null
    val compactRows: Boolean
        get() = _compactRows ?: DataStore.compactProfileRows.also { _compactRows = it }

    /**
     * Double column (groupLayoutMode 1): the compact card, two columns at least (the width may give more). Landscape
     * only, switched from the toolbar; portrait always lists single column cards.
     */
    var doubleColumn = false
        private set
    private var landscape = false

    val groupMenu = GroupMenu(this)
    val selection = SelectionMode(this)
    val itemMenu = ProfileItemMenu(this)
    private val imports = ProfileImports(this)

    private val groupEditor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.data?.getBooleanExtra(GroupSettingsActivity.EXTRA_RESTART_NEEDED, false) == true) needReload()
    }

    private lateinit var tabContainer: View
    private var groupPicker: io.nekohasekai.sagernet.ui.profiles.GroupListPopup? = null
    private lateinit var tabLayout: TabLayout
    private lateinit var pager: ViewPager2
    private lateinit var pagerAdapter: ProfilesPagerAdapter
    private var mediator: TabLayoutMediator? = null
    private lateinit var groupProgress: View
    internal var showCountries = true
        private set
    private val showSmartConnect = MutableStateFlow(false)
    private lateinit var controls: android.widget.LinearLayout
    private lateinit var countryChoice: View
    private lateinit var runtimeStatus: android.widget.LinearLayout
    private lateinit var runtimeStatusTitle: TextView
    private lateinit var runtimeStatusSubtitle: TextView
    private lateinit var runtimeStatusAction: TextView
    private lateinit var panelContainer: ViewGroup
    private var searchView: SearchView? = null
    private var testPanel: TestPanelController? = null
    private var header: ProfilesHeader? = null
    private var infoCard: SubscriptionInfoCard? = null

    /** Wide landscape: the test panel stands at the end side, beside the list (read once per view). */
    private var sidePanel = false
    private var sidePanelShown = false

    private val lists = LinkedHashSet<ProfileListFragment>()
    private var shownGroupId = 0L
    private var query = ""

    /** A toolbar long press waiting for its tab's first load: group id to profile id. */
    private var pendingReveal: Pair<Long, Long>? = null
    private var tabScrollPending = false

    var testState = TestUiState()
        private set
    private var subscriptionStates: Map<Long, Int> = emptyMap()
    private val busyGroups = HashSet<Long>()

    /** Height of the test panel above the navigation bar (the lists pad their bottom by at least it). */
    var panelHeight = 0
        private set

    private val selectedProfileId = MutableStateFlow(0L)
    private val smartConnectGroup = MutableStateFlow(0L)
    private val selectedProxy get() = selectedProfileId.value
    private var currentProfile = 0L
    private var serviceStarted = false
    private var profileStateRevision = 0
    private var persistedCurrentGroupId = 0L
    private var initialLoadJob: Job? = null
    private val stateRequests = Channel<Unit>(Channel.CONFLATED)

    private data class InitialConfigSnapshot(
        val groups: List<ProxyGroup>,
        val currentGroupId: Long,
        val selectedProxy: Long,
        val currentProfile: Long,
        val serviceStarted: Boolean,
        val layoutMode: Int,
        val alwaysShowAddress: Boolean,
        val compactRows: Boolean,
    )

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (selection.active) selection.finish() else clearSearch()
        }
    }

    /** The profile editor's "Move" names the target group in `editingGroup`: the screen follows the profile there. */
    private val editingGroupListener = object : OnPreferenceDataStoreChangeListener {
        override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
            if (key != Key.PROFILE_GROUP) return
            runOnMainDispatcher {
                val target = DataStore.editingGroup
                if (view == null || select || target <= 0L || target == currentGroupId) return@runOnMainDispatcher
                val index = pagerAdapter.indexOf(target)
                if (index >= 0) pager.setCurrentItem(index, false) else reloadGroups(switchTo = target)
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ lifecycle

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Keep the previous tab visible while the selected page reads its first rows.
        if (activity is MainActivity) postponeEnterTransition(600, java.util.concurrent.TimeUnit.MILLISECONDS)
        val config = resources.configuration
        landscape = config.screenWidthDp > config.screenHeightDp
        doubleColumn = false

        setUpToolbar()
        tabContainer = view.findViewById(R.id.group_tab_container)
        tabLayout = view.findViewById(R.id.group_tab)
        view.findViewById<View>(R.id.group_picker).setHapticClickListener { anchor ->
            groupPicker?.dismiss()
            groupPicker = io.nekohasekai.sagernet.ui.profiles.GroupListPopup(
                anchor, groups(), currentGroupId, ::tabLabel
            ) { id ->
                val index = pagerAdapter.indexOf(id)
                if (index >= 0) pager.setCurrentItem(index, false)
            }.also { it.show() }
        }
        ExpressiveSettingsHelper.styleExpressiveTabs(tabContainer, tabLayout, cornerRadiusDp = 14f)
        var pendingTabFit: Runnable? = null
        tabLayout.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                pendingTabFit?.let(v::removeCallbacks)
                pendingTabFit = Runnable {
                    pendingTabFit = null
                    if (v.isAttachedToWindow) {
                        ExpressiveSettingsHelper.fitTabsToContainer(tabLayout)
                    }
                }.also(v::post)
            }
        }
        pager = view.findViewById(R.id.group_pager)
        groupProgress = view.findViewById(R.id.group_progress)
        controls = view.findViewById(R.id.profile_controls)
        countryChoice = view.findViewById(R.id.profile_country_choice)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(countryChoice, cornerRadiusDp = 14f, strokeAlpha = 110)
        runtimeStatus = view.findViewById(R.id.runtime_status)
        runtimeStatusTitle = view.findViewById(R.id.runtime_status_title)
        runtimeStatusSubtitle = view.findViewById(R.id.runtime_status_subtitle)
        runtimeStatusAction = view.findViewById(R.id.runtime_status_action)
        ExpressiveSettingsHelper.styleExpressiveNestedBox(runtimeStatus, cornerRadiusDp = 14f, strokeAlpha = 110)
        panelContainer = view.findViewById(R.id.test_panel_container)
        tabContainer.applyInsetMargin(horizontal = true)
        controls.applyInsetMargin(horizontal = true)
        // the panel keeps its content above the navigation bar, the stats bar and the FAB itself
        panelContainer.applyInsetMargin(horizontal = true)
        val card = SubscriptionInfoCard(view.findViewById(R.id.subscription_card))
        card.view.applyInsetMargin(horizontal = true)
        infoCard = card
        header = ProfilesHeader(
            view as ViewGroup, view.findViewById(R.id.toolbar), tabContainer, controls, card.view,
            autoHide = config.screenHeightDp < COMPACT_HEIGHT_DP && !SagerNet.isTv,
            pinned = ::headerPinned,
            frozen = { lists.any { it.adapter.dragging } },
        )
        ViewCompat.setOnApplyWindowInsetsListener(view) { root, insets ->
            if (insets.isVisible(WindowInsetsCompat.Type.ime())) root.post { header?.update() }
            insets
        }
        sidePanel = !select && config.screenWidthDp >= SIDE_PANEL_MIN_WINDOW_DP &&
            config.screenWidthDp > config.screenHeightDp
        if (sidePanel) setUpSidePanel(view)

        pagerAdapter = ProfilesPagerAdapter(this)
        pager.adapter = pagerAdapter
        pager.offscreenPageLimit = 1
        mediator = TabLayoutMediator(tabLayout, pager, true, animationsEnabled()) { tab, position ->
            pagerAdapter.groups.getOrNull(position)?.let { tab.text = tabLabel(it) }
            // TabView selects itself in performClick. Only give feedback for direct clicks.
            tab.view.setOnClickListener {
                if (!tab.isSelected) HapticHelper.perform(it.context, it, HapticKind.SELECTION)
            }
            tab.view.setOnLongClickListener {
                if (!select) pagerAdapter.groups.getOrNull(tab.position)?.let(::editGroup)
                true
            }
        }.also { it.attach() }
        pager.registerOnPageChangeCallback(pageCallback)

        GroupRepo.addListener(this)
        ProfileManager.addListener(this)
        DataStore.profileCacheStore.registerChangeListener(editingGroupListener)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        val scope = viewLifecycleOwner.lifecycleScope
        val revBefore = profileStateRevision
        initialLoadJob = scope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                val selected = DataStore.selectedProxy
                InitialConfigSnapshot(
                    groups = GroupRepo.all(),
                    currentGroupId = initialGroupId(selected),
                    selectedProxy = selected,
                    currentProfile = DataStore.currentProfile,
                    serviceStarted = DataStore.serviceState.started,
                    layoutMode = DataStore.groupLayoutMode,
                    alwaysShowAddress = DataStore.alwaysShowAddress,
                    compactRows = DataStore.compactProfileRows,
                )
            }
            if (getView() == null) return@launch
            _alwaysShowAddress = snapshot.alwaysShowAddress
            _compactRows = snapshot.compactRows
            val newDoubleColumn = !switching && landscape && snapshot.layoutMode == 1
            if (newDoubleColumn != doubleColumn) {
                doubleColumn = newDoubleColumn
                updateLayoutAction()
            }
            persistedCurrentGroupId = snapshot.currentGroupId
            if (profileStateRevision == revBefore) {
                applyProfileState(snapshot.selectedProxy, snapshot.currentProfile, snapshot.serviceStarted)
            } else {
                refreshProfileState()
            }
            applyGroups(snapshot.groups, snapshot.currentGroupId)
            if (snapshot.groups.isEmpty()) startPostponedEnterTransition()
        }
        scope.launch {
            for (request in stateRequests) {
                val revision = profileStateRevision
                val (selected, current, started) = withContext(Dispatchers.IO) { profileStateSnapshot() }
                if (revision == profileStateRevision) applyProfileState(selected, current, started)
            }
        }
        var restarted = false
        scope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                // a new observer each time: the stopped run removes its own one late, off the main thread
                ProfilesDbWatcher(
                    onProfiles = { onProfilesChanged() },
                    onGroups = { reloadGroups() },
                ).start(this, catchUp = restarted)
                restarted = true
                launch { TestSessionClient.state.collect { onTestState(it) } }
                if (hasProfileControls) launch {
                    showSmartConnect.collectLatest { show ->
                        if (show) AutoSelectorStatusLine.follow(this@ConfigurationFragment, smartConnectGroup, selectedProfileId)
                        else setRuntimeStatus(null)
                    }
                }
                launch {
                    SubscriptionClient.states.collect {
                        subscriptionStates = it
                        updateGroupProgress()
                    }
                }
                // the card's time left, as the desktop's countdown timer
                launch {
                    while (true) {
                        updateInfoCard()
                        delay(INFO_CARD_TICK_MS)
                    }
                }
            }
        }

        if (!select) {
            testPanel = TestPanelController(this, panelContainer, side = sidePanel).apply {
                onSelectProfile = { id -> selectProfile(id, toggleOnTv = false) }
                onSorted = { groupId, id -> revealSorted(groupId, id) }
                onHeightChanged = { height ->
                    if (height != panelHeight) {
                        panelHeight = height
                        lists.forEach { it.updateBottomPadding() }
                    }
                }
                onVisibilityChanged = { visible ->
                    if (sidePanel) {
                        sidePanelShown = visible
                        updatePagerMargin()
                    }
                }
                floatingViews = (activity as? MainActivity)?.binding?.let { listOf(it.floatingToolbar.root) }.orEmpty()
                setProfileState(selectedProxy, if (serviceStarted) currentProfile else 0L)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshProfileState()
        val prevAddress = _alwaysShowAddress
        val prevCompact = _compactRows
        val nextAddress = DataStore.alwaysShowAddress
        val nextCompact = DataStore.compactProfileRows
        _alwaysShowAddress = nextAddress
        _compactRows = nextCompact
        if ((prevAddress != null && prevAddress != nextAddress) ||
            (prevCompact != null && prevCompact != nextCompact)
        ) {
            if (prevCompact != null && prevCompact != nextCompact) {
                lists.forEach { it.switchLayout() }
            } else {
                lists.forEach { it.adapter.notifyAllContent() }
            }
        }
    }

    override fun onDestroyView() {
        groupPicker?.dismiss()
        groupPicker = null
        initialLoadJob?.cancel()
        initialLoadJob = null
        GroupRepo.removeListener(this)
        ProfileManager.removeListener(this)
        DataStore.profileCacheStore.unregisterChangeListener(editingGroupListener)
        testPanel = null
        panelHeight = 0
        header = null
        infoCard = null
        sidePanelShown = false
        pager.unregisterOnPageChangeCallback(pageCallback)
        mediator?.detach()
        mediator = null
        selection.reset()
        lists.clear()
        pendingReveal = null
        tabScrollPending = false
        searchView = null
        super.onDestroyView()
    }

    override fun onKeyDown(ketCode: Int, event: KeyEvent): Boolean {
        // only pulls focus in when nothing has it: the toolbar, tabs and panel stay reachable by D-pad
        if (activity?.currentFocus == null) currentList()?.focusList()
        // a hidden header comes back on the way up, so the toolbar and the tabs stay reachable
        if (ketCode == KeyEvent.KEYCODE_DPAD_UP) header?.show()
        return super.onKeyDown(ketCode, event)
    }

    // ------------------------------------------------------------------------------------------------ toolbar

    private fun setUpToolbar() {
        val toolbar = toolbar ?: return
        toolbar.inflateMenu(R.menu.add_profile_menu)
        showCountries = hasProfileControls && DataStore.showProfileCountries
        toolbar.menu.findItem(R.id.action_show_countries)?.isChecked = showCountries
        showSmartConnect.value = switching || (!select && DataStore.showSmartConnect)
        toolbar.menu.findItem(R.id.action_show_smart_connect)?.isChecked = showSmartConnect.value
        if (select) {
            toolbar.menu.findItem(R.id.action_add)?.isVisible = false
            toolbar.menu.findItem(R.id.action_misc)?.let { more ->
                more.isVisible = switching
                if (switching) more.actionView?.setHapticClickListener { anchor ->
                    val menu = more.subMenu ?: return@setHapticClickListener
                    menu.children.forEach { item ->
                        item.isVisible = when (item.itemId) {
                            R.id.profile_favorites, R.id.profile_recents -> true
                            R.id.action_go_to_running -> serviceStarted && currentProfile > 0L
                            else -> false
                        }
                    }
                    anchor.profileOverflow(menu, ::onMenuItemClick)
                }
            }
            arguments?.getInt(ARG_TITLE)?.takeIf { it != 0 }?.let(toolbar::setTitle)
            setNavigationIcon(R.drawable.ic_navigation_close, R.string.navigation_close)
            toolbar.setNavigationOnClickListener { requireActivity().finish() }
        } else {
            toolbar.setTitle(R.string.menu_configuration)
            toolbar.inflateMenu(R.menu.profile_selection_menu)
            TvControls.addServerSwitch(toolbar.menu, R.id.group_profiles_toolbar)
            if (SagerNet.cachedIsTvOrNull() == null) {
                viewLifecycleOwner.lifecycleScope.launch {
                    if (SagerNet.awaitIsTv() && view != null &&
                        toolbar.menu.findItem(R.id.action_previous_server) == null
                    ) {
                        TvControls.addServerSwitch(toolbar.menu, R.id.group_profiles_toolbar)
                    }
                }
            }
            toolbar.menu.findItem(R.id.action_add)?.actionView?.setHapticClickListener { anchor ->
                showAddProfileMenu(anchor)
            }
            toolbar.menu.findItem(R.id.action_misc)?.let { more ->
                more.actionView?.setHapticClickListener { anchor ->
                    toolbar.menu.findItem(R.id.action_go_to_running)?.isEnabled = serviceStarted && currentProfile > 0L
                    groupMenu.prepare(toolbar.menu)
                    more.subMenu?.let { menu ->
                        anchor.profileOverflow(menu) { chosen ->
                            if (!groupMenu.toggle(toolbar.menu, chosen)) onMenuItemClick(chosen)
                        }
                    }
                }
            }
            imports.prepare(toolbar.menu)
            updateLayoutAction()
            toolbar.setNavigationOnClickListener {
                if (selection.active) {
                    selection.finish()
                } else {
                    (activity as? MainActivity)?.binding?.drawerLayout?.openNavigation()
                }
            }
        }
        toolbar.setOnMenuItemClickListener(this)
        searchView = (toolbar.menu.findItem(R.id.action_search)?.actionView as? SearchView)?.apply {
            setOnQueryTextListener(this@ConfigurationFragment)
            maxWidth = Int.MAX_VALUE
            setOnQueryTextFocusChangeListener { _, hasFocus ->
                if (!hasFocus && query.isEmpty()) clearSearch()
            }
        }
        if (hasProfileControls) toolbar.stylePillActions()
        // a tap on the toolbar brings the selected profile into view (or goes back to the top)
        toolbar.setHapticClickListener { currentList()?.scrollToProfile(pickedOrSelectedId()) }
        toolbar.setOnLongClickListener {
            showActiveProfile()
            true
        }
    }

    /**
     * The toolbar's long press: the selected (picked) profile in whichever tab holds it. Without one, while searching
     * or selecting, or when its group has no tab, it does what the tap does.
     */
    private fun showActiveProfile(id: Long = pickedOrSelectedId()) {
        val owner = viewLifecycleOwnerLiveData.value ?: return
        if (id <= 0L || query.isNotEmpty() || selection.active) {
            currentList()?.scrollToProfile(id)
            return
        }
        owner.lifecycleScope.launch {
            val groupId = withContext(Dispatchers.IO) { ProfileManager.getProfile(id)?.groupId } ?: 0L
            val index = pagerAdapter.indexOf(groupId)
            if (index < 0 || query.isNotEmpty() || selection.active) {
                currentList()?.scrollToProfile(id)
                return@launch
            }
            if (pager.currentItem != index) pager.setCurrentItem(index, false)
            val list = listFor(groupId)
            if (list != null && list.adapter.loaded) list.revealProfile(id) else pendingReveal = groupId to id
        }
    }

    /** After a sort from the test panel: brings the group's fastest profile into view once the new order is shown. */
    private fun revealSorted(groupId: Long, profileId: Long) {
        val owner = viewLifecycleOwnerLiveData.value ?: return
        owner.lifecycleScope.launch {
            val list = listFor(groupId) ?: return@launch
            list.adapter.reload()?.join()
            if (query.isEmpty() && !selection.active) list.revealProfile(profileId)
        }
    }

    /** The navigation icon in the toolbar's colours (the white theme draws it dark, as ToolbarFragment does). */
    private fun setNavigationIcon(@DrawableRes icon: Int, @StringRes description: Int) {
        val toolbar = toolbar ?: return
        toolbar.setNavigationIcon(icon)
        toolbar.setNavigationContentDescription(description)
        if (Theme.isWhiteTheme()) {
            toolbar.navigationIcon?.setTint(ContextCompat.getColor(requireContext(), R.color.black))
        }
    }

    private fun showSavedProfiles(favorites: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                val keys = if (favorites) DataStore.favoriteProfiles else DataStore.recentProfiles
                val ids = keys.mapNotNull { it.toLongOrNull() }.distinct()
                val profiles = ProfileManager.getProfiles(ids).associateBy { it.id }
                ids.mapNotNull(profiles::get)
            }
            val ctx = context ?: return@launch
            val selectedId = DataStore.selectedProxy
            val iconRes = if (favorites) R.drawable.ic_baseline_favorite_24 else R.drawable.ic_profile_history_24
            val options = rows.map { row ->
                val group = pagerAdapter.groups.firstOrNull { it.id == row.groupId }
                ExpressiveChoiceOption(
                    label = row.cardTitle(),
                    description = listOfNotNull(group?.displayName(), row.displayType()).joinToString(" · "),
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
                onRowClick(rows[index])
                if (!select) showActiveProfile()
            }
        }
    }

    private fun showAddProfileMenu(anchor: View) {
        val popup = androidx.appcompat.widget.PopupMenu(requireContext(), anchor, android.view.Gravity.END)
        if (requireContext().packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)) {
            popup.menu.add(android.view.Menu.NONE, R.id.action_scan_qr_code, 0, R.string.add_profile_methods_scan_qr_code)
                .setIcon(R.drawable.ic_route_tile_scan)
        }
        popup.menu.add(android.view.Menu.NONE, R.id.action_import_clipboard, 1, R.string.action_import)
            .setIcon(R.drawable.ic_content_copy)
        popup.menu.add(android.view.Menu.NONE, R.id.action_import_file, 2, R.string.action_import_file)
            .setIcon(R.drawable.ic_baseline_folder_open_24)
        val manualSub = popup.menu.addSubMenu(android.view.Menu.NONE, android.view.Menu.NONE, 4, R.string.add_profile_methods_manual_settings)
            .setIcon(R.drawable.ic_baseline_tune_24)
        val dynamicPlugins = io.nekohasekai.sagernet.ui.profiles.ManualProfileMenu.populate(requireContext(), manualSub)
        anchor.profileOverflow(popup.menu) { chosen ->
            dynamicPlugins[chosen.itemId]?.let { plugin ->
                io.nekohasekai.sagernet.ui.profiles.ManualProfileMenu.launchForPlugin(requireContext(), plugin)
                true
            } ?: imports.onMenuItemClick(chosen)
        }
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        if (item.itemId == R.id.profile_favorites || item.itemId == R.id.profile_recents) {
            showSavedProfiles(item.itemId == R.id.profile_favorites)
            return true
        }
        if (item.itemId == R.id.action_add) {
            val anchor = toolbar?.findViewById<View>(R.id.action_add) ?: toolbar ?: return false
            showAddProfileMenu(anchor)
            return true
        }
        if (item.itemId == R.id.action_show_countries) {
            showCountries = !showCountries
            item.isChecked = showCountries
            DataStore.showProfileCountries = showCountries
            lists.forEach { it.adapter.updateCountry() }
            return true
        }
        if (item.itemId == R.id.action_show_smart_connect) {
            val show = !item.isChecked
            item.isChecked = show
            DataStore.showSmartConnect = show
            showSmartConnect.value = show
            return true
        }
        if (item.itemId == R.id.action_go_to_running) {
            if (serviceStarted && currentProfile > 0L) {
                if (query.isNotEmpty()) clearSearch()
                showActiveProfile(currentProfile)
            }
            return true
        }
        return TvControls.onMenuItemClick(requireContext(), item) || selection.onMenuItemClick(item) ||
            imports.onMenuItemClick(item) || groupMenu.onMenuItemClick(item)
    }

    override fun onQueryTextChange(newText: String): Boolean {
        query = newText
        applyQuery()
        updateBackCallback()
        header?.update()
        return false
    }

    override fun onQueryTextSubmit(query: String): Boolean = false

    private fun clearSearch() {
        searchView?.apply {
            setQuery("", false)
            onActionViewCollapsed()
            clearFocus()
        }
    }

    private fun applyQuery() {
        val current = currentGroupId
        lists.forEach { it.adapter.setQuery(if (it.groupId == current) query else "") }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        updateBackCallback()
        if (hidden) searchView?.clearFocus()
    }

    private fun updateBackCallback() {
        backCallback.isEnabled = !isHidden && (selection.active || query.isNotEmpty())
    }

    // ------------------------------------------------------------------------------------------------ tabs

    private fun tabLabel(group: ProxyGroup): String =
        if (group.archive) getString(R.string.profiles_tab_archived, group.displayName()) else group.displayName()

    /** A tab's long press: the group editor, as the groups screen opens it. */
    private fun editGroup(group: ProxyGroup) {
        groupEditor.launch(Intent(requireContext(), GroupSettingsActivity::class.java).apply {
            putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, group.id)
        })
    }

    private fun initialGroupId(selected: Long): Long = when {
        switching -> ProfileManager.getProfile(selected)?.groupId ?: GroupRepo.currentId()
        select && pickedGroup > 0 -> pickedGroup
        else -> GroupRepo.currentId()
    }

    /** The current tab's group (`current_group`). */
    val currentGroupId: Long
        get() = if (::pagerAdapter.isInitialized) pagerAdapter.groups.getOrNull(pager.currentItem)?.id ?: 0L else 0L

    fun currentGroup(): ProxyGroup? =
        if (::pagerAdapter.isInitialized) pagerAdapter.groups.getOrNull(pager.currentItem) else null

    /** Every group in tab order. */
    fun groups(): List<ProxyGroup> = if (::pagerAdapter.isInitialized) pagerAdapter.groups else emptyList()

    /** Shows group [id], reloading the tabs first when it is not one yet (a group :bg has just created). */
    fun showGroup(id: Long) {
        if (view == null || select || !::pagerAdapter.isInitialized) return
        val index = pagerAdapter.indexOf(id)
        if (index >= 0) pager.setCurrentItem(index, false) else reloadGroups(switchTo = id)
    }

    private fun reloadGroups(switchTo: Long = 0L) {
        val owner = viewLifecycleOwnerLiveData.value ?: return
        initialLoadJob?.cancel()
        initialLoadJob = null
        owner.lifecycleScope.launch {
            val (groups, current) = withContext(Dispatchers.IO) { GroupRepo.all() to GroupRepo.currentId() }
            if (view == null) return@launch
            persistedCurrentGroupId = current
            val target = switchTo.takeIf { id -> groups.any { it.id == id } }
                ?: currentGroupId.takeIf { id -> groups.any { it.id == id } }
                ?: current
            applyGroups(groups, target)
        }
    }

    private fun applyGroups(groups: List<ProxyGroup>, targetGroupId: Long) {
        if (pagerAdapter.submit(groups)) {
            scrollTabsAfterLayout()
        } else {
            groups.forEachIndexed { index, group -> tabLayout.getTabAt(index)?.text = tabLabel(group) }
        }
        val single = groups.size < 2
        header?.tabsWanted = !single
        toolbar?.elevation = 0f
        val index = pagerAdapter.indexOf(targetGroupId).takeIf { it >= 0 } ?: 0
        if (pager.currentItem != index) pager.setCurrentItem(index, false)
        ExpressiveSettingsHelper.fitTabsToContainer(tabLayout)
        tabLayout.post {
            if (isAdded) {
                tabLayout.setScrollPosition(pager.currentItem, 0f, true)
                pager.setCurrentItem(pager.currentItem, false)
            }
        }
        onPageShown()
    }

    /**
     * TabLayoutMediator rebuilds every tab on a structural change and scrolls the strip at once, but TabLayout pools only
     * 12 tab views: the rebuilt tabs carry other tabs' old bounds or none, so the selected tab can end up off screen.
     * The strip is scrolled again once the new tabs are laid out.
     */
    private fun scrollTabsAfterLayout() {
        if (tabScrollPending) return
        tabScrollPending = true
        val tabs = tabLayout
        tabs.doOnNextLayout {
            if (tabs === tabLayout) tabScrollPending = false
            val selected = tabs.selectedTabPosition
            if (selected >= 0) tabs.setScrollPosition(selected, 0f, false)
        }
    }

    private val pageCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) = onPageShown()
    }

    /** show_group: current_group follows the tab (the leaving tab stores its scroll row when it pauses). */
    private fun onPageShown() {
        updateInfoCard()
        val group = currentGroup() ?: return
        if (group.id == shownGroupId) return
        shownGroupId = group.id
        countryChoice.isVisible = false
        updateControls()
        smartConnectGroup.value = group.id
        if (!select && group.id != persistedCurrentGroupId) {
            persistedCurrentGroupId = group.id
            runOnIoDispatcher { GroupRepo.setCurrent(group.id) }
        }
        selection.onGroupShown(group.id)
        currentList()?.adapter?.onShown()
        applyQuery()
        updateGroupProgress()
        header?.show()
    }

    fun attachList(list: ProfileListFragment) {
        lists.add(list)
        list.adapter.setQuery(if (list.groupId == currentGroupId) query else "")
    }

    fun detachList(list: ProfileListFragment) {
        lists.remove(list)
    }

    /** Either process wrote the profiles table: the shown list reloads (and is waited for), the others go stale. */
    private suspend fun onProfilesChanged() {
        val current = currentGroupId
        lists.mapNotNull { it.adapter.onTableChanged(it.groupId == current) }.forEach { it.join() }
    }

    fun listFor(groupId: Long): ProfileListFragment? = lists.firstOrNull { it.groupId == groupId }

    fun currentList(): ProfileListFragment? = listFor(currentGroupId)

    /** The profile a toolbar long press left for [groupId]'s list to show on its first load, 0 for none. */
    fun takePendingReveal(groupId: Long): Long {
        val (group, profile) = pendingReveal ?: return 0L
        if (group != groupId) return 0L
        pendingReveal = null
        return profile
    }

    /** A list scrolled by [dy] (0 after a layout): the current tab's hides and shows the header in a compact height. */
    fun onListScrolled(list: ProfileListFragment, dy: Int) {
        if (list.groupId == currentGroupId) header?.onListScrolled(list.list, dy)
    }

    /** The header is sliding: list scrolls now come from the lists moving on screen, not from the user. */
    val headerMoving: Boolean get() = header?.moving == true

    /** The header stays as it is during a row drag; a selection the drag left behind brings it back. */
    fun onDragEnded() {
        header?.update()
    }

    /** What keeps the header shown: the selection's actions, the search, the keyboard. */
    private fun headerPinned(): Boolean =
        selection.active || query.isNotEmpty() || searchView?.isIconified == false ||
            view?.let { ViewCompat.getRootWindowInsets(it) }?.isVisible(WindowInsetsCompat.Type.ime()) == true

    override suspend fun groupAdd(group: ProxyGroup) {
        onMainDispatcher { reloadGroups(switchTo = group.id) }
    }

    override suspend fun groupUpdated(group: ProxyGroup) {
        onMainDispatcher {
            if (!::pagerAdapter.isInitialized || view == null) return@onMainDispatcher
            val index = pagerAdapter.update(group)
            if (index >= 0) {
                tabLayout.getTabAt(index)?.text = tabLabel(group)
                ExpressiveSettingsHelper.fitTabsToContainer(tabLayout)
            }
            if (index >= 0 && index == pager.currentItem) updateInfoCard()
        }
    }

    /**
     * show_group's card (the desktop's ProfilesTableFilterHeader::setGroup) for the current tab: on a tab change, a
     * write of either process to the group (a refresh, its settings) and every minute.
     */
    private fun updateInfoCard() {
        val card = infoCard ?: return
        if (card.view.isInLayout) {
            card.view.post { updateInfoCard() }
            return
        }
        card.bind(if (select) null else currentGroup())
        header?.cardWanted = card.wanted
    }

    override suspend fun groupRemoved(groupId: Long) {
        onMainDispatcher { reloadGroups() }
    }

    override suspend fun groupUpdated(groupId: Long) = Unit

    override suspend fun groupsReordered() {
        onMainDispatcher { reloadGroups() }
    }

    // ------------------------------------------------------------------------------------------------ rows

    /** The profile the service uses (or would use); in the picker the passed-in one. */
    fun pickedOrSelectedId(): Long = if (select && pickedId > 0) pickedId else selectedProxy

    fun isSelectedProfile(id: Long) = id == pickedOrSelectedId()

    /** The profile the running service carries. */
    fun isStartedProfile(id: Long) = serviceStarted && id == selectedProxy && id == currentProfile

    fun onRowClick(profile: ProxyEntity) {
        when {
            select -> (activity as? SelectCallback)?.returnProfile(profile.id)
            selection.active -> selection.toggle(profile.id)
            else -> selectProfile(profile.id, toggleOnTv = true)
        }
    }

    /**
     * A long press starts the multi-selection; by touch it also picks the row up, so the same press can turn into a
     * reorder (the drag start selects the row). D-pad long presses only select.
     */
    fun onRowLongClick(holder: RecyclerView.ViewHolder, profile: ProxyEntity, touch: Boolean): Boolean {
        if (select) return false
        val list = listFor(profile.groupId)
        if (list?.adapter?.dragging == true) return true
        if (selection.active) {
            selection.toggle(profile.id)
            return true
        }
        if (touch && list?.startDrag(holder) == true) return true
        selection.start(profile)
        return true
    }

    /** A new selection reloads a running service; re-selecting on a TV toggles it (no FAB within reach). */
    internal fun selectSmartConnect(id: Long) {
        if (switching) (activity as? SelectCallback)?.returnProfile(id)
        else if (!select && !selection.active && id != selectedProxy) selectProfile(id, toggleOnTv = false)
    }

    private fun selectProfile(id: Long, toggleOnTv: Boolean) {
        val previous = selectedProxy
        applyProfileState(id, currentProfile, serviceStarted)
        runOnDefaultDispatcher {
            val last = DataStore.selectedProxy
            if (last != id) {
                DataStore.selectedProxy = id
                ExitIp.clear()
                LiveHistory.clear()
                ProfileManager.postUpdate(last, noTraffic = true)
                if (DataStore.enableWarp && DataStore.warpMode != io.nekohasekai.sagernet.ui.warp.WarpClient.MODE_MASQUE) {
                    val (udpOk, profileName) = io.nekohasekai.sagernet.ui.warp.WarpClient.checkProfileUdpCompatibility(id)
                    if (!udpOk) {
                        runOnMainDispatcher {
                            val ctx = context ?: return@runOnMainDispatcher
                            if (!isAdded) return@runOnMainDispatcher
                            com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                                .setTitle(R.string.warp_compat_warning_title)
                                .setMessage(getString(R.string.warp_compat_warning_message, profileName, io.nekohasekai.sagernet.ui.warp.WarpClient.modeName(DataStore.warpMode)))
                                .setPositiveButton(R.string.warp_compat_switch_masque) { _, _ ->
                                    DataStore.warpMode = io.nekohasekai.sagernet.ui.warp.WarpClient.MODE_MASQUE
                                    DataStore.warpMasqueHttpMode = 2
                                    if (DataStore.serviceState.canStop) SagerNet.reloadService()
                                }
                                .setNegativeButton(R.string.warp_compat_keep, null)
                                .show()
                        }
                    }
                }
                if (DataStore.serviceState.canStop) SagerNet.reloadService()
            } else if (toggleOnTv && SagerNet.isTv && previous == id) {
                if (DataStore.serviceState.started) SagerNet.stopService() else SagerNet.startService()
            }
        }
    }

    fun onSelectionModeChanged(active: Boolean) {
        val toolbar = toolbar
        if (toolbar != null) {
            toolbar.menu.setGroupVisible(R.id.group_profiles_toolbar, !active)
            toolbar.menu.setGroupVisible(R.id.group_selection_toolbar, active)
            updateLayoutAction()
            if (active) {
                searchView?.clearFocus()
                setNavigationIcon(R.drawable.ic_navigation_close, R.string.navigation_cancel_selection)
                toolbar.title = resources.getQuantityString(R.plurals.profiles_selected, selection.count, selection.count)
            } else {
                setNavigationIcon(R.drawable.ic_navigation_menu, R.string.navigation_open_drawer)
                toolbar.setTitle(R.string.menu_configuration)
            }
        }
        if (::pager.isInitialized) pager.isUserInputEnabled = !active
        updateBackCallback()
        header?.update()
        lists.forEach { it.adapter.notifyState(null) }
    }

    fun onSelectionChanged(ids: Collection<Long>?) {
        toolbar?.title = resources.getQuantityString(R.plurals.profiles_selected, selection.count, selection.count)
        listFor(selection.groupId)?.adapter?.notifyState(ids)
    }

    fun setDoubleColumn(value: Boolean) {
        if (value == doubleColumn || !landscape) return
        doubleColumn = value
        runOnDefaultDispatcher { DataStore.groupLayoutMode = if (value) 1 else 0 }
        lists.forEach { it.switchLayout() }
        updateLayoutAction()
    }

    /** The toolbar's layout switch shows the layout it switches to; setGroupVisible brings it back in portrait too. */
    private fun updateLayoutAction() {
        val item = toolbar?.menu?.findItem(R.id.action_layout) ?: return
        item.isVisible = landscape && !select && !selection.active
        item.setIcon(if (doubleColumn) R.drawable.ic_baseline_view_list_24 else R.drawable.ic_baseline_grid_view_24)
        item.setTitle(if (doubleColumn) R.string.layout_single_column else R.string.layout_double_column)
    }

    // ------------------------------------------------------------------------------------------------ state

    /** The selected / running profile changed (MainActivity, the service, the notification, the widgets). */
    fun refreshProfileState() {
        stateRequests.trySend(Unit)
    }

    /** Rebinds visible profile cards immediately when type/security/core label display toggles change. */
    fun refreshProfileLabels() {
        lists.forEach { listFragment ->
            val count = listFragment.adapter.itemCount
            if (count > 0) listFragment.adapter.notifyItemRangeChanged(0, count)
        }
    }

    fun setAlwaysShowAddress(enabled: Boolean) {
        DataStore.alwaysShowAddress = enabled
        _alwaysShowAddress = enabled
        lists.forEach { it.adapter.notifyAllContent() }
    }

    fun setCompactProfileRows(enabled: Boolean) {
        DataStore.compactProfileRows = enabled
        _compactRows = enabled
        lists.forEach { it.switchLayout() }
    }

    private fun profileStateSnapshot() =
        Triple(DataStore.selectedProxy, DataStore.currentProfile, DataStore.serviceState.started)

    private fun applyProfileState(selected: Long, current: Long, started: Boolean) {
        profileStateRevision++
        val changed = HashSet<Long>()
        if (selected != selectedProxy) changed += listOf(selectedProxy, selected)
        if (current != currentProfile) changed += listOf(currentProfile, current)
        if (started != serviceStarted) changed += listOf(selectedProxy, currentProfile, selected, current)
        selectedProfileId.value = selected
        currentProfile = current
        serviceStarted = started
        testPanel?.setProfileState(selected, if (started) current else 0L)
        changed.removeAll { it <= 0L }
        if (changed.isNotEmpty()) lists.forEach { it.adapter.notifyState(changed) }
    }

    override suspend fun onAdd(profile: ProxyEntity) = Unit

    override suspend fun onUpdated(data: List<TrafficData>) = Unit

    override suspend fun onUpdated(profile: ProxyEntity, noTraffic: Boolean) {
        if (noTraffic) refreshProfileState()
    }

    override suspend fun onRemoved(groupId: Long, profileId: Long) = Unit

    private fun onTestState(state: TestUiState) {
        testState = state
        lists.forEach { it.adapter.onTestState(state) }
    }

    /** The group's subscription update is queued / running, or a group action runs. */
    fun setGroupBusy(groupId: Long, busy: Boolean) {
        if (busy) busyGroups.add(groupId) else busyGroups.remove(groupId)
        updateGroupProgress()
    }

    private fun updateGroupProgress() {
        if (!::groupProgress.isInitialized) return
        val id = currentGroupId
        groupProgress.isVisible = subscriptionStates[id] != null || id in busyGroups
    }

    private fun updateControls() {
        val params = countryChoice.layoutParams as android.widget.LinearLayout.LayoutParams
        if (switching) {
            // Let long country names grow the row instead of clipping the server count.
            params.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            countryChoice.findViewById<View>(R.id.profile_country_icon).isVisible = !runtimeStatus.isVisible
        }
        params.marginStart = if (runtimeStatus.isVisible) (6 * resources.displayMetrics.density).toInt() else 0
        countryChoice.layoutParams = params
        header?.statusWanted = runtimeStatus.isVisible || countryChoice.isVisible
    }

    internal fun bindCountries(groupId: Long, selected: String?, codes: Collection<String>) {
        if (!hasProfileControls || view == null || currentGroupId != groupId) return
        countryChoice.isVisible = showCountries && (selected != null || codes.any { it.isNotEmpty() })
        updateControls()
        if (!countryChoice.isVisible) return
        val ctx = countryChoice.context
        val counts = codes.groupingBy { it }.eachCount()
        val count = if (selected == null) codes.size else counts[selected] ?: 0
        countryChoice.findViewById<TextView>(R.id.profile_country_title).text = AtlasCountry.name(ctx, selected)
        countryChoice.findViewById<TextView>(R.id.profile_country_count).text = getString(R.string.atlas_visible_count, count)
        countryChoice.setHapticClickListener {
            ctx.countrySheet(counts, selected) { code ->
                if (currentGroupId == groupId) {
                    if (switching) {
                        currentList()?.adapter?.filterSwitchCountry(code)
                    } else {
                        AtlasCountry.save(ctx, groupId, code)
                        currentList()?.adapter?.updateCountry()
                    }
                    currentList()?.list?.scrollToPosition(0)
                }
            }
        }
    }

    /** The left side selects a profile. Manage is a separate, non-selecting action. */
    fun setRuntimeStatus(
        text: CharSequence?,
        subtitle: CharSequence? = null,
        active: Boolean = false,
        onSelect: (() -> Unit)? = null,
        onManage: (() -> Unit)? = null,
    ) {
        if (!::runtimeStatus.isInitialized) return
        runtimeStatus.isVisible = !text.isNullOrEmpty()
        updateControls()
        val pick = runtimeStatus.findViewById<View>(R.id.runtime_status_select)
        pick.isSelected = active
        if (onSelect == null) pick.setOnClickListener(null)
        else pick.setHapticClickListener(HapticKind.SELECTION) { onSelect() }
        pick.isClickable = onSelect != null
        pick.isFocusable = onSelect != null
        runtimeStatusAction.isVisible = !switching
        if (switching || onManage == null) runtimeStatusAction.setOnClickListener(null)
        else runtimeStatusAction.setHapticClickListener { onManage() }
        if (text.isNullOrEmpty()) return
        runtimeStatus.findViewById<android.widget.ImageView>(R.id.runtime_status_icon).setImageResource(
            if (active) R.drawable.ic_baseline_check_circle_24 else R.drawable.ic_baseline_alt_route_24
        )
        val context = runtimeStatus.context
        if (active) {
            runtimeStatus.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 14f * context.resources.displayMetrics.density
                setColor(Theme.resolveNestedBoxBackground(context))
                setStroke(Theme.resolveCardStrokeWidthPx(context, selected = true).toInt().coerceAtLeast(1),
                    Theme.resolveCardStrokeColor(context, selected = true))
            }
        } else {
            ExpressiveSettingsHelper.styleExpressiveNestedBox(runtimeStatus, cornerRadiusDp = 14f, strokeAlpha = 110)
        }
        runtimeStatusTitle.text = text
        runtimeStatusSubtitle.text = subtitle
        runtimeStatusSubtitle.isVisible = !subtitle.isNullOrEmpty()
    }

    // ------------------------------------------------------------------------------------------------ side panel

    /**
     * Wide landscape: the test panel stands at the end side, from under the header down to the bottom edge, 40 % of
     * the fragment's width within 320 to 420 dp; the pager gives it that width while it is shown.
     */
    private fun setUpSidePanel(root: View) {
        val density = resources.displayMetrics.density
        fun widthFor(fragmentWidth: Float) = (fragmentWidth * SIDE_PANEL_FRACTION)
            .coerceIn(SIDE_PANEL_MIN_DP * density, SIDE_PANEL_MAX_DP * density).roundToInt()
        panelContainer.updateLayoutParams<CoordinatorLayout.LayoutParams> {
            width = widthFor(resources.configuration.screenWidthDp * density)
            height = ViewGroup.LayoutParams.MATCH_PARENT
            gravity = Gravity.END
        }
        // the configuration's width only estimates the fragment's
        root.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val width = widthFor((right - left).toFloat())
            if (width != panelContainer.layoutParams.width) root.post {
                if (view == null) return@post
                panelContainer.updateLayoutParams<ViewGroup.LayoutParams> { this.width = width }
                updatePagerMargin()
            }
        }
    }

    /**
     * The pager ends where the side panel starts while it is shown. The lists keep their end inset padding, which then
     * lies under the panel's end inset margin: the rows end 4 dp before the panel, no double gap.
     */
    private fun updatePagerMargin() {
        val end = if (sidePanelShown) panelContainer.layoutParams.width else 0
        val params = pager.layoutParams as ViewGroup.MarginLayoutParams
        if (params.marginEnd == end) return
        params.marginEnd = end
        pager.layoutParams = params
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** Background work that must finish even when the screen goes away. */
    fun launchIo(block: suspend CoroutineScope.() -> Unit) = runOnDefaultDispatcher(block)

    /** Back on the main thread, only while the view exists. */
    suspend fun onUi(block: ConfigurationFragment.() -> Unit) {
        val fragment = this
        onMainDispatcher { if (fragment.isAdded && fragment.view != null) fragment.block() }
    }
}
