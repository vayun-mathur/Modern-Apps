package com.vayunmathur.emergency.platform

import android.content.ContentResolver
import android.content.ContentUris
import android.content.res.Resources
import android.database.Cursor
import android.database.CursorIndexOutOfBoundsException
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import com.vayunmathur.emergency.data.EmergencyContact
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.library.log.Log
import java.io.ByteArrayInputStream

private const val TAG = "EmergencyContactReader"

/**
 * Reads emergency contacts from the contacts provider.
 *
 * Mirrors GrapheneOS's `EmergencyContactManager`: name, number, type label and photo are read
 * from the stored `CommonDataKinds.Phone.CONTENT_URI`; `isValid` re-checks that the URI still
 * resolves so contacts deleted from the address book can be pruned. Rejects URIs outside
 * [ContactsContract.AUTHORITY] before querying [ContentResolver].
 */
class ContactReader(
    private val resolver: ContentResolver,
    private val resources: Resources,
) {
    /** Reads one contact, or null when the URI no longer resolves or access is denied. */
    fun read(phoneUri: Uri): EmergencyContact? = (readOutcome(phoneUri) as? ReadOutcome.Found)?.contact

    /** Reads all URIs, silently dropping ones that no longer resolve. */
    fun readAll(uris: List<Uri>): List<EmergencyContact> = uris.mapNotNull { read(it) }

    /**
     * Reads all URIs for a persistence decision (pruning), or null when any URI could not be
     * read at all (query threw or returned no cursor). Callers must not persist a pruned list
     * from an inconclusive read.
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
        class Found(
            val contact: EmergencyContact,
        ) : ReadOutcome

        /** The query succeeded but the row (or its number) is gone. */
        data object Deleted : ReadOutcome

        /** The query itself failed; nothing is known about the contact. */
        data object Unknown : ReadOutcome
    }

    private fun readOutcome(phoneUri: Uri): ReadOutcome {
        if (!EmergencyIntents.isValidContactsUri(phoneUri)) {
            Log.status(TAG, "ignoring non-contacts URI")
            return ReadOutcome.Deleted
        }
        val cursor =
            querySafe(
                phoneUri,
                arrayOf(
                    ContactsContract.Contacts.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LABEL,
                    ContactsContract.Contacts.Photo.PHOTO_ID,
                ),
                "unable to read emergency contact",
            ) ?: return ReadOutcome.Unknown

        return try {
            cursor.use {
                if (!it.moveToNext()) return ReadOutcome.Deleted
                val name = it.getString(0).orEmpty()
                val number = it.getString(1).orEmpty()
                if (number.isBlank()) return ReadOutcome.Deleted
                val type =
                    ContactsContract.CommonDataKinds.Phone
                        .getTypeLabel(
                            resources,
                            it.getInt(2),
                            it.getString(3),
                        ).toString()
                val photo = readPhoto(it.getLong(4))
                ReadOutcome.Found(EmergencyContact(phoneUri, name, number, type, photo))
            }
        } catch (e: SQLiteException) {
            Log.status(TAG, "unable to decode emergency contact row", e)
            ReadOutcome.Unknown
        } catch (e: IllegalStateException) {
            Log.status(TAG, "unable to decode emergency contact row", e)
            ReadOutcome.Unknown
        } catch (e: IllegalArgumentException) {
            Log.status(TAG, "unable to decode emergency contact row", e)
            ReadOutcome.Unknown
        } catch (e: CursorIndexOutOfBoundsException) {
            Log.status(TAG, "unable to decode emergency contact row", e)
            ReadOutcome.Unknown
        }
    }

    /** True when [phoneUri] targets the contacts provider and still resolves to a row. */
    fun isValid(phoneUri: Uri?): Boolean {
        if (!EmergencyIntents.isValidContactsUri(phoneUri)) return false
        val validUri = phoneUri ?: return false
        val cursor = querySafe(validUri, null, "unable to validate emergency contact") ?: return false
        return try {
            cursor.use { it.moveToFirst() }
        } catch (e: SQLiteException) {
            Log.status(TAG, "unable to read contact validation cursor", e)
            false
        } catch (e: IllegalStateException) {
            Log.status(TAG, "unable to read contact validation cursor", e)
            false
        }
    }

    private fun readPhoto(photoId: Long): Bitmap? {
        if (photoId <= 0) return null
        val photoUri = ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, photoId)
        val cursor =
            querySafe(
                photoUri,
                arrayOf(ContactsContract.Contacts.Photo.PHOTO),
                "unable to query contact photo",
            ) ?: return null
        return try {
            cursor.use {
                if (!it.moveToNext()) return null
                val data = it.getBlob(0) ?: return null
                BitmapFactory.decodeStream(ByteArrayInputStream(data))
            }
        } catch (e: SQLiteException) {
            Log.debug(TAG, "unable to decode contact photo", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.debug(TAG, "unable to decode contact photo", e)
            null
        } catch (e: IllegalStateException) {
            Log.debug(TAG, "unable to decode contact photo", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.status(TAG, "out of memory decoding contact photo", e)
            null
        }
    }

    private fun querySafe(
        uri: Uri,
        projection: Array<String>?,
        errorMessage: String,
    ): Cursor? =
        try {
            resolver.query(uri, projection, null, null, null)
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
