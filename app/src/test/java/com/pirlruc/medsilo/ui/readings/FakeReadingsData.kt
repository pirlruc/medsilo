package com.pirlruc.medsilo.ui.readings

import com.pirlruc.medsilo.data.BatchDeleteResult
import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ImportBatch
import com.pirlruc.medsilo.data.ImportResult
import com.pirlruc.medsilo.data.ReadingImport
import com.pirlruc.medsilo.data.ReadingSaveResult
import com.pirlruc.medsilo.data.ReadingWindow
import com.pirlruc.medsilo.data.SettingSaveResult
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import java.time.Instant
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** In-memory [ReadingsData] with switches for every outcome the screens handle. Synthetic data only. */
internal class FakeReadingsData : ReadingsData {
    val readings = MutableStateFlow<List<Reading>>(emptyList())
    val setting = MutableStateFlow(GlucoseSetting.DEFAULT)
    val batches = MutableStateFlow<List<ImportBatch>>(emptyList())
    val manualSaves = mutableListOf<Pair<String?, ReadingDraft>>()
    val imports = mutableListOf<ReadingImport>()
    val deleted = mutableListOf<String>()
    val deletedBatches = mutableListOf<String>()
    val savedSettings = mutableListOf<GlucoseSetting>()
    var truncated = false
    var lastMeasured: Instant? = null
    var manualResult: ReadingSaveResult? = null
    var importResult: ImportResult? = null
    var settingResult: SettingSaveResult = SettingSaveResult.Saved
    var deleteResult: DeleteResult = DeleteResult.Deleted
    var batchDeleteResult: BatchDeleteResult? = null
    var failWindow: Throwable? = null
    var failSave: Throwable? = null

    /** Held by a save until completed, so a test can lock the vault while one is in flight. */
    var gate: CompletableDeferred<Unit>? = null
    private val vaultWatchers = mutableListOf<() -> Unit>()
    private var vault = SupervisorJob()

    /** Watchers not yet fired or disposed. */
    val watchers: Int get() = vaultWatchers.size

    /** What a lock does to the real repository: vault children are cancelled and every pending `onVaultClosed` action runs, once. */
    fun closeVault() {
        vault.cancel()
        vault = SupervisorJob()
        val pending = vaultWatchers.toList()
        vaultWatchers.clear()
        pending.forEach { it() }
    }

    override fun observeWindow(kind: ReadingKind, fromMs: Long, toMs: Long): Flow<ReadingWindow> = flow {
        failWindow?.let { throw it }
        readings.map { list ->
            val inside = list.filter { it.kind == kind && it.measuredAt.toEpochMilli() in fromMs until toMs }.sortedBy { it.measuredAt }
            ReadingWindow(inside, truncated)
        }.collect { emit(it) }
    }

    override fun observeReading(id: String): Flow<Reading?> = flow {
        failWindow?.let { throw it }
        readings.map { list -> list.firstOrNull { it.id == id } }.collect { emit(it) }
    }

    override fun observeSetting(): Flow<GlucoseSetting> = setting

    override fun observeRecentImports(): Flow<List<ImportBatch>> = batches

    override suspend fun lastMeasuredAt(kind: ReadingKind, source: ReadingSource): Instant? = lastMeasured

    override suspend fun saveSetting(setting: GlucoseSetting): SettingSaveResult {
        savedSettings += setting
        if (settingResult == SettingSaveResult.Saved) this.setting.value = setting
        return settingResult
    }

    override suspend fun saveManual(id: String?, draft: ReadingDraft): ReadingSaveResult {
        gate?.await()
        failSave?.let { throw it }
        manualSaves += id to draft
        return manualResult ?: ReadingSaveResult.Saved(id ?: "created")
    }

    override suspend fun delete(id: String): DeleteResult {
        deleted += id
        if (deleteResult == DeleteResult.Deleted) readings.value = readings.value.filterNot { it.id == id }
        return deleteResult
    }

    override suspend fun deleteBatch(batchId: String): BatchDeleteResult {
        deletedBatches += batchId
        return batchDeleteResult ?: BatchDeleteResult.Deleted(batches.value.firstOrNull { it.batchId == batchId }?.rows ?: 0)
    }

    override suspend fun saveImport(request: ReadingImport): ImportResult {
        gate?.await()
        failSave?.let { throw it }
        imports += request
        return importResult ?: ImportResult.Saved(request.drafts.size, 0, "batch-${imports.size}")
    }

    override suspend fun <T> inVaultCancellable(block: suspend () -> T): T {
        val scope = CoroutineScope(vault + (currentCoroutineContext()[ContinuationInterceptor] ?: Dispatchers.Default))
        val work = scope.async { block() }
        try {
            return work.await()
        } finally {
            work.cancel()
        }
    }

    override fun onVaultClosed(action: () -> Unit): DisposableHandle {
        var done = false
        val once = {
            if (!done) {
                done = true
                action()
            }
        }
        vaultWatchers += once
        return DisposableHandle {
            vaultWatchers.remove(once)
            once()
        }
    }
}
