package com.vayunmathur.communicate.telephony

import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.whatsapp.WhatsAppEvent
import com.vayunmathur.communicate.data.whatsapp.canonicalWhatsAppChatJid
import com.vayunmathur.communicate.notifications.ConversationSpace
import com.vayunmathur.communicate.notifications.ConversationTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression: WhatsApp client events name conversations `wa:<jid>` (the
 * processor strips that to the canonical JID the Room cache is keyed by),
 * but the notification target used the raw event id. Its shortcut id then
 * differed from the one the open conversation cancels, and its tap intent
 * carried a remoteId that matches no stored conversation.
 */
@RunWith(RobolectricTestRunner::class)
class WhatsAppNotificationTargetTest {

    private fun incoming(conversationId: String, peerName: String? = "Pat") = WhatsAppEvent.IncomingMessage(
        conversationId = conversationId,
        messageId = "m1",
        body = "hello",
        peerName = peerName,
        peerPhone = null,
        timestamp = 1_700_000_000_000L,
        senderName = "Pat",
    )

    @Test
    fun canonicalJidStripsPrefixAndDeviceSuffix() {
        assertEquals("15551234567@s.whatsapp.net", canonicalWhatsAppChatJid("wa:15551234567:5@s.whatsapp.net"))
        assertEquals("15551234567@s.whatsapp.net", canonicalWhatsAppChatJid("15551234567@s.whatsapp.net"))
        assertEquals("12345@g.us", canonicalWhatsAppChatJid("wa:12345@g.us"))
    }

    @Test
    fun notificationTargetUsesCanonicalJidForOneToOne() {
        val target = whatsAppNotificationTarget(incoming("wa:15551234567:5@s.whatsapp.net"))

        assertEquals(CommunicateLine.WhatsApp, target.line)
        assertEquals("15551234567@s.whatsapp.net", target.remoteId)
        assertEquals("+15551234567", target.address)
        assertFalse(target.isGroup)
        assertEquals("WhatsApp:15551234567@s.whatsapp.net", ConversationSpace.shortcutId(target))
    }

    @Test
    fun notificationTargetMatchesShortcutCancelledWhenThreadOpens() {
        val target = whatsAppNotificationTarget(incoming("wa:15551234567@s.whatsapp.net"))
        // The conversation screen cancels by the thread's remoteId, which is
        // the canonical JID from the Room-backed thread list.
        val openedThread = ConversationTarget(
            line = CommunicateLine.WhatsApp,
            address = "+15551234567",
            remoteId = "15551234567@s.whatsapp.net",
            personName = "+15551234567",
        )

        assertEquals(ConversationSpace.shortcutId(openedThread), ConversationSpace.shortcutId(target))
    }

    @Test
    fun notificationTargetUsesCanonicalJidForGroup() {
        val target = whatsAppNotificationTarget(incoming("wa:12345@g.us", peerName = "Club"))

        assertEquals("12345@g.us", target.remoteId)
        assertEquals("12345@g.us", target.address)
        assertTrue(target.isGroup)
        assertEquals("Club", target.title)
        assertEquals("WhatsApp:12345@g.us", ConversationSpace.shortcutId(target))
    }
}
