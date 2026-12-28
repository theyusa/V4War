package io.nekohasekai.sagernet.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as M
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.getColorAttr
import java.util.Locale

// Equirectangular, scale 100, translate (314,153). Natural Earth via world-atlas 2.
// First line contains the 5-unit land grid, followed by ISO and approximate country centres.
internal class AtlasWorld(context: Context) {
    val dots: FloatArray
    val centers = mutableMapOf<String, PointF>()
    init {
        context.resources.openRawResource(R.raw.atlas_world).bufferedReader().use { reader ->
            dots = reader.readLine().split(' ').map(String::toFloat).toFloatArray()
            reader.lineSequence().filter { it.isNotBlank() }.forEach {
                val (code, x, y) = it.split(' ')
                centers[code] = PointF(x.toFloat(), y.toFloat())
            }
        }
    }
}

internal class AtlasMap(context: Context, private val world: AtlasWorld, codes: List<String>,
                        private val pick: (String) -> Unit) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val primary = context.getColorAttr(androidx.appcompat.R.attr.colorPrimary)
    private val secondary = context.getColorAttr(M.attr.colorTertiary)
    private val surface = context.getColorAttr(M.attr.colorSurface)
    private val fallback = resolveOrigin(context, world)
    private var start = fallback
    fun updateOrigin(country: String?) {
        val center = country?.let { world.centers[it] }
        contentDescription = if (center == null) context.getString(R.string.atlas_region)
            else context.getString(R.string.atlas_origin, AtlasCountry.name(context, country))
        val next = center ?: fallback
        if (next == start) return
        start = next
        arcs = arcs.map { Arc(it.code, it.end) }
        invalidate()
    }

    private fun resolveOrigin(context: Context, world: AtlasWorld): PointF {
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val region = locale.country.uppercase(Locale.ROOT).ifBlank {
            when (locale.language.lowercase(Locale.ROOT)) {
                "tr" -> "TR"
                "en" -> "US"
                "de" -> "DE"
                "fa" -> "IR"
                "ru" -> "RU"
                "ja" -> "JP"
                "zh" -> "CN"
                else -> ""
            }
        }
        return world.centers[region] ?: PointF(314f, 153f)
    }
    private inner class Arc(val code: String, val end: PointF) {
        val cx = (start.x + end.x) / 2
        val cy = end.y - 25 - kotlin.math.abs(start.x - end.x) * .14f
        val line = Path().apply { moveTo(start.x, start.y); quadTo(cx, cy, end.x, end.y) }
    }
    private var arcs = codes.mapNotNull { code -> world.centers[code]?.let { Arc(code, it) } }
    fun updateCountries(codes: List<String>) {
        arcs = codes.mapNotNull { code -> world.centers[code]?.let { Arc(code, it) } }
        invalidate()
    }

    var chosen = ""
        set(value) { field = value; invalidate() }
    var moving = true
        set(value) { field = value; invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, w * 260 / 628)
    }

    override fun onDraw(canvas: Canvas) {
        val scale = width / 628f
        canvas.save()
        canvas.scale(scale, scale)
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 3.4f
        ink.color = ColorUtils.setAlphaComponent(primary, 112)
        canvas.drawPoints(world.dots, ink)
        val now = SystemClock.uptimeMillis()
        for ((i, arc) in arcs.withIndex()) {
            val selected = arc.code == chosen
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = if (selected) 2f else 1f
            ink.color = if (selected) secondary else ColorUtils.setAlphaComponent(primary, 130)
            canvas.drawPath(arc.line, ink)
            ink.style = Paint.Style.FILL
            if (moving && (arcs.size <= 16 || selected || i < 16)) {
                val duration = 2000 + (i % 8) * 300
                val t = (now % duration).toFloat() / duration
                val u = 1 - t
                ink.color = secondary
                canvas.drawCircle(u*u*start.x + 2*u*t*arc.cx + t*t*arc.end.x,
                    u*u*start.y + 2*u*t*arc.cy + t*t*arc.end.y, 3f, ink)
            }
            ink.color = surface
            canvas.drawCircle(arc.end.x, arc.end.y, 6f, ink)
            ink.color = primary
            canvas.drawCircle(arc.end.x, arc.end.y, 5f, ink)
        }
        if (arcs.isNotEmpty()) {
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = 1.6f
            ink.color = ColorUtils.setAlphaComponent(secondary, 180)
            canvas.drawCircle(start.x, start.y, 9f, ink)
            ink.style = Paint.Style.FILL
            ink.color = secondary
            canvas.drawCircle(start.x, start.y, 3.6f, ink)
        }
        arcs.firstOrNull { it.code == chosen }?.end?.let {
            ink.color = secondary
            canvas.drawCircle(it.x, it.y, 7f, ink)
            ink.style = Paint.Style.STROKE
            ink.strokeWidth = 1.5f
            canvas.drawCircle(it.x, it.y, 14f, ink)
        }
        canvas.restore()
        if (moving && arcs.isNotEmpty() && isShown && windowVisibility == VISIBLE) postInvalidateDelayed(32)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            fun distance(p: PointF) = kotlin.math.hypot(event.x - p.x*width/628f, event.y - p.y*width/628f)
            arcs.minByOrNull { distance(it.end) }?.takeIf { distance(it.end) < 24*resources.displayMetrics.density }
                ?.let { performClick(); pick(it.code) }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
