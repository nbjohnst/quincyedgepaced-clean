package com.example.quincyedgepaced.context

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest

data class YoloModelInfo(
    val modelFile: String,
    val labelsFile: String?,
    val inputWidth: Int?,
    val inputHeight: Int?,
    val nmsType: String?,
    val iou: Float?,
    val conf: Float?,
    val labelsCount: Int?,
    val sha256: String?
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("modelFile", modelFile)
        put("labelsFile", labelsFile)
        put("inputWidth", inputWidth)
        put("inputHeight", inputHeight)
        put("nms", JSONObject().apply {
            put("type", nmsType)
            put("iou", iou)
            put("conf", conf)
        })
        put("labelsCount", labelsCount)
        put("hash", sha256)
    }

    companion object {
        fun fromInspector(ctx: Context): YoloModelInfo {
            // Minimal, asset-based fallback. Swap to your real inspector later.
            val model = "yolo_quincy_fp16.tflite"
            val labels = "yolo_labels.txt"
            val hasModel = try { ctx.assets.open(model).close(); true } catch (_: Exception) { false }
            val hasLabels = try { ctx.assets.open(labels).close(); true } catch (_: Exception) { false }

            val sha = if (hasModel) {
                try {
                    ctx.assets.open(model).use { bytes ->
                        val all = bytes.readBytes()
                        val md = MessageDigest.getInstance("SHA-256")
                        md.digest(all).joinToString("") { "%02x".format(it) }
                    }
                } catch (_: Exception) { null }
            } else null

            return YoloModelInfo(
                modelFile = model,
                labelsFile = if (hasLabels) labels else null,
                inputWidth = null, inputHeight = null,
                nmsType = null, iou = null, conf = null,
                labelsCount = null,
                sha256 = sha
            )
        }
    }
}
