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
 * that left events behind, "Delete not finished; try again", and a delete that failed. Synthetic names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class HomeDeleteScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val people = listOf(PersonRegistry.owner(), PersonRecord("0000000000000001", "x", "Synthetic Person"))

    /** Every count of the report but removed, which needs no line: failed, extra copies, skipped and handed off. */
    private val report = CleanupReport(removed = 3, failed = 1, extraCopies = 2, skipped = 1, handedOff = 1)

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
    fun notFinished() = snap("home_delete_not_finished", listed.copy(deleteNotFinished = true))

    @Test
    fun failed() = snap("home_delete_failed", listed.copy(deleteFailed = true))
}
