package com.vayunmathur.auto.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log

/** Direction of one recent phone call in [CarPhoneDirectory]. */
enum class CallDirection {
    INCOMING,
    OUTGOING,
    MISSED,
}

/** One recent call entry shown in the built-in Coolwalk Phone app's Recents tab. */
data class RecentCallItem(
    val id: String,
    val name: String?,
    val number: String,
    val timestampMs: Long,
    val direction: CallDirection,
)

/** One contact / favorite phone entry shown in the built-in Coolwalk Phone app's Contacts tab. */
data class PhoneContactItem(
    val id: String,
    val name: String,
    val number: String,
    val starred: Boolean = false,
)

/** Combined snapshot of phone directory data and runtime permission flags. */
data class PhoneDirectorySnapshot(
    val recents: List<RecentCallItem> = emptyList(),
    val contacts: List<PhoneContactItem> = emptyList(),
    val hasCallLogPermission: Boolean = false,
    val hasContactsPermission: Boolean = false,
    val hasCallPermission: Boolean = false,
)

/**
 * Loads Recents (`CallLog.Calls`) and Contacts/Favorites (`ContactsContract`)
 * and places calls via [TelecomManager], strictly permission-gated and
 * fail-closed so missing permissions or absent telephony hardware never crash.
 */
object CarPhoneDirectory {
    private const val TAG = "MaAuto.PhoneDir"
    private const val MAX_RECENTS = 30
    private const val MAX_CONTACTS = 60

    /** Loads the current recents, contacts/favorites, and permission flags. Call off main thread. */
    fun load(context: Context): PhoneDirectorySnapshot {
        val hasCallLog = hasPermission(context, Manifest.permission.READ_CALL_LOG)
        val hasContacts = hasPermission(context, Manifest.permission.READ_CONTACTS)
        val hasCall = hasPermission(context, Manifest.permission.CALL_PHONE)
        return PhoneDirectorySnapshot(
            recents = if (hasCallLog) loadRecents(context) else emptyList(),
            contacts = if (hasContacts) loadContacts(context) else emptyList(),
            hasCallLogPermission = hasCallLog,
            hasContactsPermission = hasContacts,
            hasCallPermission = hasCall,
        )
    }

    /**
     * Places an outgoing call to [rawNumber] via [TelecomManager] when `CALL_PHONE`
     * is granted. Returns true if the call request was accepted, false otherwise.
     */
    @SuppressLint("MissingPermission")
    fun placeCall(
        context: Context,
        rawNumber: String,
    ): Boolean {
        val number = sanitizeDialNumber(rawNumber)
        if (number.isBlank()) return false
        if (!hasPermission(context, Manifest.permission.CALL_PHONE)) {
            Log.status(TAG, "CALL_PHONE not granted; cannot place call")
            return false
        }
        val uri = Uri.fromParts("tel", number, null)
        val telecom = context.getSystemService(TelecomManager::class.java)
        if (telecom != null) {
            val placed =
                runCatching {
                    telecom.placeCall(uri, Bundle())
                    true
                }.onFailure { err ->
                    Log.status(TAG, "TelecomManager.placeCall failed", err)
                }.getOrDefault(false)
            if (placed) return true
        }
        return runCatching {
            val callIntent =
                Intent(Intent.ACTION_CALL, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(callIntent)
            true
        }.onFailure { err ->
            Log.status(TAG, "ACTION_CALL fallback failed", err)
        }.getOrDefault(false)
    }

    /**
     * Resolves a contact's display name for [rawNumber] via `ContactsContract.PhoneLookup`
     * when `READ_CONTACTS` is granted. Fail-closed; returns null when missing or unavailable.
     */
    fun lookupCallerName(
        context: Context,
        rawNumber: String?,
    ): String? {
        val number = rawNumber?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) return null
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver
                .query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getString(0)?.takeIf(String::isNotBlank)
                    } else {
                        null
                    }
                }
        }.onFailure { err ->
            Log.dev(TAG, "caller lookup failed: ${err.message}")
        }.getOrNull()
    }

    /** Strips any characters outside valid DTMF/dialable symbols (`0-9`, `+`, `*`, `#`). */
    internal fun sanitizeDialNumber(raw: String): String =
        buildString(raw.length) {
            for (ch in raw) {
                if (ch.isDigit() || ch in DIALABLE_SYMBOLS) append(ch)
            }
        }

    private val DIALABLE_SYMBOLS = setOf('+', '*', '#')

    /** Maps a [CallLog.Calls] type constant to [CallDirection]. */
    internal fun mapCallType(type: Int): CallDirection =
        when (type) {
            CallLog.Calls.OUTGOING_TYPE -> CallDirection.OUTGOING
            CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE ->
                CallDirection.MISSED
            else -> CallDirection.INCOMING
        }

    private fun hasPermission(
        context: Context,
        permission: String,
    ): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun loadRecents(context: Context): List<RecentCallItem> {
        val projection =
            arrayOf(
                CallLog.Calls._ID,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.NUMBER,
                CallLog.Calls.DATE,
                CallLog.Calls.TYPE,
            )
        return runCatching {
            val items = mutableListOf<RecentCallItem>()
            context.contentResolver
                .query(
                    CallLog.Calls.CONTENT_URI,
                    projection,
                    null,
                    null,
                    "${CallLog.Calls.DATE} DESC",
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(CallLog.Calls._ID)
                    val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                    val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                    val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                    val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                    while (cursor.moveToNext() && items.size < MAX_RECENTS) {
                        val number = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                        if (number.isBlank()) continue
                        val id = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else "${items.size}"
                        val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.takeIf(String::isNotBlank) else null
                        val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                        val type = if (typeIdx >= 0) cursor.getInt(typeIdx) else CallLog.Calls.INCOMING_TYPE
                        items += RecentCallItem(id, name, number, date, mapCallType(type))
                    }
                }
            items
        }.onFailure { err ->
            Log.status(TAG, "failed reading CallLog", err)
        }.getOrDefault(emptyList())
    }

    private fun loadContacts(context: Context): List<PhoneContactItem> {
        val projection =
            arrayOf(
                ContactsContract.CommonDataKinds.Phone._ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.STARRED,
            )
        val sortOrder =
            "${ContactsContract.CommonDataKinds.Phone.STARRED} DESC, " +
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        return runCatching {
            val items = mutableListOf<PhoneContactItem>()
            val seenNumbers = hashSetOf<String>()
            context.contentResolver
                .query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    projection,
                    null,
                    null,
                    sortOrder,
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone._ID)
                    val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    val starIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.STARRED)
                    while (cursor.moveToNext() && items.size < MAX_CONTACTS) {
                        val number = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                        val normalized = sanitizeDialNumber(number)
                        if (normalized.isBlank() || !seenNumbers.add(normalized)) continue
                        val id = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else "${items.size}"
                        val name =
                            (if (nameIdx >= 0) cursor.getString(nameIdx) else null)
                                ?.takeIf(String::isNotBlank)
                                ?: number
                        val starred = if (starIdx >= 0) cursor.getInt(starIdx) != 0 else false
                        items += PhoneContactItem(id, name, number, starred)
                    }
                }
            items
        }.onFailure { err ->
            Log.status(TAG, "failed reading Contacts", err)
        }.getOrDefault(emptyList())
    }
}
