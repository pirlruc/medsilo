package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.MedicationSaveResult
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.domain.medication.StockEventKind
import java.math.BigDecimal
import java.time.DayOfWeek
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure form, reducer and text logic of the medication screens. Synthetic data only. */
class MedicationLogicTest {
    private val today = MedSamples.TODAY

    // Medicine form

    @Test
    fun aMedicineFormRoundTripsAndTrimsText() {
        val form = MedicationForms.of(MedSamples.syrupB)
        assertEquals(MedSamples.syrupB, MedicationForms.medication(form))
        assertFalse(form.isNew)
        val blank = MedicationForms.blank(MedSamples.MED_A)
        assertTrue(blank.isNew)
        assertEquals("7", blank.leadDays)
        val padded = blank.copy(label = "  Test tablet A ", unitText = " tablets ")
        assertEquals("Test tablet A", MedicationForms.medication(padded).label)
        assertEquals(emptySet<MedicationIssue>(), MedicationForms.issues(padded))
        assertEquals(setOf(MedicationIssue.LEAD_DAYS_OUT_OF_RANGE), MedicationForms.issues(padded.copy(leadDays = "x")))
        assertEquals(setOf(MedicationIssue.LABEL_INVALID, MedicationIssue.UNIT_TEXT_INVALID), MedicationForms.issues(blank))
    }

    private fun editing(form: MedicationForm = MedicationForms.of(MedSamples.tabletA)) = MedicationEditUiState.Editing(form, MedicationForms.issues(form))

    private fun reduce(state: MedicationEditUiState, vararg actions: MedicationEditAction) = actions.fold(state) { s, a -> MedicationEditReducer.reduce(s, a) }

    @Test
    fun theMedicineFormLoadsOrIsMissing() {
        val loading = MedicationEditUiState.Loading
        assertSame(loading, reduce(loading, MedicationEditEvent.Save))
        assertEquals(MedicationEditUiState.Missing, reduce(loading, MedicationEditResult.Loaded(null)))
        val form = MedicationForms.of(MedSamples.tabletA)
        assertEquals(editing(form), reduce(loading, MedicationEditResult.Loaded(form)))
        assertEquals(editing(form), reduce(editing(form), MedicationEditResult.Loaded(MedicationForms.blank("x"))))
        assertSame(MedicationEditUiState.Deleted, reduce(MedicationEditUiState.Deleted, MedicationEditEvent.Save))
        val schedules = listOf(MedSamples.daily)
        assertEquals(schedules, (reduce(editing(), MedicationEditResult.SchedulesLoaded(schedules)) as MedicationEditUiState.Editing).schedules)
    }

    @Test
    fun fieldEditsRecheckAndSaveRunsOnlyWhenValid() {
        val edited = reduce(
            editing(),
            MedicationEditEvent.SetLabel("Renamed"),
            MedicationEditEvent.SetUnit("caps"),
            MedicationEditEvent.SetAsNeeded(true),
            MedicationEditEvent.SetLeadDays("40"),
            MedicationEditEvent.SetArchived(true),
            MedicationEditEvent.SetReminders(false),
        ) as MedicationEditUiState.Editing
        assertEquals(MedicationForm(MedSamples.MED_A, false, "Renamed", "caps", true, "40", true, remindersEnabled = false), edited.form)
        assertFalse(MedicationForms.medication(edited.form).remindersEnabled)
        assertEquals(setOf(MedicationIssue.LEAD_DAYS_OUT_OF_RANGE), edited.issues)
        val refused = reduce(edited, MedicationEditEvent.Save) as MedicationEditUiState.Editing
        assertTrue(refused.form.showIssues)
        assertFalse(refused.busy)
        val saving = reduce(refused, MedicationEditEvent.SetLeadDays("5"), MedicationEditEvent.Save) as MedicationEditUiState.Editing
        assertTrue(saving.busy)
        assertSame(saving, reduce(saving, MedicationEditEvent.SetLabel("ignored")))
    }

    @Test
    fun saveResultsEndSavedOrShowWhatWentWrong() {
        val busy = editing().copy(busy = true)
        assertEquals(MedicationEditUiState.Saved(MedSamples.MED_A, false), reduce(busy, MedicationEditResult.SaveDone(MedicationSaveResult.Saved)))
        val created = editing(MedicationForms.blank(MedSamples.MED_B).copy(label = "Test syrup B", unitText = "ml")).copy(busy = true)
        assertEquals(MedicationEditUiState.Saved(MedSamples.MED_B, true), reduce(created, MedicationEditResult.SaveDone(MedicationSaveResult.Saved)))
        val invalid = reduce(busy, MedicationEditResult.SaveDone(MedicationSaveResult.Invalid(setOf(MedicationIssue.ID_INVALID)))) as MedicationEditUiState.Editing
        assertEquals(setOf(MedicationIssue.ID_INVALID), invalid.issues)
        assertFalse(invalid.busy)
        val messages = listOf(MedicationSaveResult.NotFound, MedicationSaveResult.Locked, null).map {
            (reduce(busy, MedicationEditResult.SaveDone(it)) as MedicationEditUiState.Editing).message
        }
        assertEquals(listOf(MedicationMessage.NOT_FOUND, MedicationMessage.LOCKED, MedicationMessage.FAILED), messages)
        val shown = editing().copy(message = MedicationMessage.FAILED)
        assertNull((reduce(shown, MedicationEditEvent.DismissMessage) as MedicationEditUiState.Editing).message)
    }

