package com.pirlruc.medsilo.domain.lab

import java.text.Normalizer
import java.util.Locale

/** Folds analyte names to a comparison key: no case, no diacritics, no punctuation. Total; input is capped. */
object NameNormalizer {
    /** Longest input considered, in characters. */
    const val MAX_CHARS: Int = 120

    private val SPECIMEN = setOf("soro", "plasma", "sangue", "serico")
    private val METHOD = setOf("enzimatico", "colorimetrico", "jaffe", "cinetico")

    /** The key of [raw]: NFKC, diacritics dropped, lower case, every other run of non-alphanumerics one space. */
    fun key(raw: String): String {
        val folded = Normalizer.normalize(Normalizer.normalize(raw.take(MAX_CHARS), Normalizer.Form.NFKC), Normalizer.Form.NFD)
        val out = StringBuilder(folded.length)
        for (c in folded.lowercase(Locale.ROOT)) {
            when {
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> Unit
                Character.isLetterOrDigit(c) -> out.append(c)
                out.isNotEmpty() && out.last() != ' ' -> out.append(' ')
            }
        }
        return out.toString().trim()
    }

    /** A candidate key for a name; [stripped] is true when specimen or method words were removed to get it. */
    data class Variant(val key: String, val stripped: Boolean)

    /**
     * Keys worth trying for [raw], most specific first: the whole text, the text without parentheses, the
     * parenthesised text alone, and the text without specimen and method words.
     */
    fun variants(raw: String): List<Variant> {
        val outside = StringBuilder()
        val inside = StringBuilder()
        var depth = 0
        for (c in raw.take(MAX_CHARS)) {
            when {
                c == '(' -> depth++
                c == ')' && depth > 0 -> depth--
                depth > 0 -> inside.append(c)
                else -> outside.append(c)
            }
        }
        val whole = key(raw)
        val bare = key(outside.toString())
        val all =
            listOf(Variant(whole, false), Variant(bare, false), Variant(key(inside.toString()), false), Variant(stripNoise(bare), true))
        return all.filter { it.key.isNotEmpty() }.distinctBy { it.key }
    }

    /** [key] cut at `metodo`, without specimen words (serum, plasma, blood), method words (enzymatic, Jaffe) and the `no` before a specimen. */
    internal fun stripNoise(key: String): String {
        val tokens = key.split(' ').takeWhile { it != "metodo" }
        val kept = ArrayList<String>(tokens.size)
        for ((index, token) in tokens.withIndex()) {
            val specimenNext = index + 1 < tokens.size && tokens[index + 1] in SPECIMEN
            val dropped = token in SPECIMEN || token in METHOD || (token == "no" && specimenNext)
            if (!dropped) kept.add(token)
        }
        return kept.joinToString(" ")
    }
}
