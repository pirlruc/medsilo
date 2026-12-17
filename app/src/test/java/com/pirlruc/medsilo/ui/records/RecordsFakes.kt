package com.pirlruc.medsilo.ui.records

import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pirlruc.medsilo.data.AttachResult
import com.pirlruc.medsilo.data.LabReviewSave
import com.pirlruc.medsilo.data.LabSaveResult
import com.pirlruc.medsilo.data.SaveResult
import com.pirlruc.medsilo.data.TrendableAnalyte
import com.pirlruc.medsilo.data.VisitSaveResult
import com.pirlruc.medsilo.data.files.ImportSource
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.domain.lab.trend.Trend
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MediaType
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordQuery
import java.io.InputStream
import java.time.LocalDate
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

/** Synthetic records only. Nothing here resembles a real person or document. */
internal object RecordSamples {
    val DAY: Long = LocalDate.of(2026, 3, 4).toEpochDay()

    fun attachment(id: String, recordId: String = "r1", type: MediaType = MediaType.PDF, name: String? = "synthetic-$id") = AttachmentInfo(id, recordId, type, name, 2_000, 1L, 0, 1)

    fun record(
        id: String = "r1",
        title: String = "Synthetic check-up",
        day: Long = DAY,
        details: RecordDetails = RecordDetails.Consultation("General practice", "Dr. Example"),
        tags: List<String> = emptyList(),
        attachments: List<AttachmentInfo> = emptyList(),
        provider: String? = "Example Clinic",
        notes: String? = null,
    ) = MedicalRecord(id, title, day, provider, notes, details, 1L, 2L, tags, attachments)
}

/** In-memory [RecordsData] with switches for every failure the screens handle. */
internal class FakeRecordsData : RecordsData {
    val records = MutableStateFlow<List<MedicalRecord>>(emptyList())
    val tags = MutableStateFlow<List<String>>(emptyList())
    val queries = mutableListOf<RecordQuery>()
    val saved = mutableListOf<Pair<String?, RecordDraft>>()
    val attached = mutableListOf<String>()
    val deleted = mutableListOf<String>()
    val removed = mutableListOf<String>()
    var failList: Throwable? = null
    var failRecord: Throwable? = null
    var failTags: Throwable? = null
    var saveResult: SaveResult? = null
    var failSave: Throwable? = null
    var deleteOk = true
    var failDelete: Throwable? = null
    var attachResult: AttachResult = AttachResult.Added(RecordSamples.attachment("new"), duplicate = false)
    var failAttach: Throwable? = null
    var gate: CompletableDeferred<Unit>? = null
    val streams = mutableMapOf<String, ByteArray>()
    var pdf: () -> ParcelFileDescriptor? = { null }
    var failPdf: Throwable? = null
    val labResults = MutableStateFlow<List<LabResult>>(emptyList())
    val trendable = MutableStateFlow<List<TrendableAnalyte>>(emptyList())
    val trends = MutableStateFlow<Map<String, Trend>>(emptyMap())
    var failLabResults: Throwable? = null
    val labSaves = mutableListOf<LabReviewSave>()
    var labSaveResult: LabSaveResult? = null
    var failLabSave: Throwable? = null
    private val vaultWatchers = mutableListOf<() -> Unit>()

    /** Watchers not yet fired or disposed. */
    val watchers: Int get() = vaultWatchers.size

    private var vault = SupervisorJob()

    /** What a lock does to the real repository: vault children are cancelled and every pending `onVaultClosed` action runs, once. */
    fun closeVault() {
        vault.cancel()
        vault = SupervisorJob()
        val pending = vaultWatchers.toList()
        vaultWatchers.clear()
        pending.forEach { it() }
    }

    override fun observeRecords(query: RecordQuery): Flow<List<MedicalRecord>> = flow {
        failList?.let { throw it }
        queries += query
        records.collect { list -> emit(list.filter { query.types.isEmpty() || it.type in query.types }) }
    }

    override fun observeRecord(id: String): Flow<MedicalRecord?> = flow {
        failRecord?.let { throw it }
        records.map { list -> list.firstOrNull { it.id == id } }.collect { emit(it) }
    }

