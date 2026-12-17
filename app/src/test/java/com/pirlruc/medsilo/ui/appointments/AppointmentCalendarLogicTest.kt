package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.calendar.CalendarInfo
import com.pirlruc.medsilo.calendar.CalendarPortException
import com.pirlruc.medsilo.calendar.CalendarResult
import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.data.local.CalendarSettingEntity
import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.domain.appointment.CalendarFingerprint
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.CalendarSection.Kind
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.PermissionAsk
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.domain.export.ExportDestination
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure calendar logic of the appointment screens: the actions per state, notes, warnings, the reducers and the result mapping. */
class AppointmentCalendarLogicTest {
    private val labels = EventLabels("Appointment", "With:")

    private fun works(section: CalendarSection, direct: Boolean = false, cancelled: Boolean = false) = CalendarAppointmentActions.of(section, direct, cancelled).map { it.work }

    @Test
    fun eachStateOffersOnlyItsActionsAndNeverASecondCopyWhileAnEventIsHeld() {
        val share = CalendarWork.SHARE
        assertEquals(listOf(CalendarWork.ADD, share), works(CalendarSection(Kind.NOT_ADDED)))
        assertEquals(listOf(CalendarWork.REMOVE, share), works(CalendarSection(Kind.LINKED)))
        assertEquals(listOf(CalendarWork.UPDATE, CalendarWork.REMOVE, share), works(CalendarSection(Kind.LINKED, updateWaiting = true)))
        assertEquals(listOf(CalendarWork.CONFIRM_PENDING, CalendarWork.REMOVE, share), works(CalendarSection(Kind.CONFIRM_TEXT)))
        assertEquals(listOf(share), works(CalendarSection(Kind.PENDING)))
        assertEquals(listOf(CalendarWork.ADD, share), works(CalendarSection(Kind.GONE), direct = true))
        assertEquals(listOf(CalendarWork.HAND_OFF, share), works(CalendarSection(Kind.GONE)))
        assertEquals(listOf(CalendarWork.ADD, share), works(CalendarSection(Kind.OPENED_IN_CALENDAR_APP), direct = true))
        assertEquals(listOf(CalendarWork.HAND_OFF, share), works(CalendarSection(Kind.OPENED_IN_CALENDAR_APP)))
        for (kind in listOf(Kind.DIRECT_OFF, Kind.ACCESS_OFF, Kind.NO_PROVIDER, Kind.CHOOSE_CALENDAR)) {
            assertEquals(listOf(CalendarWork.HAND_OFF, share), works(CalendarSection(kind)))
            assertEquals(listOf(share), works(CalendarSection(kind, holdsEvent = true)))
        }
        assertEquals(listOf(CalendarWork.REMOVE), works(CalendarSection(Kind.LINKED, updateWaiting = true), cancelled = true))
        assertEquals(emptyList<CalendarWork>(), works(CalendarSection(Kind.NOT_ADDED), cancelled = true))
        val labels = CalendarAppointmentActions.of(CalendarSection(Kind.GONE), true, false).map { it.label }
        assertEquals(listOf(R.string.cal_add_again, R.string.cal_share_file), labels)
        assertEquals(
            R.string.cal_open_app_again,
            CalendarAppointmentActions.of(CalendarSection(Kind.OPENED_IN_CALENDAR_APP), false, false).first().label,
        )
    }

    @Test
    fun everyNoteKindHasItsText() {
        val texts = CalendarNote.Kind.entries.map { CalendarNoteText.of(it) }
        assertEquals(CalendarNote.Kind.entries.size, texts.toSet().size)
        assertEquals(R.string.export_share_no_app, CalendarNoteText.of(CalendarNote.Kind.NO_APP_FOR_FILE))
        assertEquals(R.string.cal_not_updated, CalendarNoteText.of(CalendarNote.Kind.NOT_UPDATED))
        assertEquals(Kind.entries.size, Kind.entries.map { CalendarStateText.of(it) }.size)
        assertEquals(R.string.cal_linked, CalendarStateText.of(Kind.LINKED))
    }

    @Test
    fun theTargetNamesTheCalendarAndAccountOnlyWhenOneIsChosen() {
        assertNull(CalendarWarnings.target(CalendarSettingView()))
        assertNull(CalendarWarnings.target(CalendarSettingView(displayName = "Synthetic")))
        assertNull(CalendarWarnings.target(CalendarSettingView(calendarId = 1, displayName = " ")))
        assertEquals("Synthetic", CalendarWarnings.target(CalendarSettingView(calendarId = 1, displayName = "Synthetic")))
        assertEquals("Synthetic", CalendarWarnings.target(CalendarSettingView(calendarId = 1, displayName = "Synthetic", accountName = "")))
        assertEquals("Synthetic (a)", CalendarWarnings.target(CalendarSettingView(calendarId = 1, displayName = "Synthetic", accountName = "a")))
    }

