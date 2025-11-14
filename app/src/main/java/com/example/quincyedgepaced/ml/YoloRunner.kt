package com.example.quincyedgepaced.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.Log

/**
 * Utilities to run QuincyYolo on images from file paths or content URIs.
 * Requires:
 *  - assets/yolo_quincy_fp16.tflite
 *  - assets/yolo_labels.txt
 *  - QuincyYolo.kt in the same package
 */
object YoloRunner {

    /**
     * Run YOLO on an image at a filesystem path, e.g. "/sdcard/Download/photo.jpg".
     * Returns the list of detections.
     */
    fun runOnFilePath(
        context: Context,
        filePath: String,
        conf: Float = 0.25f
    ): List<YoloDet> {
        val bmp = BitmapFactory.decodeFile(filePath)
            ?: error("Failed to decode image from path: $filePath")

        val dets = QuincyYolo(context).detect(bmp, confThresh = conf)
        logDetections(dets)
        return dets
    }

    /**
     * Run YOLO on an image from a content Uri (e.g., Storage Access Framework picker).
     * Returns the list of detections.
     */
    fun runOnUri(
        context: Context,
        uri: Uri,
        conf: Float = 0.25f
    ): List<YoloDet> {
        val bmp: Bitmap = if (android.os.Build.VERSION.SDK_INT >= 28) {
            val src = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(src)
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
        }

        val dets = QuincyYolo(context).detect(bmp, confThresh = conf)
        logDetections(dets)
        return dets
    }

    /**
     * Draw boxes + labels on a copy of the source bitmap.
     * Use after calling runOnFilePath/runOnUri if you want a visual.
     */
    fun drawDetections(src: Bitmap, dets: List<YoloDet>): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = android.graphics.Canvas(out)

        val boxPaint = android.graphics.Paint().apply {
            style = android.graphics.Paint.Style.STROKE
            color = 0xFFFFA000.toInt()
            strokeWidth = 3f
            isAntiAlias = true
        }
        val textPaint = android.graphics.Paint().apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 32f
            isAntiAlias = true
        }

        dets.forEach { d ->
            canvas.drawRect(d.rect, boxPaint)
            canvas.drawText(
                "${d.label} ${"%.2f".format(d.score)}",
                d.rect.left,
                (d.rect.top - 6f).coerceAtLeast(24f),
                textPaint
            )
        }
        return out
    }

    private fun logDetections(dets: List<YoloDet>) {
        dets.forEach { d ->
            Log.d("YOLO", "${d.label}  ${"%.2f".format(d.score)}  ${d.rect}")
        }
    }
}
