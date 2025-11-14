package com.example.quincyedgepaced.detection

import android.graphics.RectF
import com.example.quincyedgepaced.util.QLog
import kotlin.math.max
import kotlin.math.min
import java.util.concurrent.atomic.AtomicInteger

/** The tracked object you render / keep alive across frames. */
data class TrackedBox(
    val id: Int,
    var rect: RectF,
    var label: String,
    var score: Float,
    var age: Int = 0,      // matched updates count
    var missed: Int = 0,   // consecutive frames without a match
    var vx: Float = 0f,    // px/frame (overlay space)
    var vy: Float = 0f
)

/** Preferred input type for each frame’s raw detections. */
data class Detection(
    val rect: RectF,
    val label: String,
    val score: Float
)

/**
 * Tracker configuration (all the “optional” features are ON by default).
 */
data class TrackerConfig(
    // Matching / lifecycle
    val iouThreshold: Float = 0.35f,
    val maxMisses: Int = 8,
    val smooth: Float = 0.60f,                 // 0=no smoothing, 0.8=very smooth

    // Input gating
    val minScore: Float = 0.05f,               // show weak boxes while debugging
    val minAreaPx: Float = 12f * 12f,
    val applyNms: Boolean = true,
    val nmsIou: Float = 0.45f,

    // Prediction
    val enablePrediction: Boolean = true,
    val maxPredictPx: Float = 64f,             // clamp per-frame displacement

    // Optional: class-aware IoU thresholds (overrides iouThreshold per label)
    val perLabelIou: Map<String, Float> = emptyMap()
) {
    companion object {
        fun fast() = TrackerConfig(
            iouThreshold = 0.30f,
            smooth = 0.45f,
            minScore = 0.05f,
            minAreaPx = 12f * 12f,
            applyNms = true,
            nmsIou = 0.50f,
            enablePrediction = true,
            maxPredictPx = 80f
        )
        fun balanced() = TrackerConfig()
        fun stable() = TrackerConfig(
            iouThreshold = 0.40f,
            smooth = 0.72f,
            minScore = 0.10f,
            minAreaPx = 20f * 20f,
            applyNms = true,
            nmsIou = 0.45f,
            enablePrediction = true,
            maxPredictPx = 48f
        )
    }
}

/**
 * Lightweight IoU tracker with:
 *  - Class-aware IoU (optional)
 *  - Score/area gates + NMS
 *  - Constant-velocity prediction
 *  - EMA smoothing on position + velocity
 *
 * Returns copies so callers can’t mutate internal state.
 */
