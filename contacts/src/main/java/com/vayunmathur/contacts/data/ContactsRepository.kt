package com.vayunmathur.contacts.data

import android.app.Application
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.provider.ContactsContract
import com.vayunmathur.contacts.domain.ContactSorting.sortedByNameLocale
import com.vayunmathur.contacts.domain.SimAdnPolicy
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimRecord
import com.vayunmathur.contacts.domain.SimWriteFailureReason
import com.vayunmathur.contacts.sync.CalendarSyncHelper
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope

/** Outcome of persisting a contact to either the SIM/eSIM store or ContactsProvider. */
internal data class PersistContactResult(
    val outcome: SaveOutcome,
    val savedContactId: Long? = null,
    val simFailureReason: SimWriteFailureReason? = null,
    val simEmailDropped: Boolean = false,
)

/**
 * Unified storage repository for ContactsProvider and SIM/eSIM phonebook CRUD, group
 * operations, and provider account queries.
 */
internal class ContactsRepository(
    private val app: Application,
    private val syncCoordinator: ContactSyncCoordinator,
) {
    private data class SimEditFields(
        val name: String,
        val number: String,
        val email: String?,
        val subId: Int?,
    )

    /**
     * Persists [contact] to SIM/eSIM storage or ContactsProvider, applying optimistic SIM
     * overlay updates immediately on confirmed SIM writes.
     */
    suspend fun persistContact(
        scope: CoroutineScope,
        contact: Contact,
        isCalendarSyncEnabled: Boolean,
        fallbackDetails: ContactDetails?,
    ): PersistContactResult {
        if (isSimAccountType(contact.accountType)) {
            return persistSimContact(scope, contact)
        }
        return persistProviderContact(contact, isCalendarSyncEnabled, fallbackDetails)
    }

    /** Persists a SIM/eSIM contact via [SimPhonebookStore] + optimistic overlay. */
    fun persistSimContact(
        scope: CoroutineScope,
        contact: Contact,
    ): PersistContactResult {
        val rawNumber =
            contact.details.phoneNumbers
                .firstOrNull()
                ?.number
                ?.trim()
                .orEmpty()
        val sanitizedNumber = SimAdnPolicy.sanitizePhoneNumber(rawNumber)
        val fields =
            SimEditFields(
                name = simPersistName(contact),
                number = sanitizedNumber,
                email =
                    SimIdentity.normalizeDelimited(
                        contact.details.emails
                            .firstOrNull()
                            ?.address,
                        ',',
                    ),
                subId = contact.accountName?.toIntOrNull(),
            )
        if (fields.name.isBlank() && fields.number.isBlank()) {
            val reason =
                if (rawNumber.isNotBlank()) {
                    SimWriteFailureReason.INVALID_PHONE
                } else {
                    SimWriteFailureReason.PHONE_REQUIRED
                }
            Log.status(TAG, "SIM save skipped: name and number empty")
            return PersistContactResult(SaveOutcome.FAILED, simFailureReason = reason)
        }
        if (contact.id < 0L) {
            return updateExistingSimContact(scope, contact, fields, rawNumber)
        }
        return when (
            val writeResult =
                SimPhonebookStore.insertRecord(
                    app,
                    fields.name,
                    rawNumber,
                    fields.email,
                    fields.subId,
                )
        ) {
            is SimWriteResult.Success -> {
                val savedId = syncCoordinator.onSimInserted(scope, writeResult.record, contact.isFavorite)
                PersistContactResult(
                    outcome = SaveOutcome.SAVED,
                    savedContactId = savedId,
                    simEmailDropped = writeResult.emailDropped,
                )
            }
            is SimWriteResult.Failed -> {
                Log.error(TAG, "Failed to insert SIM contact: ${writeResult.reason}")
                PersistContactResult(SaveOutcome.FAILED, simFailureReason = writeResult.reason)
            }
        }
    }

    /**
     * Toggles the favourite flag on [contact]. For SIM contacts this updates only the local
     * [ContactsPrefs] overlay so unnamed or read-only SIM rows never mutate `EF_ADN` hardware.
     */
    fun toggleFavorite(contact: Contact): Boolean {
        val nextFavorite = !contact.isFavorite
        if (isSimAccountType(contact.accountType)) {
            val backing = resolveBackingSimRecord(contact) ?: fallbackSimRecord(contact)
            val subId = backing.subscriptionId ?: contact.accountName?.toIntOrNull()
            syncCoordinator.onSimFavoriteChanged(backing.copy(subscriptionId = subId), nextFavorite)
            return true
        }
        val toggled = contact.copy(isFavorite = nextFavorite)
        return toggled.save(app, toggled.details, toggled.details)
    }

    /** Resolves the display name written to a SIM `EF_ADN` entry. */
    fun simPersistName(contact: Contact): String =
        contact.name.value.trim().ifEmpty {
            contact.nickname.nickname.trim().ifEmpty {
                contact.details.phoneNumbers
                    .firstOrNull()
                    ?.number
                    ?.trim()
                    .orEmpty()
            }
        }

    /** Deletes a SIM/eSIM or ContactsProvider contact. */
    suspend fun deleteContact(
        scope: CoroutineScope,
        contact: Contact,
        isCalendarSyncEnabled: Boolean,
    ): Boolean {
        if (isSimAccountType(contact.accountType)) {
            return deleteSimContact(scope, contact)
        }
        Contact.delete(app, contact)
        if (isCalendarSyncEnabled) {
            val dateless = contact.copy(details = contact.details.copy(dates = emptyList()))
            CalendarSyncHelper.syncContact(app, dateless)
        }
        return true
    }

    /** Appends [phone] to an existing provider or SIM contact (dialer INSERT_OR_EDIT flow). */
    fun appendPhoneNumber(
        scope: CoroutineScope,
        existing: Contact,
        phone: String,
        type: Int,
    ): Boolean {
        val normalizedNew = SimIdentity.normalizePhoneDigits(phone)
        val alreadyPresent =
            existing.details.phoneNumbers.any {
                SimIdentity.normalizePhoneDigits(it.number) == normalizedNew
            }
        if (alreadyPresent) return false
        if (isSimAccountType(existing.accountType)) {
            return appendSimPhoneNumber(scope, existing, phone)
        }
        val newDetails =
            existing.details.copy(
                phoneNumbers = existing.details.phoneNumbers + PhoneNumber(0, phone, type),
            )
        return existing.save(app, newDetails, existing.details)
    }

    /** Queries all visible non-deleted ContactsProvider groups sorted by locale name. */
    @Suppress("TooGenericExceptionCaught")
    fun fetchGroups(): List<ContactGroup> {
        val resolver = app.contentResolver
        val projection = arrayOf(ContactsContract.Groups._ID, ContactsContract.Groups.TITLE)
        val selection =
            "${ContactsContract.Groups.GROUP_VISIBLE} = 1 AND ${ContactsContract.Groups.DELETED} = 0"
        val list = mutableListOf<ContactGroup>()
        try {
            resolver
                .query(ContactsContract.Groups.CONTENT_URI, projection, selection, null, null)
                ?.use { cursor ->
                    val idIdx = cursor.getColumnIndexOrThrow(ContactsContract.Groups._ID)
                    val titleIdx = cursor.getColumnIndexOrThrow(ContactsContract.Groups.TITLE)
                    while (cursor.moveToNext()) {
                        list +=
                            ContactGroup(
                                cursor.getLong(idIdx),
                                cursor.getString(titleIdx) ?: "Unnamed",
                            )
                    }
                }
        } catch (e: Exception) {
            Log.status(TAG, "Error loading groups; treating as empty", e)
        }
        return list.sortedByNameLocale { it.name }
    }

    /** Queries distinct non-deleted `(accountName, accountType)` pairs from RawContacts. */
    @Suppress("TooGenericExceptionCaught")
    fun queryProviderAccountPairs(): Set<Pair<String, String>> {
        val accounts = mutableSetOf<Pair<String, String>>()
        try {
            app.contentResolver
                .query(
                    ContactsContract.RawContacts.CONTENT_URI,
                    arrayOf(
                        ContactsContract.RawContacts.ACCOUNT_NAME,
                        ContactsContract.RawContacts.ACCOUNT_TYPE,
                    ),
                    "${ContactsContract.RawContacts.DELETED} = 0",
                    null,
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        accounts += (cursor.getString(0) ?: "") to (cursor.getString(1) ?: "")
                    }
                }
        } catch (e: Exception) {
            Log.error(TAG, "Error querying raw contacts for accounts", e)
        }
        return accounts
    }

    /** Creates a visible ContactsProvider group. */
    fun addGroup(title: String) {
        val values =
            ContentValues().apply {
                put(ContactsContract.Groups.TITLE, title)
                put(ContactsContract.Groups.GROUP_VISIBLE, 1)
            }
        runProviderWrite("Error adding group") {
            app.contentResolver.insert(ContactsContract.Groups.CONTENT_URI, values)
        }
    }

    /** Deletes a ContactsProvider group by [groupId]. */
    fun deleteGroup(groupId: Long) {
        runProviderWrite("Error deleting group $groupId") {
            app.contentResolver.delete(
                ContentUris.withAppendedId(ContactsContract.Groups.CONTENT_URI, groupId),
                null,
                null,
            )
        }
    }

    /** Adds [deviceContactIds] to [groupId] in one ContactsProvider batch. */
    fun addContactsToGroup(
        deviceContactIds: List<Long>,
        groupId: Long,
    ) {
        if (deviceContactIds.isEmpty()) return
        val ops = ArrayList<ContentProviderOperation>(deviceContactIds.size)
        for (contactId in deviceContactIds) {
            ops +=
                ContentProviderOperation
                    .newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, contactId)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE,
                    ).withValue(ContactsContract.CommonDataKinds.GroupMembership.GROUP_ROW_ID, groupId)
                    .build()
        }
        applyBatch(ops, "Error adding contacts to group")
    }

    /** Removes [contactIds] from [groupId] in one ContactsProvider batch. */
    fun removeContactsFromGroup(
        contactIds: List<Long>,
        groupId: Long,
    ) {
        if (contactIds.isEmpty()) return
        val ops = ArrayList<ContentProviderOperation>(contactIds.size)
        for (contactId in contactIds) {
            ops +=
                ContentProviderOperation
                    .newDelete(ContactsContract.Data.CONTENT_URI)
                    .withSelection(
                        "${ContactsContract.Data.RAW_CONTACT_ID} = ? " +
                            "AND ${ContactsContract.Data.MIMETYPE} = ? " +
                            "AND ${ContactsContract.CommonDataKinds.GroupMembership.GROUP_ROW_ID} = ?",
                        arrayOf(
                            contactId.toString(),
                            ContactsContract.CommonDataKinds.GroupMembership.CONTENT_ITEM_TYPE,
                            groupId.toString(),
                        ),
                    ).build()
        }
        applyBatch(ops, "Error removing contacts from group")
    }

    /** Resolves a SIM contact against the live cache first, falling back to a fresh SIM read. */
    internal fun resolveBackingSimRecord(contact: Contact): SimRecord? {
        val cached = syncCoordinator.currentSimRecords().map { it.toSimContact() }
        SimContactsDataSource
            .findBackingSimContact(cached, contact)
            ?.let { return it.toSimRecord() }
        return SimContactsDataSource.findBackingSimContact(app, contact)?.toSimRecord()
    }

    // ---- Internal write helpers ----

    private fun updateExistingSimContact(
        scope: CoroutineScope,
        contact: Contact,
        fields: SimEditFields,
        rawNumber: String,
    ): PersistContactResult {
        val old = resolveBackingSimRecord(contact)
        if (old == null) {
            Log.error(TAG, "SIM edit aborted: backing SIM record not found for id=${contact.id}")
            return PersistContactResult(SaveOutcome.FAILED, simFailureReason = SimWriteFailureReason.UNKNOWN)
        }
        val isUnchanged =
            old.name.trim() == fields.name &&
                SimAdnPolicy.sanitizePhoneNumber(old.number) == fields.number &&
                SimIdentity.normalizeDelimited(old.emails, ',') == fields.email &&
                (fields.subId == null || old.subscriptionId == fields.subId)
        if (isUnchanged) {
            val savedId = syncCoordinator.onSimFavoriteChanged(old, contact.isFavorite)
            return PersistContactResult(SaveOutcome.SAVED, savedId)
        }
        val canEditInPlace = fields.subId == null || fields.subId == old.subscriptionId
        if (canEditInPlace) {
            return updateSimRecordInPlace(scope, old, fields, rawNumber, contact.isFavorite)
        }
        return moveSimRecordAcrossSubscriptions(scope, old, fields, rawNumber, contact.isFavorite)
    }

    private fun updateSimRecordInPlace(
        scope: CoroutineScope,
        old: SimRecord,
        fields: SimEditFields,
        rawNumber: String,
        isFavorite: Boolean,
    ): PersistContactResult =
        when (
            val result =
                SimPhonebookStore.updateRecord(
                    app,
                    SimUpdateRequest(old, fields.name, rawNumber, fields.email, fields.subId),
                )
        ) {
            is SimWriteResult.Success -> {
                val savedId = syncCoordinator.onSimUpdated(scope, old, result.record, isFavorite)
                PersistContactResult(
                    outcome = SaveOutcome.SAVED,
                    savedContactId = savedId,
                    simEmailDropped = result.emailDropped,
                )
            }
            is SimWriteResult.Failed -> {
                // Never delete the old SIM row when an in-place edit fails (e.g. name too long,
                // invalid phone, or wedged radio): deleting first would destroy the user's contact.
                Log.error(TAG, "SIM in-place edit failed: ${result.reason}")
                PersistContactResult(SaveOutcome.FAILED, simFailureReason = result.reason)
            }
        }

    private fun moveSimRecordAcrossSubscriptions(
        scope: CoroutineScope,
        old: SimRecord,
        fields: SimEditFields,
        rawNumber: String,
        isFavorite: Boolean,
    ): PersistContactResult {
        val inserted =
            when (
                val result =
                    SimPhonebookStore.insertRecord(
                        app,
                        fields.name,
                        rawNumber,
                        fields.email,
                        fields.subId,
                    )
            ) {
                is SimWriteResult.Success -> result
                is SimWriteResult.Failed -> {
                    Log.error(TAG, "Cross-SIM move insert failed: ${result.reason}")
                    return PersistContactResult(SaveOutcome.FAILED, simFailureReason = result.reason)
                }
            }
        if (SimPhonebookStore.deleteRecord(app, old)) {
            syncCoordinator.onSimDeleted(scope, old)
        }
        val savedId = syncCoordinator.onSimInserted(scope, inserted.record, isFavorite)
        return PersistContactResult(
            outcome = SaveOutcome.SAVED,
            savedContactId = savedId,
            simEmailDropped = inserted.emailDropped,
        )
    }

    private fun deleteSimContact(
        scope: CoroutineScope,
        contact: Contact,
    ): Boolean {
        val backing = resolveBackingSimRecord(contact) ?: fallbackSimRecord(contact)
        val subId = backing.subscriptionId ?: contact.accountName?.toIntOrNull()
        val target = backing.copy(subscriptionId = subId)
        val deleted = SimPhonebookStore.deleteRecord(app, target)
        if (deleted) {
            syncCoordinator.onSimDeleted(scope, target)
        }
        return deleted
    }

    private fun appendSimPhoneNumber(
        scope: CoroutineScope,
        existing: Contact,
        phone: String,
    ): Boolean {
        val sanitized = SimAdnPolicy.sanitizePhoneNumber(phone)
        if (!SimAdnPolicy.isDialablePhoneNumber(sanitized)) return false
        val subId = existing.accountName?.toIntOrNull()
        val name = existing.name.value.ifEmpty { sanitized }
        if (existing.details.phoneNumbers.isEmpty()) {
            val old = resolveBackingSimRecord(existing)
            if (old != null) {
                val res =
                    SimPhonebookStore.updateRecord(
                        app,
                        SimUpdateRequest(old, name, sanitized, old.emails, subId),
                    )
                if (res is SimWriteResult.Success) {
                    syncCoordinator.onSimUpdated(scope, old, res.record, existing.isFavorite)
                    return true
                }
                return false
            }
        }
        val res = SimPhonebookStore.insertRecord(app, name, sanitized, null, subId)
        if (res is SimWriteResult.Success) {
            syncCoordinator.onSimInserted(scope, res.record, isFavorite = false)
            return true
        }
        return false
    }

    private suspend fun persistProviderContact(
        contact: Contact,
        isCalendarSyncEnabled: Boolean,
        fallbackDetails: ContactDetails?,
    ): PersistContactResult {
        val contactId = contact.id
        val details = contact.details
        val oldDetails =
            contactId.takeIf { it != 0L }?.let {
                runCatching { getDetails(app, it) }.getOrNull() ?: ContactDetails.empty()
            } ?: fallbackDetails ?: ContactDetails.empty()
        val outcome = contact.saveWithOutcome(app, details, oldDetails)
        if (outcome == SaveOutcome.SAVED && isCalendarSyncEnabled) {
            syncCalendarAfterProviderSave(contact, contactId, details)
        }
        return PersistContactResult(outcome, contactId.takeIf { it != 0L })
    }

    private suspend fun syncCalendarAfterProviderSave(
        contact: Contact,
        contactId: Long,
        details: ContactDetails,
    ) {
        if (contactId != 0L) {
            CalendarSyncHelper.syncContact(app, contact)
        } else if (details.dates.any {
                it.type == CDKEvent.TYPE_BIRTHDAY || it.type == CDKEvent.TYPE_ANNIVERSARY
            }
        ) {
            CalendarSyncHelper.syncAll(app)
        }
    }

    private fun fallbackSimRecord(contact: Contact): SimRecord {
        val slot =
            contact.simIndex
                ?.takeIf { it > 0L && SimIdentity.isSlotSyntheticId(contact.id) }
                ?.toInt()
        return SimRecord(
            rawId = contact.simIndex ?: -1L,
            name = contact.name.value,
            number =
                contact.details.phoneNumbers
                    .firstOrNull()
                    ?.number
                    .orEmpty(),
            emails =
                contact.details.emails
                    .firstOrNull()
                    ?.address,
            subscriptionId = contact.accountName?.toIntOrNull(),
            recordNumber = slot,
        )
    }

    @Suppress("TooGenericExceptionCaught")
    private fun applyBatch(
        ops: ArrayList<ContentProviderOperation>,
        errorMessage: String,
    ) {
        try {
            app.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        } catch (e: Exception) {
            Log.error(TAG, errorMessage, e)
        }
    }

    private fun runProviderWrite(
        errorMessage: String,
        block: () -> Unit,
    ) {
        try {
            block()
        } catch (e: SecurityException) {
            Log.error(TAG, errorMessage, e)
        } catch (e: android.database.SQLException) {
            Log.error(TAG, errorMessage, e)
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, errorMessage, e)
        }
    }

    private companion object {
        const val TAG = "ContactsRepository"
    }
}
