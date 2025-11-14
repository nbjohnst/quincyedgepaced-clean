package com.example.quincyedgepaced

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.Surface
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.AspectRatio
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.quincyedgepaced.camera.CameraManager
import com.example.quincyedgepaced.camera.ImageAnalyzer
import com.example.quincyedgepaced.camera.MlDetectorAdapter
import com.example.quincyedgepaced.detection.BoxTracker
import com.example.quincyedgepaced.detection.DetectionProcessor
import com.example.quincyedgepaced.detection.TrackerConfig
import com.example.quincyedgepaced.ml.Detector
import com.example.quincyedgepaced.ml.MockDetector
import com.example.quincyedgepaced.ml.YoloDetector
import com.example.quincyedgepaced.ml.YoloModelInspector
import com.example.quincyedgepaced.model.FacadeSide
import com.example.quincyedgepaced.review.ImageReviewActivity
import com.example.quincyedgepaced.ui.AutoCaptureController
import com.example.quincyedgepaced.ui.OverlayView
import com.example.quincyedgepaced.ui.StatusManager
import com.example.quincyedgepaced.util.Config
import com.example.quincyedgepaced.util.GeometryUtils
import com.example.quincyedgepaced.util.PostProcessingHandler
import com.example.quincyedgepaced.video.QuincyVideoRecorder
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        // Safe defaults if config JSON missing
        private const val MODEL_FILE =
            "quincy-unit-detector_v1_yolov8n_rfV2_640_2025-10-01_best_float16.tflite"
        private const val LABELS_FILE = "yolo_labels.txt"

        // Overlay defaults
        private const val DEFAULT_LOW_BAND_MAX = 0.25f
        private const val DEFAULT_MID_BAND_MAX = 0.60f
        private const val DEFAULT_STROKE_DP    = 16f

        private const val TAG = "MainActivity"
        private val TS_FMT = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    }

    // ==== Views ====
    private lateinit var statusPill: TextView
    private lateinit var previewView: PreviewView
    private lateinit var overlay: OverlayView

    private lateinit var btnCapture: MaterialButton
    private lateinit var btnFilm: FloatingActionButton
    private lateinit var btnVideoReview: MaterialButton // hidden
    private lateinit var btnImageReview: MaterialButton

    private lateinit var toggleAuto: MaterialSwitch
    private lateinit var sliderInterval: Slider
    private lateinit var filmTimer: TextView

    private lateinit var chipN: Chip
    private lateinit var chipE: Chip
    private lateinit var chipS: Chip
    private lateinit var chipW: Chip

    // ==== State ====
    private var timerJob: Job? = null

    private lateinit var status: StatusManager
    private lateinit var cameraManager: CameraManager
    private lateinit var analyzer: ImageAnalyzer
    private lateinit var processor: DetectionProcessor
    private lateinit var autoController: AutoCaptureController

    private var videoRecorder: QuincyVideoRecorder? = null
    private var filming: Boolean = false

    private var selectedSide: FacadeSide = FacadeSide.NORTH

    // capture config
    private var intervalMs: Long = 1500L
    private var resPreset: GeometryUtils.ResolutionPreset = GeometryUtils.ResolutionPreset.MP12
    private var evIndex: Int = 0

    // gating + capture lock
    private var lastAnalysisAt: Long = 0L
    private var latestGateOk: Boolean = false
    private var inflight: Boolean = false

    // prefs / identifiers
    private val prefs by lazy { getSharedPreferences("quincy_prefs", Context.MODE_PRIVATE) }
    private val deviceId: String by lazy {
        Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown-device"
    }
    private fun siteId(): String = prefs.getString("siteId", "demo") ?: "demo"

    // permissions
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted[Manifest.permission.CAMERA] == true) {
            runCatching { YoloModelInspector(this).use { it.log() } }
            startCamera()
        } else {
            status.set("Camera permission denied")
        }
    }

    // Detector references
    private var detectorIsMock = false
    private var yoloRef: YoloDetector? = null

    // Live thresholds
    private var curConf: Float = 0.01f
    private var curIou: Float = 0.50f

    // Dev toggles / probes
    private var lowConfDebugOn = false
    private var loggedBoxSpaceOnce = false

    // Tracker (optional)
    private val tracker: BoxTracker by lazy { BoxTracker(TrackerConfig.fast()) }

    // ---- Typed Config helpers (fallback to constants if missing) ----
    private fun cfgModelNonNull(): String {
        val d = Config.detectorCfg(this)
        return d.modelAsset.takeIf { it.isNotBlank() } ?: MODEL_FILE
    }
    private fun cfgLabelsNonNull(): String {
        val d = Config.detectorCfg(this)
        return d.labelsAsset.takeIf { it.isNotBlank() } ?: LABELS_FILE
    }
    private fun cfgConfDefault(): Float {
        val d = Config.detectorCfg(this).confThresh
        val persisted = prefs.getFloat("det_conf", -1f)
        return (if (persisted >= 0f) persisted else d).coerceIn(0.01f, 0.99f)
    }
    private fun cfgIouDefault(): Float = Config.detectorCfg(this).iouThresh
    private fun cfgIntervalMsDefault(): Long =
        (Config.runtimeCfg(this).defaultIntervalSec * 1000f).toLong()

    private fun cfgResolution(): GeometryUtils.ResolutionPreset {
        val s = Config.runtime(this)?.optString("defaultResolution")?.uppercase(Locale.US)
        return when (s) {
            "MP12" -> GeometryUtils.ResolutionPreset.MP12
            "MP24" -> GeometryUtils.ResolutionPreset.MP24
            "MP50" -> GeometryUtils.ResolutionPreset.MP50
            else   -> resPreset
        }
    }
    private fun cfgEvIndex(): Int =
        Config.runtime(this)?.optInt("defaultExposureIndex") ?: evIndex

    // ==== Lifecycle ====

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        bindViews()
        status = StatusManager(statusPill)

        // Load starting values before detector/UI
        curConf    = cfgConfDefault()
        curIou     = cfgIouDefault()
        intervalMs = cfgIntervalMsDefault()
        resPreset  = cfgResolution()
        evIndex    = cfgEvIndex()

        // Apply overlay style (runtime.json if present; else defaults)
        runCatching {
            val rt = Config.runtime(this)
            val lowBand  = rt?.optDouble("lowBandMax")?.toFloat() ?: DEFAULT_LOW_BAND_MAX
            val midBand  = rt?.optDouble("midBandMax")?.toFloat() ?: DEFAULT_MID_BAND_MAX
            val strokeDp = rt?.optDouble("strokeDp")?.toFloat() ?: DEFAULT_STROKE_DP
            overlay.applyStyle(lowBandMax = lowBand, midBandMax = midBand, strokeDp = strokeDp)
        }.onFailure { Log.w(TAG, "Overlay style not applied: ${it.message}") }

        val detectorImpl = buildDetector()
        Log.d(TAG, "Using detectorImpl class = ${detectorImpl::class.java.name}, mock=$detectorIsMock")

        processor = DetectionProcessor(detector = detectorImpl, tracker = tracker).apply {
            // permissive so we SEE signal
            setFiltering(minConf = 0.05f, nmsIou = 0.50f)
        }
        analyzer = buildAnalyzer(detectorImpl)

        cameraManager = CameraManager(
            activity = this,
            previewView = previewView,
            imageAnalyzer = analyzer
        )

        autoController = AutoCaptureController(
            isEnabled = { toggleAuto.isChecked },
            isInflight = { inflight },
            isFresh = { System.currentTimeMillis() - lastAnalysisAt <= 500 },
            gateCheck = { latestGateOk },
            intervalMs = { intervalMs },
            onTrigger = { captureOnce() }
        )

        requestCameraPermission()
    }

    override fun onResume() {
        super.onResume()
        if (detectorIsMock) status.set("!! DEMO ONLY — MODEL LOAD FAILED !!")
        if (!filming && toggleAuto.isChecked && !inflight) autoController.start()
    }

    override fun onPause() {
        autoController.stop()
        super.onPause()
    }

    // Let hardware keys fire capture
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val isCaptureKey =
            keyCode == KeyEvent.KEYCODE_CAMERA || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!filming && isCaptureKey) {
            captureOnce()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    // ==== View binding / UI wiring ====

    private fun bindViews() {
        statusPill     = findViewById(R.id.status_pill)
        previewView    = findViewById(R.id.previewView)
        overlay        = findViewById(R.id.overlay)

        btnCapture     = findViewById(R.id.btn_capture)
        btnFilm        = findViewById(R.id.btnFilm)
        btnVideoReview = findViewById(R.id.btnVideoReview)
        btnImageReview = findViewById(R.id.btnImageReview)

        toggleAuto     = findViewById(R.id.toggle_auto)
        sliderInterval = findViewById(R.id.slider_interval)
        filmTimer      = findViewById(R.id.filmTimer)

        chipN          = findViewById(R.id.chip_n)
        chipE          = findViewById(R.id.chip_e)
        chipS          = findViewById(R.id.chip_s)
        chipW          = findViewById(R.id.chip_w)

        overlay.bringToFront()
        overlay.invalidate()

        // MUST match BoxMapper: COMPATIBLE + FILL_CENTER (center-crop)
        previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER

        sliderInterval.value =
            (intervalMs / 1000f).coerceIn(sliderInterval.valueFrom, sliderInterval.valueTo)
        findViewById<TextView?>(R.id.tv_interval_value)?.text =
            String.format(Locale.US, "%.1fs", sliderInterval.value)

        btnCapture.setOnClickListener { if (!filming) captureOnce() }

        sliderInterval.addOnChangeListener { _, value, _ ->
            intervalMs = (value * 1000).toLong()
            findViewById<TextView?>(R.id.tv_interval_value)?.text =
                String.format(Locale.US, "%.1fs", value)
        }

        btnFilm.setOnClickListener { if (filming) stopFilming() else startFilming() }
        btnVideoReview.visibility = View.GONE

        btnImageReview.setOnClickListener {
            startActivity(Intent(this, ImageReviewActivity::class.java))
        }

        chipN.setOnClickListener { selectedSide = FacadeSide.NORTH }
        chipE.setOnClickListener { selectedSide = FacadeSide.EAST }
        chipS.setOnClickListener { selectedSide = FacadeSide.SOUTH }
        chipW.setOnClickListener { selectedSide = FacadeSide.WEST }

        // Tap overlay to cycle confidence: 0.01 → 0.05 → 0.10 → 0.01
        overlay.setOnClickListener {
            curConf = when {
                curConf < 0.02f -> 0.05f
                curConf < 0.10f -> 0.10f
                else            -> 0.01f
            }
            yoloRef?.setThresholds(conf = curConf, iou = curIou)
            prefs.edit().putFloat("det_conf", curConf).apply()
            status.set("Conf = ${"%.0f".format(curConf * 100)}%")
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }

        // Long-press overlay to toggle low-confidence debug mode
        overlay.setOnLongClickListener {
            toggleLowConfDebugMode()
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            true
        }
    }

    // ==== Detector / Analyzer wiring ====

    private fun buildDetector(): Detector {
        return try {
            // Always get non-null assets via typed config
            val model  = cfgModelNonNull().trim().ifEmpty { MODEL_FILE }
            val labels = cfgLabelsNonNull().trim().ifEmpty { LABELS_FILE }

            // Fail fast if assets missing; fall back handled in catch
            requireAssetExists(model)
            requireAssetExists(labels)

            val det = YoloDetector(this, model, labels).also {
                it.setThresholds(conf = curConf, iou = curIou)
                // ***CRITICAL SCALE FIX*** — model emits PIXEL space (0..640)
                it.setDebugModes(scale = YoloDetector.ScaleMode.PIXELS_0_640)
            }
            yoloRef = det
            detectorIsMock = false
            det
        } catch (t: Throwable) {
            Log.e(TAG, "YOLO init failed; using mock", t)
            detectorIsMock = true
            if (::status.isInitialized) status.set("!! DEMO ONLY — MODEL LOAD FAILED !!")
            yoloRef = null
            MockDetector()
        }
    }

    private fun requireAssetExists(assetPath: String) {
        // Throws if not found; caught in buildDetector()
        assets.open(assetPath).close()
    }

    /**
     * ImageAnalyzer:
     *  - run inference (via MlDetectorAdapter(detectorImpl))
     *  - draw to OverlayView if drawOnOverlay = true
     *  - call onFrameReady() with frameOut for gating + status
     */
    private fun buildAnalyzer(detectorImpl: Detector): ImageAnalyzer {
        return ImageAnalyzer(
            context = this,
            previewView = previewView,
            overlayView = overlay,
            detector = MlDetectorAdapter(detectorImpl),
            drawOnOverlay = true,
            onFrameReady = { frameOut ->
                lastAnalysisAt = System.currentTimeMillis()

                val result = processor.process(frameOut)
                latestGateOk = result.gateOk

                // === MapProbe: preview geometry & UI rotation (for reference) ===
                val pvW = previewView.width
                val pvH = previewView.height
                val uiRotDeg = rotationToDegrees(previewView.display?.rotation ?: Surface.ROTATION_0)

                // ---- SpaceProbe: log raw box space once ----
                if (!loggedBoxSpaceOnce && frameOut.detections.isNotEmpty()) {
                    frameOut.detections.take(3).forEachIndexed { i, d ->
                        val r = rawRectOf(d)
                        if (r != null) {
                            val space = guessSpace(r, pvW, pvH, 640)
                            Log.d("SpaceProbe", "#$i space=$space rect=$r pv=${pvW}x${pvH} uiRot=$uiRotDeg")
                        } else {
                            Log.d("SpaceProbe", "#$i space=UNKNOWN (no RectF found) pv=${pvW}x${pvH} uiRot=$uiRotDeg")
                        }
                    }
                    loggedBoxSpaceOnce = true
                }

                // MapProbe: overlay rect of first item (preview-pixel space)
                frameOut.detections.firstOrNull()?.let { box ->
                    Log.d("MapProbe", "overlayRect=${box.rect} pv=${pvW}x${pvH} uiRot=$uiRotDeg")
                }

                // per-frame summary (boxes + gate)
                Log.d(
                    TAG,
                    "FrameReady: boxes=${frameOut.detections.size} gateOk=${result.gateOk} mock=$detectorIsMock pv=${pvW}x${pvH} uiRot=$uiRotDeg"
                )

                runOnUiThread {
                    val baseText = when {
                        result.topUnit == null -> "No unit detected"
                        result.topTag == null -> "Unit OK — load_tag not found"
                        result.tagText.isNullOrBlank() -> "Unit + load_tag ✓"
                        else -> "Unit + load_tag ✓ (${result.tagText})"
                    }
                    val confTxt = " (conf ${"%.0f".format(curConf * 100)}%)"
                    if (detectorIsMock) status.set("DEMO: $baseText$confTxt")
                    else status.set("$baseText$confTxt")
                }
            }
        )
    }

    // ==== Permissions / Camera lifecycle ====

    private fun requestCameraPermission() {
        val perms = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT <= 28) perms += Manifest.permission.WRITE_EXTERNAL_STORAGE
        perms += Manifest.permission.RECORD_AUDIO
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun startCamera() {
        cameraManager.setResolution(resPreset)
        cameraManager.setExposure(evIndex)

        cameraManager.start(
            onReady = {
                if (detectorIsMock) status.set("Ready (DEMO MODE)") else status.set("Ready")
            },
            onError = { t ->
                Log.e(TAG, "Camera error", t)
                status.set("Camera error")
            }
        )
    }

    // ==== Still image capture flow ====

    private fun captureOnce() {
        val imageCapture = cameraManager.imageCapture ?: run {
            status.set("Camera not ready")
            return
        }

        if (inflight) return
        inflight = true
        status.set("Capturing…")

        showFlash()
        window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

        val displayName =
            "silver_${selectedSide.name.lowercase(Locale.US)}_" +
                    TS_FMT.format(System.currentTimeMillis())

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/QuincyTelemetry")
            }
        }

        val output = androidx.camera.core.ImageCapture.OutputFileOptions.Builder(
            contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values
        ).build()

        imageCapture.takePicture(
            output,
            ContextCompat.getMainExecutor(this),
            object : androidx.camera.core.ImageCapture.OnImageSavedCallback {
                override fun onError(exc: androidx.camera.core.ImageCaptureException) {
                    Log.e(TAG, "Capture error", exc)
                    status.set("Capture error")
                    inflight = false
                    if (toggleAuto.isChecked) autoController.scheduleNext()
                }

                override fun onImageSaved(result: androidx.camera.core.ImageCapture.OutputFileResults) {
                    status.set("Saved")
                    val uri = result.savedUri
                    lifecycleScope.launch {
                        runCatching {
                            uri?.let {
                                PostProcessingHandler.handle(
                                    ctx = this@MainActivity,
                                    inp = PostProcessingHandler.Inputs(
                                        imageUri = it,
                                        side = selectedSide,
                                        deviceId = deviceId,
                                        siteId = siteId(),
                                        modelFile = cfgModelNonNull(),
                                        evIndex = evIndex,
                                        gateOk = latestGateOk
                                    )
                                )
                            }
                        }.onFailure {
                            Log.w(TAG, "Post-capture failed: ${it.message}")
                        }.also {
                            inflight = false
                            if (toggleAuto.isChecked) autoController.scheduleNext()
                        }
                    }
                }
            }
        )
    }

    private fun showFlash() {
        val flash = findViewById<View?>(R.id.flash_overlay) ?: return
        flash.visibility = View.VISIBLE
        flash.postDelayed({ flash.visibility = View.GONE }, 120L)
    }

    // ==== Video capture / recorder flow ====

    private suspend fun bindVideoRecorder(): Boolean {
        val preview = androidx.camera.core.Preview.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_16_9)
            .build()

        val selector = androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA

        return runCatching {
            val recorder = QuincyVideoRecorder(
                context = this,
                lifecycleOwner = this,
                preview = preview,
                cameraSelector = selector,
                scope = lifecycleScope
            )
            videoRecorder = recorder

            recorder.bind(previewView)

            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    recorder.isRecording.collectLatest { rec: Boolean ->
                        btnFilm.setImageResource(
                            if (rec) R.drawable.ic_round_stop_24
                            else R.drawable.ic_round_fiber_manual_record_24
                        )
                        btnFilm.contentDescription = getString(
                            if (rec) R.string.btn_stop else R.string.btn_film
                        )
                        if (rec) startTimer() else stopTimer()
                    }
                }
            }

            true
        }.onFailure { e ->
            Log.e(TAG, "bindVideoRecorder failed", e)
        }.getOrDefault(false)
    }

    private fun startFilming() {
        filming = true
        btnFilm.isEnabled = false
        autoController.stop()
        status.set("Filming…")

        runCatching { cameraManager.stop() }

        lifecycleScope.launch {
            val ok = bindVideoRecorder()
            if (!ok) {
                status.set("Video bind failed")
                filming = false
                btnFilm.isEnabled = true
                startCamera()
                return@launch
            }

            runCatching { videoRecorder?.startRecording(projectTag = "unitizer") }
                .onFailure { err ->
                    Log.e(TAG, "startRecording failed", err)
                    status.set("Start recording failed")
                    filming = false
                    startCamera()
                }

            btnFilm.isEnabled = true
        }
    }

    private fun stopFilming() {
        btnFilm.isEnabled = false

        lifecycleScope.launch {
            runCatching { videoRecorder?.stopAndAwaitFinalize(5000) }
                .onFailure { err -> Log.w(TAG, "Await finalize timed out/failed", err) }

            runCatching { videoRecorder?.releaseVideoGraph() }
                .onFailure { err -> Log.w(TAG, "releaseVideoGraph failed", err) }

            filming = false
            stopTimer()
            status.set("Restoring camera…")

            startCamera()
            if (toggleAuto.isChecked && !inflight) autoController.start()

            btnFilm.isEnabled = true
        }
    }

    // ==== Film timer overlay ====

    private fun startTimer() {
        timerJob?.cancel()
        val start = System.currentTimeMillis()
        timerJob = lifecycleScope.launch {
            while (isActive) {
                val sec = ((System.currentTimeMillis() - start) / 1000).toInt()
                filmTimer.text = String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60)
                delay(250)
            }
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        filmTimer.text = getString(R.string.film_timer_initial)
    }

    // ---- SpaceProbe: detect coordinate space of a RectF ----
    private fun guessSpace(r: RectF, pvW: Int, pvH: Int, model: Int = 640): String {
        val eps = 1e-3f
        val maxSide = maxOf(r.right, r.bottom)
        val minSide = minOf(r.left, r.top)
        if (maxSide <= 1f + 2 * eps && minSide >= -2 * eps) return "NORMALIZED_0_1"
        if (maxSide <= model + 2 && minSide >= -2) return "MODEL_PIXELS_0_${model}"
        if (maxSide <= maxOf(pvW, pvH) + 10 && minSide >= -10) return "PREVIEW_PIXELS"
        return "UNKNOWN"
    }

    // ---- Reflection-based extractor: works with box/boxLtrb/rect or cx,cy,w,h ----
    private fun rawRectOf(det: Any?): RectF? {
        if (det == null) return null
        val k = det::class
        // try common RectF fields
        listOf("box", "boxLtrb", "rect", "rectF").forEach { name ->
            runCatching {
                val p = k.members.firstOrNull { it.name == name } ?: return@runCatching
                val v = p.call(det)
                if (v is RectF) return v
            }
        }
        // try Java-style getters
        listOf("getBox", "getBoxLtrb", "getRect", "getRectF").forEach { name ->
            runCatching {
                val m = det.javaClass.methods.firstOrNull { it.name == name } ?: return@runCatching
                val v = m.invoke(det)
                if (v is RectF) return v
            }
        }
        // try cx,cy,w,h → RectF (assume model=640)
        val cx = readFloat(det, "cx") ?: readFloat(det, "centerX")
        val cy = readFloat(det, "cy") ?: readFloat(det, "centerY")
        val w  = readFloat(det, "w")  ?: readFloat(det, "width")
        val h  = readFloat(det, "h")  ?: readFloat(det, "height")
        if (cx != null && cy != null && w != null && h != null) {
            return cxcywhToRectF(cx, cy, w, h)
        }
        return null
    }

    private fun readFloat(any: Any, name: String): Float? {
        // property
        runCatching {
            val p = any::class.members.firstOrNull { it.name == name } ?: return@runCatching
            val v = p.call(any)
            when (v) {
                is Float -> return v
                is Double -> return v.toFloat()
                is Number -> return v.toFloat()
            }
        }
        // getter
        runCatching {
            val m = any.javaClass.methods.firstOrNull {
                it.name.equals("get${name.replaceFirstChar { c -> c.titlecase(Locale.US) }}")
            } ?: return@runCatching
            val v = m.invoke(any)
            when (v) {
                is Float -> return v
                is Double -> return v.toFloat()
                is Number -> return v.toFloat()
            }
        }
        return null
    }

    private fun cxcywhToRectF(cx: Float, cy: Float, w: Float, h: Float): RectF {
        val l = cx - w / 2f
        val t = cy - h / 2f
        val r = cx + w / 2f
        val b = cy + h / 2f
        return RectF(minOf(l, r), minOf(t, b), maxOf(l, r), maxOf(t, b))
    }

    // === Low-conf toggle ===
    private fun toggleLowConfDebugMode() {
        lowConfDebugOn = !lowConfDebugOn
        if (lowConfDebugOn) {
            curConf = 0.01f
            curIou  = 0.50f
            yoloRef?.setThresholds(conf = curConf, iou = curIou)
            processor.setFiltering(minConf = 0.01f, nmsIou = 0.50f)
            overlay.applyStyle(lowBandMax = 0.25f, midBandMax = 0.60f, strokeDp = 16f)
            status.set("Low-Conf Debug: ON (conf 1%)")
        } else {
            curConf = cfgConfDefault()
            curIou  = cfgIouDefault()
            yoloRef?.setThresholds(conf = curConf, iou = curIou)
            processor.setFiltering(minConf = 0.05f, nmsIou = 0.50f)
            overlay.applyStyle(
                lowBandMax = DEFAULT_LOW_BAND_MAX,
                midBandMax = DEFAULT_MID_BAND_MAX,
                strokeDp   = DEFAULT_STROKE_DP
            )
            status.set("Low-Conf Debug: OFF (conf ${"%.0f".format(curConf * 100)}%)")
        }
    }

    // --- helper: Surface.ROTATION_* -> degrees for logging ---
    private fun rotationToDegrees(rot: Int): Int = when (rot) {
        Surface.ROTATION_0 -> 0
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> -1
    }
}
