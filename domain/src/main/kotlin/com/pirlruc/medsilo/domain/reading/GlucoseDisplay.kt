package com.pirlruc.medsilo.domain.reading

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * The range the person chose to see glucose against, in mg/dL. It is a display setting, not a target set by the app.
 * Stored as exact decimal text; see [GlucoseDisplay.rangeFromDisplay] to build one from either unit.
 */
data class GlucoseRange(val lowMgdl: BigDecimal, val highMgdl: BigDecimal) {
    companion object {
        /** 70 to 180 mg/dL, the default display range. */
        val DEFAULT: GlucoseRange = GlucoseRange(BigDecimal(70), BigDecimal(180))
    }
}

/** Glucose unit conversion for display, always through the catalogue's exact factor. Total. */
object GlucoseDisplay {
    private const val GLUCOSE_ID = "glucose"
    private const val CALC_SCALE = 4
    private const val RANGE_SCALE = 1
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
     * The range [low] to [high] entered in [unit], stored in mg/dL (converted once, one decimal, half up), or null
     * unless `0 < low < high` and both ends lie within the catalogue's plausible glucose range.
     */
    fun rangeFromDisplay(low: BigDecimal, high: BigDecimal, unit: GlucoseUnit, catalogue: AnalyteCatalogue): GlucoseRange? {
        val lowMgdl = mgdlOf(low, unit.symbol, catalogue, RANGE_SCALE)
        val highMgdl = mgdlOf(high, unit.symbol, catalogue, RANGE_SCALE)
        val plausible = catalogue.byId(GLUCOSE_ID)?.plausible
        if (lowMgdl == null || highMgdl == null || low.signum() <= 0 || lowMgdl >= highMgdl) return null
        if (plausible != null && (lowMgdl !in plausible || highMgdl !in plausible)) return null
        return GlucoseRange(lowMgdl, highMgdl)
    }
}
