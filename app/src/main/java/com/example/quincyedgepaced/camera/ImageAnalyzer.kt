package com.example.quincyedgepaced.camera

import android.content.Context
import android.graphics.*
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.PreviewView
import com.example.quincyedgepaced.detection.ModelTransform
import com.example.quincyedgepaced.detection.BoxTracker
import com.example.quincyedgepaced.detection.TrackerConfig
import com.example.quincyedgepaced.detection.Detection
import com.example.quincyedgepaced.ui.OverlayView
import com.example.quincyedgepaced.util.BoxMapper
import com.example.quincyedgepaced.util.YuvToRgbConverter

// --- logging + timing ---
import com.example.quincyedgepaced.util.FrameTrace
import com.example.quincyedgepaced.util.QLog
import com.example.quincyedgepaced.util.JsonDump
import com.example.quincyedgepaced.util.DevFlags
import java.util.concurrent.atomic.AtomicLong
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
// ------------------------

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ImageAnalyzer(
    context: Context,
    private val previewView: PreviewView,
    private val overlayView: OverlayView,
    private val detector: Detector,
    private val onFrameReady: ((FrameOut) -> Unit)? = null,
    private val drawOnOverlay: Boolean = true
) : ImageAnalysis.Analyzer {

    companion object { private const val TAG = "ImageAnalyzer" }

    /**
     * Detector contract: returns NORMALIZED [0..1] LTRB in **model square space**.
     */
    interface Detector {
        data class NormDet(
            val x0: Float, val y0: Float,
            val x1: Float, val y1: Float,
            val label: String, val score: Float
        )
        fun detectOnModelBitmap(modelBitmap: Bitmap): List<NormDet>
    }

    /** Process throttle (analysis). Logging/dumps throttle separately via DevFlags.LOG_EVERY_N. */
    var processEveryN: Int = 1
    private var frameCount = 0

    // unique frame id counter for logs
    private val frameSeq = AtomicLong(0)

    data class FrameOut(
        val modelBitmap: Bitmap,
        val modelTransform: ModelTransform,
        val analysisSize: Pair<Int, Int>,
        val frameHash: Long,
        val detections: List<OverlayView.Item.Box> = emptyList()
    )

    private val appCtx = context.applicationContext
    private val yuv = YuvToRgbConverter(appCtx)
    private val mapper by lazy { BoxMapper(previewView) }

    // tracker lives in PREVIEW/OVERLAY pixel space
    private val tracker = BoxTracker(TrackerConfig.fast()).apply {
        setMinScore(0.05f)         // show weak boxes while calibrating
        setPrediction(false)       // disable until mapping is proven
        setSmoothing(0.45f)
    }

    private var rgbSrc: Bitmap? = null
    private var rgbUpright: Bitmap? = null
    private var modelBuf: Bitmap? = null
    private var modelCanvas: Canvas? = null
    private val tmpRect = Rect()

    // state to detect geometry changes (reset tracker)
    private var lastPvW = -1
    private var lastPvH = -1
    private var lastUiRot = -1

    // quick bring-up adornments
    var showDebugAdornments: Boolean = true

    override fun analyze(image: ImageProxy) {
        try {
            if ((frameCount++ % processEveryN) != 0) { image.close(); return }

            val pvW = previewView.width
            val pvH = previewView.height
            val uiRot = image.imageInfo.rotationDegrees

            // per-frame trace
            val id = frameSeq.incrementAndGet()
            val trace = FrameTrace(
                id = id,
                source = FrameTrace.Source.LIVE,
                inW = image.width,
                inH = image.height,
                rotationDeg = uiRot
            )
            QLog.i(QLog.PIPE) { "start frame #$id rot=$uiRot in=(${image.width}x${image.height})" }

            // Reset tracker if geometry changed
            if (pvW != lastPvW || pvH != lastPvH || uiRot != lastUiRot) {
                tracker.reset()
                lastPvW = pvW; lastPvH = pvH; lastUiRot = uiRot
            }

            // 1) YUV -> upright ARGB (camera metadata rotation removed)
            val prepStart = SystemClock.elapsedRealtimeNanos()
            val upright = yuv420ToUpright(image)

            // 2) Letterbox to square model input (e.g., 640x640)
            val (modelBmp, tx) = fitToModelSquare(upright, side = 640)
            trace.letterbox(modelBmp.width, modelBmp.height, tx.scale, tx.dx.toInt(), tx.dy.toInt())
            trace.markPrep(SystemClock.elapsedRealtimeNanos() - prepStart)
            QLog.d(QLog.PREP) { "#$id letterbox scale=${"%.4f".format(tx.scale)} pad=(${tx.dx.toInt()},${tx.dy.toInt()}) model=${modelBmp.width}x${modelBmp.height}" }

            // 3) Inference in model space (normalized [0,1] coords)
            val inferStart = SystemClock.elapsedRealtimeNanos()
            val modelNorm: List<Detector.NormDet> = try {
                detector.detectOnModelBitmap(modelBmp)
            } catch (t: Throwable) {
                QLog.e(QLog.ERR, t) { "detector failed on #$id" }
                emptyList()
            }
            trace.markInfer(SystemClock.elapsedRealtimeNanos() - inferStart)
            trace.markDecode(ns = 0L, raw = modelNorm.size, kept = modelNorm.size)
            QLog.d(QLog.DECODE) { "#$id raw=${modelNorm.size} kept=${modelNorm.size}" }

            // 4) Map model-normalized -> upright-normalized (remove letterbox)
            val mapStart = SystemClock.elapsedRealtimeNanos()
            val modelSide = modelBmp.width.toFloat().coerceAtLeast(1f)
            val uprightNorm = modelNorm.mapNotNull { d ->
                val nx0 = modelToUprightNormX(d.x0, tx, modelSide)
                val ny0 = modelToUprightNormY(d.y0, tx, modelSide)
                val nx1 = modelToUprightNormX(d.x1, tx, modelSide)
                val ny1 = modelToUprightNormY(d.y1, tx, modelSide)
                if (nx1 <= 0f || ny1 <= 0f || nx0 >= 1f || ny0 >= 1f) null
                else NormBoxClamped(
                    x0 = nx0.coerceIn(0f, 1f),
                    y0 = ny0.coerceIn(0f, 1f),
                    x1 = nx1.coerceIn(0f, 1f),
                    y1 = ny1.coerceIn(0f, 1f),
                    label = d.label,
                    score = d.score
                )
            }

            // 5) Upright-normalized -> on-screen RectF in PreviewView coords
            val previewRects: List<RectF> =
                if (pvW > 0 && pvH > 0 && uprightNorm.isNotEmpty()) {
                    mapper.toOverlayRects(
                        uprightNorm.map {
                            BoxMapper.NormBox(it.x0, it.y0, it.x1, it.y1, it.label, it.score)
                        },
                        image
                    )
                } else emptyList()
            trace.markMap(SystemClock.elapsedRealtimeNanos() - mapStart)
            QLog.d(QLog.MAP) { "#$id mapped first=${previewRects.firstOrNull()}" }

            // 6) Feed Tracker in PREVIEW space
            val detsForTracker: List<Detection> = previewRects.indices.map { i ->
                val d = uprightNorm[i]
                Detection(rect = previewRects[i], label = d.label, score = d.score)
            }
            val tracks = tracker.updateFromDetections(detsForTracker)

            // 7) Build overlay items from tracks (confidence-colored)
            val overlayBoxes: MutableList<OverlayView.Item.Box> = tracks.map { t ->
                OverlayView.Item.Box(
                    rect = t.rect,
                    label = t.label,
                    score = t.score,
                    color = when {
                        t.score >= 0.60f -> Color.GREEN
                        t.score >= 0.30f -> Color.YELLOW
                        else             -> Color.RED
                    },
                    fill = false
                )
            }.toMutableList()

            // Debug adornments (center dot + 1×1 test box)
            addDebugAdornments(overlayBoxes)

            // 8) Stable per-frame hash
            val frameHash: Long = computeFrameHash(
                previewW = pvW,
                previewH = pvH,
                timeNs = image.imageInfo.timestamp
            )

            // Frame-scoped summary (ties logs across pipeline)
            QLog.f(QLog.Level.D, QLog.MAP, frameHash) {
                val first = overlayBoxes.firstOrNull()?.rect
                "pv=${pvW}x${pvH} boxes=${overlayBoxes.size} firstRect=$first rot=$uiRot"
            }

            // 9) Draw overlay (if enabled)
            val overStart = SystemClock.elapsedRealtimeNanos()
            if (drawOnOverlay) {
                overlayView.post { overlayView.setItems(overlayBoxes) } // <-- single-arg API
            }
            trace.markOverlay(SystemClock.elapsedRealtimeNanos() - overStart)

            // 10) Upstream callback
            onFrameReady?.invoke(
                FrameOut(
                    modelBitmap = modelBmp,
                    modelTransform = tx,
                    analysisSize = upright.width to upright.height,
                    frameHash = frameHash,
                    detections = overlayBoxes
                )
            )

            // --- structured logs (throttled via DevFlags.LOG_EVERY_N) ---
            val shouldDump = shouldDumpThisFrame(id)
            overlayBoxes.firstOrNull()?.let { b ->
                if (shouldDump) QLog.d(QLog.MAP) { "#0 space=PREVIEW_PIXELS rect=${b.rect} pv=${pvW}x${pvH} rot=$uiRot" }
            }
            if (shouldDump) QLog.d(QLog.DECODE) { "#1 space=MODEL_NORM count=${modelNorm.size} side=${modelBmp.width}" }

            // one clean per-frame summary
            if (shouldDump) QLog.i(QLog.PIPE) { trace.summary() }

            // JSON line (optional, throttled)
            if (DevFlags.DUMP_JSON && shouldDump) {
                JsonDump.append(overlayView.context, "frames.jsonl", trace.toJsonLine())
            }

            // Optional tiny thumbnails for model-in and upright-mapped (throttled)
            if (DevFlags.SAVE_DEBUG_THUMBS && shouldDump) {
                // Model-in (already square)
                saveTinyThumb(appCtx.filesDir, "thumb_model_${frameHash}.png", modelBmp)

                // Upright with mapped boxes (draw boxes in upright pixel space)
                val uprightBoxesPx = uprightNorm.map {
                    RectF(
                        it.x0 * upright.width,
                        it.y0 * upright.height,
                        it.x1 * upright.width,
                        it.y1 * upright.height
                    )
                }
                val composed = drawBoxesOnCopy(upright, uprightBoxesPx)
                saveTinyThumb(appCtx.filesDir, "thumb_upright_${frameHash}.png", composed)
                composed.recycle()
            }

        } catch (t: Throwable) {
            Log.e(TAG, "analyze() failed", t)
        } finally {
            image.close()
        }
    }

    private fun addDebugAdornments(boxes: MutableList<OverlayView.Item.Box>) {
        if (!showDebugAdornments || previewView.width <= 0 || previewView.height <= 0) return
        val cx = previewView.width / 2f
        val cy = previewView.height / 2f
        val dot = RectF(cx, cy, cx + 1f, cy + 1f)
        boxes += OverlayView.Item.Box(rect = dot, label = "•", score = 1f, color = Color.WHITE, fill = true)
        val test = RectF(12f, 12f, 44f, 44f)
        boxes += OverlayView.Item.Box(rect = test, label = "TEST", score = 0.99f, color = Color.MAGENTA, fill = false)
    }

    // --- YUV -> upright ARGB -------------------------------------------------

    private fun yuv420ToUpright(proxy: ImageProxy): Bitmap {
        val w = proxy.width
        val h = proxy.height
        val rot = proxy.imageInfo.rotationDegrees

        if (rgbSrc == null || rgbSrc!!.width != w || rgbSrc!!.height != h) {
            rgbSrc?.recycle()
            rgbSrc = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        }
        yuv.yuvToRgb(proxy, rgbSrc!!)

        if (rot % 360 == 0) return rgbSrc!!

        val upW = if (rot % 180 == 0) w else h
        val upH = if (rot % 180 == 0) h else w
        if (rgbUpright == null || rgbUpright!!.width != upW || rgbUpright!!.height != upH) {
            rgbUpright?.recycle()
            rgbUpright = Bitmap.createBitmap(upW, upH, Bitmap.Config.ARGB_8888)
        }

        val c = Canvas(rgbUpright!!)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        c.save()
        when (rot) {
            90  -> { c.translate(upW.toFloat(), 0f);            c.rotate(90f)  }
            180 -> { c.translate(upW.toFloat(), upH.toFloat()); c.rotate(180f) }
            270 -> { c.translate(0f,            upH.toFloat()); c.rotate(270f) }
        }
        c.drawBitmap(rgbSrc!!, 0f, 0f, null)
        c.restore()
        return rgbUpright!!
    }

    // --- Fit to model square (letterbox) ------------------------------------

    private fun fitToModelSquare(src: Bitmap, side: Int): Pair<Bitmap, ModelTransform> {
        if (modelBuf == null || modelBuf!!.width != side || modelBuf!!.height != side) {
            modelBuf?.recycle()
            modelBuf = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            modelCanvas = Canvas(modelBuf!!)
        }

        val mw = side.toFloat()
        val mh = side.toFloat()
        val s = min(mw / src.width.toFloat(), mh / src.height.toFloat())
        val outW = src.width * s
        val outH = src.height * s
        val dx = (mw - outW) / 2f
        val dy = (mh - outH) / 2f

        val c = modelCanvas!!
        c.drawColor(Color.BLACK)
        tmpRect.set(
            dx.roundToInt(),
            dy.roundToInt(),
            (dx + outW).roundToInt(),
            (dy + outH).roundToInt()
        )
        c.drawBitmap(src, null, tmpRect, null)

        val tx = ModelTransform(scale = s, dx = dx, dy = dy, srcW = src.width, srcH = src.height)
        return modelBuf!! to tx
    }

    // --- Map model-normalized -> upright-normalized -------------------------

    private fun modelToUprightNormX(modelNormX: Float, tx: ModelTransform, modelSide: Float): Float {
        val xPix = modelNormX * modelSide
        val xSrc = (xPix - tx.dx) / max(tx.scale, 1e-6f)
        return xSrc / tx.srcW.toFloat()
    }

    private fun modelToUprightNormY(modelNormY: Float, tx: ModelTransform, modelSide: Float): Float {
        val yPix = modelNormY * modelSide
        val ySrc = (yPix - tx.dy) / max(tx.scale, 1e-6f)
        return ySrc / tx.srcH.toFloat()
    }

    private data class NormBoxClamped(
        val x0: Float, val y0: Float, val x1: Float, val y1: Float,
        val label: String, val score: Float
    )

    // --- Hash helper ---------------------------------------------------------

    private fun computeFrameHash(previewW: Int, previewH: Int, timeNs: Long): Long {
        return (previewW.toLong() shl 32) xor (previewH.toLong() shl 16) xor timeNs
    }

    // --- Throttling helpers (logs/dumps) -------------------------------------

    private fun shouldDumpThisFrame(id: Long): Boolean {
        val n = DevFlags.LOG_EVERY_N.coerceAtLeast(1)
        return (id % n.toLong()) == 0L
    }

    // --- Tiny thumbs + compose helpers --------------------------------------

    private fun saveTinyThumb(dir: File, name: String, src: Bitmap, maxSide: Int = 256) {
        try {
            val scale = max(1f, max(src.width, src.height).toFloat() / maxSide)
            val w = (src.width / scale).roundToInt().coerceAtLeast(1)
            val h = (src.height / scale).roundToInt().coerceAtLeast(1)
            val thumb = Bitmap.createScaledBitmap(src, w, h, true)
            val outFile = File(dir, name)
            FileOutputStream(outFile).use { fos -> thumb.compress(Bitmap.CompressFormat.PNG, 100, fos) }
            thumb.recycle()
            QLog.d(QLog.PIPE) { "saved thumb: ${outFile.absolutePath}" }
        } catch (t: Throwable) {
            QLog.w(QLog.PIPE) { "saveTinyThumb failed: ${t.message}" }
        }
    }

    private fun drawBoxesOnCopy(base: Bitmap, rects: List<RectF>): Bitmap {
        val copy = base.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(copy)
        val p = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.YELLOW
            isAntiAlias = true
        }
        val f = Paint().apply {
            style = Paint.Style.FILL
            color = 0x33FFFF00
            isAntiAlias = true
        }
        rects.forEach {
            c.drawRect(it, f)
            c.drawRect(it, p)
        }
        return copy
    }

    fun shutdown() {
        rgbSrc?.recycle(); rgbSrc = null
        rgbUpright?.recycle(); rgbUpright = null
        modelBuf?.recycle(); modelBuf = null
        modelCanvas = null
    }
}
