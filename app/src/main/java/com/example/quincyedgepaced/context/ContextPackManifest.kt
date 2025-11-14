package com.example.quincyedgepaced.context

import org.json.JSONObject
import java.time.Instant

data class ContextPackManifest(
    val packVersion: Int = 1,
    val createdAt: String = Instant.now().toString(),
    val appVersionName: String,
    val appVersionCode: Int,
    val deviceModel: String,
    val androidVersion: Int,
    val preset: String,                  // "core" or "dev"
    val limits: Map<String, Any>,        // e.g., { "maxJsonlRows": 500, "maxLinesPerSnippet": 200 }
    val includes: List<String>           // logical entries included
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("packVersion", packVersion)
        put("createdAt", createdAt)
        put("appVersionName", appVersionName)
        put("appVersionCode", appVersionCode)
        put("deviceModel", deviceModel)
        put("androidVersion", androidVersion)
        put("preset", preset)
        put("limits", JSONObject(limits))
        put("includes", includes)
    }
}
