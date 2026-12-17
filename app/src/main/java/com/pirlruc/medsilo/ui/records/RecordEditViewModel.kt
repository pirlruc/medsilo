package com.pirlruc.medsilo.ui.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pirlruc.medsilo.data.SaveResult
import com.pirlruc.medsilo.data.VisitSaveResult
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.domain.record.RecordType
import com.pirlruc.medsilo.domain.record.RecordValidator
import java.time.LocalDate
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Free-text inputs of the edit form. */
enum class FormField { TITLE, PROVIDER, NOTES, SPECIALTY, CLINICIAN, EXAM_KIND, DOSE, LOT, TAG_INPUT }

/**
 * What the edit form holds. Type-specific values stay when the type changes, so switching back
 * does not lose them, but only the current type's fields reach the draft.
 */
data class RecordForm(
    val type: RecordType = RecordType.CONSULTATION,
    val title: String = "",
    val dateEpochDay: Long = 0,
    val endEpochDay: Long? = null,
    val text: Map<FormField, String> = emptyMap(),
    val tags: List<String> = emptyList(),
) {
    operator fun get(field: FormField): String = text[field].orEmpty()

    /** The draft to save. A tag still being typed counts, so it is not lost on Save. */
    fun toDraft(): RecordDraft = RecordDraft(
        title = title,
        dateEpochDay = dateEpochDay,
        provider = this[FormField.PROVIDER],
        notes = this[FormField.NOTES],
        details = details(),
        tags = RecordFormReducer.withTags(tags, this[FormField.TAG_INPUT]),
    )

    private fun details(): RecordDetails = when (type) {
        RecordType.CONSULTATION -> RecordDetails.Consultation(this[FormField.SPECIALTY], this[FormField.CLINICIAN])
        RecordType.EXAM -> RecordDetails.Exam(this[FormField.EXAM_KIND])
        RecordType.VACCINE -> RecordDetails.Vaccine(this[FormField.DOSE], this[FormField.LOT])
        RecordType.SICK_LEAVE -> RecordDetails.SickLeave(endEpochDay)
        RecordType.LAB_PANEL -> RecordDetails.LabPanel
        RecordType.OTHER -> RecordDetails.Other
    }

    /** Issues the repository would report for this form. */
    fun issues(): Set<RecordIssue> = RecordValidator.check(RecordValidator.clean(toDraft()))

    companion object {
        /** A form showing [record] as stored. */
        fun of(record: MedicalRecord): RecordForm {
            val details = record.details
            val text = detailText(details) + listOfNotNull(
                record.provider?.let { FormField.PROVIDER to it },
                record.notes?.let { FormField.NOTES to it },
            )
            val end = (details as? RecordDetails.SickLeave)?.endEpochDay
            return RecordForm(record.type, record.title, record.dateEpochDay, end, text, record.tags)
        }

        /** A form showing [draft], for a new record that starts prefilled. */
        fun of(draft: RecordDraft): RecordForm = of(
            MedicalRecord("", draft.title, draft.dateEpochDay, draft.provider, draft.notes, draft.details, 0L, 0L, draft.tags, emptyList()),
        )

        private fun detailText(details: RecordDetails): Map<FormField, String> = when (details) {
            RecordDetails.Other, RecordDetails.LabPanel, is RecordDetails.SickLeave -> emptyList()
            is RecordDetails.Consultation -> listOf(FormField.SPECIALTY to details.specialty, FormField.CLINICIAN to details.clinician)
            is RecordDetails.Exam -> listOf(FormField.EXAM_KIND to details.examKind)
            is RecordDetails.Vaccine -> listOf(FormField.DOSE to details.doseLabel, FormField.LOT to details.lotNumber)
        }.mapNotNull { (field, value) -> value?.let { field to it } }.toMap()
    }
}

sealed interface RecordEditEvent {
    data class SetType(val type: RecordType) : RecordEditEvent

    data class SetText(val field: FormField, val value: String) : RecordEditEvent

    data class SetDate(val epochDay: Long) : RecordEditEvent

    data class SetEnd(val epochDay: Long?) : RecordEditEvent

