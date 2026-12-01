package com.vayunmathur.testsupport

import android.security.keystore.KeyGenParameterSpec
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGenerator
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * Shared in-memory AndroidKeyStore provider for Robolectric (which has none).
 *
 * This is the repo's one shared copy, in `build-logic/shared-test/java`, which
 * both convention plugins (`common-conventions-app` and
 * `common-conventions-library`) add to every module's unit-test source set —
 * the same mechanism that shares [DeterministicAwait]. It is a superset of
 * the per-module copies it replaces:
 * - alias helpers ([put]/[get]/[remove]/[contains]/[aliases]/[clear]) used by
 *   tests that inspect or reset the store directly;
 * - [generator] for tests that obtain a generator through JCA;
 * - [failGeneration] so a test can simulate key generation failing with no
 *   way to authenticate the user (the biometric unlock path);
 * - byte-array key entries are stored (as an AES [SecretKeySpec]), matching
 *   the copies whose `engineSetKeyEntry(ByteArray)` stored the key.
 *
 * Keys never leave the test process. Install once per test class with
 * [install]; installing twice is a no-op once any AndroidKeyStore provider
 * (real or fake) is present.
 */
object FakeAndroidKeyStore {
    private val keys = Collections.synchronizedMap(HashMap<String, Key>())

    /** When true, the next key generation fails as it does with no way to authenticate the user. */
    var failGeneration: Boolean = false

    @Synchronized
    fun install() {
        if (Security.getProvider("AndroidKeyStore") == null) {
            Security.addProvider(FakeProvider())
        }
    }

    fun put(alias: String, key: Key) {
        keys[alias] = key
    }

    fun get(alias: String): SecretKey? = keys[alias] as? SecretKey

    fun remove(alias: String) {
        keys.remove(alias)
    }

    fun contains(alias: String): Boolean = keys.containsKey(alias)

    fun aliases(): List<String> = synchronized(keys) { keys.keys.toList() }

    fun clear() = synchronized(keys) { keys.clear() }

    /** Convenience for tests that obtain a generator through JCA. */
    fun generator(): KeyGenerator = KeyGenerator.getInstance("AES", "AndroidKeyStore")

    class FakeProvider : Provider("AndroidKeyStore", 1.0, "in-memory test keystore") {
        init {
            put("KeyStore.AndroidKeyStore", FakeKeyStoreSpi::class.java.name)
            put("KeyGenerator.AES", FakeKeyGeneratorSpi::class.java.name)
        }
    }

    class FakeKeyStoreSpi : KeyStoreSpi() {
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]
        override fun engineContainsAlias(alias: String): Boolean = keys.containsKey(alias)
        override fun engineDeleteEntry(alias: String) {
            keys.remove(alias)
        }
        override fun engineAliases(): Enumeration<String> = Collections.enumeration(aliases())
        override fun engineSize(): Int = keys.size
        override fun engineIsKeyEntry(alias: String): Boolean = keys.containsKey(alias)
        override fun engineIsCertificateEntry(alias: String): Boolean = false
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificateAlias(cert: Certificate): String? = null
        override fun engineGetCreationDate(alias: String): Date = Date()
        override fun engineSetKeyEntry(
            alias: String,
            key: Key,
            password: CharArray?,
            chain: Array<out Certificate>?,
        ) {
            keys[alias] = key
        }
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) {
            keys[alias] = SecretKeySpec(key, "AES")
        }
        override fun engineSetCertificateEntry(alias: String, cert: Certificate) = Unit
    }

    class FakeKeyGeneratorSpi : KeyGeneratorSpi() {
        private var alias: String = "test-key"

        override fun engineInit(random: SecureRandom) = Unit
        override fun engineInit(keysize: Int, random: SecureRandom) = Unit
        override fun engineInit(params: java.security.spec.AlgorithmParameterSpec?, random: SecureRandom) {
            if (failGeneration) throw IllegalStateException("no authentication method available")
            if (params is KeyGenParameterSpec) alias = params.keystoreAlias
        }

        override fun engineGenerateKey(): SecretKey {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return SecretKeySpec(bytes, "AES").also { put(alias, it) }
        }
    }
}
