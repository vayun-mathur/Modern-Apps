package com.vayunmathur.library.biometric

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression tests for result delivery in [unlockDatabaseWithBiometrics] (after
 * authentication).
 *
 * The prompt's success callback runs the crypto on the unlocked cipher, and the
 * stored state can make that throw: a tampered ciphertext (GCM tag mismatch), a
 * stored IV whose passphrase is gone, or a key that no longer decrypts the stored
 * bytes. Before the fix those exceptions escaped the callback, so neither
 * onSuccess nor onFailure ran and the host crashed in its biometric gate (the
 * module contract is to report through onFailure instead). Robolectric has no
 * biometric HAL, so these drive [deliverAuthenticatedCipher] — the callback body —
 * with real ciphers, and pin the decrypted/failed states at the helper level the
 * same way the instrumented tests seed them.
 */
@RunWith(RobolectricTestRunner::class)
class UnlockCipherDeliveryTest {

    @Before
    fun setUp() {
        FakeAndroidKeyStore.install()
        FakeAndroidKeyStore.remove("db_auth_key")
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("secure_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private fun helper() = BiometricDatabaseHelper(ctx)

    private class Delivery {
        var success: String? = null
        var failure: String? = "not-called"
    }

    private fun deliver(
        cipher: javax.crypto.Cipher?,
        onCipher: (javax.crypto.Cipher) -> String,
    ): Delivery {
        val delivery = Delivery()
        deliverAuthenticatedCipher(
            cipher,
            onCipher,
            { delivery.success = it },
            { delivery.failure = it },
        )
        return delivery
    }

    @Test
    fun missingCipherReportsFailure() {
        val delivery = deliver(null) { "never-used" }
        assertEquals(null, delivery.success)
        assertEquals("Device authentication didn't unlock the secure folder.", delivery.failure)
    }

    @Test
    fun authenticatedDecryptionDeliversPassphrase() {
        val helper = helper()
        helper.storePassphrase("open sesame")
        val delivery = deliver(helper.getCipherForDecryption()) { helper.decryptPassphrase(it) }
        assertEquals("open sesame", delivery.success)
        assertEquals("not-called", delivery.failure)
    }

    @Test
    fun setupCipherCreatesStoredPassphrase() {
        val helper = helper()
        helper.generateKey()
        val delivery = deliver(helper.getCipherForEncryption()) { helper.createAndStorePassphrase(it) }
        val created = delivery.success
        assertNotNull(created)
        assertTrue(created.isNotBlank())
        assertEquals("not-called", delivery.failure)
        assertEquals(delivery.success, helper.decryptPassphrase(helper.getCipherForDecryption()))
    }

    @Test
    fun tamperedCiphertextReportsFailureInsteadOfThrowing() {
        val helper = helper()
        helper.storePassphrase("sensitive")
        val prefs = ctx.getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
        val stored = prefs.getString("encrypted_passphrase", null)!!
        // Same tampering the helper test pins as a decrypt-time failure: GCM must
        // reject it, and the failure must land in onFailure, not escape.
        val tampered = (if (stored.first() == 'A') 'B' else 'A') + stored.substring(1)
        prefs.edit().putString("encrypted_passphrase", tampered).commit()
        val delivery = deliver(helper.getCipherForDecryption()) { helper.decryptPassphrase(it) }
        assertEquals(null, delivery.success)
        assertEquals("Device authentication didn't unlock the secure folder.", delivery.failure)
    }

    @Test
    fun missingPassphraseReportsFailureInsteadOfThrowing() {
        val helper = helper()
        helper.generateKey()
        helper.storePassphrase("x")
        // Obtain the decryption cipher while the key+IV are intact, then simulate the
        // ciphertext disappearing before the auth callback runs so decryptPassphrase
        // throws IllegalStateException("Passphrase not found").
        val cipher = helper.getCipherForDecryption()
        ctx.getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
            .edit().remove("encrypted_passphrase").commit()
        val delivery = deliver(cipher) { helper.decryptPassphrase(it) }
        assertEquals(null, delivery.success)
        assertEquals("Device authentication didn't unlock the secure folder.", delivery.failure)
    }
}
