package com.pirlruc.medsilo.reminder

import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import com.pirlruc.medsilo.data.DrainResult
import com.pirlruc.medsilo.data.MedicationRepository
import com.pirlruc.medsilo.data.security.commitObserved
import com.pirlruc.medsilo.domain.lock.Keyring
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.domain.medication.ScheduleRule
import com.pirlruc.medsilo.domain.reminder.ActionVerb
import com.pirlruc.medsilo.domain.reminder.Alias
import com.pirlruc.medsilo.domain.reminder.AppendResult
import com.pirlruc.medsilo.domain.reminder.PendingDose
import com.pirlruc.medsilo.domain.reminder.PendingQueues
import com.pirlruc.medsilo.domain.reminder.PersonRules
import com.pirlruc.medsilo.domain.reminder.ReminderLedger
import com.pirlruc.medsilo.domain.reminder.ReminderLimits
import com.pirlruc.medsilo.domain.reminder.ReminderReconciler
import com.pirlruc.medsilo.domain.reminder.ReminderRules
import com.pirlruc.medsilo.domain.reminder.ReminderUri
import java.security.SecureRandom
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * The reminder engine: rules, ledger and queue (shape B) under one monitor. Every read-modify-write of the three keys,
 * every keyring existence check, every `notify` or `cancel` and every alarm call runs inside [lock], so an older
 * computation can never overwrite a newer alarm and a delete cannot interleave with a post or an append.
 *
 * The Keystore file is opened lazily and only ever touched on [worker], the engine's own single thread: not the main
 * thread, not a vault scope. The engine owns no decrypted state between calls and outlives locks.
 *
 * A read failure never deletes anything: the old alarm stays, an inexact retry is armed [RETRY_MS] ahead, and the
 * generic "open the app to restore reminders" notice appears only after [FAILURES_BEFORE_NOTICE] consecutive failures
 * (counted in a plain, non-secret file so the count survives the process). After that many failures [removePerson] and
 * a publish treat the state as lost for good.
 *
 * Nothing here logs an alias, person id, slot or label; the only log line carries an exception class name.
 */
