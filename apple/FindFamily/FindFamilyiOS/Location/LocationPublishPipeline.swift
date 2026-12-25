import Foundation
import OSLog
import FindFamilyLocationCore

private let publishLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "LocationPublish")

/// Outbound publish, self-enrichment, auto-toggle, no-show sweep, and offline outbox coordinator
/// (mirrors Android `LocationPublishPipeline` + adds persisted coalescing retry queue).
@MainActor
final class LocationPublishPipeline {
    static let shared = LocationPublishPipeline()

    private static let outboxDefaultsKey = "ff_pending_location_uploads_v1"
    private static let registrationIntervalSeconds: TimeInterval = 30.0 * 60.0
    private static let historyTrimIntervalSeconds: TimeInterval = 60.0 * 60.0
    private static let historyRetentionSeconds: TimeInterval = 7.0 * 24.0 * 60.0 * 60.0

    private var lastRegistrationAt: Date = .distantPast
    private var lastHistoryTrimAt: Date = .distantPast
    private var lastSavedSelfMeasuredAt: Date?
    private var lastEnrichedSelfFixMonotonic: TimeInterval?

    private init() {}

    // MARK: - Persisted outbox

    func loadPersistedOutbox() -> UploadOutbox {
        guard let data = UserDefaults.standard.data(forKey: Self.outboxDefaultsKey) else {
            return UploadOutbox()
        }
        return UploadOutbox.decodeJSON(data)
    }

    func savePersistedOutbox(_ outbox: UploadOutbox) {
        if outbox.isEmpty {
            UserDefaults.standard.removeObject(forKey: Self.outboxDefaultsKey)
            return
        }
        if let data = try? outbox.encodeJSON() {
            UserDefaults.standard.set(data, forKey: Self.outboxDefaultsKey)
        }
    }

    func clearPersistedOutbox() {
        UserDefaults.standard.removeObject(forKey: Self.outboxDefaultsKey)
        lastSavedSelfMeasuredAt = nil
        lastEnrichedSelfFixMonotonic = nil
    }

    // MARK: - Housekeeping (runs on every heartbeat / BGAppRefresh wake)

    /// Applies due timer & accuracy-aware arrival auto-toggles, checks no-show alerts,
    /// prunes expired temporary links, trims >7-day history, and refreshes PQC registration.
    func runHousekeeping(heldFix: FixCandidate?, now: Date) async -> (users: [User], links: [TemporaryLink]) {
        guard Networking.shared.isReady else { return ([], []) }
        let selfId = Networking.shared.userid

        // 1. Periodic PQC registration self-heal (every 30 min).
        if now.timeIntervalSince(lastRegistrationAt) >= Self.registrationIntervalSeconds {
            lastRegistrationAt = now
            _ = await Networking.shared.ensureUserExists()
        }

        // 2. Delete expired temporary links.
        for link in Database.shared.temporaryLinksSubject.value where link.deleteAt <= now {
            Database.shared.deleteTemporaryLink(link)
        }

        // 3. Apply due timer auto-toggles atomically.
        Database.shared.applyDueAutoToggles(now: now)

        // 4. Apply accuracy-aware arrival auto-toggles (spec section 3).
        if let fix = heldFix {
            let zones = Database.shared.waypointsSubject.value.map { $0.toZone() }
            let insideIds = WaypointMembershipPolicy.insideWaypointIdsForArrival(
                fixLat: fix.latitude,
                fixLon: fix.longitude,
                fixAccuracyMeters: fix.accuracyMeters,
                zones: zones
            )
            if !insideIds.isEmpty {
                Database.shared.applyDueArrivalToggles(insideWaypointIds: insideIds, selfId: selfId)
            }
        }

        // 5. Sweep due no-show alerts (spec section 5).
        checkNoShowAlerts(now: now)

        // 6. Trim location history older than 7 days (throttled to hourly).
        if now.timeIntervalSince(lastHistoryTrimAt) >= Self.historyTrimIntervalSeconds {
            lastHistoryTrimAt = now
            Database.shared.deleteLocationValuesOlderThan(now.addingTimeInterval(-Self.historyRetentionSeconds))
        }

        // 7. HTTP safety-net drain when relay WebSocket is not subscribed.
        if !RelaySocket.shared.isSubscribed {
            if let incoming = await Networking.shared.receiveLocations(), !incoming.isEmpty {
                await LocationInboundPipeline.shared.handleIncomingLocations(incoming)
            }
            if let envelopes = await Networking.shared.receiveUwbMessages(), !envelopes.isEmpty {
                LocationInboundPipeline.shared.handleIncomingUwb(envelopes)
            }
        }

        let activeUsers = Database.shared.usersSubject.value.filter {
            $0.id != selfId && $0.sendingEnabled && $0.requestStatus != .awaitingRequest
        }
        let activeLinks = Database.shared.temporaryLinksSubject.value.filter { $0.deleteAt > now }
        return (activeUsers, activeLinks)
    }

