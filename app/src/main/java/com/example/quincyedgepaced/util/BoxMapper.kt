package com.example.quincyedgepaced.util

import android.graphics.RectF
import androidx.camera.core.ImageProxy
import androidx.camera.view.PreviewView
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Maps detection boxes into PreviewView pixel coords.
 *
 * Supports two inputs:
 *  A) Upright-normalized [0..1] boxes (what your ImageAnalyzer may already emit)
 *  B) Model-pixel boxes from a square model canvas (e.g., 640x640) after letterboxing
 *
 * Assumes PreviewView.ImplementationMode.COMPATIBLE and typically ScaleType.FILL_CENTER.
 * We inspect the scaleType at runtime:
 *  - FILL_CENTER -> scale = max(vw/iw, vh/ih)  (center-crop)
 *  - FIT_CENTER  -> scale = min(vw/iw, vh/ih)  (letterbox)
 *
 * No confidence/area filtering here — visibility-first for bring-up.
 */
class BoxMapper(private val previewView: PreviewView) {

    // ======== A) Normalized-upright → overlay (needs ImageProxy for source dims) =============

    data class NormBox(
        val x0: Float, val y0: Float,
        val x1: Float, val y1: Float,
        val label: String,
        val score: Float
    )

    /** Convert a list of upright-normalized boxes to on-screen RectF list. */
    fun toOverlayRects(boxes: List<NormBox>, image: ImageProxy): List<RectF> {
        val vw = previewView.width.toFloat()
        val vh = previewView.height.toFloat()
        if (vw <= 1f || vh <= 1f || boxes.isEmpty()) return emptyList()

        // Upright source dimensions (swap for 90/270)
        val rot = image.imageInfo.rotationDegrees
        val (iw, ih) = if (rot % 180 == 0) {
            image.width to image.height
        } else {
            image.height to image.width
        }

        // Match PreviewView scale behavior
        val sx = vw / iw
        val sy = vh / ih
        val isFitCenter = (previewView.scaleType == PreviewView.ScaleType.FIT_CENTER)
        val scale = if (isFitCenter) min(sx, sy) else max(sx, sy)
        val outW = iw * scale
        val outH = ih * scale
        val dx = (vw - outW) / 2f
        val dy = (vh - outH) / 2f

        // --- logging header
        QLog.d("QMAP") {
            "map:start src=${iw}x${ih} view=${vw.toInt()}x${vh.toInt()} " +
                    "scale=${fmt4(scale)} pad=(${fmt4(dx)},${fmt4(dy)}) " +
                    "mode=${if (isFitCenter) "FIT_CENTER" else "FILL_CENTER"} count=${boxes.size}"
        }

        val out = ArrayList<RectF>(boxes.size)
        for ((i, b) in boxes.withIndex()) {
            // normalized -> source pixels (upright)
            var x0 = b.x0.coerceIn(0f, 1f) * iw
            var y0 = b.y0.coerceIn(0f, 1f) * ih
            var x1 = b.x1.coerceIn(0f, 1f) * iw
            var y1 = b.y1.coerceIn(0f, 1f) * ih

            // enforce ordering
            if (x1 < x0) x0.also { x0 = x1; x1 = it }
            if (y1 < y0) y0.also { y0 = y1; y1 = it }

            // scale + translate into view pixels
            var vx0 = x0 * scale + dx
            var vy0 = y0 * scale + dy
            var vx1 = x1 * scale + dx
            var vy1 = y1 * scale + dy

            // Skip boxes completely outside the view
            if (vx1 < 0f || vy1 < 0f || vx0 > vw || vy0 > vh) {
                if (DevFlags.LOG_VERBOSE) {
                    QLog.d("QMAP") {
                        "map[$i]: OUT-OF-VIEW " +
                                "n=[${fmt4(b.x0)},${fmt4(b.y0)},${fmt4(b.x1)},${fmt4(b.y1)}] " +
                                "src=[${x0.toInt()},${y0.toInt()},${x1.toInt()},${y1.toInt()}] " +
                                "view=[${vx0.toInt()},${vy0.toInt()},${vx1.toInt()},${vy1.toInt()}]"
                    }
                }
                continue
            }

            // Clamp to view bounds
            vx0 = vx0.coerceIn(0f, vw)
            vy0 = vy0.coerceIn(0f, vh)
            vx1 = vx1.coerceIn(0f, vw)
            vy1 = vy1.coerceIn(0f, vh)

            // Ensure at least 1px visible so skinny boxes render
            if (vx1 - vx0 < 1f) vx1 = (vx0 + 1f).coerceAtMost(vw)
            if (vy1 - vy0 < 1f) vy1 = (vy0 + 1f).coerceAtMost(vh)

            if (DevFlags.LOG_VERBOSE) {
                QLog.d("QMAP") {
                    "map[$i]: n=[${fmt4(b.x0)},${fmt4(b.y0)},${fmt4(b.x1)},${fmt4(b.y1)}] " +
                            "src=[${x0.toInt()},${y0.toInt()},${x1.toInt()},${y1.toInt()}] " +
                            "view=[${vx0.toInt()},${vy0.toInt()},${vx1.toInt()},${vy1.toInt()}] " +
                            "wh=${(vx1 - vx0).toInt()}x${(vy1 - vy0).toInt()} lbl=${b.label} p=${fmt3(b.score)}"
                }
            }

            out += RectF(vx0, vy0, vx1, vy1)
        }
        return out
    }

