package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** The person whose records one encrypted database holds. P0 placeholder until records land in P1. */
@Entity(tableName = "person_profile")
data class PersonProfileEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "birth_year") val birthYear: Int?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)
