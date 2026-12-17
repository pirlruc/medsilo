package com.pirlruc.medsilo.data.files

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.pirlruc.medsilo.runIgnoringFailure

/**
 * Turns a picker result into an [ImportSource]. The URI is read once through the resolver and then
 * dropped: no persistable permission is taken, and nothing is remembered about where the file was.
 */
class ContentImporter(private val resolver: ContentResolver) {
    fun fromUri(uri: Uri): ImportSource {
        var name: String? = null
        var size: Long? = null
        runIgnoringFailure {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0)?.let(::tidy)
                    size = if (cursor.isNull(1)) null else cursor.getLong(1)
                }
            }
        }
        return ImportSource(size, name) { runCatching { resolver.openInputStream(uri) }.getOrNull() }
    }

    private fun tidy(raw: String): String? = raw.filterNot(Char::isISOControl).trim().take(MAX_NAME).ifEmpty { null }

    private companion object {
        const val MAX_NAME = 120
    }
}
