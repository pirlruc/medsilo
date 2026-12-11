package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions

/**
 * Full-text index over `attachment.extracted_text`. External content: Room's open delegate (not the generated
 * AutoMigration class) creates the four sync triggers on every open.
 *
 * Invariant: this table and `record_fts` both key on the implicit rowid of a TEXT-primary-key table. `VACUUM` may
 * renumber those rowids, so never run `VACUUM` or `sqlcipher_export` without rebuilding both FTS tables afterwards.
 */
@Fts4(
    contentEntity = AttachmentEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=1"],
)
@Entity(tableName = "attachment_fts")
data class AttachmentFtsEntity(@ColumnInfo(name = "extracted_text") val extractedText: String?)
