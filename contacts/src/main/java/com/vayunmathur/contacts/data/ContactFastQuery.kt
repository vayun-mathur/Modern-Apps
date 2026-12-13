package com.vayunmathur.contacts.data

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.provider.ContactsContract
import androidx.core.database.getStringOrNull
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.RINGTONE_SILENT

/** Lightweight per-raw-contact summary for the fast Phase-1 startup list pass. */
internal data class ListRowSummary(
    val names: List<Name>,
    val photoThumbnailUri: String?,
)

/** Scalar columns read from `ContactsContract.RawContacts` for both fast and full loads. */
internal data class RawContactInfo(
    val id: Long,
    val displayName: String?,
    val isFavorite: Boolean,
    val accountName: String?,
    val accountType: String?,
    val customRingtone: String?,
)

private val RAW_CONTACTS_PROJECTION =
    arrayOf(
        ContactsContract.RawContacts._ID,
        ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY,
        ContactsContract.RawContacts.STARRED,
        ContactsContract.RawContacts.ACCOUNT_NAME,
        ContactsContract.RawContacts.ACCOUNT_TYPE,
        ContactsContract.RawContacts.CUSTOM_RINGTONE,
    )

private val LIST_SUMMARY_PROJECTION =
    arrayOf(
        ContactsContract.Data.RAW_CONTACT_ID,
        ContactsContract.Data._ID,
        ContactsContract.Data.MIMETYPE,
        ContactsContract.Data.DATA2,
        ContactsContract.Data.DATA3,
        ContactsContract.Data.DATA4,
        ContactsContract.Data.DATA5,
        ContactsContract.Data.DATA6,
        ContactsContract.Data.PHOTO_THUMBNAIL_URI,
    )

/**
 * The provider spells "do not ring" as an empty CUSTOM_RINGTONE and "system default"
 * as NULL, so translate between that and the shared [RINGTONE_SILENT] sentinel.
 */
internal fun ringtoneFromProvider(stored: String?): String? =
    if (stored != null && stored.isEmpty()) RINGTONE_SILENT else stored

internal fun loadRawContacts(
    context: Context,
    contactId: Long?,
): List<RawContactInfo> {
    val rawContacts = mutableListOf<RawContactInfo>()
    try {
        // DELETED = 0 matters even though delete() hard-deletes: an account with a real
        // sync adapter legitimately leaves a tombstone until that adapter runs, and a
        // tombstoned row still carries DISPLAY_NAME_PRIMARY while its Data rows are
        // already gone. Without this filter processDetails() rebuilds a name-only
        // contact from that column, so the contact appears to survive deletion and any
        // edit to it silently fails to persist.
        queryRawContacts(context.contentResolver, contactId, rawContacts)
    } catch (e: android.database.SQLException) {
        Log.error("Contact", "Error querying contacts", e)
    } catch (e: IllegalArgumentException) {
        Log.error("Contact", "Error querying contacts", e)
    } catch (e: SecurityException) {
        Log.error("Contact", "Error querying contacts", e)
    }
    return rawContacts
}

private fun queryRawContacts(
    contentResolver: ContentResolver,
    contactId: Long?,
    rawContacts: MutableList<RawContactInfo>,
) {
    contentResolver
        .query(
            ContactsContract.RawContacts.CONTENT_URI,
            RAW_CONTACTS_PROJECTION,
            buildString {
                append("${ContactsContract.RawContacts.DELETED} = 0")
                if (contactId != null) {
                    append(" AND ${ContactsContract.RawContacts._ID} = ?")
                }
            },
            contactId?.let { arrayOf(it.toString()) },
            null,
        )?.use { cursor ->
            collectRawContacts(cursor, rawContacts)
        }
}

