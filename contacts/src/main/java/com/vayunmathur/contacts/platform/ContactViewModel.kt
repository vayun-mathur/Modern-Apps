@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class, kotlinx.coroutines.FlowPreview::class)

package com.vayunmathur.contacts.platform

import android.app.Application
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.ContactsContract
import androidx.collection.LruCache
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.contacts.R
import com.vayunmathur.contacts.data.Address
import com.vayunmathur.contacts.data.CONTACT_SOURCE_TIMEOUT_MILLIS
import com.vayunmathur.contacts.data.CommPref
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactGroup
import com.vayunmathur.contacts.data.ContactSourceLoader
import com.vayunmathur.contacts.data.ContactSyncCoordinator
import com.vayunmathur.contacts.data.ContactsRepository
import com.vayunmathur.contacts.data.DefaultAccountSource
import com.vayunmathur.contacts.data.Email
import com.vayunmathur.contacts.data.Event
import com.vayunmathur.contacts.data.GroupMembership
import com.vayunmathur.contacts.data.NewContactRestriction
import com.vayunmathur.contacts.data.PhoneNumber
import com.vayunmathur.contacts.data.Photo
import com.vayunmathur.contacts.data.SIM_ACCOUNT_TYPE
import com.vayunmathur.contacts.data.SaveOutcome
import com.vayunmathur.contacts.data.SimContactsDataSource
import com.vayunmathur.contacts.data.SystemDefaultAccountSource
import com.vayunmathur.contacts.data.isMessengerAccountType
import com.vayunmathur.contacts.data.toSubscriptionInfo
import com.vayunmathur.contacts.domain.AccountPolicy
import com.vayunmathur.contacts.domain.ContactSorting
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimProfile
import com.vayunmathur.contacts.sync.CalendarSyncHelper
import com.vayunmathur.contacts.sync.CalendarWorker
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.io.encoding.Base64

/** A contacts account identified by its provider [name] and [type]. */
data class ContactAccount(
    val name: String,
    val type: String,
)

/** Links the contact with [contactId] to the group with [groupId] for UI state. */
data class ContactGroupMembership(
    val contactId: Long,
    val groupId: Long,
)

private val WHITESPACE = Regex("\\s+")
private const val SUBSCRIBE_TIMEOUT = 5_000L
private const val SYNC_DEBOUNCE_MILLIS = 300L
private const val CONTENT_URI_PREFIX = "content://"
private const val PHOTO_CACHE_SIZE = 32
private const val PHOTO_URI_CACHE_SIZE = 64

/**
 * Thin presentation ViewModel over [ContactSyncCoordinator] and [ContactsRepository].
 *
 * Exposes reactive contact list, search, SIM/eSIM profiles, accounts, groups, photo LRU
 * caches, and edit-draft state to the Compose screens.
 */
