package com.pirlruc.medsilo.ui.imports

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.health.HealthAvailability
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.csv.CsvNeed
import com.pirlruc.medsilo.domain.reading.csv.DateOrder
import com.pirlruc.medsilo.ui.readings.ReadingsTags
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h2000dp")
class ImportScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<ImportEvent>()
    private val calls = mutableListOf<String>()
    private val actions = ImportActions(pick = { calls += "pick" }, allow = { calls += "allow:$it" }, openPolicy = { calls += "policy" }, back = { calls += "back" })

    private fun show(initial: ImportUiState): (ImportUiState) -> Unit {
        var state by mutableStateOf(initial)
        compose.setContent { MedsiloTheme { ImportScreen(state, "Synthetic", { events += it }, actions) } }
        return { state = it }
    }

    private fun click(tag: String) = compose.onNodeWithTag(tag).performClick()

    private val file = ImportUiState(ImportOrigin.FILE)

    @Test
    fun theFileStepsSendTheirEvents() {
        val set = show(file)
        click(ImportTags.PICK)
        set(file.copy(step = ImportStep.Reading(ReadingKind.GLUCOSE)))
        click(ImportTags.CANCEL)
        set(file.copy(step = ImportStep.Preview(ImportSamples.summary(source = ReadingSource.CSV_LIBREVIEW))))
        compose.onNodeWithTag(ImportTags.COUNT).assertExists()
        compose.onNodeWithTag(ImportTags.SKIPPED).assertExists()
        compose.onNodeWithTag(ImportTags.sample(2)).assertExists()
        compose.onNodeWithText("Synthetic", substring = true).assertExists()
        click(ImportTags.CONFIRM)
        click(ImportTags.CANCEL)
        set(file.copy(step = ImportStep.Failed(ImportFailure.TOO_LARGE)))
        click(ImportTags.RETRY)
        click(RecordsTags.BACK)
        assertEquals(listOf(ImportEvent.Cancel, ImportEvent.Confirm, ImportEvent.Cancel, ImportEvent.Cancel), events)
        assertEquals(listOf("pick", "back"), calls)
    }

    @Test
    fun openChoicesAreAskedAndConfirmWaits() {
        val set = show(file.copy(step = ImportStep.Preview(ImportSamples.summary(needs = setOf(CsvNeed.UNIT, CsvNeed.DATE_ORDER)))))
        compose.onNodeWithTag(ImportTags.NEEDS).assertExists()
        compose.onNodeWithTag(ImportTags.CONFIRM).assertIsNotEnabled()
        click(ReadingsTags.unit(GlucoseUnit.MMOL_L))
        click(ImportTags.order(DateOrder.MONTH_FIRST))
        set(file.copy(step = ImportStep.Preview(ImportSamples.summary(count = 0, skipped = 0).copy(from = null, to = null, samples = emptyList()))))
        val nothing = ApplicationProvider.getApplicationContext<Application>().getString(R.string.import_nothing)
        compose.onNodeWithText(nothing).assertExists()
        compose.onNodeWithTag(ImportTags.SKIPPED).assertDoesNotExist()
        compose.onNodeWithTag(ImportTags.CONFIRM).assertIsNotEnabled()
        assertEquals(listOf(ImportEvent.ChooseUnit(GlucoseUnit.MMOL_L), ImportEvent.ChooseOrder(DateOrder.MONTH_FIRST)), events)
    }

    @Test
    fun savingDoneUndoAndClosed() {
        val set = show(file.copy(step = ImportStep.Saving(ImportSamples.summary())))
        compose.onNodeWithTag(ImportTags.SAVING).assertExists()
        set(file.copy(step = ImportStep.Done(12, 3, "b1")))
        click(ImportTags.UNDO)
        click(ImportTags.FINISH)
        set(file.copy(step = ImportStep.Done(12, 3, "b1", UndoState.RUNNING)))
        compose.onNodeWithTag(ImportTags.UNDO).assertIsNotEnabled()
        set(file.copy(step = ImportStep.Done(12, 3, "b1", UndoState.FAILED)))
        compose.onNodeWithTag(ImportTags.UNDO).assertExists()
        set(file.copy(step = ImportStep.Done(12, 3, "b1", UndoState.DONE, 12)))
        compose.onNodeWithTag(ImportTags.UNDONE).assertExists()
        compose.onNodeWithTag(ImportTags.UNDO).assertDoesNotExist()
        set(file.copy(step = ImportStep.Done(0, 12, null)))
        compose.onNodeWithTag(ImportTags.UNDO).assertDoesNotExist()
        set(file.copy(step = ImportStep.Closed))
        compose.onNodeWithTag(ImportTags.CLOSED).assertExists()
        assertEquals(listOf<ImportEvent>(ImportEvent.Undo), events)
        assertEquals(listOf("back"), calls)
    }

    private val health = ImportUiState(ImportOrigin.HEALTH_CONNECT)

    @Test
    fun healthConnectRowsAllowOrImportOneKindAtATime() {
        val panel = HealthPanel(
            HealthAvailability.AVAILABLE,
            granted = setOf(ReadingKind.GLUCOSE),
            declined = mapOf(ReadingKind.WEIGHT to 2),
            missing = ReadingKind.BLOOD_PRESSURE,
        )
        show(health.copy(health = panel))
        compose.onNodeWithTag(ImportTags.MISSING).assertExists()
        compose.onNodeWithTag(ImportTags.declined(ReadingKind.WEIGHT)).assertExists()
        compose.onNodeWithTag(ImportTags.allow(ReadingKind.GLUCOSE)).assertDoesNotExist()
        click(ImportTags.window(HealthWindow.DAYS_90))
        click(ImportTags.start(ReadingKind.GLUCOSE))
        click(ImportTags.allow(ReadingKind.BLOOD_PRESSURE))
        click(ImportTags.HOW)
        assertEquals(listOf(ImportEvent.SetWindow(HealthWindow.DAYS_90), ImportEvent.Start(ReadingKind.GLUCOSE), ImportEvent.ShowHow(true)), events)
        assertEquals(listOf("allow:BLOOD_PRESSURE"), calls)
    }

    @Test
    fun unsupportedDevicesGetNoStoreButton() {
        val set = show(health)
        compose.onNodeWithTag(RecordsTags.LOADING).assertExists()
        set(health.copy(health = HealthPanel(HealthAvailability.NOT_SUPPORTED)))
        compose.onNodeWithTag(ImportTags.NOT_SUPPORTED).assertExists()
        compose.onNodeWithTag(ImportTags.allow(ReadingKind.GLUCOSE)).assertDoesNotExist()
        set(health.copy(health = HealthPanel(HealthAvailability.UPDATE_OR_INSTALL_REQUIRED)))
        compose.onNodeWithTag(ImportTags.UPDATE).assertExists()
    }

    @Test
    fun howThisWorksShowsTheRationaleInPlace() {
        show(health.copy(health = HealthPanel(HealthAvailability.AVAILABLE, showHow = true)))
        compose.onNodeWithTag(ImportTags.HOW_PANEL).assertExists()
        compose.onNodeWithTag(ImportTags.SCREEN).assertDoesNotExist()
        click(ImportTags.HOW_CLOSE)
        assertEquals(listOf<ImportEvent>(ImportEvent.ShowHow(false)), events)
    }
}
