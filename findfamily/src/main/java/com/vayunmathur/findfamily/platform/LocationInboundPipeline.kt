package com.vayunmathur.findfamily.platform

import android.content.Context
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.LocationSource
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.PoweredOffKeyStore
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.data.UserKind
import com.vayunmathur.findfamily.domain.FixPolicy
import com.vayunmathur.findfamily.domain.IngestSequencing
import com.vayunmathur.findfamily.domain.NoShowPolicy
import com.vayunmathur.findfamily.domain.PairAuth
import com.vayunmathur.findfamily.domain.PoweredOffGrant
import com.vayunmathur.findfamily.domain.UwbCancelReason
import com.vayunmathur.findfamily.domain.UwbEnvelope
import com.vayunmathur.findfamily.domain.UwbEnvelopeKind
import com.vayunmathur.findfamily.domain.UwbInbox
import com.vayunmathur.findfamily.domain.WaypointMembershipPolicy
import com.vayunmathur.findfamily.domain.poweredOffGrantSigningBytes
import com.vayunmathur.findfamily.network.InboundFix
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.io.encoding.Base64
import kotlin.time.Clock

/** Accuracy beyond which a fix does not move geofence membership. */
internal val GEOFENCE_MAX_ACCURACY_METERS: Double
    get() = NoShowPolicy.NO_SHOW_MAX_ACCURACY_METERS

/** Exit hysteresis multiplier for saved places. */
internal const val WAYPOINT_EXIT_HYSTERESIS: Double = NoShowPolicy.NO_SHOW_EXIT_HYSTERESIS

private const val TAG_INBOUND = "FF-Heartbeat"
private const val TAG_UWB = "FF-Uwb"

/** Sends one UWB envelope to a peer; swappable for tests. */
internal typealias UwbEnvelopeSender =
    suspend (envelope: UwbEnvelope, recipientUserId: Long, recipient: User?) -> Boolean

/**
 * Inbound location, UWB, and powered-off grant pipeline.
 *
 * Enforces sender authentication ([PairAuth]), source & WGS84/accuracy
 * validation ([FixPolicy]), receiver-clock clamping, and per-sender monotonic
 * sequencing ([IngestSequencing]) before persisting to Room immediately and
 * handing off enrichment to [LocationEnricher] off the socket reader coroutine.
 */
