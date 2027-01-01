package com.vayunmathur.notes.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.notes.WearNote
import com.vayunmathur.library.wearlink.notes.WearNoteOp
import com.vayunmathur.library.wearlink.notes.WearNoteRejection
import com.vayunmathur.library.wearlink.notes.WearNotesProtocol
import com.vayunmathur.library.wearlink.notes.WearNotesSnapshot
import com.vayunmathur.library.wearlink.notes.WearOpKind
import com.vayunmathur.library.wearlink.notes.WearWatchState
import com.vayunmathur.library.wearlink.notes.buildWearSnapshot
import com.vayunmathur.library.wearlink.notes.wearNoteWins
import com.vayunmathur.notes.MainActivity
import com.vayunmathur.notes.data.Note
import com.vayunmathur.notes.data.NoteBlock
import com.vayunmathur.notes.data.NoteBody
import com.vayunmathur.notes.data.NotesRepository
import com.vayunmathur.notes.data.body
import com.vayunmathur.notes.data.withBody
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.util.concurrent.atomic.AtomicBoolean

/** Phone-side wear status; absence of a watch is a normal state, never an error. */
data class WearNotesSyncState(
    val companionPresent: Boolean = false,
    val lastPublishedAtMillis: Long? = null,
    val lastPublishedNoteCount: Int = 0,
    val lastWatchPendingOps: Int = 0,
)

/**
 * Phone side of the wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns):
 * presence is the peer-link Connected state the conduit reports, the
 * recent-notes snapshot is a data item, and watch-originated ops are
 * messages handled here while this process lives. There is no
 * Play-services listener: an op sent while the phone app is dead is not
 * delivered (the conduit has no store-and-forward for it); the watch
 * keeps it pending and resends on the next live session. With the Watch
 * app absent the node reports `NotInstalled`/`Unavailable` and the sync
 * stays idle; snapshots republish on conduit `Connected` and on note
 * changes.
 *
 * Watch ops and snapshot publishes are serialized behind [syncMutex] so
 * concurrent UPSERTs never insert duplicate Room rows and a debounced
 * pre-delete snapshot can never overtake a post-delete snapshot. Refused
 * watch UPSERTs (rich or truncated notes) and recent tombstones are
 * included in snapshots so the watch always evicts settled pending ops.
 */
