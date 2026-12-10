package com.pirlruc.medsilo.domain.lab

import java.math.BigDecimal

/** `canonical = value * factor`, for a decimal [factor] written as text. */
internal fun times(factor: String): Conversion = Conversion(Rational.of(factor))

/** `canonical = value / divisor`, for a decimal [divisor] written as text. */
internal fun over(divisor: String): Conversion {
    val inverse = Rational.of(divisor)
    return Conversion(Rational(inverse.den, inverse.num))
}

/** The conversion of a unit that is the canonical unit under another spelling. */
internal val SAME: Conversion = Conversion(Rational.ONE)

/** Collects analytes through a small DSL; see CatalogueData.kt. */
internal class CatalogueBuilder {
    private val items = mutableListOf<Analyte>()

    fun analyte(
        id: String,
        group: AnalyteGroup,
        names: Pair<String, String>,
        unit: String,
        scale: Int,
        plausible: ClosedRange<String>,
        countLike: Boolean = false,
        block: AnalyteBuilder.() -> Unit,
    ) {
        val builder = AnalyteBuilder(unit)
        builder.block()
        items += Analyte(
            id = id,
            group = group,
            namePt = names.first,
            nameEn = names.second,
            aliases = builder.aliases,
            canonicalUnit = unit,
            units = builder.units,
            scale = scale,
            plausible = BigDecimal(plausible.start)..BigDecimal(plausible.endInclusive),
            countLike = countLike,
        )
    }

    fun build(): List<Analyte> = items.toList()
}

/** Collects the extra names and units of one analyte. */
internal class AnalyteBuilder(canonical: String) {
    val aliases = mutableListOf<String>()
    val units = mutableListOf(UnitDef(canonical, emptyList(), SAME))

    fun aliases(vararg names: String) {
        aliases += names
    }

    fun canonicalAliases(vararg spellings: String) {
        units[0] = units[0].copy(aliases = units[0].aliases + spellings)
    }

    fun unit(symbol: String, conversion: Conversion, vararg spellings: String) {
        units += UnitDef(symbol, spellings.toList(), conversion)
    }
}

/** Builds the analyte list described by [block]. */
internal fun catalogue(block: CatalogueBuilder.() -> Unit): List<Analyte> = CatalogueBuilder().apply(block).build()