internal class LocationInboundPipeline(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repositoryProvider: () -> FindFamilyRepository,
    private val enricher: LocationEnricher,
    private val poweredOffKeysProvider: () -> PoweredOffKeyStore?,
    private val callbacks: EnrichmentCallbacks,
    private val onUwbRequestNotification: (senderName: String, senderId: Long) -> Unit,
) {
    private val repository: FindFamilyRepository get() = repositoryProvider()

    /** Authenticates claimed relay senders via pair IDs and forwards eligible fixes to ingest. */
    suspend fun processIncomingFixes(incoming: List<InboundFix>) {
        if (incoming.isEmpty()) return
        val usersById = repository.getAllUsers().associateByTo(HashMap()) { it.id }
        val eligibleIds =
            usersById.values
                .filter {
                    it.kind == UserKind.PERSON &&
                        (
                            it.requestStatus == RequestStatus.MUTUAL_CONNECTION ||
                                it.requestStatus == RequestStatus.AWAITING_RESPONSE
                        )
                }.mapTo(HashSet()) { it.id }
        val authenticated = ArrayList<LocationValue>(incoming.size)
        val strangerIds = LinkedHashSet<Long>()
        for (fix in incoming) {
            authenticateOneFix(fix, usersById, eligibleIds, authenticated, strangerIds)
        }
        if (strangerIds.isNotEmpty()) {
            Log.dev(TAG_INBOUND, "newUsers to insert=${strangerIds.map { it.toULong() }}")
            val now = Clock.System.now()
            repository.insertUsersIgnore(
                strangerIds.map {
                    User(
                        name = " ",
                        photo = null,
                        locationName = WaypointMembershipPolicy.UNKNOWN_LOCATION,
                        sendingEnabled = false,
                        requestStatus = RequestStatus.AWAITING_REQUEST,
                        lastLocationChangeTime = now,
                        encryptionKey = null,
                        id = it,
                    )
                },
            )
        }
        processIncomingLocations(authenticated)
    }

    /**
     * Validates, time-clamps, sequences, and persists a batch of authenticated
     * (or locally verified crowd-finding) fixes, then enriches asynchronously.
     */
    suspend fun processIncomingLocations(incoming: List<LocationValue>) {
        val knownSource = incoming.filter { it.source != LocationSource.UNKNOWN }
        if (knownSource.size != incoming.size) {
            val dropped =
                incoming
                    .filter { it.source == LocationSource.UNKNOWN }
                    .map { it.userid.toULong() }
                    .distinct()
            Log.status(
                TAG_INBOUND,
                "dropped ${incoming.size - knownSource.size} fix(es) with unrecognised source: $dropped",
            )
        }
        val validFixes =
            knownSource.filter {
                FixPolicy.isAcceptableFix(it.coord.lat, it.coord.lon, it.acc.toDouble())
            }
        if (validFixes.size != knownSource.size) {
            Log.status(
                TAG_INBOUND,
                "dropped ${knownSource.size - validFixes.size} fix(es) outside WGS84 or accuracy gate",
            )
        }
        if (validFixes.isEmpty()) return

        val receiverNow = Clock.System.now()
        val clamped =
            validFixes.map {
                it.copy(reportedAt = PairAuth.clampReportedAt(it.reportedAt, receiverNow))
            }
        val previousLatestByUser = repository.latestLocationsOnce().associateBy { it.userid }
        val accepted = foldPerSenderSequencing(clamped, previousLatestByUser)
        if (accepted.isEmpty()) return

        repository.upsertLocations(accepted)
        Log.dev(TAG_INBOUND, "upsertAll ${accepted.size} locations done")
        scope.launch {
            enricher.enrichBatch(
                repository = repository,
                selfId = Networking.userid,
                acceptedFixes = accepted,
                previousLatestByUser = previousLatestByUser,
                callbacks = callbacks,
            )
        }
    }

    /** Runs enrichment directly (used by tests and callers awaiting completion). */
    suspend fun enrichIncomingLocations(
        locList: List<LocationValue>,
        latestMap: Map<Long, LocationValue>,
    ) {
        enricher.enrichBatch(
            repository = repository,
            selfId = Networking.userid,
            acceptedFixes = locList,
            previousLatestByUser = latestMap,
            callbacks = callbacks,
        )
    }

    /** Routes decrypted UWB envelopes and powered-off recovery grants. */
    suspend fun handleUwbEnvelopes(
        list: List<UwbEnvelope>,
        uwbAvailable: Boolean = UwbSessionManager.isAvailable(context),
        sendUwb: UwbEnvelopeSender = Networking::publishUwbMessage,
    ) {
        if (list.isEmpty()) return
        val users = repository.getAllUsers()
        for (envelope in list) {
            when {
                envelope.kind == UwbEnvelopeKind.POF_GRANT -> acceptPoweredOffGrant(envelope)
                envelope.kind == UwbEnvelopeKind.REQUEST && !uwbAvailable ->
                    declineUnsupportedUwbRequest(envelope, users, sendUwb)
                else -> {
                    UwbInbox.tryEmit(envelope)
                    if (envelope.kind == UwbEnvelopeKind.REQUEST) {
                        val senderId = envelope.sender.toLong()
                        val senderName =
                            users.firstOrNull { it.id == senderId }?.name
                                ?: context.getString(R.string.uwb_unknown_peer_name)
                        onUwbRequestNotification(senderName, senderId)
                    }
                }
            }
        }
    }

    /** Verifies and stores a peer's powered-off recovery grant when valid and newer. */
    suspend fun acceptPoweredOffGrant(envelope: UwbEnvelope) {
        val (store, grant, ownerId) = grantContextOrNull(envelope) ?: return
        if (repository.getUser(ownerId) == null) {
            Log.status(LocationTrackingService.TAG_POWERED_OFF, "recovery grant from unknown sender, ignored")
            return
        }
        val decoded =
            runCatching {
                Triple(
                    Base64.decode(grant.secretB64),
                    Base64.decode(grant.recoveryPrivB64),
                    Base64.decode(grant.sigB64),
                )
            }.getOrNull() ?: return
        val (secret, recoveryPriv, signature) = decoded
        val signed =
            poweredOffGrantSigningBytes(
                owner = ownerId,
                recipient = Networking.userid,
                epoch = grant.epoch,
                secret = secret,
                recoveryPrivate = recoveryPriv,
            )
        if (!Networking.verifyFrom(ownerId, signed, signature)) {
            Log.status(LocationTrackingService.TAG_POWERED_OFF, "recovery grant signature invalid, ignored")
            return
        }
        if (grant.epoch < store.epoch(ownerId)) {
            Log.status(LocationTrackingService.TAG_POWERED_OFF, "ignoring superseded grant (epoch ${grant.epoch})")
            return
        }
        store.save(ownerId, secret, recoveryPriv, grant.epoch)
        Log.status(LocationTrackingService.TAG_POWERED_OFF, "stored recovery keys for peer (epoch ${grant.epoch})")
    }

    private suspend fun authenticateOneFix(
        fix: InboundFix,
        usersById: MutableMap<Long, User>,
        eligibleIds: Set<Long>,
        authenticated: MutableList<LocationValue>,
        strangerIds: MutableSet<Long>,
    ) {
        val loc = fix.location
        val senderId = loc.userid
        if (senderId == Networking.userid) return
        val peer = usersById[senderId]
        if (peer == null || peer.kind != UserKind.PERSON || senderId !in eligibleIds) {
            if (peer == null) {
                strangerIds.add(senderId)
            } else {
                Log.status(
                    TAG_INBOUND,
                    "dropped fix from ineligible sender ${senderId.toULong()} " +
                        "(kind=${peer.kind} status=${peer.requestStatus})",
                )
            }
            return
        }
        when (PairAuth.checkInbound(peer.inboundPairId, fix.pairId)) {
            PairAuth.InboundVerdict.ACCEPT_MATCH,
            PairAuth.InboundVerdict.ACCEPT_LEGACY,
            -> {
                fix.senderPlatform?.let { safeSetPlatform(senderId, it) }
                authenticated.add(loc)
            }
            PairAuth.InboundVerdict.ACCEPT_PIN -> {
                val pinned = fix.pairId ?: return
                safePinInboundPairId(senderId, pinned)
                usersById[senderId] = peer.copy(inboundPairId = pinned)
                fix.senderPlatform?.let { safeSetPlatform(senderId, it) }
                Log.dev(
                    TAG_INBOUND,
                    "pinned inbound pair ID for ${senderId.toULong()} (preview ${PairAuth.logPreview(pinned)})",
                )
                authenticated.add(loc)
            }
            PairAuth.InboundVerdict.DROP_MISMATCH,
            PairAuth.InboundVerdict.DROP_MISSING,
            ->
                Log.status(
                    TAG_INBOUND,
                    "dropped unauthenticated fix claiming ${senderId.toULong()} " +
                        "(pair ${PairAuth.logPreview(
                            fix.pairId,
                        )}, expected ${PairAuth.logPreview(peer.inboundPairId)})",
                )
        }
    }

    private fun foldPerSenderSequencing(
        clamped: List<LocationValue>,
        previousLatestByUser: Map<Long, LocationValue>,
    ): List<LocationValue> {
        val highWater = previousLatestByUser.mapValues { it.value.fixStamp() }.toMutableMap()
        val accepted = ArrayList<LocationValue>(clamped.size)
        val batchLatestIndex = HashMap<Long, Int>()
        var staleDropped = 0
        for (fix in clamped) {
            val stamp = fix.fixStamp()
            val stored = highWater[fix.userid]
            if (IngestSequencing.accepts(stamp, stored)) {
                val batchIndex = batchLatestIndex[fix.userid]
                val sameSecondTie =
                    batchIndex != null &&
                        stored != null &&
                        stamp.reportedAtSec == stored.reportedAtSec &&
                        stamp.measuredAtSec == stored.measuredAtSec
                if (sameSecondTie) {
                    accepted[batchIndex] = fix
                } else {
                    batchLatestIndex[fix.userid] = accepted.size
                    accepted += fix
                }
                highWater[fix.userid] = stamp
            } else {
                staleDropped++
                Log.debug(
                    TAG_INBOUND,
                    "dropped stale fix from ${fix.userid.toULong()} (reportedAtSec=${stamp.reportedAtSec})",
                )
            }
        }
        if (staleDropped > 0) {
            Log.debug(TAG_INBOUND, "dropped $staleDropped stale fix(es) at ingest (per-sender sequencing)")
        }
        return accepted
    }

    @Suppress("TooGenericExceptionCaught")
    private fun declineUnsupportedUwbRequest(
        request: UwbEnvelope,
        users: List<User>,
        sendUwb: UwbEnvelopeSender,
    ) {
        val senderId = request.sender.toLong()
        if (senderId == Networking.userid) return
        val decline =
            UwbEnvelope(
                sessionId = request.sessionId,
                sender = Networking.userid.toULong(),
                senderPlatform = "android",
                kind = UwbEnvelopeKind.CANCEL,
                reason = UwbCancelReason.UNSUPPORTED,
            )
        val peer = users.firstOrNull { it.id == senderId }
        scope.launch {
            val sent =
                try {
                    sendUwb(decline, senderId, peer)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG_UWB, "decline reply to ${senderId.toULong()} threw", e)
                    false
                }
            Log.status(TAG_UWB, "declined Find Nearby request from ${senderId.toULong()} (no UWB), sent=$sent")
        }
    }

    private fun grantContextOrNull(envelope: UwbEnvelope): Triple<PoweredOffKeyStore, PoweredOffGrant, Long>? {
        val store = poweredOffKeysProvider() ?: return null
        val grant = envelope.recovery ?: return null
        val ownerId = envelope.sender.toLong()
        if (ownerId == 0L || ownerId == Networking.userid) return null
        return Triple(store, grant, ownerId)
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun safeSetPlatform(
        userId: Long,
        platform: String,
    ) {
        try {
            repository.setPlatform(userId, platform)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort metadata update.
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun safePinInboundPairId(
        userId: Long,
        pairId: String,
    ) {
        try {
            repository.pinInboundPairId(userId, pairId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Guarded write; logged at auth layer on future mismatch if persist failed.
        }
    }
}

/** Authenticates claimed relay senders and ingests eligible fixes. */
internal suspend fun LocationTrackingService.processIncomingFixes(incoming: List<InboundFix>) {
    inbound.processIncomingFixes(incoming)
}

/** Validates, clamps, sequences, persists, and enriches incoming location fixes. */
internal suspend fun LocationTrackingService.processIncomingLocations(incoming: List<LocationValue>) {
    inbound.processIncomingLocations(incoming)
}

/** Runs location enrichment directly for a batch and prior-latest map. */
internal suspend fun LocationTrackingService.enrichIncomingLocations(
    locList: List<LocationValue>,
    latestMap: Map<Long, LocationValue>,
) {
    inbound.enrichIncomingLocations(locList, latestMap)
}

/** Routes decrypted UWB envelopes and powered-off recovery grants. */
internal suspend fun LocationTrackingService.handleUwbEnvelopes(
    list: List<UwbEnvelope>,
    uwbAvailable: Boolean = UwbSessionManager.isAvailable(this),
    sendUwb: UwbEnvelopeSender = Networking::publishUwbMessage,
) {
    inbound.handleUwbEnvelopes(list, uwbAvailable, sendUwb)
}

/** Verifies and stores a peer's powered-off recovery grant when valid and newer. */
internal suspend fun LocationTrackingService.acceptPoweredOffGrant(envelope: UwbEnvelope) {
    inbound.acceptPoweredOffGrant(envelope)
}
