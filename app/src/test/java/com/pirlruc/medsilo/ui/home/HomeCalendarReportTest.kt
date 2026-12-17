package com.pirlruc.medsilo.ui.home

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.calendar.CleanupReport
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The calendar report on home after a delete whose time ran out (D10a): a line for the events read but not finished, a
 * line for a delete that read nothing, and neither line when the count is zero or the flag is false.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h2000dp")
class HomeCalendarReportTest {
    @get:Rule
    val compose = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Application>().resources

    private val other = PersonRecord("0000000000000001", "x", "Synthetic Person")

    private fun show(report: CleanupReport, fontScale: Float = 1f) {
        val state = HomeUiState(listOf(PersonRegistry.owner(), other), PersonRegistry.DEFAULT_ID, calendarReport = report)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MedsiloTheme { HomeScreen(state, {}, {}, {}) }
            }
        }
    }

    private fun line(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun count(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun notReached(count: Int) = resources.getQuantityString(R.plurals.home_calendar_not_reached, count, count)

    @Test
    fun oneEventNotReachedSaysItMayStillBeInTheCalendar() {
        show(CleanupReport(notReached = 1))
        line(HomeTags.CALENDAR_NOT_REACHED).assertTextEquals(notReached(1))
        assertEquals(
            "1 calendar event may still be in the calendar: MedSilo ran out of time. Remove it in your calendar app.",
            notReached(1),
        )
        assertEquals(0, count(HomeTags.CALENDAR_UNCHECKED))
    }

    @Test
    fun severalEventsNotReachedUseThePlural() {
        show(CleanupReport(removed = 2, notReached = 3))
        line(HomeTags.CALENDAR_NOT_REACHED).assertTextEquals(notReached(3))
        assertTrue(notReached(3).startsWith("3 calendar events may still be in the calendar"))
        assertEquals(0, count(HomeTags.CALENDAR_UNCHECKED))
        assertEquals(0, count(HomeTags.CALENDAR_REPORT_LINE))
    }

    @Test
    fun aDeleteThatReadNothingSaysTimeRanOut() {
        show(CleanupReport(unchecked = true))
        val text = resources.getString(R.string.home_calendar_unchecked)
        line(HomeTags.CALENDAR_UNCHECKED).assertTextEquals(text)
        assertEquals(
            "MedSilo ran out of time before it could remove this person's calendar events. " +
                "Some may still be in the calendar; remove them in your calendar app.",
            text,
        )
        assertEquals(0, count(HomeTags.CALENDAR_NOT_REACHED))
        assertEquals(0, count(HomeTags.CALENDAR_REPORT_LINE))
    }

    @Test
    fun neitherTimeoutLineShowsWhenNothingTimedOut() {
        show(CleanupReport(removed = 1, failed = 1, extraCopies = 1, skipped = 1, handedOff = 1))
        assertEquals(0, count(HomeTags.CALENDAR_NOT_REACHED))
        assertEquals(0, count(HomeTags.CALENDAR_UNCHECKED))
        compose.onAllNodesWithTag(HomeTags.CALENDAR_REPORT_LINE, useUnmergedTree = true).assertCountEquals(4)
    }

    @Test
    fun theTimeoutLinesShowBesideTheOtherLines() {
        show(CleanupReport(removed = 1, failed = 1, notReached = 2, unchecked = true))
        line(HomeTags.CALENDAR_NOT_REACHED).assertTextEquals(notReached(2))
        line(HomeTags.CALENDAR_UNCHECKED).assertExists()
        compose.onAllNodesWithTag(HomeTags.CALENDAR_REPORT_LINE, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun eventsWaitingForSyncOrThatCameBackSayMedSiloCanNoLongerCheckThem() {
        show(CleanupReport(removed = 1, waiting = 2, stillThere = 1))
        line(HomeTags.CALENDAR_WAITING).assertTextEquals(
            "2 calendar events were still waiting for your calendar to sync. MedSilo can no longer check these.",
        )
        line(HomeTags.CALENDAR_STILL_THERE).assertTextEquals(
            "1 calendar event came back in your calendar: delete it there. MedSilo can no longer check it.",
        )
        assertEquals(0, count(HomeTags.CALENDAR_REPORT_LINE))
        // The other quantity of each.
        assertEquals(
            "1 calendar event was still waiting for your calendar to sync. MedSilo can no longer check it.",
            resources.getQuantityString(R.plurals.home_calendar_waiting, 1, 1),
        )
        assertEquals(
            "3 calendar events came back in your calendar: delete them there. MedSilo can no longer check these.",
            resources.getQuantityString(R.plurals.home_calendar_still_there, 3, 3),
        )
    }

    @Test
    fun theReportIsReadAsOneItemAndAnnounced() {
        show(CleanupReport(notReached = 2, unchecked = true))
        val report = compose.onNodeWithTag(HomeTags.CALENDAR_REPORT)
        report.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val merged = report.fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(listOf(notReached(2), resources.getString(R.string.home_calendar_unchecked)), merged)
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp")
    fun theReportScrollsWithThePeopleAtALargeFont() {
        show(CleanupReport(failed = 1, notReached = 2, extraCopies = 2, skipped = 1, handedOff = 1, unchecked = true), fontScale = 2f)
        compose.onNode(hasTestTag(HomeTags.CALENDAR_REPORT) and hasAnyAncestor(hasScrollAction())).assertExists()
        val row = "person_row_${other.id}"
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(row))
        compose.onNodeWithTag(row).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "pt-rPT-w411dp-h2000dp")
    fun portugueseLinesSayTheSame() {
        show(CleanupReport(notReached = 1, unchecked = true))
        line(HomeTags.CALENDAR_NOT_REACHED).assertTextEquals(
            "1 evento ainda pode estar no calendário: o MedSilo ficou sem tempo. Remova-o na sua aplicação de calendário.",
        )
        line(HomeTags.CALENDAR_UNCHECKED).assertTextEquals(
            "O MedSilo ficou sem tempo antes de conseguir remover os eventos do calendário desta pessoa. " +
                "Alguns ainda podem estar no calendário; remova-os na sua aplicação de calendário.",
        )
        assertTrue(notReached(4).startsWith("4 eventos ainda podem estar no calendário"))
    }

    @Test
    @Config(qualifiers = "pt-rPT-w411dp-h2000dp")
    fun portugueseSaysWhichEventsWaitOrCameBack() {
        show(CleanupReport(waiting = 1, stillThere = 2))
        line(HomeTags.CALENDAR_WAITING).assertTextEquals(
            "1 evento do calendário ainda estava à espera que o seu calendário sincronizasse. O MedSilo já não o pode verificar.",
        )
        line(HomeTags.CALENDAR_STILL_THERE).assertTextEquals(
            "2 eventos voltaram ao seu calendário: apague-os lá. O MedSilo já não os pode verificar.",
        )
    }
}
