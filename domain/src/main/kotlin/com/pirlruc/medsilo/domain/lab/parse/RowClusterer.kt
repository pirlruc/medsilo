package com.pirlruc.medsilo.domain.lab.parse

/** A cleaned input line: its index in the page's input list, its text, and its box if any. */
internal data class CleanLine(val index: Int, val text: String, val box: OcrBox?)

/** A visual row: the text of the lines on one band, left to right, and the range of input lines it came from. */
internal data class ClusteredRow(val text: String, val sourceLines: IntRange)

/**
 * Rebuilds `name | result | unit | reference` rows that a recogniser emitted as separate blocks. Lines whose
 * vertical extents overlap by at least half of the shorter height share a row. Without boxes a line is a row.
 */
internal object RowClusterer {
    private class Placed(val line: CleanLine, val left: Long, val top: Long, val bottom: Long)

    /** The rows of [lines]: boxless lines first, in input order, then boxed rows from top to bottom. */
    fun cluster(lines: List<CleanLine>): List<ClusteredRow> {
        val plain = lines.filter { it.box == null && it.text.isNotEmpty() }.map { ClusteredRow(it.text, it.index..it.index) }
        val boxed = lines.mapNotNull { line -> line.box?.let { place(line, it) } }.filter { it.line.text.isNotEmpty() }
        return plain + bands(boxed)
    }

    private fun place(line: CleanLine, box: OcrBox): Placed =
        Placed(line, minOf(box.left, box.right).toLong(), minOf(box.top, box.bottom).toLong(), maxOf(box.top, box.bottom).toLong())

    private fun bands(boxed: List<Placed>): List<ClusteredRow> {
        val sorted =
            boxed
                .sortedWith(compareBy({ it.top + it.bottom }, { it.left }, { it.top }, { it.bottom }, { it.line.text }))
        val rows = mutableListOf<ClusteredRow>()
        var members = mutableListOf<Placed>()
        var bandTop = 0L
        var bandBottom = 0L
        for (item in sorted) {
            if (members.isNotEmpty() && overlaps(bandTop, bandBottom, item)) {
                members += item
                bandTop = minOf(bandTop, item.top)
                bandBottom = maxOf(bandBottom, item.bottom)
            } else {
                if (members.isNotEmpty()) rows += row(members)
                members = mutableListOf(item)
                bandTop = item.top
                bandBottom = item.bottom
            }
        }
        if (members.isNotEmpty()) rows += row(members)
        return rows
    }

    private fun overlaps(bandTop: Long, bandBottom: Long, item: Placed): Boolean {
        val shared = minOf(bandBottom, item.bottom) - maxOf(bandTop, item.top)
        val shorter = minOf(maxOf(1L, bandBottom - bandTop), maxOf(1L, item.bottom - item.top))
        return shared > 0 && shared * 2 >= shorter
    }

    private fun row(members: List<Placed>): ClusteredRow {
        val ordered = members.sortedWith(compareBy({ it.left }, { it.line.text }))
        val indices = ordered.map { it.line.index }
        return ClusteredRow(ordered.joinToString(" ") { it.line.text }, indices.min()..indices.max())
    }
}
