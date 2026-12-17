package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.domain.appointment.AppointmentIssue
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure form, reducer and text logic of the appointment screens. Synthetic data only. */
class AppointmentLogicTest {
    private val lisbon = AppointmentSamples.LISBON

    // Forms

    @Test
    fun aBlankFormIsTomorrowAtNineForThirtyMinutesInTheDeviceZone() {
        val blank = AppointmentForms.blank(AppointmentSamples.TODAY, lisbon)
        assertTrue(blank.isNew)
        assertEquals(AppointmentSamples.TODAY.plusDays(1).toEpochDay(), blank.dateEpochDay)
        assertEquals(AppointmentTime.Timed(AppointmentSamples.TODAY.plusDays(1), 540, 30, lisbon), AppointmentForms.time(blank))
        assertEquals(emptySet<AppointmentIssue>(), AppointmentForms.issues(blank))
        assertNull(AppointmentForms.note(blank))
    }

    @Test
    fun aFormRoundTripsATimedAndAnAllDayAppointment() {
        val timed = AppointmentForms.of(AppointmentSamples.upcoming)
        assertFalse(timed.isNew)
        assertEquals(1, timed.revision)
        assertEquals(AppointmentSamples.upcoming.time, AppointmentForms.time(timed))
        val draft = AppointmentForms.draft(timed)
        assertEquals("Synthetic check-up", draft.reason)
        assertEquals("Bring the synthetic test results.", draft.prepNotes)
        val allDay = AppointmentForms.of(AppointmentSamples.allDay)
        assertTrue(allDay.allDay)
        assertEquals(AppointmentForms.DEFAULT_MINUTE, allDay.minuteOfDay)
        assertEquals("30", allDay.duration)
        assertEquals("", allDay.provider)
        assertEquals(AppointmentSamples.allDay.time, AppointmentForms.time(allDay))
    }

    @Test
    fun badInputIsReportedAsIssues() {
        val form = AppointmentForms.blank(AppointmentSamples.TODAY, lisbon).copy(duration = "x", reason = "a".repeat(201), zoneId = "Mars/Base")
        assertEquals(
            setOf(AppointmentIssue.DURATION_OUT_OF_RANGE, AppointmentIssue.REASON_INVALID, AppointmentIssue.ZONE_INVALID),
            AppointmentForms.issues(form),
        )
        assertEquals(
            setOf(AppointmentIssue.DATE_OUT_OF_RANGE),
            AppointmentForms.issues(form.copy(duration = " 45 ", reason = "", zoneId = "Europe/Lisbon", dateEpochDay = LocalDate.of(1899, 1, 1).toEpochDay())),
        )
    }

    @Test
    fun aSkippedTimeIsNotedWithTheTimeItWillBeSavedAsAndARepeatedOneAsAnOverlap() {
        val spring = AppointmentForms.blank(AppointmentSamples.TODAY, lisbon).copy(dateEpochDay = LocalDate.of(2027, 3, 28).toEpochDay(), minuteOfDay = 60 + 30)
        assertEquals(TimeNote.Gap(150), AppointmentForms.note(spring))
        val autumn = spring.copy(dateEpochDay = LocalDate.of(2027, 10, 31).toEpochDay())
        assertEquals(TimeNote.Overlap, AppointmentForms.note(autumn))
        assertNull(AppointmentForms.note(autumn.copy(allDay = true)))
    }

    // Text

    @Test
    fun textIsFormattedInTheAppointmentZone() {
        val en = Locale.UK
        assertEquals("Wed, 16 Dec 2026", AppointmentText.weekdayDate(LocalDate.of(2026, 12, 16), en))
        val late = AppointmentTime.Timed(LocalDate.of(2026, 12, 16), 23 * 60 + 30, 60, lisbon)
        assertEquals("Thu, 17 Dec 2026 00:30", AppointmentText.end(late, en))
        assertEquals("11:00", AppointmentText.end(late.copy(minuteOfDay = 600), en))
        assertEquals("America/Sao Paulo", AppointmentText.zoneName("America/Sao_Paulo"))
        assertEquals("09:00", AppointmentText.clock(540, en))
    }

