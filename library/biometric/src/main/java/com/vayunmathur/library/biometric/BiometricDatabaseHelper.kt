package com.vayunmathur.library.biometric

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.vayunmathur.library.util.DatabaseHelper
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator

/** User-facing message when authentication completes but the stored key can't be used. */
private const val CIPHER_UNLOCK_FAILED_MESSAGE = "Device authentication didn't unlock the secure folder."

/**
 * Database key helper whose AES key is bound to biometric/device-credential
 * authentication, so the SQLCipher passphrase can only be unwrapped after the
 * user unlocks the device.
 */
class BiometricDatabaseHelper(context: Context) : DatabaseHelper(context) {
    override val keyStoreAlias = "db_auth_key"
    override val passphraseKey = "encrypted_passphrase"
    override val ivKey = "passphrase_iv"

    override fun generateKey() {
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val builder = KeyGenParameterSpec.Builder(
            keyStoreAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
            )
            .setInvalidatedByBiometricEnrollment(false)

        keyGenerator.init(builder.build())
        keyGenerator.generateKey()
    }
}

/**
 * Prompts for a strong-biometric unlock of the encrypted database.
 *
 * [onFailure] receives an optional user-facing message: a non-null message when
 * biometrics can't be used (none enrolled / no hardware / key setup failed) so the
 * caller can show it; null for ordinary cancellations (back / negative button).
 */
fun unlockDatabaseWithBiometrics(
    activity: FragmentActivity,
    onSuccess: (String) -> Unit,
    onFailure: (message: String?) -> Unit
) {
    // Generating an auth-bound key throws IllegalStateException when the device has
    // no way to authenticate the user. Allow either a strong biometric or the device
    // credential (PIN / pattern / password), and check first so we can fail
    // gracefully with a message instead of crashing.
    val allowedAuthenticators =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
    val status = BiometricManager.from(activity).canAuthenticate(allowedAuthenticators)
    if (status != BiometricManager.BIOMETRIC_SUCCESS) {
        onFailure(biometricUnavailableMessage(status))
        return
    }

    val helper = BiometricDatabaseHelper(activity)
    val executor = ContextCompat.getMainExecutor(activity)

    fun prompt(title: String, subtitle: String, cipher: Cipher, onCipher: (Cipher) -> String) {
        val biometricPrompt = BiometricPrompt(activity, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                deliverAuthenticatedCipher(result.cryptoObject?.cipher, onCipher, onSuccess, onFailure)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                // Stay silent on ordinary user cancellation; surface real errors.
                val message = when (errorCode) {
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_CANCELED -> null
                    else -> errString.toString()
                }
                onFailure(message)
            }
        })

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            // Allowing DEVICE_CREDENTIAL provides the built-in PIN/pattern/password
            // fallback; a custom negative button is disallowed in that case.
            .setAllowedAuthenticators(allowedAuthenticators)
            .build()

        biometricPrompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    val keyGenerated = checkKeyGenerated(helper, onFailure) ?: return

    if (!keyGenerated) {
        if (!tryGenerateKey(helper, status, onFailure)) return
        val encryptionCipher = cipherForPrompt({ helper.getCipherForEncryption() }, onFailure) ?: return
        prompt(
            "Setup Secure Database",
            "Authenticate to create your secure encryption key",
            encryptionCipher,
        ) { helper.createAndStorePassphrase(it) }
    } else {
        val decryptionCipher = cipherForPrompt({ helper.getCipherForDecryption() }, onFailure) ?: return
        prompt(
            "Unlock Database",
            "Authenticate to access your secure data",
            decryptionCipher,
        ) { helper.decryptPassphrase(it) }
    }
}

private fun checkKeyGenerated(
    helper: BiometricDatabaseHelper,
    onFailure: (String?) -> Unit,
): Boolean? =
    try {
        helper.isKeyGenerated()
    } catch (expected: GeneralSecurityException) {
        onFailure(CIPHER_UNLOCK_FAILED_MESSAGE)
        null
    } catch (expected: ProviderException) {
        onFailure(CIPHER_UNLOCK_FAILED_MESSAGE)
        null
    }

private fun tryGenerateKey(
    helper: BiometricDatabaseHelper,
    status: Int,
    onFailure: (String?) -> Unit,
): Boolean =
    try {
        helper.generateKey()
        true
    } catch (expected: IllegalStateException) {
        onFailure(biometricUnavailableMessage(status))
        false
    } catch (expected: GeneralSecurityException) {
        onFailure(biometricUnavailableMessage(status))
        false
    } catch (expected: ProviderException) {
        onFailure(biometricUnavailableMessage(status))
        false
    }

/**
 * Runs [factory] to build the prompt's cipher, reporting failure through
 * [onFailure] instead of throwing: a permanently invalidated key surfaces as a
 * [GeneralSecurityException] from `Cipher.init` here, before any prompt is
 * shown, and the caller asked for a callback — not a crash inside its gate.
 */
private fun cipherForPrompt(factory: () -> Cipher, onFailure: (String?) -> Unit): Cipher? = try {
    factory()
} catch (expected: GeneralSecurityException) {
    onFailure(CIPHER_UNLOCK_FAILED_MESSAGE)
    null
} catch (expected: IllegalStateException) {
    onFailure(CIPHER_UNLOCK_FAILED_MESSAGE)
    null
}

/**
 * Delivers the result of using the cipher a successful authentication unlocked.
 *
 * [onCipher] does the crypto after the prompt reports success; a missing cipher
 * (device-credential success can deliver no CryptoObject on some devices), a key
 * that no longer matches the stored ciphertext, or a lost stored passphrase all
 * surface as exceptions there. Report them through [onFailure] — throwing out
 * of the authentication callback crashed the host instead, and the caller saw
 * neither callback.
 */
internal fun deliverAuthenticatedCipher(
    cipher: Cipher?,
    onCipher: (Cipher) -> String,
    onSuccess: (String) -> Unit,
    onFailure: (String?) -> Unit,
) {
    if (cipher == null) {
        onFailure(CIPHER_UNLOCK_FAILED_MESSAGE)
        return
    }
    val passphrase = try {
        onCipher(cipher)
    } catch (expected: GeneralSecurityException) {
        onFailure(CIPHER_UNLOCK_FAILED_MESSAGE)
        return
    } catch (expected: IllegalStateException) {
        onFailure(CIPHER_UNLOCK_FAILED_MESSAGE)
        return
    }
    onSuccess(passphrase)
}

/** User-facing reason why the device can't authenticate for the secure folder. */
private fun biometricUnavailableMessage(status: Int): String = when (status) {
    BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
        "Set up a screen lock (PIN, pattern, password, or biometric) to use the secure folder."
    BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
    BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
        "Device authentication isn't available, so the secure folder can't be opened."
    else ->
        "Device authentication is required to use the secure folder."
}
