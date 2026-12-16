package com.pirlruc.medsilo.export

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.export.ExportDestination
import com.pirlruc.medsilo.domain.export.PlainExportWarning
import com.pirlruc.medsilo.domain.export.WarningParagraph
import com.pirlruc.medsilo.ui.UiText

/**
 * The words of the "this leaves MedSilo's encryption" dialog and of the event text, in the device language. The
 * dialog shows [title], the preview lines (or [summary] when there are none), [destination], then [paragraphs] in
 * order, with [continueLabel] and [cancelLabel]. The paragraph set is decided in `:domain` by [PlainExportWarning].
 */
class ExportWarningText(private val text: UiText) {
    /** The dialog title. */
    fun title(): String = text.get(R.string.export_warning_title, "This leaves MedSilo's encryption")

    /** The line shown when the warning has no preview lines. */
    fun summary(): String = text.get(R.string.export_warning_summary, "This file holds the details of what you export.")

    /** Where the content goes. A direct-mode warning without a calendar name falls back to the generic line. */
    fun destination(warning: PlainExportWarning): String {
        val calendar = warning.calendarName
        return when {
            warning.destination == ExportDestination.CALENDAR_DIRECT && calendar != null ->
                text.get(R.string.export_warning_to_calendar, "Goes to: %1\$s", calendar)
            warning.destination == ExportDestination.SHARE -> text.get(R.string.export_warning_to_share, "Goes to: the app you share with")
            else -> text.get(R.string.export_warning_to_handoff, "Goes to: the calendar app you choose")
        }
    }

    /** The fixed paragraphs of [warning], in the order shown. */
    fun paragraphs(warning: PlainExportWarning): List<String> = warning.paragraphs.map { paragraph(it) }

    /** The Continue button. */
    fun continueLabel(): String = text.get(R.string.export_warning_continue, "Continue")

    /** The Cancel button. */
    fun cancelLabel(): String = text.get(R.string.export_warning_cancel, "Cancel")

    /** The chooser title for a shared file. */
    fun shareTitle(): String = text.get(R.string.export_share_title, "Share appointment file")

    /** The message when no app can open the shared file. */
    fun noApp(): String = text.get(R.string.export_share_no_app, "No app found to open this file.")

    /** The labels [com.pirlruc.medsilo.domain.appointment.EventText] needs: the default title and the provider prefix. */
    fun eventLabels(): EventLabels = EventLabels(
        title = text.get(R.string.event_default_title, "Appointment"),
        providerPrefix = text.get(R.string.event_provider_prefix, "With:"),
    )

    private fun paragraph(paragraph: WarningParagraph): String = when (paragraph) {
        WarningParagraph.CALENDAR_VISIBLE -> text.get(R.string.export_warning_calendar_visible, CALENDAR_VISIBLE_EN)
        WarningParagraph.CREATED_BY_MEDSILO ->
            text.get(R.string.export_warning_created_by, "Your calendar also notes that MedSilo created this event.")
        WarningParagraph.REMINDER_LOCK_SCREEN ->
            text.get(R.string.export_warning_reminder, "Your calendar's reminder will show this title on the lock screen.")
        WarningParagraph.SHARE_COPY -> text.get(R.string.export_warning_share_copy, SHARE_COPY_EN)
    }

    private companion object {
        const val CALENDAR_VISIBLE_EN = "Other apps that can read your calendar, and your calendar account online, can see this."
        const val SHARE_COPY_EN = "A copy of this file is not encrypted. MedSilo can't delete it once it is sent. " +
            "The receiving app can see that MedSilo sent it."
    }
}