    @Test
    fun everyIssueMessageAndReminderHaveAString() {
        val all = AppointmentText.issues(AppointmentIssue.entries.toSet())
        assertEquals(AppointmentIssue.entries.size, all.toSet().size)
        assertEquals(listOf(R.string.appt_issue_reason, R.string.appt_issue_duration), AppointmentText.issues(setOf(AppointmentIssue.DURATION_OUT_OF_RANGE, AppointmentIssue.REASON_INVALID)))
        assertEquals(AppointmentMessage.entries.size, AppointmentMessage.entries.map(AppointmentText::message).toSet().size)
        assertEquals(ReminderChoice.entries.size, ReminderChoice.entries.map(AppointmentText::reminder).toSet().size)
    }

    // Edit reducer

    private val deviceZone = lisbon.id

    private fun editing(form: AppointmentForm = AppointmentForms.of(AppointmentSamples.upcoming)) = AppointmentEditReducer.reduce(AppointmentEditUiState.Loading, AppointmentEditResult.Loaded(form, deviceZone)) as AppointmentEditUiState.Editing

    private fun reduce(state: AppointmentEditUiState, vararg actions: AppointmentEditAction) = actions.fold(state) { s, a -> AppointmentEditReducer.reduce(s, a) }

    @Test
    fun theFormLoadsOrIsMissingAndIgnoresEventsWhileLoading() {
        val loading = AppointmentEditUiState.Loading
        assertSame(loading, reduce(loading, AppointmentEditEvent.Save, AppointmentEditResult.DirectMode(true)))
        assertEquals(AppointmentEditUiState.Missing, reduce(loading, AppointmentEditResult.Loaded(null, deviceZone)))
        val state = editing()
        assertEquals(deviceZone, state.deviceZone)
        assertSame(state, reduce(state, AppointmentEditResult.Loaded(AppointmentForms.blank(AppointmentSamples.TODAY, lisbon), deviceZone)))
        assertTrue((reduce(state, AppointmentEditResult.DirectMode(true)) as AppointmentEditUiState.Editing).directMode)
        for (terminal in listOf(AppointmentEditUiState.Missing, AppointmentEditUiState.Closed, AppointmentEditUiState.Saved("x", true))) {
            assertSame(terminal, reduce(terminal, AppointmentEditEvent.Save, AppointmentEditResult.SaveDone(null)))
        }
    }

    @Test
    fun everyFieldEventChangesItsFieldAndRechecks() {
        val edited = reduce(
            editing(),
            AppointmentEditEvent.SetDate(AppointmentSamples.TODAY.plusDays(7).toEpochDay()),
            AppointmentEditEvent.SetAllDay(true),
            AppointmentEditEvent.SetAllDay(false),
            AppointmentEditEvent.SetTime(615),
            AppointmentEditEvent.SetDuration("4"),
            AppointmentEditEvent.UseZone("America/Sao_Paulo"),
            AppointmentEditEvent.SetReason("Synthetic review"),
            AppointmentEditEvent.SetProvider("Example Lab"),
            AppointmentEditEvent.SetPlace("Example Street"),
            AppointmentEditEvent.SetNotes("Fasting is not needed for this synthetic test."),
            AppointmentEditEvent.SetReminder(ReminderChoice.ONE_DAY),
        ) as AppointmentEditUiState.Editing
        val form = edited.form
        assertEquals(AppointmentSamples.TODAY.plusDays(7).toEpochDay(), form.dateEpochDay)
        assertFalse(form.allDay)
        assertEquals(615, form.minuteOfDay)
        assertEquals("America/Sao_Paulo", form.zoneId)
        assertEquals("Synthetic review", form.reason)
        assertEquals("Example Lab", form.provider)
        assertEquals("Example Street", form.place)
        assertEquals("Fasting is not needed for this synthetic test.", form.notes)
        assertEquals(ReminderChoice.ONE_DAY, form.reminder)
        assertEquals(setOf(AppointmentIssue.DURATION_OUT_OF_RANGE), edited.issues)
    }

