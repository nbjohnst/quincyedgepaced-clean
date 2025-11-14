package com.example.quincyedgepaced.util

import android.graphics.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

object TagDeskewer {

    /**
     * Backwards-compat alias so existing calls like `deskewByText(...)` compile.
     * Internally delegates to [deskewByOcrSweep].
     */
    @JvmStatic
    fun deskewByText(
        src: Bitmap,
        rangeDeg: Int = 8,
        stepDeg: Float = 1f,
        timeoutMs: Long = 900
    ): Bitmap? = deskewByOcrSweep(src, rangeDeg, stepDeg, timeoutMs)

    /**
     * Very lightweight deskew: try small rotations and pick the one with "best" OCR signal.
     * Score = number of recognized characters (fallback: line count).
     *
     * @param src       the cropped tag bitmap (keep it reasonably small, e.g. ~640px largest side)
     * @param rangeDeg  +/- degrees to search
     * @param stepDeg   step in degrees
     * @param timeoutMs per-OCR timeout
     * @return a NEW bitmap if a better rotation was found, else null
     */
    @JvmStatic
    fun deskewByOcrSweep(
        src: Bitmap,
        rangeDeg: Int = 8,
        stepDeg: Float = 1f,
        timeoutMs: Long = 900
    ): Bitmap? {
        // Pre-scale super-large inputs for speed
        val scaled = if (src.width > 900 || src.height > 900) {
            val s = 900f / maxOf(src.width, src.height).toFloat()
            Bitmap.createScaledBitmap(src, (src.width * s).toInt(), (src.height * s).toInt(), true)
        } else {
            src.copy(Bitmap.Config.ARGB_8888, true)
        }

        var bestBitmap: Bitmap? = null
        var bestScore = ocrScore(scaled, timeoutMs) // baseline at 0°
        var bestAngle = 0f

        // Sweep symmetric: 0, +1, -1, +2, -2, ...
        fun sequence(): List<Float> {
            val out = ArrayList<Float>()
            out.add(0f)
            var d = stepDeg
            while (abs(d) <= rangeDeg + 1e-3) {
                out.add(+d); out.add(-d)
                d += stepDeg
            }
            return out
        }

        for (angle in sequence()) {
            if (angle == 0f) continue
            val rotated = rotateBitmap(scaled, angle)
            val score = ocrScore(rotated, timeoutMs)
            if (score > bestScore) {
                bestScore = score
                bestAngle = angle
                bestBitmap?.recycle()
                bestBitmap = rotated
            } else {
                rotated.recycle()
            }
        }

        if (scaled !== src) scaled.recycle()

        // If we improved over baseline, return best; else null
        return if (bestAngle != 0f) bestBitmap else bestBitmap?.recycle().let { null }
    }

    private fun rotateBitmap(src: Bitmap, deg: Float): Bitmap {
        val m = Matrix().apply { postRotate(deg) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    /** Crude OCR score: prefer longer recognized text; fallback to line count if empty. */
    private fun ocrScore(bmp: Bitmap, timeoutMs: Long): Int {
        val image = InputImage.fromBitmap(bmp, 0)
        val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        var text: String? = null
        var lines = 0
        val latch = CountDownLatch(1)
        client.process(image)
            .addOnSuccessListener { t ->
                text = t.text
                lines = t.textBlocks.sumOf { it.lines.size }
                latch.countDown()
            }.addOnFailureListener { latch.countDown() }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)

        val cleaned = text?.trim()?.replace("\\s+".toRegex(), "") ?: ""
        val len = cleaned.length
        // We bias toward length, but give some credit to having multiple lines
        return if (len > 0) len + lines * 2 else lines
    }
}
