package com.vayunmathur.contacts.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vayunmathur.contacts.data.CommAction
import com.vayunmathur.contacts.data.CommPrefResolver
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactsPrefs
import com.vayunmathur.contacts.data.SimContactsDataSource
import com.vayunmathur.contacts.data.SimPhonebookStore
import com.vayunmathur.contacts.data.SystemDefaultAccountSource
import com.vayunmathur.contacts.data.WearContactPhoto
import com.vayunmathur.contacts.domain.AccountPolicy
import com.vayunmathur.contacts.domain.ProviderContactSummary
import com.vayunmathur.contacts.platform.ContactPlatforms
import com.vayunmathur.contacts.platform.PackageUtils
import com.vayunmathur.contacts.ui.launchGoogleMeet
import com.vayunmathur.contacts.ui.launchPlatformAction
import com.vayunmathur.contacts.ui.placeCall
import com.vayunmathur.contacts.ui.placePlatformCall
import com.vayunmathur.contacts.ui.smsIntentFor
import com.vayunmathur.contacts.ui.startActivityBalAllowed
import com.vayunmathur.library.wearlink.contacts.WearContactPlatforms
import com.vayunmathur.library.wearlink.contacts.WearContactsManifest
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import com.vayunmathur.library.wearlink.contacts.WearDeleteContactRequest
import com.vayunmathur.library.wearlink.contacts.WearHandoffRequest
import com.vayunmathur.library.wearlink.contacts.WearPresence
import com.vayunmathur.library.wearlink.contacts.WearPresencePolicy
import com.vayunmathur.library.wearlink.contacts.WearSnapshotBuilder
import com.vayunmathur.library.wearlink.contacts.WearWatchState
import com.vayunmathur.library.wearlink.contacts.WearContact
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.OpenOnPhoneLauncher
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/** Maps the provider model onto the watch row, with explicit platforms/photo. */
fun Contact.toWearContact(
    platforms: WearContactPlatforms = WearContactPlatforms(),
    photoBase64: String? = null,
): WearContact = WearContact(
    id = id,
    name = name.value.trim().ifBlank {
        details.phoneNumbers.firstOrNull()?.number ?: details.emails.firstOrNull()?.address ?: ""
    },
    phones = details.phoneNumbers.map { it.number },
    emails = details.emails.map { it.address },
    isFavorite = isFavorite,
    photoBase64 = photoBase64,
    platforms = platforms,
)

/**
 * Maps one contact with everything the phone resolves for it: the joined
 * WhatsApp/Signal/Telegram/Meet platforms (same resolver the phone detail
 * header uses) and the downscaled photo.
 */
fun Contact.toWearContact(context: Context, isGoogleMeetInstalled: Boolean): WearContact {
    val providerPlatforms = runCatching {
        PackageUtils.getContactPlatforms(context, id)
    }.getOrDefault(ContactPlatforms())
    val platforms = WearContactPlatforms(
        call = CommPrefResolver.availablePlatformsFor(
            CommAction.CALL, providerPlatforms, isGoogleMeetInstalled,
        ).map { it.storageKey },
        message = CommPrefResolver.availablePlatformsFor(
            CommAction.MESSAGE, providerPlatforms, isGoogleMeetInstalled,
        ).map { it.storageKey },
        video = CommPrefResolver.availablePlatformsFor(
            CommAction.VIDEO, providerPlatforms, isGoogleMeetInstalled,
        ).map { it.storageKey },
    )
    return toWearContact(
        platforms = platforms,
        photoBase64 = WearContactPhoto.encode(photo?.photo),
    )
}

