package com.pirlruc.medsilo.domain.medication

import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * One medicine the person keeps track of. [doseUnitsText] names the stock unit ("tablets", "ml") and is display
 * text only; no arithmetic ever reads it. [asNeeded] medicines (PRN) have no reminders, no stock deduction and no
 * refill estimate. [refillLeadDays] is how many days before the estimated run-out the refill reminder fires.
 * [remindersEnabled] false keeps the medicine's schedules, Today slots and estimate, but announces neither its doses
 * nor its refill.
 */
data class Medication(
    val id: String,
    val label: String,
    val doseUnitsText: String,
    val archived: Boolean,
    val asNeeded: Boolean,
    val refillLeadDays: Int = DEFAULT_REFILL_LEAD_DAYS,
    val remindersEnabled: Boolean = true,
) {
    /** Defaults shared with the validator. */
    companion object {
        /** Refill lead used when the person does not choose one. */
        const val DEFAULT_REFILL_LEAD_DAYS: Int = 7
    }
}

/** Which days a schedule applies to. Days are local calendar days of the zone the slots are expanded in. */
sealed interface SchedulePattern {
    /** Every day. */
    data object Daily : SchedulePattern

    /** The listed days of the week only. */
    data class Weekdays(val days: Set<DayOfWeek>) : SchedulePattern

    /** Every [n]th local day, counted from [anchorEpochDay] (a day on which the schedule applies). */
    data class EveryNDays(val n: Int, val anchorEpochDay: Long) : SchedulePattern
}

/**
 * The part of a schedule that decides when a reminder is due: no dose size and no names. Reminder state that is
 * readable while the app is locked is built from this type only. [timesMinutes] are floating wall-clock minutes after
 * local midnight. [endDay] is inclusive and null for an open end.
 */
data class ScheduleRule(
    val id: String,
    val medicationId: String,
    val timesMinutes: List<Int>,
    val pattern: SchedulePattern,
    val startDay: Long,
    val endDay: Long?,
)

/**
 * When and how much of a medicine to take. [doseUnits] is the dose size in stock units (never a strength). The
 * schedule is wall-clock: it follows the zone the phone is in.
 */
data class DoseSchedule(
    val id: String,
    val medicationId: String,
    val timesMinutes: List<Int>,
    val pattern: SchedulePattern,
    val startDay: Long,
    val endDay: Long?,
    val doseUnits: BigDecimal,
) {
    /** The dose-free projection used for reminders. */
    fun rule(): ScheduleRule = ScheduleRule(id, medicationId, timesMinutes, pattern, startDay, endDay)
}

/** The identity of one planned dose: a schedule, a local calendar day and a minute of that day. Independent of the zone. */
data class DoseSlot(val scheduleId: String, val epochDay: Long, val minute: Int)

/** What the person recorded for a planned dose. */
enum class DoseOutcome {
    TAKEN,
    SKIPPED,
}

/**
 * One recorded outcome for [slot]. [zoneId] is the zone the person was in when logging and [schedUtcMs] the instant
 * the slot resolved to there. [loggedAtMs] orders competing writes (see [DoseLogMerge]).
 */
data class DoseLog(
    val id: String,
    val medicationId: String,
    val slot: DoseSlot,
    val outcome: DoseOutcome,
    val loggedAtMs: Long,
    val zoneId: String,
    val schedUtcMs: Long,
)

/**
 * A dose of an as-needed medicine, recorded by the person. [units] is what they entered, in stock units, or null when
 * they entered nothing. [takenAtMs] is the instant they say it was taken, [zoneId] the zone they were in, and [loggedAtMs]
 * when it was recorded. It has no slot: each one is its own entry and none changes the stock.
 */
data class AsNeededDose(
    val id: String,
    val medicationId: String,
    val takenAtMs: Long,
    val zoneId: String,
    val units: BigDecimal?,
    val loggedAtMs: Long,
) {
    /** The local calendar day the person was in when it was taken. */
    fun localDay(): Long = ScheduleExpander.localDay(takenAtMs, ZoneId.of(zoneId))

    /** The minute of that local day, 0 to 1439. */
    fun localMinute(): Int = Instant.ofEpochMilli(takenAtMs).atZone(ZoneId.of(zoneId)).let { it.hour * MINUTES_PER_HOUR + it.minute }

    private companion object {
        const val MINUTES_PER_HOUR = 60
    }
}

/** How a [StockEvent] changes the stock count. */
enum class StockEventKind {
    /** [StockEvent.units] is the counted amount: it replaces everything before it. */
    BASELINE,

    /** [StockEvent.units] is added. */
    REFILL,

    /** [StockEvent.units] is added and may be negative (a correction). */
    ADJUSTMENT,
}

/** One stock count or change, in stock units, at [atMs]. */
data class StockEvent(val id: String, val medicationId: String, val kind: StockEventKind, val units: BigDecimal, val atMs: Long)