class BoxTracker(
    config: TrackerConfig = TrackerConfig()
) {
    // Current knobs (mutable so you can tweak at runtime)
    private var iouThreshold: Float = config.iouThreshold
    private var maxMisses: Int = config.maxMisses
    private var smooth: Float = config.smooth

    private var minScore: Float = config.minScore
    private var minAreaPx: Float = config.minAreaPx
    private var applyNms: Boolean = config.applyNms
    private var nmsIou: Float = config.nmsIou

    private var enablePrediction: Boolean = config.enablePrediction
    private var maxPredictPx: Float = config.maxPredictPx

    private val perLabelIou: MutableMap<String, Float> = config.perLabelIou.toMutableMap()

    private val nextId = AtomicInteger(1)
    private val tracks = mutableListOf<TrackedBox>()

    // ---- Runtime tuning API ----
    fun setSmoothing(f: Float) { smooth = f.coerceIn(0f, 0.95f) }
    fun setIouThreshold(f: Float) { iouThreshold = f.coerceIn(0.05f, 0.95f) }
    fun setPerLabelIou(label: String, thr: Float) { perLabelIou[label] = thr.coerceIn(0.05f, 0.95f) }
    fun setMinScore(f: Float) { minScore = f.coerceIn(0f, 1f) }
    fun setMinAreaPx(px2: Float) { minAreaPx = px2.coerceAtLeast(0f) }
    fun setNms(enabled: Boolean, iou: Float = 0.45f) { applyNms = enabled; nmsIou = iou }
    fun setPrediction(enabled: Boolean, maxStepPx: Float = 64f) { enablePrediction = enabled; maxPredictPx = maxStepPx }
    fun reset() { tracks.clear(); nextId.set(1) }

    // ---- Preferred API: feed raw detections ----
    fun updateFromDetections(dets: List<Detection>): List<TrackedBox> {
        val gated = dets
            .filter { it.score >= minScore && it.rect.area() >= minAreaPx }
            .sortedByDescending { it.score }
            .let { if (applyNms) nms(it, nmsIou) else it }

        val tmp = gated.map { TrackedBox(-1, RectF(it.rect), it.label, it.score) }
        return update(tmp)
    }

    // ---- Back-compat: feed as TrackedBox list (ids ignored for matching) ----
    fun update(dets: List<TrackedBox>): List<TrackedBox> {
        if (dets.isEmpty() && tracks.isEmpty()) return emptyList()

        // ===== Health counters (TOP) =========================================
        val _trkPrev = tracks.size
        val _trkIn   = dets.size
        var _trkMatched = 0
        var _trkIouSum  = 0f
        // =====================================================================

        // Predict track positions (helps recover brief dropouts)
        val predicted = if (enablePrediction) tracks.map { it.copy(rect = predict(it)) } else tracks

        val usedDet = BooleanArray(dets.size)

        // Greedy matching (class-aware IoU threshold if available)
        tracks.forEachIndexed { idx, t ->
            val tPred = predicted[idx]
            var best = -1
            var bestIoU = 0f
            val baseThr = perLabelIou[t.label] ?: iouThreshold

            for (i in dets.indices) {
                if (usedDet[i]) continue
                val raw = iou(tPred.rect, dets[i].rect)
                val adj = if (dets[i].label == t.label) raw else raw * 0.95f // small penalty if labels differ
                if (adj > bestIoU) { bestIoU = adj; best = i }
            }

            if (best >= 0 && bestIoU >= (perLabelIou[dets[best].label] ?: baseThr)) {
                usedDet[best] = true
                val d = dets[best]

                // Velocity update (EMA 0.5)
                val (cx0, cy0) = t.rect.center()
                val (cx1, cy1) = d.rect.center()
                t.vx = 0.5f * t.vx + 0.5f * (cx1 - cx0)
                t.vy = 0.5f * t.vy + 0.5f * (cy1 - cy0)

                // Position smoothing toward detection
                t.rect = lerpRect(t.rect, d.rect, 1f - smooth)

                t.missed = 0
                t.age += 1
                t.score = d.score
                t.label = d.label

                // ---- Health counters (on match) ------------------------------
                _trkMatched++
                _trkIouSum += bestIoU
                // --------------------------------------------------------------
            } else {
                t.missed += 1
                t.vx *= 0.85f
                t.vy *= 0.85f
            }
        }

        // Spawn new tracks for unmatched detections
        for (i in dets.indices) if (!usedDet[i]) {
            val d = dets[i]
            tracks += TrackedBox(
                id = nextId.getAndIncrement(),
                rect = RectF(d.rect),
                label = d.label,
                score = d.score
            )
        }

        // Drop stale
        val beforeDrop = tracks.size
        tracks.removeAll { it.missed > maxMisses }
        val dropped = beforeDrop - tracks.size

        // ===== Health summary (BOTTOM) =======================================
        val _trkOut = tracks.size
        val _trkNew = (_trkOut - _trkMatched).coerceAtLeast(0)
        val _trkAvgIou = if (_trkMatched > 0) _trkIouSum / _trkMatched else 0f

        QLog.d("QTRAK") {
            "tracker: in=${_trkIn} prev=${_trkPrev} matched=${_trkMatched} " +
                    "iou_avg=${"%.3f".format(_trkAvgIou)} new=${_trkNew} dropped=${dropped} out=${_trkOut}"
        }
        // =====================================================================

        return tracks.map { it.copy(rect = RectF(it.rect)) } // return safe copies
    }

    // ---- Debug helpers ----
    fun snapshot(): List<TrackedBox> = tracks.map { it.copy(rect = RectF(it.rect)) }
    fun debugString(): String = buildString {
        append("tracks=${tracks.size} [")
        tracks.forEachIndexed { i, t ->
            if (i > 0) append(", ")
            append("#${t.id}:${t.label}:${"%.2f".format(t.score)} m=${t.missed} a=${t.age}")
        }
        append("]")
    }

    // ---- Internals ----
    private fun iou(a: RectF, b: RectF): Float {
        val ix = max(0f, min(a.right, b.right) - max(a.left, b.left))
        val iy = max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
        val inter = ix * iy
        if (inter <= 0f) return 0f
        val union = a.area() + b.area() - inter
        return if (union > 0f) inter / union else 0f
    }

    private fun RectF.area(): Float = width() * height()
    private fun RectF.center(): Pair<Float, Float> = (left + right) * 0.5f to (top + bottom) * 0.5f

    private fun clamp(v: Float, lo: Float, hi: Float) = max(lo, min(hi, v))

    private fun predict(t: TrackedBox): RectF {
        val dx = clamp(t.vx, -maxPredictPx, maxPredictPx)
        val dy = clamp(t.vy, -maxPredictPx, maxPredictPx)
        return RectF(t.rect.left + dx, t.rect.top + dy, t.rect.right + dx, t.rect.bottom + dy)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun lerpRect(a: RectF, b: RectF, t: Float) =
        RectF(lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t))

    // Per-label greedy NMS
    private fun nms(dets: List<Detection>, iouThr: Float): List<Detection> {
        if (dets.size <= 1) return dets
        val out = mutableListOf<Detection>()
        dets.groupBy { it.label }.values.forEach { group ->
            val list = group.sortedByDescending { it.score }.toMutableList()
            while (list.isNotEmpty()) {
                val cur = list.removeAt(0)
                out += cur
                val it = list.iterator()
                while (it.hasNext()) {
                    val cand = it.next()
                    if (iou(cur.rect, cand.rect) >= iouThr) it.remove()
                }
            }
        }
        return out
    }
}
