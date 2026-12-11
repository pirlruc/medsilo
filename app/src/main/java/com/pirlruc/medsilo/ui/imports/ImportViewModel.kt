package com.pirlruc.medsilo.ui.imports

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pirlruc.medsilo.data.ReadingImport
import com.pirlruc.medsilo.data.csv.CsvFileReader
import com.pirlruc.medsilo.data.csv.CsvFileResult
import com.pirlruc.medsilo.data.health.HealthAvailability
import com.pirlruc.medsilo.data.health.HealthReadResult
import com.pirlruc.medsilo.data.health.HealthReaderPort
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.csv.CsvHints
import com.pirlruc.medsilo.domain.reading.csv.CsvParseResult
import com.pirlruc.medsilo.domain.reading.csv.ReadingCsvParser
import com.pirlruc.medsilo.domain.reading.csv.UnrecognisedReason
import com.pirlruc.medsilo.ui.readings.ReadingsData
import com.pirlruc.medsilo.ui.records.guarded
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The rows an import will save, and the file text while a choice is still open. Never in state, logs or the route. */
private class ImportPayload(val text: String?, val drafts: List<ReadingDraft>, val source: ReadingSource)

/** What one read gave: a payload and its preview, or a fixed failure. */
private sealed interface ReadOutcome {
    class Ready(val payload: ImportPayload, val summary: ImportSummary) : ReadOutcome

    class Failed(val reason: ImportFailure) : ReadOutcome
}

/** The work dispatchers: file reads on [io], parsing and checking on [cpu] (KT-CONC-002). */
class ImportDispatchers(val io: CoroutineDispatcher, val cpu: CoroutineDispatcher)

/**
 * One import from a file or from Health Connect (CUI-ARCH-001, D7): read, preview, confirm, save once, undo.
 *
 * Every read runs as a vault child of [readings], so a lock or person switch cancels it. The rows to save sit in a
 * private holder, never in [state]; the holder is cleared when saving starts, on Cancel, and when the vault closes.
 * [readings] is the session's own [ReadingsData]: the save can never go to another person. When the vault closes the
 * step becomes [ImportStep.Closed] for good and late results are ignored.
 */
