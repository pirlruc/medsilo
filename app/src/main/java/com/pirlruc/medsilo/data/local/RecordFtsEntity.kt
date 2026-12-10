package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions

/** Full-text index over a record's searchable text. External content: Room keeps it in step with `record`. */
@Fts4(
    contentEntity = RecordEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=1"],
)
@Entity(tableName = "record_fts")
data class RecordFtsEntity(
    val title: String,
    val provider: String?,
    val notes: String?,
    val specialty: String?,
    val clinician: String?,
    @ColumnInfo(name = "exam_kind") val examKind: String?,
)