    @Test
    fun theWarningOfEachWorkGoesToItsDestinationAndOnlyANewEventWarnsOfASecondOne() {
        val appointment = AppointmentSamples.upcoming.copy(reminder = ReminderChoice.ONE_DAY)
        val setting = CalendarSettingView(true, 1, "Synthetic", "a")
        val expected = mapOf(
            CalendarWork.ADD to ExportDestination.CALENDAR_DIRECT,
            CalendarWork.UPDATE to ExportDestination.CALENDAR_DIRECT,
            CalendarWork.CONFIRM_PENDING to ExportDestination.CALENDAR_DIRECT,
            CalendarWork.HAND_OFF to ExportDestination.CALENDAR_HANDOFF,
            CalendarWork.SHARE to ExportDestination.SHARE,
        )
        for ((work, destination) in expected) {
            val warning = CalendarWarnings.of(work, appointment, labels, setting, secondEvent = true)
            assertEquals(destination, warning.warning.destination)
            assertEquals(destination == ExportDestination.CALENDAR_DIRECT, warning.warning.reminderSet)
            assertEquals(work == CalendarWork.HAND_OFF || work == CalendarWork.ADD, warning.secondEvent)
            assertFalse(CalendarWarnings.of(work, appointment, labels, setting, secondEvent = false).secondEvent)
            assertEquals(warning.text.hash(), warning.hash)
            assertEquals(if (destination == ExportDestination.CALENDAR_DIRECT) "Synthetic (a)" else null, warning.warning.calendarName)
        }
    }

    @Test
    fun thePreviewFollowsTheOptInsAndNeverAddsAName() {
        val form = AppointmentForms.of(AppointmentSamples.upcoming)
        assertEquals(listOf("Appointment"), AppointmentForms.preview(form, labels))
        val all = form.copy(share = EventShare(reason = true, provider = true, place = true, notes = true))
        assertEquals(
            listOf("Synthetic check-up", "Example Clinic", "With: Dr. Example", "Bring the synthetic test results."),
            AppointmentForms.preview(all, labels),
        )
        assertEquals("Own", AppointmentForms.preview(all.copy(share = all.share.copy(ownTitle = "Own")), labels).first())
    }

    @Test
    fun theFormSharesEachFieldAndTheOwnTitleIsChecked() {
        var state: AppointmentEditUiState = AppointmentEditReducer.reduce(
            AppointmentEditUiState.Loading,
            AppointmentEditResult.Loaded(AppointmentForms.of(AppointmentSamples.upcoming), "Europe/Lisbon"),
        )
        for (field in ShareField.entries) state = AppointmentEditReducer.reduce(state, AppointmentEditEvent.SetShare(field, true))
        val share = (state as AppointmentEditUiState.Editing).form.share
        assertEquals(EventShare(reason = true, provider = true, place = true, notes = true), share)
        state = AppointmentEditReducer.reduce(state, AppointmentEditEvent.SetOwnTitle("x".repeat(121)))
        assertTrue(com.pirlruc.medsilo.domain.appointment.AppointmentIssue.OWN_TITLE_INVALID in (state as AppointmentEditUiState.Editing).issues)
        state = AppointmentEditReducer.reduce(state, AppointmentEditEvent.SetShare(ShareField.NOTES, false))
        assertFalse((state as AppointmentEditUiState.Editing).form.share.notes)
        assertSame(state, AppointmentEditReducer.reduce(state, AppointmentEditEvent.CalendarContinue))
        assertSame(state, AppointmentEditReducer.reduce(state, AppointmentEditResult.CheckDone))
    }

    @Test
    fun theCalendarCheckLeavesOnceAndIgnoresTheRest() {
        val warning = CalendarWarnings.of(CalendarWork.UPDATE, AppointmentSamples.upcoming, labels, CalendarSettingView(), false)
        val check = AppointmentEditUiState.CalendarCheck("id", warning)
        assertSame(check, AppointmentEditReducer.reduce(check, AppointmentEditResult.CheckDone))
        val busy = AppointmentEditReducer.reduce(check, AppointmentEditEvent.CalendarContinue)
        assertEquals(check.copy(busy = true), busy)
        assertSame(busy, AppointmentEditReducer.reduce(busy, AppointmentEditEvent.CalendarCancel))
        assertEquals(AppointmentEditUiState.Saved("id", false), AppointmentEditReducer.reduce(busy, AppointmentEditResult.CheckDone))
        assertEquals(AppointmentEditUiState.Saved("id", false), AppointmentEditReducer.reduce(check, AppointmentEditEvent.CalendarCancel))
        val editing = AppointmentEditReducer.reduce(
            AppointmentEditUiState.Loading,
            AppointmentEditResult.Loaded(AppointmentForms.of(AppointmentSamples.upcoming), "Europe/Lisbon"),
        )
        val saving = AppointmentEditReducer.reduce(editing, AppointmentEditEvent.Save)
        assertEquals(
            check,
            AppointmentEditReducer.reduce(saving, AppointmentEditResult.SaveDone(AppointmentSaveResult.Saved("id", 2), warning)),
        )
    }

