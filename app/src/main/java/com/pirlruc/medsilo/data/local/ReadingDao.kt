package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** One import batch, derived from the rows that carry its `batch_id`. */
data class ImportBatchRow(
    val batchId: String,
    val source: String,
    val kind: String,
    val rowCount: Int,
    val importedAt: Long,
    val fromMs: Long,
    val toMs: Long,
)

/**
 * No `@Upsert` and no REPLACE on `reading`: a duplicate import row is ignored, a manual edit is an UPDATE, so no row
 * ever changes identity. Every query binds its parameters.
 */
@Dao
interface ReadingDao {
    /** `INSERT OR IGNORE`: rows that break the unique `(kind, source, source_key)` index are skipped. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(rows: List<ReadingEntity>)

    /** A manual create (ABORT on conflict). */
    @Insert
    suspend fun insert(row: ReadingEntity)

    /** Edits a manual row of [kind] in place; 0 when it is missing, imported, or of another kind. */
    @Query(
        "UPDATE reading SET measured_at = :at, zone_offset_sec = :off, value_text = :v, value2_text = :v2, unit = :unit, context = :ctx " +
            "WHERE id = :id AND source = 'MANUAL' AND kind = :kind",
    )
    suspend fun updateManual(id: String, kind: String, at: Long, off: Int, v: String, v2: String?, unit: String, ctx: String?): Int

    @Query("SELECT COUNT(*) FROM reading WHERE batch_id = :batchId")
    suspend fun countBatch(batchId: String): Int

    @Query("DELETE FROM reading WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("DELETE FROM reading WHERE batch_id = :batchId")
    suspend fun deleteBatch(batchId: String): Int

    @Query(
        "SELECT * FROM reading WHERE kind = :kind AND measured_at >= :fromMs AND measured_at < :toMs ORDER BY measured_at, id LIMIT :limit",
    )
    fun observeWindow(kind: String, fromMs: Long, toMs: Long, limit: Int): Flow<List<ReadingEntity>>

    /** One reading by id; null when it is gone. */
    @Query("SELECT * FROM reading WHERE id = :id")
    fun observeById(id: String): Flow<ReadingEntity?>

    @Query("SELECT MAX(measured_at) FROM reading WHERE kind = :kind AND source = :source")
    suspend fun lastMeasuredAt(kind: String, source: String): Long?

    /** The newest 20 import batches. A batch is whatever rows still carry its id, so it shrinks as rows are deleted. */
    @Query(
        "SELECT batch_id AS batchId, source, kind, COUNT(*) AS rowCount, MIN(created_at) AS importedAt, " +
            "MIN(measured_at) AS fromMs, MAX(measured_at) AS toMs FROM reading WHERE batch_id IS NOT NULL " +
            "GROUP BY batch_id ORDER BY importedAt DESC LIMIT 20",
    )
    fun observeRecentImports(): Flow<List<ImportBatchRow>>
}
