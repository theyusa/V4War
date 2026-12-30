package io.nekohasekai.sagernet.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.animation.AnimationUtils
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.annotation.StringRes
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.animationsEnabled
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Lightweight animated backgrounds for Material 3 Expressive themes.
 * Automatically pauses when detached or hidden, and respects system reduced-motion settings.
 */
class LiveBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class Category(@StringRes val titleRes: Int) {
        GEOMETRY(R.string.live_bg_cat_geometry),
        DIGITAL(R.string.live_bg_cat_digital),
        NATURE(R.string.live_bg_cat_nature),
        SKY(R.string.live_bg_cat_sky),
    }

    data class StyleSpec(
        val id: Int,
        @StringRes val nameRes: Int,
        val category: Category,
    )

    companion object {
        const val STYLE_OFF = 0
        const val STYLE_WIREFRAME = 1
        const val STYLE_SHAPES = 2
        const val STYLE_GRID = 3
        const val STYLE_CIRCLES = 4
        const val STYLE_RINGS = 5
        const val STYLE_AURORA = 6
        const val STYLE_SNOW = 7
        const val STYLE_RAIN = 8
        const val STYLE_SAKURA = 9
        const val STYLE_FIREFLIES = 10
        const val STYLE_BUBBLES = 11
        const val STYLE_SPACE = 12
        const val STYLE_PARTICLES = 13
        const val STYLE_CONSTELLATION = 14
        const val STYLE_MATRIX = 15
        const val STYLE_CIRCUITS = 16

        const val STYLE_MOTION_CIRCLES = 17
        const val STYLE_MOTION_RIPPLES = 18
        const val STYLE_MOTION_MESH = 19
        const val STYLE_MOTION_SPACE = 20
        const val STYLE_MOTION_SHAPES = 21
        const val STYLE_MOTION_SNOW = 22
        const val STYLE_MOTION_GRID = 23
        const val STYLE_MOTION_PARTICLES = 24
        const val STYLE_MOTION_LAVA = 25
        const val STYLE_MOTION_RANDOM = 26

        // Share one choice across all activities and overlays for the app session.
        private val sessionStyle by lazy { ALL_STYLES.random().id }

        private const val GLYPHS = "01ABCDEF23789<>+/アイウエカキクケサシスセナニハミラ"

        val ALL_STYLES: List<StyleSpec> = listOf(
            // Geometry & glow
            StyleSpec(STYLE_MOTION_MESH, R.string.live_bg_motion_mesh, Category.GEOMETRY),
            StyleSpec(STYLE_MOTION_SHAPES, R.string.live_bg_motion_shapes, Category.GEOMETRY),
            StyleSpec(STYLE_MOTION_CIRCLES, R.string.live_bg_motion_circles, Category.GEOMETRY),
            StyleSpec(STYLE_MOTION_RIPPLES, R.string.live_bg_motion_ripples, Category.GEOMETRY),
            StyleSpec(STYLE_MOTION_GRID, R.string.live_bg_motion_grid, Category.GEOMETRY),
            StyleSpec(STYLE_CIRCLES, R.string.live_background_circles, Category.GEOMETRY),
            StyleSpec(STYLE_RINGS, R.string.live_background_rings, Category.GEOMETRY),
            StyleSpec(STYLE_SHAPES, R.string.live_background_shapes, Category.GEOMETRY),
            StyleSpec(STYLE_GRID, R.string.live_background_grid, Category.GEOMETRY),
            StyleSpec(STYLE_WIREFRAME, R.string.live_background_wireframe, Category.GEOMETRY),
            StyleSpec(STYLE_AURORA, R.string.live_background_aurora, Category.GEOMETRY),
            // Digital
            StyleSpec(STYLE_MOTION_PARTICLES, R.string.live_bg_motion_particles, Category.DIGITAL),
            StyleSpec(STYLE_MATRIX, R.string.live_background_matrix, Category.DIGITAL),
            StyleSpec(STYLE_CIRCUITS, R.string.live_background_circuits, Category.DIGITAL),
            // Nature
            StyleSpec(STYLE_MOTION_LAVA, R.string.live_bg_motion_lava, Category.NATURE),
            StyleSpec(STYLE_MOTION_SNOW, R.string.live_bg_motion_snow, Category.NATURE),
            StyleSpec(STYLE_SNOW, R.string.live_background_snow, Category.NATURE),
            StyleSpec(STYLE_RAIN, R.string.live_background_rain, Category.NATURE),
            StyleSpec(STYLE_SAKURA, R.string.live_background_sakura, Category.NATURE),
            StyleSpec(STYLE_FIREFLIES, R.string.live_background_fireflies, Category.NATURE),
            StyleSpec(STYLE_BUBBLES, R.string.live_background_bubbles, Category.NATURE),
            // Sky & stars
            StyleSpec(STYLE_MOTION_SPACE, R.string.live_bg_motion_space, Category.SKY),
            StyleSpec(STYLE_SPACE, R.string.live_background_space, Category.SKY),
            StyleSpec(STYLE_PARTICLES, R.string.live_background_particles, Category.SKY),
            StyleSpec(STYLE_CONSTELLATION, R.string.live_background_constellation, Category.SKY),
        )

        const val TAG_OVERLAY = "overlay_live_bg"

        fun nameResFor(id: Int): Int =
            if (id == STYLE_MOTION_RANDOM) R.string.live_bg_motion_random
            else ALL_STYLES.firstOrNull { it.id == id }?.nameRes ?: R.string.live_background_off

        fun syncOverlay(
            container: ViewGroup,
            style: Int = io.nekohasekai.sagernet.database.DataStore.liveBackground,
            tag: String = TAG_OVERLAY,
            visibleWhenActive: Boolean = true,
            cornerRadiusPx: Float = 0f,
            topCornersOnly: Boolean = false,
        ): LiveBackgroundView? {
            var bgView = container.findViewWithTag<LiveBackgroundView>(tag)
            if (style == STYLE_OFF) {
                bgView?.setStyle(STYLE_OFF)
                return bgView
            }
            if (bgView == null) {
                bgView = LiveBackgroundView(container.context).apply {
                    this.tag = tag
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    if (cornerRadiusPx > 0f) {
                        outlineProvider = object : ViewOutlineProvider() {
                            override fun getOutline(view: View, outline: Outline) {
                                val bottom = if (topCornersOnly) {
                                    view.height + cornerRadiusPx.toInt()
                                } else {
                                    view.height
                                }
                                outline.setRoundRect(0, 0, view.width, bottom, cornerRadiusPx)
                            }
                        }
                        clipToOutline = true
                    }
                }
                container.addView(bgView, 0)
            }
            bgView.setStyle(style)
            val targetVisibility = if (visibleWhenActive) VISIBLE else INVISIBLE
            if (bgView.visibility != targetVisibility) {
                bgView.visibility = targetVisibility
            }
            return bgView
        }

        fun wrapBottomSheetContent(
            content: View,
            topCornerRadiusPx: Float,
            style: Int = io.nekohasekai.sagernet.database.DataStore.liveBackground,
        ): View {
            if (style == STYLE_OFF) return content
            val ctx = content.context
            val sheetBackground = content.background
            val wrapper = FrameLayout(ctx).apply {
                layoutParams = content.layoutParams ?: ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                background = sheetBackground
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(
                            0,
                            0,
                            view.width,
                            view.height + topCornerRadiusPx.toInt(),
                            topCornerRadiusPx,
                        )
                    }
                }
                clipToOutline = true
            }
            content.background = null
            content.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            syncOverlay(
                container = wrapper,
                style = style,
                cornerRadiusPx = topCornerRadiusPx,
                topCornersOnly = true,
            )
            wrapper.addView(content)
            return wrapper
        }

        fun attachToDialogWindow(
            window: Window?,
            cornerRadiusPx: Float,
            style: Int = io.nekohasekai.sagernet.database.DataStore.liveBackground,
        ) {
            if (style == STYLE_OFF) return
            val content = window?.findViewById<ViewGroup>(android.R.id.content) ?: return
            syncOverlay(
                container = content,
                style = style,
                cornerRadiusPx = cornerRadiusPx,
                topCornersOnly = false,
            )
        }
    }

    private var styleMode: Int = STYLE_OFF
    private var primaryColor: Int = Color.CYAN
    private var secondaryColor: Int = Color.BLUE
    private var tertiaryColor: Int = Color.MAGENTA

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sharedPath = Path()
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }

    private var phase = 0f
    private var animator: ValueAnimator? = null

    private val octaVerts = arrayOf(
        floatArrayOf(0f, 1.25f, 0f),
        floatArrayOf(1f, 0f, 0f),
        floatArrayOf(0f, 0f, 1f),
        floatArrayOf(-1f, 0f, 0f),
        floatArrayOf(0f, 0f, -1f),
        floatArrayOf(0f, -1.25f, 0f),
    )
    private val octaEdges = arrayOf(
        0 to 1, 0 to 2, 0 to 3, 0 to 4,
        5 to 1, 5 to 2, 5 to 3, 5 to 4,
        1 to 2, 2 to 3, 3 to 4, 4 to 1,
    )
    private val projX = FloatArray(6)
    private val projY = FloatArray(6)

    private val wireframeNodes = arrayOf(
        floatArrayOf(0.84f, 0.16f, 0.17f, 0.28f, 0.0f),
        floatArrayOf(0.16f, 0.44f, 0.13f, -0.22f, 1.7f),
        floatArrayOf(0.78f, 0.72f, 0.19f, 0.18f, 3.4f),
        floatArrayOf(0.24f, 0.86f, 0.11f, -0.30f, 4.9f),
    )

    private val expressiveNodes = arrayOf(
        floatArrayOf(0.82f, 0.20f, 0.16f, 8f, 0.20f, 0.2f),
        floatArrayOf(0.18f, 0.48f, 0.13f, 12f, -0.16f, 1.8f),
        floatArrayOf(0.74f, 0.78f, 0.18f, 8f, 0.14f, 3.1f),
    )

    private val stars = Array(28) { i ->
        val fx = ((i * 37 + 13) % 97) / 97f
        val fy = ((i * 53 + 29) % 89) / 89f
        val angle = (i * 1.17)
        val spd = 0.008f + (i % 4) * 0.004f
        floatArrayOf(fx, fy, (cos(angle) * spd).toFloat(), (sin(angle) * spd).toFloat(), 1.5f + (i % 3) * 0.7f, (i * 0.7f))
    }

    private var auroraShaderA: RadialGradient? = null
    private var auroraShaderB: RadialGradient? = null
    private var lastW = 0
    private var lastH = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Never inflate WRAP_CONTENT dialogs/bottom sheets on AT_MOST pass; match parent on EXACTLY pass.
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(widthMeasureSpec)
        } else {
            0
        }
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            0
        }
        setMeasuredDimension(w, h)
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        refreshThemeColors()
    }

    private var motion: MotionBackground? = null
    private var inViewport = true

    fun setInViewport(visible: Boolean) {
        if (visible == inViewport) return
        inViewport = visible
        updateAnimatorState()
    }

    fun refreshThemeColors() {
        motion = null
        primaryColor = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, Color.CYAN)
        secondaryColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondary, primaryColor)
        tertiaryColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorTertiary, primaryColor)
        auroraShaderA = null
        auroraShaderB = null
        invalidate()
    }

    fun setStyle(style: Int) {
        if (styleMode == style) return
        styleMode = style
        visibility = if (style == STYLE_OFF) GONE else VISIBLE
        refreshThemeColors()
        updateAnimatorState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimatorState()
    }

    override fun onDetachedFromWindow() {
        stopAnimator()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) updateAnimatorState() else stopAnimator()
    }

    private fun updateAnimatorState() {
        val shouldRun = inViewport && styleMode != STYLE_OFF &&
            isAttachedToWindow &&
            isShown && windowVisibility == VISIBLE &&
            animationsEnabled()
        if (!shouldRun) {
            stopAnimator()
            return
        }
        if (animator?.isRunning == true) return
        val clock = BackgroundFrameClock(AnimationUtils.currentAnimationTimeMillis())
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 60_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val dt = clock.advance(AnimationUtils.currentAnimationTimeMillis())
                if (dt == 0f) return@addUpdateListener
                phase += dt
                invalidate()
            }
            start()
        }
    }

    private fun stopAnimator() {
        animator?.cancel()
        animator = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != lastW || h != lastH) {
            lastW = w
            lastH = h
            auroraShaderA = null
            auroraShaderB = null
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (styleMode == STYLE_OFF || width <= 0 || height <= 0) return
        val activeStyle = if (styleMode == STYLE_MOTION_RANDOM) sessionStyle else styleMode
        when (activeStyle) {
            in STYLE_MOTION_CIRCLES..STYLE_MOTION_LAVA -> {
                val renderer = motion ?: MotionBackground(
                    intArrayOf(primaryColor, secondaryColor, tertiaryColor),
                    ColorUtils.calculateLuminance(MaterialColors.getColor(this, android.R.attr.colorBackground, Color.BLACK)) < 0.5,
                ).also { motion = it }
                renderer.draw(
                    canvas, activeStyle,
                    width.toFloat(), height.toFloat(), resources.displayMetrics.density, phase,
                )
            }
            STYLE_WIREFRAME -> drawWireframe(canvas)
            STYLE_SHAPES -> drawExpressiveShapes(canvas)
            STYLE_GRID -> drawGrid(canvas)
            STYLE_CIRCLES -> drawCircles(canvas)
            STYLE_RINGS -> drawRings(canvas)
            STYLE_AURORA -> drawAurora(canvas)
            STYLE_SNOW -> drawSnow(canvas)
            STYLE_RAIN -> drawRain(canvas)
            STYLE_SAKURA -> drawSakura(canvas)
            STYLE_FIREFLIES -> drawFireflies(canvas)
            STYLE_BUBBLES -> drawBubbles(canvas)
            STYLE_SPACE -> drawSpace(canvas)
            STYLE_PARTICLES -> drawParticles(canvas)
            STYLE_CONSTELLATION -> drawConstellation(canvas)
            STYLE_MATRIX -> drawMatrix(canvas)
            STYLE_CIRCUITS -> drawCircuits(canvas)
        }
    }

    private fun drawMatrix(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val columns = (width / (16f * density)).toInt().coerceIn(8, 32)
        val cell = min(width.toFloat() / columns, 19f * density)
        val rows = (height / cell).toInt() + 1
        glyphPaint.textSize = cell * 0.82f
        for (i in 0 until columns) {
            val length = min(rows, 5 + i * 7 % 11)
            val travel = phase * (2.3f + i * 13 % 7 * 0.46f) + i * 17.37f
            val head = travel % (rows + length)
            val x = (i + 0.5f) * width / columns
            for (j in 0 until length) {
                val y = (head - j) * cell
                if (y < 0f || y > height + cell) continue
                val index = (i * 31 + j * 13 + (travel * 0.7f + j * 1.81f).toInt()) % GLYPHS.length
                glyphPaint.color = if (j == 0) 0x8874FFBA.toInt() else 0x0000CB70
                if (j > 0) glyphPaint.alpha = 96 * (length - j) / length
                canvas.drawText(GLYPHS, index, index + 1, x, y, glyphPaint)
            }
        }
    }

    private fun drawCircuits(canvas: Canvas) {
        val dp = resources.displayMetrics.density
        val lanes = (height / (32f * dp)).toInt().coerceIn(5, 24)
        val gap = height.toFloat() / lanes
        val bend = min(gap * 0.58f, width * 0.12f)
        strokePaint.strokeWidth = dp
        strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, 66)
        for (i in 0 until lanes) {
            val y = (i + 0.8f) * gap
            val knee = width * (0.22f + i % 4 * 0.12f)
            val end = width * (0.75f + (i * 3 % 5) * 0.05f)
            canvas.save()
            if (i % 2 != 0) canvas.scale(-1f, 1f, width / 2f, 0f)
            canvas.drawLine(0f, y, knee, y, strokePaint)
            canvas.drawLine(knee, y, knee + bend, y - bend, strokePaint)
            canvas.drawLine(knee + bend, y - bend, end, y - bend, strokePaint)
            canvas.drawCircle(end + 2.5f * dp, y - bend, 2.5f * dp, strokePaint)
            val x = (phase * (0.12f + i % 3 * 0.04f) + i * 0.37f) % 1f * end
            val py = y - (x - knee).coerceIn(0f, bend)
            fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 28)
            canvas.drawCircle(x, py, 5f * dp, fillPaint)
            fillPaint.alpha = 145
            canvas.drawCircle(x, py, 2f * dp, fillPaint)
            canvas.restore()
        }
    }

    private fun drawWireframe(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val minDim = min(w, h)
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 1.2f * density
        strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, 68)
        fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 20)

        for (node in wireframeNodes) {
            val driftX = sin(phase * 0.25f + node[4]) * minDim * 0.03f
            val driftY = cos(phase * 0.20f + node[4]) * minDim * 0.03f
            val cx = node[0] * w + driftX
            val cy = node[1] * h + driftY
            val scale = node[2] * minDim
            val ay = phase * node[3] + node[4]
            val ax = ay * 0.65f + 0.45f
            val cosY = cos(ay)
            val sinY = sin(ay)
            val cosX = cos(ax)
            val sinX = sin(ax)

            for (i in 0 until 6) {
                val v = octaVerts[i]
                val x1 = v[0] * cosY - v[2] * sinY
                val z1 = v[0] * sinY + v[2] * cosY
                val y2 = v[1] * cosX - z1 * sinX
                val z2 = v[1] * sinX + z1 * cosX
                val persp = 3.2f / (3.2f + z2 * 0.45f)
                projX[i] = cx + x1 * scale * persp
                projY[i] = cy + y2 * scale * persp
            }

            sharedPath.reset()
            sharedPath.moveTo(projX[0], projY[0])
            sharedPath.lineTo(projX[1], projY[1])
            sharedPath.lineTo(projX[5], projY[5])
            sharedPath.lineTo(projX[3], projY[3])
            sharedPath.close()
            canvas.drawPath(sharedPath, fillPaint)

            for (edge in octaEdges) {
                canvas.drawLine(projX[edge.first], projY[edge.first], projX[edge.second], projY[edge.second], strokePaint)
            }
        }
    }

    private fun drawExpressiveShapes(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val minDim = min(w, h)
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 1.4f * density
        strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, 64)
        fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 22)

        for (node in expressiveNodes) {
            val driftX = cos(phase * 0.22f + node[5]) * minDim * 0.03f
            val driftY = sin(phase * 0.18f + node[5]) * minDim * 0.03f
            val cx = node[0] * w + driftX
            val cy = node[1] * h + driftY
            val baseR = node[2] * minDim
            val lobes = node[3].toInt()
            val amp = baseR * 0.11f
            val rot = phase * node[4] + node[5]

            sharedPath.reset()
            val steps = 64
            for (i in 0..steps) {
                val t = (i.toFloat() / steps) * (2f * PI.toFloat())
                val r = baseR + amp * cos(lobes * (t - rot))
                val x = cx + r * cos(t)
                val y = cy + r * sin(t)
                if (i == 0) sharedPath.moveTo(x, y) else sharedPath.lineTo(x, y)
            }
            sharedPath.close()
            canvas.drawPath(sharedPath, fillPaint)
            canvas.drawPath(sharedPath, strokePaint)
        }
    }

    private fun drawGrid(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        val cols = 7
        val rows = 9
        val dx = w / (cols + 1)
        val dy = h / (rows + 1)
        val rBase = 2.2f * density
        for (c in 1..cols) {
            for (r in 1..rows) {
                val wave = 0.5f + 0.5f * sin(phase * 1.1f + c * 0.65f + r * 0.45f)
                val alpha = (24 + wave * 90).toInt().coerceIn(24, 120)
                fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, alpha)
                canvas.drawCircle(c * dx, r * dy, rBase * (0.7f + 0.6f * wave), fillPaint)
            }
        }
    }

    private fun drawCircles(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val minDim = min(w, h)
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 1.2f * density
        for (i in 0 until 5) {
            val cx = w * (0.2f + 0.16f * i) + sin(phase * 0.25f + i) * minDim * 0.04f
            val cy = h * (0.22f + 0.14f * ((i * 2) % 5)) + cos(phase * 0.22f + i) * minDim * 0.04f
            val r = minDim * (0.12f + (i % 3) * 0.05f)
            fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 18)
            strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, 62)
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r, strokePaint)
            val ox = cx + r * cos(phase * 0.6f + i)
            val oy = cy + r * sin(phase * 0.6f + i)
            fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 120)
            canvas.drawCircle(ox, oy, 2.5f * density, fillPaint)
        }
    }

    private fun drawRings(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val minDim = min(w, h)
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 1.3f * density
        val cx = w * 0.55f + sin(phase * 0.18f) * minDim * 0.06f
        val cy = h * 0.48f + cos(phase * 0.15f) * minDim * 0.06f
        for (i in 0 until 5) {
            val t = ((phase * 0.16f + i * 0.2f) % 1f)
            val r = minDim * (0.08f + t * 0.52f)
            val alpha = ((1f - t) * 78f).toInt().coerceIn(0, 78)
            strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, alpha)
            canvas.drawCircle(cx, cy, r, strokePaint)
        }
    }

    private fun drawAurora(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        val rA = min(w, h) * 0.60f
        val rB = min(w, h) * 0.54f
        if (auroraShaderA == null) {
            auroraShaderA = RadialGradient(
                0f, 0f, rA,
                intArrayOf(
                    ColorUtils.setAlphaComponent(primaryColor, 72),
                    ColorUtils.setAlphaComponent(primaryColor, 18),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            auroraShaderB = RadialGradient(
                0f, 0f, rB,
                intArrayOf(
                    ColorUtils.setAlphaComponent(tertiaryColor, 60),
                    ColorUtils.setAlphaComponent(secondaryColor, 16),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }

        val ax = w * (0.28f + 0.18f * cos(phase * 0.22f))
        val ay = h * (0.24f + 0.12f * sin(phase * 0.17f))
        canvas.save()
        canvas.translate(ax, ay)
        glowPaint.shader = auroraShaderA
        canvas.drawCircle(0f, 0f, rA, glowPaint)
        canvas.restore()

        val bx = w * (0.72f + 0.16f * sin(phase * 0.19f))
        val by = h * (0.72f + 0.14f * cos(phase * 0.21f))
        canvas.save()
        canvas.translate(bx, by)
        glowPaint.shader = auroraShaderB
        canvas.drawCircle(0f, 0f, rB, glowPaint)
        canvas.restore()

        // Flowing aurora ribbons
        strokePaint.strokeWidth = 2.0f * density
        for (band in 0 until 3) {
            strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, 34 - band * 8)
            sharedPath.reset()
            val yBase = h * (0.35f + band * 0.12f)
            for (step in 0..24) {
                val x = (step / 24f) * w
                val y = yBase + sin(phase * 0.6f + step * 0.35f + band) * h * 0.05f
                if (step == 0) sharedPath.moveTo(x, y) else sharedPath.lineTo(x, y)
            }
            canvas.drawPath(sharedPath, strokePaint)
        }
    }

    private fun drawSnow(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        fillPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, 95)
        for (s in stars) {
            val sx = ((s[0] + sin(phase * 0.4f + s[5]) * 0.03f) % 1f + 1f) % 1f * w
            val sy = ((s[1] + phase * 0.035f * (0.7f + s[4] * 0.2f)) % 1f) * h
            canvas.drawCircle(sx, sy, s[4] * density, fillPaint)
        }
    }

    private fun drawRain(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 1.1f * density
        strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, 76)
        val dropLen = 14f * density
        for (s in stars) {
            val sx = s[0] * w
            val sy = ((s[1] + phase * 0.28f * (0.8f + s[4] * 0.15f)) % 1f) * h
            canvas.drawLine(sx, sy, sx - dropLen * 0.15f, sy + dropLen, strokePaint)
        }
    }

    private fun drawSakura(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        val sakuraColor = Color.rgb(240, 148, 178)
        fillPaint.color = ColorUtils.setAlphaComponent(sakuraColor, 110)
        for (i in 0 until 16) {
            val s = stars[i]
            val sx = ((s[0] + phase * 0.025f + sin(phase * 0.7f + s[5]) * 0.04f) % 1f + 1f) % 1f * w
            val sy = ((s[1] + phase * 0.045f) % 1f) * h
            canvas.save()
            canvas.translate(sx, sy)
            canvas.rotate(phase * 35f + i * 28f)
            canvas.drawOval(-4.5f * density, -2.2f * density, 4.5f * density, 2.2f * density, fillPaint)
            canvas.restore()
        }
    }

    private fun drawFireflies(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        val warm = Color.rgb(255, 224, 130)
        for (i in 0 until 16) {
            val s = stars[i]
            val sx = ((s[0] + sin(phase * 0.25f + s[5]) * 0.06f) % 1f + 1f) % 1f * w
            val sy = ((s[1] + cos(phase * 0.22f + s[5]) * 0.06f) % 1f + 1f) % 1f * h
            val pulse = 0.35f + 0.65f * (0.5f + 0.5f * sin(phase * 1.8f + s[5]))
            fillPaint.color = ColorUtils.setAlphaComponent(warm, (pulse * 42).toInt())
            canvas.drawCircle(sx, sy, 9f * density * pulse, fillPaint)
            fillPaint.color = ColorUtils.setAlphaComponent(warm, (pulse * 150).toInt())
            canvas.drawCircle(sx, sy, 2.2f * density, fillPaint)
        }
    }

    private fun drawBubbles(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        strokePaint.strokeWidth = 1.2f * density
        for (i in 0 until 14) {
            val s = stars[i]
            val sx = ((s[0] + sin(phase * 0.5f + s[5]) * 0.025f) % 1f + 1f) % 1f * w
            val sy = (1f - ((s[1] + phase * 0.045f) % 1f)) * h
            val r = (5f + (i % 4) * 3.5f) * density
            fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 18)
            strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, 76)
            canvas.drawCircle(sx, sy, r, fillPaint)
            canvas.drawCircle(sx, sy, r, strokePaint)
        }
    }

    private fun drawSpace(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        for (s in stars) {
            val sx = ((s[0] + phase * s[2] * 0.3f) % 1f + 1f) % 1f * w
            val sy = ((s[1] + phase * s[3] * 0.3f) % 1f + 1f) % 1f * h
            val twinkle = 0.4f + 0.6f * (0.5f + 0.5f * sin(phase * 2.1f + s[5]))
            fillPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, (twinkle * 140).toInt())
            canvas.drawCircle(sx, sy, s[4] * 0.85f * density, fillPaint)
        }
    }

    private fun drawParticles(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        for (i in 0 until 18) {
            val s = stars[i]
            val sx = ((s[0] + phase * s[2]) % 1f + 1f) % 1f * w
            val sy = ((s[1] + phase * s[3]) % 1f + 1f) % 1f * h
            fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 30)
            canvas.drawCircle(sx, sy, (s[4] * 3.2f) * density, fillPaint)
            fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 110)
            canvas.drawCircle(sx, sy, (s[4] * 1.1f) * density, fillPaint)
        }
    }

    private fun drawConstellation(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        val linkDist = min(w, h) * 0.24f
        fillPaint.color = ColorUtils.setAlphaComponent(primaryColor, 125)
        strokePaint.strokeWidth = 0.9f * density

        for (i in stars.indices) {
            val s = stars[i]
            val sx = ((s[0] + phase * s[2]) % 1f + 1f) % 1f * w
            val sy = ((s[1] + phase * s[3]) % 1f + 1f) % 1f * h
            canvas.drawCircle(sx, sy, s[4] * density, fillPaint)

            for (j in i + 1 until stars.size) {
                val o = stars[j]
                val ox = ((o[0] + phase * o[2]) % 1f + 1f) % 1f * w
                val oy = ((o[1] + phase * o[3]) % 1f + 1f) % 1f * h
                val d = hypot(sx - ox, sy - oy)
                if (d < linkDist) {
                    val alpha = ((1f - d / linkDist) * 64f).toInt().coerceIn(0, 64)
                    strokePaint.color = ColorUtils.setAlphaComponent(primaryColor, alpha)
                    canvas.drawLine(sx, sy, ox, oy, strokePaint)
                }
            }
        }
    }
}

/** Use the display frame timestamp to avoid scheduling jitter and keep motion at real-time speed. */
internal class BackgroundFrameClock(private val startMs: Long) {
    private var frame = 0L
    private var lastMs = startMs

    fun advance(nowMs: Long): Float {
        // Allow 1 ms for display timestamps truncated to milliseconds, without cumulative drift.
        val next = ((nowMs - startMs) * 30 + 30) / 1000
        if (next <= frame) return 0f
        frame = next
        val elapsedMs = (nowMs - lastMs).coerceAtMost(100L)
        lastMs = nowMs
        return elapsedMs / 1000f
    }
}
