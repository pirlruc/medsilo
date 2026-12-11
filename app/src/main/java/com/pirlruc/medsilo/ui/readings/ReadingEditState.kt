package com.pirlruc.medsilo.ui.readings

import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ReadingSaveResult
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingInstant
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.ReadingTime
import com.pirlruc.medsilo.domain.reading.ReadingValidator
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * The manual entry form. [epochDay] and [minute] are the local date and minute of day the person picked. [original]
 * is the stored instant of an edited reading, kept while the date and time are unchanged so its offset survives.
 * [showIssues] turns on after the first Save, so an empty form is not shown as wrong.
 */
data class ReadingForm(
    val kind: ReadingKind,
    val id: String?,
    val epochDay: Long,
    val minute: Int,
    val value: String,
    val value2: String,
    val unit: String,
    val context: GlucoseContext?,
    val original: ReadingInstant? = null,
    val showIssues: Boolean = false,
)

/** A fixed message after a save did not go through. */
enum class EditMessage { NOT_FOUND, LOCKED, FAILED }

/** The time a form is checked against: now, and the device zone that resolves the picked local time. */
data class EditClock(val now: Instant, val zone: ZoneId)

/** The manual entry screen (CUI-ARCH-001). [Closed] is terminal: the draft is dropped when the vault closes. */
sealed interface ReadingEditUiState {
    data object Loading : ReadingEditUiState

    /** The reading is gone, imported (not editable), or could not be read. */
    data object Missing : ReadingEditUiState

    /** [issues] are what the repository would refuse; shown once [ReadingForm.showIssues] is on. */
    data class Editing(val form: ReadingForm, val issues: Set<ReadingIssue>, val message: EditMessage? = null) : ReadingEditUiState

    data class Saving(val form: ReadingForm) : ReadingEditUiState

    data object Saved : ReadingEditUiState

    data object Closed : ReadingEditUiState
}

/** Anything the edit reducer handles. */
sealed interface ReadingEditAction

/** What the person did on the form. */
sealed interface ReadingEditEvent : ReadingEditAction {
    data class SetValue(val text: String) : ReadingEditEvent

    data class SetValue2(val text: String) : ReadingEditEvent

    data class SetUnit(val unit: String) : ReadingEditEvent

    data class SetContext(val context: GlucoseContext) : ReadingEditEvent

    data class SetDate(val epochDay: Long) : ReadingEditEvent

    data class SetTime(val minute: Int) : ReadingEditEvent

    data object Save : ReadingEditEvent

    data object DismissMessage : ReadingEditEvent
}

/** What came back from the database. */
sealed interface ReadingEditResult : ReadingEditAction {
    /** The form to start from; null when the reading cannot be edited. */
    data class Loaded(val form: ReadingForm?) : ReadingEditResult

    /** [result] null: the save threw. */
    data class SaveDone(val result: ReadingSaveResult?) : ReadingEditResult
}

/** The one reducer of the manual entry screen. Pure. */
object ReadingEditReducer {
    fun reduce(state: ReadingEditUiState, action: ReadingEditAction, clock: EditClock): ReadingEditUiState = when (state) {
        ReadingEditUiState.Loading -> if (action is ReadingEditResult.Loaded) loaded(action.form, clock) else state
        is ReadingEditUiState.Editing -> if (action is ReadingEditEvent) edit(state, action, clock) else state
        is ReadingEditUiState.Saving -> if (action is ReadingEditResult.SaveDone) saved(state.form, action.result, clock) else state
        else -> state
    }

    private fun loaded(form: ReadingForm?, clock: EditClock): ReadingEditUiState =
        form?.let { ReadingEditUiState.Editing(it, ReadingForms.issues(it, clock)) } ?: ReadingEditUiState.Missing

    private fun edit(state: ReadingEditUiState.Editing, event: ReadingEditEvent, clock: EditClock): ReadingEditUiState {
        val form = state.form
        val next = when (event) {
            is ReadingEditEvent.SetValue -> form.copy(value = event.text)
            is ReadingEditEvent.SetValue2 -> form.copy(value2 = event.text)
            is ReadingEditEvent.SetUnit -> form.copy(unit = event.unit)
            is ReadingEditEvent.SetContext -> form.copy(context = event.context.takeIf { form.kind == ReadingKind.GLUCOSE })
            is ReadingEditEvent.SetDate -> form.copy(epochDay = event.epochDay, original = null)
            is ReadingEditEvent.SetTime -> form.copy(minute = event.minute.coerceIn(0, MINUTES_PER_DAY - 1), original = null)
            ReadingEditEvent.DismissMessage -> return state.copy(message = null)
            ReadingEditEvent.Save -> return save(form, clock)
        }
        return ReadingEditUiState.Editing(next, ReadingForms.issues(next, clock), state.message)
    }

