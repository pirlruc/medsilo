package com.pirlruc.medsilo.ui.readings

import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseDisplay
import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.trends.ChartText
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Where the readings screen leads; navigation stays with the host. */
class ReadingsNavigation(
    val add: (ReadingKind) -> Unit,
    val edit: (ReadingKind, String) -> Unit,
    val importFile: () -> Unit,
    val importHealth: () -> Unit,
    val back: () -> Unit,
)

/**
 * Stable `testTag` ids of the readings screens (CUI-A11Y-001). They carry reading and batch UUIDs, kind names and day
 * numbers, never a value.
 */
object ReadingsTags {
    const val SCREEN = "readings_screen"
    const val LIST = "readings_list"
    const val ADD = "readings_add"
    const val IMPORT_FILE = "readings_import_file"
    const val IMPORT_HEALTH = "readings_import_health"
    const val SETTINGS = "readings_settings"
    const val CHART = "readings_chart"
    const val STATS = "readings_stats"
    const val EMPTY = "readings_empty"
    const val TRUNCATED = "readings_truncated"
    const val CLOSED = "readings_closed"
    const val NOTICE = "readings_notice"
    const val NOTICE_DISMISS = "readings_notice_dismiss"
    const val RANGE = "readings_range"
    const val RANGE_INFO = "readings_range_info"
    const val INFO = "readings_info"
    const val INFO_CLOSE = "readings_info_close"
    const val IMPORTS = "readings_imports"
    const val DISCLAIMER = "readings_disclaimer"
    const val PANEL = "readings_settings_panel"
    const val PANEL_LOW = "readings_settings_low"
    const val PANEL_HIGH = "readings_settings_high"
    const val PANEL_SAVE = "readings_settings_save"
    const val PANEL_CANCEL = "readings_settings_cancel"
    const val PANEL_INVALID = "readings_settings_invalid"

    fun kind(kind: ReadingKind): String = "readings_kind_${kind.name.lowercase()}"

    fun days(days: Int): String = "readings_days_$days"

    fun day(epochDay: Long): String = "readings_day_$epochDay"

    fun reading(id: String): String = "reading_$id"

    fun edit(id: String): String = "reading_edit_$id"

    fun delete(id: String): String = "reading_delete_$id"

    fun batch(batchId: String): String = "import_batch_$batchId"

    fun undo(batchId: String): String = "import_undo_$batchId"

    fun unit(unit: GlucoseUnit): String = "readings_unit_${unit.name.lowercase()}"

    const val EDIT_SCREEN = "reading_edit_screen"
    const val EDIT_DATE = "reading_edit_date"
    const val EDIT_TIME = "reading_edit_time"
    const val EDIT_VALUE = "reading_edit_value"
    const val EDIT_VALUE2 = "reading_edit_value2"
    const val EDIT_SAVE = "reading_edit_save"
    const val EDIT_ISSUES = "reading_edit_issues"
    const val EDIT_MESSAGE = "reading_edit_message"
    const val EDIT_DISMISS = "reading_edit_dismiss"
    const val EDIT_MISSING = "reading_edit_missing"
    const val EDIT_SAVING = "reading_edit_saving"
    const val TIME_DIALOG = "reading_time_dialog"
    const val TIME_OK = "reading_time_ok"
    const val TIME_CANCEL = "reading_time_cancel"

    fun context(context: GlucoseContext): String = "reading_context_${context.name.lowercase()}"
}

/** Text of the readings screens (APP-I18N-001). Pure, so every branch is tested. Nothing here is a judgement of a value. */
object ReadingsText {
    private val catalogue = AnalyteCatalogue.default

    fun kind(kind: ReadingKind): Int = when (kind) {
        ReadingKind.GLUCOSE -> R.string.reading_kind_glucose
        ReadingKind.BLOOD_PRESSURE -> R.string.reading_kind_pressure
        ReadingKind.WEIGHT -> R.string.reading_kind_weight
    }

    fun context(context: GlucoseContext): Int = when (context) {
        GlucoseContext.UNSPECIFIED -> R.string.reading_context_unspecified
        GlucoseContext.FASTING -> R.string.reading_context_fasting
        GlucoseContext.BEFORE_MEAL -> R.string.reading_context_before_meal
        GlucoseContext.AFTER_MEAL -> R.string.reading_context_after_meal
        GlucoseContext.BEDTIME -> R.string.reading_context_bedtime
    }

