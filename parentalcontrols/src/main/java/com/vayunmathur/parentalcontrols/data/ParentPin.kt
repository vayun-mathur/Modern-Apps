package com.vayunmathur.parentalcontrols.data

import android.content.Context
import android.util.Base64
import com.vayunmathur.library.util.DatabaseHelper
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The parent PIN that gates every imposed-enforcement surface.
 *
 * Family Link verifies the parent through their Google account on another device; there is no
 * account here, so the parent proves themselves with a PIN entered on this device. The PIN
 * itself is never stored: a random salt plus SHA-256(salt + PIN) is kept keystore-wrapped via
 * [DatabaseHelper], so the verifier is bound to this device's hardware and unreadable off it.
 *
 * Only UI flows touch this class - setup, editor opens, mutations, lock-screen unlock, bonus
 * grants. Enforcement ([Enforcer.reconcile] and everything it calls) never needs the PIN, so
 * boot-time and background enforcement work with no credential available. That is also why
 * credential-protected storage is fine here: nothing on the boot path reads the verifier.
 *
 * Brute force is throttled: 5 wrong attempts lock verification for a minute, doubling each
 * subsequent failure up to 16 minutes. The counter lives beside the verifier so clearing app
 * data (which wipes both) also wipes the rules database - there is nothing left to protect.
 */
class ParentPin(
    context: Context,
) : DatabaseHelper(context.applicationContext) {
    override val keyStoreAlias = "parentalcontrols_parent_pin"
    override val sharedPrefsName = PREFS
    override val passphraseKey = "pin_verifier"
    override val ivKey = "pin_verifier_iv"

    private val store = ParentalControlsPrefs.get(context)

    /** Whether a parent PIN has been set. */
    fun isSet(): Boolean = isKeyGenerated()

    /**
     * Sets (or resets) the PIN. The caller must have verified the old PIN first when one
     * exists - this function does not check it.
     */
    fun set(pin: String) {
        require(pin.length >= MIN_LENGTH) { "PIN too short" }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        storePassphrase(verifierFor(salt, pin))
        store.savePinSaltAndResetLockout(Base64.encodeToString(salt, Base64.NO_WRAP))
    }

    /** Clears the PIN entirely. Supervision stays configured; editors just stop asking. */
    fun clear() {
        deleteKey()
        store.clearPinMetadata()
    }

    /**
     * Verifies [pin], honoring the brute-force lockout.
     *
     * Returns true only on a correct, non-locked-out attempt. A correct attempt resets the
     * failure counter; a wrong one increments it and may start a lockout.
     */
    fun verify(pin: String): Boolean {
        if (!isSet()) return false
        if (isLockedOut()) return false
        val saltB64 = store.pinSaltB64() ?: return false
        // Persisted salt may be corrupt (bad prefs restore); decode failure means no match, not a crash.
        val salt = runCatching { Base64.decode(saltB64, Base64.NO_WRAP) }.getOrNull() ?: return false
        val expected = runCatching { getPassphrase() }.getOrNull() ?: return false
        val actual = verifierFor(salt, pin)
        return if (MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())) {
            store.clearPinLockout()
            true
        } else {
            recordFailure()
            false
        }
    }

    /** Milliseconds until verification is allowed again, or 0 when not locked out. */
    fun lockoutRemainingMillis(): Long {
        val until = store.pinLockoutUntilMillis()
        // Upper-bound by the maximum possible lockout so a backward system clock jump
        // (NTP correction or manual date change) can never lock a parent out for months.
        return (until - System.currentTimeMillis()).coerceIn(0, MAX_LOCKOUT_MILLIS)
    }

    fun isLockedOut(): Boolean = lockoutRemainingMillis() > 0

    private fun recordFailure() {
        val attempts = store.pinFailedAttempts() + 1
        val lockoutUntil =
            if (attempts >= FREE_ATTEMPTS) {
                val shift = (attempts - FREE_ATTEMPTS).coerceAtMost(MAX_DOUBLINGS)
                val lockout = BASE_LOCKOUT_MILLIS shl shift
                System.currentTimeMillis() + lockout
            } else {
                null
            }
        store.recordPinFailure(attempts, lockoutUntil)
    }

    private fun verifierFor(
        salt: ByteArray,
        pin: String,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        digest.update(pin.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest.digest(), Base64.NO_WRAP)
    }

    /** Shared PIN constants and the factory for fresh [ParentPin] instances. */
    companion object {
        const val PREFS = ParentalControlsPrefs.PREFS_PIN
        const val MIN_LENGTH = 4

        private const val SALT_BYTES = 16
        private const val FREE_ATTEMPTS = 5
        private const val BASE_LOCKOUT_MILLIS = 60_000L
        private const val MAX_DOUBLINGS = 4
        private const val MAX_LOCKOUT_MILLIS = BASE_LOCKOUT_MILLIS shl MAX_DOUBLINGS

        /**
         * A fresh instance per call: [ParentPin] carries a [Context] (via [DatabaseHelper]),
         * so caching one in a static field would retain whichever component asked first for
         * the life of the process. Instances are cheap and stateless — all state lives in
         * the keystore-wrapped verifier and its SharedPreferences — so callers simply ask
         * again. Only the application context is ever retained by an instance.
         */
        fun get(context: Context): ParentPin = ParentPin(context.applicationContext)
    }
}
