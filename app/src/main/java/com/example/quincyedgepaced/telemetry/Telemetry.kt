package com.example.quincyedgepaced.telemetry

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object Telemetry {

    data class CaptureEvent(
        val ts: Long = System.currentTimeMillis(),
        val side: String,
        val sharp: Double? = null,
        val bright: Double? = null,
        val sceneGood: Boolean? = null,
        val gateOk: Boolean? = null,
        val unitScore: Float? = null,
        val tagScore: Float? = null,
        val unitAreaFrac: Float? = null,
        val tagAreaFrac: Float? = null,
        val tagValue: String? = null,
        val imageUri: String? = null,
        val model: String? = null,
        val evIndex: Int? = null,
        val jpegQuality: Int? = null
    ) {
        private fun isoUtc(): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(ts))

        fun csvHeader(): String = listOf(
            "ts_iso","side","sharp","bright","sceneGood","gateOk",
            "unitScore","tagScore","unitAreaFrac","tagAreaFrac",
            "tagValue","imageUri","model","ev","jpegQ"
        ).joinToString(",")

        fun toCsvRow(): String {
            fun f(v: Any?): String = when (v) {
                null -> ""
                is String -> v.replace(",", " ").trim()
                else -> v.toString()
            }
            return listOf(
                isoUtc(), side, sharp, bright, sceneGood, gateOk,
                unitScore, tagScore, unitAreaFrac, tagAreaFrac,
                tagValue, imageUri, model, evIndex, jpegQuality
            ).joinToString(",") { f(it) }
        }

        fun toJson(): String = JSONObject().apply {
            put("ts", ts)
            put("side", side)
            sharp?.let { put("sharp", it) }
            bright?.let { put("bright", it) }
            sceneGood?.let { put("sceneGood", it) }
            gateOk?.let { put("gateOk", it) }
            unitScore?.let { put("unitScore", it) }
            tagScore?.let { put("tagScore", it) }
            unitAreaFrac?.let { put("unitAreaFrac", it) }
            tagAreaFrac?.let { put("tagAreaFrac", it) }
            tagValue?.let { put("tagValue", it) }
            imageUri?.let { put("imageUri", it) }
            model?.let { put("model", it) }
            evIndex?.let { put("ev", it) }
            jpegQuality?.let { put("jpegQ", it) }
        }.toString()
    }

    private fun dir(ctx: Context): File =
        File(ctx.getExternalFilesDir(null), "telemetry").apply { if (!exists()) mkdirs() }

    private fun csvFile(ctx: Context)  = File(dir(ctx), "events.csv")
    private fun jsonlFile(ctx: Context) = File(dir(ctx), "events.jsonl")

    @Synchronized
    fun append(ctx: Context, ev: CaptureEvent) {
        // CSV
        val csv = csvFile(ctx)
        // Note: we need to check existence **before** writing to know if header is needed
        val needsHeader = !csv.exists() || csv.length() == 0L
        FileOutputStream(csv, /* append = */ true).bufferedWriter().use { w ->
            if (needsHeader) w.appendLine(ev.csvHeader())
            w.appendLine(ev.toCsvRow())
        }
        // JSONL
        val jsonl = jsonlFile(ctx)
        FileOutputStream(jsonl, true).bufferedWriter().use { w ->
            w.appendLine(ev.toJson())
        }
    }
}