    /** Add the typed tag(s); commas separate several. */
    data object AddTag : RecordEditEvent

    data class AddSuggested(val tag: String) : RecordEditEvent

    data class RemoveTag(val tag: String) : RecordEditEvent

    data object Save : RecordEditEvent

    data object DismissError : RecordEditEvent

    /** The person read that the visit record was saved without its link; the screen leaves. */
    data object AcknowledgeUnlinked : RecordEditEvent
}

/** Form changes. Pure; property-tested. */
object RecordFormReducer {
    fun reduce(form: RecordForm, event: RecordEditEvent): RecordForm = when (event) {
        is RecordEditEvent.SetType -> form.copy(type = event.type)
        is RecordEditEvent.SetText -> setText(form, event.field, event.value)
        is RecordEditEvent.SetDate -> form.copy(dateEpochDay = event.epochDay)
        is RecordEditEvent.SetEnd -> form.copy(endEpochDay = event.epochDay)
        RecordEditEvent.AddTag -> form.copy(tags = withTags(form.tags, form[FormField.TAG_INPUT]), text = form.text - FormField.TAG_INPUT)
        is RecordEditEvent.AddSuggested -> form.copy(tags = withTags(form.tags, event.tag))
        is RecordEditEvent.RemoveTag -> form.copy(tags = form.tags.filterNot { same(it, event.tag) })
        RecordEditEvent.Save, RecordEditEvent.DismissError, RecordEditEvent.AcknowledgeUnlinked -> form
    }

    /** [tags] plus the comma-separated names in [typed], trimmed, without blanks or duplicates by tag key. */
    fun withTags(tags: List<String>, typed: String): List<String> =
        (tags + typed.split(',').map(String::trim).filter(String::isNotEmpty)).distinctBy(RecordValidator::tagKey)

    fun same(a: String, b: String): Boolean = RecordValidator.tagKey(a) == RecordValidator.tagKey(b)

    private fun setText(form: RecordForm, field: FormField, value: String): RecordForm =
        if (field == FormField.TITLE) form.copy(title = value) else form.copy(text = form.text + (field to value))
}

data class RecordEditUiState(
    val form: RecordForm,
    val loading: Boolean = false,
    /** Issues are shown only after the first Save, then kept live as the form changes. */
    val showIssues: Boolean = false,
    val saving: Boolean = false,
    val savedId: String? = null,
    /** The record being edited no longer exists. */
    val missing: Boolean = false,
    /** Loading or saving failed, for example because the records locked meanwhile. */
    val failed: Boolean = false,
    val knownTags: List<String> = emptyList(),
    /** The vault closed (lock, eviction, person switch): the draft was dropped and the form takes no more input. Terminal. */
    val closed: Boolean = false,
    /** A visit record was saved, but its appointment could not be linked; the screen says so before it leaves. */
    val unlinkedId: String? = null,
) {
    val issues: Set<RecordIssue> get() = if (showIssues) form.issues() else emptySet()

    /**
     * Save does nothing now: the form is closed, busy, or already saved. Once saved the screen is leaving, and a second
     * tap must not create a second record.
     */
    val saveBlocked: Boolean get() = closed || saving || loading || savedId != null || unlinkedId != null

    /** Existing tags not on this record that contain what is being typed. */
    val suggestions: List<String>
        get() {
            val typed = form[FormField.TAG_INPUT].trim()
            return knownTags
                .filter { known -> form.tags.none { RecordFormReducer.same(it, known) } }
                .filter { typed.isEmpty() || it.contains(typed, ignoreCase = true) }
                .take(MAX_SUGGESTIONS)
        }

    private companion object {
        const val MAX_SUGGESTIONS = 8
    }
}

/**
 * "Record this visit" (owner decision 10): a new record starts from [draft], the appointment's consultation draft (null
 * when the appointment is gone), and is saved with its link to [appointmentId].
 */
class VisitPrefill(val appointmentId: String, val draft: suspend () -> RecordDraft?)

