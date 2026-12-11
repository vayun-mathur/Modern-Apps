package com.vayunmathur.cast.protocol

import com.vayunmathur.e2ee.E2ee
import java.io.DataInput
import java.io.EOFException
import java.util.Base64

/**
 * `int32be(len) ‖ payload` on a TCP stream.
 *
 * The same idiom the old `CastChannel` used, minus its permissive TLS - we have our own handshake,
 * so there is no PKI problem to work around and no reason for a socket in this app to trust
 * anything it is handed.
 */
object ControlFraming {

    private const val LENGTH_PREFIX_BYTES = 4
    private const val LAST_PREFIX_INDEX = 3
    private const val BYTE_SHIFT_HIGH = 24
    private const val BYTE_SHIFT_MID_HIGH = 16
    private const val BYTE_SHIFT_MID_LOW = 8

    /**
     * A frame larger than this is refused rather than allocated.
     *
     * `TV_IDENTITY` carries a Base64 ML-KEM + ML-DSA bundle, a few kilobytes, so this is orders of
     * magnitude of headroom; the point is only that a corrupt or hostile length prefix cannot ask
     * for a gigabyte.
     */
    const val MAX_FRAME_BYTES = 1 shl 20

    fun encode(body: ByteArray): ByteArray {
        require(body.size in 1..MAX_FRAME_BYTES) {
            "refusing to encode a ${body.size} byte control frame"
        }
        val out = ByteArray(LENGTH_PREFIX_BYTES + body.size)
        out[0] = (body.size ushr BYTE_SHIFT_HIGH).toByte()
        out[1] = (body.size ushr BYTE_SHIFT_MID_HIGH).toByte()
        out[2] = (body.size ushr BYTE_SHIFT_MID_LOW).toByte()
        out[LAST_PREFIX_INDEX] = body.size.toByte()
        body.copyInto(out, LENGTH_PREFIX_BYTES)
        return out
    }

    /**
     * One frame's body, or null at a clean end of stream.
     *
     * Throws on a length prefix outside the bound: the stream cannot be resynchronised after one, so
     * carrying on would read a payload as a length forever.
     */
    fun read(input: DataInput): ByteArray? {
        val length = try {
            input.readInt()
        } catch (_: EOFException) {
            return null
        }
        require(length in 1..MAX_FRAME_BYTES) { "refusing a $length byte control frame" }
        return ByteArray(length).also { input.readFully(it) }
    }
}

/**
 * Turns [ControlMessage]s into frame bodies and back, encrypting once the session key is known.
 *
 * The cipher is installed by [useSessionKey] at exactly one point in the sequence - immediately
 * after `SEALED_SECRET` - on both ends. That is what keeps them in step: there is no per-frame flag
 * saying whether a body is encrypted, because a flag an attacker can clear is a downgrade.
 *
 * AES-256-GCM via `E2ee.aesEncrypt`, so the control channel *is* authenticated even though the media
 * payload is not. A tampered control frame fails its tag and closes the session, which is why
 * unauthenticated media cannot be used to hijack one.
 */
class ControlCodec {

    @Volatile
    private var sessionKey: ByteArray? = null

    /** True once [useSessionKey] has been called, i.e. from `PAIR_REQUIRED` onward. */
    val isEncrypting: Boolean get() = sessionKey != null

    fun useSessionKey(key: ByteArray) {
        sessionKey = key.copyOf()
    }

    /** The frame body for [message]: JSON, then encrypted if the key is installed. */
    fun encode(message: ControlMessage): ByteArray {
        val json = ControlJson.encodeToString(message).toByteArray(Charsets.UTF_8)
        val key = sessionKey ?: return json
        return E2ee.aesEncrypt(key, json)
    }

    /**
     * The message in [body], or null when it is not one.
     *
     * Null covers a failed GCM tag, a payload that is oversized or not JSON, and a `type` this
     * build does not know. All three are handled the same way by both ends - close the session -
     * because after the cipher is installed there is no benign reason for any of them.
     */
    fun decode(body: ByteArray): ControlMessage? {
        if (body.isEmpty() || body.size > ControlFraming.MAX_FRAME_BYTES) return null
        val key = sessionKey
        val json = if (key == null) {
            body
        } else {
            runCatching { E2ee.aesDecrypt(key, body) }.getOrNull() ?: return null
        }
        if (json.size > ControlFraming.MAX_FRAME_BYTES) return null
        val text = json.toString(Charsets.UTF_8)
        if (!withinJsonDepth(text, MAX_JSON_DEPTH)) return null
        return runCatching {
            ControlJson.decodeFromString<ControlMessage>(text)
        }.getOrNull()
    }

    private companion object {
        private const val MAX_JSON_DEPTH = 64

        /** Rejects deeply nested JSON before the recursive parser can overflow the stack. */
        private fun withinJsonDepth(
            text: String,
            maxDepth: Int,
        ): Boolean {
            var depth = 0
            var inString = false
            var escaped = false
            for (ch in text) {
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == '"') {
                        inString = false
                    }
                    continue
                }
                when (ch) {
                    '"' -> inString = true
                    '{', '[' -> {
                        depth++
                        if (depth > maxDepth) return false
                    }
                    '}', ']' -> if (depth > 0) depth--
                }
            }
            return true
        }
    }
}

/**
 * Base64 for the byte fields the handshake carries as strings.
 *
 * `java.util.Base64` rather than `android.util.Base64` so the handshake round-trips in a plain JVM
 * test, which is the whole verification strategy while there is no TV to try it on.
 */
object ProtocolBase64 {
    fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun decode(text: String): ByteArray? = runCatching { Base64.getDecoder().decode(text) }.getOrNull()
}
