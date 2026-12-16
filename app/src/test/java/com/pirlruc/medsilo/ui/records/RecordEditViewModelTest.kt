package com.pirlruc.medsilo.ui.records

import com.pirlruc.medsilo.data.SaveResult
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.domain.record.RecordType
import com.pirlruc.medsilo.domain.record.RecordValidator
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordEditViewModelTest {
    private val data = FakeRecordsData()
    private val day = RecordSamples.DAY

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun model(id: String? = null) = RecordEditViewModel(id, data) { day }

    private fun RecordEditViewModel.type(field: FormField, value: String) = onEvent(RecordEditEvent.SetText(field, value))

    @Test
    fun newRecordStartsTodayAndShowsIssuesOnlyAfterSave() {
        val model = model()
        assertEquals(day, model.state.value.form.dateEpochDay)
        assertFalse(model.state.value.loading)
        assertEquals(emptySet<RecordIssue>(), model.state.value.issues)
        model.onEvent(RecordEditEvent.Save)
        assertEquals(setOf(RecordIssue.TITLE_EMPTY), model.state.value.issues)
        assertTrue(data.saved.isEmpty())
        model.type(FormField.TITLE, "Synthetic visit")
        assertEquals(emptySet<RecordIssue>(), model.state.value.issues)
        model.onEvent(RecordEditEvent.Save)
        assertEquals("created", model.state.value.savedId)
        model.onEvent(RecordEditEvent.Save)
        assertEquals(null to RecordDraft("Synthetic visit", day, "", "", RecordDetails.Consultation("", ""), emptyList()), data.saved.single())
    }

    @Test
    fun editLoadsTheRecordAndSavesUnderItsId() {
        val record = RecordSamples.record(tags = listOf("synthetic"), notes = "Synthetic note")
        data.records.value = listOf(record)
        val model = model("r1")
        assertEquals(RecordForm.of(record), model.state.value.form)
        model.type(FormField.NOTES, "Changed")
        model.onEvent(RecordEditEvent.Save)
        assertEquals("r1", data.saved.single().first)
        assertEquals("Changed", data.saved.single().second.notes)
        assertEquals("r1", model.state.value.savedId)
    }

    @Test
    fun editOfAMissingOrUnreadableRecord() {
        val missing = model("gone")
        assertTrue(missing.state.value.missing)
        assertFalse(missing.state.value.loading)
        data.failRecord = IllegalStateException("closed")
        val broken = model("r1")
        assertTrue(broken.state.value.failed)
        broken.onEvent(RecordEditEvent.DismissError)
        assertFalse(broken.state.value.failed)
    }

    @Test
    fun saveOutcomes() {
        val model = model()
        model.type(FormField.TITLE, "Synthetic")
        data.saveResult = SaveResult.Invalid(setOf(RecordIssue.TITLE_EMPTY))
        model.onEvent(RecordEditEvent.Save)
        assertFalse(model.state.value.saving)
        assertTrue(model.state.value.showIssues)
        assertNull(model.state.value.savedId)
        data.saveResult = SaveResult.NotFound
        model.onEvent(RecordEditEvent.Save)
        assertTrue(model.state.value.missing)
        data.saveResult = null
        data.failSave = IllegalStateException("closed")
        model.onEvent(RecordEditEvent.Save)
        assertTrue(model.state.value.failed)
        data.failSave = CancellationException("vault cancelled")
        model.onEvent(RecordEditEvent.DismissError)
        model.onEvent(RecordEditEvent.Save)
        assertTrue(model.state.value.failed)
    }

    @Test
    fun saveIsIgnoredWhileSavingOrLoading() {
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        val model = model()
        model.type(FormField.TITLE, "Synthetic")
        model.onEvent(RecordEditEvent.Save)
        assertTrue(model.state.value.saving)
        model.onEvent(RecordEditEvent.Save)
        gate.complete(Unit)
        assertEquals(1, data.saved.size)
        val blocked = FakeRecordsData().apply { failRecord = null }
        val loading = RecordEditViewModel(
            "r1",
            object : RecordsData by blocked {
                override fun observeRecord(id: String) = kotlinx.coroutines.flow.flow<com.pirlruc.medsilo.domain.record.MedicalRecord?> { CompletableDeferred<Unit>().await() }
            },
        ) { day }
        assertTrue(loading.state.value.loading)
        loading.onEvent(RecordEditEvent.Save)
        assertTrue(blocked.saved.isEmpty())
    }

    @Test
    fun tagsAddRemoveAndSuggest() {
        data.tags.value = listOf("Allergy", "Cardiology", "Synthetic")
        val model = model()
        assertEquals(listOf("Allergy", "Cardiology", "Synthetic"), model.state.value.suggestions)
        model.type(FormField.TAG_INPUT, "card")
        assertEquals(listOf("Cardiology"), model.state.value.suggestions)
        model.onEvent(RecordEditEvent.AddSuggested("Cardiology"))
        model.type(FormField.TAG_INPUT, " one, two ,ONE,, ")
        model.onEvent(RecordEditEvent.AddTag)
        assertEquals(listOf("Cardiology", "one", "two"), model.state.value.form.tags)
        assertEquals("", model.state.value.form[FormField.TAG_INPUT])
        model.onEvent(RecordEditEvent.RemoveTag("CARDIOLOGY"))
        assertEquals(listOf("one", "two"), model.state.value.form.tags)
        assertEquals(listOf("Allergy", "Cardiology", "Synthetic"), model.state.value.suggestions)
        model.type(FormField.TAG_INPUT, "pending")
        assertEquals(listOf("one", "two", "pending"), model.state.value.form.toDraft().tags)
    }

    @Test
    fun knownTagsFailureLeavesNoSuggestions() {
        data.failTags = IllegalStateException("closed")
        assertEquals(emptyList<String>(), model().state.value.suggestions)
    }

    @Test
    fun formRoundTripsEveryRecordType() {
        val details = listOf(
            RecordDetails.Consultation("Cardiology", "Dr. Example"),
            RecordDetails.Consultation(null, null),
            RecordDetails.Exam("X-ray"),
            RecordDetails.Exam(null),
            RecordDetails.Vaccine("1st dose", "LOT-1"),
            RecordDetails.Vaccine(null, null),
            RecordDetails.SickLeave(day + 3),
            RecordDetails.SickLeave(null),
            RecordDetails.LabPanel,
            RecordDetails.Other,
        )
        details.forEach { detail ->
            listOf(null to null, "Clinic" to "Note").forEach { (provider, notes) ->
                val record = RecordSamples.record(details = detail, tags = listOf("synthetic"), provider = provider, notes = notes)
                val draft = RecordValidator.clean(RecordForm.of(record).toDraft())
                assertEquals(RecordDraft(record.title, record.dateEpochDay, provider, notes, detail, record.tags), draft)
            }
        }
    }

    @Test
    fun sickLeaveEndAndDateEvents() {
        val model = model()
        model.onEvent(RecordEditEvent.SetType(RecordType.SICK_LEAVE))
        model.type(FormField.TITLE, "Synthetic leave")
        model.onEvent(RecordEditEvent.SetDate(day + 5))
        model.onEvent(RecordEditEvent.SetEnd(day))
        model.onEvent(RecordEditEvent.Save)
        assertEquals(setOf(RecordIssue.END_BEFORE_START), model.state.value.issues)
        model.onEvent(RecordEditEvent.SetEnd(null))
        assertEquals(emptySet<RecordIssue>(), model.state.value.issues)
    }

    private val events: Arb<RecordEditEvent> = Arb.choice(
        Arb.element(RecordType.entries).map { RecordEditEvent.SetType(it) },
        Arb.element(FormField.entries).map { field -> field }.map { field -> RecordEditEvent.SetText(field, if (field == FormField.TITLE) "Synthetic" else "x") },
        Arb.string(0..3).map { RecordEditEvent.SetText(FormField.TITLE, it) },
        Arb.string(0..8).map { RecordEditEvent.SetText(FormField.TAG_INPUT, it) },
        Arb.long(RecordValidator.MIN_DAY - 2..RecordValidator.MIN_DAY + 2).map { RecordEditEvent.SetDate(it) },
        Arb.long(RecordValidator.MIN_DAY - 2..RecordValidator.MIN_DAY + 2).orNull(0.3).map { RecordEditEvent.SetEnd(it) },
        Arb.constant(RecordEditEvent.AddTag),
        Arb.element("a", "A", "b").map { RecordEditEvent.AddSuggested(it) },
        Arb.element("a", "b").map { RecordEditEvent.RemoveTag(it) },
        Arb.constant(RecordEditEvent.Save),
        Arb.constant(RecordEditEvent.DismissError),
    )

    /** CUI-TEST-003: across any event path, Save reaches the repository exactly when the form has no issues. */
    @Test
    fun anyPathSavesExactlyWhenTheFormIsValid(): Unit = runBlocking {
        checkAll(300, Arb.list(events, 0..20)) { sequence ->
            val fake = FakeRecordsData()
            val model = RecordEditViewModel(null, fake) { RecordValidator.MIN_DAY }
            var saves = 0
            sequence.forEach { event ->
                val before = model.state.value
                model.onEvent(event)
                val form = model.state.value.form
                assertEquals(form.type, form.toDraft().details.type)
                assertEquals(form.tags.size, form.tags.map(RecordValidator::tagKey).toSet().size)
                if (event == RecordEditEvent.Save) {
                    if (before.form.issues().isEmpty() && before.savedId == null) saves += 1
                    assertTrue(model.state.value.showIssues)
                    assertEquals(before.form.issues(), model.state.value.issues)
                }
                if (event is RecordEditEvent.SetType) {
                    assertEquals(before.form.copy(type = event.type), form)
                }
            }
            assertEquals(saves, fake.saved.size)
            if (model.state.value.form.title.isBlank() && model.state.value.showIssues) {
                assertTrue(RecordIssue.TITLE_EMPTY in model.state.value.issues)
            }
        }
    }

    @Test
    fun aClosedVaultDropsTheUnsavedDraftAndIgnoresLaterInput() {
        val model = model()
        model.type(FormField.TITLE, "Synthetic secret title")
        model.type(FormField.NOTES, "synthetic note")
        model.onEvent(RecordEditEvent.AddSuggested("tag"))
        data.closeVault()
        val state = model.state.value
        assertTrue(state.closed)
        assertEquals(RecordForm(), state.form)
        model.type(FormField.TITLE, "typed after lock")
        model.onEvent(RecordEditEvent.Save)
        data.tags.value = listOf("late")
        assertEquals(state, model.state.value)
        assertTrue(data.saved.isEmpty())
    }

    @Test
    fun clearingTheViewModelDisposesTheWatcher() {
        val store = androidx.lifecycle.ViewModelStore()
        createdIn(store) { model() }
        assertEquals(1, data.watchers)
        store.clear()
        assertEquals(0, data.watchers)
    }

    @Test
    fun aSaveThatFinishesAfterTheWipeIsIgnored() {
        val model = model()
        model.type(FormField.TITLE, "Synthetic visit")
        data.gate = CompletableDeferred()
        model.onEvent(RecordEditEvent.Save)
        assertTrue(model.state.value.saving)
        data.closeVault()
        data.gate?.complete(Unit)
        assertTrue(model.state.value.closed)
        assertNull(model.state.value.savedId)
    }

    @Test
    fun aLoadThatFinishesAfterTheWipeDoesNotRestoreTheRecord() {
        data.records.value = listOf(RecordSamples.record())
        data.gate = null
        val model = model("r1")
        assertEquals("Synthetic check-up", model.state.value.form.title)
        data.closeVault()
        data.records.value = listOf(RecordSamples.record(title = "Changed"))
        assertEquals("", model.state.value.form.title)
        assertTrue(model.state.value.closed)
    }

    // "Record this visit"

    private val visitDraft = RecordDraft("Synthetic follow-up", day - 3, "Example Health Centre", details = RecordDetails.Consultation(null, null))

    private fun visit(draft: suspend () -> RecordDraft? = { visitDraft }) = RecordEditViewModel(null, data, VisitPrefill("a1", draft)) { day }

    @Test
    fun aVisitStartsPrefilledAndSavesWithItsLink() {
        val model = visit()
        val form = model.state.value.form
        assertEquals("Synthetic follow-up", form.title)
        assertEquals(day - 3, form.dateEpochDay)
        assertEquals("Example Health Centre", form[FormField.PROVIDER])
        assertEquals(RecordType.CONSULTATION, form.type)
        assertFalse(model.state.value.loading)
        model.onEvent(RecordEditEvent.Save)
        assertEquals("visit", model.state.value.savedId)
        assertEquals(listOf(form.toDraft() to "a1"), data.visits)
        assertTrue(data.saved.isEmpty())
    }

    @Test
    fun aVisitWhoseAppointmentIsGoneOrUnreadableStartsBlank() {
        assertEquals(RecordForm(dateEpochDay = day), visit { null }.state.value.form)
        val failed = visit { throw IllegalStateException("synthetic closed") }
        assertEquals(RecordForm(dateEpochDay = day), failed.state.value.form)
        assertFalse(failed.state.value.loading)
    }

    @Test
    fun aVisitSavedWithoutItsLinkWaitsForTheAcknowledgement() {
        data.visitResult = com.pirlruc.medsilo.data.VisitSaveResult.SavedWithoutLink("visit")
        val model = visit()
        model.onEvent(RecordEditEvent.Save)
        assertEquals("visit", model.state.value.unlinkedId)
        assertNull(model.state.value.savedId)
        model.onEvent(RecordEditEvent.Save)
        assertEquals(1, data.visits.size)
        model.onEvent(RecordEditEvent.AcknowledgeUnlinked)
        assertEquals("visit", model.state.value.savedId)
    }

    @Test
    fun aVisitSaveThatIsRefusedOrThrowsStays() {
        data.visitResult = com.pirlruc.medsilo.data.VisitSaveResult.Invalid(setOf(RecordIssue.TITLE_EMPTY))
        val model = visit()
        model.onEvent(RecordEditEvent.Save)
        assertFalse(model.state.value.saving)
        assertNull(model.state.value.savedId)
        data.visitResult = null
        data.failSave = IllegalStateException("synthetic closed")
        model.onEvent(RecordEditEvent.Save)
        assertTrue(model.state.value.failed)
    }

    @Test
    fun anExistingRecordIgnoresAVisit() {
        data.records.value = listOf(RecordSamples.record())
        val model = RecordEditViewModel("r1", data, VisitPrefill("a1") { visitDraft }) { day }
        assertEquals("Synthetic check-up", model.state.value.form.title)
        model.onEvent(RecordEditEvent.Save)
        assertTrue(data.visits.isEmpty())
        assertEquals(listOf("r1"), data.saved.map { it.first })
    }
}
