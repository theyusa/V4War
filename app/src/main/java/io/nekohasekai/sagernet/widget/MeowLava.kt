// Adapted from MeowBox ui/background/presets for Android Canvas (GPL-3.0-or-later).
package io.nekohasekai.sagernet.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import kotlin.math.*

private const val LAVA_SHADER = """
uniform float4 blobs[8];
uniform float4 colors[8];
uniform float alpha;

half4 main(float2 p) {
    float field = 0.0;
    float3 color = float3(0.0);
    for (int i = 0; i < 8; i++) {
        float4 b = blobs[i];
        float2 d = p - b.xy;
        d.y /= b.w;
        float f = b.z * b.z / max(dot(d, d), 1.0);
        field += f;
        color += colors[i].rgb * f;
    }
    color /= max(field, 0.0001);
    float body = smoothstep(0.85, 1.15, field);
    float halo = smoothstep(0.3, 0.9, field) * 0.3;
    float a = max(body, halo) * alpha;
    return half4(color * a, a);
}
"""

private const val BLOB_COUNT = 8

internal class MeowLava(private val colors: IntArray, dark: Boolean) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blobs = LavaBlobs()
    private val alpha = if (dark) 0.14f else 0.11f
    private val lava = if (Build.VERSION.SDK_INT >= 33) runCatching { LavaShader() }.getOrNull() else null
    private val gradients by lazy {
        colors.map { color ->
            RadialGradient(0f, 0f, 1f, intArrayOf(color, ColorUtils.setAlphaComponent(color, 204),
                ColorUtils.setAlphaComponent(color, 0)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        }
    }

    fun draw(canvas: Canvas, width: Float, height: Float, density: Float, ms: Float) {
        blobs.update(ms, width, height, density)
        if (Build.VERSION.SDK_INT >= 33 && lava != null && canvas.isHardwareAccelerated) {
            paint.shader = lava.shaderFor(blobs, colors, alpha)
            paint.alpha = 255
            canvas.drawRect(0f, 0f, width, height, paint)
        } else {
            paint.alpha = (255 * alpha).toInt()
            for (i in 0 until BLOB_COUNT) {
                val radius = blobs.radius[i] * 1.3f
                paint.shader = gradients[LAVA_BLOBS[i].colorIndex]
                canvas.save()
                canvas.translate(blobs.x[i], blobs.y[i])
                canvas.scale(radius, radius * blobs.stretch[i])
                canvas.drawCircle(0f, 0f, 1f, paint)
                canvas.restore()
            }
        }
    }
}

private class LavaBlobs {
    val x = FloatArray(BLOB_COUNT)
    val y = FloatArray(BLOB_COUNT)
    val radius = FloatArray(BLOB_COUNT)
    val stretch = FloatArray(BLOB_COUNT)

    fun update(
        t: Float,
        width: Float,
        height: Float,
        density: Float,
    ) {
        val twoPi = 2f * PI.toFloat()
        LAVA_BLOBS.forEachIndexed { i, blob ->

            val climb = twoPi * t / blob.climbPeriod + blob.phase
            val sway = sin(twoPi * t / blob.swayPeriod + blob.phase * 1.7f)
            val breath = sin(twoPi * t / blob.breathPeriod + blob.phase * 0.6f)

            x[i] = (blob.x + 0.05f * sway) * width
            y[i] = (0.5f - blob.travel * sin(climb)) * height
            radius[i] = blob.radius * density * (1f + 0.09f * breath)

            stretch[i] = 1f + 0.4f * abs(cos(climb))
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LavaShader {
    private val shader = RuntimeShader(LAVA_SHADER)
    private val blobUniform = FloatArray(BLOB_COUNT * 4)
    private val colorUniform = FloatArray(BLOB_COUNT * 4)

    fun shaderFor(
        blobs: LavaBlobs,
        colors: IntArray,
        alpha: Float,
    ): Shader {
        for (i in 0 until BLOB_COUNT) {
            blobUniform[i * 4] = blobs.x[i]
            blobUniform[i * 4 + 1] = blobs.y[i]
            blobUniform[i * 4 + 2] = blobs.radius[i]
            blobUniform[i * 4 + 3] = blobs.stretch[i]
            val color = colors[LAVA_BLOBS[i].colorIndex]
            colorUniform[i * 4] = Color.red(color) / 255f
            colorUniform[i * 4 + 1] = Color.green(color) / 255f
            colorUniform[i * 4 + 2] = Color.blue(color) / 255f
            colorUniform[i * 4 + 3] = 1f
        }
        shader.setFloatUniform("blobs", blobUniform)
        shader.setFloatUniform("colors", colorUniform)
        shader.setFloatUniform("alpha", alpha)
        return shader
    }
}

private class LavaBlob(
    val x: Float,
    val travel: Float,
    val radius: Float,
    val climbPeriod: Float,
    val swayPeriod: Float,
    val breathPeriod: Float,
    val phase: Float,
    val depth: Float,
    val colorIndex: Int,
)

private val LAVA_BLOBS = listOf(
    LavaBlob(0.22f, 0.36f, 64f, 34000f, 13000f, 9000f, 0.0f, 0.8f, 0),
    LavaBlob(0.70f, 0.40f, 52f, 41000f, 15000f, 11000f, 2.1f, 0.6f, 2),
    LavaBlob(0.45f, 0.30f, 46f, 29000f, 11000f, 8000f, 4.0f, 0.5f, 1),
    LavaBlob(0.82f, 0.34f, 58f, 37000f, 17000f, 10000f, 1.2f, 0.7f, 0),
    LavaBlob(0.15f, 0.42f, 42f, 45000f, 12000f, 12000f, 3.3f, 0.4f, 2),
    LavaBlob(0.58f, 0.38f, 60f, 32000f, 14000f, 9500f, 5.1f, 0.65f, 1),
    LavaBlob(0.35f, 0.44f, 38f, 39000f, 16000f, 8500f, 0.7f, 0.45f, 0),
    LavaBlob(0.90f, 0.28f, 44f, 43000f, 10000f, 10500f, 2.8f, 0.55f, 1),
)
