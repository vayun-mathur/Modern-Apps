package com.vayunmathur.contacts.data

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import android.provider.ContactsContract
import android.telephony.SubscriptionManager
import com.vayunmathur.library.log.Log
import androidx.core.content.ContextCompat
import com.vayunmathur.contacts.R

/**
 * SIM ADN (Abbreviated Dialling Numbers) data source.
 *
 * Accessed via content://icc/adn and content://icc/adn/subId/<subId>.
 * Columns: name/tag, number, emails, _id (where present). Insert/delete are
 * supported via ContentResolver on most devices; queries may throw or return
 * null on emulators or devices without a physical SIM.
 */
data class SimContact(
    val id: Long = -1L,
    val name: String,
    val number: String,
    val emails: String? = null,
    val subscriptionId: Int? = null,
    /** Additional numbers (ADN ANRs), `:`-joined without a trailing separator, when the provider exposes them. */
    val anrs: String? = null
)

/**
 * Normalises one delimited ADN field as the ICC provider encodes it on the wire.
 *
 * On read the provider joins each value *followed* by the separator
 * (`IccProvider.loadRecord` appends `,` after every email and `:` after every
 * ANR), so a single email arrives as `"a@x.com,"`. Taking that verbatim as an
 * address is #935: it shows in the editor and in other apps, and it breaks
 * exact-match lookups of the row. Splitting and re-joining without empty
 * segments strips the trailing separator while preserving any extra values
 * another app stored, which the update/delete old-record match needs intact.
 * Segments are also stripped of EF record padding: ADN/EF fields are
 * fixed-length and `0xFF`-padded, and a provider that surfaces the padding
 * run instead of stopping at it leaves it trailing the separator (or the
 * address itself), where a plain whitespace trim would keep it.
 */
internal fun normalizeSimDelimited(raw: String?, separator: Char): String? =
    raw?.split(separator)?.map { it.trimSimFieldPadding() }?.filter { it.isNotEmpty() }
        ?.joinToString(separator.toString())?.takeIf { it.isNotEmpty() }

/** Trims whitespace and EF padding (`0x00` / `0xFF` runs, surfaced as U+0000 / U+00FF / U+FFFF). */
private fun String.trimSimFieldPadding(): String =
    trim { it.isWhitespace() || it == '\u0000' || it == '\u00FF' || it == '\uFFFF' }

/** One SIM email address from a delimited value: the first address, separator- and padding-free. */
internal fun normalizeSimEmail(raw: String?): String? =
    normalizeSimDelimited(raw, ',')?.substringBefore(',')

/**
 * True when ([name], [type]) names a SIM account: the app's virtual ADN
 * account ([SIM_ACCOUNT_TYPE]) or a SIM account registered with the contacts
 * provider (Android 16 `SimContacts.getSimAccounts`, passed in as
 * [providerSimAccounts] so callers control when that query runs).
 */
internal fun isSimAccount(
    name: String?,
    type: String?,
    providerSimAccounts: List<ProviderAccount>,
): Boolean =
    isSimAccountType(type) ||
        ProviderAccount(name.orEmpty(), type.orEmpty()) in providerSimAccounts

/**
 * Decodes (on read) or re-encodes (on write) the email rows of a SIM
 * contact: [normalizeSimProviderEmails] when ([name], [type]) is a SIM
 * account, [details] unchanged otherwise.
 */
internal fun normalizeSimEmailsForAccount(
    name: String?,
    type: String?,
    providerSimAccounts: List<ProviderAccount>,
    details: com.vayunmathur.contacts.data.ContactDetails,
): com.vayunmathur.contacts.data.ContactDetails =
    if (isSimAccount(name, type, providerSimAccounts)) {
        normalizeSimProviderEmails(details)
    } else {
        details
    }

