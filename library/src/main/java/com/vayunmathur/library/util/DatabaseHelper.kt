package com.vayunmathur.library.util

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import com.vayunmathur.library.log.Log
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Owns the AndroidKeyStore key that encrypts the SQLCipher database passphrase. */
open class DatabaseHelper(val context: Context) {
    protected open val keyStoreAlias = "db_no_auth_key"
    protected open val sharedPrefsName = "secure_prefs"
    protected open val passphraseKey = "encrypted_passphrase_no_auth"
    protected open val ivKey = "passphrase_iv_no_auth"

    fun isKeyGenerated(): Boolean {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        val keyExists = keyStore.containsAlias(keyStoreAlias)
        if (!keyExists) return false
        
        // Also check if IV exists in SharedPreferences
        // If key exists but IV doesn't, the data is corrupted (e.g., user cleared app data)
        // In that case, we need to regenerate the key
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        val persistedComplete = prefs.contains(ivKey) && prefs.contains(passphraseKey)
        if (!persistedComplete) {
            // Key exists but IV/passphrase doesn't - clean up the orphaned key
            try {
                keyStore.deleteEntry(keyStoreAlias)
            } catch (expected: KeyStoreException) {
                Log.status(TAG, "Failed to delete orphaned key", expected)
            }
            return false
        }
        return true
    }
    
    fun deleteKey() {
        try {
            val keyStore = KeyStore.getInstance("AndroidKeyStore")
            keyStore.load(null)
            keyStore.deleteEntry(keyStoreAlias)
        } catch (expected: KeyStoreException) {
            Log.status(TAG, "Failed to delete key", expected)
        }
        // Also clear the SharedPreferences
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        prefs.edit {
            remove(passphraseKey)
            remove(ivKey)
            clearCachedRawKeys(prefs, this)
        }
    }

    open fun generateKey() {
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val builder = KeyGenParameterSpec.Builder(
            keyStoreAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(false)

        keyGenerator.init(builder.build())
        keyGenerator.generateKey()
    }

    protected fun getSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore")
        keyStore.load(null)
        return keyStore.getKey(keyStoreAlias, null) as SecretKey
    }

