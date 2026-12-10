package com.pirlruc.medsilo.domain.record

import java.text.Normalizer

/**
 * Turns what a person typed into an FTS4 MATCH expression that cannot be a syntax error.
 *
 * Only letters and digits survive, so no quote, operator, column filter, or `NEAR` reaches the
 * engine. Each word becomes a quoted prefix term and the terms are ANDed.
 */
object FtsQuery {
    const val MAX_TERMS: Int = 8
    const val MAX_TERM_LENGTH: Int = 48

    /** The MATCH expression for [text], or null when it has no searchable word. */
    fun build(text: String): String? {
        val terms = Normalizer.normalize(text, Normalizer.Form.NFC)
            .split(NOT_WORD)
            .filter { it.isNotEmpty() }
            .take(MAX_TERMS)
        if (terms.isEmpty()) return null
        return terms.joinToString(" ") { "\"${it.take(MAX_TERM_LENGTH)}*\"" }
    }

    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
}
