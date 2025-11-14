// app/src/main/java/com/example/quincyedgepaced/util/ExifWriter.kt
package com.example.quincyedgepaced.util

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.File

object ExifWriter {

    private const val TAG = "ExifWriter"
    // USER_COMMENT can get very large; keep it reasonable to avoid provider errors.
    private const val USER_COMMENT_MAX = 1024

    // -------- Public APIs (prefer Context overloads when you have one) --------

    /** Replace the whole ImageDescription with [text]. */
    fun setImageDescription(cr: ContentResolver, uri: Uri, text: String) =
        writeExifRW(cr, uri, context = null) { exif ->
            exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, text)
        }

    /** Replace the whole ImageDescription with [text]. (context-aware fallback) */
    fun setImageDescription(context: Context, uri: Uri, text: String) =
        writeExifRW(context.contentResolver, uri, context) { exif ->
            exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, text)
        }

    /** Append [text] to existing ImageDescription (space-separated). */
    fun appendImageDescription(cr: ContentResolver, uri: Uri, text: String) =
        writeExifRW(cr, uri, context = null) { exif ->
            val combined = combineSpaceSeparated(
                exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION),
                text
            )
            exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, combined)
        }

    /** Append [text] to existing ImageDescription (space-separated). (context-aware) */
    fun appendImageDescription(context: Context, uri: Uri, text: String) =
        writeExifRW(context.contentResolver, uri, context) { exif ->
            val combined = combineSpaceSeparated(
                exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION),
                text
            )
            exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, combined)
        }

    /** Replace USER_COMMENT with [text]. (truncated safely) */
    fun setUserComment(cr: ContentResolver, uri: Uri, text: String) =
        writeExifRW(cr, uri, context = null) { exif ->
            exif.setAttribute(ExifInterface.TAG_USER_COMMENT, text.take(USER_COMMENT_MAX))
        }

    /** Replace USER_COMMENT with [text]. (context-aware) */
    fun setUserComment(context: Context, uri: Uri, text: String) =
        writeExifRW(context.contentResolver, uri, context) { exif ->
            exif.setAttribute(ExifInterface.TAG_USER_COMMENT, text.take(USER_COMMENT_MAX))
        }

    /** Append to USER_COMMENT (space-separated, truncated safely). */
    fun appendUserComment(cr: ContentResolver, uri: Uri, text: String) =
        writeExifRW(cr, uri, context = null) { exif ->
            val combined = combineSpaceSeparated(
                exif.getAttribute(ExifInterface.TAG_USER_COMMENT),
                text
            ).take(USER_COMMENT_MAX)
            exif.setAttribute(ExifInterface.TAG_USER_COMMENT, combined)
        }

    /** Append to USER_COMMENT (context-aware). */
    fun appendUserComment(context: Context, uri: Uri, text: String) =
        writeExifRW(context.contentResolver, uri, context) { exif ->
            val combined = combineSpaceSeparated(
                exif.getAttribute(ExifInterface.TAG_USER_COMMENT),
                text
            ).take(USER_COMMENT_MAX)
            exif.setAttribute(ExifInterface.TAG_USER_COMMENT, combined)
        }

    /**
     * Set multiple EXIF attributes in one pass.
     * Example: setAttributes(context, uri, mapOf(ExifInterface.TAG_MAKE to "Pixel", ...))
     */
    fun setAttributes(cr: ContentResolver, uri: Uri, attrs: Map<String, String?>) =
        writeExifRW(cr, uri, context = null) { exif ->
            for ((k, v) in attrs) exif.setAttribute(k, v)
        }

    /** Context-aware version of [setAttributes]. */
    fun setAttributes(context: Context, uri: Uri, attrs: Map<String, String?>) =
        writeExifRW(context.contentResolver, uri, context) { exif ->
            for ((k, v) in attrs) exif.setAttribute(k, v)
        }

    // -------------------- internals --------------------

    private inline fun writeExifRW(
        cr: ContentResolver,
        uri: Uri,
        context: Context?,
        crossinline mutate: (ExifInterface) -> Unit
    ) {
        // Primary attempt: read-write FD (fastest, preserves original file)
        val triedRw = runCatching {
            cr.openFileDescriptor(uri, "rw")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                mutate(exif)
                exif.saveAttributes()
            } ?: error("openFileDescriptor returned null")
        }
        if (triedRw.isSuccess) return

        Log.d(TAG, "RW EXIF write failed: ${triedRw.exceptionOrNull()?.message}")

        // Fallback #1: try output stream replace with 'rwt' then 'w'
        val fallback1 = runCatching {
            // Read to memory-backed temp, mutate, then write back with outputStream
            val tmp = createTemp(context) ?: error("No context for temp fallback")
            // Read source -> tmp
            cr.openInputStream(uri)?.use { inp ->
                tmp.outputStream().use { out -> inp.copyTo(out) }
            } ?: error("openInputStream returned null")

            val exif = ExifInterface(tmp.absolutePath)
            mutate(exif)
            exif.saveAttributes()

            // Try write-back with rwt (replace) else w (truncate/replace)
            val writeOk = cr.openOutputStream(uri, "rwt")?.use { out ->
                tmp.inputStream().use { inp -> inp.copyTo(out) }
                true
            } ?: false

            if (!writeOk) {
                cr.openOutputStream(uri, "w")?.use { out ->
                    tmp.inputStream().use { inp -> inp.copyTo(out) }
                } ?: error("openOutputStream returned null for both rwt and w")
            }

            // Cleanup
            tmp.delete()
        }
        if (fallback1.isSuccess) return

        Log.w(TAG, "EXIF temp round-trip failed: ${fallback1.exceptionOrNull()?.message}")

        // Final fallback: if we can’t write back, at least don’t crash. (No EXIF changes applied.)
    }

    private fun createTemp(context: Context?): File? {
        if (context == null) return null
        val dir = File(context.cacheDir, "exif_tmp").apply { mkdirs() }
        return kotlin.runCatching { File.createTempFile("exif_", ".jpg", dir) }
            .onFailure { Log.d(TAG, "createTemp failed: ${it.message}") }
            .getOrNull()
    }

    private fun combineSpaceSeparated(existing: String?, add: String): String =
        when {
            existing.isNullOrBlank() -> add
            add.isBlank() -> existing
            else -> "$existing $add"
        }
}