    // Panel reducer

    private val panelActions: Arb<CalendarPanelAction> = Arb.choice(
        Arb.element(CalendarWork.entries).map { CalendarPanelEvent.Ask(it) },
        Arb.element(CalendarPanelEvent.Continue, CalendarPanelEvent.CancelWarning, CalendarPanelEvent.DismissNote),
        Arb.boolean().map { CalendarPanelEvent.Launched(it) },
        Arb.element(CalendarWork.entries).map {
            CalendarPanelResult.ShowWarning(CalendarWarnings.of(it, AppointmentSamples.upcoming, labels, CalendarSettingView(), false))
        },
        Arb.element(CalendarWork.entries).map { CalendarPanelResult.Started(it) },
        Arb.element(CalendarLaunch.HandOff(AppointmentSamples.upcoming, AppointmentSamples.upcoming.let { com.pirlruc.medsilo.domain.appointment.EventText.of(it, labels) }))
            .map { CalendarPanelResult.Launch(it) },
        Arb.element(CalendarWork.entries).map { CalendarPanelResult.Done(it, CalendarOutcome.Done) },
        Arb.element(Kind.entries).map { CalendarPanelResult.Loaded(CalendarSection(it), false, CalendarSettingView()) },
    )

    @Test
    fun anyPanelSequenceStartsWorkOnlyAfterAWarningAndNeverShowsAWarningWhileWorking() {
        runBlocking {
            checkAll(400, Arb.list(panelActions, 0..30)) { sequence ->
                var panel = CalendarPanel()
                for (action in sequence) {
                    val before = panel
                    panel = CalendarPanelReducer.reduce(panel, action)
                    if (before.working == null && panel.working != null && action == CalendarPanelEvent.Continue) {
                        assertEquals(before.warning?.work, panel.working)
                    }
                    if (before.working != null && action is CalendarPanelResult.ShowWarning) assertSame(before, panel)
                    if (action is CalendarPanelResult.Done) assertNull(panel.working)
                }
            }
        }
    }

    @Test
    fun aLaunchAnswerWithoutALaunchChangesNothing() {
        val panel = CalendarPanel()
        assertSame(panel, CalendarPanelReducer.reduce(panel, CalendarPanelEvent.Launched(true)))
        assertSame(panel, CalendarPanelReducer.reduce(panel, CalendarPanelEvent.Continue))
        val working = CalendarPanel(working = CalendarWork.ADD)
        assertSame(working, CalendarPanelReducer.reduce(working, CalendarPanelResult.Started(CalendarWork.REMOVE)))
    }

    // Mapping

    @Test
    fun writerResultsMapToOutcomesAndDeletes() {
        val gate = DirectGate.ACCESS_OFF
        val failed = CalendarResult.Failed(CalendarPortException.Kind.FAILED)
        assertEquals(CalendarOutcome.Done, WriterCalendar.outcomeOf(CalendarResult.Done))
        assertEquals(CalendarOutcome.Done, WriterCalendar.outcomeOf(CalendarResult.Deleted(1)))
        assertEquals(CalendarOutcome.Removed(1, 0), WriterCalendar.outcomeOf(CalendarResult.Removed(1, 0)))
        assertEquals(CalendarOutcome.NotReady(gate), WriterCalendar.outcomeOf(CalendarResult.NotReady(gate)))
        assertEquals(CalendarOutcome.NeedsConfirmation, WriterCalendar.outcomeOf(CalendarResult.NeedsConfirmation))
        assertEquals(CalendarOutcome.NotFound, WriterCalendar.outcomeOf(CalendarResult.NotFound))
        assertEquals(CalendarOutcome.Busy, WriterCalendar.outcomeOf(CalendarResult.Busy))
        assertEquals(CalendarOutcome.Busy, WriterCalendar.outcomeOf(CalendarResult.Quiesced))
        assertEquals(CalendarOutcome.Failed, WriterCalendar.outcomeOf(failed))
        assertEquals(CalendarOutcome.Locked, WriterCalendar.outcomeOf(CalendarResult.Locked))
        assertEquals(DeleteOutcome.DELETED, WriterCalendar.deleteOf(CalendarResult.Deleted(0)))
        assertEquals(DeleteOutcome.MISSING, WriterCalendar.deleteOf(CalendarResult.NotFound))
        assertEquals(DeleteOutcome.CALENDAR_BLOCKED, WriterCalendar.deleteOf(CalendarResult.NotReady(gate)))
        assertEquals(DeleteOutcome.CALENDAR_BLOCKED, WriterCalendar.deleteOf(failed))
        assertEquals(DeleteOutcome.CALENDAR_BLOCKED, WriterCalendar.deleteOf(CalendarResult.Removed(0, 1)))
        assertEquals(DeleteOutcome.NOT_DONE, WriterCalendar.deleteOf(CalendarResult.Busy))
        assertEquals(DeleteOutcome.NOT_DONE, WriterCalendar.deleteOf(CalendarResult.Locked))
    }

