package com.example.quincyedgepaced.camera

import android.content.Context
import android.util.Log
import android.view.Surface
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.util.concurrent.Executor

class CaptureController(private val context: Context) {

    private var imageCapture: ImageCapture? = null
    private var cameraProvider: ProcessCameraProvider? = null

    /** Bind Preview + ImageCapture (+ optional ImageAnalysis) to the lifecycle */
    fun bind(
        owner: LifecycleOwner,
        previewView: PreviewView,
        analysis: ImageAnalysis? = null
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = future.get()
            cameraProvider = provider

            val selector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setAllowedResolutionMode(
                    ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                )
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(selector)
                .build().also { it.setSurfaceProvider(previewView.surfaceProvider) }

            imageCapture = ImageCapture.Builder()
                .setResolutionSelector(selector)
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setTargetRotation(previewView.display?.rotation ?: Surface.ROTATION_0)
                .build()

            try {
                provider.unbindAll()
                if (analysis != null) {
                    provider.bindToLifecycle(
                        owner,
                        androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageCapture,
                        analysis
                    )
                } else {
                    provider.bindToLifecycle(
                        owner,
                        androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageCapture
                    )
                }
            } catch (e: Exception) {
                Log.e("CaptureController", "bind failed", e)
            }
        }, mainExecutor())
    }

    /** Take a photo to [outFile] using the bound ImageCapture. */
    fun takePicture(
        outFile: File,
        onSaved: (File) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        val ic = imageCapture ?: return onError(IllegalStateException("ImageCapture not ready"))
        val opts = ImageCapture.OutputFileOptions.Builder(outFile).build()
        ic.takePicture(opts, mainExecutor(), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                onSaved(outFile)
            }
            override fun onError(exception: ImageCaptureException) {
                onError(exception)
            }
        })
    }

    private fun mainExecutor(): Executor = ContextCompat.getMainExecutor(context)
}