    @Test
    fun deleteNeedsAConfirmationAndAnExistingMedicine() {
        val fresh = editing(MedicationForms.blank("x"))
        assertFalse((reduce(fresh, MedicationEditEvent.AskDelete) as MedicationEditUiState.Editing).confirmDelete)
        assertFalse((reduce(editing(), MedicationEditEvent.ConfirmDelete) as MedicationEditUiState.Editing).busy)
        val asked = reduce(editing(), MedicationEditEvent.AskDelete) as MedicationEditUiState.Editing
        assertTrue(asked.confirmDelete)
        assertFalse((reduce(asked, MedicationEditEvent.DismissDelete) as MedicationEditUiState.Editing).confirmDelete)
        val deleting = reduce(asked, MedicationEditEvent.ConfirmDelete) as MedicationEditUiState.Editing
        assertTrue(deleting.busy)
        assertFalse(deleting.confirmDelete)
        assertEquals(MedicationEditUiState.Deleted, reduce(deleting, MedicationEditResult.DeleteDone(DeleteResult.Deleted)))
        assertEquals(MedicationEditUiState.Deleted, reduce(deleting, MedicationEditResult.DeleteDone(DeleteResult.NotFound)))
        assertEquals(MedicationMessage.LOCKED, (reduce(deleting, MedicationEditResult.DeleteDone(DeleteResult.Locked)) as MedicationEditUiState.Editing).message)
        assertEquals(MedicationMessage.FAILED, (reduce(deleting, MedicationEditResult.DeleteDone(null)) as MedicationEditUiState.Editing).message)
    }

    // Schedule form

    @Test
    fun scheduleFormsRoundTripEveryPattern() {
        listOf(MedSamples.daily, MedSamples.weekdays, MedSamples.everyN).forEach { schedule ->
            assertEquals(schedule.copy(doseUnits = schedule.doseUnits.stripTrailingZeros()), ScheduleForms.schedule(ScheduleForms.of(schedule)))
        }
        val blank = ScheduleForms.blank(MedSamples.SCHED_A, MedSamples.MED_A, today)
        assertEquals(listOf(ScheduleForms.DEFAULT_MINUTE), blank.times)
        assertEquals(emptySet<MedicationIssue>(), ScheduleForms.issues(blank))
        assertEquals(SchedulePattern.EveryNDays(0, today), ScheduleForms.schedule(blank.copy(kind = PatternKind.EVERY_N, everyN = "x")).pattern)
        assertEquals(BigDecimal("0.5"), ScheduleForms.schedule(blank.copy(dose = " 0,5 ")).doseUnits)
        assertEquals(BigDecimal.ZERO, ScheduleForms.schedule(blank.copy(dose = "")).doseUnits)
        assertEquals(today, ScheduleForms.removeEnd(blank.copy(startDay = today - 4), today))
        assertEquals(today + 9, ScheduleForms.removeEnd(blank.copy(startDay = today + 9), today))
        assertNull(ScheduleForms.decimal("abc"))
    }

    private fun scheduleEditing(form: ScheduleForm = ScheduleForms.of(MedSamples.daily)) = ScheduleEditUiState.Editing(form, ScheduleForms.issues(form), today)

    private fun reduce(state: ScheduleEditUiState, vararg actions: ScheduleEditAction) = actions.fold(state) { s, a -> ScheduleEditReducer.reduce(s, a) }

    @Test
    fun theScheduleFormLoadsOrIsMissing() {
        val loading = ScheduleEditUiState.Loading
        assertSame(loading, reduce(loading, ScheduleEditEvent.Save))
        assertEquals(ScheduleEditUiState.Missing, reduce(loading, ScheduleEditResult.Loaded(null, today)))
        assertEquals(scheduleEditing(), reduce(loading, ScheduleEditResult.Loaded(ScheduleForms.of(MedSamples.daily), today)))
        assertEquals(scheduleEditing(), reduce(scheduleEditing(), ScheduleEditResult.Loaded(null, today)))
        assertSame(ScheduleEditUiState.Saved, reduce(ScheduleEditUiState.Saved, ScheduleEditEvent.Save))
    }

