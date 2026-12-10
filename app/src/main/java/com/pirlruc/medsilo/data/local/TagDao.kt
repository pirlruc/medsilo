package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TagDao {
    @Query("SELECT * FROM tag WHERE normalized_name = :key")
    suspend fun find(key: String): TagEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(tag: TagEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun link(links: List<RecordTagCrossRef>)

    @Query("DELETE FROM record_tag WHERE record_id = :recordId")
    suspend fun unlinkAll(recordId: String)

    /** Tags no record uses any more. */
    @Query("DELETE FROM tag WHERE id NOT IN (SELECT tag_id FROM record_tag)")
    suspend fun deleteUnused()

    @Query("SELECT name FROM tag ORDER BY normalized_name")
    fun observeNames(): Flow<List<String>>
}
