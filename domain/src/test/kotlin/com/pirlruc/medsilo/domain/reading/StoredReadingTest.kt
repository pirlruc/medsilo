package com.pirlruc.medsilo.domain.reading

import java.math.BigDecimal
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StoredReadingTest {
    private val ok = StoredReading("r1", "GLUCOSE", 1_700_000_000_000L, 3600, "5.4", null, "mmol/L", "FASTING", "CSV_METER", "k1", "b1")

    @Test
    fun aWellFormedRowParsesWithoutTimeOrPlausibilityChecks() {
        val r = StoredReadings.parse(ok)!!
        assertEquals(ReadingKind.GLUCOSE, r.kind)
        assertEquals(Instant.ofEpochMilli(1_700_000_000_000L), r.measuredAt)
        assertEquals(BigDecimal("5.4"), r.value)
        assertEquals(GlucoseContext.FASTING, r.context)
        assertEquals(ReadingSource.CSV_METER, r.source)
        assertEquals("b1", r.batchId)
        val future = StoredReadings.parse(ok.copy(measuredAtMs = Long.MAX_VALUE / 2, valueText = "99999"))
        assertEquals(BigDecimal("99999"), future!!.value)
        val bp = StoredReadings.parse(ok.copy(kind = "BLOOD_PRESSURE", context = null, value2Text = "80", sourceKey = null, batchId = null))!!
        assertEquals(BigDecimal("80"), bp.value2)
        assertNull(bp.sourceKey)
    }

    @Test
    fun anyMalformedFieldGivesNull() {
        for (bad in listOf(
            ok.copy(kind = "glucose"),
            ok.copy(source = "FILE"),
            ok.copy(context = "LUNCH"),
            ok.copy(kind = "WEIGHT"),
            ok.copy(valueText = "5,4"),
            ok.copy(valueText = "-5"),
            ok.copy(valueText = ""),
            ok.copy(valueText = "1.2.3"),
            ok.copy(valueText = "1234567890123456"),
            ok.copy(valueText = "1.1234567890"),
            ok.copy(value2Text = "x"),
            ok.copy(id = " "),
            ok.copy(unit = ""),
            ok.copy(zoneOffsetSec = 64_801),
            ok.copy(zoneOffsetSec = -64_801),
        )) {
            assertNull(StoredReadings.parse(bad), bad.toString())
        }
        assertEquals(64_800, StoredReadings.parse(ok.copy(zoneOffsetSec = 64_800))!!.zoneOffsetSec)
    }
}
