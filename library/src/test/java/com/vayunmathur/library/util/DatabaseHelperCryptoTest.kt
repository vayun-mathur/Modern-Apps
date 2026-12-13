package com.vayunmathur.library.util

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** DatabaseHelper AndroidKeyStore passphrase lifecycle. */
@RunWith(RobolectricTestRunner::class)
class DatabaseHelperCryptoTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    companion object {
        @org.junit.BeforeClass @JvmStatic fun installKeyStore() = FakeAndroidKeyStore.install()
    }

    @Test fun passphraseRoundTripsThroughKeystore() {
        val helper = DatabaseHelper(ctx)
        helper.deleteKey()
        assertFalse(helper.isKeyGenerated())
        helper.storePassphrase("correct horse battery staple")
        assertTrue(helper.isKeyGenerated())
        assertEquals("correct horse battery staple", helper.getPassphrase())
        // Overwriting stores the new passphrase under a fresh IV.
        helper.storePassphrase("second secret")
        assertEquals("second secret", helper.getPassphrase())
        helper.deleteKey()
        assertFalse(helper.isKeyGenerated())
    }

    private class CustomHelper(context: Context) : DatabaseHelper(context) {
        override val keyStoreAlias = "custom_alias"
        override val sharedPrefsName = "custom_prefs"
        override val passphraseKey = "custom_pass"
        override val ivKey = "custom_iv"
    }

    @Test fun orphanKeyWithoutIvIsCleanedUp() {
        val helper = DatabaseHelper(ctx)
        helper.deleteKey()
        helper.generateKey() // key only: no IV/passphrase persisted yet
        // isKeyGenerated treats a key with no IV as corruption and deletes it.
        assertFalse(helper.isKeyGenerated())
        assertFalse(helper.isKeyGenerated())
    }

    @Test fun customAliasAndPrefsAreIndependent() {
        val custom = CustomHelper(ctx)
        val standard = DatabaseHelper(ctx)
        custom.deleteKey(); standard.deleteKey()
        custom.storePassphrase("custom secret")
        assertEquals("custom secret", custom.getPassphrase())
        // The default helper reads different prefs, so it has no IV to decrypt with.
        try {
            standard.getPassphrase()
            throw AssertionError("expected default helper to have no passphrase")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("not found"))
        }
        custom.deleteKey(); standard.deleteKey()
    }

    @Test fun createAndStorePassphraseGeneratesDecryptableSecret() {
        val helper = DatabaseHelper(ctx)
        helper.deleteKey()
        helper.generateKey()
        val generated = helper.createAndStorePassphrase(helper.getCipherForEncryption())
        assertTrue(generated.isNotBlank())
        assertEquals(generated, helper.decryptPassphrase(helper.getCipherForDecryption()))
        helper.deleteKey()
        assertFalse(helper.isKeyGenerated())
    }

    @Test fun cachedRawKeyRoundTripsAndChecksSalt() {
        val helper = DatabaseHelper(ctx)
        helper.deleteKey()
        helper.storePassphrase("base-passphrase")

        val saltHex = "000102030405060708090a0b0c0d0e0f"
        val otherSaltHex = "ff0102030405060708090a0b0c0d0e0f"
        val rawKey = ByteArray(32) { (it * 7 + 3).toByte() }

        assertNull(helper.getCachedRawKey("notes-db", saltHex))
        helper.storeCachedRawKey("notes-db", saltHex, rawKey)

        assertContentEquals(rawKey, helper.getCachedRawKey("notes-db", saltHex))
        assertNull(helper.getCachedRawKey("notes-db", otherSaltHex))
        assertNull(helper.getCachedRawKey("other-db", saltHex))

        helper.clearCachedRawKey("notes-db")
        assertNull(helper.getCachedRawKey("notes-db", saltHex))
        helper.deleteKey()
    }

    @Test fun cachedRawKeysIsolateSpecialDbNamesAndSubclasses() {
        val standard = DatabaseHelper(ctx)
        val custom = CustomHelper(ctx)
        standard.deleteKey()
        custom.deleteKey()
        standard.storePassphrase("std-pw")
        custom.storePassphrase("custom-pw")

        val saltHex = "aabbccddeeff00112233445566778899"
        val keyA = ByteArray(32) { (it + 1).toByte() }
        val keyB = ByteArray(32) { (it + 50).toByte() }
        val keyCustom = ByteArray(32) { (it + 100).toByte() }

        standard.storeCachedRawKey("dir/sub:db name", saltHex, keyA)
        standard.storeCachedRawKey("second-db", saltHex, keyB)
        custom.storeCachedRawKey("dir/sub:db name", saltHex, keyCustom)

        assertContentEquals(keyA, standard.getCachedRawKey("dir/sub:db name", saltHex))
        assertContentEquals(keyB, standard.getCachedRawKey("second-db", saltHex))
        assertContentEquals(keyCustom, custom.getCachedRawKey("dir/sub:db name", saltHex))

        // Overwriting standard passphrase clears standard cached raw keys without
        // touching the independent subclass cache.
        standard.storePassphrase("rotated-std-pw")
        assertNull(standard.getCachedRawKey("dir/sub:db name", saltHex))
        assertNull(standard.getCachedRawKey("second-db", saltHex))
        assertContentEquals(keyCustom, custom.getCachedRawKey("dir/sub:db name", saltHex))

        // Deleting key also clears cached raw keys.
        custom.deleteKey()
        assertNull(custom.getCachedRawKey("dir/sub:db name", saltHex))
        standard.deleteKey()
    }

    @Test fun corruptCachedRawKeyEntriesAreDiscardedCleanly() {
        val helper = DatabaseHelper(ctx)
        helper.deleteKey()
        helper.storePassphrase("pw")
        val saltHex = "0123456789abcdef0123456789abcdef"
        val rawKey = ByteArray(32) { it.toByte() }
        helper.storeCachedRawKey("corrupt-db", saltHex, rawKey)

        val prefs = ctx.getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
        val prefKey = prefs.all.keys.single { it.startsWith("raw_key_encrypted_passphrase_no_auth_") }

        // Malformed part count
        prefs.edit().putString(prefKey, "not-a-valid-record").commit()
        assertNull(helper.getCachedRawKey("corrupt-db", saltHex))
        assertFalse(prefs.contains(prefKey))

        // Invalid Base64 payload
        prefs.edit().putString(prefKey, "$saltHex:!!!:???").commit()
        assertNull(helper.getCachedRawKey("corrupt-db", saltHex))
        assertFalse(prefs.contains(prefKey))

        // Tampered AES-GCM ciphertext
        helper.storeCachedRawKey("corrupt-db", saltHex, rawKey)
        val parts = prefs.getString(prefKey, null)!!.split(':')
        val ct = Base64.decode(parts[2], Base64.NO_WRAP)
        ct[0] = (ct[0].toInt() xor 0xFF).toByte()
        val tampered = "${parts[0]}:${parts[1]}:${Base64.encodeToString(ct, Base64.NO_WRAP)}"
        prefs.edit().putString(prefKey, tampered).commit()
        assertNull(helper.getCachedRawKey("corrupt-db", saltHex))
        assertFalse(prefs.contains(prefKey))

        // Valid AES-GCM ciphertext of wrong plaintext length (16 instead of 32 bytes)
        val cipher = helper.getCipherForEncryption()
        val shortCt = cipher.doFinal(ByteArray(16) { 9 })
        val shortRecord =
            "$saltHex:${Base64.encodeToString(cipher.iv, Base64.NO_WRAP)}:" +
                Base64.encodeToString(shortCt, Base64.NO_WRAP)
        prefs.edit().putString(prefKey, shortRecord).commit()
        assertNull(helper.getCachedRawKey("corrupt-db", saltHex))
        assertFalse(prefs.contains(prefKey))

        // Validation guards on storeCachedRawKey
        assertFailsWith<IllegalArgumentException> {
            helper.storeCachedRawKey("corrupt-db", "SHORT", rawKey)
        }
        assertFailsWith<IllegalArgumentException> {
            helper.storeCachedRawKey("corrupt-db", saltHex, ByteArray(16))
        }
        assertNull(helper.getCachedRawKey("corrupt-db", "INVALID_SALT"))
        helper.deleteKey()
    }
}
