package io.nekohasekai.sagernet.ui.route

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.route.OutboundIds
import io.nekohasekai.sagernet.route.RouteProfile
import io.nekohasekai.sagernet.route.RouteRule
import io.nekohasekai.sagernet.utils.Theme
import io.nekohasekai.sagernet.utils.setHapticClickListener

internal enum class FlowExit(val label: Int, val icon: Int, val tint: Int) {
    PROXY(0, R.drawable.ic_adblock_shield_24, 0xff62e6cd.toInt()),
    DIRECT(R.string.route_flow_direct, R.drawable.ic_baseline_link_24, 0xff91bfff.toInt()),
    BLOCK(R.string.route_flow_block, R.drawable.ic_baseline_block_24, 0xffff91a5.toInt()),
    WARP(R.string.route_flow_warp, R.drawable.ic_route_tile_warp, 0xffffb454.toInt()),
    OTHER(R.string.route_flow_rules, R.drawable.ic_action_settings, 0xff99d5ef.toInt());

    fun title(context: Context) = if (label == 0) "Proxy" else context.getString(label)
    fun color(context: Context) = if (Theme.usingNightMode(context)) tint else ColorUtils.blendARGB(tint, Color.BLACK, .54f)

    companion object {
        fun outbound(id: Long) = when (id) {
            OutboundIds.PROXY -> PROXY
            OutboundIds.DIRECT -> DIRECT
            OutboundIds.BLOCK -> BLOCK
            OutboundIds.WARP_BYPASS -> WARP
            else -> OTHER
        }
    }
}

internal fun RouteRule.flowExit() = when (effectiveAction()) {
    "reject" -> FlowExit.BLOCK
    "route" -> FlowExit.outbound(outbound_id)
    else -> FlowExit.OTHER
}

internal fun RouteProfile.flowGroups() = rules.withIndex().filterNot { it.value.disabled }.groupBy { it.value.flowExit() }

