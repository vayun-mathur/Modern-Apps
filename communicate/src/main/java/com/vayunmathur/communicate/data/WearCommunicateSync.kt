package com.vayunmathur.communicate.data

import android.Manifest
import android.content.Context
import com.vayunmathur.communicate.data.call.InAppCallPhase
import com.vayunmathur.communicate.data.call.InAppCallRegistry
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceParser
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.communicate.WearCommLine
import com.vayunmathur.library.wearlink.communicate.WearCommOp
import com.vayunmathur.library.wearlink.communicate.WearCommWatchState
import com.vayunmathur.library.wearlink.communicate.WearCommunicateProtocol
import com.vayunmathur.library.wearlink.communicate.WearIncomingCall
import com.vayunmathur.library.wearlink.communicate.WearMessage
import com.vayunmathur.library.wearlink.communicate.WearOpResult
import com.vayunmathur.library.wearlink.communicate.WearThread
import com.vayunmathur.library.wearlink.communicate.WearThreadRequest
import com.vayunmathur.library.wearlink.communicate.buildWearCommunicateSnapshot
import com.vayunmathur.library.wearlink.communicate.buildWearNewMessageAlert
import com.vayunmathur.library.wearlink.communicate.buildWearThreadPage
import com.vayunmathur.library.wearlink.communicate.wearThreadKey
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Phone-side wear status; absence of a watch is a normal state, never an error. */
data class WearCommunicateSyncState(
    val companionPresent: Boolean = false,
    val lastPublishedAtMillis: Long? = null,
    val lastPublishedThreadCount: Int = 0,
    val lastWatchPendingOps: Int = 0,
)

/**
 * Phone side of the Communicate wear companion over the Watch conduit
 * client (:library:wearlink `WearLinkClientNode`: a Messenger binding to
 * the Watch app's conduit service, not an RFCOMM link this app owns):
 * bounded snapshot data item, thread pages and small alerts as messages,
 * watch ops executed here against [CommunicateRepository]. Repository
 * access and decryption stay on the phone; see [WearCommunicateProtocol]
 * for caps and privacy choices. Delivery is app-lifecycle-bound (no
 * Play-services wakeup): the watch keeps ops pending and resends on the
 * next live session, and the snapshot republishes on conduit Connected.
 * With the Watch app absent the node reports `NotInstalled`/`Unavailable`
 * and the sync stays idle.
 */
class WearCommunicateSync private constructor(context: Context) {

