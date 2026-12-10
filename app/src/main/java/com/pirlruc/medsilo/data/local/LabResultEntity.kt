package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One confirmed lab result. The value is plain decimal text (never REAL); the canonical value, the flag, and the
 * printed range text are derived on read, so nothing stored goes stale when the catalogue changes. Removing the
 * source file keeps the row (it reads as a manual row); removing the record removes it.
 */
@Entity(
    tableName = "lab_result",
    foreignKeys = [
        ForeignKey(
            entity = RecordEntity::class,
            parentColumns = ["id"],
            childColumns = ["record_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = AttachmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["attachment_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["record_id", "sort_order"]), Index(value = ["attachment_id"])],
)
data class LabResultEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "record_id") val recordId: String,
    @ColumnInfo(name = "attachment_id") val attachmentId: String?,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "analyte_id") val analyteId: String?,
    @ColumnInfo(name = "raw_name") val rawName: String,
    /** `Comparator.symbol`: "", "<", "<=", ">", ">=". */
    val comparator: String,
    /** `BigDecimal.toPlainString()` of the validated value; the scale is kept. */
    @ColumnInfo(name = "value_text") val valueText: String,
    val unit: String,
    @ColumnInfo(name = "ref_low_text") val refLowText: String?,
    @ColumnInfo(name = "ref_high_text") val refHighText: String?,
    @ColumnInfo(name = "ref_low_open") val refLowOpen: Boolean,
    @ColumnInfo(name = "ref_high_open") val refHighOpen: Boolean,
)
