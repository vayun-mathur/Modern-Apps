package com.vayunmathur.findfamily.platform

import android.content.Context
import android.location.Location
import android.os.SystemClock
import com.vayunmathur.findfamily.R
import com.vayunmathur.findfamily.data.Coord
import com.vayunmathur.findfamily.data.DirectBootStore
import com.vayunmathur.findfamily.data.FindFamilyRepository
import com.vayunmathur.findfamily.data.LocationValue
import com.vayunmathur.findfamily.data.OwnFixStamps
import com.vayunmathur.findfamily.data.RequestStatus
import com.vayunmathur.findfamily.data.TemporaryLink
import com.vayunmathur.findfamily.data.User
import com.vayunmathur.findfamily.domain.FixPolicy
import com.vayunmathur.findfamily.domain.PublishCadencePolicy
import com.vayunmathur.findfamily.domain.PublishCheckInput
import com.vayunmathur.findfamily.domain.PublishedSnapshot
import com.vayunmathur.findfamily.domain.WaypointMembershipPolicy
import com.vayunmathur.findfamily.network.Networking
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant

private const val TAG_PUBLISH = "FF-Heartbeat"

/**
 * Outbound location publish, self-enrichment, auto-toggle, and direct-boot
 * mirror coordinator.
 *
 * Uses [PublishCadencePolicy] to avoid inserting duplicate Room rows and
 * running PQC encryptions on idle stationary ticks, while guaranteeing that:
 * - timer and arrival auto-toggles are evaluated on every tick,
 * - self's `locationName` / `lastWaypointId` is always enriched whenever self
 *   has a fix (never stuck at `"Unnamed Location"` waiting for a peer fix),
 * - fresh fixes, forced checks, battery changes, and newly added recipients
 *   publish immediately.
 */
