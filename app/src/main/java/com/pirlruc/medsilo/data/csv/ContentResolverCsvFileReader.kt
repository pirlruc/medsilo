package com.pirlruc.medsilo.data.csv

import android.content.ContentResolver
import android.net.Uri
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Reads at most [CsvFileReader.read]'s `maxBytes` + 1 bytes in 64 KiB chunks, never `readBytes()`, and zeroes the
 * buffer once the text is decoded. The decode is UTF-8 or UTF-16 by byte order mark, otherwise UTF-8 with replacement.
 */
class ContentResolverCsvFileReader(private val resolver: ContentResolver, private val io: CoroutineDispatcher = Dispatchers.IO) :
    CsvFileReader {
    override suspend fun read(uri: Uri, maxBytes: Int): CsvFileResult = withContext(io) {
        val buffer = ByteArray(maxBytes + 1)
        try {
            val length = fill(uri, buffer)
            when {
                length < 0 -> CsvFileResult.Unreadable
                length > maxBytes -> CsvFileResult.TooLarge
                else -> CsvFileResult.Text(CsvDecoding.decode(buffer, length))
            }
        } finally {
            buffer.fill(0)
        }
    }

    /** The byte count read into [buffer] (at most its size), or -1 when the file cannot be opened or read. */
    private suspend fun fill(uri: Uri, buffer: ByteArray): Int = try {
        val stream: InputStream? = resolver.openInputStream(uri)
        if (stream == null) -1 else stream.use { drain(it, buffer) }
    } catch (_: IOException) {
        -1
    } catch (_: SecurityException) {
        -1
    } catch (_: IllegalStateException) {
        -1
    } catch (_: IllegalArgumentException) {
        -1 // a provider that does not know the URI
    } catch (_: UnsupportedOperationException) {
        -1
    }

    private suspend fun drain(input: InputStream, buffer: ByteArray): Int {
        var length = 0
        while (length < buffer.size) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer, length, minOf(CHUNK, buffer.size - length))
            if (count < 0) break
            length += count
        }
        return length
    }

    private companion object {
        const val CHUNK = 64 * 1024
    }
}
