package com.vayunmathur.home.domain

/**
 * Phone reconnect backoff after a hub session drops.
 *
 * Pure so the phone's reconnect loop and its tests share one schedule:
 * 1 s, 2 s, 4 s, 8 s, 16 s, then capped at 30 s forever. The cap keeps a
 * hub that reboots or leaves the network from being hammered while still
 * recovering on its own when it comes back; there is no attempt limit,
 * because a TV hub that returns hours later should just work again.
 */
object ReconnectPolicy {
    const val BASE_DELAY_MS: Long = 1_000L
    const val MAX_DELAY_MS: Long = 30_000L

    /** Delay before reconnect [attempt] (0-based: the first retry is 0). */
    fun delayMs(attempt: Int): Long {
        var delay = BASE_DELAY_MS
        repeat(attempt.coerceAtLeast(0)) {
            delay = (delay * 2).coerceAtMost(MAX_DELAY_MS)
        }
        return delay
    }
}
