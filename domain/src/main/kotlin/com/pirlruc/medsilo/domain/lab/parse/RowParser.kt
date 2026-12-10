package com.pirlruc.medsilo.domain.lab.parse

import com.pirlruc.medsilo.domain.lab.Analyte
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.AnalyteGroup
import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.UnitDef
import com.pirlruc.medsilo.domain.lab.UnitNormalizer
import java.math.BigDecimal
import java.util.Locale

/**
 * Reads one visual row: `name [comparator] value [unit] [reference]`. Everything is a bounded loop over at most
 * `maxTokensPerRow` tokens; nothing recurses and nothing throws.
 */
internal class RowParser(private val catalogue: AnalyteCatalogue, private val limits: ParserLimits) {
    private class ValueRead(
        val comparator: Comparator,
        val value: BigDecimal,
        val rawValue: String,
        val notes: Set<RowNote>,
        val next: Int,
    )

    private class UnitRead(val printed: String, val def: UnitDef?, val next: Int, val notes: Set<RowNote>)

    /** The row in [text], with page and line fields left empty, or null when [text] is not a result row. */
    fun parse(text: String, section: AnalyteGroup?): ParsedRow? {
        val tokens = text.split(' ').filter { it.isNotEmpty() }.take(limits.maxTokensPerRow)
        val prefix = catalogue.matchPrefix(tokens, section) ?: return unmatched(tokens)
        val name = tokens.take(prefix.length).joinToString(" ").take(MAX_NAME)
        if (prefix.candidates.size == 1) {
            return read(tokens, prefix.length, name, prefix.candidates[0], emptyList(), prefix.viaVariant, strict = false)
        }
        val chosen = resolveByUnit(tokens, prefix.length, prefix.candidates)
        val ids = if (chosen == null) prefix.candidates.map { it.id } else emptyList()
        return read(tokens, prefix.length, name, chosen, ids, false, strict = false)
    }

    /** Several analytes share the name: the printed unit may belong to exactly one of them. */
    private fun resolveByUnit(tokens: List<String>, start: Int, candidates: List<Analyte>): Analyte? {
        val value = readValue(tokens, start, candidates.any { it.countLike }, null) ?: return null
        return candidates.singleOrNull { knownUnit(tokens, value.next, it) != null }
    }

    private fun unmatched(tokens: List<String>): ParsedRow? {
        var letters = 0
        for (k in 1 until tokens.size) {
            letters += tokens[k - 1].count { it.isLetter() }
            val row =
                if (letters >= 2 && startsValue(tokens[k])) {
                    read(tokens, k, tokens.take(k).joinToString(" ").take(MAX_NAME), null, emptyList(), false, strict = true)
                } else {
                    null
                }
            if (row != null) return row
        }
        return null
    }

    private fun read(
        tokens: List<String>,
        start: Int,
        name: String,
        analyte: Analyte?,
        candidates: List<String>,
        viaVariant: Boolean,
        strict: Boolean,
    ): ParsedRow? {
        val value = readValue(tokens, start, analyte?.countLike == true, analyte?.plausible)
        if (value == null) return if (analyte == null) null else unreadable(name, analyte)
        val unit = readUnit(tokens, value.next, analyte)
        val counts = analyte?.countLike == true || isCountUnit(unit.printed)
        val reference = ReferenceParser.parse(tokens.drop(unit.next), counts)
        if (strict && unit.printed.isEmpty() && reference !is ReferenceOutcome.Found) return null
        val notes = mutableSetOf<RowNote>()
        notes += value.notes
        notes += unit.notes
        notes += nameNote(analyte, candidates)
        if (reference is ReferenceOutcome.Ambiguous) notes += RowNote.AMBIGUOUS_REFERENCE
        if (analyte != null && implausible(analyte, unit.def, value.value)) notes += RowNote.IMPLAUSIBLE_VALUE
        return ParsedRow(
            analyteId = analyte?.id,
            candidates = candidates,
            rawName = name,
            comparator = value.comparator,
            value = value.value,
            rawValue = value.rawValue,
            unitPrinted = unit.printed,
            unit = unit.def?.symbol,
            reference = (reference as? ReferenceOutcome.Found)?.range,
            referenceText = referenceText(reference),
            page = 0,
            sourceLines = 0..0,
            confidence = confidence(notes, viaVariant),
            notes = notes,
        )
    }

