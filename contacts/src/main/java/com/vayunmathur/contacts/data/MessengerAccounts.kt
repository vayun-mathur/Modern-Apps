package com.vayunmathur.contacts.data

/**
 * Provider account types of the three messenger apps whose contacts join a
 * visible contact for call/message actions but must never surface as
 * contacts or accounts of their own. Each type is the app's package name,
 * which is also the account type its sync adapter registers with the
 * contacts provider (the same packages [com.vayunmathur.contacts.platform.PackageUtils]
 * probes for installed apps and whose `vnd.<package>.*` data-row MIME types
 * the platform lookup matches).
 */
const val WHATSAPP_ACCOUNT_TYPE = "com.whatsapp"

/** Signal account type; see [WHATSAPP_ACCOUNT_TYPE]. */
const val SIGNAL_ACCOUNT_TYPE = "org.thoughtcrime.securesms"

/** Telegram account type; see [WHATSAPP_ACCOUNT_TYPE]. */
const val TELEGRAM_ACCOUNT_TYPE = "org.telegram.messenger"

/** Every messenger account type hidden from contacts and settings. */
val MESSENGER_ACCOUNT_TYPES: Set<String> = setOf(
    WHATSAPP_ACCOUNT_TYPE,
    SIGNAL_ACCOUNT_TYPE,
    TELEGRAM_ACCOUNT_TYPE,
)

/** True when [type] is a WhatsApp, Signal or Telegram provider account type. */
fun isMessengerAccountType(type: String?): Boolean = type in MESSENGER_ACCOUNT_TYPES

/**
 * The contacts allowed to appear in the UI: every contact except raw
 * contacts that exist only in a messenger account. A person who also has a
 * raw contact in a real account keeps showing through that account's row
 * alone (no duplicate), and the messenger data rows still join that row at
 * the provider's aggregate contact for call/message quick actions.
 */
fun filterOutMessengerContacts(contacts: List<Contact>): List<Contact> =
    contacts.filterNot { isMessengerAccountType(it.accountType) }
