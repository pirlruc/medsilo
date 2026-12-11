package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One saved reading of any kind (glucose, blood pressure, weight). Values are plain decimal text, never REAL. The
 * database file belongs to one person, so there is no person column and no foreign key. Rows are leaves: nothing
 * references them, and they are never REPLACEd.
 *
 * [sourceKey] is NOT NULL so the unique index on `(kind, source, source_key)` always bites: a manual row stores
 * `manual:<id>`, an import stores the key its source gave it.
 */
@Entity(
    tableName = "reading",
    indices = [
        Index(value = ["kind", "measured_at"]),
        Index(value = ["kind", "source", "source_key"], unique = true),
        Index(value = ["batch_id"]),
    ],
)
data class ReadingEntity(
    @PrimaryKey val id: String,
    /** `ReadingKind.name`. */
    val kind: String,
    /** Epoch milliseconds UTC. */
    @ColumnInfo(name = "measured_at") val measuredAt: Long,
    /** The UTC offset in force at [measuredAt], in seconds. */
    @ColumnInfo(name = "zone_offset_sec") val zoneOffsetSec: Int,
    /** Glucose, weight or systolic pressure. */
    @ColumnInfo(name = "value_text") val valueText: String,
    /** Diastolic pressure; null for the other kinds. */
    @ColumnInfo(name = "value2_text") val value2Text: String?,
    val unit: String,
    /** `GlucoseContext.name`, glucose rows only. */
    val context: String?,
    /** `ReadingSource.name`. */
    val source: String,
    @ColumnInfo(name = "source_key") val sourceKey: String,
    /** One id per confirmed import, null for a manual row; "Undo this import" deletes by it. */
    @ColumnInfo(name = "batch_id") val batchId: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)
