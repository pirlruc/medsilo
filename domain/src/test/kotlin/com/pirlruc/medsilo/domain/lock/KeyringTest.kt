package com.pirlruc.medsilo.domain.lock

import com.pirlruc.medsilo.domain.person.PeopleCodec
import com.pirlruc.medsilo.domain.person.PersonRecord
import com.pirlruc.medsilo.domain.person.PersonRegistry
import java.security.SecureRandom
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private class MemoryStore : SlotStore {
    val slots = LinkedHashMap<String, ByteArray>()
    var failWrites = false
    var failOn: String? = null

    override fun read(slot: String): ByteArray? = slots[slot]?.copyOf()

    override fun present(slot: String): Boolean = slots.containsKey(slot)

    override fun commit(changes: Map<String, ByteArray?>): Boolean {
        if (failWrites || failOn in changes.keys) return false
        changes.forEach { (slot, value) -> if (value == null) slots.remove(slot) else slots[slot] = value.copyOf() }
        return true
    }

    override fun names(): Set<String> = slots.keys.toSet()
}

class KeyringTest {
    private val store = MemoryStore()
    private var sample = LockoutSample(wallMs = 1_000_000L, elapsedMs = 10_000L, bootCount = 1)
    private val recovery = "ABCD-1234-EFGH-5678"

    private fun keyring(): Keyring = Keyring(store, { sample }, SecureRandom())

    private fun provisioned(): Keyring = keyring().also { assertTrue(it.provision("2468", recovery)) }

    private val anna = "0123456789abcdef"
    private val bob = "fedcba9876543210"

    private fun registry(vararg ids: String): ByteArray = PeopleCodec.encode(ids.map { PersonRecord(it, PersonRegistry.fileName(it), "Name $it") })?.toByteArray() ?: ByteArray(0)

    private fun Keyring.add(id: String, vararg others: String): Boolean = addPerson(id, registry(*others, id))

    @Test
    fun provisionWritesFourSlotsInOneCommitAndStaysOpen() {
        val keyring = keyring()
        assertFalse(keyring.isProvisioned())
        assertTrue(keyring.provision("2468", recovery))
        assertTrue(keyring.isProvisioned())
        assertTrue(keyring.isOpen())
        assertEquals(setOf("lock.pin", "lock.recovery", "vault.default", "lock.people"), store.slots.keys)
        assertEquals("medsilo.people.v1\n", store.slots.getValue("lock.people").decodeToString())
        assertEquals(32, keyring.personKey("default")?.size)
    }

    @Test
    fun provisionRejectsBadInputRepeatsAndFailedWrites() {
        assertFalse(keyring().provision("12", recovery))
        assertFalse(keyring().provision("2468", "--"))
        store.failWrites = true
        val failing = keyring()
        assertFalse(failing.provision("2468", recovery))
        assertFalse(failing.isOpen())
        store.failWrites = false
        provisioned()
        assertFalse(keyring().provision("2468", recovery))
    }

    @Test
    fun pinAndRecoveryOpenTheSameMaster() {
        val first = provisioned()
        val key = checkNotNull(first.personKey("default"))
        first.close()
        val second = keyring()
        assertEquals(Unlock.Ok, second.unlockWithPin("2468"))
        assertArrayEquals(key, second.personKey("default"))
        second.close()
        assertEquals(Unlock.Ok, keyring().unlockWithRecovery("abcd 1234 efgh 5678"))
    }

    @Test
    fun wrongPinIsPersistedAndFiveFailuresLockOut() {
        provisioned().close()
        repeat(4) { assertEquals(Unlock.Wrong, keyring().unlockWithPin("0000")) }
        assertEquals(0L, keyring().lockoutRemainingMs())
        assertEquals(Unlock.Wrong, keyring().unlockWithPin("0000"))
        assertEquals(PinLockoutPolicy.INITIAL_LOCKOUT_MS, keyring().lockoutRemainingMs())
        val locked = keyring().unlockWithPin("2468")
        assertEquals(Unlock.LockedOut(PinLockoutPolicy.INITIAL_LOCKOUT_MS), locked)
        assertEquals(Unlock.LockedOut(PinLockoutPolicy.INITIAL_LOCKOUT_MS), keyring().unlockWithRecovery(recovery))
    }

