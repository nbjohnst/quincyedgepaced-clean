package com.example.quincyedgepaced.ml

import android.graphics.Bitmap
import android.graphics.RectF

/**
 * Quincy ML Detector — RAW MODEL CONTRACT
 *
 * Purpose:
 *   This interface represents the *raw* outputs coming directly from a model decoder.
 *   Most YOLO-style heads naturally emit center-based boxes, so we keep that here.
 *
 * Box format (RAW):
 *   - Det.boxCxCyWh = RectF(cx, cy, w, h)
 *   - Units may be either:
 *       • model pixels (0..modelSide, e.g., 0..640), OR
 *       • normalized (0..1)
 *     Implementations can choose; the adapter will normalize.
 *
 * Pipeline contract (DOWNSTREAM):
 *   - The rest of the app (live + still paths) expects **normalized LTRB [0..1]**.
 *   - That conversion happens in camera/MlDetectorAdapter.kt.
 *
 * Summary:
 *   • Keep this file as the raw, center-based model output.
 *   • Do NOT draw or map using this format directly.
 *   • Always go through MlDetectorAdapter → ImageAnalyzer.Detector.NormDet (LTRB [0..1]).
 */
interface Detector {

    /** One raw detection in model space (center-based). */
    data class Det(
        val cls: Int,
        val score: Float,
        /**
         * RAW box in center-based format: (cx, cy, w, h).
         * Units may be model pixels (0..modelSide) OR normalized (0..1).
         * Downstream adapter will normalize and convert to LTRB.
         */
        val boxCxCyWh: RectF
    )

    /** Batch result for a single bitmap. */
    data class Result(
        val dets: List<Det>,
        val inferenceMs: Long
    )

    /**
     * Run detection on a model-sized bitmap (already letterboxed by the pipeline).
     * Return raw center-based boxes; adapter will standardize them.
     */
    fun detect(bitmap: Bitmap): Result

    /** Optional label resolver. Default is "clsX". */
    fun labelOf(cls: Int): String = "cls$cls"

    /** Optional thresholds (not all impls will use these). */
    fun setThresholds(conf: Float, iou: Float) {}
}
