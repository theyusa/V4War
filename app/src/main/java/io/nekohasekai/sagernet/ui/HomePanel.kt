package io.nekohasekai.sagernet.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.toolbox.ConnectivityChecker
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper

/** Group related readings without making every value look like a separate button. */
class HomePanel(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val accent = ExpressiveSettingsHelper.resolveAccentColor(context)
    private val ink = context.getColorAttr(android.R.attr.textColorPrimary)
    private val group = LinearLayout(context).apply { orientation = VERTICAL }
    private var previous: List<Pair<String, String>>? = null

    init {
        orientation = VERTICAL
        addView(group, -1, -1)
    }

    var onSpanChanged: ((Int, Int) -> Unit)? = null
    var diagnosticSpan = 6
        set(value) {
            if (field == value) return
            val old = field
            field = value
            val current = previous
            previous = null
            onSpanChanged?.invoke(old, value)
            if (previous == null && current != null) rows(current)
        }

    private fun serviceLogo(key: String, result: String, size: Int): ImageView {
        val spec = ConnectivityChecker.SERVICES.firstOrNull { it.id == key }
        return ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(spec?.iconRes?.takeIf { it != 0 } ?: R.drawable.baseline_public_24)
            if (spec?.adaptDarkTint == true && Theme.usingNightMode(context)) setColorFilter(ink)
            contentDescription = "${spec?.name ?: key} · $result"
            layoutParams = LayoutParams(dp2px(size), dp2px(size))
        }
    }

    private fun shortServiceName(serviceId: String, fallback: String = serviceId): String {
        val name = ConnectivityChecker.SERVICES.firstOrNull { it.id == serviceId }?.name ?: return fallback
        return name.substringBefore(" / ").substringBefore(" (").removePrefix("Google ")
    }

    private fun resultColor(value: String): Int = when (value) {
        context.getString(R.string.service_status_failed),
        context.getString(R.string.service_status_blocked) ->
            ExpressiveSettingsHelper.resolveSemanticColor(context, ExpressiveSettingsHelper.SemanticRole.ERROR)
        context.getString(R.string.service_status_partial) ->
            ExpressiveSettingsHelper.resolveSemanticColor(context, ExpressiveSettingsHelper.SemanticRole.WARNING)
        else -> if (value.endsWith(" ms") && (value.removeSuffix(" ms").toIntOrNull() ?: 0) > 300)
            context.getColorAttr(com.google.android.material.R.attr.colorTertiary) else accent
    }

    private fun accessBackground(tint: Int) = GradientDrawable().apply {
        cornerRadius = dp2px(9).toFloat()
        setColor(ColorUtils.setAlphaComponent(tint, 24))
    }

    fun rows(data: List<Pair<String, String>>) {
        if (previous == data) return
        previous = data
        group.removeAllViews()
        val access = id == R.id.home_panel_access
        if (id == R.id.home_panel_dns && diagnosticSpan >= 4 && data.size == 3) {
            dnsSummary(data)
            return
        }
        if (diagnosticSpan < 6) {
            renderSummary(data)
            return
        }
        val rules = id == R.id.home_panel_rules
        val columns = when {
            access -> 3
            data.size > 3 || (id == R.id.home_panel_rules && data.size > 1) -> 2
            else -> 1
        }
        val scale = resources.configuration.fontScale.coerceAtLeast(1f)
        for (pair in data.chunked(columns)) {
            val line = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                isBaselineAligned = false
            }
            val height = 22
            val fill = access || id == R.id.home_panel_stun
            group.addView(line, LayoutParams(-1, if (fill) 0 else dp2px((height * scale).toInt()), if (fill) 1f else 0f).apply {
                if (group.childCount > 0) topMargin = dp2px(3)
            })
            for ((name, result) in pair) {
                val cell = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    isBaselineAligned = false
                    val pad = dp2px(if (rules) 4 else 7)
                    setPaddingRelative(pad, 0, pad, 0)
                }
                line.addView(cell, LayoutParams(0, -1, 1f).apply {
                    if (line.childCount > 0) marginStart = dp2px(5)
                })
                val ms = if (result.endsWith(" ms")) result.removeSuffix(" ms").toIntOrNull() else null
                val muted = result == "—" || result == "…"
                val color = if (!access && muted) ColorUtils.setAlphaComponent(ink, 90) else resultColor(result)
                cell.background = if (access) accessBackground(color) else GradientDrawable().apply {
                    cornerRadius = dp2px(9).toFloat()
                    setColor(ColorUtils.setAlphaComponent(color, if (muted) 12 else 23))
                }
                val logoKey = when {
                    access -> name
                    id != R.id.home_panel_stun -> null
                    name.substringBefore(':') == "stun.cloudflare.com" -> "cloudflare"
                    name.substringBefore(':') == "stun.l.google.com" -> "google"
                    else -> null
                }
                val service = if (access) ConnectivityChecker.SERVICES.firstOrNull { it.id == name } else null
                if (rules || (id == R.id.home_panel_stun && logoKey == null)) {
                    val symbol = if (rules) R.drawable.ic_baseline_alt_route_24 else R.drawable.ic_baseline_nat_24
                    cell.addView(ImageView(context).apply {
                        setImageResource(symbol)
                        setColorFilter(accent)
                    }, LayoutParams(dp2px(15), dp2px(15)).apply { marginEnd = dp2px(6) })
                } else if (logoKey != null) {
                    cell.addView(serviceLogo(logoKey, result, 16).apply {
                        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LayoutParams(dp2px(16), dp2px(16)).apply { marginEnd = dp2px(5) })
                } else cell.addView(View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(color)
                    }
                }, LayoutParams(dp2px(6), dp2px(6)).apply { marginEnd = dp2px(6) })
                fun field(content: String, tint: Int) = TextView(context).apply {
                    text = content
                    textSize = if (rules) 10.5f else 12f
                    setTextColor(tint)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val caption = when {
                    service != null -> shortServiceName(service.id, name)
                    id == R.id.home_panel_stun && columns == 2 ->
                        name.substringBefore(':').split('.').dropLast(1).lastOrNull()?.replaceFirstChar { it.uppercase() } ?: name
                    else -> name
                }
                cell.contentDescription = "${service?.name ?: name} · $result"
                if (access && !muted) {
                    cell.gravity = Gravity.CENTER
                } else if (id == R.id.home_panel_stun && columns == 2) {
                    val endpoint = LinearLayout(context).apply {
                        orientation = VERTICAL
                        addView(field(caption, ink).apply { includeFontPadding = false }, -1, -2)
                        val port = name.substringAfterLast(':', "").toIntOrNull()
                        if (port != null) addView(field("UDP \u00b7 $port", ColorUtils.setAlphaComponent(ink, 175)).apply {
                            textSize = 10f
                            includeFontPadding = false
                        }, -1, -2)
                    }
                    cell.addView(endpoint, LayoutParams(0, -2, 1f))
                } else {
                    cell.addView(field(caption, ink).apply {
                        if (access) textSize = 11.5f
                    }, LayoutParams(0, -2, 1f))
                }
                if (columns == 1 && id == R.id.home_panel_stun) {
                    cell.addView(android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 500
                        progress = ms?.coerceIn(0, max) ?: 0
                        progressTintList = android.content.res.ColorStateList.valueOf(color)
                    }, LayoutParams(0, dp2px(8), 0.5f).apply { marginEnd = dp2px(8) })
                }
                if (!access || result != "—") cell.addView(field(result, color).apply {
                    maxWidth = dp2px(when { rules && columns == 2 -> 43; columns == 2 -> 68; else -> 154 })
                    typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
                }, -2, -2)
            }
        }
    }

    private fun dnsSummary(data: List<Pair<String, String>>) {
        val row = LinearLayout(context).apply { isBaselineAligned = false }
        val side = LinearLayout(context).apply { orientation = VERTICAL }
        group.addView(row, -1, -1)
        val icons = listOf(R.drawable.ic_test_ip_24, R.drawable.ic_action_dns, R.drawable.ic_hardware_router)
        for (i in listOf(1, 0, 2)) {
            val (label, value) = data[i]
            val primary = i == 1
            val pending = value == "—" || value == "…"
            val cell = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                orientation = VERTICAL
                setPaddingRelative(dp2px(6), 0, dp2px(6), 0)
                contentDescription = "$label, $value"
                background = GradientDrawable().apply {
                    val big = dp2px(18).toFloat()
                    val small = dp2px(5).toFloat()
                    val top = if (i == 2) small else big
                    val bottom = if (i == 0) small else big
                    cornerRadii = floatArrayOf(top,top,top,top,bottom,bottom,bottom,bottom)
                    setColor(ColorUtils.setAlphaComponent(accent, if (primary) 38 else 19))
                }
            }
            val name = TextView(context).apply {
                text = if (i == 2) context.getString(R.string.panel_network_short) else label
                textSize = if (primary) 11f else 10.5f
                maxLines = 1
                includeFontPadding = false
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(ColorUtils.setAlphaComponent(ink, 205))
                val size = dp2px(if (primary) 16 else 12)
                val icon = context.getDrawable(icons[i])?.mutate()?.apply {
                    setBounds(0, 0, size, size)
                    setTint(accent)
                }
                compoundDrawablePadding = dp2px(2)
                if (primary) setCompoundDrawablesRelative(null, icon, null, null)
                else setCompoundDrawablesRelative(icon, null, null, null)
                gravity = Gravity.CENTER
            }
            cell.addView(name, -2, -2)
            cell.addView(TextView(context).apply {
                text = value
                gravity = Gravity.CENTER
                textSize = if (primary) 13f else 11.5f
                typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
                includeFontPadding = false
                maxLines = if (primary) 2 else 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(if (pending) ColorUtils.setAlphaComponent(ink, 165) else if (primary) accent else ink)
            }, LayoutParams(-1, -2).apply { topMargin = dp2px(if (primary) 2 else 1) })
            if (primary) row.addView(cell, LayoutParams(0, -1, 1.15f))
            else side.addView(cell, LayoutParams(-1, 0, 1f).apply { if (i == 2) topMargin = dp2px(3) })
        }
        row.addView(side, LayoutParams(0, -1, 1f).apply { marginStart = dp2px(5) })
    }

    private fun renderSummary(data: List<Pair<String, String>>) {
        val half = diagnosticSpan == 3
        val access = id == R.id.home_panel_access
        val stun = id == R.id.home_panel_stun
        val items = when {
            access -> data
            stun -> data.map { (host, result) ->
                val name = host.substringBefore(':').split('.').dropLast(1).lastOrNull() ?: host
                val port = host.substringAfter(':', "")
                val suffix = if (!half && port.isNotBlank()) " · $port" else ""
                (name.replaceFirstChar { it.uppercase() } + suffix) to result
            }
            half -> data.take(2)
            else -> data
        }
        val grid = access
        val columns = if (access && !half) 3 else items.size.coerceAtLeast(1)
        for (cells in items.chunked(columns)) {
            val row = LinearLayout(context).apply { isBaselineAligned = false }
            group.addView(row, LayoutParams(-1, 0, 1f).apply { if (group.childCount > 0) topMargin = dp2px(3) })
            for ((index, pair) in cells.withIndex()) {
                val (label, value) = pair
                val failed = value == context.getString(R.string.service_status_failed) ||
                    value == context.getString(R.string.service_status_blocked)
                val tint = when {
                    access -> resultColor(value)
                    failed -> ExpressiveSettingsHelper.resolveSemanticColor(context, ExpressiveSettingsHelper.SemanticRole.ERROR)
                    value == "—" -> ColorUtils.setAlphaComponent(ink, 175)
                    else -> accent
                }
                val cell = LinearLayout(context).apply {
                    orientation = if (grid) HORIZONTAL else VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    isBaselineAligned = false
                    contentDescription = "$label · $value"
                    val pad = dp2px(if (grid || half) 3 else 5)
                    setPaddingRelative(dp2px(6), pad, dp2px(6), pad)
                    background = if (access) accessBackground(tint) else GradientDrawable().apply {
                        cornerRadius = dp2px(12).toFloat()
                        setColor(ColorUtils.setAlphaComponent(accent, 24))
                    }
                }
                row.addView(cell, LayoutParams(0, -1, 1f).apply { if (index > 0) marginStart = dp2px(3) })
                fun textLine(str: String, size: Float, color: Int) = TextView(context).apply {
                    text = str
                    textSize = size
                    setTextColor(color)
                    maxLines = 1
                    includeFontPadding = false
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                if (access) {
                    val tiny = diagnosticSpan == 2
                    val logo = serviceLogo(label, value, if (tiny || diagnosticSpan == 4) 13 else 15)
                    cell.contentDescription = logo.contentDescription
                    logo.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                    cell.gravity = Gravity.CENTER
                    val inset = dp2px(1)
                    cell.setPadding(0, inset, 0, inset)
                    cell.orientation = if (half || tiny) VERTICAL else HORIZONTAL
                    cell.addView(logo)
                } else {
                    if (diagnosticSpan == 4) {
                        val icon = when {
                            stun && label.startsWith("Google", true) -> serviceLogo("google", value, 15)
                            stun && label.startsWith("Cloudflare", true) -> serviceLogo("cloudflare", value, 15)
                            else -> ImageView(context).apply {
                                setImageResource(when {
                                    stun -> R.drawable.ic_baseline_nat_24
                                    index == 0 -> R.drawable.ic_test_ip_24
                                    index == 1 -> R.drawable.ic_action_dns
                                    else -> R.drawable.ic_hardware_router
                                })
                                setColorFilter(accent)
                            }
                        }
                        cell.addView(icon, LayoutParams(dp2px(15), dp2px(15)).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            bottomMargin = dp2px(3)
                        })
                    }
                    val caption = if (id == R.id.home_panel_dns && index == 2)
                        context.getString(R.string.panel_network_short) else label
                    cell.addView(textLine(caption, 11f, ink).apply { gravity = Gravity.CENTER }, -1, -2)
                }
                val display = when {
                    !grid -> value
                    failed -> "×"
                    diagnosticSpan == 4 && value == "—" -> shortServiceName(label)
                    value == "…" || value == "—" -> value
                    value == context.getString(R.string.service_status_partial) -> "±"
                    diagnosticSpan == 4 && value.endsWith(" ms") -> value
                    else -> "✓"
                }
                cell.addView(textLine(display, if (grid) 10.5f else 13f, tint).apply {
                    if (!grid) gravity = Gravity.CENTER
                    if (access && diagnosticSpan == 4 && value == "—") setTextColor(ink)
                    if (half && stun) {
                        val key = label.lowercase()
                        val icon = serviceLogo(key, value, 13).drawable.mutate()
                        icon.setBounds(0, 0, dp2px(13), dp2px(13))
                        setCompoundDrawablesRelative(icon, null, null, null)
                        compoundDrawablePadding = dp2px(2)
                    }
                    if (access && diagnosticSpan == 4) setPaddingRelative(dp2px(3), 0, 0, 0)
                    typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
                }, if (grid) -2 else -1, -2)
            }
        }
    }

    private var span = 6
    private var readingsData = emptyList<Pair<String, String>>()

    fun resizeReadings(width: Int) {
        if (span == width) return
        span = width
        group.removeAllViews()
        readings(readingsData)
    }

    fun readings(data: List<Pair<String, String>>) {
        readingsData = data
        val chart = id == R.id.home_panel_cpu || id == R.id.home_panel_ram || id == R.id.home_panel_connections
        val cells = if (span == 3) data.take(if (chart) 1 else 2) else data
        val stacked = !chart && span >= 4
        val inline = stacked || (chart && span < 6)
        group.orientation = if (stacked) VERTICAL else HORIZONTAL
        val wide = span == 6
        if (group.childCount != cells.size) {
            group.removeAllViews()
            for (index in cells.indices) {
                val cell = LinearLayout(context).apply {
                    orientation = if (inline) HORIZONTAL else VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    val x = dp2px(if (wide) 9 else 5)
                    val y = if (stacked) 0 else dp2px(4)
                    setPadding(x, y, x, y)
                    background = GradientDrawable().apply {
                        val outer = dp2px(15).toFloat()
                        val inner = dp2px(6).toFloat()
                        val start = if (index == 0) outer else inner
                        val end = if (index == cells.lastIndex) outer else inner
                        cornerRadii = if (stacked) floatArrayOf(start,start,start,start,end,end,end,end)
                            else floatArrayOf(start,start,end,end,end,end,start,start)
                        setColor(ColorUtils.setAlphaComponent(accent, if (index == 0) 43 else 20))
                    }
                    repeat(2) { line ->
                        addView(TextView(context).apply {
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            includeFontPadding = false
                            textSize = if (line == 0) (if (wide) 11.5f else 11f) else (if (wide) 14f else 13f)
                            setTextColor(if (line == 0) ColorUtils.setAlphaComponent(ink, 200) else if (index == 0) accent else ink)
                            if (!chart && !stacked) gravity = Gravity.CENTER
                            if (stacked && line == 1) {
                                maxWidth = dp2px(if (wide) 90 else 62)
                                gravity = Gravity.END
                                setPaddingRelative(dp2px(3), 0, 0, 0)
                            }
                            if (line == 1) typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
                        }, if (inline && line == 0) LayoutParams(0, -2, 1f)
                           else LayoutParams(if (inline) -2 else -1, -2))
                    }
                }
                group.addView(cell, if (stacked) LayoutParams(-1, 0, 1f).apply {
                    if (index > 0) topMargin = dp2px(3)
                } else LayoutParams(0, -1, 1f).apply {
                    if (index > 0) marginStart = dp2px(3)
                })
            }
        }
        cells.forEachIndexed { i, (label, value) ->
            val cell = group.getChildAt(i) as LinearLayout
            cell.contentDescription = "$label, $value"
            val short = when (label) {
                context.getString(R.string.panel_saved) -> R.string.home_saved_short
                context.getString(R.string.panel_selectors) -> R.string.home_groups_short
                context.getString(R.string.home_fallback) -> R.string.home_route_short
                else -> 0
            }
            (cell.getChildAt(0) as TextView).text = when {
                chart && inline && span == 4 -> label.substringBefore(" ·")
                wide || short == 0 -> label
                else -> context.getString(short)
            }
            (cell.getChildAt(1) as TextView).text = value
        }
    }
}