    // MARK: - Self persistence, enrichment, and publish

    /// Persists self fix (deduplicated by measured timestamp), enriches self immediately, and
    /// publishes to every eligible user and temporary link. Returns succeeded keys + failed uploads
    /// so `LocationEngine` can coalesce failures into its `UploadOutbox`.
    func persistEnrichAndPublish(
        fix: FixCandidate,
        battery: Float,
        reportedAt: Date,
        targets: [User],
        links: [TemporaryLink],
        now: Date
    ) async -> (succeeded: [UploadTargetKey], failed: [PendingUpload]) {
        guard Networking.shared.isReady else { return ([], []) }
        let selfId = Networking.shared.userid
        let lv = makeSelfLocationValue(selfId: selfId, fix: fix, battery: battery, reportedAt: reportedAt)

        if lastSavedSelfMeasuredAt != fix.measuredAt {
            Database.shared.insertLocationValue(lv)
            lastSavedSelfMeasuredAt = fix.measuredAt
        }

        await LocationEnricher.shared.enrichSelf(selfId: selfId, fix: lv)
        lastEnrichedSelfFixMonotonic = fix.monotonicSeconds

        var succeeded: [UploadTargetKey] = []
        var failed: [PendingUpload] = []
        let nowEpoch = now.timeIntervalSince1970
        let measMs = Int64((fix.measuredAt.timeIntervalSince1970 * 1000.0).rounded())
        let repMs = Int64((reportedAt.timeIntervalSince1970 * 1000.0).rounded())

        for user in targets {
            let key = UploadTargetKey(recipientId: user.id, isTemporaryLink: false)
            if await Networking.shared.publishLocation(lv, toUser: user) {
                succeeded.append(key)
            } else {
                failed.append(
                    PendingUpload(
                        recipientId: user.id,
                        isTemporaryLink: false,
                        latitude: fix.latitude,
                        longitude: fix.longitude,
                        speed: lv.speed,
                        accuracy: lv.acc,
                        battery: lv.battery,
                        measuredAtEpochMillis: measMs,
                        reportedAtEpochMillis: repMs,
                        source: lv.source,
                        attemptCount: 1,
                        nextRetryEpochSeconds: nowEpoch,
                        enqueuedAtEpochSeconds: nowEpoch
                    )
                )
            }
        }

        for link in links {
            let key = UploadTargetKey(recipientId: link.id, isTemporaryLink: true)
            if await Networking.shared.publishLocation(lv, toLink: link) {
                succeeded.append(key)
            } else {
                failed.append(
                    PendingUpload(
                        recipientId: link.id,
                        isTemporaryLink: true,
                        latitude: fix.latitude,
                        longitude: fix.longitude,
                        speed: lv.speed,
                        accuracy: lv.acc,
                        battery: lv.battery,
                        measuredAtEpochMillis: measMs,
                        reportedAtEpochMillis: repMs,
                        source: lv.source,
                        attemptCount: 1,
                        nextRetryEpochSeconds: nowEpoch,
                        enqueuedAtEpochSeconds: nowEpoch
                    )
                )
            }
        }

        if !failed.isEmpty {
            publishLog.notice("Publish queued \(failed.count) failed target(s) into outbox for backoff retry")
        }
        return (succeeded, failed)
    }

