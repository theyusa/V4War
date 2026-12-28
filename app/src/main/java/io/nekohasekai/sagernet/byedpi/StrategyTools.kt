package io.nekohasekai.sagernet.byedpi

import io.nekohasekai.sagernet.ui.showUserMessage
import android.app.Activity
import androidx.core.view.isVisible
import com.google.android.material.tabs.TabLayout
import io.nekohasekai.sagernet.databinding.PreferenceDpiTabsBinding
import io.nekohasekai.sagernet.databinding.PreferenceDpiTestBinding
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.text.InputType
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.*
import androidx.preference.*
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.outbound.config.DnsServers
import io.nekohasekai.sagernet.outbound.link.Hosts
import io.nekohasekai.sagernet.outbound.types.ByeDpi
import io.nekohasekai.sagernet.ui.profile.ByeDpiSettingsActivity
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date

internal class StrategyTools(val host: ByeDpiSettingsActivity) {
    private val engine by lazy { ViewModelProvider(host)[StrategyTest::class.java] }
    private val dao get() = Library.dao
    private lateinit var input: EditTextPreference
    private var editorView: PreferenceDpiTabsBinding? = null
    private var testView: PreferenceDpiTestBinding? = null
    private var tab: Int
        get() = engine.mode
        set(value) { engine.mode = value }

    private fun verdict(session: Session) = host.getString(when {
        session.dnsFailure -> R.string.dpi_dns_failure
        session.tlsFailure -> R.string.dpi_tls_failure
        session.rows.isEmpty() -> R.string.dpi_no_tests
        session.passedCount == 0 && session.rows.any { it.successes > 0 } -> R.string.dpi_unstable
        session.passedCount == 0 -> R.string.dpi_no_sites
        else -> R.string.dpi_reached_count
    }, session.passedCount, session.rows.size)

    private fun metrics(session: Session) = buildString {
        append(summary(session))
        if (session.dnsFailure) {
            val targets = session.baseline?.targets ?: session.rows.firstOrNull()?.targets.orEmpty()
            append("\n").append(targets.mapNotNull { android.net.Uri.parse(it).host }.distinct().take(3).joinToString())
        }
        if (session.rows.any { row -> row.samples.any { it.size > 1 } }) {
            append("\n").append(host.getString(R.string.dpi_majority))
        }
        session.best?.let {
            append("\n").append(host.getString(R.string.dpi_top_result)).append(" · ")
            append(host.getString(R.string.dpi_target_score, it.passed, it.targets.size))
            append(" · ${it.median} ms")
        }
    }

    private fun refreshTest() {
        val view = testView ?: return
        val state = engine.state.value
        val running = state.progress
        val result = state.result
        with(view) {
            verdict.setText(when {
                running != null -> R.string.dpi_testing_strategies
                result != null -> R.string.dpi_results_title
                state.error != null -> R.string.dpi_failed
                else -> R.string.dpi_run_test
            })
            metrics.text = when {
                running != null -> {
                    val stage = when (running.stage) {
                        1 -> host.getString(R.string.dpi_screening) + " · "
                        2 -> host.getString(R.string.dpi_final_stage) + " · "
                        else -> ""
                    }
                    stage + host.getString(R.string.dpi_tested, running.done, running.total)
                }
                result != null -> when {
                    state.error != null -> state.error
                    result.passedCount == 0 -> verdict(result)
                    else -> host.getString(R.string.dpi_short_result, result.passedCount,
                        result.rows.size, checkNotNull(result.best).median)
                }
                else -> state.error ?: host.getString(R.string.dpi_test_hint)
            }
            progress.isVisible = running != null
            if (running != null) {
                progress.max = running.total
                progress.setProgressCompat(running.done, false)
            }
            testAction.setImageResource(when {
                running != null -> R.drawable.ic_navigation_close
                result != null -> R.drawable.ic_chevron_right_24
                else -> R.drawable.ic_baseline_play_arrow_24
            })
            testAction.contentDescription = host.getString(when {
                running != null -> R.string.dpi_stop_test
                result != null -> R.string.dpi_test_details
                else -> R.string.dpi_choose_test
            })
            testRow.setOnClickListener {
                when {
                    running != null -> engine.stop()
                    result != null -> results(result)
                    else -> chooseMode()
                }
            }
        }
    }