/** Create ([recordId] null) or edit a record (CUI-ARCH-001). A new record from [visit] starts prefilled and is linked on save. */
class RecordEditViewModel(
    private val recordId: String?,
    private val data: RecordsData,
    private val visit: VisitPrefill? = null,
    today: () -> Long = { LocalDate.now().toEpochDay() },
) : ViewModel() {
    private val _state = MutableStateFlow(
        RecordEditUiState(RecordForm(dateEpochDay = today()), loading = recordId != null || visit != null),
    )
    val state: StateFlow<RecordEditUiState> = _state.asStateFlow()

    /** Drops the unsaved draft when the vault closes. Declared before [init] so an already-closed vault wipes at once. */
    private val closeHandle: DisposableHandle = data.onVaultClosed(::wipe)

    /** Runs on the vault dispatcher: replaces the draft with an empty, terminal state. */
    private fun wipe() {
        _state.value = RecordEditUiState(RecordForm(), closed = true)
    }

    /** Applies [change] unless the draft was wiped: a wiped form never comes back and late results are ignored. */
    private fun settle(change: (RecordEditUiState) -> RecordEditUiState) {
        _state.update { if (it.closed) it else change(it) }
    }

    init {
        recordId?.let(::load)
        if (recordId == null) visit?.let(::prefill)
        viewModelScope.launch {
            data.observeTags()
                .catch { emit(emptyList()) }
                .collect { tags -> settle { it.copy(knownTags = tags) } }
        }
    }

    fun onEvent(event: RecordEditEvent) {
        when (event) {
            RecordEditEvent.Save -> save()
            RecordEditEvent.DismissError -> settle { it.copy(failed = false) }
            RecordEditEvent.AcknowledgeUnlinked -> settle { it.copy(savedId = it.unlinkedId) }
            else -> settle { it.copy(form = RecordFormReducer.reduce(it.form, event)) }
        }
    }

    private fun load(id: String) {
        viewModelScope.launch {
            val loaded = data.observeRecord(id)
                .map<MedicalRecord?, Load<MedicalRecord?>> { Load.Ready(it) }
                .catch { emit(Load.Failed) }
                .first()
            settle {
                when (loaded) {
                    is Load.Ready -> loaded.value?.let { record -> it.copy(form = RecordForm.of(record), loading = false) }
                        ?: it.copy(loading = false, missing = true)
                    else -> it.copy(loading = false, failed = true)
                }
            }
        }
    }

    private fun prefill(visit: VisitPrefill) {
        viewModelScope.launch {
            val draft = guarded { visit.draft() }
            settle { state -> state.copy(form = draft?.let(RecordForm::of) ?: state.form, loading = false) }
        }
    }

    private fun save() {
        val current = _state.value
        if (current.saveBlocked) return
        if (current.form.issues().isNotEmpty()) {
            settle { it.copy(showIssues = true) }
            return
        }
        settle { it.copy(saving = true, showIssues = true) }
        val link = visit?.takeIf { recordId == null }
        if (link != null) {
            saveVisit(current.form.toDraft(), link.appointmentId)
            return
        }
        viewModelScope.launch {
            val result = guarded { data.save(recordId, current.form.toDraft()) }
            settle {
                when (result) {
                    is SaveResult.Saved -> it.copy(saving = false, savedId = result.id)
                    is SaveResult.Invalid -> it.copy(saving = false)
                    SaveResult.NotFound -> it.copy(saving = false, missing = true)
                    null -> it.copy(saving = false, failed = true)
                }
            }
        }
    }

    private fun saveVisit(draft: RecordDraft, appointmentId: String) {
        viewModelScope.launch {
            val result = guarded { data.saveFromAppointment(draft, appointmentId) }
            settle {
                when (result) {
                    is VisitSaveResult.Saved -> it.copy(saving = false, savedId = result.id)
                    is VisitSaveResult.SavedWithoutLink -> it.copy(saving = false, unlinkedId = result.id)
                    is VisitSaveResult.Invalid -> it.copy(saving = false)
                    null -> it.copy(saving = false, failed = true)
                }
            }
        }
    }

    override fun onCleared() {
        closeHandle.dispose()
    }
}
