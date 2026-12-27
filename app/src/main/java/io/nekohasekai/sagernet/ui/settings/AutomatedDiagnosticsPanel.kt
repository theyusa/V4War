package io.nekohasekai.sagernet.ui.settings

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.databinding.LayoutAutomatedDiagnosticsBinding
import io.nekohasekai.sagernet.diagnostics.*
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.ui.ProfileSelectActivity
import io.nekohasekai.sagernet.ui.SaveDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/** Diagnostics card; neither a view nor a dialog owns the running test. */
class AutomatedDiagnosticsPanel(private val host: Fragment) {
    private val controller = AutomatedDiagnosticsController
    private var binding: LayoutAutomatedDiagnosticsBinding? = null

    private data class ProfileChoice(val target: DiagnosticProfileTarget, val label: String)
    private data class MatrixDraft(val plan: List<DiagnosticPlanItem>, val profiles: MutableList<ProfileChoice> = mutableListOf())
    private var matrixDraft: MatrixDraft? = null
    private val matrixPicker = host.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val draft = matrixDraft ?: return@registerForActivityResult
        if (!matrixCurrent(draft)) { matrixDraft = null; return@registerForActivityResult }
        val id = if (result.resultCode == Activity.RESULT_OK) result.data?.getLongExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, 0L) ?: 0L else 0L
        if (id <= 0L) { showMatrixDraft(draft); return@registerForActivityResult }
        host.lifecycleScope.launch {
            val choice = withContext(Dispatchers.IO) { readProfileChoice(id) }
            if (!matrixCurrent(draft)) return@launch
            if (choice == null) notify(R.string.automated_selected_profile_missing)
            else if (draft.profiles.any { it.target.id == id }) notify(R.string.automated_matrix_duplicate)
            else if (draft.profiles.size < DiagnosticProfileMatrix.MAX_PROFILES) draft.profiles.add(choice)
            showMatrixDraft(draft)
        }
    }

    private fun readProfileChoice(id: Long): ProfileChoice? = runCatching {
        val row = SagerDatabase.proxyDao.getById(id) ?: return@runCatching null
        ProfileChoice(DiagnosticProfileTarget(row.id, DiagnosticProfileTarget.stamp(row.id, row.groupId, row.type, row.outboundJson)),
            "${row.displayName().take(120)} (${row.displayType().take(32)})")
    }.getOrNull()

    private fun matrixCurrent(draft: MatrixDraft): Boolean = binding != null && host.isAdded && matrixDraft === draft &&
        !controller.state.value.running && controller.state.value.plan == draft.plan

    private fun showMatrixDraft(draft: MatrixDraft) {
        if (!matrixCurrent(draft)) return
        val dialog = MaterialAlertDialogBuilder(host.requireContext()).setTitle(R.string.automated_profile_matrix)
            .setMessage(buildString {
                appendLine(host.getString(R.string.automated_matrix_select, DiagnosticProfileMatrix.MAX_PROFILES))
                draft.profiles.forEachIndexed { index, choice ->
                    appendLine(); append(host.getString(R.string.automated_profile_alias, index + 1)); append(": "); append(choice.label)
                }
            })
            .setPositiveButton(R.string.automated_matrix_add) { _, _ ->
                if (matrixCurrent(draft)) try { matrixPicker.launch(Intent(host.requireContext(), ProfileSelectActivity::class.java)) }
                catch (_: Exception) { matrixDraft = null; notify(R.string.automated_selected_profile_missing) }
            }
            .setNeutralButton(R.string.automated_matrix_continue) { _, _ ->
                if (matrixCurrent(draft)) { matrixDraft = null; confirmLive(draft.plan, matrix = draft.profiles.toList()) }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> matrixDraft = null }
            .setOnCancelListener { matrixDraft = null }.show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = draft.profiles.size < DiagnosticProfileMatrix.MAX_PROFILES
        dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).isEnabled = draft.profiles.size >= 2
    }

    private val openScenario = host.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importScenario(uri)
    }
    private val saveReport = host.registerForActivityResult(SaveDocument(MIME)) { uri ->
        val report = pendingExport.also { pendingExport = null }
        if (uri != null && report != null) exportReport(uri, report)
    }

    fun bind(view: View) {
        val b = LayoutAutomatedDiagnosticsBinding.bind(view.findViewById(R.id.automated_diagnostics))
        binding = b
        b.automatedChoose.setOnClickListener { chooseTests() }
        b.automatedCustom.setOnClickListener { chooseCustomSource() }
        b.automatedStart.setOnClickListener {
            if (controller.state.value.running) controller.stop() else startPlan()
        }
        b.automatedResults.setOnClickListener { controller.state.value.report?.let(::showResults) }
        b.automatedSave.setOnClickListener {
            controller.state.value.report?.let { report ->
                pendingExport = report
                try { saveReport.launch(fileName(report)) }
                catch (_: Exception) { pendingExport = null; notify(R.string.automated_report_error) }
            }
        }
        b.automatedShare.setOnClickListener { controller.state.value.report?.let(::shareReport) }
        render(controller.state.value)
        host.viewLifecycleOwner.lifecycleScope.launch {
            host.viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                controller.state.collect(::render)
            }
        }
    }

    fun unbind() { binding = null }

    private fun render(state: AutomatedDiagnosticsController.State) {
        val b = binding ?: return
        val checks = state.plannedChecks
        b.automatedScope.setText(when {
            state.plan.any { it.scenario.requiresLiveTraffic } -> R.string.automated_live_scope
            state.plan.any { item -> item.scenario.steps.any { it.evidence == DiagnosticEvidence.DEVICE_STATE } } -> R.string.automated_observation_scope
            else -> R.string.automated_diagnostics_scope
        })
        b.automatedPlan.text = host.getString(R.string.automated_plan_summary, state.totalRuns, checks)
        b.automatedPlanDetails.text = state.plan.joinToString("\n") { item ->
            val label = if (item.source == null) name(item.reportId) else item.scenario.name
            val evidence = if (item.scenario.steps.any { it.evidence == DiagnosticEvidence.EXTERNAL_NETWORK }) R.string.automated_evidence_external
            else if (item.scenario.steps.any { it.evidence == DiagnosticEvidence.DNS_RESOLUTION }) R.string.automated_evidence_dns_resolution
            else if (item.scenario.requiresLiveTraffic) R.string.automated_evidence_vpn
            else if (item.scenario.steps.any { it.evidence == DiagnosticEvidence.DEVICE_STATE }) R.string.automated_evidence_device
            else if (item.scenario.steps.any { it.evidence == DiagnosticEvidence.LOCAL_RUNTIME })
                R.string.automated_evidence_native else R.string.automated_evidence_config
            "$label · ${host.getString(evidence)}"
        }
        b.automatedChoose.isEnabled = !state.running
        b.automatedCustom.isEnabled = !state.running
        b.automatedStart.isEnabled = !state.stopping
        b.automatedStart.setText(if (state.running) R.string.stop else R.string.automated_start)
        b.automatedStop.isVisible = false
        b.automatedProgress.visibility = if (state.running) View.VISIBLE else View.INVISIBLE
        b.automatedProgress.max = state.totalRuns.coerceAtLeast(1)
        b.automatedProgress.setProgressCompat(state.completed, false)
        val report = state.report
        b.automatedStatus.text = when {
            state.stopping -> host.getString(R.string.automated_stopping)
            state.running -> host.getString(R.string.automated_running,
                (state.completed + 1).coerceAtMost(state.totalRuns), state.totalRuns, name(state.currentReportId))
            report != null -> buildString {
                append(host.getString(R.string.automated_complete,
                    report.scenarios.count { it.status == DiagnosticStatus.PASS }, report.scenarios.size,
                    report.assertions.count { it.status == DiagnosticStatus.PASS }, report.plannedAssertions))
                report.scenarios.groupingBy { it.status }.eachCount().forEach { (value, count) ->
                    appendLine(); append("${status(value)}: $count")
                }
                report.assertions.groupBy { it.evidence }.forEach { (type, steps) ->
                    appendLine(); append("${evidence(type)}: ${steps.count { it.status == DiagnosticStatus.PASS }}/${steps.size}")
                }
                report.scenarios.singleOrNull()?.steps?.singleOrNull()?.let { step ->
                    appendLine(); appendLine(); append(step.message)
                }
            }
            else -> ""
        }
        b.automatedStatus.isVisible = true
        b.automatedResults.isVisible = true
        b.automatedResults.isEnabled = report != null && !state.running
        b.automatedExport.isVisible = true
        b.automatedShare.isEnabled = report != null && !state.running
        b.automatedSave.isEnabled = report != null && !state.running
    }

    private fun startPlan() {
        val plan = controller.state.value.plan
        if (plan.any { it.reportId == DiagnosticProfileMatrix.SCENARIO_ID }) {
            if (plan.size != 1) { showPlanConflict(R.string.automated_matrix_run_alone, plan); return }
            val draft = MatrixDraft(plan)
            matrixDraft = draft
            showMatrixDraft(draft)
            return
        }
        if (plan.size != 1 && plan.any { it.reportId in setOf("network-recovery", "selector-transition", "core-restart") }) {
            showPlanConflict(R.string.automated_recovery_run_alone, plan)
            return
        }
        if (plan.none { it.scenario.requiresLiveTraffic }) { controller.start(); return }
        if (plan.none { it.reportId == "selected-profile-https" }) { confirmLive(plan); return }
        val id = DataStore.selectedProxy
        host.lifecycleScope.launch {
            val choice = withContext(Dispatchers.IO) { readProfileChoice(id) }
            if (binding == null || !host.isAdded || controller.state.value.running || controller.state.value.plan != plan) return@launch
            if (id <= 0 || choice == null || DataStore.selectedProxy != id) {
                notify(R.string.automated_selected_profile_missing)
                return@launch
            }
            confirmLive(plan, selected = choice)
        }
    }

    private fun showPlanConflict(message: Int, plan: List<DiagnosticPlanItem>) {
        MaterialAlertDialogBuilder(host.requireContext()).setTitle(R.string.automated_choose)
            .setMessage(host.getString(message) + "\n\n" + plan.joinToString("\n") { name(it.reportId) })
            .setPositiveButton(R.string.automated_choose) { _, _ -> chooseTests() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun confirmLive(plan: List<DiagnosticPlanItem>, selected: ProfileChoice? = null, matrix: List<ProfileChoice> = emptyList()) {
        MaterialAlertDialogBuilder(host.requireContext()).setTitle(R.string.automated_live_confirm_title)
            .setMessage(buildString {
                val selectedLive = plan.filter { it.scenario.requiresLiveTraffic }.map { it.reportId }
                val targets = buildList {
                    if (selectedLive.any { !it.startsWith("vpn-dns-") && it != "direct-doq" }) add(DiagnosticProbeTargets.VPN_HTTPS)
                    if (selectedLive.any { it.startsWith("vpn-dns-") || it == "direct-doq" }) add(DiagnosticProbeTargets.VPN_DNS_HOST)
                    if ("direct-doq" in selectedLive) add("dns.adguard-dns.com (94.140.14.14:853)")
                    if ("vpn-dns-transport-udp" in selectedLive || "vpn-dns-transport-tcp" in selectedLive) add("8.8.8.8:53")
                    if ("vpn-dns-transport-dot" in selectedLive) add("dns.google (8.8.8.8:853)")
                    if ("vpn-dns-transport-doh" in selectedLive) add("https://dns.google/dns-query (8.8.8.8:443)")
                }
                append(host.getString(R.string.automated_live_confirm, targets.joinToString(", ")))
                if (selectedLive.any { it in setOf("vpn-dns-a", "vpn-dns-aaaa") }) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_dns_note)) }
                if ("network-recovery" in selectedLive) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_recovery_note)) }
                if ("selector-transition" in selectedLive) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_selector_transition_note)) }
                if ("core-restart" in selectedLive) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_core_restart_note)) }
                if (selectedLive.any { it.startsWith("vpn-dns-transport-") }) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_dns_transport_note)) }
                if ("vpn-http3" in selectedLive) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_http3_note)) }
                if ("vpn-https" in selectedLive) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_vpn_note)) }
                if ("direct-doq" in selectedLive) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_doq_note)) }
                if ("direct-https" in selectedLive) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_direct_note)) }
                if ("current-outbound-https" in selectedLive) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_outbound_note)) }
                if (selected != null) { appendLine(); appendLine(); append(host.getString(R.string.automated_live_selected_note, selected.label)) }
                if (matrix.isNotEmpty()) {
                    appendLine(); appendLine(); appendLine(host.getString(R.string.automated_matrix_consent))
                    matrix.forEachIndexed { index, choice -> appendLine("${host.getString(R.string.automated_profile_alias, index + 1)}: ${choice.label}") }
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.automated_start) { _, _ ->
                if (controller.state.value.plan == plan && (selected == null || DataStore.selectedProxy == selected.target.id)) {
                    if (!controller.start(confirmedLive = true, selectedProfile = selected?.target,
                            matrixProfiles = matrix.map { it.target }, matrixLabels = matrix.map { it.label })) notify(R.string.automated_plan_changed)
                } else notify(R.string.automated_plan_changed)
            }.show()
    }

    private fun chooseTests() {
        val cases = controller.builtIns
        val selected = controller.state.value.plan
        val checked = BooleanArray(cases.size) { cases[it] in selected }
        MaterialAlertDialogBuilder(host.requireContext())
            .setTitle(R.string.automated_choose)
            .setMultiChoiceItems(cases.map { name(it.reportId) }.toTypedArray(), checked) { _, index, value -> checked[index] = value }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (!controller.select(cases.filterIndexed { index, _ -> checked[index] })) notify(R.string.automated_choose_empty)
            }.show()
    }

    private fun chooseCustomSource() {
        MaterialAlertDialogBuilder(host.requireContext()).setTitle(R.string.automated_custom)
            .setItems(arrayOf(host.getString(R.string.automated_paste), host.getString(R.string.automated_import))) { _, which ->
                if (which == 0) pasteScenario() else try { openScenario.launch(arrayOf("application/json", "text/plain")) }
                catch (_: Exception) { notify(R.string.automated_file_error) }
            }.show()
    }

    private fun pasteScenario() {
        val context = host.requireContext()
        val input = EditText(context).apply {
            setHint(R.string.automated_json_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = android.graphics.Typeface.MONOSPACE
            minLines = 5
            maxLines = 10
            filters = arrayOf(InputFilter.LengthFilter(DiagnosticScenarioParser.MAX_LENGTH + 1))
            controller.state.value.plan.singleOrNull()?.source?.let { setText(it) }
        }
        val container = FrameLayout(context).apply {
            val inset = (24 * resources.displayMetrics.density).toInt()
            setPadding(inset, 0, inset, 0)
            addView(input, FrameLayout.LayoutParams(-1, -2))
        }
        val dialog = MaterialAlertDialogBuilder(context).setTitle(R.string.automated_paste).setView(container)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val item = try { DiagnosticPlanItem.custom(input.text.toString()) } catch (_: Exception) { null }
                if (item == null) input.error = host.getString(R.string.automated_json_invalid)
                else { dialog.dismiss(); preview(item) }
            }
        }
        dialog.show()
    }

    private fun importScenario(uri: Uri) {
        val resolver = host.requireContext().applicationContext.contentResolver
        host.lifecycleScope.launch {
            val item = try {
                withContext(Dispatchers.IO) {
                    val input = resolver.openInputStream(uri) ?: error("Missing input")
                    val bytes = input.use {
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        while (true) {
                            val count = it.read(buffer)
                            if (count < 0) break
                            require(out.size() + count <= DiagnosticScenarioParser.MAX_LENGTH * 4)
                            out.write(buffer, 0, count)
                        }
                        out.toByteArray()
                    }
                    DiagnosticPlanItem.custom(Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString())
                }
            } catch (_: Exception) { null }
            if (binding != null && host.isAdded && !controller.state.value.running) {
                if (item == null) notify(R.string.automated_file_error) else preview(item)
            }
        }
    }

    private fun preview(item: DiagnosticPlanItem) {
        val matrixCases = item.scenario.steps.count { it is DiagnosticStep.ResetOverlay }
        val summary = buildString {
            append(host.getString(R.string.automated_custom_preview, item.scenario.name,
                item.scenario.steps.size, item.scenario.steps.count { it.isAssertion }))
            if (matrixCases > 0) { appendLine(); appendLine(); append(host.getString(R.string.automated_matrix_preview, matrixCases)) }
        }
        MaterialAlertDialogBuilder(host.requireContext()).setTitle(R.string.automated_custom_label)
            .setMessage(summary)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.automated_use_plan) { _, _ -> controller.select(listOf(item)) }.show()
    }

    private fun showResults(report: DiagnosticReport) {
        val detail = buildString {
            report.scenarios.forEach { result ->
                appendLine("${name(result.id)} · ${status(result.status)}")
                result.error?.let { appendLine(host.getString(R.string.automated_result_error, it)) }
                result.steps.forEach { step ->
                    appendLine(host.getString(R.string.automated_result_step, step.index + 1,
                        host.getString(if (step.assertion) R.string.automated_check else R.string.automated_setup),
                        status(step.status), evidence(step.evidence), step.durationMs, step.message))
                }
                appendLine()
            }
        }
        MaterialAlertDialogBuilder(host.requireContext()).setTitle(R.string.automated_results)
            .setMessage(detail).setPositiveButton(android.R.string.ok, null).show()
    }

    private fun exportReport(uri: Uri, report: DiagnosticReport) {
        val context = host.requireContext().applicationContext
        host.lifecycleScope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    val output = context.contentResolver.openOutputStream(uri) ?: error("Missing output")
                    output.use { it.write(report.toJson().toByteArray(Charsets.UTF_8)) }
                }.isSuccess
            }
            Toast.makeText(context, if (success) R.string.automated_report_saved else R.string.automated_report_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareReport(report: DiagnosticReport) {
        val context = host.requireContext()
        host.viewLifecycleOwner.lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val folder = File(context.cacheDir, "diagnostics").apply { mkdirs() }
                    File(folder, fileName(report)).apply { writeText(report.toJson()) }
                }
                val uri = FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".cache", file)
                val send = Intent(Intent.ACTION_SEND).setType(MIME).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri(file.name, uri)
                host.startActivity(Intent.createChooser(send, host.getString(R.string.share)))
            } catch (_: Exception) { if (host.isAdded) notify(R.string.automated_report_error) }
        }
    }

    private fun notify(resource: Int) = Toast.makeText(host.requireContext(), resource, Toast.LENGTH_SHORT).show()

    private fun name(id: String): String {
        DiagnosticProfileMatrix.aliasNumber(id)?.let { index ->
            val alias = host.getString(R.string.automated_profile_alias, index)
            return controller.state.value.aliasLabels[id]?.let { "$alias: $it" } ?: alias
        }
        return host.getString(when (id) {
        "fast-fail-config" -> R.string.automated_config_fast_fail
        "transport-policy-config" -> R.string.automated_config_transport_policy
        "quic-policy-route" -> R.string.automated_native_quic_policy
        "dns-cache-config" -> R.string.automated_config_dns
        "dns-topology-config" -> R.string.automated_config_dns_topology
        "app-proxy-config" -> R.string.automated_config_apps
        "tun-config" -> R.string.automated_config_tun
        "core-generated" -> R.string.automated_native_core
        "route-metadata" -> R.string.automated_native_metadata
        "device-vpn-state" -> R.string.automated_device_vpn
        "vpn-dns-transport-udp" -> R.string.automated_dns_udp
        "vpn-dns-transport-tcp" -> R.string.automated_dns_tcp
        "vpn-dns-transport-dot" -> R.string.automated_dns_dot
        "vpn-dns-transport-doh" -> R.string.automated_dns_doh
        "vpn-dns-aaaa" -> R.string.automated_vpn_dns_aaaa
        "vpn-dns-a" -> R.string.automated_vpn_dns_a
        "resource-history" -> R.string.automated_resource_history
        "selector-health" -> R.string.automated_selector_health
        "device-resources" -> R.string.automated_device_resources
        "route-walk" -> R.string.automated_native_route
        "selector-transition" -> R.string.automated_selector_transition
        "core-restart" -> R.string.automated_core_restart
        "network-recovery" -> R.string.automated_network_recovery
        "vpn-http3" -> R.string.automated_vpn_http3
        "vpn-https" -> R.string.automated_vpn_https
        "direct-doq" -> R.string.automated_direct_doq
        "direct-https" -> R.string.automated_direct_https
        DiagnosticProfileMatrix.SCENARIO_ID -> R.string.automated_profile_matrix
        "selected-profile-https" -> R.string.automated_selected_profile_https
        "current-outbound-https" -> R.string.automated_current_outbound_https
        else -> R.string.automated_custom_label
    })

    }

    private fun status(value: DiagnosticStatus): String = host.getString(when (value) {
        DiagnosticStatus.PASS -> R.string.automated_status_pass
        DiagnosticStatus.FAIL -> R.string.automated_status_fail
        DiagnosticStatus.WARN -> R.string.automated_status_warn
        DiagnosticStatus.SKIP -> R.string.automated_status_skip
        DiagnosticStatus.BLOCKED -> R.string.automated_status_blocked
        DiagnosticStatus.TIMEOUT -> R.string.automated_status_timeout
        DiagnosticStatus.INCONCLUSIVE -> R.string.automated_status_inconclusive
        DiagnosticStatus.CANCELLED -> R.string.automated_status_cancelled
    })

    private fun evidence(value: DiagnosticEvidence): String = host.getString(when (value) {
        DiagnosticEvidence.CONFIGURATION -> R.string.automated_evidence_config
        DiagnosticEvidence.LOCAL_RUNTIME -> R.string.automated_evidence_native
        DiagnosticEvidence.VPN_TRAFFIC -> R.string.automated_evidence_vpn
        DiagnosticEvidence.EXTERNAL_NETWORK -> R.string.automated_evidence_external
        DiagnosticEvidence.DEVICE_STATE -> R.string.automated_evidence_device
        DiagnosticEvidence.DNS_RESOLUTION -> R.string.automated_evidence_dns_resolution
    })

    private companion object {
        const val MIME = "application/json"
        // Keeps the selected report across recreation while the system document picker is open.
        var pendingExport: DiagnosticReport? = null
        fun fileName(report: DiagnosticReport) = "automated-diagnostics-${report.startedAtMs}.json"
    }
}
