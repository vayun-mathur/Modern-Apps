package com.vayunmathur.library.wearlink.mediacontrols

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * Phone <-> watch protocol for the Watch app's media controls.
 *
 * The phone Watch app owns the real sessions: its notification-listener
 * service makes it a valid `MediaSessionManager.getActiveSessions`
 * caller, it snapshots every active `MediaController` into
 * [MediaControlsState] and publishes that as a conduit data item. The
 * active session's downscaled album artwork (capped JPEG bytes) crosses
 * separately on [WearMediaControlsProtocol.ARTWORK_PATH] only when the
 * active track's artwork changes, and clears with an empty payload when
 * absent. The watch renders the snapshot over the blurred album art and
 * sends [MediaControlOp]s back; the phone applies each op on the real
 * controller (transport controls, seek, `AudioManager` volume).
 *
 * Watch-local sessions are not in this protocol: on Wear there is no
 * user grant flow for a notification listener, so the watch cannot
 * enumerate its own sessions (see analysis/media-controls-clone-spec.md).
 */
object WearMediaControlsProtocol {
    /** Conduit appId both Watch halves register under. */
    const val APP_ID = "mediacontrols"

    /** Data-item path (phone -> watch): one [MediaControlsState] JSON. */
    const val STATE_PATH = "/mediacontrols/state"

    /** Data-item path (phone -> watch): compact binary [MediaArtworkPayload] or empty bytes when cleared. */
    const val ARTWORK_PATH = "/mediacontrols/artwork"

    /** Message path (watch -> phone): one [MediaControlOp] JSON. */
    const val OP_PATH = "/mediacontrols/op"

    const val MAX_JSON_BYTES = 45_000
    const val MAX_SESSIONS = 8
    const val MAX_TITLE_CHARS = 120
    const val MAX_TEXT_CHARS = 120

    /** Longest side, in px, of downscaled album art sent to the watch for blurred backdrop rendering. */
    const val MAX_ARTWORK_DIMENSION_PX = 128

    /** Hard byte cap on raw JPEG bytes carried in one [MediaArtworkPayload]. */
    const val MAX_ARTWORK_BYTES = 24_576

    /** Maximum UTF-8 characters kept for [MediaArtworkPayload.sessionId]. */
    const val MAX_ARTWORK_SESSION_ID_CHARS = 256

    /** Maximum characters kept for [MediaSessionSnapshot.artworkHash] and [MediaArtworkPayload.artworkHash]. */
    const val MAX_ARTWORK_HASH_CHARS = 64

    internal const val ARTWORK_FRAME_VERSION: Byte = 1

    val json: Json = Json { ignoreUnknownKeys = true }
}

/** One active media session as the watch needs to render it. */
@Serializable
data class MediaSessionSnapshot(
    val id: String,
    val appLabel: String = "",
    val packageName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val canPlay: Boolean = false,
    val canPause: Boolean = false,
    val canSkipNext: Boolean = false,
    val canSkipPrevious: Boolean = false,
    val canSeek: Boolean = false,
    /** Short hex digest matching [MediaArtworkPayload.artworkHash], or empty when no artwork is published. */
    val artworkHash: String = "",
)

/** Compact active-session album artwork payload carried on [WearMediaControlsProtocol.ARTWORK_PATH]. */
data class MediaArtworkPayload(
    val sessionId: String,
    val artworkHash: String,
    val jpegBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MediaArtworkPayload) return false
        return sessionId == other.sessionId &&
            artworkHash == other.artworkHash &&
            jpegBytes.contentEquals(other.jpegBytes)
    }

    override fun hashCode(): Int {
        var result = sessionId.hashCode()
        result = 31 * result + artworkHash.hashCode()
        result = 31 * result + jpegBytes.contentHashCode()
        return result
    }
}

private const val ARTWORK_HASH_BYTES = 16
private const val ARTWORK_HEX_DIGITS = "0123456789abcdef"
private const val ARTWORK_FRAME_HEADER_MIN_BYTES = 5
private const val U16_MAX = 0xFFFF

