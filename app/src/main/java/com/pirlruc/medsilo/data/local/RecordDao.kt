package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * The shared filter. A day range overlaps when `date <= to AND COALESCE(end, date) >= from`.
 * A tag filter needs every named tag. `:typeCount` / `:tagCount` of 0 switch that filter off.
 */
private const val FILTER = """
    (:typeCount = 0 OR r.type IN (:types))
    AND (:from IS NULL OR COALESCE(r.end_epoch_day, r.date_epoch_day) >= :from)
    AND (:to IS NULL OR r.date_epoch_day <= :to)
    AND (:tagCount = 0 OR (
        SELECT COUNT(DISTINCT t.id) FROM record_tag rt JOIN tag t ON t.id = rt.tag_id
        WHERE rt.record_id = r.id AND t.normalized_name IN (:tagKeys)
    ) = :tagCount)
"""

private const val ORDER = " ORDER BY r.date_epoch_day DESC, r.created_at DESC"

@Dao
interface RecordDao {
    /** Insert or update by primary key. Never REPLACE: that would delete the row and cascade its attachments. */
    @Upsert
    suspend fun upsert(record: RecordEntity)

    @Transaction
    @Query("SELECT * FROM record WHERE id = :id")
    suspend fun find(id: String): RecordFull?

    @Transaction
    @Query("SELECT * FROM record WHERE id = :id")
    fun observe(id: String): Flow<RecordFull?>

    @Transaction
    @Query("SELECT r.* FROM record r WHERE $FILTER $ORDER")
    fun observeAll(
        typeCount: Int,
        types: List<String>,
        from: Long?,
        to: Long?,
        tagCount: Int,
        tagKeys: List<String>,
    ): Flow<List<RecordFull>>

    @Transaction
    @Query(
        """
        SELECT r.* FROM record r
        WHERE (r.rowid IN (SELECT rowid FROM record_fts WHERE record_fts MATCH :match)
               OR r.id IN (SELECT a.record_id FROM attachment a
                           WHERE a.rowid IN (SELECT rowid FROM attachment_fts WHERE attachment_fts MATCH :match)))
        AND $FILTER $ORDER
        """,
    )
    fun observeMatching(
        match: String,
        typeCount: Int,
        types: List<String>,
        from: Long?,
        to: Long?,
        tagCount: Int,
        tagKeys: List<String>,
    ): Flow<List<RecordFull>>

    @Query("DELETE FROM record WHERE id = :id")
    suspend fun delete(id: String): Int
}
