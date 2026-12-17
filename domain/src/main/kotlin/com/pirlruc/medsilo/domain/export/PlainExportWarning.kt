package com.pirlruc.medsilo.domain.export

/** Where plaintext leaves MedSilo's encryption to. */
enum class ExportDestination {
    /** The `ACTION_INSERT` hand-off: the calendar app the person chooses. */
    CALENDAR_HANDOFF,

    /** Direct mode: MedSilo writes into the calendar the person picked. */
    CALENDAR_DIRECT,

    /** Sharing a file with another app. */
    SHARE,
}

/** One fixed paragraph of the warning. The screen maps each key to its string; the order here is the order shown. */
enum class WarningParagraph {
    /** Other apps that can read the calendar, and the account online, can see the event. */
    CALENDAR_VISIBLE,

    /** Direct mode only: Android notes that MedSilo created or changed the event (`mutators`). */
    CREATED_BY_MEDSILO,

    /** A reminder is set: the title shows on the lock screen. */
    REMINDER_LOCK_SCREEN,

    /** A shared file is not encrypted, cannot be deleted by MedSilo once sent, and the receiver can see where it came from. */
    SHARE_COPY,
}

/**
 * What the "this leaves MedSilo's encryption" dialog shows. [preview] holds the exact lines that leave (the
 * title, then every other line); null means the content is only summarised, as for a later PDF export.
 * [calendarName] is the "<calendar> (<account>)" label for direct mode and is null otherwise; it is shown, never
 * stored or logged.
 *
 * The screen shows the title, the [preview], the destination, then [paragraphs] in order, with Continue and Cancel.
 * The dialog is shown before every new event or file, and again when the shared text changes, including when a reminder
 * is added; never for a time-only change.
 */
data class PlainExportWarning(
    val destination: ExportDestination,
    val preview: List<String>?,
    val calendarName: String? = null,
    val reminderSet: Boolean = false,
) {
    /**
     * The fixed paragraphs for this destination. Calendar destinations always get [WarningParagraph.CALENDAR_VISIBLE];
     * direct mode adds [WarningParagraph.CREATED_BY_MEDSILO] (the `mutators` disclosure) and, when a reminder is set,
     * [WarningParagraph.REMINDER_LOCK_SCREEN]. The hand-off and a file never carry a reminder, so they never get that
     * line; a share gets [WarningParagraph.SHARE_COPY].
     */
    val paragraphs: List<WarningParagraph>
        get() = when (destination) {
            ExportDestination.SHARE -> listOf(WarningParagraph.SHARE_COPY)
            ExportDestination.CALENDAR_HANDOFF -> listOf(WarningParagraph.CALENDAR_VISIBLE)
            ExportDestination.CALENDAR_DIRECT ->
                listOf(WarningParagraph.CALENDAR_VISIBLE, WarningParagraph.CREATED_BY_MEDSILO) + reminderParagraph()
        }

    private fun reminderParagraph(): List<WarningParagraph> =
        if (reminderSet) listOf(WarningParagraph.REMINDER_LOCK_SCREEN) else emptyList()
}
