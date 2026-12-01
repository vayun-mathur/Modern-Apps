package com.vayunmathur.music.wear.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.music.WearMusicOp
import com.vayunmathur.library.wearlink.music.WearMusicProtocol
import com.vayunmathur.library.wearlink.music.WearOpKind
import com.vayunmathur.library.wearlink.music.WearPageId
import com.vayunmathur.library.wearlink.music.WearPageKey
import com.vayunmathur.library.wearlink.music.WearPageSnapshot
import com.vayunmathur.library.wearlink.music.WearPlaybackState
import com.vayunmathur.library.wearlink.music.WearWatchState
import com.vayunmathur.music.wear.sync.WearLinkBridge
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString

/**
 * The watch's local truth: visited page snapshots + latest playback state,
 * persisted as JSON in app-private storage so the UI renders offline
 * (phone absent, process cold-started) from pages already visited. The
 * whole catalog is never stored — only pages the user opened.
 */
class WearMusicStore private constructor(private val context: Context) {

    companion object {
        private const val TAG = "WearMusicStore"

        @Volatile
        private var instance: WearMusicStore? = null

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(context: Context): WearMusicStore = instance ?: synchronized(this) {
            instance ?: WearMusicStore(context.applicationContext).also { instance = it }
        }
    }

    private val pagesFile = File(context.filesDir, "wear-music-pages.json")
    private val playbackFile = File(context.filesDir, "wear-music-playback.json")
    private val opsFile = File(context.filesDir, "wear-music-pending-ops.json")

    private val _pages = MutableStateFlow(loadPages())

    /** Visited pages keyed by [WearPageId]; first-page snapshots replace, later pages append-merge. */
    val pages: StateFlow<Map<WearPageId, WearPageSnapshot>> = _pages.asStateFlow()

    private val _playback = MutableStateFlow(loadPlayback())

    /** Latest phone-reported playback state; the watch renders, never owns, playback. */
    val playback: StateFlow<WearPlaybackState> = _playback.asStateFlow()

    private val _pendingOps = MutableStateFlow(loadOps())

    /** Ops sent (or queued offline); cleared only when phone state reflects them. */
    val pendingOps: StateFlow<List<WearMusicOp>> = _pendingOps.asStateFlow()

    /** Merge one page snapshot: a fresh first page replaces its page; a cursor page extends it. */
    fun setPage(snapshot: WearPageSnapshot) {
        val current = _pages.value.toMutableMap()
        val existing = current[snapshot.page]
        current[snapshot.page] = if (existing == null || snapshot.page == existing.page && snapshot.nextCursor.isNotEmpty() && existing.nextCursor.isEmpty()) {
            snapshot
        } else if (existing != null && snapshot.generation >= existing.generation) {
            existing.copy(
                tracks = existing.tracks + snapshot.tracks,
                albums = existing.albums + snapshot.albums,
                artists = existing.artists + snapshot.artists,
                playlists = existing.playlists + snapshot.playlists,
                nextCursor = snapshot.nextCursor,
                generation = snapshot.generation,
            )
        } else {
            snapshot
        }
        _pages.value = current
        persist(pagesFile, WearMusicProtocol.json.encodeToString(current.values.toList()))
        dropPending(pendingOpsAfterPage(_pendingOps.value, snapshot))
        publishWatchState()
    }

    /** Replace playback state (phone data item) and drop ops it reflects (any state newer than queue time). */
    fun setPlayback(state: WearPlaybackState) {
        _playback.value = state
        persist(playbackFile, WearMusicProtocol.json.encodeToString(state))
        dropPending(pendingOpsAfterPlayback(_pendingOps.value))
        publishWatchState()
    }

    /** Replace the pending queue with [kept] when it changed, persisting the smaller queue. */
    private fun dropPending(kept: List<WearMusicOp>) {
        if (kept == _pendingOps.value) return
        _pendingOps.value = kept
        persist(opsFile, WearMusicProtocol.json.encodeToString(kept))
    }

    /** Queue an op for the phone; persisted so an offline tap is not lost, resent on reconnect. */
    fun enqueueOp(op: WearMusicOp) {
        _pendingOps.value = _pendingOps.value + op
        persist(opsFile, WearMusicProtocol.json.encodeToString(_pendingOps.value))
        WearLinkBridge.sendOp(context, op)
        publishWatchState()
    }

    /** Publish what this watch holds, so the phone can show last-sync truth. */
    fun publishWatchState() {
        WearLinkBridge.publishWatchState(
            context,
            WearWatchState(
                appliedGeneration = _pages.value.values.maxOfOrNull { it.generation } ?: 0L,
                cachedPages = _pages.value.size,
                pendingOps = _pendingOps.value.size,
            ),
        )
    }

    private fun persist(file: File, text: String) {
        runCatching { file.writeText(text) }.onFailure { Log.status(TAG, "persist failed: ${it.message}") }
    }

    private fun loadPages(): Map<WearPageId, WearPageSnapshot> = runCatching {
        WearMusicProtocol.json.decodeFromString<List<WearPageSnapshot>>(pagesFile.readText())
            .associateBy { it.page }
    }.getOrDefault(emptyMap())

    private fun loadPlayback(): WearPlaybackState = runCatching {
        WearMusicProtocol.json.decodeFromString<WearPlaybackState>(playbackFile.readText())
    }.getOrDefault(WearPlaybackState())

    private fun loadOps(): List<WearMusicOp> = runCatching {
        WearMusicProtocol.json.decodeFromString<List<WearMusicOp>>(opsFile.readText())
    }.getOrDefault(emptyList())
}

/** Op kinds the phone reports back only through page snapshots, never through playback state. */
private val wearLibraryOpKinds = setOf(WearOpKind.ADD_TO_PLAYLIST, WearOpKind.CREATE_PLAYLIST)

/**
 * Pending ops left after a phone playback state arrives. Every non-library op is
 * executed by the phone player and reported back only as a new
 * [WearPlaybackState], so a state that arrives after the op was queued is its
 * reflection: keeping the op would resend it on the next reconnect (a second
 * TOGGLE_PLAY_PAUSE un-pauses, a second SKIP_NEXT skips another track, a stale
 * SEEK drags playback back). Library ops survive: playback says nothing about
 * them, and dropping them here could lose an op the phone has not applied yet.
 */
internal fun pendingOpsAfterPlayback(pending: List<WearMusicOp>): List<WearMusicOp> =
    pending.filter { it.kind in wearLibraryOpKinds }

/**
 * Pending ops left after a page snapshot arrives: a library op is reflected
 * only by the snapshot that proves it (the playlist detail now containing the
 * track, or the playlist list now containing the created name); every other op
 * is untouched.
 */
internal fun pendingOpsAfterPage(pending: List<WearMusicOp>, snapshot: WearPageSnapshot): List<WearMusicOp> =
    pending.filterNot { op ->
        when (op.kind) {
            WearOpKind.ADD_TO_PLAYLIST ->
                snapshot.page.key == WearPageKey.PLAYLIST_DETAIL &&
                    snapshot.page.entityId == op.entityId &&
                    snapshot.tracks.map { it.id }.containsAll(op.trackIds)
            WearOpKind.CREATE_PLAYLIST ->
                snapshot.page.key == WearPageKey.PLAYLISTS &&
                    op.text.isNotBlank() &&
                    snapshot.playlists.any { it.name == op.text }
            else -> false
        }
    }