    fun source(source: ReadingSource): Int = when (source) {
        ReadingSource.MANUAL -> R.string.reading_source_manual
        ReadingSource.CSV_METER -> R.string.reading_source_meter
        ReadingSource.CSV_LIBREVIEW -> R.string.reading_source_libreview
        ReadingSource.HEALTH_CONNECT -> R.string.reading_source_health
    }

    fun issue(issue: ReadingIssue): Int = when (issue) {
        ReadingIssue.VALUE_INVALID -> R.string.reading_issue_value
        ReadingIssue.VALUE2_INVALID -> R.string.reading_issue_value2
        ReadingIssue.VALUE_IMPLAUSIBLE -> R.string.reading_issue_implausible
        ReadingIssue.DIASTOLIC_NOT_BELOW_SYSTOLIC -> R.string.reading_issue_diastolic
        ReadingIssue.UNIT_UNKNOWN -> R.string.reading_issue_unit
        ReadingIssue.TIME_IN_FUTURE -> R.string.reading_issue_future
        ReadingIssue.CONTEXT_NOT_ALLOWED, ReadingIssue.TOO_MANY_ROWS, ReadingIssue.SOURCE_KEY_INVALID -> R.string.reading_issue_other
    }

    /** [mgdl] shown in [unit] with its symbol: whole mg/dL, or mmol/L to one place. Empty when it cannot be converted. */
    fun glucose(mgdl: BigDecimal, unit: GlucoseUnit, locale: Locale): String =
        GlucoseDisplay.toDisplay(mgdl, unit, catalogue)?.let { "${ChartText.number(it, locale)} ${unit.symbol}" }.orEmpty()

    /** A reading's value in the display [unit] for glucose, `120/80 mmHg` for blood pressure, `72.5 kg` for weight. */
    fun value(reading: Reading, unit: GlucoseUnit, locale: Locale): String = when (reading.kind) {
        ReadingKind.GLUCOSE -> GlucoseDisplay.mgdl(reading, catalogue)?.let { glucose(it, unit, locale) } ?: entered(reading, locale)
        ReadingKind.BLOOD_PRESSURE ->
            listOfNotNull(reading.value, reading.value2).joinToString("/") { ChartText.number(it, locale) } + " " + reading.unit
        ReadingKind.WEIGHT -> entered(reading, locale)
    }

    /** The value exactly as entered or imported, with its unit. */
    fun entered(reading: Reading, locale: Locale): String = "${ChartText.number(reading.value, locale)} ${reading.unit}"

    /** True when a glucose reading was entered in another unit than [unit], so the list also shows it as entered. */
    fun convertedFrom(reading: Reading, unit: GlucoseUnit): Boolean = reading.kind == ReadingKind.GLUCOSE && reading.unit != unit.symbol

    /** "70–180 mg/dL" for the range in the display [unit]: as entered when the units match, else converted. */
    fun range(range: GlucoseRange, unit: GlucoseUnit, locale: Locale): String {
        val ends = if (range.unit == unit) {
            range.low to range.high
        } else {
            GlucoseDisplay.boundsMgdl(range, catalogue)?.let { (low, high) ->
                GlucoseDisplay.toDisplay(low, unit, catalogue)?.let { shownLow ->
                    GlucoseDisplay.toDisplay(high, unit, catalogue)?.let { shownLow to it }
                }
            }
        }
        return ends?.let { (low, high) -> "${ChartText.number(low, locale)}–${ChartText.number(high, locale)} ${unit.symbol}" }.orEmpty()
    }

    /** The local time of day of [at] in the reading's own [offsetSec], such as "14:05". */
    fun time(at: Instant, offsetSec: Int, locale: Locale): String =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(at.atOffset(ZoneOffset.ofTotalSeconds(offsetSec)))

    /** The local date of [at] in [zone] as a medium date. */
    fun date(at: Instant, zone: ZoneId, locale: Locale): String = RecordsText.day(at.atZone(zone).toLocalDate().toEpochDay(), locale)

    /** A percentage with the decimal separator of [locale]. */
    fun percent(value: BigDecimal?, locale: Locale): String = value?.let { ChartText.number(it, locale) }.orEmpty()
}
