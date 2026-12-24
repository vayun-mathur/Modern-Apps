package com.vayunmathur.web.platform

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import kotlinx.serialization.Serializable

/** W3C Contact Picker `ContactInfo` dictionary returned by `navigator.contacts.select()`. */
@Serializable
data class WebContactInfo(
    val name: List<String>? = null,
    val email: List<String>? = null,
    val tel: List<String>? = null,
)

/**
 * Implements the W3C Contact Picker API (`navigator.contacts.select` / `getProperties`) using
 * Android's system `Intent.ACTION_PICK` on `ContactsContract.Contacts.CONTENT_URI`.
 *
 * Requires ZERO `READ_CONTACTS` manifest permission: Android grants temporary read access to
 * the single contact URI chosen by the user, and querying `<pickedUri>/entities`
 * (`Contacts.Entity.CONTENT_DIRECTORY`) reads display name, email addresses, and phone numbers
 * under that temporary grant.
 */
internal class WebContactsBridge(
    private val context: Context,
    private val launchContactPicker: suspend () -> Uri?,
) {
    private val resolver: ContentResolver = context.contentResolver

    fun supportedProperties(): List<String> = SUPPORTED_PROPERTIES

    suspend fun select(properties: List<String>): List<WebContactInfo> {
        val requested = properties.filter { it in SUPPORTED_PROPERTIES }.toSet()
        if (requested.isEmpty()) {
            throw WebUsbException("TypeError", "At least one supported contact property is required")
        }
        val pickedUri = launchContactPicker() ?: return emptyList()
        val contact = readContactFromPickedUri(pickedUri, requested) ?: return emptyList()
        return listOf(contact)
    }

    internal fun readContactFromPickedUri(contactUri: Uri, requested: Set<String>): WebContactInfo? {
        val names = LinkedHashSet<String>()
        val emails = LinkedHashSet<String>()
        val tels = LinkedHashSet<String>()

        // Primary path: query the contact's Entity sub-directory using the temporary ACTION_PICK grant.
        val entityUri = Uri.withAppendedPath(contactUri, ContactsContract.Contacts.Entity.CONTENT_DIRECTORY)
        val projection = arrayOf(
            ContactsContract.Contacts.DISPLAY_NAME,
            ContactsContract.Contacts.Entity.MIMETYPE,
            ContactsContract.Contacts.Entity.DATA1,
        )
        runCatching {
            resolver.query(entityUri, projection, null, null, null)?.use { c ->
                val nameCol = c.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(ContactsContract.Contacts.Entity.MIMETYPE)
                val dataCol = c.getColumnIndex(ContactsContract.Contacts.Entity.DATA1)
                while (c.moveToNext()) {
                    if (nameCol >= 0) c.getString(nameCol)?.takeIf { it.isNotBlank() }?.let(names::add)
                    val mime = if (mimeCol >= 0) c.getString(mimeCol) else null
                    val data = if (dataCol >= 0) c.getString(dataCol)?.takeIf { it.isNotBlank() } else null
                    if (data != null) {
                        when (mime) {
                            ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE -> emails.add(data)
                            ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> tels.add(data)
                        }
                    }
                }
            }
        }

        // Fallback for DISPLAY_NAME directly on the picked contact URI if Entity projection returned none.
        if (names.isEmpty() && "name" in requested) {
            runCatching {
                resolver.query(contactUri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let(names::add)
                }
            }
        }

        if (names.isEmpty() && emails.isEmpty() && tels.isEmpty()) return null
        return WebContactInfo(
            name = if ("name" in requested) names.toList() else null,
            email = if ("email" in requested) emails.toList() else null,
            tel = if ("tel" in requested) tels.toList() else null,
        )
    }

    companion object {
        val SUPPORTED_PROPERTIES = listOf("name", "email", "tel")
    }
}
