package com.vayunmathur.contacts.platform

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.SaveOutcome
import com.vayunmathur.contacts.data.SimContactsDataSource
import com.vayunmathur.contacts.data.isSimAccountType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * SIM-backed save path and SIM account labels, kept out of ContactViewModel
 * so the class stays under the function cap (see TooManyFunctions).
 * Called as viewModel.*.
 */
internal suspend fun ContactViewModel.persistSimContact(
    contact: com.vayunmathur.contacts.data.Contact
): Boolean {
    val subId = contact.accountName?.toIntOrNull()
    val name = simPersistName(contact)
    val number = contact.details.phoneNumbers.firstOrNull()?.number?.trim() ?: ""
    val email = contact.details.emails.firstOrNull()?.address?.trim()?.takeIf { it.isNotEmpty() }
    if (name.isBlank() && number.isBlank()) {
        Log.status("ContactViewModel", "SIM save skipped: name and number empty")
        return false
    }
    if (contact.id < 0) {
        updateExistingSimContact(contact, name, number, email, subId)?.let { return it }
    }
    val ok = SimContactsDataSource.insertSimContact(getApplication(), name, number, email, subId)
    if (!ok) Log.error("ContactViewModel", "Failed to insert SIM contact")
    if (ok) {
        // New SIM row: record its favourite flag in the local overlay (#970).
        com.vayunmathur.contacts.data.ContactsPrefs(getApplication<Application>())
            .setFavoriteSimContact(
                com.vayunmathur.contacts.data.SimContact(
                    name = name, number = number, emails = email, subscriptionId = subId,
                ),
                contact.isFavorite,
            )
    }
    syncFromSystem()
    if (ok) scheduleSimConvergenceSync()
    return ok
}

/**
 * Id of the SIM contact just written from [contact], read from the post-save sync.
 * SIM ids hash the row's contents ([SimContactsDataSource.syntheticIdFor]), so every edit
 * changes them. Falls back to number-only, then name-only, since cards may truncate names.
 */
internal fun ContactViewModel.findSavedSimContactId(
    contact: com.vayunmathur.contacts.data.Contact
): Long? {
    val subId = contact.accountName?.toIntOrNull()?.toString()
    val name = simPersistName(contact)
    val number = contact.details.phoneNumbers.firstOrNull()?.number?.trim().orEmpty()
    val candidates = allContactsState.value.filter {
        isSimAccountType(it.accountType) && (subId == null || it.accountName == subId)
    }
    fun numberOf(c: com.vayunmathur.contacts.data.Contact) =
        c.details.phoneNumbers.firstOrNull()?.number?.trim().orEmpty()
    val match = candidates.firstOrNull { it.name.value.trim() == name && numberOf(it) == number }
        ?: candidates.firstOrNull { number.isNotEmpty() && numberOf(it) == number }
        ?: candidates.firstOrNull { name.isNotEmpty() && it.name.value.trim() == name }
    return match?.id
}

internal fun ContactViewModel.simPersistName(
    contact: com.vayunmathur.contacts.data.Contact
): String =
    contact.name.value.trim().ifEmpty {
        contact.nickname.nickname.trim().ifEmpty {
            contact.details.phoneNumbers.firstOrNull()?.number?.trim() ?: ""
        }
    }

/**
 * Updates the existing SIM row in place (or relocates it). Returns null when there is
 * no existing row and the caller should fall through to insert.
 */
