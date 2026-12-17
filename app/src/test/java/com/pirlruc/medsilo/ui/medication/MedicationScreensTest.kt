package com.pirlruc.medsilo.ui.medication

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.pirlruc.medsilo.data.AsNeededEntry
import com.pirlruc.medsilo.data.SlotEntry
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.domain.medication.StockEventKind
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.reminders.ReminderTags
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import java.math.BigDecimal
import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Each medication screen in each important state, with every control sending its event (CUI-TEST-001). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h2400dp")
class MedicationScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<Any>()
    private val today = MedSamples.TODAY

    private var content: @Composable () -> Unit by mutableStateOf({})
    private var started = false

    /** Swaps the shown screen; a compose rule takes one `setContent` per test. */
    private fun show(screen: @Composable () -> Unit) {
        content = screen
        if (!started) {
            started = true
            compose.setContent { MedsiloTheme { content() } }
        }
        compose.waitForIdle()
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun clickIn(list: String, tag: String) {
        compose.onNodeWithTag(list).performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performClick()
    }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    // List

    private val listNavigation = MedicationListNavigation(
        add = { calls += "add" },
        open = { calls += "open:$it" },
        today = { calls += "today" },
        back = { calls += "back" },
        reminders = { calls += "reminders" },
    )

    @Test
    fun theListShowsActiveThenArchivedAndLeadsEverywhere() {
        val all = listOf(MedSamples.tabletA, MedSamples.prn, MedSamples.archived)
        show { MedicationListScreen(MedicationListUiState.Open(Load.Ready(all)), { calls += "retry" }, listNavigation) }
        compose.onNodeWithText("As needed").assertExists()
        compose.onNodeWithText("Counted in tablets").assertExists()
        compose.onNodeWithText("Archived").assertExists()
        clickIn(MedicationTags.LIST, MedicationTags.row(MedSamples.MED_OLD))
        clickIn(MedicationTags.LIST, MedicationTags.TODAY_OPEN)
        clickIn(MedicationTags.LIST, ReminderTags.OPEN)
        compose.onNodeWithTag(MedicationTags.ADD).performClick()
        compose.onNodeWithTag(RecordsTags.BACK).performClick()
        assertEquals(listOf("open:${MedSamples.MED_OLD}", "today", "reminders", "add", "back"), calls)
        assertTrue(exists(MedicationTags.DISCLAIMER))
    }

    @Test
    fun theListHasEmptyLoadingFailedAndClosedStates() {
        show { MedicationListScreen(MedicationListUiState.Open(Load.Ready(emptyList())), { calls += "retry" }, listNavigation) }
        assertTrue(exists(MedicationTags.EMPTY))
        show { MedicationListScreen(MedicationListUiState.Open(Load.Failed), { calls += "retry" }, listNavigation) }
        compose.onNodeWithTag(RecordsTags.RETRY).performClick()
        assertEquals(listOf<Any>("retry"), calls)
        show { MedicationListScreen(MedicationListUiState.Closed, {}, listNavigation) }
        assertTrue(exists(MedicationTags.CLOSED))
        assertTrue(!exists(MedicationTags.ADD))
    }

    @Test
    fun theListShowsALoadingIndicatorAndActiveOnly() {
        show { MedicationListScreen(MedicationListUiState.Open(Load.Loading), {}, listNavigation) }
        assertTrue(exists(RecordsTags.LOADING))
    }

    // Medicine form

    private val editNavigation = MedicationEditNavigation(
        schedule = { calls += "schedule:$it" },
        stock = { calls += "stock" },
        history = { calls += "history" },
        back = { calls += "back" },
        logDose = { calls += "prn" },
    )

    private fun edit(state: MedicationEditUiState, isNew: Boolean = false) = show { MedicationEditScreen(state, isNew, { calls += it }, editNavigation) }

    @Test
    fun anExistingMedicineSendsEveryEditAndLeadsToSchedulesStockAndHistory() {
        val form = MedicationForms.of(MedSamples.tabletA)
        edit(MedicationEditUiState.Editing(form, emptySet(), listOf(MedSamples.daily, MedSamples.weekdays, MedSamples.everyN)))
        compose.onNodeWithTag(MedicationTags.LABEL).performTextInput("X")
        compose.onNodeWithTag(MedicationTags.UNIT).performTextInput("Y")
        compose.onNodeWithTag(MedicationTags.LEAD).performTextInput("1")
        click(MedicationTags.REMINDERS)
        click(MedicationTags.AS_NEEDED)
        click(MedicationTags.ARCHIVED)
        click(MedicationTags.SAVE)
        click(MedicationTags.schedule(MedSamples.SCHED_A))
        click(MedicationTags.SCHEDULE_ADD)
        click(MedicationTags.STOCK_OPEN)
        click(MedicationTags.HISTORY_OPEN)
        click(MedicationTags.DELETE)
        assertTrue(MedicationEditEvent.SetAsNeeded(true) in calls)
        assertTrue(MedicationEditEvent.SetArchived(true) in calls)
        assertTrue(MedicationEditEvent.SetReminders(false) in calls)
        assertTrue(calls.any { it is MedicationEditEvent.SetLabel } && calls.any { it is MedicationEditEvent.SetUnit })
        assertTrue(calls.any { it is MedicationEditEvent.SetLeadDays })
        val tail = calls.filter { it !is MedicationEditEvent || it == MedicationEditEvent.Save || it == MedicationEditEvent.AskDelete }
        assertEquals(
            listOf(MedicationEditEvent.Save, "schedule:${MedSamples.SCHED_A}", "schedule:null", "stock", "history", MedicationEditEvent.AskDelete),
            tail,
        )
        compose.onNodeWithText("Every 3 days").assertExists()
    }

    @Test
    fun aNewMedicineHidesExistingOnlyPartsAndShowsIssuesAndMessages() {
        val form = MedicationForms.blank(MedSamples.MED_A).copy(showIssues = true)
        edit(MedicationEditUiState.Editing(form, MedicationForms.issues(form), message = MedicationMessage.LOCKED), isNew = true)
        assertTrue(exists(MedicationTags.ISSUES))
        assertTrue(!exists(MedicationTags.ARCHIVED) && !exists(MedicationTags.DELETE) && !exists(MedicationTags.STOCK_OPEN))
        compose.onNodeWithTag(MedicationTags.MESSAGE_DISMISS).performClick()
        assertEquals(listOf<Any>(MedicationEditEvent.DismissMessage), calls)
    }

    @Test
    fun anAsNeededMedicineHasNoScheduleOrLeadAndBusyHidesSave() {
        val form = MedicationForms.of(MedSamples.prn)
        edit(MedicationEditUiState.Editing(form, emptySet(), busy = true))
        assertTrue(!exists(MedicationTags.LEAD) && !exists(MedicationTags.SCHEDULE_ADD) && !exists(MedicationTags.REMINDERS))
        assertTrue(exists(MedicationTags.SAVING) && !exists(MedicationTags.SAVE))
        compose.onNodeWithTag(MedicationTags.DELETE).assertIsNotEnabled()
    }

    @Test
    fun deleteAsksForAConfirmation() {
        edit(MedicationEditUiState.Editing(MedicationForms.of(MedSamples.tabletA), emptySet(), confirmDelete = true))
        compose.onNodeWithTag(RecordsTags.CONFIRM_NO).performClick()
        compose.onNodeWithTag(RecordsTags.CONFIRM_YES).performClick()
        assertEquals(listOf<Any>(MedicationEditEvent.DismissDelete, MedicationEditEvent.ConfirmDelete), calls)
    }

    @Test
    fun theFormHasLoadingMissingAndClosedStates() {
        edit(MedicationEditUiState.Loading)
        assertTrue(exists(RecordsTags.LOADING))
        edit(MedicationEditUiState.Missing)
        assertTrue(exists(MedicationTags.MISSING))
        edit(MedicationEditUiState.Closed)
        assertTrue(exists(MedicationTags.CLOSED))
    }

    // Schedule editor

    private fun schedule(state: ScheduleEditUiState, isNew: Boolean = false) = show { ScheduleEditScreen(state, isNew, { calls += it }, { calls += "back" }) }

    private fun scheduleState(form: ScheduleForm) = ScheduleEditUiState.Editing(form, ScheduleForms.issues(form), today)

    @Test
    fun theScheduleEditorSendsPatternTimeDoseAndSave() {
        schedule(scheduleState(ScheduleForms.of(MedSamples.weekdays)))
        click(MedicationTags.pattern(PatternKind.EVERY_N))
        click(MedicationTags.weekday(DayOfWeek.TUESDAY))
        click(MedicationTags.time(540))
        compose.onNodeWithTag(MedicationTags.DOSE).performTextInput("1")
        click(MedicationTags.SCHEDULE_SAVE)
        click(MedicationTags.SCHEDULE_REMOVE)
        assertTrue(ScheduleEditEvent.SetKind(PatternKind.EVERY_N) in calls)
        assertTrue(ScheduleEditEvent.ToggleDay(DayOfWeek.TUESDAY) in calls)
        assertTrue(ScheduleEditEvent.RemoveTime(540) in calls)
        assertTrue(calls.any { it is ScheduleEditEvent.SetDose })
        assertTrue(ScheduleEditEvent.Save in calls && ScheduleEditEvent.AskRemove in calls)
    }

    @Test
    fun theTimeDialogAddsATime() {
        schedule(scheduleState(ScheduleForms.of(MedSamples.daily)))
        click(MedicationTags.TIME_ADD)
        compose.onNodeWithTag(MedicationTags.TIME_OK).performClick()
        click(MedicationTags.TIME_ADD)
        compose.onNodeWithTag(MedicationTags.TIME_CANCEL).performClick()
        assertEquals(listOf<Any>(ScheduleEditEvent.AddTime(1200)), calls)
    }

    @Test
    fun theDatePickersSetStartAndClearEnd() {
        schedule(scheduleState(ScheduleForms.of(MedSamples.weekdays)))
        click(MedicationTags.START)
        compose.onNodeWithTag(RecordsTags.DATE_OK).performClick()
        click(MedicationTags.END)
        compose.onNodeWithTag(RecordsTags.DATE_CLEAR).performClick()
        click(MedicationTags.END)
        compose.onNodeWithTag(RecordsTags.DATE_CANCEL).performClick()
        assertEquals(listOf<Any>(ScheduleEditEvent.SetStart(MedSamples.weekdays.startDay), ScheduleEditEvent.SetEnd(null)), calls)
    }

    @Test
    fun anEveryNScheduleShowsItsFieldAndANewOneHasNoRemove() {
        val form = ScheduleForms.blank(MedSamples.SCHED_B, MedSamples.MED_A, today).copy(kind = PatternKind.EVERY_N, everyN = "1", showIssues = true)
        schedule(scheduleState(form), isNew = true)
        compose.onNodeWithTag(MedicationTags.EVERY_N).performTextInput("0")
        assertTrue(calls.any { it is ScheduleEditEvent.SetEveryN })
        assertTrue(exists(MedicationTags.ISSUES) && !exists(MedicationTags.SCHEDULE_REMOVE))
    }

    @Test
    fun removeAsksWithTheEndDateAndBusyAndMessagesShow() {
        val state = scheduleState(ScheduleForms.of(MedSamples.daily)).copy(confirmRemove = true, message = MedicationMessage.NOT_FOUND)
        schedule(state)
        compose.onNodeWithTag(RecordsTags.CONFIRM_YES).performClick()
        assertEquals(listOf<Any>(ScheduleEditEvent.ConfirmRemove), calls)
        schedule(scheduleState(ScheduleForms.of(MedSamples.daily)).copy(confirmRemove = true))
        compose.onNodeWithTag(RecordsTags.CONFIRM_NO).performClick()
        schedule(scheduleState(ScheduleForms.of(MedSamples.daily)).copy(busy = true, message = MedicationMessage.FAILED))
        assertTrue(exists(MedicationTags.SAVING))
        compose.onNodeWithTag(MedicationTags.MESSAGE_DISMISS).performClick()
        assertEquals(listOf<Any>(ScheduleEditEvent.ConfirmRemove, ScheduleEditEvent.DismissRemove, ScheduleEditEvent.DismissMessage), calls)
    }

    @Test
    fun theScheduleEditorHasLoadingMissingAndClosedStates() {
        schedule(ScheduleEditUiState.Loading)
        assertTrue(exists(RecordsTags.LOADING))
        schedule(ScheduleEditUiState.Missing)
        assertTrue(exists(MedicationTags.MISSING))
        schedule(ScheduleEditUiState.Closed)
        assertTrue(exists(MedicationTags.CLOSED))
    }

    // Today

    private fun entry(minute: Int, outcome: DoseOutcome?) = SlotEntry(DoseSlot(MedSamples.SCHED_A, today, minute), MedSamples.MED_A, "Test tablet A", "tablets", BigDecimal.ONE, 0, outcome)

    @Test
    fun todayShowsNeutralStatusWordsAndSendsTakenAndSkip() {
        val slots = listOf(entry(480, DoseOutcome.TAKEN), entry(840, DoseOutcome.SKIPPED), entry(1200, null))
        show { TodayScreen(TodayUiState.Open(today, Load.Ready(slots), message = MedicationMessage.LOG_LOCKED), { calls += it }, { calls += "back" }) }
        compose.onNodeWithTag(MedicationTags.status(slots[0].slot)).assertTextContains("Taken")
        compose.onNodeWithTag(MedicationTags.status(slots[1].slot)).assertTextContains("Skipped")
        compose.onNodeWithTag(MedicationTags.status(slots[2].slot)).assertTextContains("Not logged")
        clickIn(MedicationTags.TODAY, MedicationTags.taken(slots[2].slot))
        clickIn(MedicationTags.TODAY, MedicationTags.skipDose(slots[0].slot))
        compose.onNodeWithTag(MedicationTags.MESSAGE_DISMISS).performClick()
        assertEquals(
            listOf<Any>(
                TodayEvent.Log(slots[2].slot, DoseOutcome.TAKEN),
                TodayEvent.Log(slots[0].slot, DoseOutcome.SKIPPED),
                TodayEvent.DismissMessage,
            ),
            calls,
        )
    }

    @Test
    fun aPendingSlotHasItsButtonsOff() {
        val slot = entry(480, null)
        show { TodayScreen(TodayUiState.Open(today, Load.Ready(listOf(slot)), pending = setOf(slot.slot)), {}, {}) }
        compose.onNodeWithTag(MedicationTags.taken(slot.slot)).assertIsNotEnabled()
        compose.onNodeWithTag(MedicationTags.skipDose(slot.slot)).assertIsNotEnabled()
    }

    @Test
    fun todayHasEmptyLoadingFailedAndClosedStates() {
        show { TodayScreen(TodayUiState.Open(today, Load.Ready(emptyList())), {}, {}) }
        assertTrue(exists(MedicationTags.TODAY_EMPTY))
        show { TodayScreen(TodayUiState.Open(today), {}, {}) }
        assertTrue(exists(RecordsTags.LOADING))
        show { TodayScreen(TodayUiState.Open(today, Load.Failed), { calls += it }, {}) }
        compose.onNodeWithTag(RecordsTags.RETRY).performClick()
        assertEquals(listOf<Any>(TodayEvent.Retry), calls)
        show { TodayScreen(TodayUiState.Closed, {}, {}) }
        assertTrue(exists(MedicationTags.CLOSED))
    }

    // History

    @Test
    fun historyShowsEachEntryWithItsSource() {
        val entries = listOf(MedSamples.log(0xd2, today, 480, DoseOutcome.SKIPPED, fromReminder = true), MedSamples.log(0xd1, today - 1, 480, DoseOutcome.TAKEN))
        show { DoseHistoryScreen(DoseHistoryUiState.Open(Load.Ready(HistoryView(MedSamples.tabletA, entries))), {}, { calls += "back" }) }
        compose.onNodeWithText("Recorded from a reminder").assertExists()
        compose.onNodeWithText("Recorded in the app").assertExists()
        compose.onNode(hasTestTag(MedicationTags.historyRow(MedSamples.uuid(0xd2))) and hasAnyDescendant(hasText("Skipped"))).assertExists()
        compose.onNodeWithTag(RecordsTags.BACK).performClick()
        assertEquals(listOf<Any>("back"), calls)
    }

    @Test
    fun historyHasEmptyMissingFailedLoadingAndClosedStates() {
        show { DoseHistoryScreen(DoseHistoryUiState.Open(Load.Ready(HistoryView(MedSamples.tabletA, emptyList()))), {}, {}) }
        assertTrue(exists(MedicationTags.HISTORY_EMPTY))
        show { DoseHistoryScreen(DoseHistoryUiState.Open(Load.Ready(HistoryView(null, emptyList()))), {}, {}) }
        assertTrue(exists(MedicationTags.MISSING))
        show { DoseHistoryScreen(DoseHistoryUiState.Open(Load.Failed), { calls += it }, {}) }
        compose.onNodeWithTag(RecordsTags.RETRY).performClick()
        assertEquals(listOf<Any>(DoseHistoryEvent.Retry), calls)
        show { DoseHistoryScreen(DoseHistoryUiState.Open(), {}, {}) }
        assertTrue(exists(RecordsTags.LOADING))
        show { DoseHistoryScreen(DoseHistoryUiState.Closed, {}, {}) }
        assertTrue(exists(MedicationTags.CLOSED))
    }

    // Stock

    private fun stockView(estimate: RefillEstimate?, medication: com.pirlruc.medsilo.domain.medication.Medication? = MedSamples.tabletA) = StockForms.view(
        medication,
        listOf(MedSamples.count("30"), MedSamples.count("-2", 0xc2, kind = StockEventKind.ADJUSTMENT), MedSamples.count("10", 0xc3, kind = StockEventKind.REFILL)),
        estimate,
        MedSamples.ZONE,
    )

    private fun stock(state: StockUiState) = show { StockScreen(state, { calls += it }, { calls += "back" }) }

    @Test
    fun stockShowsTheRefillDateAndSendsTheEntryForm() {
        val lasts = RefillEstimate.Lasts(today + 15, 15, BigDecimal.ZERO, today + 8, 0)
        stock(StockUiState.Open(Load.Ready(stockView(lasts)), message = MedicationMessage.STOCK_SAVED))
        assertTrue(exists(MedicationTags.REFILL_DATE) && exists(MedicationTags.LAST_COUNT) && exists(MedicationTags.DISCLAIMER))
        compose.onNodeWithText("15 days from today").assertExists()
        clickIn(MedicationTags.STOCK, MedicationTags.stockKind(StockEventKind.REFILL))
        compose.onNodeWithTag(MedicationTags.AMOUNT).performTextInput("5")
        clickIn(MedicationTags.STOCK, MedicationTags.STOCK_SAVE)
        compose.onNodeWithTag(MedicationTags.MESSAGE_DISMISS).performClick()
        compose.onNodeWithTag(MedicationTags.STOCK).performScrollToNode(hasTestTag(MedicationTags.stockRow(MedSamples.uuid(0xc3))))
        compose.onNode(hasTestTag(MedicationTags.stockRow(MedSamples.uuid(0xc3))) and hasAnyDescendant(hasText("+10 tablets"))).assertExists()
        assertTrue(StockScreenEvent.SetKind(StockEventKind.REFILL) in calls)
        assertTrue(calls.any { it is StockScreenEvent.SetAmount })
        assertTrue(StockScreenEvent.Add in calls && StockScreenEvent.DismissMessage in calls)
    }

    @Test
    fun everyEstimateHasNeutralCopy() {
        val copies = mapOf(
            RefillEstimate.BeyondHorizon to "The stock lasts more than 10 years at this schedule.",
            RefillEstimate.EndsBeforeStockRuns to "The schedules end before the stock runs out.",
            RefillEstimate.NoActiveSchedule to "No scheduled doses after the last count.",
            RefillEstimate.AsNeeded to "No estimate for as-needed medicines",
            RefillEstimate.AlreadyEmpty to "The last count is less than one dose.",
            RefillEstimate.NoStock to "Stock not set. Add a count to see an estimate.",
        )
        copies.forEach { (estimate, copy) ->
            stock(StockUiState.Open(Load.Ready(stockView(estimate))))
            compose.onNodeWithText(copy).assertExists()
        }
    }

    @Test
    fun stockShowsIssuesBusyAndEveryOtherState() {
        val form = StockForm(amount = "x", showIssues = true)
        stock(StockUiState.Open(Load.Ready(StockForms.view(MedSamples.tabletA, emptyList(), null, MedSamples.ZONE)), form, setOf(MedicationIssue.UNITS_INVALID), busy = true))
        assertTrue(exists(MedicationTags.ISSUES) && exists(MedicationTags.SAVING) && !exists(MedicationTags.LAST_COUNT))
        stock(StockUiState.Open(Load.Ready(stockView(null, medication = null))))
        assertTrue(exists(MedicationTags.MISSING))
        stock(StockUiState.Open())
        assertTrue(exists(RecordsTags.LOADING))
        stock(StockUiState.Open(Load.Failed))
        compose.onNodeWithTag(RecordsTags.RETRY).performClick()
        assertEquals(listOf<Any>(StockScreenEvent.Retry), calls)
        stock(StockUiState.Closed)
        assertTrue(exists(MedicationTags.CLOSED))
    }

    // As-needed doses

    private val prnEntries = listOf(
        AsNeededEntry(MedSamples.MED_PRN, "Test drops C", "drops", listOf(MedSamples.prnDose(0xe1, today, 14 * 60 + 5, "1"), MedSamples.prnDose(0xe2, today, 9 * 60))),
    )

    @Test
    fun todayShowsAnAsNeededCardWithTheTimesAndAmountsAndLeadsToTheLog() {
        show { TodayScreen(TodayUiState.Open(today, Load.Ready(emptyList()), asNeeded = Load.Ready(prnEntries)), { calls += it }, {}, onLogDose = { calls += "log:$it" }) }
        assertTrue(exists(MedicationTags.TODAY_EMPTY))
        assertTrue(exists(MedicationTags.prnCard(MedSamples.MED_PRN)))
        compose.onNodeWithTag(MedicationTags.prnTime(MedSamples.uuid(0xe1))).assertTextContains("2:05", substring = true)
        compose.onNodeWithTag(MedicationTags.prnTime(MedSamples.uuid(0xe1))).assertTextContains("1 drops", substring = true)
        assertTrue(!exists(MedicationTags.prnNone(MedSamples.MED_PRN)))
        clickIn(MedicationTags.TODAY, MedicationTags.prnLogDose(MedSamples.MED_PRN))
        assertEquals(listOf<Any>("log:${MedSamples.MED_PRN}"), calls)
    }

    @Test
    fun todayShowsNothingLoggedAndHasNoSectionWithoutAsNeededMedicines() {
        val none = listOf(AsNeededEntry(MedSamples.MED_PRN, "Test drops C", "drops", emptyList()))
        show { TodayScreen(TodayUiState.Open(today, Load.Ready(emptyList()), asNeeded = Load.Ready(none)), {}, {}) }
        compose.onNodeWithTag(MedicationTags.prnNone(MedSamples.MED_PRN)).assertTextContains("Nothing logged today")
        show { TodayScreen(TodayUiState.Open(today, Load.Ready(emptyList()), asNeeded = Load.Ready(emptyList())), {}, {}) }
        assertTrue(!exists(MedicationTags.prnCard(MedSamples.MED_PRN)))
        show { TodayScreen(TodayUiState.Open(today, Load.Ready(emptyList())), {}, {}) }
        assertTrue(!exists(MedicationTags.prnCard(MedSamples.MED_PRN)))
        show { TodayScreen(TodayUiState.Open(today, Load.Ready(emptyList()), asNeeded = Load.Failed), { calls += it }, {}) }
        compose.onNodeWithTag(RecordsTags.RETRY).performClick()
        assertEquals(listOf<Any>(TodayEvent.Retry), calls)
    }

    private fun log(state: AsNeededLogUiState) = show { AsNeededLogScreen(state, { calls += it }, { calls += "back" }) }

    private fun logOpen(form: AsNeededForm = AsNeededForm(minute = 12 * 60), issues: Set<MedicationIssue> = emptySet(), busy: Boolean = false) = AsNeededLogUiState.Open(MedSamples.prn, form, issues, busy = busy)

    @Test
    fun theLogScreenSendsEveryControlAndOpensTheTimePicker() {
        log(logOpen())
        click(MedicationTags.PRN_DAY_YESTERDAY)
        click(MedicationTags.PRN_DAY_TODAY)
        compose.onNodeWithTag(MedicationTags.PRN_AMOUNT).performTextInput("2")
        click(MedicationTags.PRN_SAVE)
        click(MedicationTags.PRN_TIME)
        compose.onNodeWithTag(MedicationTags.TIME_OK).performClick()
        compose.onNodeWithTag(RecordsTags.BACK).performClick()
        assertEquals(
            listOf<Any>(
                AsNeededLogEvent.SetDay(DayChoice.YESTERDAY),
                AsNeededLogEvent.SetDay(DayChoice.TODAY),
                AsNeededLogEvent.SetAmount("2"),
                AsNeededLogEvent.Save,
                AsNeededLogEvent.SetMinute(12 * 60),
                "back",
            ),
            calls,
        )
        compose.onNodeWithText("Amount in drops (optional)").assertExists()
    }

    @Test
    fun theLogScreenShowsIssuesBusyAndEveryOtherState() {
        log(logOpen(AsNeededForm(minute = 0, amount = "x", showIssues = true), setOf(MedicationIssue.TIME_INVALID, MedicationIssue.UNITS_INVALID)))
        assertTrue(exists(MedicationTags.PRN_ISSUES))
        compose.onNodeWithText("Choose a time from today or yesterday that has already passed.").assertExists()
        log(logOpen(busy = true))
        assertTrue(exists(MedicationTags.SAVING) && !exists(MedicationTags.PRN_SAVE))
        log(AsNeededLogUiState.Open(MedSamples.prn, AsNeededForm(minute = 0), emptySet(), message = MedicationMessage.NOT_FOUND))
        compose.onNodeWithTag(MedicationTags.MESSAGE_DISMISS).performClick()
        assertEquals(listOf<Any>(AsNeededLogEvent.DismissMessage), calls)
        log(AsNeededLogUiState.Missing)
        assertTrue(exists(MedicationTags.MISSING))
        log(AsNeededLogUiState.Loading)
        assertTrue(exists(RecordsTags.LOADING))
        log(AsNeededLogUiState.Closed)
        assertTrue(exists(MedicationTags.CLOSED))
    }

    @Test
    fun historyShowsAnAsNeededRowAndAsksBeforeRemoving() {
        val entries = listOf(MedSamples.prnEntry(0xe1, today, 600, "2"), MedSamples.prnEntry(0xe2, today, 500))
        val view = HistoryView(MedSamples.prn, entries)
        show { DoseHistoryScreen(DoseHistoryUiState.Open(Load.Ready(view)), { calls += it }, {}) }
        compose.onNode(hasTestTag(MedicationTags.historyRow(MedSamples.uuid(0xe1))) and hasAnyDescendant(hasText("Taken (as needed)"))).assertExists()
        compose.onNodeWithText("2 drops").assertExists()
        clickIn(MedicationTags.HISTORY, MedicationTags.historyRemove(MedSamples.uuid(0xe1)))
        assertEquals(listOf<Any>(DoseHistoryEvent.AskRemove(MedSamples.uuid(0xe1))), calls)
        calls.clear()
        show { DoseHistoryScreen(DoseHistoryUiState.Open(Load.Ready(view), confirmRemove = MedSamples.uuid(0xe1), message = MedicationMessage.REMOVE_FAILED), { calls += it }, {}) }
        compose.onNodeWithText("Remove this dose?").assertExists()
        compose.onNodeWithTag(RecordsTags.CONFIRM_YES).performClick()
        assertEquals(listOf<Any>(DoseHistoryEvent.ConfirmRemove), calls)
        calls.clear()
        show { DoseHistoryScreen(DoseHistoryUiState.Open(Load.Ready(view), confirmRemove = MedSamples.uuid(0xe1)), { calls += it }, {}) }
        compose.onNodeWithTag(RecordsTags.CONFIRM_NO).performClick()
        assertEquals(listOf<Any>(DoseHistoryEvent.DismissRemove), calls)
        show { DoseHistoryScreen(DoseHistoryUiState.Open(Load.Ready(view), busy = true), {}, {}) }
        compose.onNodeWithTag(MedicationTags.historyRemove(MedSamples.uuid(0xe1)), useUnmergedTree = true).assertIsNotEnabled()
    }

    @Test
    fun theMedicineScreenOffersLogADoseOnlyForAsNeededMedicines() {
        edit(MedicationEditUiState.Editing(MedicationForms.of(MedSamples.prn), emptySet(), emptyList()))
        click(MedicationTags.PRN_LOG_OPEN)
        assertEquals(listOf<Any>("prn"), calls)
        edit(MedicationEditUiState.Editing(MedicationForms.of(MedSamples.tabletA), emptySet(), emptyList()))
        assertTrue(!exists(MedicationTags.PRN_LOG_OPEN))
    }
}
