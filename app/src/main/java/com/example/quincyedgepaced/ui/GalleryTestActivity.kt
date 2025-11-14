package com.example.quincyedgepaced.ui

import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import com.example.quincyedgepaced.R
import com.example.quincyedgepaced.ml.Detector
import com.example.quincyedgepaced.ml.MockDetector
import com.example.quincyedgepaced.ml.YoloDetector
import com.google.android.material.button.MaterialButton
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min

class GalleryTestActivity : AppCompatActivity() {

    private lateinit var statusPill: TextView
    private lateinit var imageView: ImageView
    private lateinit var overlay: OverlayView
    private lateinit var btnPick: MaterialButton

    private lateinit var detector: Detector

    companion object {
        private const val MODEL_FILE  = "yolo_quincy_fp16.tflite"
        private const val LABELS_FILE = "yolo_labels.txt"
        private const val TAG = "GalleryTest"
    }

    // minimal mapping state
    private var lastAnalysisUprightWH: Pair<Int, Int>? = null
    private var lastModelTx: ModelTransform? = null

    private val pickImage = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) loadAndAnalyze(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery_test)

        statusPill = findViewById(R.id.status_pill)
        imageView  = findViewById(R.id.image)
        overlay    = findViewById(R.id.overlay)
        btnPick    = findViewById(R.id.btn_pick)

        statusPill.text = getString(R.string.gallery_hint)
        btnPick.setOnClickListener { pickImage.launch("image/*") }

        // Init detector; fall back to mock if model not packaged yet
        detector = try {
            YoloDetector(this, MODEL_FILE, LABELS_FILE).also {
                it.setThresholds(conf = 0.10f, iou = 0.70f)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "YOLO init failed, using mock", t)
            Toast.makeText(this, getString(R.string.status_mock_detector), Toast.LENGTH_SHORT).show()
            MockDetector()
        }
    }

    private fun loadAndAnalyze(uri: Uri) {
        try {
            statusPill.text = getString(R.string.status_loading)

            val bmp = decodeBitmapRespectingExif(uri) ?: run {
                statusPill.text = getString(R.string.status_decode_fail)
                return
            }
            lastAnalysisUprightWH = bmp.width to bmp.height

            // START_FN_ID: GT_016 (clone of MA_016)
            val (modelBmp, tx) = fitToModel640(bmp)
            lastModelTx = tx
            // END_FN_ID: GT_016

            val result = runCatching { detector.detect(modelBmp) }.getOrNull()
            // We no longer need the 640x640 tensor bitmap after detect()
            modelBmp.recycle()

            if (result == null) {
                statusPill.text = getString(R.string.status_detect_fail)
                return
            }

            imageView.setImageBitmap(bmp)

            // Wait for layout so overlay has a real size
            overlay.post {
                val vw = overlay.width.coerceAtLeast(1)
                val vh = overlay.height.coerceAtLeast(1)

                // START_FN_ID: GT_036 (clone of MA_036)
                fun analysisToOverlayRect(
                    analysisRect: RectF, viewW: Int, viewH: Int, srcW: Int, srcH: Int
                ): RectF {
                    if (viewW <= 0 || viewH <= 0 || srcW <= 0 || srcH <= 0) return RectF()
                    val scale = max(viewW / srcW.toFloat(), viewH / srcH.toFloat())
                    val dx = (viewW - srcW * scale) / 2f
                    val dy = (viewH - srcH * scale) / 2f
                    return RectF(
                        analysisRect.left   * scale + dx,
                        analysisRect.top    * scale + dy,
                        analysisRect.right  * scale + dx,
                        analysisRect.bottom * scale + dy
                    ).apply {
                        left   = left.coerceIn(0f, viewW.toFloat())
                        top    = top.coerceIn(0f, viewH.toFloat())
                        right  = right.coerceIn(0f, viewW.toFloat())
                        bottom = bottom.coerceIn(0f, viewH.toFloat())
                    }
                }
                // END_FN_ID: GT_036

                // START_FN_ID: GT_011 (clone of MA_011, uses GT_036)
                fun modelToOverlayRect(cxCyWh_or_xyxy: RectF, viewW: Int, viewH: Int, model: Int): RectF {
                    if (viewW <= 0 || viewH <= 0) return RectF()
                    var a = cxCyWh_or_xyxy.left
                    var b = cxCyWh_or_xyxy.top
                    var c = cxCyWh_or_xyxy.right
                    var d = cxCyWh_or_xyxy.bottom
                    val isNorm = (a <= 1f && b <= 1f && c <= 1f && d <= 1f)
                    if (isNorm) { a *= model; b *= model; c *= model; d *= model }
                    val r1 = RectF(a - c/2f, b - d/2f, a + c/2f, b + d/2f) // cxcywh
                    val r2 = RectF(a, b, c, d)                             // xyxy
                    fun clamp(r: RectF) = RectF(
                        r.left.coerceIn(0f, model.toFloat()),
                        r.top.coerceIn(0f, model.toFloat()),
                        r.right.coerceIn(0f, model.toFloat()),
                        r.bottom.coerceIn(0f, model.toFloat())
                    )
                    fun valid(r: RectF) =
                        r.right > r.left + 1f && r.bottom > r.top + 1f &&
                                r.left >= -2f && r.top >= -2f &&
                                r.right <= model + 2f && r.bottom <= model + 2f
                    val c1 = clamp(r1); val c2 = clamp(r2)
                    val area1 = (c1.width() * c1.height()).coerceAtLeast(0f)
                    val area2 = (c2.width() * c2.height()).coerceAtLeast(0f)
                    val modelRect = when {
                        valid(c1) && !valid(c2) -> c1
                        !valid(c1) && valid(c2) -> c2
                        valid(c1) && valid(c2)  -> if (area1 >= area2) c1 else c2
                        else -> c1
                    }
                    val tx = lastModelTx
                    val wh = lastAnalysisUprightWH
                    return if (tx != null && wh != null && tx.scale > 0f) {
                        val ax1 = (modelRect.left   - tx.dx) / tx.scale
                        val ay1 = (modelRect.top    - tx.dy) / tx.scale
                        val ax2 = (modelRect.right  - tx.dx) / tx.scale
                        val ay2 = (modelRect.bottom - tx.dy) / tx.scale
                        val analysisRect = RectF(ax1, ay1, ax2, ay2)
                        analysisToOverlayRect(analysisRect, viewW, viewH, wh.first, wh.second)
                    } else {
                        val scale = min(viewW, viewH) / model.toFloat().coerceAtLeast(1f)
                        val dx = (viewW - model * scale) / 2f
                        val dy = (viewH - model * scale) / 2f
                        RectF(
                            modelRect.left  * scale + dx,
                            modelRect.top   * scale + dy,
                            modelRect.right * scale + dx,
                            modelRect.bottom* scale + dy
                        ).apply {
                            left   = left.coerceIn(0f, viewW.toFloat())
                            top    = top.coerceIn(0f, viewH.toFloat())
                            right  = right.coerceIn(0f, viewW.toFloat())
                            bottom = bottom.coerceIn(0f, viewH.toFloat())
                        }
                    }
                }
                // END_FN_ID: GT_011

                val items = result.dets.map { d ->
                    val label = detector.labelOf(d.cls)
                    val color = when {
                        label.contains("unit", true) -> Color.GREEN
                        label.contains("tag",  true) -> Color.RED
                        else                         -> Color.CYAN
                    }
                    val r = modelToOverlayRect(d.boxCxCyWh, vw, vh, 640)
                    OverlayView.Item.Box(r, label, d.score, color, false)
                }
                overlay.setItems(items)
                statusPill.text = getString(R.string.status_done)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Analyze crash", t)
            statusPill.text = getString(R.string.status_analyze_fail)
            Toast.makeText(this, t.message ?: "Error", Toast.LENGTH_LONG).show()
        }
    }

    /** Decode and fix EXIF rotation for picked images. */
    private fun decodeBitmapRespectingExif(uri: Uri): Bitmap? = runCatching {
        // Read bitmap
        val ins: InputStream = contentResolver.openInputStream(uri)!!
        val src = BitmapFactory.decodeStream(ins).also { ins.close() } ?: return@runCatching null

        // Read EXIF orientation (if available)
        val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return@runCatching src
        val exif = ExifInterface(pfd.fileDescriptor)
        pfd.close()

        val angle = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90  -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (angle == 0f) src else {
            val m = Matrix().apply { postRotate(angle) }
            val fixed = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            src.recycle()
            fixed
        }
    }.getOrNull()

    // ---------- helpers (scoped copies) ----------

    // START_FN_ID: GT_MT (copy of MA ModelTransform)
    private data class ModelTransform(val scale: Float, val dx: Float, val dy: Float, val srcW: Int, val srcH: Int)
    // END_FN_ID: GT_MT

    // START_FN_ID: GT_016 (copy of MA_016)
    private fun fitToModel640(src: Bitmap): Pair<Bitmap, ModelTransform> {
        val mw = 640f; val mh = 640f
        val s = min(mw / src.width.toFloat(), mh / src.height.toFloat())
        val outW = (src.width * s).toInt()
        val outH = (src.height * s).toInt()
        val resized = Bitmap.createScaledBitmap(src, outW, outH, true)
        val model = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
        val c = Canvas(model)
        val dx = (mw - outW) / 2f
        val dy = (mh - outH) / 2f
        c.drawColor(Color.BLACK)
        c.drawBitmap(resized, dx, dy, null)
        resized.recycle()
        val tx = ModelTransform(scale = s, dx = dx, dy = dy, srcW = src.width, srcH = src.height)
        return model to tx
    }
    // END_FN_ID: GT_016
}
