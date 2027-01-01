package com.vayunmathur.communicate.data.signal

import com.vayunmathur.communicate.service.SignalCryptoClient
import com.vayunmathur.library.log.Log

/**
 * Safety numbers — the 60-digit fingerprint over both parties' identity keys that users compare out of
 * band to detect a substituted key.
 *
 * Parameters match the official client (`NumericFingerprintGenerator(5200)`, version 2, 16-byte raw
 * ACI UUIDs) and execute in-process via pure-Rust `communicate_signal_pq` through [SignalCryptoClient].
 */
object SignalSafetyNumber {
    private const val TAG = "SignalSafetyNumber"
    private const val SAFETY_GROUP = 5

    /**
     * The displayable safety number for a pair of identities, or null if either ACI or key is unusable.
     * The result is symmetric: both sides compute the same string.
     *
     * [warn] is injectable so this stays testable off-device.
     */
    fun compute(
        localAci: String,
        localIdentityKey: ByteArray,
        remoteAci: String,
        remoteIdentityKey: ByteArray,
        warn: (String) -> Unit = { Log.status(TAG, it) },
    ): String? = try {
        SignalCryptoClient.computeSafetyNumber(
            localAci = localAci,
            localIdKey = localIdentityKey,
            remoteAci = remoteAci,
            remoteIdKey = remoteIdentityKey,
        )
    } catch (expected: Throwable) {
        warn("could not compute a safety number: ${expected.message}")
        null
    }

    /** Group the 60 digits into 12 blocks of 5, the way both apps display them. */
    fun format(displayText: String): String =
        displayText.chunked(SAFETY_GROUP).joinToString(" ")
}
