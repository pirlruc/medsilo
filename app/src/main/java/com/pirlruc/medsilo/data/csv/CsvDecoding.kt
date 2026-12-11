package com.pirlruc.medsilo.data.csv

import java.nio.charset.Charset

/** Text decoding for a picked CSV file. */
internal object CsvDecoding {
    private val utf8Mark = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    private val utf16LeMark = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
    private val utf16BeMark = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
    private val utf16Le = Charset.forName("UTF-16LE")

    /** Decodes the first [length] bytes. A UTF-8 or UTF-16 byte order mark selects the charset and is dropped. */
    fun decode(bytes: ByteArray, length: Int): String {
        val marks = listOf(utf8Mark to Charsets.UTF_8, utf16LeMark to utf16Le, utf16BeMark to Charsets.UTF_16BE)
        val hit = marks.firstOrNull { (mark, _) -> length >= mark.size && mark.indices.all { bytes[it] == mark[it] } }
        val skip = hit?.first?.size ?: 0
        return String(bytes, skip, length - skip, hit?.second ?: Charsets.UTF_8)
    }
}
