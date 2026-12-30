package com.vayunmathur.passwords.platform

import android.os.SystemClock
import java.security.SecureRandom
import java.util.Base64

/** Pending credential save awaiting biometric unlock in [com.vayunmathur.passwords.ui.AutofillAuthActivity]. */
internal data class PendingAutofillSave(
    val username: String,
    val password: String,
    val targetPackage: String?,
    val targetWebDomain: String?,
)

/**
 * In-memory, single-use, short-lived store for autofill saves triggered while the vault is locked.
 *
 * Keeps plaintext passwords strictly in process memory instead of placing them into cross-process
 * `Intent` extras handed to the Android autofill framework's `IntentSender`.
 */
internal object AutofillPendingSaveStore {
    private const val TTL_MS: Long = 60_000L
    private const val TOKEN_BYTES: Int = 16

    private data class Entry(
        val payload: PendingAutofillSave,
        val createdAtMs: Long,
    )

    private val lock = Any()
    private val entries = HashMap<String, Entry>()
    private val random = SecureRandom()

    internal var clockMs: () -> Long = { SystemClock.elapsedRealtime() }

    /** Stores [payload] and returns a single-use opaque token. */
    fun put(payload: PendingAutofillSave): String {
        val now = clockMs()
        val bytes = ByteArray(TOKEN_BYTES)
        random.nextBytes(bytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        synchronized(lock) {
            pruneExpiredLocked(now)
            entries[token] = Entry(payload, now)
        }
        return token
    }

    /** Atomically removes and returns the entry for [token], or null when missing or expired. */
    fun consume(token: String?): PendingAutofillSave? {
        if (token.isNullOrBlank()) return null
        val now = clockMs()
        synchronized(lock) {
            pruneExpiredLocked(now)
            return entries.remove(token)?.payload
        }
    }

    internal fun clearForTest() {
        synchronized(lock) {
            entries.clear()
            clockMs = { SystemClock.elapsedRealtime() }
        }
    }

    private fun pruneExpiredLocked(now: Long) {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next().value
            if (now < entry.createdAtMs || (now - entry.createdAtMs) >= TTL_MS) {
                it.remove()
            }
        }
    }
}
