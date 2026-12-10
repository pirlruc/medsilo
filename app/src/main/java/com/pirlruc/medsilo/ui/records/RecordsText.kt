package com.pirlruc.medsilo.ui.records

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.files.ImportFailure
import com.pirlruc.medsilo.domain.record.RecordIssue
import com.pirlruc.medsilo.domain.record.RecordType
import com.pirlruc.medsilo.domain.record.RecordValidator
import com.pirlruc.medsilo.domain.record.file.AttachmentFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A string resource and its optional format argument. */
data class TextRes(val id: Int, val arg: Any? = null)

/** Maps record enums to string resources (APP-I18N-001). Pure, so every entry is tested. */
object RecordsText {
    private const val MIB = 1024 * 1024

    fun type(type: RecordType): Int = when (type) {
        RecordType.CONSULTATION -> R.string.type_consultation
        RecordType.EXAM -> R.string.type_exam
        RecordType.VACCINE -> R.string.type_vaccine
        RecordType.SICK_LEAVE -> R.string.type_sick_leave
        RecordType.LAB_PANEL -> R.string.type_lab_panel
        RecordType.OTHER -> R.string.type_other
    }

    fun issue(issue: RecordIssue): TextRes = when (issue) {
        RecordIssue.TITLE_EMPTY -> TextRes(R.string.issue_title_empty)
        RecordIssue.TITLE_TOO_LONG -> TextRes(R.string.issue_title_too_long, RecordValidator.MAX_TITLE)
        RecordIssue.FIELD_TOO_LONG -> TextRes(R.string.issue_field_too_long, RecordValidator.MAX_FIELD)
        RecordIssue.NOTES_TOO_LONG -> TextRes(R.string.issue_notes_too_long, RecordValidator.MAX_NOTES)
        RecordIssue.DATE_OUT_OF_RANGE -> TextRes(R.string.issue_date_out_of_range)
        RecordIssue.END_BEFORE_START -> TextRes(R.string.issue_end_before_start)
        RecordIssue.TOO_MANY_TAGS -> TextRes(R.string.issue_too_many_tags, RecordValidator.MAX_TAGS)
        RecordIssue.TAG_INVALID -> TextRes(R.string.issue_tag_invalid, RecordValidator.MAX_TAG)
    }

    fun importFailure(reason: ImportFailure): TextRes = when (reason) {
        ImportFailure.LOCKED -> TextRes(R.string.import_failed_locked)
        ImportFailure.NO_RECORD -> TextRes(R.string.import_failed_no_record)
        ImportFailure.TOO_LARGE -> TextRes(R.string.import_failed_too_large, AttachmentFormat.MAX_PLAIN / MIB)
        ImportFailure.UNSUPPORTED_TYPE -> TextRes(R.string.import_failed_unsupported)
        ImportFailure.NO_SPACE -> TextRes(R.string.import_failed_no_space)
        ImportFailure.UNREADABLE -> TextRes(R.string.import_failed_unreadable)
    }

    fun notice(notice: DetailNotice): TextRes = when (notice) {
        is DetailNotice.Added -> TextRes(if (notice.duplicate) R.string.import_duplicate else R.string.import_added)
        is DetailNotice.ImportFailed -> importFailure(notice.reason)
        DetailNotice.DeleteFailed -> TextRes(R.string.delete_failed)
        DetailNotice.CameraUnavailable -> TextRes(R.string.camera_unavailable)
    }

    /** [epochDay] as a medium date in [locale], e.g. "4 Mar 2026". */
    fun day(epochDay: Long, locale: Locale): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(LocalDate.ofEpochDay(epochDay))
}
