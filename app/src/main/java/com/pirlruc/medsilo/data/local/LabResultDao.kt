package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** One lab result with the date of its record, as a trend reads it. */
data class TrendRowEntity(
    val id: String,
    val recordId: String,
    val dateEpochDay: Long,
    val comparator: String,
    val valueText: String,
    val unit: String,
    val refLowText: String?,
    val refHighText: String?,
    val refLowOpen: Boolean,
    val refHighOpen: Boolean,
)

/** An analyte that has at least one confirmed result. */
data class TrendableEntity(val analyteId: String, val results: Int, val lastEpochDay: Long)

/** Rows are leaves with fresh ids, so a plain insert (abort on conflict) is right. Never REPLACE. */
@Dao
interface LabResultDao {
    @Query("SELECT * FROM lab_result WHERE record_id = :recordId ORDER BY sort_order, id")
    fun observe(recordId: String): Flow<List<LabResultEntity>>

    @Insert
    suspend fun insertAll(rows: List<LabResultEntity>)

    /** Rows of [recordId] that [deleteOfAttachment] would keep: other files' rows and manual rows. */
    @Query("SELECT COUNT(*) FROM lab_result WHERE record_id = :recordId AND (attachment_id IS NULL OR attachment_id <> :attachmentId)")
    suspend fun countOutside(recordId: String, attachmentId: String): Int

    @Query("DELETE FROM lab_result WHERE record_id = :recordId AND attachment_id = :attachmentId")
    suspend fun deleteOfAttachment(recordId: String, attachmentId: String): Int

    @Query("DELETE FROM lab_result WHERE record_id = :recordId")
    suspend fun deleteOfRecord(recordId: String): Int

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM lab_result WHERE record_id = :recordId")
    suspend fun nextOrder(recordId: String): Int

    /**
     * Every result of [analyteId] by record date. Scans `lab_result` (bounded by records times the row cap): there is
     * deliberately no `analyte_id` index, because adding one would make Room rebuild the table in an AutoMigration.
     */
    @Query(
        "SELECT lr.id AS id, lr.record_id AS recordId, r.date_epoch_day AS dateEpochDay, lr.comparator AS comparator, " +
            "lr.value_text AS valueText, lr.unit AS unit, lr.ref_low_text AS refLowText, lr.ref_high_text AS refHighText, " +
            "lr.ref_low_open AS refLowOpen, lr.ref_high_open AS refHighOpen " +
            "FROM lab_result lr JOIN record r ON r.id = lr.record_id " +
            "WHERE lr.analyte_id = :analyteId ORDER BY r.date_epoch_day, lr.sort_order, lr.id",
    )
    fun observeTrend(analyteId: String): Flow<List<TrendRowEntity>>

    @Query(
        "SELECT lr.analyte_id AS analyteId, COUNT(*) AS results, MAX(r.date_epoch_day) AS lastEpochDay " +
            "FROM lab_result lr JOIN record r ON r.id = lr.record_id WHERE lr.analyte_id IS NOT NULL GROUP BY lr.analyte_id",
    )
    fun observeTrendable(): Flow<List<TrendableEntity>>
}
