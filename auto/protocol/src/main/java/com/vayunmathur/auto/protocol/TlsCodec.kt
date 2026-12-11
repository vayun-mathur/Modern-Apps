package com.vayunmathur.auto.protocol

import java.nio.ByteBuffer
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult.Status

/**
 * Wraps and unwraps application data once the handshake is done.
 *
 * Gearhead encrypts per frame, so one frame payload is one TLS record and this is what
 * [FrameWriter]'s `encrypt` and [FrameReader]'s `decrypt` hooks are given. Handshake data is
 * *not* routed through here: those records travel in the clear as control message 3, because
 * they are the negotiation itself.
 *
 * An [SSLEngine] is not thread-safe, so a connection must not wrap on one thread while
 * unwrapping on another. The driver reads and writes from a single loop for that reason.
 */
class TlsCodec(private val engine: SSLEngine) {

    /** Encrypts one frame payload into one or more TLS records. */
    fun wrap(plaintext: ByteArray): ByteArray {
        val source = ByteBuffer.wrap(plaintext)
        var record = ByteBuffer.allocate(engine.session.packetBufferSize.coerceAtLeast(MIN_BUFFER_SIZE))
        while (source.hasRemaining()) {
            val result = engine.wrap(source, record)
            when (result.status) {
                Status.OK -> {
                    // A pre-handshake engine returns OK with zero bytes consumed AND
                    // produced forever, which spins this loop at 100% CPU (production
                    // ANR; hung the unit-test worker at GalConnectionTest:138). Real
                    // multi-record wraps always make progress per iteration, so
                    // zero/zero is only ever the stuck case: fail loudly instead.
                    check(result.bytesConsumed() != 0 || result.bytesProduced() != 0) {
                        "TLS wrap made no progress -- engine handshake incomplete?"
                    }
                }
                Status.BUFFER_OVERFLOW -> {
                    val nextCap = record.capacity() * 2
                    check(nextCap > record.capacity() && nextCap <= MAX_BUFFER_SIZE) {
                        "TLS wrap buffer exceeded $MAX_BUFFER_SIZE bytes"
                    }
                    val bigger = ByteBuffer.allocate(nextCap)
                    record.flip()
                    bigger.put(record)
                    record = bigger
                }
                else -> error("TLS wrap failed: ${result.status}")
            }
        }
        record.flip()
        return ByteArray(record.remaining()).also { record.get(it) }
    }

    /**
     * Decrypts one frame payload.
     *
     * @throws IllegalStateException if [record] is not a whole TLS record. Frames carry
     *   complete records, so a partial one means the frame layer handed over the wrong
     *   bytes rather than something to wait on.
     */
    fun unwrap(record: ByteArray): ByteArray {
        val source = ByteBuffer.wrap(record)
        var plain = ByteBuffer.allocate(engine.session.applicationBufferSize.coerceAtLeast(MIN_BUFFER_SIZE))
        while (source.hasRemaining()) {
            val result = engine.unwrap(source, plain)
            when (result.status) {
                Status.OK -> {
                    check(result.bytesConsumed() != 0 || result.bytesProduced() != 0) {
                        "TLS unwrap made no progress -- engine handshake incomplete?"
                    }
                }
                Status.BUFFER_OVERFLOW -> {
                    // Grow and retry rather than truncating, up to MAX_BUFFER_SIZE.
                    val nextCap = plain.capacity() * 2
                    check(nextCap > plain.capacity() && nextCap <= MAX_BUFFER_SIZE) {
                        "TLS unwrap buffer exceeded $MAX_BUFFER_SIZE bytes"
                    }
                    val bigger = ByteBuffer.allocate(nextCap)
                    plain.flip()
                    bigger.put(plain)
                    plain = bigger
                }
                else -> error("TLS unwrap failed: ${result.status}")
            }
        }
        plain.flip()
        return ByteArray(plain.remaining()).also { plain.get(it) }
    }

    private companion object {
        const val MIN_BUFFER_SIZE = 1024
        const val MAX_BUFFER_SIZE = 4 * 1024 * 1024
    }
}
