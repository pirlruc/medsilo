package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Row of one encrypted original file. [id] is also the file name and the id inside the file header.
 * No key material lives here. [sha256] is a duplicate hint only. [extractedText] is the recognised report text, written only when the person confirms a lab review (null otherwise).
 */
@Entity(
    tableName = "attachment",
    foreignKeys = [
        ForeignKey(
            entity = RecordEntity::class,
            parentColumns = ["id"],
            childColumns = ["record_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["record_id"]), Index(value = ["sha256"])],
)
data class AttachmentEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "record_id") val recordId: String,
    @ColumnInfo(name = "media_type") val mediaType: String,
    @ColumnInfo(name = "display_name") val displayName: String?,
    @ColumnInfo(name = "plain_size") val plainSize: Long,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val sha256: ByteArray,
    @ColumnInfo(name = "format_version") val formatVersion: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "extracted_text") val extractedText: String?,
)