    private fun save(form: ReadingForm, clock: EditClock): ReadingEditUiState {
        val issues = ReadingForms.issues(form, clock)
        return if (issues.isEmpty()) ReadingEditUiState.Saving(form) else ReadingEditUiState.Editing(form.copy(showIssues = true), issues)
    }

    private fun saved(form: ReadingForm, result: ReadingSaveResult?, clock: EditClock): ReadingEditUiState {
        val shown = form.copy(showIssues = true)
        return when (result) {
            is ReadingSaveResult.Saved -> ReadingEditUiState.Saved
            is ReadingSaveResult.Invalid -> ReadingEditUiState.Editing(shown, ReadingForms.issues(form, clock) + result.issues)
            ReadingSaveResult.NotFound -> ReadingEditUiState.Editing(shown, ReadingForms.issues(form, clock), EditMessage.NOT_FOUND)
            ReadingSaveResult.Locked -> ReadingEditUiState.Editing(shown, ReadingForms.issues(form, clock), EditMessage.LOCKED)
            null -> ReadingEditUiState.Editing(shown, ReadingForms.issues(form, clock), EditMessage.FAILED)
        }
    }

    const val MINUTES_PER_DAY: Int = 24 * 60
}

/** Builds forms and drafts. Pure. */
object ReadingForms {
    private const val SECONDS_PER_MINUTE = 60

    /** The unit a kind is entered in when the person does not choose one. */
    fun defaultUnit(kind: ReadingKind, setting: GlucoseSetting): String = when (kind) {
        ReadingKind.GLUCOSE -> setting.displayUnit.symbol
        ReadingKind.BLOOD_PRESSURE -> "mmHg"
        ReadingKind.WEIGHT -> "kg"
    }

    /** A new reading of [kind] taken now, in the glucose display unit. */
    fun blank(kind: ReadingKind, clock: EditClock, setting: GlucoseSetting): ReadingForm {
        val local = LocalDateTime.ofInstant(clock.now, clock.zone)
        return ReadingForm(
            kind = kind,
            id = null,
            epochDay = local.toLocalDate().toEpochDay(),
            minute = local.hour * 60 + local.minute,
            value = "",
            value2 = "",
            unit = defaultUnit(kind, setting),
            context = GlucoseContext.UNSPECIFIED.takeIf { kind == ReadingKind.GLUCOSE },
        )
    }

    /** The form for a stored manual [reading] of [kind], or null when it is imported or of another kind. */
    fun of(reading: Reading, kind: ReadingKind): ReadingForm? {
        if (reading.source != ReadingSource.MANUAL || reading.kind != kind) return null
        val local = LocalDateTime.ofInstant(reading.measuredAt, ZoneOffset.ofTotalSeconds(reading.zoneOffsetSec))
        return ReadingForm(
            kind = kind,
            id = reading.id,
            epochDay = local.toLocalDate().toEpochDay(),
            minute = local.hour * 60 + local.minute,
            value = plain(reading.value),
            value2 = reading.value2?.let(::plain).orEmpty(),
            unit = reading.unit,
            context = reading.context,
            original = ReadingInstant(reading.measuredAt, reading.zoneOffsetSec),
        )
    }

    /** The draft [form] stands for, with the picked local time resolved in the device zone. */
    fun draft(form: ReadingForm, zone: ZoneId): ReadingDraft {
        val local = LocalDateTime.of(
            LocalDate.ofEpochDay(form.epochDay),
            LocalTime.ofSecondOfDay(form.minute.toLong() * SECONDS_PER_MINUTE),
        )
        val at = form.original ?: ReadingTime.resolve(local, zone)
        return ReadingDraft(
            kind = form.kind,
            measuredAt = at.measuredAt,
            zoneOffsetSec = at.zoneOffsetSec,
            value = form.value,
            value2 = form.value2.takeIf { form.kind == ReadingKind.BLOOD_PRESSURE },
            unit = form.unit,
            context = form.context.takeIf { form.kind == ReadingKind.GLUCOSE },
            sourceKey = null,
        )
    }

    /** What the repository would refuse in [form] at [clock]. */
    fun issues(form: ReadingForm, clock: EditClock): Set<ReadingIssue> =
        ReadingValidator.check(ReadingValidator.clean(draft(form, clock.zone)), clock.now)

    private fun plain(value: BigDecimal): String = value.stripTrailingZeros().let { it.setScale(maxOf(it.scale(), 0)) }.toPlainString()
}
