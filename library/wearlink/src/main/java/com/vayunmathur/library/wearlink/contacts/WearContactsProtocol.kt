package com.vayunmathur.library.wearlink.contacts

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Phone <-> watch contacts protocol.
 *
 * Shared by the phone (`:contacts`) and the watch (`:contacts-wear`)
 * through `:library:wearlink`; neither app module depends on the other.
 * Each side's tests pin the same golden JSON against this code.
 *
 * Large-address-book honesty: the watch does NOT get the whole book verbatim.
 * [WearSnapshotBuilder] caps the snapshot at [WearContactsProtocol.MAX_CONTACTS]
 * contacts (favourites first, then A-Z), at most 3 phones + 3 emails each, with
 * every field truncated. The manifest says how many contacts exist vs how many
 * were sent, so the watch can show "1,000 of 4,213 contacts" instead of
 * pretending the rest do not exist. Each chunk is one WearLink data item
 * (transport-chunked again underneath by :library:wearlink); chunks arrive
 * in any order and are only applied once the manifest's chunk count is
 * complete.
 *
 * Photos and messenger platforms are additive: [WearContact.photoBase64]
 * and [WearContact.platforms] default to absent/empty, so snapshots written
 * before they existed decode unchanged, and an older watch ignores the new
 * keys (`ignoreUnknownKeys`). A photo is a downscaled JPEG: at most
 * [MAX_PHOTO_DIMENSION_PX] px on its longest side and
 * [MAX_PHOTO_BYTES] decoded bytes per contact, and at most
 * [MAX_SNAPSHOT_PHOTO_BYTES] decoded photo bytes in the whole snapshot;
 * contacts past any cap keep their row and degrade to the letter avatar.
 * Platform storage keys mirror the phone's `CommPlatform` keys
 * (`sim`/`signal`/`whatsapp`/`telegram`/`meet`).
 */
object WearContactsProtocol {
    /** WearLink appId the phone requires in the peer handshake. */
    const val CAPABILITY = "contacts_wear_companion"

    /** Data-item manifest path for the current snapshot generation. */
    const val MANIFEST_PATH = "/contacts/snapshot/manifest"

    /** Data-item prefix for chunk paths: [chunkPath] appends the chunk index. */
    const val CHUNK_PREFIX = "/contacts/snapshot/chunk/"

    /** Data-item path (watch -> phone): the watch's received-state snapshot. */
    const val WATCH_STATE_PATH = "/contacts/watch-state"

    /** Message path (watch -> phone): republish the snapshot. */
    const val REQUEST_SNAPSHOT_PATH = "/contacts/request-snapshot"

    /** Message path (watch -> phone): start this call/message on the phone. */
    const val HANDOFF_PATH = "/contacts/handoff"

    /** Message path (watch -> phone): delete this contact on the phone. */
    const val DELETE_PATH = "/contacts/delete"

    /** Hard cap on contacts ever sent to the watch. */
    const val MAX_CONTACTS = 1_000

    /** Per-contact caps: a watch row never needs a fourth number. */
    const val MAX_PHONES_PER_CONTACT = 3
    const val MAX_EMAILS_PER_CONTACT = 3

    /** Field caps, in characters, applied before serialisation. */
    const val MAX_NAME_CHARS = 80
    const val MAX_PHONE_CHARS = 40
    const val MAX_EMAIL_CHARS = 80

    /** Target ceiling for one chunk's JSON bytes (kept near the old 100 KB item cap). */
    const val MAX_CHUNK_BYTES = 50_000

    /** Longest side, in px, of a downscaled contact photo sent to the watch. */
    const val MAX_PHOTO_DIMENSION_PX = 96

    /** Decoded-byte cap for one contact photo (before Base64 on the wire). */
    const val MAX_PHOTO_BYTES = 8_192

    /** Base64 characters that can encode [MAX_PHOTO_BYTES], rounded up. */
    const val MAX_PHOTO_BASE64_CHARS = 11_000

    /** Decoded photo bytes allowed in one whole snapshot; later photos drop. */
    const val MAX_SNAPSHOT_PHOTO_BYTES = 512_000

