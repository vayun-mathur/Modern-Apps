package com.vayunmathur.contacts.platform

import android.app.Application
import android.content.ContentProviderOperation
import android.provider.ContactsContract
import androidx.lifecycle.viewModelScope
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.LOCAL_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.NewContactAccountPolicy
import com.vayunmathur.contacts.data.NewContactRestriction
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.SimContactsDataSource
import com.vayunmathur.contacts.data.SimPhonebookStore
import com.vayunmathur.contacts.data.isDefaultLocalAccount
import com.vayunmathur.contacts.data.isLocalAccountType
import com.vayunmathur.contacts.data.isMessengerAccountType
import com.vayunmathur.contacts.data.isSimAccountType
import com.vayunmathur.contacts.data.rewriteNoYearSentinel
import com.vayunmathur.contacts.data.toSimProfile
import com.vayunmathur.contacts.domain.AccountPolicy
import com.vayunmathur.contacts.domain.AccountRenameGuard
import com.vayunmathur.contacts.domain.ContactSorting
import com.vayunmathur.contacts.domain.LocalRenameRequest
import com.vayunmathur.contacts.domain.ProviderContactSummary
import com.vayunmathur.contacts.sync.CalendarSyncHelper
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** WHERE clause (+ selection args) matching a RawContacts account, treating blank as NULL/empty. */
internal fun ContactViewModel.accountSelection(
    type: String,
    name: String,
): Pair<String, Array<String>> {
    val args = ArrayList<String>()
    val typeClause =
        if (type.isEmpty()) {
            "(${ContactsContract.RawContacts.ACCOUNT_TYPE} IS NULL OR ${ContactsContract.RawContacts.ACCOUNT_TYPE} = '')"
        } else {
            args.add(type)
            "${ContactsContract.RawContacts.ACCOUNT_TYPE} = ?"
        }
    val nameClause =
        if (name.isEmpty()) {
            "(${ContactsContract.RawContacts.ACCOUNT_NAME} IS NULL OR ${ContactsContract.RawContacts.ACCOUNT_NAME} = '')"
        } else {
            args.add(name)
            "${ContactsContract.RawContacts.ACCOUNT_NAME} = ?"
        }
    return "$typeClause AND $nameClause" to args.toTypedArray()
}

internal fun encodeAccountComponent(raw: String): String = AccountPolicy.encodeComponent(raw)

internal fun decodeAccountComponent(encoded: String): String = AccountPolicy.decodeComponent(encoded)

internal fun encodeExtraAccountEntry(
    name: String,
    type: String,
): String = AccountPolicy.encodeExtraAccount(name, type)

internal fun encodeHiddenAccountKey(
    type: String,
    name: String,
): String = AccountPolicy.encodeHiddenKey(type, name)

internal fun decodeExtraAccountEntryClean(entry: String): ContactAccount? =
    AccountPolicy.decodeExtraAccountClean(entry)?.let { ContactAccount(it.first, it.second) }

internal fun decodeHiddenKeyClean(entry: String): Pair<String, String>? = AccountPolicy.decodeHiddenKeyClean(entry)

/** Accounts offered in Settings and account pickers (messenger accounts always excluded). */
internal fun visibleAccounts(accounts: List<ContactAccount>): List<ContactAccount> =
    accounts.filterNot { isMessengerAccountType(it.type) }

fun ContactViewModel.loadAccounts() {
    viewModelScope.launch(Dispatchers.IO) { loadAccountsInternal() }
}

