package com.pirlruc.medsilo.reminder

import android.content.SharedPreferences
import com.pirlruc.medsilo.data.security.commitObserved
import com.pirlruc.medsilo.domain.reminder.CodecResult
import com.pirlruc.medsilo.domain.reminder.LedgerCodec
import com.pirlruc.medsilo.domain.reminder.PendingQueue
import com.pirlruc.medsilo.domain.reminder.QueueCodec
import com.pirlruc.medsilo.domain.reminder.ReminderLedger
import com.pirlruc.medsilo.domain.reminder.ReminderRules
import com.pirlruc.medsilo.domain.reminder.RulesCodec

/** The three fixed key names of the reminder file. Never a key per person, schedule or day (the names are plaintext). */
internal object ReminderKeys {
    const val FILE: String = "medsilo_reminders"
    const val RULES: String = "rem.rules.v1"
    const val LEDGER: String = "rem.ledger.v1"
    const val QUEUE: String = "rem.queue.v1"
}

/** What the three keys hold. */
internal data class ReminderSnapshot(
    val rules: ReminderRules = ReminderRules(emptyList()),
    val ledger: ReminderLedger = ReminderLedger(),
    val queue: PendingQueue = PendingQueue(),
)

/** A read that either produced the state or could not: a read failure is never treated as empty state. */
internal sealed interface ReadResult {
    data class Ok(val snapshot: ReminderSnapshot) : ReadResult

    data object Failed : ReadResult
}

/**
 * Reads and writes the three keys of `medsilo_reminders`. A key that is present but does not read back (a Keystore
 * error looks the same as tampering, see `AesGcmAead.open`) or does not decode is [ReadResult.Failed]; a missing key is
 * empty state. Callers hold the engine's monitor.
 */
internal object ReminderStore {
    fun read(prefs: SharedPreferences): ReadResult {
        val rules = text(prefs, ReminderKeys.RULES)
        val ledger = text(prefs, ReminderKeys.LEDGER)
        val queue = text(prefs, ReminderKeys.QUEUE)
        if (rules == FAILED || ledger == FAILED || queue == FAILED) return ReadResult.Failed
        val decodedRules = RulesCodec.decode(rules) as? CodecResult.Ok
        val decodedLedger = LedgerCodec.decode(ledger) as? CodecResult.Ok
        val decodedQueue = QueueCodec.decode(queue) as? CodecResult.Ok
        if (decodedRules == null || decodedLedger == null || decodedQueue == null) return ReadResult.Failed
        return ReadResult.Ok(ReminderSnapshot(decodedRules.value, decodedLedger.value, decodedQueue.value))
    }

    /** Writes the given parts in one commit; false when the commit failed. */
    fun write(
        prefs: SharedPreferences,
        rules: ReminderRules? = null,
        ledger: ReminderLedger? = null,
        queue: PendingQueue? = null,
    ): Boolean {
        val edit = prefs.edit()
        rules?.let { edit.putString(ReminderKeys.RULES, RulesCodec.encode(it)) }
        ledger?.let { edit.putString(ReminderKeys.LEDGER, LedgerCodec.encode(it)) }
        queue?.let { edit.putString(ReminderKeys.QUEUE, QueueCodec.encode(it)) }
        return edit.commitObserved()
    }

    /** Removes the three keys; used only when the state is already unreadable for good. */
    fun clear(prefs: SharedPreferences): Boolean =
        prefs.edit().remove(ReminderKeys.RULES).remove(ReminderKeys.LEDGER).remove(ReminderKeys.QUEUE).commitObserved()

    private const val FAILED = "\u0000failed"

    private fun text(prefs: SharedPreferences, key: String): String? = try {
        if (!prefs.contains(key)) null else prefs.getString(key, null) ?: FAILED
    } catch (_: ClassCastException) {
        FAILED
    }
}
