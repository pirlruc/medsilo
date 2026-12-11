package com.pirlruc.medsilo.domain.reading

import java.math.BigDecimal
import java.time.Instant

/** What a reading measures. The name is stored. */
enum class ReadingKind {
    GLUCOSE,
    BLOOD_PRESSURE,
    WEIGHT,
}

/** The two units a glucose reading is shown in; [symbol] is the catalogue spelling. */
enum class GlucoseUnit(val symbol: String) {
    MG_DL("mg/dL"),
    MMOL_L("mmol/L"),
}

/** When a glucose reading was taken relative to a meal, as the person or the source said. Never interpreted. */
enum class GlucoseContext {
    UNSPECIFIED,
    FASTING,
    BEFORE_MEAL,
    AFTER_MEAL,
    BEDTIME,
}

/** Where a reading came from. The name is stored and takes part in the duplicate key. */
enum class ReadingSource {
    MANUAL,
    CSV_METER,
    CSV_LIBREVIEW,
    HEALTH_CONNECT,
}

/**
 * A reading before it is saved: [value] and [value2] are text as typed or imported, with `.` as the decimal point.
 * [value2] is the diastolic pressure and is null for the other kinds. [zoneOffsetSec] is the UTC offset in force at
 * [measuredAt]. [sourceKey] identifies the reading inside its source and is null for manual entries.
 */
data class ReadingDraft(
    val kind: ReadingKind,
    val measuredAt: Instant,
    val zoneOffsetSec: Int,
    val value: String,
    val value2: String?,
    val unit: String,
    val context: GlucoseContext?,
    val sourceKey: String?,
)

/** One saved reading. [value] and [unit] are exactly as confirmed; nothing derived is stored. */
data class Reading(
    val id: String,
    val kind: ReadingKind,
    val measuredAt: Instant,
    val zoneOffsetSec: Int,
    val value: BigDecimal,
    val value2: BigDecimal?,
    val unit: String,
    val context: GlucoseContext?,
    val source: ReadingSource,
    val sourceKey: String?,
    val batchId: String?,
)