    @Test
    fun lockoutSurvivesRebootAndClockRollbackButNotTime() {
        provisioned().close()
        repeat(5) { keyring().unlockWithPin("0000") }
        sample = LockoutSample(wallMs = 1_000_000L - 600_000L, elapsedMs = 10_000L, bootCount = 1)
        assertTrue(keyring().lockoutRemainingMs() > 0)
        sample = LockoutSample(wallMs = 1_000_000L, elapsedMs = 10_000L, bootCount = 2)
        assertTrue(keyring().lockoutRemainingMs() > 0)
        sample = LockoutSample(wallMs = 1_000_000L + 31_000L, elapsedMs = 41_000L, bootCount = 1)
        assertEquals(0L, keyring().lockoutRemainingMs())
        assertEquals(Unlock.Ok, keyring().unlockWithPin("2468"))
        assertFalse(store.slots.containsKey("lock.lockout"))
    }

    @Test
    fun unsupportedSlotsDoNotCountAsAttempts() {
        assertEquals(Unlock.Unsupported, keyring().unlockWithPin("2468"))
        provisioned().close()
        store.slots["lock.pin"] = byteArrayOf(9) + ByteArray(80)
        assertEquals(Unlock.Unsupported, keyring().unlockWithPin("2468"))
        assertFalse(store.slots.containsKey("lock.lockout"))
        store.failWrites = true
        store.slots["lock.pin"] = SecretWrap.seal("2468", Purpose.PIN, ByteArray(32))
        assertEquals(Unlock.Unsupported, keyring().unlockWithPin("2468"))
    }

    @Test
    fun recoveryResetReplacesOnlyThePinAndClearsLockout() {
        val first = provisioned()
        first.setBiometricBlob(byteArrayOf(1, 2, 3))
        assertTrue(first.add(anna))
        first.close()
        repeat(5) { keyring().unlockWithPin("0000") }
        sample = sample.copy(wallMs = sample.wallMs + 60_000L, elapsedMs = sample.elapsedMs + 60_000L)
        val before = store.slots.mapValues { it.value.copyOf() }
        val reset = keyring()
        assertEquals(Unlock.Unsupported, reset.resetPin(recovery, "12"))
        assertEquals(Unlock.Wrong, reset.resetPin("WRONG-CODE", "1357"))
        sample = sample.copy(wallMs = sample.wallMs + 600_000L, elapsedMs = sample.elapsedMs + 600_000L)
        assertEquals(Unlock.Ok, reset.resetPin(recovery, "1357"))
        assertFalse(store.slots.containsKey("lock.lockout"))
        for ((slot, bytes) in before) {
            if (slot == "lock.pin" || slot == "lock.lockout") continue
            assertArrayEquals(bytes, store.slots[slot], slot)
        }
        reset.close()
        assertEquals(Unlock.Wrong, keyring().unlockWithPin("2468"))
        assertEquals(Unlock.Ok, keyring().unlockWithPin("1357"))
        assertNotNull(store.slots["lock.biometric"])
    }

    @Test
    fun resetReportsLockoutAndWriteFailure() {
        provisioned().close()
        store.failWrites = false
        repeat(5) { keyring().unlockWithPin("0000") }
        assertTrue(keyring().resetPin(recovery, "1357") is Unlock.LockedOut)
        sample = sample.copy(wallMs = sample.wallMs + 600_000L, elapsedMs = sample.elapsedMs + 600_000L)
        val failing = object : SlotStore by store {
            private var calls = 0

            override fun commit(changes: Map<String, ByteArray?>): Boolean = (++calls <= 1) && store.commit(changes)
        }
        assertEquals(Unlock.Unsupported, Keyring(failing, { sample }).resetPin(recovery, "1357"))
    }