    @Test
    fun saveRunsOnlyWhenValidAndEveryResultIsHandled() {
        val bad = reduce(editing(), AppointmentEditEvent.SetDuration("0"), AppointmentEditEvent.Save) as AppointmentEditUiState.Editing
        assertTrue(bad.form.showIssues)
        assertFalse(bad.busy)
        val busy = reduce(bad, AppointmentEditEvent.SetDuration("30"), AppointmentEditEvent.Save) as AppointmentEditUiState.Editing
        assertTrue(busy.busy)
        assertSame(busy, reduce(busy, AppointmentEditEvent.SetReason("ignored"), AppointmentEditEvent.Save))
        assertEquals(AppointmentEditUiState.Saved(AppointmentSamples.UPCOMING_ID, false), reduce(busy, AppointmentEditResult.SaveDone(AppointmentSaveResult.Saved(AppointmentSamples.UPCOMING_ID, 2))))
        val invalid = reduce(busy, AppointmentEditResult.SaveDone(AppointmentSaveResult.Invalid(setOf(AppointmentIssue.ZONE_INVALID)))) as AppointmentEditUiState.Editing
        assertEquals(setOf(AppointmentIssue.ZONE_INVALID), invalid.issues)
        assertFalse(invalid.busy)
        val messages = mapOf(
            AppointmentSaveResult.Changed to AppointmentMessage.CHANGED,
            AppointmentSaveResult.NotFound to AppointmentMessage.NOT_FOUND,
            AppointmentSaveResult.Locked to AppointmentMessage.LOCKED,
            null to AppointmentMessage.FAILED,
        )
        messages.forEach { (result, message) ->
            val after = reduce(busy, AppointmentEditResult.SaveDone(result)) as AppointmentEditUiState.Editing
            assertEquals(message, after.message)
            assertFalse(after.busy)
            assertNull((reduce(after, AppointmentEditEvent.DismissMessage) as AppointmentEditUiState.Editing).message)
        }
    }

    @Test
    fun reloadDropsTheEditsOfAnExistingAppointmentOnly() {
        val changed = reduce(editing(), AppointmentEditEvent.SetReason("mine"), AppointmentEditEvent.Save, AppointmentEditResult.SaveDone(AppointmentSaveResult.Changed))
        assertEquals(AppointmentEditUiState.Loading, reduce(changed, AppointmentEditEvent.Reload))
        val blank = editing(AppointmentForms.blank(AppointmentSamples.TODAY, lisbon))
        assertSame(blank, reduce(blank, AppointmentEditEvent.Reload))
        val created = reduce(blank, AppointmentEditEvent.Save, AppointmentEditResult.SaveDone(AppointmentSaveResult.Saved("n", 1)))
        assertEquals(AppointmentEditUiState.Saved("n", true), created)
    }

    private val editEvents: Arb<AppointmentEditAction> = Arb.choice(
        Arb.long(-1000L..80_000L).map { AppointmentEditEvent.SetDate(it) },
        Arb.element(true, false).map { AppointmentEditEvent.SetAllDay(it) },
        Arb.int(0..1439).map { AppointmentEditEvent.SetTime(it) },
        Arb.string(0..5).map { AppointmentEditEvent.SetDuration(it) },
        Arb.element("Europe/Lisbon", "America/Sao_Paulo", "Australia/Lord_Howe", "Asia/Kathmandu", "Bad/Zone").map { AppointmentEditEvent.UseZone(it) },
        Arb.string(0..210).map { AppointmentEditEvent.SetReason(it) },
        Arb.string(0..130).map { AppointmentEditEvent.SetProvider(it) },
        Arb.string(0..20).map { AppointmentEditEvent.SetPlace(it) },
        Arb.string(0..20).map { AppointmentEditEvent.SetNotes(it) },
        Arb.element(ReminderChoice.entries).map { AppointmentEditEvent.SetReminder(it) },
        Arb.constant(AppointmentEditEvent.Save),
        Arb.constant(AppointmentEditEvent.Reload),
        Arb.constant(AppointmentEditEvent.DismissMessage),
        Arb.element(true, false).map { AppointmentEditResult.DirectMode(it) },
        Arb.element(
            AppointmentSaveResult.Changed,
            AppointmentSaveResult.NotFound,
            AppointmentSaveResult.Locked,
            AppointmentSaveResult.Saved(AppointmentSamples.UPCOMING_ID, 2),
        ).map { AppointmentEditResult.SaveDone(it) },
    )

    @Test
    fun anyEventSequenceKeepsIssuesAndNotesInStepWithTheFormAndBusyOnlyAfterAValidSave() {
        runBlocking {
            checkAll(400, Arb.list(editEvents, 0..30)) { sequence ->
                var state: AppointmentEditUiState = editing()
                for (action in sequence) {
                    val before = state
                    state = AppointmentEditReducer.reduce(state, action)
                    val now = state
                    if (now is AppointmentEditUiState.Editing) {
                        if (action !is AppointmentEditResult.SaveDone) {
                            assertEquals(AppointmentForms.issues(now.form), now.issues)
                        }
                        assertEquals(AppointmentForms.note(now.form), now.note)
                        if (now.busy && before is AppointmentEditUiState.Editing && !before.busy) {
                            assertEquals(AppointmentEditEvent.Save, action)
                            assertTrue(before.issues.isEmpty())
                        }
                    }
                    if (before is AppointmentEditUiState.Saved) assertSame(before, now)
                }
            }
        }
    }

