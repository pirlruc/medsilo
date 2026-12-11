package com.pirlruc.medsilo.domain.reading.csv

import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingValidator
import java.time.LocalDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReadingCsvParserTest {
    private fun CsvParseResult.Parsed.reasons(): List<Pair<Int, SkipReason>> = skipped.map { it.line to it.reason }

    @Test
    fun readsLibreViewDayFirstMgDl() {
        val p = CsvFixtures.parsed("libreview-mgdl-dayfirst.csv")
        assertEquals(CsvFormat.LIBREVIEW, p.format)
        assertEquals(GlucoseUnit.MG_DL, p.unit)
        assertEquals(DateOrder.DAY_FIRST, p.dateOrder)
        assertTrue(p.needs.isEmpty())
        assertEquals(listOf("104", "111", "118", "96", "141"), p.rows.map { it.value })
        assertEquals(LocalDateTime.of(2026, 12, 13, 7, 5), p.rows[0].local)
        assertEquals("lv:SYN-0001-AAAA:0:2026-12-13T07:05", p.rows[0].sourceKeyBase)
        assertEquals("lv:SYN-0001-AAAA:1:2026-12-13T07:26", p.rows[2].sourceKeyBase)
        assertEquals("lv:SYN-0001-AAAA:2:2026-12-13T13:00", p.rows[3].sourceKeyBase)
        assertTrue(p.rows.all { it.context == GlucoseContext.UNSPECIFIED && it.unit == GlucoseUnit.MG_DL })
        assertEquals(
            listOf(7 to SkipReason.RECORD_TYPE_IGNORED, 8 to SkipReason.NO_VALUE, 11 to SkipReason.BAD_DATE, 12 to SkipReason.SHORT_ROW),
            p.reasons(),
        )
        assertEquals(p.skipped.size, p.skippedTotal)
        assertEquals(9, p.rows.size + p.skippedTotal)
    }

    @Test
    fun readsLibreViewMmolMonthFirstWithAmPm() {
        val p = CsvFixtures.parsed("libreview-mmol-monthfirst-ampm.csv")
        assertEquals(GlucoseUnit.MMOL_L, p.unit)
        assertEquals(DateOrder.MONTH_FIRST, p.dateOrder)
        assertEquals(listOf("5.8", "6.4", "7.1", "9.9"), p.rows.map { it.value })
        assertEquals(
            listOf(LocalDateTime.of(2026, 12, 13, 7, 5), LocalDateTime.of(2026, 12, 13, 12, 5), LocalDateTime.of(2026, 12, 13, 0, 30), LocalDateTime.of(2026, 12, 13, 23, 45)),
            p.rows.map { it.local },
        )
        assertEquals(listOf(SkipReason.BAD_DATE, SkipReason.BAD_DATE), p.skipped.map { it.reason })
    }

    @Test
    fun readsSemicolonDecimalCommaPortugueseExport() {
        val p = CsvFixtures.parsed("meter-semicolon-decimal-comma.csv")
        assertEquals(CsvFormat.GENERIC_GLUCOSE, p.format)
        assertEquals(DateOrder.DAY_FIRST, p.dateOrder)
        assertEquals(GlucoseUnit.MMOL_L, p.unit)
        assertEquals(listOf("5.6", "7.2", "9.1", "6.0", "5.9"), p.rows.map { it.value })
        assertEquals(
            listOf(GlucoseContext.FASTING, GlucoseContext.BEFORE_MEAL, GlucoseContext.AFTER_MEAL, GlucoseContext.BEDTIME, GlucoseContext.UNSPECIFIED),
            p.rows.map { it.context },
        )
        assertEquals("csv:2026-12-01T07:30:5.6:mmol/L", p.rows[0].sourceKeyBase)
        assertEquals(LocalDateTime.of(2026, 12, 13, 7, 35), p.rows[4].local)
        assertEquals(0, p.skippedTotal)
    }

    @Test
    fun asksForTheUnitInsteadOfGuessing() {
        val p = CsvFixtures.parsed("meter-no-unit.csv")
        assertEquals(setOf(CsvNeed.UNIT), p.needs)
        assertTrue(p.rows.isEmpty() && p.skipped.isEmpty() && p.skippedTotal == 0)
        assertEquals(null, p.unit)
        val mg = CsvFixtures.parsed("meter-no-unit.csv", CsvHints(unit = GlucoseUnit.MG_DL))
        assertTrue(mg.needs.isEmpty())
        assertEquals(listOf("95", "132"), mg.rows.map { it.value })
        assertEquals(listOf(SkipReason.IMPLAUSIBLE), mg.skipped.map { it.reason })
        assertEquals(listOf(GlucoseContext.FASTING, GlucoseContext.UNSPECIFIED), mg.rows.map { it.context })
        val mmol = CsvFixtures.parsed("meter-no-unit.csv", CsvHints(unit = GlucoseUnit.MMOL_L))
        assertEquals(listOf("8.5"), mmol.rows.map { it.value })
        assertEquals(GlucoseContext.BEFORE_MEAL, mmol.rows[0].context)
    }

    @Test
    fun asksForTheDateOrderWhenNothingProvesIt() {
        val p = CsvFixtures.parsed("meter-ambiguous-date.csv")
        assertEquals(setOf(CsvNeed.DATE_ORDER), p.needs)
        assertEquals(GlucoseUnit.MG_DL, p.unit)
        assertTrue(p.rows.isEmpty())
        val day = CsvFixtures.parsed("meter-ambiguous-date.csv", CsvHints(dateOrder = DateOrder.DAY_FIRST))
        assertEquals(LocalDateTime.of(2026, 2, 1, 7, 30), day.rows[0].local)
        val month = CsvFixtures.parsed("meter-ambiguous-date.csv", CsvHints(dateOrder = DateOrder.MONTH_FIRST))
        assertEquals(LocalDateTime.of(2026, 1, 2, 7, 30), month.rows[0].local)
        assertEquals(3, month.rows.size)
    }

    @Test
    fun evidenceOverridesAHintAndTiesAsk() {
        val text = "Timestamp,Glucose (mg/dL)\n13/02/2026 07:30,98\n02/13/2026 07:30,99\n"
        assertEquals(setOf(CsvNeed.DATE_ORDER), (ReadingCsvParser.parse(text) as CsvParseResult.Parsed).needs)
        val hinted = ReadingCsvParser.parse(text, CsvHints(dateOrder = DateOrder.DAY_FIRST)) as CsvParseResult.Parsed
        assertEquals(listOf("98"), hinted.rows.map { it.value })
        assertEquals(listOf(SkipReason.BAD_DATE), hinted.skipped.map { it.reason })
        val clear = "Timestamp,Glucose (mg/dL)\n13/02/2026 07:30,98\n14/02/2026 07:30,99\n02/13/2026 07:30,97\n"
        val chosen = ReadingCsvParser.parse(clear, CsvHints(dateOrder = DateOrder.MONTH_FIRST)) as CsvParseResult.Parsed
        assertEquals(DateOrder.MONTH_FIRST, chosen.dateOrder)
        val majority = ReadingCsvParser.parse(clear) as CsvParseResult.Parsed
        assertEquals(DateOrder.DAY_FIRST, majority.dateOrder)
        assertEquals(listOf(SkipReason.BAD_DATE), majority.skipped.map { it.reason })
    }

    @Test
    fun countsMeterRangeAndBadNumbersWithoutGuessing() {
        val p = CsvFixtures.parsed("meter-hi-lo.csv")
        assertEquals(GlucoseUnit.MG_DL, p.unit)
        assertEquals(listOf("98", "107.25"), p.rows.map { it.value })
        assertEquals(listOf(GlucoseContext.FASTING, GlucoseContext.AFTER_MEAL), p.rows.map { it.context })
        assertEquals(
            listOf(
                SkipReason.OUT_OF_METER_RANGE,
                SkipReason.OUT_OF_METER_RANGE,
                SkipReason.NO_VALUE,
                SkipReason.AMBIGUOUS_NUMBER,
                SkipReason.BAD_NUMBER,
                SkipReason.IMPLAUSIBLE,
                SkipReason.SHORT_ROW,
            ),
            p.skipped.map { it.reason },
        )
        assertEquals(listOf(4, 5, 6, 7, 8, 9, 11), p.skipped.map { it.line })
    }

    @Test
    fun survivesTheHostileFile() {
        val p = CsvFixtures.parsed("hostile-quotes.csv")
        assertEquals(listOf("101"), p.rows.map { it.value })
        assertEquals(4, p.rows[0].line)
        assertEquals(6, p.skippedTotal)
        assertEquals(
            listOf(SkipReason.BAD_NUMBER, SkipReason.BAD_NUMBER, SkipReason.BAD_NUMBER, SkipReason.BAD_NUMBER, SkipReason.BAD_NUMBER, SkipReason.SHORT_ROW),
            p.skipped.map { it.reason },
        )
    }

    @Test
    fun neverMapsDosingFoodOrKetoneColumns() {
        val text = "Date Time,Insulin (units),Carbohydrates,Ketone mmol/L,Blood Glucose mg/dL\n2026-12-01 07:30,4,30,0.4,101\n"
        val p = ReadingCsvParser.parse(text) as CsvParseResult.Parsed
        assertEquals(listOf("101"), p.rows.map { it.value })
        val only = "Date Time,Insulin (units),Carbohydrates\n2026-12-01 07:30,4,30\n"
        assertEquals(UnrecognisedReason.NO_HEADER, (ReadingCsvParser.parse(only) as CsvParseResult.Unrecognised).reason)
        val forbidden = "Date Time,Glucose Insulin mg/dL\n2026-12-01 07:30,101\n"
        assertEquals(UnrecognisedReason.NO_HEADER, (ReadingCsvParser.parse(forbidden) as CsvParseResult.Unrecognised).reason)
    }

    @Test
    fun unrecognisedFilesGetAFixedReason() {
        assertEquals(UnrecognisedReason.EMPTY, (ReadingCsvParser.parse("") as CsvParseResult.Unrecognised).reason)
        assertEquals(UnrecognisedReason.EMPTY, (ReadingCsvParser.parse("\uFEFF \n\n") as CsvParseResult.Unrecognised).reason)
        assertEquals(UnrecognisedReason.NO_HEADER, (ReadingCsvParser.parse("name,age\nann,3") as CsvParseResult.Unrecognised).reason)
        val both = "Device,Serial Number,Device Timestamp,Record Type,Historic Glucose mg/dL,Scan Glucose mmol/L\nx,y,2026-12-01 07:30,0,100,\n"
        assertEquals(UnrecognisedReason.UNIT_CONFLICT, (ReadingCsvParser.parse(both) as CsvParseResult.Unrecognised).reason)
        val late = (1..10).joinToString("\n") { "junk $it" } + "\nDate Time,Glucose mg/dL\n2026-12-01 07:30,100\n"
        assertEquals(UnrecognisedReason.NO_HEADER, (ReadingCsvParser.parse(late) as CsvParseResult.Unrecognised).reason)
        val ninth = (1..9).joinToString("\n") { "junk $it" } + "\nDate Time,Glucose mg/dL\n2026-12-01 07:30,100\n"
        assertEquals(1, (ReadingCsvParser.parse(ninth) as CsvParseResult.Parsed).rows.size)
    }

    @Test
    fun aUnitColumnAppliesPerRowAndAsksWhenCellsAreBlank() {
        val text = "Date Time,Glucose,Unit\n2026-12-01 07:30,100,mg/dL\n2026-12-01 08:30,5.5,mmol/L\n2026-12-01 09:30,5.5,g/dL\n"
        val p = ReadingCsvParser.parse(text) as CsvParseResult.Parsed
        assertEquals(listOf(GlucoseUnit.MG_DL, GlucoseUnit.MMOL_L), p.rows.map { it.unit })
        assertEquals(null, p.unit)
        assertEquals(listOf(SkipReason.BAD_UNIT), p.skipped.map { it.reason })
        val blank = "Date Time,Glucose,Unit\n2026-12-01 07:30,100,\n"
        assertEquals(setOf(CsvNeed.UNIT), (ReadingCsvParser.parse(blank) as CsvParseResult.Parsed).needs)
        val filled = ReadingCsvParser.parse(blank, CsvHints(unit = GlucoseUnit.MG_DL)) as CsvParseResult.Parsed
        assertEquals(1, filled.rows.size)
    }

    @Test
    fun aHeaderUnitBeatsAHint() {
        val text = "Date Time,Glucose mg/dL\n2026-12-01 07:30,100\n"
        val p = ReadingCsvParser.parse(text, CsvHints(unit = GlucoseUnit.MMOL_L)) as CsvParseResult.Parsed
        assertEquals(GlucoseUnit.MG_DL, p.rows[0].unit)
    }

    @Test
    fun dateOnlyColumnNeedsATimeOfDay() {
        val p = ReadingCsvParser.parse("Date,Glucose mg/dL\n2026-12-01,100\n2026-12-01 07:00,101\n") as CsvParseResult.Parsed
        assertEquals(listOf("101"), p.rows.map { it.value })
        assertEquals(listOf(SkipReason.BAD_DATE), p.skipped.map { it.reason })
    }

    @Test
    fun capsSkipDetailButCountsEverySkip() {
        val lines = (1..250).joinToString("\n") { "2026-12-01 07:30,HI" }
        val p = ReadingCsvParser.parse("Date Time,Glucose mg/dL\n$lines\n") as CsvParseResult.Parsed
        assertEquals(CsvLimits.MAX_SKIP_DETAIL, p.skipped.size)
        assertEquals(250, p.skippedTotal)
        assertEquals(4, p.skipped[2].line)
    }

    @Test
    fun readingCapIsExactAndOverIsTooLarge() {
        assertEquals(ReadingValidator.MAX_IMPORT_ROWS, CsvLimits.MAX_READINGS)
        fun file(n: Int) = "Date Time,Glucose mg/dL\n" + (0 until n).joinToString("\n") { "2026-12-01 07:${"%02d".format(it % 60)}:${"%02d".format(it / 60 % 60)},100" }
        val ok = ReadingCsvParser.parse(file(CsvLimits.MAX_READINGS)) as CsvParseResult.Parsed
        assertEquals(CsvLimits.MAX_READINGS, ok.rows.size)
        assertEquals(CsvParseResult.TooLarge, ReadingCsvParser.parse(file(CsvLimits.MAX_READINGS + 1)))
        assertEquals(CsvParseResult.TooLarge, ReadingCsvParser.parse("Date Time,Glucose mg/dL\n" + "x\n".repeat(CsvLimits.MAX_RECORDS)))
        assertEquals(CsvParseResult.TooLarge, ReadingCsvParser.parse("Date Time,Glucose mg/dL\n" + "9".repeat(CsvLimits.MAX_CELL_CHARS + 1)))
    }

    @Test
    fun theSourceKeyNeverHoldsAZoneOrNoteText() {
        val p = CsvFixtures.parsed("meter-semicolon-decimal-comma.csv")
        assertTrue(p.rows.all { it.sourceKeyBase.startsWith("csv:") && !it.sourceKeyBase.contains("Europe") && !it.sourceKeyBase.contains("jejum", true) })
    }

    private fun one(line: String, header: String = "Date Time,Glucose mg/dL"): CsvParseResult.Parsed = ReadingCsvParser.parse("$header\n$line\n") as CsvParseResult.Parsed

    @Test
    fun plausibleBoundsAreInclusiveInEachUnit() {
        fun reasons(unit: String, vararg values: String) = values.map { one("2026-12-01 07:30,$it", "Date Time,Glucose $unit").skipped.firstOrNull()?.reason }
        assertEquals(listOf(null, null, SkipReason.IMPLAUSIBLE, SkipReason.IMPLAUSIBLE), reasons("mg/dL", "10", "1500", "9.9", "1501"))
        assertEquals(listOf(null, null, SkipReason.IMPLAUSIBLE, SkipReason.IMPLAUSIBLE), reasons("mmol/L", "0.6", "83", "0.5", "84"))
    }

    @Test
    fun rejectsOddNumbersWithoutRepairingThem() {
        for (bad in listOf("-5", "0", "5.1234", "1O0", "l00", "abc", "1e3", "")) {
            assertEquals(0, one("2026-12-01 07:30,$bad").rows.size, bad)
        }
        assertEquals(SkipReason.BAD_NUMBER, one("2026-12-01 07:30,1O0").skipped[0].reason)
        assertEquals(SkipReason.BAD_NUMBER, one("2026-12-01 07:30,-5").skipped[0].reason)
    }

    @Test
    fun readsUnitSpellingsInHeaders() {
        assertEquals(GlucoseUnit.MMOL_L, one("2026-12-01 07:30,5,5", "Date Time,Glucose mmoll,x").unit)
        assertEquals(GlucoseUnit.MMOL_L, one("2026-12-01 07:30,5", "Date Time,Glucose mmol L").unit)
        assertEquals(GlucoseUnit.MG_DL, one("2026-12-01 07:30,50", "Date Time,Glucose mgdl").unit)
    }

    @Test
    fun libreViewRecordTypeEdges() {
        val head = "Device,Serial Number,Device Timestamp,Record Type,Historic Glucose mg/dL,Scan Glucose mg/dL"
        val text = "$head\nd,SN\u0001\u007F-1,2026-12-01 07:30,x,100,\nd,SN,2026-12-01 07:31,,100,\nd,SN,2026-12-01 07:32,2,,\nd,SN,2026-12-01 07:33,1234,,\nd,SN,2026-12-01 07:34\nd,SN,2026-12-01 07:35,0,100,"
        val p = ReadingCsvParser.parse(text) as CsvParseResult.Parsed
        assertEquals(listOf(SkipReason.RECORD_TYPE_IGNORED, SkipReason.RECORD_TYPE_IGNORED, SkipReason.RECORD_TYPE_IGNORED, SkipReason.RECORD_TYPE_IGNORED, SkipReason.SHORT_ROW), p.skipped.map { it.reason })
        assertEquals(listOf("lv:SN:0:2026-12-01T07:35"), p.rows.map { it.sourceKeyBase })
        val withSerial = ReadingCsvParser.parse("$head\nd,SN\u0001\u007F-1,2026-12-01 07:30,0,100,") as CsvParseResult.Parsed
        assertEquals("lv:SN-1:0:2026-12-01T07:30", withSerial.rows[0].sourceKeyBase)
        val longSerial = ReadingCsvParser.parse("$head\nd,${"S".repeat(300)},2026-12-01 07:30,0,100,") as CsvParseResult.Parsed
        assertEquals(64, longSerial.rows[0].sourceKeyBase.split(":")[1].length)
    }

    @Test
    fun separateDateAndTimeColumnsAndMonthFirstMajority() {
        val p = ReadingCsvParser.parse("Date;Time;Value mg/dL\n12/13/2026;07:30;100\n12/14/2026;07:30;101\n13/12/2026;07:30;102\n") as CsvParseResult.Parsed
        assertEquals(DateOrder.MONTH_FIRST, p.dateOrder)
        assertEquals(listOf("100", "101"), p.rows.map { it.value })
        val short = ReadingCsvParser.parse("Date;Time;Value mg/dL\n2026-12-01;07:30\n") as CsvParseResult.Parsed
        assertEquals(listOf(SkipReason.SHORT_ROW), short.skipped.map { it.reason })
    }

    @Test
    fun aBadUnitCellBeatsNothingButANumberErrorWins() {
        val p = ReadingCsvParser.parse("Date Time,Glucose,Unit\n2026-12-01 07:30,abc,xx\n") as CsvParseResult.Parsed
        assertEquals(listOf(SkipReason.BAD_NUMBER), p.skipped.map { it.reason })
    }
}
