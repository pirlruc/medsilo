package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.MedicationSaveResult
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.MedicationValidator
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.domain.medication.StockEvent
import com.pirlruc.medsilo.domain.medication.StockEventKind
import com.pirlruc.medsilo.domain.medication.StockProjection
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.guarded
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine

/** One stock event with the local day it was entered on. */
data class StockEntry(val event: StockEvent, val day: Long)

/**
 * What the stock screen shows for one medicine: the latest count ([lastCount], [lastCountDay]), every entry newest
 * first, and the refill estimate. [medication] null when it is gone.
 */
data class StockView(
    val medication: Medication?,
    val entries: List<StockEntry>,
    val lastCount: BigDecimal?,
    val lastCountDay: Long?,
    val estimate: RefillEstimate?,
)

/** The stock entry form. [amount] is typed text; [showIssues] turns on after the first Add. */
data class StockForm(val kind: StockEventKind = StockEventKind.BASELINE, val amount: String = "", val showIssues: Boolean = false)

/** The stock screen (CUI-ARCH-001). [Closed] is terminal. */
sealed interface StockUiState {
    data class Open(
        val view: Load<StockView> = Load.Loading,
        val form: StockForm = StockForm(),
        val issues: Set<MedicationIssue> = emptySet(),
        val message: MedicationMessage? = null,
        val busy: Boolean = false,
    ) : StockUiState

    data object Closed : StockUiState
}

/** What the person did on the stock screen. */
sealed interface StockScreenEvent {
    data class SetKind(val kind: StockEventKind) : StockScreenEvent

    data class SetAmount(val text: String) : StockScreenEvent

    data object Add : StockScreenEvent

    data object Retry : StockScreenEvent

    data object DismissMessage : StockScreenEvent
}

/** Builds stock entries and views. Pure. */
object StockForms {
    /** The event [form] stands for at [atMs]. An amount that is not a number becomes zero units, which no refill accepts. */
    fun event(form: StockForm, id: String, medicationId: String, atMs: Long): StockEvent {
        val units = ScheduleForms.decimal(form.amount)
        return StockEvent(id, medicationId, form.kind, units ?: BigDecimal.ZERO, atMs)
    }

    /** What the repository would refuse in [form]. An empty or non-numeric amount is always refused. */
    fun issues(form: StockForm, medicationId: String): Set<MedicationIssue> {
        val parsed = ScheduleForms.decimal(form.amount) ?: return setOf(MedicationIssue.UNITS_INVALID)
        val probe = StockEvent(PROBE_ID, medicationId, form.kind, parsed, 0)
        return MedicationValidator.check(probe) - MedicationIssue.MEDICATION_ID_INVALID
    }

    /** The view of [medication]'s [events] and [estimate], with days in [zone]. */
    fun view(medication: Medication?, events: List<StockEvent>, estimate: RefillEstimate?, zone: ZoneId): StockView {
        val baseline = StockProjection.baseline(events)
        val entries = events.sortedWith(compareByDescending<StockEvent> { it.atMs }.thenByDescending { it.id })
            .map { StockEntry(it, ScheduleExpander.localDay(it.atMs, zone)) }
        return StockView(medication, entries, baseline?.units, baseline?.let { ScheduleExpander.localDay(it.atMs, zone) }, estimate)
    }

    private const val PROBE_ID = "00000000-0000-4000-8000-000000000000"
}

/**
 * Stock and refill of [medicationId] (CUI-ARCH-001): add a count, a refill or an adjustment, and see the estimate
 * from `observeRefill`. As-needed medicines get no estimate. Writes go to [data], the session's own [MedicationData].
 */
class StockViewModel(
    private val medicationId: String,
    private val data: MedicationData,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : MedicationScreenModel<StockUiState>(StockUiState.Open(), StockUiState.Closed, data) {
    @Volatile
    private var reader: Job? = null

    init {
        open { it.copy(issues = StockForms.issues(it.form, medicationId)) }
        read()
    }

    fun onEvent(event: StockScreenEvent) {
        when (event) {
            is StockScreenEvent.SetKind -> form { it.copy(kind = event.kind) }
            is StockScreenEvent.SetAmount -> form { it.copy(amount = event.text) }
            StockScreenEvent.Add -> add()
            StockScreenEvent.Retry -> {
                open { it.copy(view = Load.Loading) }
                read()
            }
            StockScreenEvent.DismissMessage -> open { it.copy(message = null) }
        }
    }

    private fun form(change: (StockForm) -> StockForm) {
        open { if (it.busy) it else change(it.form).let { next -> it.copy(form = next, issues = StockForms.issues(next, medicationId)) } }
    }

    private fun add() {
        val (before, after) = open {
            if (it.busy) it else it.copy(form = it.form.copy(showIssues = true), busy = it.issues.isEmpty(), message = null)
        }
        if (before !is StockUiState.Open || after !is StockUiState.Open || before.busy || !after.busy) return
        val stockEvent = StockForms.event(after.form, newId(), medicationId, now().toEpochMilli())
        track {
            val result = guarded { data.saveStockEvent(stockEvent) }
            open { saved(it, result) }
        }
    }

    private fun saved(state: StockUiState.Open, result: MedicationSaveResult?): StockUiState.Open = when (result) {
        MedicationSaveResult.Saved -> {
            val form = StockForm(kind = state.form.kind)
            state.copy(form = form, issues = StockForms.issues(form, medicationId), message = MedicationMessage.STOCK_SAVED, busy = false)
        }
        is MedicationSaveResult.Invalid -> state.copy(issues = state.issues + result.issues, busy = false)
        else -> state.copy(message = result.failure(), busy = false)
    }

    private fun read() {
        reader?.cancel()
        val zoneNow = zone()
        val views: Flow<Load<StockView>> = combine(
            data.observeMedications(),
            data.observeStock(medicationId),
            data.observeRefill(medicationId, zoneNow),
        ) { meds, events, estimate ->
            Load.Ready(StockForms.view(meds.firstOrNull { it.id == medicationId }, events, estimate, zoneNow))
        }
        reader = track { views.catch { emit(Load.Failed) }.collect { loaded -> open { it.copy(view = loaded) } } }
    }

    private fun open(transform: (StockUiState.Open) -> StockUiState.Open) = update { state ->
        if (state is StockUiState.Open) transform(state) else state
    }
}
