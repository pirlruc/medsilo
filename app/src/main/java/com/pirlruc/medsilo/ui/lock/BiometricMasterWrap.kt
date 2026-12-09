package com.pirlruc.medsilo.ui.lock

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.pirlruc.medsilo.data.security.BiometricCipherSource
import java.security.GeneralSecurityException
import javax.crypto.Cipher

/** What the biometric prompt may do next. */
sealed interface Prepared {
    /** Start the prompt with [cipher]. */
    class Ready(val cipher: Cipher) : Prepared

    /** The key was invalidated by an enrollment change; it and the slot are gone, so use the PIN. */
    data object Invalidated : Prepared

    /** Biometrics cannot be used right now (not authenticated, or an unsupported blob); the key is kept and the PIN screen shows. */
    data object NeedsPin : Prepared
}

/**
 * Frames the app master key for the biometric slot: `version(1) | iv(12) | GCM(master)` under a
 * Keystore key that needs strong biometrics on every use. All Keystore access goes through
 * [source]; this class only frames, binds the AAD, and maps key errors.
 */
class BiometricMasterWrap(private val source: BiometricCipherSource) {
    /** Cipher that will wrap the master key once the user authenticates. */
    fun prepareSeal(): Prepared = guard { source.encrypt() }

    /** Cipher that will open [blob] once the user authenticates. */
    fun prepareOpen(blob: ByteArray): Prepared {
        if (blob.size < MIN_BLOB || blob[0].toInt() != VERSION) return Prepared.NeedsPin
        return guard { source.decrypt(blob.copyOfRange(1, 1 + IV_BYTES)) }
    }

    /** Wrap [master] with the authenticated [cipher]; null on any failure. */
    fun seal(cipher: Cipher, master: ByteArray): ByteArray? = runCatching {
        cipher.updateAAD(AAD)
        byteArrayOf(VERSION.toByte()) + cipher.iv + cipher.doFinal(master)
    }.getOrNull()

    /** Open [blob] with the authenticated [cipher]; null on any failure. */
    fun open(cipher: Cipher, blob: ByteArray): ByteArray? = runCatching {
        cipher.updateAAD(AAD)
        cipher.doFinal(blob, 1 + IV_BYTES, blob.size - 1 - IV_BYTES)
    }.getOrNull()

    /** Delete the Keystore key. */
    fun delete() = source.delete()

    private fun guard(block: () -> Cipher): Prepared = try {
        Prepared.Ready(block())
    } catch (error: GeneralSecurityException) {
        if (causes(error).any { it is KeyPermanentlyInvalidatedException }) {
            source.delete()
            Prepared.Invalidated
        } else {
            Prepared.NeedsPin
        }
    }

    private fun causes(error: Throwable): Sequence<Throwable> = generateSequence(error) { it.cause }

    private companion object {
        const val VERSION: Int = 1
        const val IV_BYTES: Int = 12
        const val MIN_BLOB: Int = 1 + IV_BYTES + 32 + 16
        val AAD: ByteArray = "medsilo.bio.v1".toByteArray()
    }
}