internal suspend fun ContactViewModel.loadAccountsInternal(
    simInfos: List<SimContactsDataSource.SimSubscriptionInfo>? = null,
) {
    val providerPairs =
        contactSourceLoader.load(
            sourceName = "provider-accounts",
            timeoutMillis = contactSourceTimeoutMillis,
        ) { repository.queryProviderAccountPairs() } ?: emptySet()
    val providerAccounts = providerPairs.mapTo(mutableSetOf()) { ContactAccount(it.first, it.second) }

    migrateLegacyAccounts()
    val savedAccounts = loadSavedAccounts()
    migrateHiddenAccountKeys()

    val profiles = resolveSimProfilesForAccounts(simInfos)
    val restriction: NewContactRestriction? =
        contactSourceLoader.load(
            sourceName = "default-account",
            timeoutMillis = contactSourceTimeoutMillis,
        ) { NewContactAccountPolicy.resolve(defaultAccountSource) }
    newContactRestrictionState.value = restriction

    val existingSimAccounts =
        allContactsState.value
            .filter { it.accountType == SIM_ACCOUNT_TYPE }
            .mapTo(mutableSetOf()) { it.accountName.orEmpty() }
    val writableSimAccounts =
        profiles
            .filter { it.supportsWritablePhonebook || it.accountName in existingSimAccounts }
            .map { ContactAccount(it.accountName, SIM_ACCOUNT_TYPE) }

    val redundantProviderSims =
        AccountPolicy
            .redundantProviderSimAccounts(
                providerSimAccounts = syncCoordinator.currentProviderSimAccounts(),
                simProfiles = profiles,
                remainingProviderContacts =
                    allContactsState.value
                        .filterNot { it.accountType == SIM_ACCOUNT_TYPE }
                        .map { ProviderContactSummary(it.id, it.accountName, it.accountType, it.name.value, "") },
            ).mapTo(mutableSetOf()) { ContactAccount(it.first, it.second) }

    val cloud = restriction?.cloudAccount?.let { ContactAccount(it.name, it.type) }
    val combined =
        (providerAccounts - redundantProviderSims) +
            savedAccounts +
            writableSimAccounts +
            listOfNotNull(cloud)
    val collator = ContactSorting.collator()
    accountsState.value =
        visibleAccounts(combined.toList()).sortedWith(
            compareBy(collator) { acc ->
                if (acc.type == SIM_ACCOUNT_TYPE) {
                    simAccountLabelsState.value["${acc.type}|${acc.name}"] ?: acc.name
                } else {
                    acc.name
                }
            },
        )
}

private suspend fun ContactViewModel.resolveSimProfilesForAccounts(
    simInfos: List<SimContactsDataSource.SimSubscriptionInfo>?,
): List<com.vayunmathur.contacts.domain.SimProfile> {
    val loadedProfiles =
        simInfos?.map { it.toSimProfile() } ?: contactSourceLoader.load(
            sourceName = "sim-subscriptions",
            timeoutMillis = contactSourceTimeoutMillis,
        ) { SimPhonebookStore.querySimProfiles(getApplication()) }
    if (loadedProfiles == null) return syncCoordinator.simProfilesState.value
    syncCoordinator.simProfilesState.value = loadedProfiles
    updateSimLabelsFromProfiles(loadedProfiles)
    return loadedProfiles
}

internal suspend fun ContactViewModel.refreshNewContactRestriction() {
    val lastType = lastSelectedAccountState.value?.type.orEmpty()
    if (lastType.isNotEmpty() && lastType != SIM_ACCOUNT_TYPE && lastType != LOCAL_ACCOUNT_TYPE) {
        syncCoordinator.refreshProviderSimAccountsIfEmpty()
    }
    if (defaultAccountSource is com.vayunmathur.contacts.data.SystemDefaultAccountSource &&
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.BAKLAVA
    ) {
        newContactRestrictionState.value = null
        return
    }
    newContactRestrictionState.value =
        withContext(Dispatchers.IO) {
            NewContactAccountPolicy.resolve(defaultAccountSource)
        }
}

internal suspend fun ContactViewModel.cloudDefaultRejectionMessage(): String {
    refreshNewContactRestriction()
    val app = getApplication<Application>()
    val cloud = newContactRestrictionState.value?.cloudAccount?.name
    return if (cloud.isNullOrBlank()) {
        app.getString(R.string.cloud_default_rejected_generic)
    } else {
        app.getString(R.string.cloud_default_rejected, cloud)
    }
}

internal fun ContactViewModel.newContactDefaultAccount(): ContactAccount {
    val restriction = newContactRestrictionState.value
    val nonWritableSimNames =
        syncCoordinator.simProfilesState.value
            .filterNot { it.supportsWritablePhonebook }
            .mapTo(mutableSetOf()) { it.accountName }
    val availableSimAccountNames =
        buildSet {
            syncCoordinator.simProfilesState.value
                .filter { it.supportsWritablePhonebook }
                .forEach { add(it.accountName) }
            accountsState.value
                .filter { it.type == SIM_ACCOUNT_TYPE && it.name !in nonWritableSimNames }
                .forEach { add(it.name) }
        }
    val resolved =
        AccountPolicy.defaultNewContactAccount(
            lastSelected = lastSelectedAccountState.value?.let { it.name to it.type },
            isMessengerType = ::isMessengerAccountType,
            isRestricted = { n, t -> restriction?.blocks(n, t) == true },
            cloudFallback = restriction?.cloudAccount?.let { it.name to it.type },
            isAvailable = { name, type ->
                type != SIM_ACCOUNT_TYPE ||
                    name in availableSimAccountNames
            },
            isSimAccount = { name, type ->
                isSimAccountType(type) || syncCoordinator.isProviderSimAccount(name, type)
            },
        )
    return ContactAccount(resolved.first, resolved.second)
}

