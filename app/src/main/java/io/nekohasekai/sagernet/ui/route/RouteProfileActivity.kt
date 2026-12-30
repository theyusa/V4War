package io.nekohasekai.sagernet.ui.route

import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.ui.showUserMessage
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AutoCompleteTextView
import android.widget.CompoundButton
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.ktx.showExpressive
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.DnsServerHistory
import io.nekohasekai.sagernet.database.RouteDnsSettings
import io.nekohasekai.sagernet.database.RouteManager
import android.widget.GridLayout
import android.view.Gravity
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.databinding.LayoutRouteDnsBinding
import io.nekohasekai.sagernet.databinding.LayoutRouteProfileHeaderBinding
import io.nekohasekai.sagernet.databinding.LayoutRouteRawBinding
import io.nekohasekai.sagernet.databinding.LayoutRouteRuleItemBinding
import io.nekohasekai.sagernet.databinding.LayoutRouteRulesTitleBinding
import io.nekohasekai.sagernet.group.RemoteRouteUpdater
import io.nekohasekai.sagernet.ktx.FixedLinearLayoutManager
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.confirmAction
import io.nekohasekai.sagernet.ktx.pickedSurface
import io.nekohasekai.sagernet.outbound.config.DnsServers
import io.nekohasekai.sagernet.route.OutboundIds
import io.nekohasekai.sagernet.route.RouteDns
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RouteRule
import io.nekohasekai.sagernet.route.RuleEnv
import io.nekohasekai.sagernet.route.RuleIssue
import io.nekohasekai.sagernet.route.RuleSetCatalog
import io.nekohasekai.sagernet.route.RuleType
import io.nekohasekai.sagernet.ui.DnsServerSuggestions
import io.nekohasekai.sagernet.ui.FormIssue
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.ui.ValidationForm
import io.nekohasekai.sagernet.utils.PackageCache
import io.nekohasekai.sagernet.validation.Empty
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.Validation
import io.nekohasekai.sagernet.widget.UndoSnackbarManager
import io.nekohasekai.sagernet.widget.applyListInsets
import io.nekohasekai.sagernet.widget.gatherRows
import io.nekohasekai.sagernet.ktx.scrollToPositionAnimated
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.IdentityHashMap

/**
 * A route profile: name, default outbound, the remote source of a remote profile, its DNS, and the ordered rule list
 * (drag to reorder, swipe to delete, tap to edit in [RouteRuleActivity], tick to enable). Edits stay in memory until
 * Apply; the result carries the saved id as [EXTRA_SAVED_ID].
 */
class RouteProfileActivity : ThemedActivity(R.layout.layout_route_profile) {

