package com.example.quincyedgepaced.util

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.Charset

object Config {

    // ---- simple in-memory cache so we don't re-open assets every frame ----
    private val jsonCache = mutableMapOf<String, JSONObject?>()

    fun clearCache() = jsonCache.clear()

    private fun loadJson(ctx: Context, path: String): JSONObject? {
        return jsonCache.getOrPut(path) {
            runCatching {
                ctx.assets.open(path).use { ins ->
                    // Avoid passing a null default into optString later
                    val text = ins.readBytes().toString(Charsets.UTF_8)
                    JSONObject(text)
                }
            }.getOrNull()
        }
    }

    // ===== Raw JSON access (back-compat with your current code) =====
    fun detector(ctx: Context): JSONObject? = loadJson(ctx, "config/detector.json")
    fun ui(ctx: Context): JSONObject?       = loadJson(ctx, "config/ui.json")
    fun runtime(ctx: Context): JSONObject?  = loadJson(ctx, "config/runtime.json")

    // ===== Typed helpers (optional, non-breaking) =====

    data class DetectorCfg(
        val modelAsset: String = "quincy-unit-detector_v1_yolov8n_rfV2_640_2025-10-01_best_float16.tflite",
        val labelsAsset: String = "yolo_labels.txt",
        val confThresh: Float = 0.10f,
        val iouThresh: Float = 0.50f
    )

    data class RuntimeCfg(
        val defaultIntervalSec: Float = 1.5f
    )

    data class UiCfg(
        val strokeDp: Float = 6f,
        val lowBandMax: Float = 0.10f,
        val midBandMax: Float = 0.40f,
        val colorLow: Int = Color.RED,
        val colorMid: Int = Color.YELLOW,
        val colorHigh: Int = Color.GREEN,
        val fillAlpha: Int = 0x33,
        val dashedPatternDp: FloatArray = floatArrayOf(12f, 8f),
        val labelTextSizeSp: Float = 14f,
        val labelBgColor: Int = 0xCC000000.toInt()
    )

    fun detectorCfg(ctx: Context): DetectorCfg {
        val defaults = DetectorCfg()
        val jo = detector(ctx) ?: return defaults
        return DetectorCfg(
            modelAsset  = jo.optString("modelAsset",  defaults.modelAsset),
            labelsAsset = jo.optString("labelsAsset", defaults.labelsAsset),
            confThresh  = jo.optDouble("confThresh",  defaults.confThresh.toDouble()).toFloat(),
            iouThresh   = jo.optDouble("iouThresh",   defaults.iouThresh.toDouble()).toFloat()
        )
    }

    fun runtimeCfg(ctx: Context): RuntimeCfg {
        val defaults = RuntimeCfg()
        val jo = runtime(ctx) ?: return defaults
        return RuntimeCfg(
            defaultIntervalSec = jo.optDouble(
                "defaultIntervalSec",
                defaults.defaultIntervalSec.toDouble()
            ).toFloat()
        )
    }

    fun uiCfg(ctx: Context): UiCfg {
        val defaults = UiCfg()
        val jo = ui(ctx) ?: return defaults

        // Do NOT pass null as the fallback; use "" and treat blank as "unset".
        val sLow       = jo.optString("colorLow", "")
        val sMid       = jo.optString("colorMid", "")
        val sHigh      = jo.optString("colorHigh", "")
        val sLabelBg   = jo.optString("labelBgColor", "")

        return UiCfg(
            strokeDp        = jo.optDouble("strokeDp",     defaults.strokeDp.toDouble()).toFloat(),
            lowBandMax      = jo.optDouble("lowBandMax",   defaults.lowBandMax.toDouble()).toFloat(),
            midBandMax      = jo.optDouble("midBandMax",   defaults.midBandMax.toDouble()).toFloat(),
            colorLow        = parseColorSafe(sLow)     ?: defaults.colorLow,
            colorMid        = parseColorSafe(sMid)     ?: defaults.colorMid,
            colorHigh       = parseColorSafe(sHigh)    ?: defaults.colorHigh,
            fillAlpha       = jo.optInt("fillAlpha",       defaults.fillAlpha),
            dashedPatternDp = jo.optJSONArray("dashedPatternDp")?.toFloatArray()
                ?: defaults.dashedPatternDp,
            labelTextSizeSp = jo.optDouble("labelTextSizeSp", defaults.labelTextSizeSp.toDouble()).toFloat(),
            labelBgColor    = parseColorSafe(sLabelBg) ?: defaults.labelBgColor
        )
    }

    // ===== small utilities =====

    private fun parseColorSafe(s: String?): Int? =
        runCatching { if (s.isNullOrBlank()) null else Color.parseColor(s) }.getOrNull()

    private fun JSONArray.toFloatArray(): FloatArray {
        val out = FloatArray(length())
        for (i in 0 until length()) {
            out[i] = optDouble(i, 0.0).toFloat()
        }
        return out
    }
}

