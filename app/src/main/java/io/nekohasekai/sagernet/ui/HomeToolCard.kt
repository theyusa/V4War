package io.nekohasekai.sagernet.ui

import android.content.Context
import android.net.ConnectivityManager
import android.text.InputType
import android.widget.EditText
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams as RowParams
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.card.MaterialCardView
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.utils.setHapticClickListener
import io.nekohasekai.sagernet.utils.HapticHelper.HapticKind
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import io.nekohasekai.sagernet.utils.Theme
import java.util.Date

internal fun toolLatency(ms: Double?): String =
    if (ms == null || !ms.isFinite()) "\u2014" else String.format("%.1f ms", ms)

internal enum class HomeTool(
    val key: String, val title: Int, val icon: Int, val destination: Class<*>,
    val hint: Int, val labels: List<Int>,
) {
    PING("tool_ping", R.string.tools_local_ping, R.drawable.ic_test_latency_24, LocalPingActivity::class.java,
        R.string.home_tool_ping_hint, listOf(R.string.ping_stat_avg, R.string.ping_stat_loss, R.string.home_tool_replies)),
    TRACE("tool_trace", R.string.tools_traceroute, R.drawable.ic_baseline_alt_route_24, TracerouteActivity::class.java,
        R.string.home_tool_trace_hint, listOf(R.string.validation_chain_hops, R.string.ping_stat_avg, R.string.home_tool_replies)),
    LOOKUP("tool_lookup", R.string.tools_dns_lookup, R.drawable.ic_baseline_manage_search_24, DnsLookupActivity::class.java,
        R.string.home_tool_lookup_hint, listOf(R.string.home_tool_records, R.string.test_panel_fastest, R.string.home_tool_replies)),
    BENCHMARK("tool_benchmark", R.string.home_tool_benchmark, R.drawable.ic_action_dns, DnsBenchmarkActivity::class.java,
        R.string.home_tool_benchmark_hint, listOf(R.string.test_panel_fastest, R.string.test_panel_working, R.string.ping_stat_avg));

    // Process-local aggregates only. Never retain a host, an answer or an Activity.
    data class Summary(val values: List<String>, val time: Long)
    var last: Summary? = null
        private set

    fun clear() { last = null }

    fun record(first: String, second: String, third: String) {
        last = Summary(listOf(first, second, third), System.currentTimeMillis())
    }
}

