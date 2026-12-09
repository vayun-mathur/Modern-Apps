package com.vayunmathur.communicate.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol
import com.vayunmathur.library.wearlink.communicate.WearCommunicateSnapshot
import com.vayunmathur.library.wearlink.communicate.WearIncomingCall
import com.vayunmathur.library.wearlink.communicate.WearMessage
import com.vayunmathur.library.wearlink.communicate.WearNewMessageAlert
import com.vayunmathur.library.wearlink.communicate.WearOpKind
import com.vayunmathur.library.wearlink.communicate.WearOpResult
import com.vayunmathur.library.wearlink.communicate.WearThread
import com.vayunmathur.library.wearlink.communicate.WearThreadPage
import com.vayunmathur.library.wearlink.communicate.WearVoicemail
import com.vayunmathur.library.wearlink.communicate.mergeWearThreadPage
import com.vayunmathur.library.wearlink.communicate.pendingAfterResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID

/** Cached pages for one thread, persisted so threads read fully offline. */
@Serializable
data class WearThreadCache(
    val messages: List<WearMessage> = emptyList(),
    val hasMore: Boolean = false,
    val oldestTimestampMillis: Long = 0L,
    val oldestMessageKey: String = "",
    val truncated: Boolean = false,
)

/**
 * The watch's local truth: the last phone snapshot, paged thread caches,
 * and pending ops, persisted atomically as JSON in app-private storage off
 * the Main thread. All state mutations are serialized under [stateLock].
 * An op stays pending (persisted, resent on reconnect) until the phone's
 * op-result says it succeeded or failed terminally — the UI never claims
 * the phone did something before that verdict.
 */
