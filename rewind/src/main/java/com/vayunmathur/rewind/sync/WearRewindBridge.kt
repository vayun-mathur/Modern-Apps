package com.vayunmathur.rewind.sync

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.rewind.WearRewindLog
import com.vayunmathur.library.wearlink.rewind.WearRewindLogSnapshot
import com.vayunmathur.library.wearlink.rewind.WearRewindProtocol
import com.vayunmathur.library.wearlink.rewind.WearRewindSnapshot
import com.vayunmathur.rewind.data.RewindRepository
import com.vayunmathur.rewind.data.Segment
import com.vayunmathur.rewind.data.WearRewindStore
import com.vayunmathur.rewind.platform.FormFactor
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Conduit bridge: watch publishes segments + logs, phone ingests segments into Room and logs into a phone-side file the journal diagnostics screen reads. */
object WearRewindBridge {
    private const val TAG = "WearRewindBridge"
    private const val AWAIT_BOUND_TIMEOUT_MS = 5_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var node: WearLinkClientNode? = null
    private val logBuffer = mutableListOf<WearRewindLog>()
    private val json = Json { ignoreUnknownKeys = true }

    fun get(context: Context): WearLinkClientNode {
        val app = context.applicationContext
        return node ?: synchronized(this) { node ?: create(app).also { node = it } }
    }

    private fun create(context: Context): WearLinkClientNode {
        val isWatch = FormFactor.isWatch(context)
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                // Phone-only ingestion: prevent self-replayed watch cache entries
                // from opening the phone Room DB on the watch.
                if (isWatch) return
                when (path) {
                    WearRewindProtocol.SEGMENTS_PATH -> {
                        val snap = runCatching { WearRewindProtocol.json.decodeFromString<WearRewindSnapshot>(body.decodeToString()) }.getOrNull() ?: return
                        scope.launch {
                            val repo = RewindRepository.get(context)
                            snap.segments.forEach { repo.add(Segment(syncId = it.syncId, startedAt = it.startedAt, text = it.text, speaker = it.speaker, conversationId = it.conversationId)) }
                        }
                    }
                    WearRewindProtocol.LOGS_PATH -> {
                        val snap = runCatching { WearRewindProtocol.json.decodeFromString<WearRewindLogSnapshot>(body.decodeToString()) }.getOrNull() ?: return
                        scope.launch {
                            val file = File(context.filesDir, "rewind-watch-logs.json")
                            val existing = runCatching { json.decodeFromString<List<WearRewindLog>>(file.readText()) }.getOrDefault(emptyList())
                            file.writeText(json.encodeToString((existing + snap.logs).takeLast(500)))
                            snap.logs.forEach { Log.status("WatchRewind", "${it.tag}: ${it.message}") }
                        }
                    }
                }
            }
        }
        val created = WearLinkClientNode(context, ConduitProtocol.routeKey(WearRewindProtocol.SEGMENTS_PATH), listener)
        if (isWatch) {
            scope.launch {
                var wasConnected = false
                created.state.collect { linkState ->
                    val connected = linkState is WearLinkState.Connected
                    if (connected && !wasConnected) {
                        publishWith(context, created)
                    }
                    wasConnected = connected
                }
            }
        }
        created.start()
        return created
    }

    private suspend fun publishWith(context: Context, client: WearLinkClientNode) {
        val segments = WearRewindStore.get(context).segments.value.takeLast(WearRewindProtocol.MAX_SEGMENTS)
        if (segments.isEmpty()) return
        val snap = WearRewindSnapshot(System.currentTimeMillis(), segments, segments.size >= WearRewindProtocol.MAX_SEGMENTS)
        runCatching { client.putData(WearRewindProtocol.SEGMENTS_PATH, WearRewindProtocol.json.encodeToString(snap).encodeToByteArray()) }
            .onFailure { Log.status(TAG, "publish failed: ${it.message}") }
    }

    fun publish(context: Context) {
        val app = context.applicationContext
        scope.launch {
            val client = get(app)
            if (!client.awaitBound(AWAIT_BOUND_TIMEOUT_MS)) {
                Log.status(TAG, "conduit not bound; deferring segment publish until connect")
                return@launch
            }
            publishWith(app, client)
        }
    }

    /** Watch-side: record a diagnostic log line and publish the buffered logs to the phone. */
    fun log(context: Context, tag: String, message: String) {
        val app = context.applicationContext
        val entry = WearRewindLog(System.currentTimeMillis(), tag, message.take(500))
        synchronized(logBuffer) { logBuffer += entry; while (logBuffer.size > WearRewindProtocol.MAX_LOGS) logBuffer.removeAt(0) }
        Log.status(tag, message)
        scope.launch {
            val client = get(app)
            if (!client.awaitBound(AWAIT_BOUND_TIMEOUT_MS)) return@launch
            val snapshot = synchronized(logBuffer) { WearRewindLogSnapshot(System.currentTimeMillis(), logBuffer.toList()) }
            runCatching { client.putData(WearRewindProtocol.LOGS_PATH, WearRewindProtocol.json.encodeToString(snapshot).encodeToByteArray()) }
        }
    }

    /** Phone-side: read the received watch logs for the diagnostics screen. */
    fun readWatchLogs(context: Context): List<WearRewindLog> {
        val file = File(context.applicationContext.filesDir, "rewind-watch-logs.json")
        return runCatching { json.decodeFromString<List<WearRewindLog>>(file.readText()) }.getOrDefault(emptyList())
    }
}
