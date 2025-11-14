package com.example.quincyedgepaced.analysis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import java.io.File
import java.io.FileOutputStream

/**
 * Saves a cropped region of the source image into app cache:
 *   /data/data/<pkg>/cache/captures/<displayName>__tag.jpg
 *
 * Use writeCropFromPolygon() if you have ML Kit corner points.
 */
object TagCropper {

    /** Crop by RectF in source-image coordinates. Returns file:// Uri or null on failure. */
    fun writeCropToCache(
        context: Context,
        source: Uri,
        crop: RectF,
        displayName: String,
        jpegQuality: Int = 95
    ): Uri? {
        val bmp = loadBitmap(context, source) ?: return null
        val rect = crop.toClampedRect(bmp.width, bmp.height)
        if (rect.width() <= 0 || rect.height() <= 0) return null

        val cropped = Bitmap.createBitmap(bmp, rect.left, rect.top, rect.width(), rect.height())
        val dir = File(context.cacheDir, "captures").apply { mkdirs() }
        val outFile = File(dir, "${displayName}__tag.jpg")

        runCatching {
            FileOutputStream(outFile).use { fos ->
                cropped.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(60, 100), fos)
            }
        }.onFailure { return null }

        return Uri.fromFile(outFile)
    }

    /** Crop from a polygon (e.g., ML Kit barcode cornerPoints). Uses the polygon’s bounding box. */
    fun writeCropFromPolygon(
        context: Context,
        source: Uri,
        polygon: Array<Point>?,
        displayName: String,
        jpegQuality: Int = 95
    ): Uri? {
        val crop = polygon?.toBoundsRectF() ?: return null
        return writeCropToCache(context, source, crop, displayName, jpegQuality)
    }

    // ---- helpers ----

    private fun loadBitmap(context: Context, uri: Uri): Bitmap? =
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src)
            } else {
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            }
        } catch (_: Exception) {
            null
        }

    private fun RectF.toClampedRect(w: Int, h: Int): Rect {
        val l = left.coerceIn(0f, w.toFloat()).toInt()
        val t = top.coerceIn(0f, h.toFloat()).toInt()
        val r = right.coerceIn(0f, w.toFloat()).toInt()
        val b = bottom.coerceIn(0f, h.toFloat()).toInt()
        return Rect(l, t, r, b)
    }

    private fun Array<Point>.toBoundsRectF(): RectF {
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var maxY = Int.MIN_VALUE
        for (p in this) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        return RectF(minX.toFloat(), minY.toFloat(), maxX.toFloat(), maxY.toFloat())
    }
}
