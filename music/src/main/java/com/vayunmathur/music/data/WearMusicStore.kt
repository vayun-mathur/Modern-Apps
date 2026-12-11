package com.vayunmathur.music.data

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
import com.vayunmathur.music.sync.WearLinkBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * The watch's local truth: visited page snapshots + latest playback state,
 * persisted atomically as JSON in app-private storage so the UI renders offline
 * (phone absent, process cold-started) from pages already visited. Search
 * snapshots stay in memory only so typing never bloats `wear-music-pages.json`.
 * The whole catalog is never stored — only pages the user opened.
 */
class WearMusicStore internal constructor(
    filesDir: File,
    private val sendOp: (WearMusicOp) -> Unit,
    private val publishState: (WearWatchState) -> Unit,
    private val persistExecutor: Executor = defaultPersistExecutor,
) {

    /** Process-wide store access and persistence executor. */
    companion object {
        private const val TAG = "WearMusicStore"

        private val defaultPersistExecutor: Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearMusicStore-IO").apply { isDaemon = true }
        }

        @Volatile
        private var instance: WearMusicStore? = null

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(context: Context): WearMusicStore = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(appContext: Context): WearMusicStore = WearMusicStore(
            filesDir = appContext.filesDir,
            sendOp = { op -> WearLinkBridge.sendOp(appContext, op) },
            publishState = { state -> WearLinkBridge.publishWatchState(appContext, state) },
        )
    }

    private val stateLock = Any()
    private val pagesFile = File(filesDir, "wear-music-pages.json")
    private val playbackFile = File(filesDir, "wear-music-playback.json")
    private val opsFile = File(filesDir, "wear-music-pending-ops.json")

    private val _pages = MutableStateFlow(loadPages())

    /** Visited pages keyed by [WearPageId]; first-page snapshots replace, cursor pages append-dedupe. */
    val pages: StateFlow<Map<WearPageId, WearPageSnapshot>> = _pages.asStateFlow()

    private val _playback = MutableStateFlow(loadPlayback())

    /** Latest phone-reported playback state; the watch renders, never owns, playback. */
    val playback: StateFlow<WearPlaybackState> = _playback.asStateFlow()

    private val _pendingOps = MutableStateFlow(loadOps())

    /** Ops sent (or queued offline); cleared only when phone state reflects them. */
    val pendingOps: StateFlow<List<WearMusicOp>> = _pendingOps.asStateFlow()

    /**
     * Merge one page snapshot: rejects stale generations, replaces when
     * `cursor` is empty, and appends deduplicated by item id when `cursor`
     * is non-empty. Search snapshots stay in memory only.
     */
    fun setPage(snapshot: WearPageSnapshot) {
        var pagesJson: String? = null
        var opsJson: String? = null
        val watchState: WearWatchState
        synchronized(stateLock) {
            val current = _pages.value
            val merged = mergePageSnapshot(current[snapshot.page], snapshot) ?: return
            val updated = current + (snapshot.page to merged)
            _pages.value = updated
            if (snapshot.page.key != WearPageKey.SEARCH) {
                pagesJson = WearMusicProtocol.json.encodeToString(
                    updated.values.filter { it.page.key != WearPageKey.SEARCH },
                )
            }
            val kept = pendingOpsAfterPage(_pendingOps.value, merged)
            if (kept != _pendingOps.value) {
                _pendingOps.value = kept
                opsJson = WearMusicProtocol.json.encodeToString(kept)
            }
            watchState = currentWatchStateLocked()
        }
        pagesJson?.let { persistAsync(pagesFile, it) }
        opsJson?.let { persistAsync(opsFile, it) }
        publishState(watchState)
    }

    /** Replace playback state (phone data item) and drop ops it reflects. */
    fun setPlayback(state: WearPlaybackState) {
        val playbackJson: String
        var opsJson: String? = null
        val watchState: WearWatchState
        synchronized(stateLock) {
            _playback.value = state
            playbackJson = WearMusicProtocol.json.encodeToString(state)
            val kept = pendingOpsAfterPlayback(_pendingOps.value)
            if (kept != _pendingOps.value) {
                _pendingOps.value = kept
                opsJson = WearMusicProtocol.json.encodeToString(kept)
            }
            watchState = currentWatchStateLocked()
        }
        persistAsync(playbackFile, playbackJson)
        opsJson?.let { persistAsync(opsFile, it) }
        publishState(watchState)
    }

    /** Queue an op for the phone; persisted off the Main thread so an offline tap is not lost. */
    fun enqueueOp(op: WearMusicOp) {
        if (op.kind == WearOpKind.CREATE_PLAYLIST && op.text.isBlank()) return
        val stamped = if (op.opId.isBlank()) op.copy(opId = UUID.randomUUID().toString()) else op
        val opsJson: String
        val watchState: WearWatchState
        synchronized(stateLock) {
            val updated = _pendingOps.value + stamped
            _pendingOps.value = updated
            opsJson = WearMusicProtocol.json.encodeToString(updated)
            watchState = currentWatchStateLocked()
        }
        persistAsync(opsFile, opsJson)
        sendOp(stamped)
        publishState(watchState)
    }

    /** Publish what this watch holds, so the phone can show last-sync truth. */
    fun publishWatchState() {
        val watchState = synchronized(stateLock) { currentWatchStateLocked() }
        publishState(watchState)
    }

    private fun currentWatchStateLocked(): WearWatchState {
        val persistedPages = _pages.value.values.filter { it.page.key != WearPageKey.SEARCH }
        return WearWatchState(
            appliedGeneration = persistedPages.maxOfOrNull { it.generation } ?: 0L,
            cachedPages = persistedPages.size,
            pendingOps = _pendingOps.value.size,
        )
    }

    private fun persistAsync(file: File, text: String) {
        persistExecutor.execute {
            runCatching { writeFileAtomically(file, text) }
                .onFailure { Log.status(TAG, "persist failed: ${it.message}") }
        }
    }

    private fun loadPages(): Map<WearPageId, WearPageSnapshot> {
        if (!pagesFile.exists()) return emptyMap()
        return runCatching {
            WearMusicProtocol.json
                .decodeFromString<List<WearPageSnapshot>>(pagesFile.readText())
                .filter { it.page.key != WearPageKey.SEARCH }
                .associateBy { it.page }
        }.onFailure { error ->
            Log.error(TAG, "Corrupt ${pagesFile.name}; recovering with empty cache", error)
            runCatching { pagesFile.delete() }
        }.getOrDefault(emptyMap())
    }

    private fun loadPlayback(): WearPlaybackState {
        if (!playbackFile.exists()) return WearPlaybackState()
        return runCatching {
            WearMusicProtocol.json.decodeFromString<WearPlaybackState>(playbackFile.readText())
        }.onFailure { error ->
            Log.error(TAG, "Corrupt ${playbackFile.name}; recovering with default state", error)
            runCatching { playbackFile.delete() }
        }.getOrDefault(WearPlaybackState())
    }

    private fun loadOps(): List<WearMusicOp> {
        if (!opsFile.exists()) return emptyList()
        return runCatching {
            WearMusicProtocol.json.decodeFromString<List<WearMusicOp>>(opsFile.readText())
        }.onFailure { error ->
            Log.error(TAG, "Corrupt ${opsFile.name}; recovering with empty pending ops", error)
            runCatching { opsFile.delete() }
        }.getOrDefault(emptyList())
    }
}

