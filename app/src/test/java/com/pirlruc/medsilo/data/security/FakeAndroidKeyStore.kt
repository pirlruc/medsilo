package com.pirlruc.medsilo.data.security

import android.security.keystore.KeyGenParameterSpec
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * A software "AndroidKeyStore" JCA provider for Robolectric, whose JVM has none. It stores AES
 * keys in memory and records the [KeyGenParameterSpec] each key was generated with, so tests can
 * check the key properties the app asks the Keystore for.
 */
internal object FakeAndroidKeyStore {
    private const val NAME = "AndroidKeyStore"
    val keys = LinkedHashMap<String, SecretKey>()
    val specs = LinkedHashMap<String, KeyGenParameterSpec>()

    fun install() {
        keys.clear()
        specs.clear()
        Security.removeProvider(NAME)
        Security.addProvider(FakeProvider())
    }

    fun uninstall() {
        Security.removeProvider(NAME)
    }

    private class FakeProvider : Provider(NAME, 1.0, "Software stand-in for the Android Keystore") {
        init {
            put("KeyStore.$NAME", FakeStore::class.java.name)
            put("KeyGenerator.AES", FakeGenerator::class.java.name)
        }
    }

    class FakeGenerator : KeyGeneratorSpi() {
        private var spec: KeyGenParameterSpec? = null

        override fun engineInit(random: java.security.SecureRandom?) = error("A KeyGenParameterSpec is required")

        override fun engineInit(params: AlgorithmParameterSpec?, random: java.security.SecureRandom?) {
            spec = params as KeyGenParameterSpec
        }

        override fun engineInit(keysize: Int, random: java.security.SecureRandom?) = error("A KeyGenParameterSpec is required")

        override fun engineGenerateKey(): SecretKey {
            val request = checkNotNull(spec)
            val key = SecretKeySpec(ByteArray(32).also(java.security.SecureRandom()::nextBytes), "AES")
            keys[request.keystoreAlias] = key
            specs[request.keystoreAlias] = request
            return key
        }
    }

    class FakeStore : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]

        override fun engineContainsAlias(alias: String): Boolean = keys.containsKey(alias)

        override fun engineDeleteEntry(alias: String) {
            keys.remove(alias)
            specs.remove(alias)
        }

        override fun engineAliases(): Enumeration<String> = Collections.enumeration(keys.keys.toList())

        override fun engineSize(): Int = keys.size

        override fun engineIsKeyEntry(alias: String): Boolean = keys.containsKey(alias)

        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit

        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit

        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null

        override fun engineGetCertificate(alias: String?): Certificate? = null

        override fun engineGetCreationDate(alias: String?): Date? = null

        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit

        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit

        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit

        override fun engineIsCertificateEntry(alias: String?): Boolean = false

        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    }
}
