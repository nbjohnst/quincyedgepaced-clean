package com.example.quincyedgepaced.context

import android.content.Context
import android.graphics.Bitmap
import android.provider.MediaStore
import com.example.quincyedgepaced.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

class ContextPackBuilder(
    private val ctx: Context,
    private val preset: String = "core", // or "dev"
    private val maxJsonlRows: Int = 500,
    private val maxSnippetLines: Int = 200
) {

    suspend fun build(): File = withContext(Dispatchers.IO) {
        // fresh output dir
        val outDir = File(ctx.cacheDir, "QuincyContextPack")
        outDir.deleteRecursively()
        outDir.mkdirs()

        // 1) app/build info
        writeJson(outDir, "app/build_info.json", buildInfoJson())
        writeJson(outDir, "app/settings.json", settingsJson())
        writeJson(outDir, "app/model_info.json", YoloModelInfo.fromInspector(ctx).toJson())

        // 2) telemetry
        val jsonl = telemetryFile()
        writeText(outDir, "telemetry/latest.jsonl", tailJsonl(jsonl, maxJsonlRows))
        writeText(outDir, "telemetry/rollup.csv", rollTelemetry(jsonl, 5000))

        // 3) examples (prefer Silver crop; fallback to Bronze thumbnail)
        val silver = latestSilverFile()
        if (silver != null) {
            copyFile(silver, File(outDir, "examples/silver_1.jpg"))
        } else {
            val bronzeThumb: Bitmap? = latestBronzeThumb()
            if (bronzeThumb != null) {
                saveBitmap(File(outDir, "examples/bronze_1.jpg"), bronzeThumb)
            }
        }

        // 4) code snippets (only for dev preset). If source isn’t on-device, these may be null.
        if (preset == "dev") {
            CodeSnippets.extract(ctx, "MainActivity.kt",  maxSnippetLines)?.let {
                writeText(outDir, "code/MainActivity.kt.snip", it)
            }
            CodeSnippets.extract(ctx, "DriveUploadWorker.kt", maxSnippetLines)?.let {
                writeText(outDir, "code/DriveUploadWorker.kt.snip", it)
            }
            CodeSnippets.extract(ctx, "GatingAnalyzer.kt", maxSnippetLines)?.let {
                writeText(outDir, "code/GatingAnalyzer.kt.snip", it)
            }
            CodeSnippets.extract(ctx, "YoloDetector.kt", maxSnippetLines)?.let {
                writeText(outDir, "code/YoloDetector.kt.snip", it)
            }
        }

        // 5) manifest.json
        val manifest = ContextPackManifest(
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            deviceModel = android.os.Build.MODEL,
            androidVersion = android.os.Build.VERSION.SDK_INT,
            preset = preset,
            limits = mapOf(
                "maxJsonlRows" to maxJsonlRows,
                "maxLinesPerSnippet" to maxSnippetLines
            ),
            includes = listOf(
                "build_info","settings","model_info","telemetry","examples"
            ) + if (preset == "dev") listOf("code") else emptyList()
        )
        writeJson(outDir, "manifest.json", manifest.toJson())

        // 6) zip it
        val zip = File(ctx.cacheDir, "quincy_context_pack.zip")
        zipDir(outDir, zip)
        zip
    }

    // ---- app/build info ----
    private fun buildInfoJson(): JSONObject = JSONObject().apply {
        put("package", ctx.packageName)
        put("versionName", BuildConfig.VERSION_NAME)
        put("versionCode", BuildConfig.VERSION_CODE)
        put("deviceModel", android.os.Build.MODEL)
        put("androidSdk", android.os.Build.VERSION.SDK_INT)
    }

    private fun settingsJson(): JSONObject = JSONObject().apply {
        val prefs = ctx.getSharedPreferences("quincy_prefs", Context.MODE_PRIVATE)
        put("siteId", prefs.getString("siteId", "unknown"))
        put("lineId", prefs.getString("lineId", "unknown"))
        put("facadeSide", prefs.getString("facadeSide", "UNKNOWN"))
        put("captureMode", prefs.getString("captureMode", "manual"))
        put("intervalMs", prefs.getInt("intervalMs", 1500))
        put("gateThresholds", JSONObject().apply {
            put("brightnessMin", prefs.getFloat("brightnessMin", 0.4f))
            put("sharpnessMin",  prefs.getFloat("sharpnessMin", 0.25f))
            put("motionMax",     prefs.getFloat("motionMax", 0.1f))
        })
        put("wifiOnlyUploads", prefs.getBoolean("wifiOnly", true))
    }

    // ---- telemetry helpers (inlined) ----
    private fun telemetryFile(): File {
        val f = File(ctx.filesDir, "telemetry/latest.jsonl")
        f.parentFile?.mkdirs()
        if (!f.exists()) f.writeText("")
        return f
    }

    private fun tailJsonl(file: File, maxLines: Int): String {
        if (!file.exists()) return ""
        val all = file.readLines()
        return all.takeLast(maxLines).joinToString("\n")
    }

    private fun rollTelemetry(file: File, maxLines: Int): String {
        if (!file.exists()) return ""
        val rows = file.readLines().takeLast(maxLines)
        var caps = 0; var detects = 0; var barcodes = 0
        var avgSharp = 0.0; var avgBright = 0.0; var avgMotion = 0.0
        rows.forEach { line ->
            val hasDetect = "\"detect\":true" in line
            val hasBarcode = "\"barcode_text\"" in line
            fun grab(key: String): Double {
                val v = line.substringAfter("\"$key\":", "0").substringBefore(",")
                return v.toDoubleOrNull() ?: 0.0
            }
            avgSharp += grab("sharp")
            avgBright += grab("bright")
            avgMotion += grab("motion")
            caps += 1; if (hasDetect) detects += 1; if (hasBarcode) barcodes += 1
        }
        val n = caps.coerceAtLeast(1)
        val pct = { x: Int -> (100.0 * x / n).roundToInt() }
        return buildString {
            appendLine("captures,detect_rate,barcode_rate,avg_sharp,avg_bright,avg_motion")
            append("$n,${pct(detects)}%,${pct(barcodes)}%,${(avgSharp/n)},${(avgBright/n)},${(avgMotion/n)}")
        }
    }

    // ---- example pickers (inlined) ----
    private fun latestSilverFile(): File? {
        // Point this at your real Silver directory when finalized.
        val dir = File(ctx.getExternalFilesDir(null), "Quincy/silver")
        val files = dir.listFiles()?.filter { it.isFile && it.extension.equals("jpg", true) }?.sortedBy { it.lastModified() }
        return files?.lastOrNull()
    }

    private fun latestBronzeThumb(): Bitmap? {
        val projection = arrayOf(MediaStore.Images.Media._ID)
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection, null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(0)
                @Suppress("DEPRECATION")
                return MediaStore.Images.Thumbnails.getThumbnail(
                    ctx.contentResolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null
                )
            }
        }
        return null
    }

    // ---- tiny IO helpers ----
    private fun writeJson(root: File, rel: String, obj: JSONObject) =
        writeText(root, rel, obj.toString(2))

    private fun writeText(root: File, rel: String, text: String) {
        val target = File(root, rel)
        target.parentFile?.mkdirs()
        target.writeText(text)
    }

    private fun copyFile(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        src.copyTo(dst, overwrite = true)
    }

    private fun saveBitmap(dst: File, bmp: Bitmap) {
        dst.parentFile?.mkdirs()
        dst.outputStream().use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 85, out) }
    }

    private fun zipDir(dir: File, zip: File) {
        ZipOutputStream(zip.outputStream()).use { zos ->
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                val entryName = f.relativeTo(dir).invariantSeparatorsPath
                zos.putNextEntry(ZipEntry(entryName))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }
}
