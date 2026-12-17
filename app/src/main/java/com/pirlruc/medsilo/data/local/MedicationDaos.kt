package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** `@Upsert` is safe here: the only conflict target is the primary key. Every query binds its parameters. */
@Dao
interface MedicationDao {
    @Upsert
    suspend fun upsert(row: MedicationEntity)

    @Query("SELECT * FROM medication WHERE id = :id")
    suspend fun byId(id: String): MedicationEntity?

    @Query("SELECT * FROM medication ORDER BY archived, label COLLATE NOCASE, id")
    suspend fun all(): List<MedicationEntity>

    @Query("SELECT * FROM medication ORDER BY archived, label COLLATE NOCASE, id")
    fun observeAll(): Flow<List<MedicationEntity>>

    @Query("DELETE FROM medication WHERE id = :id")
    suspend fun delete(id: String): Int
}

/** Schedules are never deleted on their own, only with their medication; "remove" is [setEndDay]. */
@Dao
interface DoseScheduleDao {
    @Upsert
    suspend fun upsert(row: DoseScheduleEntity)

    @Query("SELECT * FROM dose_schedule WHERE id = :id")
    suspend fun byId(id: String): DoseScheduleEntity?

    @Query("SELECT * FROM dose_schedule ORDER BY medication_id, sort_order, id")
    suspend fun all(): List<DoseScheduleEntity>

    @Query("SELECT * FROM dose_schedule ORDER BY medication_id, sort_order, id")
    fun observeAll(): Flow<List<DoseScheduleEntity>>

    @Query("SELECT MAX(sort_order) FROM dose_schedule WHERE medication_id = :medicationId")
    suspend fun maxSortOrder(medicationId: String): Int?

    @Query("UPDATE dose_schedule SET end_epoch_day = :endDay WHERE id = :id")
    suspend fun setEndDay(id: String, endDay: Long): Int

    @Query("DELETE FROM dose_schedule WHERE medication_id = :medicationId")
    suspend fun deleteForMedication(medicationId: String): Int
}

/**
 * No `@Upsert` and no REPLACE on `dose_log`: `@Upsert` updates by primary key only, so a second outcome for the same
 * slot (new id) would insert, hit the unique index, update zero rows, and be lost. Writes go through `DoseLogWriter`.
 */
@Dao
interface DoseLogDao {
    @Insert
    suspend fun insert(row: DoseLogEntity)

    /** The row of one slot; `IS` so a null schedule matches a null schedule. */
    @Query(
        "SELECT * FROM dose_log WHERE medication_id = :medicationId AND schedule_id IS :scheduleId " +
            "AND sched_epoch_day = :day AND sched_minute = :minute",
    )
    suspend fun bySlot(medicationId: String, scheduleId: String?, day: Long, minute: Int): DoseLogEntity?

    /** Replaces the stored outcome of [existingId] with the winning row's fields, under the winner's id. */
    @Query(
        "UPDATE dose_log SET id = :id, outcome = :outcome, logged_at_ms = :loggedAtMs, source = :source, " +
            "units_text = :unitsText, sched_utc_ms = :schedUtcMs, zone_id = :zoneId WHERE id = :existingId",
    )
    suspend fun replace(
        existingId: String,
        id: String,
        outcome: String,
        loggedAtMs: Long,
        source: String,
        unitsText: String?,
        schedUtcMs: Long,
        zoneId: String,
    ): Int

    @Query("SELECT * FROM dose_log WHERE sched_epoch_day BETWEEN :fromDay AND :toDay")
    fun observeBetween(fromDay: Long, toDay: Long): Flow<List<DoseLogEntity>>

    /** Slots logged in the app whose resolved instant is after [afterMs]; the "early" slots of the reminder rules. */
    @Query(
        "SELECT * FROM dose_log WHERE source = 'APP' AND schedule_id IS NOT NULL AND sched_utc_ms > :afterMs " +
            "ORDER BY sched_utc_ms, id",
    )
    suspend fun appLoggedAfter(afterMs: Long): List<DoseLogEntity>

    /** The rows of one medicine, newest planned dose first, at most [limit]; the history screen reads this. */
    @Query(
        "SELECT * FROM dose_log WHERE medication_id = :medicationId " +
            "ORDER BY sched_epoch_day DESC, sched_minute DESC, id LIMIT :limit",
    )
    fun observeForMedication(medicationId: String, limit: Int): Flow<List<DoseLogEntity>>

    /** Removes one as-needed row; a row with a schedule is never touched. */
    @Query("DELETE FROM dose_log WHERE id = :id AND schedule_id IS NULL")
    suspend fun deleteAsNeeded(id: String): Int

    @Query("DELETE FROM dose_log WHERE medication_id = :medicationId")
    suspend fun deleteForMedication(medicationId: String): Int
}

/** Stock counts and changes. */
@Dao
interface StockEventDao {
    @Upsert
    suspend fun upsert(row: StockEventEntity)

    @Query("SELECT * FROM stock_event WHERE medication_id = :medicationId ORDER BY at_ms, id")
    fun observeFor(medicationId: String): Flow<List<StockEventEntity>>

    @Query("SELECT * FROM stock_event ORDER BY medication_id, at_ms, id")
    suspend fun all(): List<StockEventEntity>

    @Query("DELETE FROM stock_event WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("DELETE FROM stock_event WHERE medication_id = :medicationId")
    suspend fun deleteForMedication(medicationId: String): Int
}
