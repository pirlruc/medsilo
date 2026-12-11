package com.pirlruc.medsilo.domain.lab

import java.math.BigDecimal
import java.math.RoundingMode

/** Coarse panel an analyte belongs to. Used only to pick between analytes that share a name (blood versus urine). */
enum class AnalyteGroup {
    HEMATOLOGY,
    GLUCOSE,
    LIPIDS,
    RENAL,
    LIVER,
    IONS,
    THYROID,
    VITAMINS_IRON,
    INFLAMMATION,
    URINE,
    OTHER,
}

/** An exact fraction. [den] is always positive; the catalogue rejects a zero numerator at load. */
data class Rational(val num: Long, val den: Long) {
    init {
        require(den > 0) { "denominator must be positive" }
    }

    companion object {
        /** The value 0. */
        val ZERO: Rational = Rational(0, 1)

        /** The value 1. */
        val ONE: Rational = Rational(1, 1)

        /** The exact fraction written by the plain decimal [text], such as `18.016`. */
        fun of(text: String): Rational {
            val decimal = BigDecimal(text)
            require(decimal.scale() >= 0) { "plain decimals only" }
            return Rational(decimal.unscaledValue().longValueExact(), BigDecimal.TEN.pow(decimal.scale()).longValueExact())
        }
    }
}

/**
 * `canonical = value * factor + offset`, evaluated exactly: one division and one [RoundingMode.HALF_UP]
 * rounding, at the end.
 */
data class Conversion(val factor: Rational, val offset: Rational = Rational.ZERO) {
    /** True when the unit is the canonical unit itself, so a value is carried over without rounding. */
    val isIdentity: Boolean get() = factor == Rational.ONE && offset == Rational.ZERO

    /** [value] in the canonical unit, rounded once to [scale] decimal places. */
    fun toCanonical(value: BigDecimal, scale: Int): BigDecimal {
        val numerator = value.multiply(big(factor.num)).multiply(big(offset.den)).add(big(offset.num).multiply(big(factor.den)))
        return numerator.divide(big(factor.den).multiply(big(offset.den)), scale, RoundingMode.HALF_UP)
    }

    /** The inverse of [toCanonical]: [canonical] expressed in this unit, rounded once to [scale] places. */
    fun fromCanonical(canonical: BigDecimal, scale: Int): BigDecimal {
        val numerator = canonical.multiply(big(offset.den)).subtract(big(offset.num)).multiply(big(factor.den))
        return numerator.divide(big(offset.den).multiply(big(factor.num)), scale, RoundingMode.HALF_UP)
    }

    private fun big(value: Long): BigDecimal = BigDecimal.valueOf(value)
}

/** A unit an analyte can be printed in. [aliases] are other spellings; the symbol is always an alias of itself. */
data class UnitDef(val symbol: String, val aliases: List<String>, val toCanonical: Conversion)

/**
 * One measurable quantity. [id] is a persisted contract: snake_case ASCII, never renamed or removed.
 * [plausible] only guards against OCR misreads in the review step; it never interprets a result.
 */
data class Analyte(
    val id: String,
    val group: AnalyteGroup,
    val namePt: String,
    val nameEn: String,
    val aliases: List<String>,
    val canonicalUnit: String,
    val units: List<UnitDef>,
    val scale: Int,
    val plausible: ClosedRange<BigDecimal>?,
    val countLike: Boolean = false,
)
