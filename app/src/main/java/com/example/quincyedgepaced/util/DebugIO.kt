package com.example.quincyedgepaced.util

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream

object DebugIO {
    fun savePng(ctx: Context, name: String, bmp: Bitmap) {
        runCatching {
            val f = File(ctx.filesDir, name)
            FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }
    }
}
