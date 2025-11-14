package com.example.quincyedgepaced.video

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import org.json.JSONObject

class SidecarMetadataWriter(private val context: Context) {
    data class Metadata(
        val appVersion: String,
        val fps: Int,
        val resolution: String,
        val lensFacing: String,
        val notes: String? = null
    )

    fun writeForUri(uri: Uri, filenameBase: String, metadata: Metadata) {
        val json = JSONObject().apply {
            put("appVersion", metadata.appVersion)
            put("fps", metadata.fps)
            put("resolution", metadata.resolution)
            put("lensFacing", metadata.lensFacing)
            metadata.notes?.let { put("notes", it) }
        }.toString()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "$filenameBase.json")
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, "Movies/Quincy")
            }
            val out = context.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
            )
            out?.let { uriOut ->
                context.contentResolver.openOutputStream(uriOut)?.use { it.write(json.toByteArray()) }
            }
        } else {
            context.openFileOutput("$filenameBase.json", Context.MODE_PRIVATE)
                .use { it.write(json.toByteArray()) }
        }
    }
}
