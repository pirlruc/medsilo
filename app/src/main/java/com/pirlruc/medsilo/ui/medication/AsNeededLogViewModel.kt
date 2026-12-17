package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.AsNeededResult
import com.pirlruc.medsilo.domain.medication.AsNeededDose
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.MedicationValidator
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.ui.records.guarded
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The two days a dose can be logged on. Never a later one, never an earlier one. */
enum class DayChoice { TODAY, YESTERDAY }

/** The log form. [amount] is typed text and may stay empty; [minute] is the minute of the chosen local day. */
data class AsNeededForm(
    val day: DayChoice = DayChoice.TODAY,
    val minute: Int = 0,
    val amount: String = "",
    val showIssues: Boolean = false,
)

/** The as-needed log screen (CUI-ARCH-001). [Saved] hands control back; [Closed] is terminal. */
sealed interface AsNeededLogUiState {
    data object Loading : AsNeededLogUiState

    /** The medicine is gone, archived, or not an as-needed one. */
    data object Missing : AsNeededLogUiState

    data class Open(
        val medication: Medication,
        val form: AsNeededForm,
        val issues: Set<MedicationIssue>,
        val message: MedicationMessage? = null,
        val busy: Boolean = false,
    ) : AsNeededLogUiState

    data object Saved : AsNeededLogUiState

    data object Closed : AsNeededLogUiState
}

/** What the person did on the log screen. */
sealed interface AsNeededLogEvent {
    data class SetDay(val day: DayChoice) : AsNeededLogEvent

    data class SetMinute(val minute: Int) : AsNeededLogEvent

    data class SetAmount(val text: String) : AsNeededLogEvent

    data object Save : AsNeededLogEvent

    data object DismissMessage : AsNeededLogEvent
}

/** Turns the form into an instant and checks it. Pure. */
object AsNeededForms {
    /** The form for a log opened at [nowMs] in [zone]: today, the current minute, no amount. */
    fun blank(nowMs: Long, zone: ZoneId): AsNeededForm {
        val time = Instant.ofEpochMilli(nowMs).atZone(zone)
        return AsNeededForm(minute = time.hour * MINUTES_PER_HOUR + time.minute)
    }

    /** The instant the form stands for, with the chosen day counted from [today] in [zone]. */
    fun takenAtMs(form: AsNeededForm, today: Long, zone: ZoneId): Long {
        val day = if (form.day == DayChoice.TODAY) today else today - 1
        return ScheduleExpander.resolve(DoseSlot("", day, form.minute), zone)
    }

    /** The amount, or null when the field is empty or not a number. */
    fun amount(form: AsNeededForm): BigDecimal? = ScheduleForms.decimal(form.amount)

    /** What the repository would refuse in [form] at [nowMs]. An amount that is typed but not a number is refused. */
    fun issues(form: AsNeededForm, medicationId: String, nowMs: Long, zone: ZoneId): Set<MedicationIssue> {
        val today = ScheduleExpander.localDay(nowMs, zone)
        val parsed = amount(form)
        val probe = AsNeededDose(PROBE_ID, medicationId, takenAtMs(form, today, zone), zone.id, parsed, nowMs)
        val found = MedicationValidator.check(probe, nowMs)
        return if (form.amount.isNotBlank() && parsed == null) found + MedicationIssue.UNITS_INVALID else found
    }

    private const val MINUTES_PER_HOUR = 60
    private const val PROBE_ID = "00000000-0000-4000-8000-000000000000"
}

/**
 * Log a dose of the as-needed medicine [medicationId] (CUI-ARCH-001): today or yesterday, a time, and an optional amount
 * that is never prefilled. Nothing is deducted from the stock. Writes go to [data], the session's own [MedicationData];
 * one write at a time, so a second tap on Save while one is in flight inserts nothing. When the vault closes the state
 * becomes Closed for good.
 */
class AsNeededLogViewModel(
    private val medicationId: String,
    private val data: MedicationData,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : MedicationScreenModel<AsNeededLogUiState>(AsNeededLogUiState.Loading, AsNeededLogUiState.Closed, data) {
    init {
        track {
            val medication = load()
            update { if (it == AsNeededLogUiState.Loading) opened(medication) else it }
        }
    }

    private suspend fun load(): Medication? = data.observeMedications()
        .map<List<Medication>, Medication?> { list -> list.firstOrNull { it.id == medicationId && it.asNeeded && !it.archived } }
        .catch { emit(null) }
        .first()

    private fun opened(medication: Medication?): AsNeededLogUiState {
        medication ?: return AsNeededLogUiState.Missing
        val form = AsNeededForms.blank(now().toEpochMilli(), zone())
        return AsNeededLogUiState.Open(medication, form, issues(form))
    }

    fun onEvent(event: AsNeededLogEvent) {
        when (event) {
            is AsNeededLogEvent.SetDay -> form { it.copy(day = event.day) }
            is AsNeededLogEvent.SetMinute -> form { it.copy(minute = event.minute) }
            is AsNeededLogEvent.SetAmount -> form { it.copy(amount = event.text) }
            AsNeededLogEvent.Save -> save()
            AsNeededLogEvent.DismissMessage -> open { it.copy(message = null) }
        }
    }

    private fun issues(form: AsNeededForm) = AsNeededForms.issues(form, medicationId, now().toEpochMilli(), zone())

    private fun form(change: (AsNeededForm) -> AsNeededForm) {
        open { if (it.busy) it else change(it.form).let { next -> it.copy(form = next, issues = issues(next)) } }
    }

    private fun save() {
        val (before, after) = open {
            if (it.busy) {
                it
            } else {
                val found = issues(it.form)
                it.copy(form = it.form.copy(showIssues = true), issues = found, busy = found.isEmpty(), message = null)
            }
        }
        if (before !is AsNeededLogUiState.Open || after !is AsNeededLogUiState.Open || before.busy || !after.busy) return
        val zoneNow = zone()
        val takenAt = AsNeededForms.takenAtMs(after.form, ScheduleExpander.localDay(now().toEpochMilli(), zoneNow), zoneNow)
        val units = AsNeededForms.amount(after.form)
        track {
            val result = guarded { data.logAsNeeded(medicationId, takenAt, units, zoneNow) }
            update { if (it is AsNeededLogUiState.Open) done(it, result) else it }
        }
    }

    private fun done(state: AsNeededLogUiState.Open, result: AsNeededResult?): AsNeededLogUiState = when (result) {
        is AsNeededResult.Logged -> AsNeededLogUiState.Saved
        is AsNeededResult.Invalid -> state.copy(issues = state.issues + result.issues, busy = false)
        AsNeededResult.NotFound -> state.copy(message = MedicationMessage.NOT_FOUND, busy = false)
        AsNeededResult.Locked -> state.copy(message = MedicationMessage.LOCKED, busy = false)
        null -> state.copy(message = MedicationMessage.FAILED, busy = false)
    }

    private fun open(transform: (AsNeededLogUiState.Open) -> AsNeededLogUiState.Open) = update { state ->
        if (state is AsNeededLogUiState.Open) transform(state) else state
    }
}