fun ContactViewModel.loadLastSelectedAccount() {
    val name = dataStore.getString("last_account_name")
    val type = dataStore.getString("last_account_type")
    lastSelectedAccountState.value = ContactAccount(name.orEmpty(), type.orEmpty())
}

fun ContactViewModel.setLastSelectedAccount(
    name: String,
    type: String,
) {
    // Never remember a SIM/eSIM account as the sticky default for future new contacts:
    // SIM EF_ADN storage has ~100-250 slots and drops most contact fields.
    if (isSimAccountType(type) || syncCoordinator.isProviderSimAccount(name, type)) return
    viewModelScope.launch {
        dataStore.setString("last_account_name", name)
        dataStore.setString("last_account_type", type)
        lastSelectedAccountState.value = ContactAccount(name, type)
    }
}

fun ContactViewModel.setAccountVisibility(
    account: ContactAccount,
    visible: Boolean,
) {
    val key = encodeHiddenAccountKey(account.type, account.name)
    val legacyRawKey = "${account.type}|${account.name}"
    if (visible) {
        dataStore.removeStringFromSet("hidden_accounts", key)
        if (legacyRawKey != key) dataStore.removeStringFromSet("hidden_accounts", legacyRawKey)
        dataStore.removeStringFromSet("hidden_accounts", account.name)
    } else {
        dataStore.addStringToSet("hidden_accounts", key)
        if (legacyRawKey != key) dataStore.removeStringFromSet("hidden_accounts", legacyRawKey)
    }
}

fun ContactViewModel.setAccountVisibility(
    accountName: String,
    visible: Boolean,
) {
    val matched = accountsState.value.firstOrNull { it.name == accountName }
    if (matched != null) {
        setAccountVisibility(matched, visible)
    } else if (visible) {
        dataStore.removeStringFromSet("hidden_accounts", accountName)
    } else {
        dataStore.addStringToSet("hidden_accounts", accountName)
    }
}

fun ContactViewModel.createAccount(
    name: String,
    type: String = LOCAL_ACCOUNT_TYPE,
    onComplete: (() -> Unit)? = null,
) {
    viewModelScope.launch {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@launch
        val collides =
            accountsState.value.any {
                it.type == type && it.name.equals(trimmed, ignoreCase = true)
            }
        if (!collides &&
            dataStore.addStringToSetIfAbsent("extra_accounts_set", encodeExtraAccountEntry(trimmed, type))
        ) {
            loadAccounts()
        }
        withContext(Dispatchers.Main) { onComplete?.invoke() }
    }
}

fun ContactViewModel.renameLocalAccount(
    account: ContactAccount,
    newName: String,
    onResult: ((Boolean, String?) -> Unit)? = null,
) {
    viewModelScope.launch {
        val trimmed = newName.trim()
        val guard =
            AccountPolicy.validateLocalRename(
                LocalRenameRequest(
                    accountName = account.name,
                    accountType = account.type,
                    trimmedNewName = trimmed,
                    isLocalType = isLocalAccountType(account.type),
                    isDefaultLocal = isDefaultLocalAccount(account.name, account.type),
                    existingAccounts = accountsState.value.map { it.name to it.type },
                ),
            )
        when (guard) {
            AccountRenameGuard.NOT_LOCAL -> {
                withContext(Dispatchers.Main) { onResult?.invoke(false, "not_local") }
                return@launch
            }
            AccountRenameGuard.BLANK -> {
                withContext(Dispatchers.Main) { onResult?.invoke(false, "blank") }
                return@launch
            }
            AccountRenameGuard.COLLISION -> {
                withContext(Dispatchers.Main) { onResult?.invoke(false, "collision") }
                return@launch
            }
            AccountRenameGuard.UNCHANGED -> {
                withContext(Dispatchers.Main) { onResult?.invoke(true, null) }
                return@launch
            }
            AccountRenameGuard.ALLOW -> Unit
        }
        val ok = withContext(Dispatchers.IO) { renameLocalAccountInProvider(account, trimmed) }
        if (ok) {
            loadAccounts()
            loadContacts()
        }
        withContext(Dispatchers.Main) { onResult?.invoke(ok, if (ok) null else "error") }
    }
}

