package com.pirlruc.medsilo.domain.export.ics

/**
 * RFC 5545 text rules for the `.ics` writer: escaping of TEXT values and folding of content lines at 75 octets.
 * Pure functions; nothing here reads or logs a value.
 */
object IcsText {
    /** The longest content line in octets, not counting its CRLF. */
    const val MAX_LINE_OCTETS: Int = 75

    private const val CRLF = "\r\n"
    private const val CR = 0x0D
    private const val LF = 0x0A
    private const val REPLACEMENT = 0xFFFD
    private const val DELETE = 0x7F
    private const val FIRST_PRINTABLE = 0x20
    private const val FOUR_OCTET_MIN = 0x10000
    private const val THREE_OCTET_MIN = 0x800
    private const val TWO_OCTET_MIN = 0x80

    /**
     * Escapes [value] as an iCalendar TEXT value: backslash, semicolon and comma get a backslash, every line break
     * (LF, CRLF or CR) becomes `\n`, other control characters are dropped, and an unpaired surrogate becomes U+FFFD so
     * the result is always valid UTF-8.
     */
    fun escape(value: String): String = buildString {
        var index = 0
        while (index < value.length) {
            val point = value.codePointAt(index)
            index += Character.charCount(point)
            if (point == CR && index < value.length && value[index] == '\n') index++
            append(escapePoint(point))
        }
    }

    private fun escapePoint(point: Int): String = when {
        point == CR || point == LF -> "\\n"
        point == '\\'.code || point == ';'.code || point == ','.code -> "\\" + point.toChar()
        point < FIRST_PRINTABLE || point == DELETE -> ""
        point in Character.MIN_SURROGATE.code..Character.MAX_SURROGATE.code -> String(Character.toChars(REPLACEMENT))
        else -> String(Character.toChars(point))
    }

    /**
     * [line] folded so no physical line exceeds [MAX_LINE_OCTETS] octets, each continuation starting with one space,
     * and ended with CRLF. A fold never falls inside a UTF-8 sequence (nor inside a surrogate pair).
     */
    fun fold(line: String): String = buildString {
        var octets = 0
        var index = 0
        while (index < line.length) {
            val point = line.codePointAt(index)
            val size = utf8Size(point)
            if (octets + size > MAX_LINE_OCTETS) {
                append(CRLF).append(' ')
                octets = 1
            }
            appendCodePoint(point)
            octets += size
            index += Character.charCount(point)
        }
        append(CRLF)
    }

    /** The number of octets [point] takes in UTF-8. */
    internal fun utf8Size(point: Int): Int = when {
        point < TWO_OCTET_MIN -> 1
        point < THREE_OCTET_MIN -> 2
        point < FOUR_OCTET_MIN -> 3
        else -> 4
    }
}
