package io.nekohasekai.sagernet.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.ktx.showExpressive
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.GroupRepo
import io.nekohasekai.sagernet.group.SubscriptionClient
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.outbound.`import`.ReportAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The change window of a manual subscription update (GroupUpdater's MessageBoxScrollable "Change of <group>"),
 * and the observer that shows the queue's reports while the main window is started.
 */
object SubscriptionReportDialog {

    private const val PREVIEW_DIFF_LINES = 5

    /** The first of [actions] (ImportReport's action buttons) is the positive button, any others sit under the text. */
    fun show(context: Context, title: CharSequence, text: String, actions: List<ReportAction> = emptyList()) {
        val body = text.trim().ifEmpty { context.getString(R.string.grp_nothing) }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(20), dp2px(6), dp2px(20), dp2px(4))
        }
        buildReportContent(context, content, body)
        val scroll = NestedScrollView(context).apply { addView(content) }
        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(scroll)
            .setNeutralButton(R.string.action_copy) { _, _ -> SagerNet.trySetPrimaryClip(body) }
        val first = actions.firstOrNull()
        if (first == null) {
            builder.setPositiveButton(android.R.string.ok, null)
        } else {
            builder.setPositiveButton(first.label) { _, _ -> perform(context, first) }
            builder.setNegativeButton(android.R.string.ok, null)
        }
        val dialog = builder.showExpressive()
        for (action in actions.drop(1)) {
            content.addView(MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                setText(action.label)
                setOnClickListener {
                    dialog.dismiss()
                    perform(context, action)
                }
            })
        }
    }

    private fun buildReportContent(context: Context, root: LinearLayout, body: String) {
        val onSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val onVariant = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.LTGRAY)
        val surfaceCard = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainer, Color.DKGRAY)
        val outline = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, Color.GRAY)
        val green = ContextCompat.getColor(context, R.color.material_green_500)
        val blue = ContextCompat.getColor(context, R.color.material_blue_500)
        val amber = ContextCompat.getColor(context, R.color.material_amber_500)
        val red = ContextCompat.getColor(context, R.color.material_red_500)

        val errorTag = context.getString(R.string.validation_import_tag_error).trim().lowercase()
        val warningTag = context.getString(R.string.validation_import_tag_warning).trim().lowercase()
        val problemsHeading = context.getString(R.string.validation_import_problems).trim().lowercase()
        val paragraphs = body.split(Regex("""\r?\n\s*\r?\n""")).map { it.trim() }.filter { it.isNotEmpty() }

        // 1. Top summary pills for quick scanning
        val allLines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val addedCount = allLines.count { it.startsWith("[+] ") }
        val updatedCount = allLines.count { it.startsWith("[~] ") }
        val removedCount = allLines.count { it.startsWith("[-] ") }
        val taggedWarningCount = allLines.count { isWarningLine(it, warningTag) }
        val taggedErrorCount = allLines.count { isErrorLine(it, errorTag) }
        val untaggedErrorParas = paragraphs.count { para ->
            val lines = para.lines().map { it.trim() }.filter { it.isNotEmpty() }
            lines.none { isErrorLine(it, errorTag) || isWarningLine(it, warningTag) } && isErrorParagraph(para)
        }
        val untaggedWarningParas = paragraphs.count { para ->
            val lines = para.lines().map { it.trim() }.filter { it.isNotEmpty() }
            lines.none { isErrorLine(it, errorTag) || isWarningLine(it, warningTag) } && isWarningParagraph(para)
        }
        val warningCount = taggedWarningCount + untaggedWarningParas
        val errorCount = taggedErrorCount + untaggedErrorParas

        if (addedCount > 0 || updatedCount > 0 || removedCount > 0 || warningCount > 0 || errorCount > 0) {
            val pillRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp2px(10) }
            }
            if (addedCount > 0) pillRow.addView(makeStatPill(context, "+$addedCount", green))
            if (updatedCount > 0) pillRow.addView(makeStatPill(context, "~$updatedCount", blue))
            if (removedCount > 0) pillRow.addView(makeStatPill(context, "−$removedCount", red))
            if (warningCount > 0) pillRow.addView(makeStatPill(context, "⚠ $warningCount", amber))
            if (errorCount > 0) pillRow.addView(makeStatPill(context, "✕ $errorCount", red))
            root.addView(pillRow)
        }

        // 2. Structured paragraph / diff / callout cards
        for (para in paragraphs) {
            val lines = para.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val diffLines = lines.filter { isDiffLine(it) }
            val errLines = lines.filter { isErrorLine(it, errorTag) }
            val warnLines = lines.filter { isWarningLine(it, warningTag) }
            when {
                errLines.isNotEmpty() || warnLines.isNotEmpty() -> {
                    val otherLines = lines.filterNot { isErrorLine(it, errorTag) || isWarningLine(it, warningTag) }
                    val formattedErr = formatCalloutLines(errLines.map { stripLineTag(it, errorTag, warningTag) })
                    val formattedWarn = formatCalloutLines(warnLines.map { stripLineTag(it, errorTag, warningTag) })
                    if (errLines.isNotEmpty()) {
                        val msg = if (warnLines.isEmpty() && otherLines.isNotEmpty()) {
                            formattedErr + "\n" + otherLines.joinToString("\n")
                        } else {
                            formattedErr
                        }
                        root.addView(makeCalloutCard(context, context.getString(R.string.report_error_badge), msg, red, onSurface))
                    }
                    if (warnLines.isNotEmpty()) {
                        val msg = if (otherLines.isNotEmpty()) {
                            formattedWarn + "\n" + otherLines.joinToString("\n")
                        } else {
                            formattedWarn
                        }
                        root.addView(makeCalloutCard(context, context.getString(R.string.report_warning_badge), msg, amber, onSurface))
                    }
                }

                isErrorParagraph(para) -> {
                    val cleaned = stripLineTag(para, errorTag, warningTag)
                    root.addView(makeCalloutCard(context, context.getString(R.string.report_error_badge), cleaned, red, onSurface))
                }

                isWarningParagraph(para) -> {
                    val cleaned = stripLineTag(para, errorTag, warningTag)
                    root.addView(makeCalloutCard(context, context.getString(R.string.report_warning_badge), cleaned, amber, onSurface))
                }

                lines.firstOrNull()?.lowercase() == problemsHeading -> {
                    root.addView(makeNeutralCard(context, lines, surfaceCard, outline, onSurface, onVariant))
                }

                diffLines.isNotEmpty() -> {
                    val headerLines = lines.filterNot { isDiffLine(it) }
                    val header = headerLines.joinToString("\n").trimEnd(':')
                    root.addView(makeDiffCard(context, header, diffLines, surfaceCard, outline, onSurface, onVariant, green, blue, red))
                }

                else -> {
                    val tv = TextView(context).apply {
                        text = para
                        setTextColor(onSurface)
                        textSize = 13.5f
                        setLineSpacing(dp2px(2).toFloat(), 1.0f)
                        setTextIsSelectable(true)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { bottomMargin = dp2px(10) }
                    }
                    root.addView(tv)
                }
            }
        }
    }

    private fun isDiffLine(line: String): Boolean =
        line.startsWith("[+] ") || line.startsWith("[-] ") || line.startsWith("[~] ") || line.startsWith("[=] ")

    private fun isErrorLine(line: String, localizedTag: String): Boolean {
        val lower = line.lowercase()
        return (localizedTag.isNotEmpty() && lower.startsWith(localizedTag)) ||
            lower.startsWith("[hata]") || lower.startsWith("[error]")
    }

    private fun isWarningLine(line: String, localizedTag: String): Boolean {
        val lower = line.lowercase()
        return (localizedTag.isNotEmpty() && lower.startsWith(localizedTag)) ||
            lower.startsWith("[uyarı]") || lower.startsWith("[warning]") || lower.startsWith("[warn]")
    }

    private fun stripLineTag(text: String, errorTag: String, warningTag: String): String {
        val trimmed = text.trim()
        val lower = trimmed.lowercase()
        for (tag in listOf(errorTag, warningTag, "[hata]", "[error]", "[uyarı]", "[warning]", "[warn]")) {
            if (tag.isNotEmpty() && lower.startsWith(tag)) {
                return trimmed.substring(tag.length).trimStart()
            }
        }
        return trimmed
    }

    private fun formatCalloutLines(items: List<String>): String =
        if (items.size <= 1) items.joinToString("\n") else items.joinToString("\n") { "• $it" }

    private fun isWarningParagraph(para: String): Boolean {
        val lower = para.lowercase()
        return lower.startsWith("[uyarı]") || lower.startsWith("[warning]") || lower.startsWith("[warn]")
    }

    private fun isErrorParagraph(para: String): Boolean {
        val lower = para.lowercase()
        return lower.startsWith("[hata]") || lower.startsWith("[error]") ||
            lower.contains("aktarım hatası") || lower.contains("failed to download") ||
            lower.contains("abonelik indirilemedi") || lower.contains("could not download")
    }

    private fun makeNeutralCard(
        context: Context,
        lines: List<String>,
        surfaceCard: Int,
        outline: Int,
        onSurface: Int,
        onVariant: Int,
    ): MaterialCardView = MaterialCardView(context).apply {
        radius = dp2px(14).toFloat()
        cardElevation = 0f
        strokeWidth = dp2px(1)
        strokeColor = outline
        setCardBackgroundColor(surfaceCard)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp2px(10) }

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(14), dp2px(10), dp2px(14), dp2px(10))
        }
        val header = lines.firstOrNull().orEmpty().trimEnd(':')
        if (header.isNotEmpty()) {
            box.addView(TextView(context).apply {
                text = header
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(onSurface)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { if (lines.size > 1) bottomMargin = dp2px(4) }
            })
        }
        if (lines.size > 1) {
            box.addView(TextView(context).apply {
                text = lines.drop(1).joinToString("\n")
                textSize = 12.5f
                setTextColor(onVariant)
                setLineSpacing(dp2px(2).toFloat(), 1.0f)
                setTextIsSelectable(true)
            })
        }
        addView(box)
    }

    private fun makeStatPill(context: Context, label: String, accent: Int): TextView = TextView(context).apply {
        text = label
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(accent)
        setPadding(dp2px(10), dp2px(4), dp2px(10), dp2px(4))
        background = GradientDrawable().apply {
            cornerRadius = dp2px(999).toFloat()
            setColor(Color.argb(36, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp2px(6) }
    }

    private fun makeCalloutCard(
        context: Context,
        badge: String,
        message: String,
        accent: Int,
        textColor: Int,
    ): MaterialCardView = MaterialCardView(context).apply {
        radius = dp2px(14).toFloat()
        cardElevation = 0f
        strokeWidth = dp2px(1)
        strokeColor = Color.argb(90, Color.red(accent), Color.green(accent), Color.blue(accent))
        setCardBackgroundColor(Color.argb(26, Color.red(accent), Color.green(accent), Color.blue(accent)))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp2px(10) }

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(14), dp2px(10), dp2px(14), dp2px(10))
        }
        box.addView(TextView(context).apply {
            text = badge
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp2px(4) }
        })
        box.addView(TextView(context).apply {
            text = message
            textSize = 13f
            setTextColor(textColor)
            setLineSpacing(dp2px(2).toFloat(), 1.0f)
            setTextIsSelectable(true)
        })
        addView(box)
    }

    private fun makeDiffCard(
        context: Context,
        header: String,
        diffLines: List<String>,
        surfaceCard: Int,
        outline: Int,
        onSurface: Int,
        onVariant: Int,
        green: Int,
        blue: Int,
        red: Int,
    ): MaterialCardView = MaterialCardView(context).apply {
        radius = dp2px(14).toFloat()
        cardElevation = 0f
        strokeWidth = dp2px(1)
        strokeColor = outline
        setCardBackgroundColor(surfaceCard)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp2px(10) }

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp2px(14), dp2px(10), dp2px(14), dp2px(10))
        }
        if (header.isNotEmpty()) {
            box.addView(TextView(context).apply {
                text = header
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(onSurface)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp2px(6) }
            })
        }

        val extraContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        fun rowFor(raw: String): LinearLayout {
            val (symbol, color) = when {
                raw.startsWith("[+] ") -> "+" to green
                raw.startsWith("[-] ") -> "−" to red
                raw.startsWith("[~] ") -> "~" to blue
                else -> "=" to onVariant
            }
            val label = raw.substring(4).trim()
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(0, dp2px(2), 0, dp2px(2))
                addView(TextView(context).apply {
                    text = symbol
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(color)
                    layoutParams = LinearLayout.LayoutParams(dp2px(16), LinearLayout.LayoutParams.WRAP_CONTENT)
                })
                addView(TextView(context).apply {
                    text = label
                    textSize = 12.5f
                    setTextColor(onVariant)
                    setTextIsSelectable(true)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
            }
        }

        diffLines.take(PREVIEW_DIFF_LINES).forEach { box.addView(rowFor(it)) }
        if (diffLines.size > PREVIEW_DIFF_LINES) {
            val hidden = diffLines.drop(PREVIEW_DIFF_LINES)
            hidden.forEach { extraContainer.addView(rowFor(it)) }
            box.addView(extraContainer)
            var expanded = false
            val toggle = TextView(context).apply {
                text = context.getString(R.string.report_show_all_more, hidden.size)
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, blue))
                setPadding(0, dp2px(8), 0, dp2px(2))
                setOnClickListener {
                    expanded = !expanded
                    extraContainer.visibility = if (expanded) View.VISIBLE else View.GONE
                    text = if (expanded) {
                        context.getString(R.string.report_show_less)
                    } else {
                        context.getString(R.string.report_show_all_more, hidden.size)
                    }
                }
            }
            box.addView(toggle)
        }
        addView(box)
    }

    private fun perform(context: Context, action: ReportAction) {
        if (action.kind == ReportAction.HWID_SETTINGS) {
            context.startActivity(android.content.Intent(context, GroupSettingsActivity::class.java).apply {
                putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, action.gid)
            })
            return
        }
        if (action.kind != ReportAction.ADD_SUBSCRIPTIONS || action.subscriptions.isEmpty()) return
        val chosen = BooleanArray(action.subscriptions.size + 1)
        val labels = action.subscriptions.map { sub ->
            val uri = android.net.Uri.parse(sub.url)
            val origin = "${uri.scheme}://${uri.authority}"
            if (sub.name == uri.host) origin else "${sub.name} ($origin)"
        }.toTypedArray() + context.getString(R.string.grp_auto_update)
        MaterialAlertDialogBuilder(context)
            .setTitle(action.label)
            .setMultiChoiceItems(labels, chosen) { _, index, checked -> chosen[index] = checked }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val autoUpdate = chosen.last()
                val selected = action.subscriptions.filterIndexed { i, _ -> chosen[i] }
                if (selected.isEmpty()) return@setPositiveButton
                runOnDefaultDispatcher {
                    try {
                        var last = -1L
                        val existing = GroupRepo.all().associateBy { it.url.trim() }
                        for (subscription in selected) {
                            val previous = existing[subscription.url]
                            if (previous != null) {
                                last = previous.id
                                continue
                            }
                            val gid = SubscriptionClient.subscribeUrl(subscription.url, subscription.name, autoUpdate = autoUpdate)
                            if (gid > 0) last = gid
                        }
                        if (last > 0) {
                            GroupRepo.setCurrent(last)
                            onMainDispatcher { (context as? MainActivity)?.showGroup(last) }
                        }
                    } catch (e: Exception) {
                        Logs.w("Subscription selection failed (${e.javaClass.simpleName})")
                    }
                }
            }
            .showExpressive()
    }

    /**
     * While [activity] is started: popup reports open the change window; errors of the requests made from the UI and
     * untitled status lines (the result of "Add profiles to this group") show a snackbar, a refresh that re-pointed
     * routes of the running config the reload hint. Titled reports without a
     * popup (automatic refreshes, URL-test follow-ups) are only logged, as on the desktop.
     */
    fun observe(activity: MainActivity) {
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                SubscriptionClient.reports.collect { report -> handle(activity, report) }
            }
        }
    }

    private suspend fun handle(activity: MainActivity, report: SubscriptionClient.Report) {
        when {
            report.reload -> activity.needReload()

            report.error -> {
                val message = report.text.ifBlank { report.title }
                val groupName = withContext(Dispatchers.IO) { GroupRepo.get(report.gid)?.displayName() }
                activity.snackbar(if (groupName != null) "$groupName: $message" else message).show()
            }

            report.popup -> {
                val title = report.title.ifBlank {
                    val groupName = withContext(Dispatchers.IO) { GroupRepo.get(report.gid)?.displayName() }
                    activity.getString(R.string.grp_change_of, groupName.orEmpty())
                }
                show(activity, title, report.text, report.actions)
            }

            report.title.isEmpty() && report.text.isNotBlank() -> activity.snackbar(report.text).show()
        }
    }
}
