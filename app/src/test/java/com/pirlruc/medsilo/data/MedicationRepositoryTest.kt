package com.pirlruc.medsilo.data

import android.app.Application
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.MergeDecision
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.domain.medication.StockEvent
import com.pirlruc.medsilo.domain.medication.StockEventKind
import com.pirlruc.medsilo.domain.reminder.PendingDose
import com.pirlruc.medsilo.runIgnoringFailure
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MedicationRepositoryTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val zone = ZoneId.of("UTC")
    private val clock = Instant.parse("2026-12-11T12:00:00Z")
    private var current = clock
    private val today = ScheduleExpander.localDay(clock.toEpochMilli(), zone)
    private val ids = AtomicInteger(0x100)
    private lateinit var database: MedsiloDatabase
    private lateinit var job: CompletableJob
    private lateinit var repo: MedicationRepository

    @Before
    fun open() {
        database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
        job = SupervisorJob()
        repo = MedicationRepository(database, Vault(CoroutineScope(job + Dispatchers.IO)), now = { current }, newId = { uuid(ids.incrementAndGet()) })
    }

    @After
    fun close() {
        job.cancel()
        runIgnoringFailure { database.close() }
    }

    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012x".format(n)

    private val med = uuid(1)
    private val other = uuid(2)
    private val sched = uuid(0xa1)
    private val sched2 = uuid(0xa2)

    private fun medication(id: String = med, label: String = "Synthetic tablet", asNeeded: Boolean = false, archived: Boolean = false) = Medication(id, label, "tablets", archived, asNeeded)

    private fun schedule(
        id: String = sched,
        medicationId: String = med,
        times: List<Int> = listOf(480, 1200),
        pattern: SchedulePattern = SchedulePattern.Daily,
        start: Long = today - 30,
        end: Long? = null,
        dose: String = "1",
    ) = DoseSchedule(id, medicationId, times, pattern, start, end, BigDecimal(dose))

    private fun slot(day: Long = today, minute: Int = 480, scheduleId: String = sched) = DoseSlot(scheduleId, day, minute)

    private fun pending(
        id: String,
        outcome: DoseOutcome,
        at: Long,
        slot: DoseSlot = slot(),
        medicationId: String = med,
        zoneId: String = "Europe/Lisbon",
        utc: Long = 777,
    ) = PendingDose(id, "abcd", medicationId, slot.scheduleId, slot.epochDay, slot.minute, outcome, at, zoneId, utc)

    private fun seed() = runBlocking {
        assertEquals(MedicationSaveResult.Saved, repo.saveMedication(medication()))
        assertEquals(MedicationSaveResult.Saved, repo.saveSchedule(schedule()))
    }

    private fun raw(): SupportSQLiteDatabase = database.openHelper.writableDatabase

    private fun strings(sql: String): List<String> = raw().query(sql).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    private fun count(table: String): Int = strings("SELECT COUNT(*) FROM $table").single().toInt()

    private fun logRows() = strings("SELECT id || '|' || outcome || '|' || logged_at_ms || '|' || source || '|' || COALESCE(units_text, 'null') || '|' || zone_id || '|' || sched_utc_ms FROM dose_log")

    // Medications, schedules, stock

    @Test
    fun aMedicationIsCreatedEditedAndKeepsItsCreationTime() = runBlocking {
        repo.saveMedication(medication())
        val created = strings("SELECT created_at FROM medication").single()
        assertEquals(MedicationSaveResult.Saved, repo.saveMedication(medication(label = "Renamed")))
        assertEquals(created, strings("SELECT created_at FROM medication").single())
        assertEquals(listOf("Renamed"), repo.observeMedications().first().map { it.label })
        assertEquals(MedicationSaveResult.Invalid(setOf(MedicationIssue.LABEL_INVALID)), repo.saveMedication(medication(label = " ")))
        assertEquals(1, count("medication"))
    }

    @Test
    fun archivedMedicinesListAfterTheActiveOnes() = runBlocking {
        repo.saveMedication(medication(med, "Alpha", archived = true))
        repo.saveMedication(medication(other, "Zeta"))
        assertEquals(listOf("Zeta", "Alpha"), repo.observeMedications().first().map { it.label })
    }

    @Test
    fun aScheduleNeedsItsMedicineKeepsItsOrderAndRoundTripsEveryPattern() = runBlocking {
        assertEquals(MedicationSaveResult.NotFound, repo.saveSchedule(schedule()))
        repo.saveMedication(medication())
        repo.saveMedication(medication(other))
        val weekdays = SchedulePattern.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY))
        val everyN = SchedulePattern.EveryNDays(3, today - 3)
        repo.saveSchedule(schedule(sched, times = listOf(60)))
        repo.saveSchedule(schedule(sched2, pattern = weekdays, dose = "1.5"))
        repo.saveSchedule(schedule(uuid(0xa3), pattern = everyN))
        repo.saveSchedule(schedule(sched, times = listOf(90), pattern = SchedulePattern.Daily))
        val stored = repo.observeSchedules(med).first()
        assertEquals(listOf(sched, sched2, uuid(0xa3)), stored.map { it.id })
        assertEquals(listOf(90), stored[0].timesMinutes)
        assertEquals(weekdays, stored[1].pattern)
        assertEquals(BigDecimal("1.5"), stored[1].doseUnits)
        assertEquals(everyN, stored[2].pattern)
        assertEquals(MedicationSaveResult.NotFound, repo.saveSchedule(schedule(sched, medicationId = other)))
        assertEquals(MedicationSaveResult.Invalid(setOf(MedicationIssue.TIMES_INVALID)), repo.saveSchedule(schedule(times = emptyList())))
        assertTrue(repo.observeSchedules(other).first().isEmpty())
    }

    @Test
    fun removingAScheduleSetsItsEndDayAndKeepsTheRow() = runBlocking {
        seed()
        assertEquals(MedicationSaveResult.NotFound, repo.endSchedule(sched2, today))
        assertEquals(MedicationSaveResult.Invalid(setOf(MedicationIssue.DATE_RANGE_INVALID)), repo.endSchedule(sched, today - 31))
        assertEquals(MedicationSaveResult.Saved, repo.endSchedule(sched, today))
        assertEquals(today, repo.observeSchedules(med).first().single().endDay)
        assertEquals(1, count("dose_schedule"))
    }

    @Test
    fun stockEventsNeedTheirMedicineAndAreDeletedOneByOne() = runBlocking {
        val event = StockEvent(uuid(0xc1), med, StockEventKind.BASELINE, BigDecimal("30"), clock.toEpochMilli())
        assertEquals(MedicationSaveResult.NotFound, repo.saveStockEvent(event))
        repo.saveMedication(medication())
        assertEquals(MedicationSaveResult.Saved, repo.saveStockEvent(event))
        assertEquals(MedicationSaveResult.Invalid(setOf(MedicationIssue.UNITS_INVALID)), repo.saveStockEvent(event.copy(units = BigDecimal("-1"))))
        assertEquals(listOf(event), repo.observeStock(med).first())
        assertEquals(DeleteResult.Deleted, repo.deleteStockEvent(event.id))
        assertEquals(DeleteResult.NotFound, repo.deleteStockEvent(event.id))
    }

    @Test
    fun deletingAMedicineLeavesNoChildrenAndTouchesNoOtherMedicine() = runBlocking {
        seed()
        repo.saveMedication(medication(other, "Other"))
        repo.saveSchedule(schedule(sched2, medicationId = other))
        repo.saveStockEvent(StockEvent(uuid(0xc1), med, StockEventKind.BASELINE, BigDecimal("30"), 1))
        repo.saveStockEvent(StockEvent(uuid(0xc2), other, StockEventKind.BASELINE, BigDecimal("30"), 1))
        repo.logDose(slot(), DoseOutcome.TAKEN, zone)
        repo.logDose(slot(scheduleId = sched2), DoseOutcome.SKIPPED, zone)
        assertEquals(DeleteResult.Deleted, repo.deleteMedication(med))
        assertEquals(
            listOf(0, 0, 0, 0),
            listOf("dose_log", "stock_event", "dose_schedule", "medication").map { table ->
                strings("SELECT COUNT(*) FROM $table WHERE ${if (table == "medication") "id" else "medication_id"} = '$med'").single().toInt()
            },
        )
        assertEquals(listOf(1, 1, 1, 1), listOf("dose_log", "stock_event", "dose_schedule", "medication").map(::count))
        assertEquals(DeleteResult.NotFound, repo.deleteMedication(med))
    }

    // Dose log

    @Test
    fun historyIsNewestFirstPerMedicineMarksReminderEntriesAndListsAsNeededRowsAmongThem() = runBlocking {
        seed()
        repo.saveMedication(medication(other, "Other"))
        repo.saveSchedule(schedule(sched2, medicationId = other))
        repo.logDose(slot(today - 1, 480), DoseOutcome.TAKEN, zone)
        repo.logDose(slot(today, 480), DoseOutcome.SKIPPED, zone)
        repo.logDose(slot(scheduleId = sched2), DoseOutcome.TAKEN, zone)
        repo.drainPending(listOf(pending(uuid(0xd1), DoseOutcome.TAKEN, 5, slot(today, 1200))))
        val at600 = ScheduleExpander.resolve(slot(today, 600), zone)
        raw().execSQL("INSERT INTO dose_log VALUES ('${uuid(0xd2)}', '$med', NULL, $today, 600, $at600, 'UTC', 'TAKEN', 1, 'APP', NULL)")
        val history = repo.observeHistory(med).first()
        assertEquals(listOf(uuid(0xd1), uuid(0xd2), history[2].id, history[3].id), history.map { it.id })
        val planned = history.filterIsInstance<DoseHistoryEntry.Planned>()
        assertEquals(listOf(today to 1200, today to 480, today - 1 to 480), planned.map { it.log.slot.epochDay to it.log.slot.minute })
        assertEquals(listOf(true, false, false), planned.map { it.fromReminder })
        assertEquals(listOf(DoseOutcome.TAKEN, DoseOutcome.SKIPPED, DoseOutcome.TAKEN), planned.map { it.log.outcome })
        assertEquals(listOf(uuid(0xd2)), history.filterIsInstance<DoseHistoryEntry.AsNeeded>().map { it.id })
        assertEquals(1, repo.observeHistory(other).first().size)
    }

    @Test
    fun skipThenTakenWithDifferentIdsLeavesTheTaken() = runBlocking {
        seed()
        assertEquals(DoseLogResult.Logged(MergeDecision.INSERT), repo.logDose(slot(), DoseOutcome.SKIPPED, zone))
        val skipId = strings("SELECT id FROM dose_log").single()
        // Same instant: the larger id (the later tap's) wins.
        assertEquals(DoseLogResult.Logged(MergeDecision.REPLACE), repo.logDose(slot(), DoseOutcome.TAKEN, zone))
        assertEquals(1, count("dose_log"))
        val row = strings("SELECT id || '|' || outcome FROM dose_log").single()
        assertTrue(row, row.endsWith("|TAKEN") && !row.startsWith(skipId))
    }

    @Test
    fun anEarlierTimestampNeverReplacesALaterOne() = runBlocking {
        seed()
        current = clock.plusSeconds(60)
        repo.logDose(slot(), DoseOutcome.TAKEN, zone)
        current = clock
        assertEquals(DoseLogResult.Logged(MergeDecision.IGNORE), repo.logDose(slot(), DoseOutcome.SKIPPED, zone))
        assertEquals(listOf("TAKEN"), strings("SELECT outcome FROM dose_log"))
    }

    @Test
    fun aLaterTapReplacesTheEarlierOne() = runBlocking {
        seed()
        repo.logDose(slot(), DoseOutcome.TAKEN, zone)
        current = clock.plusSeconds(300)
        assertEquals(DoseLogResult.Logged(MergeDecision.REPLACE), repo.logDose(slot(), DoseOutcome.SKIPPED, zone))
        val row = logRows().single().split("|")
        assertEquals(listOf("SKIPPED", current.toEpochMilli().toString(), "APP", "1", "UTC"), row.drop(1).take(5))
    }

    @Test
    fun aDoseThatIsNotAScheduledSlotIsNotLogged() = runBlocking {
        seed()
        assertEquals(DoseLogResult.NotFound, repo.logDose(slot(scheduleId = sched2), DoseOutcome.TAKEN, zone))
        assertEquals(DoseLogResult.NotFound, repo.logDose(slot(minute = 481), DoseOutcome.TAKEN, zone))
        assertEquals(DoseLogResult.NotFound, repo.logDose(slot(day = today - 31), DoseOutcome.TAKEN, zone))
        assertEquals(0, count("dose_log"))
    }

    @Test
    fun drainOutOfOrderResolvesByLoggedAtThenId() = runBlocking {
        seed()
        val skip = pending(uuid(0x10), DoseOutcome.SKIPPED, at = 100)
        val taken = pending(uuid(0x11), DoseOutcome.TAKEN, at = 200)
        assertEquals(DrainResult.Drained(setOf(taken.id, skip.id), emptySet()), repo.drainPending(listOf(taken, skip)))
        assertEquals(listOf("${taken.id}|TAKEN|200|NOTIFICATION|1|Europe/Lisbon|777"), logRows())
        // Equal times: the larger id wins, whatever the arrival order.
        val a = pending(uuid(0x20), DoseOutcome.SKIPPED, at = 300, slot = slot(minute = 1200))
        val b = pending(uuid(0x21), DoseOutcome.TAKEN, at = 300, slot = slot(minute = 1200))
        repo.drainPending(listOf(b, a))
        assertEquals(listOf("${b.id}|TAKEN"), strings("SELECT id || '|' || outcome FROM dose_log WHERE sched_minute = 1200"))
    }

    @Test
    fun replayingAWholeDrainTwiceIsIdempotent() = runBlocking {
        seed()
        val entries = listOf(
            pending(uuid(0x10), DoseOutcome.SKIPPED, at = 100),
            pending(uuid(0x11), DoseOutcome.TAKEN, at = 200),
            pending(uuid(0x12), DoseOutcome.SKIPPED, at = 150, slot = slot(minute = 1200)),
        )
        val first = repo.drainPending(entries)
        val afterFirst = strings("SELECT id || '|' || outcome || '|' || logged_at_ms FROM dose_log ORDER BY id")
        val second = repo.drainPending(entries.reversed())
        assertEquals(first, second)
        assertEquals(afterFirst, strings("SELECT id || '|' || outcome || '|' || logged_at_ms FROM dose_log ORDER BY id"))
        assertEquals(2, count("dose_log"))
    }

    @Test
    fun drainDropsUnknownMedicationsSchedulesAndSlots() = runBlocking {
        seed()
        val good = pending(uuid(0x10), DoseOutcome.TAKEN, at = 1)
        val unknownMedication = pending(uuid(0x11), DoseOutcome.TAKEN, at = 1, medicationId = other)
        val unknownSchedule = pending(uuid(0x12), DoseOutcome.TAKEN, at = 1, slot = slot(scheduleId = sched2))
        val unknownSlot = pending(uuid(0x13), DoseOutcome.TAKEN, at = 1, slot = slot(minute = 481))
        val outsideRange = pending(uuid(0x14), DoseOutcome.TAKEN, at = 1, slot = slot(day = today - 31))
        val badZone = pending(uuid(0x15), DoseOutcome.TAKEN, at = 1, zoneId = "Not/AZone")
        val result = repo.drainPending(listOf(good, unknownMedication, unknownSchedule, unknownSlot, outsideRange, badZone)) as DrainResult.Drained
        assertEquals(setOf(good.id), result.applied)
        assertEquals(setOf(unknownMedication.id, unknownSchedule.id, unknownSlot.id, outsideRange.id, badZone.id), result.dropped)
        assertEquals(result.applied + result.dropped, result.settled)
        assertEquals(1, count("dose_log"))
    }

    @Test
    fun drainDropsAnEntryWhoseScheduleBelongsToAnotherMedicine() = runBlocking {
        seed()
        repo.saveMedication(medication(other))
        val crossed = pending(uuid(0x10), DoseOutcome.TAKEN, at = 1, medicationId = other)
        assertEquals(DrainResult.Drained(emptySet(), setOf(crossed.id)), repo.drainPending(listOf(crossed)))
        assertEquals(0, count("dose_log"))
    }

    // Reads

    @Test
    fun todaysSlotsCarryTheirOutcomeAndSkipArchivedAndAsNeededMedicines() = runBlocking {
        seed()
        repo.saveMedication(medication(other, "Archived", archived = true))
        repo.saveSchedule(schedule(sched2, medicationId = other))
        repo.logDose(slot(minute = 1200), DoseOutcome.TAKEN, zone)
        val entries = repo.observeSlots(today, today, zone).first()
        assertEquals(listOf(480, 1200), entries.map { it.slot.minute })
        assertEquals(listOf(null, DoseOutcome.TAKEN), entries.map { it.outcome })
        assertEquals("Synthetic tablet", entries[0].label)
        assertEquals(ScheduleExpander.resolve(slot(), zone), entries[0].instantMs)
        assertEquals(4, repo.observeSlots(today - 1, today, zone).first().size)
        assertEquals(2 * MedicationRepository.MAX_RANGE_DAYS.toInt(), repo.observeSlots(today - 30, today + 1000, zone).first().size)
    }

    @Test
    fun theRefillProjectionFollowsTheStockCount() = runBlocking {
        assertNull(repo.observeRefill(med, zone).first())
        seed()
        assertEquals(RefillEstimate.NoStock, repo.observeRefill(med, zone).first())
        repo.saveStockEvent(StockEvent(uuid(0xc1), med, StockEventKind.BASELINE, BigDecimal("20"), clock.toEpochMilli()))
        val estimate = repo.observeRefill(med, zone).first() as RefillEstimate.Lasts
        assertEquals(today + 10, estimate.runOutDay)
        assertEquals(today + 3, estimate.refillDay)
    }

    @Test
    fun rowsThatDoNotReadBackAreLeftOut() = runBlocking {
        seed()
        raw().execSQL("INSERT INTO medication VALUES ('bad-kind', 'x', 'WEIRD', 'u', 7, 0, 1, 1)")
        raw().execSQL("INSERT INTO medication VALUES ('$other', ' padded', 'SCHEDULED', 'u', 7, 0, 1, 1)")
        listOf(
            "'${uuid(0xb1)}', '$med', '1', 'a,b', 'DAILY', 0, NULL, 0, NULL, 0",
            "'${uuid(0xb2)}', '$med', '1', '480', 'MONTHLY', 0, NULL, 0, NULL, 0",
            "'${uuid(0xb3)}', '$med', '1', '480', 'EVERY_N', 3, NULL, 0, NULL, 0",
            "'${uuid(0xb4)}', '$med', 'many', '480', 'DAILY', 0, NULL, 0, NULL, 0",
        ).forEach { raw().execSQL("INSERT INTO dose_schedule VALUES ($it)") }
        raw().execSQL("INSERT INTO stock_event VALUES ('${uuid(0xc1)}', '$med', 'WEIRD', '1', 1)")
        raw().execSQL("INSERT INTO stock_event VALUES ('${uuid(0xc2)}', '$med', 'REFILL', 'lots', 1)")
        raw().execSQL("INSERT INTO dose_log VALUES ('${uuid(0xd1)}', '$med', NULL, $today, 480, 1, 'UTC', 'TAKEN', 1, 'APP', NULL)")
        raw().execSQL("INSERT INTO dose_log VALUES ('${uuid(0xd2)}', '$med', '$sched', $today, 480, 1, 'UTC', 'MAYBE', 1, 'APP', NULL)")
        assertEquals(listOf(med), repo.observeMedications().first().map { it.id })
        assertEquals(listOf(sched), repo.observeSchedules(med).first().map { it.id })
        assertTrue(repo.observeStock(med).first().isEmpty())
        assertTrue(repo.observeSlots(today, today, zone).first().all { it.outcome == null })
        assertEquals(PersonRulesShape(1, 0, 0), repo.rulesFor("abcd", "lisa", zone)!!.let { PersonRulesShape(it.schedules.size, it.refills.size, it.early.size) })
    }

    private data class PersonRulesShape(val schedules: Int, val refills: Int, val early: Int)

    // The reminder projection

    @Test
    fun rulesCarryTheScheduleRulesRefillInstantsAndEarlySlots() = runBlocking {
        seed()
        repo.saveStockEvent(StockEvent(uuid(0xc1), med, StockEventKind.BASELINE, BigDecimal("20"), clock.toEpochMilli()))
        repo.logDose(slot(minute = 1200), DoseOutcome.TAKEN, zone)
        repo.logDose(slot(day = today - 5), DoseOutcome.TAKEN, zone)
        repo.drainPending(listOf(pending(uuid(0x10), DoseOutcome.TAKEN, at = 5, slot = slot(minute = 480))))
        val rules = repo.rulesFor("abcd", "lisa", zone)!!
        assertEquals("abcd", rules.alias)
        assertEquals(listOf(schedule().let { it.rule() }), rules.schedules)
        assertEquals(setOf(slot(minute = 1200)), rules.early)
        val refill = rules.refills.single()
        assertEquals(med, refill.medicationId)
        assertEquals(ScheduleExpander.resolve(DoseSlot("", today + 3, 540), zone), refill.instantMs)
    }

    @Test
    fun rulesLeaveOutArchivedAsNeededAndLongEndedMedicines() = runBlocking {
        seed()
        repo.saveMedication(medication(other, "Archived", archived = true))
        repo.saveSchedule(schedule(sched2, medicationId = other))
        val prn = uuid(3)
        repo.saveMedication(medication(prn, "Prn", asNeeded = true))
        repo.saveSchedule(schedule(uuid(0xa3), medicationId = prn))
        repo.endSchedule(sched, today - 5)
        val rules = repo.rulesFor("abcd", "lisa", zone)!!
        assertTrue(rules.schedules.isEmpty())
        assertTrue(rules.refills.isEmpty())
    }

    @Test
    fun aMedicineWithRemindersOffKeepsItsSlotsButLeavesTheRules() = runBlocking {
        seed()
        repo.saveStockEvent(StockEvent(uuid(0xc1), med, StockEventKind.BASELINE, BigDecimal("20"), clock.toEpochMilli()))
        val on = repo.observeMedications().first().single()
        assertTrue(on.remindersEnabled)
        assertEquals(1, repo.rulesFor("abcd", "lisa", zone)!!.refills.size)
        repo.saveMedication(on.copy(remindersEnabled = false))
        assertEquals(false, repo.observeMedications().first().single().remindersEnabled)
        val rules = repo.rulesFor("abcd", "lisa", zone)!!
        assertTrue(rules.schedules.isEmpty())
        assertTrue(rules.refills.isEmpty())
        assertEquals(2, repo.observeSlots(today, today, zone).first().size)
        repo.saveMedication(on)
        assertEquals(1, repo.rulesFor("abcd", "lisa", zone)!!.schedules.size)
    }

    // As-needed doses

    private val prn = uuid(3)

    private suspend fun seedPrn() {
        repo.saveMedication(medication(prn, "Drops", asNeeded = true))
    }

    private fun at(hour: Int, dayOffset: Long = 0) = clock.toEpochMilli() + (hour - 12) * 3_600_000L + dayOffset * 86_400_000L

    @Test
    fun anAsNeededDoseIsLoggedAndReadBackThroughTodayAndHistory() = runBlocking {
        seedPrn()
        val first = repo.logAsNeeded(prn, at(9), null, zone)
        val second = repo.logAsNeeded(prn, at(11), BigDecimal("1.5"), zone) as AsNeededResult.Logged
        assertTrue(first is AsNeededResult.Logged)
        val entry = repo.observeAsNeededDay(today).first().single()
        assertEquals(prn, entry.medicationId)
        assertEquals("Drops", entry.label)
        assertEquals("tablets", entry.unitsText)
        assertEquals(listOf(11 * 60, 9 * 60), entry.doses.map { it.localMinute() })
        assertEquals(listOf(BigDecimal("1.5"), null), entry.doses.map { it.units })
        assertEquals(second.id, entry.doses.first().id)
        val history = repo.observeHistory(prn).first()
        assertEquals(listOf(second.id, (first as AsNeededResult.Logged).id), history.map { it.id })
        assertTrue(history.all { it is DoseHistoryEntry.AsNeeded })
        assertTrue(repo.observeAsNeededDay(today - 1).first().single().doses.isEmpty())
        val row = strings("SELECT COALESCE(schedule_id, 'null') || '|' || outcome || '|' || source || '|' || sched_epoch_day || '|' || sched_minute || '|' || units_text FROM dose_log WHERE id = '${second.id}'")
        assertEquals(listOf("null|TAKEN|APP|$today|660|1.5"), row)
    }

    @Test
    fun twoDosesAtTheSameMinuteBothPersist() = runBlocking {
        seedPrn()
        repo.logAsNeeded(prn, at(9), null, zone)
        repo.logAsNeeded(prn, at(9), null, zone)
        assertEquals(2, count("dose_log"))
        assertEquals(2, repo.observeAsNeededDay(today).first().single().doses.size)
    }

    @Test
    fun yesterdayIsAcceptedAndTheFutureAndTwoDaysAgoAreRefused() = runBlocking {
        seedPrn()
        assertTrue(repo.logAsNeeded(prn, at(8, -1), null, zone) is AsNeededResult.Logged)
        assertEquals(AsNeededResult.Invalid(setOf(MedicationIssue.TIME_INVALID)), repo.logAsNeeded(prn, at(13), null, zone))
        assertEquals(AsNeededResult.Invalid(setOf(MedicationIssue.TIME_INVALID)), repo.logAsNeeded(prn, at(12, -2), null, zone))
        assertEquals(AsNeededResult.Invalid(setOf(MedicationIssue.UNITS_INVALID)), repo.logAsNeeded(prn, at(9), BigDecimal.ZERO, zone))
        assertEquals(1, count("dose_log"))
        assertEquals(1, repo.observeAsNeededDay(today - 1).first().single().doses.size)
    }

    @Test
    fun aDoseIsRefusedForAScheduledArchivedOrMissingMedicine() = runBlocking {
        seed()
        assertEquals(AsNeededResult.NotFound, repo.logAsNeeded(med, at(9), null, zone))
        repo.saveMedication(medication(prn, "Drops", asNeeded = true, archived = true))
        assertEquals(AsNeededResult.NotFound, repo.logAsNeeded(prn, at(9), null, zone))
        assertEquals(AsNeededResult.NotFound, repo.logAsNeeded(uuid(0x77), at(9), null, zone))
        assertEquals(0, count("dose_log"))
        assertTrue(repo.observeAsNeededDay(today).first().isEmpty())
    }

    @Test
    fun removingRemovesOnlyAnAsNeededRow() = runBlocking {
        seed()
        seedPrn()
        val logged = repo.logAsNeeded(prn, at(9), null, zone) as AsNeededResult.Logged
        repo.logDose(slot(), DoseOutcome.TAKEN, zone)
        val plannedId = strings("SELECT id FROM dose_log WHERE schedule_id IS NOT NULL").single()
        assertEquals(DeleteResult.NotFound, repo.removeAsNeeded(plannedId))
        assertEquals(DeleteResult.NotFound, repo.removeAsNeeded(uuid(0x88)))
        assertEquals(2, count("dose_log"))
        assertEquals(DeleteResult.Deleted, repo.removeAsNeeded(logged.id))
        assertEquals(listOf(plannedId), strings("SELECT id FROM dose_log"))
        assertEquals(DeleteResult.NotFound, repo.removeAsNeeded(logged.id))
    }

    @Test
    fun deletingTheMedicineRemovesItsAsNeededDoses() = runBlocking {
        seedPrn()
        repo.logAsNeeded(prn, at(9), null, zone)
        assertEquals(DeleteResult.Deleted, repo.deleteMedication(prn))
        assertEquals(0, count("dose_log"))
    }

    @Test
    fun asNeededDosesNeverReachTheReminderRulesStockOrEstimateAndPublishNothing() = runBlocking {
        val calls = hooked()
        seed()
        seedPrn()
        repo.saveStockEvent(StockEvent(uuid(0xc1), med, StockEventKind.BASELINE, BigDecimal("20"), clock.toEpochMilli()))
        val rulesBefore = repo.rulesFor("abcd", "lisa", zone)
        val estimateBefore = repo.observeRefill(med, zone).first()
        val slotsBefore = repo.observeSlots(today, today, zone).first()
        calls.clear()
        val logged = repo.logAsNeeded(prn, at(9), BigDecimal("2"), zone) as AsNeededResult.Logged
        assertEquals(DeleteResult.Deleted, repo.removeAsNeeded(logged.id))
        repo.logAsNeeded(prn, at(10), null, zone)
        assertTrue(calls.isEmpty())
        assertEquals(rulesBefore, repo.rulesFor("abcd", "lisa", zone))
        assertEquals(estimateBefore, repo.observeRefill(med, zone).first())
        assertEquals(slotsBefore, repo.observeSlots(today, today, zone).first())
        assertEquals(RefillEstimate.AsNeeded, repo.observeRefill(prn, zone).first())
        assertEquals(1, strings("SELECT COUNT(*) FROM stock_event").single().toInt())
        assertTrue(repo.rulesFor("abcd", "lisa", zone)!!.early.isEmpty())
    }

    @Test
    fun anAsNeededRowThatCannotBeReadBackIsLeftOut() = runBlocking {
        seedPrn()
        raw().execSQL("INSERT INTO dose_log VALUES ('${uuid(0xd5)}', '$prn', NULL, $today, 600, 5, 'UTC', 'SKIPPED', 1, 'APP', NULL)")
        raw().execSQL("INSERT INTO dose_log VALUES ('${uuid(0xd6)}', '$prn', NULL, $today, 601, 5, 'UTC', 'TAKEN', 1, 'APP', 'abc')")
        raw().execSQL("INSERT INTO dose_log VALUES ('${uuid(0xd7)}', '$prn', NULL, $today, 602, 5, 'UTC', 'TAKEN', 1, 'APP', '0')")
        assertTrue(repo.observeHistory(prn).first().isEmpty())
        assertTrue(repo.observeAsNeededDay(today).first().single().doses.isEmpty())
    }

    @Test
    fun theWriterRefusesARowWithASchedule() = runBlocking {
        seed()
        repo.logDose(slot(), DoseOutcome.TAKEN, zone)
        val row = database.doseLogDao().observeBetween(today, today).first().single()
        val error = runCatching { DoseLogWriter(database, database.doseLogDao()).insertAsNeeded(row) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    // The reminder hook

    private fun hooked(failure: Exception? = null): MutableList<MedicationRepository> {
        val calls = mutableListOf<MedicationRepository>()
        repo = MedicationRepository(database, Vault(CoroutineScope(job + Dispatchers.IO)), now = { current }, newId = { uuid(ids.incrementAndGet()) }, onChanged = {
            calls += it
            failure?.let { error -> throw error }
        })
        return calls
    }

    @Test
    fun everyWriteThatChangesRulesStockOrLogsPublishesOnceAndOtherResultsDoNot() = runBlocking {
        val calls = hooked()
        repo.saveMedication(medication())
        repo.saveSchedule(schedule())
        repo.saveStockEvent(StockEvent(uuid(0xc1), med, StockEventKind.BASELINE, BigDecimal("20"), clock.toEpochMilli()))
        repo.logDose(slot(), DoseOutcome.TAKEN, zone)
        repo.endSchedule(sched, today)
        repo.deleteStockEvent(uuid(0xc1))
        repo.deleteMedication(med)
        assertEquals(7, calls.size)
        assertTrue(calls.all { it === repo })
        calls.clear()
        repo.saveMedication(medication(label = " "))
        repo.saveSchedule(schedule(medicationId = other))
        repo.endSchedule(uuid(0xff), today)
        repo.saveStockEvent(StockEvent(uuid(0xc2), other, StockEventKind.REFILL, BigDecimal.ONE, 1))
        repo.deleteStockEvent(uuid(0xc2))
        repo.deleteMedication(other)
        repo.logDose(slot(scheduleId = uuid(0xff)), DoseOutcome.TAKEN, zone)
        repo.drainPending(emptyList())
        assertTrue(calls.isEmpty())
    }

    @Test
    fun aFailingPublishNeverFailsTheWrite() = runBlocking {
        val calls = hooked(IllegalStateException("keystore"))
        assertEquals(MedicationSaveResult.Saved, repo.saveMedication(medication()))
        assertEquals(1, calls.size)
        assertEquals(1, count("medication"))
    }

    @Test
    fun aCancelledPublishPropagatesTheCancellation() = runBlocking {
        hooked(kotlinx.coroutines.CancellationException("closed"))
        val outcome = runCatching { repo.saveMedication(medication()) }.exceptionOrNull()
        assertTrue(outcome is kotlinx.coroutines.CancellationException)
        assertEquals(1, count("medication"))
    }

    // Foreign keys are enforced: deleting a medicine leaves no child behind and never trips a key

    @Test
    fun deletingAMedicineWithEveryKindOfChildLeavesNoRowAndThrowsNothing() = runBlocking {
        seed()
        repo.saveStockEvent(StockEvent(uuid(0xc1), med, StockEventKind.BASELINE, BigDecimal("20"), 1))
        repo.logDose(slot(), DoseOutcome.TAKEN, zone)
        assertEquals(DeleteResult.Deleted, repo.deleteMedication(med))
        listOf("medication", "dose_schedule", "dose_log", "stock_event").forEach { assertEquals(it, 0, count(it)) }
    }

    // Vault

    @Test
    fun aCancelledVaultGivesLockedEverywhere() = runBlocking {
        seed()
        job.cancel()
        assertEquals(MedicationSaveResult.Locked, repo.saveMedication(medication()))
        assertEquals(MedicationSaveResult.Locked, repo.saveSchedule(schedule()))
        assertEquals(MedicationSaveResult.Locked, repo.endSchedule(sched, today))
        assertEquals(MedicationSaveResult.Locked, repo.saveStockEvent(StockEvent(uuid(0xc1), med, StockEventKind.REFILL, BigDecimal.ONE, 1)))
        assertEquals(DeleteResult.Locked, repo.deleteStockEvent(uuid(0xc1)))
        assertEquals(DeleteResult.Locked, repo.deleteMedication(med))
        assertEquals(DoseLogResult.Locked, repo.logDose(slot(), DoseOutcome.TAKEN, zone))
        assertEquals(DrainResult.Locked, repo.drainPending(listOf(pending(uuid(0x10), DoseOutcome.TAKEN, at = 1))))
        assertNull(repo.rulesFor("abcd", "lisa", zone))
        assertEquals(0, count("dose_log"))
        assertEquals(1, count("medication"))
    }

    @Test
    fun aClosedDatabaseGivesLocked() = runBlocking {
        database.close()
        assertEquals(DrainResult.Locked, repo.drainPending(emptyList()))
    }

    @Test
    fun theVaultHelpersPassThrough() = runBlocking {
        assertEquals(3, repo.inVaultCancellable { 3 })
        val closed = AtomicInteger()
        repo.onVaultClosed { closed.incrementAndGet() }
        job.cancel()
        assertTrue(closed.get() <= 1)
    }
}
