package com.pirlruc.medsilo.export

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.domain.export.ExportDestination
import com.pirlruc.medsilo.domain.export.PlainExportWarning
import com.pirlruc.medsilo.domain.export.WarningParagraph
import com.pirlruc.medsilo.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ExportWarningTextTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val resources = ExportWarningText(UiText(context.resources))
    private val fallback = ExportWarningText(UiText())

    private fun direct(reminder: Boolean = false) = PlainExportWarning(ExportDestination.CALENDAR_DIRECT, listOf("Appointment"), "Synthetic (synthetic)", reminder)

    private fun every(text: ExportWarningText): List<String> = listOf(
        text.title(),
        text.summary(),
        text.continueLabel(),
        text.cancelLabel(),
        text.shareTitle(),
        text.noApp(),
        text.eventLabels().title,
        text.eventLabels().providerPrefix,
        text.destination(direct()),
        text.destination(PlainExportWarning(ExportDestination.CALENDAR_DIRECT, null)),
        text.destination(PlainExportWarning(ExportDestination.CALENDAR_HANDOFF, null)),
        text.destination(PlainExportWarning(ExportDestination.SHARE, null)),
    ) + WarningParagraph.entries.map { paragraphOf(text, it) }

    private fun paragraphOf(text: ExportWarningText, paragraph: WarningParagraph): String {
        val warning = when (paragraph) {
            WarningParagraph.CALENDAR_VISIBLE -> PlainExportWarning(ExportDestination.CALENDAR_HANDOFF, null)
            WarningParagraph.CREATED_BY_MEDSILO -> direct()
            WarningParagraph.REMINDER_LOCK_SCREEN -> direct(reminder = true)
            WarningParagraph.SHARE_COPY -> PlainExportWarning(ExportDestination.SHARE, null)
        }
        return text.paragraphs(warning).last { it.isNotBlank() }
    }

    @Test
    fun theEnglishFallbackEqualsTheEnglishResources() {
        assertEquals(every(fallback), every(resources))
    }

    @Test
    fun directModeShowsTheMutatorsLineAndHandOffDoesNot() {
        val directLines = resources.paragraphs(direct())
        assertEquals(2, directLines.size)
        assertEquals("Your calendar also notes that MedSilo created this event.", directLines[1])
        assertEquals(3, resources.paragraphs(direct(reminder = true)).size)
        assertEquals("Your calendar's reminder will show this title on the lock screen.", resources.paragraphs(direct(reminder = true))[2])
        assertEquals(1, resources.paragraphs(PlainExportWarning(ExportDestination.CALENDAR_HANDOFF, null, reminderSet = true)).size)
        assertFalse(resources.paragraphs(PlainExportWarning(ExportDestination.CALENDAR_HANDOFF, null)).any { "created this event" in it })
    }

    @Test
    fun destinationsNameWhereTheContentGoes() {
        assertEquals("Goes to: Synthetic (synthetic)", resources.destination(direct()))
        assertEquals("Goes to: the calendar app you choose", resources.destination(PlainExportWarning(ExportDestination.CALENDAR_HANDOFF, null)))
        assertEquals("Goes to: the calendar app you choose", resources.destination(PlainExportWarning(ExportDestination.CALENDAR_DIRECT, null)))
        assertEquals("Goes to: the app you share with", resources.destination(PlainExportWarning(ExportDestination.SHARE, null)))
        assertEquals(
            "A copy of this file is not encrypted. MedSilo can't delete it once it is sent. The receiving app can see that MedSilo sent it.",
            resources.paragraphs(PlainExportWarning(ExportDestination.SHARE, null)).single(),
        )
    }

    @Test
    fun theDefaultEventLabelsAreAppointmentAndWithInEnglish() {
        assertEquals("Appointment", resources.eventLabels().title)
        assertEquals("With:", resources.eventLabels().providerPrefix)
    }

    @Test
    @Config(qualifiers = "pt-rPT")
    fun portugueseDiffersFromEnglishForEveryStringAndKeepsTheDefaultLabel() {
        val english = every(fallback)
        val portuguese = every(resources)
        english.zip(portuguese).forEach { (en, pt) -> assertNotEquals(en, pt) }
        assertEquals("Compromisso", resources.eventLabels().title)
        assertEquals("Com:", resources.eventLabels().providerPrefix)
        assertTrue(resources.paragraphs(direct())[1].contains("MedSilo"))
        assertEquals("Vai para: Synthetic (synthetic)", resources.destination(direct()))
    }
}
