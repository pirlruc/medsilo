package com.pirlruc.medsilo.domain.lab.parse

/** A recognised line's bounding box in page pixels. Any corner order is accepted. */
data class OcrBox(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** One recognised line of text, with its box when the recogniser gave one. */
data class OcrLine(val text: String, val box: OcrBox? = null)

/** The lines of one page. */
data class OcrPage(val width: Int, val height: Int, val lines: List<OcrLine>)

/** Recognised text of a whole document, in page order. */
data class OcrDocument(val pages: List<OcrPage>)
