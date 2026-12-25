package com.vayunmathur.contacts.data

import android.content.Context
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.domain.SimAdnCapabilities
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimProfile
import com.vayunmathur.contacts.domain.SimRecord

/**
 * One SIM/eSIM `EF_ADN` contact entry, bridging [SimPhonebookStore] and the unified [Contact] model.
 *
 * When [recordNumber] is positive, the entry is slot-addressed via `SimPhonebookContract`
 * and retains a stable synthetic ID across edits.
 */
data class SimContact(
    val id: Long = -1L,
    val name: String,
    val number: String,
    val emails: String? = null,
    val subscriptionId: Int? = null,
    /** Additional numbers (ADN ANRs), `:`-joined without a trailing separator, when exposed. */
    val anrs: String? = null,
    /** 1-based `EF_ADN` slot number from `SimPhonebookContract.SimRecords`, or null for legacy ICC rows. */
    val recordNumber: Int? = null,
)

/** Converts this data-layer [SimContact] into the pure domain [SimRecord]. */
fun SimContact.toSimRecord(): SimRecord =
    SimRecord(
        rawId = id,
        name = name,
        number = number,
        emails = emails,
        subscriptionId = subscriptionId,
        anrs = anrs,
        recordNumber = recordNumber,
    )

/** Converts a pure domain [SimRecord] into [SimContact]. */
fun SimRecord.toSimContact(): SimContact =
    SimContact(
        id = rawId,
        name = name,
        number = number,
        emails = emails,
        subscriptionId = subscriptionId,
        anrs = anrs,
        recordNumber = recordNumber,
    )

/**
 * Normalises one delimited ICC ADN field (`,` for emails, `:` for ANRs), stripping trailing
 * separators and EF padding.
 */
internal fun normalizeSimDelimited(
    raw: String?,
    separator: Char,
): String? = SimIdentity.normalizeDelimited(raw, separator)

/** First clean email address from a delimited SIM email string. */
internal fun normalizeSimEmail(raw: String?): String? = SimIdentity.normalizeEmail(raw)

/** True when ([name], [type]) names the app's virtual SIM account or a provider-registered SIM account. */
internal fun isSimAccount(
    name: String?,
    type: String?,
    providerSimAccounts: List<ProviderAccount>,
): Boolean =
    isSimAccountType(type) ||
        ProviderAccount(name.orEmpty(), type.orEmpty()) in providerSimAccounts

/** Decodes/normalizes SIM-account email rows; leaves non-SIM account details untouched. */
internal fun normalizeSimEmailsForAccount(
    name: String?,
    type: String?,
    providerSimAccounts: List<ProviderAccount>,
    details: ContactDetails,
): ContactDetails =
    if (isSimAccount(name, type, providerSimAccounts)) {
        normalizeSimProviderEmails(details)
    } else {
        details
    }

/** Splits ICC-delimited SIM email rows in ContactsProvider into clean per-address [Email] rows. */
internal fun normalizeSimProviderEmails(details: ContactDetails): ContactDetails =
    details.copy(
        emails =
            details.emails.flatMap { email ->
                val addresses = SimIdentity.splitDelimitedEmails(email.address)
                addresses.mapIndexed { index, address ->
                    if (index == 0) email.copy(address = address) else email.copy(id = 0, address = address)
                }
            },
    )

const val SIM_ACCOUNT_TYPE = "com.vayunmathur.contacts.sim"

/** SIM ADN rows carry one phone number and at most one email address in the editor. */
const val SIM_MAX_PHONE_NUMBERS = 1
const val SIM_MAX_EMAILS = 1

/** Account type for the app's on-device local accounts (renamable/deletable by the user). */
const val LOCAL_ACCOUNT_TYPE = "com.vayunmathur.contacts.local"

fun isSimAccountType(type: String?): Boolean = type == SIM_ACCOUNT_TYPE

/** True for user-manageable local accounts (app local type or device-local blank type). */
fun isLocalAccountType(type: String?): Boolean = type.isNullOrBlank() || type == LOCAL_ACCOUNT_TYPE

/** True for the implicit ContactsProvider NULL device-local account (both name and type blank). */
fun isDefaultLocalAccount(
    name: String?,
    type: String?,
): Boolean = name.isNullOrBlank() && type.isNullOrBlank()

/**
 * Facade over [SimPhonebookStore] and [SimIdentity] projecting SIM/eSIM records into the
 * unified [Contact] model and formatting physical SIM / eSIM display labels.
 */
