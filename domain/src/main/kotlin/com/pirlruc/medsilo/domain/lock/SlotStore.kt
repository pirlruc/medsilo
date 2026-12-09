package com.pirlruc.medsilo.domain.lock

/** Names of the credential slots. Each value is an opaque versioned blob. */
object Slots {
    const val PIN: String = "lock.pin"
    const val RECOVERY: String = "lock.recovery"
    const val BIOMETRIC: String = "lock.biometric"
    const val LOCKOUT: String = "lock.lockout"

    /** Slot of the person [id]'s database key. */
    fun vault(id: String): String = "vault.$id"
}

/** Durable slot storage. The platform layer seals each value at rest. */
interface SlotStore {
    /** Stored bytes, or null when the slot is absent or unreadable. */
    fun read(slot: String): ByteArray?

    /** True when the slot exists, even if it cannot be read. */
    fun present(slot: String): Boolean

    /** Apply every change in one durable write; a null value removes the slot. False when the write failed. */
    fun commit(changes: Map<String, ByteArray?>): Boolean
}

/** Wall clock, elapsed realtime, and boot count at one instant. */
data class LockoutSample(val wallMs: Long, val elapsedMs: Long, val bootCount: Int)
