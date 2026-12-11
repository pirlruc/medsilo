package com.pirlruc.medsilo.data.csv

import android.net.Uri

/** What reading a picked CSV file gave. Never carries the URI or the file name. */
sealed interface CsvFileResult {
    data class Text(val text: String) : CsvFileResult

    /** The file is larger than the cap. Nothing was kept. */
    data object TooLarge : CsvFileResult

    /** The provider refused, failed, or the file is not text. */
    data object Unreadable : CsvFileResult
}

/** Reads one picked file into memory, once. The file is not copied, stored, or remembered. */
interface CsvFileReader {
    suspend fun read(uri: Uri, maxBytes: Int = DEFAULT_MAX_BYTES): CsvFileResult

    companion object {
        const val DEFAULT_MAX_BYTES: Int = 8 * 1024 * 1024
    }
}
