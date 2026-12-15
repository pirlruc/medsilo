package com.pirlruc.medsilo.domain.lock

import com.pirlruc.medsilo.domain.person.PeopleCodec
import com.pirlruc.medsilo.domain.person.PersonRegistry
import java.nio.ByteBuffer
import java.security.SecureRandom

/** Result of presenting a secret to the [Keyring]. */
sealed interface Unlock {
    /** The secret opened the master key. */
    data object Ok : Unlock

    /** The secret did not open the master key. */
    data object Wrong : Unlock

    /** Too many attempts; try again in [ms] milliseconds. */
    data class LockedOut(val ms: Long) : Unlock

    /** The stored slot has a format this build cannot open, or the write needed to try failed. */
    data object Unsupported : Unlock
}

/**
 * Key hierarchy of the app.
 *
 * One random master key K_m is wrapped by the PIN, by the recovery code, and optionally by a
 * biometric Keystore key. Each person has a random database key K_p wrapped by K_m. Nothing is
 * derived from the PIN. PIN and recovery attempts share one persisted lockout that is charged
 * before any key derivation and cleared on success.
 */
class Keyring(
    private val store: SlotStore,
    private val clock: () -> LockoutSample,
    private val random: SecureRandom = SecureRandom(),
    private val setupAllowed: () -> Boolean = { true },
) {
    private var master: ByteArray? = null
    private val personKeys = HashMap<String, ByteArray>()

    /** True once setup wrote the PIN, recovery, and owner slots. */
    fun isProvisioned(): Boolean =
        store.present(Slots.PIN) && store.present(Slots.RECOVERY) && store.present(Slots.vault(PersonRegistry.DEFAULT_ID))

    /** True while the master key is held in memory. */
    fun isOpen(): Boolean = master != null

    /** Remaining cooldown, never shrinking when the wall clock moves back on the same boot. */
    fun lockoutRemainingMs(): Long {
        val state = lockout()
        val now = clock()
        return PinLockoutPolicy.remainingMs(now.wallMs, state.wallUntil, now.elapsedMs, state.elapsedUntil, now.bootCount, state.boot)
    }

    /**
     * First-run setup: generates K_m and the owner's K_p and writes the PIN, recovery, owner and empty registry slots in one
     * commit, then syncs it. Refused while [setupAllowed] says no, so a damaged credentials file is never overwritten. When
     * the sync fails the new slots are removed again. If that removal also fails to be written, setup still answers false and
     * the slots stay, in memory and on disk alike: memory is never ahead of the file, and a later start sees an app that is set up.
     */
    fun provision(pin: String, recovery: String): Boolean {
        val code = AppLockCrypto.normalizeRecovery(recovery)
        if (isProvisioned() || !AppLockCrypto.pinOk(pin) || code.isEmpty() || !setupAllowed()) return false
        val newMaster = randomKey()
        val owner = randomKey()
        val written = store.commit(
            mapOf(
                Slots.PIN to SecretWrap.seal(pin, Purpose.PIN, newMaster, random),
                Slots.RECOVERY to SecretWrap.seal(code, Purpose.RECOVERY, newMaster, random),
                Slots.vault(PersonRegistry.DEFAULT_ID) to VaultKeyWrap.seal(newMaster, PersonRegistry.DEFAULT_ID, owner, random),
                Slots.PEOPLE to EMPTY_PEOPLE,
            ),
        ) &&
            (store.sync() || undo(provisionedSlots()))
        if (!written) {
            newMaster.fill(0)
            owner.fill(0)
            return false
        }
        adopt(newMaster)
        personKeys[PersonRegistry.DEFAULT_ID] = owner
        return true
    }

    /** Open K_m with the PIN. Wrong attempts are persisted before the unwrap. */
    fun unlockWithPin(pin: String): Unlock = unlock(Slots.PIN, Purpose.PIN, pin)

    /** Open K_m with the recovery code (grouping punctuation ignored). */
    fun unlockWithRecovery(code: String): Unlock = unlock(Slots.RECOVERY, Purpose.RECOVERY, AppLockCrypto.normalizeRecovery(code))

    /** Adopt a K_m recovered by biometrics, verified by opening the owner's vault slot. */
    fun unlockWithMaster(candidate: ByteArray): Unlock {
        val blob = store.read(Slots.vault(PersonRegistry.DEFAULT_ID)) ?: return Unlock.Unsupported
        val owner = VaultKeyWrap.open(candidate, PersonRegistry.DEFAULT_ID, blob) ?: return Unlock.Wrong
        adopt(candidate.copyOf())
        personKeys[PersonRegistry.DEFAULT_ID]?.fill(0)
        personKeys[PersonRegistry.DEFAULT_ID] = owner
        return Unlock.Ok
    }

    /** A copy of person [id]'s database key, or null when locked or the slot is missing or unreadable. */
    fun personKey(id: String): ByteArray? {
        val key = master ?: return null
        val opened = personKeys[id] ?: loadPerson(key, id) ?: return null
        return opened.copyOf()
    }

    private fun loadPerson(key: ByteArray, id: String): ByteArray? {
        val blob = store.read(Slots.vault(id)) ?: return null
        return VaultKeyWrap.open(key, id, blob)?.also { personKeys[id] = it }
    }

    /** True when a key slot exists for person [id]. */
    fun hasPerson(id: String): Boolean = store.present(Slots.vault(id))

    /**
     * Create a random key for a new person and write it together with the whole new registry [people] in one commit, then
     * sync. Only while open; false when the id is empty or `default`, the person exists, or a step fails. A failed step removes
     * the slot and the new row again. If that removal cannot be written either, the answer is still false but the person stays,
     * in memory and on disk alike (memory is never ahead of the file); nothing is lost, and they show at the next start.
     */
    fun addPerson(id: String, people: ByteArray): Boolean {
        val key = master ?: return false
        if (id.isEmpty() || id == PersonRegistry.DEFAULT_ID || hasPerson(id)) return false
        val before = store.read(Slots.PEOPLE)
        val fresh = randomKey()
        val slot = Slots.vault(id)
        val written = store.commit(mapOf(slot to VaultKeyWrap.seal(key, id, fresh, random), Slots.PEOPLE to people)) &&
            (store.sync() || undo(mapOf(slot to null, Slots.PEOPLE to before)))
        if (!written) {
            fresh.fill(0)
            return false
        }
        personKeys[id] = fresh
        return true
    }

    /** Remove a person's key slot and sync. The owner can never be removed. Safe to repeat. */
    fun removePerson(id: String): Boolean {
        if (id == PersonRegistry.DEFAULT_ID) return false
        if (!store.commit(mapOf(Slots.vault(id) to null))) return false
        personKeys.remove(id)?.fill(0)
        return store.sync()
    }

    /** Reseal only the PIN slot. The caller re-verified the current PIN first. */
    fun changePin(newPin: String): Boolean {
        val key = master ?: return false
        if (!AppLockCrypto.pinOk(newPin)) return false
        return store.commit(mapOf(Slots.PIN to SecretWrap.seal(newPin, Purpose.PIN, key, random)))
    }

    /**
     * Forgotten PIN: open K_m with the recovery code, then reseal the PIN slot and clear the lockout
     * in one commit. Every other slot is untouched.
     */
    fun resetPin(code: String, newPin: String): Unlock {
        if (!AppLockCrypto.pinOk(newPin)) return Unlock.Unsupported
        val result = unlockWithRecovery(code)
        if (result != Unlock.Ok) return result
        val key = checkNotNull(master)
        val written = store.commit(mapOf(Slots.PIN to SecretWrap.seal(newPin, Purpose.PIN, key, random), Slots.LOCKOUT to null))
        return if (written) Unlock.Ok else Unlock.Unsupported
    }

    /** Reseal only the recovery slot with a new code. */
    fun rotateRecovery(code: String): Boolean {
        val key = master ?: return false
        val normalized = AppLockCrypto.normalizeRecovery(code)
        if (normalized.isEmpty()) return false
        return store.commit(mapOf(Slots.RECOVERY to SecretWrap.seal(normalized, Purpose.RECOVERY, key, random)))
    }

    /** A copy of K_m for the biometric wrap, or null when locked. The caller zeroes it. */
    fun masterForSeal(): ByteArray? = master?.copyOf()

    /** The biometric slot blob, or null when biometrics are off. Present means enabled. */
    fun biometricBlob(): ByteArray? = store.read(Slots.BIOMETRIC)

    /** Store or (with null) remove the biometric slot. */
    fun setBiometricBlob(blob: ByteArray?): Boolean = store.commit(mapOf(Slots.BIOMETRIC to blob))

    /** Zero K_m and every cached person key. */
    fun close() {
        master?.fill(0)
        master = null
        personKeys.values.forEach { it.fill(0) }
        personKeys.clear()
    }

    /** Arrays currently held in memory, so tests can prove [close] zeroes them. */
    internal fun heldSecrets(): List<ByteArray> = listOfNotNull(master) + personKeys.values

    private fun unlock(slot: String, purpose: Purpose, secret: String): Unlock {
        val remaining = lockoutRemainingMs()
        if (remaining > 0L) return Unlock.LockedOut(remaining)
        val blob = store.read(slot)
        if (blob == null || !SecretWrap.supports(blob) || !recordAttempt()) return Unlock.Unsupported
        val opened = SecretWrap.open(secret, purpose, blob) ?: return Unlock.Wrong
        adopt(opened)
        store.commit(mapOf(Slots.LOCKOUT to null))
        return Unlock.Ok
    }

    private fun recordAttempt(): Boolean {
        val attempts = lockout().attempts + 1
        val wait = PinLockoutPolicy.lockoutMs(attempts)
        val now = clock()
        val state = Lockout(attempts, now.wallMs + wait, now.elapsedMs + wait, now.bootCount)
        return store.commit(mapOf(Slots.LOCKOUT to state.encode()))
    }

    private fun lockout(): Lockout = store.read(Slots.LOCKOUT)?.let(Lockout::decode) ?: Lockout(0, 0L, 0L, -1)

    private fun adopt(key: ByteArray) {
        master?.fill(0)
        master = key
    }

    /** Put [slots] back after a sync failed. Always false, so the caller reports the failure. */
    private fun undo(slots: Map<String, ByteArray?>): Boolean {
        store.commit(slots)
        return false
    }

    private fun provisionedSlots(): Map<String, ByteArray?> =
        listOf(Slots.PIN, Slots.RECOVERY, Slots.vault(PersonRegistry.DEFAULT_ID), Slots.PEOPLE).associateWith { null }

    private fun randomKey(): ByteArray = ByteArray(SecretWrap.KEY_BYTES).also { random.nextBytes(it) }

    private companion object {
        /** An empty registry in [com.pirlruc.medsilo.domain.person.PeopleCodec] form: the header line only. */
        val EMPTY_PEOPLE: ByteArray = (PeopleCodec.HEADER + "\n").toByteArray(Charsets.UTF_8)
    }

    private class Lockout(val attempts: Int, val wallUntil: Long, val elapsedUntil: Long, val boot: Int) {
        fun encode(): ByteArray = ByteBuffer.allocate(SIZE).putInt(attempts).putLong(wallUntil).putLong(elapsedUntil).putInt(boot).array()

        companion object {
            const val SIZE = 24

            fun decode(bytes: ByteArray): Lockout? {
                if (bytes.size != SIZE) return null
                val buffer = ByteBuffer.wrap(bytes)
                return Lockout(buffer.int, buffer.long, buffer.long, buffer.int)
            }
        }
    }
}
