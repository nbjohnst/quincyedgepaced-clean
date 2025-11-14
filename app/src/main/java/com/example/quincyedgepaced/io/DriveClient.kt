package com.example.quincyedgepaced.io

import android.content.Context
import android.util.Log
import com.example.quincyedgepaced.auth.AuthManager
import com.google.api.services.drive.Drive
import com.google.api.services.drive.model.File
import com.google.api.services.drive.model.FileList

class DriveClient private constructor(
    private val svc: Drive
) {
    data class Id(val value: String)

    fun createOrGetFolder(parentId: Id, name: String): Id {
        findChild(parentId, name, isFolder = true)?.let { return it }
        val meta = File().apply {
            mimeType = MIME_FOLDER
            this.name = name
            parents = listOf(parentId.value)
        }
        val created = svc.files().create(meta)
            .setFields("id")
            .execute()
        return Id(created.id)
    }

    fun exists(parentId: Id, name: String): Boolean =
        findChild(parentId, name, isFolder = false) != null

    fun uploadFile(parentId: Id, name: String, mimeType: String, local: java.io.File): Id {
        // idempotent by name under parent
        findChild(parentId, name, isFolder = false)?.let { return it }

        val meta = File().apply {
            this.name = name
            this.mimeType = mimeType
            parents = listOf(parentId.value)
        }
        val media = com.google.api.client.http.FileContent(mimeType, local)
        val created = svc.files().create(meta, media)
            .setFields("id")
            .execute()
        return Id(created.id)
    }

    private fun findChild(parentId: Id, name: String, isFolder: Boolean): Id? {
        val q = buildString {
            append("'${parentId.value}' in parents and trashed = false and name = '${name.replace("'", "\\'")}' and ")
            if (isFolder) append("mimeType = '$MIME_FOLDER'") else append("mimeType != '$MIME_FOLDER'")
        }
        var pageToken: String? = null
        do {
            val req = svc.files().list()
                .setQ(q)
                .setFields("files(id), nextPageToken")
                .setSpaces("drive")
                .setPageToken(pageToken)
            val res: FileList = req.execute()
            val file = res.files?.firstOrNull()
            if (file != null) return Id(file.id)
            pageToken = res.nextPageToken
        } while (pageToken != null)
        return null
    }

    companion object {
        private const val MIME_FOLDER = "application/vnd.google-apps.folder"

        fun get(context: Context): DriveClient? {
            val svc = AuthManager.buildDriveService(context) ?: return null
            return DriveClient(svc)
        }

        val ROOT: Id = Id("root")
    }
}
