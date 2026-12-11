package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** The one-row display setting. A leaf table, so an upsert (INSERT, then UPDATE on conflict, never REPLACE) is safe. */
@Dao
interface GlucoseSettingDao {
    @Query("SELECT * FROM glucose_setting WHERE id = 1")
    fun observe(): Flow<GlucoseSettingEntity?>

    @Upsert
    suspend fun upsert(row: GlucoseSettingEntity)
}
