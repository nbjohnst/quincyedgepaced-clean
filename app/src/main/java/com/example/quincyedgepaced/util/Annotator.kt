package com.example.quincyedgepaced.util

import android.graphics.*
import com.example.quincyedgepaced.ui.OverlayView
import kotlin.math.max
import kotlin.math.min

object Annotator {

    /**
     * Draws detection boxes (already in the SAME bitmap coordinate space) onto a copy of [src].
     * - Null/invalid colors fall back to GREEN for "unit", else RED.
     * - Labels are clamped to the canvas width with ellipsis.
     * - Box + label backgrounds are kept inside the bitmap bounds.
     */
    fun drawBoxes(src: Bitmap, boxes: List<OverlayView.Item.Box>): Bitmap {
        // Always render onto an ARGB_8888 copy (safe for alpha + text shadows)
        val out = if (src.config == Bitmap.Config.ARGB_8888 && src.isMutable) {
            src.copy(src.config, /*isMutable=*/true)
        } else {
            src.copy(Bitmap.Config.ARGB_8888, /*isMutable=*/true)
        }
        val canvas = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()

        // Scale strokes/text in proportion to the image size
        val strokePx = max(out.width / 320f, 2f)
        val textPx   = max(out.width / 28f, 18f)
        val cornerR  = max(strokePx * 2, 8f)
        val pad      = max(strokePx * 1.5f, 6f)

        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokePx
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            alpha = 56  // ~22% for label background
        }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = textPx
            style = Paint.Style.FILL
            setShadowLayer(strokePx, 0f, 0f, Color.BLACK)
        }

        boxes.forEach { b ->
            // 1) Resolve color safely (avoid NPEs/throws)
            val baseColor = runCatching { b.color }.getOrNull()
                ?: if (b.label.equals("unit", ignoreCase = true)) Color.GREEN else Color.RED
            stroke.color = baseColor
            fill.color   = baseColor

            // 2) Clamp rect into bitmap bounds (no-op if already inside)
            val boxRect = RectF(b.rect).also { clampRectInPlace(it, w, h) }

            // Skip degenerate boxes
            if (boxRect.width() <= 1f || boxRect.height() <= 1f) return@forEach

            // 3) Draw the box
            canvas.drawRect(boxRect, stroke)

            // 4) Build the label safely
            val rawScore = b.score?.takeIf { it.isFinite() } ?: 0f
            val pct = ((rawScore * 100f).let { v -> min(100f, max(0f, v)) }).toInt()

            val rawLabel = "${b.label} $pct%"

            // Confine label width to bitmap; ellipsize if needed
            val maxLabelW = min(w - boxRect.left, w) - pad * 2f
            val label = measureEllipsize(text, rawLabel, max(0f, maxLabelW))

            // 5) Compute label background above the box; if it would go negative, drop it inside.
            val fm = text.fontMetrics
            val textHeight = fm.bottom - fm.top
            var bg = RectF(
                /* left   = */ boxRect.left,
                /* top    = */ boxRect.top - textHeight - pad * 2f,
                /* right  = */ boxRect.left + text.measureText(label) + pad * 2f,
                /* bottom = */ boxRect.top
            )
            if (bg.top < 0f) {
                // Place inside the box at the top edge
                bg.offsetTo(bg.left, boxRect.top)
                bg.bottom = min(boxRect.bottom, bg.top + textHeight + pad * 2f)
            }
            clampRectInPlace(bg, w, h)

            // 6) Draw label background + text
            canvas.drawRoundRect(bg, cornerR, cornerR, fill)
            val textX = bg.left + pad
            val textY = bg.bottom - pad - fm.bottom  // baseline from bottom padding
            canvas.drawText(label, textX, textY, text)
        }

        return out
    }

    // --- helpers ---

    private fun clampRectInPlace(r: RectF, w: Float, h: Float) {
        r.left   = r.left.coerceIn(0f, w)
        r.top    = r.top.coerceIn(0f, h)
        r.right  = r.right.coerceIn(0f, w)
        r.bottom = r.bottom.coerceIn(0f, h)
        // Ensure non-inverted rect after clamping
        if (r.right < r.left) r.right = r.left
        if (r.bottom < r.top) r.bottom = r.top
    }

    /**
     * Returns a string that fits within [maxWidth] for the given [paint],
     * appending "…" if truncation is necessary.
     */
    private fun measureEllipsize(paint: Paint, text: String, maxWidth: Float): String {
        if (maxWidth <= 0f) return "…"
        if (paint.measureText(text) <= maxWidth) return text
        // Binary search shortest prefix that fits with ellipsis
        var lo = 0
        var hi = text.length
        val ellipsis = "…"
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            val candidate = text.substring(0, mid) + ellipsis
            if (paint.measureText(candidate) <= maxWidth) {
                lo = mid + 1
            } else {
                hi = mid
            }
        }
        val cut = max(0, lo - 1)
        return if (cut <= 0) ellipsis else text.substring(0, cut) + ellipsis
    }
}