    @Test
    fun theSettingAndCalendarsReadAsTheScreensShowThem() {
        assertEquals(CalendarSettingView(), WriterCalendar.viewOf(null))
        val local = CalendarSettingEntity(directEnabled = true, calendarId = 3, accountType = "LOCAL", accountName = "s", ownerAccount = "s", calendarName = "n", calendarDisplayName = "Phone")
        val view = WriterCalendar.viewOf(local)
        assertEquals(CalendarSettingView(true, 3, "Phone", "s", true, CalendarFingerprint.of("LOCAL", "s", "s", "n")), view)
        assertFalse(WriterCalendar.viewOf(local.copy(accountType = "com.example")).onPhoneOnly)
        val info = CalendarInfo(3, "LOCAL", "s", "s", "n", "Phone")
        assertEquals(CalendarChoice(3, "Phone", "s", true, view.fingerprint!!), WriterCalendar.choiceOf(info))
    }

    @Test
    fun theReportAndThePermissionRowReadTheirParts() {
        assertFalse(RemoveAllReport(3, 0, 0, 0).hasProblems)
        assertTrue(RemoveAllReport(0, 1, 0, 0).hasProblems)
        assertTrue(RemoveAllReport(0, 0, 1, 0).hasProblems)
        assertTrue(RemoveAllReport(0, 0, 0, 1).hasProblems)
        assertTrue(RemoveAllReport(0, 0, 0, 0, updatesOff = 1).hasProblems)
        assertEquals(PermissionAsk.ON, FakeCalendarAccess(granted = true).ask())
        assertEquals(PermissionAsk.BLOCKED, FakeCalendarAccess().apply { denials = 2 }.ask())
    }

    @Test
    fun aRowShowsItsBadgesInOrderAndAPlainPlannedRowShowsNone() {
        val zone = AppointmentSamples.LISBON
        val content = AppointmentListContent(
            com.pirlruc.medsilo.domain.appointment.AppointmentBuckets.split(emptyList(), AppointmentSamples.NOW, zone),
            setOf(AppointmentSamples.CANCELLED_ID),
            zone,
            mapOf(AppointmentSamples.CANCELLED_ID to CalendarBadge.GONE),
        )
        assertEquals(emptyList<ListBadge>(), ListBadges.of(AppointmentSamples.upcoming, content))
        assertEquals(
            listOf(ListBadge.CANCELLED, ListBadge.VISIT, ListBadge.GONE_FROM_CALENDAR),
            ListBadges.of(AppointmentSamples.cancelled, content),
        )
        assertEquals(listOf(ListBadge.OTHER_ZONE), ListBadges.of(AppointmentSamples.otherZone, content))
        val each = CalendarBadge.entries.map { badge ->
            ListBadges.of(AppointmentSamples.upcoming, content.copy(calendar = mapOf(AppointmentSamples.UPCOMING_ID to badge))).single()
        }
        assertEquals(
            listOf(ListBadge.IN_CALENDAR, ListBadge.OPENED_IN_CALENDAR_APP, ListBadge.GONE_FROM_CALENDAR, ListBadge.CHANGED_IN_CALENDAR, ListBadge.IN_CALENDAR),
            each,
        )
        assertEquals(ListBadge.entries.size, ListBadge.entries.map(ListBadges::text).size)
        assertEquals(R.string.cal_badge_changed, ListBadges.text(ListBadge.CHANGED_IN_CALENDAR))
        assertTrue(ListBadge.CANCELLED.error)
        assertFalse(ListBadge.IN_CALENDAR.error)
    }
}
