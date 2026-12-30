package io.nekohasekai.sagernet.ui

import android.annotation.SuppressLint
import android.app.Activity
import androidx.recyclerview.widget.ConcatAdapter
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.ui.route.RouteFlowView
import io.nekohasekai.sagernet.ui.route.FlowExit
import io.nekohasekai.sagernet.utils.Theme
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import io.nekohasekai.sagernet.ui.route.RouteChoice
import io.nekohasekai.sagernet.ui.route.routeChoices
import io.nekohasekai.sagernet.ui.route.RouteAppearance
import io.nekohasekai.sagernet.ui.route.roundedRouteSurface
import io.nekohasekai.sagernet.ktx.getColorAttr
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.SearchView
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.database.RouteManager
import io.nekohasekai.sagernet.database.RouteRepo
import io.nekohasekai.sagernet.databinding.LayoutProgressListBinding
import io.nekohasekai.sagernet.databinding.LayoutRouteProfileItemBinding
import io.nekohasekai.sagernet.group.RemoteRouteUpdater
import io.nekohasekai.sagernet.ktx.FixedLinearLayoutManager
import io.nekohasekai.sagernet.ktx.confirmAction
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnLifecycleDispatcher
import io.nekohasekai.sagernet.ktx.showAllowingStateLoss
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.ktx.snackbar
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RouteShare
import io.nekohasekai.sagernet.route.RuleType
import io.nekohasekai.sagernet.ui.route.RouteImports
import io.nekohasekai.sagernet.ui.route.RouteJson
import io.nekohasekai.sagernet.ui.route.RouteProfileActivity
import io.nekohasekai.sagernet.ui.route.RouteQuickSwitch
import io.nekohasekai.sagernet.ui.route.RouteTesterActivity
import io.nekohasekai.sagernet.ui.route.RouteTexts
import io.nekohasekai.sagernet.ui.route.RuleSetLabels
import io.nekohasekai.sagernet.ui.settings.RoutingSettingsFragment
import io.nekohasekai.sagernet.ui.settings.WarpSettingsFragment
import io.nekohasekai.sagernet.widget.QRCodeDialog
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The route profiles (the desktop Routes dialog): tap to make one current, per-profile edit / clone / share /
 * update / delete, and the toolbar's new, import, download, update and repository actions.
 */
class RouteFragment : ToolbarFragment(R.layout.layout_route), Toolbar.OnMenuItemClickListener {

    private val flowPrefs get() = requireContext().getSharedPreferences("route_ui", android.content.Context.MODE_PRIVATE)
    private lateinit var list: RecyclerView
    private var updateRuleSetsTile: View? = null
    private var searchView: SearchView? = null
    private val adapter = ProfileAdapter()
    private val onRoutesChanged: () -> Unit = { reload() }
    private var progressDialog: AlertDialog? = null
    private var remoteUpdateJob: Job? = null
    private var ruleSetUpdateBusy = false

    /** Remote profiles whose update is running. */
    private val updating = HashSet<Long>()

