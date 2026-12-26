package com.vayunmathur.contacts.platform

import android.app.Application
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.ContactsContract
import androidx.lifecycle.viewModelScope
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.GroupMembership
import com.vayunmathur.contacts.data.SaveOutcome
import com.vayunmathur.contacts.data.SimPhonebookStore
import com.vayunmathur.contacts.data.SimWriteResult
import com.vayunmathur.contacts.data.VcfUtils
import com.vayunmathur.contacts.data.isMessengerAccountType
import com.vayunmathur.contacts.data.isSimAccountType
import com.vayunmathur.contacts.domain.AccountPolicy
import com.vayunmathur.contacts.domain.DefaultImportAccountRequest
import com.vayunmathur.contacts.domain.GroupRename
import com.vayunmathur.contacts.domain.GroupRenamePlan
import com.vayunmathur.contacts.domain.SimRecord
import com.vayunmathur.contacts.domain.SimWriteFailureReason
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Fields a SIM move drops, for the warn-before-truncate dialog. */
enum class SimDroppedField {
    PHOTO,
    EXTRA_PHONES,
    EXTRA_EMAILS,
    ADDRESSES,
    DATES,
    ORGANIZATION,
    NOTE,
    NICKNAME,
    GENDER,
    COMM_PREF,
    GROUPS,
    RINGTONE,
    FAVORITE,
}

/** Outcome of a contact account transfer. */
data class TransferResult(
    val moved: Int,
    val failed: Int,
    val groupsDropped: Boolean,
    val rejectedByCloudDefault: Boolean = false,
    val simFailureReason: SimWriteFailureReason? = null,
)

/** Pure helper: fields of [contact] that will not survive a move to a SIM account. */
fun computeSimLoss(contact: Contact): List<SimDroppedField> =
    buildList {
        if (contact.details.photos.isNotEmpty()) add(SimDroppedField.PHOTO)
        if (contact.details.phoneNumbers.size > 1) add(SimDroppedField.EXTRA_PHONES)
        if (contact.details.emails.size > 1) add(SimDroppedField.EXTRA_EMAILS)
        if (contact.details.addresses.isNotEmpty()) add(SimDroppedField.ADDRESSES)
        if (contact.details.dates.isNotEmpty()) add(SimDroppedField.DATES)
        if (contact.details.orgs.any { it.company.isNotBlank() }) add(SimDroppedField.ORGANIZATION)
        if (contact.details.notes.any { it.content.isNotBlank() }) add(SimDroppedField.NOTE)
        if (contact.details.nicknames.any { it.nickname.isNotBlank() }) add(SimDroppedField.NICKNAME)
        if (contact.details.genders.any { it.code.isNotBlank() }) add(SimDroppedField.GENDER)
        if (contact.details.commPrefs.isNotEmpty()) add(SimDroppedField.COMM_PREF)
        if (contact.details.groups.isNotEmpty()) add(SimDroppedField.GROUPS)
        if (contact.customRingtone != null) add(SimDroppedField.RINGTONE)
        if (contact.isFavorite) add(SimDroppedField.FAVORITE)
    }

/** Moves [contactIds] to ([destName], [destType]) sequentially, deleting source only after insert succeeds. */
fun ContactViewModel.transferContacts(
    contactIds: List<Long>,
    destName: String,
    destType: String,
    onRejected: ((message: String) -> Unit)? = null,
    onResult: ((moved: Int, failed: Int, groupsDropped: Boolean) -> Unit)? = null,
) {
    viewModelScope.launch {
        val result =
            withContext(Dispatchers.IO) {
                transferContactsInternal(contactIds, destName, destType)
            }
        loadAccounts()
        loadContacts()
        val rejection =
            when {
                result.rejectedByCloudDefault -> cloudDefaultRejectionMessage()
                result.moved == 0 && result.simFailureReason != null -> simFailureMessage(result.simFailureReason)
                else -> null
            }
        withContext(Dispatchers.Main) {
            rejection?.let { onRejected?.invoke(it) }
            onResult?.invoke(result.moved, result.failed, result.groupsDropped)
        }
    }
}