class ImportViewModel(
    origin: ImportOrigin,
    private val readings: ReadingsData,
    private val csv: CsvFileReader,
    private val health: HealthReaderPort,
    private val dispatchers: ImportDispatchers,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : ViewModel() {
    private val _state = MutableStateFlow(ImportUiState(origin))
    val state: StateFlow<ImportUiState> = _state.asStateFlow()

    private val holder = AtomicReference<ImportPayload?>(null)

    @Volatile
    private var job: Job? = null

    /** Wipes the import when the vault closes. Declared after the fields [wipe] touches, before [init]. */
    private val closeHandle: DisposableHandle = readings.onVaultClosed(::wipe)

    init {
        if (origin == ImportOrigin.HEALTH_CONNECT) check()
    }

    /** True while rows or file text are held; for tests that prove the wipe. */
    internal val holdsPayload: Boolean get() = holder.get() != null

    /** The one permission the dialog for [kind] asks for: always a set of exactly one. */
    fun permissionsFor(kind: ReadingKind): Set<String> = setOf(health.permissionFor(kind))

    /** Feeds the picked file in; [uri] is read once and never kept. */
    fun onPicked(uri: Uri?) {
        val (before, after) = dispatch(ImportEvent.Picked(uri != null))
        if (uri != null && before.step == ImportStep.Idle && after.step is ImportStep.Reading) read { readFile(uri) }
    }

    /** The permission dialog for [kind] came back with [granted] permissions. */
    fun onPermission(kind: ReadingKind, granted: Set<String>) {
        dispatch(ImportEvent.PermissionAnswered(kind, health.permissionFor(kind) in granted))
    }

    fun onEvent(event: ImportEvent) {
        val (before, after) = dispatch(event)
        val from = before.step
        val to = after.step
        when {
            event is ImportEvent.Start && from == ImportStep.Idle && to is ImportStep.Reading -> {
                val window = after.health.window
                read { readHealth(event.kind, window) }
            }
            from is ImportStep.Preview -> fromPreview(to)
            from is ImportStep.Done && to is ImportStep.Done -> fromDone(from, to)
            event == ImportEvent.Cancel && to == ImportStep.Idle -> drop()
        }
    }

    private fun fromPreview(to: ImportStep) {
        when (to) {
            is ImportStep.Reading -> reparse(to.choices)
            is ImportStep.Saving -> save()
            ImportStep.Idle -> drop()
            else -> Unit
        }
    }

    private fun fromDone(from: ImportStep.Done, to: ImportStep.Done) {
        if (to.undo == UndoState.RUNNING && from.undo != to.undo) undo(to.batchId)
    }

    /** Cancel: stops a read and drops whatever was held. */
    private fun drop() {
        job?.cancel()
        holder.set(null)
    }

    private fun check() {
        job = viewModelScope.launch {
            val availability = health.availability()
            val granted = if (availability == HealthAvailability.AVAILABLE) health.granted() else emptySet()
            dispatch(ImportResultAction.Checked(availability, granted))
        }
    }

    /** Runs [work] as a vault child, then applies what it gave unless the import was wiped meanwhile. */
    private fun read(work: suspend () -> ReadOutcome) {
        job = viewModelScope.launch {
            when (val outcome = guarded { readings.inVaultCancellable { work() } } ?: ReadOutcome.Failed(ImportFailure.LOCKED)) {
                is ReadOutcome.Ready -> {
                    hold(outcome.payload)
                    dispatch(ImportResultAction.Prepared(outcome.summary))
                }
                is ReadOutcome.Failed -> dispatch(ImportResultAction.ReadFailed(outcome.reason))
            }
        }
    }

    private suspend fun readFile(uri: Uri): ReadOutcome = when (val file = withContext(dispatchers.io) { csv.read(uri) }) {
        is CsvFileResult.Text -> withContext(dispatchers.cpu) { parse(file.text, CsvHints()) }
        CsvFileResult.TooLarge -> ReadOutcome.Failed(ImportFailure.TOO_LARGE)
        CsvFileResult.Unreadable -> ReadOutcome.Failed(ImportFailure.UNREADABLE)
    }

    /** Parses [text]; the text is kept only while the file still needs a choice, for the second parse. */
    private fun parse(text: String, hints: CsvHints): ReadOutcome = when (val parsed = ReadingCsvParser.parse(text, hints)) {
        is CsvParseResult.Parsed -> {
            val prepared = ImportPrep.csv(parsed, zone(), now())
            val kept = text.takeIf { parsed.needs.isNotEmpty() }
            ReadOutcome.Ready(ImportPayload(kept, prepared.drafts, prepared.summary.source), prepared.summary)
        }
        is CsvParseResult.Unrecognised -> ReadOutcome.Failed(
            when (parsed.reason) {
                UnrecognisedReason.EMPTY -> ImportFailure.EMPTY
                UnrecognisedReason.NO_HEADER -> ImportFailure.NOT_RECOGNISED
                UnrecognisedReason.UNIT_CONFLICT -> ImportFailure.UNIT_CONFLICT
            },
        )
        CsvParseResult.TooLarge -> ReadOutcome.Failed(ImportFailure.TOO_LARGE)
    }

    private fun reparse(choices: CsvHints) {
        val text = holder.getAndSet(null)?.text
        read { if (text == null) ReadOutcome.Failed(ImportFailure.UNREADABLE) else withContext(dispatchers.cpu) { parse(text, choices) } }
    }

    private suspend fun readHealth(kind: ReadingKind, window: HealthWindow): ReadOutcome {
        val to = now()
        val last = if (window == HealthWindow.SINCE_LAST) readings.lastMeasuredAt(kind, ReadingSource.HEALTH_CONNECT) else null
        return when (val result = health.read(kind, ImportPrep.healthFrom(window, to, last), to, ImportPrep.HEALTH_LIMIT)) {
            is HealthReadResult.Samples -> withContext(dispatchers.cpu) {
                val prepared = ImportPrep.health(kind, result, zone(), now())
                ReadOutcome.Ready(ImportPayload(null, prepared.drafts, ReadingSource.HEALTH_CONNECT), prepared.summary)
            }
            HealthReadResult.PermissionMissing -> ReadOutcome.Failed(ImportFailure.PERMISSION_MISSING)
            HealthReadResult.Unavailable -> ReadOutcome.Failed(ImportFailure.UNAVAILABLE)
            is HealthReadResult.Failed -> ReadOutcome.Failed(ImportFailure.HEALTH_FAILED)
        }
    }

    /** Saving has begun: the holder is emptied now and the request alone carries the rows until the transaction ends. */
    private fun save() {
        val request = holder.getAndSet(null)?.let { ReadingImport(it.source, it.drafts) }
        job = viewModelScope.launch {
            dispatch(ImportResultAction.SaveDone(request?.let { guarded { readings.saveImport(it) } }))
        }
    }

    private fun undo(batchId: String?) {
        val id = batchId ?: return
        job = viewModelScope.launch { dispatch(ImportResultAction.UndoDone(guarded { readings.deleteBatch(id) })) }
    }

    /** Keeps [payload] unless the vault closed meanwhile: a wipe that ran before or during this leaves nothing behind. */
    private fun hold(payload: ImportPayload) {
        holder.set(payload)
        if (_state.value.step == ImportStep.Closed) holder.compareAndSet(payload, null)
    }

    /** Runs on the vault dispatcher, so it only swaps references: the state first, then the holder, then the work. */
    private fun wipe() {
        _state.update { it.copy(step = ImportStep.Closed, health = it.health.copy(showHow = false)) }
        holder.set(null)
        job?.cancel()
    }

    private fun dispatch(action: ImportAction): Pair<ImportUiState, ImportUiState> {
        while (true) {
            val before = _state.value
            val after = ImportReducer.reduce(before, action)
            if (_state.compareAndSet(before, after)) return before to after
        }
    }

    override fun onCleared() {
        closeHandle.dispose()
        holder.set(null)
    }
}
