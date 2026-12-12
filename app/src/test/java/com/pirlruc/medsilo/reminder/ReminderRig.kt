package com.pirlruc.medsilo.reminder

import android.content.Context
import android.content.SharedPreferences
import com.pirlruc.medsilo.data.security.SecurePreferences
import com.pirlruc.medsilo.domain.lock.AesGcmAead
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.reminder.RefillKey
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.KeyGenerator

/** Records what the engine did to the alarm. */
internal class FakeAlarms : ReminderAlarms {
    val sets = mutableListOf<Long?>()
    val retries = mutableListOf<Long>()

    override fun set(atMs: Long?) {
        sets += atMs
    }

    override fun retryInexact(atMs: Long) {
        retries += atMs
    }
}

/** Records the notifications the engine would show. */
internal class FakePresenter : ReminderPresenter {
    val doses = mutableListOf<Triple<String, DoseSlot, Boolean>>()
    val refills = mutableListOf<RefillKey>()
    val cancelled = mutableListOf<Pair<String, DoseSlot>>()
    val cancelledAll = mutableListOf<String>()
    var notices = 0

    override fun dose(alias: String, slot: DoseSlot, actions: Boolean) {
        doses += Triple(alias, slot, actions)
    }

    override fun refill(key: RefillKey) {
        refills += key
    }

    override fun restoreNotice() {
        notices += 1
    }

    override fun cancel(alias: String, slot: DoseSlot) {
        cancelled += alias to slot
    }

    override fun cancelAll(alias: String) {
        cancelledAll += alias
    }
}

/** A real engine over software-encrypted prefs, with recording alarms and notifications. */
internal object ReminderRig {
    private val counter = AtomicLong()

    fun aead(): AesGcmAead = AesGcmAead(KeyGenerator.getInstance("AES").apply { init(256) }.generateKey())

    fun prefs(context: Context, name: String = "rig-${counter.incrementAndGet()}-${System.nanoTime()}"): SharedPreferences = SecurePreferences.open(context, name, aead())

    fun plain(context: Context): SharedPreferences = context.getSharedPreferences("rig-health-${counter.incrementAndGet()}-${System.nanoTime()}", Context.MODE_PRIVATE)

    fun services(
        context: Context,
        hasPerson: (String) -> Boolean = { true },
        alarms: ReminderAlarms = FakeAlarms(),
        presenter: ReminderPresenter = FakePresenter(),
        prefs: SharedPreferences = prefs(context),
        health: SharedPreferences = plain(context),
        clock: () -> Long = System::currentTimeMillis,
        sdk: Int = 34,
    ): ReminderServices = ReminderServices(
        { prefs },
        { health },
        hasPerson,
        alarms,
        presenter,
        clock = clock,
        zone = { java.time.ZoneOffset.UTC },
        randomBytes = { ByteArray(16) { (counter.incrementAndGet() and 0xff).toByte() } },
        sdk = sdk,
    )
}
