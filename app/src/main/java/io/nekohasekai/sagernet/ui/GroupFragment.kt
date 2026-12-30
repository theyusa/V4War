package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.Toolbar
import androidx.core.graphics.ColorUtils
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.room.InvalidationTracker
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.utils.HapticHelper
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.databinding.LayoutGroupItemBinding
import io.nekohasekai.sagernet.group.SubscriptionClient
import io.nekohasekai.sagernet.group.SubscriptionScheduler
import io.nekohasekai.sagernet.ktx.FixedLinearLayoutManager
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.showAllowingStateLoss
import io.nekohasekai.sagernet.ktx.snackbar
import io.nekohasekai.sagernet.ktx.startFilesForResult
import io.nekohasekai.sagernet.ui.profiles.SubscriptionInfoCard
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.ui.settings.ExpressiveShape
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.widget.applyListInsets
import io.nekohasekai.sagernet.widget.QRCodeDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The groups screen (the desktop's Manage Groups dialog and GroupItem rows) in tab order: drag to reorder, update,
 * edit, share and remove. Rows follow the database (both processes write it) and the subscription queue's states.
 */
class GroupFragment : ToolbarFragment(R.layout.layout_group), Toolbar.OnMenuItemClickListener {

    private lateinit var groupListView: RecyclerView
    private lateinit var groupAdapter: GroupAdapter

    private val reloads = Channel<Unit>(Channel.CONFLATED)
    private val tableObserver = object : InvalidationTracker.Observer(arrayOf(ProxyGroup.TABLE, ProxyEntity.TABLE)) {
        override fun onInvalidated(tables: Set<String>) {
            reloads.trySend(Unit)
        }
    }

    /** compactGroupCards: no link, last update or info lines; a quota bar, the time left and a refresh icon instead. */
    private val compactCards by lazy { DataStore.compactGroupCards }

    /** The group whose members "Export to file" writes, and whether as deep links. */
    private var exportGroup: ProxyGroup? = null
    private var exportDeepLinks = false

    private val exportProfiles = registerForActivityResult(SaveDocument("text/plain")) { uri ->
        val group = exportGroup ?: return@registerForActivityResult
        if (uri == null) return@registerForActivityResult
        val deepLinks = exportDeepLinks
        val context = requireContext().applicationContext
        runOnDefaultDispatcher {
            val message = try {
                val links = ProfileManager.members(group.id).joinToString("\n") { linkOf(it, deepLinks) }
                context.contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(links) }
                context.getString(R.string.action_export_msg)
            } catch (e: Exception) {
                Logs.w(e)
                e.readableMessage
            }
            withContext(Dispatchers.Main) { snackbar(message).show() }
        }
    }

    private val groupEditor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.data?.getBooleanExtra(GroupSettingsActivity.EXTRA_RESTART_NEEDED, false) == true) needReload()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        toolbar?.setTitle(R.string.menu_group)
        toolbar?.inflateMenu(R.menu.add_group_menu)
        toolbar?.stylePillActions()
        toolbar?.setOnMenuItemClickListener(this)

        groupListView = view.findViewById(R.id.group_list)
        groupListView.applyListInsets()
        groupListView.layoutManager = FixedLinearLayoutManager(groupListView)
        groupAdapter = GroupAdapter()
        groupListView.adapter = groupAdapter
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(n: Int) = (n * density + 0.5f).toInt()
        val primary = ctx.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
        val onPrimary = ctx.getColorAttr(com.google.android.material.R.attr.colorOnPrimary)
        val muted = ctx.getColorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant)
        val pillContainer = Theme.resolveCardBackground(ctx)
        val tabs = view.findViewById<LinearLayout>(R.id.atlas_tabs)
        tabs.background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(pillContainer)
            setStroke(dp(1), ColorUtils.setAlphaComponent(primary, 32))
        }
        val tabLabels = listOf(R.string.atlas_all, R.string.subscription, R.string.atlas_local)
        val tabViews = ArrayList<TextView>(tabLabels.size)
        fun selectTab(index: Int, refresh: Boolean = true) {
            groupAdapter.kind = index
            tabViews.forEachIndexed { i, tv ->
                val active = i == index
                tv.isSelected = active
                tv.background = if (active) GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(primary)
                } else null
                tv.setTextColor(if (active) onPrimary else muted)
            }
            if (refresh) groupAdapter.filterRows()
        }
        tabLabels.forEachIndexed { i, res ->
            val tv = TextView(ctx).apply {
                setText(res)
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                minHeight = dp(40)
                isFocusable = true
                setOnClickListener {
                    val previous = groupAdapter.kind
                    if (previous == i) return@setOnClickListener
                    selectTab(i)
                    groupListView.switchSection(it, previous, i)
                }
            }
            tabViews.add(tv)
            tabs.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        selectTab(0, refresh = false)
        val searchInput = view.findViewById<EditText>(R.id.atlas_search)
        searchInput.doAfterTextChanged {
            groupAdapter.query = it.toString().trim()
            groupAdapter.filterRows()
        }
        view.findViewById<View>(R.id.atlas_empty_reset).setHapticClickListener {
            searchInput.text.clear()
            selectTab(0)
        }
        val sort = view.findViewById<TextView>(R.id.atlas_sort)
        sort.setHapticClickListener {
            val options = listOf(R.string.atlas_default, R.string.grp_name, R.string.atlas_expiry, R.string.atlas_count)
            val icons = listOf(R.drawable.ic_baseline_drag_handle_24, R.drawable.baseline_wrap_text_24,
                R.drawable.ic_baseline_timelapse_24, R.drawable.ic_baseline_layers_24)
            sort.atlasOverflow(
                options.mapIndexed { i, id -> AtlasChoice(getString(id), icons[i]) }, groupAdapter.order) { i ->
                groupAdapter.order = i
                sort.setText(options[i])
                groupAdapter.filterRows()
            }
        }
        ItemTouchHelper(DragCallback()).attachToRecyclerView(groupListView)

        val owner = viewLifecycleOwner
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val tracker = SagerDatabase.instance.invalidationTracker
                withContext(Dispatchers.IO) { tracker.addObserver(tableObserver) }
                try {
                    launch { SubscriptionClient.states.collect { groupAdapter.updateStates(it) } }
                    reloads.trySend(Unit)
                    for (ignored in reloads) {
                        groupAdapter.reload()
                        delay(RELOAD_INTERVAL_MS)
                    }
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) { tracker.removeObserver(tableObserver) }
                }
            }
        }
    }

    override fun onMenuItemClick(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_new_group -> startActivity(Intent(requireContext(), GroupSettingsActivity::class.java))

            // dialog_manage_groups: every subscription, skip_auto_update included
            R.id.action_update_all -> requireContext().atlasConfirm(
                getString(R.string.grp_update_all_confirm), null, R.string.group_update,
            ) { runOnDefaultDispatcher { SubscriptionClient.refreshAll(false) } }
        }
        return true
    }

    private fun edit(group: ProxyGroup, allSettings: Boolean = false) {
        groupEditor.launch(Intent(requireContext(), GroupSettingsActivity::class.java).apply {
            putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, group.id)
            putExtra(GroupSettingsActivity.EXTRA_ALL_SETTINGS, allSettings)
        })
    }

    private fun copyLinks(group: ProxyGroup, deepLinks: Boolean) {
        runOnDefaultDispatcher {
            val links = StringBuilder()
            for (profile in ProfileManager.members(group.id)) {
                val link = linkOf(profile, deepLinks)
                if (link.isEmpty()) continue
                if (links.isNotEmpty()) links.append('\n')
                links.append(link)
                if (links.length > SagerNet.MAX_CLIP_CHARS) break
            }
            withContext(Dispatchers.Main) {
                if (SagerNet.trySetPrimaryClip(links.toString())) {
                    snackbar(R.string.grp_copied).show()
                } else {
                    snackbar(R.string.action_export_err)
                        .setAction(R.string.action_export_file) { if (isAdded) exportToFile(group, deepLinks) }
                        .show()
                }
            }
        }
    }

    // dialog_edit_group.cpp: a profile without a share link (XDRIVE) goes out as its JSON link
    private fun linkOf(profile: ProxyEntity, deepLinks: Boolean): String =
        if (deepLinks) profile.exportJsonLink() else profile.exportLink().ifEmpty { profile.exportJsonLink() }

    private fun exportToFile(group: ProxyGroup, deepLinks: Boolean) {
        exportGroup = group
        exportDeepLinks = deepLinks
        startFilesForResult(exportProfiles, "profiles_${group.displayName()}.txt")
    }

    private fun confirmClear(group: ProxyGroup) {
        requireContext().atlasConfirm(
            getString(R.string.confirm_clear_group), group.displayName(), R.string.confirm_clear,
        ) {
            runOnDefaultDispatcher {
                val outcome = ProfileManager.batchDeleteProfiles(ProfileManager.memberIds(group.id))
                if (outcome.kept.isNotEmpty()) withContext(Dispatchers.Main) {
                    snackbar(R.string.grp_running_kept).show()
                }
            }
        }
    }

    /** GroupItem::on_remove_clicked: never the last group; a running profile of the group is stopped first. */
    private fun confirmRemove(group: ProxyGroup) {
        val remove = { runOnDefaultDispatcher { if (GroupRepo.delete(group.id)) SubscriptionScheduler.schedule() } }
        if (DataStore.skipDeleteConfirmation) {
            remove()
            return
        }
        requireContext().atlasConfirm(getString(R.string.confirm_remove_group), group.displayName(), R.string.delete) {
            remove()
        }
    }

    private data class Row(
        val group: ProxyGroup,
        val count: Long,
        val countries: List<String>,
        val types: List<String> = emptyList(),
    )

    private inner class DragCallback : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {

        override fun isLongPressDragEnabled() = groupAdapter.manual

        override fun onMove(
            recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder,
        ): Boolean {
            groupAdapter.move(viewHolder.bindingAdapterPosition, target.bindingAdapterPosition)
            return true
        }

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) groupAdapter.dragging = true
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            groupAdapter.dragging = false
            groupAdapter.commitMove()
        }
    }

    private inner class GroupAdapter : RecyclerView.Adapter<GroupHolder>() {

        val rows = ArrayList<Row>()
        var states: Map<Long, Int> = emptyMap()
        var dragging = false
        private var moved = false
        private var reloadAfterDrag = false

        init {
            setHasStableIds(true)
        }

        var kind = 0
        var query = ""
        var order = 0
        val manual get() = kind == 0 && query.isEmpty() && order == 0
        private var source: List<Row> = emptyList()
        val total get() = source.size

        suspend fun reload() {
            val fresh = withContext(Dispatchers.IO) {
                GroupRepo.all().map {
                    Row(
                        it,
                        SagerDatabase.proxyDao.countByGroup(it.id),
                        SagerDatabase.proxyDao.atlasCountries(it.id),
                        SagerDatabase.proxyDao.atlasTypes(it.id),
                    )
                }
            }
            if (dragging) {
                reloadAfterDrag = true
                return
            }
            source = fresh
            filterRows()
        }

        fun filterRows() {
            if (dragging) {
                reloadAfterDrag = true
                return
            }
            val filtered = source.filter {
                (kind == 0 || (kind == 1) == it.group.isSubscription) &&
                    it.group.displayName().contains(query, ignoreCase = true)
            }
            val fresh = when (order) {
                1 -> filtered.sortedBy { it.group.displayName().lowercase(java.util.Locale.getDefault()) }
                2 -> filtered.sortedBy { it.group.subInfo.expire.takeIf { value -> value > 0 } ?: Long.MAX_VALUE }
                3 -> filtered.sortedByDescending { it.count }
                else -> filtered
            }
            view?.findViewById<View>(R.id.atlas_empty)?.isVisible = fresh.isEmpty() && source.isNotEmpty()
            val old = ArrayList(rows)
            val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = old.size
                override fun getNewListSize() = fresh.size
                override fun areItemsTheSame(oldPosition: Int, newPosition: Int) =
                    old[oldPosition].group.id == fresh[newPosition].group.id

                override fun areContentsTheSame(oldPosition: Int, newPosition: Int) =
                    old[oldPosition] == fresh[newPosition]
            })
            rows.clear()
            rows.addAll(fresh)
            diff.dispatchUpdatesTo(this)
        }

        /** gid → 1 queued / 2 running; a group leaving the queue is reloaded. */
        fun updateStates(newStates: Map<Long, Int>) {
            val old = states
            states = newStates
            for (gid in old.keys + newStates.keys) {
                if (old[gid] == newStates[gid]) continue
                val index = rows.indexOfFirst { it.group.id == gid }
                if (index >= 0) notifyItemChanged(index, PAYLOAD_STATE)
                if (newStates[gid] == null) reloads.trySend(Unit)
            }
        }

        fun move(from: Int, to: Int) {
            if (!manual || from !in rows.indices || to !in rows.indices) return
            rows.add(to, rows.removeAt(from))
            moved = true
            notifyItemMoved(from, to)
        }

        fun commitMove() {
            if (moved) {
                moved = false
                source = rows.toList()
                val ids = rows.map { it.group.id }
                runOnDefaultDispatcher { GroupRepo.setDisplayOrder(ids) }
            }
            if (reloadAfterDrag) {
                reloadAfterDrag = false
                reloads.trySend(Unit)
            }
        }

        /** "Move up" / "Move down" for keyboards and D-pads. */
        fun step(group: ProxyGroup, delta: Int) {
            val from = rows.indexOfFirst { it.group.id == group.id }
            val to = from + delta
            if (from < 0 || to !in rows.indices) return
            move(from, to)
            commitMove()
        }

        override fun getItemId(position: Int) = rows[position].group.id

        override fun getItemCount() = rows.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            GroupHolder(LayoutGroupItemBinding.inflate(layoutInflater, parent, false))

        override fun onBindViewHolder(holder: GroupHolder, position: Int) = holder.bind(rows[position])

        override fun onBindViewHolder(holder: GroupHolder, position: Int, payloads: MutableList<Any>) {
            if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_STATE }) {
                holder.bindState()
            } else {
                holder.bind(rows[position])
            }
        }
    }

    private inner class GroupHolder(val binding: LayoutGroupItemBinding) : RecyclerView.ViewHolder(binding.root),
        PopupMenu.OnMenuItemClickListener {

        lateinit var row: Row

        fun bind(row: Row) {
            this.row = row
            val group = row.group
            val ctx = itemView.context
            val primary = ctx.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
            val secondary = ctx.getColorAttr(com.google.android.material.R.attr.colorSecondary)
            val accent = if (group.isSubscription) primary else secondary
            val density = resources.displayMetrics.density
            binding.root.setCardBackgroundColor(Theme.resolveCardBackground(ctx))
            binding.root.strokeWidth = (1 * density + 0.5f).toInt()
            binding.root.strokeColor = ColorUtils.setAlphaComponent(accent, 34)
            binding.groupName.text = group.displayName()
            binding.groupName.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            binding.groupType.text = typeText(group)
            binding.groupType.setTextColor(accent)
            val validCodes = row.countries.filter { code -> code.length == 2 && code.all { it in 'A'..'Z' || it in 'a'..'z' } }
                .map { it.uppercase(java.util.Locale.ROOT) }
                .distinct()
            val extra = (validCodes.size - 4).coerceAtLeast(0)
            val flags = buildString {
                append(validCodes.take(4).joinToString("  ") { ProxyEntity.countryFlag(it) })
                if (extra > 0) append("  +$extra")
            }
            binding.groupFlags.isVisible = flags.isNotEmpty()
            binding.groupFlags.text = flags
            val protoLabels = row.types.map(::protocolLabel).distinct()
            val extraProtos = (protoLabels.size - 5).coerceAtLeast(0)
            val protoText = buildString {
                append(protoLabels.take(5).joinToString(" · "))
                if (extraProtos > 0) append(" +$extraProtos")
            }
            binding.groupProtocols.isVisible = protoText.isNotEmpty()
            binding.groupProtocols.text = protoText
            binding.groupProtocols.setTextColor(accent)
            // Show the source without exposing query tokens or credentials on the group list.
            val overrideText = if (group.isSubscription) group.subOptions.overrideSummary() else ""
            val showHost = group.isSubscription && !compactCards
            binding.groupUrl.isVisible = showHost || overrideText.isNotEmpty()
            binding.groupUrl.text = if (binding.groupUrl.isVisible) {
                val hostPart = if (showHost) {
                    val uri = android.net.Uri.parse(group.url)
                    uri.host?.takeIf { it.isNotBlank() } ?: getString(R.string.grp_url)
                } else ""
                when {
                    hostPart.isNotEmpty() && overrideText.isNotEmpty() -> "$hostPart · ⚡ $overrideText"
                    overrideText.isNotEmpty() -> "⚡ $overrideText"
                    else -> hostPart
                }
            } else null
            val iconRes = if (group.isSubscription) R.drawable.ic_ui_subscription else R.drawable.ic_baseline_layers_24
            ctx.getDrawable(iconRes)?.let { raw ->
                binding.groupBadge.setImageDrawable(
                    ExpressiveSettingsHelper.createMaskedIcon(
                        ctx, raw, ColorUtils.setAlphaComponent(accent, 36), accent,
                        sizeDp = 38, iconSizeDp = 21, shape = ExpressiveShape.SQUIRCLE,
                    ),
                )
            }
            val info = if (group.isSubscription && !compactCards) infoText(group) else ""
            binding.groupInfo.isVisible = info.isNotEmpty()
            binding.groupInfo.text = info
            binding.groupUpdate.isVisible = group.isSubscription && !compactCards
            binding.groupRefresh.isVisible = group.isSubscription && compactCards
            bindQuota(group)
            bindState()

            binding.root.setHapticClickListener { edit(group) }
            binding.edit.setHapticClickListener { edit(group, allSettings = true) }
            val update = View.OnClickListener {
                HapticHelper.perform(it.context, it)
                runOnDefaultDispatcher { SubscriptionClient.refreshGroup(group.id, true) }
            }
            binding.groupUpdate.setOnClickListener(update)
            binding.groupRefresh.setOnClickListener(update)
            binding.options.setHapticClickListener { anchor ->
                val popup = PopupMenu(requireContext(), anchor, Gravity.END)
                popup.setForceShowIcon(true)
                popup.menuInflater.inflate(R.menu.group_action_menu, popup.menu)
                val menu = popup.menu
                val index = groupAdapter.rows.indexOfFirst { it.group.id == group.id }
                menu.findItem(R.id.action_share_subscription).isVisible = group.isSubscription
                val empty = row.count == 0L
                menu.findItem(R.id.action_copy_links).isVisible = !empty
                menu.findItem(R.id.action_copy_deep_links).isVisible = !empty
                menu.findItem(R.id.action_export_file).isVisible = !empty
                menu.findItem(R.id.action_clear).isVisible = !empty
                // TV only, where a D-pad cannot drag
                menu.findItem(R.id.action_move_up).isVisible = SagerNet.isTv && groupAdapter.manual && index > 0
                menu.findItem(R.id.action_move_down).isVisible = SagerNet.isTv && groupAdapter.manual && index in 0 until groupAdapter.rows.size - 1
                menu.findItem(R.id.action_remove).isVisible = groupAdapter.total > 1
                if (SagerNet.isTv) {
                    popup.setOnMenuItemClickListener(this)
                    popup.show()
                } else {
                    fun actions(source: Menu) {
                        val items = (0 until source.size()).map { source.getItem(it) }.filter { it.isVisible }
                        val choices = items.map { item ->
                            val icon = when (item.itemId) {
                                R.id.action_share_subscription -> R.drawable.ic_social_share
                                R.id.action_copy_deep_links -> R.drawable.ic_baseline_link_24
                                R.id.action_export_file -> R.drawable.ic_baseline_download_24
                                R.id.action_universal_qr -> R.drawable.ic_social_share
                                R.id.action_clear -> R.drawable.baseline_delete_sweep_24
                                R.id.action_remove -> R.drawable.ic_baseline_delete_24
                                else -> R.drawable.ic_content_copy
                            }
                            AtlasChoice(item.title ?: "", icon, destructive =
                                item.itemId == R.id.action_clear || item.itemId == R.id.action_remove)
                        }
                        anchor.atlasOverflow(choices) { i ->
                            val item = items[i]
                            val sub = item.subMenu
                            if (sub != null) actions(sub)
                            else handleGroupAction(group, item)
                        }
                    }
                    actions(menu)
                }
            }
        }

        /**
         * The progress bar and "N profiles · Queued/Updating…" follow the queue state; a compact card adds the time
         * left, in the error colour from three days before the expiry as SubscriptionInfoCard does.
         */
        fun bindState() {
            val state = groupAdapter.states[row.group.id] ?: 0
            binding.subscriptionUpdateProgress.isVisible = state != 0
            binding.groupUpdate.isEnabled = state == 0
            binding.groupRefresh.isEnabled = state == 0
            binding.groupRefresh.alpha = if (state == 0) 1f else 0.38f
            val count = resources.getQuantityString(R.plurals.grp_profile_count, row.count.toInt(), row.count)
            val status = SpannableStringBuilder(
                when (state) {
                    1 -> count + " · " + getString(R.string.grp_state_queued)
                    2 -> count + " · " + getString(R.string.grp_state_running)
                    else -> count
                }
            )
            val expire = if (compactCards && row.group.isSubscription) row.group.subInfo.expire else 0L
            binding.groupExpiry.isVisible = expire > 0
            if (expire > 0) {
                val now = System.currentTimeMillis() / 1000
                val left = SubscriptionInfoCard.expiryText(requireContext(), expire, now)
                binding.groupExpiry.text = if (expire - now <= 3 * 86400) {
                    val danger = requireContext().getColorAttr(androidx.appcompat.R.attr.colorError)
                    SpannableStringBuilder().append(left, ForegroundColorSpan(danger), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else left
            }
            binding.groupStatus.text = status
        }

        /** A compact card's quota as a thin bar, red from 90 % or once expired as on SubscriptionInfoCard. */
        private fun bindQuota(group: ProxyGroup) {
            val info = group.subInfo
            val show = group.isSubscription && info.valid && info.hasQuota && info.total > 0
            binding.groupQuota.isVisible = show
            if (!show) return
            val context = requireContext()
            val percent = info.percentUsed.toInt()
            binding.groupQuota.setProgressCompat(percent, false)
            binding.groupQuota.setIndicatorColor(
                if (info.isExpired() || percent >= 90) context.getColorAttr(androidx.appcompat.R.attr.colorError)
                else context.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
            )
            binding.groupQuota.contentDescription = getString(
                R.string.subinfo_quota,
                SubscriptionInfoCard.readableSize(info.used), SubscriptionInfoCard.readableSize(info.total), percent,
            )
        }

        override fun onMenuItemClick(item: MenuItem) = handleGroupAction(row.group, item)

        private fun handleGroupAction(group: ProxyGroup, item: MenuItem): Boolean {
            when (item.itemId) {
                R.id.action_universal_clipboard -> {
                    val copied = SagerNet.trySetPrimaryClip(group.url)
                    snackbar(if (copied) R.string.grp_copied else R.string.action_export_err).show()
                }

                R.id.action_universal_qr -> QRCodeDialog(group.url, group.displayName(), atlas = !SagerNet.isTv)
                    .showAllowingStateLoss(parentFragmentManager)

                R.id.action_copy_links -> copyLinks(group, deepLinks = false)
                R.id.action_copy_deep_links -> copyLinks(group, deepLinks = true)
                R.id.action_export_file -> exportToFile(group, deepLinks = false)

                R.id.action_clear -> confirmClear(group)
                R.id.action_move_up -> groupAdapter.step(group, -1)
                R.id.action_move_down -> groupAdapter.step(group, 1)
                R.id.action_remove -> confirmRemove(group)
                else -> return false
            }
            return true
        }

        /** GroupItem::refresh_data: "Basic" / "Subscription", prefixed "Archive" for archived groups. */
        private fun protocolLabel(type: String): String = when (type.lowercase(java.util.Locale.ROOT)) {
        "vless", "xray-vless" -> "VLESS"
        "vmess" -> "VMess"
        "trojan" -> "Trojan"
        "shadowsocks", "ss" -> "SS"
        "hysteria2", "hy2" -> "Hysteria2"
        "hysteria" -> "Hysteria"
        "tuic" -> "TUIC"
        "wireguard", "wg" -> "WireGuard"
        "anytls" -> "AnyTLS"
        "byedpi" -> "ByeDPI"
        "socks" -> "SOCKS"
        "http" -> "HTTP"
        "ssh" -> "SSH"
        "masque", "masque-client" -> "MASQUE"
        "tailscale" -> "Tailscale"
        "openvpn" -> "OpenVPN"
        "openconnect" -> "OpenConnect"
        "naive" -> "Naive"
        "mieru" -> "Mieru"
        "juicity" -> "Juicity"
        "snell" -> "Snell"
        "trusttunnel" -> "TrustTunnel"
        "shadowtls" -> "ShadowTLS"
        "chain" -> "Chain"
        "custom" -> "Custom"
        else -> type.uppercase(java.util.Locale.ROOT)
    }

    private fun typeText(group: ProxyGroup): String {
            val type = getString(if (group.isSubscription) R.string.subscription else R.string.group_basic)
            return if (group.archive) getString(R.string.group_archived) + " " + type else type
        }

        /** GroupItem::refresh_data (GroupItem.cpp:68-80): "Last update: …" and the subscription info, one per line. */
        private fun infoText(group: ProxyGroup): String {
            val lines = ArrayList<String>()
            if (group.subLastUpdate != 0L) {
                lines.add(getString(R.string.grp_last_update, SubscriptionInfoCard.displayTime(group.subLastUpdate)))
            }
            SubscriptionInfoCard.summary(requireContext(), group.subInfo).takeIf { it.isNotEmpty() }?.let(lines::add)
            return lines.joinToString("\n")
        }
    }

    private companion object {
        const val PAYLOAD_STATE = "state"
        const val RELOAD_INTERVAL_MS = 300L
    }
}
