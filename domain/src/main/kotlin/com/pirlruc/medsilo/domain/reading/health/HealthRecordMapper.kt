package com.pirlruc.medsilo.domain.reading.health

import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingKind
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/**
 * A Health Connect blood glucose sample as plain data. [mmolPerL] is Health Connect's own unit and
 * [relationToMeal] its `RELATION_TO_MEAL_*` integer. [offsetSec] is the sample's zone offset, null when it has none.
 */
data class HcGlucoseSample(val id: String, val instantMs: Long, val offsetSec: Int?, val mmolPerL: Double, val relationToMeal: Int)

/** A Health Connect blood pressure sample as plain data, in millimetres of mercury. */
data class HcPressureSample(val id: String, val instantMs: Long, val offsetSec: Int?, val systolicMmHg: Double, val diastolicMmHg: Double)

/** A Health Connect weight sample as plain data, in kilograms. */
data class HcWeightSample(val id: String, val instantMs: Long, val offsetSec: Int?, val kilograms: Double)

/** The drafts a batch of samples gave, and how many samples had no usable id or number and were skipped. */
data class HcMapping(val drafts: List<ReadingDraft>, val skipped: Int)

/**
 * Maps Health Connect samples to [ReadingDraft]s. Pure: the caller reads Health Connect and passes plain values.
 * Nothing but the id, the instant, the offset, the numbers and the glucose meal relation is kept; the data origin and
 * every other metadata field are dropped. The drafts are not validated: [com.pirlruc.medsilo.domain.reading.ReadingValidator]
 * checks them in the preview. Total.
 */
object HealthRecordMapper {
    /** Health Connect's `RELATION_TO_MEAL_FASTING`. */
    const val MEAL_FASTING: Int = 2

    /** Health Connect's `RELATION_TO_MEAL_BEFORE_MEAL`. */
    const val MEAL_BEFORE: Int = 3

    /** Health Connect's `RELATION_TO_MEAL_AFTER_MEAL`. */
    const val MEAL_AFTER: Int = 4

    private data class Stamp(val id: String, val instantMs: Long, val offsetSec: Int?)

    private const val MMOL = "mmol/L"
    private const val MMHG = "mmHg"
    private const val KG = "kg"
    private const val GLUCOSE_SCALE = 3
    private const val PRESSURE_SCALE = 1
    private const val WEIGHT_SCALE = 3

    /** The draft for [sample], or null when its id is blank or its number is not finite. [offsetAt] gives the device offset in seconds at an instant, used when the sample has none. */
    fun glucose(sample: HcGlucoseSample, offsetAt: (Instant) -> Int): ReadingDraft? {
        val value = text(sample.mmolPerL, GLUCOSE_SCALE)
        if (value == null || sample.id.isBlank()) return null
        return draft(
            ReadingKind.GLUCOSE,
            Stamp(sample.id, sample.instantMs, sample.offsetSec),
            offsetAt,
            value,
            null,
            MMOL,
            context(sample.relationToMeal),
        )
    }

    /** The draft for [sample], or null when its id is blank or a number is not finite. */
    fun pressure(sample: HcPressureSample, offsetAt: (Instant) -> Int): ReadingDraft? {
        val systolic = text(sample.systolicMmHg, PRESSURE_SCALE)
        val diastolic = text(sample.diastolicMmHg, PRESSURE_SCALE)
        if (systolic == null || diastolic == null || sample.id.isBlank()) return null
        return draft(
            ReadingKind.BLOOD_PRESSURE,
            Stamp(sample.id, sample.instantMs, sample.offsetSec),
            offsetAt,
            systolic,
            diastolic,
            MMHG,
            null,
        )
    }

    /** The draft for [sample], or null when its id is blank or its number is not finite. */
    fun weight(sample: HcWeightSample, offsetAt: (Instant) -> Int): ReadingDraft? {
        val value = text(sample.kilograms, WEIGHT_SCALE)
        if (value == null || sample.id.isBlank()) return null
        return draft(ReadingKind.WEIGHT, Stamp(sample.id, sample.instantMs, sample.offsetSec), offsetAt, value, null, KG, null)
    }

    /** [glucose] over [samples]. */
    fun glucose(samples: List<HcGlucoseSample>, offsetAt: (Instant) -> Int): HcMapping = collect(samples) { glucose(it, offsetAt) }

    /** [pressure] over [samples]. */
    fun pressure(samples: List<HcPressureSample>, offsetAt: (Instant) -> Int): HcMapping = collect(samples) { pressure(it, offsetAt) }

    /** [weight] over [samples]. */
    fun weight(samples: List<HcWeightSample>, offsetAt: (Instant) -> Int): HcMapping = collect(samples) { weight(it, offsetAt) }

    /** The glucose context of a Health Connect meal relation: fasting, before and after a meal map; everything else is unspecified. */
    fun context(relationToMeal: Int): GlucoseContext = when (relationToMeal) {
        MEAL_FASTING -> GlucoseContext.FASTING
        MEAL_BEFORE -> GlucoseContext.BEFORE_MEAL
        MEAL_AFTER -> GlucoseContext.AFTER_MEAL
        else -> GlucoseContext.UNSPECIFIED
    }

    private fun <T> collect(samples: List<T>, map: (T) -> ReadingDraft?): HcMapping {
        val drafts = samples.mapNotNull(map)
        return HcMapping(drafts, samples.size - drafts.size)
    }

    private fun draft(
        kind: ReadingKind,
        stamp: Stamp,
        offsetAt: (Instant) -> Int,
        value: String,
        value2: String?,
        unit: String,
        context: GlucoseContext?,
    ): ReadingDraft {
        val instant = Instant.ofEpochMilli(stamp.instantMs)
        return ReadingDraft(kind, instant, stamp.offsetSec ?: offsetAt(instant), value, value2, unit, context, "hc:${stamp.id}")
    }

    /** [number] as plain decimal text rounded half up to [scale] places with trailing zeros stripped, or null when not finite. */
    private fun text(number: Double, scale: Int): String? = if (number.isFinite()) {
        BigDecimal.valueOf(
            number,
        ).setScale(scale, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    } else {
        null
    }
}
