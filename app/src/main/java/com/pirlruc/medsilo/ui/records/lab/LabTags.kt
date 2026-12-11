package com.pirlruc.medsilo.ui.records.lab

/**
 * Stable `testTag` ids of the lab screens (CUI-A11Y-001, APP-I18N-002), exposed to Maestro as resource ids.
 * They carry row positions, catalogue ids, and attachment UUIDs, never a name or a value.
 */
object LabTags {
    const val SCREEN = "lab_review_screen"
    const val PROCESSING = "lab_processing"
    const val NO_TEXT = "lab_no_text"
    const val FAILED = "lab_failed"
    const val GONE = "lab_gone"
    const val CLOSED = "lab_closed"
    const val RETRY = "lab_retry"
    const val ADD_BY_HAND = "lab_add_by_hand"
    const val LEAVE = "lab_leave"
    const val TRUNCATED = "lab_truncated"
    const val NO_ROWS = "lab_no_rows"
    const val MESSAGE = "lab_message"
    const val MESSAGE_DISMISS = "lab_message_dismiss"
    const val BATCH_ISSUES = "lab_batch_issues"
    const val USE_DATE = "lab_use_date"
    const val USE_LAB = "lab_use_lab"
    const val ADD_ROW = "lab_add_row"
    const val INDEX_TOGGLE = "lab_index_toggle"
    const val CONFIRM = "lab_confirm"
    const val CANCEL = "lab_cancel"
    const val SAVING = "lab_saving"
    const val DISCLAIMER = "lab_disclaimer"
    const val PICKER = "lab_picker"
    const val PICKER_SEARCH = "lab_picker_search"
    const val PICKER_NONE = "lab_picker_none"
    const val PICKER_CLOSE = "lab_picker_close"

    fun row(index: Int): String = "lab_row_$index"

    fun accept(index: Int): String = "lab_row_${index}_accept"

    fun remove(index: Int): String = "lab_row_${index}_remove"

    fun name(index: Int): String = "lab_row_${index}_name"

    fun value(index: Int): String = "lab_row_${index}_value"

    fun unit(index: Int): String = "lab_row_${index}_unit"

    fun unitPicker(index: Int): String = "lab_row_${index}_unit_pick"

    fun comparator(index: Int): String = "lab_row_${index}_comparator"

    fun low(index: Int): String = "lab_row_${index}_low"

    fun high(index: Int): String = "lab_row_${index}_high"

    fun analyte(index: Int): String = "lab_row_${index}_analyte"

    fun issues(index: Int): String = "lab_row_${index}_issues"

    /** A choice in the open picker: a catalogue id, a unit position, or a comparator name. */
    fun option(id: String): String = "lab_option_$id"

    const val RESULTS = "lab_results"
    const val RESULTS_EMPTY = "lab_results_empty"
    const val EDIT_VALUES = "lab_edit_values"

    fun result(index: Int): String = "lab_result_$index"

    fun read(attachmentId: String): String = "attachment_read_$attachmentId"
}
