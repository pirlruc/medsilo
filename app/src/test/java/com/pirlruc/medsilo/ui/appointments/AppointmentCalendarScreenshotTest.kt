package com.pirlruc.medsilo.ui.appointments

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentBuckets
import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.CalendarSection.Kind
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.appointment.Notices
import com.pirlruc.medsilo.domain.appointment.PermissionAsk
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.domain.export.ExportDestination
import com.pirlruc.medsilo.domain.export.PlainExportWarning
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for the calendar parts of the appointment screens (MS-050-T2b): every state of the detail's
 * calendar section, the "leaves encryption" warning for each destination, the share opt-ins with their preview, the
 * delete-anyway and cancel dialogs, and the calendar settings. Dark, Portuguese and 200% font for each family.
 * Synthetic data only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class AppointmentCalendarScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val labels = EventLabels("Appointment", "With:")

    /** Midday UTC, so the opened-on day is the same in every zone a test machine may run in. */
    private val openedAt = Instant.parse("2026-12-14T12:00:00Z").toEpochMilli()

    private fun setUp(dark: Boolean, fontScale: Float, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MedsiloTheme(darkTheme = dark) { content() }
            }
        }
    }

    private fun snap(name: String, dark: Boolean = false, fontScale: Float = 1f, content: @Composable () -> Unit) {
        setUp(dark, fontScale, content)
        compose.onRoot().captureRoboImage("$name.png")
    }

    // Detail calendar section, captured on its own so each state is one small image.

    private fun section(
        name: String,
        section: CalendarSection,
        direct: Boolean = false,
        appointment: Appointment = AppointmentSamples.upcoming,
        note: CalendarNote? = null,
        working: CalendarWork? = null,
        dark: Boolean = false,
        fontScale: Float = 1f,
    ) {
        val view = AppointmentView(appointment, null, false, false)
        val panel = CalendarPanel(section, direct, note = note, working = working)
        setUp(dark, fontScale) {
            Surface(Modifier.fillMaxWidth().testTag(GOLDEN)) {
                Column(Modifier.padding(16.dp)) { AppointmentCalendarSection(view, panel, {}, {}) }
            }
        }
        compose.onNodeWithTag(GOLDEN).captureRoboImage("$name.png")
    }

    private val allNotices = Notices.CHANGED_IN_CALENDAR or Notices.ZONE_RULES_CHANGED or Notices.EXTRA_COPY
    private val linkedWithEverything = CalendarSection(Kind.LINKED, notices = allNotices, updateWaiting = true)
    private val copiesLeft = CalendarNote(CalendarNote.Kind.COPIES_LEFT, 2)

    @Test
    fun sectionNotAdded() = section("calendar_section_not_added", CalendarSection(Kind.NOT_ADDED))

    @Test
    fun sectionNotAddedDirect() = section("calendar_section_not_added_direct", CalendarSection(Kind.NOT_ADDED), direct = true)

    @Test
    fun sectionOpened() = section("calendar_section_opened", CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = openedAt))

    @Test
    fun sectionPending() = section("calendar_section_pending", CalendarSection(Kind.PENDING), direct = true)

    @Test
    fun sectionConfirmText() = section("calendar_section_confirm_text", CalendarSection(Kind.CONFIRM_TEXT), direct = true)

    @Test
    fun sectionLinked() = section("calendar_section_linked", CalendarSection(Kind.LINKED), direct = true)

    @Test
    fun sectionNotUpdated() = section("calendar_section_not_updated", CalendarSection(Kind.LINKED, updateWaiting = true), direct = true)

    @Test
    fun sectionChangedInCalendar() = section(
        "calendar_section_changed",
        CalendarSection(Kind.LINKED, notices = Notices.CHANGED_IN_CALENDAR),
        direct = true,
    )

    @Test
    fun sectionZoneRules() = section("calendar_section_zone", CalendarSection(Kind.LINKED, notices = Notices.ZONE_RULES_CHANGED), direct = true)

    @Test
    fun sectionExtraCopy() = section("calendar_section_extra_copy", CalendarSection(Kind.LINKED, notices = Notices.EXTRA_COPY), direct = true)

    @Test
    fun sectionEverything() = section("calendar_section_everything", linkedWithEverything, direct = true, note = copiesLeft)

    @Test
    fun sectionEverythingDark() = section("calendar_section_everything_dark", linkedWithEverything, direct = true, note = copiesLeft, dark = true)

    @Test
    fun sectionEverythingLargeFont() = section(
        "calendar_section_everything_large_font",
        linkedWithEverything,
        direct = true,
        note = copiesLeft,
        fontScale = 2f,
    )

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun sectionEverythingPortuguese() = section("calendar_section_everything_pt", linkedWithEverything, direct = true, note = copiesLeft)

    private val stillThere = CalendarSection(Kind.STILL_IN_CALENDAR, holdsEvent = true, eventId = 42, canRetry = true)

    @Test
    fun sectionStillThere() = section("calendar_section_still_there", stillThere, direct = true)

    @Test
    fun sectionStillThereDark() = section("calendar_section_still_there_dark", stillThere, direct = true, dark = true)

    @Test
    fun sectionStillThereLargeFont() = section("calendar_section_still_there_large_font", stillThere, direct = true, fontScale = 2f)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun sectionStillTherePortuguese() = section("calendar_section_still_there_pt", stillThere, direct = true)

    /** No id was ever read and the gate is closed: no button, and where to delete it instead. */
    @Test
    fun sectionStillThereWithoutId() = section(
        "calendar_section_still_there_no_id",
        stillThere.copy(eventId = null, canRetry = false),
        note = CalendarNote(CalendarNote.Kind.REMOVE_FIRST),
    )

    @Test
    fun sectionRemoving() = section(
        "calendar_section_removing",
        CalendarSection(Kind.PENDING, removing = true),
        direct = true,
        note = CalendarNote(CalendarNote.Kind.WAITING_FOR_SYNC),
    )

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun sectionRemovingPortuguese() = section(
        "calendar_section_removing_pt",
        CalendarSection(Kind.PENDING, removing = true),
        direct = true,
        note = CalendarNote(CalendarNote.Kind.WAITING_FOR_SYNC),
    )

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun sectionGonePortuguese() = section("calendar_section_gone_pt", CalendarSection(Kind.GONE), direct = true)

    @Test
    fun sectionGoneDirect() = section("calendar_section_gone_direct", CalendarSection(Kind.GONE), direct = true)

    @Test
    fun sectionGoneHandOff() = section("calendar_section_gone_hand_off", CalendarSection(Kind.GONE))

    @Test
    fun sectionAccessOff() = section(
        "calendar_section_access_off",
        CalendarSection(Kind.ACCESS_OFF, notices = Notices.ACCESS_OFF, holdsEvent = true),
    )

    @Test
    fun sectionDirectOffWithEvent() = section("calendar_section_direct_off_event", CalendarSection(Kind.DIRECT_OFF, holdsEvent = true))

    @Test
    fun sectionNoProvider() = section("calendar_section_no_provider", CalendarSection(Kind.NO_PROVIDER))

    @Test
    fun sectionChooseCalendar() = section("calendar_section_choose_calendar", CalendarSection(Kind.CHOOSE_CALENDAR, holdsEvent = true))

    @Test
    fun sectionWorking() = section("calendar_section_working", CalendarSection(Kind.NOT_ADDED), direct = true, working = CalendarWork.ADD)

    @Test
    fun sectionNote() = section(
        "calendar_section_note",
        CalendarSection(Kind.NOT_ADDED),
        note = CalendarNote(CalendarNote.Kind.NO_CALENDAR_APP),
    )

    @Test
    fun sectionCancelled() = section(
        "calendar_section_cancelled",
        CalendarSection(Kind.LINKED, updateWaiting = true),
        direct = true,
        appointment = AppointmentSamples.cancelled,
    )

    // The detail with its section and dialogs

    private fun detail(shown: AppointmentDetailUiState.Shown) = @Composable {
        AppointmentDetailScreen(shown, {}, AppointmentDetailNavigation({}, {}, {}, {}))
    }

    private fun shown(panel: CalendarPanel = CalendarPanel(CalendarSection(Kind.LINKED), true), confirm: DetailConfirm? = null) = AppointmentDetailUiState.Shown(AppointmentView(AppointmentSamples.upcoming, null, false, false), confirm, calendar = panel)

    @Test
    @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    fun detailWithCalendar() = snap("appointment_detail_calendar_linked", content = detail(shown()))

    @Test
    fun detailDeleteAnyway() = snap("appointment_detail_delete_anyway", content = detail(shown(confirm = DetailConfirm.DELETE_ANYWAY)))

    @Test
    fun detailCancelRemovesTheEvent() = snap("appointment_detail_cancel_remove", content = detail(shown(confirm = DetailConfirm.CANCEL)))

    @Test
    fun detailCancelHandedOff() = snap(
        "appointment_detail_cancel_handed_off",
        content = detail(shown(CalendarPanel(CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = openedAt)), DetailConfirm.CANCEL)),
    )

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun detailCancelHandedOffPortuguese() = snap(
        "appointment_detail_cancel_handed_off_pt",
        content = detail(shown(CalendarPanel(CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = openedAt)), DetailConfirm.CANCEL)),
    )

    // The "leaves encryption" warning

    private val setting = CalendarSettingView(true, 7, "Synthetic", "synthetic@example.invalid", false, "fp-synthetic")

    private fun warned(work: CalendarWork, appointment: Appointment = AppointmentSamples.upcoming, second: Boolean = false) = detail(shown(CalendarPanel(CalendarSection(Kind.NOT_ADDED), true, setting, CalendarWarnings.of(work, appointment, labels, setting, second))))

    private val everything = AppointmentSamples.upcoming.copy(
        share = EventShare(reason = true, provider = true, place = true, notes = true),
        reminder = ReminderChoice.ONE_DAY,
    )

    @Test
    fun warningHandOff() = snap("calendar_warning_hand_off", content = warned(CalendarWork.HAND_OFF))

    @Test
    fun warningHandOffSecondEvent() = snap("calendar_warning_hand_off_second", content = warned(CalendarWork.HAND_OFF, second = true))

    @Test
    fun warningDirect() = snap("calendar_warning_direct", content = warned(CalendarWork.ADD))

    @Test
    fun warningDirectSecondEvent() = snap("calendar_warning_direct_second", content = warned(CalendarWork.ADD, second = true))

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun warningDirectSecondEventPortuguese() = snap("calendar_warning_direct_second_pt", content = warned(CalendarWork.ADD, second = true))

    @Test
    fun warningAddAgain() = snap(
        "calendar_warning_add_again",
        content = detail(
            shown(
                CalendarPanel(
                    CalendarSection(Kind.GONE),
                    true,
                    setting,
                    CalendarWarnings.of(CalendarWork.ADD, AppointmentSamples.upcoming, labels, setting, false, eventGone = true),
                ),
            ),
        ),
    )

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun warningAddAgainPortuguese() = snap(
        "calendar_warning_add_again_pt",
        content = detail(
            shown(
                CalendarPanel(
                    CalendarSection(Kind.GONE),
                    true,
                    setting,
                    CalendarWarnings.of(CalendarWork.ADD, AppointmentSamples.upcoming, labels, setting, false, eventGone = true),
                ),
            ),
        ),
    )

    @Test
    fun warningDirectEverything() = snap("calendar_warning_direct_everything", content = warned(CalendarWork.ADD, everything))

    @Test
    fun warningDirectDark() = snap("calendar_warning_direct_dark", dark = true, content = warned(CalendarWork.ADD, everything))

    @Test
    fun warningDirectLargeFont() = snap("calendar_warning_direct_large_font", fontScale = 2f, content = warned(CalendarWork.ADD, everything))

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun warningDirectPortuguese() = snap("calendar_warning_direct_pt", content = warned(CalendarWork.ADD, everything))

    @Test
    fun warningShare() = snap("calendar_warning_share", content = warned(CalendarWork.SHARE, everything))

    @Test
    fun warningWithoutPreview() {
        val text = EventText.of(AppointmentSamples.upcoming, labels)
        val warning = CalendarWarning(CalendarWork.SHARE, PlainExportWarning(ExportDestination.SHARE, null), text)
        snap("calendar_warning_summary", content = detail(shown(CalendarPanel(CalendarSection(Kind.NOT_ADDED), warning = warning))))
    }

    // Edit: the share opt-ins and their live preview, on a tall window so the whole form shows.

    private fun editing(appointment: Appointment, direct: Boolean): AppointmentEditUiState.Editing {
        val form = AppointmentForms.of(appointment)
        return AppointmentEditUiState.Editing(form, AppointmentForms.issues(form), AppointmentForms.note(form), AppointmentSamples.LISBON.id, direct)
    }

    private fun edit(state: AppointmentEditUiState) = @Composable { AppointmentEditScreen(state, false, {}, {}) }

    private val sharing = edit(editing(everything.copy(share = everything.share.copy(ownTitle = "Synthetic visit")), direct = true))

    @Test
    @Config(qualifiers = "w360dp-h1500dp-xhdpi")
    fun editDefaultShare() = snap("appointment_edit_share_default", content = edit(editing(AppointmentSamples.upcoming, direct = false)))

    @Test
    @Config(qualifiers = "w360dp-h1500dp-xhdpi")
    fun editEverythingShared() = snap("appointment_edit_share_everything", content = sharing)

    @Test
    @Config(qualifiers = "w360dp-h1500dp-xhdpi")
    fun editSharedDark() = snap("appointment_edit_share_dark", dark = true, content = sharing)

    @Test
    @Config(qualifiers = "w360dp-h2400dp-xhdpi")
    fun editSharedLargeFont() = snap("appointment_edit_share_large_font", fontScale = 2f, content = sharing)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h1500dp-xhdpi")
    fun editSharedPortuguese() = snap("appointment_edit_share_pt", content = sharing)

    @Test
    fun editTextCheck() {
        val warning = CalendarWarnings.of(CalendarWork.UPDATE, everything, labels, setting, false)
        snap("appointment_edit_text_check", content = edit(AppointmentEditUiState.CalendarCheck(AppointmentSamples.UPCOMING_ID, warning)))
    }

    // List: one row per calendar badge, with cancelled and visit-recorded rows beside them.

    private val listBadges = @Composable {
        val zone = AppointmentSamples.LISBON
        val rows = listOf(
            AppointmentSamples.upcoming,
            AppointmentSamples.allDay,
            AppointmentSamples.cancelled,
            AppointmentSamples.otherZone,
            AppointmentSamples.past,
        )
        val content = AppointmentListContent(
            AppointmentBuckets.split(rows, AppointmentSamples.NOW, zone),
            setOf(AppointmentSamples.PAST_ID),
            zone,
            mapOf(
                AppointmentSamples.UPCOMING_ID to CalendarBadge.IN_CALENDAR,
                AppointmentSamples.ALL_DAY_ID to CalendarBadge.OPENED_IN_CALENDAR_APP,
                AppointmentSamples.CANCELLED_ID to CalendarBadge.GONE,
                AppointmentSamples.OTHER_ZONE_ID to CalendarBadge.CHANGED_IN_CALENDAR,
                AppointmentSamples.PAST_ID to CalendarBadge.STILL_IN_CALENDAR,
            ),
        )
        AppointmentListScreen(AppointmentListUiState.Open(content = Load.Ready(content)), {}, AppointmentListNavigation({}, {}, {}))
    }

    // List: the banner for events of deleted appointments. Times are in UTC so every test machine draws the same.

    private val leftoverBanner = @Composable {
        val zone = AppointmentSamples.LISBON
        val content = AppointmentListContent(AppointmentBuckets.split(listOf(AppointmentSamples.upcoming), AppointmentSamples.NOW, zone), emptySet(), zone)
        val banner = LeftoverBanner(
            listOf(
                LeftoverView("uid-1", 42, Instant.parse("2026-12-20T10:30:00Z").toEpochMilli(), false, "UTC", stillThere = true),
                LeftoverView("uid-2", 43, Instant.parse("2026-12-22T00:00:00Z").toEpochMilli(), true, "UTC", stillThere = false),
                LeftoverView("uid-3", null, null, false, null, stillThere = true),
            ),
            note = CalendarNote(CalendarNote.Kind.CAME_BACK),
        )
        AppointmentListScreen(AppointmentListUiState.Open(content = Load.Ready(content), leftovers = banner), {}, AppointmentListNavigation({}, {}, {}))
    }

    @Test
    @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    fun listLeftovers() = snap("appointments_list_leftovers", content = leftoverBanner)

    @Test
    @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    fun listLeftoversDark() = snap("appointments_list_leftovers_dark", dark = true, content = leftoverBanner)

    @Test
    @Config(qualifiers = "w360dp-h2400dp-xhdpi")
    fun listLeftoversLargeFont() = snap("appointments_list_leftovers_large_font", fontScale = 2f, content = leftoverBanner)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h1100dp-xhdpi")
    fun listLeftoversPortuguese() = snap("appointments_list_leftovers_pt", content = leftoverBanner)

    @Test
    @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    fun listLeftoverWorking() = snap(
        "appointments_list_leftover_working",
        content = @Composable {
            val zone = AppointmentSamples.LISBON
            val content = AppointmentListContent(AppointmentBuckets.split(emptyList(), AppointmentSamples.NOW, zone), emptySet(), zone)
            val one = LeftoverView("uid-1", 42, Instant.parse("2026-12-20T10:30:00Z").toEpochMilli(), false, "UTC", stillThere = true)
            AppointmentListScreen(
                AppointmentListUiState.Open(content = Load.Ready(content), leftovers = LeftoverBanner(listOf(one), working = "uid-1")),
                {},
                AppointmentListNavigation({}, {}, {}),
            )
        },
    )

    @Test
    @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    fun listCalendarBadges() = snap("appointments_list_calendar_badges", content = listBadges)

    @Test
    @Config(qualifiers = "w360dp-h1100dp-xhdpi")
    fun listCalendarBadgesDark() = snap("appointments_list_calendar_badges_dark", dark = true, content = listBadges)

    @Test
    @Config(qualifiers = "w360dp-h2000dp-xhdpi")
    fun listCalendarBadgesLargeFont() = snap("appointments_list_calendar_badges_large_font", fontScale = 2f, content = listBadges)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h1100dp-xhdpi")
    fun listCalendarBadgesPortuguese() = snap("appointments_list_calendar_badges_pt", content = listBadges)

    // Calendar settings

    private val calendars = listOf(FakeAppointmentCalendar.SYNTHETIC, FakeAppointmentCalendar.LOCAL)
    private val listed = CalendarSettingsUiState.Shown(setting, PermissionAsk.ON, 36, available = true, calendars = calendars)
    private val off = CalendarSettingsUiState.Shown(CalendarSettingView(), PermissionAsk.ASK, 36)

    private fun settings(state: CalendarSettingsUiState) = @Composable { CalendarSettingsScreen(state, {}, {}) }

    @Test
    fun settingsOff() = snap("calendar_settings_off", content = settings(off))

    @Test
    fun settingsAsking() = snap("calendar_settings_asking", content = settings(off.copy(busy = SettingsBusy.ASKING)))

    @Test
    fun settingsBlocked() = snap("calendar_settings_blocked", content = settings(off.copy(access = PermissionAsk.BLOCKED)))

    @Test
    fun settingsAccessOff() = snap("calendar_settings_access_off", content = settings(off.copy(setting = setting)))

    @Test
    fun settingsNoStorage() = snap("calendar_settings_no_storage", content = settings(listed.copy(available = false, calendars = emptyList())))

    @Test
    fun settingsListing() = snap("calendar_settings_listing", content = settings(listed.copy(available = null, calendars = null)))

    @Test
    fun settingsNoCalendar() = snap("calendar_settings_none", content = settings(listed.copy(calendars = emptyList())))

    @Test
    fun settingsList() = snap("calendar_settings_list", content = settings(listed))

    @Test
    fun settingsListDark() = snap("calendar_settings_list_dark", dark = true, content = settings(listed))

    @Test
    @Config(qualifiers = "w360dp-h1400dp-xhdpi")
    fun settingsListLargeFont() = snap("calendar_settings_list_large_font", fontScale = 2f, content = settings(listed))

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun settingsListPortuguese() = snap("calendar_settings_list_pt", content = settings(listed))

    @Test
    fun settingsSelectedMissing() = snap(
        "calendar_settings_missing",
        content = settings(listed.copy(calendars = listOf(FakeAppointmentCalendar.LOCAL))),
    )

    @Test
    fun settingsFailed() = snap("calendar_settings_failed", content = settings(listed.copy(failed = true)))

    @Test
    fun settingsRemoving() = snap("calendar_settings_removing", content = settings(off.copy(busy = SettingsBusy.REMOVING)))

    @Test
    fun settingsReport() = snap("calendar_settings_report", content = settings(off.copy(report = RemoveAllReport(3, 1, 2, 1))))

    @Test
    fun settingsReportSync() = snap(
        "calendar_settings_report_sync",
        content = settings(off.copy(report = RemoveAllReport(1, 0, 0, 0, waiting = 2, stillThere = 1))),
    )

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun settingsReportSyncPortuguese() = snap(
        "calendar_settings_report_sync_pt",
        content = settings(off.copy(report = RemoveAllReport(1, 0, 0, 0, waiting = 2, stillThere = 1))),
    )

    @Test
    fun settingsNothingRemoved() = snap("calendar_settings_report_empty", content = settings(off.copy(report = RemoveAllReport(0, 0, 0, 0))))

    @Test
    fun settingsRemoveAllDialog() = snap("calendar_settings_remove_dialog", content = settings(off.copy(dialog = SettingsDialog.REMOVE_ALL)))

    @Test
    fun settingsRevokeDialog() = snap("calendar_settings_revoke_dialog", content = settings(off.copy(dialog = SettingsDialog.TURNED_OFF)))

    @Test
    fun settingsOpenSettingsDialog() = snap(
        "calendar_settings_open_dialog",
        content = settings(off.copy(sdk = 30, dialog = SettingsDialog.TURNED_OFF)),
    )

    @Test
    fun settingsLoading() = snap("calendar_settings_loading", content = settings(CalendarSettingsUiState.Loading))

    @Test
    fun settingsClosed() = snap("calendar_settings_closed", content = settings(CalendarSettingsUiState.Closed))

    private companion object {
        const val GOLDEN = "golden"
    }
}
