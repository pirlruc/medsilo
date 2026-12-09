package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface PersonProfileDao {
    @Query("SELECT * FROM person_profile WHERE id = :id")
    suspend fun find(id: String): PersonProfileEntity?

    /** Insert only when absent so a rename or birth year already stored is never overwritten. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(profile: PersonProfileEntity): Long

    /** Insert or update by primary key. Never REPLACE: that deletes and re-inserts the row. */
    @Upsert
    suspend fun upsert(profile: PersonProfileEntity)

    @Query("SELECT COUNT(*) FROM person_profile")
    suspend fun count(): Int
}