    @Test
    fun changePinAndRotateRecoveryTouchOneSlotEach() {
        val keyring = provisioned()
        val vault = store.slots.getValue("vault.default").copyOf()
        val recoverySlot = store.slots.getValue("lock.recovery").copyOf()
        assertFalse(keyring.changePin(""))
        assertFalse(keyring.changePin("12"))
        assertTrue(keyring.changePin("1357"))
        assertArrayEquals(recoverySlot, store.slots["lock.recovery"])
        assertArrayEquals(vault, store.slots["vault.default"])
        val pinSlot = store.slots.getValue("lock.pin").copyOf()
        assertFalse(keyring.rotateRecovery("--"))
        assertTrue(keyring.rotateRecovery("WXYZ-0000-1111-2222"))
        assertArrayEquals(pinSlot, store.slots["lock.pin"])
        keyring.close()
        assertEquals(Unlock.Wrong, keyring().unlockWithRecovery(recovery))
        assertEquals(Unlock.Ok, keyring().unlockWithRecovery("wxyz00001111 2222"))
        assertEquals(Unlock.Ok, keyring().unlockWithPin("1357"))
    }

    @Test
    fun lockedKeyringRefusesEveryMutation() {
        provisioned().close()
        val locked = keyring()
        assertFalse(locked.changePin("1357"))
        assertFalse(locked.rotateRecovery(recovery))
        assertFalse(locked.add(anna))
        assertNull(locked.personKey("default"))
        assertNull(locked.masterForSeal())
    }

    @Test
    fun peopleGetRandomKeysAndOnlyNonOwnersCanBeRemoved() {
        val keyring = provisioned()
        assertTrue(keyring.add(anna))
        assertFalse(keyring.add(anna))
        assertFalse(keyring.add(""))
        assertFalse(keyring.add("default"))
        assertTrue(keyring.hasPerson(anna))
        val key = checkNotNull(keyring.personKey(anna))
        assertFalse(key.contentEquals(checkNotNull(keyring.personKey("default"))))
        keyring.close()
        val reopened = keyring()
        reopened.unlockWithPin("2468")
        assertArrayEquals(key, reopened.personKey(anna))
        assertNull(reopened.personKey("ghost"))
        assertFalse(reopened.removePerson("default"))
        assertTrue(reopened.removePerson(anna))
        assertTrue(reopened.removePerson(anna))
        assertFalse(reopened.hasPerson(anna))
        assertNull(reopened.personKey(anna))
        store.failWrites = true
        assertFalse(reopened.add(bob))
        assertFalse(reopened.removePerson(bob))
    }

    @Test
    fun theSlotAndTheRegistryRowAreWrittenInOneCommit() {
        val keyring = provisioned()
        val commits = mutableListOf<Set<String>>()
        val spy = object : SlotStore by store {
            override fun commit(changes: Map<String, ByteArray?>): Boolean {
                commits += changes.keys
                return store.commit(changes)
            }
        }
        val spied = Keyring(spy, { sample })
        spied.unlockWithPin("2468")
        commits.clear()
        assertTrue(spied.add(anna))
        assertEquals(listOf(setOf("vault.$anna", "lock.people")), commits)
        assertEquals(registry(anna).decodeToString(), store.slots.getValue("lock.people").decodeToString())
        assertTrue(keyring.isOpen())
    }

    @Test
    fun aFailedCommitLeavesNoSlotAndNoRow() {
        val keyring = provisioned()
        val before = store.slots.mapValues { it.value.copyOf() }
        store.failWrites = true
        assertFalse(keyring.add(anna))
        store.failWrites = false
        assertFalse(keyring.hasPerson(anna))
        assertNull(keyring.personKey(anna))
        assertEquals(before.keys, store.slots.keys)
        before.forEach { (slot, bytes) -> assertArrayEquals(bytes, store.slots[slot], slot) }
    }

    @Test
    fun aFailedDurableCommitOfAnotherPersonLeavesTheStoreAsItWas() {
        val keyring = provisioned()
        assertTrue(keyring.add(anna))
        val before = store.slots.mapValues { it.value.copyOf() }
        store.failOn = "vault.$bob"
        assertFalse(keyring.add(bob, anna))
        store.failOn = null
        assertFalse(keyring.hasPerson(bob))
        assertNull(keyring.personKey(bob))
        assertEquals(before.keys, store.slots.keys)
        before.forEach { (slot, bytes) -> assertArrayEquals(bytes, store.slots[slot], slot) }
        assertTrue(keyring.add(bob, anna))
    }

