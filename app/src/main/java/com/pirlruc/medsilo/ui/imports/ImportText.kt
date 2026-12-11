package com.pirlruc.medsilo.ui.imports

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.csv.DateOrder
import com.pirlruc.medsilo.ui.trends.ChartText
import java.math.BigDecimal
import java.util.Locale

/** What the import screen asks the host to do: the picker and permission dialog are launched there. */
class ImportActions(val pick: () -> Unit, val allow: (ReadingKind) -> Unit, val openPolicy: () -> Unit, val back: () -> Unit)

/** Stable `testTag` ids of the import screen (CUI-A11Y-001). Kind names and batch states only, never a value. */
object ImportTags {
    const val SCREEN = "import_screen"
    const val PICK = "import_pick"
    const val READING = "import_reading"
    const val CANCEL = "import_cancel"
    const val PREVIEW = "import_preview"
    const val COUNT = "import_count"
    const val SKIPPED = "import_skipped"
    const val NEEDS = "import_needs"
    const val CONFIRM = "import_confirm"
    const val SAVING = "import_saving"
    const val DONE = "import_done"
    const val UNDO = "import_undo"
    const val UNDONE = "import_undone"
    const val FINISH = "import_finish"
    const val FAILED = "import_failed"
    const val RETRY = "import_retry"
    const val CLOSED = "import_closed"
    const val HEALTH = "health_panel"
    const val NOT_SUPPORTED = "health_not_supported"
    const val UPDATE = "health_update"
    const val HOW = "health_how"
    const val HOW_PANEL = "health_how_panel"
    const val HOW_CLOSE = "health_how_close"
    const val MISSING = "health_missing"

    fun window(window: HealthWindow): String = "health_window_${window.name.lowercase()}"

    fun kindRow(kind: ReadingKind): String = "health_kind_${kind.name.lowercase()}"

    fun allow(kind: ReadingKind): String = "health_allow_${kind.name.lowercase()}"

    fun start(kind: ReadingKind): String = "health_import_${kind.name.lowercase()}"

    fun declined(kind: ReadingKind): String = "health_declined_${kind.name.lowercase()}"

    fun order(order: DateOrder): String = "import_order_${order.name.lowercase()}"

    fun sample(index: Int): String = "import_sample_$index"
}

/** Text of the import screen (APP-I18N-001). Pure, so every branch is tested. */
object ImportText {
    fun failure(reason: ImportFailure): Int = FAILURES.getValue(reason)

    fun skipLabel(reason: ImportSkip): Int = SKIPS.getValue(reason)

    /** A sample row's value as checked, "120/80 mmHg" or "5.6 mmol/L", with the decimal separator of [locale]. */
    fun sample(row: SampleRow, locale: Locale): String =
        listOfNotNull(row.value, row.value2).joinToString("/") { ChartText.number(BigDecimal(it), locale) } + " " + row.unit

    fun window(window: HealthWindow): Int = when (window) {
        HealthWindow.DAYS_7 -> R.string.health_window_7
        HealthWindow.DAYS_30 -> R.string.health_window_30
        HealthWindow.DAYS_90 -> R.string.health_window_90
        HealthWindow.SINCE_LAST -> R.string.health_window_since_last
    }

    fun order(order: DateOrder): Int = when (order) {
        DateOrder.DAY_FIRST -> R.string.import_order_day_first
        DateOrder.MONTH_FIRST -> R.string.import_order_month_first
    }

    private val FAILURES: Map<ImportFailure, Int> = mapOf(
        ImportFailure.UNREADABLE to R.string.import_fail_unreadable,
        ImportFailure.TOO_LARGE to R.string.import_fail_too_large,
        ImportFailure.EMPTY to R.string.import_fail_empty,
        ImportFailure.NOT_RECOGNISED to R.string.import_fail_not_recognised,
        ImportFailure.UNIT_CONFLICT to R.string.import_fail_unit_conflict,
        ImportFailure.PERMISSION_MISSING to R.string.health_missing,
        ImportFailure.UNAVAILABLE to R.string.health_not_supported,
        ImportFailure.HEALTH_FAILED to R.string.import_fail_health,
        ImportFailure.LOCKED to R.string.import_fail_locked,
        ImportFailure.SAVE_FAILED to R.string.import_fail_save,
        ImportFailure.REFUSED to R.string.import_fail_refused,
    )

    private val SKIPS: Map<ImportSkip, Int> = mapOf(
        ImportSkip.NO_VALUE to R.string.import_skip_no_value,
        ImportSkip.OUT_OF_METER_RANGE to R.string.import_skip_meter_range,
        ImportSkip.BAD_NUMBER to R.string.import_skip_bad_number,
        ImportSkip.AMBIGUOUS_NUMBER to R.string.import_skip_ambiguous,
        ImportSkip.BAD_DATE to R.string.import_skip_bad_date,
        ImportSkip.IMPLAUSIBLE to R.string.import_skip_implausible,
        ImportSkip.RECORD_TYPE_IGNORED to R.string.import_skip_record_type,
        ImportSkip.SHORT_ROW to R.string.import_skip_short_row,
        ImportSkip.BAD_UNIT to R.string.import_skip_bad_unit,
        ImportSkip.FUTURE_TIME to R.string.import_skip_future,
        ImportSkip.CHECK_FAILED to R.string.import_skip_check,
        ImportSkip.NOT_USABLE to R.string.import_skip_not_usable,
    )
}