private suspend fun ContactViewModel.transferContactsInternal(
    contactIds: List<Long>,
    destName: String,
    destType: String,
): TransferResult {
    var moved = 0
    var failed = 0
    var groupsDropped = false
    var rejected = false
    var firstSimFailure: SimWriteFailureReason? = null
    for (id in contactIds) {
        val outcome = moveContactById(id, destName, destType) ?: continue
        if (outcome.moved) {
            moved++
            if (outcome.groupsDropped) groupsDropped = true
        } else {
            failed++
            if (outcome.rejected) rejected = true
            if (firstSimFailure == null && outcome.simFailureReason != null) {
                firstSimFailure = outcome.simFailureReason
            }
        }
    }
    return TransferResult(moved, failed, groupsDropped, rejected, firstSimFailure)
}

private data class MoveOutcome(
    val moved: Boolean,
    val groupsDropped: Boolean,
    val rejected: Boolean = false,
    val simFailureReason: SimWriteFailureReason? = null,
)

@Suppress("TooGenericExceptionCaught")
private suspend fun ContactViewModel.moveContactById(
    id: Long,
    destName: String,
    destType: String,
): MoveOutcome? {
    val cached = findContact(id) ?: return MoveOutcome(false, false)
    val contact =
        if (cached.hasFullDetails || id <= 0L) {
            cached
        } else {
            Contact.getContact(getApplication(), id) ?: cached
        }
    if (contact.accountType.orEmpty() == destType && contact.accountName.orEmpty() == destName) {
        return null
    }
    return try {
        val fromSim = isSimAccountType(contact.accountType)
        val toSim = isSimAccountType(destType)
        // Resolve the backing SIM record before inserting on the destination SIM so a
        // SIM -> SIM move never confuses the newly inserted destination row with the source.
        val sourceSimRecord = if (fromSim) repository.resolveBackingSimRecord(contact) else null
        val outcome =
            when {
                toSim -> copyToSim(contact, destName)
                fromSim -> copySimToProvider(contact, destName, destType)
                else -> copyProviderToProvider(contact, destName, destType)
            }
        if (!outcome.moved) return outcome
        deleteTransferSource(contact, sourceSimRecord)
        outcome
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.error("ContactViewModel", "Error transferring contact ${contact.id}", e)
        MoveOutcome(false, false)
    }
}

private fun ContactViewModel.copyProviderToProvider(
    contact: Contact,
    destName: String,
    destType: String,
): MoveOutcome {
    val app = getApplication<Application>()
    val withGroups = contact.zeroedCopy(destName, destType)
    when (withGroups.saveWithOutcome(app, withGroups.details, ContactDetails.empty())) {
        SaveOutcome.SAVED -> return MoveOutcome(true, false)
        SaveOutcome.REJECTED_CLOUD_DEFAULT -> return MoveOutcome(false, false, rejected = true)
        SaveOutcome.FAILED -> Unit
    }
    if (withGroups.details.groups.isEmpty()) return MoveOutcome(false, false)
    val withoutGroups = withGroups.copy(details = withGroups.details.copy(groups = emptyList()))
    val ok = withoutGroups.save(app, withoutGroups.details, ContactDetails.empty())
    return MoveOutcome(ok, ok)
}

private fun ContactViewModel.copyToSim(
    contact: Contact,
    destSubIdName: String,
): MoveOutcome {
    val subId = destSubIdName.toIntOrNull()
    val name =
        contact.name.value.trim().ifEmpty {
            contact.details.phoneNumbers
                .firstOrNull()
                ?.number
                ?.trim()
                .orEmpty()
        }
    val number =
        contact.details.phoneNumbers
            .firstOrNull()
            ?.number
            ?.trim()
            .orEmpty()
    val email =
        contact.details.emails
            .firstOrNull()
            ?.address
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    if (name.isBlank() && number.isBlank()) {
        return MoveOutcome(false, false, simFailureReason = SimWriteFailureReason.PHONE_REQUIRED)
    }
    return when (val res = SimPhonebookStore.insertRecord(getApplication(), name, number, email, subId)) {
        is SimWriteResult.Success -> {
            syncCoordinator.onSimInserted(viewModelScope, res.record, isFavorite = false)
            MoveOutcome(true, contact.details.groups.isNotEmpty())
        }
        is SimWriteResult.Failed -> MoveOutcome(false, false, simFailureReason = res.reason)
    }
}

