package com.example.quincyedgepaced.review

import android.database.Cursor
import android.graphics.*
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.quincyedgepaced.R
import com.example.quincyedgepaced.camera.MlDetectorAdapter
import com.example.quincyedgepaced.ml.YoloDetector
import com.example.quincyedgepaced.ui.OverlayView
import com.example.quincyedgepaced.util.DevFlags
import com.example.quincyedgepaced.util.FrameTrace
import kotlin.math.min
import kotlin.math.roundToInt

class ImageReviewActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "ImageReviewActivity"

        // Model assets
        private const val MODEL_PATH =
            "quincy-unit-detector_v1_yolov8n_rfV2_640_2025-10-01_best_float16.tflite"
        private const val LABELS_PATH = "yolo_labels.txt"

        private const val DEFAULT_INFERENCE_MS: Long = 100L
        private const val MODEL_INPUT_SIZE = 640

        // Reject absurdly tiny boxes after mapping (in original pixels)
        private const val MIN_BOX_W = 4f
        private const val MIN_BOX_H = 4f
    }

    private lateinit var pickButton: Button
    private lateinit var statusText: TextView
    private lateinit var pathText: TextView
    private lateinit var imageView: ImageView
    private lateinit var overlayView: OverlayView

    private lateinit var yolo: YoloDetector
    private lateinit var adapter: MlDetectorAdapter

    // Picker
    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        Log.d(TAG, "pickImageLauncher callback, uri=$uri")

        if (uri == null) {
            statusText.text = "No image selected."
            pathText.text = ""
            return@registerForActivityResult
        }

        // Show a friendly file path/label for the user
        val displayName = getDisplayNameFromUri(uri) ?: uri.toString()
        pathText.text = displayName

        val bmp = loadBitmapFromUri(uri)
        if (bmp == null) {
            statusText.text = "Couldn't load bitmap."
            Log.e(TAG, "Bitmap load failed for $uri")
            return@registerForActivityResult
        }

        Log.d(TAG, "Loaded bitmap ${bmp.width}x${bmp.height}")
        imageView.setImageBitmap(bmp)

        // Clear overlay before new inference
        overlayView.setItems(emptyList())
        overlayView.invalidate()

        val boxes = runDetectionForOverlay(bmp, sourceLabel = displayName)

        overlayView.setItems(boxes)
        overlayView.invalidate()

        statusText.text = "Detected boxes=${boxes.size}"
        Log.d(TAG, "Final overlay boxes=${boxes.size}")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d(TAG, "onCreate()")
        setContentView(R.layout.activity_image_review)

        pickButton  = findViewById(R.id.btnPickImage)
        statusText  = findViewById(R.id.txtImageStatus)
        pathText    = findViewById(R.id.txtImagePath)   // ensure a TextView exists in the layout
        imageView   = findViewById(R.id.imgFrame)
        overlayView = findViewById(R.id.overlayViewImage)

        overlayView.bringToFront()

        // Build YOLO detector
        yolo = createYoloDetectorSafe()

        // YOLO debug modes: pixels is fine; adapter normalizes to LTRB anyway.
        runCatching {
            yolo.setDebugModes(scale = YoloDetector.ScaleMode.PIXELS_0_640)
            Log.d(TAG, "setDebugModes(scale=PIXELS_0_640) ok")
        }.onFailure { Log.w(TAG, "setDebugModes() not supported: ${it.message}") }

        // Ultra-low thresholds for review to SEE weak signals
        runCatching {
            yolo.setThresholds(conf = 0.01f, iou = 0.50f)
            Log.d(TAG, "setThresholds(conf=0.01,iou=0.50) ok")
        }.onFailure { Log.w(TAG, "setThresholds() not supported: ${it.message}") }

        // Match live overlay debug style (thicker + wider yellow band)
        overlayView.applyStyle(
            lowBandMax = 0.25f,
            midBandMax = 0.60f,
            strokeDp   = 16f
        )

        // Adapter wrapper that accepts a *model-space* 640x640 bitmap
        // and emits normalized LTRB [0..1] in model space.
        adapter = MlDetectorAdapter(impl = yolo)

        pickButton.setOnClickListener {
            Log.d(TAG, "Pick button clicked -> launch image picker")
            pickImageLauncher.launch("image/*")
        }
    }

    // ---- Load bitmap from URI ------------------------------------------------

    private fun loadBitmapFromUri(uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                val src = ImageDecoder.createSource(contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(contentResolver, uri)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "loadBitmapFromUri failed", e)
            null
        }
    }

    // ---- Resolve a human-friendly file name for the picked content ----------

    private fun getDisplayNameFromUri(uri: Uri): String? {
        return try {
            var name: String? = null
            val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
            val cr = contentResolver
            val cursor: Cursor? = cr.query(uri, projection, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val idx = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    name = it.getString(idx)
                }
            }
            name ?: uri.lastPathSegment
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Pipeline:
     * 1) Letterbox original (W×H) into 640×640 model bitmap (scale=min(640/W,640/H), center pad).
     * 2) Run adapter.detectOnModelBitmap(modelBmp640) → normalized LTRB boxes [0..1].
     * 3) Convert model LTRB → model pixels → unletterbox back to original pixels.
     * 4) Return OverlayView items in original-bitmap coordinate space.
     * 5) Emit a FrameTrace JSON line (if DevFlags.DUMP_JSON).
     */
    private fun runDetectionForOverlay(src: Bitmap, sourceLabel: String): List<OverlayView.Item> {
        // Initialize trace
        val ft = FrameTrace(
            stage = "review",
            frameHash = "${src.width}x${src.height}@${System.currentTimeMillis()}"
        ).apply {
            put("source", sourceLabel)
        }

        val srcW = src.width.toFloat()
        val srcH = src.height.toFloat()
        val modelW = MODEL_INPUT_SIZE.toFloat()
        val modelH = MODEL_INPUT_SIZE.toFloat()

        // --- 1) LETTERBOX to 640x640 ---
        val prepStart = System.nanoTime()
        val scale = min(modelW / srcW, modelH / srcH)
        val dstW = (srcW * scale).roundToInt()
        val dstH = (srcH * scale).roundToInt()
        val padX = ((modelW - dstW) / 2f)
        val padY = ((modelH - dstH) / 2f)

        Log.d(TAG, "Letterbox: src=${srcW}x${srcH} -> model=640x640 scale=$scale pad=($padX,$padY)")

        val modelBmp = Bitmap.createBitmap(MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, Bitmap.Config.ARGB_8888)
        Canvas(modelBmp).apply {
            drawColor(Color.BLACK)
            drawBitmap(
                src,
                Rect(0, 0, srcW.toInt(), srcH.toInt()),
                Rect(
                    padX.roundToInt(),
                    padY.roundToInt(),
                    (padX + dstW).roundToInt(),
                    (padY + dstH).roundToInt()
                ),
                null
            )
        }
        ft.prepNs = System.nanoTime() - prepStart
        ft.put("scale", scale)
            .put("padX", padX)
            .put("padY", padY)
            .put("dstW", dstW)
            .put("dstH", dstH)

        // --- 2) Run inference on the model bitmap ---
        val inferStart = System.nanoTime()
        val detList = try {
            Log.d(TAG, "runDetectionForOverlay() start on ${src.width}x${src.height}")
            adapter.detectOnModelBitmap(modelBmp) // normalized LTRB [0..1]
        } catch (e: Throwable) {
            Log.e(TAG, "adapter.detectOnModelBitmap crashed", e)
            emptyList()
        } finally {
            try { modelBmp.recycle() } catch (_: Throwable) {}
        }
        ft.inferNs = System.nanoTime() - inferStart

        Log.d(TAG, "adapter.detectOnModelBitmap -> detList.size=${detList.size}")
        detList.forEachIndexed { i, det ->
            Log.d(TAG, "raw[$i]: norm LTRB=(x0=${det.x0}, y0=${det.y0}, x1=${det.x1}, y1=${det.y1}) " +
                    "label=${det.label} score=${"%.3f".format(det.score)}")
        }

        // Helper: convert normalized [0..1] to model pixels [0..640] if needed
        fun toModelPx(v: Float): Float = if (v <= 1.001f) v * MODEL_INPUT_SIZE else v

        // --- 3) Map detections back to ORIGINAL bitmap coordinates ---
        val mapStart = System.nanoTime()
        val boxes = detList.mapNotNull { det ->
            // Adapter already outputs normalized LTRB [0..1]; scale to model pixels.
            val L_m = toModelPx(det.x0)
            val T_m = toModelPx(det.y0)
            val R_m = toModelPx(det.x1)
            val B_m = toModelPx(det.y1)

            // Unletterbox from model → original pixels
            val invScale = 1f / scale
            val L = (L_m - padX) * invScale
            val T = (T_m - padY) * invScale
            val R = (R_m - padX) * invScale
            val B = (B_m - padY) * invScale

            // Clamp to image bounds
            val Lc = L.coerceIn(0f, srcW)
            val Tc = T.coerceIn(0f, srcH)
            val Rc = R.coerceIn(0f, srcW)
            val Bc = B.coerceIn(0f, srcH)

            val wPix = Rc - Lc
            val hPix = Bc - Tc
            val valid = (wPix >= MIN_BOX_W) && (hPix >= MIN_BOX_H)

            Log.d(
                TAG,
                "map det: model[LTRB]=[$L_m,$T_m,$R_m,$B_m] -> orig[LTRB]=[$Lc,$Tc,$Rc,$Bc] " +
                        "size=${"%.1f".format(wPix)}x${"%.1f".format(hPix)} valid=$valid score=${"%.3f".format(det.score)}"
            )

            if (!valid) null
            else OverlayView.Item.Box(
                rect  = RectF(Lc, Tc, Rc, Bc),
                label = det.label,
                score = det.score,
                color = null,   // let Overlay auto-color by confidence
                fill  = true    // translucent fill for visibility
            )
        }
        ft.mapNs = System.nanoTime() - mapStart

        // --- 4) Trace -> JSONL (guarded by DevFlags) ------------------------
        ft.detCount = detList.size
        ft.kept = boxes.size
        if (DevFlags.DUMP_JSON) {
            try {
                ft.dump(this)  // writes one line to /files/logs/frames.jsonl
            } catch (e: Throwable) {
                Log.w(TAG, "FrameTrace.dump failed: ${e.message}")
            }
        }

        Log.d(TAG, "runDetectionForOverlay(): boxes=${boxes.size} src=$sourceLabel")
        return boxes
    }

    /**
     * Try YoloDetector(context, modelPath, labelsPath) first.
     * If not present, fall back to 4-arg with inferenceMs.
     */
    private fun createYoloDetectorSafe(): YoloDetector {
        Log.d(TAG, "createYoloDetectorSafe(): trying 3-arg ctor first")
        runCatching {
            return YoloDetector(
                this,
                MODEL_PATH,
                LABELS_PATH
            )
        }.onFailure { firstErr ->
            Log.w(TAG, "3-arg YoloDetector ctor failed, will try 4-arg", firstErr)
        }

        Log.d(TAG, "createYoloDetectorSafe(): trying 4-arg ctor w/ inferenceMs=$DEFAULT_INFERENCE_MS")
        val cls = YoloDetector::class.java
        val ctor = cls.getConstructor(
            android.content.Context::class.java,
            String::class.java,
            String::class.java,
            java.lang.Long.TYPE
        )

        val inst = ctor.newInstance(
            this,
            MODEL_PATH,
            LABELS_PATH,
            DEFAULT_INFERENCE_MS
        ) as YoloDetector

        Log.d(TAG, "createYoloDetectorSafe(): built detector via 4-arg ctor")
        return inst
    }
}
