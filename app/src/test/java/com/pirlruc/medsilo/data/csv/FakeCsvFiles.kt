package com.pirlruc.medsilo.data.csv

import android.net.Uri

/** A scripted [CsvFileReader]. [reads] holds the `maxBytes` of each call; it never keeps the URI. */
class FakeCsvFiles(var result: CsvFileResult = CsvFileResult.Unreadable) : CsvFileReader {
    val reads = mutableListOf<Int>()

    override suspend fun read(uri: Uri, maxBytes: Int): CsvFileResult {
        reads += maxBytes
        return result
    }
}