private fun ContactViewModel.copySimToProvider(
    contact: Contact,
    destName: String,
    destType: String,
): MoveOutcome {
    val fresh = contact.zeroedCopy(destName, destType)
    val withoutGroups = fresh.copy(details = fresh.details.copy(groups = emptyList()))
    val outcome = withoutGroups.saveWithOutcome(getApplication(), withoutGroups.details, ContactDetails.empty())
    if (outcome == SaveOutcome.REJECTED_CLOUD_DEFAULT) return MoveOutcome(false, false, rejected = true)
    val ok = outcome == SaveOutcome.SAVED
    return MoveOutcome(ok, contact.details.groups.isNotEmpty() && ok)
}

private suspend fun ContactViewModel.deleteTransferSource(
    contact: Contact,
    resolvedSimSource: SimRecord? = null,
) {
    val app = getApplication<Application>()
    if (isSimAccountType(contact.accountType)) {
        val backing = resolvedSimSource ?: repository.resolveBackingSimRecord(contact)
        if (backing != null && SimPhonebookStore.deleteRecord(app, backing)) {
            syncCoordinator.onSimDeleted(viewModelScope, backing)
        }
    } else {
        val fresh = runCatching { Contact.getContact(app, contact.id) }.getOrNull() ?: contact
        Contact.delete(app, fresh)
    }
    syncFromSystem()
}

private fun Contact.zeroedCopy(
    destName: String,
    destType: String,
): Contact {
    val resolvedType = destType.ifEmpty { null }
    val resolvedName = if (resolvedType == null) null else destName.ifEmpty { null }
    return copy(
        id = 0,
        accountType = resolvedType,
        accountName = resolvedName,
        details =
            details.copy(
                phoneNumbers = details.phoneNumbers.map { it.copy(id = 0) },
                emails = details.emails.map { it.copy(id = 0) },
                addresses = details.addresses.map { it.copy(id = 0) },
                dates = details.dates.map { it.copy(id = 0) },
                photos = details.photos.map { it.copy(id = 0) },
                names = details.names.map { it.copy(id = 0) },
                orgs = details.orgs.map { it.copy(id = 0) },
                notes = details.notes.map { it.copy(id = 0) },
                nicknames = details.nicknames.map { it.copy(id = 0) },
                groups = details.groups.map { it.copy(id = 0) },
                genders = details.genders.map { it.copy(id = 0) },
                commPrefs = details.commPrefs.map { it.copy(id = 0) },
            ),
    )
}

// ---- VCF Parsing & Bulk Import ----

fun ContactViewModel.parseVcfUris(uris: List<Uri>) {
    if (uris.isEmpty()) {
        parsedVcfContactsState.value = emptyList()
        return
    }
    val app = getApplication<Application>()
    viewModelScope.launch(Dispatchers.IO) {
        val allContacts = mutableListOf<Contact>()
        for (uri in uris) {
            val scheme = uri.scheme?.lowercase()
            if (scheme != ContentResolver.SCHEME_CONTENT && scheme != ContentResolver.SCHEME_FILE) {
                Log.status("ContactViewModel", "Rejected unsupported VCF URI scheme: $uri")
                continue
            }
            try {
                app.contentResolver.openInputStream(uri)?.use { input ->
                    allContacts.addAll(
                        VcfUtils.parseContacts(input) { names -> resolveImportGroups(app, names) },
                    )
                }
            } catch (e: java.io.IOException) {
                Log.error("ContactViewModel", "Error parsing VCF file: $uri", e)
            } catch (e: SecurityException) {
                Log.error("ContactViewModel", "Error parsing VCF file: $uri", e)
            }
        }
        parsedVcfContactsState.value = allContacts
    }
}