/** Loads the full book (provider + SIM, deduplicating ContactsProvider SIM mirrors) for a republish. */
fun loadWearContacts(context: Context): List<WearContact> {
    val device = runCatching { Contact.getAllContacts(context) }.getOrDefault(emptyList())
    val simRecords = runCatching { SimPhonebookStore.listRecords(context) }.getOrDefault(emptyList())
    val providerSims =
        runCatching { SystemDefaultAccountSource(context).providerSimAccountDetails() }.getOrDefault(emptyList())
    val simProfiles = runCatching { SimPhonebookStore.querySimProfiles(context) }.getOrDefault(emptyList())
    val suppressedMirrorIds =
        if (providerSims.isNotEmpty() && simRecords.isNotEmpty()) {
            val summaries =
                device.map { c ->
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
            AccountPolicy.suppressedMirroredProviderSimContactIds(
                providerContacts = summaries,
                directSimRecords = simRecords,
                providerSimAccounts = providerSims,
                simProfiles = simProfiles,
            )
        } else {
            emptySet()
        }
    val filteredDevice =
        if (suppressedMirrorIds.isEmpty()) device else device.filterNot { it.id in suppressedMirrorIds }
    val sim =
        runCatching {
            SimContactsDataSource.projectRecordsAsContacts(simRecords, ContactsPrefs(context).favoriteSimKeys())
        }.getOrDefault(emptyList())
    val seen = filteredDevice.map { it.id }.toMutableSet()
    val meet = PackageUtils.isGoogleMeetInstalled(context)
    return (filteredDevice + sim.filter { seen.add(it.id) }).map { it.toWearContact(context, meet) }
}

/**
 * Deletes a contact by snapshot id: negative synthetic ids resolve to the
 * matching SIM ADN row; positive ids delete from the contacts provider.
 */
internal fun deleteContactById(context: Context, contactId: Long): Boolean {
    if (contactId == 0L) return false
    if (contactId < 0L) {
        val simRows = SimContactsDataSource.listSimContacts(context)
        val simContact = SimContactsDataSource.simContactForSyntheticId(simRows, contactId)
            ?: return false
        val deleted = SimContactsDataSource.deleteSimContact(context, simContact)
        if (deleted) {
            ContactsPrefs(context).setFavoriteSimContact(simContact, false)
        }
        return deleted
    }
    val contact = Contact.getContact(context, contactId) ?: return false
    Contact.delete(context, contact)
    return true
}

/**
 * Phone side of the contacts wear sync over the Watch conduit client
 * (:library:wearlink `WearLinkClientNode`: a Messenger binding to the
 * Watch app's conduit service, not an RFCOMM link this app owns):
 * presence is the peer-link Connected state the conduit reports, the
 * snapshot is a chunked data item (generation/manifest discipline retained
 * in the payload protocol), watch state is a data item, and
 * request/handoff are messages handled here while this process lives.
 *
 * Process-wide singleton via [get] so `MainActivity` and
 * [ConduitSyncTriggerReceiver] share one conduit binding and worker thread.
 */
class WearContactsSync(
    private val context: Context,
    internal val scope: CoroutineScope,
) {
    /** Singleton holder and default timeouts for [WearContactsSync]. */
    companion object {
        private const val TAG = "WearContactsSync"
        internal const val DEFAULT_BOUND_PUBLISH_TIMEOUT_MS = 7_000L

        @Volatile
        private var instance: WearContactsSync? = null

        /** Returns the process-wide [WearContactsSync] singleton backed by applicationContext. */
        fun get(context: Context): WearContactsSync {
            val appContext = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: WearContactsSync(
                    appContext,
                    CoroutineScope(SupervisorJob() + Dispatchers.IO),
                ).also { instance = it }
            }
        }
    }

    private val _presence = MutableStateFlow(WearPresence.NO_WATCH)
    val presence: StateFlow<WearPresence> = _presence.asStateFlow()

    private val _watchState = MutableStateFlow<WearWatchState?>(null)
    val watchState: StateFlow<WearWatchState?> = _watchState.asStateFlow()

    private val _lastManifest = MutableStateFlow<WearContactsManifest?>(null)
    val lastManifest: StateFlow<WearContactsManifest?> = _lastManifest.asStateFlow()

    @Volatile
    private var watchConnected = false

    private val startLock = Any()
    private val generationLock = Any()
    private val publishMutex = Mutex()
    private val publishSeq = AtomicLong(0L)
    private var lastGeneration = 0L

    private val listener = object : WearLinkListener {
        override fun onData(path: String, body: ByteArray) {
            if (path != WearContactsProtocol.WATCH_STATE_PATH) return
            _watchState.value = runCatching {
                WearContactsProtocol.json.decodeFromString<WearWatchState>(body.decodeToString())
            }.getOrNull() ?: return
            refreshPresence()
        }

        override fun onMessage(path: String, body: ByteArray) {
            if (path.endsWith("/open-on-phone")) {
                OpenOnPhoneLauncher.launch(
                    context,
                    com.vayunmathur.contacts.MainActivity::class.java,
                    body.decodeToString(),
                )
                return
            }
            when (path) {
                WearContactsProtocol.REQUEST_SNAPSHOT_PATH -> republish()
                WearContactsProtocol.HANDOFF_PATH -> handleHandoff(body)
                WearContactsProtocol.DELETE_PATH -> handleDelete(body)
            }
        }
    }

    // Conduit appId = first path segment of the contacts paths (the
    // ConduitProtocol route key), not the RFCOMM handshake capability.
    private val node = WearLinkClientNode(
        context,
        ConduitProtocol.routeKey(WearContactsProtocol.MANIFEST_PATH),
        listener,
    )

    private var started = false

    fun start() {
        synchronized(startLock) {
            if (started) return
            started = true
        }
        scope.launch {
            node.state.collect { linkState ->
                val wasConnected = watchConnected
                watchConnected = linkState is WearLinkState.Connected
                refreshPresence()
                if (watchConnected && !wasConnected) republish()
            }
        }
        node.start()
    }

    /** Strictly monotonic generation id (survives same-millisecond bursts and clock jumps). */
    internal fun nextGeneration(nowMillis: Long = System.currentTimeMillis()): Long =
        synchronized(generationLock) {
            val next = maxOf(lastGeneration + 1L, nowMillis)
            lastGeneration = next
            next
        }

    /** Publish the current address book as a capped, chunked snapshot off the main thread. */
    fun publish(contacts: List<Contact>) {
        val snapshot = contacts.toList()
        val seq = publishSeq.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            publishMutex.withLock {
                if (publishSeq.get() != seq) return@withLock
                val meet = PackageUtils.isGoogleMeetInstalled(context)
                val rows = com.vayunmathur.contacts.data.filterOutMessengerContacts(snapshot)
                    .map { it.toWearContact(context, meet) }
                publishWearContactsLocked(rows)
            }
        }
    }

    /** Publish already-mapped watch rows (serialized and conflated on Dispatchers.IO). */
    fun publishWearContacts(rows: List<WearContact>) {
        val snapshot = rows.toList()
        val seq = publishSeq.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            publishMutex.withLock {
                if (publishSeq.get() != seq) return@withLock
                publishWearContactsLocked(snapshot)
            }
        }
    }

    private suspend fun publishWearContactsLocked(rows: List<WearContact>): Boolean {
        val selection = WearSnapshotBuilder.selectWithTotal(rows)
        val selected = selection.selected
        val generation = nextGeneration()
        val chunks = WearSnapshotBuilder.chunk(generation, selected)
        val manifest = WearSnapshotBuilder.manifest(
            generation = generation,
            totalContacts = selection.totalContacts,
            selected = selected,
            chunkCount = chunks.size,
            sentAtMillis = generation,
        )
        _lastManifest.value = manifest
        // Chunks first, manifest last — sent as one data item for the
        // manifest and one per chunk path, preserving the watch-side
        // reassembler's "apply only when the manifest's count is
        // complete" rule over the conduit's data items.
        var allSent = true
        for (chunk in chunks) {
            val sent = node.putData(
                WearContactsProtocol.chunkPath(chunk.index),
                WearContactsProtocol.json.encodeToString(chunk).encodeToByteArray(),
            )
            allSent = allSent && sent
        }
        val manifestSent = node.putData(
            WearContactsProtocol.MANIFEST_PATH,
            WearContactsProtocol.json.encodeToString(manifest).encodeToByteArray(),
        )
        if (!allSent || !manifestSent) {
            Log.status(TAG, "snapshot publish not fully delivered (conduit link not connected)")
        }
        return allSent && manifestSent
    }

    /**
     * Push the current snapshot now, on request from outside this
     * process's own triggers. Safe when idle: an undelivered publish
     * is retried by the Connected trigger once the conduit link is up.
     */
    fun triggerPush() = republish()

    /**
     * Ensures the conduit binding is up (within [timeoutMs]), then loads and
     * publishes the current snapshot before returning. Used by
     * [ConduitSyncTriggerReceiver] inside `goAsync()` so `pending.finish()`
     * never races ahead of bind + publish.
     */
    suspend fun awaitBoundAndPublish(timeoutMs: Long = DEFAULT_BOUND_PUBLISH_TIMEOUT_MS): Boolean {
        start()
        if (!node.awaitBound(timeoutMs)) {
            Log.status(TAG, "conduit did not bind within ${timeoutMs}ms; skipping sync push")
            return false
        }
        publishSeq.incrementAndGet()
        return withContext(Dispatchers.IO) {
            publishMutex.withLock {
                @Suppress("TooGenericExceptionCaught")
                try {
                    publishWearContactsLocked(loadWearContacts(context))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG, "broadcast publish failed: ${e.message}")
                    false
                }
            }
        }
    }

    private fun republish() {
        val seq = publishSeq.incrementAndGet()
        scope.launch(Dispatchers.IO) {
            publishMutex.withLock {
                if (publishSeq.get() != seq) return@withLock
                @Suppress("TooGenericExceptionCaught")
                try {
                    publishWearContactsLocked(loadWearContacts(context))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG, "republish failed: ${e.message}")
                }
            }
        }
    }

    /** Watch asked to delete a contact: delete it from provider or SIM, then republish. */
    private fun handleDelete(data: ByteArray) {
        val request = runCatching {
            WearContactsProtocol.json.decodeFromString<WearDeleteContactRequest>(data.decodeToString())
        }.getOrNull() ?: return
        if (request.contactId == 0L) return
        scope.launch(Dispatchers.IO) {
            @Suppress("TooGenericExceptionCaught")
            try {
                deleteContactById(context, request.contactId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "watch delete failed: ${e.message}")
            }
            republish()
        }
    }

    private fun handleHandoff(data: ByteArray) {
        val request = runCatching {
            WearContactsProtocol.json.decodeFromString<WearHandoffRequest>(data.decodeToString())
        }.getOrNull() ?: return
        handleHandoffRequest(request)
    }

    /** Executes [request] when fresh (within TTL); returns false when ignored as stale. */
    internal fun handleHandoffRequest(
        request: WearHandoffRequest,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!request.isFreshAt(nowMillis)) {
            Log.status(TAG, "ignoring stale handoff (${request.kind}) requestedAt=${request.requestedAtMillis}")
            return false
        }
        runCatching { launchHandoff(request) }
            .onFailure { Log.status(TAG, "handoff failed: ${it.message}") }
        return true
    }

    /**
     * Starts the handed-off action on the phone, with the same semantics
     * as the phone detail header: a messenger platform re-joins the
     * contact's provider rows here (authoritative, not snapshot-trusting),
     * Meet video goes to Meet, SIM calls use [placeCall], and background
     * activity starts route through [startActivityBalAllowed].
     */
    internal fun launchHandoff(request: WearHandoffRequest) {
        val platform = request.platform
            ?.takeIf { it in WearContactsProtocol.PLATFORM_KEYS }
            ?: WearContactsProtocol.PLATFORM_SIM
        val providerPlatforms = if (request.contactId > 0L) {
            runCatching {
                PackageUtils.getContactPlatforms(context, request.contactId)
            }.getOrDefault(ContactPlatforms())
        } else {
            ContactPlatforms()
        }
        when (request.kind) {
            WearHandoffRequest.KIND_CALL -> launchCallHandoff(platform, request.value, providerPlatforms)
            WearHandoffRequest.KIND_MESSAGE -> launchMessageHandoff(platform, request.value, providerPlatforms)
            WearHandoffRequest.KIND_VIDEO -> launchVideoHandoff(platform, request.value, providerPlatforms)
            WearHandoffRequest.KIND_EMAIL -> startActivityBalAllowed(
                context,
                Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", request.value, null)),
            )
            else -> return
        }
    }

    private fun launchCallHandoff(
        platform: String,
        number: String,
        providerPlatforms: ContactPlatforms,
    ) {
        when (platform) {
            WearContactsProtocol.PLATFORM_SIGNAL -> placePlatformCall(
                context, number, PackageUtils.SIGNAL_PACKAGE,
                fallbackDataRowId = providerPlatforms.signalCallId,
            )
            WearContactsProtocol.PLATFORM_WHATSAPP -> placePlatformCall(
                context, number, PackageUtils.WHATSAPP_PACKAGE,
                fallbackDataRowId = providerPlatforms.whatsAppCallId,
            )
            WearContactsProtocol.PLATFORM_TELEGRAM -> placePlatformCall(
                context, number, PackageUtils.TELEGRAM_PACKAGE,
                fallbackDataRowId = providerPlatforms.telegramCallId,
            )
            else -> placeCall(context, number)
        }
    }

    private fun launchVideoHandoff(
        platform: String,
        number: String,
        providerPlatforms: ContactPlatforms,
    ) {
        when (platform) {
            WearContactsProtocol.PLATFORM_MEET -> launchGoogleMeet(context, number)
            WearContactsProtocol.PLATFORM_SIGNAL -> placePlatformCall(
                context, number, PackageUtils.SIGNAL_PACKAGE, isVideo = true,
                fallbackDataRowId = providerPlatforms.signalVideoId,
            )
            WearContactsProtocol.PLATFORM_WHATSAPP -> placePlatformCall(
                context, number, PackageUtils.WHATSAPP_PACKAGE, isVideo = true,
                fallbackDataRowId = providerPlatforms.whatsAppVideoId,
            )
            WearContactsProtocol.PLATFORM_TELEGRAM -> placePlatformCall(
                context, number, PackageUtils.TELEGRAM_PACKAGE, isVideo = true,
                fallbackDataRowId = providerPlatforms.telegramVideoId,
            )
            else -> return
        }
    }

    private fun launchMessageHandoff(
        platform: String,
        number: String,
        providerPlatforms: ContactPlatforms,
    ) {
        val (rowId, packageName) = when (platform) {
            WearContactsProtocol.PLATFORM_SIGNAL ->
                providerPlatforms.signalMessageId to PackageUtils.SIGNAL_PACKAGE
            WearContactsProtocol.PLATFORM_WHATSAPP ->
                providerPlatforms.whatsAppMessageId to PackageUtils.WHATSAPP_PACKAGE
            WearContactsProtocol.PLATFORM_TELEGRAM ->
                providerPlatforms.telegramMessageId to PackageUtils.TELEGRAM_PACKAGE
            else -> null to null
        }
        if (packageName != null) {
            if (rowId != null) {
                launchPlatformAction(context, rowId)
                return
            }
            // Messenger fallback: use the platform's own intent and NEVER
            // downgrade Signal/WhatsApp/Telegram to unencrypted system SMS.
            val needsDigits = packageName != PackageUtils.SIGNAL_PACKAGE
            if (needsDigits && number.none { it.isDigit() }) {
                Log.status(TAG, "message handoff for $platform skipped: no dialable digits")
                return
            }
            val started = startActivityBalAllowed(context, smsIntentFor(number, packageName))
            if (!started) {
                Log.status(TAG, "message handoff for $platform unavailable")
            }
            return
        }
        startActivityBalAllowed(
            context,
            Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)),
        )
    }

    private fun refreshPresence() {
        _presence.value = WearPresencePolicy.presence(
            if (watchConnected) 1 else 0, _watchState.value,
        )
    }

    /** One-line status for the Settings screen, from the same policy the tests pin. */
    fun statusText(): String = WearPresencePolicy.statusText(_presence.value, _watchState.value)
}
