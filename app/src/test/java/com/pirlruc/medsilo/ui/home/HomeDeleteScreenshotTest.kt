package com.pirlruc.medsilo.ui.home

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.calendar.CleanupReport
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for deleting a person on home (MS-050-T2a-2 UI): the confirmation, the calendar report of a delete
 * that left events behind, the report of a delete whose time ran out (D10a), "Delete not finished; try again", and a
 * delete that failed. Synthetic names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class HomeDeleteScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val people = listOf(PersonRegistry.owner(), PersonRecord("0000000000000001", "x", "Synthetic Person"))

    /** Every count of the report but removed, which needs no line: failed, not reached, extra copies, skipped, handed off. */
    private val report = CleanupReport(removed = 3, failed = 1, notReached = 2, extraCopies = 2, skipped = 1, handedOff = 1)

    private fun snap(name: String, state: HomeUiState, dark: Boolean = false, fontScale: Float = 1f, before: () -> Unit = {}) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MedsiloTheme(darkTheme = dark) { Home(state) }
            }
        }
        before()
        compose.onRoot().captureRoboImage("$name.png")
    }

    @Composable
    private fun Home(state: HomeUiState) = HomeScreen(state, {}, {}, {})

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun askToDelete() {
        compose.onAllNodesWithText(text(R.string.home_delete)).onFirst().performClick()
        compose.waitForIdle()
    }

    private val listed = HomeUiState(people, PersonRegistry.DEFAULT_ID)
    private val reported = listed.copy(calendarReport = report)

    private fun timedOut(report: CleanupReport) = listed.copy(calendarReport = report)

    private val notReachedOne = timedOut(CleanupReport(notReached = 1))
    private val notReachedMany = timedOut(CleanupReport(removed = 1, notReached = 3))
    private val unchecked = timedOut(CleanupReport(unchecked = true))

    /** A delete whose time ran out halfway: one event removed, one the calendar refused, two not reached. */
    private val timedOutHalfway = timedOut(CleanupReport(removed = 1, failed = 1, notReached = 2))

    @Test
    fun confirm() = snap("home_delete_confirm", listed, before = ::askToDelete)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun confirmPt() = snap("home_delete_confirm_pt", listed, before = ::askToDelete)

    @Test
    fun calendarReport() = snap("home_delete_calendar_report", reported)

    @Test
    fun calendarReportDark() = snap("home_delete_calendar_report_dark", reported, dark = true)

    @Test
    fun calendarReportLargeFont() = snap("home_delete_calendar_report_large_font", reported, fontScale = 2f)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun calendarReportPt() = snap("home_delete_calendar_report_pt", reported)

    @Test
    fun notReachedOne() = snap("home_delete_not_reached_one", notReachedOne)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun notReachedOnePt() = snap("home_delete_not_reached_one_pt", notReachedOne)

    @Test
    fun notReachedMany() = snap("home_delete_not_reached_many", notReachedMany)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun notReachedManyPt() = snap("home_delete_not_reached_many_pt", notReachedMany)

    @Test
    fun unchecked() = snap("home_delete_unchecked", unchecked)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun uncheckedPt() = snap("home_delete_unchecked_pt", unchecked)

    @Test
    fun uncheckedDark() = snap("home_delete_unchecked_dark", unchecked, dark = true)

    @Test
    fun uncheckedLargeFont() = snap("home_delete_unchecked_large_font", unchecked, fontScale = 2f)

    @Test
    fun timedOutHalfway() = snap("home_delete_timed_out_halfway", timedOutHalfway)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun timedOutHalfwayPt() = snap("home_delete_timed_out_halfway_pt", timedOutHalfway)

    /** Events the delete could not confirm: two waiting for the calendar's sync, one that came back. */
    private val cannotCheck = timedOut(CleanupReport(removed = 1, waiting = 2, stillThere = 1))

    @Test
    fun cannotCheck() = snap("home_delete_cannot_check", cannotCheck)

    @Test
    @Config(qualifiers = "pt-rPT-w360dp-h740dp-xhdpi")
    fun cannotCheckPt() = snap("home_delete_cannot_check_pt", cannotCheck)

    @Test
    fun cannotCheckDark() = snap("home_delete_cannot_check_dark", cannotCheck, dark = true)

    @Test
    fun cannotCheckLargeFont() = snap("home_delete_cannot_check_large_font", cannotCheck, fontScale = 2f)

    @Test
    fun notFinished() = snap("home_delete_not_finished", listed.copy(deleteNotFinished = true))

    @Test
    fun failed() = snap("home_delete_failed", listed.copy(deleteFailed = true))
}
