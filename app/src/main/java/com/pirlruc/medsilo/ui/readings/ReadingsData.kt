package com.pirlruc.medsilo.ui.readings

import com.pirlruc.medsilo.data.BatchDeleteResult
import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ImportBatch
import com.pirlruc.medsilo.data.ImportResult
import com.pirlruc.medsilo.data.ReadingImport
import com.pirlruc.medsilo.data.ReadingRepository
import com.pirlruc.medsilo.data.ReadingSaveResult
import com.pirlruc.medsilo.data.ReadingWindow
import com.pirlruc.medsilo.data.SettingSaveResult
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import java.time.Instant
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.flow.Flow

/**
 * What the readings screens read and write. [RepositoryReadings] is the production one; tests pass fakes. A view model
 * keeps the instance of its own session and never resolves another at save time.
 */
interface ReadingsData {
    /** Readings of [kind] with `fromMs <= measured_at < toMs`, oldest first, capped; see [ReadingWindow.truncated]. */
    fun observeWindow(kind: ReadingKind, fromMs: Long, toMs: Long): Flow<ReadingWindow>

    /** One reading by id; null when it is gone. */
    fun observeReading(id: String): Flow<Reading?>

    fun observeSetting(): Flow<GlucoseSetting>

    fun observeRecentImports(): Flow<List<ImportBatch>>

    suspend fun lastMeasuredAt(kind: ReadingKind, source: ReadingSource): Instant?

    suspend fun saveSetting(setting: GlucoseSetting): SettingSaveResult

    /** Creates ([id] null) or edits a manual reading. */
    suspend fun saveManual(id: String?, draft: ReadingDraft): ReadingSaveResult

    suspend fun delete(id: String): DeleteResult

    /** Undoes an import by deleting the rows that still carry [batchId]. */
    suspend fun deleteBatch(batchId: String): BatchDeleteResult

    /** Imports checked drafts in one transaction; anything but `Saved` wrote nothing. */
    suspend fun saveImport(request: ReadingImport): ImportResult

    /** Runs [block] as a vault child that a lock, person switch, or the caller's cancellation cancels. */
    suspend fun <T> inVaultCancellable(block: suspend () -> T): T

    /** Runs [action] once, off the main thread, when the vault closes or the handle is disposed. It must not block. */
    fun onVaultClosed(action: () -> Unit): DisposableHandle
}

/** Forwards every call to one person's [ReadingRepository]. */
class RepositoryReadings(private val repository: ReadingRepository) : ReadingsData {
    override fun observeWindow(kind: ReadingKind, fromMs: Long, toMs: Long): Flow<ReadingWindow> =
        repository.observeWindow(kind, fromMs, toMs)

    override fun observeReading(id: String): Flow<Reading?> = repository.observeReading(id)

    override fun observeSetting(): Flow<GlucoseSetting> = repository.observeSetting()

    override fun observeRecentImports(): Flow<List<ImportBatch>> = repository.observeRecentImports()

    override suspend fun lastMeasuredAt(kind: ReadingKind, source: ReadingSource): Instant? = repository.lastMeasuredAt(kind, source)

    override suspend fun saveSetting(setting: GlucoseSetting): SettingSaveResult = repository.saveSetting(setting)

    override suspend fun saveManual(id: String?, draft: ReadingDraft): ReadingSaveResult = repository.saveManual(id, draft)

    override suspend fun delete(id: String): DeleteResult = repository.delete(id)

    override suspend fun deleteBatch(batchId: String): BatchDeleteResult = repository.deleteBatch(batchId)

    override suspend fun saveImport(request: ReadingImport): ImportResult = repository.saveImport(request)

    override suspend fun <T> inVaultCancellable(block: suspend () -> T): T = repository.inVaultCancellable(block)

    override fun onVaultClosed(action: () -> Unit): DisposableHandle = repository.onVaultClosed(action)
}
