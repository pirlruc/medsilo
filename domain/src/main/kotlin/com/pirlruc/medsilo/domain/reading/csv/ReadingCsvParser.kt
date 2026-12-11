package com.pirlruc.medsilo.domain.reading.csv

import com.pirlruc.medsilo.domain.lab.parse.DecimalParser
import com.pirlruc.medsilo.domain.lab.parse.RowNote
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * Reads a LibreView or meter glucose CSV that is already text. Total, bounded and pure: it never throws, never reads
 * insulin, carbohydrate, food or ketone columns, and never guesses a unit or a date order. Anything the file does not say
 * comes back in [CsvParseResult.Parsed.needs] for the person to answer.
 */
object ReadingCsvParser {
    /** Parses [text]; [hints] fill in only what the file itself leaves open. */
    fun parse(text: String, hints: CsvHints = CsvHints()): CsvParseResult {
        val table = CsvReader.read(text)
        val layout = (table as? CsvTable.Records)?.let { CsvLayouts.find(it.records) }
        return when {
            table !is CsvTable.Records -> CsvParseResult.TooLarge
            table.records.isEmpty() -> CsvParseResult.Unrecognised(UnrecognisedReason.EMPTY)
            layout == null -> CsvParseResult.Unrecognised(UnrecognisedReason.NO_HEADER)
            layout.unitConflict -> CsvParseResult.Unrecognised(UnrecognisedReason.UNIT_CONFLICT)
            else -> RowReader(layout, hints, table.records.drop(layout.headerAt + 1)).read()
        }
    }
}

/** One pass pair over the data records of a recognised file. */
private class RowReader(private val layout: CsvLayout, private val hints: CsvHints, private val data: List<CsvRecord>) {
    private val fixedUnit: GlucoseUnit? = layout.headerUnit ?: hints.unit
    private val stamps: List<RawStamp?> = data.map { stampOf(it) }
    private val order: DateOrder? = chooseOrder()

    fun read(): CsvParseResult {
        val needs = needs()
        if (needs.isNotEmpty()) return parsed(emptyList(), SkipLog(), needs)
        val skips = SkipLog()
        val rows = ArrayList<ParsedCsvReading>()
        for (i in data.indices) {
            when (val out = row(data[i], stamps[i])) {
                is Outcome.Row -> rows += out.reading
                is Outcome.Skip -> skips.add(data[i].line, out.reason)
            }
            if (rows.size > CsvLimits.MAX_READINGS) return CsvParseResult.TooLarge
        }
        return parsed(rows, skips, emptySet())
    }

    private fun parsed(rows: List<ParsedCsvReading>, skips: SkipLog, needs: Set<CsvNeed>): CsvParseResult.Parsed = CsvParseResult.Parsed(
        layout.format,
        rows,
        skips.kept,
        skips.total,
        needs,
        fixedUnit ?: rows.map { it.unit }.toSet().singleOrNull(),
        order,
    )

    private fun needs(): Set<CsvNeed> {
        val out = HashSet<CsvNeed>()
        val unitMissing = fixedUnit == null && (layout.unitColumn < 0 || data.any { cell(it, layout.unitColumn).isBlank() })
        if (unitMissing) out += CsvNeed.UNIT
        if (order == null && stamps.any { it != null && !it.iso }) out += CsvNeed.DATE_ORDER
        return out
    }

    private fun cell(record: CsvRecord, column: Int): String = if (column >= 0) record.cells.getOrElse(column) { "" } else ""

    private fun stampOf(record: CsvRecord): RawStamp? {
        val text = if (layout.stamp >= 0) cell(record, layout.stamp) else cell(record, layout.date) + " " + cell(record, layout.time)
        return CsvDates.scan(text)
    }

    /** The order the dates prove, else the person's hint; contradictory proof with no clear majority asks. */
    private fun chooseOrder(): DateOrder? {
        val day = stamps.count { it?.provesDayFirst() == true }
        val month = stamps.count { it?.provesMonthFirst() == true }
        return when {
            day > 0 && month > 0 -> hints.dateOrder ?: majority(day, month)
            day > 0 -> DateOrder.DAY_FIRST
            month > 0 -> DateOrder.MONTH_FIRST
            else -> hints.dateOrder
        }
    }

    private fun majority(day: Int, month: Int): DateOrder? = when {
        day > month -> DateOrder.DAY_FIRST
        month > day -> DateOrder.MONTH_FIRST
        else -> null
    }

    private fun row(record: CsvRecord, stamp: RawStamp?): Outcome {
        val libre = layout.format == CsvFormat.LIBREVIEW
        val typeCode = if (libre) recordType(record) else GENERIC
        val column = if (libre) layout.typedValues[typeCode] ?: NO_COLUMN else layout.value
        val early = early(record, typeCode, column)
        return if (early != null) Outcome.Skip(early) else build(record, stamp, typeCode, column)
    }

    private fun early(record: CsvRecord, typeCode: Int, column: Int): SkipReason? = when {
        typeCode == NO_TYPE -> SkipReason.SHORT_ROW
        column == NO_COLUMN -> SkipReason.RECORD_TYPE_IGNORED
        record.cells.size <= maxOf(column, layout.stampReach()) -> SkipReason.SHORT_ROW
        else -> null
    }

