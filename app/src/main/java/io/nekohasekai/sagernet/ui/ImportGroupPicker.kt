package io.nekohasekai.sagernet.ui

import android.content.DialogInterface
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import androidx.fragment.app.FragmentActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.databinding.LayoutImportGroupChoiceBinding
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.utils.HapticHelper.HapticKind
import io.nekohasekai.sagernet.utils.setHapticClickListener

/**
 * Lets the user choose where imported profile(s) go — Default empty/local group, the currently
 * open group, or a brand new group — consistently for both native protocols and external plugins.
 */
object ImportGroupPicker {

    fun pick(
        activity: FragmentActivity,
        title: CharSequence,
        message: CharSequence,
        suggestedNewGroupName: String = "",
        onSelected: (groupId: Long, switchToGroup: Boolean) -> Unit,
    ) {
        runOnDefaultDispatcher {
            val groups = GroupRepo.all()
            val currentGroup = GroupRepo.current()
            val defaultName = SagerDatabase.defaultGroupName()
            val defaultGroup = groups.firstOrNull { !it.isSubscription && it.name == defaultName }
                ?: groups.firstOrNull { !it.isSubscription }
                ?: groups.first()

            onMainDispatcher {
                if (activity.isFinishing || activity.isDestroyed) return@onMainDispatcher
                val binding = LayoutImportGroupChoiceBinding.inflate(activity.layoutInflater)
                binding.message.text = message

                val defaultDisplay = defaultGroup.name.ifBlank { defaultName }
                binding.choiceDefault.text = activity.getString(R.string.import_target_default, defaultDisplay)

                if (currentGroup.id != defaultGroup.id) {
                    binding.choiceCurrent.visibility = View.VISIBLE
                    val currentLabel = currentGroup.name.ifBlank { defaultName }
                    binding.choiceCurrent.text = if (currentGroup.isSubscription) {
                        activity.getString(R.string.import_target_current_sub, currentLabel)
                    } else {
                        activity.getString(R.string.import_target_current, currentLabel)
                    }
                } else {
                    binding.choiceCurrent.visibility = View.GONE
                }

                val dialog = MaterialAlertDialogBuilder(activity)
                    .setTitle(title)
                    .setView(binding.root)
                    .setNegativeButton(android.R.string.cancel, null)
                    .showExpressive()

                binding.choiceDefault.setHapticClickListener(HapticKind.SELECTION) {
                    dialog.dismiss()
                    onSelected(defaultGroup.id, defaultGroup.id != currentGroup.id)
                }
                binding.choiceCurrent.setHapticClickListener(HapticKind.SELECTION) {
                    dialog.dismiss()
                    onSelected(currentGroup.id, false)
                }
                binding.choiceNew.setHapticClickListener {
                    dialog.dismiss()
                    promptNewGroup(activity, suggestedNewGroupName, onSelected)
                }
            }
        }
    }

    private fun promptNewGroup(
        activity: FragmentActivity,
        suggestedName: String,
        onSelected: (groupId: Long, switchToGroup: Boolean) -> Unit,
    ) {
        val pad = dp2px(20)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp2px(8), pad, 0)
        }
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.import_new_group_hint)
            setSingleLine()
            val trimmed = suggestedName.trim()
            if (trimmed.isNotEmpty()) {
                setText(trimmed)
                setSelection(0, trimmed.length)
            }
        }
        container.addView(input)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.import_new_group_title)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .showExpressive()

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val name = input.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                input.error = activity.getString(R.string.import_new_group_empty)
                return@setOnClickListener
            }
            dialog.dismiss()
            runOnDefaultDispatcher {
                val created = GroupRepo.add(ProxyGroup(name = name))
                onMainDispatcher {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        onSelected(created.id, true)
                    }
                }
            }
        }
    }
}
