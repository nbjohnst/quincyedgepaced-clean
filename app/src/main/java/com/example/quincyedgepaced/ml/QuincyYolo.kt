package com.example.quincyedgepaced.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.support.common.FileUtil
import kotlin.math.max
import kotlin.math.min

data class YoloDet(val rect: RectF, val score: Float, val clsId: Int, val label: String)

/**
 * Minimal YOLOv8 TFLite runner.
 * Assumes the model was exported with nms=true so the output is roughly [1, MAX, 6] = [cx,cy,w,h,score,cls].
 * Model file: assets/yolo_quincy_fp16.tflite
 * Labels file: assets/yolo_labels.txt  (one label per line)
 */
class QuincyYolo(private val context: Context) {

    private val modelPath = "yolo_quincy_fp16.tflite"   // in app/src/main/assets/
    private val labels: List<String> by lazy { FileUtil.loadLabels(context, "yolo_labels.txt") }
    private val inputSize = 640                          // must match your export size

    private val interpreter: Interpreter by lazy {
        val compat = CompatibilityList()
        val opts = Interpreter.Options().apply {
            if (compat.isDelegateSupportedOnThisDevice) addDelegate(GpuDelegate()) // comment out to force CPU
            setNumThreads(4)
        }
        Interpreter(FileUtil.loadMappedFile(context, modelPath), opts)
    }

    // Simple resize to 640x640 (no letterbox). Good to start; swap for letterbox later if needed.
    private fun preprocess(bmp: Bitmap): Triple<Array<Array<Array<FloatArray>>>, Int, Int> {
        val srcW = bmp.width
        val srcH = bmp.height
        val resized = Bitmap.createScaledBitmap(bmp, inputSize, inputSize, true)
        val input = Array(1) { Array(inputSize) { Array(inputSize) { FloatArray(3) } } }
        for (y in 0 until inputSize) for (x in 0 until inputSize) {
            val p = resized.getPixel(x, y)
            input[0][y][x][0] = ((p ushr 16) and 0xFF) / 255f
            input[0][y][x][1] = ((p ushr 8) and 0xFF) / 255f
            input[0][y][x][2] = (p and 0xFF) / 255f
        }
        return Triple(input, srcW, srcH)
    }

    /** Run detection. Assumes NMS baked in: output ~ [1, MAX, 6] */
    fun detect(bmp: Bitmap, confThresh: Float = 0.25f, maxDet: Int = 300): List<YoloDet> {
        val (input, srcW, srcH) = preprocess(bmp)
        val out = Array(1) { Array(maxDet) { FloatArray(6) } }
        interpreter.run(input, out)

        val sx = srcW / inputSize.toFloat()
        val sy = srcH / inputSize.toFloat()

        val results = mutableListOf<YoloDet>()
        for (i in out[0].indices) {
            val a = out[0][i]
            val score = a[4]
            if (score <= 0f || score < confThresh) continue
            val cls = a[5].toInt().coerceIn(0, labels.lastIndex)

            // xywh(center) -> xyxy, then scale back to original size
            val cx = a[0] * sx
            val cy = a[1] * sy
            val w  = a[2] * sx
            val h  = a[3] * sy
            val left   = max(0f, cx - w/2f)
            val top    = max(0f, cy - h/2f)
            val right  = min(srcW - 1f, cx + w/2f)
            val bottom = min(srcH - 1f, cy + h/2f)

            results += YoloDet(RectF(left, top, right, bottom), score, cls, labels[cls])
        }
        return results
    }
}