class ContactViewModel internal constructor(
    application: Application,
    internal val defaultAccountSource: DefaultAccountSource,
    internal val contactSourceTimeoutMillis: Long = CONTACT_SOURCE_TIMEOUT_MILLIS,
) : AndroidViewModel(application),
    ContactsActions {
    constructor(application: Application) : this(
        application,
        SystemDefaultAccountSource(application),
    )

    internal val syncCoordinator =
        ContactSyncCoordinator(
            app = application,
            defaultAccountSource = defaultAccountSource,
            sourceTimeoutMillis = contactSourceTimeoutMillis,
        )
    internal val repository = ContactsRepository(application, syncCoordinator)
    internal val contactSourceLoader: ContactSourceLoader get() = syncCoordinator.sourceLoader
    internal val dataStore = DataStoreUtils.getInstance(application)

    internal val allContactsState: MutableStateFlow<List<Contact>>
        get() = syncCoordinator.allContactsState

    /** Active physical SIM and eSIM profiles (including own phone numbers and ADN capabilities). */
    val simProfiles: StateFlow<List<SimProfile>> = syncCoordinator.simProfilesState.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val hasLoadedContacts: StateFlow<Boolean> = syncCoordinator.hasLoadedContacts.asStateFlow()
    val hasHydratedContacts: StateFlow<Boolean> = syncCoordinator.hasHydratedContacts.asStateFlow()

    val hiddenAccounts: StateFlow<Set<String>> =
        dataStore
            .stringSetFlow("hidden_accounts")
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT), emptySet())

    /** Unfiltered address book for export and Wear sync (ignores search query and hidden accounts). */
    val allContactsForExport: StateFlow<List<Contact>> = allContactsState.asStateFlow()

    private val searchIndex: StateFlow<List<Pair<Contact, String>>> =
        allContactsState
            .map { all -> all.map { it to searchHaystack(it) } }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT), emptyList())

    val contacts: StateFlow<List<Contact>> =
        combine(
            searchIndex,
            _searchQuery,
            hiddenAccounts,
        ) { indexed, query, hidden ->
            val visible =
                indexed.filter { (contact, _) ->
                    !isMessengerAccountType(contact.accountType) &&
                        !AccountPolicy.isAccountHidden(contact.accountType, contact.accountName, hidden)
                }
            val tokens =
                query
                    .trim()
                    .lowercase()
                    .split(WHITESPACE)
                    .filter { it.isNotBlank() }
            if (tokens.isEmpty()) {
                visible.map { it.first }
            } else {
                visible
                    .filter { (_, haystack) ->
                        tokens.all { token -> haystackMatchesToken(haystack, token) }
                    }.map { it.first }
            }
        }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT), emptyList())

    internal val simAccountLabelsState = MutableStateFlow<Map<String, String>>(emptyMap())
    val simAccountLabels: StateFlow<Map<String, String>> = simAccountLabelsState.asStateFlow()

    internal val simSlotLabelsState = MutableStateFlow<Map<String, String>>(emptyMap())
    val simSlotLabels: StateFlow<Map<String, String>> = simSlotLabelsState.asStateFlow()

    val groups: StateFlow<List<ContactGroup>> =
        callbackFlow {
            val resolver = getApplication<Application>().contentResolver
            val observer =
                object : ContentObserver(null) {
                    override fun onChange(selfChange: Boolean) {
                        launch { send(repository.fetchGroups()) }
                    }
                }
            resolver.registerContentObserver(ContactsContract.Groups.CONTENT_URI, true, observer)
            send(repository.fetchGroups())
            awaitClose { resolver.unregisterContentObserver(observer) }
        }.flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT), emptyList())

    val contactGroupMemberships: StateFlow<List<ContactGroupMembership>> =
        contacts
            .map { list ->
                list.flatMap { contact ->
                    contact.details.groups.map { ContactGroupMembership(contact.id, it.groupId) }
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT), emptyList())

    internal val accountsState = MutableStateFlow<List<ContactAccount>>(emptyList())
    val accounts: StateFlow<List<ContactAccount>> = accountsState.asStateFlow()

    internal val lastSelectedAccountState = MutableStateFlow<ContactAccount?>(null)

    internal val newContactRestrictionState = MutableStateFlow<NewContactRestriction?>(null)
    val newContactRestriction: StateFlow<NewContactRestriction?> =
        newContactRestrictionState.asStateFlow()

    internal val parsedVcfContactsState = MutableStateFlow<List<Contact>?>(null)
    val parsedVcfContacts: StateFlow<List<Contact>?> = parsedVcfContactsState.asStateFlow()

    val isCalendarSyncEnabled: StateFlow<Boolean> =
        dataStore
            .booleanFlow("calendar_sync_enabled")
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT), false)

    val showAccountLabels: StateFlow<Boolean> =
        dataStore
            .booleanFlow("show_account_labels")
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT), true)

    val sortMode: StateFlow<ContactSorting.ContactSortMode> =
        dataStore
            .stringFlow("sort_mode")
            .map { stored ->
                runCatching { ContactSorting.ContactSortMode.valueOf(stored) }
                    .getOrDefault(ContactSorting.ContactSortMode.FirstName)
            }.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(SUBSCRIBE_TIMEOUT),
                ContactSorting.ContactSortMode.FirstName,
            )

    private val syncTrigger =
        MutableSharedFlow<Unit>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    private val photoCache = LruCache<String, Bitmap>(PHOTO_CACHE_SIZE)
    private val photoUriCache = LruCache<String, Bitmap>(PHOTO_URI_CACHE_SIZE)

    /** Editable form state for one contact, mirroring the detail rows the editor can change. */
    data class ContactDraft(
        val namePrefix: String = "",
        val firstName: String = "",
        val middleName: String = "",
        val lastName: String = "",
        val nameSuffix: String = "",
        val company: String = "",
        val noteContent: String = "",
        val nickname: String = "",
        val genderCode: String = "",
        val genderText: String = "",
        val photo: Photo? = null,
        val birthday: LocalDate? = null,
        val accountName: String = "",
        val accountType: String = "",
        val phoneNumbers: List<PhoneNumber> = emptyList(),
        val emails: List<Email> = emptyList(),
        val dates: List<Event> = emptyList(),
        val addresses: List<Address> = emptyList(),
        val groupMemberships: List<GroupMembership> = emptyList(),
        val commPref: CommPref? = null,
    )

    internal val editDraftState = MutableStateFlow<ContactDraft?>(null)
    val editDraft: StateFlow<ContactDraft?> = editDraftState.asStateFlow()
    internal var editingOriginal: Contact? = null
    internal var editingContactId: Long? = null
    internal var editingInitialized: Boolean = false

    init {
        syncCoordinator.startObservers { syncTrigger.tryEmit(Unit) }
        viewModelScope.launch {
            syncFromSystem()
            syncTrigger.debounce(SYNC_DEBOUNCE_MILLIS).collectLatest { syncFromSystem() }
        }
        loadLastSelectedAccount()
    }

    override fun onCleared() {
        syncCoordinator.close()
    }

    fun setSortMode(mode: ContactSorting.ContactSortMode) {
        viewModelScope.launch { dataStore.setString("sort_mode", mode.name) }
    }

    override fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setCalendarSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            dataStore.setBoolean("calendar_sync_enabled", enabled)
            if (enabled) {
                withContext(Dispatchers.IO) { CalendarSyncHelper.syncAll(getApplication()) }
                CalendarWorker.schedule(getApplication())
            } else {
                withContext(Dispatchers.IO) { CalendarSyncHelper.removeCalendar(getApplication()) }
                CalendarWorker.cancel(getApplication())
            }
        }
    }

    fun setShowAccountLabels(enabled: Boolean) {
        viewModelScope.launch { dataStore.setBoolean("show_account_labels", enabled) }
    }

    /** Requests a debounced re-sync from ContactsProvider and SIM/eSIM stores. */
    fun loadContacts() {
        syncTrigger.tryEmit(Unit)
    }

    @Suppress("TooGenericExceptionCaught")
    internal suspend fun syncFromSystem() =
        withContext(Dispatchers.IO) {
            try {
                val profiles =
                    syncCoordinator.syncContacts(
                        onBeforeFullRefresh = { photoUriCache.evictAll() },
                    )
                contactSourceLoader.load(
                    sourceName = "contact-migrations",
                    timeoutMillis = contactSourceTimeoutMillis,
                ) {
                    migrateNoYearEventDates()
                    migrateBirthdayCalendarToUtc()
                }
                val infos = profiles.map { it.toSubscriptionInfo() }
                updateSimLabelsFromProfiles(profiles)
                loadAccountsInternal(simInfos = infos)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error("ContactViewModel", "Error loading contacts", e)
                syncCoordinator.hasLoadedContacts.value = true
            }
        }

    internal fun updateSimLabelsFromProfiles(profiles: List<SimProfile>) {
        val app = getApplication<Application>()
        simAccountLabelsState.value =
            profiles.associate { profile ->
                "$SIM_ACCOUNT_TYPE|${profile.accountName}" to
                    SimContactsDataSource.formatProfileDisplayLabel(app, profile)
            }
        simSlotLabelsState.value =
            profiles.associate { profile ->
                "$SIM_ACCOUNT_TYPE|${profile.accountName}" to
                    SimContactsDataSource.formatProfileShortLabel(app, profile)
            }
    }

    fun getContact(contactId: Long): Contact? = findContact(contactId)

    override fun deleteContact(contact: Contact) {
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = repository.deleteContact(viewModelScope, contact, isCalendarSyncEnabled.value)
            if (deleted &&
                com.vayunmathur.contacts.data
                    .isSimAccountType(contact.accountType)
            ) {
                syncFromSystem()
            } else if (!deleted) {
                AppMessages.show(getApplication<Application>().getString(R.string.delete_failed))
            }
        }
    }

    /** Deletes [contactIds] sequentially so multi-select SIM deletes never race the ICC provider. */
    fun deleteContacts(contactIds: List<Long>) {
        if (contactIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var anySimDeleted = false
            var anyFailed = false
            val calendarEnabled = isCalendarSyncEnabled.value
            for (id in contactIds.distinct()) {
                val target = getContact(id) ?: continue
                val deleted = repository.deleteContact(viewModelScope, target, calendarEnabled)
                if (deleted) {
                    if (com.vayunmathur.contacts.data.isSimAccountType(target.accountType)) {
                        anySimDeleted = true
                    }
                } else {
                    anyFailed = true
                }
            }
            if (anySimDeleted) syncFromSystem()
            if (anyFailed) {
                AppMessages.show(getApplication<Application>().getString(R.string.delete_failed))
            }
        }
    }

    override fun toggleFavorite(contact: Contact) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = repository.toggleFavorite(contact)
            if (ok &&
                !com.vayunmathur.contacts.data
                    .isSimAccountType(contact.accountType)
            ) {
                syncFromSystem()
            }
        }
    }

    override fun addGroup(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { repository.addGroup(trimmed) }
    }

    override fun deleteGroup(groupId: Long) {
        viewModelScope.launch(Dispatchers.IO) { repository.deleteGroup(groupId) }
    }

    override fun saveContact(contact: Contact) {
        viewModelScope.launch(Dispatchers.IO) { persistContact(contact) }
    }

    internal suspend fun persistContact(contact: Contact): Boolean =
        persistContactWithOutcome(contact) == SaveOutcome.SAVED

    override fun decodePhoto(base64: String): Bitmap? {
        if (base64.startsWith(CONTENT_URI_PREFIX)) return decodePhotoUri(base64)
        photoCache.get(base64)?.let { return it }
        return try {
            val bytes = Base64.decode(base64)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { photoCache.put(base64, it) }
        } catch (e: IllegalArgumentException) {
            Log.error("ContactViewModel", "Error decoding contact photo", e)
            null
        }
    }

    internal fun normalizePhoneForCompare(raw: String): String = SimIdentity.normalizePhoneDigits(raw)

    private fun decodePhotoUri(uriString: String): Bitmap? {
        photoUriCache.get(uriString)?.let { return it }
        return try {
            getApplication<Application>()
                .contentResolver
                .openInputStream(uriString.toUri())
                ?.use { BitmapFactory.decodeStream(it) }
                ?.also { photoUriCache.put(uriString, it) }
        } catch (e: java.io.IOException) {
            Log.status("ContactViewModel", "Error reading contact thumbnail URI", e)
            null
        } catch (e: SecurityException) {
            Log.status("ContactViewModel", "Error reading contact thumbnail URI", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.status("ContactViewModel", "Error reading contact thumbnail URI", e)
            null
        }
    }

    internal fun haystackMatchesToken(
        haystack: String,
        token: String,
    ): Boolean {
        if (haystack.contains(token)) return true
        // Only apply phone-digit normalization to phone-shaped tokens (no letters);
        // otherwise an alphanumeric query like "E2ESearchAlpha" or "3M" would strip
        // all letters down to "2" / "3" and falsely match unrelated contacts.
        if (token.any { it.isLetter() }) return false
        val normalizedToken = normalizePhoneForCompare(token)
        return normalizedToken.isNotEmpty() &&
            normalizedToken != token &&
            haystack.contains(normalizedToken)
    }

    private fun searchHaystack(contact: Contact): String =
        buildString {
            append(contact.details.names.joinToString(" ") { it.value })
            append(' ')
            append(contact.details.nicknames.joinToString(" ") { it.nickname })
            append(' ')
            append(contact.details.phoneNumbers.joinToString(" ") { it.number })
            append(' ')
            append(contact.details.phoneNumbers.joinToString(" ") { normalizePhoneForCompare(it.number) })
            append(' ')
            append(contact.details.emails.joinToString(" ") { it.address })
            append(' ')
            append(contact.details.notes.joinToString(" ") { it.content })
            append(' ')
            append(contact.details.orgs.joinToString(" ") { it.company })
            append(' ')
            append(contact.details.addresses.joinToString(" ") { it.formattedAddress })
        }.lowercase()
}
