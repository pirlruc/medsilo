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
}