    @Test
    fun removingAKeyIsOneCommitAndReportsAFailedCommit() {
        val keyring = provisioned()
        keyring.add(anna)
        assertTrue(keyring.removePerson(anna))
        assertFalse(keyring.hasPerson(anna))
        keyring.add(anna)
        store.failOn = "vault.$anna"
        assertFalse(keyring.removePerson(anna))
        // The slot may be gone on storage, so the cached key is dropped even though the commit answered false.
        assertEquals(2, keyring.heldSecrets().size)
        store.failOn = null
        assertTrue(keyring.removePerson(anna))
        assertFalse(keyring.hasPerson(anna))
    }

    @Test
    fun aFailedKeyRemovalZeroesTheCachedKey() {
        val keyring = provisioned()
        keyring.add(anna)
        val held = keyring.heldSecrets().last()
        assertTrue(held.any { it != 0.toByte() })
        store.failOn = "vault.$anna"
        assertFalse(keyring.removePerson(anna))
        assertTrue(held.all { it == 0.toByte() })
    }

    @Test
    fun setupIsRefusedWhileNotAllowedAndWritesNothing() {
        var allowed = false
        val guarded = Keyring(store, { sample }, SecureRandom()) { allowed }
        assertFalse(guarded.provision("2468", recovery))
        assertTrue(store.slots.isEmpty())
        allowed = true
        assertTrue(guarded.provision("2468", recovery))
    }

    @Test
    fun aFailedDurableCommitDuringSetupLeavesNothingBehind() {
        store.failOn = Slots.PIN
        val keyring = keyring()
        assertFalse(keyring.provision("2468", recovery))
        assertFalse(keyring.isOpen())
        assertTrue(store.slots.isEmpty())
        store.failOn = null
        assertTrue(keyring.provision("2468", recovery))
    }

    @Test
    fun anAttemptThatCannotBeMadeDurableIsNotCheckedAndTheCorrectPinDoesNotOpen() {
        provisioned().close()
        val keyring = keyring()
        store.failOn = Slots.LOCKOUT
        assertEquals(Unlock.Unsupported, keyring.unlockWithPin("2468"))
        assertEquals(Unlock.Unsupported, keyring.unlockWithRecovery(recovery))
        assertEquals(Unlock.Unsupported, keyring.resetPin(recovery, "1357"))
        assertFalse(keyring.isOpen())
        assertFalse(store.slots.containsKey(Slots.LOCKOUT))
        store.failOn = null
        assertEquals(Unlock.Ok, keyring.unlockWithPin("2468"))
    }

    @Test
    fun aWrongAttemptIsOnStorageBeforeTheSecretIsChecked() {
        provisioned().close()
        val order = mutableListOf<String>()
        val spy = object : SlotStore by store {
            override fun commit(changes: Map<String, ByteArray?>): Boolean {
                order += "commit:" + changes.keys.joinToString()
                return store.commit(changes)
            }

            override fun read(slot: String): ByteArray? {
                order += "read:$slot"
                return store.read(slot)
            }
        }
        val checking = Keyring(spy, { sample }, opener = { secret, purpose, blob ->
            order += "open"
            SecretWrap.open(secret, purpose, blob)
        })
        assertEquals(Unlock.Wrong, checking.unlockWithPin("0000"))
        assertTrue(order.indexOf("commit:${Slots.LOCKOUT}") > order.indexOf("read:${Slots.PIN}"))
        // The secret is checked only after the attempt is on storage.
        assertTrue(order.indexOf("open") > order.indexOf("commit:${Slots.LOCKOUT}"))
        assertEquals(1, order.count { it == "open" })
        assertEquals(1, order.count { it.startsWith("commit:") })
        assertNotNull(store.slots[Slots.LOCKOUT])
    }

