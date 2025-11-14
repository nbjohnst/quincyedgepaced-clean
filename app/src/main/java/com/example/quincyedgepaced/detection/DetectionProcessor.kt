package com.example.quincyedgepaced.detection

import android.graphics.RectF
import com.example.quincyedgepaced.camera.ImageAnalyzer
import com.example.quincyedgepaced.ml.Detector
import com.example.quincyedgepaced.ui.OverlayView
import kotlin.math.max
import kotlin.math.min

/**
 * Quincy DetectionProcessor
 *
 * - Lowers the effective confidence threshold so you can SEE weak signals
 * - Applies simple class-agnostic NMS
 * - Exposes runtime tracker tuning (optional BoxTracker)
 *
 * Adjust MIN_CONF and NMS_IOU for your taste.
 */
class DetectionProcessor(
    private val detector: Detector,           // kept for compatibility (not used here)
    private val tracker: BoxTracker? = null   // OPTIONAL: pass to enable tuning methods
) {

    // ---- TUNABLES -----------------------------------------------------------

    /** Show everything at or above this confidence. Start LOW to see "noise heatmap". */
    private var MIN_CONF = 0.05f   // try 0.01f if you still see nothing

    /** Non-max suppression IoU threshold. Typical 0.4–0.7 */
    private var NMS_IOU = 0.50f

    // ------------------------------------------------------------------------

    data class Result(
        val gateOk: Boolean,
        val detections: List<OverlayView.Item.Box>,
        val topUnit: String? = null,
        val topTag: String? = null,
        val tagText: String? = null
    )

    fun process(frameOut: ImageAnalyzer.FrameOut): Result {
        // 1) raw boxes from analyzer (already in overlay pixel space)
        val raw: List<OverlayView.Item.Box> = frameOut.detections

        // 2) confidence filter (keep LOW) — score is nullable, so default to 0f
        val filtered = raw.filter { (it.score ?: 0f) >= MIN_CONF }

        // 3) NMS (class-agnostic)
        val kept = nms(filtered, NMS_IOU)

        // 4) simple "gate" — true if we kept anything
        val ok = kept.isNotEmpty()

        return Result(
            gateOk = ok,
            detections = kept,
            topUnit = null,
            topTag = null,
            tagText = null
        )
    }

    // ------------------------ RUNTIME TUNING --------------------------------

    /** Set filtering knobs (for quick experiments without rebuild). */
    fun setFiltering(minConf: Float? = null, nmsIou: Float? = null) {
        minConf?.let { MIN_CONF = it.coerceIn(0f, 1f) }
        nmsIou?.let { NMS_IOU = it.coerceIn(0.05f, 0.95f) }
    }

    /**
     * Debug helper: relax tracker gates so low-confidence boxes render & persist.
     * No-op if this processor wasn't constructed with a BoxTracker instance.
     */
    fun tuneTrackerForLowConfidence(
        minScore: Float = 0.05f,
        minAreaPx: Float = 12f * 12f,
        iou: Float = 0.30f,
        smoothing: Float? = 0.45f,          // less lag
        nmsEnabled: Boolean = true,
        nmsIou: Float = 0.50f,
        predictionMaxStepPx: Float = 80f
    ) {
        tracker?.let { t ->
            t.setMinScore(minScore)
            t.setMinAreaPx(minAreaPx)
            t.setIouThreshold(iou)
            smoothing?.let { t.setSmoothing(it) }
            t.setNms(nmsEnabled, nmsIou)
            t.setPrediction(true, predictionMaxStepPx)
        }
    }

    // ------------------------ helpers ---------------------------------------

    private fun nms(boxes: List<OverlayView.Item.Box>, iouThresh: Float): List<OverlayView.Item.Box> {
        if (boxes.isEmpty()) return emptyList()
        // score is nullable, so sort using 0f default
        val sorted = boxes.sortedByDescending { it.score ?: 0f }.toMutableList()
        val keep = ArrayList<OverlayView.Item.Box>(sorted.size)

        while (sorted.isNotEmpty()) {
            val best = sorted.removeAt(0)
            keep += best
            sorted.removeAll { iou(best.rect, it.rect) > iouThresh }
        }
        return keep
    }

    private fun iou(a: RectF, b: RectF): Float {
        val xA = max(a.left,  b.left)
        val yA = max(a.top,   b.top)
        val xB = min(a.right, b.right)
        val yB = min(a.bottom,b.bottom)
        val interW = max(0f, xB - xA)
        val interH = max(0f, yB - yA)
        val inter = interW * interH
        val areaA = max(0f, a.width()) * max(0f, a.height())
        val areaB = max(0f, b.width()) * max(0f, b.height())
        val union = areaA + areaB - inter
        return if (union <= 0f) 0f else inter / union
    }
}
