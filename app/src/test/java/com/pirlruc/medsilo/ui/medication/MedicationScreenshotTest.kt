package com.pirlruc.medsilo.ui.medication

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.pirlruc.medsilo.data.SlotEntry
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.domain.medication.StockEventKind
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.math.BigDecimal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * CUI-TEST-001 goldens for the medication screens: the list, the form with schedules, the schedule editor, Today with
 * every status word, the history, stock with an estimate and for an as-needed medicine, closed, dark and large font.
 * Synthetic names only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class MedicationScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = MedSamples.TODAY

    private fun snap(name: String, dark: Boolean = false, fontScale: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MedsiloTheme(darkTheme = dark) { content() }
            }
        }
        compose.onRoot().captureRoboImage("$name.png")
    }

    private val listNavigation = MedicationListNavigation({}, {}, {}, {}, {})
    private val editNavigation = MedicationEditNavigation({}, {}, {}, {})

    private fun entry(minute: Int, label: String, outcome: DoseOutcome?, schedule: String = MedSamples.SCHED_A) = SlotEntry(DoseSlot(schedule, today, minute), MedSamples.MED_A, label, "tablets", BigDecimal.ONE, 0, outcome)

    private val slots = listOf(
        entry(480, "Test tablet A", DoseOutcome.TAKEN),
        entry(540, "Test syrup B", DoseOutcome.SKIPPED, MedSamples.SCHED_B),
        entry(1200, "Test tablet A", null),
    )

    private fun todayScreen() = @Composable { TodayScreen(TodayUiState.Open(today, Load.Ready(slots)), {}, {}) }

    private fun stockState(estimate: RefillEstimate, medication: com.pirlruc.medsilo.domain.medication.Medication = MedSamples.tabletA) = StockUiState.Open(
        Load.Ready(
            StockForms.view(
                medication,
                listOf(MedSamples.count("30"), MedSamples.count("10", 0xc2, kind = StockEventKind.REFILL)),
                estimate,
                MedSamples.ZONE,
            ),
        ),
    )

    @Test
    fun list() = snap("medication_list") {
        MedicationListScreen(
            MedicationListUiState.Open(Load.Ready(listOf(MedSamples.tabletA, MedSamples.syrupB, MedSamples.prn, MedSamples.archived))),
            {},
            listNavigation,
        )
    }

    @Test
    fun listEmpty() = snap("medication_list_empty") { MedicationListScreen(MedicationListUiState.Open(Load.Ready(emptyList())), {}, listNavigation) }

    @Test
    fun edit() = snap("medication_edit") {
        MedicationEditScreen(
            MedicationEditUiState.Editing(MedicationForms.of(MedSamples.tabletA), emptySet(), listOf(MedSamples.daily, MedSamples.everyN)),
            false,
            {},
            editNavigation,
        )
    }

    @Test
    fun editNewWithIssues() {
        val form = MedicationForms.blank(MedSamples.MED_A).copy(leadDays = "40", showIssues = true)
        snap("medication_edit_issues") { MedicationEditScreen(MedicationEditUiState.Editing(form, MedicationForms.issues(form)), true, {}, editNavigation) }
    }

    @Test
    fun schedule() {
        val form = ScheduleForms.of(MedSamples.weekdays)
        snap("medication_schedule") { ScheduleEditScreen(ScheduleEditUiState.Editing(form, emptySet(), today), false, {}, {}) }
    }

    @Test
    fun today() = snap("medication_today", content = todayScreen())

    @Test
    fun todayDark() = snap("medication_today_dark", dark = true, content = todayScreen())

    @Test
    fun todayLargeFont() = snap("medication_today_large_font", fontScale = 1.5f, content = todayScreen())

    @Test
    fun todayEmpty() = snap("medication_today_empty") { TodayScreen(TodayUiState.Open(today, Load.Ready(emptyList())), {}, {}) }

    @Test
    fun history() = snap("medication_history") {
        val entries = listOf(
            MedSamples.log(0xd2, today, 1200, DoseOutcome.SKIPPED, fromReminder = true),
            MedSamples.log(0xd1, today, 480, DoseOutcome.TAKEN),
        )
        DoseHistoryScreen(DoseHistoryUiState.Open(Load.Ready(HistoryView(MedSamples.tabletA, entries))), {}, {})
    }

    @Test
    fun stock() = snap("medication_stock") {
        StockScreen(stockState(RefillEstimate.Lasts(today + 19, 19, BigDecimal.ZERO, today + 12, 0)), {}, {})
    }

    @Test
    fun stockAsNeeded() = snap("medication_stock_as_needed") { StockScreen(stockState(RefillEstimate.AsNeeded, MedSamples.prn), {}, {}) }

    @Test
    fun closed() = snap("medication_closed") { TodayScreen(TodayUiState.Closed, {}, {}) }
}
