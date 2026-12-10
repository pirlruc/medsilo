package com.pirlruc.medsilo.data.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.util.UUID

/**
 * Camera hand-off. The camera app writes a photo into a file under `cache/capture/` that only it
 * can reach through a one-off [FileProvider] grant. The photo is then encrypted, the grant revoked,
 * and the temp file deleted. The app does not hold the CAMERA permission.
 */
class CaptureFiles(private val context: Context, private val dir: File, private val authority: String = "${context.packageName}.captures") {
    /** A file the camera should write to, and the content URI to give it. */
    class Target(val file: File, val uri: Uri)

    fun newTarget(): Target {
        dir.mkdirs()
        val file = File(dir, "${UUID.randomUUID()}.jpg")
        file.createNewFile()
        return Target(file, FileProvider.getUriForFile(context, authority, file))
    }

    /** The captured photo as an import source, or one that cannot be opened when the camera wrote nothing. */
    fun source(target: Target): ImportSource {
        val size = target.file.length()
        return ImportSource(size, null) { runCatching { FileInputStream(target.file) }.getOrNull() }
    }

    /** Revoke the camera's access and delete the temp file, whether the import worked or not. */
    fun finish(target: Target) {
        context.revokeUriPermission(target.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        target.file.delete()
    }
}
