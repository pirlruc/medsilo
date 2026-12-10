package com.pirlruc.medsilo.domain.lab.parse

import java.math.BigDecimal

/**
 * Reads one printed number, pt-PT first. Hand-written: only digit runs are ever handed to [BigDecimal], so
 * `1E+999999999` is rejected rather than expanded. No exponent notation, at most 15 integer and 9 fraction digits.
 */
object DecimalParser {
    /** Longest token considered. */
    const val MAX_TOKEN_CHARS: Int = 40

    private const val MAX_INT_DIGITS = 15
    private const val MAX_FRACTION_DIGITS = 9
    private const val GROUP = 3

    /** A number and what was uncertain about reading it. */
    data class Parsed(val value: BigDecimal, val notes: Set<RowNote>)

    private class Magnitude(val value: BigDecimal, val ambiguous: Boolean = false)

    /**
     * The number in [text], or null. [countUnit] says the printed unit is a per-volume count, which makes `6.500`
     * thousands; [plausible] lets a range that excludes the decimal reading make it thousands too.
     */
    fun parse(text: String, countUnit: Boolean = false, plausible: ClosedRange<BigDecimal>? = null): Parsed? {
        if (text.isEmpty() || text.length > MAX_TOKEN_CHARS) return null
        val (body, repaired) = repair(text)
        val negative = body.startsWith('-')
        val unsigned = if (negative || body.startsWith('+')) body.substring(1) else body
        val magnitude = magnitude(unsigned, countUnit, plausible) ?: return null
        val notes = mutableSetOf<RowNote>()
        if (magnitude.ambiguous) notes += RowNote.AMBIGUOUS_SEPARATOR
        if (repaired) notes += RowNote.OCR_DIGIT_REPAIRED
        return Parsed(if (negative) magnitude.value.negate() else magnitude.value, notes)
    }

    /** OCR confuses `O` with 0 and `l`, `I`, `|` with 1; repaired only inside a token that is mostly digits. */
    private fun repair(text: String): Pair<String, Boolean> {
        val digits = text.count { it in '0'..'9' }
        if (digits * 2 < text.length) return text to false
        val fixed = text.map {
            if (it == 'O' || it == 'o') {
                '0'
            } else if (it == 'l' || it == 'I' || it == '|') {
                '1'
            } else {
                it
            }
        }.joinToString("")
        return fixed to (fixed != text)
    }

    private fun magnitude(s: String, countUnit: Boolean, plausible: ClosedRange<BigDecimal>?): Magnitude? {
        if (!isShaped(s)) return null
        val seps = s.indices.filter { s[it] == '.' || s[it] == ',' }
        return when {
            seps.isEmpty() -> integer(s)
            seps.map { s[it] }.toSet().size == 2 -> mixed(s, seps)
            seps.size == 1 -> single(s, seps[0], countUnit, plausible)
            else -> grouped(s, s[seps[0]])
        }
    }

    /** Only digits and the two marks, starting and ending with a digit. */
    private fun isShaped(s: String): Boolean =
        s.isNotEmpty() && s.all { it in '0'..'9' || it == '.' || it == ',' } && s.first() in '0'..'9' && s.last() in '0'..'9'

    private fun integer(digits: String): Magnitude? = if (digits.length <= MAX_INT_DIGITS) Magnitude(BigDecimal(digits)) else null

    private fun fraction(whole: String, frac: String): BigDecimal? =
        if (whole.length <= MAX_INT_DIGITS && frac.length in 1..MAX_FRACTION_DIGITS) BigDecimal("$whole.$frac") else null

    /** `1.234,56`: the last mark is the decimal mark, the other kind may only group thousands. */
    private fun mixed(s: String, seps: List<Int>): Magnitude? {
        val mark = seps.last()
        if (seps.count { s[it] == s[mark] } != 1) return null
        val whole = ungroup(s.substring(0, mark), if (s[mark] == ',') '.' else ',') ?: return null
        return fraction(whole, s.substring(mark + 1))?.let { Magnitude(it) }
    }

    private fun single(s: String, at: Int, countUnit: Boolean, plausible: ClosedRange<BigDecimal>?): Magnitude? {
        val whole = s.substring(0, at)
        val frac = s.substring(at + 1)
        val decimal = fraction(whole, frac) ?: return null
        val ambiguous = s[at] == '.' && frac.length == GROUP && whole.length <= GROUP
        if (!ambiguous) return Magnitude(decimal)
        val thousands = BigDecimal(whole + frac)
        val readAsThousands = countUnit || (plausible != null && decimal !in plausible)
        return Magnitude(if (readAsThousands) thousands else decimal, ambiguous = true)
    }

    /** `1.234.567` or `1,234,567`: more than one mark of one kind can only group thousands. */
    private fun grouped(s: String, mark: Char): Magnitude? = ungroup(s, mark)?.let { integer(it) }

    /** [s] with the thousands mark [mark] removed, or null unless the groups are 1-3 digits then exactly 3. */
    private fun ungroup(s: String, mark: Char): String? {
        val groups = s.split(mark)
        val ok = groups[0].length in 1..GROUP && groups.drop(1).all { it.length == GROUP }
        return if (ok) groups.joinToString("") else null
    }
}
