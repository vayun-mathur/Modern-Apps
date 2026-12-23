package com.vayunmathur.auto.notifications

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.vayunmathur.auto.platform.MessagingPrefs
import com.vayunmathur.auto.protocol.gal.MessagingMessage
import com.vayunmathur.auto.protocol.gal.MessagingThread
import com.vayunmathur.library.log.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Universally mirrors phone message notifications onto the projection session's
 * ch14 owner and Coolwalk launcher via [MessageMirrorBus].
 *
 * Accepts notifications from ANY third-party or first-party messaging app
 * (WhatsApp, Signal, Telegram, Google Messages, Google Voice, Discord, Slack,
 * MA Communicate, etc.) that declare `Notification.CATEGORY_MESSAGE`,
 * `NotificationCompat.MessagingStyle`, or `NotificationCompat.CarExtender`
 * `UnreadConversation`, gated on both the system listener binding and the
 * in-app consent switch ([MessagingPrefs]).
 *
 * On [onListenerConnected] (and whenever [seedActive] is called at projection
 * session start), scans existing [activeNotifications] so unread messages
 * already sitting in the phone's shade appear immediately on the car display.
 */
class MessageMirrorService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        liveInstance = this
        seedFromActiveNotifications()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        mirrorNotification(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        activeKeys -= notificationKey(sbn)
    }

    override fun onListenerDisconnected() {
        if (liveInstance === this) liveInstance = null
        activeKeys.clear()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (liveInstance === this) liveInstance = null
        super.onDestroy()
    }

    /** Publishes any currently active unread message notifications from the phone shade. */
    internal fun seedFromActiveNotifications() {
        if (!MessagingPrefs.isMirroringConsented(this)) return
        val current =
            runCatching { activeNotifications }
                .getOrNull()
                .orEmpty()
                .sortedBy { it.postTime }
        for (sbn in current) {
            mirrorNotification(sbn)
        }
    }

    private fun mirrorNotification(sbn: StatusBarNotification) {
        if (!MessagingPrefs.isMirroringConsented(this)) return
        val notification = sbn.notification ?: return
        if (!isMessagingNotification(notification)) return
        val (thread, message) = extract(sbn) ?: return
        MessageMirrorBus.post(thread, message, replyRoute(sbn))
        activeKeys += notificationKey(sbn)
        Log.dev(TAG, "mirrored message for thread ${thread.threadId}")
    }

    private fun notificationKey(sbn: StatusBarNotification): String =
        sbn.key ?: "${sbn.packageName}:${sbn.tag}:${sbn.id}"

    /**
     * Extracts a ch14/launcher message snapshot from:
     * 1. `NotificationCompat.MessagingStyle` (standard modern chat/SMS apps),
     * 2. `NotificationCompat.CarExtender.UnreadConversation` (legacy auto-aware apps), or
     * 3. `Notification.CATEGORY_MESSAGE` title/text extras fallback.
     *
     * Returns null when the notification carries no non-blank message text.
     */
    internal fun extract(sbn: StatusBarNotification): Pair<MessagingThread, MessagingMessage>? {
        val notification = sbn.notification ?: return null
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        extractFromMessagingStyle(sbn, notification)?.let { return it }
        extractFromCarExtender(sbn, notification)?.let { return it }
        if (notification.category == Notification.CATEGORY_MESSAGE) {
            extractFromCategoryExtras(sbn, notification)?.let { return it }
        }
        return null
    }

    private fun extractFromMessagingStyle(
        sbn: StatusBarNotification,
        notification: Notification,
    ): Pair<MessagingThread, MessagingMessage>? {
        val style =
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
                ?: return null
        val messages = style.messages.takeIf { it.isNotEmpty() } ?: return null
        val latest = messages.lastOrNull { !it.text.isNullOrBlank() } ?: return null
        val sender =
            latest.person
                ?.name
                ?.toString()
                .orEmpty()
        val title =
            style.conversationTitle
                ?.toString()
                ?.takeIf(String::isNotBlank)
                ?: sender.takeIf(String::isNotBlank)
                ?: sbn.packageName
        return buildThreadAndMessage(
            sbn = sbn,
            title = title,
            sender = sender,
            body = latest.text.toString(),
            timestampMs = latest.timestamp,
        )
    }

    @Suppress("DEPRECATION")
    private fun extractFromCarExtender(
        sbn: StatusBarNotification,
        notification: Notification,
    ): Pair<MessagingThread, MessagingMessage>? {
        val unread = NotificationCompat.CarExtender(notification).unreadConversation ?: return null
        val latestText =
            unread.messages
                ?.lastOrNull { !it.isNullOrBlank() }
                ?.takeIf { it.isNotBlank() }
                ?: return null
        val participant = unread.participant?.takeIf(String::isNotBlank).orEmpty()
        val title = participant.ifBlank { sbn.packageName }
        val timestamp = unread.latestTimestamp.takeIf { it > 0L } ?: sbn.postTime
        return buildThreadAndMessage(
            sbn = sbn,
            title = title,
            sender = participant,
            body = latestText,
            timestampMs = timestamp,
        )
    }

    private fun extractFromCategoryExtras(
        sbn: StatusBarNotification,
        notification: Notification,
    ): Pair<MessagingThread, MessagingMessage>? {
        val extras = notification.extras ?: return null
        val body =
            (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
                ?.toString()
                ?.takeIf(String::isNotBlank)
                ?: return null
        val title =
            (
                extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
                    ?: extras.getCharSequence(Notification.EXTRA_TITLE)
            )?.toString()
                ?.takeIf(String::isNotBlank)
                ?: sbn.packageName
        val sender =
            extras
                .getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()
                ?.takeIf(String::isNotBlank)
                ?: title
        val timestamp = notification.`when`.takeIf { it > 0L } ?: sbn.postTime
        return buildThreadAndMessage(
            sbn = sbn,
            title = title,
            sender = sender,
            body = body,
            timestampMs = timestamp,
        )
    }

    private fun buildThreadAndMessage(
        sbn: StatusBarNotification,
        title: String,
        sender: String,
        body: String,
        timestampMs: Long,
    ): Pair<MessagingThread, MessagingMessage> {
        val threadId = conversationKey(sbn)
        val thread =
            MessagingThread
                .newBuilder()
                .setThreadId(threadId)
                .setTitle(title)
                .setSender(sender)
                .setLastMessageMs(timestampMs)
                .build()
        val message =
            MessagingMessage
                .newBuilder()
                .setThreadId(threadId)
                .setMessageId(messageKey(sbn, timestampMs))
                .setSender(sender)
                .setBody(body)
                .setTimestampMs(timestampMs)
                .build()
        return thread to message
    }

    /**
     * Stable per-conversation key: the notification's conversation id when the
     * app shortcuts one (people-tagged messages), else the posting package plus
     * tag plus id.
     */
    internal fun conversationKey(sbn: StatusBarNotification): String {
        val shortcut = sbn.notification.shortcutId
        if (!shortcut.isNullOrEmpty()) return "${sbn.packageName}:$shortcut"
        return "${sbn.packageName}:${sbn.tag}:${sbn.id}"
    }

    private fun messageKey(
        sbn: StatusBarNotification,
        timestamp: Long,
    ): String = "${sbn.id}:$timestamp"

    /**
     * Pulls the reply (`RemoteInput`) and mark-as-read (`SEMANTIC_ACTION_MARK_AS_READ`
     * or `CarExtender`) intents out of a message notification.
     */
    @Suppress("DEPRECATION")
    internal fun replyRoute(sbn: StatusBarNotification): MessageReplyRoute {
        val notification = sbn.notification
        val threadId = conversationKey(sbn)
        val extracted = extractCompatRoute(notification)
        val direct =
            if (extracted.replyIntent != null) {
                extracted
            } else {
                extractPlatformReply(notification, extracted.readIntent)
            }
        val finalRoute = applyCarExtenderFallback(notification, direct)
        return MessageReplyRoute(
            threadId = threadId,
            replyIntent = finalRoute.replyIntent,
            remoteInput = finalRoute.remoteInput,
            readIntent = finalRoute.readIntent,
            packageName = sbn.packageName.orEmpty(),
        )
    }

    private data class PartialRoute(
        val replyIntent: PendingIntent? = null,
        val remoteInput: RemoteInput? = null,
        val readIntent: PendingIntent? = null,
    )

    private fun extractCompatRoute(notification: Notification): PartialRoute {
        var replyIntent: PendingIntent? = null
        var remoteInput: RemoteInput? = null
        var readIntent: PendingIntent? = null
        for (action in collectCompatActions(notification)) {
            val intent = action.actionIntent ?: continue
            if (readIntent == null && action.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ) {
                readIntent = intent
            }
            val firstInput = action.remoteInputs?.firstOrNull()
            if (replyIntent == null && firstInput != null) {
                replyIntent = intent
                remoteInput = toPlatformRemoteInput(firstInput)
            }
        }
        return PartialRoute(replyIntent, remoteInput, readIntent)
    }

    private fun extractPlatformReply(
        notification: Notification,
        readIntent: PendingIntent?,
    ): PartialRoute {
        val match =
            notification.actions
                .orEmpty()
                .firstOrNull { !it.remoteInputs.isNullOrEmpty() && it.actionIntent != null }
        return PartialRoute(
            replyIntent = match?.actionIntent,
            remoteInput = match?.remoteInputs?.firstOrNull(),
            readIntent = readIntent,
        )
    }

    @Suppress("DEPRECATION")
    private fun applyCarExtenderFallback(
        notification: Notification,
        current: PartialRoute,
    ): PartialRoute {
        val unread = NotificationCompat.CarExtender(notification).unreadConversation ?: return current
        val carInput = unread.remoteInput
        val carReply = unread.replyPendingIntent
        val useCarReply = current.replyIntent == null && carReply != null && carInput != null
        return PartialRoute(
            replyIntent = if (useCarReply) carReply else current.replyIntent,
            remoteInput = if (useCarReply) toPlatformRemoteInput(carInput) else current.remoteInput,
            readIntent = current.readIntent ?: unread.readPendingIntent,
        )
    }

    private fun collectCompatActions(notification: Notification): List<NotificationCompat.Action> {
        val result = mutableListOf<NotificationCompat.Action>()
        val count = runCatching { NotificationCompat.getActionCount(notification) }.getOrDefault(0)
        for (i in 0 until count) {
            runCatching { NotificationCompat.getAction(notification, i) }.getOrNull()?.let { result += it }
        }
        runCatching { NotificationCompat.getInvisibleActions(notification) }
            .getOrNull()
            .orEmpty()
            .let { result += it }
        return result
    }

    private fun toPlatformRemoteInput(compat: androidx.core.app.RemoteInput): RemoteInput =
        RemoteInput
            .Builder(compat.resultKey)
            .setLabel(compat.label)
            .setChoices(compat.choices)
            .setAllowFreeFormInput(compat.allowFreeFormInput)
            .addExtras(compat.extras)
            .build()

    /** Constants and process-wide active-notification helpers for [MessageMirrorService]. */
    companion object {
        const val TAG = "MaAuto.MsgMirror"

        @Volatile
        private var liveInstance: MessageMirrorService? = null

        private val activeKeys = ConcurrentHashMap.newKeySet<String>()

        /** True when [notification] represents a message via category, `MessagingStyle`, or `CarExtender`. */
        @Suppress("DEPRECATION")
        internal fun isMessagingNotification(notification: Notification): Boolean =
            notification.category == Notification.CATEGORY_MESSAGE ||
                NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) != null ||
                NotificationCompat.CarExtender(notification).unreadConversation != null

        /** Re-publishes currently active message notifications from the bound listener, if connected. */
        @JvmStatic
        fun seedActive() {
            liveInstance?.seedFromActiveNotifications()
        }

        /** Live count of mirrored message notifications; fail-closed zero when unbound. */
        @JvmStatic
        fun activeMessageCount(): Int = activeKeys.size
    }
}