    /** Platform storage keys, mirroring the phone's CommPlatform keys. */
    const val PLATFORM_SIM = "sim"
    const val PLATFORM_SIGNAL = "signal"
    const val PLATFORM_WHATSAPP = "whatsapp"
    const val PLATFORM_TELEGRAM = "telegram"
    const val PLATFORM_MEET = "meet"

    /** Every platform key a snapshot may carry. */
    val PLATFORM_KEYS: Set<String> =
        setOf(PLATFORM_SIM, PLATFORM_SIGNAL, PLATFORM_WHATSAPP, PLATFORM_TELEGRAM, PLATFORM_MEET)

    /** Chunk path for chunk [index] of the current generation. */
    fun chunkPath(index: Int): String = CHUNK_PREFIX + index

    /** Chunk index encoded by [path], or null when [path] is not a chunk path. */
    fun chunkIndexFromPath(path: String): Int? =
        path.takeIf { it.startsWith(CHUNK_PREFIX) }
            ?.removePrefix(CHUNK_PREFIX)
            ?.toIntOrNull()
            ?.takeIf { it >= 0 }

    /** Wire JSON: unknown keys ignored so a newer side never breaks an older one. */
    val json: Json = Json { ignoreUnknownKeys = true }
}

/**
 * Messenger platforms the phone can reach for this contact, per action.
 * Storage keys are [WearContactsProtocol.PLATFORM_KEYS]; an empty list
 * means the phone offered only the system action for that kind (call and
 * message) or no action at all (video, which has no system fallback).
 */
@Serializable
data class WearContactPlatforms(
    val call: List<String> = emptyList(),
    val message: List<String> = emptyList(),
    val video: List<String> = emptyList(),
)

/** One watch-sized contact row: display name plus capped phone/email lists. */
@Serializable
data class WearContact(
    val id: Long,
    val name: String,
    val phones: List<String> = emptyList(),
    val emails: List<String> = emptyList(),
    val isFavorite: Boolean = false,
    /** Downscaled JPEG, Base64; null degrades to the letter avatar. */
    val photoBase64: String? = null,
    /** Platforms the phone joins for this contact; empty means system-only. */
    val platforms: WearContactPlatforms = WearContactPlatforms(),
)

/** One data item's payload: chunk [index] of generation [generation]. */
@Serializable
data class WearContactsChunk(
    val generation: Long,
    val index: Int,
    val contacts: List<WearContact> = emptyList(),
)

/** The manifest data item: what a complete snapshot looks like. */
@Serializable
data class WearContactsManifest(
    val generation: Long,
    val chunkCount: Int,
    /** Contacts that exist on the phone (before the cap). */
    val totalContacts: Int,
    /** Contacts actually sent (after the cap). */
    val includedContacts: Int,
    /** True when [includedContacts] < [totalContacts]: the watch shows a subset. */
    val truncated: Boolean,
    val sentAtMillis: Long,
)

/** The watch's received-state snapshot ([WearContactsProtocol.WATCH_STATE_PATH]). */
@Serializable
data class WearWatchState(
    val contactCount: Int = 0,
    val generation: Long = 0L,
    val receivedAtMillis: Long = 0L,
)

/** A contact the watch asks the phone to delete ([WearContactsProtocol.DELETE_PATH]). */
@Serializable
data class WearDeleteContactRequest(
    /** Snapshot contact id (the phone's provider contact id). */
    val contactId: Long = 0L,
)

