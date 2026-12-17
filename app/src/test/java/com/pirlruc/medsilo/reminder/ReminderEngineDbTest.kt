package com.pirlruc.medsilo.reminder

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.MedicationRepository
import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.domain.reminder.ActionVerb
import com.pirlruc.medsilo.domain.reminder.Alias
import com.pirlruc.medsilo.domain.reminder.PendingDose
import com.pirlruc.medsilo.domain.reminder.PendingQueue
import com.pirlruc.medsilo.domain.reminder.ReminderUri
import com.pirlruc.medsilo.runIgnoringFailure
import java.math.BigDecimal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The engine against a real Room database: publishing from the repository, draining the queue, and the interleavings of
 * a notification action, a drain, a delete and a recreate of the same person id (review E7), each as a deterministic test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReminderEngineDbTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val day = 20_000L
    private val dayMs = 86_400_000L
    private val med = uuid(1)
    private val sched = uuid(0xa1)
    private val present = mutableSetOf("lisa")
    private val alarms = FakeAlarms()
    private val presenter = FakePresenter()
    private val prefs = ReminderRig.prefs(context)
    private val random = AtomicInteger(1)
    private val ids = AtomicInteger()
    private var now = day * dayMs + 8 * 3_600_000L + 60_000L
    private val vaultThread = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue())
    private val job = SupervisorJob()
    private lateinit var database: MedsiloDatabase
    private lateinit var repo: MedicationRepository
    private lateinit var services: ReminderServices

    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012x".format(n)

    @Before
    fun open() {
        database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
        val scope = CoroutineScope(job + vaultThread.asCoroutineDispatcher())
        services = ReminderServices(
            { prefs },
            { ReminderRig.plain(context) },
            { it in present },
            alarms,
            presenter,
            clock = { now },
            zone = { java.time.ZoneOffset.UTC },
            randomBytes = { ByteArray(16) { random.get().toByte() }.also { random.incrementAndGet() } },
            newId = { uuid(0xd00 + ids.incrementAndGet()) },
        )
        repo = MedicationRepository(
            database,
            Vault(scope),
            now = { java.time.Instant.ofEpochMilli(now) },
            newId = { uuid(0x100 + ids.incrementAndGet()) },
            onChanged = { services.publish("lisa", it) },
        )
    }

    @After
    fun close() {
        job.cancel()
        vaultThread.shutdownNow()
        runIgnoringFailure { database.close() }
    }

    private fun seed() = runBlocking {
        repo.saveMedication(Medication(med, "Synthetic tablet", "tablets", archived = false, asNeeded = false))
        repo.saveSchedule(DoseSchedule(sched, med, listOf(480), SchedulePattern.Daily, day - 10, null, BigDecimal.ONE))
    }

    private fun state() = (ReminderStore.read(prefs) as ReadResult.Ok).snapshot

    private fun dose(id: Int, who: String, outcome: DoseOutcome = DoseOutcome.TAKEN, medicationId: String = med, minute: Int = 480, d: Long = day - 1) = PendingDose(uuid(id), who, medicationId, sched, d, minute, outcome, now, "Z", d * dayMs + minute * 60_000L)

    @Test
    fun aRepositoryWriteIsPublishedWithAStableAliasThatIsRandomHex() {
        seed()
        val first = state().rules.persons.single()
        assertEquals("lisa", first.personId)
        assertTrue(Alias.isValid(first.alias) && first.alias.length == 32)
        assertEquals(listOf(sched), first.schedules.map { it.id })
        runBlocking { repo.saveSchedule(DoseSchedule(uuid(0xa2), med, listOf(1200), SchedulePattern.Daily, day - 1, null, BigDecimal.ONE)) }
        val second = state().rules.persons.single()
        assertEquals(first.alias, second.alias)
        assertEquals(2, second.schedules.size)
        assertTrue(alarms.sets.isNotEmpty())
    }

    @Test
    fun publishWritesNothingForAPersonWithoutAKeySlotOrAClosedVault() {
        seed()
        val before = state()
        present.clear()
        assertFalse(runBlocking { services.publish("lisa", repo) })
        assertEquals(before, state())
        present += "lisa"
        job.cancel()
        assertFalse(runBlocking { services.publish("lisa", repo) })
        assertEquals(before, state())
    }

    @Test
    fun aDeleteBetweenTheTwoPublishPhasesWritesNothing() {
        seed()
        assertTrue(services.removePerson("lisa"))
        val block = CountDownLatch(1)
        vaultThread.execute { block.await() }
        val publish = CoroutineScope(job).async { services.publish("lisa", repo) }
        awaitQueued()
        present.clear()
        block.countDown()
        assertFalse(runBlocking { publish.await() })
        assertTrue(state().rules.persons.isEmpty())
    }

    @Test
    fun aRecreatedPersonGetsANewAliasAndNoOldQueueEntryIsEverApplied() {
        seed()
        val old = state().rules.persons.single().alias
        fireAndQueue()
        assertEquals(1, state().queue.items.size)
        assertTrue(services.removePerson("lisa"))
        assertTrue(state().queue.items.isEmpty())
        assertTrue(state().rules.persons.isEmpty())
        // The same id is registered again: a new incarnation with a new alias and an empty queue.
        seed()
        val fresh = state().rules.persons.single().alias
        assertNotEquals(old, fresh)
        // A leftover of the old incarnation arriving late is never applied to the new person's database.
        assertTrue(ReminderStore.write(prefs, queue = PendingQueue(listOf(dose(0x700, old)))))
        assertEquals(0, runBlocking { services.drain("lisa", repo) })
        assertEquals(1, state().queue.items.size)
        services.pruneAsync(setOf("lisa"))
        services.awaitIdle()
        assertTrue(state().queue.items.isEmpty())
        assertEquals(0, rows())
    }

    private fun rows(): Int = database.openHelper.writableDatabase.query("SELECT COUNT(*) FROM dose_log").use {
        it.moveToFirst()
        it.getInt(0)
    }

    private fun fireAndQueue() {
        services.reconcileNow()
        services.onAction(ReminderUri.Action(state().rules.persons.single().alias, DoseSlot(sched, day, 480), ActionVerb.TAKEN))
    }

    @Test
    fun theDrainAppliesQueuedOutcomesOnceAndRemovesExactlyTheSettledOnes() {
        seed()
        val alias = state().rules.persons.single().alias
        val applied = dose(0x701, alias)
        val unknown = dose(0x702, alias, medicationId = uuid(9))
        val stranger = dose(0x703, "fedcba9876543210fedcba9876543210")
        assertTrue(ReminderStore.write(prefs, queue = PendingQueue(listOf(applied, unknown, stranger))))
        assertEquals(2, runBlocking { services.drain("lisa", repo) })
        assertEquals(listOf(stranger.id), state().queue.items.map { it.id })
        assertEquals(1, rows())
        assertEquals(0, runBlocking { services.drain("lisa", repo) })
        assertEquals(1, rows())
    }

    @Test
    fun anOutcomeQueuedWhileTheDrainRunsIsNotLost() {
        seed()
        val alias = state().rules.persons.single().alias
        services.reconcileNow()
        assertTrue(ReminderStore.write(prefs, queue = PendingQueue(listOf(dose(0x711, alias)))))
        val block = CountDownLatch(1)
        vaultThread.execute { block.await() }
        val drain = CoroutineScope(job).async { services.drain("lisa", repo) }
        awaitQueued()
        services.onAction(ReminderUri.Action(alias, DoseSlot(sched, day, 480), ActionVerb.SKIPPED))
        assertEquals(2, state().queue.items.size)
        block.countDown()
        assertEquals(1, runBlocking { drain.await() })
        val left = state().queue.items.single()
        assertEquals(DoseOutcome.SKIPPED, left.outcome)
        assertEquals(1, runBlocking { services.drain("lisa", repo) })
        assertTrue(state().queue.items.isEmpty())
        assertEquals(2, rows())
    }

    @Test
    fun aLockedVaultRemovesNothingFromTheQueue() {
        seed()
        val alias = state().rules.persons.single().alias
        assertTrue(ReminderStore.write(prefs, queue = PendingQueue(listOf(dose(0x721, alias)))))
        job.cancel()
        assertEquals(0, runBlocking { services.drain("lisa", repo) })
        assertEquals(1, state().queue.items.size)
    }

    @Test
    fun anActionAfterTheDeleteIsRefusedUnderTheMonitor() {
        seed()
        val alias = state().rules.persons.single().alias
        services.reconcileNow()
        assertTrue(services.removePerson("lisa"))
        services.onAction(ReminderUri.Action(alias, DoseSlot(sched, day, 480), ActionVerb.TAKEN))
        assertTrue(state().queue.items.isEmpty())
    }

    private fun awaitQueued() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (vaultThread.queue.isEmpty()) {
            check(System.nanoTime() < deadline) { "the call never reached the vault" }
            Thread.onSpinWait()
        }
    }
}