internal class ReminderServices(
    private val prefsSource: () -> SharedPreferences,
    private val healthSource: () -> SharedPreferences,
    private val hasPerson: (String) -> Boolean,
    private val alarms: ReminderAlarms,
    private val presenter: ReminderPresenter,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val randomBytes: () -> ByteArray = { ByteArray(ALIAS_BYTES).also(SecureRandom()::nextBytes) },
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val sdk: Int = Build.VERSION.SDK_INT,
) {
    private val lock = Any()

    @Volatile
    private var workerThread: Thread? = null

    private val worker: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "medsilo-reminders").also {
            it.isDaemon = true
            workerThread = it
        }
    }
    private val dispatcher = worker.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** Called, outside the monitor, with a person id after an outcome for that person was queued. */
    @Volatile
    var queueListener: (String) -> Unit = {}

    /** Re-evaluates and re-arms on the worker. Called on every process start, boot and clock event. */
    fun rearmAsync() {
        worker.execute { guarded { synchronized(lock) { reconcileLocked() } } }
    }

    /** Removes state of people that are not registered or have no key slot, then re-arms. Never runs on an unreadable file. */
    fun pruneAsync(registered: Set<String>) {
        worker.execute { guarded { synchronized(lock) { pruneLocked(registered) } } }
    }

    /** Runs [work] on the worker for a receiver: bounded by [timeoutMs], and [finish] always runs afterwards. */
    fun runForReceiver(finish: () -> Unit, timeoutMs: Long = RECEIVER_TIMEOUT_MS, work: () -> Unit) {
        scope.launch {
            try {
                withTimeout(timeoutMs) { runInterruptible { guarded { work() } } }
            } catch (error: Exception) {
                note(error)
            } finally {
                finish()
            }
        }
    }

    /** Waits until everything queued on the worker so far has run. For tests. */
    internal fun awaitIdle() {
        worker.submit {}.get()
        kotlinx.coroutines.runBlocking { scope.coroutineContext[kotlinx.coroutines.Job]?.children?.toList()?.forEach { it.join() } }
    }

    /** Re-evaluates now, for a receiver (alarm, boot, clock or permission event). */
    fun reconcileNow() {
        synchronized(lock) { reconcileLocked() }
    }

    /**
     * Writes [personId]'s rules from the repository, keeping the person's alias across publishes (a new random alias
     * for a new incarnation), then re-arms. False when nothing was written; the old rules and the queue stay.
     */
    suspend fun publish(personId: String, repository: MedicationRepository): Boolean {
        val alias = withContext(dispatcher) { synchronized(lock) { aliasLocked(personId) } } ?: return false
        val rules = repository.rulesFor(alias, personId, zone()) ?: return false
        return withContext(dispatcher) { synchronized(lock) { commitRulesLocked(personId, rules) } }
    }

    /**
     * Applies the queued outcomes of [personId] to the open database and removes exactly the ones that were settled.
     * Returns how many were removed. A closed vault removes nothing.
     */
    suspend fun drain(personId: String, repository: MedicationRepository): Int {
        val entries = withContext(dispatcher) {
            synchronized(lock) {
                val snapshot = snapshotLocked()
                val alias = snapshot?.rules?.persons?.firstOrNull { it.personId == personId }?.alias
                snapshot?.queue?.items.orEmpty().filter { it.personId == alias }
            }
        }
        if (entries.isEmpty()) return 0
        val settled = (repository.drainPending(entries) as? DrainResult.Drained)?.settled ?: return 0
        return withContext(dispatcher) { synchronized(lock) { settleLocked(settled) } }
    }

    /**
     * Drops everything held for [personId] in one commit (rules, ledger entries, queued outcomes), cancels that person's
     * notifications by alias, then re-arms. False when it could not be committed: the caller keeps the person's row so
     * the delete is finished later.
     */
    fun removePerson(personId: String): Boolean = onWorker { synchronized(lock) { removeLocked(personId) } }

    /** The person id behind [alias] when that person still has a key slot, else null. */
    suspend fun personFor(alias: String): String? = withContext(dispatcher) {
        synchronized(lock) {
            snapshotLocked()?.rules?.persons?.firstOrNull { it.alias == alias }?.personId?.takeIf(hasPerson)
        }
    }

    /** A notification action. Runs the queue append or snooze under the monitor, then tells [queueListener]. */
    fun onAction(action: ReminderUri.Action) {
        val queued = synchronized(lock) { actionLocked(action) }
        queued?.let { queueListener(it) }
    }

    // ---- everything below runs with the monitor held on the worker ----

    private fun reconcileLocked(): Boolean {
        val snapshot = snapshotLocked() ?: return false
        val now = clock()
        val zoneId = zone()
        val plan = ReminderReconciler.plan(snapshot.rules, snapshot.ledger, snapshot.queue, now, zoneId)
        val byAlias = snapshot.rules.persons.associateBy { it.alias }
        (plan.doses + plan.snoozed).filter { byAlias[it.alias]?.personId?.let(hasPerson) == true }.forEach {
            presenter.dose(it.alias, it.slot, actions = true)
        }
        plan.refills.filter { byAlias[it.alias]?.personId?.let(hasPerson) == true }.forEach(presenter::refill)
        val posted = ReminderReconciler.markPosted(plan.ledger, plan)
        val next = ReminderReconciler.plan(snapshot.rules, posted, snapshot.queue, now, zoneId)
        alarms.set(next.nextMs?.let { maxOf(it, now + MIN_LEAD_MS) })
        val armed = ReminderReconciler.markArmed(posted, next)
        return ReminderStore.write(prefs(), ledger = ReminderReconciler.prune(armed, ScheduleExpander.localDay(now, zoneId)))
    }

    private fun aliasLocked(personId: String): String? {
        val snapshot = snapshotOrFresh() ?: return null
        val known = snapshot.rules.persons
        return known.firstOrNull { it.personId == personId }?.alias ?: generateSequence { Alias.fromRandom(randomBytes()) }
            .first { fresh -> known.none { it.alias == fresh } }
    }

    private fun commitRulesLocked(personId: String, rules: PersonRules): Boolean {
        val snapshot = snapshotOrFresh()
        val existing = snapshot?.rules?.persons.orEmpty()
        val current = existing.firstOrNull { it.personId == personId }
        val fits = current != null || existing.size < ReminderLimits.MAX_PERSONS
        val ok = snapshot != null && hasPerson(personId) && fits && (current == null || current.alias == rules.alias)
        val saved = ok && ReminderStore.write(prefs(), rules = ReminderRules(existing.filter { it.personId != personId } + rules))
        if (saved) reconcileLocked()
        return saved
    }

    private fun settleLocked(settled: Set<String>): Int {
        val snapshot = snapshotLocked() ?: return 0
        val removed = snapshot.queue.items.count { it.id in settled }
        if (removed == 0 || !ReminderStore.write(prefs(), queue = PendingQueues.remove(snapshot.queue, settled))) return 0
        reconcileLocked()
        return removed
    }

    private fun removeLocked(personId: String): Boolean {
        val snapshot = snapshotOrFresh() ?: return false
        val person = snapshot.rules.persons.firstOrNull { it.personId == personId } ?: return true
        val committed = ReminderStore.write(
            prefs(),
            rules = ReminderRules(snapshot.rules.persons - person),
            ledger = withoutPerson(snapshot.ledger, person),
            queue = PendingQueues.remove(snapshot.queue, snapshot.queue.items.filter { it.personId == person.alias }.map { it.id }.toSet()),
        )
        if (committed) {
            presenter.cancelAll(person.alias)
            guarded { reconcileLocked() }
        }
        return committed
    }

    private fun pruneLocked(registered: Set<String>) {
        val snapshot = snapshotLocked() ?: return
        val gone = snapshot.rules.persons.filter { it.personId !in registered || !hasPerson(it.personId) }
        val aliases = snapshot.rules.persons.map { it.alias }.toSet()
        val orphans = snapshot.queue.items.filter { it.personId !in aliases }.map { it.id }.toSet()
        if (gone.isNotEmpty() || orphans.isNotEmpty()) {
            val ledger = gone.fold(snapshot.ledger, ::withoutPerson)
            val queue = PendingQueues.remove(
                snapshot.queue,
                orphans + snapshot.queue.items.filter { q -> gone.any { it.alias == q.personId } }.map { it.id },
            )
            if (ReminderStore.write(
                    prefs(),
                    rules = ReminderRules(snapshot.rules.persons - gone.toSet()),
                    ledger = ledger,
                    queue = queue,
                )
            ) {
                gone.forEach { presenter.cancelAll(it.alias) }
            }
        }
        reconcileLocked()
    }

    private fun actionLocked(action: ReminderUri.Action): String? {
        val snapshot = snapshotLocked() ?: return null
        val now = clock()
        val zoneId = zone()
        val person = snapshot.rules.persons.firstOrNull { it.alias == action.alias } ?: return null
        val rule = person.schedules.firstOrNull { it.id == action.slot.scheduleId }
        val instant = ScheduleExpander.resolve(action.slot, zoneId)
        val live = rule != null && isLive(snapshot, person, rule, action, instant, now)
        return when {
            !live -> {
                presenter.cancel(action.alias, action.slot)
                null
            }
            action.verb == ActionVerb.SNOOZE -> snooze(snapshot.ledger, action, now)
            sdk >= ACTIONS_API -> record(snapshot, person, rule.medicationId, action, now, instant, zoneId)
            else -> null
        }
    }

    /** The slot is still in the person's rules, was announced (or armed), is due and is not older than the action window. */
    private fun isLive(
        snapshot: ReminderSnapshot,
        person: PersonRules,
        rule: ScheduleRule,
        action: ReminderUri.Action,
        instant: Long,
        now: Long,
    ): Boolean = hasPerson(person.personId) &&
        ScheduleExpander.slotsOn(rule, action.slot.epochDay).any { it.minute == action.slot.minute } &&
        (action.slot in snapshot.ledger.fired || action.slot in snapshot.ledger.armed) &&
        instant <= now &&
        now - instant <= ACTION_WINDOW_MS

    private fun snooze(ledger: ReminderLedger, action: ReminderUri.Action, now: Long): String? {
        val next = ReminderReconciler.snooze(ledger, action.slot, now)
        if (next != null && ReminderStore.write(prefs(), ledger = next)) {
            presenter.cancel(action.alias, action.slot)
            reconcileLocked()
        }
        return null
    }

    private fun record(
        snapshot: ReminderSnapshot,
        person: PersonRules,
        medicationId: String,
        action: ReminderUri.Action,
        now: Long,
        instant: Long,
        zoneId: ZoneId,
    ): String? {
        val outcome = if (action.verb == ActionVerb.TAKEN) DoseOutcome.TAKEN else DoseOutcome.SKIPPED
        val dose = PendingDose(
            newId(), person.alias, medicationId, action.slot.scheduleId, action.slot.epochDay, action.slot.minute,
            outcome, now, zoneId.id, instant,
        )
        return when (val result = PendingQueues.append(snapshot.queue, dose)) {
            is AppendResult.Added -> if (ReminderStore.write(prefs(), queue = result.queue)) {
                presenter.cancel(action.alias, action.slot)
                reconcileLocked()
                person.personId
            } else {
                null
            }
            AppendResult.AlreadyQueued -> {
                presenter.cancel(action.alias, action.slot)
                null
            }
            AppendResult.Full -> {
                presenter.dose(action.alias, action.slot, actions = false)
                null
            }
            AppendResult.Invalid -> null
        }
    }

    private fun withoutPerson(ledger: ReminderLedger, person: PersonRules): ReminderLedger {
        val own = person.schedules.map { it.id }.toSet()
        return ledger.copy(
            fired = ledger.fired.filter { it.scheduleId !in own }.toSet(),
            armed = ledger.armed.filter { it.scheduleId !in own }.toSet(),
            snoozes = ledger.snoozes.filterKeys { it.scheduleId !in own },
            refillSent = ledger.refillSent.filter { it.alias != person.alias }.toSet(),
        )
    }

    // ---- reading, failure handling ----

    private fun prefs(): SharedPreferences = prefsSource()

    /** The state, or null after a read failure has been handled (retry armed, counter raised, notice after the third). */
    private fun snapshotLocked(): ReminderSnapshot? {
        val result = try {
            ReminderStore.read(prefs())
        } catch (error: Exception) {
            note(error)
            ReadResult.Failed
        }
        return when (result) {
            is ReadResult.Ok -> {
                resetFailures()
                result.snapshot
            }
            ReadResult.Failed -> {
                failed()
                null
            }
        }
    }

    /** Like [snapshotLocked], but after [FAILURES_BEFORE_NOTICE] failures the unreadable state is replaced by empty state. */
    private fun snapshotOrFresh(): ReminderSnapshot? {
        val snapshot = snapshotLocked()
        val lost = snapshot == null && failures() >= FAILURES_BEFORE_NOTICE
        return snapshot ?: if (lost && runCatching { ReminderStore.clear(prefs()) }.getOrDefault(false)) ReminderSnapshot() else null
    }

    private fun failed() {
        val count = failures() + 1
        health().edit().putInt(FAILURES, count).commitObserved()
        guarded { alarms.retryInexact(clock() + RETRY_MS) }
        if (count >= FAILURES_BEFORE_NOTICE) guarded { presenter.restoreNotice() }
    }

    private fun resetFailures() {
        if (failures() != 0) health().edit().putInt(FAILURES, 0).commitObserved()
    }

    private fun failures(): Int = health().getInt(FAILURES, 0)

    private fun health(): SharedPreferences = healthSource()

    // ---- threading helpers ----

    private fun <T> onWorker(block: () -> T): T =
        if (Thread.currentThread() === workerThread) block() else worker.submit(Callable(block)).get()

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (error: Exception) {
            note(error)
        }
    }

    private fun note(error: Exception) {
        Log.w(TAG, "reminder step failed: ${error.javaClass.simpleName}")
    }

    /** Limits and names of the engine. */
    companion object {
        private const val TAG = "MedsiloReminders"
        private const val FAILURES = "read_failures"
        private const val ALIAS_BYTES = 16

        /** First Android version whose notification actions may record an outcome (`setAuthenticationRequired`). */
        const val ACTIONS_API: Int = Build.VERSION_CODES.S

        /** How long a receiver may work: well under the 10 s the system allows. */
        const val RECEIVER_TIMEOUT_MS: Long = 8_000L

        /** How far ahead the retry alarm is set after a read failure: 15 minutes. */
        const val RETRY_MS: Long = 15L * 60_000L

        /** Consecutive read failures before the notice appears and the state counts as lost. */
        const val FAILURES_BEFORE_NOTICE: Int = 3

        /** An outcome may be recorded from a notification up to 12 hours after the dose time. */
        const val ACTION_WINDOW_MS: Long = 12L * 60L * 60_000L

        private const val MIN_LEAD_MS = 1_000L

        /** The production engine over [context]'s Keystore file, with [keyring] answering existence checks. */
        fun production(context: android.content.Context, keyring: Keyring): ReminderServices {
            val prefs = lazy { com.pirlruc.medsilo.data.security.SecurePreferences.open(context, ReminderKeys.FILE) }
            val health = lazy { context.getSharedPreferences("medsilo_reminder_health", android.content.Context.MODE_PRIVATE) }
            return ReminderServices(
                { prefs.value },
                { health.value },
                keyring::hasPerson,
                AlarmScheduler(context),
                ReminderNotifier(context),
            )
        }
    }
}
