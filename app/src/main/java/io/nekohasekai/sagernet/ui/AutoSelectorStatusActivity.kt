package io.nekohasekai.sagernet.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.LinearLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.nekohasekai.sagernet.databinding.LayoutSelectorChoiceBinding
import io.nekohasekai.sagernet.databinding.LayoutSelectorSheetBinding
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorClient
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorProfiles
import io.nekohasekai.sagernet.bg.autoselector.AutoSelectorStatus
import io.nekohasekai.sagernet.bg.test.TestSpec
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.SettingsMapper
import io.nekohasekai.sagernet.databinding.LayoutAutoSelectorHeaderBinding
import io.nekohasekai.sagernet.databinding.LayoutAutoSelectorMemberBinding
import io.nekohasekai.sagernet.databinding.LayoutAutoSelectorStatusBinding
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.dp2pxf
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.outbound.config.AutoSelectorPlanner
import io.nekohasekai.sagernet.ui.profile.ProfileSettingsActivity
import io.nekohasekai.sagernet.ui.profile.profileSettingsIntent
import io.nekohasekai.sagernet.ui.profiles.ProfilesDbWatcher
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.test.TestFailure
import io.nekohasekai.sagernet.ui.test.TestSessionClient
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.applyListInsets
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Auto Selector Stats (DialogAutoSelector, dialog_auto_selector.cpp): the headline, detail and footer of the running
 * selector, the core's member table in rank order with the selected and pinned ones marked, and Use this profile /
 * Back to automatic / Check all now. Without a running selector the last build is listed with its URL-test results.
 */
class AutoSelectorStatusActivity : ThemedActivity(), SagerConnection.Callback {

    companion object {
        const val EXTRA_SELECTOR_ID = "selectorId"
        private const val STATE_ONLY_PROBLEMS = "onlyProblems"
        private const val STATE_SORT_MODE = "sortMode"
        private const val PREFS_NAME = "autosel_status_prefs"
        private const val PREF_SORT_MODE = "sort_mode"

        private const val SORT_LATENCY = 0
        private const val SORT_RANK = 1
        private const val SORT_NAME = 2
        private const val SORT_STATUS = 3

        /** The service's poll interval while the screen is on. */
        private const val TICK_MS = 2_000L

        fun intent(context: Context, selectorId: Long): Intent =
            Intent(context, AutoSelectorStatusActivity::class.java).putExtra(EXTRA_SELECTOR_ID, selectorId)
    }

    private class Stored(val name: String, val check: TestSpec, val pinnedId: Long) {
        val candidates = check.profileIds.toList()
    }

    private var checkStarted = 0L
    private val preferredGroup by lazy { intent.getLongExtra(SmartConnectHelper.EXTRA_GROUP, DataStore.currentGroupId()) }

    private class Row(
        val id: Long,
        val rank: Int,
        val name: String,
        val selected: Boolean,
        val pinned: Boolean,
        /** The core's member while the selector runs, null for an offline candidate. */
        val member: AutoSelectorStatus.Member?,
        val profile: ProxyEntity?,
    ) {
        val hasProblem: Boolean
            get() = member?.hasProblem ?: (profile?.isUnavailable() == true)
    }

    private lateinit var binding: LayoutAutoSelectorStatusBinding
    private lateinit var header: LayoutAutoSelectorHeaderBinding
    private val connection = SagerConnection(SagerConnection.CONNECTION_ID_AUTO_SELECTOR, true)
    private val adapter = MemberAdapter()
    private val reloads = Channel<Unit>(Channel.CONFLATED)

