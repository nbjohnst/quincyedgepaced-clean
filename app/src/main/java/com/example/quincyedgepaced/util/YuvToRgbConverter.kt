package com.example.quincyedgepaced.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import androidx.annotation.WorkerThread
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer

/**
 * Fast YUV_420_888 -> ARGB converter with no NV21/JPEG round-trip.
 * Works directly from ImageProxy.planes using absolute indexing.
 *
 * Usage in analyzer:
 *   val bmp = ensureBitmap(imageProxy.width, imageProxy.height)
 *   yuvToRgb(imageProxy, bmp)
 *   // rotate bmp to upright if needed (handled elsewhere in ImageAnalyzer)
 */
class YuvToRgbConverter(@Suppress("unused") private val context: Context) {

    private var argbScratch: IntArray? = null

    /** Convert directly from ImageProxy (no experimental getImage() call). */
    @WorkerThread
    fun yuvToRgb(imageProxy: ImageProxy, out: Bitmap) {
        require(imageProxy.format == ImageFormat.YUV_420_888) {
            "Expected YUV_420_888, got ${imageProxy.format}"
        }
        val planes = imageProxy.planes
        convertToArgb(
            w = imageProxy.width,
            h = imageProxy.height,
            yBuffer = planes[0].buffer,
            yRowStride = planes[0].rowStride,
            yPixelStride = planes[0].pixelStride,
            uBuffer = planes[1].buffer,
            vBuffer = planes[2].buffer,
            uvRowStride = planes[1].rowStride,
            uvPixelStride = planes[1].pixelStride,
            out = out
        )
    }

    /** Overload for android.media.Image if needed. */
    @WorkerThread
    fun yuvToRgb(image: Image, out: Bitmap) {
        require(image.format == ImageFormat.YUV_420_888) {
            "Expected YUV_420_888, got ${image.format}"
        }
        val planes = image.planes
        convertToArgb(
            w = image.width,
            h = image.height,
            yBuffer = planes[0].buffer,
            yRowStride = planes[0].rowStride,
            yPixelStride = planes[0].pixelStride,
            uBuffer = planes[1].buffer,
            vBuffer = planes[2].buffer,
            uvRowStride = planes[1].rowStride,
            uvPixelStride = planes[1].pixelStride,
            out = out
        )
    }

    /** Convenience that allocates a Bitmap (avoid in hot path). */
    @WorkerThread
    fun toBitmap(imageProxy: ImageProxy): Bitmap {
        val bmp = Bitmap.createBitmap(imageProxy.width, imageProxy.height, Bitmap.Config.ARGB_8888)
        yuvToRgb(imageProxy, bmp)
        return bmp
    }

    // ---------------------------------------------------------------------------------------------

    private fun convertToArgb(
        w: Int,
        h: Int,
        yBuffer: ByteBuffer, yRowStride: Int, yPixelStride: Int,
        uBuffer: ByteBuffer, vBuffer: ByteBuffer,
        uvRowStride: Int, uvPixelStride: Int,
        out: Bitmap
    ) {
        // Duplicate buffers so absolute indexing starts from position 0 regardless of caller state.
        val y = yBuffer.duplicate()
        val u = uBuffer.duplicate()
        val v = vBuffer.duplicate()
        y.position(0); u.position(0); v.position(0)

        val needed = w * h
        if (argbScratch == null || argbScratch!!.size != needed) {
            argbScratch = IntArray(needed)
        }
        val argb = argbScratch!!

        var idx = 0
        var j = 0
        while (j < h) {
            val yBase = j * yRowStride
            val uvBase = (j shr 1) * uvRowStride
            var i = 0
            while (i < w) {
                val yVal = (y.get(yBase + i * yPixelStride).toInt() and 0xFF)

                // Chroma at half resolution: sample every 2 px in both axes
                val uvCol = (i shr 1) * uvPixelStride
                val uVal = (u.get(uvBase + uvCol).toInt() and 0xFF) - 128
                val vVal = (v.get(uvBase + uvCol).toInt() and 0xFF) - 128

                // BT.601 full-range conversion
                var r = (yVal + 1.402f * vVal).toInt()
                var g = (yVal - 0.344136f * uVal - 0.714136f * vVal).toInt()
                var b = (yVal + 1.772f * uVal).toInt()

                if (r < 0) r = 0 else if (r > 255) r = 255
                if (g < 0) g = 0 else if (g > 255) g = 255
                if (b < 0) b = 0 else if (b > 255) b = 255

                argb[idx++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                i++
            }
            j++
        }
        out.setPixels(argb, 0, w, 0, 0, w, h)
    }
}
