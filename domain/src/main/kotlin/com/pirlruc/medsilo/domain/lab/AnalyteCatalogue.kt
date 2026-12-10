package com.pirlruc.medsilo.domain.lab

import java.math.BigDecimal

/** The outcome of looking up a printed name. There is no fuzzy matching: a name is found exactly or not at all. */
sealed interface MatchResult {
    /** One analyte; [viaVariant] is true when only the form without specimen or method words matched. */
    data class Exact(val analyte: Analyte, val viaVariant: Boolean) : MatchResult

    /** Several analytes share the name and neither the section nor the unit could tell them apart. */
    data class Ambiguous(val candidates: List<Analyte>) : MatchResult

    /** No analyte has this name. */
    data object None : MatchResult
}

/** A name found at the start of a token list: the first [length] tokens name one analyte, or several in [candidates]. */
data class PrefixMatch(val length: Int, val candidates: List<Analyte>, val viaVariant: Boolean)

/**
 * The analyte catalogue: lookup by id, exact name matching, unit lookup and exact unit conversion.
 * Build one with [of]; [default] holds the shipped table.
 */
class AnalyteCatalogue private constructor(val analytes: List<Analyte>) {
    private val byId: Map<String, Analyte> = analytes.associateBy { it.id }
    private val nameIndex: Map<String, List<Analyte>>
    private val unitIndex: Map<String, Map<String, UnitDef>>
    private val maxNameTokens: Int

    /** Every unit key any analyte accepts. */
    val knownUnitKeys: Set<String>

    init {
        val names = LinkedHashMap<String, MutableList<Analyte>>()
        for (analyte in analytes) {
            val spellings = listOf(analyte.namePt, analyte.nameEn) + analyte.aliases
            for (key in spellings.map(NameNormalizer::key).filter { it.isNotEmpty() }.distinct()) {
                names.getOrPut(key) { mutableListOf() }.add(analyte)
            }
        }
        nameIndex = names
        maxNameTokens = names.keys.maxOfOrNull { it.count { c -> c == ' ' } + 1 } ?: 1
        unitIndex = analytes.associate { analyte ->
            analyte.id to
                buildMap {
                    for (unit in analyte.units) {
                        for (spelling in listOf(unit.symbol) + unit.aliases) put(UnitNormalizer.key(spelling), unit)
                    }
                }
        }
        knownUnitKeys = unitIndex.values.flatMap { it.keys }.filter { it.isNotEmpty() }.toSet()
    }

    /** The analyte with [id], or null. */
    fun byId(id: String): Analyte? = byId[id]

    /** The unit of [analyte] that the printed text [printed] spells, or null. */
    fun unitOf(analyte: Analyte, printed: String): UnitDef? = unitIndex.getValue(analyte.id)[UnitNormalizer.key(printed)]

    /** [value] printed in [unit] as the canonical unit of [analyte]: carried over as is, or converted once. */
    fun canonical(analyte: Analyte, unit: UnitDef, value: BigDecimal): BigDecimal =
        if (unit.toCanonical.isIdentity) value else unit.toCanonical.toCanonical(value, analyte.scale)

    /** The canonical value of a stored [result], derived on read; null when its unit or analyte is unknown. */
    fun canonicalOf(result: LabResult): BigDecimal? {
        val analyte = result.analyteId?.let(::byId) ?: return null
        val unit = unitOf(analyte, result.unit) ?: return null
        return canonical(analyte, unit, result.value)
    }

    /** [canonical] expressed in [unit], rounded once to [scale] places (the analyte's scale by default). */
    fun fromCanonical(analyte: Analyte, unit: UnitDef, canonical: BigDecimal, scale: Int = analyte.scale): BigDecimal =
        unit.toCanonical.fromCanonical(canonical, scale)

    /**
     * Looks [rawName] up. When several analytes share it, [section] (the panel of the nearest section header) picks
     * among them if it can.
     */
    fun match(rawName: String, section: AnalyteGroup? = null): MatchResult {
        val variants = NameNormalizer.variants(rawName)
        val hit = variants.firstOrNull { nameIndex.containsKey(it.key) } ?: return MatchResult.None
        val hits = nameIndex.getValue(hit.key)
        val narrowed = if (hits.size > 1) hits.filter { it.group == section }.ifEmpty { hits } else hits
        return if (narrowed.size == 1) MatchResult.Exact(narrowed[0], hit.stripped) else MatchResult.Ambiguous(narrowed)
    }

    /** The longest run of leading [tokens] that names an analyte, or null. A name never runs past a token without letters. */
    fun matchPrefix(tokens: List<String>, section: AnalyteGroup? = null): PrefixMatch? {
        val firstNumber = (1 until tokens.size).firstOrNull { index -> tokens[index].none { it.isLetter() } } ?: tokens.size
        for (length in minOf(maxNameTokens, firstNumber) downTo 1) {
            val found = match(tokens.subList(0, length).joinToString(" "), section)
            if (found is MatchResult.Exact) return PrefixMatch(length, listOf(found.analyte), found.viaVariant)
            if (found is MatchResult.Ambiguous) return PrefixMatch(length, found.candidates, false)
        }
        return null
    }

    companion object {
        /** A catalogue over [specs]; throws [IllegalArgumentException] when an invariant of the table is broken. */
        fun of(specs: List<Analyte>): AnalyteCatalogue {
            requireValid(specs)
            return AnalyteCatalogue(specs)
        }

        /** The shipped table. */
        val default: AnalyteCatalogue by lazy { of(SPECS) }

        private val ID_FORMAT = Regex("^[a-z][a-z0-9_]{1,40}$")

        private fun requireValid(specs: List<Analyte>) {
            require(specs.map { it.id }.toSet().size == specs.size) { "duplicate analyte id" }
            for (analyte in specs) {
                require(ID_FORMAT.matches(analyte.id)) { "bad analyte id ${analyte.id}" }
                require(analyte.scale in 0..6) { "bad scale for ${analyte.id}" }
                val canonical = analyte.units.firstOrNull { it.symbol == analyte.canonicalUnit }
                require(canonical != null && canonical.toCanonical.isIdentity) { "canonical unit of ${analyte.id}" }
                for (unit in analyte.units) {
                    require(unit.toCanonical.factor.num != 0L) { "zero factor in ${analyte.id}" }
                }
                val keys = analyte.units.flatMap { unit -> (listOf(unit.symbol) + unit.aliases).map(UnitNormalizer::key).distinct() }
                require(keys.size == keys.distinct().size) { "unit alias shared inside ${analyte.id}" }
            }
        }
    }
}
