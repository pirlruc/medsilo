package com.pirlruc.medsilo.domain.medication

import java.math.BigDecimal
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** What is wrong with a medication, schedule, dose log or stock event. */
enum class MedicationIssue {
    ID_INVALID,
    MEDICATION_ID_INVALID,
    LABEL_INVALID,
    UNIT_TEXT_INVALID,
    LEAD_DAYS_OUT_OF_RANGE,
    TIMES_INVALID,
    PATTERN_INVALID,
    DATE_RANGE_INVALID,
    DOSE_UNITS_INVALID,
    SLOT_INVALID,
    ZONE_INVALID,
    TIME_INVALID,
    UNITS_INVALID,
}

/** Checks the model types. Every function is total and returns every problem found; empty means valid. */
object MedicationValidator {
    /** Longest label kept. */
    const val MAX_LABEL: Int = 80

    /** Longest stock unit text kept. */
    const val MAX_UNIT_TEXT: Int = 24

    /** Most times of day one schedule may hold. */
    const val MAX_TIMES: Int = 12

    /** Largest dose size or stock amount, in stock units. */
    val MAX_UNITS: BigDecimal = BigDecimal(1000)

    /** Most decimal places of a dose size or stock amount. */
    const val UNIT_SCALE: Int = 3

    /** Smallest and largest refill lead, in days. */
    val LEAD_RANGE: IntRange = 1..30

    /** Smallest and largest N of an every-N-days pattern. */
    val EVERY_N_RANGE: IntRange = 2..60

    private const val MINUTES_PER_DAY = 1440
    private val MAX_STOCK = BigDecimal(1_000_000)

    /** Problems with [m]. */
    fun check(m: Medication): Set<MedicationIssue> {
        val issues = mutableSetOf<MedicationIssue>()
        if (!isUuid(m.id)) issues += MedicationIssue.ID_INVALID
        if (!text(m.label, MAX_LABEL)) issues += MedicationIssue.LABEL_INVALID
        if (!text(m.doseUnitsText, MAX_UNIT_TEXT)) issues += MedicationIssue.UNIT_TEXT_INVALID
        if (m.refillLeadDays !in LEAD_RANGE) issues += MedicationIssue.LEAD_DAYS_OUT_OF_RANGE
        return issues
    }

    /** Problems with [s]. */
    fun check(s: DoseSchedule): Set<MedicationIssue> {
        val issues = check(s.rule()).toMutableSet()
        if (!units(s.doseUnits, MAX_UNITS) || s.doseUnits.signum() <= 0) issues += MedicationIssue.DOSE_UNITS_INVALID
        return issues
    }

    /** Problems with [r], the dose-free part of a schedule. */
    fun check(r: ScheduleRule): Set<MedicationIssue> {
        val issues = mutableSetOf<MedicationIssue>()
        if (!isUuid(r.id)) issues += MedicationIssue.ID_INVALID
        if (!isUuid(r.medicationId)) issues += MedicationIssue.MEDICATION_ID_INVALID
        if (!timesValid(r.timesMinutes)) issues += MedicationIssue.TIMES_INVALID
        if (!patternValid(r.pattern)) issues += MedicationIssue.PATTERN_INVALID
        if (r.endDay != null && r.endDay < r.startDay) issues += MedicationIssue.DATE_RANGE_INVALID
        return issues
    }

    /** Problems with [l]. */
    fun check(l: DoseLog): Set<MedicationIssue> {
        val issues = mutableSetOf<MedicationIssue>()
        if (!isUuid(l.id)) issues += MedicationIssue.ID_INVALID
        if (!isUuid(l.medicationId)) issues += MedicationIssue.MEDICATION_ID_INVALID
        if (!slotValid(l.slot)) issues += MedicationIssue.SLOT_INVALID
        if (!zoneValid(l.zoneId)) issues += MedicationIssue.ZONE_INVALID
        if (l.loggedAtMs < 0 || l.schedUtcMs < 0) issues += MedicationIssue.TIME_INVALID
        return issues
    }