    // Detail reducer

    private fun view(appointment: com.pirlruc.medsilo.domain.appointment.Appointment = AppointmentSamples.upcoming, recordId: String? = null, past: Boolean = false) = AppointmentView(appointment, recordId, past, otherZone = false)

    private fun detail(vararg actions: AppointmentDetailAction, from: AppointmentDetailUiState = AppointmentDetailUiState.Loading) = actions.fold(from) { s, a -> AppointmentDetailReducer.reduce(s, a) }

    @Test
    fun theViewOffersRecordThisVisitOnlyForAPastPlannedAppointmentWithoutARecord() {
        assertTrue(view(past = true).canRecordVisit)
        assertFalse(view(past = false).canRecordVisit)
        assertFalse(view(past = true, recordId = "r1").canRecordVisit)
        assertFalse(view(AppointmentSamples.cancelled, past = true).canRecordVisit)
        assertTrue(view(AppointmentSamples.cancelled).cancelled)
    }

    @Test
    fun theDetailLoadsFailsRetriesAndGoesMissing() {
        assertEquals(AppointmentDetailUiState.Missing, detail(AppointmentDetailResult.Loaded(null)))
        assertEquals(AppointmentDetailUiState.Failed, detail(AppointmentDetailResult.LoadFailed))
        assertEquals(AppointmentDetailUiState.Loading, detail(AppointmentDetailResult.LoadFailed, AppointmentDetailEvent.Retry))
        assertEquals(AppointmentDetailUiState.Failed, detail(AppointmentDetailResult.LoadFailed, AppointmentDetailEvent.AskDelete))
        assertEquals(AppointmentDetailUiState.Loading, detail(AppointmentDetailEvent.AskDelete))
        val shown = detail(AppointmentDetailResult.Loaded(view()))
        assertEquals(AppointmentDetailUiState.Shown(view()), shown)
        assertEquals(AppointmentDetailUiState.Shown(view(past = true)), detail(AppointmentDetailResult.Loaded(view(past = true)), from = shown))
        assertEquals(AppointmentDetailUiState.Missing, detail(AppointmentDetailResult.Loaded(null), from = shown))
        assertEquals(AppointmentDetailUiState.Failed, detail(AppointmentDetailResult.LoadFailed, from = shown))
        assertSame(shown, detail(AppointmentDetailEvent.Retry, from = shown))
        for (terminal in listOf(AppointmentDetailUiState.Missing, AppointmentDetailUiState.Deleted, AppointmentDetailUiState.Closed)) {
            assertSame(terminal, detail(AppointmentDetailResult.Loaded(view()), AppointmentDetailEvent.AskDelete, from = terminal))
        }
    }

