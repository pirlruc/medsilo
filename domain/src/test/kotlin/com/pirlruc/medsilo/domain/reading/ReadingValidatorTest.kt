package com.pirlruc.medsilo.domain.reading

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.reading.ReadingTestData.NOW
import com.pirlruc.medsilo.domain.reading.ReadingTestData.draft
import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReadingValidatorTest {
    private fun check(d: ReadingDraft) = ReadingValidator.check(d, NOW)

    @Test
    fun validGlucoseInBothUnitsPasses() {
        assertEquals(emptySet<ReadingIssue>(), check(draft(value = "96")))
        assertEquals(emptySet<ReadingIssue>(), check(draft(value = "5.4", unit = "mmol/L")))
        assertEquals(emptySet<ReadingIssue>(), check(draft(value = "5.425", unit = "mmol/L")))
    }

    @Test
    fun glucoseIssues() {
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), check(draft(value = "abc")))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), check(draft(value = "0")))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), check(draft(value = "-5")))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), check(draft(value = "1.2345")))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), check(draft(value = "1.2.3")))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), check(draft(value = "1234567890123456")))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), check(draft(value = "1.1234567891")))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), check(draft(value = "")))
        assertEquals(setOf(ReadingIssue.UNIT_UNKNOWN), check(draft(unit = "g/L")))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), check(draft(value = "9")))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), check(draft(value = "1501")))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), check(draft(value = "0.5", unit = "mmol/L")))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), check(draft(value = "100", unit = "mmol/L")))
        assertEquals(setOf(ReadingIssue.VALUE2_INVALID), check(draft(value2 = "80")))
        assertEquals(setOf(ReadingIssue.UNIT_UNKNOWN, ReadingIssue.VALUE_INVALID), check(draft(value = "x", unit = "")))
        assertEquals(emptySet<ReadingIssue>(), check(draft(value = "10")))
        assertEquals(emptySet<ReadingIssue>(), check(draft(value = "1500")))
    }

    @Test
    fun glucoseWithoutACatalogueGlucoseHasUnknownUnit() {
        val none = AnalyteCatalogue.of(emptyList())
        assertEquals(setOf(ReadingIssue.UNIT_UNKNOWN), ReadingValidator.check(draft(value = "96"), NOW, none))
    }

    @Test
    fun timeAndContextRules() {
        assertEquals(emptySet<ReadingIssue>(), check(draft(at = NOW.plusSeconds(300))))
        assertEquals(setOf(ReadingIssue.TIME_IN_FUTURE), check(draft(at = NOW.plusSeconds(301))))
        val bp = draft(ReadingKind.BLOOD_PRESSURE, "120", "80", "mmHg", context = GlucoseContext.FASTING)
        assertEquals(setOf(ReadingIssue.CONTEXT_NOT_ALLOWED), check(bp))
        assertEquals(emptySet<ReadingIssue>(), check(draft(context = GlucoseContext.FASTING)))
    }

    @Test
    fun bloodPressure() {
        fun bp(s: String, d: String?, unit: String = "mmHg") = check(draft(ReadingKind.BLOOD_PRESSURE, s, d, unit))
        assertEquals(emptySet<ReadingIssue>(), bp("120", "80"))
        assertEquals(emptySet<ReadingIssue>(), bp("120.5", "80", "MMHG"))
        assertEquals(setOf(ReadingIssue.VALUE2_INVALID), bp("120", null))
        assertEquals(setOf(ReadingIssue.VALUE2_INVALID), bp("120", "8x"))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), bp("1x0", "80"))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), bp("120.55", "80"))
        assertEquals(setOf(ReadingIssue.UNIT_UNKNOWN), bp("120", "80", "kPa"))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), bp("29", "20"))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), bp("301", "80"))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), bp("120", "19"))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), bp("250", "201"))
        assertEquals(setOf(ReadingIssue.DIASTOLIC_NOT_BELOW_SYSTOLIC), bp("80", "80"))
        assertEquals(setOf(ReadingIssue.DIASTOLIC_NOT_BELOW_SYSTOLIC), bp("70", "90"))
    }

    @Test
    fun weight() {
        fun w(v: String, unit: String = "kg", v2: String? = null) = check(draft(ReadingKind.WEIGHT, v, v2, unit))
        assertEquals(emptySet<ReadingIssue>(), w("72.5"))
        assertEquals(emptySet<ReadingIssue>(), w("2"))
        assertEquals(emptySet<ReadingIssue>(), w("500"))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), w("1.9"))
        assertEquals(setOf(ReadingIssue.VALUE_IMPLAUSIBLE), w("500.1"))
        assertEquals(setOf(ReadingIssue.VALUE_INVALID), w("72.5555"))
        assertEquals(setOf(ReadingIssue.UNIT_UNKNOWN), w("72", "lb"))
        assertEquals(setOf(ReadingIssue.VALUE2_INVALID), w("72", v2 = "1"))
    }

    @Test
    fun cleanTrimsAndConvertsALoneDecimalComma() {
        val cleaned = ReadingValidator.clean(draft(value = " 5,4 ", value2 = "1,000.5", unit = "  mmol/L "))
        assertEquals("5.4", cleaned.value)
        assertEquals("1,000.5", cleaned.value2)
        assertEquals("mmol/L", cleaned.unit)
        assertEquals("5.4", ReadingValidator.clean(draft(value = "5.4")).value)
        assertEquals("1,2,3", ReadingValidator.clean(draft(value = "1,2,3")).value)
    }

    @Test
    fun batchLimit() {
        val d = draft()
        assertEquals(emptySet<ReadingIssue>(), ReadingValidator.checkBatch(List(ReadingValidator.MAX_IMPORT_ROWS) { d }))
        assertEquals(setOf(ReadingIssue.TOO_MANY_ROWS), ReadingValidator.checkBatch(List(ReadingValidator.MAX_IMPORT_ROWS + 1) { d }))
    }

    @Test
    fun toReadingBuildsOnlyValidDrafts() {
        val ok = draft(ReadingKind.BLOOD_PRESSURE, "120", "80", "mmHg")
        val reading = requireNotNull(ReadingValidator.toReading(ok, "r1", ReadingSource.MANUAL, "b1", NOW))
        assertEquals(BigDecimal("120"), reading.value)
        assertEquals(BigDecimal("80"), reading.value2)
        assertEquals("b1", reading.batchId)
        assertEquals(ReadingSource.MANUAL, reading.source)
        assertNull(ReadingValidator.toReading(draft(value = "abc"), "r2", ReadingSource.MANUAL, null, NOW))
        val g = requireNotNull(ReadingValidator.toReading(draft(value = "5.4", unit = "mmol/L"), "r3", ReadingSource.CSV_METER, null, NOW))
        assertEquals(BigDecimal("5.4"), g.value)
        assertNull(g.value2)
    }

    @Test
    fun importedDraftsNeedAUsableSourceKey() {
        fun issues(key: String?) = ReadingValidator.checkImported(draft().copy(sourceKey = key), NOW)
        assertEquals(emptySet<ReadingIssue>(), issues("hc:1"))
        assertEquals(emptySet<ReadingIssue>(), issues("k".repeat(ReadingValidator.MAX_SOURCE_KEY)))
        assertEquals(setOf(ReadingIssue.SOURCE_KEY_INVALID), issues(null))
        assertEquals(setOf(ReadingIssue.SOURCE_KEY_INVALID), issues("  "))
        assertEquals(setOf(ReadingIssue.SOURCE_KEY_INVALID), issues("k".repeat(ReadingValidator.MAX_SOURCE_KEY + 1)))
        val both = ReadingValidator.checkImported(draft(value = "x").copy(sourceKey = null), NOW)
        assertEquals(setOf(ReadingIssue.VALUE_INVALID, ReadingIssue.SOURCE_KEY_INVALID), both)
    }
}