    @Test
    fun scheduleFieldEditsBuildThePatternTimesAndDates() {
        val weekdays = reduce(
            scheduleEditing(),
            ScheduleEditEvent.SetKind(PatternKind.WEEKDAYS),
            ScheduleEditEvent.ToggleDay(DayOfWeek.TUESDAY),
            ScheduleEditEvent.ToggleDay(DayOfWeek.FRIDAY),
            ScheduleEditEvent.ToggleDay(DayOfWeek.TUESDAY),
            ScheduleEditEvent.AddTime(60),
            ScheduleEditEvent.AddTime(480),
            ScheduleEditEvent.RemoveTime(1200),
            ScheduleEditEvent.SetEnd(today + 5),
            ScheduleEditEvent.SetDose("2"),
        ) as ScheduleEditUiState.Editing
        val schedule = ScheduleForms.schedule(weekdays.form)
        assertEquals(SchedulePattern.Weekdays(setOf(DayOfWeek.FRIDAY)), schedule.pattern)
        assertEquals(listOf(60, 480), schedule.timesMinutes)
        assertEquals(today + 5, schedule.endDay)
        assertEquals(BigDecimal("2"), schedule.doseUnits)
        val everyN = reduce(
            scheduleEditing(ScheduleForms.of(MedSamples.everyN)),
            ScheduleEditEvent.SetEveryN("4"),
            ScheduleEditEvent.SetStart(today + 2),
            ScheduleEditEvent.SetEnd(null),
        ) as ScheduleEditUiState.Editing
        assertEquals(SchedulePattern.EveryNDays(4, today + 2), ScheduleForms.schedule(everyN.form).pattern)
        val crowded = (1..20).fold(scheduleEditing() as ScheduleEditUiState) { s, i -> reduce(s, ScheduleEditEvent.AddTime(i)) }
        assertEquals(12, (crowded as ScheduleEditUiState.Editing).form.times.size)
        val empty = reduce(scheduleEditing(), ScheduleEditEvent.RemoveTime(480), ScheduleEditEvent.RemoveTime(1200), ScheduleEditEvent.Save)
        assertEquals(setOf(MedicationIssue.TIMES_INVALID), (empty as ScheduleEditUiState.Editing).issues)
        assertFalse(empty.busy)
        assertTrue(empty.form.showIssues)
    }

    @Test
    fun scheduleWritesAndRemoveFollowTheirResults() {
        val saving = reduce(scheduleEditing(), ScheduleEditEvent.Save) as ScheduleEditUiState.Editing
        assertTrue(saving.busy)
        assertSame(saving, reduce(saving, ScheduleEditEvent.SetDose("9")))
        assertEquals(ScheduleEditUiState.Saved, reduce(saving, ScheduleEditResult.WriteDone(MedicationSaveResult.Saved)))
        val invalid = reduce(saving, ScheduleEditResult.WriteDone(MedicationSaveResult.Invalid(setOf(MedicationIssue.DATE_RANGE_INVALID))))
        assertEquals(setOf(MedicationIssue.DATE_RANGE_INVALID), (invalid as ScheduleEditUiState.Editing).issues)
        val messages = listOf(MedicationSaveResult.NotFound, MedicationSaveResult.Locked, null).map {
            (reduce(saving, ScheduleEditResult.WriteDone(it)) as ScheduleEditUiState.Editing).message
        }
        assertEquals(listOf(MedicationMessage.NOT_FOUND, MedicationMessage.LOCKED, MedicationMessage.FAILED), messages)
        assertNull((reduce(scheduleEditing().copy(message = MedicationMessage.FAILED), ScheduleEditEvent.DismissMessage) as ScheduleEditUiState.Editing).message)
        val fresh = scheduleEditing(ScheduleForms.blank(MedSamples.SCHED_B, MedSamples.MED_A, today))
        assertFalse((reduce(fresh, ScheduleEditEvent.AskRemove) as ScheduleEditUiState.Editing).confirmRemove)
        assertFalse((reduce(scheduleEditing(), ScheduleEditEvent.ConfirmRemove) as ScheduleEditUiState.Editing).busy)
        val asked = reduce(scheduleEditing(), ScheduleEditEvent.AskRemove) as ScheduleEditUiState.Editing
        assertTrue(asked.confirmRemove)
        assertFalse((reduce(asked, ScheduleEditEvent.DismissRemove) as ScheduleEditUiState.Editing).confirmRemove)
        assertTrue((reduce(asked, ScheduleEditEvent.ConfirmRemove) as ScheduleEditUiState.Editing).busy)
    }

    // Stock

