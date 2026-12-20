package io.nekohasekai.sagernet.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.TextUtils
import android.util.SparseBooleanArray
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Filter
import android.widget.Filterable
import androidx.annotation.UiThread
import androidx.core.util.contains
import androidx.core.util.set
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.simplecityapps.recyclerview_fastscroll.views.FastScrollRecyclerView
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.databinding.LayoutAppsBinding
import io.nekohasekai.sagernet.databinding.LayoutAppsItemBinding
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.confirmAction
import io.nekohasekai.sagernet.ktx.crossFadeFrom
import io.nekohasekai.sagernet.route.RouteRule
import io.nekohasekai.sagernet.utils.PackageCache
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.matsuri.nb4a.utils.NGUtil
import kotlin.coroutines.coroutineContext

/**
 * Per-app proxy. Installed apps are selected by uid; stored packages the list cannot show (hidden, without INTERNET,
 * not installed, restored from a backup) are kept as rows of their own and written back untouched.
 */
class AppManagerActivity : ThemedActivity() {
    companion object {
        @SuppressLint("StaticFieldLeak")
        private var instance: AppManagerActivity? = null
        private const val SWITCH = "switch"

        private fun cachedApps(cache: PackageCache.Snapshot = PackageCache.snapshot()) =
            cache.installedPackages.filterKeys { it in cache.installedApps }.toMutableMap().apply {
                remove(BuildConfig.APPLICATION_ID)
            }
    }

    /** [byName] rows stand for stored packages outside [cachedApps]: they are selected by name, not by uid. */
    private class ProxiedApp(
        private val pm: PackageManager, private val appInfo: ApplicationInfo?,
        val packageName: String, val byName: Boolean = false,
    ) {
        val name: CharSequence = appInfo?.loadLabel(pm) ?: packageName    // cached for sorting
        val icon: Drawable get() = appInfo?.loadIcon(pm) ?: pm.defaultActivityIcon
        val uid get() = appInfo?.uid ?: -1
        val sys get() = appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val installed get() = appInfo != null
    }

    private inner class AppViewHolder(val binding: LayoutAppsItemBinding) : RecyclerView.ViewHolder(
        binding.root
    ),
        View.OnClickListener {
        private lateinit var item: ProxiedApp

        init {
            binding.root.setOnClickListener(this)
        }

        fun bind(app: ProxiedApp) {
            item = app
            binding.itemicon.setImageDrawable(app.icon)
            binding.title.text = app.name
            binding.desc.text = if (app.installed) {
                "${app.packageName} (${app.uid})"
            } else {
                getString(R.string.app_not_installed, app.packageName)
            }
            binding.itemcheck.isChecked = isProxiedApp(app)
        }

        fun handlePayload(payloads: List<String>) {
            if (payloads.contains(SWITCH)) binding.itemcheck.isChecked = isProxiedApp(item)
        }

        override fun onClick(v: View?) {
            when {
                item.byName -> if (!extraSelected.remove(item.packageName)) extraSelected.add(item.packageName)
                isProxiedApp(item) -> proxiedUids.delete(item.uid)
                else -> proxiedUids[item.uid] = true
            }
            saveSelection()

            appsAdapter.notifyItemRangeChanged(0, appsAdapter.itemCount, SWITCH)
        }
    }

    private inner class AppsAdapter : RecyclerView.Adapter<AppViewHolder>(),
        Filterable,
        FastScrollRecyclerView.SectionedAdapter {
        var filteredApps = apps

        suspend fun reload() {
            val cache = PackageCache.reload()
            if (!selectionLoaded) {
                initProxiedUids(cache)
                selectionLoaded = true
            }
            val cached = cachedApps(cache)
            val list = cached.mapNotNull { (packageName, packageInfo) ->
                coroutineContext[Job]!!.ensureActive()
                packageInfo.applicationInfo?.let { ProxiedApp(packageManager, it, packageName) }
            }.toMutableList()
            for (packageName in extraSelected) {
                list.add(ProxiedApp(packageManager, cache.installedApps[packageName], packageName, byName = true))
            }
            apps = sorted(list)
        }

        override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
            holder.binding.itemLayout.updateAppearance(position, itemCount)
            holder.bind(filteredApps[position])
        }