/**
 * Pure merge rule for incoming [WearPageSnapshot]s:
 * - Rejects stale snapshots whose [WearPageSnapshot.generation] is below [existing]'s.
 * - Replaces the cached page when [incoming] is a first page (`cursor` is empty) or nothing is cached.
 * - Appends and deduplicates items by id when [incoming] is a cursor continuation (`cursor` non-empty),
 *   updating `nextCursor`, `totalCount`, `generation`, `cursor`, and `truncated`.
 */
internal fun mergePageSnapshot(
    existing: WearPageSnapshot?,
    incoming: WearPageSnapshot,
): WearPageSnapshot? {
    if (existing != null && incoming.generation < existing.generation) return null
    if (existing == null || incoming.cursor.isEmpty()) return incoming
    return existing.copy(
        generation = incoming.generation,
        cursor = incoming.cursor,
        tracks = (existing.tracks + incoming.tracks).distinctBy { it.id },
        albums = (existing.albums + incoming.albums).distinctBy { it.id },
        artists = (existing.artists + incoming.artists).distinctBy { it.id },
        playlists = (existing.playlists + incoming.playlists).distinctBy { it.id },
        nextCursor = incoming.nextCursor,
        totalCount = incoming.totalCount,
        truncated = incoming.truncated,
    )
}

/** Writes [text] to a sibling temp file and atomically renames it over [file]. */
internal fun writeFileAtomically(file: File, text: String) {
    val parent = file.parentFile
    if (parent != null && !parent.exists()) parent.mkdirs()
    val tmp = File(parent, "${file.name}.tmp")
    tmp.writeText(text)
    if (tmp.renameTo(file)) return
    try {
        Files.move(
            tmp.toPath(),
            file.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    } catch (_: IOException) {
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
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
                    snapshot.playlists.any { it.name == op.text.trim() }
            else -> false
        }
    }
