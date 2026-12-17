package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.AsNeededEntry
import com.pirlruc.medsilo.data.DoseLogResult
import com.pirlruc.medsilo.data.SlotEntry
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.guarded
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Today's planned doses (CUI-ARCH-001). [Closed] is terminal. */
sealed interface TodayUiState {
    /** [day] is the local epoch day shown. [pending] are slots whose write is in flight; their buttons are off. */
    data class Open(
        val day: Long,
        val slots: Load<List<SlotEntry>> = Load.Loading,
        val pending: Set<DoseSlot> = emptySet(),
        val message: MedicationMessage? = null,
        val asNeeded: Load<List<AsNeededEntry>> = Load.Loading,
    ) : TodayUiState

    data object Closed : TodayUiState
}

/** What the person did on Today. */
sealed interface TodayEvent {
    /** Records [outcome] for [slot]. Logging the same slot again replaces the earlier outcome. */
    data class Log(val slot: DoseSlot, val outcome: DoseOutcome) : TodayEvent

    data object Retry : TodayEvent

    data object DismissMessage : TodayEvent
}

/**
 * The open person's doses planned for today, each with what was recorded: Taken, Skipped, or nothing yet ("Not
 * logged"), and below them each active as-needed medicine with the times logged today. Writes go to [data], the session's own
 * [MedicationData], through the last-writer-wins `logDose`.
 */
class TodayViewModel(
    private val data: MedicationData,
    now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : MedicationScreenModel<TodayUiState>(
    TodayUiState.Open(ScheduleExpander.localDay(now().toEpochMilli(), zone())),
    TodayUiState.Closed,
    data,
) {
    @Volatile
    private var reader: Job? = null

    @Volatile
    private var asNeededReader: Job? = null

    init {
        read()
    }

    fun onEvent(event: TodayEvent) {
        when (event) {
            is TodayEvent.Log -> log(event.slot, event.outcome)
            TodayEvent.Retry -> {
                open { it.copy(slots = Load.Loading, asNeeded = Load.Loading) }
                read()
            }
            TodayEvent.DismissMessage -> open { it.copy(message = null) }
        }
    }

    private fun log(slot: DoseSlot, outcome: DoseOutcome) {
        val (before, after) = open { if (slot in it.pending) it else it.copy(pending = it.pending + slot, message = null) }
        if (before === after) return
        val zoneNow = zone()
        track {
            val result = guarded { data.logDose(slot, outcome, zoneNow) }
            open { it.copy(pending = it.pending - slot, message = failure(result)) }
        }
    }

    private fun failure(result: DoseLogResult?): MedicationMessage? = when (result) {
        is DoseLogResult.Logged -> null
        DoseLogResult.NotFound -> MedicationMessage.LOG_NOT_FOUND
        DoseLogResult.Locked -> MedicationMessage.LOG_LOCKED
        null -> MedicationMessage.LOG_FAILED
    }

    private fun read() {
        reader?.cancel()
        asNeededReader?.cancel()
        val day = (state.value as? TodayUiState.Open)?.day ?: return
        val zoneNow = zone()
        reader = track {
            data.observeSlots(day, zoneNow)
                .map<List<SlotEntry>, Load<List<SlotEntry>>> { Load.Ready(it) }
                .catch { emit(Load.Failed) }
                .collect { loaded -> open { it.copy(slots = loaded) } }
        }
        asNeededReader = track {
            data.observeAsNeededDay(day)
                .map<List<AsNeededEntry>, Load<List<AsNeededEntry>>> { Load.Ready(it) }
                .catch { emit(Load.Failed) }
                .collect { loaded -> open { it.copy(asNeeded = loaded) } }
        }
    }

    private fun open(transform: (TodayUiState.Open) -> TodayUiState.Open) = update { state ->
        if (state is TodayUiState.Open) transform(state) else state
    }
}
