package com.pirlruc.medsilo.data.local

import androidx.room.Embedded
import androidx.room.Junction
import androidx.room.Relation

/** A record row with its attachment rows and tags, loaded in one transaction. */
data class RecordFull(
    @Embedded val record: RecordEntity,
    @Relation(parentColumn = "id", entityColumn = "record_id")
    val attachments: List<AttachmentEntity>,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(value = RecordTagCrossRef::class, parentColumn = "record_id", entityColumn = "tag_id"),
    )
    val tags: List<TagEntity>,
)
