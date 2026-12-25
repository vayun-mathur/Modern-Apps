@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)

package com.vayunmathur.contacts.platform

import android.app.Application
import android.graphics.Bitmap
import androidx.core.graphics.scale
import androidx.lifecycle.viewModelScope
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.Address
import com.vayunmathur.contacts.data.CDKEmail
import com.vayunmathur.contacts.data.CDKEvent
import com.vayunmathur.contacts.data.CDKNickname
import com.vayunmathur.contacts.data.CDKPhone
import com.vayunmathur.contacts.data.CDKStructuredPostal
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetail
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.ContactPrefill
import com.vayunmathur.contacts.data.Email
import com.vayunmathur.contacts.data.Event
import com.vayunmathur.contacts.data.Gender
import com.vayunmathur.contacts.data.Name
import com.vayunmathur.contacts.data.Nickname
import com.vayunmathur.contacts.data.Note
import com.vayunmathur.contacts.data.Organization
import com.vayunmathur.contacts.data.PhoneNumber
import com.vayunmathur.contacts.data.Photo
import com.vayunmathur.contacts.data.PrefillValue
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.SaveOutcome
import com.vayunmathur.contacts.data.SimContactsDataSource
import com.vayunmathur.contacts.data.isSimAccountType
import com.vayunmathur.contacts.data.toSimProfile
import com.vayunmathur.contacts.domain.SimAdnPolicy
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimWriteFailureReason
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.io.encoding.Base64

private const val PHOTO_SIZE = 1024
private const val PHOTO_JPEG_QUALITY = 100

/** Nominal convergence delay constant retained for test compatibility. */
internal const val SIM_CONVERGENCE_DELAY_MILLIS = 2_000L

fun ContactViewModel.initEditDraft(
    contactId: Long?,
    prefill: ContactPrefill? = null,
) {
    if (editingInitialized && editingContactId == contactId && editDraftState.value != null) return
    val contact =
        contactId?.let { id ->
            val cached = getContact(id)
            when {
                cached != null && cached.hasFullDetails -> cached
                id <= 0L -> cached ?: allContactsState.value.find { it.id == id }
                else ->
                    Contact.getContact(getApplication(), id)
                        ?: cached
                        ?: allContactsState.value.find { it.id == id }
            }
        }
    applyLoadedDraft(contactId, contact, prefill)
}

suspend fun ContactViewModel.initEditDraftAsync(
    contactId: Long?,
    prefill: ContactPrefill? = null,
) {
    if (editingInitialized && editingContactId == contactId && editDraftState.value != null) return
    val contact =
        contactId?.let { id ->
            val cached = getContact(id) ?: allContactsState.value.find { it.id == id }
            when {
                cached != null && cached.hasFullDetails -> cached
                id <= 0L -> cached
                else -> withContext(Dispatchers.IO) { Contact.getContact(getApplication(), id) } ?: cached
            }
        }
    applyLoadedDraft(contactId, contact, prefill)
}

private fun ContactViewModel.applyLoadedDraft(
    contactId: Long?,
    contact: Contact?,
    prefill: ContactPrefill?,
) {
    editingOriginal = contact
    editingContactId = contactId
    editingInitialized = true
    editDraftState.value = buildInitialDraft(contact, prefill)
}

