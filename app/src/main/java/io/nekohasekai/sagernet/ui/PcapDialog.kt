package io.nekohasekai.sagernet.ui

import android.app.Dialog
import android.content.ClipData
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.format.DateFormat
import android.text.format.Formatter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.proto.PcapStorage
import io.nekohasekai.sagernet.bg.proto.PcapStorage.Recording
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.PcapLimits
import io.nekohasekai.sagernet.databinding.DialogPcapBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

class PcapDialog : DialogFragment() {
    companion object { const val RESULT = "pcap_settings_changed" }

    private var child: AlertDialog? = null
    private var refreshJob: Job? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext())
        val ui = DialogPcapBinding.inflate(android.view.LayoutInflater.from(builder.context))
        ui.captureEnabled.isChecked = DataStore.enablePcap
        ui.captureEnabled.setOnCheckedChangeListener { _, enabled -> DataStore.enablePcap = enabled }
        fun showLimits() {
            val limits = DataStore.pcapLimits
            ui.limits.text = getString(R.string.pcap_limits) + " · ${limits.fileMiB} / ${limits.totalMiB} MiB"
        }
        showLimits()
        ui.limits.setOnClickListener { editLimits { showLimits() } }
        return builder.setTitle(R.string.pcap_manage)
            .setView(ui.root)
            .setPositiveButton(R.string.navigation_close, null)
            .setNeutralButton(R.string.lan_sharing_action_refresh, null)
            .create().apply {
                setOnShowListener {
                    getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { refresh(ui) }
                    refresh(ui)
                }
            }
    }

    override fun onDismiss(dialog: DialogInterface) {
        if (isAdded) parentFragmentManager.setFragmentResult(RESULT, Bundle.EMPTY)
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        refreshJob?.cancel()
        child?.dismiss()
        child = null
        super.onDestroyView()
    }

    private fun editLimits(saved: () -> Unit) {
        val builder = MaterialAlertDialogBuilder(requireContext())
        val content = LinearLayout(builder.context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        fun field(label: Int, value: Int): TextInputEditText {
            val layout = TextInputLayout(content.context).apply { hint = getString(label) }
            val input = TextInputEditText(layout.context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(InputFilter.LengthFilter(4))
                setText(value.toString())
                setSelectAllOnFocus(true)
            }
            layout.addView(input)
            content.addView(layout)
            return input
        }
        val limits = DataStore.pcapLimits
        val file = field(R.string.pcap_file_limit, limits.fileMiB)
        val total = field(R.string.pcap_total_limit, limits.totalMiB)
        child = builder.setTitle(R.string.pcap_limits).setView(content)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.cag_reset, null)
            .show().apply {
                getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    file.setText(PcapLimits().fileMiB.toString())
                    total.setText(PcapLimits().totalMiB.toString())
                    total.error = null
                }
                getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val pair = PcapLimits.parse("${file.text},${total.text}")
                    if (pair == null) {
                        total.error = getString(R.string.pcap_limit_error)
                        total.requestFocus()
                    } else {
                        DataStore.pcapLimits = pair
                        saved()
                        dismiss()
                    }
                }
            }
    }

    private fun refresh(ui: DialogPcapBinding) {
        val context = requireContext().applicationContext
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            val files = withContext(Dispatchers.IO) {
                runCatching { PcapStorage.recordings(context) }.getOrNull()
            }
            ui.recordings.removeAllViews()
            if (files.isNullOrEmpty()) {
                ui.total.setText(if (files == null) R.string.service_status_unknown else R.string.pcap_no_files)
                return@launch
            }
            ui.total.text = getString(R.string.pcap_storage_summary, Formatter.formatFileSize(context, files.sumOf { it.bytes }))
            val date = DateFormat.getDateFormat(context)
            val time = DateFormat.getTimeFormat(context)
            for (record in files) {
                val modified = Date(record.modified)
                val title = "${date.format(modified)}  ${time.format(modified)} · ${Formatter.formatFileSize(context, record.bytes)}"
                val row = TextView(ui.root.context).apply {
                    val pad = (12 * resources.displayMetrics.density).toInt()
                    setPadding(0, pad, 0, 0)
                    text = if (record.active) "$title · ${getString(R.string.pcap_active)}" else title
                }
                ui.recordings.addView(row)
                if (record.active) continue
                val actions = LinearLayout(row.context)
                fun action(label: Int, prompt: Int, share: Boolean) {
                    actions.addView(MaterialButton(row.context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                        setText(label)
                        setOnClickListener {
                            child = MaterialAlertDialogBuilder(row.context).setTitle(title)
                                .setMessage(getString(prompt) + "\n\n" + record.file.name)
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(label) { _, _ -> act(ui, record, share) }.show()
                        }
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
                action(R.string.share, R.string.pcap_share_warning, true)
                action(R.string.delete, R.string.pcap_delete_confirm, false)
                ui.recordings.addView(actions)
            }
        }
    }

    private fun act(ui: DialogPcapBinding, record: Recording, share: Boolean) {
        val context = requireContext().applicationContext
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (share) {
                        val file = checkNotNull(PcapStorage.shareable(context, record))
                        FileProvider.getUriForFile(context, context.packageName + ".cache", file)
                    } else {
                        check(PcapStorage.remove(context, record))
                        null
                    }
                }
            }
            if (!isAdded || dialog?.isShowing != true) return@launch
            result.mapCatching { uri ->
                if (uri != null) {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/vnd.tcpdump.pcap"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri(record.file.name, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(send, getString(R.string.share)))
                }
            }.onFailure {
                Toast.makeText(context, if (share) R.string.pcap_share_failed else R.string.pcap_clear_failed, Toast.LENGTH_SHORT).show()
            }
            refresh(ui)
        }
    }
}
