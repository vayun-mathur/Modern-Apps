package com.vayunmathur.auto.network

import com.vayunmathur.auto.protocol.GalTransport
import com.vayunmathur.auto.protocol.TransportKind
import com.vayunmathur.library.log.Log

/**
 * Where freshly-opened non-TCP transports wait for the pump loop.
 *
 * `HeadUnitServer.accept()` blocks for the TCP loopback path, but USB hands back an
 * already-open accessory file descriptor and WiFi Direct an already-connected socket —
 * neither can block-accept. The connectors wrap those in a [GalTransport] and park them
 * here; `ProjectionService.serve()` drains the queue before blocking on TCP, so the
 * reconnect/backoff ownership stays in one place and every transport runs the same
 * session body. Bounded to [MAX_PENDING] entries so stale unclaimed transports are
 * evicted and closed instead of leaking file descriptors.
 */
object TransportIntake {
    /** An opened transport plus how the phone UI should name the car. */
    data class Pending(
        val transport: GalTransport,
        val carName: String,
        val kind: TransportKind,
    )

    private val queue = ArrayDeque<Pending>()

    /**
     * Optional wake hook set by `ProjectionService` while listening on TCP:
     * invoked after [offer] enqueues a USB or wireless transport so a blocking
     * `ServerSocket.accept()` wakes immediately instead of starving intake.
     */
    @Volatile
    var onOffer: (() -> Unit)? = null

    fun offer(pending: Pending) {
        val evicted: Pending? =
            synchronized(this) {
                val dropped = if (queue.size >= MAX_PENDING) queue.removeFirstOrNull() else null
                queue.addLast(pending)
                dropped
            }
        if (evicted != null) {
            Log.status(TAG, "intake queue full; closing oldest unclaimed ${evicted.kind} transport")
            runCatching { evicted.transport.close() }
        }
        onOffer?.invoke()
    }

    @Synchronized
    fun hasPending(): Boolean = queue.isNotEmpty()

    @Synchronized
    fun take(): Pending? = queue.removeFirstOrNull()

    /** Closes and removes every unclaimed transport (called on service shutdown). */
    fun drainAndClose() {
        val leftover =
            synchronized(this) {
                queue.toList().also { queue.clear() }
            }
        for (pending in leftover) {
            runCatching { pending.transport.close() }
        }
    }

    private const val TAG = "MaAuto.Intake"
    internal const val MAX_PENDING = 4
}
