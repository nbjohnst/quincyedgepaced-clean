package com.example.quincyedgepaced.io

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

object TelemetryLogger {
    private val tsFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)

    fun logCapture(
        context: Context,
        uri: Uri,
        side: String,
        sharp: Double,
        bright: Double,
        areaFrac: Double,
        skew: Double,
        auto: Boolean,
        intervalMs: Long,
        barcodeText: String?
    ) {
        runCatching {
            val dir = File(context.filesDir, "telemetry").apply { mkdirs() }
            val file = File(dir, "captures.jsonl")
            val j = JSONObject().apply {
                put("ts", tsFmt.format(System.currentTimeMillis()))
                put("uri", uri.toString())
                put("side", side)
                put("sharp", sharp)
                put("bright", bright)
                put("barcodeArea", areaFrac)
                put("barcodeSkew", skew)
                put("auto", auto)
                put("intervalMs", intervalMs)
                if (!barcodeText.isNullOrBlank()) put("barcode", barcodeText)
            }
            file.appendText(j.toString() + "\n")
        }
    }
}
