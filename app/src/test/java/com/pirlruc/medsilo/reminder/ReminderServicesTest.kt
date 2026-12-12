package com.pirlruc.medsilo.reminder

import android.app.Application
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.security.SecurePreferences
import com.pirlruc.medsilo.domain.lock.Aead
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.domain.medication.ScheduleRule
import com.pirlruc.medsilo.domain.reminder.ActionVerb
import com.pirlruc.medsilo.domain.reminder.PendingDose
import com.pirlruc.medsilo.domain.reminder.PendingQueue
import com.pirlruc.medsilo.domain.reminder.PersonRules
import com.pirlruc.medsilo.domain.reminder.RefillInstant
import com.pirlruc.medsilo.domain.reminder.RefillKey
import com.pirlruc.medsilo.domain.reminder.ReminderLedger
import com.pirlruc.medsilo.domain.reminder.ReminderLimits
import com.pirlruc.medsilo.domain.reminder.ReminderReconciler
import com.pirlruc.medsilo.domain.reminder.ReminderRules
import com.pirlruc.medsilo.domain.reminder.ReminderUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An [Aead] that can be made to fail every open, the way a Keystore error looks the same as tampering. */
private class FlakyAead(private val inner: Aead) : Aead {
    @Volatile
    var broken = false

    override fun seal(aad: ByteArray, plain: ByteArray): ByteArray = inner.seal(aad, plain)

    override fun open(aad: ByteArray, blob: ByteArray): ByteArray? = if (broken) null else inner.open(aad, blob)
}