/** A call/message/video/email the watch asks the phone to start. */
@Serializable
data class WearHandoffRequest(
    /** "call", "message", "video" or "email"; anything else is ignored. */
    val kind: String,
    /** Phone number (call/message/video) or email address. */
    val value: String,
    /** Platform storage key to launch on the phone; null means system. */
    val platform: String? = null,
    /** Snapshot contact id, so the phone can re-join its provider rows. */
    val contactId: Long = 0L,
    /** Watch wall-clock millis when the action was tapped; 0 = legacy (no TTL check). */
    val requestedAtMillis: Long = 0L,
) {
    /**
     * True when this handoff is fresh enough to execute at [nowMillis].
     * Legacy requests with `requestedAtMillis == 0L` remain accepted; stamped
     * requests must fall within [MIN_AGE_MS]..[MAX_AGE_MS] so a stale conduit
     * replay after reconnect cannot place an unintended call or message.
     */
    fun isFreshAt(nowMillis: Long): Boolean {
        if (requestedAtMillis == 0L) return true
        if (requestedAtMillis < 0L) return false
        val age = nowMillis - requestedAtMillis
        return age in MIN_AGE_MS..MAX_AGE_MS
    }

    companion object {
        const val KIND_CALL = "call"
        const val KIND_MESSAGE = "message"
        const val KIND_VIDEO = "video"
        const val KIND_EMAIL = "email"

        /** Small future-skew tolerance between watch and phone clocks. */
        const val MIN_AGE_MS: Long = -30_000L

        /** Maximum handoff age before a queued/replayed request is ignored. */
        const val MAX_AGE_MS: Long = 60_000L
    }
}

/** Pure snapshot builder: cap, truncate, sort, chunk. No Android types. */
object WearSnapshotBuilder {

    /** Result of [selectWithTotal]: capped [selected] rows plus post-dedupe [totalContacts]. */
    data class SelectionResult(
        val selected: List<WearContact>,
        val totalContacts: Int,
    )

    /**
     * Build the capped contact list along with the post-dedupe total contact
     * count: favourites first, then A-Z by name (case-insensitive), ties by
     * id. Blank-valued phones/emails are dropped, duplicates collapsed, every
     * list and field capped per the protocol.
     */
    fun selectWithTotal(contacts: List<WearContact>): SelectionResult {
        val normalised = contacts
            .map { normalise(it) }
            .filter { it.name.isNotBlank() || it.phones.isNotEmpty() || it.emails.isNotEmpty() }
        // The same person arrives once per source (device provider row and
        // SIM row carry different ids), so id-only dedupe ships duplicates
        // to the watch. Collapse by person identity (normalised name plus
        // primary phone/email), keeping the favourite / richest copy.
        val deduped = normalised
            .sortedWith(
                compareByDescending<WearContact> { it.isFavorite }
                    .thenByDescending { it.phones.size + it.emails.size }
                    .thenByDescending { it.photoBase64 != null }
                    .thenBy { it.id },
            )
            .distinctBy { personKey(it) }
        val selected = deduped
            .sortedWith(
                compareByDescending<WearContact> { it.isFavorite }
                    .thenBy { it.name.lowercase() }
                    .thenBy { it.id },
            )
            .take(WearContactsProtocol.MAX_CONTACTS)
        // Total photo budget, spent in display order (favourites first):
        // a contact past the budget keeps its row, without its photo.
        var photoBytesLeft = WearContactsProtocol.MAX_SNAPSHOT_PHOTO_BYTES
        val budgeted = selected.map { contact ->
            val photo = contact.photoBase64 ?: return@map contact
            val size = decodedPhotoBytes(photo)
            if (size !in 1..photoBytesLeft) contact.copy(photoBase64 = null)
            else {
                photoBytesLeft -= size
                contact
            }
        }
        return SelectionResult(selected = budgeted, totalContacts = deduped.size)
    }

    /**
     * Build the capped contact list: favourites first, then A-Z by name
     * (case-insensitive), ties by id. Blank-valued phones/emails are dropped,
     * duplicates collapsed, every list and field capped per the protocol.
     */
    fun select(contacts: List<WearContact>): List<WearContact> =
        selectWithTotal(contacts).selected

    /** Decoded size a Base64 string encodes, without decoding it (never negative). */
    internal fun decodedPhotoBytes(base64: String): Int {
        if (base64.length < 4) return 0
        val padding = when {
            base64.endsWith("==") -> 2
            base64.endsWith("=") -> 1
            else -> 0
        }
        return ((base64.length * 3) / 4 - padding).coerceAtLeast(0)
    }

