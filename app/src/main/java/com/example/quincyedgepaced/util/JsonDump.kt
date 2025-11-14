package com.example.quincyedgepaced.util

import android.content.Context
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Append tiny JSONL lines to the app's files dir (under /files/logs).
 * Safe to call from analyzer/worker threads.
 */
object JsonDump {
    private const val TAG = "JsonDump"
    private const val ROTATE_BYTES = 5 * 1024 * 1024 // ~5 MB

    /**
     * Appends `line` + '\n' to /data/data/<pkg>/files/logs/<name>.
     * Creates the logs/ folder on first use. Rotates when file > ~5MB.
     *
     * Typical use: JsonDump.append(ctx, "frames.jsonl", frameTraceJson)
     */
    fun append(ctx: Context, name: String, line: String) {
        if (!DevFlags.DUMP_JSON) return
        try {
            val dir = File(ctx.filesDir, "logs").apply { mkdirs() }
            val file = File(dir, name)
            rotateIfNeeded(file)
            FileWriter(file, /* append = */ true).use { fw ->
                fw.append(line).append('\n')
            }
        } catch (t: Throwable) {
            // Never let logging crash the pipeline
            QLog.w(TAG) { "append failed: ${t.message}" }
        }
    }

    private fun rotateIfNeeded(file: File) {
        try {
            if (!file.exists() || file.length() < ROTATE_BYTES) return
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val rotated = File(
                file.parentFile ?: return,
                file.nameWithoutExtension + "_$stamp." + file.extension.ifEmpty { "jsonl" }
            )
            // Best-effort rotate; ignore failures.
            if (rotated.exists()) rotated.delete()
            file.renameTo(rotated)
        } catch (_: Throwable) {
            // ignore — rotation is best-effort
        }
    }
}
