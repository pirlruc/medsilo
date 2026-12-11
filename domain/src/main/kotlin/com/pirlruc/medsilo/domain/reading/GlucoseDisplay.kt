package com.pirlruc.medsilo.domain.reading

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * The range the person chose to see glucose against, kept exactly as entered: [low] and [high] are in [unit] and are
 * never rounded or converted for storage. It is a display setting, not a target set by the app.
 */
data class GlucoseRange(val low: BigDecimal, val high: BigDecimal, val unit: GlucoseUnit) {
    companion object {
        /** 70 to 180 mg/dL, the default display range. */
        val DEFAULT: GlucoseRange = GlucoseRange(BigDecimal(70), BigDecimal(180), GlucoseUnit.MG_DL)
    }
}

/** Glucose unit conversion for display, always through the catalogue's exact factor. Total. */
object GlucoseDisplay {
    private const val GLUCOSE_ID = "glucose"
    private const val CALC_SCALE = 4
    private const val MMOL_SCALE = 1

    /** The mg/dL value of [reading] at [scale] places, or null when it is not a glucose reading or its unit is unknown. */
    fun mgdl(reading: Reading, catalogue: AnalyteCatalogue, scale: Int = CALC_SCALE): BigDecimal? =
        if (reading.kind == ReadingKind.GLUCOSE) mgdlOf(reading.value, reading.unit, catalogue, scale) else null

    /** [value] printed in the glucose unit spelled [unit], as mg/dL rounded once to [scale] places; null when [unit] is unknown. */
    fun mgdlOf(value: BigDecimal, unit: String, catalogue: AnalyteCatalogue, scale: Int = CALC_SCALE): BigDecimal? {
        val analyte = catalogue.byId(GLUCOSE_ID) ?: return null
        val def = catalogue.unitOf(analyte, unit) ?: return null
        return def.toCanonical.toCanonical(value, scale)
    }

    /** [mgdl] in the display [unit]: whole numbers for mg/dL, one decimal for mmol/L; null when the catalogue has no glucose. */
    fun toDisplay(mgdl: BigDecimal, unit: GlucoseUnit, catalogue: AnalyteCatalogue): BigDecimal? {
        val analyte = catalogue.byId(GLUCOSE_ID) ?: return null
        return when (unit) {
            GlucoseUnit.MG_DL -> mgdl.setScale(analyte.scale, RoundingMode.HALF_UP)
            GlucoseUnit.MMOL_L -> catalogue.unitOf(analyte, unit.symbol)?.let { catalogue.fromCanonical(analyte, it, mgdl, MMOL_SCALE) }
        }
    }

    /**
     * The range [low] to [high] entered in [unit], kept as entered, or null unless `0 < low < high` and both ends,
     * converted to mg/dL at four places, lie within the catalogue's plausible glucose range.
     */
    fun rangeFromDisplay(low: BigDecimal, high: BigDecimal, unit: GlucoseUnit, catalogue: AnalyteCatalogue): GlucoseRange? {
        val range = GlucoseRange(low, high, unit)
        val bounds = boundsMgdl(range, catalogue) ?: return null
        val plausible = catalogue.byId(GLUCOSE_ID)?.plausible
        if (low.signum() <= 0 || low >= high) return null
        if (plausible != null && (bounds.first !in plausible || bounds.second !in plausible)) return null
        return range
    }

    /** The bounds of [range] in mg/dL at four places, converted exactly as readings are; null when the unit is unknown. */
    fun boundsMgdl(range: GlucoseRange, catalogue: AnalyteCatalogue): Pair<BigDecimal, BigDecimal>? {
        val low = mgdlOf(range.low, range.unit.symbol, catalogue) ?: return null
        val high = mgdlOf(range.high, range.unit.symbol, catalogue) ?: return null
        return low to high
    }
}