    /** Convenience: map a single normalized box. */
    fun toOverlayRect(box: NormBox, image: ImageProxy): RectF? =
        toOverlayRects(listOf(box), image).firstOrNull()

    // ======== B) Model-pixel → overlay (square model canvas, e.g., 640×640) =================

    /**
     * Map an LTRB RectF expressed in *model pixel space* (0..modelSize) to overlay pixels.
     * Use this for YOLO outputs that you’ve confirmed are PIXELS_0_640 (or similar).
     *
     * We apply the same center-crop math the PreviewView does for a square source.
     */
    fun fromModelLTRB(modelRect: RectF, modelSize: Int = 640): RectF? {
        val vw = previewView.width.toFloat()
        val vh = previewView.height.toFloat()
        if (vw <= 1f || vh <= 1f) return null

        // FILL_CENTER center-crop from a square model canvas into the PreviewView
        val s = max(vw / modelSize, vh / modelSize)
        val scaledW = modelSize * s
        val scaledH = modelSize * s
        val dx = (vw - scaledW) / 2f
        val dy = (vh - scaledH) / 2f

        val out = RectF(
            modelRect.left   * s + dx,
            modelRect.top    * s + dy,
            modelRect.right  * s + dx,
            modelRect.bottom * s + dy
        )

        if (DevFlags.LOG_VERBOSE) {
            QLog.d("QMAP") {
                "model→view: modelSize=$modelSize view=${vw.toInt()}x${vh.toInt()} " +
                        "scale=${fmt4(s)} pad=(${fmt4(dx)},${fmt4(dy)}) " +
                        "in=[${fmt1(modelRect.left)},${fmt1(modelRect.top)},${fmt1(modelRect.right)},${fmt1(modelRect.bottom)}] " +
                        "out=[${out.left.toInt()},${out.top.toInt()},${out.right.toInt()},${out.bottom.toInt()}]"
            }
        }
        return out
    }

    /**
     * Map a CXCYWH (in model pixels) to overlay pixels. Returns an LTRB RectF in overlay space.
     */
    fun fromModelCxCyWh(
        cx: Float, cy: Float, w: Float, h: Float, modelSize: Int = 640
    ): RectF? {
        val l = (cx - w / 2f).coerceAtLeast(0f)
        val t = (cy - h / 2f).coerceAtLeast(0f)
        val r = (cx + w / 2f).coerceAtMost(modelSize.toFloat())
        val b = (cy + h / 2f).coerceAtMost(modelSize.toFloat())
        return fromModelLTRB(RectF(l, t, r, b), modelSize)
    }

    // ======== Helpers ========================================================================

    private fun fmt4(f: Float) = String.format(Locale.US, "%.4f", f)
    private fun fmt3(f: Float) = String.format(Locale.US, "%.3f", f)
    @Suppress("unused")
    private fun fmt1(f: Float) = String.format(Locale.US, "%.1f", f)

    @Suppress("unused")
    private fun guessSpace(r: RectF, pvW: Int, pvH: Int, model: Int = 640): String {
        // Tolerances
        val eps = 1e-3f
        val maxSide = maxOf(r.right, r.bottom)
        val minSide = minOf(r.left, r.top)

        // Normalized [0..1]?
        if (maxSide <= 1f + 2*eps && minSide >= -2*eps) return "NORMALIZED_0_1"

        // Model pixels (e.g., 0..640)?
        if (maxSide <= model + 2 && minSide >= -2) return "MODEL_PIXELS_0_${model}"

        // Already in preview pixels?
        if (maxSide <= maxOf(pvW, pvH) + 10 && minSide >= -10) return "PREVIEW_PIXELS"

        return "UNKNOWN"
    }
}
