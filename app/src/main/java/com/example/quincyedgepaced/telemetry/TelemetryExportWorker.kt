package com.example.quincyedgepaced.telemetry

import android.content.Context
import android.os.Environment
import androidx.work.*
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class TelemetryExportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        val srcDir = File(app.filesDir, "telemetry")
        if (!srcDir.exists()) return Result.success()

        val dstRoot = File(app.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "quincy_export")
        if (!dstRoot.exists()) dstRoot.mkdirs()

        appendIncremental(
            src = File(srcDir, "events.csv"),
            dst = File(dstRoot, "events.csv"),
            offsetKey = "csv_offset"
        )
        appendIncremental(
            src = File(srcDir, "events.jsonl"),
            dst = File(dstRoot, "events.jsonl"),
            offsetKey = "jsonl_offset"
        )

        return Result.success()
    }

    private fun appendIncremental(src: File, dst: File, offsetKey: String) {
        if (!src.exists()) return
        val prefs = applicationContext.getSharedPreferences("telemetry_export", Context.MODE_PRIVATE)
        val last = prefs.getLong(offsetKey, 0L).coerceAtLeast(0L)
        val total = src.length()
        if (total <= last) return

        dst.parentFile?.mkdirs()
        FileInputStream(src).use { fis ->
            fis.channel.position(last)
            FileOutputStream(dst, /* append = */ true).use { fos ->
                val buf = ByteArray(64 * 1024)
                var read: Int
                while (fis.read(buf).also { read = it } > 0) {
                    fos.write(buf, 0, read)
                }
                fos.flush()
            }
        }
        prefs.edit().putLong(offsetKey, total).apply()
    }

    companion object {
        private const val UNIQUE = "telemetry-export"

        fun setEnabled(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (enabled) {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = PeriodicWorkRequestBuilder<TelemetryExportWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(constraints)
                    .build()
                wm.enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.UPDATE, req)
            } else {
                wm.cancelUniqueWork(UNIQUE)
            }
        }
    }
}
