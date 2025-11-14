package com.example.quincyedgepaced.camera

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CaptureRequest
import android.util.Log
import android.util.Rational
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.example.quincyedgepaced.util.GeometryUtils.ResolutionPreset
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Owns CameraX setup and lifecycle.
 * - Builds Preview, ImageCapture, ImageAnalysis
 * - Gating + safety wrappers for Analyzer
 * - Exposes ImageCapture for stills
 * - Shared ViewPort keeps overlay mapping stable
 * - Rotation updates without rebinding (debounced)
 * - Rebinds when PreviewView aspect changes (split-screen/orientation)
 * - Extras: lens-facing switch, tap-to-focus, optional video stabilization hint
 */
class CameraManager(
    private val activity: AppCompatActivity,
    private val previewView: PreviewView,
    private val imageAnalyzer: ImageAnalysis.Analyzer
) {
    companion object {
        private const val TAG = "CameraManager"
        private const val ROTATION_DEBOUNCE_MS = 250L
        private const val VIEWPORT_REBIND_DEBOUNCE_MS = 150L
        private const val TAP_FOCUS_AUTO_CANCEL_MS = 3000L
    }

    /** Custom exception for missing camera permission */
    class MissingCameraPermission : SecurityException("Camera permission not granted")

    /**
     * Analyzer that respects pause/resume; early-returns when disabled.
     */
    private class GatingAnalyzer(
        private val isEnabled: () -> Boolean,
        private val delegate: ImageAnalysis.Analyzer
    ) : ImageAnalysis.Analyzer {
        override fun analyze(image: ImageProxy) {
            if (!isEnabled()) {
                image.close()
                return
            }
            delegate.analyze(image)
        }
    }

    /**
     * Analyzer wrapper that guarantees ImageProxy is closed and swallows delegate exceptions.
     * IMPORTANT: The wrapped analyzer should NOT call image.close() itself.
     */
    private class SafeDelegatingAnalyzer(
        private val delegate: ImageAnalysis.Analyzer
    ) : ImageAnalysis.Analyzer {
        override fun analyze(image: ImageProxy) {
            try {
                delegate.analyze(image)
            } catch (t: Throwable) {
                Log.e(TAG, "Analyzer error", t)
            } finally {
                runCatching { image.close() }
            }
        }
    }

    /** Exposed so callers can take stills */
    var imageCapture: ImageCapture? = null
        private set

    private var camera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var imageAnalysis: ImageAnalysis? = null

    // Config knobs
    private var targetResolution: Size? = null
    private var evIndex: Int = 0
    private var torchEnabled: Boolean = false
    private var enableImageCapture: Boolean = false
    private var targetFpsRange: android.util.Range<Int>? = null
    var targetAspect: Int = AspectRatio.RATIO_16_9 // set to RATIO_4_3 if needed
    private var videoStabilization: Boolean = false
    private var lensFacing: Int = CameraSelector.LENS_FACING_BACK

    @Volatile private var analysisEnabled = true
    @Volatile private var isBinding = false

    private lateinit var cameraExecutor: ExecutorService
    private var orientationListener: OrientationEventListener? = null
    private var layoutListener: View.OnLayoutChangeListener? = null

    private var lastRotation: Int = Surface.ROTATION_0
    private var lastRotateAt: Long = 0L
    private var lastViewportAspect: Float = -1f
    private var lastViewportRebindAt: Long = 0L

    init {
        cameraExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "CameraX-Analyzer").apply { priority = Thread.NORM_PRIORITY + 1 }
        }
        // Consistent mapping with detection overlay (center-crop math)
        previewView.scaleType = PreviewView.ScaleType.FIT_CENTER
    }

    /** ---------- Public API ---------- */

    fun setResolution(preset: ResolutionPreset) {
        val n = preset.name.uppercase()
        targetResolution = when {
            "MP50" in n -> Size(8000, 6000)
            "MP24" in n -> Size(6000, 4000)
            "MP12" in n -> Size(4000, 3000)
            "MP8"  in n -> Size(3264, 2448)
            "UHD" in n || "4K" in n   -> Size(3840, 2160)
            "FHD" in n || "1080" in n -> Size(1920, 1080)
            "HD"  in n || "720"  in n -> Size(1280, 720)
            else -> null
        }
    }

    fun setImageCaptureEnabled(enabled: Boolean) {
        enableImageCapture = enabled
    }

    fun setTargetFps(fps: Int) {
        targetFpsRange = android.util.Range(fps, fps)
    }

    fun setExposure(index: Int) {
        evIndex = index
        camera?.let { cam ->
            runCatching {
                val info = cam.cameraInfo.exposureState
                if (info.isExposureCompensationSupported) {
                    val clamped = evIndex.coerceIn(
                        info.exposureCompensationRange.lower,
                        info.exposureCompensationRange.upper
                    )
                    cam.cameraControl.setExposureCompensationIndex(clamped)
                }
            }
        }
    }

    fun setTorch(enabled: Boolean) {
        torchEnabled = enabled
        runCatching { camera?.cameraControl?.enableTorch(enabled) }
    }

    /** Enable/disable a best-effort video stabilization hint (device support varies). */
    fun setVideoStabilizationEnabled(enabled: Boolean) {
        videoStabilization = enabled
        rebind()
    }

    /** Switch between back/front cameras. */
    fun setLensFacing(@CameraSelector.LensFacing facing: Int) {
        if (lensFacing == facing) return
        lensFacing = facing
        rebind()
    }

    fun pauseAnalysis() { analysisEnabled = false }
    fun resumeAnalysis() { analysisEnabled = true }
    fun isAnalysisEnabled(): Boolean = analysisEnabled

    fun setZoomRatio(ratio: Float) { runCatching { camera?.cameraControl?.setZoomRatio(ratio) } }
    fun setLinearZoom(zoom: Float) { runCatching { camera?.cameraControl?.setLinearZoom(zoom) } }
    fun getZoomState() = camera?.cameraInfo?.zoomState?.value
    fun getCameraState() = camera?.cameraInfo?.cameraState?.value

    /** Rebind camera (e.g., after toggling ImageCapture, changing FPS/aspect/lens/stabilization) */
    fun rebind(onReady: () -> Unit = {}, onError: (Throwable) -> Unit = {}) {
        previewView.post { bindCamera(onReady, onError) }
    }

    fun start(onReady: () -> Unit = {}, onError: (Throwable) -> Unit = {}) {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { onError(MissingCameraPermission()) }
            return
        }

        if (this::cameraExecutor.isInitialized && cameraExecutor.isShutdown) {
            cameraExecutor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "CameraX-Analyzer").apply { priority = Thread.NORM_PRIORITY + 1 }
            }
        }

        previewView.implementationMode = PreviewView.ImplementationMode.PERFORMANCE
        setupOrientationListener()
        watchPreviewSizeForViewport()

        previewView.post {
            val providerFuture = ProcessCameraProvider.getInstance(activity)
            providerFuture.addListener({
                val provider = runCatching { providerFuture.get() }
                    .getOrElse { e -> runCatching { onError(e) }; return@addListener }
                cameraProvider = provider
                bindCamera(onReady, onError)
            }, ContextCompat.getMainExecutor(activity))
        }
    }

    fun stop() {
        // Remove layout listener to prevent leaks
        layoutListener?.let { previewView.removeOnLayoutChangeListener(it) }
        layoutListener = null

        imageAnalysis?.clearAnalyzer()
        imageAnalysis = null

        preview = null
        imageCapture = null
        camera = null

        cameraProvider?.unbindAll()
        cameraProvider = null

        orientationListener?.disable()
        orientationListener = null

        if (!cameraExecutor.isShutdown) cameraExecutor.shutdown()
    }

    /** Final teardown - calls stop() and forcefully shuts down executor */
    fun dispose() {
        stop()
        if (!cameraExecutor.isShutdown) cameraExecutor.shutdownNow()
    }

    /**
     * Tap-to-focus (and AE) on a point in PreviewView coordinates.
     * @param x X in PreviewView pixels
     * @param y Y in PreviewView pixels
     */
    fun tapToFocus(x: Float, y: Float) {
        val cam = camera ?: return
        val factory = previewView.meteringPointFactory
        val af = factory.createPoint(x, y)
        val ae = factory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(af, FocusMeteringAction.FLAG_AF)
            .addPoint(ae, FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(TAP_FOCUS_AUTO_CANCEL_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        runCatching { cam.cameraControl.startFocusAndMetering(action) }
            .onFailure { Log.w(TAG, "tapToFocus failed", it) }
    }

    /** ---------- Internals ---------- */

    private fun bindCamera(onReady: () -> Unit = {}, onError: (Throwable) -> Unit = {}) {
        if (isBinding) return
        isBinding = true

        try {
            val provider = cameraProvider ?: return
            val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
            lastRotation = rotation

            // Initialize first aspect to avoid immediate extra rebind
            if (lastViewportAspect < 0f && previewView.width > 0 && previewView.height > 0) {
                lastViewportAspect = previewView.width.toFloat() / previewView.height
            }

            // --- Preview ---
            val pBuilder = Preview.Builder()
                .setTargetRotation(rotation)
                .setTargetAspectRatio(targetAspect)

            // Stabilization hint (best-effort; not guaranteed)
            if (videoStabilization) {
                runCatching {
                    Camera2Interop.Extender(pBuilder).apply {
                        // Prefer control video stabilization; fallback to lens OIS if applicable
                        setCaptureRequestOption(
                            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                        )
                    }
                }.onFailure { Log.w(TAG, "Video stabilization hint not supported on Preview", it) }
            }

            targetFpsRange?.let { fpsRange ->
                runCatching {
                    Camera2Interop.Extender(pBuilder).apply {
                        setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                        setCaptureRequestOption(
                            CaptureRequest.CONTROL_AF_MODE,
                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                        )
                    }
                }.onFailure { Log.w(TAG, "Preview FPS/AF hints not supported", it) }
            }

            preview = pBuilder.build().also { it.setSurfaceProvider(previewView.surfaceProvider) }

            // --- ImageCapture (optional stills) ---
            val imageCaptureUseCase = if (enableImageCapture) {
                val icBuilder = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                    .setTargetRotation(rotation)

                targetResolution?.let { icBuilder.setTargetResolution(it) }
                icBuilder.build().also { imageCapture = it }
            } else {
                imageCapture = null
                null
            }

            // --- ImageAnalysis (real-time pipeline) ---
            val analysisBuilder = ImageAnalysis.Builder()
                .setTargetRotation(rotation)
                .setTargetAspectRatio(targetAspect)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .setOutputImageRotationEnabled(true)

            if (videoStabilization) {
                runCatching {
                    Camera2Interop.Extender(analysisBuilder).apply {
                        setCaptureRequestOption(
                            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                        )
                    }
                }.onFailure { Log.w(TAG, "Video stabilization hint not supported on Analysis", it) }
            }

            targetFpsRange?.let { fpsRange ->
                runCatching {
                    Camera2Interop.Extender(analysisBuilder).apply {
                        setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                        setCaptureRequestOption(
                            CaptureRequest.CONTROL_AF_MODE,
                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                        )
                    }
                }.onFailure { Log.w(TAG, "Analysis FPS/AF hints not supported: $fpsRange", it) }
            }

            imageAnalysis = analysisBuilder.build().also {
                it.setAnalyzer(
                    cameraExecutor,
                    GatingAnalyzer(::isAnalysisEnabled, SafeDelegatingAnalyzer(imageAnalyzer))
                )
            }

            // --- ViewPort (shared across use cases) ---
            val viewPort = if (previewView.width > 0 && previewView.height > 0) {
                ViewPort.Builder(Rational(previewView.width, previewView.height), rotation).build()
            } else {
                ViewPort.Builder(Rational(16, 9), rotation).build()
            }

            // --- Bind all use cases with shared ViewPort ---
            val groupBuilder = UseCaseGroup.Builder()
                .addUseCase(preview!!)
                .addUseCase(imageAnalysis!!)

            imageCaptureUseCase?.let { groupBuilder.addUseCase(it) }

            val group = groupBuilder.setViewPort(viewPort).build()

            provider.unbindAll()

            val selector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()

            try {
                camera = provider.bindToLifecycle(activity, selector, group)
            } catch (t: Throwable) {
                if (t is CameraUnavailableException) {
                    Log.e(TAG, "Camera unavailable (in use or service down).", t)
                }
                throw t
            }

            // Apply requested EV & torch after binding
            setExposure(evIndex)
            if (torchEnabled) setTorch(true)

            // Diagnostics
            val zs = camera?.cameraInfo?.zoomState?.value
            Log.i(
                TAG,
                "bind ok: lens=${if (lensFacing==CameraSelector.LENS_FACING_BACK) "back" else "front"}, " +
                        "useCases=${group.useCases.size}, fps=${targetFpsRange ?: "auto"}, " +
                        "rot=$rotation, aspect=$lastViewportAspect, " +
                        "zoom=[${zs?.minZoomRatio}..${zs?.maxZoomRatio}], " +
                        "torch=$torchEnabled, stab=$videoStabilization"
            )

            onReady()
        } catch (t: Throwable) {
            Log.e(TAG, "bindToLifecycle failed", t)
            runCatching { onError(t) }
        } finally {
            isBinding = false
        }
    }

    private fun applyRotation(rotation: Int) {
        previewView.post {
            imageCapture?.targetRotation = rotation
            imageAnalysis?.targetRotation = rotation
            preview?.targetRotation = rotation
        }
    }

    private fun setupOrientationListener() {
        orientationListener?.disable()
        orientationListener = object : OrientationEventListener(activity) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val rotation = when (orientation) {
                    in 45..134  -> Surface.ROTATION_90
                    in 135..224 -> Surface.ROTATION_180
                    in 225..314 -> Surface.ROTATION_270
                    else        -> Surface.ROTATION_0
                }
                val now = System.currentTimeMillis()
                if (rotation != lastRotation && now - lastRotateAt > ROTATION_DEBOUNCE_MS) {
                    lastRotateAt = now
                    lastRotation = rotation
                    applyRotation(rotation)
                }
            }
        }.also { it.enable() }
    }

    private fun watchPreviewSizeForViewport() {
        // Remove any existing listener first
        layoutListener?.let { previewView.removeOnLayoutChangeListener(it) }

        layoutListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val w = v.width
            val h = v.height
            if (w > 0 && h > 0) {
                val aspect = w.toFloat() / h
                if (lastViewportAspect < 0 || kotlin.math.abs(aspect - lastViewportAspect) > 0.02f) {
                    lastViewportAspect = aspect
                    val now = System.currentTimeMillis()
                    if (now - lastViewportRebindAt > VIEWPORT_REBIND_DEBOUNCE_MS) {
                        lastViewportRebindAt = now
                        previewView.post { bindCamera() }
                    }
                }
            }
        }.also { previewView.addOnLayoutChangeListener(it) }
    }
}
