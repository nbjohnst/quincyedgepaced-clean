package com.example.quincyedgepaced.util

import android.content.ContentResolver
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min

object BitmapUtils {

    /**
     * Decode a bitmap from [uri], rotate using EXIF, and downscale so the longest side ≤ [maxDim].
     */
    fun decodeRotated(context: Context, uri: Uri, maxDim: Int = 4000): Bitmap {
        val resolver = context.contentResolver

        // 1) Decode
        val original = decodeScaled(resolver, uri, maxDim)

        // 2) Determine EXIF rotation (best-effort)
        val rotation = resolver.openInputStream(uri)?.use { stream ->
            exifRotation(stream)
        } ?: 0

        // 3) Rotate if necessary
        return if (rotation != 0) {
            val m = Matrix().apply { postRotate(rotation.toFloat()) }
            Bitmap.createBitmap(original, 0, 0, original.width, original.height, m, true)
        } else {
            original
        }
    }

    /**
     * Crop safely (clamps [rect] to the bitmap bounds).
     */
    fun cropSafe(src: Bitmap, rect: Rect): Bitmap {
        val left = rect.left.coerceIn(0, src.width)
        val top = rect.top.coerceIn(0, src.height)
        val right = rect.right.coerceIn(left, src.width)
        val bottom = rect.bottom.coerceIn(top, src.height)
        val w = (right - left).coerceAtLeast(1)
        val h = (bottom - top).coerceAtLeast(1)
        return Bitmap.createBitmap(src, left, top, w, h)
    }

    /**
     * Save a JPEG into app cache for debugging/dataset snapshots.
     * Returns the file Uri (file://) to the saved image.
     */
    fun saveJpegToCache(context: Context, bitmap: Bitmap, fileName: String, quality: Int = 95): Uri {
        val file = File(context.cacheDir, fileName)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), out)
        }
        return Uri.fromFile(file)
    }

    // ---- Internals ----

    private fun decodeScaled(resolver: ContentResolver, uri: Uri, maxDim: Int): Bitmap {
        return if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder (API 28+)
            val source = android.graphics.ImageDecoder.createSource(resolver, uri)
            android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val (w, h) = info.size.let { it.width to it.height }
                val scale = computeSampleScale(w, h, maxDim)
                if (scale < 1f) decoder.setTargetSize((w * scale).toInt(), (h * scale).toInt())
                decoder.isMutableRequired = false
            }
        } else {
            // Legacy decode with inSampleSize
            resolver.openInputStream(uri).use { probe ->
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(probe, null, opts)
                val sample = computeSampleSize(opts.outWidth, opts.outHeight, maxDim)
                val opts2 = BitmapFactory.Options().apply { inSampleSize = sample }
                resolver.openInputStream(uri).use { real ->
                    BitmapFactory.decodeStream(real, null, opts2)!!
                }
            }
        }
    }

    private fun computeSampleScale(w: Int, h: Int, maxDim: Int): Float {
        val longest = max(w, h).coerceAtLeast(1)
        return min(1f, maxDim.toFloat() / longest.toFloat())
    }

    private fun computeSampleSize(w: Int, h: Int, maxDim: Int): Int {
        var sample = 1
        var cw = w
        var ch = h
        while (max(cw, ch) > maxDim) {
            sample *= 2
            cw /= 2
            ch /= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun exifRotation(stream: InputStream): Int {
        return try {
            val exif = ExifInterface(stream)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Throwable) {
            0
        }
    }
}