    companion object {
        private const val TAG = "WearCommunicateSync"
        private const val SYNC_TRIGGER_CONNECT_TIMEOUT_MS = 6_000L

        @Volatile
        private var instance: WearCommunicateSync? = null

        fun get(context: Context): WearCommunicateSync = instance ?: synchronized(this) {
            instance ?: WearCommunicateSync(context.applicationContext).also { instance = it }
        }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(WearCommunicateSyncState())
    val state: StateFlow<WearCommunicateSyncState> = _state.asStateFlow()

    private val callLock = Any()
    private var lastThreadsByKey: Map<String, WearThread> = emptyMap()
    private var activeIncomingCallKey: String? = null
    private var activeIncomingCallId: String? = null
    private val opDeduplicator = WearOpDeduplicator()

    private val handler = object : WearOpHandler {
        override suspend fun quickReply(op: WearCommOp, body: String): WearOpOutcome {
            if (op.line == WearCommLine.GoogleVoice) {
                // Google Voice sends require an Activity for WebView bot-defense token minting,
                // which cannot run from background sync; classify terminal so pendingOps won't wedge.
                return WearOpOutcome.TerminalFailure
            }
            if (op.line == WearCommLine.Sim && !appContext.hasPermission(Manifest.permission.SEND_SMS)) {
                // Never fall through to sendSimSms's foreground openSmsComposer fallback (BAL-blocked
                // from background and would falsely report true).
                return WearOpOutcome.TerminalFailure
            }
            val choice: LineChoice = when (op.line) {
                WearCommLine.Sim -> LineChoice.Sim(op.subscriptionId ?: -1, "SIM")
                WearCommLine.GoogleVoice -> LineChoice.GoogleVoice
                WearCommLine.WhatsApp -> LineChoice.WhatsApp
                WearCommLine.Signal -> LineChoice.Signal
                WearCommLine.Rcs -> LineChoice.Rcs
            }
            val lineThreads = when (op.line) {
                WearCommLine.Sim -> CommunicateRepository.loadSmsThreads(appContext)
                WearCommLine.WhatsApp -> CommunicateRepository.loadWhatsAppThreads(appContext)
                WearCommLine.Signal -> CommunicateRepository.loadSignalThreads(appContext)
                WearCommLine.Rcs -> CommunicateRepository.loadRcsThreads(appContext)
                WearCommLine.GoogleVoice -> emptyList()
            }
            val fullParticipants = resolveFullParticipants(op, lineThreads)
            val sent = CommunicateRepository.sendMessage(
                appContext,
                choice,
                op.address,
                body,
                threadRemoteId = op.remoteId,
                participants = fullParticipants,
            )
            return if (sent) WearOpOutcome.Success else WearOpOutcome.RetryableFailure
        }

        override suspend fun markRead(op: WearCommOp): WearOpOutcome = runCatching {
            when (op.line) {
                WearCommLine.Sim -> {
                    if (!appContext.hasPermission(Manifest.permission.READ_SMS)) {
                        return@runCatching WearOpOutcome.TerminalFailure
                    }
                    if (CommunicateRepository.markSimThreadRead(appContext, op.threadId)) {
                        return@runCatching WearOpOutcome.Success
                    }
                    // Idempotent: if already read or deleted, report success so the watch clears the op.
                    val existing = CommunicateRepository.loadSmsThreads(appContext)
                        .firstOrNull { it.threadId == op.threadId }
                    if (existing == null || existing.unreadCount == 0) {
                        WearOpOutcome.Success
                    } else {
                        WearOpOutcome.RetryableFailure
                    }
                }
                WearCommLine.GoogleVoice -> {
                    val remoteId = op.remoteId ?: return@runCatching WearOpOutcome.TerminalFailure
                    val ok = CommunicateRepository.updateGoogleVoiceThread(
                        appContext,
                        remoteId,
                        GoogleVoiceParser.ThreadAction.MarkRead,
                    )
                    if (ok) WearOpOutcome.Success else WearOpOutcome.RetryableFailure
                }
                WearCommLine.WhatsApp -> {
                    CommunicateRepository.markWhatsAppRead(appContext, op.remoteId, op.address, null)
                    WearOpOutcome.Success
                }
                WearCommLine.Signal -> {
                    CommunicateRepository.markSignalRead(appContext, op.remoteId, op.address, null)
                    WearOpOutcome.Success
                }
                WearCommLine.Rcs -> {
                    CommunicateRepository.markRcsRead(appContext, op.remoteId, op.address)
                    WearOpOutcome.Success
                }
            }
        }.getOrDefault(WearOpOutcome.RetryableFailure)

        override suspend fun markVoicemailRead(op: WearCommOp): WearOpOutcome {
            val entry = CommunicateRepository.loadVoicemailsMerged(appContext)
                .firstOrNull { wearVoicemailKey(it) == op.targetKey }
                // Idempotent: already deleted on phone.
                ?: return WearOpOutcome.Success
            if (entry.isRead) return WearOpOutcome.Success
            if (entry.line != CommunicateLine.GoogleVoice &&
                !appContext.hasPermission(Manifest.permission.WRITE_CALL_LOG)
            ) {
                return WearOpOutcome.TerminalFailure
            }
            if (CommunicateRepository.markVoicemailEntryRead(appContext, entry)) {
                return WearOpOutcome.Success
            }
            val after = CommunicateRepository.loadVoicemailsMerged(appContext)
                .firstOrNull { wearVoicemailKey(it) == op.targetKey }
            return if (after == null || after.isRead) {
                WearOpOutcome.Success
            } else {
                WearOpOutcome.RetryableFailure
            }
        }

        override suspend fun deleteThread(op: WearCommOp): WearOpOutcome = runCatching {
            if (op.line == WearCommLine.GoogleVoice && op.remoteId.isNullOrBlank()) {
                return@runCatching WearOpOutcome.TerminalFailure
            }
            val line = CommunicateLine.valueOf(op.line.name)
            val deleted = CommunicateRepository.deleteConversation(
                appContext,
                SmsThread(
                    threadId = op.threadId,
                    address = op.address,
                    displayName = null,
                    snippet = "",
                    timestampMillis = 0L,
                    unreadCount = 0,
                    line = line,
                    remoteId = op.remoteId,
                    subscriptionId = op.subscriptionId,
                ),
            )
            if (deleted) WearOpOutcome.Success else WearOpOutcome.RetryableFailure
        }.getOrDefault(WearOpOutcome.RetryableFailure)

        override suspend fun declineCall(op: WearCommOp): WearOpOutcome {
            val call = InAppCallRegistry.state.value
            if (call.phase != InAppCallPhase.Incoming) return WearOpOutcome.TerminalFailure
            val currentKey = wearCallKey(call.line, call.peerId)
            val currentCallId = synchronized(callLock) { activeIncomingCallId }
            if (!matchesIncomingCall(op, currentKey, currentCallId)) {
                return WearOpOutcome.TerminalFailure
            }
            InAppCallRegistry.reject(source = "wear")
            return WearOpOutcome.Success
        }
    }

    private val listener = object : WearLinkListener {
        override fun onData(path: String, body: ByteArray) {
            if (path != WearCommunicateProtocol.WATCH_STATE_PATH) return
            val watchState = runCatching {
                WearCommunicateProtocol.json.decodeFromString<WearCommWatchState>(body.decodeToString())
            }.getOrNull() ?: return
            _state.update { it.copy(lastWatchPendingOps = watchState.pendingOps) }
        }

        override fun onMessage(path: String, body: ByteArray) {
            if (path.endsWith("/open-on-phone")) {
                OpenOnPhoneLauncher.launch(
                    appContext,
                    com.vayunmathur.communicate.MainActivity::class.java,
                    body.decodeToString(),
                )
                return
            }
            when (path) {
                WearCommunicateProtocol.REQUEST_SYNC_PATH -> scope.launch { publishSnapshot() }
                WearCommunicateProtocol.REQUEST_THREAD_PATH -> {
                    val request = runCatching {
                        WearCommunicateProtocol.json.decodeFromString<WearThreadRequest>(body.decodeToString())
                    }.getOrNull() ?: return
                    scope.launch { publishThreadPage(request) }
                }
                WearCommunicateProtocol.OP_PATH -> {
                    val op = runCatching {
                        WearCommunicateProtocol.json.decodeFromString<WearCommOp>(body.decodeToString())
                    }.getOrNull()
                    if (op == null) {
                        Log.status(TAG, "ignoring malformed wear op")
                        return
                    }
                    scope.launch {
                        val result = opDeduplicator.run(op) {
                            runCatching { executeWearCommOp(op, handler) }
                                .getOrElse { WearOpResult(op.opId, op.kind, success = false, terminal = false) }
                        }
                        node.sendMessage(
                            WearCommunicateProtocol.OP_RESULT_PATH,
                            WearCommunicateProtocol.json.encodeToString(result).encodeToByteArray(),
                        )
                        if (result.success) publishSnapshot()
                    }
                }
            }
        }
    }

    // Conduit appId = first path segment of the communicate paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node: WearLinkClientNode = WearLinkClientNode(
        appContext,
        ConduitProtocol.routeKey(WearCommunicateProtocol.SNAPSHOT_PATH),
        listener,
    )
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            node.state.collect { linkState ->
                val present = linkState is WearLinkState.Connected
                val wasPresent = _state.value.companionPresent
                _state.update { it.copy(companionPresent = present) }
                if (present && !wasPresent) publishSnapshot()
            }
        }
        // Incoming-call alerts: only decline crosses back (no answer-on-watch).
        // Leaving Incoming sends an explicit active=false clear so the watch
        // dismisses its overlay immediately when answered/missed/ended on phone.
        scope.launch {
            InAppCallRegistry.state.collect { call ->
                val incomingPayload: WearIncomingCall? = synchronized(callLock) {
                    if (call.phase == InAppCallPhase.Incoming) {
                        val key = wearCallKey(call.line, call.peerId)
                        if (key != activeIncomingCallKey) {
                            val callId = UUID.randomUUID().toString()
                            activeIncomingCallKey = key
                            activeIncomingCallId = callId
                            WearIncomingCall(
                                callKey = key,
                                displayName = call.peerName,
                                line = call.line?.toWearLine() ?: WearCommLine.Sim,
                                isVideo = call.isVideo,
                                timestampMillis = System.currentTimeMillis(),
                                active = true,
                                callId = callId,
                            )
                        } else {
                            null
                        }
                    } else if (activeIncomingCallKey != null) {
                        val endedKey = activeIncomingCallKey.orEmpty()
                        val endedCallId = activeIncomingCallId.orEmpty()
                        activeIncomingCallKey = null
                        activeIncomingCallId = null
                        WearIncomingCall(
                            callKey = endedKey,
                            active = false,
                            callId = endedCallId,
                            timestampMillis = System.currentTimeMillis(),
                        )
                    } else {
                        null
                    }
                }
                if (incomingPayload != null) {
                    node.sendMessage(
                        WearCommunicateProtocol.INCOMING_CALL_PATH,
                        WearCommunicateProtocol.json.encodeToString(incomingPayload).encodeToByteArray(),
                    )
                }
            }
        }
        node.start()
    }

    fun syncNow() {
        scope.launch { publishSnapshot() }
    }

    /** Test seam for exercising the real op handler + deduplicator directly. */
    internal suspend fun executeOpForTest(op: WearCommOp): WearOpResult = opDeduplicator.run(op) {
        executeWearCommOp(op, handler)
    }

    /**
     * Starts the conduit client if needed, awaits binding/connection up to
     * [timeoutMillis], and publishes the snapshot directly inside the caller's
     * coroutine so [com.vayunmathur.communicate.sync.ConduitSyncTriggerReceiver]
     * completes before `pending.finish()`.
     */
    suspend fun syncNowSuspending(timeoutMillis: Long = SYNC_TRIGGER_CONNECT_TIMEOUT_MS): Boolean {
        start()
        val observed = withTimeoutOrNull(timeoutMillis) {
            node.state.first { linkState ->
                linkState is WearLinkState.Connected ||
                    linkState is WearLinkState.NotInstalled ||
                    linkState is WearLinkState.Unavailable
            }
        } ?: node.state.value
        if (observed is WearLinkState.NotInstalled ||
            observed is WearLinkState.Unavailable ||
            observed is WearLinkState.Stopped
        ) {
            return false
        }
        return publishSnapshot()
    }

    /** Builds the bounded snapshot from the merged repository and publishes it. */
    suspend fun publishSnapshot(): Boolean {
        val threads = CommunicateRepository.loadSmsThreadsMerged(appContext)
        val wearThreads = threads.map { thread ->
            thread.toWearThread(isDisappearing(thread))
        }
        val snapshot = buildWearCommunicateSnapshot(
            threads = wearThreads,
            calls = CommunicateRepository.loadCallLogsMerged(appContext).map { it.toWearCall() },
            voicemails = CommunicateRepository.loadVoicemailsMerged(appContext)
                .map { it.toWearVoicemail() },
            generatedAtMillis = System.currentTimeMillis(),
        )
        // Small new-message alerts for threads that advanced or newly appeared since the last snapshot.
        for (thread in threadsWithNewMessages(lastThreadsByKey, snapshot.threads)) {
            node.sendMessage(
                WearCommunicateProtocol.NEW_MESSAGE_PATH,
                WearCommunicateProtocol.json.encodeToString(
                    buildWearNewMessageAlert(thread, thread.timestampMillis),
                ).encodeToByteArray(),
            )
        }
        lastThreadsByKey = snapshot.threads.associateBy { it.key }
        val sent = node.putData(
            WearCommunicateProtocol.SNAPSHOT_PATH,
            WearCommunicateProtocol.json.encodeToString(snapshot).encodeToByteArray(),
        )
        if (sent) {
            _state.update {
                it.copy(
                    lastPublishedAtMillis = snapshot.generatedAtMillis,
                    lastPublishedThreadCount = snapshot.threads.size,
                )
            }
        } else {
            Log.status(TAG, "publish snapshot not delivered (conduit link not connected)")
        }
        return sent
    }

    /** Answers one thread-page request with a message carrying that page only. */
    suspend fun publishThreadPage(request: WearThreadRequest) {
        val thread = CommunicateRepository.loadSmsThreadsMerged(appContext)
            .firstOrNull { wearThreadKey(it.line.toWearLine(), it.remoteId, it.threadId) == request.threadKey }
            ?: return
        val disappearing = isDisappearing(thread)
        val messages = CommunicateRepository.loadSmsMessagesMerged(appContext, thread)
            .map { it.toWearMessage(thread, disappearing) }
        val page = buildWearThreadPage(
            threadKey = request.threadKey,
            messages = messages,
            beforeTimestampMillis = request.beforeTimestampMillis,
            generatedAtMillis = System.currentTimeMillis(),
            beforeMessageKey = request.beforeMessageKey,
        )
        node.sendMessage(
            WearCommunicateProtocol.THREAD_PAGE_PATH,
            WearCommunicateProtocol.json.encodeToString(page).encodeToByteArray(),
            requireAck = true,
        )
    }

    /** WhatsApp is the line whose unified cache knows its disappearing timer today. */
    private suspend fun isDisappearing(thread: SmsThread): Boolean {
        if (thread.line != CommunicateLine.WhatsApp) return false
        return whatsAppThreadDisappearing(appContext, thread.remoteId)
    }

    private fun SmsThread.toWearThread(disappearing: Boolean): WearThread = WearThread(
        key = wearThreadKey(line.toWearLine(), remoteId, threadId),
        threadId = threadId,
        line = line.toWearLine(),
        address = address,
        remoteId = remoteId,
        subscriptionId = subscriptionId,
        displayName = displayName ?: groupTitle ?: address,
        snippet = snippet,
        timestampMillis = timestampMillis,
        unreadCount = unreadCount,
        isGroup = isGroup,
        groupTitle = groupTitle,
        participants = participants,
        disappearing = disappearing,
    )

    private fun SmsMessage.toWearMessage(thread: SmsThread, disappearing: Boolean): WearMessage {
        // Media crosses as a label only: no content URI, no mediaUrl from serviceData.
        val mediaLabel = when {
            attachments.isNotEmpty() -> mediaLabelFor(attachments.first().mimeType)
            parseLineServiceData(thread.line, serviceData)?.mediaMime != null ->
                mediaLabelFor(parseLineServiceData(thread.line, serviceData)?.mediaMime)
            else -> null
        }
        return WearMessage(
            messageKey = remoteId?.takeIf { it.isNotBlank() }
                ?: "${wearThreadKey(thread.line.toWearLine(), thread.remoteId, thread.threadId)}:$id",
            threadKey = wearThreadKey(thread.line.toWearLine(), thread.remoteId, thread.threadId),
            body = body,
            timestampMillis = timestampMillis,
            outgoing = outgoing,
            read = read,
            senderLabel = senderAddress.takeIf { thread.isGroup && !outgoing },
            mediaLabel = mediaLabel,
            status = status.name,
            disappearing = disappearing,
        )
    }

    private fun CommunicateCallLogEntry.toWearCall(): com.vayunmathur.library.wearlink.communicate.WearCallEntry =
        com.vayunmathur.library.wearlink.communicate.WearCallEntry(
            key = "${line.name}:$id",
            displayName = displayName ?: phoneNumber,
            phoneNumber = phoneNumber,
            type = type.name,
            timestampMillis = timestampMillis,
            durationSeconds = durationSeconds,
            line = line.toWearLine(),
        )

    private fun VoicemailEntry.toWearVoicemail(): com.vayunmathur.library.wearlink.communicate.WearVoicemail =
        com.vayunmathur.library.wearlink.communicate.WearVoicemail(
            key = wearVoicemailKey(this),
            phoneNumber = phoneNumber,
            timestampMillis = timestampMillis,
            durationSeconds = durationSeconds,
            transcript = transcript.orEmpty(),
            isRead = isRead,
            line = line.toWearLine(),
        )
}

/** Voicemail watch key; never the content URI or GV remote media reference. */
internal fun wearVoicemailKey(entry: VoicemailEntry): String =
    "${entry.line.name}:${entry.remoteId ?: entry.id}"

/** Incoming-call watch key from the registry's line + peer id. */
internal fun wearCallKey(line: CommunicateLine?, peerId: String): String =
    "${line?.name ?: WearCommLine.Sim.name}:$peerId"

internal fun CommunicateLine.toWearLine(): WearCommLine = WearCommLine.valueOf(name)

private fun mediaLabelFor(mimeType: String?): String = when {
    mimeType == null -> "File"
    mimeType.startsWith("image/") -> "Photo"
    mimeType.startsWith("video/") -> "Video"
    mimeType.startsWith("audio/") -> "Voice message"
    else -> "File"
}
