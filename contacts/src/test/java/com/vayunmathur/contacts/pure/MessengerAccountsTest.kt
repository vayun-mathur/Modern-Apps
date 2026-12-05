package com.vayunmathur.contacts.pure

import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.LOCAL_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.Name
import com.vayunmathur.contacts.data.SIGNAL_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.TELEGRAM_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.WHATSAPP_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.filterOutMessengerContacts
import com.vayunmathur.contacts.data.isMessengerAccountType
import com.vayunmathur.contacts.platform.ContactAccount
import com.vayunmathur.contacts.platform.visibleAccounts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Messenger accounts (WhatsApp/Signal/Telegram) must never surface as
 * contacts or as settings accounts; their provider rows only join, via the
 * aggregate contact, to a visible contact for call/message actions.
 */
class MessengerAccountsTest {

    private fun contact(id: Long, accountType: String?, name: String = "Aisha Rahman"): Contact {
        val details = ContactDetails.empty().copy(
            names = listOf(Name(id, "", "Aisha", "", "Rahman", "")),
        )
        return Contact(id = id, accountType = accountType, accountName = name, isFavorite = false, details = details)
    }

    @Test
    fun `messenger account types are the three provider account types`() {
        assertTrue(isMessengerAccountType(WHATSAPP_ACCOUNT_TYPE))
        assertTrue(isMessengerAccountType(SIGNAL_ACCOUNT_TYPE))
        assertTrue(isMessengerAccountType(TELEGRAM_ACCOUNT_TYPE))
        assertEquals("com.whatsapp", WHATSAPP_ACCOUNT_TYPE)
        assertEquals("org.thoughtcrime.securesms", SIGNAL_ACCOUNT_TYPE)
        assertEquals("org.telegram.messenger", TELEGRAM_ACCOUNT_TYPE)
    }

    @Test
    fun `non messenger account types are not messenger accounts`() {
        assertFalse(isMessengerAccountType(null))
        assertFalse(isMessengerAccountType(""))
        assertFalse(isMessengerAccountType(SIM_ACCOUNT_TYPE))
        assertFalse(isMessengerAccountType(LOCAL_ACCOUNT_TYPE))
        assertFalse(isMessengerAccountType("com.google"))
        assertFalse(isMessengerAccountType("com.android.contacts"))
    }

    @Test
    fun `messenger only contacts are excluded`() {
        val book = listOf(
            contact(1, WHATSAPP_ACCOUNT_TYPE),
            contact(2, SIGNAL_ACCOUNT_TYPE),
            contact(3, TELEGRAM_ACCOUNT_TYPE),
        )
        assertEquals(emptyList(), filterOutMessengerContacts(book))
    }

    @Test
    fun `joined contact keeps its visible row and no duplicate appears`() {
        // Same person in a device account and in WhatsApp: only the device
        // row remains, under its own id, so the detail screen's aggregate
        // platform lookup (keyed by that id) still finds the WhatsApp rows.
        val device = contact(10, null)
        val whatsApp = contact(11, WHATSAPP_ACCOUNT_TYPE)
        val visible = filterOutMessengerContacts(listOf(device, whatsApp))
        assertEquals(listOf(device), visible)
        assertEquals(10L, visible.single().id)
    }

    @Test
    fun `real accounts contacts stay visible`() {
        val book = listOf(
            contact(1, null),
            contact(2, SIM_ACCOUNT_TYPE),
            contact(3, LOCAL_ACCOUNT_TYPE),
            contact(4, "com.google"),
        )
        assertEquals(book, filterOutMessengerContacts(book))
    }

    @Test
    fun `settings account list excludes the three messengers entirely`() {
        val accounts = listOf(
            ContactAccount("", ""),
            ContactAccount("SIM 1", SIM_ACCOUNT_TYPE),
            ContactAccount("Phone", LOCAL_ACCOUNT_TYPE),
            ContactAccount("user@gmail.com", "com.google"),
            ContactAccount("+15551234567", WHATSAPP_ACCOUNT_TYPE),
            ContactAccount("+15551234567", SIGNAL_ACCOUNT_TYPE),
            ContactAccount("Aisha Rahman", TELEGRAM_ACCOUNT_TYPE),
        )
        assertEquals(
            listOf(
                ContactAccount("", ""),
                ContactAccount("SIM 1", SIM_ACCOUNT_TYPE),
                ContactAccount("Phone", LOCAL_ACCOUNT_TYPE),
                ContactAccount("user@gmail.com", "com.google"),
            ),
            visibleAccounts(accounts),
        )
    }
}