private fun ContactViewModel.buildInitialDraft(
    contact: Contact?,
    prefill: ContactPrefill?,
): ContactViewModel.ContactDraft {
    val details = contact?.details
    val name = contact?.name
    val gender = details?.genders?.firstOrNull()
    val account =
        if (contact != null) {
            ContactAccount(contact.accountName.orEmpty(), contact.accountType.orEmpty())
        } else {
            newContactDefaultAccount()
        }
    return ContactViewModel.ContactDraft(
        namePrefix = name?.namePrefix.orEmpty(),
        firstName = name?.firstName ?: prefill?.name.orEmpty(),
        middleName = name?.middleName.orEmpty(),
        lastName = name?.lastName.orEmpty(),
        nameSuffix = name?.nameSuffix.orEmpty(),
        company = contact?.org?.company ?: prefill?.company.orEmpty(),
        noteContent = contact?.note?.content ?: prefill?.notes.orEmpty(),
        nickname = contact?.nickname?.nickname ?: prefill?.nickname.orEmpty(),
        genderCode = gender?.code.orEmpty(),
        genderText = gender?.text.orEmpty(),
        photo = contact?.photo,
        birthday = contact?.birthday?.startDate,
        accountName = account.name,
        accountType = account.type,
        phoneNumbers =
            mergePhones(details?.phoneNumbers.orEmpty(), prefill?.phones.orEmpty())
                .ifEmpty { listOf(ContactDetail.default<PhoneNumber>()) },
        emails = mergeEmails(details?.emails.orEmpty(), prefill?.emails.orEmpty()),
        dates = details?.dates.orEmpty(),
        addresses = mergeAddresses(details?.addresses.orEmpty(), prefill?.postals.orEmpty()),
        groupMemberships = details?.groups.orEmpty(),
        commPref = details?.commPref,
    )
}

fun ContactViewModel.updateEditDraft(transform: (ContactViewModel.ContactDraft) -> ContactViewModel.ContactDraft) {
    editDraftState.update { current -> current?.let(transform) }
}

fun ContactViewModel.clearEditDraft() {
    editDraftState.value = null
    editingOriginal = null
    editingContactId = null
    editingInitialized = false
}

fun ContactViewModel.setEditDraftPhotoFromBitmap(bitmap: Bitmap) {
    viewModelScope.launch(Dispatchers.IO) {
        val scaled =
            if (bitmap.width != PHOTO_SIZE || bitmap.height != PHOTO_SIZE) {
                bitmap.scale(PHOTO_SIZE, PHOTO_SIZE)
            } else {
                bitmap
            }
        val encoded =
            try {
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, PHOTO_JPEG_QUALITY, baos)
                Base64.encode(baos.toByteArray())
            } finally {
                if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
            }
        updateEditDraft { draft ->
            val newPhoto = draft.photo?.withValue(encoded) ?: Photo(0, encoded)
            draft.copy(photo = newPhoto)
        }
    }
}

fun ContactViewModel.saveEditDraft(onResult: ((Boolean, String?, Long?) -> Unit)? = null) {
    val draft = editDraftState.value ?: return
    if (isSimAccountType(draft.accountType)) {
        validateSimDraft(draft)?.let { error ->
            onResult?.invoke(false, error, null)
            return
        }
    }
    val newContact = buildContactFromDraft(draft)
    viewModelScope.launch {
        val result = withContext(Dispatchers.IO) { persistContactDetailed(newContact) }
        val ok = result.outcome == SaveOutcome.SAVED
        val savedId = if (ok) resolveSavedContactId(newContact, result.savedContactId) else null
        if (ok) {
            clearEditDraft()
            if (result.simEmailDropped) {
                AppMessages.show(getApplication<Application>().getString(R.string.sim_email_not_supported))
            }
        }
        val error = resolveSaveErrorMessage(result)
        onResult?.invoke(ok, error, savedId)
    }
}

private fun ContactViewModel.resolveSavedContactId(
    contact: Contact,
    persistedId: Long?,
): Long? =
    if (isSimAccountType(contact.accountType)) {
        persistedId ?: findSavedSimContactId(contact)
    } else {
        persistedId ?: contact.id.takeIf { it != 0L }
    }

private suspend fun ContactViewModel.resolveSaveErrorMessage(
    result: com.vayunmathur.contacts.data.PersistContactResult,
): String? =
    when {
        result.outcome == SaveOutcome.REJECTED_CLOUD_DEFAULT -> cloudDefaultRejectionMessage()
        result.outcome != SaveOutcome.SAVED -> result.simFailureReason?.let { simFailureMessage(it) }
        else -> null
    }