    private val editor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val id = result.data?.getLongExtra(RouteProfileActivity.EXTRA_SAVED_ID, 0L) ?: 0L
        // D15: editing the profile in effect prompts a reload like other config-affecting settings.
        if (id != 0L && id == RouteManager.activeRouteId()) needReload()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        postponeEnterTransition(450, java.util.concurrent.TimeUnit.MILLISECONDS)
        toolbar?.setTitle(R.string.menu_route)
        toolbar?.inflateMenu(R.menu.route_menu)
        toolbar?.menu?.findItem(R.id.route_more)?.let { more ->
            more.actionView?.setHapticClickListener { anchor ->
                more.subMenu?.let { actions -> anchor.profileOverflow(actions) { handleAction(it.itemId) } }
            }
        }
        toolbar?.setOnMenuItemClickListener(this)
        toolbar?.menu?.findItem(R.id.route_motion)?.isChecked = flowPrefs.getBoolean("animate",true)
        searchView = (toolbar?.menu?.findItem(R.id.action_route_search)?.actionView as? SearchView)?.apply {
            maxWidth = Int.MAX_VALUE
            queryHint = getString(R.string.route_flow_search)
            setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(query: String?): Boolean {
                    clearFocus()
                    return true
                }
                override fun onQueryTextChange(newText: String?): Boolean {
                    adapter.filter(newText.orEmpty())
                    return true
                }
            })
            setOnQueryTextFocusChangeListener { _, hasFocus ->
                if (!hasFocus && query.isNullOrEmpty()) {
                    isIconified = true
                }
            }
        }
        toolbar?.stylePillActions()
        list = view.findViewById(R.id.route_list)
        list.setPaddingRelative(list.paddingStart, list.paddingTop, list.paddingEnd, dp2px(88))
        list.applyListInsets()
        list.layoutManager = FixedLinearLayoutManager(list)
        list.itemAnimator = null
        val concatConfig = ConcatAdapter.Config.Builder()
            .setStableIdMode(ConcatAdapter.Config.StableIdMode.ISOLATED_STABLE_IDS)
            .build()
        list.adapter = ConcatAdapter(concatConfig, dashboard, adapter)
        onServiceStateChanged()
        RouteManager.addListener(onRoutesChanged)
        reload()
    }

    override fun onDestroyView() {
        RouteManager.removeListener(onRoutesChanged)
        list.adapter = null
        updateRuleSetsTile = null
        searchView = null
        progressDialog?.dismiss()
        progressDialog = null
        super.onDestroyView()
    }

    /** "Update rule-sets" works both while running (through the core) and while stopped (direct prefetch). */
    fun onServiceStateChanged() {
        val enabled = !ruleSetUpdateBusy
        toolbar?.menu?.findItem(R.id.action_route_update_rule_sets)?.isEnabled = enabled
        updateRuleSetsTile?.apply {
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.42f
        }
    }

    private val dashboard = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        init {
            setHasStableIds(true)
        }

        override fun getItemId(position: Int): Long = 1L

        override fun getItemCount() = 1
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val root = layoutInflater.inflate(R.layout.layout_route_dashboard, parent, false)
            bindTopActionBar(root, requireContext().packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))
            return object : RecyclerView.ViewHolder(root) {}
        }
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val root = holder.itemView
            updateRuleSetsTile = root.findViewById<View>(R.id.tile_route_update_rule_sets)?.let {
                it.findViewById(R.id.tile_hit) ?: it
            }
            onServiceStateChanged()
            val selected = adapter.profiles.find { it.id == adapter.currentId }
            val flow = root.findViewById<RouteFlowView>(R.id.route_flow)
            flow.isVisible = selected != null
            flow.setMotion(flowPrefs.getBoolean("animate",true))
            root.findViewById<TextView>(R.id.route_profile_count).apply {
                text = adapter.itemCount.toString()
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp2px(16).toFloat()
                    setColor(ColorUtils.setAlphaComponent(FlowExit.PROXY.color(context), 36))
                }
            }
            if (selected == null) return
            flow.bind(selected,
                test = { startActivity(Intent(requireContext(), RouteTesterActivity::class.java)
                    .putExtra(RouteTesterActivity.EXTRA_ROUTE_ID, selected.id)) },
                edit = { edit(selected.id, it) },
                show = { exit, items ->
                    val context = requireContext()
                    val choices = items.map { (index, rule) ->
                        val name = rule.name.ifBlank { RouteTexts.actionLabel(context, rule) }
                        RouteChoice("${index + 1}. $name", RouteTexts.ruleConditions(context,rule),
                            if (rule.effectiveAction() == "hijack-dns") R.drawable.ic_action_dns else exit.icon,
                            RouteTexts.actionColor(context, rule)) { edit(selected.id, "rules", index) }
                    }
                    val heading = items.singleOrNull()?.takeIf { exit == FlowExit.OTHER }
                        ?.let { RouteTexts.actionLabel(context, it.value) } ?: exit.title(context)
                    context.routeChoices(heading, choices, R.string.route_flow_none,
                        searchable = choices.size > 5, allRules = { edit(selected.id, "rules") })
                },
            )
        }
    }

    private fun profileSummary(profile: RouteProfile): String {
        val exit = FlowExit.outbound(profile.default_outbound_id)
        return if (profile.is_raw) getString(R.string.route_raw_summary) else listOf(
            getString(if (profile.is_remote) R.string.route_flow_remote else R.string.route_flow_local),
            resources.getQuantityString(R.plurals.route_item_rules, profile.rules.size, profile.rules.size),
            if (exit == FlowExit.OTHER) RouteTexts.outboundName(requireContext(), profile.default_outbound_id, emptyMap()) else exit.title(requireContext()),
        ).joinToString(" \u00B7 ")
    }

    private fun bindTopActionBar(view: View, hasCamera: Boolean) {
        val ctx = requireContext()
        val isNight = Theme.usingNightMode(ctx)
        val colors = intArrayOf(
            0xff5be6c6.toInt(), 0xffffb454.toInt(), 0xff77d6ff.toInt(), 0xff99bdff.toInt(), 0xffd0aeff.toInt(),
            0xffffbd83.toInt(), 0xff8ce99a.toInt(), 0xfff4a6c3.toInt(), 0xffaab6ff.toInt(), 0xff99e4d8.toInt(),
        )
        view.findViewById<MaterialCardView>(R.id.route_actions_card).apply {
            setCardBackgroundColor(Theme.resolveCardBackground(ctx))
            strokeColor = ColorUtils.setAlphaComponent(FlowExit.PROXY.color(ctx), 50)
        }
        val scanTile = view.findViewById<View>(R.id.tile_route_scan)
        scanTile?.isVisible = hasCamera
        updateRuleSetsTile = view.findViewById<View>(R.id.tile_route_update_rule_sets)?.let {
            it.findViewById(R.id.tile_hit) ?: it
        }

        data class TileSpec(val tileId: Int, val iconRes: Int, val titleRes: Int, val actionId: Int)
        val specs = listOf(
            TileSpec(R.id.tile_route_new, R.drawable.ic_route_tile_new, R.string.route_tile_new, R.id.action_route_new),
            TileSpec(R.id.tile_route_warp, R.drawable.ic_route_tile_warp, R.string.route_tile_warp, R.id.action_route_warp),
            TileSpec(R.id.tile_route_tester, R.drawable.ic_route_tile_tester, R.string.route_tile_tester, R.id.action_route_tester),
            TileSpec(R.id.tile_route_import, R.drawable.ic_route_tile_import, R.string.route_tile_import, R.id.action_route_import),
            TileSpec(R.id.tile_route_scan, R.drawable.ic_route_tile_scan, R.string.route_tile_scan, R.id.action_route_scan),
            TileSpec(R.id.tile_route_download, R.drawable.ic_route_tile_download, R.string.route_tile_download, R.id.action_route_download),
            TileSpec(R.id.tile_route_update_all, R.drawable.ic_route_tile_update_all, R.string.route_tile_update_all, R.id.action_route_update_all),
            TileSpec(R.id.tile_route_update_rule_sets, R.drawable.ic_route_tile_update_rule_sets, R.string.route_tile_update_rule_sets, R.id.action_route_update_rule_sets),
            TileSpec(R.id.tile_route_refresh_repo, R.drawable.ic_route_tile_refresh_repo, R.string.route_tile_refresh_repo, R.id.action_route_refresh_repo),
            TileSpec(R.id.tile_routing_settings, R.drawable.ic_route_tile_settings, R.string.route_tile_settings, R.id.action_routing_settings),
        )
        for ((index, spec) in specs.withIndex()) {
            val badgeIconColor = if (isNight) colors[index] else ColorUtils.blendARGB(colors[index], android.graphics.Color.BLACK, .54f)
            val badgeContainer = ColorUtils.setAlphaComponent(badgeIconColor, if (isNight) 32 else 22)
            val tile = view.findViewById<View>(spec.tileId) ?: continue
            val hitTarget = tile.findViewById<View>(R.id.tile_hit) ?: tile
            if (hitTarget is MaterialCardView) {
                hitTarget.setCardBackgroundColor(badgeContainer)
                hitTarget.strokeWidth = 0
            }
            val iconView = tile.findViewById<ImageView>(R.id.tile_icon)
            val labelView = tile.findViewById<TextView>(R.id.tile_label)
            labelView.setText(spec.titleRes)
            iconView.setImageResource(spec.iconRes)
            iconView.setColorFilter(badgeIconColor)
            hitTarget.setHapticClickListener { handleAction(spec.actionId) }
        }
    }

    private fun reload() {
        runOnLifecycleDispatcher {
            val currentId = RouteManager.current().id
            val profiles = RouteManager.all()
            // dialog_manage_routes.cpp: a profile counts as the subscription's while its group still imports it.
            val owners = GroupRepo.all().filter { it.importSubRoute }.associate { it.id to it.displayName() }
            onMainDispatcher {
                if (view != null) {
                    adapter.submit(profiles, currentId, owners)
                    startPostponedEnterTransition()
                }
            }
        }
    }

    override fun onMenuItemClick(item: MenuItem): Boolean = handleAction(item.itemId)

    private fun handleAction(itemId: Int): Boolean {
        when (itemId) {
            R.id.route_duplicate -> adapter.profiles.find { it.id == adapter.currentId && !it.is_raw }?.let { clone(it.id) }
            R.id.route_paste -> pasteDialog()
            R.id.route_motion -> {
                val enabled = !flowPrefs.getBoolean("animate",true)
                flowPrefs.edit().putBoolean("animate",enabled).apply()
                toolbar?.menu?.findItem(R.id.route_motion)?.isChecked = enabled
                view?.findViewById<RouteFlowView>(R.id.route_flow)?.setMotion(enabled)
            }
            R.id.action_route_new -> createProfileDialog()
            R.id.action_route_warp -> (activity as? MainActivity)?.openSettingsScreen(
                WarpSettingsFragment::class.java.name,
                getString(R.string.cag_warp),
                returnNavId = R.id.nav_route,
            )
            R.id.action_route_import -> importFromClipboard()
            // The scanner hands route links to MainActivity, which prompts and comes back here.
            R.id.action_route_scan -> startActivity(Intent(requireContext(), ScannerActivity::class.java))
            R.id.action_route_download -> downloadProfiles()
            R.id.action_route_update_all -> updateAll()
            R.id.action_route_update_rule_sets -> updateRuleSets()
            R.id.action_route_tester -> startActivity(Intent(requireContext(), RouteTesterActivity::class.java))
            R.id.action_route_inspector -> showRouteInspectorDialog()
            R.id.action_route_refresh_repo -> refreshRepository()
            R.id.action_routing_settings -> (activity as? MainActivity)?.openSettingsScreen(
                RoutingSettingsFragment::class.java.name,
                getString(R.string.route_tile_settings),
                returnNavId = R.id.nav_route,
            )

            else -> return false
        }
        return true
    }

    private fun showRouteInspectorDialog() {
        val ctx = context ?: return
        if (!DataStore.serviceState.connected) {
            message(R.string.route_inspector_title, getString(R.string.route_inspector_vpn_off))
            return
        }
        val currentProfile = io.nekohasekai.sagernet.database.ProfileManager.getProfile(DataStore.currentProfile)
        if (currentProfile?.type == "byedpi") {
            message(R.string.route_inspector_title, getString(R.string.route_inspector_byedpi_unsupported))
            return
        }
        val dashboardOn = DataStore.coreBoxApiPort > 0
        val effectivePort = if (dashboardOn) DataStore.coreBoxApiPort else DataStore.coreBoxClashApi
        val effectiveSecret = (if (dashboardOn) DataStore.coreBoxApiSecret else DataStore.coreBoxClashApiSecret).trim()
        if (effectivePort <= 0) {
            MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.route_inspector_title)
                .setMessage(R.string.route_inspector_api_off)
                .setPositiveButton(R.string.route_inspector_enable_api) { _, _ ->
                    val defaultPort = kotlin.math.abs(DataStore.coreBoxApiPort).takeIf { it in 1..65535 } ?: 9091
                    DataStore.coreBoxApiPort = defaultPort
                    SagerNet.reloadService()
                    (activity as? MainActivity)?.snackbar(R.string.route_inspector_api_enabled)?.show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .showExpressive()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                io.nekohasekai.sagernet.bg.SingBoxApiClient.fetchSnapshot(effectivePort, effectiveSecret)
            }
            if (!isAdded) return@launch
            val currentCtx = context ?: return@launch
            if (snapshot == null) {
                MaterialAlertDialogBuilder(currentCtx)
                    .setTitle(R.string.route_inspector_title)
                    .setMessage(R.string.route_inspector_reload_needed)
                    .setPositiveButton(R.string.route_inspector_reload_vpn) { _, _ ->
                        SagerNet.reloadService()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .showExpressive()
                return@launch
            }
            val entries = snapshot.map { c ->
                io.nekohasekai.sagernet.route.RouteInspector.ConnectionEntry(
                    id = c.id,
                    host = c.domain.ifEmpty { c.destination },
                    destinationIp = c.destination,
                    port = io.nekohasekai.sagernet.bg.SingBoxApiClient.extractPort(c.destination).toIntOrNull() ?: 0,
                    network = c.network,
                    protocol = c.protocol,
                    outbound = c.outbound.ifEmpty { c.chainList.firstOrNull().orEmpty() }.ifEmpty { "default" },
                    matchedRule = c.rule.ifEmpty { "default" },
                    processOrApp = c.primaryPackage,
                    uploadBytes = c.uplinkTotal,
                    downloadBytes = c.downlinkTotal,
                    startedAtMs = c.createdAtMs,
                    active = c.closedAtMs == 0L,
                )
            }
            val stats = io.nekohasekai.sagernet.route.RouteInspector.aggregateByRule(entries)
            val text = if (stats.isEmpty()) {
                getString(R.string.route_inspector_empty)
            } else {
                val header = getString(R.string.route_inspector_header, entries.size, stats.size)
                val lines = stats.take(25).joinToString("\n") { s ->
                    val down = android.text.format.Formatter.formatShortFileSize(currentCtx, s.totalDownloadBytes)
                    val up = android.text.format.Formatter.formatShortFileSize(currentCtx, s.totalUploadBytes)
                    "• ${s.ruleName} → ${s.outbound}  (${s.hitCount} · ↓$down ↑$up)"
                }
                "$header\n\n$lines"
            }
            MaterialAlertDialogBuilder(currentCtx)
                .setTitle(R.string.route_inspector_title)
                .setMessage(text)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.route_inspector_refresh) { _, _ -> showRouteInspectorDialog() }
                .setNegativeButton(R.string.action_copy) { _, _ ->
                    SagerNet.trySetPrimaryClip(text)
                    (activity as? MainActivity)?.snackbar(R.string.action_export_msg)?.show()
                }
                .showExpressive()
        }
    }

    private fun message(title: Int, text: String) {
        val context = context ?: return
        if (title == R.string.route_update_complete_title) {
            MaterialAlertDialogBuilder(context)
                .setIcon(R.drawable.ic_baseline_check_circle_24)
                .setTitle(title).setMessage(text)
                .setPositiveButton(android.R.string.ok, null).show()
        } else RouteImports.showMessage(context, title, text)
    }

    private val openJson = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val resolver = requireContext().contentResolver
        viewLifecycleOwner.lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    resolver.openInputStream(uri)?.use { stream ->
                        val data = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = stream.read(buffer)
                            if (n < 0) break
                            if (data.size() + n > 1024 * 1024) return@use null
                            data.write(buffer, 0, n)
                        }
                        data.toByteArray().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF").trim()
                    }
                } catch (_: java.io.IOException) { null }
                  catch (_: SecurityException) { null }
            }
            if (text.isNullOrBlank()) message(R.string.route_import_invalid_title, getString(R.string.route_ui_file_error))
            else pasteDialog(text)
        }
    }

    private fun createProfileDialog() {
        val ctx = requireContext()
        ctx.routeChoices(getString(R.string.route_ui_create), listOf(
            RouteChoice(getString(R.string.preset_title), getString(R.string.preset_start),
                R.drawable.ic_baseline_grid_view_24, FlowExit.PROXY.color(ctx)) { edit(0L, "presets") },
            RouteChoice(getString(R.string.route_new_structured), getString(R.string.route_ui_local_help),
                R.drawable.ic_baseline_alt_route_24, FlowExit.PROXY.color(ctx)) { newProfile(false) },
            RouteChoice(getString(R.string.route_new_remote), getString(R.string.route_ui_remote_help),
                R.drawable.ic_file_cloud_queue, FlowExit.DIRECT.color(ctx)) { newProfile(true) },
            RouteChoice(getString(R.string.route_ui_json), getString(R.string.route_ui_json_help),
                R.drawable.ic_baseline_code_24, FlowExit.OTHER.color(ctx)) {
                openJson.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
            }
        ), R.string.route_flow_nothing)
    }

    private fun newProfile(remote: Boolean) {
        editor.launch(Intent(requireContext(), RouteProfileActivity::class.java).putExtra(RouteProfileActivity.EXTRA_REMOTE, remote))
    }

    private fun edit(id: Long, section: String = "", index: Int = -1) {
        editor.launch(Intent(requireContext(), RouteProfileActivity::class.java).putExtra(RouteProfileActivity.EXTRA_PROFILE_ID, id)
            .putExtra(RouteProfileActivity.EXTRA_SECTION, section)
            .putExtra(RouteProfileActivity.EXTRA_RULE_INDEX, index))
    }

    private fun select(profile: RouteProfile, row: View) {
        if (profile.is_raw) {
            snackbar(R.string.route_raw_not_usable).show()
            return
        }
        if (profile.id == adapter.currentId) return
        HapticHelper.perform(row.context, row, HapticHelper.HapticKind.SELECTION)
        adapter.setCurrent(profile.id)
        viewLifecycleOwner.lifecycleScope.launch {
            val kept = RouteQuickSwitch.switchTo(profile.id)
            snackbar(RouteQuickSwitch.switchedMessage(this@RouteFragment, profile.name, kept)).show()
        }
    }

    private fun clone(id: Long) = runOnLifecycleDispatcher {
        val profile = RouteManager.get(id) ?: return@runOnLifecycleDispatcher
        val copy = profile.copy().apply {
            this.id = 0L
            name = profile.name + " clone"
            // an update replaces a remote profile's rules, so the clone is the local copy that keeps edits
            is_remote = false
            remote_url = ""
            auto_update = false
            remote_last_update = 0L
            // the subscription keeps updating only the original
            source_gid = -1L
        }
        RouteManager.save(copy)
        onMainDispatcher {
            if (isAdded) snackbar(getString(R.string.route_cloned, copy.name)).show()
        }
    }

    /**
     * ToShareLink; rules whose server is gone are left out, and rules on apps, network type or metered network are
     * Android-only (the desktop skips or never matches them), so both are pointed out.
     */
    private fun share(id: Long, qr: Boolean) = runOnLifecycleDispatcher {
        val profile = RouteManager.get(id) ?: return@runOnLifecycleDispatcher
        val names = HashMap<Long, String?>()
        val nameOf: (Long) -> String? = { server -> names.getOrPut(server) { RouteManager.profileName(server) } }
        val link = RouteShare.toShareLink(profile, nameOf)
        val shared = profile.rules.filter { rule ->
            val type = RuleType.ofId(rule.type)
            type != RuleType.ENDPOINT_PREFERRED_BY && !(type != RuleType.CUSTOM && rule.isEmpty())
        }
        val dropped = shared.count { it.toRuleJson(true, null, nameOf).isEmpty() }
        val androidOnly = shared.any { rule ->
            val androidCondition = rule.matchesByApp() || rule.network_type.any { it.isNotBlank() } || rule.network_is_expensive
            androidCondition && rule.toRuleJson(true, null, nameOf).isNotEmpty()
        }
        onMainDispatcher {
            if (!isAdded) return@onMainDispatcher
            val warnings = ArrayList<String>()
            if (dropped > 0) warnings.add(resources.getQuantityString(R.plurals.route_export_dropped, dropped, dropped))
            if (androidOnly) warnings.add(getString(R.string.route_export_package_note))
            if (qr) {
                QRCodeDialog(link, profile.name).showAllowingStateLoss(parentFragmentManager)
                if (warnings.isNotEmpty()) snackbar(warnings.joinToString("\n")).show()
                return@onMainDispatcher
            }
            if (!SagerNet.trySetPrimaryClip(link)) {
                snackbar(R.string.action_export_err).show()
            } else if (warnings.isEmpty()) {
                snackbar(R.string.route_link_copied).show()
            } else {
                message(R.string.route_export_warnings_title, getString(R.string.route_link_copied) + "\n\n" + warnings.joinToString("\n\n"))
            }
        }
    }

    private fun delete(profile: RouteProfile) {
        if (adapter.itemCount <= 1) {
            lastProfileError()
            return
        }
        fun doDelete() = runOnLifecycleDispatcher {
            val wasActive = RouteManager.activeRouteId() == profile.id
            val deleted = RouteManager.delete(profile.id)
            if (deleted) RouteAppearance.clear(SagerNet.application, profile.id)
            onMainDispatcher {
                if (!isAdded) return@onMainDispatcher
                if (!deleted) lastProfileError() else if (wasActive) needReload()
            }
        }
        if (DataStore.skipDeleteConfirmation) {
            doDelete()
            return
        }
        val owner = adapter.ownerOf(profile)
        val message = if (owner == null) profile.name else profile.name + "\n\n" + getString(R.string.route_from_subscription_info, owner)
        requireContext().confirmAction(getString(R.string.confirm_remove_route_profile), message, R.string.delete) {
            doDelete()
        }
    }

    private fun lastProfileError() = message(R.string.route_profile_invalid_title, getString(R.string.route_delete_last))

    // ------------------------------------------------------------------------------------------------ import

    /** The desktop Routes dialog's Import: the clipboard first, then a paste dialog (dialog_manage_routes.cpp:687-737). */
    private fun importFromClipboard() {
        val activity = requireActivity() as AppCompatActivity
        val clip = SagerNet.getClipboardText().trim()
        if (RouteImports.isRemoteRouteLink(clip)) {
            RouteImports.remoteEntries(activity, clip)?.let { RouteImports.promptRemote(activity, it) }
            return
        }
        if (clip.isEmpty()) {
            pasteDialog()
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val imported = RouteImports.parse(clip)
            val profile = imported.profile
            if (profile == null) {
                pasteDialog()
                return@launch
            }
            val what = if (imported.legacyArray) {
                getString(R.string.route_import_clipboard_rules)
            } else {
                getString(R.string.route_import_clipboard_profile, RouteImports.nameOf(activity, profile))
            }
            val prompt = RouteImports.withDnsNote(activity, what, profile)
            MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.route_import_clipboard_title)
                .setMessage(RouteImports.withNotes(activity, prompt, imported.warnings))
                .setPositiveButton(R.string.yes) { _, _ -> applyImported(profile, imported.legacyArray) }
                .setNegativeButton(R.string.no) { _, _ -> pasteDialog() }
                .showExpressive()
        }
    }

    private fun pasteDialog(initial: String = "") {
        val activity = activity as? AppCompatActivity ?: return
        val layout = TextInputLayout(activity).apply { hint = getString(R.string.route_flow_input) }
        val input = TextInputEditText(layout.context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSaveEnabled = false
            setText(initial)
            minLines = 3
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
        }
        layout.addView(input)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(activity).apply {
                setText(if (initial.isEmpty()) R.string.route_import_paste_hint else R.string.route_ui_json_help)
                textSize = 14f
                setTextColor(activity.getColorAttr(android.R.attr.textColorSecondary))
                setPadding(dp2px(4),0,dp2px(4),dp2px(12))
            })
            setPadding(dp2px(20), dp2px(12), dp2px(20), 0)
            addView(layout, -1, -2)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.route_import_paste_title)
            .setView(android.widget.ScrollView(activity).apply { addView(container) })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = input.text?.toString()?.trim().orEmpty()
            if (RouteImports.isRemoteRouteLink(text)) {
                val entries = RouteImports.remoteEntries(activity, text) ?: return@setOnClickListener
                dialog.dismiss()
                RouteImports.promptRemote(activity, entries)
                return@setOnClickListener
            }
            val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            confirm.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                val imported = try {
                    RouteImports.parse(text)
                } finally {
                    confirm.isEnabled = true
                }
                if (!dialog.isShowing) return@launch
                val profile = imported.profile
                if (profile == null) {
                    RouteImports.showMessage(activity, R.string.route_import_invalid_title, getString(R.string.route_import_invalid, imported.fatal))
                    return@launch
                }
                val prompt = RouteImports.withDnsNote(activity,
                    getString(R.string.route_import_prompt, RouteImports.nameOf(activity, profile)), profile)
                MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.route_import_title)
                    .setMessage(RouteImports.withNotes(activity, prompt, imported.warnings))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.route_import) { _, _ ->
                        dialog.dismiss()
                        applyImported(profile, imported.legacyArray)
                    }.show()
            }
        }
    }

    /** A legacy rule array has no name or default outbound, so it opens in the editor as a new profile. */
    private fun applyImported(profile: RouteProfile, legacyArray: Boolean) {
        val context = context ?: return
        if (legacyArray) {
            editor.launch(Intent(context, RouteProfileActivity::class.java).putExtra(
                RouteProfileActivity.EXTRA_PROFILE_JSON, RouteJson.profileToJson(profile)
            ))
            return
        }
        profile.name = RouteImports.nameOf(context, profile)
        runOnLifecycleDispatcher {
            RouteManager.save(profile)
            onMainDispatcher {
                if (isAdded) snackbar(getString(R.string.route_imported, profile.name)).show()
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ remote

    private fun downloadProfiles() {
        viewLifecycleOwner.lifecycleScope.launch {
            val bundles = withContext(Dispatchers.IO) { RouteRepo.bundles() }
            val activity = activity as? AppCompatActivity ?: return@launch
            if (bundles.isEmpty()) {
                message(R.string.route_download_profiles, getString(R.string.route_download_empty))
                return@launch
            }
            val choices = bundles.map { bundle ->
                RouteChoice(bundle.country, getString(R.string.route_ui_bundle, bundle.entries.size),
                    R.drawable.baseline_public_24, FlowExit.PROXY.color(activity)) {
                    RouteImports.promptRemote(activity, bundle.entries)
                }
            }
            activity.routeChoices(getString(R.string.route_download_profiles), choices, R.string.route_download_empty)
        }
    }

    private fun updateAll() {
        viewLifecycleOwner.lifecycleScope.launch {
            val remotes = withContext(Dispatchers.IO) {
                RouteManager.all().filter { it.is_remote && it.remote_url.isNotBlank() }.map { it.id }
            }
            if (remotes.isEmpty()) {
                message(R.string.route_update_none_title, getString(R.string.route_update_none))
            } else {
                runRemoteUpdates(remotes)
            }
        }
    }

    /**
     * updateRemoteProfiles (dialog_manage_routes.cpp:825-872): one profile at a time with "Updating (i / n)",
     * cancellable between profiles, then the desktop's result texts. Every listed profile is fetched, auto update or not.
     */
    private fun runRemoteUpdates(ids: List<Long>) {
        if (remoteUpdateJob?.isActive == true) return
        val binding = LayoutProgressListBinding.inflate(layoutInflater)
        binding.progressCircular.isGone = true
        binding.progressLinear.isVisible = true
        binding.progressLinear.max = ids.size
        val cancelled = AtomicBoolean(false)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.route_update_title)
            .setView(binding.root)
            .setNegativeButton(android.R.string.cancel, null)
            .setCancelable(false)
            .show()
        progressDialog = dialog
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            cancelled.set(true)
            it.isEnabled = false
            binding.progress.setText(R.string.route_update_cancelling)
        }
        val total = ids.size
        remoteUpdateJob = viewLifecycleOwner.lifecycleScope.launch {
            var updated = 0
            val updatedNames = ArrayList<String>()
            val failures = ArrayList<String>()
            var currentChanged = false
            for ((i, id) in ids.withIndex()) {
                if (cancelled.get()) break
                binding.progress.text = if (total <= 1) getString(R.string.route_updating) else getString(R.string.route_updating_n, i + 1, total)
                binding.progressLinear.setProgressCompat(i, true)
                updating.add(id)
                adapter.notifyProfileChanged(id)
                val result = withContext(Dispatchers.IO) {
                    val profile = RouteManager.get(id) ?: return@withContext null
                    profile.name to RemoteRouteUpdater.update(profile)
                }
                updating.remove(id)
                adapter.notifyProfileChanged(id)
                if (result == null) continue
                val error = result.second
                if (error == null) {
                    updated++
                    updatedNames.add(result.first)
                    if (id == RouteManager.activeRouteId()) currentChanged = true
                } else {
                    failures.add(result.first + ": " + error)
                }
            }
            dialog.dismiss()
            progressDialog = null
            when {
                cancelled.get() -> message(
                    R.string.route_update_cancelled_title, getString(R.string.route_update_cancelled, updated, total, failures.size)
                )

                failures.isEmpty() -> {
                    val base = resources.getQuantityString(R.plurals.route_update_complete, updated, updated)
                    val body = if (updatedNames.isEmpty()) base else base + "\n\n" + updatedNames.joinToString("\n") { "• $it" }
                    message(R.string.route_update_complete_title, body)
                }

                else -> message(
                    R.string.route_update_errors_title,
                    getString(R.string.route_update_errors, updated, failures.size, failures.joinToString("\n"))
                )
            }
            if (currentChanged) needReload()
        }
    }

    /** Updates rule-sets via the running core when VPN is on, or pre-fetches them directly to cache when VPN is off. */
    private fun updateRuleSets() {
        if (ruleSetUpdateBusy) return
        val service = (activity as? MainActivity)?.connection?.service
        val running = DataStore.serviceState.started && service != null
        ruleSetUpdateBusy = true
        onServiceStateChanged()
        val binding = LayoutProgressListBinding.inflate(layoutInflater)
        binding.progress.setText(R.string.route_rule_sets_running)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.route_rule_sets_title)
            .setView(binding.root)
            .setCancelable(false)
            .show()
        progressDialog = dialog
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (running) {
                    val (updated, error, activeName, activeSets) = withContext(Dispatchers.IO) {
                        val active = RouteManager.get(RouteManager.activeRouteId())
                        val name = active?.name?.ifBlank { "Default" } ?: "Default"
                        val sets = active?.rules.orEmpty()
                            .filterNot { it.disabled }
                            .flatMap { it.rule_set }
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .distinct()
                            .map { RuleSetLabels.shortName(it) }
                        try {
                            val result = JSONObject(service!!.updateRuleSets())
                            RuleSetRefreshOutcome(result.optInt("updated"), result.optString("error"), name, sets)
                        } catch (e: Exception) {
                            RuleSetRefreshOutcome(0, e.readableMessage, name, sets)
                        }
                    }
                    dialog.dismiss()
                    val summary = when {
                        updated == 0 && error.isEmpty() && activeSets.isEmpty() ->
                            getString(R.string.route_rule_sets_none_in_profile, activeName)
                        updated == 0 && error.isEmpty() ->
                            getString(R.string.route_rule_sets_up_to_date, activeName) + "\n\n" + activeSets.joinToString("\n") { "• $it" }
                        activeSets.isNotEmpty() ->
                            resources.getQuantityString(R.plurals.route_rule_sets_refreshed, updated, updated) +
                                "\n\n" + activeSets.joinToString("\n") { "• $it" }
                        else -> resources.getQuantityString(R.plurals.route_rule_sets_refreshed, updated, updated)
                    }
                    message(R.string.route_rule_sets_title, if (error.isEmpty()) summary else summary + "\n\n" + error)
                } else {
                    val (activeName, hadTargets, prefetch) = withContext(Dispatchers.IO) {
                        val active = RouteManager.get(RouteManager.activeRouteId())
                        val name = active?.name?.ifBlank { "Default" } ?: "Default"
                        if (active == null) {
                            Triple(name, false, io.nekohasekai.sagernet.bg.proto.RuleSetPrefetcher.Result(emptyList(), emptyList()))
                        } else {
                            val catalog = RouteManager.catalog()
                            val targets = io.nekohasekai.sagernet.bg.proto.RuleSetPrefetcher.resolveTargets(active, catalog)
                            val res = io.nekohasekai.sagernet.bg.proto.RuleSetPrefetcher.prefetchProfile(
                                active, catalog, DataStore.rulesetMirror
                            ) { idx, total, label ->
                                activity?.runOnUiThread {
                                    binding.progress.text = "$idx / $total · $label"
                                }
                            }
                            Triple(name, targets.isNotEmpty(), res)
                        }
                    }
                    dialog.dismiss()
                    val body = when {
                        !hadTargets -> getString(R.string.route_rule_sets_none_in_profile, activeName)
                        prefetch.failed.isEmpty() -> {
                            val list = prefetch.downloaded.joinToString("\n") { item ->
                                val kb = (item.bytes + 1023) / 1024
                                "• ${item.label} (${kb} KB)"
                            }
                            getString(R.string.route_rule_sets_prefetched_ok, prefetch.downloaded.size, activeName) + "\n\n" + list
                        }
                        else -> {
                            val parts = ArrayList<String>()
                            if (prefetch.downloaded.isNotEmpty()) {
                                parts.add(
                                    getString(R.string.route_rule_sets_prefetched_ok, prefetch.downloaded.size, activeName) + "\n" +
                                        prefetch.downloaded.joinToString("\n") { "• ${it.label} (${(it.bytes + 1023) / 1024} KB)" }
                                )
                            }
                            parts.add(
                                getString(R.string.route_rule_sets_prefetched_failed) + "\n" +
                                    prefetch.failed.joinToString("\n") { "• ${it.label}: ${it.error}" }
                            )
                            parts.joinToString("\n\n")
                        }
                    }
                    message(R.string.route_rule_sets_title, body)
                }
            } finally {
                ruleSetUpdateBusy = false
                if (progressDialog === dialog) progressDialog = null
                if (isAdded) onServiceStateChanged()
            }
        }
    }

    private data class RuleSetRefreshOutcome(
        val updated: Int,
        val error: String,
        val activeName: String,
        val activeSets: List<String>,
    )

    private fun refreshRepository() {
        val binding = LayoutProgressListBinding.inflate(layoutInflater)
        binding.progressCircular.isGone = true
        binding.nowTesting.isGone = true
        binding.progressLinear.isIndeterminate = true
        binding.progressLinear.isVisible = true
        binding.progress.setPadding(0, dp2px(14), 0, 0)
        binding.progress.setText(R.string.route_repo_running)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setIcon(R.drawable.ic_file_cloud_queue)
            .setTitle(R.string.route_ui_refresh)
            .setView(binding.root)
            .setCancelable(false)
            .show()
        progressDialog = dialog
        viewLifecycleOwner.lifecycleScope.launch {
            val (error, ruleSets, bundles) = withContext(Dispatchers.IO) {
                val error = RouteRepo.refresh()
                Triple(error, RouteManager.catalog().size, RouteRepo.bundles().size)
            }
            dialog.dismiss()
            progressDialog = null
            if (error == null) {
                MaterialAlertDialogBuilder(requireContext())
                    .setIcon(R.drawable.ic_baseline_check_circle_24)
                    .setTitle(R.string.route_update_complete_title)
                    .setMessage(getString(R.string.route_repo_done, ruleSets, bundles))
                    .setPositiveButton(R.string.route_download_profiles) { _, _ -> downloadProfiles() }
                    .setNegativeButton(android.R.string.ok, null).show()
            } else {
                message(R.string.route_refresh_repo, getString(R.string.route_repo_failed, error))
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ list

    private inner class ProfileAdapter : RecyclerView.Adapter<ProfileHolder>() {
        var profiles: List<RouteProfile> = emptyList()
        private var visibleProfiles: List<RouteProfile> = emptyList()
        private var filterQuery: String = ""
        var currentId = 0L

        /** The names of the groups importing their subscription's routing profile, by id. */
        private var owners: Map<Long, String> = emptyMap()

        init {
            setHasStableIds(true)
        }

        private fun applyFilter() {
            val q = filterQuery.trim()
            visibleProfiles = if (q.isEmpty()) {
                profiles
            } else {
                profiles.filter { profile ->
                    profile.name.contains(q, ignoreCase = true) ||
                        profile.remote_url.contains(q, ignoreCase = true) ||
                        ownerOf(profile)?.contains(q, ignoreCase = true) == true ||
                        profile.rules.any { it.name.contains(q, ignoreCase = true) }
                }
            }
        }

        @SuppressLint("NotifyDataSetChanged")
        fun filter(query: String) {
            filterQuery = query
            applyFilter()
            dashboard.notifyItemChanged(0)
            notifyDataSetChanged()
        }

        @SuppressLint("NotifyDataSetChanged")
        fun submit(profiles: List<RouteProfile>, currentId: Long, owners: Map<Long, String>) {
            this.profiles = profiles
            this.currentId = currentId
            this.owners = owners
            applyFilter()
            dashboard.notifyItemChanged(0)
            notifyDataSetChanged()
        }

        /** The name of the group whose subscription keeps [profile] updated, null when none does. */
        fun ownerOf(profile: RouteProfile): String? = owners[profile.source_gid]

        fun setCurrent(id: Long) {
            val old = visibleProfiles.indexOfFirst { it.id == currentId }
            currentId = id
            dashboard.notifyItemChanged(0)
            if (old >= 0) notifyItemChanged(old)
            notifyProfileChanged(id)
        }

        fun notifyProfileChanged(id: Long) {
            val index = visibleProfiles.indexOfFirst { it.id == id }
            if (index >= 0) notifyItemChanged(index)
        }

        override fun getItemCount() = visibleProfiles.size

        override fun getItemId(position: Int) = visibleProfiles[position].id

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            ProfileHolder(LayoutRouteProfileItemBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: ProfileHolder, position: Int) {
            val profile = visibleProfiles[position]
            holder.bind(profile, profile.id == currentId)
        }
    }

    private inner class ProfileHolder(val binding: LayoutRouteProfileItemBinding) : RecyclerView.ViewHolder(binding.root) {

        fun bind(profile: RouteProfile, current: Boolean) {
            val context = itemView.context
            val badge = RouteAppearance.badge(context, profile)
            val accent = badge.color
            val base = Theme.resolveCardBackground(context)
            binding.root.setCardBackgroundColor(if (current) ColorUtils.blendARGB(base, accent, .13f) else base)
            binding.root.strokeColor = ColorUtils.setAlphaComponent(accent, if (current) 90 else 20)
            binding.root.strokeWidth = dp2px(1)
            val (icon, color) = badge
            binding.activeMark.setColorFilter(color)
            binding.profileBadge.contentDescription = getString(R.string.route_ui_appearance)
            binding.profileBadge.setHapticClickListener { customize(profile) }
            context.getDrawable(icon)?.let { drawable ->
                binding.profileBadge.setImageDrawable(io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper.createMaskedIcon(
                    context,drawable,ColorUtils.setAlphaComponent(color,36),color,sizeDp=38,iconSizeDp=21,
                    shape=io.nekohasekai.sagernet.ui.settings.ExpressiveShape.SQUIRCLE))
            }
            binding.profileName.text = profile.name
            binding.profileName.setTypeface(null, if (current) Typeface.BOLD else Typeface.NORMAL)
            binding.activeMark.isVisible = current
            binding.profileSummary.text = profileSummary(profile)
            val owner = adapter.ownerOf(profile)
            val notes = ArrayList<String>()
            if (profile.is_remote) {
                val updated = if (profile.remote_last_update > 0) {
                    getString(R.string.route_ui_updated, RouteTexts.dateTime(context, profile.remote_last_update))
                } else {
                    getString(R.string.route_ui_never)
                }
                val auto = getString(if (profile.auto_update) R.string.route_item_auto_update_on else R.string.route_item_auto_update_off)
                notes.add("$updated \u00B7 $auto")
            }
            if (owner != null) notes.add(getString(R.string.route_item_from_subscription, owner))
            binding.profileRemote.isVisible = notes.isNotEmpty()
            binding.profileRemote.text = notes.joinToString("\n")
            binding.updateProgress.isVisible = profile.id in updating
            itemView.setOnClickListener { select(profile, it) }
            if (owner != null) {
                itemView.setOnLongClickListener {
                    snackbar(getString(R.string.route_from_subscription_info, owner)).show()
                    true
                }
            } else {
                itemView.setOnLongClickListener(null)
                itemView.isLongClickable = false
            }
            binding.edit.setHapticClickListener { edit(profile.id) }
            binding.options.setHapticClickListener { showMenu(it, profile) }
        }

        private fun customize(profile: RouteProfile) {
            RouteAppearance.choose(requireContext(), profile) {
                adapter.notifyProfileChanged(profile.id)
                if (profile.id == adapter.currentId) dashboard.notifyItemChanged(0)
            }
        }

        private fun showMenu(anchor: View, profile: RouteProfile) {
            val ctx = requireContext()
            val popup = PopupMenu(ctx, anchor, Gravity.END)
            popup.menuInflater.inflate(R.menu.route_item_menu, popup.menu)
            if (!profile.is_remote) popup.menu.removeItem(R.id.action_route_update)
            if (profile.is_raw) {
                popup.menu.findItem(R.id.action_route_edit)?.setTitle(R.string.route_raw_view)
                popup.menu.removeItem(R.id.action_route_clone)
                popup.menu.removeItem(R.id.action_route_share)
                // Android never builds a config from a raw profile.
                popup.menu.removeItem(R.id.action_route_tester)
            }
            anchor.profileOverflow(popup.menu) { item ->
                when (item.itemId) {
                    R.id.route_appearance -> customize(profile)
                    R.id.action_route_edit -> edit(profile.id)
                    R.id.action_route_clone -> clone(profile.id)
                    R.id.action_route_share_clipboard -> share(profile.id, qr = false)
                    R.id.action_route_share_qr -> share(profile.id, qr = true)
                    R.id.action_route_update -> runRemoteUpdates(listOf(profile.id))
                    R.id.action_route_tester -> startActivity(
                        Intent(ctx, RouteTesterActivity::class.java).putExtra(RouteTesterActivity.EXTRA_ROUTE_ID, profile.id)
                    )
                    R.id.action_route_delete -> delete(profile)
                }
            }
        }
    }
}
