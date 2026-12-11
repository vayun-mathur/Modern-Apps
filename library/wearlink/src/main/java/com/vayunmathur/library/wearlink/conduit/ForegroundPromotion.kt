package com.vayunmathur.library.wearlink.conduit

import com.vayunmathur.library.log.Log

private const val FOREGROUND_PROMOTION_TAG = "ForegroundPromotion"

/**
 * Guarded foreground promotion for the two conduit services.
 *
 * On API 31+, [promote] (a `Service.startForeground` call) throws
 * `ForegroundServiceStartNotAllowedException` when the process is not in
 * a foreground state — at boot, after package replacement, or for a
 * service created only by a client bind. That denial must never tear
 * down the conduit: the RFCOMM accept/dial loop and the sync scheduler
 * keep running in a plain started/bound service, and promotion is
 * retried on the next start command or bind, when the process may be
 * allowed. Only a successful promotion latches; a denied attempt is
 * remembered nowhere except [isForeground] staying false.
 */
class ForegroundPromotion(
    private val promote: () -> Unit,
) {
    var isForeground: Boolean = false
        private set

    /**
     * Attempt promotion once, unless already foreground. Returns true
     * when the service is foreground after this call. A denied attempt
     * returns false and never throws, so callers keep their host,
     * binder and scheduler running either way.
     */
    fun tryPromote(): Boolean {
        if (isForeground) return true
        return try {
            promote()
            isForeground = true
            true
        } catch (expected: Exception) {
            runCatching { Log.debug(FOREGROUND_PROMOTION_TAG, "Foreground promotion deferred", expected) }
            false
        }
    }
}

/** How a guarded conduit service start was delivered. */
enum class ConduitStartMode {
    /** `startForegroundService` was accepted. */
    FOREGROUND,

    /** The foreground start was denied; a plain `startService` ran instead. */
    PLAIN,

    /** Both starts were denied; no service was started by this call. */
    FAILED,
}

/**
 * Start the conduit service without ever throwing from a background
 * context: try the foreground start first, and when the platform
 * denies it (boot / package-replaced receivers, background binds),
 * fall back to a plain start. The plain-started service creates its
 * host in `onCreate` and retries foreground promotion itself, so the
 * link survives the denial; an already-running service simply gets
 * another start command that retries promotion.
 */
fun startWithForegroundFallback(
    foregroundStart: () -> Unit,
    plainStart: () -> Unit,
): ConduitStartMode =
    try {
        foregroundStart()
        ConduitStartMode.FOREGROUND
    } catch (expected: Exception) {
        runCatching { Log.debug(FOREGROUND_PROMOTION_TAG, "Foreground start denied; trying plain start", expected) }
        try {
            plainStart()
            ConduitStartMode.PLAIN
        } catch (expectedFallback: Exception) {
            runCatching { Log.status(FOREGROUND_PROMOTION_TAG, "Plain conduit start failed", expectedFallback) }
            ConduitStartMode.FAILED
        }
    }