/**
 * Repairs the email rows of a provider-backed SIM contact (#935). The
 * contacts provider holds a SIM contact's addresses as ordinary Email data
 * rows, but the row it creates from the card is the ICC delimited string
 * verbatim — trailing comma included — so every app reading the provider
 * (and this app's editor, which loads provider contacts as-is) shows
 * `"a@x.com,"`. Each stored row is split back into its real addresses:
 * the first keeps the row id (an edit then updates that row in place),
 * any further addresses become new rows, and separator/padding-only rows
 * are dropped. Non-SIM contacts are never passed through here: a device
 * or cloud address is stored by its own provider and is not ours to
 * rewrite.
 */
internal fun normalizeSimProviderEmails(
    details: com.vayunmathur.contacts.data.ContactDetails
): com.vayunmathur.contacts.data.ContactDetails =
    details.copy(
        emails = details.emails.flatMap { email ->
            val addresses = normalizeSimDelimited(email.address, ',')
                ?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
            addresses.mapIndexed { index, address ->
                if (index == 0) {
                    email.copy(address = address)
                } else {
                    email.copy(id = 0, address = address)
                }
            }
        }
    )

const val SIM_ACCOUNT_TYPE = "com.vayunmathur.contacts.sim"

/**
 * SIM ADN rows store a single name, a single number, and a single email address.
 * The add/edit form therefore offers exactly one phone field and one email field
 * for SIM accounts: no type selectors and no add-more buttons.
 */
const val SIM_MAX_PHONE_NUMBERS = 1
const val SIM_MAX_EMAILS = 1

/** Account type for the app's on-device local accounts (renamable/deletable by the user). */
const val LOCAL_ACCOUNT_TYPE = "com.vayunmathur.contacts.local"

fun isSimAccountType(type: String?): Boolean = type == SIM_ACCOUNT_TYPE

/**
 * True for accounts the app may rename/delete: its own local type, plus the
 * device-local account whose type is null/empty (e.g. contacts created by
 * another local contacts app that has no sync adapter). Synced accounts
 * (Google etc.) and SIM accounts have a real non-empty type and are excluded.
 */
fun isLocalAccountType(type: String?): Boolean = type.isNullOrBlank() || type == LOCAL_ACCOUNT_TYPE

/**
 * True for the implicit device-local account, which the provider identifies by having
 * *neither* an account name nor a type. It cannot be renamed: the provider requires an
 * account to specify both fields or neither, so a name-only rename leaves rows it
 * rejects on the next insert.
 */
fun isDefaultLocalAccount(name: String?, type: String?): Boolean =
    name.isNullOrBlank() && type.isNullOrBlank()

/** Reads and writes SIM ADN rows and projects them into the unified [Contact] model. */
object SimContactsDataSource {

    private const val TAG = "SimContacts"
    private const val BASE_URI = "content://icc/adn"

    /** Base ADN URI observers register on; the base for per-subId URIs. */
    internal const val SIM_ADN_BASE_URI: String = BASE_URI

