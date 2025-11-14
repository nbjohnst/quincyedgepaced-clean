package com.example.quincyedgepaced.io

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.ListenableWorker.Result
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class DriveUploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val siteId    = inputData.getString(KEY_SITE_ID) ?: return fail("Missing siteId")
        val isoTs     = inputData.getString(KEY_ISO_TS) ?: return fail("Missing isoTs")
        val rawPath   = inputData.getString(KEY_RAW_PATH) ?: return fail("Missing rawPath")
        val jsonPath  = inputData.getString(KEY_JSON_PATH) ?: return fail("Missing jsonPath")
        val boxedPath = inputData.getString(KEY_BOXED_PATH)

        val raw   = File(rawPath)
        val json  = File(jsonPath)
        val boxed = boxedPath?.let { File(it) }

        if (!raw.exists() || !json.exists()) {
            val msg = "Input files missing; raw=${raw.exists()} json=${json.exists()}"
            Log.w(TAG, msg)
            return fail(msg)
        }

        if (!hasNetwork()) {
            setProgress(Data.Builder().putString("status", "No network; retrying").build())
            return Result.retry()
        }

        val drive = DriveClient.get(applicationContext)
        if (drive == null) {
            setProgress(Data.Builder().putString("status", "Drive client not ready; retrying").build())
            return Result.retry()
        }

        val day = dayFromIso(isoTs)
        val quincy      = drive.createOrGetFolder(DriveClient.ROOT, "Quincy")
        val siteFolder  = drive.createOrGetFolder(quincy, siteId)
        val dayFolder   = drive.createOrGetFolder(siteFolder, day)
        val rawFolder   = drive.createOrGetFolder(dayFolder, "raw")
        val boxedFolder = drive.createOrGetFolder(dayFolder, "boxed")
        val jsonFolder  = drive.createOrGetFolder(dayFolder, "json")

        val rawName   = "${isoTs}_raw.jpg"
        val boxedName = "${isoTs}_boxed.jpg"
        val jsonName  = "${isoTs}_event.json"

        return try {
            setProgress(Data.Builder().putString("status", "Uploading image…").build())
            if (!drive.exists(rawFolder, rawName)) {
                drive.uploadFile(rawFolder, rawName, "image/jpeg", raw)
            }

            if (boxed != null && boxed.exists()) {
                setProgress(Data.Builder().putString("status", "Uploading boxed…").build())
                if (!drive.exists(boxedFolder, boxedName)) {
                    drive.uploadFile(boxedFolder, boxedName, "image/jpeg", boxed)
                }
            }

            setProgress(Data.Builder().putString("status", "Uploading metadata…").build())
            if (!drive.exists(jsonFolder, jsonName)) {
                drive.uploadFile(jsonFolder, jsonName, "application/json", json)
            }

            cleanupLocal(json.parentFile, keepDays = 7, maxFiles = 1000)
            setProgress(Data.Builder().putString("status", "Done").build())
            Result.success()
        } catch (t: Throwable) {
            val msg = "Upload failed: ${t.message ?: t.javaClass.simpleName}"
            Log.e(TAG, msg, t)
            // surface a readable error for UI
            setProgress(Data.Builder().putString("error", msg).build())
            Result.retry()
        }
    }

    private suspend fun fail(message: String): Result {
        setProgress(Data.Builder().putString("error", message).build())
        return Result.failure(Data.Builder().putString("error", message).build())
    }

    private fun hasNetwork(): Boolean {
        val cm = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        // Require validated internet
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun dayFromIso(iso: String): String = iso.substring(0, 10)

    private fun cleanupLocal(dir: File?, keepDays: Int, maxFiles: Int) {
        if (dir == null || !dir.exists()) return
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        if (files.size <= maxFiles) return
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(keepDays.toLong())
        files.filter { it.lastModified() < cutoff }
            .take(files.size - maxFiles)
            .forEach { runCatching { it.delete() } }
    }

    companion object {
        const val TAG = "DriveUploadWorker"
        const val WORK_TAG = "drive-upload"   // observe this from UI

        private const val KEY_SITE_ID   = "siteId"
        private const val KEY_ISO_TS    = "isoTs"
        private const val KEY_JSON_PATH = "jsonPath"
        private const val KEY_RAW_PATH  = "rawPath"
        private const val KEY_BOXED_PATH = "boxedPath"

        fun enqueue(
            context: Context,
            site: String,
            isoTs: String,
            jsonPath: String,
            rawPath: String,
            boxedPath: String?,
            unmeteredOnly: Boolean = false
        ) {
            val data = Data.Builder()
                .putString(KEY_SITE_ID, site)
                .putString(KEY_ISO_TS, isoTs)
                .putString(KEY_JSON_PATH, jsonPath)
                .putString(KEY_RAW_PATH, rawPath)
                .apply { if (boxedPath != null) putString(KEY_BOXED_PATH, boxedPath) }
                .build()

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (unmeteredOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .build()

            val req = OneTimeWorkRequestBuilder<DriveUploadWorker>()
                .setInputData(data)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(WORK_TAG) // ensure UI can observe via tag
                .addTag("$WORK_TAG-$isoTs") // optional: isoTs-specific tag if you want
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                "drive-upload-$isoTs",
                ExistingWorkPolicy.KEEP,
                req
            )
        }

        fun hashOf(file: File): String = file.inputStream().use {
            val md = MessageDigest.getInstance("SHA-1")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = it.read(buf); if (n <= 0) break
                md.update(buf, 0, n)
            }
            md.digest().joinToString("") { b -> "%02x".format(b) }
        }
    }
}