        override fun onBindViewHolder(holder: AppViewHolder, position: Int, payloads: List<Any>) {
            if (payloads.isNotEmpty()) {
                @Suppress("UNCHECKED_CAST") holder.handlePayload(payloads as List<String>)
                return
            }

            onBindViewHolder(holder, position)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder =
            AppViewHolder(LayoutAppsItemBinding.inflate(layoutInflater, parent, false))

        override fun getItemCount(): Int = filteredApps.size

        private val filterImpl = object : Filter() {
            override fun performFiltering(constraint: CharSequence) = FilterResults().apply {
                var filteredApps = if (constraint.isEmpty()) apps else apps.filter {
                    it.name.contains(constraint, true) || it.packageName.contains(
                        constraint, true
                    ) || it.uid.toString().contains(constraint)
                }
                if (selectedOnly) {
                    val chosen = draft.lineSequence().map { it.trim() }.toHashSet()
                    filteredApps = filteredApps.filter { it.packageName in chosen }
                }
                else if (!sysApps) filteredApps = filteredApps.filter { !it.sys || it.byName }
                count = filteredApps.size
                values = filteredApps
            }

            override fun publishResults(constraint: CharSequence, results: FilterResults) {
                @Suppress("UNCHECKED_CAST")
                filteredApps = results.values as List<ProxiedApp>
                notifyDataSetChanged()
            }
        }

        override fun getFilter(): Filter = filterImpl

        override fun getSectionName(position: Int): String {
            return filteredApps[position].name.firstOrNull()?.toString() ?: ""
        }

    }

    private val loading by lazy { findViewById<View>(R.id.loading) }

    private lateinit var binding: LayoutAppsBinding
    private val proxiedUids = SparseBooleanArray()
    private val extraSelected = LinkedHashSet<String>()
    @Volatile private var draft = ""
    private val mode get() = binding.bypassGroup.checkedChipId
    @Volatile private var selectedOnly = false
    private var selectionLoaded = false
    private var loader: Job? = null
    private var apps = emptyList<ProxiedApp>()
    private val appsAdapter = AppsAdapter()

    private fun initProxiedUids(cache: PackageCache.Snapshot, str: String = draft) {
        proxiedUids.clear()
        extraSelected.clear()
        val apps = cachedApps(cache)
        for (line in str.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) {
            val uid = apps[line]?.applicationInfo?.uid
            if (uid != null) proxiedUids[uid] = true else extraSelected.add(line)
        }
    }

    private fun isProxiedApp(app: ProxiedApp) =
        if (app.byName) app.packageName in extraSelected else proxiedUids[app.uid]

    /** Selected listed apps, then the selected rows the list only knows by name. */
    private fun saveSelection() {
        val listed = apps.filter { !it.byName && isProxiedApp(it) }.map { it.packageName }
        draft = (listed + extraSelected).distinct().joinToString("\n")
        refreshSummary()
        if (selectedOnly) refilter()
    }

    private fun installedCount() = AppSelection.installedCount(draft, PackageCache.installedApps.keys)

    private fun refreshSummary() {
        if (!selectionLoaded) return
        val installed = PackageCache.installedApps
        val missing = extraSelected.count { it !in installed }
        binding.modeHelp.text = getString(when (mode) {
            R.id.appProxyModeOn -> R.string.apps_include_hint
            R.id.appProxyModeBypass -> R.string.apps_exclude_hint
            else -> R.string.apps_off_hint
        }) + "\n" + getString(R.string.apps_counts, installedCount(), missing)
        binding.autoSelectProxyApps.isEnabled = mode != R.id.appProxyModeDisable
        binding.removeMissing.visibility = if (missing > 0) View.VISIBLE else View.GONE
    }

    private fun sorted(list: List<ProxiedApp>) =
        list.sortedWith(compareBy({ !isProxiedApp(it) }, { it.installed }, { it.name.toString() }))

    private fun refilter() = appsAdapter.filter.filter(binding.search.text?.toString() ?: "")

