package com.vayunmathur.contacts.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import androidx.core.net.toUri
import com.vayunmathur.contacts.domain.SimAdnPolicy
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimIdentity.trimEfPadding
import com.vayunmathur.contacts.domain.SimRecord
import com.vayunmathur.contacts.domain.SimWriteFailureReason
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
    ): List<SimRecord> =
        when (val result = queryWithStatus(context, uri, subId)) {
            is SimListResult.Loaded -> result.records
            SimListResult.Failed -> emptyList()
        }

    // Broad catch is deliberate: OEM ICC providers throw undocumented RuntimeExceptions.
    @Suppress("TooGenericExceptionCaught")
    fun queryWithStatus(
        context: Context,
        uri: Uri,
        subId: Int?,
    ): SimListResult {
        val rows = mutableListOf<SimRecord>()
        return try {
            val cursor = context.contentResolver.query(uri, null, null, null, null)
            cursor?.use { c ->
                if (c.count == 0) return SimListResult.Loaded(emptyList())
                val cols = LegacyIccColumns(c)
                while (c.moveToNext()) {
                    readRow(c, cols, subId)?.let { rows += it }
                }
            }
            SimListResult.Loaded(rows)
        } catch (e: SecurityException) {
            Log.status(TAG, "SecurityException querying $uri", e)
            SimListResult.Failed
        } catch (e: Exception) {
            Log.status(TAG, "Failed querying $uri", e)
            SimListResult.Failed
        }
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
            val preRows = query(context, uri, targetSubId)
            val preEditOldCount = preRows.count { sameEditableFields(it, old.name, old.number, old.emails) }
            val values = buildUpdateValues(old, request, cleanEmail)
            if (context.contentResolver.update(uri, values, null, null) <= 0) {
                null
            } else {
                val cleanup =
                    cleanupInsertingDuplicate(
                        CleanupParams(
                            context = context,
                            uri = uri,
                            targetSubId = targetSubId,
                            request = request,
                            cleanEmail = cleanEmail,
                            preRowCount = preRows.size,
                            preEditOldCount = preEditOldCount,
                        ),
                    )
                val effectiveEmail = if (cleanup.emailDropped) null else cleanEmail
                when (cleanup.outcome) {
                    DuplicateCleanupOutcome.FAILED -> SimWriteResult.Failed(SimWriteFailureReason.UNKNOWN)
                    DuplicateCleanupOutcome.NOT_NEEDED -> {
                        SimPhonebookStore.notifySimChanged(context, uri, targetSubId)
                        SimWriteResult.Success(
                            record =
                                old.copy(
                                    name = request.name,
                                    number = request.number,
                                    emails = effectiveEmail,
                                    subscriptionId = targetSubId,
                                ),
                            emailDropped = cleanup.emailDropped,
                        )
                    }
                    DuplicateCleanupOutcome.RELOCATED -> {
                        SimPhonebookStore.notifySimChanged(context, uri, targetSubId)
                        // The old slot was removed after an insert-on-miss into a new slot;
                        // do not pin the deleted old recordNumber in the optimistic overlay.
                        SimWriteResult.Success(
                            record =
                                old.copy(
                                    rawId = -1L,
                                    name = request.name,
                                    number = request.number,
                                    emails = effectiveEmail,
                                    subscriptionId = targetSubId,
                                    recordNumber = null,
                                ),
                            emailDropped = cleanup.emailDropped,
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.status(TAG, "Legacy ICC update failed", e)
            null
        }

    private fun buildUpdateValues(
        old: SimRecord,
        request: SimUpdateRequest,
        cleanEmail: String?,
    ): ContentValues {
        val oldAnrs = SimIdentity.normalizeDelimited(old.anrs, ':').orEmpty()
        return ContentValues().apply {
            put("tag", old.name)
            put("number", old.number)
            put("emails", SimIdentity.normalizeDelimited(old.emails, ',').orEmpty())
            put("anrs", oldAnrs)
            put("newTag", request.name)
            put("newNumber", request.number)
            put("newEmails", cleanEmail.orEmpty())
            put("newAnrs", oldAnrs)
        }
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
                // Never match by number alone for a named entry: a shared landline/family number
                // would delete a different person's SIM contact.
                "number=$number".takeIf { record.name.isBlank() && record.number.isNotBlank() },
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

    private enum class DuplicateCleanupOutcome { NOT_NEEDED, RELOCATED, FAILED }

    private data class CleanupParams(
        val context: Context,
        val uri: Uri,
        val targetSubId: Int?,
        val request: SimUpdateRequest,
        val cleanEmail: String?,
        val preRowCount: Int,
        val preEditOldCount: Int,
    )

    private data class DuplicateCleanupResult(
        val outcome: DuplicateCleanupOutcome,
        val emailDropped: Boolean = false,
    )

    private fun cleanupInsertingDuplicate(params: CleanupParams): DuplicateCleanupResult {
        val old = params.request.old
        val editedNameOrNumber =
            old.name != params.request.name ||
                SimAdnPolicy.sanitizePhoneNumber(old.number) != SimAdnPolicy.sanitizePhoneNumber(params.request.number)
        val editedEmail = SimIdentity.normalizeDelimited(old.emails, ',').orEmpty() != params.cleanEmail.orEmpty()
        if ((!editedNameOrNumber && !editedEmail) || params.preEditOldCount <= 0) {
            return DuplicateCleanupResult(DuplicateCleanupOutcome.NOT_NEEDED)
        }
        val postRows = query(params.context, params.uri, params.targetSubId)
        val postOldRows = postRows.filter { sameEditableFields(it, old.name, old.number, old.emails) }
        val newPresentExact =
            postRows.any { sameEditableFields(it, params.request.name, params.request.number, params.cleanEmail) }
        val emailDropped =
            detectDroppedEmail(params, postRows, postOldRows.size, editedNameOrNumber, newPresentExact)
        val rowCountGrew = postRows.size > params.preRowCount
        val duplicateInserted =
            postOldRows.size > params.preEditOldCount ||
                (postOldRows.size == params.preEditOldCount && (rowCountGrew || newPresentExact))
        if (!duplicateInserted) {
            return DuplicateCleanupResult(DuplicateCleanupOutcome.NOT_NEEDED, emailDropped = emailDropped)
        }
        val deleted = deleteStaleOldCopy(params, postOldRows)
        val outcome = if (deleted) DuplicateCleanupOutcome.RELOCATED else DuplicateCleanupOutcome.FAILED
        return DuplicateCleanupResult(outcome, emailDropped = emailDropped)
    }

    private fun detectDroppedEmail(
        params: CleanupParams,
        postRows: List<SimRecord>,
        postOldCount: Int,
        editedNameOrNumber: Boolean,
        newPresentExact: Boolean,
    ): Boolean {
        if (params.cleanEmail == null || newPresentExact) return false
        return if (editedNameOrNumber) {
            postRows.any {
                sameNameAndNumber(it, params.request.name, params.request.number) && it.emails.isNullOrEmpty()
            }
        } else {
            postOldCount > params.preEditOldCount
        }
    }

    private fun deleteStaleOldCopy(
        params: CleanupParams,
        postOldRows: List<SimRecord>,
    ): Boolean {
        val old = params.request.old
        if (params.targetSubId != null &&
            old.hasSlotAddress &&
            SimPhonebookStore.deleteSlotIfMatchesOld(params.context, params.targetSubId, old)
        ) {
            return true
        }
        val target =
            postOldRows.firstOrNull { old.rawId >= 0L && it.rawId == old.rawId }
                ?: postOldRows.first()
        return deleteSingle(params.context, params.uri, target)
    }

    private fun sameNameAndNumber(
        row: SimRecord,
        name: String,
        number: String,
    ): Boolean =
        row.name.trim() == name.trim() &&
            SimAdnPolicy.sanitizePhoneNumber(row.number) == SimAdnPolicy.sanitizePhoneNumber(number)

    private fun sameEditableFields(
        row: SimRecord,
        name: String,
        number: String,
        email: String?,
    ): Boolean =
        sameNameAndNumber(row, name, number) &&
            SimIdentity.normalizeDelimited(row.emails, ',').orEmpty() ==
            SimIdentity.normalizeDelimited(email, ',').orEmpty()

    private fun findMatch(
        row: SimRecord,
        legacy: List<SimRecord>,
        used: BooleanArray,
    ): Int {
        val rowNum = SimAdnPolicy.sanitizePhoneNumber(row.number)
        val slot = row.recordNumber?.toLong()
        if (slot != null) {
            val byId =
                legacy.indices.firstOrNull { idx ->
                    !used[idx] &&
                        legacy[idx].rawId == slot &&
                        legacy[idx].name == row.name &&
                        SimAdnPolicy.sanitizePhoneNumber(legacy[idx].number) == rowNum
                }
            if (byId != null) return byId
        }
        return legacy.indices.firstOrNull { idx ->
            !used[idx] &&
                legacy[idx].name == row.name &&
                SimAdnPolicy.sanitizePhoneNumber(legacy[idx].number) == rowNum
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
            val name = if (cols.nameIdx != -1) cursor.getString(cols.nameIdx)?.trimEfPadding().orEmpty() else ""
            val number =
                if (cols.numberIdx != -1) cursor.getString(cols.numberIdx)?.trimEfPadding().orEmpty() else ""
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
