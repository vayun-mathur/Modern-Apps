package com.vayunmathur.notes.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.AtomicJsonFile
import com.vayunmathur.library.wearlink.notes.WearNote
import com.vayunmathur.library.wearlink.notes.WearNoteOp
import com.vayunmathur.library.wearlink.notes.WearNotesProtocol
import com.vayunmathur.library.wearlink.notes.WearNotesSnapshot
import com.vayunmathur.library.wearlink.notes.WearOpKind
import com.vayunmathur.library.wearlink.notes.isEditableOnWatch
import com.vayunmathur.library.wearlink.notes.mergeWearSnapshot
import com.vayunmathur.library.wearlink.notes.reflectedOps
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

/**
 * The watch's local truth: the last phone snapshot merged with this watch's
 * pending ops, persisted atomically as JSON in app-private storage so notes
 * read, create and edit fully offline (phone absent, process cold-started).
 * Pending ops are persisted separately and survive until a phone snapshot
 * reflects or refuses them (see [WearNotesProtocol] for the LWW policy).
 */
class WearNotesStore internal constructor(
    filesDir: File,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onFlushPending: () -> Unit,
    private val onPublishWatchState: () -> Unit,
) {
    /** Process-wide store singleton and syncId generator. */
    companion object {
        private const val TAG = "WearNotesStore"

        @Volatile
        private var instance: WearNotesStore? = null

        /** The process-wide store (bridge and UI must agree on one). */
        fun get(context: Context): WearNotesStore =
            instance ?: synchronized(this) {
                instance ?: create(context.applicationContext).also { instance = it }
            }

        private fun create(appContext: Context): WearNotesStore =
            WearNotesStore(
                filesDir = appContext.filesDir,
                onFlushPending = {
                    com.vayunmathur.notes.sync.WearLinkBridge
                        .flushPending(appContext)
                },
                onPublishWatchState = {
                    com.vayunmathur.notes.sync.WearLinkBridge
                        .publishWatchState(appContext)
                },
            )

        /** New watch-originated notes use the phone's syncId shape (32 hex chars). */
        fun newSyncId(): String = UUID.randomUUID().toString().replace("-", "")
    }

    private val snapshotFile = File(filesDir, "wear-notes-snapshot.json")
    private val pendingFile = File(filesDir, "wear-notes-pending.json")
    private val lock = Any()
    private val persistMutex = Mutex()
    private val persistScope =
        CoroutineScope(
            SupervisorJob() + ioDispatcher +
                CoroutineExceptionHandler { _, throwable ->
                    safeLog("persist coroutine failed: ${throwable.message}")
                },
        )

    private var lastSnapshot: WearNotesSnapshot = loadSnapshot()
    private val _pendingOps = MutableStateFlow(loadPending())
    private val _notes = MutableStateFlow(mergeWearSnapshot(lastSnapshot, _pendingOps.value))
    private var snapshotDirty = false
    private var pendingDirty = false

    /** Local view: phone snapshot merged with pending watch ops, recent first. */
    val notes: StateFlow<List<WearNote>> = _notes.asStateFlow()

    /** Watch-originated ops not yet reflected by a phone snapshot. */
    val pendingOps: StateFlow<List<WearNoteOp>> = _pendingOps.asStateFlow()

    /** Snapshot generation the local view is based on (for watch-state reporting). */
    val appliedGeneratedAtMillis: Long
        get() = synchronized(lock) { lastSnapshot.generatedAtMillis }

    /**
     * Applies a phone snapshot: rejects older generations, drops reflected/refused
     * ops, keeps winning pending ones, and persists atomically off the Main thread.
     * Returns true when the snapshot was accepted.
     */
    fun setSnapshot(snapshot: WearNotesSnapshot): Boolean {
        var accepted = false
        var persistPending = false
        synchronized(lock) {
            if (snapshot.generatedAtMillis < lastSnapshot.generatedAtMillis) {
                safeLog("ignoring older snapshot ${snapshot.generatedAtMillis} < ${lastSnapshot.generatedAtMillis}")
            } else {
                accepted = true
                lastSnapshot = snapshot
                val currentPending = _pendingOps.value
                val reflected = reflectedOps(snapshot, currentPending)
                if (reflected.isNotEmpty()) {
                    _pendingOps.value = currentPending - reflected.toSet()
                    persistPending = true
                }
                _notes.value = mergeWearSnapshot(snapshot, _pendingOps.value)
                snapshotDirty = true
                if (persistPending) pendingDirty = true
            }
        }
        if (!accepted) return false
        schedulePersist()
        onPublishWatchState()
        return true
    }

    /** Creates a note locally and queues its op; visible immediately, pending until reflected. */
    fun createNote(
        title: String,
        body: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): WearNote {
        val note =
            WearNote(
                syncId = newSyncId(),
                title = normalizeField(title, WearNotesProtocol.MAX_TITLE_CHARS),
                body = normalizeField(body, WearNotesProtocol.MAX_BODY_CHARS),
                updatedAt = nowMillis,
            )
        queue(WearNoteOp(WearOpKind.UPSERT, note))
        return note
    }

    /**
     * Edits a text-only, non-truncated note locally and queues its op. The stamp
     * is `max(now, edited.updatedAt + 1)` so it beats the version it derives from
     * under LWW even with a skewed watch clock. Null when the note is missing,
     * rich, or truncated (the UI offers no edit there either).
     */
    fun editNote(
        syncId: String,
        title: String,
        body: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): WearNote? {
        val edited =
            synchronized(lock) {
                val current = _notes.value.firstOrNull { it.syncId == syncId } ?: return null
                if (!current.isEditableOnWatch()) return null
                val updated =
                    current.copy(
                        title = normalizeField(title, WearNotesProtocol.MAX_TITLE_CHARS),
                        body = normalizeField(body, WearNotesProtocol.MAX_BODY_CHARS),
                        bodyTruncated = false,
                        titleTruncated = false,
                        updatedAt = maxOf(nowMillis, current.updatedAt + 1),
                    )
                queueLocked(WearNoteOp(WearOpKind.UPSERT, updated))
                updated
            }
        schedulePersist()
        onFlushPending()
        return edited
    }

    /** Deletes any note locally (tombstone op) and queues it; the note hides immediately. */
    fun deleteNote(
        syncId: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val queued =
            synchronized(lock) {
                val current = _notes.value.firstOrNull { it.syncId == syncId } ?: return false
                queueLocked(
                    WearNoteOp(
                        WearOpKind.DELETE,
                        current.copy(deleted = true, updatedAt = maxOf(nowMillis, current.updatedAt + 1)),
                    ),
                )
                true
            }
        if (!queued) return false
        schedulePersist()
        onFlushPending()
        return true
    }

    private fun queue(op: WearNoteOp) {
        synchronized(lock) {
            queueLocked(op)
        }
        schedulePersist()
        onFlushPending()
    }

    private fun queueLocked(op: WearNoteOp) {
        // One pending op per note: a newer local change supersedes the older one.
        _pendingOps.value = _pendingOps.value.filter { it.note.syncId != op.note.syncId } + op
        pendingDirty = true
        _notes.value = mergeWearSnapshot(lastSnapshot, _pendingOps.value)
    }

    private fun normalizeField(
        raw: String,
        maxChars: Int,
    ): String = raw.trim().take(maxChars).trim()

    private fun schedulePersist() {
        persistScope.launch { flushDirtyToDisk() }
    }

    /** Flushes any queued disk writes synchronously; intended for unit tests. */
    internal suspend fun awaitPersisted() {
        flushDirtyToDisk()
    }

    private suspend fun flushDirtyToDisk() {
        persistMutex.withLock {
            while (true) {
                val snapshotToWrite: WearNotesSnapshot?
                val pendingToWrite: List<WearNoteOp>?
                synchronized(lock) {
                    snapshotToWrite = if (snapshotDirty) lastSnapshot else null
                    pendingToWrite = if (pendingDirty) _pendingOps.value else null
                    snapshotDirty = false
                    pendingDirty = false
                }
                if (snapshotToWrite == null && pendingToWrite == null) break
                if (snapshotToWrite != null) {
                    val encoded = WearNotesProtocol.json.encodeToString(snapshotToWrite)
                    if (!AtomicJsonFile.writeTextAtomic(snapshotFile, encoded)) {
                        safeLog("persist snapshot failed")
                    }
                }
                if (pendingToWrite != null) {
                    val encoded = WearNotesProtocol.json.encodeToString(pendingToWrite)
                    if (!AtomicJsonFile.writeTextAtomic(pendingFile, encoded)) {
                        safeLog("persist pending ops failed")
                    }
                }
            }
        }
    }

    /** Cancels background persistence coroutines; intended for disposable/test instances. */
    internal fun close() {
        persistScope.cancel()
    }

    private fun loadSnapshot(): WearNotesSnapshot {
        if (!snapshotFile.exists()) return WearNotesSnapshot()
        return runCatching {
            WearNotesProtocol.json.decodeFromString<WearNotesSnapshot>(snapshotFile.readText())
        }.onFailure {
            safeLog("corrupt snapshot file, resetting to empty: ${it.message}")
        }.getOrDefault(WearNotesSnapshot())
    }

    private fun loadPending(): List<WearNoteOp> {
        if (!pendingFile.exists()) return emptyList()
        return runCatching {
            WearNotesProtocol.json.decodeFromString<List<WearNoteOp>>(pendingFile.readText())
        }.onFailure {
            safeLog("corrupt pending ops file, resetting to empty: ${it.message}")
        }.getOrDefault(emptyList())
    }

    private fun safeLog(message: String) {
        runCatching { Log.status(TAG, message) }
    }
}
