package com.vayunmathur.contacts.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import androidx.core.net.toUri
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimRecord
import com.vayunmathur.library.log.Log

/**
 * Legacy `content://icc/adn` (`IccProvider`) backend.
 *
 * Serves two roles alongside `SimPhonebookContract`:
 * 1. USIM email (`EF_EMAIL`) and ANR (`EF_ANR`) bridge — reading, enriching, and writing
 *    delimited fields that `SimPhonebookContract.SimRecords` does not expose.
 * 2. Complete fallback on hosts or OEM builds where `SimPhonebookContract` is unavailable.
 */
internal object LegacyIccAdnBackend {
    private const val TAG = "LegacyIccAdnBackend"
    const val BASE_URI: String = "content://icc/adn"

    fun uriFor(subId: Int?): Uri = if (subId != null) "$BASE_URI/subId/$subId".toUri() else BASE_URI.toUri()

    // Broad catch is deliberate: OEM ICC providers throw undocumented RuntimeExceptions.
    @Suppress("TooGenericExceptionCaught")
    fun query(
        context: Context,
        uri: Uri,
        subId: Int?,
    ): List<SimRecord> {
        val rows = mutableListOf<SimRecord>()
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.count == 0) return emptyList()
                val cols = LegacyIccColumns(cursor)
                while (cursor.moveToNext()) {
                    readRow(cursor, cols, subId)?.let { rows += it }
                }
            }
        } catch (e: SecurityException) {
            Log.status(TAG, "SecurityException querying $uri", e)
        } catch (e: Exception) {
            Log.status(TAG, "Failed querying $uri", e)
        }
        return rows
    }

    /**
     * Enriches `SimPhonebookContract` records with USIM `EF_EMAIL` / `EF_ANR` fields read
     * from `content://icc/adn`, matching by slot/_id first and then `(name, number)` order.
     */
    fun enrichWithExtras(
        modern: List<SimRecord>,
        legacy: List<SimRecord>,
    ): List<SimRecord> {
        if (modern.isEmpty() || legacy.isEmpty()) return modern
        if (legacy.none { it.emails != null || it.anrs != null }) return modern
        val used = BooleanArray(legacy.size)
        return modern.map { row ->
            val matchIdx = findMatch(row, legacy, used)
            if (matchIdx < 0) {
                row
            } else {
                used[matchIdx] = true
                val extra = legacy[matchIdx]
                row.copy(emails = extra.emails, anrs = extra.anrs)
            }
        }
    }

    // Broad catch is deliberate: OEM ICC providers throw undocumented RuntimeExceptions.
    @Suppress("TooGenericExceptionCaught")
    fun insert(
        context: Context,
        subId: Int?,
        name: String,
        number: String,
        cleanEmail: String?,
    ): SimWriteResult.Success? =
        try {
            val uri = uriFor(subId)
            val values =
                ContentValues().apply {
                    put("tag", name)
                    put("number", number)
                    cleanEmail?.let { put("emails", it) }
                }
            if (context.contentResolver.insert(uri, values) == null) {
                null
            } else {
                SimPhonebookStore.notifySimChanged(context, uri, subId)
                SimWriteResult.Success(
                    SimRecord(
                        rawId = -1L,
                        name = name,
                        number = number,
                        emails = cleanEmail,
                        subscriptionId = subId,
                        recordNumber = null,
                    ),
                )
            }
        } catch (e: Exception) {
            Log.status(TAG, "Legacy ICC insert failed", e)
            null
        }

    /**
     * Whole-record update via `content://icc/adn` (`tag`/`number`/`emails`/`anrs` -> `new*`),
     * with pre/post count check to remove an un-replaced old row left by Android 16's
     * inserting-on-miss modem phonebook cache without touching sibling duplicates.
     *
     * Broad catch is deliberate: OEM ICC providers throw undocumented RuntimeExceptions.
     */
    @Suppress("TooGenericExceptionCaught")
    fun updateWithCleanup(
        context: Context,
        targetSubId: Int?,
        request: SimUpdateRequest,
        cleanEmail: String?,
    ): SimWriteResult? =
        try {
            val old = request.old
            val uri = uriFor(targetSubId)
            val preRows = query(context, uri, old.subscriptionId)
            val preEditOldCount = preRows.count { sameEditableFields(it, old.name, old.number, old.emails) }
            val oldAnrs = SimIdentity.normalizeDelimited(old.anrs, ':').orEmpty()
            val values =
                ContentValues().apply {
                    put("tag", old.name)
                    put("number", old.number)
                    put("emails", SimIdentity.normalizeDelimited(old.emails, ',').orEmpty())
                    put("anrs", oldAnrs)
                    put("newTag", request.name)
                    put("newNumber", request.number)
                    put("newEmails", cleanEmail.orEmpty())
                    put("newAnrs", oldAnrs)
                }
            if (context.contentResolver.update(uri, values, null, null) <= 0) {
                null
            } else if (!cleanupInsertingDuplicate(context, uri, request, cleanEmail, preEditOldCount)) {
                SimWriteResult.Failed
            } else {
                SimPhonebookStore.notifySimChanged(context, uri, targetSubId)
                SimWriteResult.Success(
                    old.copy(
                        name = request.name,
                        number = request.number,
                        emails = cleanEmail,
                        subscriptionId = targetSubId,
                    ),
                )
            }
        } catch (e: Exception) {
            Log.status(TAG, "Legacy ICC update failed", e)
            null
        }

    fun delete(
        context: Context,
        record: SimRecord,
        activeSubIds: List<Int>,
    ): Boolean {
        if (record.subscriptionId != null) {
            return deleteSingle(context, uriFor(record.subscriptionId), record)
        }
        // Stop after the first matching URI deletes one row: BASE_URI aliases the default
        // subscription, so falling through would delete a sibling duplicate entry.
        for (sid in activeSubIds) {
            if (deleteSingle(context, uriFor(sid), record)) return true
        }
        return deleteSingle(context, BASE_URI.toUri(), record)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deleteSingle(
        context: Context,
        uri: Uri,
        record: SimRecord,
    ): Boolean {
        val tag = "'${record.name}'"
        val number = "'${record.number}'"
        val emails = SimIdentity.normalizeDelimited(record.emails, ',')
        val anrs = SimIdentity.normalizeDelimited(record.anrs, ':')
        val full =
            buildString {
                append("tag=$tag AND number=$number")
                if (emails != null) append(" AND emails='$emails'")
                if (anrs != null) append(" AND anrs='$anrs'")
            }
        val variants =
            listOfNotNull(
                full,
                "tag=$tag AND number=$number",
                "name=$tag AND number=$number",
                "number=$number".takeIf { record.number.isNotBlank() },
            )
        for (where in variants) {
            try {
                if (context.contentResolver.delete(uri, where, null) > 0) {
                    SimPhonebookStore.notifySimChanged(context, uri, record.subscriptionId)
                    return true
                }
            } catch (e: Exception) {
                Log.debug(TAG, "Legacy SIM delete variant failed", e)
            }
        }
        return false
    }

    private fun cleanupInsertingDuplicate(
        context: Context,
        uri: Uri,
        request: SimUpdateRequest,
        cleanEmail: String?,
        preEditOldCount: Int,
    ): Boolean {
        val old = request.old
        val edited =
            old.name != request.name ||
                old.number != request.number ||
                old.emails.orEmpty() != cleanEmail.orEmpty()
        if (!edited || preEditOldCount <= 0) return true
        val postRows = query(context, uri, old.subscriptionId)
        val postOldRows = postRows.filter { sameEditableFields(it, old.name, old.number, old.emails) }
        if (postOldRows.size < preEditOldCount) return true
        val newPresent = postRows.any { sameEditableFields(it, request.name, request.number, cleanEmail) }
        if (!newPresent) return true
        val target =
            postOldRows.firstOrNull { old.rawId >= 0L && it.rawId == old.rawId }
                ?: postOldRows.first()
        return deleteSingle(context, uri, target)
    }

    private fun sameEditableFields(
        row: SimRecord,
        name: String,
        number: String,
        email: String?,
    ): Boolean = row.name == name && row.number == number && row.emails.orEmpty() == email.orEmpty()

    private fun findMatch(
        row: SimRecord,
        legacy: List<SimRecord>,
        used: BooleanArray,
    ): Int {
        val slot = row.recordNumber?.toLong()
        if (slot != null) {
            val byId =
                legacy.indices.firstOrNull { idx ->
                    !used[idx] &&
                        legacy[idx].rawId == slot &&
                        legacy[idx].name == row.name &&
                        legacy[idx].number == row.number
                }
            if (byId != null) return byId
        }
        return legacy.indices.firstOrNull { idx ->
            !used[idx] && legacy[idx].name == row.name && legacy[idx].number == row.number
        } ?: -1
    }

    private class LegacyIccColumns(
        cursor: Cursor,
    ) {
        val nameIdx = pick(cursor, "name", "tag")
        val numberIdx = pick(cursor, "number", "newNumber")
        val emailsIdx = pick(cursor, "emails", "email")
        val anrsIdx = cursor.getColumnIndex("anrs")
        val idIdx = cursor.getColumnIndex("_id")

        private fun pick(
            cursor: Cursor,
            primary: String,
            fallback: String,
        ): Int =
            when {
                cursor.getColumnIndex(primary) != -1 -> cursor.getColumnIndex(primary)
                cursor.getColumnIndex(fallback) != -1 -> cursor.getColumnIndex(fallback)
                else -> -1
            }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun readRow(
        cursor: Cursor,
        cols: LegacyIccColumns,
        subId: Int?,
    ): SimRecord? =
        try {
            val name = if (cols.nameIdx != -1) cursor.getString(cols.nameIdx)?.trim().orEmpty() else ""
            val number =
                if (cols.numberIdx != -1) cursor.getString(cols.numberIdx)?.trim().orEmpty() else ""
            if (name.isEmpty() && number.isEmpty()) {
                null
            } else {
                val rawEmails = if (cols.emailsIdx != -1) cursor.getString(cols.emailsIdx) else null
                val rawAnrs = if (cols.anrsIdx != -1) cursor.getString(cols.anrsIdx) else null
                val rawId =
                    if (cols.idIdx != -1) {
                        runCatching { cursor.getLong(cols.idIdx) }.getOrDefault(-1L)
                    } else {
                        -1L
                    }
                SimRecord(
                    rawId = rawId,
                    name = name,
                    number = number,
                    emails = SimIdentity.normalizeDelimited(rawEmails, ','),
                    subscriptionId = subId,
                    anrs = SimIdentity.normalizeDelimited(rawAnrs, ':'),
                    recordNumber = null,
                )
            }
        } catch (e: Exception) {
            Log.status(TAG, "Skipping malformed SIM row", e)
            null
        }
}
