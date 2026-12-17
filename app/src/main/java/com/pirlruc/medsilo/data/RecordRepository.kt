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
import com.pirlruc.medsilo.data.local.AppointmentRecordEntity
import com.pirlruc.medsilo.data.local.AttachmentEntity
import com.pirlruc.medsilo.data.local.LabResultMapper
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.local.RecordFull
import com.pirlruc.medsilo.data.local.RecordMapper
import com.pirlruc.medsilo.data.local.RecordTagCrossRef
import com.pirlruc.medsilo.data.local.TagEntity
import com.pirlruc.medsilo.domain.lab.Analyte
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.lab.LabIssue
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.domain.lab.LabResultDraft
import com.pirlruc.medsilo.domain.lab.LabResultValidator
import com.pirlruc.medsilo.domain.lab.OcrText
import com.pirlruc.medsilo.domain.lab.trend.Trend
import com.pirlruc.medsilo.domain.lab.trend.TrendBuilder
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
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Outcome of [RecordRepository.save]. */
sealed interface SaveResult {
    data class Saved(val id: String) : SaveResult

    /** The draft broke at least one rule; nothing was written. */
    data class Invalid(val issues: Set<RecordIssue>) : SaveResult

    /** An update named a record that does not exist (it was deleted meanwhile). */
    data object NotFound : SaveResult
}

/** Outcome of [RecordRepository.saveFromAppointment]. */
sealed interface VisitSaveResult {
    /** The record is saved and linked to its appointment. */
    data class Saved(val id: String) : VisitSaveResult

    /** The record is saved, but the appointment was deleted meanwhile or already has a record: there is no link. */
    data class SavedWithoutLink(val id: String) : VisitSaveResult

    /** The draft broke at least one rule; nothing was written. */
    data class Invalid(val issues: Set<RecordIssue>) : VisitSaveResult
}

/** Outcome of [RecordRepository.attach]. [Added.duplicate] is true when a file with the same hash is already stored. */
sealed interface AttachResult {
    data class Added(val attachment: AttachmentInfo, val duplicate: Boolean) : AttachResult

    data class Failed(val reason: ImportFailure) : AttachResult
}

/** An analyte with at least one confirmed result: how many, and the date (epoch day) of the latest record that holds one. */
data class TrendableAnalyte(val analyte: Analyte, val results: Int, val lastEpochDay: Long)

/**
 * Records, tags, and attachments of the person whose database is open. This is what screens call.
 *
 * File work and anything that must not outlive a lock or person switch runs in [vault], the
 * container's [Vault]: it is cancelled on lock and switch, and a cancelled call throws
 * `CancellationException` to its caller. Flows are cold and re-query on every database change.
 */