    /**
     * Problems with [d] at [nowMs]: the instant is not in the future (a minute of clock slack) and not before the start
     * of the previous local day in the dose's own zone; [AsNeededDose.units] is null or above 0 and up to [MAX_UNITS].
     */
    fun check(d: AsNeededDose, nowMs: Long): Set<MedicationIssue> {
        val issues = mutableSetOf<MedicationIssue>()
        if (!isUuid(d.id)) issues += MedicationIssue.ID_INVALID
        if (!isUuid(d.medicationId)) issues += MedicationIssue.MEDICATION_ID_INVALID
        if (!zoneValid(d.zoneId)) issues += MedicationIssue.ZONE_INVALID
        if (d.loggedAtMs < 0 || !takenAtValid(d, nowMs)) issues += MedicationIssue.TIME_INVALID
        if (d.units != null && (d.units.signum() <= 0 || !units(d.units, MAX_UNITS))) issues += MedicationIssue.UNITS_INVALID
        return issues
    }

    /** Problems with [e]. A baseline is zero or more, a refill is above zero, an adjustment is not zero. */
    fun check(e: StockEvent): Set<MedicationIssue> {
        val issues = mutableSetOf<MedicationIssue>()
        if (!isUuid(e.id)) issues += MedicationIssue.ID_INVALID
        if (!isUuid(e.medicationId)) issues += MedicationIssue.MEDICATION_ID_INVALID
        if (e.atMs < 0) issues += MedicationIssue.TIME_INVALID
        val signOk = when (e.kind) {
            StockEventKind.BASELINE -> e.units.signum() >= 0
            StockEventKind.REFILL -> e.units.signum() > 0
            StockEventKind.ADJUSTMENT -> e.units.signum() != 0
        }
        if (!signOk || !units(e.units, MAX_STOCK)) issues += MedicationIssue.UNITS_INVALID
        return issues
    }

    /** True when [slot] has a UUID schedule id and a minute inside the day. */
    fun slotValid(slot: DoseSlot): Boolean = isUuid(slot.scheduleId) && slot.minute in 0 until MINUTES_PER_DAY

    /** True when [id] is a lower-case canonical UUID. */
    fun isUuid(id: String): Boolean = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

    /** True when [id] names a zone this runtime knows. */
    fun zoneValid(id: String): Boolean = id.length in 1..MAX_ZONE_ID &&
        id.all { it.isLetterOrDigit() || it in "_/+-:" } &&
        try {
            ZoneId.of(id)
            true
        } catch (_: DateTimeException) {
            false
        }

    private fun takenAtValid(d: AsNeededDose, nowMs: Long): Boolean {
        if (d.takenAtMs < 0 || d.takenAtMs > nowMs + FUTURE_SLACK_MS) return false
        if (!zoneValid(d.zoneId)) return true
        val zone = ZoneId.of(d.zoneId)
        val previousDay = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().minusDays(1)
        return d.takenAtMs >= previousDay.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private fun timesValid(times: List<Int>): Boolean =
        times.size in 1..MAX_TIMES && times.all { it in 0 until MINUTES_PER_DAY } && times == times.distinct().sorted()

    private fun patternValid(p: SchedulePattern): Boolean = when (p) {
        SchedulePattern.Daily -> true
        is SchedulePattern.Weekdays -> p.days.isNotEmpty()
        is SchedulePattern.EveryNDays -> p.n in EVERY_N_RANGE
    }

    private fun text(value: String, max: Int): Boolean =
        value.trim() == value && value.isNotEmpty() && value.length <= max && value.none { it.isISOControl() }

    private fun units(value: BigDecimal, max: BigDecimal): Boolean = value.stripTrailingZeros().scale() <= UNIT_SCALE && value.abs() <= max

    private const val MAX_ZONE_ID = 64
    private const val FUTURE_SLACK_MS = 60_000L
}