/** Computes a deterministic 32-char lowercase hex SHA-256 prefix for [jpegBytes], or `""` if empty. */
fun computeArtworkHash(jpegBytes: ByteArray): String {
    if (jpegBytes.isEmpty()) return ""
    val digest = MessageDigest.getInstance("SHA-256").digest(jpegBytes)
    val count = minOf(ARTWORK_HASH_BYTES, digest.size)
    return buildString(count * 2) {
        for (i in 0 until count) {
            val b = digest[i].toInt() and 0xFF
            append(ARTWORK_HEX_DIGITS[b ushr 4])
            append(ARTWORK_HEX_DIGITS[b and 0x0F])
        }
    }
}

/**
 * Encodes [payload] into the compact binary frame for [WearMediaControlsProtocol.ARTWORK_PATH].
 * Returns an empty [ByteArray] (signalling cleared artwork) when the session id is blank or
 * [MediaArtworkPayload.jpegBytes] is empty or exceeds [WearMediaControlsProtocol.MAX_ARTWORK_BYTES].
 */
fun encodeMediaArtwork(payload: MediaArtworkPayload): ByteArray {
    val sessionId = payload.sessionId.take(WearMediaControlsProtocol.MAX_ARTWORK_SESSION_ID_CHARS)
    if (sessionId.isEmpty() ||
        payload.jpegBytes.isEmpty() ||
        payload.jpegBytes.size > WearMediaControlsProtocol.MAX_ARTWORK_BYTES
    ) {
        return ByteArray(0)
    }
    val hash =
        payload.artworkHash
            .ifEmpty { computeArtworkHash(payload.jpegBytes) }
            .take(WearMediaControlsProtocol.MAX_ARTWORK_HASH_CHARS)
    val sessionBytes = sessionId.encodeToByteArray()
    val hashBytes = hash.encodeToByteArray()
    if (sessionBytes.size > U16_MAX || hashBytes.size > U16_MAX) return ByteArray(0)
    val out = ByteArray(1 + 2 + sessionBytes.size + 2 + hashBytes.size + payload.jpegBytes.size)
    var offset = 0
    out[offset++] = WearMediaControlsProtocol.ARTWORK_FRAME_VERSION
    out[offset++] = ((sessionBytes.size ushr 8) and 0xFF).toByte()
    out[offset++] = (sessionBytes.size and 0xFF).toByte()
    sessionBytes.copyInto(out, offset)
    offset += sessionBytes.size
    out[offset++] = ((hashBytes.size ushr 8) and 0xFF).toByte()
    out[offset++] = (hashBytes.size and 0xFF).toByte()
    hashBytes.copyInto(out, offset)
    offset += hashBytes.size
    payload.jpegBytes.copyInto(out, offset)
    return out
}

/**
 * Decodes a binary frame received on [WearMediaControlsProtocol.ARTWORK_PATH].
 * Returns `null` when [bytes] is empty (cleared artwork) or malformed/out-of-bounds.
 */
fun decodeMediaArtwork(bytes: ByteArray): MediaArtworkPayload? {
    if (bytes.size < ARTWORK_FRAME_HEADER_MIN_BYTES) return null
    if (bytes[0] != WearMediaControlsProtocol.ARTWORK_FRAME_VERSION) return null
    var offset = 1
    val sessionLen = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    offset += 2
    if (sessionLen <= 0 || offset + sessionLen + 2 > bytes.size) return null
    val sessionId =
        bytes
            .decodeToString(startIndex = offset, endIndex = offset + sessionLen)
            .take(WearMediaControlsProtocol.MAX_ARTWORK_SESSION_ID_CHARS)
    offset += sessionLen
    val hashLen = ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    offset += 2
    if (hashLen < 0 || offset + hashLen >= bytes.size) return null
    val artworkHash =
        bytes
            .decodeToString(startIndex = offset, endIndex = offset + hashLen)
            .take(WearMediaControlsProtocol.MAX_ARTWORK_HASH_CHARS)
    offset += hashLen
    val jpegSize = bytes.size - offset
    if (jpegSize !in 1..WearMediaControlsProtocol.MAX_ARTWORK_BYTES) return null
    val jpegBytes = bytes.copyOfRange(offset, bytes.size)
    return MediaArtworkPayload(
        sessionId = sessionId,
        artworkHash = artworkHash.ifEmpty { computeArtworkHash(jpegBytes) },
        jpegBytes = jpegBytes,
    )
}

