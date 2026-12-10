package com.pirlruc.medsilo.data

import android.os.ParcelFileDescriptor
import androidx.room.withTransaction
import com.pirlruc.medsilo.data.files.AttachmentStore
import com.pirlruc.medsilo.data.files.DecryptedPdf
import com.pirlruc.medsilo.data.files.ImportFailure
import com.pirlruc.medsilo.data.files.ImportOutcome
import com.pirlruc.medsilo.data.files.ImportRefused
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.data.files.StoredFile
import com.pirlruc.medsilo.data.local.AttachmentEntity
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.local.RecordMapper
import com.pirlruc.medsilo.data.local.RecordTagCrossRef
import com.pirlruc.medsilo.data.local.TagEntity
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.FtsQuery
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.domain.record.RecordQuery
import com.pirlruc.medsilo.domain.record.RecordValidator
import com.pirlruc.medsilo.domain.record.file.AttachmentFormat
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Outcome of [RecordRepository.save]. */
sealed interface SaveResult {
    data class Saved(val id: String) : SaveResult

    /** The draft broke at least one rule; nothing was written. */
    data class Invalid(val issues: Set<RecordIssue>) : SaveResult

    /** An update named a record that does not exist (it was deleted meanwhile). */
    data object NotFound : SaveResult
}

/** Outcome of [RecordRepository.attach]. [Added.duplicate] is true when a file with the same hash is already stored. */
sealed interface AttachResult {
    data class Added(val attachment: AttachmentInfo, val duplicate: Boolean) : AttachResult

    data class Failed(val reason: ImportFailure) : AttachResult
}

/**
 * Records, tags, and attachments of the person whose database is open. This is what screens call.
 *
 * File work and anything that must not outlive a lock or person switch runs in [scope], the
 * container's vault scope: it is cancelled on lock and switch, and a cancelled call throws
 * `CancellationException` to its caller. Flows are cold and re-query on every database change.
 */
class RecordRepository(
    private val database: MedsiloDatabase,
    private val store: AttachmentStore,
    private val pdf: DecryptedPdf,
    private val personId: String,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val records = database.recordDao()
    private val attachments = database.attachmentDao()
    private val tags = database.tagDao()

    /** Records matching [query], newest first by record date. */
    fun observeRecords(query: RecordQuery = RecordQuery()): Flow<List<MedicalRecord>> {
        val types = query.types.map { it.code }
        val keys = query.tags.map(RecordValidator::tagKey).distinct()
        val match = FtsQuery.build(query.text)
        val rows = if (match == null) {
            records.observeAll(types.size, types, query.fromEpochDay, query.toEpochDay, keys.size, keys)
        } else {
            records.observeMatching(match, types.size, types, query.fromEpochDay, query.toEpochDay, keys.size, keys)
        }
        return rows.map { list -> list.map(RecordMapper::toDomain) }
    }

    /** One record, or null while it does not exist (also after it is deleted). */
    fun observeRecord(id: String): Flow<MedicalRecord?> = records.observe(id).map { it?.let(RecordMapper::toDomain) }

    /** Every tag name in use, sorted, for tag pickers and filters. */
    fun observeTags(): Flow<List<String>> = tags.observeNames()

    /** Create ([id] null) or update a record. The draft is cleaned and checked first. */
    suspend fun save(id: String?, draft: RecordDraft): SaveResult {
        val clean = RecordValidator.clean(draft)
        val issues = RecordValidator.check(clean)
        if (issues.isNotEmpty()) return SaveResult.Invalid(issues)
        return database.withTransaction {
            val existing = id?.let { records.find(it) }
            if (id != null && existing == null) return@withTransaction SaveResult.NotFound
            val now = nowMs()
            val recordId = id ?: newId()
            records.upsert(RecordMapper.toEntity(recordId, clean, existing?.let { it.record.createdAt } ?: now, now))
            replaceTags(recordId, clean.tags)
            SaveResult.Saved(recordId)
        }
    }

    /** Delete the record's rows in one transaction, then its files. False when there was no such record. */
    suspend fun deleteRecord(id: String): Boolean = inVault {
        val fileIds = database.withTransaction {
            val ids = attachments.idsOf(id)
            val removed = records.delete(id)
            tags.deleteUnused()
            ids.takeIf { removed > 0 }
        }
        fileIds?.let { store.delete(personId, it) }
        fileIds != null
    }

    /** Encrypt [source] into a new attachment of [recordId]. The file and its row exist together or not at all. */
    suspend fun attach(recordId: String, source: ImportSource): AttachResult = inVault {
        val outcome = try {
            store.import(personId, source) { file -> commitAttachment(recordId, file, source.displayName) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            // The database was closed by a lock or person switch while the commit ran.
            ImportOutcome.Failed(ImportFailure.LOCKED)
        }
        when (outcome) {
            is ImportOutcome.Imported -> outcome.result
            is ImportOutcome.Failed -> AttachResult.Failed(outcome.reason)
        }
    }

    private suspend fun commitAttachment(recordId: String, file: StoredFile, displayName: String?): AttachResult.Added =
        database.withTransaction {
            if (records.find(recordId) == null) throw ImportRefused(ImportFailure.NO_RECORD)
            val duplicate = attachments.countWithHash(file.sha256) > 0
            val row = AttachmentEntity(
                id = file.id,
                recordId = recordId,
                mediaType = file.mediaType.code,
                displayName = displayName,
                plainSize = file.plainSize,
                sha256 = file.sha256,
                formatVersion = AttachmentFormat.VERSION,
                createdAt = nowMs(),
                sortOrder = attachments.nextOrder(recordId),
                extractedText = null,
            )
            attachments.insert(row)
            AttachResult.Added(RecordMapper.toInfo(row, file.mediaType), duplicate)
        }

    /** Delete one attachment's row and then its file. False when it does not exist. */
    suspend fun removeAttachment(attachmentId: String): Boolean = inVault {
        val removed = attachments.delete(attachmentId) > 0
        if (removed) store.delete(personId, listOf(attachmentId))
        removed
    }

    /**
     * A plaintext stream of an attachment, or null when it cannot be opened (locked, missing, damaged).
     * Blocking: call it from an IO dispatcher and close the stream. Opening twice is how an image
     * is decoded in two passes (bounds, then sampled).
     */
    fun openStream(info: AttachmentInfo): InputStream? = store.open(personId, info.id, info.plainSize)

    /**
     * A read-only descriptor of the decrypted PDF for `PdfRenderer`. The scratch file is already unlinked;
     * close the descriptor when done (on stop or lock). Null for a non-PDF, a damaged file, or a cancelled open.
     */
    suspend fun openPdf(info: AttachmentInfo): ParcelFileDescriptor? = inVault {
        if (info.mediaType != MediaType.PDF) return@inVault null
        val context = currentCoroutineContext()
        store.open(personId, info.id, info.plainSize) { context.ensureActive() }?.use(pdf::open)
    }

    /** Post-unlock cleanup of half-written and orphaned files. Safe to run at any time. */
    suspend fun sweep() {
        inVault { store.sweep(personId) { attachments.allIds().toSet() } }
    }

    private suspend fun replaceTags(recordId: String, names: List<String>) {
        tags.unlinkAll(recordId)
        val links = names.map { name ->
            val key = RecordValidator.tagKey(name)
            val tag = tags.find(key) ?: TagEntity(0, name, key).let { it.copy(id = tags.insert(it)) }
            RecordTagCrossRef(recordId, tag.id)
        }
        tags.link(links)
        tags.deleteUnused()
    }

    private suspend fun <T> inVault(block: suspend () -> T): T = scope.async { block() }.await()
}
