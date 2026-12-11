package com.pirlruc.medsilo.domain.reading.health

import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingTestData.NOW
import com.pirlruc.medsilo.domain.reading.ReadingValidator
import java.math.BigDecimal
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HealthRecordMapperTest {
    private val offset = { _: Instant -> 3600 }
    private val ms = 1_700_000_000_000L

    private fun glucose(mmol: Double, id: String = "id1", relation: Int = 0, off: Int? = null) = HealthRecordMapper.glucose(HcGlucoseSample(id, ms, off, mmol, relation), offset)

    @Test
    fun glucoseMapsToThreeDecimalsAndKeepsOnlyTheIdTimeAndRelation() {
        val d = glucose(5.4166666, relation = HealthRecordMapper.MEAL_FASTING, off = -7200)!!
        assertEquals(ReadingKind.GLUCOSE, d.kind)
        assertEquals("5.417", d.value)
        assertEquals("mmol/L", d.unit)
        assertNull(d.value2)
        assertEquals(Instant.ofEpochMilli(ms), d.measuredAt)
        assertEquals(-7200, d.zoneOffsetSec)
        assertEquals("hc:id1", d.sourceKey)
        assertEquals(GlucoseContext.FASTING, d.context)
        assertEquals("6", glucose(6.0)!!.value)
    }

    @Test
    fun missingOffsetUsesTheDeviceOffsetAtThatInstant() {
        assertEquals(3600, glucose(5.0)!!.zoneOffsetSec)
        val seen = mutableListOf<Instant>()
        HealthRecordMapper.weight(HcWeightSample("w", ms, null, 70.0)) {
            seen += it
            0
        }
        assertEquals(listOf(Instant.ofEpochMilli(ms)), seen)
        val given = HealthRecordMapper.weight(HcWeightSample("w", ms, 0, 70.0)) { error("not asked") }
        assertEquals(0, given!!.zoneOffsetSec)
    }

    @Test
    fun relationToMealMapping() {
        assertEquals(GlucoseContext.FASTING, HealthRecordMapper.context(2))
        assertEquals(GlucoseContext.BEFORE_MEAL, HealthRecordMapper.context(3))
        assertEquals(GlucoseContext.AFTER_MEAL, HealthRecordMapper.context(4))
        for (other in listOf(0, 1, 5, -1, 99)) assertEquals(GlucoseContext.UNSPECIFIED, HealthRecordMapper.context(other))
    }

    @Test
    fun unusableSamplesAreSkippedAndCounted() {
        assertNull(glucose(Double.NaN))
        assertNull(glucose(Double.POSITIVE_INFINITY))
        assertNull(glucose(5.0, id = " "))
        val result = HealthRecordMapper.glucose(
            listOf(
                HcGlucoseSample("a", ms, 0, 5.0, 0),
                HcGlucoseSample("", ms, 0, 5.0, 0),
                HcGlucoseSample("b", ms, 0, Double.NaN, 0),
            ),
            offset,
        )
        assertEquals(listOf("hc:a"), result.drafts.map { it.sourceKey })
        assertEquals(2, result.skipped)
    }

    @Test
    fun pressureAndWeight() {
        val p = HealthRecordMapper.pressure(HcPressureSample("p", ms, null, 120.04, 79.96), offset)!!
        assertEquals(ReadingKind.BLOOD_PRESSURE, p.kind)
        assertEquals("120", p.value)
        assertEquals("80", p.value2)
        assertEquals("mmHg", p.unit)
        assertNull(p.context)
        assertEquals("hc:p", p.sourceKey)
        assertNull(HealthRecordMapper.pressure(HcPressureSample("p", ms, 0, Double.NaN, 80.0), offset))
        assertNull(HealthRecordMapper.pressure(HcPressureSample("p", ms, 0, 120.0, Double.NaN), offset))
        assertNull(HealthRecordMapper.pressure(HcPressureSample("", ms, 0, 120.0, 80.0), offset))
        val w = HealthRecordMapper.weight(HcWeightSample("w", ms, 0, 72.4567), offset)!!
        assertEquals("72.457", w.value)
        assertEquals("kg", w.unit)
        assertNull(HealthRecordMapper.weight(HcWeightSample("w", ms, 0, Double.NEGATIVE_INFINITY), offset))
        assertNull(HealthRecordMapper.weight(HcWeightSample(" ", ms, 0, 70.0), offset))
        assertEquals(1, HealthRecordMapper.pressure(listOf(HcPressureSample("p", ms, 0, 120.0, 80.0)), offset).drafts.size)
        assertEquals(1, HealthRecordMapper.weight(listOf(HcWeightSample("w", ms, 0, 70.0), HcWeightSample("", ms, 0, 70.0)), offset).skipped)
    }

    @Test
    fun mappedDraftsPassTheValidator() {
        val drafts = listOf(
            glucose(5.4)!!,
            HealthRecordMapper.pressure(HcPressureSample("p", ms, 0, 120.0, 80.0), offset)!!,
            HealthRecordMapper.weight(HcWeightSample("w", ms, 0, 72.4), offset)!!,
        )
        for (d in drafts) assertEquals(emptySet<Any>(), ReadingValidator.check(d, NOW))
    }

    @Test
    fun everyWholeMgdlSurvivesTheRoundTripThroughHealthConnectMmol() {
        val catalogue = AnalyteCatalogue.default
        val glucose = catalogue.byId("glucose")!!
        val unit = catalogue.unitOf(glucose, "mmol/L")!!
        for (mg in 10..1500) {
            val mmol = mg / 18.016
            val draft = glucose(mmol)!!
            assertEquals(BigDecimal(mg), catalogue.canonical(glucose, unit, BigDecimal(draft.value)), "mg/dL $mg")
        }
    }
}