class RouteFlowView(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val card = Theme.resolveCardBackground(context)
    private val textColor = context.getColorAttr(android.R.attr.textColorPrimary)
    private val secondary = context.getColorAttr(android.R.attr.textColorSecondary)
    private val mint = FlowExit.PROXY.color(context)
    private val heading = row()
    private val title = label(16, textColor)
    private val dns = label(11, mint)
    private val current = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(label(11, mint).apply { setText(R.string.route_flow_active); gravity = Gravity.START })
        addView(title.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
    }
    private val total = label(11, secondary)
    private val other = label(11, secondary)
    private val graph = Graph()
    private val leftColumn = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }
    private val nodesRow = row().apply { gravity = Gravity.CENTER }
    private val phone = label(10, secondary)
    private val hub = label(10, secondary)
    private val exits = LinearLayout(context).apply { orientation = VERTICAL }
    private val counts = mutableMapOf<FlowExit, TextView>()

    private fun d(n: Int) = dp2px(n)
    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun flex(weight: Float = 1f) = LayoutParams(0, LayoutParams.WRAP_CONTENT, weight)
    private fun label(size: Int, color: Int) = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = size.toFloat()
        setTextColor(color)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private fun panel(color: Int, radius: Int, alpha: Float) = roundedRouteSurface(
        color, radius, ColorUtils.blendARGB(card, color, alpha), 55)

    private fun basePanel() = GradientDrawable().apply {
        val color = mint
        val radius = 24
        val alpha = .055f
        cornerRadius = d(radius).toFloat()
        setColor(ColorUtils.blendARGB(card, color, alpha))
        setStroke(d(1), ColorUtils.setAlphaComponent(color, 55))
    }
    private fun icon(res: Int, size: Int, tint: Int) = context.getDrawable(res)!!.mutate().apply {
        setTint(tint)
        setBounds(0, 0, d(size), d(size))
    }
    init {
        orientation = VERTICAL
        background = basePanel()
        setPadding(d(12), d(8), d(12), d(8))
        addView(heading)
        current.minimumHeight = d(36)
        title.compoundDrawablePadding = d(6)
        heading.addView(current, flex(2.1f))
        heading.addView(dns.apply {
            background = panel(mint, 14, .11f)
            minimumHeight = d(34)
            setCompoundDrawablesRelative(icon(R.drawable.ic_action_dns, 15, mint),null,null,null)
            compoundDrawablePadding = d(4)
            setPadding(d(6),d(3),d(6),d(3))
        }, flex())
        addView(graph, LayoutParams(-1,-2).apply { topMargin = d(4) })
        fun node(view: TextView, res: Int, title: Int, color: Int) {
            val size = d(38)
            val image = android.widget.ImageView(context).apply {
                setImageDrawable(icon(res, 20, color))
                scaleType = android.widget.ImageView.ScaleType.CENTER
                background = panel(color, 15, .16f)
            }
            nodesRow.addView(LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                addView(image,size,size)
                addView(view.apply { setText(title); setPadding(0,d(3),0,0) })
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 1f))
        }
        node(phone, R.drawable.ic_communication_phonelink_ring, R.string.route_flow_phone, secondary)
        node(hub, R.drawable.ic_ui_route, R.string.route_flow_via, mint)
        leftColumn.addView(nodesRow, LayoutParams(-1, -2))
        val metaRow = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(total, LayoutParams(-2, -2))
            addView(other.apply {
                minimumHeight = d(26)
                compoundDrawablePadding = d(4)
            }, LayoutParams(-2, -2).apply { topMargin = d(5) })
        }
        leftColumn.addView(metaRow, LayoutParams(-1, -2).apply { topMargin = d(8) })
        // Give the node labels more of the connector space at larger font sizes.
        val extra = ((resources.configuration.fontScale - 1f) * .6f).coerceIn(0f, .3f)
        graph.addView(leftColumn, flex(1.48f + extra))
        graph.addView(View(context), flex(.48f - extra))
        graph.addView(exits, flex(2.14f))
        for (exit in FlowExit.entries.dropLast(1)) {
            val color = exit.color(context)
            val count = label(14, color)
            counts[exit] = count
            val item = row().apply {
                minimumHeight = d(33)
                background = panel(color, 12, .095f)
                setPadding(d(8),d(2),d(9),d(2))
                addView(label(12,color).apply {
                    text = exit.title(context)
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    compoundDrawablePadding = d(5)
                    setCompoundDrawablesRelative(icon(exit.icon,15,color),null,null,null)
                }, flex())
                addView(count, LayoutParams(-2, -2).apply { marginStart = d(4) })
            }
            exits.addView(item, LayoutParams(-1,-2).apply { topMargin = d(3) })
        }
    }

    internal fun bind(profile: RouteProfile, test: () -> Unit, edit: (String) -> Unit, show: (FlowExit, List<IndexedValue<RouteRule>>) -> Unit) {
        val badge = RouteAppearance.badge(context, profile)
        title.setCompoundDrawablesRelative(icon(badge.icon, 18, badge.color), null, null, null)
        val groups = profile.flowGroups()
        if (title.text != profile.name) {
            title.alpha = .35f
            title.text = profile.name
            title.animate().alpha(1f).setDuration(240).start()
        }
        dns.setText(if (profile.custom_dns) R.string.route_flow_custom else R.string.route_flow_global)
        dns.setHapticClickListener { edit("dns") }
        nodesRow.getChildAt(0).setHapticClickListener { test() }
        nodesRow.getChildAt(1).setHapticClickListener { edit("rules") }
        total.text = context.getString(R.string.home_route_rules_active, groups.values.sumOf { it.size })
        val out = FlowExit.outbound(profile.default_outbound_id)
        for ((exit,count) in counts) {
            val rules = groups[exit].orEmpty()
            val item = exits.getChildAt(exit.ordinal)
            item.contentDescription = context.getString(R.string.route_flow_touch,exit.title(context),rules.size)
            item.setHapticClickListener { show(exit,rules) }
            if (count.text != rules.size.toString()) {
                count.text = rules.size.toString()
                item.scaleX = .94f
                item.scaleY = .94f
                item.animate().scaleX(1f).scaleY(1f).setDuration(280).start()
            }
            graph.active[exit.ordinal] = rules.isNotEmpty() || exit == out
        }
        val rest = groups[FlowExit.OTHER].orEmpty()
        other.isVisible = rest.isNotEmpty()
        other.text = if (rest.isNotEmpty()) {
            val first = rest.singleOrNull()?.value
            if (first != null && first.effectiveAction() != "hijack-dns") {
                RouteTexts.actionLabel(context, first) + " \u00B7 1"
            } else {
                "DNS \u00B7 ${rest.size}"
            }
        } else {
            ""
        }
        val color = rest.singleOrNull()?.value?.let { RouteTexts.actionColor(context,it) } ?: FlowExit.OTHER.color(context)
        other.setTextColor(color)
        other.background = roundedRouteSurface(color,12,ColorUtils.setAlphaComponent(color,26))
        val otherIcon = if (rest.singleOrNull()?.value?.effectiveAction() == "hijack-dns" || rest.size > 1)
            R.drawable.ic_action_dns else R.drawable.ic_action_settings
        other.setCompoundDrawablesRelative(icon(otherIcon,13,color),null,null,null)
        other.setPadding(d(8),d(3),d(8),d(3))
        other.setHapticClickListener { show(FlowExit.OTHER,rest) }
        graph.invalidate()
    }

    fun setMotion(enabled: Boolean) {
        graph.motion = enabled
    }

    private inner class Graph : LinearLayout(this@RouteFlowView.context) {
        val active = BooleanArray(4)
        private val lines = Array(4) { Path() }
        private val measures = Array(4) { PathMeasure() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val point = FloatArray(2)
        private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.setAlphaComponent(mint,30) }
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.setAlphaComponent(mint,25) }
        private val colors = IntArray(4) { FlowExit.entries[it].color(context) }
        private var phase = 0f
        private val animator = ValueAnimator.ofFloat(0f,1f).apply {
            duration = 2750
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
        }
        init { gravity = Gravity.CENTER_VERTICAL; setWillNotDraw(false) }
        var motion = true
            set(value) {
                field = value
                syncMotion(isShown && windowVisibility == VISIBLE)
            }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            syncMotion(isVisible)
        }
        private fun syncMotion(visible: Boolean) {
            invalidate()
            if (motion && visible && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())) {
                if (!animator.isStarted) animator.start()
            } else animator.cancel()
        }
        override fun onDetachedFromWindow() {
            animator.cancel()
            super.onDetachedFromWindow()
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed,l,t,r,b)
            val start = nodesRow.getChildAt(0)
            val center = nodesRow.getChildAt(1)
            val y = leftColumn.y + nodesRow.y + center.top + d(19).toFloat()
            val startX = leftColumn.x + nodesRow.x + start.x + start.width / 2f
            val x = leftColumn.x + nodesRow.x + center.x + center.width / 2f
            val end = exits.x + if (exits.x > x) 0f else exits.width.toFloat()
            for (i in lines.indices) {
                val target = exits.getChildAt(i)
                val dest = exits.y + target.y + target.height / 2f
                lines[i].apply {
                    reset()
                    moveTo(startX, y)
                    lineTo(x, y)
                    cubicTo(x+(end-x)*.55f,y,x+(end-x)*.5f,dest,end,dest)
                }
                measures[i].setPath(lines[i],false)
            }
        }
        override fun onDraw(canvas: Canvas) {
            val spacing = d(13)
            for (x in spacing / 2 until width step spacing) {
                for (y in spacing / 2 until height step spacing) {
                    canvas.drawCircle(x.toFloat(), y.toFloat(), resources.displayMetrics.density * .76f, grid)
                }
            }
            val node = nodesRow.getChildAt(1)
            val cx = leftColumn.x + nodesRow.x + node.x + node.width / 2f
            val cy = leftColumn.y + nodesRow.y + node.top + d(19).toFloat()
            val delta = if (animator.isStarted) kotlin.math.sin(phase * Math.PI * 2).toFloat() else 0f
            canvas.drawCircle(cx, cy, d(27) + d(2.5f.toInt()) * delta, halo)
            for (i in lines.indices) {
                paint.color = colors[i]
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = resources.displayMetrics.density * 1.4f
                paint.alpha = if (active[i]) 102 else 38
                canvas.drawPath(lines[i],paint)
                if (active[i] && animator.isStarted) {
                    val m = measures[i]
                    m.getPosTan(m.length * ((phase+i*.26f)%1f),point,null)
                    paint.style = Paint.Style.FILL
                    paint.alpha = 48
                    canvas.drawCircle(point[0],point[1],d(6).toFloat(),paint)
                    paint.alpha = 255
                    canvas.drawCircle(point[0],point[1],d(3).toFloat(),paint)
                }
            }
        }
    }
}