    @Test
    fun aFailedLockoutClearAfterSuccessStillOpensAndKeepsTheCount() {
        provisioned().close()
        val keyring = keyring()
        assertEquals(Unlock.Wrong, keyring.unlockWithPin("0000"))
        val kept = store.slots.getValue(Slots.LOCKOUT).copyOf()
        sample = sample.copy(wallMs = sample.wallMs + 3_600_000L, elapsedMs = sample.elapsedMs + 3_600_000L)
        // The attempt record itself must succeed first, so only the clear fails: allow one commit, then fail.
        val flaky = object : SlotStore by store {
            var allowed = 1

            override fun commit(changes: Map<String, ByteArray?>): Boolean = if (allowed-- > 0) store.commit(changes) else false
        }
        assertEquals(Unlock.Ok, Keyring(flaky, { sample }).unlockWithPin("2468"))
        assertNotNull(store.slots[Slots.LOCKOUT])
        assertFalse(kept.contentEquals(store.slots.getValue(Slots.LOCKOUT)))
    }

    @Test
    fun pinRecoveryAndBiometricWritesReportAFailedCommit() {
        val keyring = provisioned()
        val before = store.slots.mapValues { it.value.copyOf() }
        store.failWrites = true
        assertFalse(keyring.changePin("1357"))
        assertFalse(keyring.rotateRecovery("WXYZ-0000"))
        assertFalse(keyring.setBiometricBlob(byteArrayOf(1)))
        store.failWrites = false
        assertEquals(before.keys, store.slots.keys)
        before.forEach { (slot, bytes) -> assertArrayEquals(bytes, store.slots[slot], slot) }
        assertEquals(Unlock.Ok, keyring().unlockWithPin("2468"))
    }

    @Test
    fun aFailedPinResetCommitReportsUnsupportedAndKeepsTheOldPin() {
        provisioned().close()
        val keyring = keyring()
        val flaky = object : SlotStore by store {
            override fun commit(changes: Map<String, ByteArray?>): Boolean = if (Slots.PIN in changes) false else store.commit(changes)
        }
        assertEquals(Unlock.Unsupported, Keyring(flaky, { sample }).resetPin(recovery, "1357"))
        assertEquals(Unlock.Ok, keyring.unlockWithPin("2468"))
    }

    @Test
    fun personKeysAreCopiesAndCloseZeroesHeldArrays() {
        val keyring = provisioned()
        keyring.add(anna)
        val copy = checkNotNull(keyring.personKey(anna))
        copy.fill(0)
        assertFalse(checkNotNull(keyring.personKey(anna)).all { it == 0.toByte() })
        val seal = checkNotNull(keyring.masterForSeal())
        seal.fill(0)
        assertFalse(checkNotNull(keyring.masterForSeal()).all { it == 0.toByte() })
        val held = keyring.heldSecrets()
        assertEquals(3, held.size)
        keyring.close()
        assertFalse(keyring.isOpen())
        assertTrue(held.all { array -> array.all { it == 0.toByte() } })
        assertTrue(keyring.heldSecrets().isEmpty())
    }

    @Test
    fun masterFromBiometricsIsVerifiedAgainstTheOwnerSlot() {
        val first = provisioned()
        val master = checkNotNull(first.masterForSeal())
        val owner = checkNotNull(first.personKey("default"))
        first.close()
        val second = keyring()
        assertEquals(Unlock.Wrong, second.unlockWithMaster(ByteArray(32)))
        assertFalse(second.isOpen())
        assertEquals(Unlock.Ok, second.unlockWithMaster(master))
        assertArrayEquals(owner, second.personKey("default"))
        assertEquals(Unlock.Ok, second.unlockWithMaster(master))
        store.slots.remove("vault.default")
        assertEquals(Unlock.Unsupported, keyring().unlockWithMaster(master))
    }

    @Test
    fun biometricSlotPresenceIsTheFlag() {
        val keyring = provisioned()
        assertNull(keyring.biometricBlob())
        assertTrue(keyring.setBiometricBlob(byteArrayOf(5)))
        assertArrayEquals(byteArrayOf(5), keyring.biometricBlob())
        assertTrue(keyring.setBiometricBlob(null))
        assertNull(keyring.biometricBlob())
    }

    @Test
    fun corruptLockoutSlotCountsAsFresh() {
        provisioned().close()
        store.slots["lock.lockout"] = ByteArray(3)
        assertEquals(0L, keyring().lockoutRemainingMs())
    }
}
