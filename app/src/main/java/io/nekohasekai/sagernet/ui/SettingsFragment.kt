package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.AppBarLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.confirmAction
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.openNavigation
import io.nekohasekai.sagernet.ktx.triggerFullRestart
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.settings.SettingsScreenFragment
import io.nekohasekai.sagernet.ui.settings.SettingsSearchAction
import io.nekohasekai.sagernet.ui.settings.SettingsSearchEntry
import io.nekohasekai.sagernet.ui.settings.SettingsSearchOverlay
import io.nekohasekai.sagernet.ui.settings.applyExpressiveSettingsStyle
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.applyListInsets

/** Hosts the settings root and its sub-screens; back and the floating pill arrow return to the previous screen. */
class SettingsFragment : ToolbarFragment(R.layout.layout_config_settings),
    PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {

    private var floatingHeader: ExpressiveSettingsHelper.FloatingPillHeader? = null
    private var searchOverlay: SettingsSearchOverlay? = null

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (searchOverlay?.isShowing == true) {
                searchOverlay?.hide()
                return
            }
            navigateBack()
        }
    }

    private fun returnNavId(): Int = arguments?.getInt(ARG_RETURN_NAV_ID, 0) ?: 0

    private fun navigateBack() {
        if (childFragmentManager.backStackEntryCount > 0) {
            childFragmentManager.popBackStack()
        } else {
            val target = returnNavId()
            if (target != 0) {
                (activity as? MainActivity)?.displayFragmentWithId(target)
            }
        }
    }

    private val backStackListener = FragmentManager.OnBackStackChangedListener { syncToolbar() }

    /** Every settings screen's list scrolls under the navigation bar and clears side bars. */
    private val listInsets = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
            (f as? PreferenceFragmentCompat)?.let { prefFrag ->
                prefFrag.listView?.applyListInsets()
                if (prefFrag !is SettingsScreenFragment && prefFrag !is SettingsPreferenceFragment) {
                    prefFrag.applyExpressiveSettingsStyle()
                }
            }
        }

        override fun onFragmentStarted(fm: FragmentManager, f: Fragment) {
            if (f is androidx.fragment.app.DialogFragment) {
                (f.dialog as? androidx.appcompat.app.AlertDialog)?.let {
                    ExpressiveSettingsHelper.styleExpressiveAlertDialog(it)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        childFragmentManager.registerFragmentLifecycleCallbacks(listInsets, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val ctx = requireContext()
        val isAmoled = Theme.isBlackTheme(ctx)
        val screenBg = if (io.nekohasekai.sagernet.database.DataStore.liveBackground != 0) Color.TRANSPARENT
        else if (isAmoled) Color.BLACK
        else ctx.getColorAttr(android.R.attr.colorBackground)
        view.setBackgroundColor(screenBg)

        val appbar = view.findViewById<AppBarLayout>(R.id.appbar)
        appbar?.setBackgroundColor(screenBg)
        floatingHeader = ExpressiveSettingsHelper.attachFloatingPillHeader(appbar, ctx)?.also { header ->
            header.addActionButton(
                context = ctx,
                iconRes = R.drawable.ic_toolbar_search,
                contentDescription = getString(R.string.ui_search_hint),
            ) {
                openSearch()
            }
        }
        view.findViewById<FrameLayout>(R.id.settings_search_overlay)?.let { overlayContainer ->
            searchOverlay = SettingsSearchOverlay(
                container = overlayContainer,
                onClose = { updateBackEnabled() },
                onSelect = { entry -> openSearchResult(entry) },
            )
        }

        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)
        childFragmentManager.addOnBackStackChangedListener(backStackListener)

        // A recreated activity (theme switch) restores the open sub-screen and its back stack.
        if (childFragmentManager.findFragmentById(R.id.settings) == null) {
            val targetScreen = arguments?.getString(ARG_SCREEN)
            val targetTitle = arguments?.getCharSequence(ARG_SCREEN_TITLE)
            if (targetScreen != null && returnNavId() != 0) {
                val fragment = childFragmentManager.fragmentFactory.instantiate(requireContext().classLoader, targetScreen)
                fragment.arguments = Bundle().apply {
                    putCharSequence(SettingsScreenFragment.ARG_TITLE, targetTitle)
                }
                childFragmentManager.beginTransaction()
                    .replace(R.id.settings, fragment)
                    .commitAllowingStateLoss()
            } else {
                childFragmentManager.beginTransaction()
                    .replace(R.id.settings, SettingsPreferenceFragment())
                    .commitAllowingStateLoss()
                targetScreen?.let { name ->
                    openScreen(name, targetTitle, Bundle())
                }
            }
        }
        syncToolbar()
    }

    override fun onDestroyView() {
        searchOverlay = null
        floatingHeader = null
        childFragmentManager.removeOnBackStackChangedListener(backStackListener)
        super.onDestroyView()
    }

    private fun openSearch() {
        searchOverlay?.show()
        updateBackEnabled()
    }

    private fun updateBackEnabled() {
        val nested = childFragmentManager.backStackEntryCount > 0 || returnNavId() != 0
        backCallback.isEnabled = nested || searchOverlay?.isShowing == true
    }

    private fun openSearchResult(entry: SettingsSearchEntry) {
        when (entry.action) {
            SettingsSearchAction.OPEN_PLUGINS -> {
                startActivity(Intent(requireContext(), PluginManagerActivity::class.java))
            }
            SettingsSearchAction.OPEN_BACKUP -> {
                (activity as? MainActivity)?.displayTools(ToolsFragment.TAB_BACKUP)
            }
            SettingsSearchAction.RESET_SETTINGS -> {
                requireContext().confirmAction(
                    getString(R.string.confirm_reset_settings),
                    getString(R.string.reset_settings_message),
                    R.string.confirm_restore,
                ) {
                    DataStore.configurationStore.reset()
                    triggerFullRestart(requireContext())
                }
            }
            SettingsSearchAction.OPEN_SCREEN -> {
                val extras = Bundle().apply {
                    putString(SettingsScreenFragment.ARG_HIGHLIGHT_KEY, entry.key)
                }
                openScreen(entry.screenClass, entry.screenTitle, extras)
            }
        }
    }

    override fun onPreferenceStartFragment(caller: PreferenceFragmentCompat, pref: Preference): Boolean {
        val name = pref.fragment ?: return false
        openScreen(name, pref.title, pref.extras)
        return true
    }

    fun reloadForLocale() {
        val currentSub = childFragmentManager.findFragmentById(R.id.settings)
        val lm = (currentSub as? PreferenceFragmentCompat)?.listView?.layoutManager as? LinearLayoutManager
        val firstPos = lm?.findFirstVisibleItemPosition() ?: RecyclerView.NO_POSITION
        val firstTop = if (firstPos != RecyclerView.NO_POSITION) {
            (currentSub as? PreferenceFragmentCompat)?.listView?.getChildAt(0)?.top ?: 0
        } else {
            0
        }
        val subClassName = currentSub?.javaClass?.name
        val isSubScreen = currentSub != null && currentSub !is SettingsPreferenceFragment
        val subArgs = currentSub?.arguments?.let(::Bundle) ?: Bundle()

        childFragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        val active: Fragment?
        if (isSubScreen && returnNavId() != 0 && subClassName != null) {
            val fragment = childFragmentManager.fragmentFactory.instantiate(requireContext().classLoader, subClassName)
            fragment.arguments = subArgs
            childFragmentManager.beginTransaction()
                .replace(R.id.settings, fragment)
                .commitNowAllowingStateLoss()
            active = fragment
        } else if (isSubScreen && subClassName != null) {
            val root = SettingsPreferenceFragment()
            val fragment = childFragmentManager.fragmentFactory.instantiate(requireContext().classLoader, subClassName)
            fragment.arguments = subArgs
            childFragmentManager.beginTransaction()
                .setReorderingAllowed(true)
                .replace(R.id.settings, root)
                .commitAllowingStateLoss()
            childFragmentManager.beginTransaction()
                .setReorderingAllowed(true)
                .replace(R.id.settings, fragment)
                .addToBackStack(null)
                .commitAllowingStateLoss()
            childFragmentManager.executePendingTransactions()
            active = fragment
        } else {
            val root = SettingsPreferenceFragment()
            childFragmentManager.beginTransaction()
                .replace(R.id.settings, root)
                .commitNowAllowingStateLoss()
            active = root
        }
        syncToolbar()
        if (firstPos != RecyclerView.NO_POSITION) {
            (active as? PreferenceFragmentCompat)?.let { prefFragment ->
                prefFragment.view?.post {
                    (prefFragment.listView?.layoutManager as? LinearLayoutManager)
                        ?.scrollToPositionWithOffset(firstPos, firstTop)
                }
            }
        }
    }

    private fun openScreen(name: String, title: CharSequence?, extras: Bundle) {
        val fragment = childFragmentManager.fragmentFactory.instantiate(requireContext().classLoader, name)
        fragment.arguments = Bundle(extras).apply {
            putCharSequence(SettingsScreenFragment.ARG_TITLE, title)
        }
        childFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(
                requireView().screenEnter(forward = true), 0,
                requireView().screenEnter(forward = false), 0,
            )
            .replace(R.id.settings, fragment)
            .addToBackStack(null)
            .commitAllowingStateLoss()
    }

    companion object {
        private const val ARG_SCREEN = "screen"
        private const val ARG_SCREEN_TITLE = "screenTitle"
        private const val ARG_RETURN_NAV_ID = "returnNavId"

        /** The settings with the sub-screen [fragmentClass] open on top of the root, or returning to [returnNavId]. */
        fun forScreen(fragmentClass: String, title: CharSequence, returnNavId: Int = 0) = SettingsFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_SCREEN, fragmentClass)
                putCharSequence(ARG_SCREEN_TITLE, title)
                if (returnNavId != 0) putInt(ARG_RETURN_NAV_ID, returnNavId)
            }
        }
    }

    private fun localizedTitle(fragment: Fragment?): CharSequence? {
        val res = when (fragment?.javaClass?.simpleName) {
            "GeneralSettingsFragment" -> R.string.settings_general
            "VpnSettingsFragment" -> R.string.ui_vpn
            "ProxySettingsFragment" -> R.string.ui_proxy
            "DnsSettingsFragment" -> R.string.settings_dns
            "RoutingSettingsFragment" -> R.string.settings_routing
            "WarpSettingsFragment" -> R.string.cag_warp
            "CoreSettingsFragment" -> R.string.settings_core
            "PresetSettingsFragment" -> R.string.settings_presets
            "SubscriptionSettingsFragment" -> R.string.subscriptions
            "TestingSettingsFragment" -> R.string.settings_testing
            "AppearanceSettingsFragment" -> R.string.settings_appearance
            "AppUpdateSettingsFragment" -> R.string.settings_app_update
            "PluginsBackupSettingsFragment" -> R.string.settings_backup_reset
            "RootSettingsFragment" -> R.string.root_settings
            "NetworkActionsFragment" -> R.string.network_actions
            else -> return null
        }
        return getString(res)
    }

    private fun syncToolbar() {
        val toolbar = toolbar ?: return
        val hasReturnTarget = returnNavId() != 0
        val nested = childFragmentManager.backStackEntryCount > 0 || hasReturnTarget
        updateBackEnabled()
        val current = childFragmentManager.findFragmentById(R.id.settings)
        val explicitTitle = current?.arguments?.getCharSequence(SettingsScreenFragment.ARG_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: arguments?.getCharSequence(ARG_SCREEN_TITLE)?.takeIf { it.isNotBlank() }
        val screenTitle = if (nested) {
            (if (hasReturnTarget) explicitTitle else null)
                ?: localizedTitle(current)
                ?: explicitTitle
                ?: getString(R.string.settings)
        } else {
            getString(R.string.settings)
        }

        val header = floatingHeader
        if (header != null) {
            val iconRes = if (nested) R.drawable.baseline_arrow_back_24 else R.drawable.ic_navigation_menu
            val iconDesc = getString(if (nested) R.string.navigation_back else R.string.navigation_open_drawer)

            toolbar.visibility = View.GONE
            header.update(
                context = requireContext(),
                title = screenTitle,
                iconRes = iconRes,
                contentDescription = iconDesc,
            ) {
                if (nested) {
                    navigateBack()
                } else {
                    (activity as? MainActivity)?.binding?.drawerLayout?.openNavigation()
                }
            }
        } else {
            toolbar.visibility = View.VISIBLE
            toolbar.title = screenTitle
            if (nested) {
                toolbar.setNavigationIcon(R.drawable.baseline_arrow_back_24)
                toolbar.setNavigationContentDescription(R.string.navigation_back)
                toolbar.setNavigationOnClickListener { navigateBack() }
            } else {
                toolbar.setNavigationIcon(R.drawable.ic_navigation_menu)
                toolbar.setNavigationContentDescription(R.string.navigation_open_drawer)
                toolbar.setNavigationOnClickListener {
                    (activity as? MainActivity)?.binding?.drawerLayout?.openNavigation()
                }
            }
            // White theme: the toolbar is white, so the navigation icon turns dark
            if (Theme.isWhiteTheme()) {
                toolbar.navigationIcon?.setTint(ContextCompat.getColor(requireContext(), R.color.black))
            }
        }
    }
}
