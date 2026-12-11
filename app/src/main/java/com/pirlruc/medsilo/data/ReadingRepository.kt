package com.pirlruc.medsilo.data

import androidx.room.withTransaction
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.data.local.ReadingEntity
import com.pirlruc.medsilo.data.local.ReadingMapper
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.reading.GlucoseDisplay
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.ReadingValidator
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Glucose, blood pressure, and weight readings of the person whose database is open. Writes run as children of the
 * session's [Vault], so one lock, eviction, or person switch cancels them: they end as `Locked` with nothing written
 * (the transaction rolls back) or as saved. A caller must hold the repository of its own session and never look one up
 * at save time, so a late result cannot write into another person's database.
 *
 * Every write is checked before its first row is written; a result other than the saved one wrote nothing. No
 * store, key, or Health Connect call runs inside a transaction.
 */
class ReadingRepository(
    private val database: MedsiloDatabase,
    private val vault: Vault,
    private val now: () -> Instant = Instant::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val catalogue: AnalyteCatalogue = AnalyteCatalogue.default,
) {
    private val readings = database.readingDao()
    private val settings = database.glucoseSettingDao()

    /** Readings of [kind] with `fromMs <= measured_at < toMs`, oldest first. At most [MAX_WINDOW_ROWS]; [ReadingWindow.truncated] says more existed. */
    fun observeWindow(kind: ReadingKind, fromMs: Long, toMs: Long): Flow<ReadingWindow> =
        readings.observeWindow(kind.name, fromMs, toMs, MAX_WINDOW_ROWS + 1).map { rows ->
            ReadingWindow(rows.take(MAX_WINDOW_ROWS).mapNotNull(ReadingMapper::toDomain), truncated = rows.size > MAX_WINDOW_ROWS)
        }

    /** One reading, for the edit form; null when it is gone or its stored row does not read back. */
    fun observeReading(id: String): Flow<Reading?> = readings.observeById(id).map { row -> row?.let(ReadingMapper::toDomain) }

    /** The glucose setting; the defaults while there is no row or the stored row is invalid. */
    fun observeSetting(): Flow<GlucoseSetting> = settings.observe().map { row ->
        row?.let(ReadingMapper::toDomain)?.takeIf { valid(it) } ?: GlucoseSetting.DEFAULT
    }

    /** The newest import batches that still have rows, newest first. */
    fun observeRecentImports(): Flow<List<ImportBatch>> = readings.observeRecentImports().map { rows ->
        rows.mapNotNull(ReadingMapper::toDomain)
    }

    /** When the newest reading of [kind] from [source] was taken, or null when there is none. */
    suspend fun lastMeasuredAt(kind: ReadingKind, source: ReadingSource): Instant? =
        vault.inVault { readings.lastMeasuredAt(kind.name, source.name) }?.let(Instant::ofEpochMilli)

    /** Saves the glucose display setting. */
    suspend fun saveSetting(setting: GlucoseSetting): SettingSaveResult {
        val range = setting.range
        if (GlucoseDisplay.rangeFromDisplay(range.low, range.high, range.unit, catalogue) == null) return SettingSaveResult.Invalid
        return committed(SettingSaveResult.Locked) {
            settings.upsert(ReadingMapper.toEntity(setting))
            SettingSaveResult.Saved
        }
    }

    /** Creates ([id] null) or edits a manual reading. The draft is cleaned and checked first. An imported reading cannot be edited. */
    suspend fun saveManual(id: String?, draft: ReadingDraft): ReadingSaveResult {
        val clean = ReadingValidator.clean(draft)
        val at = now()
        val issues = ReadingValidator.check(clean, at, catalogue)
        if (issues.isNotEmpty()) return ReadingSaveResult.Invalid(issues)
        return committed(ReadingSaveResult.Locked) {
            if (id == null) createManual(clean, at) else editManual(id, clean)
        }
    }

    private suspend fun createManual(draft: ReadingDraft, at: Instant): ReadingSaveResult {
        val created = newId()
        val reading =
            checkNotNull(ReadingValidator.toReading(draft, created, ReadingSource.MANUAL, null, at, catalogue)) {
                "A checked draft must convert."
            }
        readings.insert(ReadingMapper.toEntity(reading, at.toEpochMilli()))
        return ReadingSaveResult.Saved(created)
    }

    private suspend fun editManual(id: String, draft: ReadingDraft): ReadingSaveResult {
        val reading =
            checkNotNull(ReadingValidator.toReading(draft, id, ReadingSource.MANUAL, null, now(), catalogue)) {
                "A checked draft must convert."
            }
        val entity = ReadingMapper.toEntity(reading, 0L)
        val changed = readings.updateManual(
            id,
            entity.kind,
            entity.measuredAt,
            entity.zoneOffsetSec,
            entity.valueText,
            entity.value2Text,
            entity.unit,
            entity.context,
        )
        return if (changed > 0) ReadingSaveResult.Saved(id) else ReadingSaveResult.NotFound
    }

    /** Deletes one reading, manual or imported. */
    suspend fun delete(id: String): DeleteResult = committed(DeleteResult.Locked) {
        if (readings.delete(id) > 0) DeleteResult.Deleted else DeleteResult.NotFound
    }

    /** Undoes an import: deletes exactly the rows that still carry [batchId], which are the rows that import added. */
    suspend fun deleteBatch(batchId: String): BatchDeleteResult = committed(BatchDeleteResult.Locked) {
        BatchDeleteResult.Deleted(readings.deleteBatch(batchId))
    }

    /**
     * Imports [request] in one transaction. Every check runs before the first write, so one bad row writes nothing.
     * Rows already stored (same kind, source, and source key) are ignored and counted as duplicates; repeating an import
     * adds no rows.
     */
    suspend fun saveImport(request: ReadingImport): ImportResult {
        val batchIssues = ReadingValidator.checkBatch(request.drafts)
        if (batchIssues.isNotEmpty()) return ImportResult.Invalid(batch = batchIssues)
        val at = now()
        val drafts = request.drafts.map(ReadingValidator::clean)
        val rowIssues = drafts.withIndex().associate { (index, draft) ->
            index to ReadingValidator.checkImported(draft, at, catalogue)
        }.filterValues { it.isNotEmpty() }
        if (rowIssues.isNotEmpty()) return ImportResult.Invalid(rows = rowIssues)
        return committed(ImportResult.Locked, transaction = false) {
            val batchId = newId()
            val rows = drafts.map { draft -> entityOf(draft, request.source, batchId, at) }
            database.withTransaction { writeChunks(rows, batchId, drafts.size) }
        }
    }

    private fun entityOf(draft: ReadingDraft, source: ReadingSource, batchId: String, at: Instant): ReadingEntity {
        val reading =
            checkNotNull(ReadingValidator.toReading(draft, newId(), source, batchId, at, catalogue)) { "A checked draft must convert." }
        return ReadingMapper.toEntity(reading, at.toEpochMilli())
    }

    private suspend fun writeChunks(rows: List<ReadingEntity>, batchId: String, total: Int): ImportResult {
        rows.chunked(CHUNK).forEach { chunk ->
            currentCoroutineContext().ensureActive()
            readings.insertIgnore(chunk)
        }
        val inserted = readings.countBatch(batchId)
        return ImportResult.Saved(inserted, total - inserted, batchId.takeIf { inserted > 0 })
    }

    /** See [Vault.inVaultCancellable]. */
    suspend fun <T> inVaultCancellable(block: suspend () -> T): T = vault.inVaultCancellable(block)

    /** See [Vault.onVaultClosed]. */
    fun onVaultClosed(action: () -> Unit): DisposableHandle = vault.onVaultClosed(action)

    private fun valid(setting: GlucoseSetting): Boolean = setting.range.let {
        GlucoseDisplay.rangeFromDisplay(it.low, it.high, it.unit, catalogue) !=
            null
    }

    /**
     * Runs [block] as a vault child, in a transaction unless [transaction] is false. The caller's own cancellation
     * propagates; a vault closed by lock or person switch, or a database closed underneath, gives [locked].
     */
    private suspend fun <T> committed(locked: T, transaction: Boolean = true, block: suspend () -> T): T = try {
        vault.inVault { if (transaction) database.withTransaction { block() } else block() }
    } catch (_: CancellationException) {
        // The vault was cancelled while the caller was not; the caller's own cancellation is rethrown here.
        currentCoroutineContext().ensureActive()
        locked
    } catch (error: IllegalStateException) {
        // Room reports a closed database this way. Anything else is a bug and must not read as a lock.
        if (database.isOpen && !closedUnderneath(error)) throw error
        locked
    }

    private companion object {
        const val CHUNK = 1_000
    }
}