    // Broad catch is deliberate: OEM ICC providers throw undocumented
    // RuntimeExceptions (not just SecurityException) on emulators and
    // devices without a physical SIM.
    @Suppress("TooGenericExceptionCaught")
    fun getActiveSubscriptionIds(context: Context): List<Int> {
        return try {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_PHONE_STATE
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                // Still try — some devices allow reading without READ_PHONE_STATE
                // but SubscriptionManager will throw SecurityException otherwise.
            }
            // Prefer SubscriptionManager
            val subMgr =
                context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
            val list = querySubscriptionInfoList(subMgr)
            list?.mapNotNull { it.subscriptionId } ?: emptyList()
        } catch (e: Exception) {
            Log.status(TAG, "getActiveSubscriptionIds failed", e)
            emptyList()
        }
    }

    // Broad catch is deliberate: OEM ICC providers throw undocumented
    // RuntimeExceptions (not just SecurityException) on emulators and
    // devices without a physical SIM.
    @Suppress("TooGenericExceptionCaught")
    private fun querySubscriptionInfoList(
        subMgr: SubscriptionManager
    ): List<android.telephony.SubscriptionInfo>? {
        return try {
            subMgr.activeSubscriptionInfoList
        } catch (e: SecurityException) {
            Log.status(TAG, "No permission for activeSubscriptionInfoList", e)
            null
        } catch (e: Exception) {
            Log.status(TAG, "Failed to get active subscriptions", e)
            null
        }
    }

    // Broad catch is deliberate: OEM ICC providers throw undocumented
    // RuntimeExceptions (not just SecurityException) on emulators and
    // devices without a physical SIM.
    @Suppress("TooGenericExceptionCaught")
    fun listSimContacts(context: Context): List<SimContact> {
        val result = mutableListOf<SimContact>()
        try {
            val subIds = getActiveSubscriptionIds(context)
            val uris: List<Pair<Uri, Int?>> = if (subIds.isNotEmpty()) {
                subIds.map { subId -> "$BASE_URI/subId/$subId".toUri() to subId }
            } else {
                listOf(BASE_URI.toUri() to null)
            }
            for ((uri, subId) in uris) {
                collectSimContactsFromUri(context, uri, subId, result)
            }
        } catch (e: Exception) {
            Log.status(TAG, "listSimContacts failed", e)
        }
        // Per-entry display (#968): the ICC provider matches update/delete by
        // whole record, so identical ADN rows are distinct entries. Collapse
        // only true re-reads of the same row — same raw _id on the same SIM —
        // and fall back to the content key only when the provider exposes no
        // _id (_id == -1), where rows cannot be told apart.
        return result.distinctBy { sc ->
            if (sc.id >= 0L) {
                "id|${sc.subscriptionId}|${sc.id}"
            } else {
                "content|${sc.subscriptionId}|${sc.name}|${sc.number}|${sc.emails}|${sc.anrs}"
            }
        }
    }

    // Broad catch is deliberate: OEM ICC providers throw undocumented
    // RuntimeExceptions (not just SecurityException) on emulators and
    // devices without a physical SIM.
    @Suppress("TooGenericExceptionCaught")
    private fun collectSimContactsFromUri(
        context: Context,
        uri: Uri,
        subId: Int?,
        result: MutableList<SimContact>,
    ) {
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.count == 0) return
                val indexes = SimColumnIndexes(cursor)
                while (cursor.moveToNext()) {
                    readSimRow(cursor, indexes, subId)?.let { result.add(it) }
                }
            }
        } catch (e: SecurityException) {
            Log.status(TAG, "SecurityException querying $uri", e)
        } catch (e: Exception) {
            Log.status(TAG, "Failed querying $uri", e)
        }
    }

    private class SimColumnIndexes(cursor: android.database.Cursor) {
        val nameIdx = pickColumn(cursor, "name", "tag")
        val numberIdx = pickColumn(cursor, "number", "newNumber")
        val emailsIdx = pickColumn(cursor, "emails", "email")
        val anrsIdx = cursor.getColumnIndex("anrs")
        val idIdx = cursor.getColumnIndex("_id")

        private fun pickColumn(
            cursor: android.database.Cursor,
            primary: String,
            fallback: String,
        ): Int = when {
            cursor.getColumnIndex(primary) != -1 -> cursor.getColumnIndex(primary)
            cursor.getColumnIndex(fallback) != -1 -> cursor.getColumnIndex(fallback)
            else -> -1
        }
    }

    // Broad catch is deliberate: OEM ICC providers throw undocumented
    // RuntimeExceptions (not just SecurityException) on emulators and
    // devices without a physical SIM.
    @Suppress("TooGenericExceptionCaught")
    private fun readSimRow(
        cursor: android.database.Cursor,
        indexes: SimColumnIndexes,
        subId: Int?,
    ): SimContact? {
        return try {
            val rawName = if (indexes.nameIdx != -1) cursor.getString(indexes.nameIdx) else null
            val rawNumber =
                if (indexes.numberIdx != -1) cursor.getString(indexes.numberIdx) else null
            val rawEmails =
                if (indexes.emailsIdx != -1) cursor.getString(indexes.emailsIdx) else null
            val rawAnrs =
                if (indexes.anrsIdx != -1) cursor.getString(indexes.anrsIdx) else null
            val name = rawName?.trim().orEmpty()
            val number = rawNumber?.trim().orEmpty()
            if (name.isEmpty() && number.isEmpty()) return null
            val id = readSimRowId(cursor, indexes.idIdx)
            SimContact(
                id = id,
                name = name,
                number = number,
                emails = normalizeSimDelimited(rawEmails, ','),
                subscriptionId = subId,
                anrs = normalizeSimDelimited(rawAnrs, ':')
            )
        } catch (e: Exception) {
            Log.status(TAG, "Skipping SIM row", e)
            null
        }
    }

    private fun readSimRowId(cursor: android.database.Cursor, idIdx: Int): Long {
        if (idIdx == -1) return -1L
        return try {
            cursor.getLong(idIdx)
        } catch (_: Exception) {
            -1L
        }
    }

    // Broad catch is deliberate: OEM ICC providers throw undocumented
    // RuntimeExceptions (not just SecurityException) on emulators and
    // devices without a physical SIM.
    @Suppress("TooGenericExceptionCaught")
    fun insertSimContact(
        context: Context,
        name: String,
        number: String,
        email: String? = null,
        subscriptionId: Int? = null
    ): Boolean {
        if (name.isBlank() && number.isBlank()) return false
        return try {
            val subIds = if (subscriptionId != null) {
                listOf(subscriptionId)
            } else {
                getActiveSubscriptionIds(context)
            }
            val targetSubId = subIds.firstOrNull() ?: subscriptionId
            val uri = if (targetSubId != null) {
                "$BASE_URI/subId/$targetSubId".toUri()
            } else {
                BASE_URI.toUri()
            }
            val values = ContentValues().apply {
                // The ICC provider's only keys are tag/number/emails/anrs
                // (IccProvider.STR_*); aliases such as "email" are ignored by
                // AOSP and, on OEM variants that do read them, risk being
                // stored as a second address. Write the canonical key only,
                // with any provider trailing separator stripped first.
                put("tag", name)
                put("number", number)
                normalizeSimDelimited(email, ',')?.let { put("emails", it) }
            }
            val inserted = context.contentResolver.insert(uri, values)
            if (inserted != null) notifySimChanged(context, uri)
            inserted != null
        } catch (e: SecurityException) {
            Log.error(TAG, "SecurityException inserting SIM contact", e)
            false
        } catch (e: Exception) {
            Log.error(TAG, "insertSimContact failed", e)
            false
        }
    }

    /**
     * Edits a row in place. The provider identifies the existing row by the *whole*
     * old record in the values (`tag`/`number`/`emails`/`anrs`) and replaces it with
     * `newTag`/`newNumber`/`newEmails`/`newAnrs`: telephony's update-by-search
     * compares every field (`AdnRecord.isEqual`), so omitting the old email leaves
     * an emailed row unmatched. On the legacy cache that reads as a failed update;
     * on the Android 16 modem phonebook cache an unmatched search is treated as
     * an insert, duplicating the contact (#936). ANRs the editor does not model
     * are carried over unchanged rather than dropped by the edit.
     *
     * Preferred over delete-then-insert, which cannot be made reliable: the ICC provider parses
     * the selection string itself and ignores selectionArgs (see [deleteSingle]).
     */
    // Broad catch is deliberate: OEM ICC providers throw undocumented
    // RuntimeExceptions (not just SecurityException) on emulators and
    // devices without a physical SIM.
    @Suppress("TooGenericExceptionCaught")
    fun updateSimContact(
        context: Context,
        old: SimContact,
        name: String,
        number: String,
        email: String? = null,
        subscriptionId: Int? = null
    ): Boolean {
        if (name.isBlank() && number.isBlank()) return false
        return try {
            val targetSubId = subscriptionId ?: old.subscriptionId
            val uri = if (targetSubId != null) {
                "$BASE_URI/subId/$targetSubId".toUri()
            } else {
                BASE_URI.toUri()
            }
            val oldAnrs = normalizeSimDelimited(old.anrs, ':').orEmpty()
            val values = ContentValues().apply {
                put("tag", old.name)
                put("number", old.number)
                put("emails", normalizeSimDelimited(old.emails, ',').orEmpty())
                put("anrs", oldAnrs)
                put("newTag", name)
                put("newNumber", number)
                // Unconditional: an omitted key leaves the old address in place, so clearing an
                // email would report success without changing anything.
                put("newEmails", normalizeSimDelimited(email, ',').orEmpty())
                put("newAnrs", oldAnrs)
            }
            val updated = context.contentResolver.update(uri, values, null, null) > 0
            if (updated) notifySimChanged(context, uri)
            updated
        } catch (e: SecurityException) {
            Log.error(TAG, "SecurityException updating SIM contact", e)
            false
        } catch (e: Exception) {
            Log.error(TAG, "updateSimContact failed", e)
            false
        }
    }

    // Broad catch is deliberate: OEM ICC providers throw undocumented
    // RuntimeExceptions (not just SecurityException) on emulators and
    // devices without a physical SIM.
    @Suppress("TooGenericExceptionCaught")
    fun deleteSimContact(context: Context, simContact: SimContact): Boolean {
        return try {
            deleteSimContactInternal(context, simContact)
        } catch (e: Exception) {
            Log.error(TAG, "deleteSimContact failed", e)
            false
        }
    }

    private fun deleteSimContactInternal(context: Context, simContact: SimContact): Boolean {
            val uri = if (simContact.subscriptionId != null) {
                "$BASE_URI/subId/${simContact.subscriptionId}".toUri()
            } else {
                // Try all known URIs if subId unknown
                val subIds = getActiveSubscriptionIds(context)
                if (subIds.isNotEmpty()) {
                    // Stop after the first matching URI deletes one row: BASE_URI
                    // aliases the default subscription, so falling through to it
                    // after a subId delete removes a second duplicate entry (#1000).
                    for (sid in subIds) {
                        if (deleteSingle(context, "$BASE_URI/subId/$sid".toUri(), simContact)) return true
                    }
                    return deleteSingle(context, BASE_URI.toUri(), simContact)
                }
                BASE_URI.toUri()
            }
            return deleteSingle(context, uri, simContact)
    }

    private fun deleteSingle(context: Context, uri: Uri, simContact: SimContact): Boolean {
        // The ICC provider parses this selection itself - splitting on "AND" then "=" and stripping
        // surrounding quotes - and never looks at selectionArgs, so a bound "?" is compared
        // literally and matches nothing. The values have to be inlined.
        val tag = simContact.name.asIccLiteral()
        val number = simContact.number.asIccLiteral()
        // The provider rebuilds the old record from this selection and matches
        // it whole (see updateSimContact), so the primary variant must carry
        // the row's emails/ANRs too; tag+number alone cannot match an emailed
        // row and the delete silently leaves it in place (#934). The looser
        // variants remain for OEM providers that match on fewer fields.
        val emails = normalizeSimDelimited(simContact.emails, ',')
        val anrs = normalizeSimDelimited(simContact.anrs, ':')
        val full = buildString {
            append("tag=$tag AND number=$number")
            if (emails != null) append(" AND emails=${emails.asIccLiteral()}")
            if (anrs != null) append(" AND anrs=${anrs.asIccLiteral()}")
        }
        val variants = listOfNotNull(
            full,
            "tag=$tag AND number=$number",
            "name=$tag AND number=$number",
            // The fallback uses the number alone and is skipped for a contact with no
            // number, where an empty number would match every other numberless record.
            "number=$number".takeIf { simContact.number.isNotBlank() },
        )
        // Broad catch is deliberate: OEM ICC providers throw undocumented
        // RuntimeExceptions on unsupported selection syntax variants.
        @Suppress("TooGenericExceptionCaught")
        for (where in variants) {
            try {
                val count = context.contentResolver.delete(uri, where, null)
                if (count > 0) {
                    notifySimChanged(context, uri)
                    return true
                }
            } catch (e: Exception) {
                Log.debug(TAG, "SIM delete variant failed", e)
            }
        }
        // Last resort: query then delete by encoding? Some providers expect content://icc/adn/#
        // Not supported uniformly — return false
        return false
    }

    /**
     * Quotes a value for the ICC provider's own selection parser, which strips one leading and one
     * trailing quote and leaves the rest alone - so an apostrophe inside the value survives and
     * must not be escaped.
     */
    private fun String.asIccLiteral(): String = "'$this'"

    /**
     * Broadcasts our own ADN write to any observer of the SIM provider. The
     * platform IccProvider does not reliably notify these URIs itself, and the
     * app's contacts observer watches ContactsContract only, so without this a
     * successful write can sit invisible until the next unrelated re-sync.
     * Notifying both the written URI and the base URI covers subId-scoped and
     * base-URI observers. Best effort: notification must never fail a write.
     */
    // Broad catch is deliberate: notifyChange is best-effort and must never fail a write.
    @Suppress("TooGenericExceptionCaught")
    private fun notifySimChanged(context: Context, uri: Uri) {
        try {
            context.contentResolver.notifyChange(uri, null)
            val base = BASE_URI.toUri()
            if (uri != base) context.contentResolver.notifyChange(base, null)
            // Other contacts apps watch the contacts provider, not the ICC
            // provider, and re-read (including any SIM aggregation their
            // provider performs) only when it changes. A SIM write never
            // touches that provider, so without this hint they keep showing
            // the pre-write snapshot until a SIM swap forces a reload (#934).
            // This also re-triggers our own contacts observer, whose debounced
            // re-sync is a second chance if the immediate post-write ADN read
            // still serves the provider's pre-write cache.
            context.contentResolver.notifyChange(ContactsContract.Contacts.CONTENT_URI, null)
        } catch (e: Exception) {
            Log.debug(TAG, "notifySimChanged failed", e)
        }
    }

    fun hasSim(context: Context): Boolean {
        return try {
            getActiveSubscriptionIds(context).isNotEmpty()
        } catch (_: Exception) { false }
    }

    // --- Virtual SIM accounts ---

    /** One active SIM subscription: its subscription id, slot, display name and carrier. */
    data class SimSubscriptionInfo(
        val subscriptionId: Int,
        val slotIndex: Int,
        val displayName: String?,
        val carrierName: CharSequence?
    )

    /**
     * Returns one entry per active SIM subscription, with slot/carrier info.
     * Falls back to [getActiveSubscriptionIds]-based entries when SubscriptionInfo
     * read needs unavailable permission.
     */
    // Broad catch is deliberate: OEM ICC providers throw undocumented
    // RuntimeExceptions (not just SecurityException) on emulators and
    // devices without a physical SIM.
    @Suppress("TooGenericExceptionCaught")
    fun getSimSubscriptionInfos(context: Context): List<SimSubscriptionInfo> {
        return try {
            val subMgr =
                context.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
            val list = querySubscriptionInfoList(subMgr)
                ?: return getActiveSubscriptionIds(context).mapIndexed { idx, sid ->
                    SimSubscriptionInfo(sid, idx, null, null)
                }
            list.mapNotNull { info ->
                readSubscriptionInfo(info)
            }
        } catch (e: Exception) {
            Log.status(TAG, "getSimSubscriptionInfos failed", e)
            emptyList()
        }
    }

    private fun readSubscriptionInfo(
        info: android.telephony.SubscriptionInfo,
    ): SimSubscriptionInfo {
        return try {
            SimSubscriptionInfo(
                subscriptionId = info.subscriptionId,
                slotIndex = info.simSlotIndex,
                displayName = info.displayName?.toString(),
                carrierName = info.carrierName
            )
        } catch (_: Exception) {
            SimSubscriptionInfo(info.subscriptionId, 0, null, null)
        }
    }

    /** 1-based SIM slot number, for display. */
    fun slotNumberFor(info: SimSubscriptionInfo): Int =
        if (info.slotIndex >= 0) info.slotIndex + 1 else 1

    fun getSimAccountDisplayLabel(context: Context, info: SimSubscriptionInfo): String {
        val base = context.getString(R.string.sim_slot_label, slotNumberFor(info))
        val carrier = info.carrierName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: info.displayName?.trim()
                ?.takeIf { it.isNotEmpty() && !it.equals(base, ignoreCase = true) }
        return if (carrier != null) "$base — $carrier" else base
    }

    /**
     * Stable virtual account name for a subscription — the subId string.
     * The display label is [getSimAccountDisplayLabel]; the stored account name
     * must be opaque and survive carrier renames, so we key on subId.
     */
    fun accountNameFor(info: SimSubscriptionInfo): String = info.subscriptionId.toString()

    /**
     * Account name for a raw SimContact. Falls back to subId string or empty.
     */
    fun accountNameForSimContact(sc: SimContact): String = sc.subscriptionId?.toString() ?: ""

    // ---- Projection into unified Contact model ----

    private const val SIM_SYNTHETIC_ID_BASE: Long = -1_000_000_000L
    private const val ID_HASH_MASK: Long = 0xFFFFFFFFL

    /**
     * Deterministic stable negative id for a SIM-backed Contact so it never
     * collides with real RawContacts ids and survives remove+reinsert of
     * a different row before it in the cursor. Hash is on (subId|name|number|email).
     */
    fun syntheticIdFor(sc: SimContact, occurrence: Int = 0): Long {
        val content = "${sc.subscriptionId}|${sc.name}|${sc.number}|${sc.emails}|${sc.anrs}"
        val key = if (occurrence <= 0) content else "$content|occ=$occurrence"
        val h = key.hashCode()
        // Map signed int hash into a negative Long away from -1..-N used by AutoIncrement edge.
        return SIM_SYNTHETIC_ID_BASE - (h.toLong() and ID_HASH_MASK)
    }

    /**
     * Occurrence-distinct synthetic ids for [sims] in cursor order (#968):
     * content-identical rows share the [syntheticIdFor] base, so the second
     * and later such rows get occurrence 1, 2, … ids. Stable as long as the
     * cursor order is stable, which is the order [listSimContacts] returns.
     */
    internal fun syntheticIdsFor(sims: List<SimContact>): List<Long> {
        val seen = mutableMapOf<Long, Int>()
        return sims.map { sc ->
            val base = syntheticIdFor(sc)
            val occurrence = seen.getOrDefault(base, 0)
            seen[base] = occurrence + 1
            syntheticIdFor(sc, occurrence)
        }
    }

    /** The row in [sims] (cursor order) whose occurrence-distinct synthetic id is [id], or null. */
    internal fun simContactForSyntheticId(sims: List<SimContact>, id: Long): SimContact? {
        val ids = syntheticIdsFor(sims)
        val index = ids.indexOf(id)
        return if (index >= 0) sims[index] else null
    }

    /**
     * Projects ICC ADN rows into synthetic [com.vayunmathur.contacts.data.Contact]
     * objects carrying accountType=SIM_ACCOUNT_TYPE and accountName=subId string.
     * Only name+phone+email survive on SIM; other details are defaulted/empty.
     */
    fun simContactsAsContacts(context: Context): List<com.vayunmathur.contacts.data.Contact> {
        val sims = listSimContacts(context)
        if (sims.isEmpty()) return emptyList()
        val ids = syntheticIdsFor(sims)
        // ADN has no STARRED: favourites come from the local overlay (#970).
        val favoriteKeys = ContactsPrefs(context).favoriteSimKeys()
        return sims.mapIndexed { index, sc ->
            simContactToContact(
                sc, ids[index],
                isFavorite = ContactsPrefs.favoriteKeyFor(sc) in favoriteKeys,
            )
        }
    }

    fun simContactToContact(sc: SimContact): com.vayunmathur.contacts.data.Contact =
        simContactToContact(sc, syntheticIdFor(sc))

    internal fun simContactToContact(
        sc: SimContact,
        syntheticId: Long,
        isFavorite: Boolean = false,
    ): com.vayunmathur.contacts.data.Contact {
        val display = sc.name.trim()
        // Split on first space for given/family fallback; full value preserved via Name.value join.
        val first = display.substringBefore(" ").ifEmpty { display }
        val last = if (" " in display) display.substringAfter(" ") else ""
        // Even an unnamed SIM still has firstName/lastName split; Name.value is blank if both empty.
        val nameObj = com.vayunmathur.contacts.data.Name(0, "", first, "", last, "")
        val phones = if (sc.number.isNotBlank()) {
            val mobileType = android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
            listOf(com.vayunmathur.contacts.data.PhoneNumber(0, sc.number, mobileType))
        } else {
            emptyList()
        }
        // ADN can hold several addresses, but the unified model's SIM shape
        // (and the editor) carries one; extras stay in the row and are matched
        // on update/delete via SimContact.emails, not shown as one long address.
        val emails = normalizeSimEmail(sc.emails)?.let {
            val homeType = android.provider.ContactsContract.CommonDataKinds.Email.TYPE_HOME
            listOf(com.vayunmathur.contacts.data.Email(0, it, homeType))
        } ?: emptyList()
        val defaultNicknameType =
            android.provider.ContactsContract.CommonDataKinds.Nickname.TYPE_DEFAULT
        val details = com.vayunmathur.contacts.data.ContactDetails(
            phoneNumbers = phones,
            emails = emails,
            addresses = emptyList(),
            dates = emptyList(),
            photos = emptyList(),
            names = listOf(nameObj),
            orgs = listOf(com.vayunmathur.contacts.data.Organization(0, "")),
            notes = listOf(com.vayunmathur.contacts.data.Note(0, "")),
            nicknames = listOf(
                com.vayunmathur.contacts.data.Nickname(0, "", defaultNicknameType)
            ),
            groups = emptyList()
        )
        return com.vayunmathur.contacts.data.Contact(
            id = syntheticId,
            accountType = SIM_ACCOUNT_TYPE,
            accountName = accountNameForSimContact(sc),
            isFavorite = isFavorite,
            details = details,
            simIndex = sc.id.takeIf { it >= 0L },
        )
    }

    /**
     * Finds the SimContact backing a synthetic Contact (by match on synthetic id),
     * or by (name|number) scan when id was not produced by [syntheticIdFor].
     */
    fun findBackingSimContact(context: Context, contact: com.vayunmathur.contacts.data.Contact): SimContact? {
        if (!isSimAccountType(contact.accountType)) return null
        val all = listSimContacts(context)
        val byId = simContactForSyntheticId(all, contact.id)
        if (byId != null) return byId
        // Fallback: match on accountName (subId) + first phone + display name.
        // Never fall back to an unrelated row on the same SIM, or editing/deleting
        // a stale SIM contact would overwrite or delete someone else's contact.
        val subId = contact.accountName?.toIntOrNull()
        val phone = contact.details.phoneNumbers.firstOrNull()?.number?.trim() ?: ""
        val disp = contact.name.value.trim()
        if (phone.isEmpty() && disp.isEmpty()) return null
        return all.firstOrNull {
            (subId == null || it.subscriptionId == subId) &&
                (phone.isEmpty() || it.number.trim() == phone) &&
                (disp.isEmpty() || it.name.trim() == disp)
        }
    }
}
