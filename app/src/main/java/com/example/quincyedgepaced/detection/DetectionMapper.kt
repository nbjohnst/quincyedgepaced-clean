package com.example.quincyedgepaced.detection

import android.graphics.Rect
import android.graphics.RectF
import android.util.Size
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Maps model-space boxes → upright analysis space → on-screen overlay (PreviewView),
 * assuming the PreviewView uses a center-crop style (ScaleType.FILL_CENTER).
 *
 * Inputs may be either:
 *  - Normalized xyxy in model space ([0..1])
 *  - Normalized cx,cy,w,h in model space ([0..1])
 *
 * If modelTransform / analysisSize are not yet available (very early frames),
 * we fall back to a square-fit of the model buffer into the view so the UI
 * still shows something reasonable.
 */
class DetectionMapper(
    private val modelTransform: ModelTransform?,     // can be null on early frames
    private val analysisSize: Pair<Int, Int>?,       // (w,h) upright analysis image; can be null
    /** Exposed so processors/UI can read them */
    val viewWidth: Int,
    val viewHeight: Int,
    private val modelSide: Int = 640
) {

    // ---------------- MODEL → ANALYSIS ----------------

    /** MODEL px (xyxy) → ANALYSIS px (xyxy) using recorded letterbox transform. */
    private fun modelPxToAnalysisRect(r: RectF, tx: ModelTransform): RectF {
        val l  = (r.left   - tx.dx) / tx.scale
        val t  = (r.top    - tx.dy) / tx.scale
        val rr = (r.right  - tx.dx) / tx.scale
        val b  = (r.bottom - tx.dy) / tx.scale
        return RectF(
            l.coerceIn(0f, (tx.srcW - 1).toFloat()),
            t.coerceIn(0f, (tx.srcH - 1).toFloat()),
            rr.coerceIn(1f, tx.srcW.toFloat()),
            b.coerceIn(1f, tx.srcH.toFloat())
        )
    }

    /** MODEL normalized (xyxy [0..1]) → ANALYSIS px (xyxy). */
    private fun modelNormToAnalysisRect(norm: RectF, tx: ModelTransform): RectF {
        val px = RectF(
            norm.left * modelSide,
            norm.top * modelSide,
            norm.right * modelSide,
            norm.bottom * modelSide
        )
        return modelPxToAnalysisRect(px, tx)
    }

    /** MODEL normalized (cx,cy,w,h [0..1]) → ANALYSIS px (xyxy). */
    private fun modelNormCxCyWhToAnalysisRect(cxcywh: RectF, tx: ModelTransform): RectF {
        val cx = cxcywh.left * modelSide
        val cy = cxcywh.top * modelSide
        val w  = cxcywh.right * modelSide
        val h  = cxcywh.bottom * modelSide
        return modelPxToAnalysisRect(RectF(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f), tx)
    }

    /** MODEL normalized (cx,cy,w,h [0..1]) → integer Rect in model px. */
    fun cxcywhToModelPixelRect(cxcywh: RectF): Rect {
        val cx = cxcywh.left * modelSide
        val cy = cxcywh.top * modelSide
        val w  = cxcywh.right * modelSide
        val h  = cxcywh.bottom * modelSide
        val x1 = (cx - w / 2f).roundToInt()
        val y1 = (cy - h / 2f).roundToInt()
        val x2 = (cx + w / 2f).roundToInt()
        val y2 = (cy + h / 2f).roundToInt()
        return Rect(
            x1.coerceAtLeast(0),
            y1.coerceAtLeast(0),
            x2.coerceAtMost(modelSide),
            y2.coerceAtMost(modelSide)
        )
    }

    // ---------------- ANALYSIS → OVERLAY ----------------

    /** ANALYSIS px (xyxy) → overlay px (xyxy) using PreviewView center-crop mapping. */
    private fun analysisToOverlayRect(r: RectF, srcW: Int, srcH: Int): RectF {
        if (viewWidth <= 0 || viewHeight <= 0 || srcW <= 0 || srcH <= 0) return RectF()
        // FILL_CENTER / center-crop => scale by larger ratio, then center.
        val s  = max(viewWidth / srcW.toFloat(), viewHeight / srcH.toFloat())
        val dx = (viewWidth - srcW * s) / 2f
        val dy = (viewHeight - srcH * s) / 2f
        return RectF(
            r.left * s + dx, r.top * s + dy,
            r.right * s + dx, r.bottom * s + dy
        ).also { clampInPlace(it, viewWidth.toFloat(), viewHeight.toFloat()) }
    }

    /** Convenience: ANALYSIS px (xyxy) with stored analysisSize → overlay px. */
    fun analysisToOverlayRect(r: RectF): RectF {
        val a = analysisSize ?: return RectF()
        return analysisToOverlayRect(r, a.first, a.second)
    }

    // ---------------- PUBLIC: MODEL → OVERLAY ----------------

    /**
     * MODEL normalized xyxy ([0..1]) → overlay RectF.
     * Safe fallback to square-fit when transform/size not yet available.
     */
    fun modelNormXyxyToOverlayRect(norm: RectF): RectF {
        if (viewWidth <= 0 || viewHeight <= 0) return RectF()

        val tx = modelTransform
        val a  = analysisSize
        return if (tx != null && a != null) {
            analysisToOverlayRect(modelNormToAnalysisRect(norm, tx), a.first, a.second)
        } else {
            // Fallback fit: model square → overlay (centered)
            val s  = min(viewWidth, viewHeight) / modelSide.toFloat()
            val dx = (viewWidth - modelSide * s) / 2f
            val dy = (viewHeight - modelSide * s) / 2f
            RectF(
                norm.left * modelSide * s + dx,
                norm.top * modelSide * s + dy,
                norm.right * modelSide * s + dx,
                norm.bottom * modelSide * s + dy
            ).also { clampInPlace(it, viewWidth.toFloat(), viewHeight.toFloat()) }
        }
    }

    /**
     * MODEL normalized cx,cy,w,h ([0..1]) → overlay RectF.
     * Safe fallback to square-fit when transform/size not yet available.
     */
    fun modelNormCxCyWhToOverlayRect(cxcywh: RectF): RectF {
        if (viewWidth <= 0 || viewHeight <= 0) return RectF()

        val tx = modelTransform
        val a  = analysisSize
        return if (tx != null && a != null) {
            analysisToOverlayRect(modelNormCxCyWhToAnalysisRect(cxcywh, tx), a.first, a.second)
        } else {
            val rPx = RectF(
                cxcywh.left * modelSide - (cxcywh.right * modelSide) / 2f,
                cxcywh.top  * modelSide - (cxcywh.bottom * modelSide) / 2f,
                cxcywh.left * modelSide + (cxcywh.right * modelSide) / 2f,
                cxcywh.top  * modelSide + (cxcywh.bottom * modelSide) / 2f
            )
            val s  = min(viewWidth, viewHeight) / modelSide.toFloat()
            val dx = (viewWidth - modelSide * s) / 2f
            val dy = (viewHeight - modelSide * s) / 2f
            RectF(
                rPx.left * s + dx, rPx.top * s + dy,
                rPx.right * s + dx, rPx.bottom * s + dy
            ).also { clampInPlace(it, viewWidth.toFloat(), viewHeight.toFloat()) }
        }
    }

    /** Map a list of MODEL normalized xyxy boxes to overlay RectFs. */
    fun mapAllXyxy(norms: List<RectF>): List<RectF> = norms.map { modelNormXyxyToOverlayRect(it) }

    /** Map a list of MODEL normalized cx,cy,w,h boxes to overlay RectFs. */
    fun mapAllCxCyWh(norms: List<RectF>): List<RectF> = norms.map { modelNormCxCyWhToOverlayRect(it) }

    // ---------------- Back-compat shims expected by DetectionProcessor ----------------

    /**
     * Back-compat: MODEL **pixel** rect (xyxy) → overlay RectF.
     * Ignores rotation here (rects should already be in upright analysis space before mapping).
     */
    fun modelToOverlayRect(modelRectPx: RectF, modelSize: Size, imageRotation: Int = 0): RectF {
        if (viewWidth <= 0 || viewHeight <= 0) return RectF()

        val tx = modelTransform
        val a  = analysisSize
        // If we have a transform, use precise inverse letterbox; otherwise, fallback square-fit.
        return if (tx != null && a != null) {
            // If your modelSize != modelSide (e.g., 320), scale to modelSide first.
            val scaleToSide = modelSide / modelSize.width.toFloat()
            val scaled = RectF(
                modelRectPx.left   * scaleToSide,
                modelRectPx.top    * scaleToSide,
                modelRectPx.right  * scaleToSide,
                modelRectPx.bottom * scaleToSide
            )
            val inAnalysis = modelPxToAnalysisRect(scaled, tx)
            analysisToOverlayRect(inAnalysis, a.first, a.second)
        } else {
            val s  = min(viewWidth, viewHeight) / modelSide.toFloat()
            val dx = (viewWidth - modelSide * s) / 2f
            val dy = (viewHeight - modelSide * s) / 2f
            RectF(
                modelRectPx.left * s + dx, modelRectPx.top * s + dy,
                modelRectPx.right * s + dx, modelRectPx.bottom * s + dy
            ).also { clampInPlace(it, viewWidth.toFloat(), viewHeight.toFloat()) }
        }
    }

    /**
     * Back-compat helper: (cx,cy,w,h) → pixel RectF in the given image size.
     * Set [isNormalized]=true when values are in [0..1].
     */
    fun cxywhToPixelRect(
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        imgW: Int,
        imgH: Int,
        isNormalized: Boolean = false
    ): RectF {
        val (pxW, pxH) = if (isNormalized) w * imgW to h * imgH else w to h
        val (pxCx, pxCy) = if (isNormalized) cx * imgW to cy * imgH else cx to cy
        val left = pxCx - pxW / 2f
        val top  = pxCy - pxH / 2f
        return RectF(left, top, left + pxW, top + pxH)
    }

    // ---------------- Helpers ----------------

    private fun clampInPlace(r: RectF, w: Float, h: Float) {
        r.left   = r.left.coerceIn(0f, w)
        r.top    = r.top.coerceIn(0f, h)
        r.right  = r.right.coerceIn(0f, w)
        r.bottom = r.bottom.coerceIn(0f, h)
    }
}
