package com.pirlruc.medsilo.domain.lab

import com.pirlruc.medsilo.domain.lab.parse.OcrDocument
import com.pirlruc.medsilo.domain.lab.parse.ParserLimits
import com.pirlruc.medsilo.domain.lab.parse.TextSanitizer

/** Joins recognised lines into the plain text stored for search (`attachment.extracted_text`). */
object OcrText {
    /**
     * The text of [doc], one line per row, within [limits]: control and formatting characters dropped, each line and
     * the whole text capped. Pure and total; never logs.
     */
    fun join(doc: OcrDocument, limits: ParserLimits = ParserLimits()): String {
        val out = StringBuilder()
        for (page in doc.pages.take(limits.maxPages)) {
            for (line in page.lines.take(limits.maxLinesPerPage)) {
                val text = TextSanitizer.clean(line.text, limits.maxLineChars)
                if (text.isEmpty()) continue
                if (out.length + text.length + 1 > limits.maxTotalChars) return out.toString().trimEnd()
                out.append(text).append('\n')
            }
        }
        return out.toString().trimEnd()
    }

    /** Most UTF-8 bytes of recognised text kept in `attachment.extracted_text` (64 KiB). */
    const val MAX_STORED_BYTES: Int = 65_536

    /**
     * [text] cut to at most [MAX_STORED_BYTES] UTF-8 bytes. A longer text is cut before the last line break that
     * fits, so no line is split; with no break that fits it is cut at the last whole character. A surrogate pair is
     * never split. Idempotent, total, and never logs.
     */
    fun capForStorage(text: String): String {
        var bytes = 0
        var index = 0
        var lastBreak = -1
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            bytes += utf8Size(codePoint)
            if (bytes > MAX_STORED_BYTES) return text.substring(0, if (lastBreak >= 0) lastBreak else index)
            if (codePoint == NEWLINE) lastBreak = index
            index += Character.charCount(codePoint)
        }
        return text
    }

    private fun utf8Size(codePoint: Int): Int = when {
        codePoint < 0x80 -> 1
        codePoint < 0x800 -> 2
        codePoint < 0x10000 -> 3
        else -> 4
    }

    private const val NEWLINE = '\n'.code
}
