package com.vayunmathur.contacts.data

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.vayunmathur.contacts.domain.AccountPolicy
import com.vayunmathur.contacts.domain.ProviderContactSummary
import com.vayunmathur.contacts.domain.ProviderSimAccount
import com.vayunmathur.contacts.domain.SimConvergencePolicy
import com.vayunmathur.contacts.domain.SimIdentity
import com.vayunmathur.contacts.domain.SimProfile
import com.vayunmathur.contacts.domain.SimRecord
import com.vayunmathur.contacts.domain.SimWriteOverlay
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Coordinates provider + SIM/eSIM contact loading, change observation, optimistic SIM write
 * overlays, bounded post-write convergence, and ContactsProvider SIM-mirror deduplication.
 *
 * Isolates every external Binder source through [ContactSourceLoader] so a throwing or
 * wedged SIM or contacts provider cannot blank other sources or wedge startup loading.
 */
internal class ContactSyncCoordinator(
    private val app: Application,
    private val defaultAccountSource: DefaultAccountSource,
    private val sourceTimeoutMillis: Long = CONTACT_SOURCE_TIMEOUT_MILLIS,
    private val convergenceDelaysMs: List<Long> = SimConvergencePolicy.DELAYS_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    internal val sourceLoader = ContactSourceLoader()
    internal val simWriteOverlay = SimWriteOverlay()

    internal val allContactsState = MutableStateFlow<List<Contact>>(emptyList())
    internal val simProfilesState = MutableStateFlow<List<SimProfile>>(emptyList())
    internal val hasLoadedContacts = MutableStateFlow(false)
    internal val hasHydratedContacts = MutableStateFlow(false)

    private val snapshotLock = Any()
    private var latestDeviceContacts: List<Contact> = emptyList()
    private var latestSimRecords: List<SimRecord> = emptyList()
    private var latestProviderSimAccounts: List<ProviderSimAccount> = emptyList()

    private val observerLock = Any()
    private var onTriggerCallback: (() -> Unit)? = null
    private var observersStarted = false
    private val observedSimSubIds = mutableSetOf<Int>()
    private val simPhonebookObservers = mutableMapOf<Int, ContentObserver>()

    private var convergenceJob: Job? = null

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val contactsObserver by lazy {
        object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                onTriggerCallback?.invoke()
            }
        }
    }

    private val legacySimObserver by lazy {
        object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                onTriggerCallback?.invoke()
            }
        }
    }

    private val subscriptionListener by lazy {
        object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() {
                onTriggerCallback?.invoke()
            }
        }
    }

    private val simStateReceiver by lazy {
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context?,
                intent: Intent?,
            ) {
                onTriggerCallback?.invoke()
            }
        }
    }

    private var simStateReceiverRegistered = false

    /** Registers ContactsContract, legacy ADN, SIM/airplane state, and SubscriptionManager observers. */
    @Suppress("TooGenericExceptionCaught")
    fun startObservers(onTrigger: () -> Unit) {
        synchronized(observerLock) {
            if (observersStarted) return
            observersStarted = true
            onTriggerCallback = onTrigger
        }
        val resolver = app.contentResolver
        resolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, contactsObserver)
        resolver.registerContentObserver(
            SimPhonebookStore.LEGACY_ADN_BASE_URI.toUri(),
            true,
            legacySimObserver,
        )
        try {
            app
                .getSystemService(SubscriptionManager::class.java)
                ?.addOnSubscriptionsChangedListener(app.mainExecutor, subscriptionListener)
        } catch (e: Exception) {
            Log.error(TAG, "Failed to register subscription listener", e)
        }
        try {
            val filter =
                IntentFilter().apply {
                    addAction(ACTION_SIM_STATE_CHANGED)
                    addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
                }
            ContextCompat.registerReceiver(app, simStateReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            synchronized(observerLock) { simStateReceiverRegistered = true }
        } catch (e: Exception) {
            Log.debug(TAG, "Failed to register SIM state receiver", e)
        }
    }

    /** Unregisters all observers and cancels detached source-loader work. */
    @Suppress("TooGenericExceptionCaught")
    fun close() {
        convergenceJob?.cancel()
        sourceLoader.close()
        val (shouldUnregister, unregisterReceiver) =
            synchronized(observerLock) {
                val wasStarted = observersStarted
                val hadReceiver = simStateReceiverRegistered
                observersStarted = false
                simStateReceiverRegistered = false
                onTriggerCallback = null
                wasStarted to hadReceiver
            }
        if (!shouldUnregister) return
        val resolver = app.contentResolver
        resolver.unregisterContentObserver(contactsObserver)
        resolver.unregisterContentObserver(legacySimObserver)
        synchronized(observerLock) {
            simPhonebookObservers.values.forEach { resolver.unregisterContentObserver(it) }
            simPhonebookObservers.clear()
            observedSimSubIds.clear()
        }
        try {
            app
                .getSystemService(SubscriptionManager::class.java)
                ?.removeOnSubscriptionsChangedListener(subscriptionListener)
        } catch (e: Exception) {
            Log.error(TAG, "Failed to unregister subscription listener", e)
        }
        if (unregisterReceiver) {
            try {
                app.unregisterReceiver(simStateReceiver)
            } catch (e: Exception) {
                Log.debug(TAG, "Failed to unregister SIM state receiver", e)
            }
        }
    }

    /**
     * Runs a cold two-phase load (fast list pass + SIM, then full detail hydration) on the
     * first call and a single-phase full load on every subsequent refresh.
     */
    suspend fun syncContacts(onBeforeFullRefresh: () -> Unit = {}): List<SimProfile> {
        val profiles = refreshProviderAndSimMetadata()
        if (!hasLoadedContacts.value) {
            sourceLoader.loadContactsTwoPhase(
                sources =
                    ContactLoadSources(
                        fastDevice = { Contact.getAllContactsFast(app) },
                        fullDevice = { Contact.getAllContacts(app) },
                        sim = { loadReconciledSimContacts() },
                    ),
                timeoutMillis = sourceTimeoutMillis,
                callbacks =
                    ContactLoadCallbacks(
                        publish = { publishMerged(it) },
                        onFastReady = { hasLoadedContacts.value = true },
                        onHydrated = { hasHydratedContacts.value = true },
                    ),
            )
        } else {
            onBeforeFullRefresh()
            val (previousDevice, previousSimRecords) =
                synchronized(snapshotLock) { latestDeviceContacts to latestSimRecords }
            val previousSim =
                SimContactsDataSource.projectRecordsAsContacts(
                    previousSimRecords,
                    ContactsPrefs(app).favoriteSimKeys(),
                )
            sourceLoader.loadContacts(
                deviceLoader = { Contact.getAllContacts(app) },
                simLoader = { loadReconciledSimContacts() },
                timeoutMillis = sourceTimeoutMillis,
                publish = { publishMerged(it) },
                previousDevice = previousDevice,
                previousSim = previousSim,
            )
            hasHydratedContacts.value = true
        }
        hasLoadedContacts.value = true
        return profiles
    }

    private suspend fun refreshProviderAndSimMetadata(): List<SimProfile> {
        val loadedProviderSims =
            sourceLoader.load(
                sourceName = "provider-sim-accounts",
                timeoutMillis = sourceTimeoutMillis,
            ) { defaultAccountSource.providerSimAccountDetails() }
        if (loadedProviderSims != null) {
            synchronized(snapshotLock) { latestProviderSimAccounts = loadedProviderSims }
        }
        val loadedProfiles =
            sourceLoader.load(
                sourceName = "sim-subscriptions",
                timeoutMillis = sourceTimeoutMillis,
            ) { SimPhonebookStore.querySimProfiles(app) }
        if (loadedProfiles == null) return simProfilesState.value
        simProfilesState.value = loadedProfiles
        simWriteOverlay.retainSubscriptions(loadedProfiles.mapTo(mutableSetOf()) { it.subscriptionId })
        updateSimPhonebookObservers(loadedProfiles)
        return loadedProfiles
    }

    /** Returns the latest reconciled in-memory SIM records snapshot. */
    fun currentSimRecords(): List<SimRecord> = synchronized(snapshotLock) { latestSimRecords }

    /** Returns the latest ContactsProvider SIM accounts for account deduplication. */
    fun currentProviderSimAccounts(): List<ProviderSimAccount> =
        synchronized(snapshotLock) { latestProviderSimAccounts }

    /** Returns true when ([name], [type]) matches any provider-registered SIM account. */
    fun isProviderSimAccount(
        name: String?,
        type: String?,
    ): Boolean {
        val n = name.orEmpty()
        val t = type.orEmpty()
        return synchronized(snapshotLock) { latestProviderSimAccounts }.any { it.name == n && it.type == t }
    }

    /** Lazily loads ContactsProvider SIM accounts if not yet cached (e.g. cold-start intents). */
    internal suspend fun refreshProviderSimAccountsIfEmpty() {
        val hasCached = synchronized(snapshotLock) { latestProviderSimAccounts.isNotEmpty() }
        if (hasCached) return
        val loaded =
            sourceLoader.load(
                sourceName = "provider-sim-accounts",
                timeoutMillis = sourceTimeoutMillis,
            ) { defaultAccountSource.providerSimAccountDetails() }
        if (loaded != null) {
            synchronized(snapshotLock) { latestProviderSimAccounts = loaded }
        }
    }

    /**
     * Immediately applies a confirmed SIM insert to the live snapshot, persists its local
     * favourite flag, schedules bounded convergence, and returns the exact contact ID.
     */
    fun onSimInserted(
        scope: CoroutineScope,
        inserted: SimRecord,
        isFavorite: Boolean,
    ): Long {
        ContactsPrefs(app).setFavoriteSimRecord(inserted, isFavorite)
        val updatedRecords =
            synchronized(snapshotLock) {
                latestSimRecords = simWriteOverlay.recordInsert(latestSimRecords, inserted, clockMs())
                latestSimRecords
            }
        republishCurrentSnapshot()
        scheduleConvergence(scope)
        return resolveProjectedId(updatedRecords, inserted)
    }

    /**
     * Immediately applies a confirmed SIM update to the live snapshot, migrates its local
     * favourite flag, schedules bounded convergence, and returns the exact contact ID.
     */
    fun onSimUpdated(
        scope: CoroutineScope,
        old: SimRecord,
        updated: SimRecord,
        isFavorite: Boolean,
    ): Long {
        ContactsPrefs(app).migrateFavorite(old, updated, isFavorite)
        val updatedRecords =
            synchronized(snapshotLock) {
                latestSimRecords = simWriteOverlay.recordUpdate(latestSimRecords, old, updated, clockMs())
                latestSimRecords
            }
        republishCurrentSnapshot()
        scheduleConvergence(scope)
        return resolveProjectedId(updatedRecords, updated)
    }

    /** Persists a local SIM favourite toggle and immediately updates the live snapshot. */
    fun onSimFavoriteChanged(
        record: SimRecord,
        isFavorite: Boolean,
    ): Long {
        ContactsPrefs(app).setFavoriteSimRecord(record, isFavorite)
        val snapshot = synchronized(snapshotLock) { latestSimRecords }
        republishCurrentSnapshot()
        return resolveProjectedId(snapshot, record)
    }

    /**
     * Immediately removes a confirmed deleted SIM row from the live snapshot, clears its
     * local favourite key, and schedules bounded convergence.
     */
    fun onSimDeleted(
        scope: CoroutineScope,
        deleted: SimRecord,
    ) {
        ContactsPrefs(app).setFavoriteSimRecord(deleted, false)
        synchronized(snapshotLock) {
            latestSimRecords = simWriteOverlay.recordDelete(latestSimRecords, deleted, clockMs())
        }
        republishCurrentSnapshot()
        scheduleConvergence(scope)
    }

    /**
     * Schedules coalesced bounded convergence re-reads along [convergenceDelaysMs], stopping
     * early as soon as [simWriteOverlay] confirms the provider reflects every pending write.
     */
    fun scheduleConvergence(scope: CoroutineScope) {
        convergenceJob?.cancel()
        convergenceJob =
            scope.launch(ioDispatcher) {
                for (stepDelayMs in convergenceDelaysMs) {
                    if (!runConvergenceStep(stepDelayMs)) break
                }
            }
    }

    private suspend fun runConvergenceStep(stepDelayMs: Long): Boolean {
        if (!simWriteOverlay.hasPending(clockMs())) return false
        delay(stepDelayMs)
        if (!simWriteOverlay.hasPending(clockMs())) return false
        reconcileSimOnly()
        return simWriteOverlay.hasPending(clockMs())
    }

    /** Re-reads SIM records alone, reconciles against the overlay, and republishes. */
    suspend fun reconcileSimOnly() {
        val freshResult =
            sourceLoader.load(
                sourceName = "sim-convergence",
                timeoutMillis = sourceTimeoutMillis,
            ) { SimPhonebookStore.listRecordsWithStatus(app) } ?: return
        val fresh = (freshResult as? SimListResult.Loaded)?.records ?: return
        val result = simWriteOverlay.reconcile(fresh, clockMs())
        synchronized(snapshotLock) { latestSimRecords = result.effectiveRecords }
        republishCurrentSnapshot()
    }

    private fun loadReconciledSimContacts(): List<Contact> {
        val providerRows =
            when (val res = SimPhonebookStore.listRecordsWithStatus(app)) {
                is SimListResult.Loaded -> res.records
                SimListResult.Failed -> throw SimSourceUnavailableException()
            }
        val reconciled = simWriteOverlay.reconcile(providerRows, clockMs())
        synchronized(snapshotLock) { latestSimRecords = reconciled.effectiveRecords }
        return SimContactsDataSource.projectRecordsAsContacts(
            reconciled.effectiveRecords,
            ContactsPrefs(app).favoriteSimKeys(),
        )
    }

    private fun publishMerged(merged: List<Contact>) {
        val (_, deviceContacts) = merged.partition { isSimAccountType(it.accountType) }
        val effectiveSimRecords =
            synchronized(snapshotLock) {
                latestDeviceContacts = deviceContacts
                latestSimRecords
            }
        val filteredDevice = filterMirroredProviderSimContacts(deviceContacts, effectiveSimRecords)
        val simContacts =
            SimContactsDataSource.projectRecordsAsContacts(
                effectiveSimRecords,
                ContactsPrefs(app).favoriteSimKeys(),
            )
        allContactsState.value = filteredDevice + simContacts
    }

    private fun republishCurrentSnapshot() {
        val (deviceContacts, simRecords) =
            synchronized(snapshotLock) {
                latestDeviceContacts to latestSimRecords
            }
        val filteredDevice = filterMirroredProviderSimContacts(deviceContacts, simRecords)
        val simContacts =
            SimContactsDataSource.projectRecordsAsContacts(
                simRecords,
                ContactsPrefs(app).favoriteSimKeys(),
            )
        allContactsState.value = filteredDevice + simContacts
    }

    private fun filterMirroredProviderSimContacts(
        deviceContacts: List<Contact>,
        simRecords: List<SimRecord>,
    ): List<Contact> {
        val providerSims = synchronized(snapshotLock) { latestProviderSimAccounts }
        if (providerSims.isEmpty() || simRecords.isEmpty()) return deviceContacts
        val hydrated = deviceContacts.filter { it.hasFullDetails }
        if (hydrated.isEmpty()) return deviceContacts
        val summaries =
            hydrated.map { c ->
                ProviderContactSummary(
                    contactId = c.id,
                    accountName = c.accountName,
                    accountType = c.accountType,
                    displayName = c.name.value,
                    primaryPhone =
                        c.details.phoneNumbers
                            .firstOrNull()
                            ?.number
                            .orEmpty(),
                )
            }
        val suppressed =
            AccountPolicy.suppressedMirroredProviderSimContactIds(
                providerContacts = summaries,
                directSimRecords = simRecords,
                providerSimAccounts = providerSims,
                simProfiles = simProfilesState.value,
            )
        return if (suppressed.isEmpty()) deviceContacts else deviceContacts.filterNot { it.id in suppressed }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun updateSimPhonebookObservers(profiles: List<SimProfile>) {
        if (!SimPhonebookStore.isSimPhonebookAvailable(app)) return
        val activeIds = profiles.mapTo(mutableSetOf()) { it.subscriptionId }
        val resolver = app.contentResolver
        synchronized(observerLock) {
            if (!observersStarted) return
            val removed = observedSimSubIds - activeIds
            for (subId in removed) {
                simPhonebookObservers.remove(subId)?.let { resolver.unregisterContentObserver(it) }
                observedSimSubIds.remove(subId)
            }
            val added = activeIds - observedSimSubIds
            for (subId in added) {
                val uri: Uri = SimPhonebookStore.simRecordsUri(subId)
                val obs =
                    object : ContentObserver(mainHandler) {
                        override fun onChange(selfChange: Boolean) {
                            onTriggerCallback?.invoke()
                        }
                    }
                try {
                    resolver.registerContentObserver(uri, true, obs)
                    simPhonebookObservers[subId] = obs
                    observedSimSubIds += subId
                } catch (e: Exception) {
                    Log.debug(TAG, "Failed registering SimPhonebook observer for subId=$subId", e)
                }
            }
        }
    }

    private fun resolveProjectedId(
        records: List<SimRecord>,
        target: SimRecord,
    ): Long {
        val ids = SimIdentity.syntheticIdsFor(records)
        val targetNumber = SimIdentity.sanitizeSimPhoneNumber(target.number)
        val targetEmails = SimIdentity.normalizeDelimited(target.emails, ',')
        val idx =
            when {
                target.hasSlotAddress ->
                    records.indexOfLast {
                        it.subscriptionId == target.subscriptionId && it.recordNumber == target.recordNumber
                    }
                else ->
                    records.indexOfLast {
                        it.subscriptionId == target.subscriptionId &&
                            it.name.trim() == target.name.trim() &&
                            SimIdentity.sanitizeSimPhoneNumber(it.number) == targetNumber &&
                            SimIdentity.normalizeDelimited(it.emails, ',') == targetEmails
                    }
            }
        return if (idx >= 0) ids[idx] else SimIdentity.syntheticIdFor(target)
    }

    private class SimSourceUnavailableException : RuntimeException("SIM source transiently failed")

    private companion object {
        const val TAG = "ContactSyncCoordinator"
        const val ACTION_SIM_STATE_CHANGED = "android.intent.action.SIM_STATE_CHANGED"
    }
}
