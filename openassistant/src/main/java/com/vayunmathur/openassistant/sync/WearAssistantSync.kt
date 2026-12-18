package com.vayunmathur.openassistant.sync

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.SecureResultReceiver
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import com.vayunmathur.library.wearlink.openassistant.WearAssistantAnswer
import com.vayunmathur.library.wearlink.openassistant.WearAssistantProtocol
import com.vayunmathur.library.wearlink.openassistant.decodeWearAssistantQuery
import com.vayunmathur.library.wearlink.openassistant.encodeWearAssistantAnswer
import com.vayunmathur.openassistant.util.InferenceService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Phone side of the wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns): a
 * transcribed watch query arrives as a conduit message and is run
 * through the phone's existing tool-enabled [InferenceService] (the
 * `wear_query` entry, plain-text reply, no persisted conversation); the
 * finished answer text goes back as one conduit message for the watch
 * to speak. There is no Play-services listener service: a query sent
 * while this process is dead is simply not answered, and the watch
 * reports the phone as unreachable instead of pretending otherwise.
 * With the Watch app absent the node reports `NotInstalled`/
 * `Unavailable` and the sync stays idle; neither side prompts for
 * Bluetooth — the Watch app owns that grant.
 */
class WearAssistantSync private constructor(
    context: Context,
) {
    /** Shared singleton accessor and constants for [WearAssistantSync]. */
    companion object {
        private const val TAG = "WearAssistantSync"
        private const val INFERENCE_SAFETY_TIMEOUT_MILLIS = 330_000L

        @Volatile
        private var instance: WearAssistantSync? = null

        /** The process-wide sync (the phone activity agrees on one). */
        fun get(context: Context): WearAssistantSync =
            instance ?: synchronized(this) {
                instance ?: WearAssistantSync(context.applicationContext).also { instance = it }
            }
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handledQueryLock = Any()
    private val handledQueryIds = LinkedHashSet<String>()

    private val listener =
        object : WearLinkListener {
            override fun onMessage(
                path: String,
                body: ByteArray,
            ) {
                if (path != WearAssistantProtocol.QUERY_PATH) return
                handleQueryPayload(body)
            }
        }

    internal fun handleQueryPayload(body: ByteArray) {
        val query = decodeWearAssistantQuery(body)
        if (query == null) {
            Log.status(TAG, "ignoring malformed wear query")
            return
        }
        val accepted =
            synchronized(handledQueryLock) {
                if (query.id.isNotEmpty() && !handledQueryIds.add(query.id)) {
                    false
                } else {
                    while (handledQueryIds.size > 64) {
                        handledQueryIds.remove(handledQueryIds.first())
                    }
                    true
                }
            }
        if (!accepted) return
        start()
        scope.launch {
            node.awaitBound(5_000L)
            answerQuery(query.id, query.text)
        }
    }

    // Conduit appId = first path segment of the assistant paths (the
    // ConduitProtocol route key), not an RFCOMM handshake capability.
    private val node =
        WearLinkClientNode(
            appContext,
            ConduitProtocol.routeKey(WearAssistantProtocol.QUERY_PATH),
            listener,
        )

    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        node.start()
    }

    /** Runs one watch query on the phone engine and sends the spoken-answer text back. */
    private suspend fun answerQuery(
        id: String,
        text: String,
    ) {
        val answer =
            withTimeoutOrNull(INFERENCE_SAFETY_TIMEOUT_MILLIS) { runInference(text) }
                ?: InferenceAnswer(error = "Assistant timed out")
        val capped =
            WearAssistantAnswer(
                id = id,
                text = answer.text.take(WearAssistantProtocol.MAX_ANSWER_CHARS),
                error = answer.error,
            )
        val sent = node.sendMessage(WearAssistantProtocol.ANSWER_PATH, encodeWearAssistantAnswer(capped))
        if (!sent) Log.status(TAG, "wear answer not delivered (conduit link not connected)")
    }

    private data class InferenceAnswer(
        val text: String = "",
        val error: String = "",
    )

    /**
     * Dispatches [text] to this app's own [InferenceService] exactly the
     * way `sdk/openassistant` clients do (foreground-service start with a
     * result receiver), plus the `wear_query` flag that selects the
     * tool-enabled plain-text path. Every call terminates: the service's
     * reply, its error, or — when the service cannot even be started —
     * an explicit failure the watch can speak.
     */
    private suspend fun runInference(text: String): InferenceAnswer =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val receiver =
                SecureResultReceiver(Handler(Looper.getMainLooper())) { code, data ->
                    if (!cont.isActive) return@SecureResultReceiver
                    if (code == 0) {
                        val reply = data?.getString("text_result").orEmpty()
                        if (reply.isBlank()) {
                            cont.resumeWith(
                                Result.success(InferenceAnswer(error = "Empty reply")),
                            )
                        } else {
                            cont.resumeWith(Result.success(InferenceAnswer(text = reply)))
                        }
                    } else {
                        cont.resumeWith(
                            Result.success(InferenceAnswer(error = data?.getString("error") ?: "Inference failed")),
                        )
                    }
                }
            val intent =
                Intent().apply {
                    component = ComponentName(appContext.packageName, InferenceService::class.java.name)
                    putExtra("user_text", text)
                    putExtra(InferenceService.EXTRA_WEAR_QUERY, true)
                    putExtra("RECEIVER", receiver.forIpc())
                }
            try {
                appContext.startForegroundService(intent)
            } catch (e: SecurityException) {
                Log.error(TAG, "Security failure starting InferenceService for wear query", e)
                if (cont.isActive) {
                    cont.resumeWith(
                        Result.success(InferenceAnswer(error = "Couldn't start assistant")),
                    )
                }
            } catch (e: IllegalStateException) {
                Log.error(TAG, "Failed to start InferenceService for wear query", e)
                if (cont.isActive) {
                    cont.resumeWith(
                        Result.success(InferenceAnswer(error = "Couldn't start assistant")),
                    )
                }
            }
        }

    // Strips the subclass name from the parcel so the service unmarshals
    // only the framework ResultReceiver (same pattern as sdk/openassistant:
    // the binder still forwards send() back to this process's callback).
    private fun ResultReceiver.forIpc(): ResultReceiver {
        val parcel = Parcel.obtain()
        try {
            writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return ResultReceiver.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }
}
