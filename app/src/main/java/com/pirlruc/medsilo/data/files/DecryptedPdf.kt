package com.pirlruc.medsilo.data.files

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/**
 * `PdfRenderer` needs a seekable descriptor, so a PDF is decrypted once to a scratch file under
 * `view/`, opened read-only, and unlinked at once. The only handle is the returned descriptor; once
 * it is closed (or the process dies) nothing is left on disk. A failure at any chunk leaves no file.
 */
class DecryptedPdf(private val viewDir: File, private val newName: () -> String = { UUID.randomUUID().toString() }) {
    /** Read all of [plain] (which the caller closes), or null when decrypting or opening failed. */
    fun open(plain: InputStream): ParcelFileDescriptor? {
        viewDir.mkdirs()
        val file = File(viewDir, "${newName()}.pdf")
        try {
            file.outputStream().use { plain.copyTo(it) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (_: IOException) {
            return null
        } finally {
            file.delete()
        }
    }
}