    private fun referenceText(reference: ReferenceOutcome): String = when (reference) {
        is ReferenceOutcome.Found -> reference.range.printed
        is ReferenceOutcome.Ambiguous -> reference.printed
        ReferenceOutcome.None -> ""
    }

    private fun nameNote(analyte: Analyte?, candidates: List<String>): Set<RowNote> = when {
        analyte != null -> emptySet()
        candidates.isEmpty() -> setOf(RowNote.UNMATCHED_NAME)
        else -> setOf(RowNote.AMBIGUOUS_NAME)
    }

    private fun unreadable(name: String, analyte: Analyte): ParsedRow = ParsedRow(
        analyteId = analyte.id,
        candidates = emptyList(),
        rawName = name,
        comparator = Comparator.NONE,
        value = null,
        rawValue = "",
        unitPrinted = "",
        unit = null,
        reference = null,
        referenceText = "",
        page = 0,
        sourceLines = 0..0,
        confidence = Confidence.LOW,
        notes = setOf(RowNote.UNREADABLE_VALUE),
    )

    private fun implausible(analyte: Analyte, unit: UnitDef?, value: BigDecimal): Boolean {
        val range = analyte.plausible ?: return false
        val def = unit ?: return false
        return catalogue.canonical(analyte, def, value) !in range
    }

    private fun confidence(notes: Set<RowNote>, viaVariant: Boolean): Confidence = when {
        notes.any { it in LOW_NOTES } -> Confidence.LOW
        viaVariant -> Confidence.MEDIUM
        else -> Confidence.HIGH
    }

    private fun startsValue(token: String): Boolean {
        val c = token[0]
        return c in '0'..'9' || c == '<' || c == '>' || ((c == '-' || c == '+') && token.length > 1 && token[1] in '0'..'9')
    }

    private fun isCountUnit(token: String?): Boolean = token != null && UnitNormalizer.key(token) in COUNT_UNIT_KEYS

    private class Lead(val comparator: Comparator, val at: Int)

    /** `inferior a` and `superior a` are comparators written as words. */
    private fun wordComparator(tokens: List<String>, start: Int): Lead {
        val word = tokens.getOrNull(start)?.lowercase(Locale.ROOT)
        val isWord = (word == "inferior" || word == "superior") && tokens.getOrNull(start + 1)?.lowercase(Locale.ROOT) == "a"
        return when {
            !isWord -> Lead(Comparator.NONE, start)
            word == "inferior" -> Lead(Comparator.LT, start + 2)
            else -> Lead(Comparator.GT, start + 2)
        }
    }

    /** `[comparator] number`, with a space-grouped number such as `250 000` joined when the unit is a count. */
    private fun readValue(tokens: List<String>, start: Int, countLike: Boolean, plausible: ClosedRange<BigDecimal>?): ValueRead? {
        val lead = wordComparator(tokens, start)
        val first = tokens.getOrNull(lead.at) ?: return null
        val (symbol, rest) = splitComparator(first)
        var at = lead.at + 1
        var text = rest
        if (rest.isEmpty()) {
            text = tokens.getOrNull(at) ?: return null
            at += 1
        }
        val group = groupAfter(tokens, text, at, countLike)
        if (group != null) {
            text += group
            at += 1
        }
        val parsed = DecimalParser.parse(text, countLike || isCountUnit(tokens.getOrNull(at)), plausible) ?: return null
        val comparator = if (lead.comparator == Comparator.NONE && symbol != null) symbol else lead.comparator
        return ValueRead(comparator, parsed.value, tokens.subList(start, at).joinToString(" ").take(MAX_RAW), parsed.notes, at)
    }

