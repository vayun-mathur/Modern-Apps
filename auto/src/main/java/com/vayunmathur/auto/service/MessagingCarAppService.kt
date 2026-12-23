package com.vayunmathur.auto.service

import android.app.RemoteInput
import com.vayunmathur.auto.notifications.MessageMirrorBus
import com.vayunmathur.auto.notifications.MessageReplyRoute
import com.vayunmathur.auto.platform.MessagingAudio
import com.vayunmathur.auto.platform.MessagingEvent
import com.vayunmathur.auto.protocol.GalConnection
import com.vayunmathur.auto.protocol.GalService
import com.vayunmathur.auto.protocol.InboundMessagingAction
import com.vayunmathur.auto.protocol.MessagingCodec
import com.vayunmathur.auto.protocol.gal.MessagingMessage
import com.vayunmathur.auto.protocol.gal.MessagingThread
import com.vayunmathur.library.log.Log

/**
 * The messaging channel: mirrors phone threads onto ch14 and routes head-unit replies back.
 *
 * Bring-up needs nothing: ch14 opens in the generic wire-order pass like every other
 * service, and an unknown payload earns at worst a bare MessageError on ch14 while
 * video carries on. Posting starts on [onChannelOpen], never before -- sending on a
 * channel the head unit has not granted earns a 0xff.
 *
 * Notify/TTS goes out through [audio] (audio-dev's ch4 sink when it lands; silent
 * until then), and a voice-reply turn opens a ch6 mic turn whose transcription
 * returns as text and is treated exactly like a typed reply. Replies leave the
 * phone through [onReply]: this service knows GAL, not SMS -- sending is the
 * message app's job (direct reply via the notification, or the default-SMS path),
 * and the callback is where that lands.
 */
