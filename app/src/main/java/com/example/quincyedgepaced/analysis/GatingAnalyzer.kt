package com.example.quincyedgepaced.analysis

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.min

data class GateMetrics(
    val brightness: Float,    // 0..1
    val sharpness: Float,     // relative edge score
    val motion: Float,        // 0..1
    val unitPresent: Boolean,
    val stableFrames: Int,
    val status: GateStatus
)

enum class GateStatus { RED, AMBER, GREEN }

class GatingAnalyzer(
    private val minStableFrames: Int = 2,
    private val brightnessMin: Float = 0.30f,
    private val sharpnessMin: Float = 28f,
    private val motionMax: Float = 0.12f,
    private val unitDarkFracMin: Float = 0.12f,
    private val listener: (GateMetrics) -> Unit
) : ImageAnalysis.Analyzer {

    private val step = 8                          // downsample factor for speed
    private var prev: ByteArray? = null           // previous tiny luma grid
    private var stable = 0                        // consecutive pass frames
    private val busy = AtomicBoolean(false)

    override fun analyze(image: ImageProxy) {
        if (busy.getAndSet(true)) { image.close(); return }
        try {
            val y = image.planes[0].buffer
            val w = image.width
            val h = image.height
            val rowStride = image.planes[0].rowStride

            val gw = w / step
            val gh = h / step
            if (gw <= 0 || gh <= 0) { image.close(); busy.set(false); return }

            val cur = ByteArray(gw * gh)
            var idx = 0
            var sum = 0f
            var edgeSum = 0f
            var darkCount = 0

            for (gy in 0 until gh) {
                val yRow = gy * step
                for (gx in 0 until gw) {
                    val x = gx * step
                    val v = y.getU8(yRow, x, rowStride)
                    cur[idx] = v.toByte()
                    val f = (v and 0xFF) / 255f
                    sum += f

                    // edge proxy = diffs to left/up
                    if (gx > 0) edgeSum += abs((v and 0xFF) - cur[idx - 1].toU8()).toFloat()
                    if (gy > 0) edgeSum += abs((v and 0xFF) - cur[idx - gw].toU8()).toFloat()

                    // simple "unit present": darker pixels in central ROI
                    val inRoi = gx in (gw * 3 / 10)..(gw * 7 / 10) &&
                            gy in (gh * 3 / 10)..(gh * 8 / 10)
                    if (inRoi && f < 0.55f) darkCount++

                    idx++
                }
            }

            val samples = (gw * gh).coerceAtLeast(1)
            val brightness = (sum / samples).coerceIn(0f, 1f)
            val sharpness = (edgeSum / samples).coerceAtLeast(0f)

            // motion vs previous tiny grid
            var motion = 0f
            prev?.takeIf { it.size == cur.size }?.let { p ->
                var md = 0f
                for (i in cur.indices) md += abs((cur[i].toU8() - p[i].toU8())).toFloat() / 255f
                motion = (md / samples).coerceIn(0f, 1f)
            }
            prev = cur

            val roiPx = ((gw * 0.4f) * (gh * 0.5f)).toInt().coerceAtLeast(1)
            val unitPresent = (darkCount.toFloat() / roiPx) >= unitDarkFracMin

            val pass = brightness >= brightnessMin &&
                    sharpness >= sharpnessMin &&
                    motion <= motionMax &&
                    unitPresent

            stable = if (pass) min(stable + 1, 1000) else 0
            val status = when {
                stable >= minStableFrames -> GateStatus.GREEN
                pass -> GateStatus.AMBER
                else -> GateStatus.RED
            }

            listener.invoke(
                GateMetrics(brightness, sharpness, motion, unitPresent, stable, status)
            )
        } finally {
            image.close()
            busy.set(false)
        }
    }

    // ByteBuffer helpers
    private fun ByteBuffer.getU8(row: Int, col: Int, stride: Int): Int {
        val pos = row * stride + col
        return if (pos in 0 until limit()) (get(pos).toInt() and 0xFF) else 0
    }
    private fun Byte.toU8(): Int = toInt() and 0xFF
}