@Suppress("TooGenericExceptionCaught")
private suspend fun ContactViewModel.renameLocalAccountInProvider(
    account: ContactAccount,
    trimmed: String,
): Boolean {
    val providerOk =
        try {
            val (sel, args) = accountSelection(account.type, account.name)
            val ops =
                arrayListOf(
                    ContentProviderOperation
                        .newUpdate(ContactsContract.RawContacts.CONTENT_URI)
                        .withSelection(sel, args)
                        .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, trimmed)
                        .build(),
                )
            getApplication<Application>().contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error("ContactViewModel", "Error renaming local account", e)
            false
        }
    if (!providerOk) return false
    dataStore.removeStringFromSetAwait("extra_accounts_set", encodeExtraAccountEntry(account.name, account.type))
    dataStore.removeStringFromSetAwait("extra_accounts_set", "${account.name}|${account.type}")
    dataStore.addStringToSetIfAbsent("extra_accounts_set", encodeExtraAccountEntry(trimmed, account.type))
    val hidden = dataStore.getStringSetAwait("hidden_accounts")
    val oldHidden = encodeHiddenAccountKey(account.type, account.name)
    val legacyRaw = "${account.type}|${account.name}"
    if (oldHidden in hidden || legacyRaw in hidden) {
        dataStore.removeStringFromSetAwait("hidden_accounts", oldHidden)
        if (legacyRaw != oldHidden) dataStore.removeStringFromSetAwait("hidden_accounts", legacyRaw)
        dataStore.addStringToSetIfAbsent("hidden_accounts", encodeHiddenAccountKey(account.type, trimmed))
    }
    if (dataStore.getString("last_account_type") == account.type &&
        dataStore.getString("last_account_name") == account.name
    ) {
        dataStore.setString("last_account_name", trimmed)
        lastSelectedAccountState.value = ContactAccount(trimmed, account.type)
    }
    return true
}

fun ContactViewModel.deleteLocalAccount(
    account: ContactAccount,
    onResult: ((Boolean, String?) -> Unit)? = null,
) {
    viewModelScope.launch {
        if (!isLocalAccountType(account.type) || isDefaultLocalAccount(account.name, account.type)) {
            withContext(Dispatchers.Main) { onResult?.invoke(false, "not_local") }
            return@launch
        }
        val ok = withContext(Dispatchers.IO) { deleteLocalAccountInProvider(account) }
        if (ok) {
            loadAccounts()
            loadContacts()
        }
        withContext(Dispatchers.Main) { onResult?.invoke(ok, if (ok) null else "error") }
    }
}

@Suppress("TooGenericExceptionCaught")
private suspend fun ContactViewModel.deleteLocalAccountInProvider(account: ContactAccount): Boolean {
    val deleted =
        try {
            val uri =
                ContactsContract.RawContacts.CONTENT_URI
                    .buildUpon()
                    .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true")
                    .build()
            val (sel, args) = accountSelection(account.type, account.name)
            getApplication<Application>().contentResolver.delete(uri, sel, args)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error("ContactViewModel", "Error deleting local account", e)
            false
        }
    if (!deleted) return false
    dataStore.removeStringFromSetAwait("extra_accounts_set", encodeExtraAccountEntry(account.name, account.type))
    dataStore.removeStringFromSetAwait("extra_accounts_set", "${account.name}|${account.type}")
    dataStore.removeStringFromSetAwait("hidden_accounts", encodeHiddenAccountKey(account.type, account.name))
    dataStore.removeStringFromSetAwait("hidden_accounts", "${account.type}|${account.name}")
    dataStore.removeStringFromSetAwait("hidden_accounts", account.name)
    if (dataStore.getString("last_account_type") == account.type &&
        dataStore.getString("last_account_name") == account.name
    ) {
        dataStore.setString("last_account_name", "")
        dataStore.setString("last_account_type", "")
        lastSelectedAccountState.value = ContactAccount("", "")
    }
    return true
}

// ---- One-time DataStore & Provider Migrations ----

internal suspend fun ContactViewModel.migrateLegacyAccounts() {
    val legacyAccounts = dataStore.getString("extra_accounts").orEmpty()
    if (legacyAccounts.isBlank()) return
    legacyAccounts.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach { entry ->
        val encoded =
            when {
                decodeExtraAccountEntryClean(entry) != null -> entry
                !entry.contains("|") -> encodeExtraAccountEntry(entry, LOCAL_ACCOUNT_TYPE)
                else -> {
                    val n = entry.substringBeforeLast("|")
                    val t = entry.substringAfterLast("|")
                    if (n.isNotEmpty()) encodeExtraAccountEntry(n, t) else null
                }
            }
        if (encoded != null) dataStore.addStringToSetIfAbsent("extra_accounts_set", encoded)
    }
    dataStore.setString("extra_accounts", "")
}