    private fun persist(passphrase: String, cipher: Cipher) {
        val encryptedBytes = cipher.doFinal(passphrase.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        prefs.edit {
            putString(passphraseKey, Base64.encodeToString(encryptedBytes, Base64.NO_WRAP))
            putString(ivKey, Base64.encodeToString(iv, Base64.NO_WRAP))
            clearCachedRawKeys(prefs, this)
        }
    }

    fun createAndStorePassphrase(cipher: Cipher): String {
        val random = SecureRandom()
        val passphraseBytes = ByteArray(32)
        random.nextBytes(passphraseBytes)
        val passphrase = Base64.encodeToString(passphraseBytes, Base64.NO_WRAP)
        persist(passphrase, cipher)
        return passphrase
    }

    fun decryptPassphrase(cipher: Cipher): String {
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        val encryptedPassphrase =
            prefs.getString(passphraseKey, null) ?: throw IllegalStateException("Passphrase not found")
        val encryptedBytes = Base64.decode(encryptedPassphrase, Base64.NO_WRAP)
        val decryptedBytes = cipher.doFinal(encryptedBytes)
        return String(decryptedBytes, Charsets.UTF_8)
    }

    fun getCipherForEncryption(): Cipher {
        val cipher =
            Cipher.getInstance("$AES_ALGORITHM/$AES_BLOCK_MODE/$AES_PADDING")
        cipher.init(Cipher.ENCRYPT_MODE, getSecretKey())
        return cipher
    }

    fun getCipherForDecryption(): Cipher {
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        val ivBase64 =
            prefs.getString(ivKey, null) ?: throw IllegalStateException("IV not found")
        val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
        val cipher =
            Cipher.getInstance("$AES_ALGORITHM/$AES_BLOCK_MODE/$AES_PADDING")
        cipher.init(
            Cipher.DECRYPT_MODE,
            getSecretKey(),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        return cipher
    }

    fun storePassphrase(passphrase: String) {
        if (!isKeyGenerated()) generateKey()
        persist(passphrase, getCipherForEncryption())
    }

    fun getPassphrase(): String {
        return decryptPassphrase(getCipherForDecryption())
    }

    /**
     * Returns the stored Keystore passphrase when one exists (e.g., an upgraded
     * install with a legacy SQLCipher database or backup), or `""` on fresh
     * installs that never needed a Keystore passphrase.
     */
    fun getPassphraseOrEmpty(): String =
        try {
            if (isKeyGenerated()) getPassphrase() else ""
        } catch (_: GeneralSecurityException) {
            ""
        } catch (_: IllegalStateException) {
            ""
        } catch (_: ProviderException) {
            ""
        }

    /**
     * Wraps a 32-byte derived SQLCipher raw key with this helper's AndroidKeyStore
     * AES-GCM key and stores it alongside [saltHex] (32 lowercase hex chars) for [dbName].
     */
    fun storeCachedRawKey(
        dbName: String,
        saltHex: String,
        rawKey: ByteArray,
    ) {
        require(isValidSaltHex(saltHex)) { "Expected $RAW_KEY_SALT_HEX_LENGTH lowercase hex chars for salt" }
        require(rawKey.size == RAW_KEY_BYTES) { "Expected $RAW_KEY_BYTES-byte raw key" }
        val cipher = getCipherForEncryption()
        val encryptedBytes = cipher.doFinal(rawKey)
        val ivBase64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val ctBase64 = Base64.encodeToString(encryptedBytes, Base64.NO_WRAP)
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        prefs.edit {
            putString(rawKeyPrefKey(dbName), "$saltHex:$ivBase64:$ctBase64")
        }
    }

    /**
     * Returns the cached 32-byte SQLCipher raw key for [dbName] when its stored salt
     * matches [expectedSaltHex], or null on a cache miss, salt mismatch, or unreadable
     * entry (corrupt entries are removed automatically).
     */
    fun getCachedRawKey(
        dbName: String,
        expectedSaltHex: String,
    ): ByteArray? {
        if (!isValidSaltHex(expectedSaltHex)) return null
        val prefKey = rawKeyPrefKey(dbName)
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        val stored = prefs.getString(prefKey, null) ?: return null
        val parts = stored.split(':')
        if (parts.size != RAW_KEY_RECORD_PARTS) {
            prefs.edit { remove(prefKey) }
            return null
        }
        val storedSaltHex = parts[0]
        if (!isValidSaltHex(storedSaltHex)) {
            prefs.edit { remove(prefKey) }
            return null
        }
        if (storedSaltHex != expectedSaltHex) return null
        return try {
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val encryptedBytes = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("$AES_ALGORITHM/$AES_BLOCK_MODE/$AES_PADDING")
            cipher.init(
                Cipher.DECRYPT_MODE,
                getSecretKey(),
                GCMParameterSpec(GCM_TAG_BITS, iv),
            )
            val decrypted = cipher.doFinal(encryptedBytes)
            if (decrypted.size != RAW_KEY_BYTES) {
                prefs.edit { remove(prefKey) }
                null
            } else {
                decrypted
            }
        } catch (expected: GeneralSecurityException) {
            Log.status(TAG, "Discarding unreadable cached raw key", expected)
            prefs.edit { remove(prefKey) }
            null
        } catch (expected: IllegalArgumentException) {
            Log.status(TAG, "Discarding malformed cached raw key", expected)
            prefs.edit { remove(prefKey) }
            null
        } catch (expected: ProviderException) {
            Log.status(TAG, "Discarding cached raw key after keystore provider failure", expected)
            prefs.edit { remove(prefKey) }
            null
        } catch (expected: IllegalStateException) {
            Log.status(TAG, "Discarding cached raw key after keystore state failure", expected)
            prefs.edit { remove(prefKey) }
            null
        }
    }

    /** Removes any cached derived raw key for [dbName]. */
    fun clearCachedRawKey(dbName: String) {
        val prefs = context.getSharedPreferences(sharedPrefsName, Context.MODE_PRIVATE)
        prefs.edit { remove(rawKeyPrefKey(dbName)) }
    }

    private val rawKeyPrefPrefix: String
        get() = "raw_key_${passphraseKey}_"

    private fun rawKeyPrefKey(dbName: String): String {
        val encoded =
            Base64.encodeToString(
                dbName.toByteArray(Charsets.UTF_8),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
            )
        return "$rawKeyPrefPrefix$encoded"
    }

    private fun clearCachedRawKeys(
        prefs: SharedPreferences,
        editor: SharedPreferences.Editor,
    ) {
        val prefix = rawKeyPrefPrefix
        for (key in prefs.all.keys) {
            if (key.startsWith(prefix)) {
                editor.remove(key)
            }
        }
    }

    private fun isValidSaltHex(saltHex: String): Boolean =
        saltHex.length == RAW_KEY_SALT_HEX_LENGTH &&
            saltHex.all { it in '0'..'9' || it in 'a'..'f' }

    /** KeyStore algorithm and cipher constants for [DatabaseHelper]. */
    companion object {
        private const val TAG = "DatabaseHelper"
        private const val AES_ALGORITHM = KeyProperties.KEY_ALGORITHM_AES
        private const val AES_BLOCK_MODE = KeyProperties.BLOCK_MODE_GCM
        private const val AES_PADDING = KeyProperties.ENCRYPTION_PADDING_NONE
        private const val GCM_TAG_BITS = 128
        private const val RAW_KEY_BYTES = 32
        private const val RAW_KEY_SALT_HEX_LENGTH = 32
        private const val RAW_KEY_RECORD_PARTS = 3
    }
}
