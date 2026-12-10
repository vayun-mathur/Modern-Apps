package com.vayunmathur.library.wearlink.mediacontrols

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Phone <-> watch protocol for the Watch app's media controls.
 *
 * The phone Watch app owns the real sessions: its notification-listener
 * service makes it a valid `MediaSessionManager.getActiveSessions`
 * caller, it snapshots every active `MediaController` into
 * [MediaControlsState] and publishes that as a conduit data item. The
 * watch renders the snapshot and sends [MediaControlOp]s back; the
 * phone applies each op on the real controller (transport controls,
 * seek, `AudioManager` volume). No artwork bytes cross the conduit in
 * this version: the watch shows the app label plus a music-note glyph.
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

    /** Message path (watch -> phone): one [MediaControlOp] JSON. */
    const val OP_PATH = "/mediacontrols/op"

    const val MAX_JSON_BYTES = 45_000
    const val MAX_SESSIONS = 8
    const val MAX_TITLE_CHARS = 120
    const val MAX_TEXT_CHARS = 120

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
)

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
    )
