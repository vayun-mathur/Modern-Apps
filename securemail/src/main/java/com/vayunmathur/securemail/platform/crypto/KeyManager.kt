package com.vayunmathur.securemail.platform.crypto

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DatabaseHelper
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * Custody for the SecureMail identity: the passphrase-wrapped PGP secret ring
 * plus the S2K passphrase itself and the relay address token, all wrapped by
 * an AndroidKeyStore key reusing the repo's [DatabaseHelper] pattern (see
 * backup's KeyManager).
 *
 * Layers: the PGP private key is S2K-wrapped by the user's passphrase (needed
 * once at setup, and for account recovery); the passphrase itself is then
 * sealed in Keystore-wrapped storage, so S2K runs transparently after first
 * unlock and is never asked for again. Decrypt/sign operations additionally
 * gate on the biometric prompt (see MailViewModel.unlock) before either
 * secret is read.
 */
class KeyManager(context: Context) : DatabaseHelper(context) {
    private companion object {
        const val TAG = "KeyManager"
        const val GCM_TAG_BITS = 128
    }

    override val keyStoreAlias = "securemail_master_key"
    override val sharedPrefsName = "securemail_secure_prefs"
    override val passphraseKey = "encrypted_pgp_secret"
    override val ivKey = "pgp_secret_iv"

    // S2K passphrase custody: same Keystore wrap, distinct prefs slot.
    // Stored raw (not base64) via storePassphrase-equivalent below — the
    // DatabaseHelper encrypts at rest either way.
    private val s2kPassphraseKey = "encrypted_s2k_passphrase"
    private val s2kIvKey = "s2k_passphrase_iv"

    private val tokenKey = "relay_address_token"
    private val addressKey = "own_address"

    fun hasIdentity(): Boolean {
        val hasAlias = hasKeyStoreAlias()
        if (!hasAlias) return false
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        if (hasSealedIv(prefs)) return true
        // Key exists in KeyStore but neither sealed IV exists in prefs — clean up orphaned key.
        deleteKeyStoreEntry()
        return false
    }

    internal fun hasSealedIv(prefs: android.content.SharedPreferences): Boolean =
        prefs.contains(ivKey) || prefs.contains(s2kIvKey)

    private fun hasKeyStoreAlias(): Boolean = try {
        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        keyStore.containsAlias(keyStoreAlias)
    } catch (e: GeneralSecurityException) {
        Log.status(TAG, "KeyStore alias lookup failed", e)
        false
    } catch (e: IOException) {
        Log.status(TAG, "KeyStore alias lookup I/O failed", e)
        false
    }

    private fun deleteKeyStoreEntry() {
        try {
            val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore")
            keyStore.load(null)
            keyStore.deleteEntry(keyStoreAlias)
        } catch (e: GeneralSecurityException) {
            Log.status(TAG, "KeyStore orphan cleanup failed", e)
        } catch (e: IOException) {
            Log.status(TAG, "KeyStore orphan cleanup I/O failed", e)
        }
    }

    /** Persists the passphrase-wrapped armored secret ring. */
    fun storeSecretArmor(armoredSecret: String) {
        if (!hasKeyStoreAlias()) generateKey()
        val cipher = getCipherForEncryption()
        val encoded = Base64.encodeToString(armoredSecret.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val encrypted = cipher.doFinal(encoded.toByteArray(Charsets.UTF_8))
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        prefs.edit {
            putString(passphraseKey, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            putString(ivKey, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
        }
    }

    /** Returns the armored secret ring. Call only after the biometric gate. */
    fun getSecretArmor(): String =
        String(Base64.decode(getPassphrase(), Base64.NO_WRAP), Charsets.UTF_8)

    /**
     * Seals the S2K passphrase in Keystore-wrapped storage (separate slot
     * from the secret ring so either can be rotated independently).
     */
    fun storeKeyPassphrase(passphrase: String) {
        if (!hasKeyStoreAlias()) generateKey()
        val cipher = getCipherForEncryption()
        val encrypted = cipher.doFinal(passphrase.toByteArray(Charsets.UTF_8))
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        prefs.edit {
            putString(s2kPassphraseKey, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            putString(s2kIvKey, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
        }
    }

    /** Returns the sealed S2K passphrase, or null when never stored or unreadable. */
    // Broad catch avoids leaking secrets while recovering cleanly if Keystore/GCM state is invalidated.
    @Suppress("TooGenericExceptionCaught")
    fun getKeyPassphrase(): String? {
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        val enc = prefs.getString(s2kPassphraseKey, null) ?: return null
        val iv = prefs.getString(s2kIvKey, null) ?: return null
        return try {
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                javax.crypto.Cipher.DECRYPT_MODE,
                getSecretKey(),
                javax.crypto.spec.GCMParameterSpec(GCM_TAG_BITS, Base64.decode(iv, Base64.NO_WRAP)),
            )
            String(cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.status(TAG, "Failed to unwrap sealed key passphrase", e)
            null
        }
    }

    fun storeRelayToken(token: String) {
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        prefs.edit { putString(tokenKey, token) }
    }

    fun getRelayToken(): String? =
        context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
            .getString(tokenKey, null)

    fun storeOwnAddress(address: String) {
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        prefs.edit { putString(addressKey, address) }
    }

    fun getOwnAddress(): String? =
        context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
            .getString(addressKey, null)

    fun clear() {
        deleteKey()
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        prefs.edit {
            remove(tokenKey)
            remove(addressKey)
            remove(s2kPassphraseKey)
            remove(s2kIvKey)
        }
    }
}