class MessagingCarAppService(
    private val connection: GalConnection,
    private val audio: MessagingAudio = MessagingAudio.NoOp,
    private val onEvent: (MessagingEvent) -> Unit = {},
    private val onReply: (threadId: String, text: String) -> Unit = { _, _ -> },
    /** Resolves a context for firing reply intents; read per send, null drops. */
    private val context: () -> android.content.Context? = { null },
) {
    val channelId: Int get() = GalService.NOTIFICATION.id

    private val lock = Any()

    @Volatile
    private var open = false
    private var mirror: AutoCloseable? = null
    private val threads = LinkedHashMap<String, MessagingThread>()

    /**
     * Reply/mark-read routes per thread, replaced on every repost. A route is
     * only as fresh as the last notification; firing a stale intent fails
     * with a count, never a retry -- the app reposts and the route refreshes.
     */
    private val routes = LinkedHashMap<String, MessageReplyRoute>()

    /** The channel grant arrived; start mirroring the phone side. */
    fun onChannelOpen() {
        val oldMirror =
            synchronized(lock) {
                open = true
                mirror.also {
                    mirror =
                        MessageMirrorBus.register { thread, message, route ->
                            onPhoneMessage(thread, message, route)
                        }
                }
            }
        runCatching { oldMirror?.close() }
        Log.status(TAG, "messaging channel open; mirroring message threads")
    }

    /** One message for this channel; anything else is ignored, never misparsed. */
    fun onMessage(
        channelId: Int,
        type: Int,
        payload: ByteArray,
    ) {
        if (channelId != this.channelId) {
            Log.status(TAG, "ignoring 0x${type.toString(HEX_RADIX)} for channel $channelId")
            return
        }
        // Only ACTION arrives here; anything else (a head unit echoing our own
        // posts, a future extension) is observed and ignored.
        val action = MessagingCodec.decodeInbound(type, payload)
        if (action == null) {
            Log.dev(TAG, "unhandled messaging message 0x${type.toString(HEX_RADIX)}")
            return
        }
        when (action) {
            is InboundMessagingAction.Reply -> {
                onEvent(MessagingEvent.ReplyReceived(action.threadId))
                sendReply(action.threadId, action.text)
            }
            is InboundMessagingAction.MarkRead -> {
                onEvent(MessagingEvent.MarkedRead(action.threadId))
                sendMarkRead(action.threadId)
            }
            is InboundMessagingAction.VoiceReplyBegin ->
                audio.beginVoiceReply(action.threadId) { text ->
                    onEvent(MessagingEvent.ReplyReceived(action.threadId))
                    sendReply(action.threadId, text)
                }
        }
    }

    /**
     * Hands head-unit reply text to the message app through its own reply
     * intent, exactly like gearhead's `lwg.c()`: the `RemoteInput` result
     * rides an explicit intent into `PendingIntent.send()`. This service still
     * knows GAL, not SMS -- sending stays the message app's job; here we only
     * fire what it advertised. Missing routes and failed sends drop with a
     * count, never a crash.
     */
    private fun sendReply(
        threadId: String,
        text: String,
    ) {
        val boundedText = text.take(MAX_REPLY_CHARS)
        val route = synchronized(lock) { routes[threadId] }
        val intent = route?.replyIntent
        val remoteInput = route?.remoteInput
        if (intent == null || remoteInput == null) {
            Log.status(TAG, "reply for $threadId with no app route; dropping")
            onEvent(MessagingEvent.ReplyFailed(threadId, "no-route"))
            onReply(threadId, boundedText)
            return
        }
        val appContext =
            context() ?: run {
                Log.status(TAG, "reply for $threadId with no context; dropping")
                onEvent(MessagingEvent.ReplyFailed(threadId, "no-context"))
                onReply(threadId, boundedText)
                return
            }
        runCatching {
            val fillIn = android.content.Intent()
            val results = android.os.Bundle()
            results.putCharSequence(remoteInput.resultKey, boundedText)
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, results)
            intent.send(appContext, 0, fillIn)
        }.onSuccess {
            Log.status(TAG, "reply for $threadId handed to message app")
            onEvent(MessagingEvent.ReplySent(threadId))
        }.onFailure {
            Log.status(TAG, "reply for $threadId failed to send", it)
            onEvent(MessagingEvent.ReplyFailed(threadId, "send-failed"))
        }
        onReply(threadId, boundedText)
    }

    /** Fires the thread's mark-read intent, if the app advertised one. */
    private fun sendMarkRead(threadId: String) {
        val readIntent =
            synchronized(lock) { routes[threadId]?.readIntent } ?: run {
                Log.dev(TAG, "mark-read for $threadId with no app route")
                return
            }
        runCatching { readIntent.send() }
            .onFailure { Log.status(TAG, "mark-read for $threadId failed", it) }
    }

    /** A phone notification arrived: snapshot the threads, post the body, read it aloud. */
    private fun onPhoneMessage(
        thread: MessagingThread,
        message: MessagingMessage,
        route: MessageReplyRoute?,
    ) {
        val threadList =
            synchronized(lock) {
                if (!open) return
                threads.remove(thread.threadId)
                threads[thread.threadId] = thread
                if (route != null) {
                    routes.remove(route.threadId)
                    routes[route.threadId] = route
                }
                while (threads.size > MAX_THREADS) {
                    val oldestKey = threads.keys.firstOrNull() ?: break
                    threads.remove(oldestKey)
                    routes.remove(oldestKey)
                }
                threads.values.toList()
            }
        val (threadsType, threadsPayload) = MessagingCodec.encodeThreads(threadList)
        connection.send(channelId, threadsType, threadsPayload)
        onEvent(MessagingEvent.ThreadsPosted(threadList.size))
        val (messageType, messagePayload) = MessagingCodec.encodeMessage(message)
        connection.send(channelId, messageType, messagePayload)
        onEvent(MessagingEvent.MessagePosted(thread.threadId))
        audio.speakOnCar(message.body)
    }

    fun release() {
        val oldMirror =
            synchronized(lock) {
                open = false
                routes.clear()
                threads.clear()
                mirror.also { mirror = null }
            }
        runCatching { oldMirror?.close() }
        runCatching { audio.release() }
    }

    private companion object {
        const val TAG = "MaAuto.Messaging"

        /** Radix for hex message-id logging. */
        const val HEX_RADIX = 16

        /** Upper bound on mirrored conversation snapshots kept in memory per session. */
        const val MAX_THREADS = 64

        /** Upper bound on inbound head-unit reply text forwarded to message apps. */
        const val MAX_REPLY_CHARS = 2_000
    }
}
