package com.pirlruc.medsilo.domain.lock

/**
 * Jazzer entry for credential slot blobs, which come from disk. No input may throw, and an
 * unsupported blob must never open, since the format check runs before any key derivation.
 */
class SlotBlobFuzz {
    companion object {
        private val master = ByteArray(SecretWrap.KEY_BYTES)

        @JvmStatic
        fun fuzzerTestOneInput(data: ByteArray) {
            if (SecretWrap.supports(data)) {
                // Valid framing still costs one PBKDF2 run; the iteration cap bounds it.
                check(SecretWrap.open("0000", Purpose.PIN, data) == null) { "random blob opened" }
            } else {
                check(SecretWrap.open("0000", Purpose.PIN, data) == null) { "unsupported blob opened" }
            }
            check(VaultKeyWrap.open(master, "default", data) == null) { "random vault blob opened" }
        }
    }
}
