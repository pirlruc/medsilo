package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** A tag name as first typed. [normalizedName] (NFC, case-folded) is the identity. */
@Entity(tableName = "tag", indices = [Index(value = ["normalized_name"], unique = true)])
data class TagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long,
    val name: String,
    @ColumnInfo(name = "normalized_name") val normalizedName: String,
)

/** Link between a record and a tag. Both sides cascade. */
@Entity(
    tableName = "record_tag",
    primaryKeys = ["record_id", "tag_id"],
    foreignKeys = [
        ForeignKey(entity = RecordEntity::class, parentColumns = ["id"], childColumns = ["record_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tag_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["tag_id"])],
)
data class RecordTagCrossRef(@ColumnInfo(name = "record_id") val recordId: String, @ColumnInfo(name = "tag_id") val tagId: Long)
