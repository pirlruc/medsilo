package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One medical record. The type-specific columns are null for every other type; [RecordMapper] enforces that.
 * Dates are epoch days, times are epoch milliseconds.
 */
@Entity(
    tableName = "record",
    indices = [Index(value = ["type", "date_epoch_day"]), Index(value = ["date_epoch_day"])],
)
data class RecordEntity(
    @PrimaryKey val id: String,
    val type: String,
    val title: String,
    @ColumnInfo(name = "date_epoch_day") val dateEpochDay: Long,
    val provider: String?,
    val notes: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "end_epoch_day") val endEpochDay: Long?,
    val specialty: String?,
    val clinician: String?,
    @ColumnInfo(name = "exam_kind") val examKind: String?,
    @ColumnInfo(name = "dose_label") val doseLabel: String?,
    @ColumnInfo(name = "lot_number") val lotNumber: String?,
)
