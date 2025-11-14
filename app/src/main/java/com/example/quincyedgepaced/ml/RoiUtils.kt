package com.example.quincyedgepaced.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import android.provider.MediaStore
import kotlin.math.max
import kotlin.math.min

object RoiUtils {

    /** Load a photo and downscale so the longer side is <= maxDim (keeps aspect). */
    fun loadDownscaledBitmap(ctx: Context, uri: Uri, maxDim: Int): Bitmap {
        val orig = MediaStore.Images.Media.getBitmap(ctx.contentResolver, uri)
        val w = orig.width
        val h = orig.height
        val scale = if (w >= h) maxDim.toFloat() / w else maxDim.toFloat() / h
        if (scale >= 1f) return orig
        val nw = (w * scale).toInt().coerceAtLeast(1)
        val nh = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(orig, nw, nh, true)
    }

    /**
     * Run YOLO on a center-square of the full photo and return the load_tag RectF
     * in **photo coordinates** (not model coords). Returns null if none.
     */
    fun detectLoadTagRectOnPhoto(
        photo: Bitmap,
        detector: Detector,
        modelSize: Int = 640,
        minScore: Float = 0.50f
    ): RectF? {
        val w = photo.width
        val h = photo.height
        val side = min(w, h)
        val x0 = (w - side) / 2
        val y0 = (h - side) / 2
        val square = Bitmap.createBitmap(photo, x0, y0, side, side)
        val input = Bitmap.createScaledBitmap(square, modelSize, modelSize, true)

        val res = detector.detect(input)
        val det = res.dets
            .filter { detector.labelOf(it.cls) == "load_tag" && it.score >= minScore }
            .maxByOrNull { it.score } ?: return null

        // (cx,cy,w,h) in model pixels -> photo coordinates
        val cx = det.boxCxCyWh.left
        val cy = det.boxCxCyWh.top
        val bw = det.boxCxCyWh.right
        val bh = det.boxCxCyWh.bottom
        val s = side / modelSize.toFloat()

        val left   = (cx - bw / 2f) * s + x0
        val top    = (cy - bh / 2f) * s + y0
        val right  = (cx + bw / 2f) * s + x0
        val bottom = (cy + bh / 2f) * s + y0
        return RectF(left, top, right, bottom)
    }

    /** Crop a padded rectangle from a bitmap (pads by fraction of rect size, clamps to image). */
    fun cropRect(src: Bitmap, rect: RectF, padFrac: Float = 0f): Bitmap {
        val w = src.width.toFloat()
        val h = src.height.toFloat()
        val padX = rect.width() * padFrac
        val padY = rect.height() * padFrac

        val l = max(0f, rect.left - padX)
        val t = max(0f, rect.top - padY)
        val r = min(w, rect.right + padX)
        val b = min(h, rect.bottom + padY)

        val x = l.toInt()
        val y = t.toInt()
        val cw = max(1, (r - l).toInt())
        val ch = max(1, (b - t).toInt())
        return Bitmap.createBitmap(src, x, y, cw, ch)
    }
}
