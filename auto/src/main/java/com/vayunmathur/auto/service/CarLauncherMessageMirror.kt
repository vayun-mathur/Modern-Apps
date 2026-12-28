package com.vayunmathur.auto.service

import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.vayunmathur.auto.notifications.MessageMirrorBus
import com.vayunmathur.auto.notifications.MessageMirrorService
import com.vayunmathur.auto.notifications.MessageReplyRoute
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.auto.platform.CarTts
import com.vayunmathur.library.log.Log

/**
 * Session-scoped bridge between [MessageMirrorBus] and [CarLauncherState.messages].
 *
 * Keeps a bounded newest-first list of mirrored phone messages in
 * [CarLauncherState] for the Coolwalk dashboard card and Notification Center,
 * resolves the posting app's label, seeds existing unread notifications on
 * session bring-up, and wires **Read Aloud** ([CarTts]), **Mark as Read**
 * (`readIntent`), and **Quick Reply** (`RemoteInput`) into `CarLauncherState.actions`.
 */
internal class CarLauncherMessageMirror(
    private val context: Context,
    private val tts: () -> CarTts? = { null },
) {
    private val lock = Any()
    private val routes = LinkedHashMap<String, MessageReplyRoute>()
    private var registration: AutoCloseable? = null

    /** Registers on [MessageMirrorBus], wires message actions, and seeds active unread messages. */
    fun start() {
        val old =
            synchronized(lock) {
                registration.also {
                    registration =
                        MessageMirrorBus.register { thread, message, route ->
                            val id =
                                message.messageId.ifBlank {
                                    "${thread.threadId}:${message.timestampMs}"
                                }
                            val sender =
                                message.sender
                                    .ifBlank { thread.sender }
                                    .ifBlank { thread.title }
                            val title = thread.title.ifBlank { sender }
                            if (route != null) {
                                synchronized(lock) {
                                    routes.remove(route.threadId)
                                    routes[route.threadId] = route
                                    while (routes.size > CarLauncherState.MAX_MIRRORED_MESSAGES) {
                                        val oldest = routes.keys.firstOrNull() ?: break
                                        routes.remove(oldest)
                                    }
                                }
                            }
                            val pkg =
                                route?.packageName?.takeIf(String::isNotBlank)
                                    ?: thread.threadId
                                        .substringBefore(':')
                                        .takeIf { it.contains('.') }
                                        .orEmpty()
                            val appLabel = resolveAppLabel(pkg)
                            CarLauncherState.addMirroredMessage(
                                CarMirroredMessage(
                                    id = id,
                                    threadId = thread.threadId,
                                    sender = sender,
                                    body = message.body,
                                    timestampMs = message.timestampMs,
                                    conversationTitle = title,
                                    canReply = route?.replyIntent != null && route.remoteInput != null,
                                    canMarkRead = route?.readIntent != null,
                                    packageName = pkg,
                                    appLabel = appLabel,
                                ),
                            )
                        }
                }
            }
        runCatching { old?.close() }
        CarLauncherState.updateActions {
            it.copy(
                onQuickReply = ::sendQuickReply,
                onReadAloud = ::readAloud,
                onMarkRead = ::markAsRead,
            )
        }
        MessageMirrorService.seedActive()
    }

    /** Speaks [message] aloud through the session's [CarTts], tracking live speaking state. */
    fun readAloud(message: CarMirroredMessage) {
        val sender = message.sender.ifBlank { message.conversationTitle }
        val spoken =
            if (sender.isNotBlank()) {
                "$sender: ${message.body}"
            } else {
                message.body
            }
        val engine = tts() ?: return
        CarLauncherState.setSpeakingMessageId(message.id)
        engine.speak(spoken) {
            if (CarLauncherState.speakingMessageId.value == message.id) {
                CarLauncherState.setSpeakingMessageId(null)
            }
        }
    }

    /** Fires the messaging app's mark-as-read `PendingIntent` (if any) and dismisses the message. */
    fun markAsRead(
        threadId: String,
        messageId: String,
    ) {
        val readIntent = synchronized(lock) { routes[threadId]?.readIntent }
        if (readIntent != null) {
            runCatching { readIntent.send() }
                .onFailure { err -> Log.status(TAG, "mark-as-read for $threadId failed", err) }
        }
        CarLauncherState.dismissMirroredMessage(messageId)
    }

    /** Sends [text] to [threadId] using the cached `RemoteInput` route, if present. */
    fun sendQuickReply(
        threadId: String,
        text: String,
    ) {
        val bounded = text.take(MAX_REPLY_CHARS)
        val route = synchronized(lock) { routes[threadId] }
        val intent = route?.replyIntent
        val remoteInput = route?.remoteInput
        if (intent == null || remoteInput == null) {
            Log.status(TAG, "launcher quick reply for $threadId with no route; ignoring")
            return
        }
        runCatching {
            val fillIn = Intent()
            val results = Bundle()
            results.putCharSequence(remoteInput.resultKey, bounded)
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, results)
            intent.send(context, 0, fillIn)
        }.onFailure { err ->
            Log.status(TAG, "launcher quick reply for $threadId failed", err)
        }
    }

    /** Unregisters from [MessageMirrorBus], clears cached routes and launcher messages. */
    fun stop() {
        val old =
            synchronized(lock) {
                routes.clear()
                registration.also { registration = null }
            }
        runCatching { old?.close() }
        CarLauncherState.updateActions {
            it.copy(
                onQuickReply = { _, _ -> },
                onReadAloud = {},
                onMarkRead = { _, _ -> },
            )
        }
        CarLauncherState.clearMirroredMessages()
    }

    private fun resolveAppLabel(packageName: String): String {
        if (packageName.isBlank()) return ""
        return runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrDefault("")
    }

    private companion object {
        const val TAG = "MaAuto.LauncherMsg"
        const val MAX_REPLY_CHARS = 2_000
    }
}