internal class HomeToolCard(
    context: Context,
    private val tool: HomeTool,
    private val openDetails: (View) -> Unit,
) : MaterialCardView(context) {
    private val accent = ExpressiveSettingsHelper.resolveAccentColor(context)
    private val ink = context.getColorAttr(android.R.attr.textColorPrimary)
    private val secondary = context.getColorAttr(android.R.attr.textColorSecondary)
    private val error = ExpressiveSettingsHelper.resolveSemanticColor(context, ExpressiveSettingsHelper.SemanticRole.ERROR)
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val title = context.getString(tool.title)
    private val metrics = tool.labels.map { context.getString(it) }
    private var target = if (tool == HomeTool.TRACE) "1.1.1.1" else "cloudflare.com"
    private var span = 0
    private var job: Job? = null
    private var reading: ToolReading? = null
    private var external = tool.last
    private var summary = external
    private var status = ""
    private var failed = false
    private var popup: androidx.appcompat.app.AlertDialog? = null
    private val address = label(12f, secondary)
    private val action = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER }
    private val bar = LinearProgressIndicator(context).apply {
        trackThickness = dp2px(3)
        trackColor = ColorUtils.setAlphaComponent(accent, 35)
        trackCornerRadius = dp2px(1)
        max = 100
    }
    private val numbers = mutableListOf<TextView>()

    init {
        isFocusable = true
        cardElevation = 0f
        setCardBackgroundColor(Theme.resolveCardBackground(context))
        strokeColor = Theme.resolveCardStrokeColor(context, false)
        strokeWidth = Theme.resolveCardStrokeWidthPx(context, false).toInt().coerceAtLeast(1)
        addView(body, LayoutParams(-1, -1))
        setHapticClickListener(HapticKind.TOGGLE) { toggleTest() }
        address.setHapticClickListener { if (job == null) editTarget() else stop() }
        action.setHapticClickListener(HapticKind.TOGGLE) { toggleTest() }
        action.setOnLongClickListener { if (job == null) editTarget(); true }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && external !== tool.last && job == null) {
            external = tool.last
            summary = external
            reading = null
            status = ""
            failed = false
            update()
        }
    }

    override fun onDetachedFromWindow() {
        stop()
        popup?.dismiss()
        popup = null
        super.onDetachedFromWindow()
    }

    private fun stop() {
        val active = job ?: return
        job = null
        active.cancel()
        status = context.getString(R.string.test_panel_stage_cancelled)
        update()
    }

    private fun toggleTest() {
        if (job != null) return stop()
        val owner = findViewTreeLifecycleOwner() ?: return
        val cm = context.getSystemService(ConnectivityManager::class.java)
        summary = null
        reading = null
        failed = false
        status = ""
        val run = owner.lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                tool.measure(target, cm).collect {
                    ensureActive()
                    reading = it
                    update()
                }
                ensureActive()
                val last = reading
                failed = last?.success != true
                status = context.getString(when {
                    failed -> R.string.service_status_failed
                    tool == HomeTool.TRACE && last?.reached != true -> R.string.traceroute_status_incomplete
                    else -> R.string.home_tool_done
                })
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
                status = context.getString(R.string.home_diag_error)
            } finally {
                if (job === coroutineContext[Job]) {
                    job = null
                    update()
                }
            }
        }
        job = run
        update()
        run.start()
    }

    private fun editTarget() {
        val field = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(target)
            selectAll()
        }
        val form = LinearLayout(context).apply {
            setPadding(dp2px(20), 0, dp2px(20), 0)
            addView(field, -1, -2)
        }
        val options = context.getString(when (tool) {
            HomeTool.PING -> R.string.home_tool_ping_options
            HomeTool.TRACE -> R.string.home_tool_trace_options
            HomeTool.LOOKUP -> R.string.home_tool_lookup_options
            HomeTool.BENCHMARK -> R.string.home_tool_benchmark_options
        })
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title).setMessage(context.getString(tool.hint) + "\n" + options).setView(form)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.save, null)
            .setPositiveButton(R.string.home_diag_tap_to_test, null).show()
        popup = dialog
        for (id in listOf(android.content.DialogInterface.BUTTON_NEUTRAL, android.content.DialogInterface.BUTTON_POSITIVE)) {
            dialog.getButton(id).setOnClickListener {
                val host = homeToolHost(field.text.toString())
                if (host == null) {
                    field.error = context.getString(R.string.home_tool_invalid)
                    return@setOnClickListener
                }
                if (host != target || summary != null) {
                    target = host
                    reading = null
                    summary = null
                    failed = false
                    status = ""
                    update()
                }
                dialog.dismiss()
                if (id == android.content.DialogInterface.BUTTON_POSITIVE) toggleTest()
            }
        }
    }

    private fun report() {
        val result = reading ?: return
        val totals = metrics.zip(result.values).joinToString("    ") { it.first + " " + it.second }
        popup = MaterialAlertDialogBuilder(context).setTitle(title)
            .setMessage(listOf(target, status, totals, result.lines.joinToString("\n")).joinToString("\n\n"))
            .setNegativeButton(android.R.string.ok, null)
            .setPositiveButton(R.string.home_diag_tap_to_test) { _, _ -> toggleTest() }.show()
    }

    private fun surface(color: Int, alpha: Int, radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dp2px(radiusDp).toFloat()
        setColor(ColorUtils.setAlphaComponent(color, alpha))
    }

    private fun label(size: Float, color: Int) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER
    }

    private fun icon(id: Int, tint: Int, size: Int) = context.getDrawable(id)?.mutate()?.apply {
        setTint(tint)
        setBounds(0, 0, dp2px(size), dp2px(size))
    }

    fun resize(width: Int) {
        if (width == span) return
        span = width
        val compact = span == 2
        radius = dp2px(if (compact) 18 else 22).toFloat()
        body.removeAllViews()
        numbers.clear()
        val pad = dp2px(if (compact) 7 else 10)
        body.setPadding(pad, dp2px(6), pad, dp2px(7))
        val head = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = context.getString(R.string.network_tools_open) + " " + title
            setOnClickListener { stop(); openDetails(it) }
        }
        head.addView(label(if (compact) 11f else 12.5f, ink).apply {
            text = if (span < 4 && tool == HomeTool.BENCHMARK) context.getString(R.string.home_tool_benchmark_short) else title
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            typeface = Typeface.create("sans-serif-medium", 0)
            compoundDrawablePadding = dp2px(4)
            setCompoundDrawablesRelative(icon(tool.icon, accent, if (compact) 13 else 16), null, null, null)
        }, RowParams(0, -1, 1f))
        head.addView(ImageView(context).apply {
            setImageDrawable(icon(R.drawable.ic_chevron_right_24, secondary, 17))
        }, dp2px(16), dp2px(16))
        body.addView(head, -1, dp2px(25))
        address.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        address.compoundDrawablePadding = dp2px(4)
        address.textSize = if (compact) 10.5f else 11.5f
        address.ellipsize = TextUtils.TruncateAt.MIDDLE
        body.addView(address, -1, dp2px(25))
        body.addView(bar, -1, dp2px(3))
        val row = LinearLayout(context).apply { isBaselineAligned = false }
        body.addView(row, RowParams(-1, 0, 1f).apply { topMargin = dp2px(5) })
        row.addView(action, dp2px(if (compact) 32 else 40), -1)
        for (i in 0 until span - 1) {
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = surface(accent, if (i == 0) 32 else 19, 10)
                setHapticClickListener { if (reading != null && job == null) report() else toggleTest() }
            }
            cell.addView(label(10f, secondary).apply { text = metrics[i] }, -1, -2)
            val number = label(if (compact) 11f else 12f, ink).apply {
                typeface = Typeface.create("sans-serif-medium", 0)
                fontFeatureSettings = "tnum"
            }
            numbers.add(number)
            cell.addView(number, -1, -2)
            row.addView(cell, RowParams(0, -1, 1f).apply { marginStart = dp2px(3) })
        }
        update()
    }

    private fun update() {
        val running = job != null
        val snapshot = reading
        val tint = if (failed) error else accent
        val values = snapshot?.values ?: summary?.values
        numbers.forEachIndexed { i, number ->
            number.text = values?.get(i) ?: if (running) "\u2026" else "\u2014"
            number.setTextColor(if (i == 0) tint else ink)
            val hint = when {
                running -> R.string.stop
                snapshot != null -> R.string.home_tool_report
                else -> R.string.home_diag_tap_to_test
            }
            (number.parent as View).contentDescription = metrics[i] + " " + number.text + ", " + context.getString(hint)
        }
        val count = snapshot?.let { it.lines.size.toString() + "/" + it.total }.orEmpty()
        address.text = when {
            running -> if (count.isEmpty()) target else "$target  \u00b7  $count"
            summary != null -> context.getString(R.string.home_tool_last, DateFormat.getTimeFormat(context).format(Date(summary!!.time)))
            status.isNotEmpty() && status != context.getString(R.string.home_tool_done) -> "$target  \u00b7  $status"
            else -> target
        }
        address.contentDescription = if (running) context.getString(R.string.stop) else
            context.getString(R.string.home_tool_edit) + ", " + target
        address.setTextColor(if (failed) error else secondary)
        address.setCompoundDrawablesRelative(null, null,
            icon(if (running) R.drawable.ic_notification_stop else R.drawable.ic_image_edit, tint, 13), null)
        val button = if (running) R.drawable.ic_notification_stop else R.drawable.ic_baseline_play_arrow_24
        action.background = surface(accent, if (running) 65 else 44, if (running) 9 else 20)
        action.setImageDrawable(icon(button, accent, 21))
        action.contentDescription = context.getString(if (running) R.string.stop else R.string.home_diag_tap_to_test) + " " + title
        bar.setIndicatorColor(tint)
        bar.isIndeterminate = running && snapshot == null
        if (!bar.isIndeterminate) bar.progress = when {
            snapshot == null -> 0
            snapshot.reached -> 100
            else -> 100 * snapshot.lines.size / snapshot.total
        }
    }
}