internal suspend fun ContactViewModel.loadSavedAccounts(): List<ContactAccount> {
    val savedSet = dataStore.stringSetFlow("extra_accounts_set").first()
    val savedAccounts = mutableListOf<ContactAccount>()
    for (entry in savedSet) {
        val clean = decodeExtraAccountEntryClean(entry)
        val account = clean ?: decodeLegacySavedEntry(entry) ?: continue
        savedAccounts += account
        if (clean == null) {
            dataStore.removeStringFromSet("extra_accounts_set", entry)
            dataStore.addStringToSetIfAbsent(
                "extra_accounts_set",
                encodeExtraAccountEntry(account.name, account.type),
            )
        }
    }
    return savedAccounts
}

private fun decodeLegacySavedEntry(entry: String): ContactAccount? {
    if (entry.isEmpty()) return null
    if (entry.contains("|")) {
        val nameOld = entry.substringBeforeLast("|")
        val typeOld = entry.substringAfterLast("|")
        return if (nameOld.isEmpty()) null else ContactAccount(nameOld, typeOld)
    }
    val decoded = decodeAccountComponent(entry).ifEmpty { entry }
    return ContactAccount(decoded, LOCAL_ACCOUNT_TYPE).takeIf { it.name.isNotEmpty() }
}

@Suppress("TooGenericExceptionCaught")
internal suspend fun ContactViewModel.migrateHiddenAccountKeys() {
    try {
        for (hiddenEntry in dataStore.getStringSetAwait("hidden_accounts")) {
            migrateSingleHiddenKey(hiddenEntry)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.status("ContactViewModel", "Error migrating hidden accounts", e)
    }
}

private suspend fun ContactViewModel.migrateSingleHiddenKey(hiddenEntry: String) {
    if (!hiddenEntry.contains("|") || decodeHiddenKeyClean(hiddenEntry) != null) return
    val typeOld = hiddenEntry.substringBefore("|")
    val nameOld = hiddenEntry.substringAfter("|")
    if (typeOld.isEmpty() && nameOld.isEmpty()) return
    dataStore.removeStringFromSet("hidden_accounts", hiddenEntry)
    dataStore.addStringToSet("hidden_accounts", encodeHiddenAccountKey(typeOld, nameOld))
}

@Suppress("TooGenericExceptionCaught")
internal suspend fun ContactViewModel.migrateNoYearEventDates() {
    try {
        if (dataStore.getBoolean("no_year_event_dates_migrated", false)) return
        val app = getApplication<Application>()
        val ops = ArrayList<ContentProviderOperation>()
        app.contentResolver
            .query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID, ContactsContract.Data.DATA1),
                "${ContactsContract.Data.MIMETYPE} = ? AND ${ContactsContract.Data.DATA1} LIKE ?",
                arrayOf(ContactsContract.CommonDataKinds.Event.CONTENT_ITEM_TYPE, "1604-%"),
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(ContactsContract.Data._ID)
                val dateIdx = cursor.getColumnIndexOrThrow(ContactsContract.Data.DATA1)
                while (cursor.moveToNext()) {
                    val rewritten = rewriteNoYearSentinel(cursor.getString(dateIdx) ?: "") ?: continue
                    ops +=
                        ContentProviderOperation
                            .newUpdate(ContactsContract.Data.CONTENT_URI)
                            .withSelection(
                                "${ContactsContract.Data._ID} = ?",
                                arrayOf(cursor.getLong(idIdx).toString()),
                            ).withValue(ContactsContract.Data.DATA1, rewritten)
                            .build()
                }
            }
        if (ops.isNotEmpty()) app.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        dataStore.setBoolean("no_year_event_dates_migrated", true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.status("ContactViewModel", "Error migrating no-year event dates", e)
    }
}

@Suppress("TooGenericExceptionCaught")
internal suspend fun ContactViewModel.migrateBirthdayCalendarToUtc() {
    try {
        if (dataStore.getBoolean("birthday_calendar_utc_migrated", false)) return
        if (!dataStore.getBoolean("calendar_sync_enabled", false)) return
        CalendarSyncHelper.syncAll(getApplication())
        dataStore.setBoolean("birthday_calendar_utc_migrated", true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.status("ContactViewModel", "Error migrating birthday calendar", e)
    }
}
