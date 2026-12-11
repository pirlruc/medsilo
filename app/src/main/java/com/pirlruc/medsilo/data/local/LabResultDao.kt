package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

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
}
