package io.nekohasekai.sagernet.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import io.nekohasekai.sagernet.ktx.animationsEnabled
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class DnsVerdictView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    enum class State { RUNNING, CLEAR, RISK, DIRECT, UNKNOWN, UNMATCHED }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shape = Path()
    private val symbol = Path()
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private var radius = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        radius = minOf(w, h) * 0.44f
        updateShape()
        updateHalo()
    }

    private fun updateHalo() {
        if (radius <= 0f) return
        halo.shader = RadialGradient(0f, 0f, radius * 1.3f,
            intArrayOf(ColorUtils.setAlphaComponent(tint, 80), ColorUtils.setAlphaComponent(tint, 0)),
            floatArrayOf(0.6f, 1f), Shader.TileMode.CLAMP)
    }
    private var state = State.RUNNING
    private var tint = 0
    private var progress = ""
    private var depth = 0.1f
    private val spin = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 14000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }
    private val morph = ValueAnimator().apply {
        duration = 380
        interpolator = android.view.animation.OvershootInterpolator()
        addUpdateListener {
            depth = it.animatedValue as Float
            updateShape()
            invalidate()
        }
    }

    fun show(next: State, color: Int, percent: Int = 0) {
        if (tint != color) {
            tint = color
            updateHalo()
        }
        progress = "$percent%"
        if (next == State.RUNNING) {
            if (!spin.isStarted && animationsEnabled()) spin.start()
        } else {
            spin.cancel()
        }
        if (state != next) {
            state = next
            buildSymbol(next)
            val target = when (next) {
                State.CLEAR -> 0.035f
                State.RISK -> 0.16f
                State.DIRECT -> 0f
                State.UNKNOWN -> 0.055f
                State.UNMATCHED -> 0.025f
                State.RUNNING -> 0.1f
            }
            morph.cancel()
            if (animationsEnabled()) {
                morph.setFloatValues(depth, target)
                morph.start()
            } else {
                depth = target
                updateShape()
            }
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        spin.cancel()
        morph.cancel()
        super.onDetachedFromWindow()
    }

    // Centered 24-unit line icons. Build only when the verdict changes.
    private fun buildSymbol(next: State) {
        symbol.rewind()
        when (next) {
            State.DIRECT -> {
                symbol.addCircle(0f, 0f, 9.5f, Path.Direction.CW)
                symbol.addOval(-4.1f, -9.5f, 4.1f, 9.5f, Path.Direction.CW)
                symbol.moveTo(-9.5f, 0f)
                symbol.lineTo(9.5f, 0f)
            }
            State.UNKNOWN -> {
                symbol.moveTo(-5f, -4.6f)
                symbol.cubicTo(-4f, -11.5f, 5.2f, -10.5f, 5.2f, -4.6f)
                symbol.cubicTo(5.2f, -0.5f, 0f, -0.7f, 0f, 3f)
                symbol.moveTo(0f, 8.2f)
                symbol.lineTo(0f, 8.4f)
            }
            State.CLEAR, State.RISK -> {
                symbol.moveTo(0f, -10f)
                symbol.quadTo(4.5f, -7.5f, 8.5f, -7f)
                symbol.lineTo(8.5f, -1f)
                symbol.cubicTo(8.5f, 4.5f, 5f, 8f, 0f, 10f)
                symbol.cubicTo(-5f, 8f, -8.5f, 4.5f, -8.5f, -1f)
                symbol.lineTo(-8.5f, -7f)
                symbol.quadTo(-4.5f, -7.5f, 0f, -10f)
                symbol.close()
                if (next == State.CLEAR) {
                    symbol.moveTo(-3.6f, -0.2f)
                    symbol.lineTo(-1f, 2.4f)
                    symbol.lineTo(4f, -2.6f)
                } else {
                    symbol.moveTo(0f, -4f)
                    symbol.lineTo(0f, 0.4f)
                    symbol.moveTo(0f, 4f)
                    symbol.lineTo(0f, 4.1f)
                }
            }
            State.UNMATCHED -> {
                symbol.addCircle(-1.8f, -1.8f, 7.4f, Path.Direction.CW)
                symbol.moveTo(3.5f, 3.5f)
                symbol.lineTo(9f, 9f)
                symbol.moveTo(-4.5f, -1.8f)
                symbol.lineTo(0.9f, -1.8f)
            }
            State.RUNNING -> Unit
        }
    }

    private fun updateShape() {
        shape.rewind()
        val lobes = when (state) {
            State.UNKNOWN -> 6
            State.UNMATCHED -> 8
            else -> 12
        }
        for (i in 0..240) {
            val angle = i * PI / 120
            val r = radius * (1 - depth * (1 - cos(lobes * angle)))
            val x = (r * cos(angle)).toFloat()
            val y = (r * sin(angle)).toFloat()
            if (i == 0) shape.moveTo(x, y) else shape.lineTo(x, y)
        }
        shape.close()
    }

    override fun onDraw(canvas: Canvas) {
        val running = state == State.RUNNING
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        paint.style = Paint.Style.FILL
        paint.color = if (running) ColorUtils.setAlphaComponent(tint, 62) else tint
        if (!running) canvas.drawCircle(0f, 0f, radius * 1.3f, halo)
        canvas.save()
        if (running) canvas.rotate(spin.animatedValue as? Float ?: 0f)
        canvas.drawPath(shape, paint)
        canvas.restore()
        paint.color = if (running) tint else if (ColorUtils.calculateLuminance(tint) > 0.4) 0xff00201c.toInt() else -1
        if (running) {
            paint.textSize = radius * 0.38f
            canvas.drawText(progress, 0f, -(paint.ascent() + paint.descent()) / 2, paint)
        } else {
            canvas.scale(radius / 24f, radius / 24f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (state == State.UNKNOWN) 2.8f else 1.9f
            canvas.drawPath(symbol, paint)
        }
        canvas.restore()
    }
}
