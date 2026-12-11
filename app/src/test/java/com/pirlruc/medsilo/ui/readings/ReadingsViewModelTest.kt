package com.pirlruc.medsilo.ui.readings

import androidx.lifecycle.ViewModelStore
import com.pirlruc.medsilo.data.BatchDeleteResult
import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ReadingSaveResult
import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingIssue
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.createdIn
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingsViewModelTest {
    private val data = FakeReadingsData()
    private val store = ViewModelStore()
    private val main = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(main)
        data.readings.value = ReadingSamples.glucoseWeek + ReadingSamples.pressures + ReadingSamples.weights
    }

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun overview() = createdIn(store) { ReadingsViewModel(data, { ReadingSamples.NOW }, { ReadingSamples.ZONE }, main) }

    private fun ReadingsViewModel.open() = state.value as ReadingsUiState.Open

    private fun ReadingsViewModel.view() = (open().view as Load.Ready).value

    @Test
    fun theWindowFollowsKindDaysAndTheSetting() {
        val model = overview()
        assertEquals(5, model.view().count)
        model.onEvent(ReadingsEvent.SelectDays(7))
        model.onEvent(ReadingsEvent.SelectKind(ReadingKind.BLOOD_PRESSURE))
        assertEquals(ReadingKind.BLOOD_PRESSURE, model.view().kind)
        assertEquals(3, model.view().count)
        model.onEvent(ReadingsEvent.SelectKind(ReadingKind.GLUCOSE))
        val mmol = GlucoseSetting(GlucoseUnit.MMOL_L, GlucoseRange.DEFAULT)
        data.setting.value = mmol
        assertEquals(mmol, model.open().setting)
        data.readings.value = ReadingSamples.glucoseWeek.take(1)
        assertEquals(1, model.view().count)
    }

    @Test
    fun aFailedWindowIsReadAgainOnRetry() {
        data.failWindow = IOException("synthetic")
        val model = overview()
        assertEquals(Load.Failed, model.open().view)
        data.failWindow = null
        model.onEvent(ReadingsEvent.Retry)
        assertEquals(5, model.view().count)
    }

    @Test
    fun deleteAndUndoRunOnceAfterConfirm() {
        data.batches.value = listOf(ReadingSamples.batch)
        val model = overview()
        assertEquals(listOf(ReadingSamples.batch), model.open().imports)
        model.onEvent(ReadingsEvent.AskDelete("g1"))
        assertTrue(data.deleted.isEmpty())
        model.onEvent(ReadingsEvent.Confirm)
        model.onEvent(ReadingsEvent.Confirm)
        assertEquals(listOf("g1"), data.deleted)
        assertEquals(ReadingsNotice.Deleted, model.open().notice)
        assertEquals(4, model.view().count)
        model.onEvent(ReadingsEvent.AskUndo("b1", 1))
        model.onEvent(ReadingsEvent.Confirm)
        assertEquals(listOf("b1"), data.deletedBatches)
        assertEquals(ReadingsNotice.Undone(1), model.open().notice)
        data.batchDeleteResult = BatchDeleteResult.Locked
        model.onEvent(ReadingsEvent.AskUndo("b1", 1))
        model.onEvent(ReadingsEvent.Confirm)
        assertEquals(ReadingsNotice.Failed, model.open().notice)
    }

    @Test
    fun theDisplayRangeIsSavedOnlyWhenValid() {
        val model = overview()
        model.onEvent(ReadingsEvent.OpenSettings)
        model.onEvent(ReadingsEvent.SetLow("200"))
        model.onEvent(ReadingsEvent.SaveSettings)
        assertTrue(data.savedSettings.isEmpty())
        model.onEvent(ReadingsEvent.SetLow("80"))
        model.onEvent(ReadingsEvent.SaveSettings)
        val saved = GlucoseSetting(GlucoseUnit.MG_DL, GlucoseRange(80.toBigDecimal(), 180.toBigDecimal(), GlucoseUnit.MG_DL))
        assertEquals(listOf(saved), data.savedSettings)
        assertNull(model.open().panel)
        assertEquals(saved, model.open().setting)
    }

    @Test
    fun aLockClosesTheScreenForGood() {
        val model = overview()
        assertEquals(1, data.watchers)
        data.closeVault()
        assertEquals(ReadingsUiState.Closed, model.state.value)
        data.readings.value = emptyList()
        model.onEvent(ReadingsEvent.SelectKind(ReadingKind.WEIGHT))
        model.onEvent(ReadingsEvent.AskDelete("g1"))
        model.onEvent(ReadingsEvent.Confirm)
        assertEquals(ReadingsUiState.Closed, model.state.value)
        assertTrue(data.deleted.isEmpty())
    }

    @Test
    fun clearingTheStoreDisposesEveryWatcher() {
        overview()
        createdIn(store) { ReadingEditViewModel(ReadingKind.GLUCOSE, null, data, { ReadingSamples.NOW }, { ReadingSamples.ZONE }) }
        assertEquals(2, data.watchers)
        store.clear()
        assertEquals(0, data.watchers)
    }

    private fun edit(kind: ReadingKind = ReadingKind.GLUCOSE, id: String? = null) = createdIn(store) { ReadingEditViewModel(kind, id, data, { ReadingSamples.NOW }, { ReadingSamples.ZONE }) }

    private fun ReadingEditViewModel.form() = (state.value as ReadingEditUiState.Editing).form

    @Test
    fun aNewReadingStartsInTheDisplayUnitAndSavesOnce() {
        data.setting.value = GlucoseSetting(GlucoseUnit.MMOL_L, GlucoseRange.DEFAULT)
        val model = edit()
        assertEquals("mmol/L", model.form().unit)
        model.onEvent(ReadingEditEvent.SetValue("5.6"))
        data.gate = CompletableDeferred()
        model.onEvent(ReadingEditEvent.Save)
        model.onEvent(ReadingEditEvent.Save)
        assertTrue(model.state.value is ReadingEditUiState.Saving)
        data.gate!!.complete(Unit)
        assertEquals(1, data.manualSaves.size)
        assertEquals(null to "5.6", data.manualSaves.single().let { it.first to it.second.value })
        assertEquals(ReadingEditUiState.Saved, model.state.value)
    }

    @Test
    fun anExistingManualReadingIsEditedInPlace() {
        val model = edit(id = "g1")
        assertEquals("96", model.form().value)
        model.onEvent(ReadingEditEvent.SetValue("98"))
        model.onEvent(ReadingEditEvent.Save)
        assertEquals("g1", data.manualSaves.single().first)
        assertEquals(ReadingSamples.glucoseWeek[0].measuredAt, data.manualSaves.single().second.measuredAt)
    }

    @Test
    fun importedMissingOrUnreadableReadingsAreNotEditable() {
        assertEquals(ReadingEditUiState.Missing, edit(id = "g5").state.value)
        assertEquals(ReadingEditUiState.Missing, edit(id = "nope").state.value)
        data.failWindow = IOException("synthetic")
        assertEquals(ReadingEditUiState.Missing, edit(ReadingKind.WEIGHT, "w1").state.value)
    }

    @Test
    fun refusedAndFailedSavesKeepTheForm() {
        val model = edit(ReadingKind.WEIGHT)
        model.onEvent(ReadingEditEvent.SetValue("72"))
        data.manualResult = ReadingSaveResult.Invalid(setOf(ReadingIssue.UNIT_UNKNOWN))
        model.onEvent(ReadingEditEvent.Save)
        assertEquals(setOf(ReadingIssue.UNIT_UNKNOWN), (model.state.value as ReadingEditUiState.Editing).issues)
        data.manualResult = null
        data.failSave = IllegalStateException("closed")
        model.onEvent(ReadingEditEvent.Save)
        assertEquals(EditMessage.FAILED, (model.state.value as ReadingEditUiState.Editing).message)
    }

    @Test
    fun aLockDuringASaveDropsTheDraftAndSavesNothing() {
        val model = edit(ReadingKind.WEIGHT)
        model.onEvent(ReadingEditEvent.SetValue("72"))
        data.gate = CompletableDeferred()
        model.onEvent(ReadingEditEvent.Save)
        data.closeVault()
        data.gate!!.complete(Unit)
        assertEquals(ReadingEditUiState.Closed, model.state.value)
        assertTrue(data.manualSaves.isEmpty())
        model.onEvent(ReadingEditEvent.Save)
        assertEquals(ReadingEditUiState.Closed, model.state.value)
    }
}