class WearNotesSync private constructor(
    context: Context,
) {
    /** Process-wide sync singleton and timing constants. */
    companion object {
        private const val TAG = "WearNotesSync"
        private const val PUBLISH_DEBOUNCE_MS = 1_000L

        /** Default timeout for awaiting conduit bind before scheduled publish. */
        const val DEFAULT_BOUND_PUBLISH_TIMEOUT_MS = 7_000L

        @Volatile
        private var instance: WearNotesSync? = null

        /** The process-wide sync (activity/view-model must agree on one). */
        fun get(context: Context): WearNotesSync =
            instance ?: synchronized(this) {
                instance ?: WearNotesSync(context.applicationContext).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    internal val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO +
                CoroutineExceptionHandler { _, throwable ->
                    Log.error(TAG, "WearNotesSync background coroutine failed", throwable)
                },
        )
    private val repository get() = NotesRepository.get(appContext)

    private val _state = MutableStateFlow(WearNotesSyncState())
    val state: StateFlow<WearNotesSyncState> = _state.asStateFlow()

    private val syncMutex = Mutex()
    private val publishJobLock = Any()
    private val collectorsStarted = AtomicBoolean(false)
    private var pendingPublish: Job? = null
    private var lastGeneratedAtMillis: Long = 0L
    private val rejectedUpserts = LinkedHashMap<String, Long>()
    private val ackedMissingDeletes = LinkedHashMap<String, Long>()

    private val listener =
        object : WearLinkListener {
            override fun onData(
                path: String,
                body: ByteArray,
            ) {
                if (path != WearNotesProtocol.WATCH_STATE_PATH) return
                val watchState =
                    runCatching {
                        WearNotesProtocol.json.decodeFromString<WearWatchState>(body.decodeToString())
                    }.getOrNull()
                if (watchState == null) {
                    Log.status(TAG, "ignoring malformed watch state")
                    return
                }
                _state.update { it.copy(lastWatchPendingOps = watchState.pendingOps) }
            }

            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                if (path.endsWith("/open-on-phone")) {
                    OpenOnPhoneLauncher.launch(appContext, MainActivity::class.java, body.decodeToString())
                    return
                }
                when (path) {
                    WearNotesProtocol.REQUEST_SYNC_PATH -> scope.launch { publishSnapshot() }
                    WearNotesProtocol.OP_PATH -> {
                        val op =
                            runCatching {
                                WearNotesProtocol.json.decodeFromString<WearNoteOp>(body.decodeToString())
                            }.getOrNull()
                        if (op == null) {
                            Log.status(TAG, "ignoring malformed wear op")
                            return
                        }
                        scope.launch { handleWearOp(op) }
                    }
                }
            }
        }

    // Conduit appId = first path segment of the notes paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node =
        WearLinkClientNode(
            appContext,
            ConduitProtocol.routeKey(WearNotesProtocol.SNAPSHOT_PATH),
            listener,
        )

    /** Starts conduit collectors once and ensures the client node is started. */
    @Synchronized
    fun start() {
        if (collectorsStarted.compareAndSet(false, true)) {
            scope.launch {
                node.state.collect { linkState ->
                    val present = linkState is WearLinkState.Connected
                    val wasPresent = _state.value.companionPresent
                    _state.update { it.copy(companionPresent = present) }
                    if (present && !wasPresent) publishSnapshot()
                }
            }
            // Phone-side edits/deletes republish (debounced) while a watch is present.
            scope.launch {
                repository.notes.collect { onNotesChanged() }
            }
        }
        node.start()
    }

    /** Manual sync; publishes even when presence is stale/unknown. */
    fun syncNow() {
        scope.launch { publishSnapshot() }
    }

    /**
     * Starts the conduit node, awaits service binding up to [timeoutMs], and
     * publishes the latest snapshot once bound. Used by [ConduitSyncTriggerReceiver]
     * inside `goAsync()` so the broadcast stays alive until the publish runs.
     */
    suspend fun awaitBoundAndPublish(timeoutMs: Long = DEFAULT_BOUND_PUBLISH_TIMEOUT_MS): Boolean {
        start()
        if (!node.awaitBound(timeoutMs)) {
            Log.status(TAG, "conduit bind timed out after ${timeoutMs}ms; skipping scheduled publish")
            return false
        }
        return publishSnapshot()
    }

    private fun onNotesChanged() {
        if (!_state.value.companionPresent) return
        synchronized(publishJobLock) {
            pendingPublish?.cancel()
            pendingPublish =
                scope.launch {
                    delay(PUBLISH_DEBOUNCE_MS)
                    publishSnapshotInternal(cancelPendingDebounce = false)
                }
        }
    }

    /** Build the bounded snapshot from Room and publish it as a data item. */
    suspend fun publishSnapshot(): Boolean = publishSnapshotInternal(cancelPendingDebounce = true)

    private suspend fun publishSnapshotInternal(cancelPendingDebounce: Boolean): Boolean =
        syncMutex.withLock { publishSnapshotLocked(cancelPendingDebounce) }

    private suspend fun handleWearOp(op: WearNoteOp) {
        if (op.note.syncId.isBlank()) return
        syncMutex.withLock {
            applyWearOpLocked(op)
            // Always publish a snapshot after handling a valid watch op so
            // applied ops, LWW losses, tombstones, and refused UPSERTs settle
            // on the watch instead of wedging pendingOps.
            publishSnapshotLocked(cancelPendingDebounce = true)
        }
    }

    private suspend fun publishSnapshotLocked(cancelPendingDebounce: Boolean): Boolean {
        if (cancelPendingDebounce) {
            synchronized(publishJobLock) {
                pendingPublish?.cancel()
                pendingPublish = null
            }
        }
        val snapshot = buildSnapshotLocked()
        val sent =
            node.putData(
                WearNotesProtocol.SNAPSHOT_PATH,
                WearNotesProtocol.json.encodeToString(snapshot).encodeToByteArray(),
            )
        if (sent) {
            _state.update {
                it.copy(
                    lastPublishedAtMillis = snapshot.generatedAtMillis,
                    lastPublishedNoteCount = snapshot.notes.size,
                )
            }
        } else {
            Log.status(TAG, "publish snapshot not delivered (conduit link not connected)")
        }
        return sent
    }

    /** Builds the snapshot from Room + tracked rejections/missing-deletes. Internal for tests. */
    internal suspend fun buildCurrentSnapshot(): WearNotesSnapshot = syncMutex.withLock { buildSnapshotLocked() }

    /** Clears in-memory tracked rejections/missing-delete acks. Internal for tests. */
    internal suspend fun resetTransientSyncStateForTest() {
        syncMutex.withLock {
            rejectedUpserts.clear()
            ackedMissingDeletes.clear()
            lastGeneratedAtMillis = 0L
        }
    }

    private suspend fun buildSnapshotLocked(): WearNotesSnapshot {
        val generatedAt = maxOf(System.currentTimeMillis(), lastGeneratedAtMillis + 1L)
        lastGeneratedAtMillis = generatedAt
        val allNotes =
            repository
                .getAllIncludingDeleted()
                .filter { it.journalDate == null }
                .map { it.toWearNote() }
        val knownIds = allNotes.mapTo(HashSet()) { it.syncId }
        val extraTombstones =
            ackedMissingDeletes.entries
                .filter { (id, _) -> id !in knownIds }
                .map { (id, updatedAt) ->
                    WearNote(syncId = id, title = "", updatedAt = updatedAt, deleted = true)
                }
        val rejections =
            rejectedUpserts.entries.map { (id, updatedAt) ->
                WearNoteRejection(syncId = id, updatedAt = updatedAt)
            }
        return buildWearSnapshot(
            candidates = allNotes + extraTombstones,
            generatedAtMillis = generatedAt,
            rejectedOps = rejections,
        )
    }

    /**
     * Applies one watch op under LWW (serialized behind [syncMutex]). Returns
     * true when the phone store changed. Internal for unit tests.
     */
    internal suspend fun applyWearOp(op: WearNoteOp): Boolean = syncMutex.withLock { applyWearOpLocked(op) }

    private suspend fun applyWearOpLocked(op: WearNoteOp): Boolean {
        val incoming = op.note
        if (incoming.syncId.isBlank()) return false
        val existing = repository.getBySyncId(incoming.syncId)
        if (existing != null) {
            val incumbent = existing.toWearNote()
            val candidate = incoming.copy(deleted = incoming.deleted || op.kind == WearOpKind.DELETE)
            if (!wearNoteWins(candidate, incumbent)) {
                Log.status(TAG, "wear op for ${incoming.syncId} loses LWW, ignored")
                return false
            }
        }
        return when (op.kind) {
            WearOpKind.DELETE -> applyDeleteLocked(incoming, existing)
            WearOpKind.UPSERT -> applyUpsertLocked(incoming, existing)
        }
    }

    private suspend fun applyDeleteLocked(
        incoming: WearNote,
        existing: Note?,
    ): Boolean {
        rejectedUpserts.remove(incoming.syncId)
        if (existing == null) {
            recordBounded(ackedMissingDeletes, incoming.syncId, incoming.updatedAt, WearNotesProtocol.MAX_TOMBSTONES)
            return false
        }
        if (existing.deleted) return false
        repository.upsertRaw(
            existing.copy(deleted = true, updatedAt = incoming.updatedAt),
        )
        return true
    }

    private suspend fun applyUpsertLocked(
        incoming: WearNote,
        existing: Note?,
    ): Boolean {
        if (existing != null && !existing.isTextOnly()) {
            Log.status(TAG, "wear edit refused for non-text note ${incoming.syncId}")
            recordBounded(rejectedUpserts, incoming.syncId, incoming.updatedAt, WearNotesProtocol.MAX_REJECTED_OPS)
            return false
        }
        if (isTruncatedForWatch(incoming, existing)) {
            Log.status(TAG, "wear edit refused for truncated note ${incoming.syncId}")
            recordBounded(rejectedUpserts, incoming.syncId, incoming.updatedAt, WearNotesProtocol.MAX_REJECTED_OPS)
            return false
        }
        rejectedUpserts.remove(incoming.syncId)
        ackedMissingDeletes.remove(incoming.syncId)
        val base =
            existing ?: Note(
                title = incoming.title,
                content = incoming.body,
                syncId = incoming.syncId,
            )
        val edited =
            base
                .withBody(NoteBody(listOf(NoteBlock.Text(incoming.body))))
                .copy(
                    title = incoming.title.take(WearNotesProtocol.MAX_TITLE_CHARS),
                    syncId = incoming.syncId,
                    updatedAt = incoming.updatedAt,
                    deleted = false,
                )
        repository.upsertRaw(edited)
        return true
    }

    private fun isTruncatedForWatch(
        incoming: WearNote,
        existing: Note?,
    ): Boolean {
        if (incoming.bodyTruncated || incoming.titleTruncated) return true
        if (existing == null) return false
        return existing.title.length > WearNotesProtocol.MAX_TITLE_CHARS ||
            existing.content.length > WearNotesProtocol.MAX_BODY_CHARS
    }

    private fun recordBounded(
        target: LinkedHashMap<String, Long>,
        syncId: String,
        updatedAt: Long,
        maxSize: Int,
    ) {
        val merged = maxOf(target.remove(syncId) ?: Long.MIN_VALUE, updatedAt)
        target[syncId] = merged
        while (target.size > maxSize) {
            val eldest = target.keys.firstOrNull() ?: break
            target.remove(eldest)
        }
    }

    /** Phone note -> wire note: body is the plain-text content; blocks decide editability. */
    private fun Note.toWearNote(): WearNote =
        WearNote(
            syncId = syncId,
            title = title,
            body = content,
            updatedAt = updatedAt,
            deleted = deleted,
            textOnly = isTextOnly(),
        )

    private fun Note.isTextOnly(): Boolean = body().blocks.all { it is NoteBlock.Text }
}
