package com.pirlruc.medsilo.domain.export

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PlainExportWarningTest {
    private fun paragraphs(destination: ExportDestination, reminder: Boolean) = PlainExportWarning(destination, listOf("Appointment"), null, reminder).paragraphs

    @Test
    fun handOffNamesTheCalendarAppAndNothingAboutMutators() {
        assertEquals(listOf(WarningParagraph.CALENDAR_VISIBLE), paragraphs(ExportDestination.CALENDAR_HANDOFF, false))
        assertEquals(listOf(WarningParagraph.CALENDAR_VISIBLE), paragraphs(ExportDestination.CALENDAR_HANDOFF, true))
    }

    @Test
    fun directModeAddsTheMutatorsLineAndThenTheReminderLine() {
        assertEquals(
            listOf(WarningParagraph.CALENDAR_VISIBLE, WarningParagraph.CREATED_BY_MEDSILO),
            paragraphs(ExportDestination.CALENDAR_DIRECT, false),
        )
        assertEquals(
            listOf(WarningParagraph.CALENDAR_VISIBLE, WarningParagraph.CREATED_BY_MEDSILO, WarningParagraph.REMINDER_LOCK_SCREEN),
            paragraphs(ExportDestination.CALENDAR_DIRECT, true),
        )
    }

    @Test
    fun aShareHasItsOwnParagraphOnlyAndAFileNeverMentionsAReminder() {
        assertEquals(listOf(WarningParagraph.SHARE_COPY), paragraphs(ExportDestination.SHARE, false))
        assertEquals(listOf(WarningParagraph.SHARE_COPY), paragraphs(ExportDestination.SHARE, true))
    }

    @Test
    fun aNullPreviewMeansASummaryAndIsKept() {
        val warning = PlainExportWarning(ExportDestination.SHARE, null)
        assertEquals(null, warning.preview)
        assertEquals(null, warning.calendarName)
        assertEquals(false, warning.reminderSet)
    }
}