    private fun recordType(record: CsvRecord): Int {
        if (layout.recordType >= record.cells.size) return NO_TYPE
        val text = record.cells[layout.recordType].trim()
        val digits = text.isNotEmpty() && text.length <= MAX_TYPE_DIGITS && text.all { it in '0'..'9' }
        return if (digits) text.toInt() else OTHER_TYPE
    }

    private fun build(record: CsvRecord, stamp: RawStamp?, typeCode: Int, column: Int): Outcome {
        val raw = record.cells[column].trim()
        val blank = blankReason(raw)
        val local = stamp?.let { CsvDates.resolve(it, order) }
        val unit = rowUnit(record)
        return when {
            blank != null -> Outcome.Skip(blank)
            local == null -> Outcome.Skip(SkipReason.BAD_DATE)
            else -> withNumber(record, local, number(raw, unit), unit, typeCode)
        }
    }

    private fun withNumber(record: CsvRecord, local: LocalDateTime, num: Num, unit: GlucoseUnit?, typeCode: Int): Outcome = when {
        num is Num.Bad -> Outcome.Skip(num.reason)
        num is Num.Good && unit != null -> reading(record, local, num.text, unit, typeCode)
        else -> Outcome.Skip(SkipReason.BAD_UNIT)
    }

    private fun blankReason(raw: String): SkipReason? = when {
        raw.isEmpty() -> SkipReason.NO_VALUE
        raw.equals("HI", true) || raw.equals("LO", true) -> SkipReason.OUT_OF_METER_RANGE
        else -> null
    }

    private fun reading(record: CsvRecord, local: LocalDateTime, text: String, unit: GlucoseUnit, typeCode: Int): Outcome {
        val key = if (layout.format == CsvFormat.LIBREVIEW) "lv:${serial(record)}:$typeCode:$local" else "csv:$local:$text:${unit.symbol}"
        return Outcome.Row(ParsedCsvReading(record.line, local, text, unit, context(record), key))
    }

    private fun number(raw: String, unit: GlucoseUnit?): Num {
        val parsed = DecimalParser.parse(raw)
        val value = parsed?.value
        return when {
            parsed == null || RowNote.OCR_DIGIT_REPAIRED in parsed.notes -> Num.Bad(SkipReason.BAD_NUMBER)
            RowNote.AMBIGUOUS_SEPARATOR in parsed.notes -> Num.Bad(SkipReason.AMBIGUOUS_NUMBER)
            value == null || value.signum() <= 0 || value.scale() > MAX_SCALE -> Num.Bad(SkipReason.BAD_NUMBER)
            unit != null && !Plausible.ok(value, unit) -> Num.Bad(SkipReason.IMPLAUSIBLE)
            else -> Num.Good(value.toPlainString())
        }
    }

    private fun rowUnit(record: CsvRecord): GlucoseUnit? {
        val raw = cell(record, layout.unitColumn).trim()
        return if (raw.isEmpty()) fixedUnit else CsvAliases.unitCell(raw)
    }

    private fun context(record: CsvRecord): GlucoseContext =
        if (layout.context < 0) GlucoseContext.UNSPECIFIED else CsvAliases.mealOf(cell(record, layout.context))

    private fun serial(record: CsvRecord): String = cell(record, layout.serial).trim().filter {
        it.code >= SPACE && it != DEL
    }.take(MAX_SERIAL)

    private sealed interface Outcome {
        class Row(val reading: ParsedCsvReading) : Outcome

        class Skip(val reason: SkipReason) : Outcome
    }

    private sealed interface Num {
        class Good(val text: String) : Num

        class Bad(val reason: SkipReason) : Num
    }

    private companion object {
        const val GENERIC = -1
        const val NO_COLUMN = -1
        const val NO_TYPE = -2
        const val OTHER_TYPE = -3
        const val MAX_TYPE_DIGITS = 3
        const val MAX_SCALE = 3
        const val MAX_SERIAL = 64
        const val SPACE = 32
        const val DEL = '\u007F'
    }
}

/** First [CsvLimits.MAX_SKIP_DETAIL] skips in full, the rest counted. */
private class SkipLog {
    val kept = ArrayList<CsvSkip>()
    var total = 0
        private set

    fun add(line: Int, reason: SkipReason) {
        total += 1
        if (kept.size < CsvLimits.MAX_SKIP_DETAIL) kept += CsvSkip(line, reason)
    }
}

/** What a glucose meter can report, in the unit as printed; stricter than the validator so nothing here is later refused. */
private object Plausible {
    private val mgLow = BigDecimal("10")
    private val mgHigh = BigDecimal("1500")
    private val mmolLow = BigDecimal("0.6")
    private val mmolHigh = BigDecimal("83")

    fun ok(value: BigDecimal, unit: GlucoseUnit): Boolean = if (unit == GlucoseUnit.MG_DL) {
        value >= mgLow && value <= mgHigh
    } else {
        value >= mmolLow && value <= mmolHigh
    }
}