internal fun ContactViewModel.simFailureMessage(reason: SimWriteFailureReason): String? {
    val app = getApplication<Application>()
    return when (reason) {
        SimWriteFailureReason.PHONE_REQUIRED -> app.getString(R.string.sim_phone_required)
        SimWriteFailureReason.INVALID_PHONE -> app.getString(R.string.sim_invalid_phone)
        SimWriteFailureReason.NAME_TOO_LONG -> app.getString(R.string.sim_name_too_long)
        SimWriteFailureReason.PHONE_TOO_LONG -> app.getString(R.string.sim_phone_too_long)
        SimWriteFailureReason.STORAGE_FULL -> app.getString(R.string.sim_storage_full)
        SimWriteFailureReason.NOT_WRITABLE -> app.getString(R.string.sim_not_writable)
        SimWriteFailureReason.UNKNOWN -> null
    }
}

private fun ContactViewModel.validateSimDraft(draft: ContactViewModel.ContactDraft): String? {
    val app = getApplication<Application>()
    val nameVal =
        listOfNotNull(
            draft.namePrefix.ifEmpty { null },
            draft.firstName.ifEmpty { null },
            draft.middleName.ifEmpty { null },
            draft.lastName.ifEmpty { null },
            draft.nameSuffix.ifEmpty { null },
        ).joinToString(" ").trim()
    val rawPhone =
        draft.phoneNumbers
            .firstOrNull { it.number.isNotBlank() }
            ?.number
            ?.trim()
            .orEmpty()
    if (nameVal.isEmpty() && rawPhone.isEmpty()) {
        return app.getString(R.string.sim_name_or_phone_required)
    }
    if (rawPhone.isEmpty()) {
        return app.getString(R.string.sim_phone_required)
    }
    val sanitizedPhone = SimAdnPolicy.sanitizePhoneNumber(rawPhone)
    if (!SimAdnPolicy.isDialablePhoneNumber(sanitizedPhone)) {
        return app.getString(R.string.sim_invalid_phone)
    }
    val subId = draft.accountName.toIntOrNull()
    val caps =
        subId?.let { id ->
            syncCoordinator.simProfilesState.value.firstOrNull { it.subscriptionId == id }?.adnCapabilities
        }
    val reason =
        SimAdnPolicy.validateWrite(
            name = nameVal.ifEmpty { sanitizedPhone },
            sanitizedNumber = sanitizedPhone,
            rawNumber = rawPhone,
            isInsert = editingOriginal == null,
            capabilities = caps,
            requirePhoneNumber = true,
        )
    return reason?.let { simFailureMessage(it) }
}