    /// Ensures self is enriched even on idle stationary ticks where outbound publish is deduplicated
    /// (fixes `#1007`: self never stays stuck at `"Unnamed Location"`).
    func maybeEnrichSelfOnIdleTick(fix: FixCandidate, battery: Float, now: Date) async {
        guard Networking.shared.isReady else { return }
        let selfId = Networking.shared.userid
        let selfUser = Database.shared.user(id: selfId)
        let needsEnrich = lastEnrichedSelfFixMonotonic != fix.monotonicSeconds
            || selfUser?.locationName == WaypointMembershipPolicy.unnamedLocation
        guard needsEnrich else { return }
        let lv = makeSelfLocationValue(selfId: selfId, fix: fix, battery: battery, reportedAt: now)
        await LocationEnricher.shared.enrichSelf(selfId: selfId, fix: lv)
        lastEnrichedSelfFixMonotonic = fix.monotonicSeconds
    }

    /// Attempts to deliver one queued `PendingUpload` against the current active user/link roster.
    func retryOutboxItem(_ item: PendingUpload, now: Date) async -> Bool {
        guard Networking.shared.isReady else { return false }
        let selfId = Networking.shared.userid
        let lv = LocationValue(
            id: Int64.random(in: 1...Int64.max),
            userid: selfId,
            coord: Coord(lat: item.latitude, lon: item.longitude),
            speed: item.speed,
            acc: item.accuracy,
            timestamp: Date(timeIntervalSince1970: TimeInterval(item.measuredAtEpochMillis) / 1000.0),
            battery: item.battery,
            source: item.source,
            reportedAt: Date(timeIntervalSince1970: TimeInterval(item.reportedAtEpochMillis) / 1000.0)
        )
        if item.isTemporaryLink {
            guard let link = Database.shared.temporaryLinksSubject.value.first(where: {
                $0.id == item.recipientId && $0.deleteAt > now
            }) else {
                // Link expired or deleted: treat as resolved so outbox removes it.
                return true
            }
            return await Networking.shared.publishLocation(lv, toLink: link)
        } else {
            guard let user = Database.shared.user(id: item.recipientId),
                  user.sendingEnabled,
                  user.requestStatus != .awaitingRequest else {
                // Sharing disabled or user removed: treat as resolved.
                return true
            }
            return await Networking.shared.publishLocation(lv, toUser: user)
        }
    }

    // MARK: - Helpers

    private func makeSelfLocationValue(
        selfId: Int64,
        fix: FixCandidate,
        battery: Float,
        reportedAt: Date
    ) -> LocationValue {
        let speed = Float(fix.speedMetersPerSecond.flatMap { $0.isFinite ? max(0, $0) : nil } ?? 0)
        return LocationValue(
            id: Int64.random(in: 1...Int64.max),
            userid: selfId,
            coord: Coord(lat: fix.latitude, lon: fix.longitude),
            speed: speed,
            acc: Float(max(0, fix.accuracyMeters)),
            timestamp: fix.measuredAt,
            battery: battery,
            source: "LIVE",
            reportedAt: reportedAt
        )
    }

    private func checkNoShowAlerts(now: Date) {
        for alert in Database.shared.noShowAlertsSubject.value {
            let fix = Database.shared.latestLocationsSubject.value[alert.watchedUserId]
            let wp = alert.waypointId.flatMap { id in
                Database.shared.waypointsSubject.value.first { $0.id == id }
            }
            guard NoShowPolicy.shouldFire(
                alert,
                now: now,
                arrived: NoShowPolicy.hasArrived(alert, fix: fix, waypoint: wp)
            ) else {
                continue
            }
            let name = Database.shared.user(id: alert.watchedUserId)?.name ?? "Someone"
            let place = wp?.name ?? "their destination"
            NotificationsUtil.send(
                title: "No-show alert",
                body: "\(name) hasn't arrived at \(place) yet.",
                category: "NOSHOW"
            )
            if alert.oneShot {
                Database.shared.deleteNoShowAlert(id: alert.id)
            } else {
                var updated = alert
                updated.fired = true
                Database.shared.upsertNoShowAlert(updated)
            }
        }
    }
}
