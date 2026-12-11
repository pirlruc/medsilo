package com.pirlruc.medsilo.domain.lab

import java.text.Normalizer
import java.util.Locale

/**
 * Folds printed unit text to a comparison key, so `x10^3/µL`, `10^3/uL` and `x 10³/μL` all become `103/ul`.
 * Total; input is capped.
 */
object UnitNormalizer {
    /** Longest input considered, in characters. */
    const val MAX_CHARS: Int = 40

    /** The key of [raw]. */
    fun key(raw: String): String {
        val folded = Normalizer.normalize(raw.take(MAX_CHARS), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val out = StringBuilder(folded.length)
        for (c in folded) {
            when (c) {
                ' ', '·', '⋅', '^' -> Unit
                'μ' -> out.append('u')
                '×', '*' -> out.append('x')
                else -> out.append(c)
            }
        }
        val text = out.toString()
        return if (text.length > 1 && text[0] == 'x' && text[1].isDigit()) text.substring(1) else text
    }
}
