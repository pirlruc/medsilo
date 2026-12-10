package com.pirlruc.medsilo.domain.lab.parse

import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.NameNormalizer
import com.pirlruc.medsilo.domain.lab.ReferenceRange
import java.math.BigDecimal

/** What the tokens after a result say about the lab's reference range. */
sealed interface ReferenceOutcome {
    /** No reference printed. */
    data object None : ReferenceOutcome

    /** Exactly one range or one-sided bound. */
    data class Found(val range: ReferenceRange) : ReferenceOutcome

    /** Several ranges (desirable, borderline, high; or per sex) or a garbled one. Never used for a flag. */
    data class Ambiguous(val printed: String) : ReferenceOutcome
}

/**
 * Reads the reference range printed after a result: `a - b`, `a a b`, `[a - b]`, `< a`, `<= a`, `> a`, `>= a`,
 * `inferior a a`, `superior a a`, `ate a`, `max a`, `min a`. Linear, no recursion, no regex. Words other than the
 * comparator words (units, `Desejavel`, `H:`) are dropped before reading.
 */
object ReferenceParser {
    /** Longest printed text kept. */
    const val MAX_PRINTED: Int = 60

    private val COMPARATOR_WORDS =
        mapOf(
            "inferior" to Comparator.LT,
            "superior" to Comparator.GT,
            "ate" to Comparator.LE,
            "max" to Comparator.LE,
            "maximo" to Comparator.LE,
            "min" to Comparator.GE,
            "minimo" to Comparator.GE,
        )

    private sealed interface Lex {
        /** A number. */
        data class Num(val value: BigDecimal) : Lex

        /** A hyphen between numbers. */
        data object Hyphen : Lex

        /** The word `a`. */
        data object Preposition : Lex

        /** A comparator, as symbol or word. */
        data class Cmp(val kind: Comparator) : Lex

        /** A number that could not be read. */
        data object Garbled : Lex
    }

    /** Reads [tokens], the row text after the result and its unit. [countUnit] makes `150.000` thousands. */
    fun parse(tokens: List<String>, countUnit: Boolean = false): ReferenceOutcome {
        val kept = tokens.filter { token -> token.none { it.isLetter() } || NameNormalizer.key(token) in WORDS }
        val printed = kept.joinToString(" ").take(MAX_PRINTED)
        val lex = lex(kept.joinToString(" "), countUnit)
        val numbers = lex.filterIsInstance<Lex.Num>()
        val outcome =
            when {
                Lex.Garbled in lex -> ReferenceOutcome.Ambiguous(printed)
                numbers.isEmpty() -> ReferenceOutcome.None
                numbers.size == 1 -> bound(lex, printed)
                numbers.size == 2 -> range(lex, printed)
                else -> ReferenceOutcome.Ambiguous(printed)
            }
        return outcome
    }

    private val WORDS = COMPARATOR_WORDS.keys + "a"

    private fun bound(lex: List<Lex>, printed: String): ReferenceOutcome {
        val at = lex.indexOfFirst { it is Lex.Num }
        val before = lex.take(at).filter { it !is Lex.Preposition }
        val cmp = before.singleOrNull() as? Lex.Cmp
        if (cmp == null || lex.size != at + 1) return ReferenceOutcome.None
        val value = (lex[at] as Lex.Num).value
        val open = cmp.kind == Comparator.LT || cmp.kind == Comparator.GT
        val range =
            if (cmp.kind == Comparator.LT || cmp.kind == Comparator.LE) {
                ReferenceRange(null, value, false, open, printed)
            } else {
                ReferenceRange(value, null, open, false, printed)
            }
        return ReferenceOutcome.Found(range)
    }

    private fun range(lex: List<Lex>, printed: String): ReferenceOutcome {
        val shaped = lex.size == 3 && lex[0] is Lex.Num && (lex[1] is Lex.Hyphen || lex[1] is Lex.Preposition) && lex[2] is Lex.Num
        if (!shaped) return ReferenceOutcome.Ambiguous(printed)
        val low = (lex[0] as Lex.Num).value
        val high = (lex[2] as Lex.Num).value
        return if (low >
            high
        ) {
            ReferenceOutcome.Ambiguous(printed)
        } else {
            ReferenceOutcome.Found(ReferenceRange(low, high, false, false, printed))
        }
    }

    private fun lex(text: String, countUnit: Boolean): List<Lex> {
        val out = ArrayList<Lex>()
        var i = 0
        while (i < text.length) i = lexOne(text, i, out, countUnit)
        return out
    }

    private fun lexOne(text: String, i: Int, out: MutableList<Lex>, countUnit: Boolean): Int {
        val c = text[i]
        return when {
            c == '<' || c == '>' -> comparator(text, i, out)
            c.isLetter() -> word(text, i, out)
            startsNumber(text, i, out) -> number(text, i, out, countUnit)
            c == '-' -> {
                out += Lex.Hyphen
                i + 1
            }
            else -> i + 1
        }
    }

    private fun startsNumber(text: String, i: Int, out: List<Lex>): Boolean {
        val c = text[i]
        val next = text.getOrNull(i + 1)
        val signed = (c == '-' || c == '+') && next != null && next in '0'..'9' && out.lastOrNull() !is Lex.Num
        return c in '0'..'9' || signed
    }

    private fun comparator(text: String, i: Int, out: MutableList<Lex>): Int {
        val orEqual = text.getOrNull(i + 1) == '='
        val kind =
            when {
                text[i] == '<' -> if (orEqual) Comparator.LE else Comparator.LT
                else -> if (orEqual) Comparator.GE else Comparator.GT
            }
        out += Lex.Cmp(kind)
        return i + if (orEqual) 2 else 1
    }

    private fun word(text: String, start: Int, out: MutableList<Lex>): Int {
        var end = start
        while (end < text.length && text[end].isLetter()) end++
        val key = NameNormalizer.key(text.substring(start, end))
        val cmp = COMPARATOR_WORDS[key]
        // Only the comparator words and "a" survive the filter in parse, so anything else is the preposition.
        out += if (cmp != null) Lex.Cmp(cmp) else Lex.Preposition
        return end
    }

    private fun number(text: String, start: Int, out: MutableList<Lex>, countUnit: Boolean): Int {
        var end = start + 1
        while (end < text.length && (text[end] in '0'..'9' || text[end] == '.' || text[end] == ',')) end++
        val raw = text.substring(start, end).trimEnd('.', ',')
        val parsed = DecimalParser.parse(raw, countUnit)
        out += if (parsed == null) Lex.Garbled else Lex.Num(parsed.value)
        return end
    }
}
