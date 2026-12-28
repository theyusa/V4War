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
    WARP(R.string.route_flow_warp, R.drawable.ic_baseline_alt_route_24, 0xffffb454.toInt()),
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
    private val title = label(18, textColor)
    private val dns = label(11, mint)
    private val current = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(label(11, mint).apply { setText(R.string.route_flow_active); gravity = Gravity.START })
        addView(title.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
    }
    private val footer = row()
    private val total = label(12, secondary)
    private val default = label(12, mint)
    private val other = label(12, secondary)
    private val graph = Graph()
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
        setPadding(d(14), d(12), d(14), d(3))
        addView(heading)
        current.background = roundedRouteSurface(mint, 12)
        current.minimumHeight = d(48)
        title.setCompoundDrawablesRelative(null,null,icon(R.drawable.ic_baseline_expand_more_24,19,mint),null)
        title.compoundDrawablePadding = d(6)
        heading.addView(current, flex(2.1f))
        heading.addView(dns.apply {
            background = panel(mint, 14, .11f)
            minimumHeight = d(42)
            setCompoundDrawablesRelative(icon(R.drawable.ic_action_dns, 15, mint),null,null,null)
            compoundDrawablePadding = d(4)
            setPadding(d(6),d(4),d(6),d(4))
        }, flex())
        addView(graph, LayoutParams(-1,-2).apply { topMargin = d(6); bottomMargin = d(5) })
        fun node(view: TextView, res: Int, title: Int, color: Int) {
            val size = d(44)
            val image = android.widget.ImageView(context).apply {
                setImageDrawable(icon(res, 24, color))
                scaleType = android.widget.ImageView.ScaleType.CENTER
                background = panel(color, 17, .16f)
            }
            graph.addView(LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                addView(image,size,size)
                addView(view.apply { setText(title); setPadding(0,d(5),0,0) })
            }, flex(.72f))
        }
        node(phone, R.drawable.ic_communication_phonelink_ring, R.string.route_flow_phone, secondary)
        node(hub, R.drawable.ic_baseline_alt_route_24, R.string.route_flow_via, mint)
        graph.addView(View(context), flex(.62f))
        graph.addView(exits, flex(2.07f))
        for (exit in FlowExit.entries.dropLast(1)) {
            val color = exit.color(context)
            val count = label(15, color)
            counts[exit] = count
            val item = row().apply {
                minimumHeight = d(41)
                background = panel(color, 13, .095f)
                setPadding(d(8),d(4),d(9),d(4))
                addView(label(12,color).apply {
                    text = exit.title(context)
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    compoundDrawablePadding = d(5)
                    setCompoundDrawablesRelative(icon(exit.icon,16,color),null,null,null)
                }, flex())
                addView(count)
            }
            exits.addView(item, LayoutParams(-1,-2).apply { topMargin = d(4) })
        }
        addView(View(context).apply { setBackgroundColor(ColorUtils.setAlphaComponent(secondary,40)) }, -1,d(1))
        listOf(total, default, other).forEach { it.background = roundedRouteSurface(mint,14) }
        addView(footer)
        footer.addView(total.apply { minimumHeight = d(44); gravity = Gravity.START or Gravity.CENTER_VERTICAL }, flex())
        footer.addView(default.apply { minimumHeight = d(44); gravity = Gravity.END or Gravity.CENTER_VERTICAL }, flex(1.4f))
        addView(other.apply { minimumHeight = d(42) })
    }

    internal fun bind(profile: RouteProfile, switch: () -> Unit, test: () -> Unit, edit: (String) -> Unit, show: (FlowExit, List<IndexedValue<RouteRule>>) -> Unit) {
        val badge = RouteAppearance.badge(context, profile)
        title.setCompoundDrawablesRelative(icon(badge.icon, 20, badge.color), null,
            icon(R.drawable.ic_baseline_expand_more_24, 19, badge.color), null)
        val groups = profile.flowGroups()
        if (title.text != profile.name) {
            title.alpha = .35f
            title.text = profile.name
            title.animate().alpha(1f).setDuration(240).start()
        }
        current.setHapticClickListener { switch() }
        dns.setText(if (profile.custom_dns) R.string.route_flow_custom else R.string.route_flow_global)
        dns.setHapticClickListener { edit("dns") }
        graph.getChildAt(0).setHapticClickListener { test() }
        graph.getChildAt(1).setHapticClickListener { edit("rules") }
        total.text = context.getString(R.string.home_route_rules_active, groups.values.sumOf { it.size })
        total.setHapticClickListener { edit("rules") }
        val out = FlowExit.outbound(profile.default_outbound_id)
        val name = if (out == FlowExit.OTHER) RouteTexts.outboundName(context, profile.default_outbound_id, emptyMap()) else out.title(context)
        default.text = context.getString(R.string.route_flow_default, name)
        default.setTextColor(out.color(context))
        default.setHapticClickListener { edit("") }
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
        other.text = rest.singleOrNull()?.let { RouteTexts.actionLabel(context, it.value) + " \u00B7 1" }
            ?: context.getString(R.string.route_flow_other, rest.size)
        val color = rest.singleOrNull()?.value?.let { RouteTexts.actionColor(context,it) } ?: FlowExit.OTHER.color(context)
        other.setTextColor(color)
        other.background = roundedRouteSurface(color,14,ColorUtils.setAlphaComponent(color,22))
        val otherIcon = if (rest.singleOrNull()?.value?.effectiveAction() == "hijack-dns")
            R.drawable.ic_action_dns else R.drawable.ic_action_settings
        other.setCompoundDrawablesRelative(icon(otherIcon,16,color),null,icon(R.drawable.ic_chevron_right_24,18,color),null)
        other.setPadding(d(12),0,d(12),0)
        setPadding(d(14),d(12),d(14),d(if (rest.isEmpty()) 3 else 10))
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
            val start = getChildAt(0)
            val center = getChildAt(1)
            val y = center.top + d(22).toFloat()
            val x = center.x + center.width / 2f
            val end = exits.x + if (exits.x > x) 0f else exits.width.toFloat()
            for (i in lines.indices) {
                val target = exits.getChildAt(i)
                val dest = exits.y + target.y + target.height / 2f
                lines[i].apply {
                    reset()
                    moveTo(start.x + start.width / 2f,y)
                    lineTo(x,y)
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
            val node = getChildAt(1)
            val cx = node.x + node.width / 2f
            val cy = node.y + d(22)
            val delta = if (animator.isStarted) kotlin.math.sin(phase * Math.PI * 2).toFloat() else 0f
            canvas.drawCircle(cx, cy, d(31) + d(3) * delta, halo)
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
