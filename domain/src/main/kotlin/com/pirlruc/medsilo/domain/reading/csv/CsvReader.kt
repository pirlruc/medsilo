package com.pirlruc.medsilo.domain.reading.csv

/** One non-blank CSV record and the physical line it starts on (1-based). */
data class CsvRecord(val line: Int, val cells: List<String>)

/** What [CsvReader.read] found. */
sealed interface CsvTable {
    /** The records, blank lines dropped, and the delimiter that split them. */
    data class Records(val records: List<CsvRecord>, val delimiter: Char) : CsvTable

    /** A limit in [CsvLimits] was exceeded. */
    data object TooLarge : CsvTable
}

/**
 * Bounded RFC-4180-ish splitter: quoted cells may hold delimiters, doubled quotes and newlines. Linear, iterative, never
 * throws. The delimiter (comma, semicolon or tab) is picked from the first [CsvLimits.HEADER_SEARCH] non-blank lines.
 */
object CsvReader {
    private val candidates = charArrayOf('\t', ';', ',')

    /** Splits [text], stripping a leading BOM; any cap in [CsvLimits] exceeded gives [CsvTable.TooLarge]. */
    fun read(text: String): CsvTable {
        val body = text.removePrefix("\uFEFF")
        if (body.length > CsvLimits.MAX_CHARS) return CsvTable.TooLarge
        val delimiter = detectDelimiter(body)
        return Lexer(body, delimiter).run()
    }

    /** The candidate with the most separators outside quotes on any one of the first non-blank lines; ties prefer tab, `;`, `,`. */
    internal fun detectDelimiter(body: String): Char {
        val best = IntArray(candidates.size)
        var seen = 0
        var start = 0
        while (start <= body.length && seen < CsvLimits.HEADER_SEARCH) {
            var end = body.indexOf('\n', start)
            if (end < 0) end = body.length
            if (body.substring(start, end).isNotBlank()) {
                seen += 1
                countOutsideQuotes(body, start, end, best)
            }
            start = end + 1
        }
        var pick = ','
        var most = 0
        for (i in candidates.indices) {
            if (best[i] > most) {
                most = best[i]
                pick = candidates[i]
            }
        }
        return pick
    }

    private fun countOutsideQuotes(body: String, start: Int, end: Int, best: IntArray) {
        val counts = IntArray(candidates.size)
        var quoted = false
        for (i in start until end) {
            val ch = body[i]
            if (ch == '"') {
                quoted = !quoted
            } else if (!quoted) {
                val at = candidates.indexOf(ch)
                if (at >= 0) counts[at] += 1
            }
        }
        for (i in counts.indices) best[i] = maxOf(best[i], counts[i])
    }

    private class Lexer(private val text: String, private val delimiter: Char) {
        private val records = ArrayList<CsvRecord>()
        private val row = ArrayList<String>()
        private val cell = StringBuilder()
        private var quoted = false
        private var line = 1
        private var startLine = 1
        private var tooLarge = false

        fun run(): CsvTable {
            var i = 0
            while (i < text.length && !tooLarge) {
                i += step(i)
            }
            if (!tooLarge) endRecord()
            return if (tooLarge) CsvTable.TooLarge else CsvTable.Records(records, delimiter)
        }

        /** Consumes the char at [i]; returns how many chars were used. */
        private fun step(i: Int): Int {
            val ch = text[i]
            var used = 1
            when {
                quoted && ch == '"' -> used = quoteInside(i)
                quoted -> push(ch)
                ch == '"' -> quoted = true
                ch == delimiter -> endCell()
                ch == '\n' -> newline()
                ch == '\r' -> used = carriageReturn(i)
                else -> push(ch)
            }
            return used
        }

        private fun quoteInside(i: Int): Int {
            if (i + 1 < text.length && text[i + 1] == '"') {
                push('"')
                return 2
            }
            quoted = false
            return 1
        }

        private fun carriageReturn(i: Int): Int {
            if (i + 1 < text.length && text[i + 1] == '\n') return 1
            newline()
            return 1
        }

        private fun push(ch: Char) {
            if (ch == '\n') line += 1
            cell.append(ch)
            if (cell.length > CsvLimits.MAX_CELL_CHARS) tooLarge = true
        }

        private fun endCell() {
            row += cell.toString()
            cell.setLength(0)
            if (row.size > CsvLimits.MAX_COLUMNS) tooLarge = true
        }

        private fun newline() {
            endRecord()
            line += 1
            startLine = line
        }

        private fun endRecord() {
            endCell()
            val blank = row.size == 1 && row[0].isBlank()
            if (!blank) {
                records += CsvRecord(startLine, row.toList())
                if (records.size > CsvLimits.MAX_RECORDS) tooLarge = true
            }
            row.clear()
        }
    }
}
