package com.example.quincyedgepaced.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream
import android.graphics.Matrix

/**
 * Fast YUV_420_888 ➜ ARGB_8888 Bitmap conversion with rotation applied.
 * Uses NV21 via YuvImage (no RenderScript).
 */
object ImageProxyToBitmap {

    @OptIn(ExperimentalGetImage::class)
    fun toBitmap(imageProxy: ImageProxy): Bitmap {
        val image = imageProxy.image ?: error("Null Image")

        // Pull planes
        val yBuffer = image.planes[0].buffer
        val uBuffer = image.planes[1].buffer
        val vBuffer = image.planes[2].buffer

        val ySize = yBuffer.remaining()
        val uSize = uBuffer.remaining()
        val vSize = vBuffer.remaining()

        // NV21 = Y + V + U
        val nv21 = ByteArray(ySize + uSize + vSize)
        yBuffer.get(nv21, 0, ySize)
        vBuffer.get(nv21, ySize, vSize)
        uBuffer.get(nv21, ySize + vSize, uSize)

        // Encode to JPEG, then decode to Bitmap
        val yuvImage = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
        val out = ByteArrayOutputStream()
        yuvImage.compressToJpeg(Rect(0, 0, image.width, image.height), 95, out)
        val jpegBytes = out.toByteArray()
        val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)

        // Apply camera rotation
        val rotation = imageProxy.imageInfo.rotationDegrees.toFloat()
        if (rotation == 0f) return bmp

        val m = Matrix().apply {
            postRotate(rotation, bmp.width / 2f, bmp.height / 2f)
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }
}
