// app/src/main/java/com/example/quincyedgepaced/camera/ImageCaptureHandler.kt
package com.example.quincyedgepaced.camera

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.quincyedgepaced.model.FacadeSide
import com.example.quincyedgepaced.ui.StatusManager
import com.example.quincyedgepaced.util.PostProcessingHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Handles image capture and post-processing:
 *  - optional flash/haptic
 *  - save to MediaStore
 *  - EXIF + artifacts + JSON (no Drive)
 *
 * Two ways to use it:
 *  1) call capture(params)  → does capture + post-processing
 *  2) call handle(context, inputs) after you already have a saved Uri
 */
object ImageCaptureHandler {

    // ---------- Public: End-to-end capture ----------
    data class Params(
        val context: Context,                 // used for main executor & resources
        val contentResolver: ContentResolver,
        val imageCapture: ImageCapture,
        val lifecycleOwner: LifecycleOwner,
        val flashView: View?,                 // view with id=flash_overlay (optional)
        val status: StatusManager,
        val selectedSide: FacadeSide,
        val deviceId: String,
        val siteId: String,
        val modelFile: String,
        val evIndex: Int,
        // Optional telemetry (pipe in when you expose from DetectionProcessor)
        val gateOk: Boolean = false,
        val unitScore: Float? = null,
        val tagScore: Float? = null,
        val tagValue: String? = null,
        val unitAreaFrac: Float? = null,
        val tagAreaFrac: Float? = null,
        val sharpness: Double? = null,
        val brightness: Double? = null,
        // Hooks back into Activity state
        val setInflight: (Boolean) -> Unit,
        val scheduleNext: () -> Unit
    )

    fun capture(p: Params) {
        // prevent duplicate work
        p.setInflight(true)
        p.status.set("Capturing…")

        // UX affordances (optional)
        p.flashView?.let { v ->
            v.visibility = View.VISIBLE
            v.postDelayed({ v.visibility = View.GONE }, 120L)
            v.rootView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .format(System.currentTimeMillis())
        val displayName = "silver_${p.selectedSide.name.lowercase(Locale.US)}_$timestamp"

        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/QuincyTelemetry")
            }
        }

        val output = ImageCapture.OutputFileOptions.Builder(
            p.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            contentValues
        ).build()

        p.imageCapture.takePicture(
            output,
            ContextCompat.getMainExecutor(p.context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onError(exc: ImageCaptureException) {
                    p.status.set("Capture error")
                    p.setInflight(false)
                    p.scheduleNext()
                }

                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    p.status.set("Saved")
                    val uri = result.savedUri

                    p.lifecycleOwner.lifecycleScope.launch {
                        runCatching {
                            if (uri != null) {
                                // heavy I/O in background
                                withContext(Dispatchers.IO) {
                                    PostProcessingHandler.handle(
                                        ctx = p.context,
                                        inp = PostProcessingHandler.Inputs(
                                            imageUri = uri,
                                            side = p.selectedSide,
                                            deviceId = p.deviceId,
                                            siteId = p.siteId,
                                            modelFile = p.modelFile,
                                            evIndex = p.evIndex,
                                            gateOk = p.gateOk,
                                            unitScore = p.unitScore,
                                            tagScore = p.tagScore,
                                            tagValue = p.tagValue,
                                            unitAreaFrac = p.unitAreaFrac,
                                            tagAreaFrac = p.tagAreaFrac,
                                            sharpness = p.sharpness,
                                            brightness = p.brightness
                                        )
                                    )
                                }
                            }
                        }.onFailure {
                            // non-fatal; continue flow
                        }
                        // back on Main by virtue of lifecycleScope
                        p.setInflight(false)
                        p.scheduleNext()
                    }
                }
            }
        )
    }

    // ---------- Public: Post-processing only ----------
    fun handle(
        context: Context,
        inputs: PostProcessingHandler.Inputs
    ) {
        PostProcessingHandler.handle(ctx = context, inp = inputs)
    }
}
