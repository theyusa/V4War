// Canvas motion background presets (GPL-3.0-or-later).
package io.nekohasekai.sagernet.widget

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.*

internal class MotionBackground(private val colors: IntArray, dark: Boolean) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val snowColor = if (dark) Color.WHITE else 0xff4a5f7a.toInt()
    private val mesh by lazy { MeshBackground() }
    private val shapes by lazy { ShapesBackground() }
    private val lava by lazy { LavaBackground(colors, dark) }
    private val twoPi = 2f * PI.toFloat()

    fun draw(canvas: Canvas, style: Int, width: Float, height: Float, dp: Float, seconds: Float) {
        // Scale down physical sizes on thumbnails and compact overlays.
        val density = minOf(dp, width / 340f, height / 480f)
        val ms = seconds * 1000f
        when (style) {
            LiveBackgroundView.STYLE_MOTION_CIRCLES -> circles(canvas, width, height, density, seconds)
            LiveBackgroundView.STYLE_MOTION_RIPPLES -> rings(canvas, width, height, density, ms)
            LiveBackgroundView.STYLE_MOTION_MESH -> mesh.draw(canvas, width, height, density, ms, colors)
            LiveBackgroundView.STYLE_MOTION_SPACE -> space(canvas, width, height, density, seconds)
            LiveBackgroundView.STYLE_MOTION_SHAPES -> shapes.draw(canvas, width, height, density, ms, colors)
            LiveBackgroundView.STYLE_MOTION_SNOW -> snow(canvas, width, height, density, seconds)
            LiveBackgroundView.STYLE_MOTION_GRID -> grid(canvas, width, height, max(density, dp * 0.4f), ms)
            LiveBackgroundView.STYLE_MOTION_PARTICLES -> particles(canvas, width, height, density, seconds)
            LiveBackgroundView.STYLE_MOTION_LAVA -> lava.draw(canvas, width, height, density, ms)
        }
    }

    private fun tint(color: Int, alpha: Float) {
        paint.color = color
        paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
    }

    private fun circles(canvas: Canvas, w: Float, h: Float, dp: Float, seconds: Float) {
        val t = seconds * twoPi
        fun circle(x: Float, y: Float, radius: Float, color: Int, alpha: Float) {
            tint(colors[color], alpha)
            canvas.drawCircle(x * w, y * h, radius * dp, paint)
        }
        circle(.20f + .05f * sin(t / 8f), .225f + .025f * sin(t / 7f), 133f, 0, .05f)
        circle(.85f + .03f * sin(t / 9f), .185f + .035f * sin(t / 6.5f), 93f, 2, .035f)
        circle(.715f + .035f * sin(t / 7.5f), .44f + .04f * sin(t / 8.5f), 67f, 2, .04f)
        circle(.815f + .035f * sin(t / 9.5f), .785f + .035f * sin(t / 7.2f), 107f, 1, .035f)
        circle(.24f + .04f * sin(t / 8.2f), .765f + .035f * sin(t / 6.8f), 60f, 0, .04f)
        circle(.525f + .025f * sin(t / 8.8f), .895f + .025f * sin(t / 7.8f), 73f, 1, .04f)
    }

    private fun rings(canvas: Canvas, width: Float, height: Float, density: Float, t: Float) {
        paint.style = Paint.Style.STROKE
        RING_CONFIGS.forEachIndexed { index, config ->
            val halfX = (config.endX - config.startX) / 2f
            val halfY = (config.endY - config.startY) / 2f
            val cx = config.startX + halfX + halfX * sin(t * twoPi / config.periodX)
            val cy = config.startY + halfY + halfY * sin(t * twoPi / config.periodY)
            val color = colors[index % 3]

            val inner = config.radii.first()
            val outer = config.radii.last()
            val count = config.radii.size
            val spacing = (outer - inner) / (count - 1)
            val ripple = (t / RIPPLE_PERIODS[index % RIPPLE_PERIODS.size]) % 1f
            for (ringIndex in 0 until count) {
                val position = ringIndex + ripple
                val travelled = position / count
                val fadeIn = (position / 0.6f).coerceAtMost(1f)
                val alpha = 0.15f * (1f - travelled) * fadeIn
                tint(color, alpha)
                paint.strokeWidth = (2f - 0.8f * travelled) * density
                canvas.drawCircle(width * cx, height * cy, (inner + position * spacing) * density, paint)
            }
        }
        paint.style = Paint.Style.FILL
    }

    private fun grid(canvas: Canvas, width: Float, height: Float, density: Float, t: Float) {
        val spacing = 40f * density
        val cols = (width / spacing).roundToInt().coerceAtLeast(2) + 1
        val rows = (height / spacing).roundToInt().coerceAtLeast(2) + 1
        val cellW = width / (cols - 1).toFloat()
        val cellH = height / (rows - 1).toFloat()
        val maxDist = sqrt(width * width + height * height) * 0.5f

        val ax = width * (0.5f + 0.32f * sin(t * twoPi / 23000f))
        val ay = height * (0.5f + 0.30f * sin(t * twoPi / 31000f + 1.1f))
        val bx = width * (0.5f + 0.32f * sin(t * twoPi / 27000f + 2.4f))
        val by = height * (0.5f + 0.30f * cos(t * twoPi / 19000f + 0.4f))

        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val x = col * cellW
                val y = row * cellH

                val dx = x - width * 0.5f
                val dy = y - height * 0.5f
                val dist = sqrt(dx * dx + dy * dy)

                val distA = sqrt((x - ax) * (x - ax) + (y - ay) * (y - ay))
                val distB = sqrt((x - bx) * (x - bx) + (y - by) * (y - by))
                val wave =
                    0.5f * (
                        sin(t * twoPi / 3800f - distA / density * 0.036f) +
                            sin(t * twoPi / 4300f - distB / density * 0.036f + 1.7f)
                        )

                val radius = ((1.7f + wave * 0.85f) * density).coerceAtLeast(0.27f * density)
                val edgeDim = (1f - dist / maxDist).coerceIn(0.55f, 1f)
                val alpha = ((0.30f + wave * 0.10f) * edgeDim).coerceIn(0f, 0.50f)

                tint(colors[(col + row) % 3], alpha)
                canvas.drawCircle(x, y, radius, paint)
            }
        }
    }


    private val x by lazy { FloatArray(65) }
    private val y by lazy { FloatArray(65) }

    private fun bounce(value: Float) = .02f + .96f * abs((value % 2f) - 1f)

    private fun particles(canvas: Canvas, w: Float, h: Float, dp: Float, t: Float) {
        val reach = min(w, h) * .22f
        paint.strokeWidth = max(1f, dp * .5f)
        for (i in x.indices) {
            x[i] = w * bounce(seed[i] * 2 + t * (.001f + seed[i + 65] * .005f))
            y[i] = h * bounce(seed[i + 130] * 2 + t * (.001f + seed[i + 195] * .005f))
            for (j in 0 until i) {
                val dx = x[i] - x[j]
                val dy = y[i] - y[j]
                val d2 = dx * dx + dy * dy
                if (d2 >= reach * reach) continue
                val proximity = 1f - sqrt(d2) / reach
                tint(colors[(i + j) % 3], proximity * proximity * .10f)
                canvas.drawLine(x[i], y[i], x[j], y[j], paint)
            }
            val radius = dp * (1f + 2f * seed[i + 260])
            tint(colors[i % 3], .11f)
            canvas.drawCircle(x[i], y[i], radius * 2f, paint)
            tint(colors[i % 3], .55f)
            canvas.drawCircle(x[i], y[i], radius, paint)
        }
    }

    private fun space(canvas: Canvas, w: Float, h: Float, dp: Float, t: Float) {
        val warp = max(0f, sin(t * .45f)).pow(8)
        for (i in 0 until 300) {
            val progress = (seed[i] + (t - 1.5f * cos(.45f * t) + 1.5f) * .065f) % 1f
            val z = max(.01f, 1f - progress)
            val dx = (seed[i + 300] - .5f) * w * .55f / z
            val dy = (seed[i + 600] - .5f) * h * .55f / z
            if (abs(dx) > w * .52f || abs(dy) > h * .52f) continue
            val sx = w * .5f + dx
            val sy = h * .5f + dy
            val radius = dp * (.45f + progress * 1.35f)
            val alpha = min(1f, progress * 5f) * (.38f + .16f * sin(i + t * 2f)) * min(1f, z * 12f)
            tint(if (i % 3 == 0) snowColor else colors[i % 3], alpha)
            paint.strokeWidth = radius
            canvas.drawLine(sx, sy, sx - dx * .09f * warp, sy - dy * .09f * warp, paint)
            canvas.drawCircle(sx, sy, radius, paint)
            paint.alpha /= 5
            canvas.drawCircle(sx, sy, radius * 1.8f, paint)
        }
        val meteor = (t % 9f) / 1.1f
        if (meteor < 1f) {
            tint(snowColor, .6f * sin(PI.toFloat() * meteor))
            paint.strokeWidth = dp * 1.6f
            val sx = w * (1f - meteor)
            val sy = h * (.08f + .48f * meteor)
            canvas.drawLine(sx, sy, sx + w * .12f, sy - h * .058f, paint)
        }
    }

    private val flake by lazy {
        Path().apply {
            for (i in 0..5) {
                val a = twoPi * i / 6f
                val u = cos(a)
                val v = sin(a)
                moveTo(0f, 0f)
                lineTo(u, v)
                moveTo(.8f * u - .22f * v, .8f * v + .22f * u)
                lineTo(.55f * u, .55f * v)
                lineTo(.8f * u + .22f * v, .8f * v - .22f * u)
            }
        }
    }

    private fun snow(canvas: Canvas, w: Float, h: Float, dp: Float, t: Float) {
        for (i in 0 until 110) {
            val depth = seed[i]
            val sx = w * seed[i + 110] + dp * 19f * sin(i + t * (.3f + depth * .4f))
            val sy = (h + 32 * dp) * ((seed[i + 220] + t * (.024f + .05f * depth)) % 1f) - 16 * dp
            tint(snowColor, .1f + .32f * depth)
            if (i % 5 == 0) {
                val radius = dp * (4f + depth * 7f)
                canvas.save()
                canvas.translate(sx, sy)
                canvas.scale(radius, radius)
                canvas.rotate(i * 13f + t * (depth - .5f) * 60f)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = .105f
                canvas.drawPath(flake, paint)
                paint.style = Paint.Style.FILL
                canvas.restore()
            } else {
                val radius = dp * (.65f + depth * 1.65f)
                canvas.drawCircle(sx, sy, radius, paint)
                paint.alpha /= 6
                canvas.drawCircle(sx, sy, radius * 2.6f, paint)
            }
        }
    }
}