    @Test
    fun stockEntriesFollowTheValidatorPerKind() {
        val med = MedSamples.MED_A
        assertEquals(setOf(MedicationIssue.UNITS_INVALID), StockForms.issues(StockForm(amount = ""), med))
        assertEquals(emptySet<MedicationIssue>(), StockForms.issues(StockForm(amount = "0"), med))
        assertEquals(setOf(MedicationIssue.UNITS_INVALID), StockForms.issues(StockForm(StockEventKind.REFILL, "0"), med))
        assertEquals(emptySet<MedicationIssue>(), StockForms.issues(StockForm(StockEventKind.ADJUSTMENT, "-2"), med))
        assertEquals(setOf(MedicationIssue.UNITS_INVALID), StockForms.issues(StockForm(amount = "1.2345"), med))
        assertEquals(emptySet<MedicationIssue>(), StockForms.issues(StockForm(amount = "3"), "not-a-uuid"))
        val event = StockForms.event(StockForm(StockEventKind.REFILL, "20,5"), "id", med, 7)
        assertEquals(BigDecimal("20.5"), event.units)
        assertEquals(BigDecimal.ZERO, StockForms.event(StockForm(amount = "x"), "id", med, 7).units)
    }

    @Test
    fun theStockViewListsNewestFirstAndFindsTheLastCount() {
        val older = MedSamples.count("30", 0xc1, atMs = MedSamples.NOW.toEpochMilli() - 3 * 86_400_000L)
        val refill = MedSamples.count("10", 0xc2, kind = StockEventKind.REFILL, atMs = MedSamples.NOW.toEpochMilli() - 86_400_000L)
        val view = StockForms.view(MedSamples.tabletA, listOf(older, refill), null, MedSamples.ZONE)
        assertEquals(listOf(refill.id, older.id), view.entries.map { it.event.id })
        assertEquals(listOf(today - 1, today - 3), view.entries.map { it.day })
        assertEquals(BigDecimal("30"), view.lastCount)
        assertEquals(today - 3, view.lastCountDay)
        val none = StockForms.view(null, emptyList(), null, MedSamples.ZONE)
        assertNull(none.lastCount)
        assertNull(none.lastCountDay)
    }

    // Text

    @Test
    fun textMapsEveryChoice() {
        assertEquals("08:30", MedicationText.clock(510, Locale.UK))
        assertTrue(MedicationText.clock(1230, Locale.US).startsWith("8:30"))
        assertEquals("1.5", MedicationText.units(BigDecimal("1.500")))
        assertEquals("30", MedicationText.units(BigDecimal("30.0")))
        assertEquals("Mon", MedicationText.weekday(DayOfWeek.MONDAY, Locale.UK))
        assertEquals(
            listOf(R.string.med_status_taken, R.string.med_status_skipped, R.string.med_status_not_logged),
            listOf(DoseOutcome.TAKEN, DoseOutcome.SKIPPED, null).map(MedicationText::status),
        )
        assertEquals(3, StockEventKind.entries.map(MedicationText::stockKind).toSet().size)
        assertEquals(3, StockEventKind.entries.map(MedicationText::stockHint).toSet().size)
        assertEquals(3, PatternKind.entries.map(MedicationText::pattern).toSet().size)
        assertEquals(MedicationMessage.entries.size, MedicationMessage.entries.map(MedicationText::message).toSet().size)
        val all = MedicationText.issues(MedicationIssue.entries.toSet())
        assertEquals(9, all.size)
        assertEquals(listOf(R.string.med_issue_other), MedicationText.issues(setOf(MedicationIssue.ID_INVALID, MedicationIssue.ZONE_INVALID)))
    }

    @Test
    fun aFailedWriteNamesItsMessage() {
        assertNull(MedicationSaveResult.Saved.failure())
        assertNull(MedicationSaveResult.Invalid(emptySet()).failure())
        assertEquals(MedicationMessage.NOT_FOUND, MedicationSaveResult.NotFound.failure())
        assertEquals(MedicationMessage.LOCKED, MedicationSaveResult.Locked.failure())
        assertEquals(MedicationMessage.FAILED, (null as MedicationSaveResult?).failure())
    }

    @Test
    fun tagsCarryIdsAndMinutesOnly() {
        val slot = com.pirlruc.medsilo.domain.medication.DoseSlot(MedSamples.SCHED_A, today, 480)
        assertEquals("today_taken_${MedSamples.SCHED_A}_480", MedicationTags.taken(slot))
        assertEquals("schedule_pattern_every_n", MedicationTags.pattern(PatternKind.EVERY_N))
        assertEquals("schedule_day_monday", MedicationTags.weekday(DayOfWeek.MONDAY))
        assertEquals("stock_kind_refill", MedicationTags.stockKind(StockEventKind.REFILL))
    }
}