    /** True when [base64] is well-formed standard Base64 within the per-photo byte cap. */
    internal fun isValidPhotoBase64(base64: String): Boolean {
        if (base64.length < 4 || base64.length > WearContactsProtocol.MAX_PHOTO_BASE64_CHARS) {
            return false
        }
        val padIndex = base64.indexOf('=')
        val dataEnd = if (padIndex == -1) base64.length else padIndex
        if (dataEnd == 0) return false
        if (padIndex != -1) {
            val padLen = base64.length - padIndex
            if (padLen > 2 || base64.length % 4 != 0) return false
            for (i in padIndex until base64.length) {
                if (base64[i] != '=') return false
            }
        } else if (base64.length % 4 == 1) {
            return false
        }
        for (i in 0 until dataEnd) {
            val c = base64[i]
            val ok = (c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9') || c == '+' || c == '/'
            if (!ok) return false
        }
        return decodedPhotoBytes(base64) in 1..WearContactsProtocol.MAX_PHOTO_BYTES
    }

    /** Identity of one person across contact sources: name + reachable handle. */
    private fun personKey(contact: WearContact): String {
        val phone = contact.phones.firstOrNull()
            ?.filter { it.isDigit() }
            ?.takeLast(10)
            .orEmpty()
        val handle = phone.ifEmpty {
            contact.emails.firstOrNull()?.lowercase().orEmpty()
        }
        return if (handle.isEmpty()) {
            "id:${contact.id}"
        } else {
            "${contact.name.lowercase()}|$handle"
        }
    }

    /** Manifest for [selected] out of [totalContacts] contacts, in [chunkCount] chunks. */
    fun manifest(
        generation: Long,
        totalContacts: Int,
        selected: List<WearContact>,
        chunkCount: Int,
        sentAtMillis: Long,
    ): WearContactsManifest = WearContactsManifest(
        generation = generation,
        chunkCount = chunkCount,
        totalContacts = totalContacts,
        includedContacts = selected.size,
        truncated = selected.size < totalContacts,
        sentAtMillis = sentAtMillis,
    )

    /**
     * Split [selected] into chunks whose encoded JSON stays at or under
     * [WearContactsProtocol.MAX_CHUNK_BYTES]. Greedy: a contact joins the open
     * chunk while it fits, otherwise it opens a new one. Field caps guarantee a
     * single contact always fits in an empty chunk.
     */
    fun chunk(generation: Long, selected: List<WearContact>): List<WearContactsChunk> {
        if (selected.isEmpty()) {
            return listOf(WearContactsChunk(generation, 0, emptyList()))
        }
        val chunks = mutableListOf<WearContactsChunk>()
        var current = mutableListOf<WearContact>()
        var currentBytes = emptyChunkBytes(generation, 0)
        for (contact in selected) {
            val contactBytes = encodedSize(contact)
            val addedBytes = if (current.isEmpty()) contactBytes else contactBytes + 1
            if (current.isNotEmpty() &&
                currentBytes + addedBytes > WearContactsProtocol.MAX_CHUNK_BYTES
            ) {
                chunks += WearContactsChunk(generation, chunks.size, current)
                current = mutableListOf()
                currentBytes = emptyChunkBytes(generation, chunks.size)
            }
            val effectiveAdded = if (current.isEmpty()) contactBytes else contactBytes + 1
            current += contact
            currentBytes += effectiveAdded
        }
        if (current.isNotEmpty()) {
            chunks += WearContactsChunk(generation, chunks.size, current)
        }
        return chunks
    }

    /** Serialised sizes are measured, never guessed: encode and count UTF-8 bytes. */
    private fun encodedSize(contact: WearContact): Int =
        WearContactsProtocol.json.encodeToString(contact).encodeToByteArray().size

    /**
     * Exact JSON wrapper byte length of a non-empty chunk before contact elements.
     * `encodeDefaults` is false, so an empty chunk omits `,"contacts":[]` (14 bytes);
     * add those 14 bytes explicitly so chunk packing never overshoots [WearContactsProtocol.MAX_CHUNK_BYTES].
     */
    private fun emptyChunkBytes(generation: Long, index: Int): Int =
        WearContactsProtocol.json
            .encodeToString(WearContactsChunk(generation, index, emptyList()))
            .encodeToByteArray().size + NON_EMPTY_CONTACTS_FIELD_BYTES

    private const val NON_EMPTY_CONTACTS_FIELD_BYTES = 14

    private fun normalise(contact: WearContact): WearContact = WearContact(
        id = contact.id,
        name = contact.name.trim().take(WearContactsProtocol.MAX_NAME_CHARS),
        phones = contact.phones
            .map { it.trim().take(WearContactsProtocol.MAX_PHONE_CHARS) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(WearContactsProtocol.MAX_PHONES_PER_CONTACT),
        emails = contact.emails
            .map { it.trim().take(WearContactsProtocol.MAX_EMAIL_CHARS) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(WearContactsProtocol.MAX_EMAILS_PER_CONTACT),
        isFavorite = contact.isFavorite,
        photoBase64 = contact.photoBase64?.takeIf { isValidPhotoBase64(it) },
        platforms = WearContactPlatforms(
            call = normalisePlatforms(contact.platforms.call),
            message = normalisePlatforms(contact.platforms.message),
            video = normalisePlatforms(contact.platforms.video),
        ),
    )

    private fun normalisePlatforms(platforms: List<String>): List<String> =
        platforms
            .map { it.trim().lowercase() }
            .filter { it in WearContactsProtocol.PLATFORM_KEYS }
            .distinct()
            .take(WearContactsProtocol.PLATFORM_KEYS.size)
}

/** In-memory search over the watch's local copy. Same token rule as the phone list. */
object WearContactSearch {

    /**
     * Every whitespace-separated token must match the name, a phone, or an email.
     * Digit tokens also match against the digits-only form of each phone, so
     * "415 555" finds "+1 (415) 555-0100". Blank query returns all contacts,
     * in the order given (the store keeps snapshot order).
     */
    fun filter(contacts: List<WearContact>, query: String): List<WearContact> {
        val tokens = query.trim().lowercase().split(WHITESPACE).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return contacts
        return contacts.filter { contact -> tokens.all { token -> matches(contact, token) } }
    }

    private fun matches(contact: WearContact, token: String): Boolean {
        if (contact.name.lowercase().contains(token)) return true
        val tokenDigits = token.filter { it.isDigit() }
        return contact.phones.any { phone ->
            phone.lowercase().contains(token) ||
                (tokenDigits.isNotEmpty() && phone.filter { it.isDigit() }.contains(tokenDigits))
        } || contact.emails.any { it.lowercase().contains(token) }
    }

    private val WHITESPACE = Regex("\\s+")
}

/** What the watch can honestly offer for one contact, given this device. */
enum class WearAction {
    /** Place the call on the watch itself (it has telephony + a dialer). */
    CALL_ON_WATCH,

    /** Ask the phone to place the call (watch cannot, phone is reachable). */
    CALL_VIA_PHONE,

    /** Open the watch's own SMS composer. */
    MESSAGE_ON_WATCH,

    /** Ask the phone to open its SMS composer / messenger. */
    MESSAGE_VIA_PHONE,

    /** Start a video call on the watch itself (a video handler is present). */
    VIDEO_ON_WATCH,

    /** Ask the phone to start the video call. */
    VIDEO_VIA_PHONE,

    /** Open the watch's own mail composer. */
    EMAIL_ON_WATCH,

    /** Ask the phone to open its mail composer. */
    EMAIL_VIA_PHONE,
}

/** One offered button: the [action] to run and the platform it runs on. */
data class WearActionOption(
    val action: WearAction,
    /** Platform storage key ([WearContactsProtocol.PLATFORM_KEYS]). */
    val platform: String = WearContactsProtocol.PLATFORM_SIM,
)

object WearActionPolicy {

    /**
     * Actions for [contact], in display order (call, message, video, email;
     * phone's platform order within each kind). This mirrors the phone's
     * detail header: call/message always have the system platform, video
     * exists only when the phone joined a video platform for this contact
     * (Meet/WhatsApp/Signal/Telegram — there is no system video call), and
     * email exists when the contact has an address.
     *
     * A button exists only when it can actually complete: the system call
     * needs watch telephony, the system message/email need a local handler,
     * a video call needs a local video handler, and every messenger
     * platform action runs on the phone (the provider rows that join a
     * contact to WhatsApp/Signal/Telegram live on the phone), so those
     * need a reachable phone. No handler + no phone means no button —
     * never a dead tap.
     */
    fun actionsFor(
        contact: WearContact,
        hasTelephony: Boolean,
        hasSmsHandler: Boolean,
        hasEmailHandler: Boolean,
        phoneReachable: Boolean,
        hasVideoHandler: Boolean = false,
    ): List<WearActionOption> {
        val actions = mutableListOf<WearActionOption>()
        if (contact.phones.isNotEmpty()) {
            for (platform in platformsOrSim(contact.platforms.call)) {
                if (platform == WearContactsProtocol.PLATFORM_SIM) {
                    if (hasTelephony) {
                        actions += WearActionOption(WearAction.CALL_ON_WATCH, platform)
                    } else if (phoneReachable) {
                        actions += WearActionOption(WearAction.CALL_VIA_PHONE, platform)
                    }
                } else if (phoneReachable) {
                    actions += WearActionOption(WearAction.CALL_VIA_PHONE, platform)
                }
            }
            for (platform in platformsOrSim(contact.platforms.message)) {
                if (platform == WearContactsProtocol.PLATFORM_SIM) {
                    if (hasSmsHandler) {
                        actions += WearActionOption(WearAction.MESSAGE_ON_WATCH, platform)
                    } else if (phoneReachable) {
                        actions += WearActionOption(WearAction.MESSAGE_VIA_PHONE, platform)
                    }
                } else if (phoneReachable) {
                    actions += WearActionOption(WearAction.MESSAGE_VIA_PHONE, platform)
                }
            }
            // No SIM entry is synthesised for video: the phone offers no
            // system video call, so an empty list honestly means no button.
            for (platform in contact.platforms.video) {
                if (hasVideoHandler && platform == WearContactsProtocol.PLATFORM_MEET) {
                    actions += WearActionOption(WearAction.VIDEO_ON_WATCH, platform)
                } else if (phoneReachable) {
                    actions += WearActionOption(WearAction.VIDEO_VIA_PHONE, platform)
                }
            }
        }
        if (contact.emails.isNotEmpty()) {
            if (hasEmailHandler) {
                actions += WearActionOption(WearAction.EMAIL_ON_WATCH)
            } else if (phoneReachable) {
                actions += WearActionOption(WearAction.EMAIL_VIA_PHONE)
            }
        }
        return actions
    }

    /** Old snapshots carry no platform lists: they mean system-only. */
    private fun platformsOrSim(platforms: List<String>): List<String> =
        platforms.ifEmpty { listOf(WearContactsProtocol.PLATFORM_SIM) }
}

/** Phone-side presence of the watch companion, as the phone UI reports it. */
enum class WearPresence {
    /** No reachable node advertises the wear capability (or no WearLink session). */
    NO_WATCH,

    /** A watch advertises the capability but has not published state yet. */
    WATCH_CONNECTED,

    /** The watch published state for the current (or an older) generation. */
    SYNCED,
}

object WearPresencePolicy {

    /** Presence from capability nodes + the last watch state heard, if any. */
    fun presence(nodeCount: Int, watchState: WearWatchState?): WearPresence = when {
        nodeCount <= 0 -> WearPresence.NO_WATCH
        watchState == null -> WearPresence.WATCH_CONNECTED
        else -> WearPresence.SYNCED
    }

    /** One-line status for the phone UI; states only what is known. */
    fun statusText(presence: WearPresence, watchState: WearWatchState?): String = when (presence) {
        WearPresence.NO_WATCH ->
            "No Wear OS watch with Contacts found. Install Contacts on the watch, then open it once."
        WearPresence.WATCH_CONNECTED ->
            "Watch found. Contacts will sync to it; open Contacts on the watch to check."
        WearPresence.SYNCED ->
            "Watch has ${watchState?.contactCount ?: 0} contacts from the last sync."
    }
}