/** Full phone media state (phone -> watch). Empty [sessions] is the "nothing playing" state. */
@Serializable
data class MediaControlsState(
    val sessions: List<MediaSessionSnapshot> = emptyList(),
    val activeSessionId: String = "",
    val listenerGranted: Boolean = false,
    val volume: Int = 0,
    val maxVolume: Int = 0,
    val generation: Long = 0L,
) {
    val active: MediaSessionSnapshot? get() =
        sessions.firstOrNull { it.id == activeSessionId }
            ?: sessions.firstOrNull()
}

/** Transport/volume commands (watch -> phone). [sessionId] empty means the active session. */
@Serializable
enum class MediaOpKind { PLAY, PAUSE, PLAY_PAUSE, SKIP_NEXT, SKIP_PREVIOUS, SEEK_TO, SEEK_BY, SET_VOLUME, ADJUST_VOLUME, SELECT_SESSION }

@Serializable
data class MediaControlOp(
    val kind: MediaOpKind,
    val sessionId: String = "",
    val positionMs: Long = 0L,
    val deltaMs: Long = 0L,
    val volume: Int = -1,
    val volumeDelta: Int = 0,
)

/** Applies [op] selection to [state] for pure rendering/tests; transport ops only move the selection/volume hint. */
fun reduceMediaState(
    state: MediaControlsState,
    op: MediaControlOp,
): MediaControlsState {
    val maxVol = state.maxVolume.coerceAtLeast(0)
    return when (op.kind) {
        MediaOpKind.SELECT_SESSION ->
            if (state.sessions.any { it.id == op.sessionId }) state.copy(activeSessionId = op.sessionId) else state
        MediaOpKind.SET_VOLUME ->
            if (op.volume >= 0) {
                state.copy(volume = op.volume.coerceIn(0, maxVol))
            } else {
                state
            }
        MediaOpKind.ADJUST_VOLUME ->
            state.copy(
                volume = (state.volume.toLong() + op.volumeDelta.toLong()).coerceIn(0L, maxVol.toLong()).toInt(),
            )
        else -> state
    }
}

/** Rotary step -> volume delta: one detent is one volume step, clamped by the caller to the stream range. */
fun rotaryVolumeDelta(rotationSteps: Int): Int = rotationSteps.coerceIn(-5, 5)

/**
 * Bounded FIFO of watch transport ops that could not be sent yet
 * (conduit client not bound, or the peer link not Connected). The
 * watch bridge queues here instead of dropping the tap, and drains
 * it on every conduit (re)connect; the oldest op is dropped past
 * [MAX_PENDING_OPS] so a long disconnect cannot replay a stale burst.
 * Pure and synchronized, so the bridge may offer from any thread.
 */
class MediaOpQueue(
    private val maxPending: Int = MAX_PENDING_OPS,
) {
    private val pending = ArrayDeque<MediaControlOp>()

    @Synchronized
    fun offer(op: MediaControlOp) {
        pending.addLast(op)
        while (pending.size > maxPending) pending.removeFirst()
    }

    /** Remove and return every queued op in send order. */
    @Synchronized
    fun drain(): List<MediaControlOp> {
        val ops = pending.toList()
        pending.clear()
        return ops
    }

    @Synchronized
    fun size(): Int = pending.size

    companion object {
        const val MAX_PENDING_OPS = 16
    }
}

/** Caps a session's text fields to watch size. */
fun capMediaSession(session: MediaSessionSnapshot): MediaSessionSnapshot =
    session.copy(
        title = session.title.take(WearMediaControlsProtocol.MAX_TITLE_CHARS),
        artist = session.artist.take(WearMediaControlsProtocol.MAX_TEXT_CHARS),
        album = session.album.take(WearMediaControlsProtocol.MAX_TEXT_CHARS),
        appLabel = session.appLabel.take(WearMediaControlsProtocol.MAX_TEXT_CHARS),
        artworkHash = session.artworkHash.take(WearMediaControlsProtocol.MAX_ARTWORK_HASH_CHARS),
    )
