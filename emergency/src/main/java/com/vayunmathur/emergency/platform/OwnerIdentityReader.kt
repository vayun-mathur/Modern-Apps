package com.vayunmathur.emergency.platform

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.database.CursorIndexOutOfBoundsException
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.ContactsContract
import com.vayunmathur.emergency.domain.formatPostalFallback
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.library.log.Log

private const val TAG = "OwnerIdentityReader"

private typealias CDKPostal = ContactsContract.CommonDataKinds.StructuredPostal

/** The owner's picked identity: display name plus any postal addresses. */
data class OwnerIdentity(
    val name: String,
    val addresses: List<String> = emptyList(),
) {
    override fun toString(): String = "OwnerIdentity(hasName=${name.isNotBlank()}, addressCount=${addresses.size})"
}

/**
 * Reads the owner's identity from a whole-contact pick result.
 *
 * Accepts only `content://com.android.contacts/...` URIs. Resolves per-raw-contact URIs directly
 * and falls back to aggregate/lookup contact resolution. Needs `READ_CONTACTS`; without it every
 * read returns null.
 */
class OwnerIdentityReader(
    private val context: Context,
) {
    /** Reads the identity, or null when the URI is invalid, does not resolve, or access is denied. */
    fun read(contactUri: Uri): OwnerIdentity? {
        if (!EmergencyIntents.isValidContactsUri(contactUri)) {
            Log.status(TAG, "rejecting non-contacts owner URI")
            return null
        }
        val rawId = rawContactId(contactUri) ?: return null
        val name = readDisplayName(rawId) ?: return null
        if (name.isBlank()) return null
        return OwnerIdentity(name, readAddresses(rawId))
    }

    private fun rawContactId(contactUri: Uri): Long? {
        val segments = contactUri.pathSegments
        // Raw-contact URI from our picker: content://.../raw_contacts/<rawId>.
        if (segments.size >= 2 && segments[0] == ContactsContract.RawContacts.CONTENT_URI.lastPathSegment) {
            return segments[1].toLongOrNull()
        }
        // Aggregate contact URI: content://.../contacts/<id> or .../contacts/lookup/<key>/<id>.
        val contactId = aggregateContactId(contactUri) ?: return null
        return firstRawContactId(contactId)
    }

    private fun aggregateContactId(contactUri: Uri): Long? {
        if (contactUri.path?.contains("/lookup/") == true) {
            return try {
                ContactsContract.Contacts
                    .lookupContact(context.contentResolver, contactUri)
                    ?.let { ContentUris.parseId(it) }
            } catch (e: SecurityException) {
                Log.status(TAG, "unable to resolve contact lookup URI", e)
                null
            } catch (e: IllegalArgumentException) {
                Log.status(TAG, "unable to resolve contact lookup URI", e)
                null
            } catch (e: NumberFormatException) {
                Log.status(TAG, "unable to parse contact lookup id", e)
                null
            }
        }
        return contactUri.lastPathSegment?.toLongOrNull()
    }

    private fun firstRawContactId(contactId: Long): Long? {
        val cursor =
            querySafe(
                uri = ContactsContract.RawContacts.CONTENT_URI,
                projection = arrayOf(ContactsContract.RawContacts._ID),
                selection =
                    "${ContactsContract.RawContacts.CONTACT_ID} = ? AND " +
                        "${ContactsContract.RawContacts.DELETED} = 0",
                selectionArgs = arrayOf(contactId.toString()),
                sortOrder = "${ContactsContract.RawContacts.STARRED} DESC, ${ContactsContract.RawContacts._ID} ASC",
                errorMessage = "unable to resolve raw contact",
            ) ?: return null
        return try {
            cursor.use {
                if (!it.moveToFirst()) return null
                it.getLong(0)
            }
        } catch (e: SQLiteException) {
            Log.status(TAG, "unable to read raw contact id", e)
            null
        } catch (e: IllegalStateException) {
            Log.status(TAG, "unable to read raw contact id", e)
            null
        } catch (e: CursorIndexOutOfBoundsException) {
            Log.status(TAG, "unable to read raw contact id", e)
            null
        }
    }

    private fun readDisplayName(rawId: Long): String? {
        val uri =
            ContentUris.withAppendedId(
                ContactsContract.RawContacts.CONTENT_URI,
                rawId,
            )
        val cursor =
            querySafe(
                uri = uri,
                projection = arrayOf(ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY),
                errorMessage = "unable to read owner display name",
            ) ?: return null
        return try {
            cursor.use {
                if (!it.moveToNext()) return null
                it.getString(0).orEmpty()
            }
        } catch (e: SQLiteException) {
            Log.status(TAG, "unable to decode owner display name", e)
            null
        } catch (e: IllegalStateException) {
            Log.status(TAG, "unable to decode owner display name", e)
            null
        } catch (e: CursorIndexOutOfBoundsException) {
            Log.status(TAG, "unable to decode owner display name", e)
            null
        }
    }

    private fun readAddresses(rawId: Long): List<String> {
        val cursor =
            querySafe(
                uri = ContactsContract.Data.CONTENT_URI,
                projection =
                    arrayOf(
                        CDKPostal.FORMATTED_ADDRESS,
                        CDKPostal.STREET,
                        CDKPostal.CITY,
                        CDKPostal.REGION,
                        CDKPostal.POSTCODE,
                        CDKPostal.COUNTRY,
                    ),
                selection =
                    "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND " +
                        "${ContactsContract.Data.MIMETYPE} = ?",
                selectionArgs = arrayOf(rawId.toString(), CDKPostal.CONTENT_ITEM_TYPE),
                errorMessage = "unable to read owner addresses",
            ) ?: return emptyList()
        return try {
            cursor.use {
                val addresses = mutableListOf<String>()
                while (it.moveToNext()) {
                    val formatted = it.getString(0)
                    val address =
                        if (!formatted.isNullOrBlank()) {
                            formatted
                        } else {
                            formatPostalFallback(
                                street = it.getString(1),
                                city = it.getString(2),
                                region = it.getString(3),
                                postcode = it.getString(4),
                                country = it.getString(5),
                            )
                        }
                    if (address.isNotBlank()) addresses += address
                }
                addresses.distinct()
            }
        } catch (e: SQLiteException) {
            Log.status(TAG, "unable to decode owner addresses", e)
            emptyList()
        } catch (e: IllegalStateException) {
            Log.status(TAG, "unable to decode owner addresses", e)
            emptyList()
        } catch (e: CursorIndexOutOfBoundsException) {
            Log.status(TAG, "unable to decode owner addresses", e)
            emptyList()
        }
    }

    private fun querySafe(
        uri: Uri,
        projection: Array<String>?,
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        sortOrder: String? = null,
        errorMessage: String,
    ): Cursor? =
        try {
            context.contentResolver.query(uri, projection, selection, selectionArgs, sortOrder)
        } catch (e: SecurityException) {
            Log.status(TAG, errorMessage, e)
            null
        } catch (e: SQLiteException) {
            Log.status(TAG, errorMessage, e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, errorMessage, e)
            null
        } catch (e: IllegalStateException) {
            Log.status(TAG, errorMessage, e)
            null
        }
}