private fun collectRawContacts(
    cursor: Cursor,
    rawContacts: MutableList<RawContactInfo>,
) {
    val idIdx = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts._ID)
    val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY)
    val starredIdx = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts.STARRED)
    val accountNameIdx = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts.ACCOUNT_NAME)
    val accountTypeIdx = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts.ACCOUNT_TYPE)
    val ringtoneIdx = cursor.getColumnIndexOrThrow(ContactsContract.RawContacts.CUSTOM_RINGTONE)

    while (cursor.moveToNext()) {
        rawContacts +=
            RawContactInfo(
                id = cursor.getLong(idIdx),
                displayName = cursor.getStringOrNull(nameIdx),
                isFavorite = cursor.getInt(starredIdx) == 1,
                accountName = cursor.getStringOrNull(accountNameIdx),
                accountType = cursor.getStringOrNull(accountTypeIdx),
                customRingtone = ringtoneFromProvider(cursor.getStringOrNull(ringtoneIdx)),
            )
    }
}

/**
 * Fast list-only query: fetches only `StructuredName` rows and `PHOTO_THUMBNAIL_URI`
 * without projecting `DATA15` photo BLOBs or scanning other detail mimetypes.
 */
internal fun getListRowSummariesInternal(context: Context): Map<Long, ListRowSummary> {
    val namesMap = mutableMapOf<Long, MutableList<Name>>()
    val thumbnailMap = mutableMapOf<Long, String>()
    try {
        context.contentResolver
            .query(
                ContactsContract.Data.CONTENT_URI,
                LIST_SUMMARY_PROJECTION,
                "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(CDKSName.CONTENT_ITEM_TYPE),
                null,
            )?.use { cursor ->
                collectListRowSummaries(cursor, namesMap, thumbnailMap)
            }
    } catch (e: android.database.SQLException) {
        Log.error("Contact", "Error querying fast contact names", e)
    } catch (e: IllegalArgumentException) {
        Log.error("Contact", "Error querying fast contact names", e)
    } catch (e: SecurityException) {
        Log.error("Contact", "Error querying fast contact names", e)
    }
    val allIds = namesMap.keys + thumbnailMap.keys
    return allIds.associateWith { rawId ->
        ListRowSummary(
            names = namesMap[rawId].distinctOrEmpty(),
            photoThumbnailUri = thumbnailMap[rawId],
        )
    }
}

private fun collectListRowSummaries(
    cursor: Cursor,
    namesMap: MutableMap<Long, MutableList<Name>>,
    thumbnailMap: MutableMap<Long, String>,
) {
    val rawIdIdx = cursor.getColumnIndexOrThrow(ContactsContract.Data.RAW_CONTACT_ID)
    val idIdx = cursor.getColumnIndexOrThrow(ContactsContract.Data._ID)
    val mimeIdx = cursor.getColumnIndexOrThrow(ContactsContract.Data.MIMETYPE)
    val d2Idx = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA2)
    val d3Idx = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA3)
    val d4Idx = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA4)
    val d5Idx = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA5)
    val d6Idx = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA6)
    val thumbIdx = cursor.getColumnIndex(ContactsContract.Data.PHOTO_THUMBNAIL_URI)
    while (cursor.moveToNext()) {
        if (cursor.getString(mimeIdx) != CDKSName.CONTENT_ITEM_TYPE) continue
        val rawId = cursor.getLong(rawIdIdx)
        val dataId = cursor.getLong(idIdx)
        val name =
            Name(
                id = dataId,
                namePrefix = cursor.getStringOrNull(d4Idx) ?: "",
                firstName = cursor.getStringOrNull(d2Idx) ?: "",
                middleName = cursor.getStringOrNull(d5Idx) ?: "",
                lastName = cursor.getStringOrNull(d3Idx) ?: "",
                nameSuffix = cursor.getStringOrNull(d6Idx) ?: "",
            )
        namesMap.getOrPut(rawId) { mutableListOf() }.add(name)
        if (thumbIdx >= 0 && rawId !in thumbnailMap) {
            val uri = cursor.getStringOrNull(thumbIdx)?.takeIf { it.isNotBlank() }
            if (uri != null) thumbnailMap[rawId] = uri
        }
    }
}
