package com.example.quincyedgepaced.ocr

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

object TextFallback {

    private val client by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    fun readIdFromBitmap(
        bmp: Bitmap,
        onResult: (String?) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        try {
            val img = InputImage.fromBitmap(bmp, 0)
            client.process(img)
                .addOnSuccessListener { txt ->
                    val all = txt.text ?: ""
                    // Pick the longest A–Z/0–9 token (>= 6 chars) as a simple ID heuristic
                    val regex = Regex("[A-Z0-9\\-]{6,}", RegexOption.IGNORE_CASE)
                    val cand = regex.findAll(all)
                        .map { it.value.trim() }
                        .sortedByDescending { it.length }
                        .firstOrNull()
                    onResult(cand)
                }
                .addOnFailureListener(onError)
        } catch (t: Throwable) {
            onError(t)
        }
    }
}