fun ContactViewModel.addPhoneNumberToContact(
    contactId: Long,
    phone: String,
    type: Int = CDKPhone.TYPE_MOBILE,
    onComplete: () -> Unit = {},
) {
    viewModelScope.launch(Dispatchers.IO) {
        @Suppress("TooGenericExceptionCaught")
        try {
            val existing =
                Contact.getContact(getApplication(), contactId)
                    ?: allContactsState.value.find { it.id == contactId }
                    ?: contacts.value.find { it.id == contactId }
            if (existing != null && repository.appendPhoneNumber(viewModelScope, existing, phone, type)) {
                syncFromSystem()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error("ContactViewModel", "Failed to add phone to contact $contactId", e)
        }
        withContext(Dispatchers.Main) { onComplete() }
    }
}

internal fun ContactViewModel.mergePhones(
    existing: List<PhoneNumber>,
    prefill: List<PrefillValue>,
): List<PhoneNumber> {
    if (prefill.isEmpty()) return existing
    val result = existing.toMutableList()
    val known = result.mapTo(mutableSetOf()) { normalizePhoneForCompare(it.number) }
    for (p in prefill) {
        val norm = normalizePhoneForCompare(p.value)
        if (norm.isEmpty() || !known.add(norm)) continue
        result += PhoneNumber(0, p.value, p.type ?: CDKPhone.TYPE_MOBILE, p.label ?: "")
    }
    return result
}

internal fun ContactViewModel.mergeEmails(
    existing: List<Email>,
    prefill: List<PrefillValue>,
): List<Email> {
    if (prefill.isEmpty()) return existing
    val result = existing.toMutableList()
    val known = result.mapTo(mutableSetOf()) { it.address.trim().lowercase() }
    for (e in prefill) {
        val v = e.value.trim()
        if (v.isEmpty() || !known.add(v.lowercase())) continue
        result += Email(0, e.value, e.type ?: CDKEmail.TYPE_HOME, e.label ?: "")
    }
    return result
}

internal fun ContactViewModel.mergeAddresses(
    existing: List<Address>,
    prefill: List<PrefillValue>,
): List<Address> {
    if (prefill.isEmpty()) return existing
    val result = existing.toMutableList()
    val known = result.mapTo(mutableSetOf()) { it.formattedAddress.trim().lowercase() }
    for (a in prefill) {
        val v = a.value.trim()
        if (v.isEmpty() || !known.add(v.lowercase())) continue
        result += Address(0, a.value, a.type ?: CDKStructuredPostal.TYPE_HOME, a.label ?: "")
    }
    return result
}

// ---- SIM & Persistence ViewModel bindings ----

internal suspend fun ContactViewModel.persistSimContact(contact: Contact): Boolean {
    val result = repository.persistSimContact(viewModelScope, contact)
    if (result.outcome == SaveOutcome.SAVED) {
        syncFromSystem()
    }
    return result.outcome == SaveOutcome.SAVED
}

internal suspend fun ContactViewModel.persistContactWithOutcome(contact: Contact): SaveOutcome =
    persistContactDetailed(contact).outcome

private suspend fun ContactViewModel.persistContactDetailed(
    contact: Contact,
): com.vayunmathur.contacts.data.PersistContactResult {
    val fallback =
        contacts.value.find { it.id == contact.id }?.details
            ?: allContactsState.value.find { it.id == contact.id }?.details
    val result =
        repository.persistContact(
            scope = viewModelScope,
            contact = contact,
            isCalendarSyncEnabled = isCalendarSyncEnabled.value,
            fallbackDetails = fallback,
        )
    if (result.outcome == SaveOutcome.SAVED) {
        syncFromSystem()
    }
    return result
}

internal fun ContactViewModel.findSavedSimContactId(contact: Contact): Long? {
    val subId = contact.accountName?.toIntOrNull()?.toString()
    val name = simPersistName(contact)
    val number =
        SimIdentity.sanitizeSimPhoneNumber(
            contact.details.phoneNumbers
                .firstOrNull()
                ?.number
                .orEmpty(),
        )
    val candidates =
        allContactsState.value.filter {
            isSimAccountType(it.accountType) && (subId == null || it.accountName == subId)
        }

    fun numberOf(c: Contact) =
        SimIdentity.sanitizeSimPhoneNumber(
            c.details.phoneNumbers
                .firstOrNull()
                ?.number
                .orEmpty(),
        )
    val match =
        candidates.firstOrNull { it.name.value.trim() == name && numberOf(it) == number }
            ?: candidates.firstOrNull { number.isNotEmpty() && numberOf(it) == number }
            ?: candidates.firstOrNull { name.isNotEmpty() && it.name.value.trim() == name }
    return match?.id
}

internal fun ContactViewModel.simPersistName(contact: Contact): String = repository.simPersistName(contact)

internal fun ContactViewModel.scheduleSimConvergenceSync() {
    syncCoordinator.scheduleConvergence(viewModelScope)
}

/** Re-reads contact sources on resume (skips initial resume while first hydration is in flight). */
fun ContactViewModel.refreshOnForeground() {
    if (!hasHydratedContacts.value) return
    viewModelScope.launch { syncFromSystem() }
}

fun ContactViewModel.simDisplayLabel(account: ContactAccount): String? =
    simAccountLabelsState.value["${account.type}|${account.name}"]

fun ContactViewModel.simDisplayLabelFor(
    type: String?,
    name: String?,
): String? = simAccountLabelsState.value["${type ?: ""}|${name ?: ""}"]

internal fun ContactViewModel.simSlotLabelsFor(
    infos: List<SimContactsDataSource.SimSubscriptionInfo>,
): Map<String, String> {
    val app = getApplication<Application>()
    return infos.associate { info ->
        "$SIM_ACCOUNT_TYPE|${SimContactsDataSource.accountNameFor(info)}" to
            SimContactsDataSource.formatProfileShortLabel(app, info.toSimProfile())
    }
}

private fun ContactViewModel.buildContactFromDraft(draft: ContactViewModel.ContactDraft): Contact {
    val original = editingOriginal
    val details = buildDetailsFromDraft(draft, original)
    val accountType = draft.accountType.ifEmpty { null }
    val accountName = if (accountType == null) null else draft.accountName.ifEmpty { null }
    return original?.copy(
        accountType = accountType,
        accountName = accountName,
        details = details,
    ) ?: Contact(
        id = 0,
        accountType = accountType,
        accountName = accountName,
        isFavorite = false,
        details = details,
    )
}

private fun buildDetailsFromDraft(
    draft: ContactViewModel.ContactDraft,
    original: Contact?,
): ContactDetails {
    val phones = draft.phoneNumbers.filter { it.number.isNotBlank() }
    val emails = draft.emails.filter { it.address.isNotBlank() }
    val name =
        Name(
            original?.name?.id ?: 0,
            draft.namePrefix,
            draft.firstName,
            draft.middleName,
            draft.lastName,
            draft.nameSuffix,
        )
    if (isSimAccountType(draft.accountType)) {
        return ContactDetails.empty().copy(
            phoneNumbers = listOfNotNull(phones.firstOrNull()),
            emails = listOfNotNull(emails.firstOrNull()),
            names = listOf(name),
        )
    }
    return buildProviderDetailsFromDraft(draft, original, phones, emails, name)
}

private fun buildProviderDetailsFromDraft(
    draft: ContactViewModel.ContactDraft,
    original: Contact?,
    phones: List<PhoneNumber>,
    emails: List<Email>,
    name: Name,
): ContactDetails {
    val origDetails = original?.details
    val birthdayId = original?.birthday?.id ?: 0L
    val dates =
        draft.dates.filter { it.type != CDKEvent.TYPE_BIRTHDAY } +
            listOfNotNull(draft.birthday?.let { Event(birthdayId, it, CDKEvent.TYPE_BIRTHDAY) })
    return ContactDetails(
        phoneNumbers = phones,
        emails = emails,
        addresses = draft.addresses.filter { it.formattedAddress.isNotBlank() },
        dates = dates,
        photos = listOfNotNull(draft.photo),
        names = listOf(name),
        orgs =
            draft.company
                .takeIf { it.isNotBlank() }
                ?.let {
                    listOf(Organization(origDetails?.orgs?.firstOrNull()?.id ?: 0, it))
                }.orEmpty(),
        notes =
            draft.noteContent
                .takeIf { it.isNotBlank() }
                ?.let {
                    listOf(Note(origDetails?.notes?.firstOrNull()?.id ?: 0, it))
                }.orEmpty(),
        nicknames =
            draft.nickname
                .takeIf { it.isNotBlank() }
                ?.let {
                    val id = origDetails?.nicknames?.firstOrNull { n -> n.type == CDKNickname.TYPE_DEFAULT }?.id ?: 0
                    listOf(Nickname(id, it, CDKNickname.TYPE_DEFAULT))
                }.orEmpty(),
        groups = draft.groupMemberships,
        genders =
            draft.genderCode
                .takeIf { it.isNotBlank() }
                ?.let {
                    listOf(Gender(origDetails?.genders?.firstOrNull()?.id ?: 0, it, draft.genderText))
                }.orEmpty(),
        commPrefs =
            draft.commPref
                ?.takeIf { it.number.isNotBlank() }
                ?.let { pref ->
                    listOf(pref.copy(id = origDetails?.commPrefs?.firstOrNull()?.id ?: 0))
                }.orEmpty(),
    )
}