internal suspend fun ContactViewModel.updateExistingSimContact(
    contact: com.vayunmathur.contacts.data.Contact,
    name: String,
    number: String,
    email: String?,
    subId: Int?,
): Boolean? {
    val app = getApplication<Application>()
    // findBackingSimContact resolves occurrence-distinct synthetic ids
    // (#968), so duplicated rows edit their own backing row, not the first.
    val oldSc = SimContactsDataSource.findBackingSimContact(app, contact)
        ?: return null
    // Skip if no actual change — but a favourite toggle is a real change even
    // when name/number/email are untouched: ADN cannot store it, so persist
    // it in the local overlay first (#970). Previously this unchanged-check
    // reported success and the star silently did nothing.
    val isUnchanged = oldSc.name == name &&
        oldSc.number == number &&
        oldSc.emails == email &&
        oldSc.subscriptionId == subId
    if (isUnchanged) {
        com.vayunmathur.contacts.data.ContactsPrefs(app)
            .setFavoriteSimContact(oldSc, contact.isFavorite)
        return true
    }
    // Edit in place where possible. Moving a contact to a different SIM is not an
    // in-place edit, so that still falls through to delete-then-insert.
    val canEditInPlace = subId == null || subId == oldSc.subscriptionId
    if (canEditInPlace) {
        val preEditOldCount = SimContactsDataSource.listSimContacts(app).count { row ->
            row.subscriptionId == oldSc.subscriptionId &&
                row.name == oldSc.name &&
                row.number == oldSc.number &&
                row.emails.orEmpty() == oldSc.emails.orEmpty()
        }
        val updated = SimContactsDataSource.updateSimContact(app, oldSc, name, number, email, subId)
        if (updated) {
            // A provider whose update-by-search misses can still report
            // success: on Android 16 the modem phonebook cache inserts the
            // new record instead of replacing the old one (#936). Compare the
            // pre-edit and post-edit counts of rows matching the old record so
            // we only remove a leftover row when the count did not decrease —
            // otherwise editing one of several identical SIM entries (#1000)
            // would delete the remaining duplicate(s).
            if (!removeOldSimRowLeftByInsertingUpdate(app, oldSc, name, number, email, preEditOldCount)) {
                Log.error("ContactViewModel", "SIM edit aborted: could not remove the duplicated old SIM row")
                return false
            }
            // Favourite lives in the local overlay (#970); key it by the
            // edited row (same raw _id, new content) so the flag follows
            // this save rather than the pre-edit record.
            com.vayunmathur.contacts.data.ContactsPrefs(app)
                .setFavoriteSimContact(
                    oldSc.copy(name = name, number = number, emails = email),
                    contact.isFavorite,
                )
            syncFromSystem()
            scheduleSimConvergenceSync()
            return true
        }
    }
    // Delete-then-insert is only a safe fallback when the old row is actually
    // gone. Previously the delete result was discarded and the caller inserted
    // unconditionally, so any failed delete (e.g. an emailed row the old
    // tag+number-only match could not find) turned an edit into a duplicate:
    // the original plus the edited copy (#936). Report the failure instead.
    if (!SimContactsDataSource.deleteSimContact(app, oldSc)) {
        Log.error("ContactViewModel", "SIM edit aborted: could not remove the old SIM row")
        return false
    }
    return null
}

/**
 * Removes the pre-edit row when a provider update inserted the edited row
 * alongside it instead of replacing it (#936). The old-record search can
 * miss on a field the provider compares but does not expose to queries
 * (an ANR on a card whose ADN cursor has no `anrs` column is one), and an
 * inserting provider reports that miss as success, so the update's result
 * alone cannot be trusted. Only the both-rows-present case is acted on: a
 * re-read that still shows just the old row is the known stale-cache read
 * (see [scheduleSimConvergenceSync]) and must not delete the only copy.
 * Returns false only when both rows are present and the old one cannot be
 * removed; the caller then fails the save rather than leaving a duplicate.
 */
private fun ContactViewModel.removeOldSimRowLeftByInsertingUpdate(
    app: Application,
    oldSc: com.vayunmathur.contacts.data.SimContact,
    name: String,
    number: String,
    email: String?,
    preEditOldCount: Int,
): Boolean {
    val edited = oldSc.name != name || oldSc.number != number || oldSc.emails.orEmpty() != email.orEmpty()
    if (!edited || preEditOldCount <= 0) return true
    val rows = SimContactsDataSource.listSimContacts(app)
        .filter { it.subscriptionId == oldSc.subscriptionId }
    fun matches(row: com.vayunmathur.contacts.data.SimContact, n: String, num: String, mail: String?): Boolean =
        row.name == n && row.number == num && row.emails.orEmpty() == mail.orEmpty()
    val postOldRows = rows.filter { matches(it, oldSc.name, oldSc.number, oldSc.emails) }
    // A normal in-place update reduces the old-record count by one; any
    // remaining rows are distinct duplicates that must stay intact (#1000).
    if (postOldRows.size < preEditOldCount) return true
    val newPresent = rows.any { matches(it, name, number, email) }
    if (!newPresent) return true
    val target = postOldRows.firstOrNull { oldSc.id >= 0L && it.id == oldSc.id }
        ?: postOldRows.first()
    return SimContactsDataSource.deleteSimContact(app, target)
}