    /** The next token when it is the 3-digit group of a space-grouped count such as `250 000`. */
    private fun groupAfter(tokens: List<String>, head: String, at: Int, countLike: Boolean): String? {
        val group = tokens.getOrNull(at) ?: return null
        val counts = countLike || isCountUnit(tokens.getOrNull(at + 1))
        return if (counts && isGrouped(head, group)) group else null
    }

    private fun isGrouped(head: String, tail: String): Boolean =
        head.length in 1..3 && head.all { it in '0'..'9' } && tail.length == 3 && tail.all { it in '0'..'9' }

    private fun splitComparator(token: String): Pair<Comparator?, String> = when {
        token.startsWith("<=") -> Comparator.LE to token.substring(2)
        token.startsWith(">=") -> Comparator.GE to token.substring(2)
        token.startsWith("<") -> Comparator.LT to token.substring(1)
        token.startsWith(">") -> Comparator.GT to token.substring(1)
        else -> null to token
    }

    private fun knownUnit(tokens: List<String>, at: Int, analyte: Analyte): UnitRead? {
        for (length in minOf(MAX_UNIT_TOKENS, tokens.size - at) downTo 1) {
            val spelled = tokens.subList(at, at + length)
            val def = catalogue.unitOf(analyte, spelled.joinToString(""))
            if (def != null) return UnitRead(spelled.joinToString(" ").take(MAX_UNIT), def, at + length, emptySet())
        }
        return null
    }

    private fun readUnit(tokens: List<String>, at: Int, analyte: Analyte?): UnitRead {
        val token = tokens.getOrNull(at)
        if (analyte == null) return unmatchedUnit(token, at)
        knownUnit(tokens, at, analyte)?.let { return it }
        if (token != null && looksLikeUnit(token)) return UnitRead(token.take(MAX_UNIT), null, at + 1, setOf(RowNote.UNKNOWN_UNIT))
        val canonical = catalogue.unitOf(analyte, analyte.canonicalUnit)
        val notes = if (analyte.canonicalUnit.isEmpty()) emptySet() else setOf(RowNote.UNIT_ASSUMED)
        return UnitRead("", canonical, at, notes)
    }

    /** Without an analyte only a unit-shaped token that some analyte knows, or that has a slash or percent sign, counts. */
    private fun unmatchedUnit(token: String?, at: Int): UnitRead {
        val unit = token != null && looksLikeUnit(token) && (UnitNormalizer.key(token) in catalogue.knownUnitKeys || hasUnitMark(token))
        return if (unit) UnitRead(token.orEmpty().take(MAX_UNIT), null, at + 1, emptySet()) else UnitRead("", null, at, emptySet())
    }

    private fun hasUnitMark(token: String): Boolean = '/' in token || '%' in token

    /** Heuristic: a slash or percent sign, or a short all-letter token such as `fL`. A lone letter is a flag, not a unit. */
    private fun looksLikeUnit(token: String): Boolean =
        hasUnitMark(token) || (token.length in 2..MAX_SHORT_UNIT && token.all { it.isLetter() })

    private companion object {
        const val MAX_NAME = 80
        const val MAX_UNIT = 24
        const val MAX_RAW = 40
        const val MAX_UNIT_TOKENS = 4
        const val MAX_SHORT_UNIT = 4
        val COUNT_UNIT_KEYS = setOf("/ul", "/mm3")
        val LOW_NOTES =
            setOf(
                RowNote.AMBIGUOUS_SEPARATOR,
                RowNote.OCR_DIGIT_REPAIRED,
                RowNote.UNIT_ASSUMED,
                RowNote.UNKNOWN_UNIT,
                RowNote.AMBIGUOUS_NAME,
                RowNote.UNMATCHED_NAME,
                RowNote.IMPLAUSIBLE_VALUE,
            )
    }
}
