package com.vayunmathur.auto.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Auto module: [MessageMirrorService] extraction. Only `MessagingStyle`
 * notifications with non-blank text extract to a ch14 snapshot; the
 * conversation key prefers the shortcut id and falls back to package+tag+id;
 * the active-message counter floors at zero.
 *
 * StatusBarNotifications come from posting through NotificationManager, the
 * same path the system listener would deliver them on.
 */
@RunWith(RobolectricTestRunner::class)
class MessageMirrorServiceTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val manager: NotificationManager
        get() = context.getSystemService(NotificationManager::class.java)

    private fun service(): MessageMirrorService = Robolectric.buildService(MessageMirrorService::class.java).get()

    private fun messageBuilder(
        text: CharSequence?,
        conversationTitle: CharSequence? = null,
        shortcutId: String? = null,
    ): NotificationCompat.Builder {
        val sender = Person.Builder().setName("Ada").build()
        val style = NotificationCompat.MessagingStyle(sender)
        if (conversationTitle != null) style.conversationTitle = conversationTitle
        if (text != null) style.addMessage(text, 1_700_000_000_000L, sender)
        return NotificationCompat
            .Builder(context, "messages")
            .setSmallIcon(android.R.drawable.sym_def_app_icon)
            .setStyle(style)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .apply { if (shortcutId != null) setShortcutId(shortcutId) }
    }

    private fun posted(
        tag: String,
        id: Int,
        notification: Notification,
    ): StatusBarNotification {
        manager.createNotificationChannel(
            NotificationChannel("messages", "messages", NotificationManager.IMPORTANCE_LOW),
        )
        manager.notify(tag, id, notification)
        return manager.activeNotifications.first { it.tag == tag && it.id == id }
    }

    private fun postedMessage(
        text: CharSequence?,
        conversationTitle: CharSequence? = null,
        shortcutId: String? = null,
        tag: String = "tag1",
        id: Int = 7,
    ): StatusBarNotification = posted(tag, id, messageBuilder(text, conversationTitle, shortcutId).build())

    @Test
    fun `a messaging notification extracts its thread and message`() {
        val (thread, message) =
            assertNotNull(
                service().extract(postedMessage("On my way", "Ada")),
            )
        assertEquals("${context.packageName}:tag1:7", thread.threadId)
        assertEquals("Ada", thread.title)
        assertEquals("Ada", thread.sender)
        assertEquals("${context.packageName}:tag1:7", message.threadId)
        assertEquals("7:1700000000000", message.messageId)
        assertEquals("On my way", message.body)
        assertEquals(1_700_000_000_000L, message.timestampMs)
    }

    @Test
    fun `a notification without messages extracts to null`() {
        val sender = Person.Builder().setName("Ada").build()
        val notification =
            NotificationCompat
                .Builder(context, "messages")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setStyle(NotificationCompat.MessagingStyle(sender))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .build()
        assertNull(service().extract(posted("tag2", 8, notification)))
    }

    @Test
    fun `blank-only messages extract to null`() {
        assertNull(service().extract(postedMessage("   ", tag = "tag3", id = 9)))
    }

    @Test
    fun `the latest non-blank message wins`() {
        val sender = Person.Builder().setName("Ada").build()
        val style = NotificationCompat.MessagingStyle(sender)
        style.addMessage("first", 1_000L, sender)
        style.addMessage("second", 2_000L, sender)
        val notification =
            NotificationCompat
                .Builder(context, "messages")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setStyle(style)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .build()
        val (_, message) = assertNotNull(service().extract(posted("tag4", 10, notification)))
        assertEquals("second", message.body)
        assertEquals("10:2000", message.messageId)
    }

    @Test
    fun `a conversation title beats the sender name`() {
        val (thread, _) =
            assertNotNull(
                service().extract(postedMessage("hi", "Family group", tag = "tag5", id = 11)),
            )
        assertEquals("Family group", thread.title)
    }

    @Test
    fun `a shortcut id keys the conversation`() {
        val svc = service()
        val key = svc.conversationKey(postedMessage("hi", shortcutId = "conv42", tag = "tag6", id = 12))
        assertEquals("${context.packageName}:conv42", key)
    }

    @Test
    fun `package tag and id key the conversation without a shortcut`() {
        val svc = service()
        assertEquals(
            "${context.packageName}:tag1:7",
            svc.conversationKey(postedMessage("hi")),
        )
    }

    @Test
    fun `the active counter starts at zero and floors there`() {
        val base = MessageMirrorService.activeMessageCount()
        assertTrue(base >= 0)
        service().onNotificationRemoved(postedMessage("hi", tag = "tag7", id = 13))
        assertEquals(0, MessageMirrorService.activeMessageCount())
    }

    @Test
    fun `a non-message notification without MessagingStyle or CarExtender never posts to the bus`() {
        val posted = mutableListOf<String>()
        val registration = MessageMirrorBus.register { thread, _, _ -> posted += thread.threadId }
        try {
            val notification =
                NotificationCompat
                    .Builder(context, "messages")
                    .setSmallIcon(android.R.drawable.sym_def_app_icon)
                    .setContentTitle("Newsletter")
                    .setContentText("Weekly digest")
                    .setCategory(Notification.CATEGORY_EMAIL)
                    .build()
            assertTrue(!MessageMirrorService.isMessagingNotification(notification))
            service().onNotificationPosted(posted("tag8", 14, notification))
            assertEquals(emptyList(), posted)
        } finally {
            registration.close()
        }
    }

    @Test
    fun `MessagingStyle notification without CATEGORY_MESSAGE is accepted and extracts`() {
        val sender = Person.Builder().setName("Maya").build()
        val style = NotificationCompat.MessagingStyle(sender).addMessage("At the gate", 1_700_000_005_000L, sender)
        val notification =
            NotificationCompat
                .Builder(context, "messages")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setStyle(style)
                .build()
        assertTrue(MessageMirrorService.isMessagingNotification(notification))
        val (thread, msg) = assertNotNull(service().extract(posted("tag9", 15, notification)))
        assertEquals("Maya", thread.sender)
        assertEquals("At the gate", msg.body)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `CarExtender unread conversation extracts messages and reply plus mark-read routes`() {
        val replyPi =
            android.app.PendingIntent.getBroadcast(
                context,
                1,
                android.content.Intent("com.example.REPLY"),
                android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        val readPi =
            android.app.PendingIntent.getBroadcast(
                context,
                2,
                android.content.Intent("com.example.READ"),
                android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        val remoteInput =
            androidx.core.app.RemoteInput
                .Builder("reply_key")
                .setLabel("Reply")
                .build()
        val unread =
            NotificationCompat.CarExtender.UnreadConversation
                .Builder("WhatsApp Group")
                .addMessage("First ping")
                .addMessage("Ready to go?")
                .setLatestTimestamp(1_700_000_010_000L)
                .setReplyAction(replyPi, remoteInput)
                .setReadPendingIntent(readPi)
                .build()
        val notification =
            NotificationCompat
                .Builder(context, "messages")
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .extend(NotificationCompat.CarExtender().setUnreadConversation(unread))
                .build()
        assertTrue(MessageMirrorService.isMessagingNotification(notification))
        val sbn = posted("tag10", 16, notification)
        val (thread, msg) = assertNotNull(service().extract(sbn))
        assertEquals("WhatsApp Group", thread.title)
        assertEquals("Ready to go?", msg.body)
        val route = service().replyRoute(sbn)
        assertNotNull(route.replyIntent)
        assertNotNull(route.remoteInput)
        assertNotNull(route.readIntent)
    }

    @Test
    fun `semantic mark-as-read action is extracted alongside direct reply action`() {
        val replyPi =
            android.app.PendingIntent.getBroadcast(
                context,
                3,
                android.content.Intent("com.example.DIRECT_REPLY"),
                android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        val markReadPi =
            android.app.PendingIntent.getBroadcast(
                context,
                4,
                android.content.Intent("com.example.MARK_READ"),
                android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        val replyAction =
            NotificationCompat.Action
                .Builder(android.R.drawable.sym_action_chat, "Reply", replyPi)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .addRemoteInput(
                    androidx.core.app.RemoteInput
                        .Builder("msg_reply")
                        .build(),
                ).build()
        val markReadAction =
            NotificationCompat.Action
                .Builder(android.R.drawable.ic_menu_view, "Mark as read", markReadPi)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                .build()
        val notification =
            messageBuilder("Ping", "Sam")
                .addAction(replyAction)
                .addAction(markReadAction)
                .build()
        val sbn = posted("tag11", 17, notification)
        val route = service().replyRoute(sbn)
        assertNotNull(route.replyIntent)
        assertNotNull(route.remoteInput)
        assertNotNull(route.readIntent)
        assertEquals(context.packageName, route.packageName)
    }
}
