package com.vayunmathur.passwords.data

import android.content.Context
import android.os.SystemClock
import com.vayunmathur.library.biometric.BiometricDatabaseHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Thrown when secret vault data is accessed while [VaultSession] is locked or expired. */
class VaultLockedException(
    message: String = "Vault is locked; biometric unlock required",
) : IllegalStateException(message)

/**
 * In-memory holder for the biometric-unwrapped 32-byte vault DEK.
 *
 * The DEK is never written to disk, SharedPreferences, or a non-auth Keystore alias.
 * Sessions expire automatically after [DEFAULT_UNLOCK_TIMEOUT_MS] (5 minutes) and wipe the
 * key bytes on expiration or explicit [lock].
 */
object VaultSession {
    const val DEFAULT_UNLOCK_TIMEOUT_MS: Long = 5L * 60L * 1000L

    private val lock = Any()
    private var dek: ByteArray? = null
    private var unlockedAtMs: Long = 0L

    internal var clockMs: () -> Long = { SystemClock.elapsedRealtime() }
    internal var timeoutMs: Long = DEFAULT_UNLOCK_TIMEOUT_MS

    private val _unlockedFlow = MutableStateFlow(false)

    /** Reactive unlocked indicator; updates on unlock, explicit lock, and expiration checks. */
    val unlockedFlow: StateFlow<Boolean> = _unlockedFlow.asStateFlow()

    /** True when a valid, unexpired DEK is currently held in memory. */
    val isUnlocked: Boolean
        get() =
            synchronized(lock) {
                if (dek == null) {
                    false
                } else if (isExpiredLocked(clockMs())) {
                    lockLocked()
                    false
                } else {
                    true
                }
            }

    /** Derives the DEK from the biometric-unwrapped [passphrase] and unlocks the session. */
    fun unlockFromPassphrase(passphrase: String) {
        val derived = VaultCrypto.deriveDek(passphrase)
        try {
            unlockWithDek(derived)
        } finally {
            derived.fill(0)
        }
    }

    /** Stores a defensive copy of [rawDek] in memory, zeroing any previously held key. */
    fun unlockWithDek(rawDek: ByteArray) {
        require(rawDek.size == VaultCrypto.DEK_BYTES) {
            "Vault DEK must be ${VaultCrypto.DEK_BYTES} bytes, got ${rawDek.size}"
        }
        synchronized(lock) {
            dek?.fill(0)
            dek = rawDek.copyOf()
            unlockedAtMs = clockMs()
            _unlockedFlow.value = true
        }
    }

    /** Returns a defensive copy of the DEK when unlocked and unexpired, else locks and returns null. */
    fun getDekOrNull(): ByteArray? =
        synchronized(lock) {
            val current = dek ?: return@synchronized null
            if (isExpiredLocked(clockMs())) {
                lockLocked()
                return@synchronized null
            }
            current.copyOf()
        }

    /** Returns a defensive copy of the DEK or throws [VaultLockedException]. */
    fun requireDek(): ByteArray = getDekOrNull() ?: throw VaultLockedException()

    /** Wipes the in-memory DEK immediately and marks the session locked. */
    fun lock() {
        synchronized(lock) {
            lockLocked()
        }
    }

    /** True when the biometric-bound Keystore key (`db_auth_key`) has been generated for this app. */
    fun isBiometricKeyConfigured(context: Context): Boolean =
        runCatching {
            BiometricDatabaseHelper(context).isKeyGenerated()
        }.getOrDefault(false)

    internal fun resetForTest() {
        synchronized(lock) {
            lockLocked()
            clockMs = { SystemClock.elapsedRealtime() }
            timeoutMs = DEFAULT_UNLOCK_TIMEOUT_MS
        }
    }

    private fun isExpiredLocked(nowMs: Long): Boolean =
        timeoutMs <= 0L || nowMs < unlockedAtMs || (nowMs - unlockedAtMs) >= timeoutMs

    private fun lockLocked() {
        dek?.fill(0)
        dek = null
        unlockedAtMs = 0L
        _unlockedFlow.value = false
    }
}
