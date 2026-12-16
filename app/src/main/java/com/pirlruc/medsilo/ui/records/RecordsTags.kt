package com.pirlruc.medsilo.ui.records

import com.pirlruc.medsilo.domain.record.RecordType

/**
 * Stable `testTag` ids of the records screens (CUI-A11Y-001, APP-I18N-002). The app root exposes
 * them as resource ids, so Maestro selects the same names. Ids carry record and attachment UUIDs,
 * never a title, tag name, or file name.
 */
object RecordsTags {
    const val BACK = "records_back"
    const val LIST = "records_list"
    const val SEARCH = "records_search"
    const val ADD = "records_add"
    const val EMPTY = "records_empty"
    const val NO_MATCHES = "records_no_matches"
    const val CLEAR_FILTERS = "records_clear_filters"
    const val LOADING = "records_loading"
    const val ERROR = "records_error"
    const val RETRY = "records_retry"
    const val FROM = "records_filter_from"
    const val TO = "records_filter_to"
    const val TRENDS = "records_trends"
    const val READINGS = "records_readings"
    const val MEDICATIONS = "records_medications"
    const val APPOINTMENTS = "records_appointments"

    fun typeChip(type: RecordType): String = "records_type_${type.code}"

    /** Tag chips are indexed by position, so the id carries no tag text. */
    fun tagChip(index: Int): String = "records_tag_$index"

    fun row(recordId: String): String = "record_row_$recordId"

    const val DETAIL = "record_detail"
    const val EDIT = "record_edit"
    const val DELETE = "record_delete"
    const val ADD_FILE = "record_add_file"
    const val TAKE_PHOTO = "record_take_photo"
    const val IMPORTING = "record_importing"
    const val NOTICE = "record_notice"
    const val NOTICE_DISMISS = "record_notice_dismiss"
    const val MISSING = "record_missing"
    const val CONFIRM = "record_confirm"
    const val CONFIRM_YES = "record_confirm_yes"
    const val CONFIRM_NO = "record_confirm_no"

    fun attachment(attachmentId: String): String = "attachment_$attachmentId"

    fun removeAttachment(attachmentId: String): String = "attachment_remove_$attachmentId"

    const val FORM = "edit_form"
    const val SAVE = "edit_save"
    const val TYPE = "edit_type"
    const val DATE = "edit_date"
    const val END = "edit_end"
    const val ADD_TAG = "edit_add_tag"
    const val ISSUES = "edit_issues"
    const val SAVE_FAILED = "edit_failed"
    const val SAVE_FAILED_DISMISS = "edit_failed_dismiss"
    const val UNLINKED = "edit_unlinked"
    const val UNLINKED_OK = "edit_unlinked_ok"

    fun typeOption(type: RecordType): String = "edit_type_${type.code}"

    fun field(field: FormField): String = "edit_field_${field.name.lowercase()}"

    fun tag(index: Int): String = "edit_tag_$index"

    fun suggestion(index: Int): String = "edit_suggestion_$index"

    const val DATE_DIALOG = "date_dialog"
    const val DATE_OK = "date_ok"
    const val DATE_CLEAR = "date_clear"
    const val DATE_CANCEL = "date_cancel"

    const val VIEWER = "viewer"
    const val VIEWER_IMAGE = "viewer_image"
    const val VIEWER_PAGE = "viewer_page"
    const val VIEWER_PREV = "viewer_prev"
    const val VIEWER_NEXT = "viewer_next"
    const val VIEWER_PAGE_LABEL = "viewer_page_label"
}
