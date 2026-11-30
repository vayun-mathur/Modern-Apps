package com.vayunmathur.emergency.platform

import android.content.ContentResolver
import android.content.ContentUris
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import com.vayunmathur.library.log.Log
import com.vayunmathur.emergency.data.EmergencyContact
import java.io.ByteArrayInputStream

private const val TAG = "EmergencyContactReader"

/**
 * Reads emergency contacts from the contacts provider.
 *
 * Mirrors GrapheneOS's `EmergencyContactManager`: name, number, type label and photo are read
 * from the stored `CommonDataKinds.Phone.CONTENT_URI`; `isValid` re-checks that the URI still
 * resolves so contacts deleted from the address book can be pruned. Needs `READ_CONTACTS`
 * (a normal runtime grant); without it every read returns null and the UI must prompt.
 */
class ContactReader(
    private val resolver: ContentResolver,
    private val resources: Resources,
) {

    /** Reads one contact, or null when the URI no longer resolves or access is denied. */
    fun read(phoneUri: Uri): EmergencyContact? =
        (readOutcome(phoneUri) as? ReadOutcome.Found)?.contact

    /** Reads all URIs, silently dropping ones that no longer resolve. */
    fun readAll(uris: List<Uri>): List<EmergencyContact> = uris.mapNotNull { read(it) }

    /**
     * Reads all URIs for a persistence decision (pruning), or null when any
     * URI could not be read at all (query threw or returned no cursor - a
     * permission/provider failure, not a deletion). Callers must not persist
     * a pruned list from an inconclusive read: a transient failure would
     * permanently erase contacts that still exist. A URI whose query
     * succeeds but returns no usable row is definitively gone and is dropped.
     */
    fun readAllForPrune(uris: List<Uri>): List<EmergencyContact>? {
        val resolved = ArrayList<EmergencyContact>(uris.size)
        for (uri in uris) {
            when (val outcome = readOutcome(uri)) {
                is ReadOutcome.Found -> resolved += outcome.contact
                ReadOutcome.Deleted -> Unit // definitively gone; drop it
                ReadOutcome.Unknown -> return null
            }
        }
        return resolved
    }

    /** Outcome of one contact read: found, definitively gone, or unreadable. */
    private sealed interface ReadOutcome {
        /** The URI resolved to a displayable contact. */
        class Found(val contact: EmergencyContact) : ReadOutcome

        /** The query succeeded but the row (or its number) is gone. */
        data object Deleted : ReadOutcome

        /** The query itself failed; nothing is known about the contact. */
        data object Unknown : ReadOutcome
    }

    private fun readOutcome(phoneUri: Uri): ReadOutcome {
        val cursor = runCatching {
            resolver.query(
                phoneUri,
                arrayOf(
                    ContactsContract.Contacts.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LABEL,
                    ContactsContract.Contacts.Photo.PHOTO_ID,
                ),
                null, null, null,
            )
        }.getOrElse {
            Log.status(TAG, "unable to read contact $phoneUri", it)
            return ReadOutcome.Unknown
        } ?: return ReadOutcome.Unknown
        cursor.use {
            if (!it.moveToNext()) return ReadOutcome.Deleted
            val name = it.getString(0).orEmpty()
            val number = it.getString(1).orEmpty()
            if (number.isBlank()) return ReadOutcome.Deleted
            val type = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                resources, it.getInt(2), it.getString(3),
            ).toString()
            val photo = readPhoto(it.getLong(4))
            return ReadOutcome.Found(EmergencyContact(phoneUri, name, number, type, photo))
        }
    }

    /** True when [phoneUri] is non-null and still resolves to a number. */
    fun isValid(phoneUri: Uri?): Boolean {
        if (phoneUri == null) return false
        val cursor = runCatching {
            resolver.query(phoneUri, null, null, null, null)
        }.getOrElse {
            Log.status(TAG, "unable to validate contact $phoneUri", it)
            return false
        } ?: return false
        cursor.use { return it.moveToFirst() }
    }

    private fun readPhoto(photoId: Long): Bitmap? {
        if (photoId <= 0) return null
        val photoUri = ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, photoId)
        val cursor = runCatching {
            resolver.query(
                photoUri, arrayOf(ContactsContract.Contacts.Photo.PHOTO), null, null, null,
            )
        }.getOrNull() ?: return null
        cursor.use {
            if (!it.moveToNext()) return null
            val data = it.getBlob(0) ?: return null
            return runCatching { BitmapFactory.decodeStream(ByteArrayInputStream(data)) }.getOrNull()
        }
    }
}