    @UiThread
    private fun loadApps() {
        loader?.cancel()
        loader = lifecycleScope.launch {
            loading.crossFadeFrom(binding.list)
            val adapter = binding.list.adapter as AppsAdapter
            withContext(Dispatchers.IO) { adapter.reload() }
            refreshSummary()
            refilter()
            if (apps.isEmpty()) {
                binding.list.visibility = View.GONE
                binding.appPlaceholder.root.crossFadeFrom(loading)
            } else {
                binding.list.crossFadeFrom(loading)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = LayoutAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.appPlaceholder.openSettings.setOnClickListener {
            val intent =
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = android.net.Uri.fromParts("package", packageName, null)
                }
            try {
                startActivity(intent)
            } catch (e: Exception) {
                Logs.w(e)
            }
        }

        setSupportActionBar(binding.toolbar)
        supportActionBar?.apply {
            setTitle(R.string.proxied_apps)
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_navigation_close)
        }

        draft = savedInstanceState?.getString("packages") ?: DataStore.individual
        binding.bypassGroup.check(savedInstanceState?.getInt("mode") ?: when {
            !DataStore.proxyApps -> R.id.appProxyModeDisable
            DataStore.bypass -> R.id.appProxyModeBypass
            else -> R.id.appProxyModeOn
        })
        binding.bypassGroup.setOnCheckedStateChangeListener { _, _ -> refreshSummary() }
        binding.selectedOnly.setOnCheckedChangeListener { _, checked ->
            selectedOnly = checked
            refilter()
        }
        binding.removeMissing.setOnClickListener {
            val installed = PackageCache.installedApps.keys
            extraSelected.removeAll { it !in installed }
            saveSelection()
            loadApps()
        }
        binding.autoSelectProxyApps.isEnabled = false
        binding.autoSelectProxyApps.setOnClickListener { if (loader?.isActive != true) selectProxyApp() }

        binding.list.layoutManager = LinearLayoutManager(this, RecyclerView.VERTICAL, false)
        binding.list.itemAnimator = DefaultItemAnimator()
        binding.list.adapter = appsAdapter

        // the app bar pads the status bar and the sides itself (applyTopInset); the list pads the navigation bar and the sides
        binding.list.applyListInsets(ime = true, horizontal = true)

        binding.search.addTextChangedListener {
            appsAdapter.filter.filter(it?.toString() ?: "")
        }

        binding.showSystemApps.isChecked = sysApps
        binding.showSystemApps.setOnCheckedChangeListener { _, isChecked ->
            sysApps = isChecked
            refilter()
        }

        instance = this
        loadApps()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("packages", draft)
        outState.putInt("mode", mode)
        super.onSaveInstanceState(outState)
    }