private val seed = kotlin.random.Random(42).let { rng -> FloatArray(900) { rng.nextFloat() } }

private val RIPPLE_PERIODS = floatArrayOf(2600f, 3400f, 2200f, 3000f, 3700f, 2800f)

private class RingConfig(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val periodX: Int,
    val periodY: Int,
    val radii: List<Float>,
    val depth: Float,
)

private val RING_CONFIGS =
    listOf(
        RingConfig(0.2f, 0.2f, 0.3f, 0.25f, 9000, 8000, listOf(47f, 63f, 80f), 0.8f),
        RingConfig(0.85f, 0.15f, 0.8f, 0.2f, 10000, 7500, listOf(43f, 60f), 0.6f),
        RingConfig(0.5f, 0.5f, 0.55f, 0.55f, 8500, 9500, listOf(37f, 53f, 70f), 0.5f),
        RingConfig(0.15f, 0.75f, 0.2f, 0.8f, 7000, 8000, listOf(50f, 67f), 0.7f),
        RingConfig(0.8f, 0.85f, 0.85f, 0.8f, 8800, 7600, listOf(40f, 57f, 73f), 0.6f),
        RingConfig(0.75f, 0.4f, 0.8f, 0.45f, 9200, 8400, listOf(45f, 62f), 0.4f),
    )