    private val editor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.data?.getBooleanExtra(ProfileSettingsActivity.EXTRA_RESTART_NEEDED, false) == true) needReload()
    }

    private var selectorId = -1L
    private var onlyProblems = false
    private var sortMode = SORT_LATENCY
    private var status = AutoSelectorStatus.IDLE
    private var stored: Stored? = null
    private var profiles: Map<Long, ProxyEntity> = emptyMap()

    /** The ids [profiles] holds; null after a database change. */
    private var profileIds: List<Long>? = null
    private var storedStale = true
    private var shownNoticeAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = LayoutAutoSelectorStatusBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(findViewById(R.id.toolbar))
        supportActionBar?.apply {
            setTitle(R.string.smart_connect_title)
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.baseline_arrow_back_24)
        }
        onlyProblems = savedInstanceState?.getBoolean(STATE_ONLY_PROBLEMS) ?: false
        sortMode = savedInstanceState?.getInt(STATE_SORT_MODE)
            ?: getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getInt(PREF_SORT_MODE, SORT_LATENCY)
        val current = AutoSelectorClient.status.value
        selectorId = intent.getLongExtra(EXTRA_SELECTOR_ID, -1L).takeIf { it > 0 } ?: current.selectorId
        // A notice from before the screen opened is not news.
        shownNoticeAt = current.noticeAtMs

        checkStarted = savedInstanceState?.getLong("checkStarted") ?: 0L
        binding.list.layoutManager = LinearLayoutManager(this)
        // Let the summary scroll with the results on short screens and at large font sizes.
        header = LayoutAutoSelectorHeaderBinding.inflate(layoutInflater, binding.list, false)
        val summary = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = 1
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                object : RecyclerView.ViewHolder(header.root) {}
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
        }
        binding.list.adapter = ConcatAdapter(summary, adapter)
        binding.list.itemAnimator = null
        binding.list.applyListInsets()
        ExpressiveSettingsHelper.styleExpressiveCard(header.headerCard, cornerRadiusDp = 20f)
        ExpressiveSettingsHelper.styleOutlinedButton(header.pickFastest)
        ExpressiveSettingsHelper.styleOutlinedButton(header.automatic)
        ExpressiveSettingsHelper.stylePrimaryButton(header.recheck)
        val accent = readableAccentColor()
        header.progress.setIndicatorColor(accent)
        header.progress.trackColor = ColorUtils.setAlphaComponent(accent, 44)
        val config = resources.configuration
        if (config.screenWidthDp / config.fontScale < 375) {
            header.summaryRow.orientation = android.widget.LinearLayout.VERTICAL
            header.summaryText.layoutParams = android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        header.recheck.setOnClickListener { checkAll() }
        header.selectorName.setOnClickListener { showSelectorSheet(picking = true) }
        header.clearProblems.setOnClickListener {
            onlyProblems = false
            render()
        }
        header.useSelector.setOnClickListener {
            lifecycleScope.launch {
                val entity = withContext(Dispatchers.IO) { ProfileManager.getProfile(selectorId) } ?: return@launch
                SmartConnectHelper.activateSelector(this@AutoSelectorStatusActivity, entity)
                storedStale = true
                reloads.trySend(Unit)
            }
        }
        header.pickFastest.setOnClickListener {
            val fastest = rows()
                .filter { it.member != null && it.member.isUsable && it.member.averageMs > 0 }
                .minByOrNull { it.member!!.averageMs }
            if (fastest == null) {
                snackbar(R.string.autosel_no_measured_fastest).show()
            } else if (fastest.selected) {
                snackbar(getString(R.string.autosel_already_fastest, fastest.name, fastest.member!!.averageMs)).show()
            } else {
                withService { it.autoSelectorSelect(fastest.id) }
            }
        }
        header.automatic.setOnClickListener { withService { it.autoSelectorSelect(-1) } }
        connection.connect(this, this)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Nothing watched the database while the screen was stopped.
                storedStale = true
                launch {
                    TestSessionClient.state.collect { test ->
                        if (checkStarted == 0L) return@collect
                        if (test.startedAt != checkStarted || !test.running) {
                            if (test.startedAt == checkStarted && test.failure != TestFailure.NONE) {
                                snackbar(when (test.failure) {
                                    TestFailure.EMPTY -> R.string.test_panel_failure_empty
                                    TestFailure.BUSY -> R.string.test_panel_failure_busy
                                    TestFailure.CORE_DIED -> R.string.test_panel_failure_core_died
                                    else -> R.string.test_panel_failure_unreachable
                                }).show()
                            }
                            checkStarted = 0L
                            storedStale = true
                            reloads.trySend(Unit)
                        }
                        render()
                    }
                }
                launch { AutoSelectorClient.status.collect { onStatus(it) } }
                launch {
                    while (true) {
                        reloads.trySend(Unit)
                        delay(TICK_MS)
                    }
                }
                ProfilesDbWatcher(onProfiles = {
                    storedStale = true
                    reloads.trySend(Unit)
                }, onGroups = {
                    storedStale = true
                    reloads.trySend(Unit)
                }).start(this)
                for (signal in reloads) {
                    load()
                    render()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("checkStarted", checkStarted)
        outState.putBoolean(STATE_ONLY_PROBLEMS, onlyProblems)
        outState.putInt(STATE_SORT_MODE, sortMode)
    }

    override fun onDestroy() {
        optionsSheet?.dismiss()
        connection.disconnect(this)
        super.onDestroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.auto_selector_status_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != R.id.action_selector_options) return super.onOptionsItemSelected(item)
        showSelectorSheet(picking = false)
        return true
    }

    private fun editCurrentProfile() {
        val id = selectorId
        lifecycleScope.launch {
            val profile = withContext(Dispatchers.IO) { ProfileManager.getProfile(id) }
            if (profile != null) editor.launch(profile.profileSettingsIntent(this@AutoSelectorStatusActivity, false))
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun snackbarInternal(text: CharSequence): Snackbar = Snackbar.make(binding.root, text, Snackbar.LENGTH_LONG)

    // ------------------------------------------------------------------------------------------------ service

    override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
        reloads.trySend(Unit)
    }

    override fun onServiceConnected(service: ISagerNetService) = Unit

    override fun onBinderDied() {
        connection.disconnect(this)
        connection.connect(this, this)
    }

    private var optionsSheet: BottomSheetDialog? = null

    private fun showSelectorSheet(picking: Boolean) {
        if (optionsSheet != null) return
        val dialog = BottomSheetDialog(this)
        val sheet = LayoutSelectorSheetBinding.inflate(layoutInflater)
        optionsSheet = dialog
        dialog.setContentView(sheet.root)
        dialog.setOnDismissListener { optionsSheet = null }
        sheet.closeSheet.setOnClickListener { dialog.dismiss() }
        sheet.sheetTitle.text = if (picking) getString(R.string.selector_profiles)
            else AutoSelectorTexts.shortName(stored?.name.orEmpty()).ifBlank { getString(R.string.smart_connect_title) }
        sheet.resultOptions.isVisible = !picking
        sheet.profileChoices.isVisible = picking
        val config = resources.configuration
        if (config.screenWidthDp / config.fontScale < 360) {
            sheet.profileActions.orientation = LinearLayout.VERTICAL
            for (button in listOf(sheet.editProfile, sheet.createProfile)) {
                button.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
        }
        sheet.editProfile.isEnabled = stored != null && checkStarted == 0L
        sheet.editProfile.setOnClickListener {
            dialog.dismiss()
            editCurrentProfile()
        }
        sheet.createProfile.setOnClickListener {
            dialog.dismiss()
            SmartConnectHelper.openCreateEditor(this, preferredGroup)
        }
        if (picking) {
            lifecycleScope.launch {
                val snap = withContext(Dispatchers.IO) { runCatching { SmartConnectHelper.loadSnapshot(preferredGroup) } }
                    .onFailure { Logs.w(it) }.getOrNull()
                if (optionsSheet !== dialog) return@launch
                if (snap == null) {
                    dialog.dismiss()
                    snackbar(R.string.autosel_preview_failed).show()
                    return@launch
                }
                for (entity in snap.selectors) {
                    val row = LayoutSelectorChoiceBinding.inflate(layoutInflater, sheet.profileChoices, false)
                    val choice = AutoSelectorTexts.choice(entity.id, snap.selectedSelectorId, selectorId)
                    val selected = choice.selected
                    val group = snap.groupNames[entity.groupId].orEmpty()
                    row.profileName.text = AutoSelectorTexts.shortName(entity.displayName())
                    row.profileGroup.text = getString(R.string.selector_group_label, group)
                    if (selected) {
                        row.indicator.setImageResource(R.drawable.ic_baseline_check_circle_24)
                        row.profileGroup.text = getString(R.string.smart_connect_badge_selected) + " · " + group
                    }
                    row.root.isSelected = selected
                    row.root.strokeColor = Theme.resolveCardStrokeColor(this@AutoSelectorStatusActivity, selected)
                    row.root.strokeWidth = Theme.resolveCardStrokeWidthPx(this@AutoSelectorStatusActivity, selected).roundToInt()
                    row.root.setCardBackgroundColor(resolveThemeColor(this@AutoSelectorStatusActivity,
                        if (selected) com.google.android.material.R.attr.colorSecondaryContainer
                        else com.google.android.material.R.attr.colorSurfaceContainerHigh))
                    if (!choice.open && !choice.activate) {
                        row.root.isClickable = false
                    } else {
                        row.root.setOnClickListener {
                            dialog.dismiss()
                            selectFromSheet(entity)
                        }
                    }
                    sheet.profileChoices.addView(row.root)
                }
            }
        } else {
            val modes = mapOf(
                sheet.orderLatency.id to SORT_LATENCY, sheet.orderRank.id to SORT_RANK,
                sheet.orderName.id to SORT_NAME, sheet.orderStatus.id to SORT_STATUS,
            )
            sheet.sortOptions.check(modes.entries.firstOrNull { it.value == sortMode }?.key ?: sheet.orderLatency.id)
            sheet.sortOptions.setOnCheckedStateChangeListener { _, ids ->
                val mode = ids.firstOrNull()?.let(modes::get) ?: return@setOnCheckedStateChangeListener
                sortMode = mode
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(PREF_SORT_MODE, mode).apply()
                render()
                binding.list.scrollToPosition(0)
            }
            sheet.problemsOnly.text = getString(R.string.selector_problem_count, rows().count { it.hasProblem })
            sheet.problemsOnly.isChecked = onlyProblems
            sheet.problemsOnly.setOnCheckedChangeListener { _, checked ->
                onlyProblems = checked
                render()
                binding.list.scrollToPosition(0)
            }
        }
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.show()
    }

    private fun selectFromSheet(entity: ProxyEntity) {
        val choice = AutoSelectorTexts.choice(entity.id, DataStore.selectedProxy, selectorId)
        if (choice.activate) {
            SmartConnectHelper.activateSelector(this, entity)
            storedStale = true
            reloads.trySend(Unit)
        }
        if (choice.open) {
            startActivity(Companion.intent(this, entity.id).putExtra(SmartConnectHelper.EXTRA_GROUP, preferredGroup))
            finish()
        }
    }

    private fun checkAll() {
        val test = TestSessionClient.state.value
        if (checkStarted != 0L && test.startedAt == checkStarted && test.running) {
            TestSessionClient.stop()
            return
        }
        if (liveFor(status)) {
            withService { it.autoSelectorRecheck() }
            return
        }
        val spec = stored?.check ?: return
        if (spec.profileIds.isEmpty()) {
            snackbar(R.string.autosel_error_no_members).show()
        } else if (TestSessionClient.start(spec)) {
            checkStarted = TestSessionClient.state.value.startedAt
            render()
        } else {
            snackbar(R.string.profiles_test_busy).show()
        }
    }

    private fun withService(action: (ISagerNetService) -> Unit) {
        val service = connection.service
        if (service == null) {
            snackbar(R.string.autosel_stats_not_running).show()
            return
        }
        runOnDefaultDispatcher {
            try {
                action(service)
            } catch (e: Exception) {
                Logs.w(e)
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ data

    /** The live build of this selector, when it is the one running. */
    private fun liveFor(status: AutoSelectorStatus) =
        status.active && status.selectorId == selectorId && status.members.isNotEmpty()

    /** The client's status (no member table): the notice, the selector to show, and a reload. */
    private fun onStatus(next: AutoSelectorStatus) {
        if (selectorId <= 0 && next.selectorId > 0) {
            selectorId = next.selectorId
            storedStale = true
        }
        if (next.notice.isNotEmpty() && next.noticeAtMs > shownNoticeAt) {
            shownNoticeAt = next.noticeAtMs
            snackbar(next.notice).show()
        }
        reloads.trySend(Unit)
    }

    private suspend fun load() {
        val id = selectorId
        status = pull(id)
        if (storedStale && (checkStarted == 0L || stored == null)) {
            storedStale = false
            profileIds = null
            withContext(Dispatchers.IO) {
                runCatching {
                    AutoSelectorProfiles.load(id)?.let {
                        val planner = AutoSelectorPlanner(SettingsMapper.selectorStore(), buildContext = SettingsMapper.buildContext())
                        Stored(it.displayName(), selectorCheckSpec(id, it, planner), it.pinnedID)
                    }
                }
            }.onSuccess { stored = it }.onFailure { Logs.w(it) }
        }
        val ids = if (liveFor(status)) status.members.map { it.id } else stored?.candidates.orEmpty()
        if (ids == profileIds) return
        withContext(Dispatchers.IO) { runCatching { ProfileManager.getProfiles(ids).associateBy { it.id } } }
            .onSuccess {
                profiles = it
                profileIds = ids
            }
            .onFailure { Logs.w(it) }
    }

    /** The status with the member table the callbacks leave out, while this selector is the one running. */
    private suspend fun pull(id: Long): AutoSelectorStatus {
        val current = AutoSelectorClient.status.value
        val service = connection.service
        if (!current.active || current.selectorId != id || service == null) return current
        return withContext(Dispatchers.IO) {
            try {
                AutoSelectorStatus.parse(service.autoSelectorStatus(true))
            } catch (e: Exception) {
                Logs.w(e)
                current
            }
        }
    }

    private fun rows(): List<Row> {
        val status = status
        if (liveFor(status)) {
            return status.members.map { member ->
                Row(
                    id = member.id,
                    rank = member.rank,
                    name = member.name.ifEmpty { profiles[member.id]?.displayName() ?: member.tag },
                    selected = member.selected,
                    pinned = member.id == status.pinnedId,
                    member = member,
                    profile = profiles[member.id],
                )
            }
        }
        val stored = stored ?: return emptyList()
        return stored.candidates.mapIndexed { index, id ->
            Row(id, index + 1, profiles[id]?.displayName() ?: "#$id", false, id == stored.pinnedId, null, profiles[id])
        }
    }

    // ------------------------------------------------------------------------------------------------ screen

    private fun latencyMsOf(row: Row): Int {
        val m = row.member
        if (m != null) return m.averageMs.takeIf { it > 0 } ?: Int.MAX_VALUE
        val p = row.profile
        if (p != null && p.latency > 0) return p.latency
        return Int.MAX_VALUE
    }

    private fun statusBucketOf(row: Row): Int = when {
        row.selected -> 0
        row.member?.state == AutoSelectorStatus.STATE_OK -> 1
        row.member?.state == AutoSelectorStatus.STATE_DEGRADED -> 2
        row.member == null && (row.profile?.latency ?: 0) > 0 -> 1
        row.member?.state == AutoSelectorStatus.STATE_UNTESTED || row.member == null -> 3
        row.member.state == AutoSelectorStatus.STATE_SUSPECT -> 4
        row.member.state == AutoSelectorStatus.STATE_COOLDOWN -> 5
        else -> 6
    }

    private fun sortRows(rows: List<Row>): List<Row> = when (sortMode) {
        SORT_RANK -> rows
        SORT_NAME -> rows.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        SORT_STATUS -> rows.sortedWith(
            compareBy<Row> { statusBucketOf(it) }
                .thenBy { latencyMsOf(it) }
                .thenBy { it.rank }
        )
        else -> rows.sortedWith(
            compareBy<Row> { latencyMsOf(it) }
                .thenBy { statusBucketOf(it) }
                .thenBy { it.rank }
        )
    }

    private fun render() {
        val status = status
        val live = liveFor(status)
        val ours = status.active && status.selectorId == selectorId
        val stored = stored
        val all = sortRows(rows())
        val test = TestSessionClient.state.value
        val checking = checkStarted != 0L && test.startedAt == checkStarted && test.running
        val name = if (ours) status.selectorName else stored?.name.orEmpty()
        header.selectorName.text = AutoSelectorTexts.shortName(name).ifBlank { getString(R.string.smart_connect_title) }
        val selected = stored != null && DataStore.selectedProxy == selectorId
        header.selectorName.contentDescription = getString(R.string.selector_choose) + ", " + header.selectorName.text
        header.selectorName.isSelected = selected
        header.headerCard.strokeColor = Theme.resolveCardStrokeColor(this, selected = selected)
        header.headerCard.strokeWidth = Theme.resolveCardStrokeWidthPx(this, selected = selected).roundToInt()
        header.useSelector.isVisible = stored != null && !selected
        header.useSelector.isEnabled = !checking
        header.selectorName.isEnabled = !checking
        val latencies = all.map(::latencyMsOf).filter { it != Int.MAX_VALUE }
        header.metrics.isVisible = all.isNotEmpty() && !checking
        header.best.text = latencies.minOrNull()?.let { getString(R.string.autosel_ms, it) } ?: "—"
        val responding = if (live) status.membersAlive else all.count {
            val latency = it.profile?.latency ?: 0
            latency > 0 || latency == ProxyEntity.LATENCY_CONNECT_ONLY
        }
        header.reachable.text = getString(R.string.selector_fraction, responding, all.size)

        header.best.contentDescription = getString(R.string.selector_best) + " " + header.best.text
        header.reachable.contentDescription = getString(R.string.selector_reachable) + " " + header.reachable.text
        header.headline.text = when {
            checking -> getString(R.string.selector_testing, test.done, stored?.candidates?.size ?: test.total)
            ours -> AutoSelectorTexts.summary(this, status)
            selected -> getString(R.string.selector_saved_selected)
            else -> getString(R.string.autosel_stats_not_running)
        }
        val detail = when {
            checking -> null
            live -> AutoSelectorTexts.detail(this, status)
            ours || stored == null -> null
            all.isEmpty() -> getString(R.string.autosel_error_no_members)
            else -> null
        }
        header.detail.text = detail
        header.detail.isVisible = !detail.isNullOrEmpty()
        val footer = if (live) footer(status) else ""
        header.footer.text = footer
        header.footer.isVisible = footer.isNotEmpty()
        val measuring = ours && status.phase == AutoSelectorStatus.PHASE_MEASURING
        header.progress.isVisible = measuring || checking
        header.recheck.isVisible = checking || live || (!ours && all.isNotEmpty())
        header.recheck.isEnabled = if (checking) !test.stopping else !measuring
        header.recheck.setText(if (checking) R.string.test_panel_stop else R.string.autosel_check_all)
        header.recheck.setIconResource(if (checking) R.drawable.ic_navigation_close else R.drawable.ic_baseline_refresh_24)
        val showFastest = live && !measuring && all.any { it.member != null && it.member.isUsable && it.member.averageMs > 0 }
        val showAutomatic = live && status.pinnedId >= 0
        header.selectorQuickActions.isVisible = showFastest || showAutomatic
        header.pickFastest.isVisible = showFastest
        header.pickFastest.isEnabled = !measuring
        header.automatic.isVisible = showAutomatic
        header.automatic.isEnabled = !measuring

        val shown = if (onlyProblems) all.filter { it.hasProblem } else all
        val order = when (sortMode) {
            SORT_RANK -> R.string.autosel_sort_rank
            SORT_NAME -> R.string.autosel_sort_name
            SORT_STATUS -> R.string.autosel_sort_status
            else -> R.string.autosel_sort_latency
        }
        header.clearProblems.isVisible = onlyProblems
        header.resultsHeading.isVisible = shown.isNotEmpty()
        header.resultsHeading.text = getString(
            if (onlyProblems) R.string.autosel_problem_heading else R.string.autosel_results_heading,
            shown.size, getString(order),
        )
        adapter.submit(shown)
        header.empty.isVisible = shown.isEmpty()
        header.empty.setText(if (all.isNotEmpty()) R.string.autosel_stats_no_problems else R.string.autosel_stats_empty)
    }

    /** DialogAutoSelector::refresh's footer. */
    private fun footer(status: AutoSelectorStatus): String {
        val parts = ArrayList<String>()
        val now = System.currentTimeMillis()
        if (status.suspended) {
            parts.add(getString(R.string.autosel_footer_suspended))
        } else {
            if (status.roundsCompleted > 0) {
                parts.add(getString(R.string.autosel_footer_last_round, AutoSelectorTexts.ago(this, status.lastRoundMs, now)))
            }
            val next = (status.nextRoundMs - now) / 1000
            if (status.nextRoundMs > 0 && next > 0) parts.add(getString(R.string.autosel_footer_next_round, next))
        }
        if (status.pinnedId <= 0) {
            val udp = status.members.singleOrNull { it.selectedUdp }
            if (udp != null && udp.id != status.selectedId && udp.name.isNotBlank()) {
                parts.add(getString(R.string.autosel_udp_candidate, udp.name))
            }
        }
        val tier = status.selectedPriority
        if (status.prioritized && tier >= 0) {
            parts.add(getString(R.string.autosel_footer_tier, tier + 1, AutoSelectorTexts.tierLabel(this, status, tier)))
            if (failback(status).selectedPriority > 0) {
                parts.add(
                    getString(R.string.autosel_footer_failback, status.failbackChecks, (status.failbackDelayMs / 1000).toInt())
                )
            }
        }
        if (status.passive) {
            parts.add(resources.getQuantityString(R.plurals.autosel_footer_sites, status.sitesRemembered, status.sitesRemembered))
        }
        status.member(status.pinnedId)?.let { member ->
            val pinned = member.name.ifEmpty { profiles[member.id]?.displayName() ?: member.tag }
            parts.add(
                if (member.id == status.selectedId) getString(R.string.autosel_footer_pinned_using, pinned)
                else getString(R.string.autosel_footer_pinned_other, pinned)
            )
        }
        if (status.lastSwitchReason.isNotEmpty() && status.lastSwitchMs > 0) {
            val ago = AutoSelectorTexts.ago(this, status.lastSwitchMs, now)
            parts.add(getString(R.string.autosel_footer_last_switch_reason, ago, status.lastSwitchReason))
        }
        if (status.exhaustedSinceMs > 0) parts.add(getString(R.string.autosel_footer_exhausted))
        return parts.joinToString(" ")
    }

    /**
     * FailbackContext: [selectedPriority] is -1 unless the priority strategy chose the member in use; a pin holds it
     * whatever the tiers say.
     */
    private class Failback(val selectedPriority: Int = -1, val checks: Int = 0, val delayMs: Long = 0)

    private fun failback(status: AutoSelectorStatus): Failback {
        if (!status.prioritized || (status.pinnedId >= 0 && status.pinnedId == status.selectedId)) return Failback()
        return Failback(status.selectedPriority, status.failbackChecks, status.failbackDelayMs)
    }

    /** noteText (dialog_auto_selector.cpp:119-153); a row of the last build tells the choice and the last test error. */
    private fun note(row: Row, failback: Failback = failback(status)): String {
        val member = row.member
        if (row.pinned) {
            return getString(
                when {
                    row.selected -> R.string.autosel_note_pinned_selected
                    member != null -> R.string.autosel_note_pinned_unusable
                    else -> R.string.autosel_note_pinned
                }
            )
        }
        if (row.selected) return getString(R.string.autosel_note_selected)
        if (member == null) {
            val profile = row.profile ?: return getString(R.string.autosel_note_missing)
            return if (profile.isUnavailable()) profile.testError.orEmpty() else ""
        }
        val now = System.currentTimeMillis()
        if (member.priority < failback.selectedPriority && member.isUsable) {
            if (member.streak < failback.checks) {
                return getString(R.string.autosel_note_recovering_checks, member.streak, failback.checks)
            }
            val remainingMs = member.lastFailureMs + failback.delayMs - now
            if (remainingMs > 0) return getString(R.string.autosel_note_recovering_in, (remainingMs + 999) / 1000)
            return getString(R.string.autosel_note_recovering)
        }
        if (member.isSuspect) {
            val remainingMs = member.suspectUntilMs - now
            if (remainingMs > 0) return getString(R.string.autosel_note_suspect_in, (remainingMs + 999) / 1000)
            return getString(R.string.autosel_note_suspect)
        }
        return when {
            member.state == AutoSelectorStatus.STATE_COOLDOWN -> {
                val secs = (member.cooldownUntilMs - System.currentTimeMillis()) / 1000
                if (secs > 0) getString(R.string.autosel_note_cooldown, secs) else getString(R.string.autosel_note_cooldown_now)
            }

            member.isDead -> member.lastError.ifEmpty { getString(R.string.autosel_note_dead) }
            member.qualified -> getString(R.string.autosel_note_qualified)
            member.state == AutoSelectorStatus.STATE_UNTESTED ->
                getString(if (member.active) R.string.autosel_note_checking else R.string.autosel_note_queued)

            member.failures > 0 -> getString(R.string.autosel_note_failures, member.failures, member.samples)
            else -> ""
        }
    }

    private fun readableAccentColor(): Int {
        val accent = ExpressiveSettingsHelper.resolveAccentColor(this)
        val isNight = Theme.usingNightMode(this)
        val isMonochrome = accent == Color.WHITE || accent == Color.BLACK
        return when {
            Theme.isMonochromeBlack(this) && isMonochrome -> Color.WHITE
            isNight && ColorUtils.calculateLuminance(accent) < 0.35 -> ColorUtils.blendARGB(accent, Color.WHITE, 0.35f)
            else -> accent
        }
    }

    private fun stateText(member: AutoSelectorStatus.Member): String = when (member.state) {
        AutoSelectorStatus.STATE_OK -> getString(R.string.autosel_state_ok)
        AutoSelectorStatus.STATE_DEGRADED -> getString(R.string.autosel_state_degraded)
        AutoSelectorStatus.STATE_UNTESTED -> getString(R.string.autosel_state_untested)
        AutoSelectorStatus.STATE_DEAD -> getString(R.string.autosel_state_dead)
        AutoSelectorStatus.STATE_COOLDOWN -> getString(R.string.autosel_state_cooldown)
        AutoSelectorStatus.STATE_SUSPECT -> getString(R.string.autosel_state_suspect)
        else -> member.state
    }

    /** A stored URL-test result as the profile list shows it. */
    private fun latencyText(latency: Int): String = when {
        latency > 0 -> getString(R.string.autosel_ms, latency)
        latency == ProxyEntity.LATENCY_CONNECT_ONLY -> getString(R.string.test_connect_ok)
        latency < 0 -> getString(R.string.unavailable)
        else -> "-"
    }

    private fun onRowClick(row: Row) {
        val status = status
        val lines = ArrayList<String>()
        val member = row.member
        if (member != null) {
            lines.add(getString(R.string.autosel_row_state, stateText(member)))
            if (status.prioritized) {
                val label = AutoSelectorTexts.tierLabel(this, status, member.priority)
                lines.add(getString(R.string.autosel_row_tier, member.priority + 1, label))
            }
            if (member.samples > 0 && member.averageMs > 0) {
                lines.add(getString(R.string.autosel_row_latency, member.averageMs, member.minMs, member.maxMs))
                lines.add(getString(R.string.autosel_row_jitter, member.deviationMs))
            }
            if (member.samples > 0) {
                lines.add(getString(R.string.autosel_row_checks, member.samples - member.failures, member.samples))
            }
            if (member.dialTotal > 0) {
                lines.add(getString(R.string.autosel_row_connects, member.dialTotal - member.dialFail, member.dialTotal))
            }
            if (status.passive) {
                // realTrafficTip (dialog_auto_selector.cpp:67-78) under the Real traffic cell.
                if (member.passiveAnswered > 0 || member.passiveFailed > 0) {
                    lines.add(getString(R.string.autosel_row_traffic, member.passiveAnswered, member.passiveFailed))
                }
                lines.add(
                    if (member.firstByteMs > 0) getString(R.string.autosel_traffic_first_reply, member.firstByteMs)
                    else getString(R.string.autosel_traffic_first_reply_none)
                )
                lines.add(getString(R.string.autosel_traffic_recent, member.recentAnswered, member.recentFailed))
            }
            lines.add(getString(R.string.autosel_row_last_ok, AutoSelectorTexts.ago(this, member.lastOkMs)))
            if (member.lastError.isNotEmpty()) lines.add(getString(R.string.autosel_row_error, member.lastError))
        }
        val profile = row.profile
        when {
            profile == null -> lines.add(getString(R.string.autosel_note_missing))
            profile.latency == 0 -> lines.add(getString(R.string.autosel_row_untested))
            else -> lines.add(
                getString(
                    R.string.autosel_row_tested, latencyText(profile.latency),
                    AutoSelectorTexts.ago(this, profile.latencyAt * 1000),
                )
            )
        }
        if (profile != null && profile.isUnavailable() && !profile.testError.isNullOrEmpty()) {
            lines.add(getString(R.string.autosel_row_error, profile.testError))
        }
        note(row).takeIf { it.isNotEmpty() && it != profile?.testError }?.let { lines.add(it) }

        val builder = MaterialAlertDialogBuilder(this).setTitle(row.name)
        val actionable = liveFor(status) && status.phase != AutoSelectorStatus.PHASE_MEASURING
        if (actionable) {
            if (row.pinned) {
                builder.setPositiveButton(R.string.autosel_back_to_automatic) { _, _ -> withService { it.autoSelectorSelect(-1) } }
            } else {
                builder.setPositiveButton(R.string.autosel_use_this) { _, _ -> withService { it.autoSelectorSelect(row.id) } }
                lines.add(getString(R.string.autosel_use_this_tip))
            }
        }
        builder.setMessage(lines.joinToString("\n\n"))
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private inner class MemberAdapter : RecyclerView.Adapter<MemberHolder>() {

        private var rows: List<Row> = emptyList()

        @SuppressLint("NotifyDataSetChanged")
        fun submit(rows: List<Row>) {
            this.rows = rows
            notifyDataSetChanged()
        }

        override fun getItemCount(): Int = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            MemberHolder(LayoutAutoSelectorMemberBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(holder: MemberHolder, position: Int) = holder.bind(rows[position], position + 1)
    }

    private inner class MemberHolder(private val row: LayoutAutoSelectorMemberBinding) :
        RecyclerView.ViewHolder(row.root) {

        private val plainColors = row.latency.textColors

        private fun colorLatency(@ColorInt color: Int) {
            if (color == 0) row.latency.setTextColor(plainColors) else row.latency.setTextColor(color)
        }

        fun bind(item: Row, positionNumber: Int) {
            val context = row.root.context
            row.root.setCardBackgroundColor(Theme.resolveCardBackground(context))
            row.root.strokeColor = Theme.resolveCardStrokeColor(context, selected = item.selected)
            row.root.strokeWidth = Theme.resolveCardStrokeWidthPx(context, selected = item.selected).roundToInt()
            row.root.cardElevation = 0f
            row.root.radius = dp2pxf(12)

            row.rank.text = (if (sortMode == SORT_RANK) item.rank else positionNumber).toString()
            row.name.text = item.name
            row.name.setTypeface(
                null,
                when {
                    item.selected && item.pinned -> Typeface.BOLD_ITALIC
                    item.selected -> Typeface.BOLD
                    item.pinned -> Typeface.ITALIC
                    else -> Typeface.NORMAL
                }
            )
            val note = note(item)
            row.note.text = note
            row.note.isVisible = note.isNotEmpty()

            val member = item.member
            val profile = item.profile
            val tier = member?.priority?.takeIf { status.prioritized }
            row.tier.isVisible = tier != null
            if (tier != null) row.tier.text = getString(R.string.autosel_tier_short, tier + 1)
            if (member != null) {
                row.latency.text = if (member.averageMs > 0) getString(R.string.autosel_ms, member.averageMs) else stateText(member)
                val latency = if (member.averageMs > 0) member.averageMs else if (member.isDead) -1 else 0
                colorLatency(ProxyEntity(latency = latency).latencyColor())
                row.age.text = getString(R.string.autosel_last_ok_short, AutoSelectorTexts.ago(this@AutoSelectorStatusActivity, member.lastOkMs))
                row.age.isVisible = true
            } else {
                val latency = profile?.latency ?: 0
                row.latency.text = latencyText(latency)
                colorLatency(profile?.latencyColor() ?: 0)
                val at = profile?.latencyAt ?: 0L
                row.age.text = AutoSelectorTexts.ago(this@AutoSelectorStatusActivity, at * 1000)
                row.age.isVisible = latency != 0 && at > 0
            }
            row.root.setOnClickListener { onRowClick(item) }
        }
    }
}