internal class LocationPublishPipeline(
    private val context: Context,
    private val repositoryProvider: () -> FindFamilyRepository,
    private val engine: LocationAcquisitionEngine,
    private val enricher: LocationEnricher,
) {
    private val repository: FindFamilyRepository get() = repositoryProvider()

    @Volatile
    var publishRoster: List<DirectBootStore.Target> = emptyList()

    private var lastPublished: PublishedSnapshot? = null
    private var lastDirectBootPublished: PublishedSnapshot? = null
    private var lastEnrichedSelfFixElapsedNanos: Long? = null
    var lastSeededMirror: String? = null

    /**
     * Runs one unlocked heartbeat pass: ensures self user exists, applies due
     * timer & arrival auto-toggles, cleans expired links, enriches self, and
     * persists + publishes when [PublishCadencePolicy.shouldPublish] says due
     * (or unconditionally when [force] is true). Broad catch is deliberate so
     * one failing DAO/crypto/network call never terminates the service loop.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun syncUnlocked(force: Boolean = true) {
        val location = engine.lastKnownLocation
        if (location == null) {
            Log.debug(TAG_PUBLISH, "syncUnlocked: no lastKnownLocation yet")
            return
        }
        val selfId = Networking.userid
        if (selfId == 0L) {
            Log.debug(TAG_PUBLISH, "syncUnlocked: userid==0, not initialized yet")
            return
        }
        try {
            syncUnlockedOnce(selfId, location, force)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG_PUBLISH, "syncUnlocked failed", e)
        }
    }

    private suspend fun syncUnlockedOnce(
        selfId: Long,
        location: Location,
        force: Boolean,
    ) {
        val currentUsers = repository.getAllUsers()
        val currentLinks = repository.temporaryLinkStore.getAll()
        val now = Clock.System.now()
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val battery = engine.batteryPercent()

        ensureSelfUser(selfId, currentUsers, now)
        var users = applyTimerAutoToggles(currentUsers, now)
        users = applyArrivalAutoToggles(users, location)

        val sharingOut = LocationServiceController.isGlobalSharingEnabled(context)
        val publishTargets =
            if (sharingOut) users.filter { it.id != selfId && it.sendingEnabled } else emptyList()
        val activeLinks =
            if (sharingOut) currentLinks.filter { now < it.deleteAt } else emptyList()
        deleteExpiredLinks(currentLinks, now)

        val targetIds =
            buildSet {
                publishTargets.forEach { add(it.id) }
                activeLinks.forEach { add(it.id) }
            }
        val check =
            PublishCheckInput(
                fixElapsedNanos = location.elapsedRealtimeNanos,
                battery = battery,
                targetIds = targetIds,
                nowElapsedMs = nowElapsedMs,
                last = lastPublished,
                isMoving = engine.isMoving,
                force = force,
            )
        if (PublishCadencePolicy.shouldPublish(check)) {
            persistEnrichAndPublish(
                selfId = selfId,
                location = location,
                battery = battery,
                now = now,
                nowElapsedMs = nowElapsedMs,
                publishTargets = publishTargets,
                activeLinks = activeLinks,
                targetIds = targetIds,
                sharingOut = sharingOut,
            )
        } else {
            maybeEnrichSelfOnIdleTick(selfId, users, location, battery, now)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun persistEnrichAndPublish(
        selfId: Long,
        location: Location,
        battery: Float,
        now: Instant,
        nowElapsedMs: Long,
        publishTargets: List<User>,
        activeLinks: List<TemporaryLink>,
        targetIds: Set<Long>,
        sharingOut: Boolean,
    ) {
        val lv = buildSelfLocationValue(selfId, location, battery, now, OwnFixStamps.next(context))
        repository.upsertLocation(lv)
        enricher.enrichSelf(repository, selfId, lv)
        lastEnrichedSelfFixElapsedNanos = location.elapsedRealtimeNanos
        publishToTargets(lv, publishTargets, activeLinks, sharingOut)
        lastPublished =
            PublishedSnapshot(
                fixElapsedNanos = location.elapsedRealtimeNanos,
                battery = battery,
                targetIds = targetIds,
                publishedAtElapsedMs = nowElapsedMs,
            )
    }

    /**
     * Pre-unlock publish pass using device-protected [targets] (no Room access).
     * Broad catch is deliberate so one peer failure does not abort the loop.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun publishDirectBoot(
        targets: List<DirectBootStore.Target>,
        force: Boolean = true,
    ) {
        val location =
            engine.lastKnownLocation ?: run {
                Log.debug(LocationTrackingService.TAG_DIRECT_BOOT, "no fix yet")
                return
            }
        if (targets.isEmpty()) return
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val battery = engine.batteryPercent()
        val targetIds = targets.mapTo(HashSet(targets.size)) { it.id }
        val due =
            PublishCadencePolicy.shouldPublish(
                PublishCheckInput(
                    fixElapsedNanos = location.elapsedRealtimeNanos,
                    battery = battery,
                    targetIds = targetIds,
                    nowElapsedMs = nowElapsedMs,
                    last = lastDirectBootPublished,
                    isMoving = engine.isMoving,
                    force = force,
                ),
            )
        if (!due) return

        val now = Clock.System.now()
        val lv =
            buildSelfLocationValue(
                selfId = Networking.userid,
                location = location,
                battery = battery,
                now = now,
                reportedAt = OwnFixStamps.next(context),
            )
        Log.dev(
            LocationTrackingService.TAG_DIRECT_BOOT,
            "publishing ${location.latitude},${location.longitude} acc=${location.accuracy} to ${targets.size} peer(s)",
        )
        for (target in targets) {
            try {
                Networking.publishLocation(lv, target.id, target.bundle, target.pairId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(
                    LocationTrackingService.TAG_DIRECT_BOOT,
                    "publish to ${target.id.toULong()} failed",
                    e,
                )
            }
        }
        lastDirectBootPublished =
            PublishedSnapshot(
                fixElapsedNanos = location.elapsedRealtimeNanos,
                battery = battery,
                targetIds = targetIds,
                publishedAtElapsedMs = nowElapsedMs,
            )
    }

    /**
     * Mirrors identity, user switches, and sharing roster into device-protected
     * storage so the next reboot can report before first unlock. Deduplicated
     * by signature so unchanged ticks do no disk writes.
     */
    suspend fun seedDirectBootMirror() {
        val sharingOut = LocationServiceController.isGlobalSharingEnabled(context)
        val trackingEnabled = LocationServiceController.isTrackingEnabled(context)
        val targets =
            repository
                .getAllUsers()
                .filter { it.id != Networking.userid && it.sendingEnabled }
                .mapNotNull { u -> u.pqcEncryptionKey?.let { DirectBootStore.Target(u.id, it, u.outboundPairId) } }
        val targetSignature = targets.joinToString(",") { "${it.id}:${it.bundle.length}:${it.pairId?.take(4)}" }
        val signature = "$sharingOut|$trackingEnabled|$targetSignature"
        publishRoster = if (sharingOut) targets else emptyList()
        if (signature == lastSeededMirror) return
        DirectBootStore.seed(
            context,
            targets,
            trackingEnabled = trackingEnabled,
            globalSharingEnabled = sharingOut,
        )
        lastSeededMirror = signature
        Log.status(
            LocationTrackingService.TAG_DIRECT_BOOT,
            "mirror seeded: ${targets.size} target(s) sharing=$sharingOut tracking=$trackingEnabled",
        )
    }

    /**
     * True when a publish right now would reach someone (global sharing on and
     * at least one peer with `sendingEnabled` or one live temporary link).
     */
    suspend fun isSharingOut(directBootActive: Boolean): Boolean {
        if (directBootActive) return publishRoster.isNotEmpty()
        if (!LocationServiceController.isGlobalSharingEnabled(context)) return false
        val selfId = Networking.userid
        if (repository.getAllUsers().any { it.id != selfId && it.sendingEnabled }) return true
        val now = Clock.System.now()
        return repository.temporaryLinkStore.getAll().any { now < it.deleteAt }
    }

    private fun buildSelfLocationValue(
        selfId: Long,
        location: Location,
        battery: Float,
        now: Instant,
        reportedAt: Instant,
    ): LocationValue =
        LocationValue(
            userid = selfId,
            coord = Coord(location.latitude, location.longitude),
            speed = if (location.hasSpeed()) location.speed else 0f,
            acc = location.accuracy,
            timestamp =
                FixPolicy.measuredAt(
                    fixElapsedNanos = location.elapsedRealtimeNanos,
                    nowElapsedNanos = SystemClock.elapsedRealtimeNanos(),
                    wallNow = now,
                ),
            battery = battery,
            reportedAt = reportedAt,
        )

    private suspend fun ensureSelfUser(
        selfId: Long,
        currentUsers: List<User>,
        now: Instant,
    ) {
        if (currentUsers.none { it.id == selfId }) {
            Log.debug(TAG_PUBLISH, "self not in user DB, inserting me")
            repository.upsertUser(
                User(
                    name = context.getString(R.string.me_label),
                    photo = null,
                    locationName = WaypointMembershipPolicy.UNNAMED_LOCATION,
                    sendingEnabled = true,
                    requestStatus = RequestStatus.MUTUAL_CONNECTION,
                    lastLocationChangeTime = now,
                    encryptionKey = null,
                    id = selfId,
                ),
            )
        }
    }

    private suspend fun maybeEnrichSelfOnIdleTick(
        selfId: Long,
        users: List<User>,
        location: Location,
        battery: Float,
        now: Instant,
    ) {
        val selfUser = users.firstOrNull { it.id == selfId } ?: repository.getUser(selfId)
        val needsEnrich =
            lastEnrichedSelfFixElapsedNanos != location.elapsedRealtimeNanos ||
                selfUser?.locationName == WaypointMembershipPolicy.UNNAMED_LOCATION
        if (!needsEnrich) return
        val snapshot = buildSelfLocationValue(selfId, location, battery, now, reportedAt = now)
        enricher.enrichSelf(repository, selfId, snapshot)
        lastEnrichedSelfFixElapsedNanos = location.elapsedRealtimeNanos
    }

    // Broad catch is deliberate: auto-toggle DAO failures must not kill the heartbeat tick.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun applyTimerAutoToggles(
        currentUsers: List<User>,
        now: Instant,
    ): List<User> =
        try {
            val flipped = repository.applyDueAutoToggles(now.epochSeconds)
            if (flipped > 0) {
                Log.dev(TAG_PUBLISH, "auto-toggle flipped $flipped user(s), reloading sharing state")
                repository.getAllUsers()
            } else {
                currentUsers
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG_PUBLISH, "auto-toggle apply failed", e)
            currentUsers
        }

    // Broad catch is deliberate: waypoint DAO failures must not kill the heartbeat tick.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun applyArrivalAutoToggles(
        users: List<User>,
        location: Location,
    ): List<User> =
        try {
            val zones = repository.waypointStore.getAll().toZones()
            val insideIds =
                WaypointMembershipPolicy.insideWaypointIdsForArrival(
                    fixLat = location.latitude,
                    fixLon = location.longitude,
                    fixAccuracyMeters = location.accuracy.toDouble(),
                    zones = zones,
                )
            if (insideIds.isNotEmpty()) {
                val flipped = repository.applyDueArrivalToggles(insideIds)
                if (flipped > 0) {
                    Log.dev(TAG_PUBLISH, "arrival auto-toggle flipped $flipped user(s), reloading")
                    return repository.getAllUsers()
                }
            }
            users
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG_PUBLISH, "arrival auto-toggle apply failed", e)
            users
        }

    // Broad catch is deliberate: one peer publish failure must not block the remaining recipients.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun publishToTargets(
        locationValue: LocationValue,
        publishTargets: List<User>,
        activeLinks: List<TemporaryLink>,
        sharingOut: Boolean,
    ) {
        Log.dev(
            TAG_PUBLISH,
            "publish globalSharing=$sharingOut targets=${publishTargets.size} links=${activeLinks.size}",
        )
        for (target in publishTargets) {
            try {
                Networking.publishLocation(locationValue, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG_PUBLISH, "publish to ${target.id.toULong()} threw", e)
            }
        }
        for (link in activeLinks) {
            try {
                Networking.publishLocation(locationValue, link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG_PUBLISH, "publish to link ${link.id} threw", e)
            }
        }
    }

    // Broad catch is deliberate: cleanup of one expired link must not fail the heartbeat.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun deleteExpiredLinks(
        links: List<TemporaryLink>,
        now: Instant,
    ) {
        for (link in links) {
            if (now >= link.deleteAt) {
                try {
                    repository.temporaryLinkStore.delete(link)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG_PUBLISH, "expired link delete failed for ${link.id}", e)
                }
            }
        }
    }
}

/** Derives when [location] was actually measured using the monotonic clock. */
internal fun fixMeasuredAt(
    location: Location,
    now: Instant,
): Instant =
    FixPolicy.measuredAt(
        fixElapsedNanos = location.elapsedRealtimeNanos,
        nowElapsedNanos = SystemClock.elapsedRealtimeNanos(),
        wallNow = now,
    )

/** Forces one unlocked heartbeat sync (persist + self-enrichment + auto-toggles + publish). */
internal suspend fun LocationTrackingService.syncHeartbeat() {
    publisher.syncUnlocked(force = true)
}

/** Seeds the device-protected Direct Boot mirror when the roster or switches changed. */
internal suspend fun LocationTrackingService.seedDirectBootMirror() {
    publisher.seedDirectBootMirror()
}
