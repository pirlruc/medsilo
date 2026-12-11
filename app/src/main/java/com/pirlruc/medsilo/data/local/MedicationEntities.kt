package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One medicine of the person whose database this is. [label] is the sensitive field and lives in the SQLCipher file
 * only. [kind] is `SCHEDULED` or `AS_NEEDED`.
 */
@Entity(tableName = "medication")
data class MedicationEntity(
    @PrimaryKey val id: String,
    val label: String,
    val kind: String,
    /** The stock unit text ("tablets", "ml"); display only. */
    @ColumnInfo(name = "stock_unit") val stockUnit: String,
    @ColumnInfo(name = "refill_lead_days") val refillLeadDays: Int,
    val archived: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    /** False: no dose or refill reminder for this medicine. New in v5 with the table, so it needs no migration step. */
    @ColumnInfo(name = "reminders_enabled", defaultValue = "1") val remindersEnabled: Boolean = true,
)

/**
 * When and how much of a medicine to take. Foreign keys are enforced on writes (the Room-generated open delegate
 * runs `PRAGMA foreign_keys = ON`), so an orphan insert throws; every delete is still written out child first. A schedule is never deleted on
 * its own; "remove" sets [endEpochDay].
 *
 * [timesMinutes] is comma-separated minutes after local midnight. [pattern] is `DAILY`, `WEEKDAYS` ([patternArg] is the
 * weekday bit mask, Monday is bit 0) or `EVERY_N` ([patternArg] is N and [anchorEpochDay] the counting day).
 */
@Entity(
    tableName = "dose_schedule",
    foreignKeys = [
        ForeignKey(
            entity = MedicationEntity::class,
            parentColumns = ["id"],
            childColumns = ["medication_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["medication_id"])],
)
data class DoseScheduleEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "medication_id") val medicationId: String,
    /** The dose size in stock units, plain decimal text. */
    @ColumnInfo(name = "units_per_dose_text") val unitsPerDoseText: String,
    @ColumnInfo(name = "times_minutes") val timesMinutes: String,
    val pattern: String,
    @ColumnInfo(name = "pattern_arg") val patternArg: Int,
    @ColumnInfo(name = "anchor_epoch_day") val anchorEpochDay: Long?,
    @ColumnInfo(name = "start_epoch_day") val startEpochDay: Long,
    @ColumnInfo(name = "end_epoch_day") val endEpochDay: Long?,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
)

/**
 * One recorded outcome of a planned dose. The unique index is the slot identity; it is never an upsert target (a later
 * outcome is applied by `DoseLogWriter`, which compares versions first). `schedule_id` stays `NO_ACTION` on delete:
 * schedules are not deleted alone, and `SET NULL` would turn a scheduled slot into a PRN row.
 */
@Entity(
    tableName = "dose_log",
    foreignKeys = [
        ForeignKey(
            entity = MedicationEntity::class,
            parentColumns = ["id"],
            childColumns = ["medication_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = DoseScheduleEntity::class,
            parentColumns = ["id"],
            childColumns = ["schedule_id"],
            onDelete = ForeignKey.NO_ACTION,
        ),
    ],
    indices = [
        Index(value = ["medication_id", "schedule_id", "sched_epoch_day", "sched_minute"], unique = true),
        Index(value = ["schedule_id"]),
    ],
)
data class DoseLogEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "medication_id") val medicationId: String,
    /** Null for a dose that has no schedule (PRN); a null never collides in the unique index. */
    @ColumnInfo(name = "schedule_id") val scheduleId: String?,
    @ColumnInfo(name = "sched_epoch_day") val schedEpochDay: Long,
    @ColumnInfo(name = "sched_minute") val schedMinute: Int,
    /** The instant the slot resolved to in [zoneId] when it was logged; display and early-log decisions only. */
    @ColumnInfo(name = "sched_utc_ms") val schedUtcMs: Long,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    /** `DoseOutcome.name`. */
    val outcome: String,
    @ColumnInfo(name = "logged_at_ms") val loggedAtMs: Long,
    /** `APP` or `NOTIFICATION`. */
    val source: String,
    @ColumnInfo(name = "units_text") val unitsText: String?,
)

/** A stock count or change. [kind] is `StockEventKind.name`; [unitsText] is plain decimal text. */
@Entity(
    tableName = "stock_event",
    foreignKeys = [
        ForeignKey(
            entity = MedicationEntity::class,
            parentColumns = ["id"],
            childColumns = ["medication_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["medication_id", "at_ms"])],
)
data class StockEventEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "medication_id") val medicationId: String,
    val kind: String,
    @ColumnInfo(name = "units_text") val unitsText: String,
    @ColumnInfo(name = "at_ms") val atMs: Long,
)
