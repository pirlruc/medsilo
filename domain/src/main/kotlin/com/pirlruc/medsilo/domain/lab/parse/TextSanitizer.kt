package com.pirlruc.medsilo.domain.lab.parse

/** Makes recognised text safe to tokenise: bounded, no control or invisible characters, one kind of space and dash. */
internal object TextSanitizer {
    private val DASHES = setOf('–', '—', '−', '‐', '‑', '‒')

    private val SPACES = setOf(' ', '\u00A0', '\u202F', '\t', '\n', '\r')

    /** [raw] cleaned and cut to at most [maxChars] characters, trimmed. Total. */
    fun clean(raw: String, maxChars: Int): String {
        val out = StringBuilder()
        for (c in raw) {
            if (out.length >= maxChars) break
            out.append(replacement(c))
        }
        if (out.length > maxChars) out.setLength(maxChars)
        if (out.isNotEmpty() && Character.isHighSurrogate(out.last())) out.setLength(out.length - 1)
        return out.toString().trim()
    }

    private fun replacement(c: Char): String = when {
        c in SPACES -> " "
        c in DASHES -> "-"
        c == '≤' -> "<="
        c == '≥' -> ">="
        c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt() -> ""
        else -> c.toString()
    }
}
