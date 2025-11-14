package com.example.quincyedgepaced.context

import android.content.Context
import java.io.File

object CodeSnippets {
    // Naive: search app src dir for fileName and clip first maxLines lines, or around anchors.
    fun extract(ctx: Context, fileName: String, maxLines: Int): String? {
        val root = File(ctx.filesDir, "..").canonicalFile // adjust if you store a known project mirror
        val matches = root.walkTopDown()
            .filter { it.isFile && it.name == fileName && it.path.contains("src/main") }
            .toList()
        val file = matches.firstOrNull() ?: return null
        val lines = file.readLines()
        return if (lines.size <= maxLines) lines.joinToString("\n")
        else lines.take(maxLines).joinToString("\n") + "\n// …snipped…"
    }
}