    private inner class Panel(layout: Int, position: Int) : Preference(host) {
        init {
            layoutResource = layout
            order = position
            isSelectable = false
            isPersistent = false
        }

        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            if (layoutResource == R.layout.preference_dpi_test) {
                testView = PreferenceDpiTestBinding.bind(holder.itemView)
                refreshTest()
                return
            }
            val view = PreferenceDpiTabsBinding.bind(holder.itemView)
            editorView = view
            with(view) {
                dpiTabs.clearOnTabSelectedListeners()
                if (dpiTabs.tabCount == 0) {
                    listOf(R.string.dpi_basic, R.string.dpi_advanced).forEach {
                        dpiTabs.addTab(dpiTabs.newTab().setText(it))
                    }
                }
                dpiTabs.selectTab(dpiTabs.getTabAt(tab), true)
                dpiTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                    override fun onTabSelected(selected: TabLayout.Tab) {
                        tab = selected.position
                        if (tab == 0) {
                            strategy.clearFocus()
                            androidx.core.view.WindowCompat.getInsetsController(host.window, root)
                                .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
                        }
                        android.transition.TransitionManager.beginDelayedTransition(root,
                            android.transition.AutoTransition().apply {
                                ordering = android.transition.TransitionSet.ORDERING_TOGETHER
                                excludeTarget(dpiTabs, true)
                                duration = 200
                                interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                            })
                        render(raw())
                    }
                    override fun onTabUnselected(old: TabLayout.Tab) = Unit
                    override fun onTabReselected(current: TabLayout.Tab) = Unit
                })
                preset.setOnClickListener { pick(Strategy.presets) }
                strategyBox.setEndIconOnClickListener { parameters() }
                (strategy.tag as? android.text.TextWatcher)?.let(strategy::removeTextChangedListener)
                render(raw())
                strategy.tag = strategy.doAfterTextChanged {
                    if (it.toString() != raw()) transfer(it.toString())
                }
            }
        }
    }

    private val open = host.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) io {
            Library.restore(Library.read(checkNotNull(host.contentResolver.openInputStream(uri))))
        }
    }
    private val save = host.registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) io {
            val data = Library.export()
            checkNotNull(host.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(data) }
        }
    }
    private val permission = host.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val target = engine.pendingDestination
        engine.pendingDestination = null
        if (it.resultCode == Activity.RESULT_OK && target != null) saveDestination(target, true)
    }

    private fun toast(text: String) = showUserMessage(host,text,Toast.LENGTH_LONG)
    private fun io(block: suspend () -> Unit) {
        host.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                toast(host.getString(R.string.dpi_saved))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { toast(host.getString(R.string.dpi_operation_failed) + " · " + e.javaClass.simpleName) }
        }
    }

    private fun show(title: String, message: String) {
        DpiSheet(host,title).apply {
            content(ScrollView(host).apply { addView(TextView(host).apply {
                text = message
                textSize = 16f
                setTextIsSelectable(true)
                setLineSpacing(4f,1.1f)
            }) })
            action(host.getString(android.R.string.ok)) { true }
            show()
        }
    }

    private fun menu(title: String, items: List<String>, select: (Int) -> Unit) {
        if (items.isEmpty()) return toast(host.getString(R.string.dpi_no_entries_yet))
        val icons = when(title) {
            host.getString(R.string.dpi_test_mode) -> listOf(R.drawable.ic_baseline_speed_24,R.drawable.ic_baseline_view_list_24,
                R.drawable.ic_baseline_tune_24,R.drawable.ic_baseline_manage_search_24)
            host.getString(R.string.dpi_sites_https) -> listOf(R.drawable.ic_action_dns,
                R.drawable.ic_service_youtube_premium,R.drawable.ic_baseline_code_24) +
                List((items.size-4).coerceAtLeast(0)) { R.drawable.ic_baseline_folder_open_24 } + R.drawable.ic_av_playlist_add
            host.getString(R.string.dpi_sources) -> listOf(R.drawable.ic_baseline_folder_open_24,R.drawable.ic_action_dns,R.drawable.ic_baseline_rule_folder_24)
            host.getString(R.string.dpi_tools) -> listOf(R.drawable.ic_baseline_compare_arrows_24,R.drawable.ic_baseline_check_circle_24,R.drawable.ic_baseline_manage_search_24)
            else -> emptyList()
        }
        DpiSheet(host,title).choices(items,icons,select=select)
    }

    private fun prompt(title: String, initial: String = "", hint: String = "", done: (String) -> Unit) {
        val text = EditText(host).apply { setText(initial); this.hint = hint; maxLines = 8 }
        DpiSheet(host,title).apply {
            content(text)
            action(host.getString(android.R.string.ok)) {
                try {
                    require(text.text.isNotBlank())
                    done(text.text.toString().trim())
                    true
                } catch (_: IllegalArgumentException) { text.error = host.getString(R.string.dpi_invalid_input); false }
                catch (_: java.net.URISyntaxException) { text.error = host.getString(R.string.dpi_invalid_https_address); false }
            }
            show()
        }
    }

    private fun PreferenceGroup.row(label: String, position: Int, action: () -> Unit) =
        Preference(host).also { pref ->
            pref.isPersistent = false
            pref.title = label
            pref.order = position
            pref.setIcon(when(position) {
                50,55 -> R.drawable.ic_baseline_code_24
                61 -> R.drawable.ic_baseline_tune_24
                62 -> R.drawable.ic_profile_history_24
                63 -> R.drawable.ic_baseline_compare_arrows_24
                64 -> R.drawable.ic_baseline_folder_open_24
                65 -> R.drawable.ic_baseline_refresh_24
                66 -> R.drawable.ic_baseline_menu_book_24
                Int.MAX_VALUE - 1 -> R.drawable.ic_av_playlist_add
                else -> R.drawable.ic_baseline_filter_list_24
            })
            pref.summary = ""
            pref.setOnPreferenceClickListener { action(); true }
            addPreference(pref)
        }

    fun attach(fragment: PreferenceFragmentCompat) {
        val editor = checkNotNull(fragment.findPreference<PreferenceCategory>("dpiEditor"))
        input = checkNotNull(fragment.findPreference("args"))
        input.isVisible = false
        editor.addPreference(Panel(R.layout.preference_dpi_test, 0))
        editor.addPreference(Panel(R.layout.preference_dpi_tabs, 1))
        val tools = checkNotNull(fragment.findPreference<PreferenceCategory>("dpiTools"))
        tools.row(host.getString(R.string.dpi_strategy_library),58) { library() }.apply {
            setIcon(R.drawable.ic_baseline_folder_open_24)
            summary = host.getString(R.string.dpi_library_hint)
        }
        tools.row(host.getString(R.string.dpi_community),59) { community() }.apply {
            communityRow = this
            setIcon(R.drawable.ic_baseline_menu_book_24)
            summary = "BDManual · GitHub"
        }
        tools.row(host.getString(R.string.dpi_favorites_and_history),62) { history() }
        tools.row(host.getString(R.string.dpi_strategy_tools),63) { moreTools() }.apply {
            setIcon(R.drawable.ic_baseline_tune_24)
            summary = host.getString(R.string.dpi_tools_hint)
        }
        render(raw())
        fragment.lifecycleScope.launch {
            fragment.repeatOnLifecycle(Lifecycle.State.STARTED) {
                engine.state.collect { refreshTest() }
            }
        }
    }

    private fun raw() = input.text.orEmpty()
    private fun transfer(text: String) {
        input.text = text
        DataStore.dirty = true
        render(text)
    }

    private fun warning(text: String): String {
        val error = ByeDpi.validateArgsSyntax(text)
        if (error.isNotEmpty()) return error
        val names = Strategy.warnings(text)
        return if (names.isEmpty()) "" else host.getString(R.string.dpi_unsupported_partial_or_invalid) +
            " · " + names.joinToString()
    }
    private fun validation(text: String) = warning(text).ifEmpty { host.getString(R.string.dpi_syntax_checked) }
    private fun render(text: String) {
        val view = editorView ?: return
        val issue = warning(text)
        with(view) {
            preset.isVisible = tab == 0
            presetValue.text = when {
                issue.isNotEmpty() -> issue
                text.isBlank() -> host.getString(R.string.dpi_pick_preset)
                text in Strategy.presets -> displayName(text)
                else -> host.getString(R.string.dpi_custom)
            }
            presetValue.isVisible = presetValue.text.isNotEmpty()
            editor.isVisible = tab == 1
            if (strategy.text.toString() != text) {
                strategy.setText(text)
                strategy.setSelection(text.length)
            }
            strategyBox.error = issue.ifEmpty { null }
            strategyBox.helperText = if (text.isNotBlank() && issue.isEmpty())
                host.getString(R.string.dpi_syntax_checked) else null
        }
    }

    private fun parameters() {
        val keys = Strategy.visual
        val parts = Strategy.parts(raw()).filter { it.key in keys }
        val add = host.getString(R.string.dpi_add_parameter)
        fun addParameter() {
            menu(add, keys.map { "--$it\n" + help(it) }) { edit(keys[it], null) }
        }
        if (parts.isEmpty()) return addParameter()
        val items = parts.mapIndexed { index, part ->
            "${index + 1}. --${part.key} ${part.value}\n" + help(part.key)
        }
        menu(host.getString(R.string.dpi_parameters), listOf(add) + items) { i ->
            if (i == 0) addParameter()
            else parts[i - 1].let { edit(it.key, it) }
        }
    }

    private fun edit(key: String, part: Strategy.Part?) {
        val field = EditText(host).apply { setText(part?.value.orEmpty()); hint = help(key) }
        val controls = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad,0,pad,0)
            addView(field)
        }
        val choices = when (key) {
            "proto" -> listOf("tls","http","any")
            "split","tlsrec" -> listOf("1","2","1+s","2+s")
            "round" -> listOf("1","2","1-3")
            "mod-http" -> listOf("h","d","u","h,d")
            else -> emptyList()
        }
        if (choices.isNotEmpty()) {
            val chips = com.google.android.material.chip.ChipGroup(host)
            choices.forEach { label ->
                chips.addView(com.google.android.material.chip.Chip(host).apply {
                    text = label
                    setOnClickListener { field.setText(label) }
                })
            }
            controls.addView(chips)
        }
        if (key in setOf("ttl","def-ttl","tlsminor","udp-fake")) {
            val low = if (key=="tlsminor") 0 else 1
            val high = if (key=="udp-fake") 32 else 255
            val slider = com.google.android.material.slider.Slider(host).apply {
                valueFrom = low.toFloat()
                valueTo = high.toFloat()
                stepSize = 1f
                value = (part?.value?.toIntOrNull() ?: low).coerceIn(low,high).toFloat()
                addOnChangeListener { _,v,byUser -> if (byUser) field.setText(v.toInt().toString()) }
            }
            field.inputType = InputType.TYPE_CLASS_NUMBER
            field.doAfterTextChanged { it.toString().toIntOrNull()?.let { n -> if(n in low..high) slider.value = n.toFloat() } }
            controls.addView(slider)
        }
        DpiSheet(host,if (tab==0) help(key).substringBefore(",") else "--" + key).apply {
            controls.addView(TextView(host).apply { text = help(key) },0)
            field.visibility = if (key=="tfo") android.view.View.GONE else android.view.View.VISIBLE
            content(ScrollView(host).apply { addView(controls) })
            if (part!=null) action(host.getString(R.string.dpi_remove), secondary = true) {
                transfer(Strategy.replace(raw(),key,null,part))
                true
            }
            action(host.getString(android.R.string.ok)) {
                val value = field.text.toString().trim()
                if (Strategy.invalid(Strategy.Part(key,value,0..0))) { field.error = help(key); false }
                else { transfer(Strategy.replace(raw(),key,value,part)); true }
            }
            show()
        }
    }

    private fun help(key: String) = when(key) {
        "oob" -> host.getString(R.string.dpi_oob)
        "split" -> host.getString(R.string.dpi_tcp_split_position_e_g_1)
        "tlsrec" -> host.getString(R.string.dpi_tls_record_position_e_g_1_s)
        "round" -> host.getString(R.string.dpi_write_range_e_g_1_3)
        "proto" -> host.getString(R.string.dpi_protocol_tls_http_any)
        "mod-http" -> host.getString(R.string.dpi_host_case_h_domain_case_d_line_endings_u)
        "pf" -> host.getString(R.string.dpi_port_or_range_443)
        "hosts" -> host.getString(R.string.dpi_inline_domains_example_org)
        "ipset" -> host.getString(R.string.dpi_inline_ip_ranges_192_0_2_0_24)
        "tlsminor" -> host.getString(R.string.dpi_tls_record_minor_version_0_255)
        "def-ttl" -> host.getString(R.string.dpi_default_ttl_1_255)
        "tfo" -> "TCP Fast Open"
        "fake","fake-offset" -> host.getString(R.string.dpi_decoy_offset)
        "fake-sni" -> host.getString(R.string.dpi_decoy_server_name)
        "ttl" -> host.getString(R.string.dpi_decoy_ttl_1_255)
        "fake-data" -> host.getString(R.string.dpi_decoy_payload)
        else -> host.getString(R.string.dpi_udp_decoy_count_1_32)
    }

    private fun sources() {
        val sources = dao.list("source")
        val files = dao.list("import")
        menu(host.getString(R.string.dpi_sources),listOf(host.getString(R.string.dpi_import_file_or_backup),
            host.getString(R.string.dpi_subscribe_via_https),host.getString(R.string.dpi_export_library_and_site_lists)) +
            sources.map { java.net.URI(it.label).host + " · " + it.payload.lines().size } +
            files.map { host.getString(R.string.dpi_file) + " · " + it.label }) { i ->
            when(i) {
                0 -> open.launch(arrayOf("*/*"))
                1 -> prompt("URL",hint="https://") { url -> io { Library.refresh(url) } }
                2 -> save.launch("byedpi.json")
                else -> {
                    val row = (sources + files)[i-3]
                    val items = listOf(host.getString(R.string.dpi_view),host.getString(R.string.dpi_remove)) +
                        if (row.kind=="source") listOf(host.getString(R.string.dpi_refresh)) else emptyList()
                    menu(host.getString(R.string.dpi_sources),items) {
                        when(it) {
                            0 -> pick(row.payload.lines())
                            1 -> dao.remove(row)
                            2 -> io { Library.refresh(row.label) }
                        }
                    }
                }
            }
        }
    }
    private fun moreTools() {
        val actions = listOf(
            R.string.dpi_automatic_generator to R.drawable.ic_baseline_manage_search_24,
            R.string.dpi_compare_validate_and_diagnose to R.drawable.ic_baseline_compare_arrows_24,
            R.string.dpi_import_subscriptions_and_backup to R.drawable.ic_baseline_folder_open_24,
            R.string.dpi_parameter_guide to R.drawable.ic_baseline_menu_book_24,
            R.string.dpi_undo_last_activation to R.drawable.ic_baseline_refresh_24
        ).filterNot { it.first == R.string.dpi_undo_last_activation && dao.find("managed","undo") == null }
        DpiSheet(host,host.getString(R.string.dpi_strategy_tools)).choices(
            actions.map { (label, _) ->
                val title = host.getString(label)
                if (label == R.string.dpi_automatic_generator)
                    title + "\n" + host.getString(R.string.dpi_screen_candidates_and_retest_finalists)
                else title
            }, actions.map { it.second }
        ) { index ->
            when (actions[index].first) {
                R.string.dpi_automatic_generator -> setup(3)
                R.string.dpi_compare_validate_and_diagnose -> utilities()
                R.string.dpi_import_subscriptions_and_backup -> sources()
                R.string.dpi_parameter_guide -> menu(host.getString(R.string.dpi_parameter_guide),
                    Strategy.visual.map { "--" + it + "\n" + help(it) }) {
                    val key = Strategy.visual[it]
                    show("--" + key,help(key))
                }
                R.string.dpi_undo_last_activation -> io { ManagedProfile.undo() }
                else -> Unit
            }
        }
    }

    private fun displayName(raw: String): String {
        if (raw !in Strategy.presets || !raw.startsWith("--")) return raw
        return Strategy.parts(raw).joinToString(" + ") { part ->
            val key = if (part.key=="split") R.string.dpi_tcp_split else R.string.dpi_tls_split
            host.getString(key) + " · " + part.value
        }
    }

    private lateinit var communityRow: Preference
    private fun community() {
        if (!communityRow.isEnabled) return
        communityRow.isEnabled = false
        communityRow.summary = host.getString(R.string.dpi_loading_community)
        val title = host.getString(R.string.dpi_community)
        host.lifecycleScope.launch {
            try {
                val (supported, other) = withContext(Dispatchers.IO) {
                    Library.community().partition { warning(it).isEmpty() }
                }
                val choices = buildList<Pair<String, () -> Unit>> {
                    if (supported.isNotEmpty()) {
                        add(host.getString(R.string.dpi_compatible, supported.size) to { pick(supported) })
                        add(host.getString(R.string.dpi_add_compatible, supported.size) to {
                            io { dao.put(StrategyRecord("import", "BDManual", supported.joinToString("\n"))) }
                        })
                    }
                    if (other.isNotEmpty()) add(host.getString(R.string.dpi_review_only, other.size) to {
                        menu(title, other) { show(title, other[it] + "\n\n" + validation(other[it])) }
                    })
                }
                val icons = buildList {
                    if (supported.isNotEmpty()) {
                        add(R.drawable.ic_baseline_view_list_24)
                        add(R.drawable.ic_baseline_download_24)
                    }
                    if (other.isNotEmpty()) add(R.drawable.ic_baseline_info_24)
                }
                if (choices.isEmpty()) toast(host.getString(R.string.dpi_no_entries_yet))
                else DpiSheet(host, title).choices(choices.map { it.first }, icons) { choices[it].second() }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { toast(host.getString(R.string.dpi_operation_failed) + " " + e.javaClass.simpleName) }
            finally {
                communityRow.isEnabled = true
                communityRow.summary = "BDManual · GitHub"
            }
        }
    }

    private fun library() {
        menu(host.getString(R.string.dpi_strategy_library),listOf(host.getString(R.string.dpi_presets),
            host.getString(R.string.dpi_all_strategies),host.getString(R.string.dpi_save_current_as_favorite),
            host.getString(R.string.dpi_manage_sources),
            host.getString(R.string.dpi_community) + "\nBDManual · GitHub")) {
            when(it) {
                0 -> pick(Strategy.presets)
                1 -> pick(Library.candidates())
                2 -> favorite(raw())
                3 -> sources()
                4 -> community()
            }
        }
    }
    private fun pick(list: List<String>) {
        val labels = list.map { if (it in Strategy.presets) displayName(it) + (if (tab == 0) "" else "\n" + it) else it }
        menu(host.getString(R.string.dpi_transfer_to_this_profile),labels) { transfer(list[it]) }
    }
    private fun favorite(args: String) {
        if (args.isBlank()) return toast(host.getString(R.string.dpi_pick_preset))
        dao.put(StrategyRecord("favorite",args,args))
        toast(host.getString(R.string.dpi_saved))
    }
    private fun utilities() {
        menu(host.getString(R.string.dpi_tools),listOf(host.getString(R.string.dpi_compare_with_current),
            host.getString(R.string.dpi_validation),host.getString(R.string.dpi_diagnose_current_strategy))) {
            when(it) {
                0 -> {
                    val options = Library.candidates()
                    menu(host.getString(R.string.dpi_compare),options) { index ->
                        val other = options[index]
                        val a = Strategy.parts(raw())
                        val b = Strategy.parts(other)
                        val diff = (a.map { it.key } + b.map { it.key }).distinct().mapNotNull { key ->
                            fun values(list: List<Strategy.Part>) = list.filter { it.key==key }.map { it.value.ifEmpty { "✓" } }
                            if (values(a)==values(b)) null else "--" + key + "  " + values(a) + " → " + values(b)
                        }
                        show(host.getString(R.string.dpi_compare),raw() + "\n→ " + other + "\n\n" + diff.joinToString("\n"))
                    }
                }
                1 -> show(host.getString(R.string.dpi_validation),validation(raw()))
                2 -> setup(4)
            }
        }
    }
    private fun network(): String {
        val cm = host.getSystemService(ConnectivityManager::class.java) ?: return "?"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "?"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Ethernet / ?"
        }
    }
    private fun history() {
        val favs = dao.list("favorite")
        val sessions = dao.list("history")
        val networks = sessions.map { Session.read(it.payload).network }.distinct()
        menu(host.getString(R.string.dpi_favorites_and_history),listOf(host.getString(R.string.dpi_favorites),
            host.getString(R.string.dpi_all_tests)) + networks) { which ->
            if (which==0) {
                menu(host.getString(R.string.dpi_favorites),favs.map { it.payload }) { idx ->
                    menu(favs[idx].payload,listOf(host.getString(R.string.dpi_transfer_to_this_profile),host.getString(R.string.dpi_remove))) {
                        if (it==0) transfer(favs[idx].payload) else dao.remove(favs[idx])
                    }
                }
            } else {
                val all = sessions.filter { which==1 || Session.read(it.payload).network==networks[which-2] }
                menu(host.getString(R.string.dpi_history),all.map { DateFormat.getDateTimeInstance().format(Date(it.updated)) +
                    "\n" + summary(Session.read(it.payload)) }) { results(Session.read(all[it].payload)) }
            }
        }
    }
    private fun modesTest() = listOf(host.getString(R.string.dpi_quick),host.getString(R.string.dpi_comprehensive),host.getString(R.string.dpi_custom))
    private fun chooseMode() {
        menu(host.getString(R.string.dpi_test_mode),(modesTest() + host.getString(R.string.dpi_automatic_generator)).zip(listOf(
            host.getString(R.string.dpi_up_to_20_strategies_1_pass),
            host.getString(R.string.dpi_all_supported_strategies_3_passes),
            host.getString(R.string.dpi_choose_strategies_and_limits),
            host.getString(R.string.dpi_screen_candidates_and_retest_finalists)
        )) { label, info -> label + "\n" + info }) {
            setup(it)
        }
    }
    private fun setup(which: Int) {
        val saved = dao.list("targets")
        val presets = listOf(
            host.getString(R.string.dpi_general) to TargetSet.general,
            host.getString(R.string.dpi_video) to TargetSet(listOf("https://www.youtube.com/")),
            host.getString(R.string.dpi_development) to TargetSet(listOf("https://github.com/")),
        )
        val groups = presets.map { (label, targets) ->
            label + "\n" + targets.defaults.joinToString(" · ") { java.net.URI(it).host.removePrefix("www.") }
        } + saved.map { it.label + "\n" + host.getString(R.string.dpi_target_count, it.payload.lines().size) }
        menu(host.getString(R.string.dpi_sites_https), groups + host.getString(R.string.dpi_new_list)) { index ->
            if (index==groups.size) {
                prompt(host.getString(R.string.dpi_list_name)) { name ->
                    prompt(host.getString(R.string.dpi_one_address_per_line),hint="https://example.org/") {
                        val urls = Library.targets(it)
                        dao.put(StrategyRecord("targets",name,urls.joinToString("\n")))
                        selectCandidates(which,TargetSet(urls))
                    }
                }
            } else if (index < presets.size) selectCandidates(which, presets[index].second)
            else {
                val item = saved[index-presets.size]
                menu(item.label,listOf(host.getString(R.string.dpi_use_list),host.getString(R.string.dpi_edit),host.getString(R.string.dpi_remove))) {
                    when(it) {
                        0 -> selectCandidates(which,TargetSet(Library.targets(item.payload)))
                        1 -> prompt(item.label,item.payload) { text ->
                            dao.put(StrategyRecord("targets",item.label,Library.targets(text).joinToString("\n")))
                        }
                        2 -> dao.remove(item)
                    }
                }
            }
        }
    }

    private fun selectCandidates(which: Int, urls: TargetSet) {
        if (which==4) return configure(which,urls,listOf(raw()))
        if (which == 3) {
            val library = (listOf(raw()) + Library.candidates()).distinct()
                .filter { it.isNotBlank() && warning(it).isEmpty() }
            val groups = listOf(library) + Strategy.families()
            val titles = listOf(host.getString(R.string.dpi_strategy_library), "TCP OOB + UDP",
                host.getString(R.string.dpi_tcp_split), host.getString(R.string.dpi_tls_split),
                host.getString(R.string.dpi_mixed), host.getString(R.string.dpi_multi),
                host.getString(R.string.dpi_minor), host.getString(R.string.dpi_minor_tcp),
                host.getString(R.string.dpi_decoy))
            val labels = groups.mapIndexed { i, group -> titles[i] + " (" + group.size + ")\n" + group.firstOrNull().orEmpty() }
            val enabled = BooleanArray(groups.size) { true }
            DpiSheet(host, host.getString(R.string.dpi_pool)).choices(labels, emptyList(), enabled) {
                val chosen = groups.filterIndexed { i, _ -> enabled[i] }
                configure(which, urls, Strategy.mix(chosen, Int.MAX_VALUE))
            }
            return
        }
        val candidates = (listOf(raw()) + Library.candidates()).filter { it.isNotBlank() }.distinct()
        when(which) {
            0 -> configure(which,urls,candidates.take(20))
            1 -> configure(which,urls,candidates)
            else -> {
                val checked = BooleanArray(candidates.size) { it==0 }
                DpiSheet(host,host.getString(R.string.dpi_strategies)).choices(candidates,emptyList(),checked) {
                    configure(which,urls,candidates.filterIndexed { i,_ -> checked[i] })
                }
            }
        }
    }

    private fun configure(which: Int, targets: TargetSet, candidates: List<String>) {
        val valid = candidates.filter { it.isNotBlank() && warning(it).isEmpty() }
        if (valid.isEmpty()) return toast(host.getString(R.string.dpi_select_a_supported_strategy))
        val panel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (4 * resources.displayMetrics.density).toInt()
            setPadding(pad,0,pad,0)
        }
        val selected = targets.initial(quick = which == 0).toMutableSet()
        val countLabel = TextView(host).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            textSize = 15f
            panel.addView(this)
        }
        val chips = com.google.android.material.chip.ChipGroup(host)
        panel.addView(chips)
        fun updateSelection() {
            countLabel.text = host.getString(R.string.dpi_selected_targets, selected.size, targets.urls.size)
        }
        updateSelection()
        targets.urls.forEach { url ->
            val uri = java.net.URI(url)
            val short = uri.host.removePrefix("www.")
            val label = if (targets == TargetSet.general) short else url.removePrefix("https://").removeSuffix("/")
            chips.addView(com.google.android.material.chip.Chip(host).apply {
                text = label
                contentDescription = url
                setOnLongClickListener { show(host.getString(R.string.dpi_details),url); true }
                isCheckable = true
                isCheckedIconVisible = true
                isChecked = url in selected
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(url) else selected.remove(url)
                    updateSelection()
                }
            })
        }
        val spacing = (12 * host.resources.displayMetrics.density).toInt()
        chips.setPadding(0, spacing / 2, 0, spacing)
        fun number(title: String, default: Int): EditText {
            val wrapper = com.google.android.material.textfield.TextInputLayout(host).apply {
                boxBackgroundMode = com.google.android.material.textfield.TextInputLayout.BOX_BACKGROUND_OUTLINE
                hint = title
                setPadding(0,10,0,12)
                panel.addView(this)
            }
            return com.google.android.material.textfield.TextInputEditText(wrapper.context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(default.toString())
                wrapper.addView(this)
            }
        }
        val advanced = which==2 || which==3
        val count = if (which==3) number(host.getString(R.string.dpi_candidate_limit) + " (1–" + valid.size + ")", valid.size) else null
        val repeats = if (advanced) number(host.getString(R.string.dpi_repeats) + " (1–10)",3) else null
        val seconds = number(host.getString(R.string.dpi_seconds) + " (5–3600)",when(which){0->60;4->30;else->300})
        val workers = if (advanced) number(host.getString(R.string.dpi_parallel_tests) + " (1–4)",2) else null
        if (which != 3) panel.addView(TextView(host).apply {
            text = host.getString(R.string.dpi_valid_count, valid.size, candidates.size)
            setPadding(0, spacing / 2, 0, spacing / 2)
        })
        val remote = DnsServers.splitDnsAddresses(DataStore.remoteDns).firstOrNull()
        val resolver = remote?.let { DnsServers.parseDnsAddress(it).address }?.takeIf {
            it.type in setOf("tcp", "udp", "https", "tls") &&
                Hosts.isIpAddress(it.server)
        }
        val dns = RadioGroup(host)
        fun dnsOption(label: String) = RadioButton(host).apply {
            id = android.view.View.generateViewId()
            text = label
            dns.addView(this)
        }
        dnsOption(host.getString(R.string.dpi_system_dns))
        val appDns = resolver?.let { dnsOption(host.getString(R.string.dpi_configured_dns, remote)) }
        val doh = if (resolver?.isCloudflareDoh() == true) null
            else dnsOption(host.getString(R.string.dpi_cloudflare_dns_test_only))
        dns.check(appDns?.id ?: checkNotNull(doh).id)
        panel.addView(TextView(host).apply { setText(R.string.dpi_dns_note) })
        panel.addView(dns)
        val box = DpiSheet(host,host.getString(R.string.dpi_https_access_test))
        box.content(ScrollView(host).apply { addView(panel) })
        box.action(host.getString(R.string.dpi_start)) {
            val urls = targets.selected(selected)
            if (urls.isEmpty()) {
                toast(host.getString(R.string.dpi_pick_site))
                return@action false
            }
            fun EditText.read(range: IntRange): Int {
                val value = text.toString().toIntOrNull()
                if (value==null || value !in range) { error = range.toString(); throw IllegalArgumentException() }
                return value
            }
            try {
                val args = if (count==null) valid else valid.take(count.read(1..valid.size))
                engine.start(TestPlan(args,urls,repeats?.read(1..10) ?: if (which==1) 3 else 1,
                    seconds.read(5..3600),workers?.read(1..4) ?: 1,which==3,network(),doh?.isChecked == true,
                    resolver?.takeIf { appDns?.isChecked == true }))
                true
            } catch (_: IllegalArgumentException) { false }
        }
        box.show()
    }

    private fun summary(session: Session): String = session.network + " · " +
        (if (session.screened > 0)
            host.getString(R.string.dpi_final_counts, session.screened, session.rows.size, session.total)
        else host.getString(R.string.dpi_tested, session.rows.size, session.total)) + " · " + when(session.status) {
            "dns" -> host.getString(R.string.dpi_no_tests)
            "screen" -> host.getString(R.string.dpi_preliminary_only)
            "partial" -> host.getString(R.string.dpi_incomplete)
            else -> host.getString(R.string.dpi_completed)
        }

    private fun results(session: Session, expanded: Boolean = false) {
        val rows = if (expanded) session.rows else session.rows.filter { it.successes > 0 }
        val hidden = session.rows.size - rows.size
        val scores = rows.mapIndexed { index, row ->
            val score = if (row.passed == 0 && row.successes > 0) host.getString(R.string.dpi_unstable)
            else if (row.passed == 0) {
                val reason = row.samples.flatten().distinct().take(2).joinToString(" / ")
                listOf(host.getString(R.string.dpi_no_sites), reason).filter { it.isNotEmpty() }.joinToString(" · ")
            } else host.getString(R.string.dpi_target_score, row.passed, row.targets.size) + " · ${row.median} ms"
            val requests = row.samples.sumOf { it.size }
            val attempts = if (requests > row.targets.size)
                " · ${row.successes}/$requests " + host.getString(R.string.dpi_requests) else ""
            Strategy.resultName(row.args, index + 1, host.getString(R.string.dpi_strategy_input)) + "\n" + score + attempts
        }
        val base = session.baseline
        val header = listOfNotNull(base?.let {
            host.getString(R.string.dpi_direct_connection) + "\n" +
                host.getString(R.string.dpi_target_score, it.passed, it.targets.size) +
                if (it.passed > 0) " · ${it.median} ms" else ""
        })
        val more = if (hidden > 0) listOf(host.getString(R.string.dpi_show_failed, hidden)) else emptyList()
        val items = header + scores + more
        val icons = header.map { R.drawable.ic_action_dns } +
            rows.map { when {
                it.passed > 0 -> R.drawable.ic_baseline_check_circle_24
                it.successes > 0 -> R.drawable.ic_baseline_info_24
                else -> R.drawable.ic_baseline_code_24
            } } +
            more.map { R.drawable.ic_baseline_view_list_24 }
        DpiSheet(host, host.getString(R.string.dpi_results_title)).apply {
            val retry = engine.retryPlan(session)
            if (retry != null) {
                action(host.getString(R.string.dpi_retry_doh)) { engine.start(retry); true }
            }
            action(host.getString(R.string.dpi_new_test), secondary = retry != null) { chooseMode(); true }
            choices(items, icons, overview = verdict(session) to metrics(session)) { idx ->
                if (idx >= header.size + rows.size) {
                    results(session, expanded = true)
                    return@choices
                }
                val row = if (idx < header.size) checkNotNull(base) else rows[idx - header.size]
                val detail = (if (row.args.isNotEmpty()) row.args + "\n\n" else "") + row.targets.mapIndexed { i,target ->
                    target + "\n" + row.samples[i].joinToString(" · ") { if (it.toLongOrNull()!=null) "$it ms" else it }
                }.joinToString("\n\n")
                if (idx<header.size) { show(header[idx],detail); return@choices }
                val actions = buildList {
                    if (row.passed > 0 && session.status != "screen") {
                        add(R.string.dpi_apply_directly to R.drawable.ic_baseline_check_circle_24)
                    }
                    add(R.string.dpi_details to R.drawable.ic_baseline_info_24)
                    add(R.string.dpi_edit_only to R.drawable.ic_baseline_tune_24)
                    add(R.string.dpi_save_as_favorite to R.drawable.ic_av_playlist_add)
                    add(R.string.dpi_copy_command to R.drawable.ic_content_copy)
                }
                DpiSheet(host, scores[idx - header.size]).choices(
                    actions.map { host.getString(it.first) }, actions.map { it.second }
                ) { choice ->
                    when (actions[choice].first) {
                        R.string.dpi_apply_directly -> chooseDestination(row.args)
                        R.string.dpi_details -> show(host.getString(R.string.dpi_details), detail)
                        R.string.dpi_edit_only -> transfer(row.args)
                        R.string.dpi_save_as_favorite -> favorite(row.args)
                        R.string.dpi_copy_command -> host.getSystemService(android.content.ClipboardManager::class.java)
                            ?.setPrimaryClip(android.content.ClipData.newPlainText("ByeDPI", row.args))
                    }
                }
            }
        }
    }

    private fun chooseDestination(args: String) {
        if (warning(args).isNotEmpty()) return toast(validation(args))
        val name = DataStore.profileCacheStore.getString("name").orEmpty().ifBlank {
            if (DataStore.editingId > 0) "ByeDPI #${DataStore.editingId}" else host.getString(R.string.dpi_open_draft)
        }
        val current = host.getString(R.string.dpi_current_target) + "\n" + name
        val separate = host.getString(R.string.dpi_new_target) + "\n" + host.getString(R.string.dpi_new_target_hint)
        DpiSheet(host, host.getString(R.string.dpi_destination)).choices(
            listOf(current, separate), listOf(R.drawable.ic_baseline_tune_24, R.drawable.ic_av_playlist_add)
        ) { index ->
            confirmDestination(args, if (index == 0) name else null)
        }
    }

    private fun confirmDestination(args: String, current: String?) {
        val name = if (current == null) EditText(host).apply {
            hint = host.getString(R.string.profile_name)
            setSingleLine()
            setText("ByeDPI · Auto")
            selectAll()
        } else null
        fun confirm(connect: Boolean): Boolean {
            val newName = name?.text?.toString()?.trim()
            if (newName != null && newName.isEmpty()) {
                name?.error = host.getString(R.string.dpi_invalid_input)
                return false
            }
            val target = StrategyTest.Destination(args, newName)
            val intent = if (connect && DataStore.serviceMode == Key.MODE_VPN) VpnService.prepare(host) else null
            if (intent == null) saveDestination(target, connect)
            else {
                engine.pendingDestination = target
                permission.launch(intent)
            }
            return true
        }
        DpiSheet(host, current ?: host.getString(R.string.dpi_new_target)).apply {
            content(LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                if (name != null) addView(name)
                addView(TextView(host).apply {
                    text = host.getString(if (current == null) R.string.dpi_new_target_hint else R.string.dpi_current_hint)
                })
                addView(TextView(host).apply {
                    typeface = android.graphics.Typeface.MONOSPACE
                    text = args
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            })
            action(host.getString(R.string.dpi_save_connect)) { confirm(true) }
            action(host.getString(R.string.dpi_save_only), secondary = true) { confirm(false) }
            show()
        }
    }

    private fun saveDestination(target: StrategyTest.Destination, connect: Boolean) {
        if (engine.saving) return
        val current = target.newName == null
        val next = if (current) {
            transfer(target.args)
            if (!connect) return host.requestSave()
            host.validatedDraft() ?: return
        } else ByeDpi().apply {
            name = checkNotNull(target.newName)
            args = target.args
        }
        val editingId = if (current) DataStore.editingId else null
        val group = DataStore.editingGroup
        engine.saving = true
        host.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { ManagedProfile.apply(next, editingId, group, connect) }
                toast(host.getString(R.string.dpi_saved) + " · " + next.name.ifBlank { "ByeDPI" })
                if (current) host.finish()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { toast(host.getString(R.string.dpi_operation_failed) + " · " + e.javaClass.simpleName) }
            finally { engine.saving = false }
        }
    }
}
