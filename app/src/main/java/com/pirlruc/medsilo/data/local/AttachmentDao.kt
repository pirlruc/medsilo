package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface AttachmentDao {
    @Insert
    suspend fun insert(attachment: AttachmentEntity)

    @Query("SELECT * FROM attachment WHERE id = :id")
    suspend fun find(id: String): AttachmentEntity?

    @Query("SELECT id FROM attachment WHERE record_id = :recordId")
    suspend fun idsOf(recordId: String): List<String>

    @Query("SELECT id FROM attachment")
    suspend fun allIds(): List<String>

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM attachment WHERE record_id = :recordId")
    suspend fun nextOrder(recordId: String): Int

    /** How many stored files already have this plaintext hash. Only a hint for "already added". */
    @Query("SELECT COUNT(*) FROM attachment WHERE sha256 = :sha256")
    suspend fun countWithHash(sha256: ByteArray): Int

    /** Sets or clears the searchable report text of [id], only when it belongs to [recordId]. 0 when it does not. */
    @Query("UPDATE attachment SET extracted_text = :text WHERE id = :id AND record_id = :recordId")
    suspend fun setExtractedText(id: String, recordId: String, text: String?): Int

    @Query("DELETE FROM attachment WHERE id = :id")
    suspend fun delete(id: String): Int
}
