package com.pirlruc.medsilo.ui.medication

import androidx.lifecycle.ViewModelStore
import com.pirlruc.medsilo.data.AsNeededResult
import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.DoseLogResult
import com.pirlruc.medsilo.data.MedicationSaveResult
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.domain.medication.StockEventKind
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.createdIn
import java.io.IOException
import java.math.BigDecimal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Every medication view model on the fake: loading, writes, failures, and the terminal wipe on vault close. */
@OptIn(ExperimentalCoroutinesApi::class)
class MedicationViewModelsTest {
    private val data = FakeMedicationData()
    private val store = ViewModelStore()
    private val main = UnconfinedTestDispatcher()
    private val today = MedSamples.TODAY
    private var ids = 0x500

    private fun newId(): String = MedSamples.uuid(ids++)

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        data.medications.value = listOf(MedSamples.tabletA, MedSamples.syrupB, MedSamples.prn, MedSamples.archived)
        data.schedules.value = listOf(MedSamples.daily, MedSamples.weekdays)
    }

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    // List

    @Test
    fun theListFollowsTheDataAndRetriesAfterAFailure() {
        data.failRead = IOException("synthetic")
        val model = createdIn(store) { MedicationListViewModel(data) }
        assertEquals(MedicationListUiState.Open(Load.Failed), model.state.value)
        data.failRead = null
        model.retry()
        assertEquals(4, ((model.state.value as MedicationListUiState.Open).medications as Load.Ready).value.size)
        data.medications.value = listOf(MedSamples.tabletA)
        assertEquals(MedicationListUiState.Open(Load.Ready(listOf(MedSamples.tabletA))), model.state.value)
        data.closeVault()
        assertEquals(MedicationListUiState.Closed, model.state.value)
        data.medications.value = emptyList()
        model.retry()
        assertEquals(MedicationListUiState.Closed, model.state.value)
    }

    // Medicine form

    private fun edit(id: String?) = createdIn(store) { MedicationEditViewModel(id, data, ::newId) }

    private fun MedicationEditViewModel.editing() = state.value as MedicationEditUiState.Editing

    @Test
    fun aNewMedicineIsSavedOnceItIsValid() {
        val model = edit(null)
        assertTrue(model.editing().form.isNew)
        model.onEvent(MedicationEditEvent.Save)
        assertTrue(data.medications.value.size == 4)
        model.onEvent(MedicationEditEvent.SetLabel("Test tablet E"))
        model.onEvent(MedicationEditEvent.SetUnit("tablets"))
        model.onEvent(MedicationEditEvent.Save)
        val id = MedSamples.uuid(0x500)
        assertEquals(MedicationEditUiState.Saved(id, true), model.state.value)
        assertEquals("Test tablet E", data.medications.value.first { it.id == id }.label)
    }

    @Test
    fun anExistingMedicineLoadsWithItsSchedulesAndIsDeletedAfterConfirm() {
        val model = edit(MedSamples.MED_A)
        assertEquals(MedicationForms.of(MedSamples.tabletA), model.editing().form)
        assertEquals(listOf(MedSamples.daily), model.editing().schedules)
        model.onEvent(MedicationEditEvent.ConfirmDelete)
        assertTrue(data.deleted.isEmpty())
        model.onEvent(MedicationEditEvent.AskDelete)
        model.onEvent(MedicationEditEvent.ConfirmDelete)
        assertEquals(listOf(MedSamples.MED_A), data.deleted)
        assertEquals(MedicationEditUiState.Deleted, model.state.value)
    }

    @Test
    fun theReminderSwitchIsSavedWithTheMedicine() {
        val model = edit(MedSamples.MED_A)
        assertTrue(model.editing().form.remindersEnabled)
        model.onEvent(MedicationEditEvent.SetReminders(false))
        model.onEvent(MedicationEditEvent.Save)
        assertEquals(false, data.medications.value.first { it.id == MedSamples.MED_A }.remindersEnabled)
    }

    @Test
    fun schedulesThatArriveBeforeTheMedicineAreStillShown() {
        // A reopened vault answers the two reads in any order; the schedules must not be lost when they come first.
        val gate = CompletableDeferred<Unit>()
        data.medicationsGate = gate
        val model = edit(MedSamples.MED_A)
        assertEquals(MedicationEditUiState.Loading, model.state.value)
        gate.complete(Unit)
        assertEquals(listOf(MedSamples.daily), model.editing().schedules)
        data.schedules.value = data.schedules.value + MedSamples.everyN
        assertEquals(listOf(MedSamples.daily, MedSamples.everyN), model.editing().schedules)
    }

    @Test
    fun aMissingMedicineOrAFailedReadShowsMissing() {
        assertEquals(MedicationEditUiState.Missing, edit(MedSamples.uuid(0x99)).state.value)
        data.failRead = IOException("synthetic")
        val failing = createdIn(ViewModelStore()) { MedicationEditViewModel(MedSamples.MED_A, data, ::newId) }
        assertEquals(MedicationEditUiState.Missing, failing.state.value)
    }

    @Test
    fun failedMedicineWritesKeepTheFormWithAMessage() {
        val model = edit(MedSamples.MED_A)
        data.saveResult = MedicationSaveResult.Locked
        model.onEvent(MedicationEditEvent.Save)
        assertEquals(MedicationMessage.LOCKED, model.editing().message)
        data.saveResult = null
        data.failWrite = IllegalStateException("closed")
        model.onEvent(MedicationEditEvent.Save)
        assertEquals(MedicationMessage.FAILED, model.editing().message)
        data.failWrite = null
        data.deleteResult = DeleteResult.Locked
        model.onEvent(MedicationEditEvent.AskDelete)
        model.onEvent(MedicationEditEvent.ConfirmDelete)
        assertEquals(MedicationMessage.LOCKED, model.editing().message)
    }

    @Test
    fun aVaultCloseDuringASaveWipesTheDraftAndDropsTheLateResult() {
        val model = edit(MedSamples.MED_A)
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(MedicationEditEvent.SetLabel("Draft"))
        model.onEvent(MedicationEditEvent.Save)
        assertTrue(model.editing().busy)
        data.closeVault()
        assertEquals(MedicationEditUiState.Closed, model.state.value)
        gate.complete(Unit)
        model.onEvent(MedicationEditEvent.SetLabel("After"))
        assertEquals(MedicationEditUiState.Closed, model.state.value)
        assertEquals(0, data.watchers)
    }

    // Schedule editor

    private fun schedule(id: String?) = createdIn(store) { ScheduleEditViewModel(MedSamples.MED_A, id, data, { MedSamples.NOW }, { MedSamples.ZONE }, ::newId) }

    private fun ScheduleEditViewModel.editing() = state.value as ScheduleEditUiState.Editing

    @Test
    fun aNewScheduleIsSavedAndAnExistingOneIsCorrectedInPlace() {
        val model = schedule(null)
        assertEquals(today, model.editing().today)
        model.onEvent(ScheduleEditEvent.AddTime(1200))
        model.onEvent(ScheduleEditEvent.Save)
        assertEquals(ScheduleEditUiState.Saved, model.state.value)
        assertEquals(listOf(480, 1200), data.schedules.value.last().timesMinutes)
        val existing = createdIn(ViewModelStore()) {
            ScheduleEditViewModel(MedSamples.MED_A, MedSamples.SCHED_A, data, { MedSamples.NOW }, { MedSamples.ZONE }, ::newId)
        }
        existing.onEvent(ScheduleEditEvent.SetDose("2"))
        existing.onEvent(ScheduleEditEvent.Save)
        assertEquals(BigDecimal("2"), data.schedules.value.first { it.id == MedSamples.SCHED_A }.doseUnits)
    }

    @Test
    fun removeEndsTheScheduleAfterTodayAndNeverDeletesIt() {
        val model = schedule(MedSamples.SCHED_A)
        model.onEvent(ScheduleEditEvent.AskRemove)
        model.onEvent(ScheduleEditEvent.ConfirmRemove)
        assertEquals(listOf(MedSamples.SCHED_A to today), data.ended)
        assertEquals(ScheduleEditUiState.Saved, model.state.value)
        assertEquals(today, data.schedules.value.first { it.id == MedSamples.SCHED_A }.endDay)
    }

    @Test
    fun aScheduleOfAnotherMedicineIsMissingAndRefusalsShowIssues() {
        assertEquals(ScheduleEditUiState.Missing, schedule(MedSamples.SCHED_B).state.value)
        val model = createdIn(ViewModelStore()) {
            ScheduleEditViewModel(MedSamples.MED_A, null, data, { MedSamples.NOW }, { MedSamples.ZONE }, ::newId)
        }
        data.saveResult = MedicationSaveResult.Invalid(setOf(MedicationIssue.DATE_RANGE_INVALID))
        model.onEvent(ScheduleEditEvent.Save)
        assertEquals(setOf(MedicationIssue.DATE_RANGE_INVALID), model.editing().issues)
        data.saveResult = MedicationSaveResult.NotFound
        model.onEvent(ScheduleEditEvent.Save)
        assertTrue(data.schedules.value.none { it.medicationId == MedSamples.MED_A && it.id != MedSamples.SCHED_A })
        model.onEvent(ScheduleEditEvent.SetDose("1"))
        model.onEvent(ScheduleEditEvent.Save)
        assertEquals(MedicationMessage.NOT_FOUND, model.editing().message)
        data.closeVault()
        assertEquals(ScheduleEditUiState.Closed, model.state.value)
    }

    // Today

    private fun today() = createdIn(store) { TodayViewModel(data, { MedSamples.NOW }, { MedSamples.ZONE }) }

    private fun TodayViewModel.open() = state.value as TodayUiState.Open

    @Test
    fun todayListsScheduledSlotsOnlyAndLogsLastWriterWins() {
        val model = today()
        val slots = (model.open().slots as Load.Ready).value
        // 2026-12-11 is a Friday: the daily schedule twice and the weekday schedule once; never the PRN or archived one.
        assertEquals(listOf(480, 540, 1200), slots.map { it.slot.minute })
        assertTrue(slots.all { it.outcome == null })
        val morning = slots.first().slot
        model.onEvent(TodayEvent.Log(morning, DoseOutcome.SKIPPED))
        model.onEvent(TodayEvent.Log(morning, DoseOutcome.TAKEN))
        assertEquals(DoseOutcome.TAKEN, (model.open().slots as Load.Ready).value.first().outcome)
        assertEquals(listOf(morning to DoseOutcome.SKIPPED, morning to DoseOutcome.TAKEN), data.logCalls)
        assertTrue(model.open().pending.isEmpty())
    }

    @Test
    fun aSlotInFlightIsNotLoggedTwiceAndFailuresShowAMessage() {
        val model = today()
        val slot = DoseSlot(MedSamples.SCHED_A, today, 480)
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(TodayEvent.Log(slot, DoseOutcome.TAKEN))
        model.onEvent(TodayEvent.Log(slot, DoseOutcome.SKIPPED))
        assertEquals(setOf(slot), model.open().pending)
        gate.complete(Unit)
        data.gate = null
        assertEquals(1, data.logCalls.size)
        val results = listOf(DoseLogResult.NotFound, DoseLogResult.Locked)
        val messages = results.map { result ->
            data.logResult = result
            model.onEvent(TodayEvent.Log(slot, DoseOutcome.TAKEN))
            model.open().message
        }
        assertEquals(listOf(MedicationMessage.LOG_NOT_FOUND, MedicationMessage.LOG_LOCKED), messages)
        data.logResult = null
        data.failWrite = IllegalStateException("closed")
        model.onEvent(TodayEvent.Log(slot, DoseOutcome.TAKEN))
        assertEquals(MedicationMessage.LOG_FAILED, model.open().message)
        model.onEvent(TodayEvent.DismissMessage)
        assertNull(model.open().message)
    }

    @Test
    fun todayRetriesAFailedReadAndWipesOnClose() {
        data.failRead = IOException("synthetic")
        val model = today()
        assertEquals(Load.Failed, model.open().slots)
        data.failRead = null
        model.onEvent(TodayEvent.Retry)
        assertEquals(3, (model.open().slots as Load.Ready).value.size)
        data.closeVault()
        assertEquals(TodayUiState.Closed, model.state.value)
        model.onEvent(TodayEvent.Retry)
        model.onEvent(TodayEvent.Log(DoseSlot(MedSamples.SCHED_A, today, 480), DoseOutcome.TAKEN))
        assertEquals(TodayUiState.Closed, model.state.value)
        assertTrue(data.logCalls.isEmpty())
    }

    // History

    @Test
    fun historyIsPerMedicineAndShowsAMissingMedicine() {
        data.logs.value = listOf(
            MedSamples.log(0xd1, today - 1, 480, DoseOutcome.TAKEN),
            MedSamples.log(0xd2, today, 480, DoseOutcome.SKIPPED, fromReminder = true),
            MedSamples.log(0xd3, today, 540, DoseOutcome.TAKEN, schedule = MedSamples.SCHED_B, med = MedSamples.MED_B),
        )
        val model = createdIn(store) { DoseHistoryViewModel(MedSamples.MED_A, data) }
        val view = ((model.state.value as DoseHistoryUiState.Open).view as Load.Ready).value
        assertEquals(MedSamples.tabletA, view.medication)
        assertEquals(listOf(MedSamples.uuid(0xd2), MedSamples.uuid(0xd1)), view.entries.map { it.id })
        data.medications.value = emptyList()
        assertNull((((model.state.value as DoseHistoryUiState.Open).view as Load.Ready).value).medication)
        data.closeVault()
        assertEquals(DoseHistoryUiState.Closed, model.state.value)
    }

    @Test
    fun historyRetriesAFailedRead() {
        data.failRead = IOException("synthetic")
        val model = createdIn(store) { DoseHistoryViewModel(MedSamples.MED_A, data) }
        assertEquals(DoseHistoryUiState.Open(Load.Failed), model.state.value)
        data.failRead = null
        model.onEvent(DoseHistoryEvent.Retry)
        assertTrue((model.state.value as DoseHistoryUiState.Open).view is Load.Ready)
    }

    // Stock

    private fun stock(id: String = MedSamples.MED_A) = createdIn(store) { StockViewModel(id, data, { MedSamples.NOW }, { MedSamples.ZONE }, ::newId) }

    private fun StockViewModel.open() = state.value as StockUiState.Open

    private fun StockViewModel.view() = (open().view as Load.Ready).value

    @Test
    fun aCountGivesARefillDateFromTheSchedule() {
        val model = stock()
        assertEquals(RefillEstimate.NoStock, model.view().estimate)
        model.onEvent(StockScreenEvent.Add)
        assertTrue(data.stock.value.isEmpty())
        assertTrue(model.open().form.showIssues)
        model.onEvent(StockScreenEvent.SetAmount("30"))
        model.onEvent(StockScreenEvent.Add)
        assertEquals(MedicationMessage.STOCK_SAVED, model.open().message)
        assertEquals("", model.open().form.amount)
        val estimate = model.view().estimate as RefillEstimate.Lasts
        // 30 tablets counted at 12:00: one at 20:00 today, 28 over the next 14 days, the last one on the 15th morning.
        assertEquals(today + 15, estimate.runOutDay)
        assertEquals(today + 8, estimate.refillDay)
        assertEquals(BigDecimal("30"), model.view().lastCount)
        model.onEvent(StockScreenEvent.SetKind(StockEventKind.REFILL))
        model.onEvent(StockScreenEvent.SetAmount("10"))
        model.onEvent(StockScreenEvent.Add)
        assertEquals(listOf(StockEventKind.REFILL, StockEventKind.BASELINE), model.view().entries.map { it.event.kind })
        model.onEvent(StockScreenEvent.DismissMessage)
        assertNull(model.open().message)
    }

    @Test
    fun anAsNeededMedicineGetsNoEstimateAndAMissingOneShowsMissing() {
        assertEquals(RefillEstimate.AsNeeded, stock(MedSamples.MED_PRN).view().estimate)
        val gone = createdIn(ViewModelStore()) { StockViewModel(MedSamples.uuid(0x99), data, { MedSamples.NOW }, { MedSamples.ZONE }, ::newId) }
        assertNull(gone.view().medication)
        assertNull(gone.view().estimate)
    }

    @Test
    fun stockWriteFailuresAndReadFailuresAreShown() {
        data.failRead = IOException("synthetic")
        val model = stock()
        assertEquals(Load.Failed, model.open().view)
        data.failRead = null
        model.onEvent(StockScreenEvent.Retry)
        assertTrue(model.open().view is Load.Ready)
        model.onEvent(StockScreenEvent.SetAmount("5"))
        data.saveResult = MedicationSaveResult.Invalid(setOf(MedicationIssue.UNITS_INVALID))
        model.onEvent(StockScreenEvent.Add)
        assertEquals(setOf(MedicationIssue.UNITS_INVALID), model.open().issues)
        data.saveResult = MedicationSaveResult.Locked
        model.onEvent(StockScreenEvent.SetAmount("6"))
        model.onEvent(StockScreenEvent.Add)
        assertEquals(MedicationMessage.LOCKED, model.open().message)
    }

    @Test
    fun aVaultCloseDuringAStockWriteIsTerminal() {
        val model = stock()
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(StockScreenEvent.SetAmount("12"))
        model.onEvent(StockScreenEvent.Add)
        assertTrue(model.open().busy)
        model.onEvent(StockScreenEvent.SetAmount("13"))
        model.onEvent(StockScreenEvent.Add)
        assertEquals("12", model.open().form.amount)
        data.closeVault()
        gate.complete(Unit)
        assertEquals(StockUiState.Closed, model.state.value)
        model.onEvent(StockScreenEvent.SetKind(StockEventKind.REFILL))
        assertEquals(StockUiState.Closed, model.state.value)
    }

    // As-needed doses: Today section

    @Test
    fun todayListsEachActiveAsNeededMedicineWithTheTimesLoggedToday() {
        data.logs.value = listOf(MedSamples.prnEntry(0xe1, today, 14 * 60 + 5, "1"), MedSamples.prnEntry(0xe2, today, 9 * 60), MedSamples.prnEntry(0xe3, today - 1, 8 * 60))
        val model = today()
        val entries = (model.open().asNeeded as Load.Ready).value
        assertEquals(listOf(MedSamples.MED_PRN), entries.map { it.medicationId })
        assertEquals(listOf(MedSamples.uuid(0xe1), MedSamples.uuid(0xe2)), entries.single().doses.map { it.id })
        data.logs.value = emptyList()
        assertTrue((model.open().asNeeded as Load.Ready).value.single().doses.isEmpty())
        data.medications.value = listOf(MedSamples.tabletA)
        assertTrue((model.open().asNeeded as Load.Ready).value.isEmpty())
        data.closeVault()
        assertEquals(TodayUiState.Closed, model.state.value)
    }

    @Test
    fun todayShowsAFailedAsNeededReadAndRetriesIt() {
        data.failRead = IOException("synthetic")
        val model = today()
        assertEquals(Load.Failed, model.open().asNeeded)
        data.failRead = null
        model.onEvent(TodayEvent.Retry)
        assertTrue(model.open().asNeeded is Load.Ready)
    }

    // As-needed doses: the log screen

    private fun prnLog(id: String = MedSamples.MED_PRN) = createdIn(ViewModelStore()) { AsNeededLogViewModel(id, data, { MedSamples.NOW }, { MedSamples.ZONE }) }

    private fun AsNeededLogViewModel.open() = state.value as AsNeededLogUiState.Open

    @Test
    fun theLogStartsTodayAtNowWithNoAmountAndNothingPrefilled() {
        val model = prnLog()
        val open = model.open()
        assertEquals(MedSamples.prn, open.medication)
        assertEquals(AsNeededForm(DayChoice.TODAY, 12 * 60, ""), open.form)
        assertTrue(open.issues.isEmpty())
        assertFalse(open.busy)
    }

    @Test
    fun savingLogsTheChosenInstantAndAmountAndHandsBack() {
        val model = prnLog()
        model.onEvent(AsNeededLogEvent.SetMinute(9 * 60 + 30))
        model.onEvent(AsNeededLogEvent.SetAmount("1,5"))
        model.onEvent(AsNeededLogEvent.Save)
        assertEquals(AsNeededLogUiState.Saved, model.state.value)
        val call = data.asNeededCalls.single()
        assertEquals(MedSamples.MED_PRN, call.medicationId)
        assertEquals(MedSamples.NOW.toEpochMilli() - (150 * 60_000L), call.takenAtMs)
        assertEquals(BigDecimal("1.5"), call.units)
        val yesterday = prnLog()
        yesterday.onEvent(AsNeededLogEvent.SetDay(DayChoice.YESTERDAY))
        yesterday.onEvent(AsNeededLogEvent.SetMinute(23 * 60))
        yesterday.onEvent(AsNeededLogEvent.Save)
        assertEquals(MedSamples.NOW.toEpochMilli() - 13 * 3_600_000L, data.asNeededCalls.last().takenAtMs)
        assertNull(data.asNeededCalls.last().units)
    }

    @Test
    fun aFutureTimeAndABadAmountAreRefusedBeforeAnyWrite() {
        val model = prnLog()
        model.onEvent(AsNeededLogEvent.SetMinute(13 * 60))
        assertEquals(setOf(MedicationIssue.TIME_INVALID), model.open().issues)
        model.onEvent(AsNeededLogEvent.Save)
        assertTrue(model.open().form.showIssues)
        assertTrue(data.asNeededCalls.isEmpty())
        model.onEvent(AsNeededLogEvent.SetDay(DayChoice.YESTERDAY))
        assertTrue(model.open().issues.isEmpty())
        model.onEvent(AsNeededLogEvent.SetAmount("lots"))
        assertEquals(setOf(MedicationIssue.UNITS_INVALID), model.open().issues)
        model.onEvent(AsNeededLogEvent.SetAmount("0"))
        assertEquals(setOf(MedicationIssue.UNITS_INVALID), model.open().issues)
        model.onEvent(AsNeededLogEvent.Save)
        assertTrue(data.asNeededCalls.isEmpty())
        model.onEvent(AsNeededLogEvent.SetAmount(""))
        assertTrue(model.open().issues.isEmpty())
    }

    @Test
    fun aSecondSaveWhileOneIsInFlightWritesNothingMore() {
        val model = prnLog()
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(AsNeededLogEvent.Save)
        assertTrue(model.open().busy)
        model.onEvent(AsNeededLogEvent.Save)
        model.onEvent(AsNeededLogEvent.SetAmount("5"))
        assertEquals("", model.open().form.amount)
        gate.complete(Unit)
        data.gate = null
        assertEquals(1, data.asNeededCalls.size)
        assertEquals(AsNeededLogUiState.Saved, model.state.value)
    }

    @Test
    fun refusalsAndFailuresOfTheWriteAreShownAndTheScreenStaysOpen() {
        val model = prnLog()
        data.asNeededResult = AsNeededResult.Invalid(setOf(MedicationIssue.TIME_INVALID))
        model.onEvent(AsNeededLogEvent.Save)
        assertEquals(setOf(MedicationIssue.TIME_INVALID), model.open().issues)
        assertFalse(model.open().busy)
        val messages = listOf(AsNeededResult.NotFound, AsNeededResult.Locked).map { result ->
            data.asNeededResult = result
            model.onEvent(AsNeededLogEvent.Save)
            model.open().message
        }
        assertEquals(listOf(MedicationMessage.NOT_FOUND, MedicationMessage.LOCKED), messages)
        data.asNeededResult = null
        data.failWrite = IllegalStateException("closed")
        model.onEvent(AsNeededLogEvent.Save)
        assertEquals(MedicationMessage.FAILED, model.open().message)
        model.onEvent(AsNeededLogEvent.DismissMessage)
        assertNull(model.open().message)
    }

    @Test
    fun aScheduledArchivedOrMissingMedicineIsMissingAndAVaultCloseIsTerminal() {
        assertEquals(AsNeededLogUiState.Missing, prnLog(MedSamples.MED_A).state.value)
        assertEquals(AsNeededLogUiState.Missing, prnLog(MedSamples.MED_OLD).state.value)
        assertEquals(AsNeededLogUiState.Missing, prnLog(MedSamples.uuid(0x99)).state.value)
        data.failRead = IOException("synthetic")
        assertEquals(AsNeededLogUiState.Missing, prnLog().state.value)
        data.failRead = null
        val model = prnLog()
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(AsNeededLogEvent.Save)
        data.closeVault()
        gate.complete(Unit)
        assertEquals(AsNeededLogUiState.Closed, model.state.value)
        model.onEvent(AsNeededLogEvent.SetAmount("1"))
        assertEquals(AsNeededLogUiState.Closed, model.state.value)
    }

    @Test
    fun theLogIsWipedWhenTheVaultClosesBeforeTheMedicineLoaded() {
        val gate = CompletableDeferred<Unit>()
        data.medicationsGate = gate
        val model = prnLog()
        assertEquals(AsNeededLogUiState.Loading, model.state.value)
        data.closeVault()
        gate.complete(Unit)
        assertEquals(AsNeededLogUiState.Closed, model.state.value)
    }

    // As-needed doses: removal from the history

    private fun history() = createdIn(ViewModelStore()) { DoseHistoryViewModel(MedSamples.MED_PRN, data) }

    private fun DoseHistoryViewModel.open() = state.value as DoseHistoryUiState.Open

    @Test
    fun historyRemovesAnAsNeededDoseOnlyAfterTheConfirmation() {
        data.logs.value = listOf(MedSamples.prnEntry(0xe1, today, 600), MedSamples.prnEntry(0xe2, today, 700))
        val model = history()
        assertEquals(listOf(MedSamples.uuid(0xe2), MedSamples.uuid(0xe1)), ((model.open().view as Load.Ready).value).entries.map { it.id })
        model.onEvent(DoseHistoryEvent.ConfirmRemove)
        assertTrue(data.removed.isEmpty())
        model.onEvent(DoseHistoryEvent.AskRemove(MedSamples.uuid(0xe1)))
        assertEquals(MedSamples.uuid(0xe1), model.open().confirmRemove)
        model.onEvent(DoseHistoryEvent.DismissRemove)
        assertNull(model.open().confirmRemove)
        assertTrue(data.removed.isEmpty())
        model.onEvent(DoseHistoryEvent.AskRemove(MedSamples.uuid(0xe1)))
        model.onEvent(DoseHistoryEvent.ConfirmRemove)
        assertEquals(listOf(MedSamples.uuid(0xe1)), data.removed)
        assertNull(model.open().confirmRemove)
        assertEquals(listOf(MedSamples.uuid(0xe2)), ((model.open().view as Load.Ready).value).entries.map { it.id })
    }

    @Test
    fun aRemovalInFlightIsNotRepeatedAndFailuresShowAMessage() {
        data.logs.value = listOf(MedSamples.prnEntry(0xe1, today, 600))
        val model = history()
        val gate = CompletableDeferred<Unit>()
        data.gate = gate
        model.onEvent(DoseHistoryEvent.AskRemove(MedSamples.uuid(0xe1)))
        model.onEvent(DoseHistoryEvent.ConfirmRemove)
        model.onEvent(DoseHistoryEvent.ConfirmRemove)
        model.onEvent(DoseHistoryEvent.DismissRemove)
        assertTrue(model.open().busy)
        assertEquals(MedSamples.uuid(0xe1), model.open().confirmRemove)
        gate.complete(Unit)
        data.gate = null
        assertEquals(1, data.removed.size)
        val messages = listOf(DeleteResult.Locked, DeleteResult.NotFound).map { result ->
            data.removeResult = result
            model.onEvent(DoseHistoryEvent.AskRemove(MedSamples.uuid(0xe1)))
            model.onEvent(DoseHistoryEvent.ConfirmRemove)
            model.open().message
        }
        assertEquals(listOf(MedicationMessage.REMOVE_LOCKED, null), messages)
        data.removeResult = null
        data.failWrite = IllegalStateException("closed")
        model.onEvent(DoseHistoryEvent.AskRemove(MedSamples.uuid(0xe1)))
        model.onEvent(DoseHistoryEvent.ConfirmRemove)
        assertEquals(MedicationMessage.REMOVE_FAILED, model.open().message)
        model.onEvent(DoseHistoryEvent.DismissMessage)
        assertNull(model.open().message)
        data.closeVault()
        model.onEvent(DoseHistoryEvent.AskRemove(MedSamples.uuid(0xe1)))
        assertEquals(DoseHistoryUiState.Closed, model.state.value)
    }
}
