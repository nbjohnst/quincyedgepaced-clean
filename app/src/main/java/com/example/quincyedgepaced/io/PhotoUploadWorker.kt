package com.example.quincyedgepaced.io

import android.content.Context

object PhotoUploadWorker {
    fun enqueue(
        context: Context,
        site: String,
        isoTs: String,
        jsonPath: String,
        rawPath: String,
        boxedPath: String?,
        unmeteredOnly: Boolean = false   // <-- add default
    ) {
        DriveUploadWorker.enqueue(
            context = context,
            site = site,
            isoTs = isoTs,
            jsonPath = jsonPath,
            rawPath = rawPath,
            boxedPath = boxedPath,
            unmeteredOnly = unmeteredOnly
        )
    }
}