class RecordRepository(
    private val database: MedsiloDatabase,
    private val store: AttachmentStore,
    private val pdf: DecryptedPdf,
    private val personId: String,
    private val vault: Vault,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val catalogue: AnalyteCatalogue = AnalyteCatalogue.default,
) {
    private val records = database.recordDao()
    private val attachments = database.attachmentDao()
    private val tags = database.tagDao()
    private val labResults = database.labResultDao()
    private val appointments = database.appointmentDao()
    private val appointmentLinks = database.appointmentRecordDao()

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

    /**
     * Creates a record from [draft] and links it to [appointmentId], in one transaction. When the appointment is gone, or
     * already has a record, the record is still saved and the result says it has no link ([VisitSaveResult.SavedWithoutLink]).
     * Both are checked inside the transaction, so the link insert cannot fail on a key.
     */
    suspend fun saveFromAppointment(draft: RecordDraft, appointmentId: String): VisitSaveResult {
        val clean = RecordValidator.clean(draft)
        val issues = RecordValidator.check(clean)
        if (issues.isNotEmpty()) return VisitSaveResult.Invalid(issues)
        return database.withTransaction {
            val now = nowMs()
            val recordId = newId()
            records.upsert(RecordMapper.toEntity(recordId, clean, now, now))
            replaceTags(recordId, clean.tags)
            val linkable = appointments.find(appointmentId) != null && appointmentLinks.countFor(appointmentId, recordId) == 0
            if (linkable) {
                appointmentLinks.insert(AppointmentRecordEntity(appointmentId, recordId))
                VisitSaveResult.Saved(recordId)
            } else {
                VisitSaveResult.SavedWithoutLink(recordId)
            }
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

    /** Confirmed lab results of [recordId] by display order. A row whose text no longer validates is left out. */
    fun observeLabResults(recordId: String): Flow<List<LabResult>> =
        labResults.observe(recordId).map { rows -> rows.mapNotNull(LabResultMapper::toDomain) }

    /** Analytes that have confirmed results, by catalogue order. An id the catalogue no longer knows is left out. */
    fun observeTrendable(): Flow<List<TrendableAnalyte>> = labResults.observeTrendable().map { rows ->
        val byId = rows.associateBy { it.analyteId }
        catalogue.analytes.mapNotNull { analyte -> byId[analyte.id]?.let { TrendableAnalyte(analyte, it.results, it.lastEpochDay) } }
    }

    /** The trend of [analyteId] over every confirmed result, or null for an id the catalogue does not know. Nothing is stored: values are derived on read. */
    fun observeTrend(analyteId: String): Flow<Trend?> {
        val analyte = catalogue.byId(analyteId) ?: return flowOf(null)
        return labResults.observeTrend(analyteId).map { rows ->
            TrendBuilder.build(catalogue, analyte, rows.mapNotNull(LabResultMapper::toTrendRow))
        }
    }

    /**
     * Saves a lab review in one transaction; every check runs before the first write, so any result other than
     * [LabSaveResult.Saved] wrote nothing. The caller's own cancellation propagates; a vault closed by lock or
     * person switch gives [LabSaveResult.Locked].
     */
    suspend fun saveLabReview(request: LabReviewSave): LabSaveResult {
        val drafts = when (request) {
            is LabReviewSave.FromAttachment -> request.rows
            is LabReviewSave.EditAll -> request.rows.map { it.draft }
        }.map(LabResultValidator::clean)
        val rowIssues = drafts.withIndex().associate { (index, draft) ->
            index to LabResultValidator.check(draft)
        }.filterValues { it.isNotEmpty() }
        if (rowIssues.isNotEmpty()) return LabSaveResult.Invalid(rows = rowIssues)
        return try {
            inVault { database.withTransaction { reviewInTransaction(request, drafts) } }
        } catch (_: CancellationException) {
            // The vault was cancelled while the caller was not; the caller's own cancellation is rethrown here.
            currentCoroutineContext().ensureActive()
            LabSaveResult.Locked
        } catch (error: IllegalStateException) {
            // Room reports a closed database this way. Anything else is a bug and must not read as a lock.
            if (database.isOpen && !closedUnderneath(error)) throw error
            LabSaveResult.Locked
        }
    }

    private suspend fun reviewInTransaction(request: LabReviewSave, drafts: List<LabResultDraft>): LabSaveResult {
        val full = records.find(request.recordId) ?: return LabSaveResult.NoRecord
        return when (request) {
            is LabReviewSave.FromAttachment -> replaceFromAttachment(full, request, drafts)
            is LabReviewSave.EditAll -> replaceAll(full, request, drafts)
        }
    }

    private suspend fun replaceFromAttachment(
        full: RecordFull,
        request: LabReviewSave.FromAttachment,
        drafts: List<LabResultDraft>,
    ): LabSaveResult {
        val recordId = request.recordId
        attachments.find(request.attachmentId)?.takeIf { it.recordId == recordId } ?: return LabSaveResult.AttachmentGone
        if (labResults.countOutside(recordId, request.attachmentId) + drafts.size > LabResultValidator.MAX_ROWS) return tooMany()
        val header = headerChange(full, request.header)
        val headerIssues = header?.let(RecordValidator::check).orEmpty()
        if (headerIssues.isNotEmpty()) return LabSaveResult.Invalid(record = headerIssues)
        // Checks are done. From here every failure throws, so the transaction rolls back whole.
        labResults.deleteOfAttachment(recordId, request.attachmentId)
        val base = labResults.nextOrder(recordId)
        insertRows(recordId, drafts.map { it to request.attachmentId }, base)
        attachments.setExtractedText(request.attachmentId, recordId, request.extractedText?.let(OcrText::capForStorage))
        header?.let { records.upsert(RecordMapper.toEntity(recordId, it, full.record.createdAt, nowMs())) }
        return LabSaveResult.Saved(drafts.size)
    }

    private suspend fun replaceAll(full: RecordFull, request: LabReviewSave.EditAll, drafts: List<LabResultDraft>): LabSaveResult {
        val recordId = full.record.id
        if (drafts.size > LabResultValidator.MAX_ROWS) return tooMany()
        // A source file that vanished is what SET NULL would have made of it.
        val known = attachments.idsOf(recordId).toSet()
        val sources = request.rows.map { row -> row.attachmentId?.takeIf { it in known } }
        labResults.deleteOfRecord(recordId)
        insertRows(recordId, drafts.zip(sources), 0)
        return LabSaveResult.Saved(drafts.size)
    }

    private suspend fun insertRows(recordId: String, rows: List<Pair<LabResultDraft, String?>>, base: Int) {
        val entities = rows.mapIndexed { index, (draft, source) ->
            val result =
                checkNotNull(LabResultValidator.toResult(draft, newId(), recordId, source, base + index)) { "A checked row must convert." }
            LabResultMapper.toEntity(result)
        }
        labResults.insertAll(entities)
    }

    private fun tooMany() = LabSaveResult.Invalid(batch = setOf(LabIssue.TOO_MANY_ROWS))

    /** The cleaned draft of [full] with [patch] applied, or null when the patch changes nothing. */
    private fun headerChange(full: RecordFull, patch: RecordHeaderPatch): RecordDraft? {
        val date = patch.dateEpochDay?.takeIf { it != full.record.dateEpochDay }
        val provider = patch.provider?.takeIf { it != full.record.provider }
        if (date == null && provider == null) return null
        val base = RecordMapper.draftOf(full)
        return RecordValidator.clean(base.copy(dateEpochDay = date ?: base.dateEpochDay, provider = provider ?: base.provider))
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

    /** See [Vault.inVaultCancellable]. */
    suspend fun <T> inVaultCancellable(block: suspend () -> T): T = vault.inVaultCancellable(block)

    /** See [Vault.onVaultClosed]. */
    fun onVaultClosed(action: () -> Unit): DisposableHandle = vault.onVaultClosed(action)

    private suspend fun <T> inVault(block: suspend () -> T): T = vault.inVault(block)
}
