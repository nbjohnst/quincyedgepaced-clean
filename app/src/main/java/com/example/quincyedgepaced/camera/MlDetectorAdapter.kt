package com.example.quincyedgepaced.camera

import android.graphics.Bitmap
import com.example.quincyedgepaced.ml.Detector as MlDet // avoid name clash
import com.example.quincyedgepaced.util.QLog
import kotlin.math.max
import kotlin.math.min

/**
 * MlDetectorAdapter
 *
 * Standardizes RAW ml.Detector output → normalized LTRB in model space.
 *
 * INPUT (from ml.Detector impl):
 *   - d.boxCxCyWh is RectF(cx, cy, w, h)
 *   - Values may be in model PIXELS (0..modelSide) or already NORMALIZED (0..1)
 *
 * OUTPUT (to ImageAnalyzer.Detector):
 *   - List of normalized LTRB boxes in model space: x0,y0,x1,y1 ∈ [0,1]
 *   - No confidence filtering here; downstream handles thresholds/visualization.
 */
class MlDetectorAdapter(
    private val impl: MlDet
) : ImageAnalyzer.Detector {

    override fun detectOnModelBitmap(modelBitmap: Bitmap): List<ImageAnalyzer.Detector.NormDet> {
        val res = impl.detect(modelBitmap)
        if (res.dets.isEmpty()) return emptyList()

        // Use actual model side to avoid hard-coding 640 (input is square).
        val side = max(1, modelBitmap.width)
        val sideF = side.toFloat()

        fun toNorm01(v: Float): Float {
            // Auto-detect if looks like pixels (>1) vs normalized (<=1).
            // Handle NaN/Inf defensively by treating as 0.
            if (!v.isFinite()) return 0f
            return if (v > 1.001f) v / sideF else v
        }
        fun clamp01(v: Float) = min(1f, max(0f, v))

        val out = ArrayList<ImageAnalyzer.Detector.NormDet>(res.dets.size)
        for (d in res.dets) {
            // d.boxCxCyWh is (cx, cy, w, h)
            val cxN = toNorm01(d.boxCxCyWh.left)
            val cyN = toNorm01(d.boxCxCyWh.top)
            val wN  = toNorm01(d.boxCxCyWh.right)
            val hN  = toNorm01(d.boxCxCyWh.bottom)

            // Guard against negative/degenerate sizes
            val wP = if (wN.isFinite() && wN >= 0f) wN else 0f
            val hP = if (hN.isFinite() && hN >= 0f) hN else 0f

            // Convert center-size → LTRB, clamp to [0,1]
            val x0 = clamp01(cxN - wP / 2f)
            val y0 = clamp01(cyN - hP / 2f)
            val x1 = clamp01(cxN + wP / 2f)
            val y1 = clamp01(cyN + hP / 2f)

            out += ImageAnalyzer.Detector.NormDet(
                x0 = x0, y0 = y0, x1 = x1, y1 = y1,
                label = impl.labelOf(d.cls),
                score = d.score
            )
        }

        QLog.d(QLog.DECODE) { "MlDetectorAdapter: raw=${res.dets.size} → norm=${out.size}" }
        if (out.isNotEmpty()) {
            val p = out.first()
            QLog.d(QLog.MAP) {
                "norm LTRB first=[${"%.3f".format(p.x0)},${"%.3f".format(p.y0)}," +
                        "${"%.3f".format(p.x1)},${"%.3f".format(p.y1)}] score=${"%.3f".format(p.score)}"
            }
        }
        return out
    }

    /** Optional passthrough so callers can tweak thresholds at runtime. */
    fun setThresholds(conf: Float, iou: Float) = impl.setThresholds(conf, iou)
}