private fun resolveImportGroups(
    app: Application,
    names: List<String>,
): List<GroupMembership> {
    val resolver = app.contentResolver
    val existing = mutableMapOf<String, Long>()
    try {
        resolver
            .query(
                ContactsContract.Groups.CONTENT_URI,
                arrayOf(ContactsContract.Groups._ID, ContactsContract.Groups.TITLE),
                "${ContactsContract.Groups.GROUP_VISIBLE} = 1 AND ${ContactsContract.Groups.DELETED} = 0",
                null,
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(ContactsContract.Groups._ID)
                val titleIdx = cursor.getColumnIndexOrThrow(ContactsContract.Groups.TITLE)
                while (cursor.moveToNext()) {
                    val title = cursor.getString(titleIdx)?.trim().orEmpty()
                    if (title.isNotEmpty()) existing[title.lowercase()] = cursor.getLong(idIdx)
                }
            }
    } catch (e: SecurityException) {
        Log.error("ContactViewModel", "Error reading groups for VCF import", e)
        return emptyList()
    } catch (e: IllegalArgumentException) {
        Log.error("ContactViewModel", "Error reading groups for VCF import", e)
        return emptyList()
    } catch (e: android.database.SQLException) {
        Log.error("ContactViewModel", "Error reading groups for VCF import", e)
        return emptyList()
    }
    return names.mapNotNull { raw ->
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return@mapNotNull null
        val key = trimmed.lowercase()
        val id = existing[key] ?: createImportGroup(resolver, trimmed)?.also { existing[key] = it }
        id?.let { GroupMembership(0, it) }
    }
}

