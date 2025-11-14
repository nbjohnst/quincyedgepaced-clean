package com.example.quincyedgepaced.video

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recording
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.core.content.PermissionChecker
import androidx.lifecycle.LifecycleOwner
import com.example.quincyedgepaced.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class QuincyVideoRecorder(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val preview: Preview,
    private val cameraSelector: CameraSelector,
    private val scope: CoroutineScope,
) {
    // CameraX objects
    private var recorder: Recorder? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    // State
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording

    private val _isBound = MutableStateFlow(false)
    val isBound: StateFlow<Boolean> = _isBound

    // Signals
    private val finalizeFlow = MutableSharedFlow<Uri?>(extraBufferCapacity = 1)
    val errors = MutableSharedFlow<Throwable>(extraBufferCapacity = 2)

    private val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    /** Bind a video graph (Preview + VideoCapture) to Lifecycle. Idempotent. */
    suspend fun bind(previewView: PreviewView) {
        if (_isBound.value) return
        try {
            val provider = ProcessCameraProvider.getInstance(context).await()

            preview.setSurfaceProvider(previewView.surfaceProvider)

            val qualitySelector = QualitySelector.from(
                Quality.FHD,
                FallbackStrategy.higherQualityOrLowerThan(Quality.FHD)
            )

            recorder = Recorder.Builder()
                .setQualitySelector(qualitySelector)
                .build()

            videoCapture = VideoCapture.withOutput(requireNotNull(recorder))
            provider.unbindAll()
            provider.bindToLifecycle(
                lifecycleOwner,
                cameraSelector,
                preview,
                videoCapture
            )

            _isBound.value = true
        } catch (t: Throwable) {
            // Clean partial state so a later retry works
            recorder = null
            videoCapture = null
            _isBound.value = false
            errors.tryEmit(t)
        }
    }

    /** Unbind the video graph so other graphs can bind cleanly. Idempotent. */
    suspend fun releaseVideoGraph() {
        try {
            val provider = ProcessCameraProvider.getInstance(context).await()
            provider.unbindAll()
        } catch (_: Throwable) {
            // ignore — we only need best-effort unbind
        } finally {
            recorder = null
            videoCapture = null
            _isBound.value = false
        }
    }

    /** Start recording (auto-enables audio only if permission is granted). No-op if already recording. */
    @SuppressLint("MissingPermission") // we check permission at runtime
    fun startRecording(projectTag: String = "unitizer") {
        if (_isRecording.value) return
        val vc = videoCapture ?: run {
            // Not bound yet; surface a soft error so caller can decide to bind first.
            errors.tryEmit(IllegalStateException("VideoCapture not bound"))
            return
        }

        val base = "QNY_${projectTag}_${ts.format(Date())}"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$base.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Quincy")
            }
        }
        val output = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values).build()

        var pending = vc.output.prepareRecording(context, output)
        if (hasRecordAudioPermission()) {
            pending = pending.withAudioEnabled()
        }

        recording = pending.start(ContextCompat.getMainExecutor(context)) { ev ->
            when (ev) {
                is VideoRecordEvent.Start -> _isRecording.value = true
                is VideoRecordEvent.Finalize -> {
                    _isRecording.value = false
                    val uri = ev.outputResults.outputUri
                    if (uri != Uri.EMPTY) {
                        // Write sidecar off the UI thread
                        scope.launch(Dispatchers.IO) {
                            try {
                                SidecarMetadataWriter(context).writeForUri(
                                    uri = uri,
                                    filenameBase = base,
                                    metadata = SidecarMetadataWriter.Metadata(
                                        appVersion = BuildConfig.VERSION_NAME,
                                        fps = 30,
                                        resolution = "1920x1080",
                                        lensFacing = if (cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) "BACK" else "FRONT",
                                        notes = "manual-film"
                                    )
                                )
                            } catch (t: Throwable) {
                                errors.tryEmit(t)
                            }
                        }
                    }
                    finalizeFlow.tryEmit(if (uri == Uri.EMPTY) null else uri)
                    recording = null
                }
                is VideoRecordEvent.Status -> {
                    // Could expose bytesRecorded or duration if you want
                }
                else -> Unit
            }
        }
    }

    /** Stop recording and suspend until Finalize (or timeout). Safe to call multiple times. */
    suspend fun stopAndAwaitFinalize(timeoutMs: Long = 5000): Uri? {
        try { recording?.stop() } catch (t: Throwable) { errors.tryEmit(t) }
        return withTimeoutOrNull(timeoutMs) { finalizeFlow.first() }
    }

    /** Non-suspending best-effort stop. */
    fun stopRecording() {
        try { recording?.stop() } catch (t: Throwable) { errors.tryEmit(t) }
        recording = null
    }

    private fun hasRecordAudioPermission(): Boolean {
        return PermissionChecker.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PermissionChecker.PERMISSION_GRANTED
    }
}