    companion object {
        const val EXTRA_PROFILE_ID = "id"
        const val EXTRA_SECTION = "route_section"
        const val EXTRA_RULE_INDEX = "route_rule_index"
        const val EXTRA_REMOTE = "remote"

        /** A new, unsaved profile to start from (RouteJson), e.g. an imported rule list that still needs a name. */
        const val EXTRA_PROFILE_JSON = "profile"
        const val EXTRA_SAVED_ID = "savedId"

        private val RULE_NAME = Regex("rule_(\\d{1,6})")

        private const val DISABLED_ALPHA = 0.72f

        /** The payload of a change that rows show without a fade. */
        private val IN_PLACE = Any()

        fun nextRuleName(rules: List<RouteRule>): String {
            val used = rules.mapTo(HashSet()) { it.name }
            var n = rules.mapNotNull { RULE_NAME.matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
            do {
                n++
            } while ("rule_$n" in used)
            return "rule_$n"
        }
    }

    class EditorModel : ViewModel() {
        var profile: RouteProfile? = null
        var servers: Map<Long, String> = emptyMap()
        var appLabels: Map<String, String> = emptyMap()
        var warnings: List<String> = emptyList()
        var dirty = false
        var fetching = false
        var saving = false

        /** The rules picked by long press and taps, all of them in [profile]; the screen selects while there are any. */
        val selected = HashSet<RouteRule>()

        /** The rule-set list the rules' rule_set names are judged against. */
        var catalog: RuleSetCatalog? = null

        /** The problems the name and remote URL fields show now; "" for none. */
        var nameError = ""
        var urlError = ""

        /**
         * RouteDnsEditor: [dnsDraft] holds the custom values, kept while the global ones apply, and [dnsOpened] what
         * the editor opened with, so only servers typed here are remembered. [dnsGlobal] is shown while global applies.
         */
        var dnsCustom = false
        var dnsDraft: RouteDns? = null
        var dnsOpened: RouteDns? = null
        var dnsGlobal: RouteDns? = null
        var dnsObject = false
        var remoteSuggestions: List<String> = emptyList()
        var directSuggestions: List<String> = emptyList()
        var dnsExpanded = false
        var remoteDnsError = ""
        var directDnsError = ""
    }

    private class Loaded(
        val profile: RouteProfile,
        val servers: Map<Long, String>,
        val appLabels: Map<String, String>,
        val dnsGlobal: RouteDns,
        val dnsObject: Boolean,
        val remoteSuggestions: List<String>,
        val directSuggestions: List<String>,
    )

    private val model: EditorModel by viewModels()
    private lateinit var list: RecyclerView
    private val headerAdapter = HeaderAdapter()
    private val dnsAdapter = DnsAdapter()
    private val titleAdapter = TitleAdapter()
    private val rulesAdapter = RulesAdapter()
    private val rawAdapter = RawAdapter()
    private lateinit var touchHelper: ItemTouchHelper
    private lateinit var undoManager: UndoSnackbarManager<RouteRule>

    /** RouteItem's ruleMarks: each rule object's issues; an edited rule comes back as a new object. */
    private val issueCache = IdentityHashMap<RouteRule, List<RuleIssue>>()
    private var ruleEnv: RuleEnv? = null

    /** [rule] was picked up at [from]; [block] is the selection it brings along, in list order. */
    private class Drag(val holder: RecyclerView.ViewHolder, val rule: RouteRule, val from: Int, val block: List<RouteRule>) {
        var moved = false

        fun carries(other: RouteRule) = moved && other !== rule && other in block
    }

    private var drag: Drag? = null

    private val ruleEditor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        onRuleResult(it.resultCode, it.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setTitle(R.string.route_profile_title)
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_navigation_close)
        }
        list = findViewById(R.id.rule_list)
        list.layoutManager = FixedLinearLayoutManager(list)
        list.adapter = ConcatAdapter(headerAdapter, dnsAdapter, rawAdapter, titleAdapter, rulesAdapter)
        list.applyListInsets(ime = true)
        undoManager = UndoSnackbarManager(this, rulesAdapter)
        touchHelper = ItemTouchHelper(TouchCallback()).also { it.attachToRecyclerView(list) }
        onBackPressedDispatcher.addCallback(this) { close() }
        if (model.profile == null) load(savedInstanceState == null)
        if (selecting) showSelection()
    }

    override fun snackbarInternal(text: CharSequence): Snackbar =
        Snackbar.make(findViewById(R.id.coordinator), text, Snackbar.LENGTH_LONG)

    override fun onDestroy() {
        // The rule editors this screen opens share the server list; it goes with the screen.
        if (isFinishing) RouteServers.release()
        super.onDestroy()
    }

    private fun load(firstOpen: Boolean) {
        val id = intent.getLongExtra(EXTRA_PROFILE_ID, 0L)
        val json = intent.getStringExtra(EXTRA_PROFILE_JSON)
        val remote = intent.getBooleanExtra(EXTRA_REMOTE, false)
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                model.catalog = RouteManager.catalog()
                val p = when {
                    id > 0L -> RouteManager.get(id)
                    json != null -> RouteJson.profileFromJson(json).apply { this.id = 0L }
                    else -> RouteProfile().apply {
                        is_remote = remote
                        // RouteItem.cpp:61-67 seeds an empty profile with the DNS hijack rule.
                        if (!remote) rules.add(RouteRule().apply {
                            name = "dns-hijack"
                            protocol = "dns"
                            action = "hijack-dns"
                        })
                    }
                } ?: return@withContext null
                nameRules(p)
                Loaded(
                    p,
                    RouteServers.names(p.rules.map { it.outbound_id }),
                    appLabels(labelledPackages(p.rules)),
                    RouteDnsSettings.global(),
                    DataStore.useDnsObject,
                    DnsServerHistory.remoteSuggestions(),
                    DnsServerHistory.directSuggestions(),
                )
            }
            if (loaded == null) {
                finish()
                return@launch
            }
            if (model.profile != null) return@launch
            val p = loaded.profile
            model.profile = p
            model.servers = loaded.servers
            model.appLabels = loaded.appLabels
            model.dnsGlobal = loaded.dnsGlobal
            model.dnsObject = loaded.dnsObject
            model.remoteSuggestions = loaded.remoteSuggestions
            model.directSuggestions = loaded.directSuggestions
            model.dnsCustom = p.custom_dns
            model.dnsDraft = p.dns ?: loaded.dnsGlobal
            model.dnsOpened = model.dnsDraft
            model.dirty = json != null
            // A loaded or imported profile shows its problems at once, a new one as its fields are left.
            if (id > 0L || json != null) {
                markHeader()
                markDns()
            }
            model.dnsExpanded = intent.getStringExtra(EXTRA_SECTION) == "dns"
            refreshAll()
            if (!p.is_raw && firstOpen) {
                if (intent.getStringExtra(EXTRA_SECTION) == "presets") openPresets()
                val index = intent.getIntExtra(EXTRA_RULE_INDEX, -1)
                val target = when (intent.getStringExtra(EXTRA_SECTION)) {
                    "dns" -> headerAdapter.itemCount
                    "rules" -> headerAdapter.itemCount + dnsAdapter.itemCount + rawAdapter.itemCount +
                        if (index in p.rules.indices) titleAdapter.itemCount + index else 0
                    else -> -1
                }
                if (target >= 0) (list.layoutManager as androidx.recyclerview.widget.LinearLayoutManager)
                    .scrollToPositionWithOffset(target, 0)
            }
        }
    }

    private fun nameProblem(p: RouteProfile): String = Validation.required(p.name)

    private fun urlProblem(p: RouteProfile): String =
        if (p.is_remote) Validation.url(p.remote_url, listOf("http", "https"), Empty.Required) else ""

    /** Form::markAll for the header fields. */
    private fun markHeader() {
        val p = model.profile ?: return
        model.nameError = nameProblem(p)
        model.urlError = urlProblem(p)
        headerAdapter.holder?.bindErrors()
    }

    private fun dnsServerProblem(text: String): String = DnsServers.dnsAddressListProblem(text)

    /** RouteDnsEditor::bindTo: the server fields are checked only while custom DNS is chosen. */
    private fun markDns() {
        val draft = model.dnsDraft?.takeIf { model.dnsCustom }
        model.remoteDnsError = draft?.let { dnsServerProblem(it.remoteDns) }.orEmpty()
        model.directDnsError = draft?.let { dnsServerProblem(it.directDns) }.orEmpty()
        dnsAdapter.holder?.bindErrors()
    }

    private fun ruleIssues(rule: RouteRule): List<RuleIssue> = issueCache.getOrPut(rule) {
        val env = ruleEnv ?: RuleEnv(model.catalog, RuleEnv.storedProfiles()).also { ruleEnv = it }
        try {
            rule.validate(env)
        } catch (e: Exception) {
            Logs.w(e)
            emptyList()
        }
    }

    /** RouteItem::otherRuleIssues: every rule's issues as `Rule "x" > field`, a list item named by its line. */
    private fun ruleFormIssues(p: RouteProfile): List<FormIssue> = p.rules.flatMap { rule ->
        ruleIssues(rule).map { issue ->
            val label = getString(R.string.validation_route_rule_attr, rule.name, RouteRuleChecks.label(this, issue.attr))
            val line = if (issue.value.isEmpty()) -1 else rule.currentValues(issue.attr).indexOfFirst { it.trim() == issue.value }
            val message = if (line < 0) issue.message else getString(
                R.string.validation_form_line, (line + 1).toString(), RouteRuleChecks.elide(issue.value), issue.message
            )
            FormIssue(issue.severity, label, message)
        }
    }

    /** Scrolls to the first error: the header, the DNS fields, else the first rule that has one. */
    private fun revealFirstError(p: RouteProfile, inHeader: Boolean, inDns: Boolean) {
        val position = when {
            inHeader -> 0
            inDns -> headerAdapter.itemCount
            else -> {
                val index = p.rules.indexOfFirst { rule -> ruleIssues(rule).any { it.severity == Severity.Error } }
                if (index < 0) return
                headerAdapter.itemCount + dnsAdapter.itemCount + rawAdapter.itemCount + titleAdapter.itemCount + index
            }
        }
        list.scrollToPositionAnimated(position)
    }

    private fun nameRules(p: RouteProfile) {
        for (rule in p.rules) if (rule.name.isBlank()) rule.name = nextRuleName(p.rules)
    }

    private fun appLabels(packages: Collection<String>): Map<String, String> {
        if (packages.isEmpty()) return emptyMap()
        val cache = PackageCache.snapshot()
        return packages.distinct().associateWith { cache.loadLabel(it) }
    }

    /** The packages the rules' summaries name, without the unknown-app entry. */
    private fun labelledPackages(rules: List<RouteRule>): List<String> =
        rules.flatMap { rule -> rule.package_name.filter { it != RouteRule.UNKNOWN_PACKAGE } }

    @SuppressLint("NotifyDataSetChanged")
    private fun refreshAll() {
        headerAdapter.notifyDataSetChanged()
        dnsAdapter.notifyDataSetChanged()
        titleAdapter.notifyDataSetChanged()
        rulesAdapter.notifyDataSetChanged()
        rawAdapter.notifyDataSetChanged()
        invalidateOptionsMenu()
    }

    private fun markDirty() {
        model.dirty = true
    }

    private fun countChanged() = titleAdapter.notifyItemChanged(0)

    private fun editDns(change: (RouteDns) -> RouteDns) {
        val draft = model.dnsDraft ?: return
        model.dnsDraft = change(draft)
        markDirty()
    }

    /** RouteDnsEditor's radio pair: the typed custom values stay in the draft while the global ones apply. */
    private fun setCustomDns(custom: Boolean) {
        if (model.dnsCustom == custom) return
        model.dnsCustom = custom
        markDirty()
        markDns()
        dnsAdapter.holder?.bindMode()
    }

    /**
     * RouteDnsEditor::applyTo: custom_dns follows the choice and dns takes the values, except that an untouched seed
     * stays unstored, so a later switch to custom starts from the global settings of that time. Returns what it stored.
     */
    private fun applyDns(p: RouteProfile): RouteDns? {
        val draft = model.dnsDraft ?: return null
        p.custom_dns = model.dnsCustom
        val values = draft.copy(
            remoteDns = DnsServers.normalizeDnsAddressList(draft.remoteDns),
            directDns = DnsServers.normalizeDnsAddressList(draft.directDns),
        )
        if (!p.custom_dns && p.dns == null && values == model.dnsOpened) return null
        p.dns = values
        return values
    }

    private val selecting get() = model.selected.isNotEmpty()

    private fun selectedRules(): List<RouteRule> = model.profile?.rules.orEmpty().filter { it in model.selected }

    /** Endpoint rules cannot be turned off (RouteItem.cpp:766-771). */
    private val RouteRule.switchable get() = type != RuleType.ENDPOINT_PREFERRED_BY.id

    private fun toggleSelected(rule: RouteRule) {
        if (!model.selected.remove(rule)) model.selected.add(rule)
        selectionChanged()
    }

    private fun endSelection() {
        if (!selecting) return
        model.selected.clear()
        selectionChanged()
    }

    private fun selectionChanged() {
        rulesAdapter.rebind()
        showSelection()
    }

    /** The toolbar counts the selected rules and offers their actions, like the profile list's. */
    private fun showSelection() {
        val count = model.selected.size
        supportActionBar?.apply {
            title = if (selecting) resources.getQuantityString(R.plurals.route_rules_selected, count, count)
            else getString(R.string.route_profile_title)
            setHomeActionContentDescription(if (selecting) R.string.navigation_cancel_selection else 0)
        }
        invalidateOptionsMenu()
    }

    private fun setSelectedDisabled(disabled: Boolean) {
        for (rule in selectedRules()) {
            if (!rule.switchable) continue
            rule.disabled = disabled
            issueCache.remove(rule)
        }
        markDirty()
        selectionChanged()
    }

    /** MoveRows (RouteEditorCommon.cpp) to either end of the list. */
    private fun moveSelected(toTop: Boolean) {
        val rules = model.profile?.rules ?: return
        val edge = if (toTop) rules.first() else rules.last()
        val picked = selectedRules()
        val block = if (edge in model.selected) picked else if (toTop) picked + edge else listOf(edge) + picked
        gatherRows(rules, block, edge, rulesAdapter::notifyItemMoved)
        markDirty()
        showSelection()
        list.post { list.scrollToPositionAnimated(rulePosition(if (toTop) 0 else rules.lastIndex)) }
    }

    private fun deleteSelected() {
        val rules = model.profile?.rules ?: return
        val picked = rules.indices.filter { rules[it] in model.selected }
        endSelection()
        removeRules(picked)
    }

    private fun removeRules(indices: List<Int>) {
        val rules = model.profile?.rules ?: return
        // From the last one on, so each is undone at the index it has now.
        val removed = indices.sortedDescending().map { index ->
            (index to rules.removeAt(index)).also { rulesAdapter.notifyItemRemoved(index) }
        }
        countChanged()
        markDirty()
        undoManager.remove(removed)
    }

    /** The drop of a selected rule brings the other selected ones to it, unless it is back where it started. */
    private fun endDrag(ended: Drag) {
        if (drag !== ended) return
        drag = null
        val rules = model.profile?.rules ?: return
        if (ended.rule in model.selected && rules.indexOf(ended.rule) != ended.from) {
            gatherRows(rules, ended.block.filter { it in model.selected }, ended.rule, rulesAdapter::notifyItemMoved)
        }
        if (ended.moved && (selecting || ended.block.isNotEmpty())) selectionChanged()
    }

    private fun rulePosition(index: Int) =
        headerAdapter.itemCount + dnsAdapter.itemCount + rawAdapter.itemCount + titleAdapter.itemCount + index

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (selecting) {
            menuInflater.inflate(R.menu.route_rule_selection_menu, menu)
            bindSelectionActions(menu)
            return true
        }
        menuInflater.inflate(R.menu.route_profile_menu, menu)
        if (model.profile?.is_raw == true) {
            menu.removeItem(R.id.action_apply)
        }
        return true
    }

    private fun bindSelectionActions(menu: Menu) {
        val rules = model.profile?.rules ?: return
        val picked = rules.indices.filter { rules[it] in model.selected }
        val switchable = picked.map { rules[it] }.filter { it.switchable }
        menu.findItem(R.id.action_selection_enable).isEnabled = switchable.any { it.disabled }
        menu.findItem(R.id.action_selection_disable).isEnabled = switchable.any { !it.disabled }
        menu.findItem(R.id.action_selection_move_top).isEnabled = picked.last() >= picked.size
        menu.findItem(R.id.action_selection_move_bottom).isEnabled = picked.first() < rules.size - picked.size
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_apply -> save()
            R.id.action_selection_delete -> deleteSelected()
            R.id.action_selection_enable -> setSelectedDisabled(false)
            R.id.action_selection_disable -> setSelectedDisabled(true)
            R.id.action_selection_move_top -> moveSelected(toTop = true)
            R.id.action_selection_move_bottom -> moveSelected(toTop = false)
            R.id.action_selection_all -> {
                model.selected.addAll(model.profile?.rules.orEmpty())
                selectionChanged()
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    override fun onSupportNavigateUp(): Boolean {
        close()
        return true
    }

    /** Unsaved edits travel along as a draft, so the test walks the rules on screen. */
    private fun openTester() {
        val p = model.profile ?: return
        val intent = Intent(this, RouteTesterActivity::class.java)
        if (model.dirty || p.id <= 0L) {
            val draft = p.copy().apply { name = name.trim() }
            applyDns(draft)
            intent.putExtra(RouteTesterActivity.EXTRA_ROUTE_DRAFT, RouteJson.profileToJson(draft))
        } else {
            intent.putExtra(RouteTesterActivity.EXTRA_ROUTE_ID, p.id)
        }
        startActivity(intent)
    }

    private fun close() {
        if (selecting) {
            endSelection()
            return
        }
        if (!model.dirty) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.unsaved_changes_prompt)
            .setPositiveButton(R.string.save) { _, _ -> save() }
            .setNegativeButton(R.string.discard) { _, _ -> finish() }
            .setNeutralButton(android.R.string.cancel, null)
            .showExpressive()
    }

    private fun message(title: Int, text: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .showExpressive()
    }

    /**
     * RouteItem::accept: the form's gate (name, remote URL, the custom DNS servers, every rule's errors; warnings
     * never block), then the empty-rule filter and check, and RouteDnsEditor::applyTo.
     */
    private fun save() {
        val p = model.profile ?: return
        if (p.is_raw) return
        if (model.saving) return
        undoManager.flush()
        markHeader()
        markDns()
        val header = ArrayList<FormIssue>()
        if (model.nameError.isNotEmpty()) header.add(FormIssue(Severity.Error, getString(R.string.route_profile_name), model.nameError))
        if (model.urlError.isNotEmpty()) header.add(FormIssue(Severity.Error, getString(R.string.route_profile_url), model.urlError))
        val dnsIssues = ArrayList<FormIssue>()
        if (model.remoteDnsError.isNotEmpty()) dnsIssues.add(FormIssue(Severity.Error, getString(R.string.remote_dns), model.remoteDnsError))
        if (model.directDnsError.isNotEmpty()) dnsIssues.add(FormIssue(Severity.Error, getString(R.string.direct_dns), model.directDnsError))
        val found = ruleFormIssues(p)
        val errors = header + dnsIssues + found.filter { it.severity == Severity.Error }
        if (errors.isNotEmpty()) {
            revealFirstError(p, header.isNotEmpty(), dnsIssues.isNotEmpty())
            ValidationForm.showSummary(this, errors, found.filter { it.severity == Severity.Warning })
            return
        }
        p.name = p.name.trim()
        if (p.is_remote) p.remote_url = p.remote_url.trim()
        val kept = p.rules.filterNot { it.isEmpty() }
        if (!p.is_remote && kept.isEmpty()) {
            message(R.string.route_profile_empty_title, getString(R.string.route_profile_empty))
            return
        }
        val removed = p.rules.size - kept.size
        val toSave = p.copy().apply { rules = kept.toMutableList() }
        val opened = model.dnsOpened
        val storedDns = applyDns(toSave)
        model.saving = true
        lifecycleScope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    val saved = RouteManager.save(toSave)
                    if (storedDns != null && opened != null) {
                        if (storedDns.remoteDns != opened.remoteDns) DnsServerHistory.rememberRemote(storedDns.remoteDns)
                        if (storedDns.directDns != opened.directDns) DnsServerHistory.rememberDirect(storedDns.directDns)
                    }
                    saved
                }
                if (removed > 0) {
                    showUserMessage(
                        this@RouteProfileActivity,
                        resources.getQuantityString(R.plurals.route_profile_empty_rules_removed, removed, removed),
                        Toast.LENGTH_SHORT
                    )
                }
                setResult(RESULT_OK, Intent().putExtra(EXTRA_SAVED_ID, id))
                finish()
            } finally {
                model.saving = false
            }
        }
    }

    private fun openPresets() {
        val p = model.profile ?: return
        if (!RoutePresets.editable(p)) {
            snackbarInternal(getString(R.string.preset_managed)).show()
            return
        }
        pickPreset(p, model.catalog ?: RuleSetCatalog(emptyList())) { rules ->
            if (model.profile !== p || model.saving) return@pickPreset
            val added = ArrayList<RouteRule>()
            var firstConflict: RouteRule? = null
            var firstError: String? = null
            for (rule in rules) {
                val conflict = RoutePresets.conflict(p, rule)
                val error = ruleIssues(rule).firstOrNull { it.severity == Severity.Error }
                when {
                    conflict != null -> if (firstConflict == null) firstConflict = conflict
                    error != null -> if (firstError == null) firstError = error.message
                    else -> {
                        if (added.isEmpty()) undoManager.flush()
                        p.rules.add(rule)
                        rulesAdapter.notifyItemInserted(p.rules.lastIndex)
                        resolveNames(rule)
                        added.add(rule)
                    }
                }
            }
            when {
                added.isNotEmpty() -> {
                    if (p.id == 0L && p.name.isBlank()) {
                        p.name = added.last().name
                        headerAdapter.notifyItemChanged(0)
                    }
                    countChanged()
                    markDirty()
                    list.post { list.scrollToPositionAnimated(list.adapter!!.itemCount - 1) }
                    val label = added.joinToString(" + ") { it.name }
                    snackbarInternal(getString(R.string.preset_added, label)).show()
                }
                firstConflict != null -> snackbarInternal(getString(R.string.preset_same, firstConflict.name)).show()
                firstError != null -> snackbarInternal(firstError).show()
            }
        }
    }

    private fun addRule() {
        val p = model.profile ?: return
        undoManager.flush()
        endSelection()
        val rule = RouteRule().apply { name = nextRuleName(p.rules) }
        ruleEditor.launch(Intent(this, RouteRuleActivity::class.java).apply {
            putExtra(RouteRuleActivity.EXTRA_RULE, RouteJson.ruleToJson(rule))
            putExtra(RouteRuleActivity.EXTRA_INDEX, -1)
        })
    }

    private fun editRule(index: Int) {
        val rule = model.profile?.rules?.getOrNull(index) ?: return
        undoManager.flush()
        ruleEditor.launch(Intent(this, RouteRuleActivity::class.java).apply {
            putExtra(RouteRuleActivity.EXTRA_RULE, RouteJson.ruleToJson(rule))
            putExtra(RouteRuleActivity.EXTRA_INDEX, index)
        })
    }

    private fun onRuleResult(code: Int, data: Intent?) {
        val p = model.profile ?: return
        if (data == null) return
        val index = data.getIntExtra(RouteRuleActivity.EXTRA_INDEX, -1)
        when (code) {
            RESULT_OK -> {
                val rule = RouteJson.ruleFromJson(data.getStringExtra(RouteRuleActivity.EXTRA_RULE))
                if (index in p.rules.indices) {
                    if (rule.name.isBlank()) rule.name = nextRuleName(p.rules)
                    p.rules[index] = rule
                    rulesAdapter.notifyItemChanged(index)
                } else {
                    if (rule.name.isBlank()) rule.name = nextRuleName(p.rules)
                    p.rules.add(rule)
                    rulesAdapter.notifyItemInserted(p.rules.size - 1)
                    countChanged()
                    list.post { list.scrollToPositionAnimated(list.adapter!!.itemCount - 1) }
                }
                markDirty()
                resolveNames(rule)
            }

            RouteRuleActivity.RESULT_DELETE -> if (index in p.rules.indices) removeRules(listOf(index))
        }
    }

    /** Loads the server and app names a changed rule shows but the editor does not know yet. */
    private fun resolveNames(rule: RouteRule) {
        val server = rule.outbound_id.takeIf { it > 0 && it !in model.servers }
        val packages = labelledPackages(listOf(rule)).filter { it !in model.appLabels }
        if (server == null && packages.isEmpty()) return
        lifecycleScope.launch {
            val (servers, labels) = withContext(Dispatchers.IO) {
                RouteServers.names(listOfNotNull(server)) to appLabels(packages)
            }
            model.servers = model.servers + servers
            model.appLabels = model.appLabels + labels
            rulesAdapter.notifyItemRangeChanged(0, rulesAdapter.itemCount)
        }
    }

    private fun fetch() {
        val p = model.profile ?: return
        val problem = Validation.url(p.remote_url, listOf("http", "https"), Empty.Required)
        if (problem.isNotEmpty()) {
            model.urlError = problem
            headerAdapter.holder?.bindErrors()
            message(R.string.route_profile_invalid_url_title, getString(R.string.route_profile_invalid_url))
            return
        }
        if (p.isEmpty()) {
            doFetch()
            return
        }
        confirmAction(
            getString(R.string.confirm_replace_rules),
            getString(R.string.route_profile_fetch_confirm),
            R.string.confirm_replace,
        ) { doFetch() }
    }

    /** The editor's "Fetch" (RouteItem.cpp:263-346): the fetched rules replace the edited ones; the typed name stays. */
    private fun doFetch() {
        val p = model.profile ?: return
        undoManager.flush()
        model.fetching = true
        headerAdapter.holder?.bindRemoteState()
        lifecycleScope.launch {
            try {
                val copy = p.copy()
                val warnings = ArrayList<String>()
                val error = withContext(Dispatchers.IO) { RemoteRouteUpdater.fetchInto(copy, warnings) }
                if (error != null) {
                    model.fetching = false
                    headerAdapter.holder?.bindRemoteState()
                    message(R.string.route_profile_fetch_failed, error)
                    return@launch
                }
                p.rules = copy.rules
                endSelection()
                p.default_outbound_id = copy.default_outbound_id
                p.remote_last_update = copy.remote_last_update
                if (p.name.isBlank()) p.name = copy.name
                nameRules(p)
                val (servers, labels) = withContext(Dispatchers.IO) {
                    RouteServers.names(p.rules.map { it.outbound_id }) to appLabels(labelledPackages(p.rules))
                }
                model.servers = servers
                model.appLabels = labels
                model.warnings = warnings
                model.fetching = false
                markDirty()
                refreshAll()
                val loaded = getString(R.string.route_profile_fetched, p.rules.size)
                if (warnings.isEmpty()) {
                    message(R.string.route_profile_fetched_title, loaded)
                } else {
                    message(R.string.route_profile_fetched_warnings_title, loaded + "\n\n" + warnings.joinToString("\n"))
                }
            } finally {
                model.fetching = false
            }
        }
    }

    private fun TextInputLayout.showError(message: String) {
        if (message.isEmpty()) isErrorEnabled = false else error = message
    }

    private inner class HeaderAdapter : RecyclerView.Adapter<HeaderHolder>() {
        var holder: HeaderHolder? = null

        override fun getItemCount() = if (model.profile == null) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            HeaderHolder(LayoutRouteProfileHeaderBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: HeaderHolder, position: Int) {
            this.holder = holder
            holder.bind()
        }
    }

    private inner class HeaderHolder(val binding: LayoutRouteProfileHeaderBinding) : RecyclerView.ViewHolder(binding.root) {
        private var updating = false

        private val choices = listOf(OutboundIds.PROXY, OutboundIds.DIRECT, OutboundIds.BLOCK, OutboundIds.WARP_BYPASS)
        private val buttons = choices.map { value ->
            val exit = FlowExit.outbound(value)
            val color = exit.color(this@RouteProfileActivity)
            TextView(this@RouteProfileActivity).apply {
                text = exit.title(context)
                gravity = Gravity.CENTER
                textSize = 12f
                minimumHeight = dp2px(64)
                setPadding(dp2px(3),dp2px(8),dp2px(3),dp2px(8))
                compoundDrawablePadding = dp2px(5)
                setCompoundDrawables(null, context.getDrawable(exit.icon)?.mutate()?.apply {
                    setBounds(0,0,dp2px(20),dp2px(20))
                    setTint(color)
                },null,null)
                isFocusable = true
                setHapticClickListener {
                    val profile = model.profile ?: return@setHapticClickListener
                    if (!profile.is_raw && profile.default_outbound_id != value) {
                        profile.default_outbound_id = value
                        renderSelection(value)
                        markDirty()
                    }
                }
            }
        }

        private fun renderSelection(id: Long) {
            buttons.forEachIndexed { index, button ->
                val chosen = choices[index] == id
                val color = FlowExit.outbound(choices[index]).color(button.context)
                button.isSelected = chosen
                button.setTextColor(color)
                button.background = roundedRouteSurface(color,14,
                    ColorUtils.blendARGB(Theme.resolveCardBackground(button.context),color,if (chosen) .20f else .045f),
                    if (chosen) 205 else 40)
            }
        }

        init {
            binding.presets.setHapticClickListener { openPresets() }
            binding.quickAdd.setHapticClickListener { addRule() }
            binding.quickTest.setHapticClickListener { openTester() }
            val narrow = resources.configuration.run { screenWidthDp / fontScale < 390 }
            binding.defaultOutbound.columnCount = if (narrow) 2 else 4
            buttons.forEach { button ->
                binding.defaultOutbound.addView(button,GridLayout.LayoutParams().apply {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED,1f)
                    setGravity(Gravity.FILL)
                    val gap = dp2px(2)
                    setMargins(gap,gap,gap,gap)
                })
            }
            // Validation::Form: typing clears a field's mark, leaving the field checks it again.
            binding.name.doAfterTextChanged {
                if (updating) return@doAfterTextChanged
                model.profile?.name = it?.toString().orEmpty()
                markDirty()
                model.nameError = ""
                bindErrors()
            }
            binding.url.doAfterTextChanged {
                if (updating) return@doAfterTextChanged
                model.profile?.remote_url = it?.toString().orEmpty()
                markDirty()
                model.urlError = ""
                bindErrors()
            }
            binding.name.setOnFocusChangeListener { _, focused ->
                val p = model.profile
                if (!focused && p != null) {
                    model.nameError = nameProblem(p)
                    bindErrors()
                }
            }
            binding.url.setOnFocusChangeListener { _, focused ->
                val p = model.profile
                if (!focused && p != null) {
                    model.urlError = urlProblem(p)
                    bindErrors()
                }
            }
            binding.autoUpdate.setOnCheckedChangeListener { _, checked ->
                if (updating) return@setOnCheckedChangeListener
                model.profile?.auto_update = checked
                markDirty()
            }
            binding.fetch.setHapticClickListener { fetch() }
        }

        fun bind() {
            val p = model.profile ?: return
            updating = true
            if (binding.name.text?.toString() != p.name) binding.name.setText(p.name)
            renderSelection(p.default_outbound_id)
            binding.remoteGroup.isVisible = p.is_remote
            if (binding.url.text?.toString() != p.remote_url) binding.url.setText(p.remote_url)
            binding.autoUpdate.isChecked = p.auto_update
            updating = false
            // A shown mark follows a value set from code, e.g. the name a fetch filled in.
            if (model.nameError.isNotEmpty()) model.nameError = nameProblem(p)
            if (model.urlError.isNotEmpty()) model.urlError = urlProblem(p)
            bindErrors()
            bindRemoteState()
            bindReadOnly(p)
        }

        fun bindErrors() {
            binding.nameLayout.showError(model.nameError)
            binding.urlLayout.showError(model.urlError)
        }

        /** A desktop raw profile is shown, never edited. */
        private fun bindReadOnly(p: RouteProfile) {
            binding.name.isEnabled = !p.is_raw
            binding.quickTools.isVisible = !p.is_raw
            binding.presets.isVisible = RoutePresets.editable(p)
            for (i in 0 until binding.defaultOutbound.childCount) binding.defaultOutbound.getChildAt(i).isEnabled = !p.is_raw
        }

        fun bindRemoteState() {
            val p = model.profile ?: return
            binding.lastUpdate.text = if (p.remote_last_update > 0) {
                getString(R.string.route_profile_last_update, RouteTexts.dateTime(this@RouteProfileActivity, p.remote_last_update))
            } else {
                getString(R.string.route_profile_never_updated)
            }
            binding.fetch.isEnabled = !model.fetching
            binding.fetch.setText(if (model.fetching) R.string.route_profile_fetching else R.string.route_profile_fetch)
            binding.warnings.isVisible = model.warnings.isNotEmpty()
            binding.warnings.text = model.warnings.joinToString("\n")
        }
    }

    /**
     * RouteDnsEditor (RouteDnsEditor.cpp), the desktop editor's DNS tab. While the global settings apply, the fields
     * give way to the global servers in one line instead of showing them disabled.
     */
    private inner class DnsAdapter : RecyclerView.Adapter<DnsHolder>() {
        var holder: DnsHolder? = null

        override fun getItemCount() = if (model.profile == null || model.profile?.is_raw == true) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            DnsHolder(LayoutRouteDnsBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: DnsHolder, position: Int) {
            this.holder = holder
            holder.bind()
        }
    }

    private inner class DnsHolder(val binding: LayoutRouteDnsBinding) : RecyclerView.ViewHolder(binding.root) {
        private var updating = false
        private val finalChips: Map<Int, String>

        init {
            binding.dnsToggle.background = roundedRouteSurface(FlowExit.PROXY.color(this@RouteProfileActivity), 14)
            binding.dnsToggle.setHapticClickListener(HapticHelper.HapticKind.HEADER) {
                model.dnsExpanded = !model.dnsExpanded
                showFields()
            }
            val entries = resources.getStringArray(R.array.dns_final_out_entries)
            val values = resources.getStringArray(R.array.dns_final_out_values)
            binding.finalAuto.text = entries[0]
            binding.finalRemote.text = entries[1]
            binding.finalDirect.text = entries[2]
            finalChips = mapOf(
                R.id.final_auto to values[0],
                R.id.final_remote to values[1],
                R.id.final_direct to values[2],
            )

            binding.mode.setOnCheckedChangeListener { _, id ->
                if (!updating) setCustomDns(id == R.id.mode_custom)
            }
            bindServer(binding.remoteDnsLayout, binding.remoteDns, model.remoteSuggestions, remote = true)
            bindServer(binding.directDnsLayout, binding.directDns, model.directSuggestions, remote = false)
            binding.remoteDnsDisableIpv6.onToggle { dns, on -> dns.copy(remoteDnsDisableIpv6 = on) }
            binding.directDnsDisableIpv6.onToggle { dns, on -> dns.copy(directDnsDisableIpv6 = on) }
            binding.enableDnsRouting.onToggle { dns, on -> dns.copy(enableDnsRouting = on) }
            binding.enableFakedns.onToggle { dns, on -> dns.copy(fakeDns = on) }
            binding.fakeipDisableIpv6.onToggle { dns, on -> dns.copy(fakeIpDisableIpv6 = on) }
            binding.finalOut.setOnCheckedStateChangeListener { _, ids ->
                if (updating) return@setOnCheckedStateChangeListener
                val value = ids.firstOrNull()?.let { finalChips[it] } ?: return@setOnCheckedStateChangeListener
                editDns { it.copy(dnsFinalOut = value) }
            }
            // The desktop's tooltips.
            TooltipCompat.setTooltipText(binding.remoteDnsDisableIpv6, getString(R.string.dns_disable_ipv6_sum))
            TooltipCompat.setTooltipText(binding.directDnsDisableIpv6, getString(R.string.dns_disable_ipv6_sum))
            TooltipCompat.setTooltipText(binding.enableDnsRouting, getString(R.string.dns_routing_message))
            TooltipCompat.setTooltipText(binding.enableFakedns, getString(R.string.fakedns_message))
            TooltipCompat.setTooltipText(binding.fakeipDisableIpv6, getString(R.string.fakeip_disable_ipv6_sum))
        }

        private fun bindServer(layout: TextInputLayout, field: AutoCompleteTextView, suggestions: List<String>, remote: Boolean) {
            DnsServerSuggestions.attach(layout, field, suggestions)
            field.doAfterTextChanged {
                if (updating) return@doAfterTextChanged
                val text = it?.toString().orEmpty()
                editDns { dns -> if (remote) dns.copy(remoteDns = text) else dns.copy(directDns = text) }
                if (remote) model.remoteDnsError = "" else model.directDnsError = ""
                bindErrors()
            }
            field.setOnFocusChangeListener { _, focused ->
                if (focused || !model.dnsCustom) return@setOnFocusChangeListener
                val problem = dnsServerProblem(field.text.toString())
                if (remote) model.remoteDnsError = problem else model.directDnsError = problem
                bindErrors()
            }
        }

        private fun CompoundButton.onToggle(change: (RouteDns, Boolean) -> RouteDns) {
            setOnCheckedChangeListener { _, checked ->
                if (updating) return@setOnCheckedChangeListener
                editDns { change(it, checked) }
                bindMode()
            }
        }

        fun bind() {
            val draft = model.dnsDraft ?: return
            updating = true
            binding.mode.check(if (model.dnsCustom) R.id.mode_custom else R.id.mode_global)
            if (binding.remoteDns.text.toString() != draft.remoteDns) binding.remoteDns.setText(draft.remoteDns, false)
            binding.remoteDnsDisableIpv6.isChecked = draft.remoteDnsDisableIpv6
            if (binding.directDns.text.toString() != draft.directDns) binding.directDns.setText(draft.directDns, false)
            binding.directDnsDisableIpv6.isChecked = draft.directDnsDisableIpv6
            binding.finalOut.check(finalChips.entries.firstOrNull { it.value == draft.dnsFinalOut }?.key ?: R.id.final_remote)
            binding.enableDnsRouting.isChecked = draft.enableDnsRouting
            binding.enableFakedns.isChecked = draft.fakeDns
            binding.fakeipDisableIpv6.isChecked = draft.fakeIpDisableIpv6
            updating = false
            bindMode()
            bindErrors()
        }

        /** RouteDnsEditor::syncState. */
        private fun showFields() {
            binding.dnsDetails.isVisible = model.dnsExpanded
            binding.dnsToggle.setText(if (model.dnsCustom) R.string.route_flow_custom else R.string.route_flow_global)
            binding.dnsToggle.setCompoundDrawablesRelativeWithIntrinsicBounds(
                R.drawable.ic_action_dns, 0,
                if (model.dnsExpanded) R.drawable.ic_baseline_expand_less_24 else R.drawable.ic_baseline_expand_more_24, 0)
        }

        fun bindMode() {
            showFields()
            val custom = model.dnsCustom
            binding.fields.isVisible = custom
            binding.globalServers.isVisible = !custom
            binding.objectNote.isVisible = !custom && model.dnsObject
            model.dnsGlobal?.let { binding.globalServers.text = getString(R.string.route_dns_global_servers, it.remoteDns, it.directDns) }
            binding.fakeipDisableIpv6.isEnabled = model.dnsDraft?.fakeDns == true
        }

        fun bindErrors() {
            if (model.remoteDnsError.isNotEmpty() || model.directDnsError.isNotEmpty()) {
                model.dnsExpanded = true
                showFields()
            }
            binding.remoteDnsLayout.showError(model.remoteDnsError)
            binding.directDnsLayout.showError(model.directDnsError)
        }
    }

    /** The desktop raw route, read-only, or a note on the desktop endpoints Android does not run. */
    private inner class RawAdapter : RecyclerView.Adapter<RawHolder>() {
        override fun getItemCount(): Int {
            val p = model.profile ?: return 0
            return if (p.is_raw || p.endpointCount() > 0) 1 else 0
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            RawHolder(LayoutRouteRawBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: RawHolder, position: Int) {
            val p = model.profile ?: return
            holder.binding.notice.text = if (p.is_raw) {
                getString(R.string.route_raw_notice)
            } else {
                resources.getQuantityString(R.plurals.route_endpoints_notice, p.endpointCount(), p.endpointCount())
            }
            holder.binding.rawScroll.isVisible = p.is_raw
            holder.binding.rawRoute.text = if (p.is_raw) p.raw_route else ""
        }
    }

    private class RawHolder(val binding: LayoutRouteRawBinding) : RecyclerView.ViewHolder(binding.root)

    private inner class TitleAdapter : RecyclerView.Adapter<TitleHolder>() {
        override fun getItemCount() = if (model.profile == null || model.profile?.is_raw == true) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            TitleHolder(LayoutRouteRulesTitleBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: TitleHolder, position: Int) {
            holder.binding.title.text = getString(R.string.route_profile_rules, model.profile?.rules?.size ?: 0)
        }
    }

    private class TitleHolder(val binding: LayoutRouteRulesTitleBinding) : RecyclerView.ViewHolder(binding.root)

    private inner class RulesAdapter : RecyclerView.Adapter<RuleHolder>(), UndoSnackbarManager.Interface<RouteRule> {

        override fun getItemCount() = model.profile?.rules?.size ?: 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            RuleHolder(LayoutRouteRuleItemBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: RuleHolder, position: Int) {
            holder.bind(model.profile!!.rules[position])
        }

        fun rebind() = notifyItemRangeChanged(0, itemCount, IN_PLACE)

        override fun undo(actions: List<Pair<Int, RouteRule>>) {
            val rules = model.profile?.rules ?: return
            for ((index, rule) in actions) {
                val at = index.coerceIn(0, rules.size)
                rules.add(at, rule)
                notifyItemInserted(at)
            }
            countChanged()
            markDirty()
            if (selecting) showSelection()
        }

        override fun commit(actions: List<Pair<Int, RouteRule>>) {
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private inner class RuleHolder(val binding: LayoutRouteRuleItemBinding) : RecyclerView.ViewHolder(binding.root) {
        private val surface = binding.root.cardBackgroundColor.defaultColor

        init {
            binding.root.setHapticClickListener {
                val index = bindingAdapterPosition
                val rule = model.profile?.rules?.getOrNull(index) ?: return@setHapticClickListener
                if (selecting) toggleSelected(rule) else editRule(index)
            }
            binding.root.setOnLongClickListener {
                val rule = model.profile?.rules?.getOrNull(bindingAdapterPosition)
                // The drag handle held still is a long press too.
                if (rule == null || drag != null) return@setOnLongClickListener false
                toggleSelected(rule)
                true
            }
            binding.dragHandle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) touchHelper.startDrag(this)
                false
            }
            // RouteItem.cpp:274-283: restyled in place, the list is not rebuilt.
            binding.ruleEnabled.setOnClickListener {
                val rule = model.profile?.rules?.getOrNull(bindingAdapterPosition) ?: return@setOnClickListener
                HapticHelper.switchChanged(binding.ruleEnabled, binding.ruleEnabled.isChecked)
                rule.disabled = !binding.ruleEnabled.isChecked
                markDirty()
                bindDisabled(rule)
            }
        }

        fun bind(rule: RouteRule) {
            binding.ruleName.text = rule.name
            binding.ruleAction.text = RouteTexts.ruleAction(this@RouteProfileActivity, rule, model.servers)
            binding.ruleSummary.text = RouteTexts.ruleConditions(this@RouteProfileActivity, rule, model.appLabels)
            binding.ruleEnabled.visibility = when {
                selecting -> View.GONE
                rule.switchable -> View.VISIBLE
                else -> View.INVISIBLE
            }
            binding.ruleEnabled.isChecked = !rule.disabled
            bindDisabled(rule)
            bindIssues(ruleIssues(rule))
            bindSelected(rule)
        }

        private fun bindSelected(rule: RouteRule) {
            val picked = rule in model.selected
            binding.selectCheck.isVisible = selecting
            binding.selectCheck.isChecked = picked
            binding.root.isSelected = picked
            binding.root.setCardBackgroundColor(if (picked) pickedSurface(surface) else surface)
            binding.root.alpha = if (drag?.carries(rule) == true) DISABLED_ALPHA else 1f
        }

        /** routeItemShowDisabled: a disabled rule is muted and says what that means. */
        private fun bindDisabled(rule: RouteRule) {
            val disabled = rule.disabled && rule.switchable
            val alpha = if (disabled) DISABLED_ALPHA else 1f
            binding.ruleName.alpha = alpha
            binding.ruleAction.alpha = alpha
            binding.ruleSummary.alpha = alpha
            binding.ruleDisabled.isVisible = disabled
        }

        /** RouteItem::applyRuleMarks: the worst issue's icon, and that issue in its colour. */
        private fun bindIssues(issues: List<RuleIssue>) {
            val first = issues.firstOrNull { it.severity == Severity.Error } ?: issues.firstOrNull()
            binding.issueIcon.isVisible = first != null
            binding.ruleIssue.isVisible = first != null
            if (first == null) return
            val color = ValidationForm.colorOf(this@RouteProfileActivity, first.severity)
            binding.issueIcon.setImageResource(
                if (first.severity == Severity.Error) R.drawable.ic_json_error else R.drawable.ic_baseline_warning_24
            )
            binding.issueIcon.setColorFilter(color)
            var text = RouteRuleChecks.describe(this@RouteProfileActivity, first)
            if (issues.size > 1) text += " " + resources.getQuantityString(R.plurals.validation_import_more, issues.size - 1, issues.size - 1)
            binding.ruleIssue.text = text
            binding.ruleIssue.setTextColor(color)
        }
    }

    private inner class TouchCallback : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.START or ItemTouchHelper.END
    ) {
        override fun isLongPressDragEnabled() = false

        override fun getDragDirs(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) =
            if (viewHolder is RuleHolder) super.getDragDirs(recyclerView, viewHolder) else 0

        override fun getSwipeDirs(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) =
            if (viewHolder is RuleHolder && !selecting) super.getSwipeDirs(recyclerView, viewHolder) else 0

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (actionState != ItemTouchHelper.ACTION_STATE_DRAG || viewHolder == null) return
            // The rule dropped last may still be gliding into place.
            drag?.let(::endDrag)
            val index = viewHolder.bindingAdapterPosition
            val rule = model.profile?.rules?.getOrNull(index) ?: return
            drag = Drag(viewHolder, rule, index, if (rule in model.selected) selectedRules() else emptyList())
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            val ended = drag?.takeIf { it.holder === viewHolder } ?: return
            // Called during a layout when the dragged row is detached, and rows cannot be notified then.
            if (recyclerView.isComputingLayout) recyclerView.post { endDrag(ended) } else endDrag(ended)
        }

        override fun onMove(
            recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            target: RecyclerView.ViewHolder,
        ): Boolean {
            if (target !is RuleHolder) return false
            val rules = model.profile?.rules ?: return false
            val from = viewHolder.bindingAdapterPosition
            val to = target.bindingAdapterPosition
            if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
            rules.add(to, rules.removeAt(from))
            rulesAdapter.notifyItemMoved(from, to)
            markDirty()
            drag?.takeIf { !it.moved }?.let {
                it.moved = true
                if (it.block.size > 1) rulesAdapter.rebind()
            }
            return true
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
            val index = viewHolder.bindingAdapterPosition
            if (index != RecyclerView.NO_POSITION) removeRules(listOf(index))
        }
    }
}
