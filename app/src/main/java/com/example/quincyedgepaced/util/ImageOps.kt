package com.example.quincyedgepaced.util

import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.math.roundToInt

/**
 * Decode a bitmap from a content Uri and rotate/flip according to EXIF.
 */
fun decodeRotated(context: Context, uri: Uri, inSampleSize: Int = 1): Bitmap {
    // 1) Read EXIF orientation (open a fresh stream just for EXIF)
    val orientation = context.contentResolver.openInputStream(uri).use(::readExifOrientation)

    // 2) Decode the actual bitmap (new stream)
    val opts = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize.coerceAtLeast(1) }
    val bmp = context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) }
        ?: throw IllegalArgumentException("Unable to decode bitmap: $uri")

    // 3) Apply EXIF transform
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        else -> { /* ORIENTATION_NORMAL */ }
    }
    return if (!matrix.isIdentity) Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true) else bmp
}

private fun readExifOrientation(stream: InputStream?): Int {
    if (stream == null) return ExifInterface.ORIENTATION_NORMAL
    return try {
        val exif = ExifInterface(stream)
        exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: Throwable) {
        ExifInterface.ORIENTATION_NORMAL
    }
}

/**
 * Perspective-warp a quadrilateral (four corners) into an upright rectangle.
 * @param src      Source bitmap.
 * @param corners  Array of exactly 4 points in the order: top-left, top-right, bottom-right, bottom-left.
 * @param outW     Output width in pixels.
 * @param outH     Output height in pixels.
 */
fun warpFromCorners(src: Bitmap, corners: Array<PointF>, outW: Int, outH: Int): Bitmap {
    require(corners.size == 4) { "warpFromCorners requires exactly 4 points" }

    val dst = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(dst)

    // Map the quad to full-rect using setPolyToPoly
    val srcPts = floatArrayOf(
        corners[0].x, corners[0].y,
        corners[1].x, corners[1].y,
        corners[2].x, corners[2].y,
        corners[3].x, corners[3].y
    )
    val dstPts = floatArrayOf(
        0f, 0f,
        outW.toFloat(), 0f,
        outW.toFloat(), outH.toFloat(),
        0f, outH.toFloat()
    )
    val m = Matrix()
    m.setPolyToPoly(srcPts, 0, dstPts, 0, 4)

    canvas.drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
    return dst
}

/**
 * Expand a Rect by a scale factor around its center and clamp to bounds.
 */
fun expandForLabel(rect: Rect, scale: Float, boundsW: Int, boundsH: Int): Rect {
    val cx = rect.exactCenterX()
    val cy = rect.exactCenterY()
    val halfW = rect.width() * 0.5f * scale
    val halfH = rect.height() * 0.5f * scale

    val l = (cx - halfW).roundToInt().coerceIn(0, boundsW)
    val t = (cy - halfH).roundToInt().coerceIn(0, boundsH)
    val r = (cx + halfW).roundToInt().coerceIn(0, boundsW)
    val b = (cy + halfH).roundToInt().coerceIn(0, boundsH)
    return Rect(l, t, r, b)
}

/**
 * Save a bitmap as JPEG into the app cache and return its file Uri.
 */
fun saveJpegToCache(context: Context, bitmap: Bitmap, quality: Int = 95, prefix: String = "crop_"): Uri {
    val dir = File(context.cacheDir, "export").apply { mkdirs() }
    val file = File(dir, prefix + System.currentTimeMillis() + ".jpg")
    FileOutputStream(file).use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(70, 100), out)
    }
    return Uri.fromFile(file)
}

/** Convenience overload: accept Int Points. */
fun warpFromCorners(src: Bitmap, corners: Array<Point>, outW: Int, outH: Int): Bitmap {
    val f = Array(4) { i -> PointF(corners[i].x.toFloat(), corners[i].y.toFloat()) }
    return warpFromCorners(src, f, outW, outH)
}