private fun createImportGroup(
    resolver: ContentResolver,
    trimmed: String,
): Long? =
    try {
        val values =
            ContentValues().apply {
                put(ContactsContract.Groups.TITLE, trimmed)
                put(ContactsContract.Groups.GROUP_VISIBLE, 1)
            }
        resolver.insert(ContactsContract.Groups.CONTENT_URI, values)?.lastPathSegment?.toLongOrNull()
    } catch (e: SecurityException) {
        Log.error("ContactViewModel", "Error creating group for VCF import", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.error("ContactViewModel", "Error creating group for VCF import", e)
        null
    } catch (e: android.database.SQLException) {
        Log.error("ContactViewModel", "Error creating group for VCF import", e)
        null
    }

fun ContactViewModel.clearParsedVcf() {
    parsedVcfContactsState.value = null
}

fun ContactViewModel.importVcfContacts(
    contacts: List<Contact>,
    accountName: String,
    accountType: String,
    onDone: (error: String?) -> Unit = {},
) {
    val app = getApplication<Application>()
    viewModelScope.launch {
        var simError: String? = null
        val rejected =
            withContext(Dispatchers.IO) {
                @Suppress("TooGenericExceptionCaught")
                try {
                    if (isSimAccountType(accountType)) {
                        simError = importVcfToSim(app, contacts, accountName)
                        false
                    } else {
                        importVcfToProvider(app, contacts, accountName, accountType)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.error("ContactViewModel", "Error importing contacts", e)
                    false
                }
            }
        loadContacts()
        val error = if (rejected) cloudDefaultRejectionMessage() else simError
        onDone(error)
    }
}

internal fun ContactViewModel.defaultImportAccount(availableAccounts: List<ContactAccount>): ContactAccount? {
    val restriction = newContactRestrictionState.value
    val resolved =
        AccountPolicy.defaultImportAccount(
            DefaultImportAccountRequest(
                accounts = availableAccounts.map { it.name to it.type },
                lastSelected = lastSelectedAccountState.value?.let { it.name to it.type },
                isMessengerType = ::isMessengerAccountType,
                isSimAccount = { name, type ->
                    isSimAccountType(type) || syncCoordinator.isProviderSimAccount(name, type)
                },
                isRestricted = { n, t -> restriction?.blocks(n, t) == true },
                cloudFallback = restriction?.cloudAccount?.let { it.name to it.type },
            ),
        )
    return resolved?.let { ContactAccount(it.first, it.second) }
}

private fun ContactViewModel.importVcfToSim(
    app: Application,
    contacts: List<Contact>,
    accountName: String,
): String? {
    val subId = accountName.toIntOrNull()
    var imported = 0
    var failed = 0
    var firstFailure: SimWriteFailureReason? = null
    for (contact in contacts) {
        val result = insertVcfContactToSim(app, contact, subId)
        if (result is SimWriteResult.Success) {
            imported++
            syncCoordinator.onSimInserted(viewModelScope, result.record, isFavorite = false)
        } else if (result is SimWriteResult.Failed) {
            failed++
            if (firstFailure == null) firstFailure = result.reason
            if (isTerminalSimImportFailure(result.reason)) break
        }
    }
    if (failed == 0) return null
    val message = firstFailure?.let { simFailureMessage(it) } ?: app.getString(R.string.save_failed)
    return if (imported == 0) {
        message
    } else {
        AppMessages.show(message)
        null
    }
}

private fun insertVcfContactToSim(
    app: Application,
    contact: Contact,
    subId: Int?,
): SimWriteResult? {
    val number =
        contact.details.phoneNumbers
            .firstOrNull()
            ?.number
            ?.trim()
            .orEmpty()
    val name =
        contact.name.value
            .trim()
            .ifEmpty { number }
    val email =
        contact.details.emails
            .firstOrNull()
            ?.address
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    if (name.isBlank() && number.isBlank()) return null
    return SimPhonebookStore.insertRecord(app, name, number, email, subId)
}

private fun isTerminalSimImportFailure(reason: SimWriteFailureReason): Boolean =
    reason == SimWriteFailureReason.STORAGE_FULL || reason == SimWriteFailureReason.NOT_WRITABLE

private fun importVcfToProvider(
    app: Application,
    contacts: List<Contact>,
    accountName: String,
    accountType: String,
): Boolean {
    val resolvedType = accountType.ifEmpty { null }
    val resolvedName = if (resolvedType == null) null else accountName.ifEmpty { null }
    for (contact in contacts) {
        val toSave = contact.copy(accountName = resolvedName, accountType = resolvedType)
        if (toSave.saveWithOutcome(app, toSave.details, ContactDetails.empty()) ==
            SaveOutcome.REJECTED_CLOUD_DEFAULT
        ) {
            return true
        }
    }
    return false
}

// ---- Group Membership & Lookup Helpers ----

fun ContactViewModel.addContactsToGroup(
    contactIds: List<Long>,
    groupId: Long,
) {
    viewModelScope.launch(Dispatchers.IO) {
        val deviceIds =
            contactIds.distinct().filter { id ->
                val c = allContactsState.value.find { it.id == id }
                if (c != null && isSimAccountType(c.accountType)) return@filter false
                if (c != null && c.details.groups.any { it.groupId == groupId }) return@filter false
                true
            }
        repository.addContactsToGroup(deviceIds, groupId)
    }
}

fun ContactViewModel.removeContactsFromGroup(
    contactIds: List<Long>,
    groupId: Long,
) {
    viewModelScope.launch(Dispatchers.IO) {
        repository.removeContactsFromGroup(contactIds, groupId)
    }
}

internal fun ContactViewModel.findContact(contactId: Long): Contact? =
    contacts.value.find { it.id == contactId } ?: allContactsState.value.find { it.id == contactId }

fun ContactViewModel.renameGroup(
    groupId: Long,
    newName: String,
    onResult: ((Boolean) -> Unit)? = null,
) {
    val currentName =
        groups.value
            .find { it.id == groupId }
            ?.name
            .orEmpty()
    when (val plan = GroupRename.plan(currentName, newName)) {
        is GroupRenamePlan.Rejected -> onResult?.invoke(false)
        GroupRenamePlan.Unchanged -> onResult?.invoke(true)
        is GroupRenamePlan.Rename ->
            viewModelScope.launch {
                val ok =
                    withContext(Dispatchers.IO) {
                        renameGroupInProvider(getApplication<Application>().contentResolver, groupId, plan.name)
                    }
                onResult?.invoke(ok)
            }
    }
}

@Suppress("TooGenericExceptionCaught")
internal fun renameGroupInProvider(
    resolver: ContentResolver,
    groupId: Long,
    name: String,
): Boolean =
    try {
        val values = ContentValues().apply { put(ContactsContract.Groups.TITLE, name) }
        resolver.update(
            ContentUris.withAppendedId(ContactsContract.Groups.CONTENT_URI, groupId),
            values,
            null,
            null,
        ) > 0
    } catch (e: Exception) {
        Log.error("ContactViewModel", "Error renaming group $groupId", e)
        false
    }

internal fun ContactViewModel.contactsInGroup(groupId: Long): Flow<List<Contact>> =
    combine(contacts, contactGroupMemberships) { list, memberships ->
        val contactIds = memberships.filter { it.groupId == groupId }.mapTo(mutableSetOf()) { it.contactId }
        list.filter { it.id in contactIds }
    }

internal fun ContactViewModel.contactFlow(contactId: Long): Flow<Contact?> =
    allContactsState.map { list -> list.find { it.id == contactId } }