class WearCommunicateStore internal constructor(
    filesDir: File,
    private val onPublishWatchState: () -> Unit,
    private val onFlushPending: () -> Unit,
    persistDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {

    companion object {
        private const val TAG = "WearCommunicateStore"

        @Volatile
        private var instance: WearCommunicateStore? = null

        fun get(context: Context): WearCommunicateStore = instance ?: synchronized(this) {
            val appContext = context.applicationContext
            instance ?: WearCommunicateStore(
                filesDir = appContext.filesDir,
                onPublishWatchState = {
                    com.vayunmathur.communicate.sync.WearLinkBridge.publishWatchState(appContext)
                },
                onFlushPending = {
                    com.vayunmathur.communicate.sync.WearLinkBridge.flushPending(appContext)
                },
            ).also { instance = it }
        }
    }

    private val stateLock = Any()
    private val persistLock = Any()
    private val persistScope = CoroutineScope(SupervisorJob() + persistDispatcher)

    private val snapshotFile = File(filesDir, "wear-communicate-snapshot.json")
    private val pagesFile = File(filesDir, "wear-communicate-pages.json")
    private val pendingFile = File(filesDir, "wear-communicate-pending.json")

    private val _snapshot = MutableStateFlow(loadSnapshot())
    val snapshot: StateFlow<WearCommunicateSnapshot> = _snapshot.asStateFlow()

    private val _pages = MutableStateFlow(loadPages())
    val pages: StateFlow<Map<String, WearThreadCache>> = _pages.asStateFlow()

    private val _pendingOps = MutableStateFlow(loadPending())
    val pendingOps: StateFlow<List<WearCommOp>> = _pendingOps.asStateFlow()

    private val _incomingCall = MutableStateFlow<WearIncomingCall?>(null)
    val incomingCall: StateFlow<WearIncomingCall?> = _incomingCall.asStateFlow()

    private val _lastAlert = MutableStateFlow<WearNewMessageAlert?>(null)
    val lastAlert: StateFlow<WearNewMessageAlert?> = _lastAlert.asStateFlow()

    val appliedGeneratedAtMillis: Long
        get() = synchronized(stateLock) { _snapshot.value.generatedAtMillis }

    fun setSnapshot(snapshot: WearCommunicateSnapshot) {
        var pagesChanged = false
        synchronized(stateLock) {
            if (snapshot.generatedAtMillis < _snapshot.value.generatedAtMillis) return
            _snapshot.value = snapshot
            // Evict cached pages for deleted/removed threads and newly disappearing/excluded threads.
            val allowedKeys = snapshot.threads
                .filterNot { it.contentExcluded || it.disappearing }
                .mapTo(HashSet()) { it.key }
            val currentPages = _pages.value
            val filteredPages = currentPages.filterKeys { it in allowedKeys }
            if (filteredPages.size != currentPages.size) {
                _pages.value = filteredPages
                pagesChanged = true
            }
            val currentAlert = _lastAlert.value
            if (currentAlert != null && currentAlert.threadKey !in allowedKeys) {
                _lastAlert.value = null
            }
        }
        persistLatestSnapshot()
        if (pagesChanged) persistLatestPages()
        onPublishWatchState()
    }

    /** Merges one arrived page into the thread cache (evicting the least recent threads). */
    fun setThreadPage(page: WearThreadPage) {
        var pagesChanged = false
        synchronized(stateLock) {
            val thread = _snapshot.value.threads.firstOrNull { it.key == page.threadKey }
            if (thread != null && (thread.contentExcluded || thread.disappearing)) {
                if (page.threadKey in _pages.value) {
                    _pages.value = _pages.value - page.threadKey
                    pagesChanged = true
                }
            } else {
                val current = LinkedHashMap(_pages.value)
                val existing = current.remove(page.threadKey) ?: WearThreadCache()
                current[page.threadKey] = mergeWearThreadCache(existing, page)
                // Bound the cache: keep the most recently paged threads.
                val capped = if (current.size <= WearCommunicateProtocol.MAX_CACHED_THREADS) {
                    current.toMap()
                } else {
                    current.entries.toList().takeLast(WearCommunicateProtocol.MAX_CACHED_THREADS)
                        .associate { it.key to it.value }
                }
                _pages.value = capped
                pagesChanged = true
            }
        }
        if (pagesChanged) persistLatestPages()
    }

    fun setIncomingCall(call: WearIncomingCall?) {
        synchronized(stateLock) {
            _incomingCall.value = incomingCallAfterUpdate(_incomingCall.value, call)
        }
    }

    fun setAlert(alert: WearNewMessageAlert) {
        synchronized(stateLock) {
            _lastAlert.value = alert
        }
    }

    fun clearAlert() {
        synchronized(stateLock) {
            _lastAlert.value = null
        }
    }

    /** Applies a phone verdict: success or terminal failure drops the op; transient failure keeps it pending. */
    fun applyOpResult(result: WearOpResult) {
        var pendingChanged = false
        synchronized(stateLock) {
            // Resolve the call to dismiss against the pre-verdict pending list:
            // only the DeclineCall op that targeted the shown call clears it.
            _incomingCall.value = incomingCallAfterResult(_incomingCall.value, _pendingOps.value, result)
            val updated = pendingAfterResult(_pendingOps.value, result)
            if (updated != _pendingOps.value) {
                _pendingOps.value = updated
                pendingChanged = true
            }
        }
        if (pendingChanged) persistLatestPending()
    }

    fun queueReply(thread: WearThread, body: String): WearCommOp? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null
        return queue(
            WearCommOp(
                opId = UUID.randomUUID().toString(),
                kind = WearOpKind.QuickReply,
                threadKey = thread.key,
                line = thread.line,
                threadId = thread.threadId,
                remoteId = thread.remoteId,
                address = thread.address,
                subscriptionId = thread.subscriptionId,
                participants = thread.participants,
                body = trimmed.take(WearCommunicateProtocol.MAX_REPLY_CHARS),
            ),
        )
    }

    fun queueMarkRead(thread: WearThread): WearCommOp = queue(
        WearCommOp(
            opId = UUID.randomUUID().toString(),
            kind = WearOpKind.MarkRead,
            threadKey = thread.key,
            line = thread.line,
            threadId = thread.threadId,
            remoteId = thread.remoteId,
            address = thread.address,
        ),
    )

    fun queueDeleteThread(thread: WearThread): WearCommOp {
        val op = WearCommOp(
            opId = UUID.randomUUID().toString(),
            kind = WearOpKind.DeleteThread,
            threadKey = thread.key,
            line = thread.line,
            threadId = thread.threadId,
            remoteId = thread.remoteId,
            address = thread.address,
            subscriptionId = thread.subscriptionId,
            participants = thread.participants,
        )
        var pagesChanged = false
        synchronized(stateLock) {
            if (thread.key in _pages.value) {
                _pages.value = _pages.value - thread.key
                pagesChanged = true
            }
            if (_lastAlert.value?.threadKey == thread.key) {
                _lastAlert.value = null
            }
            _pendingOps.value = _pendingOps.value + op
        }
        if (pagesChanged) persistLatestPages()
        persistLatestPending()
        onFlushPending()
        return op
    }

    fun queueMarkVoicemailRead(voicemail: WearVoicemail): WearCommOp = queue(
        WearCommOp(
            opId = UUID.randomUUID().toString(),
            kind = WearOpKind.MarkVoicemailRead,
            line = voicemail.line,
            targetKey = voicemail.key,
        ),
    )

    fun queueDeclineCall(call: WearIncomingCall): WearCommOp = queue(
        WearCommOp(
            opId = UUID.randomUUID().toString(),
            kind = WearOpKind.DeclineCall,
            line = call.line,
            targetKey = call.callKey,
            callId = call.callId,
        ),
    )

    private fun queue(op: WearCommOp): WearCommOp {
        synchronized(stateLock) {
            _pendingOps.value = _pendingOps.value + op
        }
        persistLatestPending()
        onFlushPending()
        return op
    }

    private fun loadSnapshot(): WearCommunicateSnapshot = runCatching {
        WearCommunicateProtocol.json.decodeFromString<WearCommunicateSnapshot>(snapshotFile.readText())
    }.getOrDefault(WearCommunicateSnapshot())

    private fun loadPages(): Map<String, WearThreadCache> = runCatching {
        WearCommunicateProtocol.json.decodeFromString<Map<String, WearThreadCache>>(pagesFile.readText())
    }.getOrDefault(emptyMap())

    private fun loadPending(): List<WearCommOp> = runCatching {
        WearCommunicateProtocol.json.decodeFromString<List<WearCommOp>>(pendingFile.readText())
    }.getOrDefault(emptyList())

    private fun persistLatestSnapshot() {
        persistScope.launch {
            synchronized(persistLock) {
                val text = synchronized(stateLock) {
                    WearCommunicateProtocol.json.encodeToString(_snapshot.value)
                }
                runCatching { writeTextAtomically(snapshotFile, text) }
                    .onFailure { Log.status(TAG, "persist ${snapshotFile.name} failed: ${it.message}") }
            }
        }
    }

    private fun persistLatestPages() {
        persistScope.launch {
            synchronized(persistLock) {
                val text = synchronized(stateLock) {
                    WearCommunicateProtocol.json.encodeToString(_pages.value)
                }
                runCatching { writeTextAtomically(pagesFile, text) }
                    .onFailure { Log.status(TAG, "persist ${pagesFile.name} failed: ${it.message}") }
            }
        }
    }

    private fun persistLatestPending() {
        persistScope.launch {
            synchronized(persistLock) {
                val text = synchronized(stateLock) {
                    WearCommunicateProtocol.json.encodeToString(_pendingOps.value)
                }
                runCatching { writeTextAtomically(pendingFile, text) }
                    .onFailure { Log.status(TAG, "persist ${pendingFile.name} failed: ${it.message}") }
            }
        }
    }
}