    @Test
    fun cancelAndDeleteRunOnlyAfterTheirOwnConfirmation() {
        val shown = AppointmentDetailUiState.Shown(view())
        assertEquals(DetailConfirm.CANCEL, (detail(AppointmentDetailEvent.AskCancel, from = shown) as AppointmentDetailUiState.Shown).confirm)
        assertNull((detail(AppointmentDetailEvent.AskCancel, from = AppointmentDetailUiState.Shown(view(AppointmentSamples.cancelled))) as AppointmentDetailUiState.Shown).confirm)
        assertNull((detail(AppointmentDetailEvent.AskDelete, AppointmentDetailEvent.DismissConfirm, from = shown) as AppointmentDetailUiState.Shown).confirm)
        assertFalse((detail(AppointmentDetailEvent.ConfirmDelete, from = shown) as AppointmentDetailUiState.Shown).busy)
        assertFalse((detail(AppointmentDetailEvent.AskCancel, AppointmentDetailEvent.ConfirmDelete, from = shown) as AppointmentDetailUiState.Shown).busy)
        val cancelling = detail(AppointmentDetailEvent.AskCancel, AppointmentDetailEvent.ConfirmCancel, from = shown) as AppointmentDetailUiState.Shown
        assertTrue(cancelling.busy)
        assertSame(cancelling, detail(AppointmentDetailEvent.AskDelete, from = cancelling))
        assertEquals(shown, detail(AppointmentDetailResult.CancelDone(AppointmentSaveResult.Saved("x", 2)), from = cancelling))
        assertEquals(AppointmentDetailUiState.Missing, detail(AppointmentDetailResult.CancelDone(AppointmentSaveResult.NotFound), from = cancelling))
        assertEquals(AppointmentMessage.CANCEL_CHANGED, (detail(AppointmentDetailResult.CancelDone(AppointmentSaveResult.Changed), from = cancelling) as AppointmentDetailUiState.Shown).message)
        for (other in listOf(AppointmentSaveResult.Locked, null)) {
            val after = detail(AppointmentDetailResult.CancelDone(other), from = cancelling) as AppointmentDetailUiState.Shown
            assertEquals(AppointmentMessage.NOT_DONE, after.message)
            assertNull((detail(AppointmentDetailEvent.DismissMessage, from = after) as AppointmentDetailUiState.Shown).message)
        }
        val deleting = detail(AppointmentDetailEvent.AskDelete, AppointmentDetailEvent.ConfirmDelete, from = shown) as AppointmentDetailUiState.Shown
        assertTrue(deleting.busy)
        // The row vanishes before the delete returns; the screen waits for the result.
        assertSame(deleting, detail(AppointmentDetailResult.Loaded(null), from = deleting))
        assertEquals(AppointmentDetailUiState.Deleted, detail(AppointmentDetailResult.DeleteDone(DeleteOutcome.DELETED), from = deleting))
        assertEquals(AppointmentDetailUiState.Deleted, detail(AppointmentDetailResult.DeleteDone(DeleteOutcome.MISSING), from = deleting))
        assertEquals(AppointmentMessage.NOT_DONE, (detail(AppointmentDetailResult.DeleteDone(null), from = deleting) as AppointmentDetailUiState.Shown).message)
    }

    @Test
    fun anyDetailSequenceStartsWorkOnlyFromAMatchingConfirmation() {
        runBlocking {
            val actions: Arb<AppointmentDetailAction> = Arb.element(
                AppointmentDetailEvent.AskCancel, AppointmentDetailEvent.AskDelete, AppointmentDetailEvent.DismissConfirm,
                AppointmentDetailEvent.ConfirmCancel, AppointmentDetailEvent.ConfirmDelete, AppointmentDetailEvent.DismissMessage,
                AppointmentDetailEvent.Retry, AppointmentDetailResult.Loaded(view()), AppointmentDetailResult.Loaded(null),
                AppointmentDetailResult.CancelDone(AppointmentSaveResult.Changed), AppointmentDetailResult.DeleteDone(null),
            )
            checkAll(300, Arb.list(actions, 0..25)) { sequence ->
                var state: AppointmentDetailUiState = AppointmentDetailUiState.Shown(view())
                for (action in sequence) {
                    val before = state
                    state = AppointmentDetailReducer.reduce(state, action)
                    val after = state
                    if (after is AppointmentDetailUiState.Shown && after.busy && !(before as? AppointmentDetailUiState.Shown)?.busy.orFalse()) {
                        val confirm = (before as AppointmentDetailUiState.Shown).confirm
                        assertTrue(action == AppointmentDetailEvent.ConfirmCancel && confirm == DetailConfirm.CANCEL || action == AppointmentDetailEvent.ConfirmDelete && confirm == DetailConfirm.DELETE)
                    }
                }
            }
        }
    }

    private fun Boolean?.orFalse() = this ?: false

    // List content

    @Test
    fun theListContentIsEmptyOnlyWithNothingInEitherBucket() {
        val buckets = com.pirlruc.medsilo.domain.appointment.AppointmentBuckets.split(
            listOf(AppointmentSamples.upcoming, AppointmentSamples.past),
            AppointmentSamples.NOW,
            lisbon,
        )
        assertFalse(AppointmentListContent(buckets, emptySet(), lisbon).isEmpty)
        assertTrue(AppointmentListContent(buckets.copy(upcoming = emptyList(), past = emptyList()), emptySet(), ZoneId.of("UTC")).isEmpty)
        assertFalse(AppointmentListUiState.Open(query = "  ").searching)
        assertTrue(AppointmentListUiState.Open(query = "eye").searching)
        assertEquals(AppointmentStatus.CANCELLED, AppointmentSamples.cancelled.status)
    }
}