object SimContactsDataSource {
    /** Legacy ICC ADN base URI registered by observers alongside `SimPhonebookContract`. */
    internal const val SIM_ADN_BASE_URI: String = SimPhonebookStore.LEGACY_ADN_BASE_URI

    /** Metadata for one active physical SIM or eSIM subscription. */
    data class SimSubscriptionInfo(
        val subscriptionId: Int,
        val slotIndex: Int,
        val displayName: String?,
        val carrierName: CharSequence?,
        val phoneNumber: String? = null,
        val isEmbedded: Boolean = false,
        val adnCapabilities: SimAdnCapabilities? = null,
    )

    fun getActiveSubscriptionIds(context: Context): List<Int> = SimPhonebookStore.getActiveSubscriptionIds(context)

    fun listSimContacts(context: Context): List<SimContact> =
        SimPhonebookStore.listRecords(context).map { it.toSimContact() }

    fun insertSimContact(
        context: Context,
        name: String,
        number: String,
        email: String? = null,
        subscriptionId: Int? = null,
    ): Boolean = SimPhonebookStore.insertRecord(context, name, number, email, subscriptionId) is SimWriteResult.Success

    fun updateSimContact(
        context: Context,
        old: SimContact,
        name: String,
        number: String,
        email: String? = null,
        subscriptionId: Int? = null,
    ): Boolean =
        SimPhonebookStore.updateRecord(
            context,
            SimUpdateRequest(old.toSimRecord(), name, number, email, subscriptionId),
        ) is SimWriteResult.Success

    fun deleteSimContact(
        context: Context,
        simContact: SimContact,
    ): Boolean = SimPhonebookStore.deleteRecord(context, simContact.toSimRecord())

    fun hasSim(context: Context): Boolean = getActiveSubscriptionIds(context).isNotEmpty()

    fun getSimSubscriptionInfos(context: Context): List<SimSubscriptionInfo> =
        SimPhonebookStore.querySimProfiles(context).map { it.toSubscriptionInfo() }

    fun slotNumberFor(info: SimSubscriptionInfo): Int = if (info.slotIndex >= 0) info.slotIndex + 1 else 1

    fun getSimAccountDisplayLabel(
        context: Context,
        info: SimSubscriptionInfo,
    ): String = formatProfileDisplayLabel(context, info.toSimProfile())

    fun formatProfileDisplayLabel(
        context: Context,
        profile: SimProfile,
    ): String {
        val base = formatProfileShortLabel(context, profile)
        val secondary = profile.secondaryLabel(base)
        return if (secondary != null) "$base — $secondary" else base
    }

    fun formatProfileShortLabel(
        context: Context,
        profile: SimProfile,
    ): String =
        if (profile.isEmbedded) {
            context.getString(R.string.esim_label)
        } else {
            context.getString(R.string.sim_slot_label, profile.slotNumber)
        }

    fun accountNameFor(info: SimSubscriptionInfo): String = info.subscriptionId.toString()

    fun accountNameForSimContact(sc: SimContact): String = sc.subscriptionId?.toString() ?: ""

    fun syntheticIdFor(
        sc: SimContact,
        occurrence: Int = 0,
    ): Long = SimIdentity.syntheticIdFor(sc.toSimRecord(), occurrence)

    internal fun syntheticIdsFor(sims: List<SimContact>): List<Long> =
        SimIdentity.syntheticIdsFor(sims.map { it.toSimRecord() })

    internal fun simContactForSyntheticId(
        sims: List<SimContact>,
        id: Long,
    ): SimContact? {
        val idx = SimIdentity.findRecordIndexForId(sims.map { it.toSimRecord() }, id)
        return if (idx >= 0) sims[idx] else null
    }

    fun simContactsAsContacts(context: Context): List<Contact> =
        projectRecordsAsContacts(SimPhonebookStore.listRecords(context), ContactsPrefs(context).favoriteSimKeys())

    /** Projects [records] into unified [Contact] instances with local favourite overlay applied. */
    fun projectRecordsAsContacts(
        records: List<SimRecord>,
        favoriteKeys: Set<String>,
    ): List<Contact> {
        if (records.isEmpty()) return emptyList()
        val ids = SimIdentity.syntheticIdsFor(records)
        return records.mapIndexed { index, record ->
            val sc = record.toSimContact()
            val fav = SimIdentity.allMatchingFavoriteKeys(record).any { it in favoriteKeys }
            simContactToContact(sc, ids[index], isFavorite = fav)
        }
    }

