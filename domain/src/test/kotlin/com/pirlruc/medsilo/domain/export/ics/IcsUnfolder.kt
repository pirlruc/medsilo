package com.pirlruc.medsilo.domain.export.ics

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Test-only reader for the writer's output: strict UTF-8, CRLF lines, unfolding and TEXT unescaping. Never shipped. */
internal object IcsUnfolder {
    private const val BOM = 0xFEFF

    /** The bytes as strict UTF-8; throws on any malformed sequence or a byte-order mark. */
    fun decode(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = decoder.decode(ByteBuffer.wrap(bytes)).toString()
        require(text.firstOrNull()?.code != BOM) { "byte-order mark" }
        return text
    }

    /** The physical lines of [bytes], each without its CRLF. Fails when a bare CR or LF appears. */
    fun physicalLines(bytes: ByteArray): List<String> {
        val text = decode(bytes)
        require(text.endsWith("\r\n")) { "no final CRLF" }
        val lines = text.removeSuffix("\r\n").split("\r\n")
        lines.forEach { require('\r' !in it && '\n' !in it) { "bare line break" } }
        return lines
    }

    /** The logical content lines: each continuation (one leading space) is joined to the line before it. */
    fun unfold(bytes: ByteArray): List<String> {
        val logical = mutableListOf<String>()
        physicalLines(bytes).forEach { line ->
            if (line.startsWith(" ")) logical[logical.lastIndex] = logical.last() + line.substring(1) else logical += line
        }
        return logical
    }

    /** Reverses [IcsText.escape] for the characters it escapes. */
    fun unescape(value: String): String = buildString {
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch == '\\') {
                index++
                append(if (value[index] == 'n') '\n' else value[index])
            } else {
                append(ch)
            }
            index++
        }
    }

    /** The unescaped value of the first line that starts with [name] followed by a colon, or null. */
    fun value(lines: List<String>, name: String): String? = lines.firstOrNull { it.startsWith("$name:") }?.substringAfter(':')?.let(::unescape)

    /** What a value should read back as: line breaks become LF and other control characters are gone. */
    fun normalised(value: String): String = value.replace("\r\n", "\n").replace('\r', '\n').filter { it == '\n' || (it.code >= 0x20 && it.code != 0x7F) }
}
