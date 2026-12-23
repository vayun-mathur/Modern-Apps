package com.vayunmathur.communicate.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.findContactLookupUri
import com.vayunmathur.communicate.data.isDialablePhoneAddress
import com.vayunmathur.library.ui.ExternalIntents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hand a contact or phone number to the system contacts app.
 *
 * All actions use Android's standard generic intents (no package or component pinned) rather than
 * talking to the provider or a specific app directly, so whichever contacts app the user prefers
 * handles viewing, creating, or editing the contact and the usual account/duplicate handling applies.
 */
object ContactIntents {
    /**
     * Build a generic [Intent.ACTION_VIEW] intent for a `ContactsContract.Contacts` lookup URI
     * with no package or component pinned so any contacts app can open the contact.
     */
    fun viewContactIntent(lookupUri: Uri): Intent = Intent(Intent.ACTION_VIEW, lookupUri)

    /**
     * Build a generic [ContactsContract.Intents.SHOW_OR_CREATE_CONTACT] intent for a dialable
     * phone [number] with no package or component pinned, so any contacts app can open a matching
     * contact or offer to create one.
     */
    fun showOrCreateContactIntent(number: String): Intent? {
        val trimmed = number.trim()
        if (!isDialablePhoneAddress(trimmed)) return null
        return Intent(
            ContactsContract.Intents.SHOW_OR_CREATE_CONTACT,
            Uri.fromParts("tel", trimmed, null),
        )
    }

    /**
     * Open a contact in whichever contacts app handles it: prefers generic [Intent.ACTION_VIEW]
     * on [lookupUri] when resolved, and otherwise falls back to generic
     * [ContactsContract.Intents.SHOW_OR_CREATE_CONTACT] for a dialable [fallbackNumber].
     *
     * Delegates to [ExternalIntents.launch], which catches `ActivityNotFoundException` and
     * `SecurityException` and shows a message instead of crashing.
     */
    fun openContact(
        context: Context,
        lookupUri: Uri?,
        fallbackNumber: String? = null,
    ): Boolean {
        val intent = when {
            lookupUri != null -> viewContactIntent(lookupUri)
            fallbackNumber != null -> showOrCreateContactIntent(fallbackNumber)
            else -> null
        } ?: return false
        return ExternalIntents.launch(context, intent)
    }

    /**
     * Open a contact from UI: launches immediately when [lookupUri] is already resolved, or
     * resolves the lookup URI off the main thread on [Dispatchers.IO] before launching.
     */
    fun openContact(
        context: Context,
        scope: CoroutineScope,
        lookupUri: Uri?,
        address: String,
    ) {
        if (lookupUri != null) {
            openContact(context, lookupUri, address)
        } else {
            scope.launch {
                val resolved = withContext(Dispatchers.IO) {
                    CommunicateRepository.findContactLookupUri(context, address)
                }
                openContact(context, resolved, address)
            }
        }
    }

    /** Open a new-contact editor pre-filled with [number]. */
    fun createNew(context: Context, number: String) {
        if (number.isBlank()) return
        ExternalIntents.launch(
            context,
            Intent(ContactsContract.Intents.Insert.ACTION).apply {
                // Must be Contacts.CONTENT_TYPE ("vnd.android.cursor.dir/contact"). RawContacts.CONTENT_TYPE
                // is a different mimetype that editors do not register for, so it resolves to nothing.
                type = ContactsContract.Contacts.CONTENT_TYPE
                putExtra(ContactsContract.Intents.Insert.PHONE, number)
            },
        )
    }

    /**
     * Open the contact picker so [number] can be attached to a contact that already exists.
     *
     * `ACTION_INSERT_OR_EDIT` is the documented way to get the "add to existing contact" chooser; a plain
     * insert would always create a new entry.
     */
    fun addToExisting(context: Context, number: String) {
        if (number.isBlank()) return
        ExternalIntents.launch(
            context,
            Intent(Intent.ACTION_INSERT_OR_EDIT).apply {
                type = ContactsContract.Contacts.CONTENT_ITEM_TYPE
                putExtra(ContactsContract.Intents.Insert.PHONE, number)
            },
        )
    }
}
