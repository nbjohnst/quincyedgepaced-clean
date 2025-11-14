// app/src/main/java/com/example/quincyedgepaced/util/PostProcessingHandler.kt
package com.example.quincyedgepaced.util

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.WorkerThread
import com.example.quincyedgepaced.model.FacadeSide
import com.example.quincyedgepaced.telemetry.Telemetry
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

object PostProcessingHandler {

    private const val TAG = "PostProcessing"

    data class Inputs(
        val imageUri: Uri,
        val side: FacadeSide,
        val deviceId: String,
        val siteId: String,
        val modelFile: String,
        val evIndex: Int,
        // optional telemetry-ish fields (fill what you have)
        val unitScore: Float? = null,
        val tagScore: Float? = null,
        val tagValue: String? = null,
        val gateOk: Boolean = false,
        val unitAreaFrac: Float? = null,
        val tagAreaFrac: Float? = null,
        val sharpness: Double? = null,
        val brightness: Double? = null
    )

    @WorkerThread
    fun handle(ctx: Context, inp: Inputs) {
        val tsIso = SimpleDateFormat("yyyy-MM-dd'T'HH-mm-ss'Z'", Locale.US)
            .format(System.currentTimeMillis())

        val outDir = File(ctx.getExternalFilesDir(null), "QuincyTelemetry")
        if (!outDir.exists() && !outDir.mkdirs()) {
            Log.w(TAG, "Failed to create output dir: ${outDir.absolutePath}")
        }

        val rawFile = File(outDir, "${tsIso}_raw.jpg")
        val metaFile = File(outDir, "${tsIso}_event.json")

        // 1) Write EXIF description onto the MediaStore image itself (best-effort)
        val exifDesc = buildString {
            append("Facade=${inp.side.name}; model=${inp.modelFile}; EV=${inp.evIndex}; ")
            append("Q=${inp.sharpness ?: -1.0}; Y=${inp.brightness ?: -1.0}")
        }
        ExifWriter.appendImageDescription(ctx.contentResolver, inp.imageUri, exifDesc)

        // 2) Copy the JPEG out to our app folder (artifact bundle)
        copyFromUri(ctx.contentResolver, inp.imageUri, rawFile)

        // 3) JSON metadata (keep it simple and schema-stable)
        val meta = mapOf(
            "iso" to tsIso,
            "side" to inp.side.name,
            "deviceId" to inp.deviceId,
            "siteId" to inp.siteId,
            "model" to inp.modelFile,
            "evIndex" to inp.evIndex,
            "gateOk" to inp.gateOk,
            "unitScore" to inp.unitScore,
            "tagScore" to inp.tagScore,
            "tagValue" to inp.tagValue,
            "unitAreaFrac" to inp.unitAreaFrac,
            "tagAreaFrac" to inp.tagAreaFrac,
            "sharpness" to inp.sharpness,
            "brightness" to inp.brightness,
            "originalUri" to inp.imageUri.toString(),
            "copiedPath" to rawFile.absolutePath
        )
        runCatching { metaFile.writeText(jsonOf(meta)) }
            .onFailure { Log.w(TAG, "Write meta failed: ${it.message}") }

        // 4) Append telemetry row (non-fatal if it fails)
        runCatching {
            Telemetry.append(
                ctx,
                Telemetry.CaptureEvent(
                    side = inp.side.name,
                    sharp = inp.sharpness ?: 0.0,
                    bright = inp.brightness ?: 0.0,
                    sceneGood = true,
                    gateOk = inp.gateOk,
                    unitScore = inp.unitScore,
                    tagScore = inp.tagScore,
                    unitAreaFrac = inp.unitAreaFrac,
                    tagAreaFrac = inp.tagAreaFrac,
                    tagValue = inp.tagValue,
                    imageUri = inp.imageUri.toString(),
                    model = inp.modelFile,
                    evIndex = inp.evIndex,
                    jpegQuality = 95 // adjust if you start tracking it elsewhere
                )
            )
        }.onFailure { Log.w(TAG, "Telemetry append failed: ${it.message}") }

        // 5) (Removed) Drive upload enqueue — no network uploads here
    }

    // ---- helpers ----
    private fun copyFromUri(cr: ContentResolver, uri: Uri, dst: File) {
        runCatching {
            cr.openInputStream(uri)?.use { inp ->
                dst.outputStream().use { out -> inp.copyTo(out) }
            } ?: Log.w(TAG, "openInputStream() returned null for $uri")
        }.onFailure { Log.w(TAG, "copyFromUri failed: ${it.message}") }
    }

    private fun jsonOf(map: Map<String, Any?>): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        fun v(x: Any?) = when (x) {
            null -> "null"
            is Number, is Boolean -> x.toString()
            else -> "\"${esc(x.toString())}\""
        }
        return buildString {
            append('{')
            var first = true
            for ((k, x) in map) {
                if (!first) append(',')
                first = false
                append('"').append(esc(k)).append('"').append(':').append(v(x))
            }
            append('}')
        }
    }
}