/** The engine's decisions with recording alarms and notifications, over software-encrypted prefs and a settable clock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReminderServicesTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val day = 20_000L
    private val dayMs = 86_400_000L
    private val alias = "0123456789abcdef0123456789abcdef"
    private val other = "fedcba9876543210fedcba9876543210"
    private val med = uuid(1)
    private val sched = uuid(0xa1)
    private val alarms = FakeAlarms()
    private val presenter = FakePresenter()
    private val aead = FlakyAead(ReminderRig.aead())
    private val prefs: SharedPreferences = SecurePreferences.open(context, "engine-${System.nanoTime()}", aead)
    private val health = ReminderRig.plain(context)
    private val present = mutableSetOf("lisa", "joao")
    private var now = day * dayMs + 8 * 3_600_000L + 60_000L
    private lateinit var services: ReminderServices
    private val queued = mutableListOf<String>()
    private val ids = java.util.concurrent.atomic.AtomicInteger()

    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012x".format(n)

    private fun build(sdk: Int = 34): ReminderServices = ReminderServices(
        { prefs },
        { health },
        { it in present },
        alarms,
        presenter,
        clock = { now },
        zone = { java.time.ZoneOffset.UTC },
        randomBytes = { ByteArray(16) { 7 } },
        newId = { uuid(0xd00 + ids.incrementAndGet()) },
        sdk = sdk,
    ).also { engine -> engine.queueListener = { queued += it } }

    @Before
    fun setUp() {
        services = build()
    }

    private fun rule(id: String = sched, times: List<Int> = listOf(480), pattern: SchedulePattern = SchedulePattern.Daily) = ScheduleRule(id, med, times, pattern, day - 10, null)

    private fun person(aliasText: String = alias, personId: String = "lisa", rules: List<ScheduleRule> = listOf(rule()), refills: List<RefillInstant> = emptyList()) = PersonRules(aliasText, personId, rules, refills, emptySet())

    private fun seed(rules: ReminderRules = ReminderRules(listOf(person())), ledger: ReminderLedger? = null, queue: PendingQueue? = null) {
        assertTrue(ReminderStore.write(prefs, rules = rules, ledger = ledger, queue = queue))
    }

    private fun read(): ReminderSnapshot = (ReminderStore.read(prefs) as ReadResult.Ok).snapshot

    private fun slot(minute: Int = 480, d: Long = day) = DoseSlot(sched, d, minute)

    private fun action(verb: ActionVerb, s: DoseSlot = slot(), who: String = alias) = ReminderUri.Action(who, s, verb)

    private fun at(minute: Int, d: Long = day) = d * dayMs + minute * 60_000L

    // Posting and arming

    @Test
    fun aDueSlotPostsOnceIsRecordedAsFiredAndTheNextInstantIsArmed() {
        seed()
        services.reconcileNow()
        assertEquals(listOf(Triple(alias, slot(), true)), presenter.doses)
        assertEquals(listOf<Long?>(at(480, day + 1)), alarms.sets)
        assertTrue(slot() in read().ledger.fired)
        assertTrue(slot(480, day + 1) in read().ledger.armed)
        services.reconcileNow()
        assertEquals(1, presenter.doses.size)
    }

    @Test
    fun anArmedSlotPostsHoursLateButAnUnarmedOneIsDropped() {
        seed(ledger = ReminderLedger(armed = setOf(slot())))
        now = at(480) + 5 * 3_600_000L
        services.reconcileNow()
        assertEquals(1, presenter.doses.size)
        presenter.doses.clear()
        seed(ledger = ReminderLedger())
        now = at(480) + 5 * 3_600_000L
        services.reconcileNow()
        assertTrue(presenter.doses.isEmpty())
        now = at(480) + 59 * 60_000L
        services.reconcileNow()
        assertEquals(1, presenter.doses.size)
    }

    @Test
    fun nothingPendingClearsTheAlarm() {
        seed(rules = ReminderRules(emptyList()))
        services.reconcileNow()
        assertEquals(listOf<Long?>(null), alarms.sets)
    }

    @Test
    fun aPersonWhoseKeySlotIsGoneIsNotNotifiedAndTheSlotCountsAsFired() {
        seed()
        present.clear()
        services.reconcileNow()
        assertTrue(presenter.doses.isEmpty())
        assertTrue(slot() in read().ledger.fired)
    }

    @Test
    fun aRefillIsSentOnceAndNeverAgain() {
        val instant = now - 1_000
        seed(rules = ReminderRules(listOf(person(rules = emptyList(), refills = listOf(RefillInstant(med, instant))))))
        services.reconcileNow()
        services.reconcileNow()
        assertEquals(listOf(RefillKey(alias, med, instant)), presenter.refills)
        assertTrue(alarms.sets.all { it == null })
    }

    @Test
    fun aRefillOfAGoneKeySlotIsNotSent() {
        seed(rules = ReminderRules(listOf(person(rules = emptyList(), refills = listOf(RefillInstant(med, now - 1))))))
        present.clear()
        services.reconcileNow()
        assertTrue(presenter.refills.isEmpty())
    }

    // Actions

    private fun fire() {
        seed()
        services.reconcileNow()
        presenter.cancelled.clear()
    }

    @Test
    fun takenAppendsToTheQueueCancelsTheNotificationAndTellsTheListener() {
        fire()
        services.onAction(action(ActionVerb.TAKEN))
        val entry = read().queue.items.single()
        assertEquals(DoseOutcome.TAKEN, entry.outcome)
        assertEquals(alias, entry.personId)
        assertEquals(med, entry.medicationId)
        assertEquals("Z", entry.zoneId)
        assertEquals(at(480), entry.schedUtcMs)
        assertEquals(now, entry.loggedAtMs)
        assertEquals(listOf(alias to slot()), presenter.cancelled)
        assertEquals(listOf("lisa"), queued)
    }

    @Test
    fun skipRecordsASkippedOutcome() {
        fire()
        services.onAction(action(ActionVerb.SKIPPED))
        assertEquals(DoseOutcome.SKIPPED, read().queue.items.single().outcome)
    }

    @Test
    fun takenAndSkipDoNothingBelowApi31ButSnoozeStillWorks() {
        services = build(sdk = 30)
        fire()
        services.onAction(action(ActionVerb.TAKEN))
        services.onAction(action(ActionVerb.SKIPPED))
        assertTrue(read().queue.items.isEmpty())
        assertTrue(queued.isEmpty())
        services.onAction(action(ActionVerb.SNOOZE))
        assertEquals(1, read().ledger.snoozes.getValue(slot()).count)
    }

    @Test
    fun snoozeReArmsTenMinutesAheadAndPostsAgainAtTheDeadline() {
        fire()
        services.onAction(action(ActionVerb.SNOOZE))
        assertEquals(listOf(alias to slot()), presenter.cancelled)
        assertEquals(now + ReminderReconciler.SNOOZE_MS, alarms.sets.last())
        now += ReminderReconciler.SNOOZE_MS
        services.reconcileNow()
        assertEquals(2, presenter.doses.size)
    }

    @Test
    fun theFourthSnoozeIsRefusedAndTheNotificationStays() {
        fire()
        repeat(ReminderReconciler.MAX_SNOOZES) {
            services.onAction(action(ActionVerb.SNOOZE))
            now += ReminderReconciler.SNOOZE_MS
            services.reconcileNow()
        }
        presenter.cancelled.clear()
        services.onAction(action(ActionVerb.SNOOZE))
        assertTrue(presenter.cancelled.isEmpty())
        assertEquals(ReminderReconciler.MAX_SNOOZES, read().ledger.snoozes.getValue(slot()).count)
    }

    @Test
    fun aFullQueueKeepsTheNotificationWithoutActionsAndDropsNothing() {
        fire()
        val items = (1..ReminderLimits.MAX_QUEUE).map { PendingDose(uuid(0x500 + it), alias, med, sched, day - 1, it % 1000, DoseOutcome.TAKEN, 1, "UTC", 1) }
        seed(queue = PendingQueue(items))
        services.onAction(action(ActionVerb.TAKEN))
        assertEquals(ReminderLimits.MAX_QUEUE, read().queue.items.size)
        assertEquals(Triple(alias, slot(), false), presenter.doses.last())
        assertTrue(queued.isEmpty())
    }

    @Test
    fun anActionForASlotThatNeverFiredOrIsTooOldOrUnknownIsIgnored() {
        fire()
        listOf(
            action(ActionVerb.TAKEN, slot(600)),
            action(ActionVerb.TAKEN, slot(480, day + 1)),
            action(ActionVerb.TAKEN, DoseSlot(uuid(0xa9), day, 480)),
            action(ActionVerb.TAKEN, who = other),
        ).forEach { services.onAction(it) }
        assertTrue(read().queue.items.isEmpty())
        now += 13 * 3_600_000L
        services.onAction(action(ActionVerb.TAKEN))
        assertTrue(read().queue.items.isEmpty())
        assertTrue(queued.isEmpty())
    }

    @Test
    fun anActionAfterTheKeySlotIsGoneQueuesNothing() {
        fire()
        present.clear()
        services.onAction(action(ActionVerb.TAKEN))
        assertTrue(read().queue.items.isEmpty())
        assertEquals(listOf(alias to slot()), presenter.cancelled)
    }

    @Test
    fun aQueueAppendThatCannotBeCommittedLeavesTheNotification() {
        fire()
        val failing = object : android.content.SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor by prefs.edit() {
                override fun commit(): Boolean = false
            }
        }
        val engine = ReminderServices({ failing }, { health }, { true }, alarms, presenter, clock = { now }, zone = { java.time.ZoneOffset.UTC })
        engine.onAction(action(ActionVerb.TAKEN))
        assertTrue(read().queue.items.isEmpty())
        assertTrue(presenter.cancelled.isEmpty())
        engine.onAction(action(ActionVerb.SNOOZE))
        assertTrue(read().ledger.snoozes.isEmpty())
    }

    // Read failures

    @Test
    fun aReadFailureNeverDeletesArmsAnInexactRetryAndPostsTheNoticeOnlyAfterThree() {
        seed()
        aead.broken = true
        services.reconcileNow()
        services.reconcileNow()
        assertEquals(2, alarms.retries.size)
        assertEquals(0, presenter.notices)
        assertTrue(alarms.sets.isEmpty())
        services.reconcileNow()
        assertEquals(1, presenter.notices)
        assertEquals(now + ReminderServices.RETRY_MS, alarms.retries.last())
        assertTrue(prefs.contains(ReminderKeys.RULES))
        aead.broken = false
        assertEquals(listOf(person()), read().rules.persons)
        services.reconcileNow()
        assertEquals(0, health.getInt("read_failures", -1))
        assertEquals(1, presenter.doses.size)
    }

    @Test
    fun anUndecodableFileCountsAsAFailureNotAsEmptyState() {
        prefs.edit().putString(ReminderKeys.RULES, "garbage").commit()
        services.reconcileNow()
        assertEquals(1, alarms.retries.size)
        assertTrue(prefs.contains(ReminderKeys.RULES))
    }

    @Test
    fun aKeystoreThatCannotOpenTheFileIsAFailureToo() {
        val engine = ReminderServices({ error("keystore") }, { health }, { true }, alarms, presenter, clock = { now })
        engine.reconcileNow()
        assertEquals(1, alarms.retries.size)
    }

    // Person removal and pruning

    @Test
    fun removingAPersonDropsRulesLedgerAndQueueInOneCommitAndCancelsByAlias() {
        val second = person(other, "joao", listOf(rule(uuid(0xa2))))
        seed(ReminderRules(listOf(person(), second)))
        services.reconcileNow()
        services.onAction(action(ActionVerb.TAKEN))
        assertTrue(services.removePerson("lisa"))
        val state = read()
        assertEquals(listOf("joao"), state.rules.persons.map { it.personId })
        assertTrue(state.queue.items.isEmpty())
        assertTrue(state.ledger.fired.none { it.scheduleId == sched })
        assertTrue(state.ledger.fired.any { it.scheduleId == uuid(0xa2) })
        assertEquals(listOf(alias), presenter.cancelledAll)
        assertTrue(services.removePerson("unknown"))
        assertTrue(services.removePerson("lisa"))
    }

    @Test
    fun removingAPersonThatCannotBeCommittedReportsFalse() {
        seed()
        val failing = object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor by prefs.edit() {
                override fun commit(): Boolean = false
            }
        }
        val engine = ReminderServices({ failing }, { health }, { true }, alarms, presenter, clock = { now }, zone = { java.time.ZoneOffset.UTC })
        assertFalse(engine.removePerson("lisa"))
        assertTrue(presenter.cancelledAll.isEmpty())
        assertEquals(1, read().rules.persons.size)
    }

    @Test
    fun anUnreadableFileBlocksRemovalUntilItCountsAsLostThenIsCleared() {
        seed()
        aead.broken = true
        assertFalse(services.removePerson("lisa"))
        assertFalse(services.removePerson("lisa"))
        assertTrue(services.removePerson("lisa"))
        aead.broken = false
        assertFalse(prefs.contains(ReminderKeys.RULES))
        assertEquals(1, presenter.notices)
    }

    @Test
    fun pruneRemovesPeopleWhoAreNotRegisteredOrHaveNoKeySlotAndOrphanQueueEntries() {
        val ghost = person(other, "ghost", listOf(rule(uuid(0xa2))))
        val orphan = PendingDose(uuid(0x601), "aaaa", med, sched, day, 480, DoseOutcome.TAKEN, 1, "UTC", 1)
        seed(ReminderRules(listOf(person(), ghost)), queue = PendingQueue(listOf(orphan)))
        services.pruneAsync(setOf("lisa"))
        awaitWorker()
        assertEquals(listOf("lisa"), read().rules.persons.map { it.personId })
        assertTrue(read().queue.items.isEmpty())
        assertEquals(listOf(other), presenter.cancelledAll)
        present.remove("lisa")
        services.pruneAsync(setOf("lisa"))
        awaitWorker()
        assertTrue(read().rules.persons.isEmpty())
    }

    @Test
    fun pruneNeverRunsOnAnUnreadableFile() {
        seed()
        aead.broken = true
        services.pruneAsync(emptySet())
        awaitWorker()
        aead.broken = false
        assertEquals(1, read().rules.persons.size)
    }

    @Test
    fun rearmAsyncReEvaluatesOnTheWorker() {
        seed()
        services.rearmAsync()
        awaitWorker()
        assertEquals(1, presenter.doses.size)
    }

    @Test
    fun personForResolvesAnAliasOnlyWhileTheKeySlotExists() = kotlinx.coroutines.runBlocking {
        seed()
        assertEquals("lisa", services.personFor(alias))
        assertNull(services.personFor(other))
        present.clear()
        assertNull(services.personFor(alias))
    }

    @Test
    fun receiverWorkFinishesEvenWhenItThrowsOrTimesOut() {
        val done = java.util.concurrent.CountDownLatch(2)
        services.runForReceiver(finish = { done.countDown() }) { error("boom") }
        services.runForReceiver(finish = { done.countDown() }, timeoutMs = 50) { java.util.concurrent.CountDownLatch(1).await() }
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    private fun awaitWorker() = services.awaitIdle()
}
