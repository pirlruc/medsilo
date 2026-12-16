package com.pirlruc.medsilo.data.files

import android.content.Context
import com.pirlruc.medsilo.domain.record.file.AttachmentFormat
import java.io.File

/**
 * The places the app writes file data. Only the first holds anything long-lived, and only as ciphertext. [export] is
 * the plaintext hand-off folder owned by `ExportFiles`.
 */
class StorageDirs(val attachments: File, val view: File, val capture: File, val export: File) {
    companion object {
        /** Ciphertext and the view scratch dir stay out of backups (`noBackupFilesDir`); camera temps live in the cache. */
        fun of(context: Context): StorageDirs = StorageDirs(
            File(context.noBackupFilesDir, "attachments"),
            File(context.noBackupFilesDir, "view"),
            File(context.cacheDir, "capture"),
            File(context.cacheDir, "export"),
        )
    }
}

/** File names under the attachments root: `<root>/<personId>/<attachmentId>.bin`, with `.<id>.part` while being written. */
class AttachmentPaths(private val root: File) {
    /** Person ids are letters and digits only, so they cannot climb out of [root]. */
    fun personDir(personId: String): File {
        require(personId.isNotEmpty() && personId.all(Char::isLetterOrDigit)) { "Unsafe person id." }
        return File(root, personId)
    }

    fun binFile(personId: String, attachmentId: String): File = File(personDir(personId), "${safeId(attachmentId)}$BIN")

    fun partFile(personId: String, attachmentId: String): File = File(personDir(personId), ".${safeId(attachmentId)}$PART")

    fun root(): File = root

    private fun safeId(id: String): String {
        require(AttachmentFormat.isValidId(id)) { "Unsafe attachment id." }
        return id
    }

    companion object {
        const val BIN: String = ".bin"
        const val PART: String = ".part"
    }
}
