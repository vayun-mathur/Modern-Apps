package com.vayunmathur.auto.platform

import android.os.Handler
import android.os.HandlerThread
import com.vayunmathur.auto.protocol.AudioCodec
import com.vayunmathur.auto.protocol.GalConnection
import com.vayunmathur.auto.protocol.GalMessage
import com.vayunmathur.library.log.Log
import java.io.ByteArrayOutputStream

/**
 * The microphone source channel: the car's microphone.
 *
 * The channel id comes from discovery, not from [GalService]: the DHU 2.0
 * discovery advertises the media (mic) source on service 7 (verified by
 * decoding the 0x6 payload), while gearhead's `rro` numbers it 6. Binding is
 * payload-driven (`hasMediaSource`), like gearhead -- see
 * [ProjectionService.openNext].
 *
 * Direction is the reverse of the sinks: the CAR sends bulk PCM (0x0000 with
 * an 8-byte timestamp prefix, or prefix-less 0x0001) plus 0x8006 mic
 * requests, and the PHONE answers each chunk with a 0x8004 ack. There is no
 * setup/start handshake on this channel -- the head unit opens it and starts
 * talking, and we ack from the first chunk.
 *
 * Retention is permission-gated ([MicPermission]): without RECORD_AUDIO no
 * voice data is buffered -- chunks are acked and counted only, so the head
 * unit sees a live endpoint while the phone keeps nothing. With the grant, a
 * voice-reply turn buffers chunks until [endTurn] and hands the PCM to its
 * callback; a TTS/speak turn needs no buffer and only counts.
 *
 * The 0x8006 request payload (`xkt`) has no recovered DTO -- only its message
 * id (`GalMessage.Microphone.REQUEST`) -- so requests are acked opaquely and
 * counted, never parsed. When the teardown recovers the `xkt` layout, parse
 * it through the protocol codec here (like `AudioCodec.decodeMicData` for
 * bulk) rather than inline; until then the acks-first-chunk behavior above
 * is the whole contract.
 *
 * All turn work lands on the mic's own thread -- never the pump thread --
 * and the only thing shared with the pump is [GalConnection.send], which
 * enqueues and hands the flush to the connection's single I/O thread
 * (thread-safe from anywhere, main thread included).
 */
class MicSourceChannel(
    private val connection: GalConnection,
    /** Whether buffered retention is allowed; read per turn, so a mid-session grant applies. */
    private val retentionAllowed: () -> Boolean = { false },
    /** Fire-and-forget observations for the phone status screen; never gates. */
    private val onEvent: (AudioEvent) -> Unit = {},
    /** Discovery-bound channel id (DHU 2.0: 7; gearhead rro: 6). */
    val channelId: Int = com.vayunmathur.auto.protocol.GalService.AUDIO_SOURCE.id,
) {
    @Volatile
    private var open = false

    @Volatile
    private var retained: ByteArrayOutputStream? = null

    @Volatile
    private var turnCallback: ((ByteArray) -> Unit)? = null

    private var thread: HandlerThread? = null

    @Volatile
    private var handler: Handler? = null

    /** The grant arrived: mark the channel open. Called once per channel open. */
    fun onChannelOpen() {
        open = true
        startMicThread()
        Log.status(TAG, "mic channel open; acking upstream chunks")
    }

    /** One message for this channel; anything else is ignored, never misparsed. */
    fun onMessage(
        channelId: Int,
        type: Int,
        payload: ByteArray,
    ) {
        if (channelId != this.channelId) {
            Log.status(TAG, "ignoring 0x${type.toString(HEX_RADIX)} for channel $channelId")
            return
        }
        if (type == GalMessage.Microphone.REQUEST) {
            Log.dev(TAG, "mic request (${payload.size}B); acking")
            ack()
            return
        }
        val chunk = AudioCodec.decodeMicData(type, payload)
        if (chunk == null) {
            Log.dev(TAG, "unhandled mic message 0x${type.toString(HEX_RADIX)}")
            return
        }
        val target =
            handler ?: run {
                ack()
                return
            }
        val snapshot = chunk.pcm.copyOf()
        target.post {
            val buffer = retained
            if (retentionAllowed() && buffer != null) {
                val room = MAX_RETAINED_BYTES - buffer.size()
                if (room > 0) {
                    buffer.write(snapshot, 0, minOf(snapshot.size, room))
                }
            } else {
                onEvent(AudioEvent.MicIdle)
            }
            ack()
        }
    }

    /**
     * Opens a voice-reply turn for [MessagingAudio.beginVoiceReply]: retains
     * chunks until [endTurn] hands the PCM to [onResult]. No retention without
     * the permission grant -- the callback never fires and the turn yields
     * nothing, which the caller treats as "no reply".
     */
    fun beginTurn(onResult: (ByteArray) -> Unit) {
        val target = handler ?: return
        target.post {
            if (!retentionAllowed()) {
                Log.status(TAG, "mic turn without permission; retaining nothing")
                turnCallback = null
                retained = null
                return@post
            }
            retained = ByteArrayOutputStream()
            turnCallback = onResult
            Log.status(TAG, "mic turn started")
        }
    }

    /** Closes the turn: the buffered PCM goes to the turn callback, if any. */
    fun endTurn() {
        val target = handler ?: return
        target.post {
            val pcm = retained?.toByteArray() ?: ByteArray(0)
            val callback = turnCallback
            retained = null
            turnCallback = null
            if (callback != null && pcm.isNotEmpty()) {
                onEvent(AudioEvent.MicTurn(pcm.size.toLong()))
                callback(pcm)
            } else {
                Log.dev(TAG, "mic turn ended with ${pcm.size}B; yielding nothing")
            }
        }
    }

    fun release() {
        handler?.removeCallbacksAndMessages(null)
        handler = null
        thread?.quitSafely()
        thread = null
        open = false
        retained = null
        turnCallback = null
    }

    private fun ack() {
        val (type, payload) = AudioCodec.encodeMicAck()
        runCatching { connection.send(channelId, type, payload) }
        onEvent(AudioEvent.MicAcked)
    }

    private fun startMicThread() {
        if (thread != null) return
        thread =
            HandlerThread("ma-auto-mic").also {
                it.start()
                handler = Handler(it.looper)
            }
    }

    private companion object {
        const val TAG = "MaAuto.Mic"

        /** Radix for hex message-id logging. */
        const val HEX_RADIX = 16

        /** Upper bound on one retained voice turn (~64s of 16kHz 16-bit mono PCM). */
        const val MAX_RETAINED_BYTES = 2 * 1024 * 1024
    }
}
