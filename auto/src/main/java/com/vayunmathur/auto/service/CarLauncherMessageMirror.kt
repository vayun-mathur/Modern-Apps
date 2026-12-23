package com.vayunmathur.auto.service

import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.vayunmathur.auto.notifications.MessageMirrorBus
import com.vayunmathur.auto.notifications.MessageReplyRoute
import com.vayunmathur.auto.platform.CarLauncherState
import com.vayunmathur.auto.platform.CarMirroredMessage
import com.vayunmathur.library.log.Log

/**
 * Session-scoped bridge between [MessageMirrorBus] and [CarLauncherState.messages].
 *
 * Keeps a bounded newest-first list of mirrored phone messages in
 * [CarLauncherState] for the Coolwalk dashboard card and Notification Center,
 * and caches per-thread [MessageReplyRoute]s so quick replies from the car
 * launcher fire the messaging app's own `RemoteInput` `PendingIntent`.
 */
internal class CarLauncherMessageMirror(
    private val context: Context,
) {
    private val lock = Any()
    private val routes = LinkedHashMap<String, MessageReplyRoute>()
    private var registration: AutoCloseable? = null

    /** Registers on [MessageMirrorBus] and wires `CarLauncherActions.onQuickReply`. */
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
                            CarLauncherState.addMirroredMessage(
                                CarMirroredMessage(
                                    id = id,
                                    threadId = thread.threadId,
                                    sender = sender,
                                    body = message.body,
                                    timestampMs = message.timestampMs,
                                    conversationTitle = title,
                                    canReply = route?.replyIntent != null && route.remoteInput != null,
                                ),
                            )
                        }
                }
            }
        runCatching { old?.close() }
        CarLauncherState.updateActions { it.copy(onQuickReply = ::sendQuickReply) }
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
        CarLauncherState.updateActions { it.copy(onQuickReply = { _, _ -> }) }
        CarLauncherState.clearMirroredMessages()
    }

    private companion object {
        const val TAG = "MaAuto.LauncherMsg"
        const val MAX_REPLY_CHARS = 2_000
    }
}
