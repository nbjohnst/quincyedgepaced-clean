package com.example.quincyedgepaced.ml

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode // <-- correct package
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object BarcodeReader {

    private const val TAG = "Quincy"

    // Keep ML Kit details internal. We return our own lightweight Code model.
    data class Code(val rawValue: String)

    private val scanner by lazy {
        val opts = BarcodeScannerOptions.Builder()
            // You can restrict formats for speed if you want:
            // .setBarcodeFormats(Barcode.FORMAT_QR_CODE, Barcode.FORMAT_CODE_128)
            .build()
        BarcodeScanning.getClient(opts)
    }

    /**
     * Synchronously scan the given bitmap for barcodes.
     * We pass rotation=0 because our ROI bitmap is already upright.
     */
    fun scanBlocking(bmp: Bitmap, timeoutMs: Long = 900): List<Code> {
        val image = try {
            InputImage.fromBitmap(bmp, /* rotationDegrees = */ 0)
        } catch (t: Throwable) {
            Log.e(TAG, "BarcodeReader: failed to create InputImage", t)
            return emptyList()
        }

        var out: List<Code> = emptyList()
        val latch = CountDownLatch(1)

        scanner.process(image)
            .addOnSuccessListener { codes ->
                out = codes.mapNotNull { c ->
                    val v = c.rawValue
                    if (v.isNullOrBlank()) null else Code(v)
                }
                latch.countDown()
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "BarcodeReader: scan failed: ${e.message}")
                latch.countDown()
            }

        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return out
    }
}
