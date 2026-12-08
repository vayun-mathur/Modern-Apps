package com.vayunmathur.contacts.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vayunmathur.contacts.data.CommAction
import com.vayunmathur.contacts.data.CommPrefResolver
import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.WearContactPhoto
import com.vayunmathur.contacts.platform.ContactPlatforms
import com.vayunmathur.contacts.platform.PackageUtils
import com.vayunmathur.contacts.ui.launchGoogleMeet
import com.vayunmathur.contacts.ui.launchPlatformAction
import com.vayunmathur.contacts.ui.placePlatformCall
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

/** Loads the full book (provider + SIM) for a republish, e.g. after a watch request. */
fun loadWearContacts(context: Context): List<WearContact> {
    val device = runCatching { Contact.getAllContacts(context) }.getOrDefault(emptyList())
    val sim = runCatching {
        com.vayunmathur.contacts.data.SimContactsDataSource.simContactsAsContacts(context)
    }.getOrDefault(emptyList())
    val seen = device.map { it.id }.toMutableSet()
    val meet = PackageUtils.isGoogleMeetInstalled(context)
    return (device + sim.filter { seen.add(it.id) }).map { it.toWearContact(context, meet) }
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
 * "No Watch app / no watch / watch without Contacts" is a normal state
 * ([WearPresence.NO_WATCH]), never a crash: with the Watch app absent the
 * node reports `NotInstalled`/`Unavailable` and the sync stays idle.
 * There is no Play-services listener service: watch-originated requests
 * arriving while the phone app is dead wait until it next runs, and the
 * snapshot republishes on reconnect and on every book change.
 */
class WearContactsSync(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "WearContactsSync"
    }

    private val _presence = MutableStateFlow(WearPresence.NO_WATCH)
    val presence: StateFlow<WearPresence> = _presence.asStateFlow()

    private val _watchState = MutableStateFlow<WearWatchState?>(null)
    val watchState: StateFlow<WearWatchState?> = _watchState.asStateFlow()

    private val _lastManifest = MutableStateFlow<WearContactsManifest?>(null)
    val lastManifest: StateFlow<WearContactsManifest?> = _lastManifest.asStateFlow()

    @Volatile
    private var watchConnected = false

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
                OpenOnPhoneLauncher.launch(context, com.vayunmathur.contacts.MainActivity::class.java, body.decodeToString())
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
        if (started) return
        started = true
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

    /** Publish the current address book as a capped, chunked snapshot. */
    fun publish(contacts: List<Contact>) {
        val meet = PackageUtils.isGoogleMeetInstalled(context)
        publishWearContacts(
            com.vayunmathur.contacts.data.filterOutMessengerContacts(contacts)
                .map { it.toWearContact(context, meet) },
        )
    }

    /** Publish already-mapped watch rows (the watch-request republish path). */
    fun publishWearContacts(rows: List<WearContact>) {
        scope.launch(Dispatchers.IO) { publishWearContactsNow(rows) }
    }

    /** [publishWearContacts] without the fire-and-forget hop: sends inline. */
    private suspend fun publishWearContactsNow(rows: List<WearContact>) {
        val selected = WearSnapshotBuilder.select(rows)
        val generation = System.currentTimeMillis()
        val chunks = WearSnapshotBuilder.chunk(generation, selected)
        val manifest = WearSnapshotBuilder.manifest(
            generation = generation,
            totalContacts = rows.size,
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
    }

    /**
     * Push the current snapshot now, on request from outside this
     * process's own triggers: the Watch app's scheduled sync-trigger
     * intent (see [ConduitSyncTriggerReceiver]) and the watch's own
     * snapshot request both land here, on the same publish path as the
     * Connected/book-change triggers. Safe when idle: an undelivered
     * publish is retried by the Connected trigger once the conduit
     * link is up.
     */
    fun triggerPush() = republish()

    private fun republish() {
        scope.launch(Dispatchers.IO) {
            runCatching { publishWearContactsNow(loadWearContacts(context)) }
                .onFailure { Log.status(TAG, "republish failed: ${it.message}") }
        }
    }

    /**
     * Wait until the conduit bind has registered and reported a first
     * link status, or [timeoutMillis] elapses. A cold process created by
     * the sync-trigger broadcast must not publish into a not-yet-bound
     * node (every send would return false and be lost) nor finish its
     * async window before the publish lands; returns false on timeout.
     */
    suspend fun awaitConduitReady(timeoutMillis: Long = 10_000): Boolean =
        kotlinx.coroutines.withTimeoutOrNull(timeoutMillis) {
            node.state.first { it != WearLinkState.Stopped }
        } != null

    /** Load the current book and publish it inline, awaiting every send. */
    suspend fun pushSnapshotNow() {
        publishWearContactsNow(loadWearContacts(context))
    }

    /** Watch asked to delete a contact: delete it from the phone's provider book, then republish. */
    private fun handleDelete(data: ByteArray) {
        val request = runCatching {
            WearContactsProtocol.json.decodeFromString<WearDeleteContactRequest>(data.decodeToString())
        }.getOrNull() ?: return
        if (request.contactId == 0L) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val contact = Contact.getContact(context, request.contactId)
                if (contact != null) Contact.delete(context, contact)
            }.onFailure { Log.status(TAG, "watch delete failed: ${it.message}") }
            republish()
        }
    }

    private fun handleHandoff(data: ByteArray) {
        val request = runCatching {
            WearContactsProtocol.json.decodeFromString<WearHandoffRequest>(data.decodeToString())
        }.getOrNull() ?: return
        runCatching { launchHandoff(request) }
            .onFailure { Log.status(TAG, "handoff failed: ${it.message}") }
    }

    /**
     * Starts the handed-off action on the phone, with the same semantics
     * as the phone detail header: a messenger platform re-joins the
     * contact's provider rows here (authoritative, not snapshot-trusting),
     * Meet video goes to Meet, and system call/message/email open the
     * system dialer/SMS/mail intents.
     */
    private fun launchHandoff(request: WearHandoffRequest) {
        val platform = request.platform
            ?.takeIf { it in WearContactsProtocol.PLATFORM_KEYS }
            ?: WearContactsProtocol.PLATFORM_SIM
        val providerPlatforms = if (request.contactId != 0L) {
            runCatching {
                PackageUtils.getContactPlatforms(context, request.contactId)
            }.getOrDefault(ContactPlatforms())
        } else {
            ContactPlatforms()
        }
        when (request.kind) {
            WearHandoffRequest.KIND_CALL -> when (platform) {
                WearContactsProtocol.PLATFORM_SIGNAL -> placePlatformCall(
                    context, request.value, PackageUtils.SIGNAL_PACKAGE,
                    fallbackDataRowId = providerPlatforms.signalCallId,
                )
                WearContactsProtocol.PLATFORM_WHATSAPP -> placePlatformCall(
                    context, request.value, PackageUtils.WHATSAPP_PACKAGE,
                    fallbackDataRowId = providerPlatforms.whatsAppCallId,
                )
                WearContactsProtocol.PLATFORM_TELEGRAM -> placePlatformCall(
                    context, request.value, PackageUtils.TELEGRAM_PACKAGE,
                    fallbackDataRowId = providerPlatforms.telegramCallId,
                )
                else -> context.startActivity(
                    Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", request.value, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            WearHandoffRequest.KIND_MESSAGE -> {
                val rowId = when (platform) {
                    WearContactsProtocol.PLATFORM_SIGNAL -> providerPlatforms.signalMessageId
                    WearContactsProtocol.PLATFORM_WHATSAPP -> providerPlatforms.whatsAppMessageId
                    WearContactsProtocol.PLATFORM_TELEGRAM -> providerPlatforms.telegramMessageId
                    else -> null
                }
                if (rowId != null) {
                    launchPlatformAction(context, rowId)
                } else {
                    context.startActivity(
                        Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", request.value, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
            WearHandoffRequest.KIND_VIDEO -> when (platform) {
                WearContactsProtocol.PLATFORM_MEET -> launchGoogleMeet(context, request.value)
                WearContactsProtocol.PLATFORM_SIGNAL -> placePlatformCall(
                    context, request.value, PackageUtils.SIGNAL_PACKAGE, isVideo = true,
                    fallbackDataRowId = providerPlatforms.signalVideoId,
                )
                WearContactsProtocol.PLATFORM_WHATSAPP -> placePlatformCall(
                    context, request.value, PackageUtils.WHATSAPP_PACKAGE, isVideo = true,
                    fallbackDataRowId = providerPlatforms.whatsAppVideoId,
                )
                WearContactsProtocol.PLATFORM_TELEGRAM -> placePlatformCall(
                    context, request.value, PackageUtils.TELEGRAM_PACKAGE, isVideo = true,
                    fallbackDataRowId = providerPlatforms.telegramVideoId,
                )
                else -> return
            }
            WearHandoffRequest.KIND_EMAIL -> context.startActivity(
                Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", request.value, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            else -> return
        }
    }

    private fun refreshPresence() {
        _presence.value = WearPresencePolicy.presence(
            if (watchConnected) 1 else 0, _watchState.value,
        )
    }

    /** One-line status for the Settings screen, from the same policy the tests pin. */
    fun statusText(): String = WearPresencePolicy.statusText(_presence.value, _watchState.value)
}
