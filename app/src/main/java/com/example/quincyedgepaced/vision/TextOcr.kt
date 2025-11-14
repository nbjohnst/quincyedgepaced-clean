package com.example.quincyedgepaced.vision

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object TextOcr {
    private val client by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /** Blocking (with timeout) OCR; call from a background thread. */
    fun recognize(bitmap: Bitmap, rotation: Int = 0, timeoutMs: Long = 2000): String? {
        val image = InputImage.fromBitmap(bitmap, rotation)
        val latch = CountDownLatch(1)
        var out: String? = null
        client.process(image)
            .addOnSuccessListener { result ->
                val bestLine = result.text
 		   .lines()
   		 .map { it.trim() }
   		 .filter { it.isNotEmpty() }
   		 .maxByOrNull { it.length }

                out = bestLine
            }
            .addOnFailureListener { /* ignore */ }
            .addOnCompleteListener { latch.countDown() }

        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return out
    }
}
