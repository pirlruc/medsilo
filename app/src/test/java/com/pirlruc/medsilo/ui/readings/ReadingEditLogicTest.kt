package com.pirlruc.medsilo.ui.readings

import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ReadingSaveResult
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import io.kotest.property.Arb
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingEditLogicTest {
    private val clock = EditClock(ReadingSamples.NOW, ReadingSamples.ZONE)
    private val mmol = GlucoseSetting(GlucoseUnit.MMOL_L, GlucoseRange.DEFAULT)
    private val today = LocalDate.of(2026, 3, 4).toEpochDay()

    private fun editing(form: ReadingForm) = ReadingEditReducer.reduce(ReadingEditUiState.Loading, ReadingEditResult.Loaded(form), clock)

    private fun reduce(state: ReadingEditUiState, vararg actions: ReadingEditAction) = actions.fold(state) { s, a -> ReadingEditReducer.reduce(s, a, clock) }

    @Test
    fun blankFormsStartNowInTheRightUnit() {
        val glucose = ReadingForms.blank(ReadingKind.GLUCOSE, clock, mmol)
        assertEquals(today, glucose.epochDay)
        assertEquals(12 * 60, glucose.minute)
        assertEquals("mmol/L", glucose.unit)
        assertEquals(GlucoseContext.UNSPECIFIED, glucose.context)
        assertEquals("mmHg", ReadingForms.blank(ReadingKind.BLOOD_PRESSURE, clock, mmol).unit)
        val weight = ReadingForms.blank(ReadingKind.WEIGHT, clock, mmol)
        assertEquals("kg", weight.unit)
        assertNull(weight.context)
    }

    @Test
    fun onlyManualReadingsOfTheSameKindAreEditableAndKeepTheirInstant() {
        val (g1) = ReadingSamples.glucoseWeek
        val form = ReadingForms.of(g1, ReadingKind.GLUCOSE)!!
        assertEquals("96", form.value)
        assertEquals(g1.measuredAt, ReadingForms.draft(form, ReadingSamples.ZONE).measuredAt)
        assertNull(ReadingForms.of(g1, ReadingKind.WEIGHT))
        assertNull(ReadingForms.of(ReadingSamples.glucoseWeek[4], ReadingKind.GLUCOSE))
        val bp = ReadingForms.of(ReadingSamples.pressures[0], ReadingKind.BLOOD_PRESSURE)!!
        assertEquals("79", bp.value2)
        assertEquals("79", ReadingForms.draft(bp, ReadingSamples.ZONE).value2)
        assertNull(ReadingForms.draft(form.copy(value2 = "9"), ReadingSamples.ZONE).value2)
        val moved = reduce(editing(form), ReadingEditEvent.SetTime(8 * 60)) as ReadingEditUiState.Editing
        assertNull(moved.form.original)
        assertEquals(ReadingSamples.NOW.minusSeconds(4 * 3_600), ReadingForms.draft(moved.form, ReadingSamples.ZONE).measuredAt)
    }

    @Test
    fun loadingGivesAFormOrMissing() {
        assertEquals(ReadingEditUiState.Missing, reduce(ReadingEditUiState.Loading, ReadingEditResult.Loaded(null)))
        assertEquals(ReadingEditUiState.Loading, reduce(ReadingEditUiState.Loading, ReadingEditEvent.Save))
        val state = editing(ReadingForms.blank(ReadingKind.GLUCOSE, clock, GlucoseSetting.DEFAULT)) as ReadingEditUiState.Editing
        assertTrue(ReadingIssue.VALUE_INVALID in state.issues)
    }

    @Test
    fun editsUpdateTheFormAndItsIssues() {
        val start = editing(ReadingForms.blank(ReadingKind.BLOOD_PRESSURE, clock, GlucoseSetting.DEFAULT))
        val typed = reduce(
            start,
            ReadingEditEvent.SetValue("120"),
            ReadingEditEvent.SetValue2("130"),
            ReadingEditEvent.SetUnit("mmHg"),
            ReadingEditEvent.SetContext(GlucoseContext.FASTING),
            ReadingEditEvent.SetDate(today - 1),
            ReadingEditEvent.SetTime(99_999),
        ) as ReadingEditUiState.Editing
        assertNull(typed.form.context)
        assertEquals(today - 1, typed.form.epochDay)
        assertEquals(ReadingEditReducer.MINUTES_PER_DAY - 1, typed.form.minute)
        assertEquals(setOf(ReadingIssue.DIASTOLIC_NOT_BELOW_SYSTOLIC), typed.issues)
        val refused = reduce(typed, ReadingEditEvent.Save) as ReadingEditUiState.Editing
        assertTrue(refused.form.showIssues)
        val fixed = reduce(refused, ReadingEditEvent.SetValue2("80"))
        assertEquals(ReadingEditUiState.Saving::class, reduce(fixed, ReadingEditEvent.Save)::class)
        val glucose = reduce(editing(ReadingForms.blank(ReadingKind.GLUCOSE, clock, GlucoseSetting.DEFAULT)), ReadingEditEvent.SetContext(GlucoseContext.BEDTIME))
        assertEquals(GlucoseContext.BEDTIME, (glucose as ReadingEditUiState.Editing).form.context)
    }

    @Test
    fun saveResultsEndTheFormOrSayWhy() {
        val form = ReadingForms.blank(ReadingKind.WEIGHT, clock, GlucoseSetting.DEFAULT).copy(value = "72.4")
        val saving = reduce(editing(form), ReadingEditEvent.Save)
        assertEquals(ReadingEditUiState.Saving(form), saving)
        assertEquals(saving, reduce(saving, ReadingEditEvent.Save))
        assertEquals(ReadingEditUiState.Saved, reduce(saving, ReadingEditResult.SaveDone(ReadingSaveResult.Saved("x"))))
        val invalid = reduce(saving, ReadingEditResult.SaveDone(ReadingSaveResult.Invalid(setOf(ReadingIssue.UNIT_UNKNOWN)))) as ReadingEditUiState.Editing
        assertEquals(setOf(ReadingIssue.UNIT_UNKNOWN), invalid.issues)
        assertNull(invalid.message)
        assertEquals(EditMessage.NOT_FOUND, (reduce(saving, ReadingEditResult.SaveDone(ReadingSaveResult.NotFound)) as ReadingEditUiState.Editing).message)
        assertEquals(EditMessage.LOCKED, (reduce(saving, ReadingEditResult.SaveDone(ReadingSaveResult.Locked)) as ReadingEditUiState.Editing).message)
        val failed = reduce(saving, ReadingEditResult.SaveDone(null)) as ReadingEditUiState.Editing
        assertEquals(EditMessage.FAILED, failed.message)
        assertNull((reduce(failed, ReadingEditEvent.DismissMessage) as ReadingEditUiState.Editing).message)
        assertEquals(EditMessage.FAILED, (reduce(failed, ReadingEditEvent.SetValue("72")) as ReadingEditUiState.Editing).message)
        assertEquals(ReadingEditUiState.Saved, reduce(ReadingEditUiState.Saved, ReadingEditEvent.Save))
    }

    private val actions: Arb<ReadingEditAction> = Arb.choice(
        Arb.element(ReadingEditEvent.Save, ReadingEditEvent.DismissMessage, ReadingEditResult.Loaded(null), ReadingEditResult.SaveDone(null)),
        Arb.string(0..4).map { ReadingEditEvent.SetValue(it) },
        Arb.int(-10..2_000).map { ReadingEditEvent.SetTime(it) },
    )

    @Test
    fun closedIsTerminal(): Unit = runBlocking {
        checkAll(Arb.list(actions, 0..15)) { sequence ->
            assertEquals(ReadingEditUiState.Closed, reduce(ReadingEditUiState.Closed, *sequence.toTypedArray()))
        }
    }
}