/** Writes [text] to a sibling `.tmp` file and atomically renames it into [file]. */
internal fun writeTextAtomically(file: File, text: String) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, "${file.name}.tmp")
    tmp.writeText(text)
    if (!tmp.renameTo(file)) {
        file.delete()
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }
}

/**
 * Merges a received [page] into [existing], preserving the older cursor and
 * `hasMore` state across page-0 refreshes, and capping `hasMore` honestly once
 * the per-thread offline message cap is reached so "Load older" never fetches
 * messages that would immediately be discarded.
 */
internal fun mergeWearThreadCache(existing: WearThreadCache, page: WearThreadPage): WearThreadCache {
    val merged = mergeWearThreadPage(existing.messages, page)
    val pageReachesOrPredatesExisting = when {
        existing.messages.isEmpty() || existing.oldestTimestampMillis <= 0L -> true
        page.messages.isEmpty() -> !page.hasMore
        else -> page.oldestTimestampMillis < existing.oldestTimestampMillis ||
            (
                page.oldestTimestampMillis == existing.oldestTimestampMillis &&
                    (existing.oldestMessageKey.isEmpty() || page.oldestMessageKey <= existing.oldestMessageKey)
                )
    }
    val rawHasMore = if (pageReachesOrPredatesExisting) page.hasMore else existing.hasMore
    val atCap = merged.size >= WearCommunicateProtocol.MAX_CACHED_MESSAGES_PER_THREAD
    val oldest = merged.firstOrNull()
    val oldestTs = when {
        oldest != null -> oldest.timestampMillis
        existing.oldestTimestampMillis > 0L && page.oldestTimestampMillis > 0L ->
            minOf(existing.oldestTimestampMillis, page.oldestTimestampMillis)
        existing.oldestTimestampMillis > 0L -> existing.oldestTimestampMillis
        else -> page.oldestTimestampMillis
    }
    val oldestKey = oldest?.messageKey ?: existing.oldestMessageKey.ifEmpty { page.oldestMessageKey }
    return WearThreadCache(
        messages = merged,
        hasMore = if (atCap) false else rawHasMore,
        oldestTimestampMillis = oldestTs,
        oldestMessageKey = oldestKey,
        truncated = existing.truncated || (atCap && rawHasMore),
    )
}