/**
 * Re-reads the SIM list once the ADN provider's read cache has had time to
 * converge on our write. Intermittently the immediate post-write
 * [syncFromSystem] reads stale provider data (the contact then appears only
 * after a SIM reinsert, see #841): the provider serves writes from a cache
 * that converges asynchronously, and nothing re-reads afterwards. The delayed
 * re-sync is coalesced through the debounced sync path, so bursts of SIM
 * writes cause at most one extra read.
 */
internal fun ContactViewModel.scheduleSimConvergenceSync() {
    viewModelScope.launch {
        delay(SIM_CONVERGENCE_DELAY_MILLIS)
        syncFromSystem()
    }
}

/** Delay before the SIM convergence re-sync; hoisted so tests can reference it. */
internal const val SIM_CONVERGENCE_DELAY_MILLIS = 2_000L

/**
 * Re-reads every contact source when the app returns to the foreground (#934).
 *
 * External SIM edits — another contacts app, a SIM toolkit, a modem-side
 * update — fire none of the triggers the ViewModel already has: the ICC
 * provider does not reliably notify `content://icc/adn`, the edit never
 * touches ContactsContract, and the subscription set is unchanged. Before
 * this, only a SIM swap (the subscription listener) forced a re-read, so an
 * externally changed SIM contact stayed stale for the whole session. A
 * foreground re-read is a lifecycle trigger, not polling: it runs once per
 * resume, and the initial resume is skipped because init already syncs.
 */
fun ContactViewModel.refreshOnForeground() {
    if (!hasHydratedContacts.value) return
    viewModelScope.launch { syncFromSystem() }
}

/**
 * Writes [contact] to the SIM or the contacts provider, telling a provider refusal of
 * the target account (#916) apart from other failures.
 */
internal suspend fun ContactViewModel.persistContactWithOutcome(
    contact: com.vayunmathur.contacts.data.Contact
): SaveOutcome {
    if (isSimAccountType(contact.accountType)) {
        return if (persistSimContact(contact)) SaveOutcome.SAVED else SaveOutcome.FAILED
    }
    return persistProviderContact(contact)
}

internal suspend fun ContactViewModel.persistProviderContact(
    contact: com.vayunmathur.contacts.data.Contact
): SaveOutcome {
    val app = getApplication<Application>()
    val contactId = contact.id
    val details = contact.details
    // Read the old rows straight from the provider rather than trusting the cached
    // list: the cache lags the provider across account syncs and external edits, and
    // updates built against stale data-row ids match zero rows without error, so the
    // batch reports success while nothing changes.
    val oldDetails = contactId.takeIf { it != 0L }?.let {
        runCatching { com.vayunmathur.contacts.data.getDetails(app, it) }.getOrNull()
            ?: com.vayunmathur.contacts.data.ContactDetails.empty()
    } ?: contacts.value.find { it.id == contactId }?.details
        ?: allContactsState.value.find { it.id == contactId }?.details
        ?: com.vayunmathur.contacts.data.ContactDetails.empty()
    val outcome = contact.saveWithOutcome(app, details, oldDetails)
    if (outcome == SaveOutcome.SAVED) {
        if (isCalendarSyncEnabled.value) {
            if (contactId != 0L) {
                com.vayunmathur.contacts.sync.CalendarSyncHelper.syncContact(app, contact)
            } else if (details.dates.any {
                it.type == com.vayunmathur.contacts.data.CDKEvent.TYPE_BIRTHDAY ||
                    it.type == com.vayunmathur.contacts.data.CDKEvent.TYPE_ANNIVERSARY
            }
            ) {
                com.vayunmathur.contacts.sync.CalendarSyncHelper.syncAll(app)
            }
        }
        // The provider observer re-syncs on its own debounce, but an edit must be
        // visible immediately - refresh now so the details page and list update
        // without waiting for the observer round-trip.
        syncFromSystem()
    }
    return outcome
}

fun ContactViewModel.simDisplayLabel(account: ContactAccount): String? =
    simAccountLabelsState.value["${account.type}|${account.name}"]

fun ContactViewModel.simDisplayLabelFor(type: String?, name: String?): String? =
    simAccountLabelsState.value["${type ?: ""}|${name ?: ""}"]

internal fun ContactViewModel.simSlotLabelsFor(
    infos: List<SimContactsDataSource.SimSubscriptionInfo>
): Map<String, String> {
    val app = getApplication<Application>()
    return infos.associate { info ->
        "$SIM_ACCOUNT_TYPE|${SimContactsDataSource.accountNameFor(info)}" to
            app.getString(R.string.sim_slot_label, SimContactsDataSource.slotNumberFor(info))
    }
}
