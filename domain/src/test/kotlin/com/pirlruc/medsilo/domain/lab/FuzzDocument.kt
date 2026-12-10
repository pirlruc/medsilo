package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.parse.OcrBox
import com.pirlruc.medsilo.domain.lab.parse.OcrDocument
import com.pirlruc.medsilo.domain.lab.parse.OcrLine
import com.pirlruc.medsilo.domain.lab.parse.OcrPage

/**
 * Decodes arbitrary bytes into an [OcrDocument] without any fuzz-provider dependency. The first four bytes pick the page
 * count, whether lines carry boxes, and the box geometry; the rest is UTF-8 (invalid bytes replaced) split on newlines.
 */
internal object FuzzDocument {
    private const val HEADER = 4

    fun decode(data: ByteArray): OcrDocument {
        val head = IntArray(HEADER) { data.getOrNull(it)?.toInt()?.and(0xFF) ?: 0 }
        val pageCount = head[0] % 4 + 1
        val boxed = head[1] % 2 == 0
        val text = String(data, minOf(HEADER, data.size), maxOf(0, data.size - HEADER), Charsets.UTF_8)
        val lines = text.split('\n')
        val pages =
            (0 until pageCount).map { page ->
                val mine = lines.filterIndexed { index, _ -> index % pageCount == page }
                OcrPage(1000, 1000, mine.mapIndexed { i, line -> OcrLine(line, if (boxed) box(head, i) else null) })
            }
        return OcrDocument(pages)
    }

    private fun box(
        head: IntArray,
        i: Int,
    ): OcrBox {
        val top = (i * (head[2] + 1)) % 997 - head[3]
        val left = (i * (head[3] + 7)) % 983
        return OcrBox(left, top, left + head[2] + i, top + head[3] % 40 - 5)
    }
}
