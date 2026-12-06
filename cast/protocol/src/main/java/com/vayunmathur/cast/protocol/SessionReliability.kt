package com.vayunmathur.cast.protocol

/**
 * Bounded retry delay for a failed connection attempt.
 *
 * Pure and deterministic so the schedule is provable on the JVM: attempt 1 waits
 * [baseMs], each later attempt doubles, and nothing waits longer than [capMs].
 * A LAN peer is either reachable in a few hundred milliseconds or it is not
 * there at all, so an unbounded or uncapped schedule only turns a missing TV
 * into a spinner.
 */
fun backoffDelayMs(attempt: Int, baseMs: Long = 500L, capMs: Long = 4_000L): Long {
    require(baseMs > 0) { "baseMs must be positive" }
    require(capMs >= baseMs) { "capMs must be >= baseMs" }
    if (attempt <= 1) return baseMs
    var delay = baseMs
    repeat(attempt - 1) {
        delay = if (delay > capMs / 2) capMs else minOf(capMs, delay * 2)
    }
    return delay
}

/** Total wall-clock budget spent waiting between [attempts] connection tries. */
fun backoffTotalMs(attempts: Int, baseMs: Long = 500L, capMs: Long = 4_000L): Long =
    (1 until attempts).sumOf { backoffDelayMs(it, baseMs, capMs) }

/**
 * Heartbeat liveness for one peer: alive only while heartbeats keep arriving.
 *
 * Fed with a monotonic clock by the caller and kept free of I/O, so a session
 * that stops hearing from its peer fails fast at [timeoutMs] instead of
 * looking alive until a socket read happens to time out. [note] records a
 * heartbeat (or any inbound traffic); [isAlive] is the watchdog question.
 */
class HeartbeatWatchdog(private val timeoutMs: Long) {
    init {
        require(timeoutMs > 0) { "timeoutMs must be positive" }
    }

    private var lastSeenMs: Long = -1L

    /** Record inbound traffic at [nowMs]; starts the clock on first sight. */
    fun note(nowMs: Long) {
        if (lastSeenMs < 0 || nowMs > lastSeenMs) lastSeenMs = nowMs
    }

    /** Start the clock without traffic, e.g. when the session is established. */
    fun arm(nowMs: Long) {
        if (lastSeenMs < 0) lastSeenMs = nowMs
    }

    /** True while the last heartbeat is younger than the timeout. */
    fun isAlive(nowMs: Long): Boolean =
        lastSeenMs >= 0 && nowMs - lastSeenMs < timeoutMs

    /** Milliseconds since the last heartbeat, or -1 when none has been seen. */
    fun silenceMs(nowMs: Long): Long = if (lastSeenMs < 0) -1L else nowMs - lastSeenMs

    fun reset() {
        lastSeenMs = -1L
    }
}

/** Bounded session-establishment budgets, shared by both ends so they agree. */
object SessionTimeouts {
    /** One handshake step (identity, secret, proof) on a LAN. */
    const val HANDSHAKE_STEP_MS = 10_000

    /** A stream/content configuration answer; the user is watching a spinner. */
    const val CONFIGURE_MS = 5_000

    /** TCP connect to a LAN peer; longer means the peer is not there. */
    const val CONNECT_MS = 5_000

    /** Connection attempts before giving up: the initial try plus two retries. */
    const val CONNECT_ATTEMPTS = 3

    /** Silence after which a peer that should be heartbeating is declared gone. */
    const val HEARTBEAT_TIMEOUT_MS = 45_000L

    /** Idle read bound once a session is established and the watch loop owns reads. */
    const val IDLE_READ_MS = 60_000
}
