package com.example.quincyedgepaced

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.net.Uri
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage

data class BarcodeResult(
    val value: String?,
    val box: Rect?,
    val corners: Array<Point>?
)

object LocalBarcode {
    fun scanWithBox(
        context: Context,
        uri: Uri,
        onResult: (BarcodeResult) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        try {
            val img = InputImage.fromFilePath(context, uri)
            val opts = BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
                .build()
            val client = BarcodeScanning.getClient(opts)
            client.process(img)
                .addOnSuccessListener { list ->
                    if (list.isNullOrEmpty()) {
                        onResult(BarcodeResult(null, null, null)); return@addOnSuccessListener
                    }
                    // choose largest area
                    var best: Barcode? = null
                    var bestArea = -1L
                    for (b in list) {
                        val r = b.boundingBox ?: continue
                        val a = r.width().toLong() * r.height().toLong()
                        if (a > bestArea) { bestArea = a; best = b }
                    }
                    val b = best ?: list[0]
                    onResult(BarcodeResult(b.rawValue, b.boundingBox, b.cornerPoints))
                }
                .addOnFailureListener(onError)
        } catch (t: Throwable) {
            onError(t)
        }
    }

    // Backwards compat (returns only value)
    fun scan(
        context: Context,
        uri: Uri,
        onResult: (String?) -> Unit,
        onError: (Throwable) -> Unit
    ) = scanWithBox(context, uri, { onResult(it.value) }, onError)
}