    private var sysApps = true

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, R.id.save_app_selection, 0, R.string.save).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menuInflater.inflate(R.menu.per_app_proxy_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        if (loader?.isActive == true) return true
        when (item.itemId) {
            R.id.save_app_selection -> {
                if (mode == R.id.appProxyModeOn && installedCount() == 0) {
                    Snackbar.make(binding.list, R.string.error_apps, Snackbar.LENGTH_LONG).show()
                    return true
                }
                if (mode == R.id.appProxyModeDisable) DataStore.proxyApps = false
                DataStore.individual = draft
                if (mode != R.id.appProxyModeDisable) {
                    DataStore.bypass = mode == R.id.appProxyModeBypass
                    DataStore.proxyApps = true
                }
                DataStore.dirty = true
                finish()
                return true
            }
            R.id.action_invert_selections -> {
                val before = proxiedUids.clone()
                for (app in apps) {
                    if (app.byName) continue
                    if (before.contains(app.uid)) proxiedUids.delete(app.uid) else proxiedUids[app.uid] = true
                }
                saveSelection()
                apps = sorted(apps)
                refilter()
                return true
            }
            R.id.action_clear_selections -> {
                proxiedUids.clear()
                extraSelected.clear()
                draft = ""
                loadApps()
                return true
            }
            R.id.action_add_package -> {
                PackageNameInput.show(this) { names -> addPackages(names) }
                return true
            }

            R.id.action_export_clipboard -> {
                val success =
                    SagerNet.trySetPrimaryClip("${mode == R.id.appProxyModeBypass}\n$draft")
                io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.styleExpressiveSnackbar(
                    Snackbar.make(
                        binding.list,
                        if (success) R.string.action_export_msg else R.string.action_export_err,
                        Snackbar.LENGTH_LONG
                    ),
                ).show()
                return true
            }

            R.id.action_import_clipboard -> {
                // This screen's export leads with the bypass flag; a plain package list (the route rule picker's
                // export, whose "unknown" entry is no package) keeps the current mode.
                val lines = SagerNet.getClipboardText().lines().map { it.trim() }.filter { it.isNotEmpty() }
                val bypass = lines.firstOrNull()?.takeIf { it == "true" || it == "false" }?.toBoolean()
                val packages = (if (bypass != null) lines.drop(1) else lines).filter { it != RouteRule.UNKNOWN_PACKAGE }
                if (bypass == null && packages.isEmpty()) {
                    io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.styleExpressiveSnackbar(
                        Snackbar.make(binding.list, R.string.action_import_err, Snackbar.LENGTH_LONG),
                    ).show()
                    return true
                }
                if (PackageNameInput.rejectInvalid(binding.list, packages)) return true
                if (bypass != null) {
                    binding.bypassGroup.check(if (bypass) R.id.appProxyModeBypass else R.id.appProxyModeOn)
                }
                draft = packages.distinct().joinToString("\n")
                io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.styleExpressiveSnackbar(
                    Snackbar.make(binding.list, R.string.action_import_msg, Snackbar.LENGTH_LONG),
                ).show()
                selectionLoaded = false
                loadApps()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    /** Listed apps are selected by uid; any other name becomes a row of its own. */
    private fun addPackages(names: List<String>) {
        val listed = cachedApps()
        for (name in names) {
            val uid = listed[name]?.applicationInfo?.uid
            if (uid != null) proxiedUids[uid] = true else extraSelected.add(name)
        }
        saveSelection()
        loadApps()
    }

    private fun selectProxyApp() {
        confirmAction(
            getString(R.string.confirm_auto_select_apps),
            getString(R.string.auto_select_proxy_apps_message),
            R.string.confirm_replace,
        ) {
            try {
                val needProxyAppsList = getAutoProxyApps("")
                val bypass = mode == R.id.appProxyModeBypass
                proxiedUids.clear()
                extraSelected.clear()
                for (app in cachedApps()) {
                    val needProxy =
                        needProxyAppsList.contains(app.key) || (app.value.applicationInfo?.uid
                            ?: 0) == 1000
                    if (needProxy) {
                        if (!bypass) {
                            app.value.applicationInfo?.apply {
                                proxiedUids[uid] = true
                            }
                        }
                    } else {
                        if (bypass) {
                            app.value.applicationInfo?.apply {
                                proxiedUids[uid] = true
                            }
                        }
                    }
                }
                saveSelection()
                apps = sorted(apps)
                refilter()
            } catch (e: Exception) {
                Logs.e(e)
            }
        }
    }

    private fun getAutoProxyApps(content: String): List<String> {
        var list = listOf<String>()
        try {
            val proxyApps = if (TextUtils.isEmpty(content)) {
                NGUtil.readTextFromAssets(app, "proxy_packagename.txt")
            } else {
                content
            }
            if (!TextUtils.isEmpty(proxyApps)) {
                list = proxyApps.split("\n")
            }
        } catch (_: Exception) {
        }
        return list
    }

    override fun supportNavigateUpTo(upIntent: Intent) =
        super.supportNavigateUpTo(upIntent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))

    override fun onKeyUp(keyCode: Int, event: KeyEvent?) = if (keyCode == KeyEvent.KEYCODE_MENU) {
        if (binding.toolbar.isOverflowMenuShowing) binding.toolbar.hideOverflowMenu() else binding.toolbar.showOverflowMenu()
    } else super.onKeyUp(keyCode, event)

    override fun onDestroy() {
        instance = null
        loader?.cancel()
        super.onDestroy()
    }
}