/**
 * Updates the watch's incoming-call state from a phone alert or clear message.
 * A clear (`incoming == null`, `!incoming.active`, or blank `callKey`) dismisses
 * the overlay unless it carries a specific [WearIncomingCall.callId] that does
 * not match a newer ringing call.
 */
internal fun incomingCallAfterUpdate(
    current: WearIncomingCall?,
    incoming: WearIncomingCall?,
): WearIncomingCall? {
    if (incoming == null) return null
    if (!incoming.active || incoming.callKey.isBlank()) {
        if (current == null) return null
        if (incoming.callId.isNotBlank() &&
            current.callId.isNotBlank() &&
            incoming.callId != current.callId
        ) {
            return current
        }
        return null
    }
    return incoming
}

/**
 * Incoming call after a phone [result]: only a success (or terminal) verdict for
 * the pending DeclineCall op that targets the currently shown call clears it.
 * A verdict for an earlier call (or an unknown/mismatched op) must not dismiss
 * a newer incoming call that arrived while the verdict was in flight; both
 * targetKey and per-call callId (when present) must match.
 */
internal fun incomingCallAfterResult(
    current: WearIncomingCall?,
    pending: List<WearCommOp>,
    result: WearOpResult,
): WearIncomingCall? {
    if (current == null || result.kind != WearOpKind.DeclineCall) return current
    if (!result.success && !result.terminal) return current
    val op = pending.firstOrNull { it.opId == result.opId } ?: return current
    if (op.kind != WearOpKind.DeclineCall) return current
    if (op.targetKey != current.callKey) return current
    if (op.callId.isNotBlank() && current.callId.isNotBlank() && op.callId != current.callId) {
        return current
    }
    return null
}