    fun simContactToContact(sc: SimContact): Contact = simContactToContact(sc, syntheticIdFor(sc))

    internal fun simContactToContact(
        sc: SimContact,
        syntheticId: Long,
        isFavorite: Boolean = false,
    ): Contact {
        val display = sc.name.trim()
        val first = display.substringBefore(" ").ifEmpty { display }
        val last = if (" " in display) display.substringAfter(" ") else ""
        val nameObj = Name(0, "", first, "", last, "")
        val phones =
            if (sc.number.isNotBlank()) {
                listOf(PhoneNumber(0, sc.number, CDKPhone.TYPE_MOBILE))
            } else {
                emptyList()
            }
        val emails =
            normalizeSimEmail(sc.emails)?.let {
                listOf(Email(0, it, CDKEmail.TYPE_HOME))
            } ?: emptyList()
        val details =
            ContactDetails(
                phoneNumbers = phones,
                emails = emails,
                addresses = emptyList(),
                dates = emptyList(),
                photos = emptyList(),
                names = listOf(nameObj),
                orgs = listOf(Organization(0, "")),
                notes = listOf(Note(0, "")),
                nicknames = listOf(Nickname(0, "", CDKNickname.TYPE_DEFAULT)),
                groups = emptyList(),
            )
        val simIndex = sc.recordNumber?.takeIf { it > 0 }?.toLong() ?: sc.id.takeIf { it >= 0L }
        return Contact(
            id = syntheticId,
            accountType = SIM_ACCOUNT_TYPE,
            accountName = accountNameForSimContact(sc),
            isFavorite = isFavorite,
            details = details,
            simIndex = simIndex,
        )
    }

    /** Finds the backing [SimContact] for [contact] by synthetic ID, or by subId + phone + name fallback. */
    fun findBackingSimContact(
        context: Context,
        contact: Contact,
    ): SimContact? = findBackingSimContact(listSimContacts(context), contact)

    /** Resolves [contact] against an already-loaded [records] snapshot without re-querying. */
    internal fun findBackingSimContact(
        records: List<SimContact>,
        contact: Contact,
    ): SimContact? {
        if (!isSimAccountType(contact.accountType)) return null
        simContactForSyntheticId(records, contact.id)?.let { return it }
        val subId = contact.accountName?.toIntOrNull()
        matchBySimIndex(records, subId, contact.simIndex)?.let { return it }
        return matchByContentFallback(records, subId, contact)
    }

    private fun matchBySimIndex(
        records: List<SimContact>,
        subId: Int?,
        simIndex: Long?,
    ): SimContact? {
        if (simIndex == null || simIndex < 0L) return null
        return records.firstOrNull {
            (subId == null || it.subscriptionId == subId) &&
                (it.recordNumber?.toLong() == simIndex || (it.recordNumber == null && it.id == simIndex))
        }
    }

    private fun matchByContentFallback(
        records: List<SimContact>,
        subId: Int?,
        contact: Contact,
    ): SimContact? {
        val phone =
            SimIdentity.sanitizeSimPhoneNumber(
                contact.details.phoneNumbers
                    .firstOrNull()
                    ?.number
                    .orEmpty(),
            )
        val disp = contact.name.value.trim()
        if (phone.isEmpty() && disp.isEmpty()) return null
        return records.firstOrNull {
            (subId == null || it.subscriptionId == subId) &&
                (phone.isEmpty() || SimIdentity.sanitizeSimPhoneNumber(it.number) == phone) &&
                (disp.isEmpty() || it.name.trim() == disp)
        }
    }
}

internal fun SimProfile.toSubscriptionInfo(): SimContactsDataSource.SimSubscriptionInfo =
    SimContactsDataSource.SimSubscriptionInfo(
        subscriptionId = subscriptionId,
        slotIndex = slotIndex,
        displayName = displayName,
        carrierName = carrierName,
        phoneNumber = phoneNumber,
        isEmbedded = isEmbedded,
        adnCapabilities = adnCapabilities,
    )

internal fun SimContactsDataSource.SimSubscriptionInfo.toSimProfile(): SimProfile =
    SimProfile(
        subscriptionId = subscriptionId,
        slotIndex = slotIndex,
        displayName = displayName,
        carrierName = carrierName?.toString(),
        phoneNumber = phoneNumber,
        isEmbedded = isEmbedded,
        adnCapabilities = adnCapabilities,
    )
