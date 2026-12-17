package com.pirlruc.medsilo.ui.appointments

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentBuckets
import com.pirlruc.medsilo.domain.appointment.AppointmentIssue
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for the appointment screens, one per row of the design's state table (8.3) that MS-050-T1b
 * builds, plus dark, Portuguese and 200% font for each screen family. The calendar states (link states, notices, the
 * warning, opt-ins with preview) are T2b's. Synthetic data only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class AppointmentScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val zone = AppointmentSamples.LISBON

    private fun snap(name: String, dark: Boolean = false, fontScale: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MedsiloTheme(darkTheme = dark) { content() }
            }
        }
        compose.onRoot().captureRoboImage("$name.png")
    }

    // List

    private fun contentOf(vararg appointments: Appointment, linked: Set<String> = emptySet()) = AppointmentListContent(AppointmentBuckets.split(appointments.toList(), AppointmentSamples.NOW, zone), linked, zone)

    private val full = contentOf(
        AppointmentSamples.upcoming,
        AppointmentSamples.allDay,
        AppointmentSamples.cancelled,
        AppointmentSamples.otherZone,
        AppointmentSamples.past,
        linked = setOf(AppointmentSamples.PAST_ID),
    )

    private fun list(state: AppointmentListUiState) = @Composable {
        AppointmentListScreen(state, {}, AppointmentListNavigation({}, {}, {}))
    }

    private val listFull = list(AppointmentListUiState.Open(content = Load.Ready(full)))

    @Test
    fun listContent() = snap("appointments_list_content", content = listFull)

    @Test
    fun listDark() = snap("appointments_list_dark", dark = true, content = listFull)

    @Test
    fun listLargeFont() = snap("appointments_list_large_font", fontScale = 2f, content = listFull)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun listPortuguese() = snap("appointments_list_pt", content = listFull)

    @Test
    fun listLoading() = snap("appointments_list_loading", content = list(AppointmentListUiState.Open()))

    @Test
    fun listEmpty() = snap("appointments_list_empty", content = list(AppointmentListUiState.Open(content = Load.Ready(contentOf()))))

    @Test
    fun listEmptyUpcoming() = snap(
        "appointments_list_empty_upcoming",
        content = list(AppointmentListUiState.Open(content = Load.Ready(contentOf(AppointmentSamples.past, linked = setOf(AppointmentSamples.PAST_ID))))),
    )

    @Test
    fun listEmptyPast() = snap(
        "appointments_list_empty_past",
        content = list(AppointmentListUiState.Open(content = Load.Ready(contentOf(AppointmentSamples.upcoming)))),
    )

    @Test
    fun listNoMatches() = snap(
        "appointments_list_no_matches",
        content = list(AppointmentListUiState.Open(query = "dentist", content = Load.Ready(contentOf()))),
    )

    @Test
    fun listError() = snap("appointments_list_error", content = list(AppointmentListUiState.Open(content = Load.Failed)))

    @Test
    fun listClosed() = snap("appointments_list_closed", content = list(AppointmentListUiState.Closed))

    // Detail

    private fun detail(state: AppointmentDetailUiState) = @Composable {
        AppointmentDetailScreen(state, {}, AppointmentDetailNavigation({}, {}, {}, {}))
    }

    private fun shown(appointment: Appointment, recordId: String? = null, past: Boolean = false, otherZone: Boolean = false) = detail(AppointmentDetailUiState.Shown(AppointmentView(appointment, recordId, past, otherZone)))

    private val timed = shown(AppointmentSamples.upcoming)

    @Test
    fun detailTimed() = snap("appointment_detail_timed", content = timed)

    @Test
    fun detailDark() = snap("appointment_detail_dark", dark = true, content = timed)

    @Test
    fun detailLargeFont() = snap("appointment_detail_large_font", fontScale = 2f, content = timed)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun detailPortuguese() = snap("appointment_detail_pt", content = timed)

    @Test
    fun detailAllDay() = snap("appointment_detail_all_day", content = shown(AppointmentSamples.allDay))

    @Test
    fun detailOtherZone() = snap("appointment_detail_other_zone", content = shown(AppointmentSamples.otherZone, otherZone = true))

    @Test
    fun detailCancelled() = snap("appointment_detail_cancelled", content = shown(AppointmentSamples.cancelled))

    @Test
    fun detailPastRecordVisit() = snap("appointment_detail_past_record_visit", content = shown(AppointmentSamples.past, past = true))

    @Test
    fun detailPastLinked() = snap("appointment_detail_past_linked", content = shown(AppointmentSamples.past, recordId = "r1", past = true))

    @Test
    fun detailCancelConfirm() = snap(
        "appointment_detail_cancel_confirm",
        content = detail(AppointmentDetailUiState.Shown(AppointmentView(AppointmentSamples.upcoming, null, false, false), DetailConfirm.CANCEL)),
    )

    @Test
    fun detailLoading() = snap("appointment_detail_loading", content = detail(AppointmentDetailUiState.Loading))

    @Test
    fun detailMissing() = snap("appointment_detail_missing", content = detail(AppointmentDetailUiState.Missing))

    @Test
    fun detailClosed() = snap("appointment_detail_closed", content = detail(AppointmentDetailUiState.Closed))

    // Edit

    private fun editing(form: AppointmentForm, directMode: Boolean = false) = AppointmentEditUiState.Editing(form, AppointmentForms.issues(form), AppointmentForms.note(form), zone.id, directMode)

    private fun edit(state: AppointmentEditUiState, isNew: Boolean = false) = @Composable {
        AppointmentEditScreen(state, isNew, {}, {})
    }

    private val blank = AppointmentForms.blank(AppointmentSamples.TODAY, zone)
    private val loaded = edit(editing(AppointmentForms.of(AppointmentSamples.upcoming)))

    @Test
    fun editNew() = snap("appointment_edit_new", content = edit(editing(blank), isNew = true))

    @Test
    fun editLoaded() = snap("appointment_edit_loaded", content = loaded)

    @Test
    fun editDark() = snap("appointment_edit_dark", dark = true, content = loaded)

    @Test
    fun editLargeFont() = snap("appointment_edit_large_font", fontScale = 2f, content = loaded)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun editPortuguese() = snap("appointment_edit_pt", content = loaded)

    @Test
    fun editIssues() {
        val form = blank.copy(duration = "2", reason = "x".repeat(201), showIssues = true)
        snap("appointment_edit_issues", content = edit(editing(form), isNew = true))
    }

    @Test
    fun editGap() {
        val form = blank.copy(dateEpochDay = LocalDate.of(2027, 3, 28).toEpochDay(), minuteOfDay = 90)
        snap("appointment_edit_gap", content = edit(editing(form), isNew = true))
    }

    @Test
    fun editOverlap() {
        val form = blank.copy(dateEpochDay = LocalDate.of(2027, 10, 31).toEpochDay(), minuteOfDay = 90)
        snap("appointment_edit_overlap", content = edit(editing(form), isNew = true))
    }

    @Test
    fun editAllDayOtherZone() = snap(
        "appointment_edit_all_day_other_zone",
        content = edit(editing(AppointmentForms.of(AppointmentSamples.otherZone).copy(allDay = true))),
    )

    @Test
    fun editReminder() = snap(
        "appointment_edit_reminder",
        content = edit(editing(AppointmentForms.of(AppointmentSamples.past).copy(reminder = ReminderChoice.ONE_HOUR, place = ""), directMode = true)),
    )

    @Test
    fun editSaving() = snap("appointment_edit_saving", content = edit(editing(AppointmentForms.of(AppointmentSamples.past)).copy(busy = true)))

    @Test
    fun editChanged() = snap(
        "appointment_edit_changed",
        content = edit(editing(AppointmentForms.of(AppointmentSamples.past)).copy(message = AppointmentMessage.CHANGED)),
    )

    @Test
    fun editRefusedZone() {
        val form = AppointmentForms.of(AppointmentSamples.past).copy(showIssues = true)
        val state = editing(form).copy(issues = setOf(AppointmentIssue.ZONE_INVALID))
        snap("appointment_edit_refused", content = edit(state))
    }

    @Test
    fun editClosed() = snap("appointment_edit_closed", content = edit(AppointmentEditUiState.Closed))
}
