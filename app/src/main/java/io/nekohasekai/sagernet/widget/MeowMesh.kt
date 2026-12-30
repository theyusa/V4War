// Adapted from MeowBox ui/background/presets for Android Canvas (GPL-3.0-or-later).
package io.nekohasekai.sagernet.widget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.*

internal class MeowMesh {
    private val meshNodes = generateMeshGrid()
    private val projected = MeshProjection(meshNodes.size)
    private val trianglePath = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(canvas: Canvas, width: Float, height: Float, density: Float, ms: Float, colors: IntArray) {
        val strokeWidth = 1.2f * density

        val cameraZ = 1.6f
        val tiltRad = Math.toRadians(MESH_GRID_TILT_DEGREES).toFloat()
        val cosTilt = cos(tiltRad)
        val sinTilt = sin(tiltRad)

        val t = ms * PI.toFloat() / 20000f

        meshNodes.forEachIndexed { i, node ->

            val xFreq = 1.0f + node.baseX * 0.5f
            val yFreq = 1.2f + node.baseY * 0.6f
            val zFreq = 0.8f + (node.baseX + node.baseY) * 0.4f
            val xPhase = node.baseX * 2f * PI.toFloat()
            val yPhase = node.baseY * 3f * PI.toFloat()
            val zPhase = (node.baseX + node.baseY) * 1.5f * PI.toFloat()

            val x = node.baseX + node.offsetX * sin(t * xFreq + xPhase)
            val y = node.baseY + node.offsetY * cos(t * yFreq + yPhase)

            val z = node.zAmplitude * sin(t * zFreq + zPhase)

            val normalizedX = (x - 0.5f) * 3.8f
            val normalizedY = (y - 0.5f) * 2.8f

            val rotatedY = normalizedY * cosTilt - z * sinTilt
            val rotatedZ = normalizedY * sinTilt + z * cosTilt
            projected.wx[i] = normalizedX
            projected.wy[i] = rotatedY
            projected.wz[i] = rotatedZ


            val perspective = cameraZ / (cameraZ - rotatedZ)

            projected.sx[i] = normalizedX * perspective * width * 0.48f + width * 0.5f
            projected.sy[i] = rotatedY * perspective * height * 0.48f + height * 0.5f
        }

        val sx = projected.sx
        val sy = projected.sy

        meshNodes.forEachIndexed { index, node ->
            val row = index / MESH_COLS
            val col = index % MESH_COLS
            if (row >= MESH_ROWS - 1 || col >= MESH_COLS - 1) return@forEachIndexed
            val color = colors[(row + col) % 3]
            val alpha = 0.14f + node.baseDepth * 0.05f
            canvas.fillTriangle(paint, trianglePath, projected, index, index + 1, index + MESH_COLS, color, alpha)
            canvas.fillTriangle(paint, trianglePath, projected, index + 1, index + MESH_COLS + 1, index + MESH_COLS, color, alpha)
        }

        meshNodes.forEachIndexed { index, node ->
            val row = index / MESH_COLS
            val col = index % MESH_COLS
            val hasRight = col < MESH_COLS - 1
            val hasBelow = row < MESH_ROWS - 1
            val color = colors[(row + col) % 3]
            paint.color = color
            paint.alpha = (255 * (0.14f + node.baseDepth * 0.05f)).toInt()
            paint.strokeWidth = strokeWidth
            val right = index + 1
            val below = index + MESH_COLS
            if (hasRight) canvas.drawLine(sx[index], sy[index], sx[right], sy[right], paint)
            if (hasBelow) canvas.drawLine(sx[index], sy[index], sx[below], sy[below], paint)
            if (hasRight && hasBelow) canvas.drawLine(sx[right], sy[right], sx[below], sy[below], paint)
        }
    }
}

private const val MESH_LIGHT_X = -0.4f

private const val MESH_LIGHT_Y = -0.6f

private const val MESH_LIGHT_Z = 0.7f

private fun Canvas.fillTriangle(
    paint: Paint,
    path: Path,
    projected: MeshProjection,
    a: Int,
    b: Int,
    c: Int,
    color: Int,
    alpha: Float,
) {
    val wx = projected.wx
    val wy = projected.wy
    val wz = projected.wz
    val e1x = wx[b] - wx[a]
    val e1y = wy[b] - wy[a]
    val e1z = wz[b] - wz[a]
    val e2x = wx[c] - wx[a]
    val e2y = wy[c] - wy[a]
    val e2z = wz[c] - wz[a]
    var nx = e1y * e2z - e1z * e2y
    var ny = e1z * e2x - e1x * e2z
    var nz = e1x * e2y - e1y * e2x

    if (nz < 0f) {
        nx = -nx
        ny = -ny
        nz = -nz
    }
    val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
    val light = (nx * MESH_LIGHT_X + ny * MESH_LIGHT_Y + nz * MESH_LIGHT_Z) / len

    val shade = ((light - 0.55f) / 0.4f).coerceIn(0f, 1f)

    path.rewind()
    path.moveTo(projected.sx[a], projected.sy[a])
    path.lineTo(projected.sx[b], projected.sy[b])
    path.lineTo(projected.sx[c], projected.sy[c])
    path.close()
    paint.color = color
    paint.alpha = (255 * alpha * (0.08f + 0.5f * shade)).toInt()
    drawPath(path, paint)
}

private class MeshProjection(
    size: Int,
) {
    val wx = FloatArray(size)
    val wy = FloatArray(size)
    val wz = FloatArray(size)
    val sx = FloatArray(size)
    val sy = FloatArray(size)
}

private const val MESH_ROWS = 12

private const val MESH_COLS = 12

private const val MESH_GRID_TILT_DEGREES = 10.0

private fun generateMeshGrid(): List<MeshNode> {
    val nodes = mutableListOf<MeshNode>()
    val random = kotlin.random.Random(42)

    for (row in 0 until MESH_ROWS) {
        for (col in 0 until MESH_COLS) {
            val baseX = col / (MESH_COLS - 1f)
            val baseY = row / (MESH_ROWS - 1f)

            val offsetX = (random.nextFloat() - 0.5f) * 0.04f
            val offsetY = (random.nextFloat() - 0.5f) * 0.04f
            val zAmplitude = random.nextFloat() * 0.15f

            val centerDistX = (baseX - 0.5f) * 2f
            val centerDistY = (baseY - 0.5f) * 2f
            val baseDepth = sqrt(centerDistX * centerDistX + centerDistY * centerDistY) / sqrt(2f)

            nodes.add(
                MeshNode(
                    baseX = baseX,
                    baseY = baseY,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    baseDepth = baseDepth,
                    zAmplitude = zAmplitude,
                ),
            )
        }
    }

    return nodes
}

private data class MeshNode(
    val baseX: Float,
    val baseY: Float,
    val offsetX: Float,
    val offsetY: Float,
    val baseDepth: Float,
    val zAmplitude: Float,
)
