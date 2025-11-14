package com.example.quincyedgepaced.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import com.example.quincyedgepaced.util.QLog

/**
 * YoloDetector — RAW model runtime
 *
 * Output contract (RAW → Detector.Det):
 *   - Emits center-based boxes in MODEL PIXELS: (cx, cy, w, h) where 0..modelSide (e.g., 0..640).
 *   - Downstream standardization to normalized LTRB [0,1] happens in camera/MlDetectorAdapter.
 *
 * Supported export styles:
 *   A) DetectionPostProcess (4 outputs): boxes/classes/scores/num
 *   B) Fused NMS single output: [1, N, 6] → (x1,y1,x2,y2,score,cls)
 *   C) Raw head grid: [1, A, 4+C] or [1, 4+C, A] (auto layout; optional activations)
 */
class YoloDetector(
    context: Context,
    private val modelAsset: String = "yolo_quincy_fp16.tflite",
    private val labelsAsset: String = "yolo_labels.txt",
    private var confThresh: Float = 0.01f,
    private var iouThresh: Float = 0.50f,
    numThreads: Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(4)
) : Detector {

    enum class DecoderMode { AUTO, ROW_MAJOR_8400x5, CHANNEL_FIRST_5x8400 }
    enum class ScaleMode   { AUTO, PIXELS_0_640, NORMALIZED_0_1 }

    @Volatile private var decoderMode: DecoderMode = DecoderMode.AUTO
    @Volatile private var scaleMode:   ScaleMode   = ScaleMode.AUTO
    @Volatile private var applyActivations: Boolean = false
    @Volatile private var nmsEnabled: Boolean = true

    fun setDebugModes(
        decoder: DecoderMode? = null,
        scale:   ScaleMode?   = null,
        activations: Boolean? = null,
        nms: Boolean? = null
    ) {
        decoder?.let { decoderMode = it }
        scale?.let   { scaleMode   = it }
        activations?.let { applyActivations = it }
        nms?.let { nmsEnabled = it }
        QLog.d(QLog.YOLO) { "setDebugModes decoder=$decoderMode scale=$scaleMode act=$applyActivations nms=$nmsEnabled" }
    }

    private val interpreter: Interpreter
    private val floatInput: Boolean

    private val labels: List<String> = runCatching {
        context.assets.open(labelsAsset).bufferedReader().readLines().filter { it.isNotBlank() }
    }.getOrElse { listOf("unit", "load_tag") }

    init {
        val opts = Interpreter.Options().apply { setNumThreads(numThreads) }
        interpreter = Interpreter(loadModelFromAssets(context, modelAsset), opts)

        // Probe tensors (info only)
        runCatching {
            val inT = interpreter.getInputTensor(0)
            QLog.i(QLog.YOLO) {
                "input shape=${inT.shape().contentToString()} type=${inT.dataType()} " +
                        "quant=${inT.quantizationParams().scale},${inT.quantizationParams().zeroPoint}"
            }
            repeat(interpreter.outputTensorCount) { i ->
                val t = interpreter.getOutputTensor(i)
                QLog.i(QLog.YOLO) { "output#$i shape=${t.shape().contentToString()} type=${t.dataType()}" }
            }
        }.onFailure { t -> QLog.e(QLog.YOLO, t) { "tensor probe failed" } }

        floatInput = runCatching { interpreter.getInputTensor(0).dataType() == DataType.FLOAT32 }
            .getOrDefault(true)
    }

    override fun labelOf(cls: Int): String = labels.getOrNull(cls) ?: "cls$cls"

    override fun setThresholds(conf: Float, iou: Float) {
        confThresh = conf.coerceIn(0f, 1f)
        iouThresh  = iou.coerceIn(0.05f, 0.95f)
        QLog.d(QLog.YOLO) { "thresholds conf=$confThresh iou=$iouThresh" }
    }

    override fun detect(bitmap: Bitmap): Detector.Result {
        val inShape = interpreter.getInputTensor(0).shape() // [1, H, W, C]
        val modelH  = inShape[1]
        val modelW  = inShape[2]

        val inputBitmap =
            if (bitmap.width == modelW && bitmap.height == modelH) bitmap
            else Bitmap.createScaledBitmap(bitmap, modelW, modelH, true)

        val inputBuf = if (floatInput) toNHWCFloat(inputBitmap) else toNHWCUint8(inputBitmap)
        logInputRangeOnce(inputBuf, floatInput)

        // --- run + time ---
        val t0 = System.nanoTime()
        val dets = decodeDynamic(inputBuf, modelW, modelH)
        val ms = ((System.nanoTime() - t0) / 1e6).toLong()

        QLog.i(QLog.YOLO) { "inference ${ms} ms  kept=${dets.size}" }
        if (dets.isNotEmpty()) {
            val d0 = dets.first()
            QLog.d(QLog.DECODE) {
                "first cxcywh=[${fmt1(d0.boxCxCyWh.left)},${fmt1(d0.boxCxCyWh.top)}," +
                        "${fmt1(d0.boxCxCyWh.right)},${fmt1(d0.boxCxCyWh.bottom)}] " +
                        "score=${fmt2(d0.score)} cls=${d0.cls}"
            }
        } else {
            QLog.d(QLog.DECODE) { "no detections (conf=$confThresh iou=$iouThresh)" }
        }
        return Detector.Result(dets, ms)
    }

    // ------------------------------------------------------------------------
    // Inference + decode — returns RAW Detector.Det with (cx,cy,w,h) in pixels
    // ------------------------------------------------------------------------
    private fun decodeDynamic(input: ByteBuffer, modelW: Int, modelH: Int): List<Detector.Det> {
        val outCount = interpreter.outputTensorCount

        // A) DetectionPostProcess custom op (boxes/classes/scores/num)
        if (outCount == 4) {
            val n = interpreter.getOutputTensor(0).shape()[1]
            val boxes   = Array(1) { Array(n) { FloatArray(4) } } // [1,N,4] ymin,xmin,ymax,xmax
            val classes = Array(1) { FloatArray(n) }              // [1,N]
            val scores  = Array(1) { FloatArray(n) }              // [1,N]
            val num     = FloatArray(1)                           // [1]

            val outputs = hashMapOf<Int, Any>(
                0 to boxes, 1 to classes, 2 to scores, 3 to num
            )
            interpreter.runForMultipleInputsOutputs(arrayOf(input), outputs)

            val out = ArrayList<Detector.Det>(n)
            for (i in 0 until n) {
                val score = scores[0][i]
                if (score < confThresh) continue
                val cls = classes[0][i].toInt().coerceAtLeast(0)

                var y1 = boxes[0][i][0]
                var x1 = boxes[0][i][1]
                var y2 = boxes[0][i][2]
                var x2 = boxes[0][i][3]

                // Most DPP exports are normalized; auto-scale to model pixels if so.
                if (looksNormalized(x1, y1, x2, y2)) {
                    x1 *= modelW; x2 *= modelW
                    y1 *= modelH; y2 *= modelH
                }

                val w  = max(0f, x2 - x1)
                val h  = max(0f, y2 - y1)
                val cx = x1 + w / 2f
                val cy = y1 + h / 2f
                out += Detector.Det(cls = cls, score = score, boxCxCyWh = RectF(cx, cy, w, h))
            }
            return out
        }

        // B) Fused NMS single output [1, N, 6]
        if (outCount == 1) {
            val shape = interpreter.getOutputTensor(0).shape()
            if (shape.size == 3 && shape[2] >= 6) {
                val n = shape[1]
                val out = Array(1) { Array(n) { FloatArray(shape[2]) } }
                interpreter.run(input, out)

                val dets = ArrayList<Detector.Det>(n)
                for (i in 0 until n) {
                    var x1 = out[0][i][0]
                    var y1 = out[0][i][1]
                    var x2 = out[0][i][2]
                    var y2 = out[0][i][3]
                    val score = out[0][i][4]
                    val cls = out[0][i][5].toInt().coerceAtLeast(0)
                    if (score < confThresh) continue

                    if (looksNormalized(x1, y1, x2, y2)) {
                        x1 *= modelW; x2 *= modelW
                        y1 *= modelH; y2 *= modelH
                    }

                    val w = max(0f, x2 - x1)
                    val h = max(0f, y2 - y1)
                    val cx = x1 + w / 2f
                    val cy = y1 + h / 2f
                    dets += Detector.Det(cls = cls, score = score, boxCxCyWh = RectF(cx, cy, w, h))
                }
                return dets
            }
        }

        // C) Raw head grid (auto layout)
        val s0 = interpreter.getOutputTensor(0).shape() // e.g., [1, 8400, 84] or [1, 5, 8400]
        val raw = Array(s0[0]) { Array(s0[1]) { FloatArray(s0.getOrElse(2) { 1 }) } }
        interpreter.run(input, raw)

        val channelsFirst = when (decoderMode) {
            DecoderMode.CHANNEL_FIRST_5x8400 -> true
            DecoderMode.ROW_MAJOR_8400x5     -> false
            DecoderMode.AUTO                 -> (raw[0].size in setOf(4, 5, 6, 84))
        }

        val anchors = if (channelsFirst) raw[0][0].size else raw[0].size
        val cols    = if (channelsFirst) raw[0].size        else raw[0][0].size
        val classCount = max(1, cols - 4)

        if (!loggedOutputProbe) {
            val sample = buildString {
                append("raw probe (first 10): ")
                repeat(minOf(10, anchors)) { a ->
                    val sx = if (channelsFirst) raw[0][0][a] else raw[0][a][0]
                    val sy = if (channelsFirst) raw[0][1][a] else raw[0][a][1]
                    val sw = if (channelsFirst) raw[0][2][a] else raw[0][a][2]
                    val sh = if (channelsFirst) raw[0][3][a] else raw[0][a][3]
                    append("#$a (%.3f,%.3f,%.3f,%.3f); ".format(sx, sy, sw, sh))
                }
            }
            QLog.d(QLog.YOLO) { sample }
            loggedOutputProbe = true
        }

        val candidates = ArrayList<FloatArray>(anchors) // [x1,y1,x2,y2,score,cls]

        for (a in 0 until anchors) {
            var bx = if (channelsFirst) raw[0][0][a] else raw[0][a][0]
            var by = if (channelsFirst) raw[0][1][a] else raw[0][a][1]
            var bw = if (channelsFirst) raw[0][2][a] else raw[0][a][2]
            var bh = if (channelsFirst) raw[0][3][a] else raw[0][a][3]

            // Decide whether head is normalized or pixel-space
            val autoIsNormalized = looksNormalized(bx, by, bw, bh)
            val useNormalized = when (scaleMode) {
                ScaleMode.NORMALIZED_0_1 -> true
                ScaleMode.PIXELS_0_640   -> false
                ScaleMode.AUTO           -> autoIsNormalized
            }

            // Apply activations if requested (export dependent)
            if (applyActivations) {
                bx = sigmoid(bx)
                by = sigmoid(by)
                bw = exp(bw)
                bh = exp(bh)
            } else {
                // Many heads already apply exp to w/h; ensure non-negative
                if (bw <= 0f) bw = exp(bw)
                if (bh <= 0f) bh = exp(bh)
            }

            val cxPix = if (useNormalized) bx * modelW else bx
            val cyPix = if (useNormalized) by * modelH else by
            val wPix  = if (useNormalized) bw * modelW else bw
            val hPix  = if (useNormalized) bh * modelH else bh

            // Best class
            var bestIdx = 0
            var bestProb = 0f
            var j = 0
            while (j < classCount) {
                val logit = if (channelsFirst) raw[0][4 + j][a] else raw[0][a][4 + j]
                val p = sigmoid(logit)
                if (p > bestProb) { bestProb = p; bestIdx = j }
                j++
            }
            if (bestProb < confThresh) continue

            val x1 = cxPix - wPix / 2f
            val y1 = cyPix - hPix / 2f
            val x2 = cxPix + wPix / 2f
            val y2 = cyPix + hPix / 2f
            candidates += floatArrayOf(x1, y1, x2, y2, bestProb, bestIdx.toFloat())
        }

        val keep = if (nmsEnabled) nms(candidates, iouThresh) else candidates.indices.toList()
        QLog.d(QLog.DECODE) { "raw=${candidates.size} kept=${keep.size}" }

        val outs = ArrayList<Detector.Det>(keep.size)
        for (idx in keep) {
            val a = candidates[idx]
            val x1 = a[0]; val y1 = a[1]; val x2 = a[2]; val y2 = a[3]
            val score = a[4]; val cls = a[5].toInt()
            val w = max(0f, x2 - x1)
            val h = max(0f, y2 - y1)
            val cx = x1 + w / 2f
            val cy = y1 + h / 2f
            outs += Detector.Det(cls = cls, score = score, boxCxCyWh = RectF(cx, cy, w, h))
        }
        return outs
    }

    // ---------------------------- tensor packing -----------------------------
    private fun toNHWCFloat(bmp: Bitmap): ByteBuffer {
        val w = bmp.width
        val h = bmp.height
        val buf = ByteBuffer.allocateDirect(4 * w * h * 3).order(ByteOrder.nativeOrder())
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        var i = 0
        while (i < pixels.size) {
            val v = pixels[i]
            buf.putFloat(((v shr 16) and 0xFF) / 255f)
            buf.putFloat(((v shr 8) and 0xFF) / 255f)
            buf.putFloat((v and 0xFF) / 255f)
            i++
        }
        buf.rewind()
        return buf
    }

    private fun toNHWCUint8(bmp: Bitmap): ByteBuffer {
        val w = bmp.width
        val h = bmp.height
        val buf = ByteBuffer.allocateDirect(w * h * 3).order(ByteOrder.nativeOrder())
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        var i = 0
        while (i < pixels.size) {
            val v = pixels[i]
            buf.put(((v shr 16) and 0xFF).toByte())
            buf.put(((v shr 8) and 0xFF).toByte())
            buf.put((v and 0xFF).toByte())
            i++
        }
        buf.rewind()
        return buf
    }

    @Volatile private var loggedRange = false
    @Volatile private var loggedOutputProbe = false
    private fun logInputRangeOnce(buf: ByteBuffer, isFloat: Boolean) {
        if (loggedRange) return
        loggedRange = true
        val d = buf.duplicate().order(ByteOrder.nativeOrder())
        if (isFloat) {
            var mn = Float.POSITIVE_INFINITY; var mx = Float.NEGATIVE_INFINITY
            while (d.hasRemaining()) { val v = d.float; if (v < mn) mn = v; if (v > mx) mx = v }
            QLog.d(QLog.YOLO) { "input float range [$mn, $mx] (expect ~[0.0,1.0])" }
        } else {
            var mn = 255; var mx = 0
            while (d.hasRemaining()) { val v = d.get().toInt() and 0xFF; if (v < mn) mn = v; if (v > mx) mx = v }
            QLog.d(QLog.YOLO) { "input uint8 range [$mn, $mx] (expect ~[0,255])" }
        }
    }

    // --------------------------------- NMS -----------------------------------
    /** boxes = [x1,y1,x2,y2,score,cls] */
    private fun nms(boxes: MutableList<FloatArray>, iouThresh: Float): List<Int> {
        if (boxes.isEmpty()) return emptyList()
        boxes.sortByDescending { it[4] }
        val keep = ArrayList<Int>(boxes.size)
        val suppressed = BooleanArray(boxes.size)
        for (i in boxes.indices) {
            if (suppressed[i]) continue
            keep += i
            val a = boxes[i]
            for (j in (i + 1) until boxes.size) {
                if (suppressed[j]) continue
                val b = boxes[j]
                if (iouRect(a, b) > iouThresh) suppressed[j] = true
            }
        }
        return keep
    }

    private fun iouRect(a: FloatArray, b: FloatArray): Float {
        val x1 = max(a[0], b[0])
        val y1 = max(a[1], b[1])
        val x2 = min(a[2], b[2])
        val y2 = min(a[3], b[3])
        val iw = max(0f, x2 - x1)
        val ih = max(0f, y2 - y1)
        val inter = iw * ih
        val areaA = max(0f, a[2] - a[0]) * max(0f, a[3] - a[1])
        val areaB = max(0f, b[2] - b[0]) * max(0f, b[3] - b[1])
        val union = areaA + areaB - inter + 1e-6f
        return (inter / union)
    }

    // ------------------------------- assets ----------------------------------
    private fun loadModelFromAssets(ctx: Context, assetName: String): ByteBuffer {
        val afd = ctx.assets.openFd(assetName)
        val inputStream = FileInputStream(afd.fileDescriptor)
        val channel: FileChannel = inputStream.channel
        return channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
    }

    private fun sigmoid(x: Float): Float = 1f / (1f + exp(-x))

    // Heuristic: numbers in ~[-1.5, 1.5] likely normalized; pixels are >> 1.0
    private fun looksNormalized(vararg v: Float): Boolean {
        var mx = 0f
        for (x in v) {
            val ax = if (x.isFinite()) kotlin.math.abs(x) else Float.POSITIVE_INFINITY
            if (ax > mx) mx = ax
        }
        return mx <= 1.5f
    }

    private fun fmt1(v: Float) = "%.1f".format(v)
    private fun fmt2(v: Float) = "%.2f".format(v)
}