    override fun observeTags(): Flow<List<String>> = flow {
        failTags?.let { throw it }
        tags.collect { emit(it) }
    }

    override suspend fun save(id: String?, draft: RecordDraft): SaveResult {
        gate?.await()
        failSave?.let { throw it }
        saved += id to draft
        val result = saveResult ?: SaveResult.Saved(id ?: "created")
        if (result is SaveResult.Saved) {
            val stored = MedicalRecord(result.id, draft.title, draft.dateEpochDay, draft.provider, draft.notes, draft.details, 1L, 2L, draft.tags, emptyList())
            records.value = records.value.filterNot { it.id == result.id } + stored
        }
        return result
    }

    val visits = mutableListOf<Pair<RecordDraft, String>>()

    /** Forced result of [saveFromAppointment]; null saves and links. */
    var visitResult: VisitSaveResult? = null

    override suspend fun saveFromAppointment(draft: RecordDraft, appointmentId: String): VisitSaveResult {
        gate?.await()
        failSave?.let { throw it }
        visits += draft to appointmentId
        val result = visitResult ?: VisitSaveResult.Saved("visit")
        val id = when (result) {
            is VisitSaveResult.Saved -> result.id
            is VisitSaveResult.SavedWithoutLink -> result.id
            is VisitSaveResult.Invalid -> return result
        }
        val stored = MedicalRecord(id, draft.title, draft.dateEpochDay, draft.provider, draft.notes, draft.details, 1L, 2L, draft.tags, emptyList())
        records.value = records.value.filterNot { it.id == id } + stored
        return result
    }

    override suspend fun deleteRecord(id: String): Boolean {
        failDelete?.let { throw it }
        deleted += id
        if (deleteOk) records.value = records.value.filterNot { it.id == id }
        return deleteOk
    }

    override suspend fun attach(recordId: String, source: ImportSource): AttachResult {
        gate?.await()
        failAttach?.let { throw it }
        source.open()?.close()
        attached += recordId
        return attachResult
    }

    override suspend fun removeAttachment(id: String): Boolean {
        removed += id
        return deleteOk
    }

    override fun openStream(info: AttachmentInfo): InputStream? = streams[info.id]?.inputStream()

    override suspend fun openPdf(info: AttachmentInfo): ParcelFileDescriptor? {
        gate?.await()
        failPdf?.let { throw it }
        return pdf()
    }

    override fun observeLabResults(recordId: String): Flow<List<LabResult>> = flow {
        failLabResults?.let { throw it }
        labResults.map { rows -> rows.filter { it.recordId == recordId } }.collect { emit(it) }
    }

    /** Thrown by [observeTrendable] and [observeTrend] when set. */
    var failTrends: Throwable? = null

    override fun observeTrendable(): Flow<List<TrendableAnalyte>> = flow {
        failTrends?.let { throw it }
        trendable.collect { emit(it) }
    }

    override fun observeTrend(analyteId: String): Flow<Trend?> = flow {
        failTrends?.let { throw it }
        trends.map { it[analyteId] }.collect { emit(it) }
    }

    override suspend fun saveLabReview(request: LabReviewSave): LabSaveResult {
        gate?.await()
        failLabSave?.let { throw it }
        labSaves += request
        return labSaveResult ?: LabSaveResult.Saved(0)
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

/** A view model created in [store], so `store.clear()` runs its `onCleared`. */
internal inline fun <reified T : ViewModel> createdIn(store: ViewModelStore, crossinline create: () -> T): T {
    val owner = object : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore = store
    }
    return ViewModelProvider.create(owner, viewModelFactory { initializer { create() } })[T::class]
}

/**
 * FileProvider caches each authority's roots in a static map on first use, but Robolectric gives every
 * test a new cache directory. Without this, the second test's capture URIs fall outside the cached root.
 */
internal fun resetFileProviderRoots() {
    val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
    field.isAccessible = true
    (field.get(null) as MutableMap<*, *>).clear()
}
