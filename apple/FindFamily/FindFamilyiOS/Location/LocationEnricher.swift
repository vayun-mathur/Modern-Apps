import Foundation
import CoreLocation
import MapKit
import OSLog
import FindFamilyLocationCore

private let enrichLog = Logger(subsystem: "cc.findfamily.ios.swift", category: "LocationEnricher")

private struct GeocodedPlace {
    let lat: Double
    let lon: Double
    let label: String
}

/// First-class, serialized place-enrichment engine shared by self updates, inbound peer batches,
/// and saved-place (waypoint) CRUD reconciliation (mirrors Android `LocationEnricher`, fixes `#1007`).
///
/// Guarantees:
/// - All writes to `User.locationName` / `User.lastWaypointId` are serialized FIFO so concurrent
///   heartbeats, live relay pushes, and UI waypoint edits never clobber one another.
/// - Self is enriched immediately on every new fix/heartbeat (never stuck at `"Unnamed Location"`
///   waiting for a peer fix).
/// - Outside-waypoint reverse geocoding is throttled by `WaypointMembershipPolicy.geocodeReuseRadiusMeters`
///   (50 m) so stationary users do not repeatedly hit Apple's rate-limited geocoder.
/// - Waypoint create/rename/move/resize/delete silently reconciles every user's place label and
///   preserves dwell time on rename without firing spurious entry/exit notifications.
@MainActor
final class LocationEnricher {
    static let shared = LocationEnricher()

    private var lastGeocodedByUser: [Int64: GeocodedPlace] = [:]
    private var tailTask: Task<Void, Never>?

    private init() {}

    /// Enriches the self user row from its current fix (never fires alerts).
    func enrichSelf(selfId: Int64, fix: LocationValue) async {
        await enqueueSerialized { [weak self] in
            guard let self else { return }
            guard let selfUser = Database.shared.user(id: selfId) else { return }
            let zones = Database.shared.waypointsSubject.value.map { $0.toZone() }
            await self.applyEnrichment(
                user: selfUser,
                fix: fix,
                previousFix: nil,
                zones: zones,
                isSelf: true,
                notifyTransitions: false
            )
        }
    }

    /// Enriches every user affected by an inbound peer batch (and refreshes self when present).
    func enrichBatch(
        selfId: Int64,
        acceptedFixes: [LocationValue],
        previousLatestByUser: [Int64: LocationValue]
    ) async {
        await enqueueSerialized { [weak self] in
            guard let self else { return }
            let users = Database.shared.usersSubject.value
            let zones = Database.shared.waypointsSubject.value.map { $0.toZone() }
            for user in users {
                let isSelf = selfId != 0 && user.id == selfId
                guard let fix = Self.selectBatchFix(
                    userId: user.id,
                    isSelf: isSelf,
                    acceptedFixes: acceptedFixes,
                    previousLatestByUser: previousLatestByUser
                ) else {
                    continue
                }
                await self.applyEnrichment(
                    user: user,
                    fix: fix,
                    previousFix: previousLatestByUser[user.id],
                    zones: zones,
                    isSelf: isSelf,
                    notifyTransitions: true
                )
            }
        }
    }

    /// Silently re-evaluates every user's `locationName` and `lastWaypointId` against current
    /// saved places (e.g. after creating, renaming, moving, resizing, or deleting a waypoint).
    /// Never fires entry/exit or low-battery notifications.
    func reconcileAllUsers(deletedWaypointName: String? = nil) async {
        await enqueueSerialized { [weak self] in
            guard let self else { return }
            let users = Database.shared.usersSubject.value
            let zones = Database.shared.waypointsSubject.value.map { $0.toZone() }
            let latestByUser = Database.shared.latestLocationsSubject.value
            for user in users {
                if let fix = latestByUser[user.id] {
                    await self.applyEnrichment(
                        user: user,
                        fix: fix,
                        previousFix: nil,
                        zones: zones,
                        isSelf: true,
                        notifyTransitions: false
                    )
                } else if let deletedName = deletedWaypointName,
                          user.lastWaypointId == nil,
                          user.locationName == deletedName
                {
                    Database.shared.updateLocationMeta(
                        id: user.id,
                        locationName: WaypointMembershipPolicy.unknownLocation,
                        lastWaypointId: nil,
                        lastLocationChangeTime: user.lastLocationChangeTime
                    )
                }
            }
        }
    }

    /// Fire-and-forget convenience for UI call sites (serialized behind any in-flight enrichment).
    func reconcileAllUsersAsync(deletedWaypointName: String? = nil) {
        Task { @MainActor [weak self] in
            await self?.reconcileAllUsers(deletedWaypointName: deletedWaypointName)
        }
    }

    // MARK: - Serialized queue

    private func enqueueSerialized(_ work: @escaping @MainActor () async -> Void) async {
        let previous = tailTask
        let next = Task { @MainActor in
            await previous?.value
            await work()
        }
        tailTask = next
        await next.value
    }

    // MARK: - Enrichment core

    private func applyEnrichment(
        user: User,
        fix: LocationValue,
        previousFix: LocationValue?,
        zones: [WaypointZone],
        isSelf: Bool,
        notifyTransitions: Bool
    ) async {
        if notifyTransitions && WaypointMembershipPolicy.shouldNotifyLowBattery(
            isSelf: isSelf,
            isNetworkSighting: fix.source == "NETWORK_SIGHTING",
            currentBattery: fix.battery,
            previousBattery: previousFix?.battery
        ) {
            NotificationsUtil.send(
                title: Strings.notifBatteryLowTitle,
                body: Strings.notifBatteryLowBody(user.name, Int(fix.battery.rounded())),
                category: "BATTERY_LOW"
            )
        }

        let resolution = WaypointMembershipPolicy.resolveWaypoint(
            previousWaypointId: user.lastWaypointId,
            fixLat: fix.coord.lat,
            fixLon: fix.coord.lon,
            fixAccuracyMeters: Double(fix.acc),
            zones: zones
        )
        let displayName = await resolveDisplayName(
            user: user,
            fix: fix,
            resolvedWaypointName: resolution.waypointName
        )

        if resolution.waypointId != user.lastWaypointId || displayName != user.locationName {
            let changeEpoch = WaypointMembershipPolicy.nextLocationChangeEpochSec(
                LocationChangeTimeInput(
                    previousWaypointId: user.lastWaypointId,
                    currentWaypointId: resolution.waypointId,
                    previousLocationName: user.locationName,
                    newLocationName: displayName,
                    previousChangeEpochSec: Int64(user.lastLocationChangeTime.timeIntervalSince1970),
                    fixTimestampEpochSec: Int64(fix.timestamp.timeIntervalSince1970)
                )
            )
            Database.shared.updateLocationMeta(
                id: user.id,
                locationName: displayName,
                lastWaypointId: resolution.waypointId,
                lastLocationChangeTime: Date(timeIntervalSince1970: TimeInterval(changeEpoch))
            )
        }

        let previousName = user.lastWaypointId.flatMap { pid in zones.first { $0.id == pid }?.name }
            ?? user.locationName
        let event = WaypointMembershipPolicy.entryExitEvent(
            EntryExitInput(
                isSelf: isSelf,
                previousWaypointId: user.lastWaypointId,
                currentWaypointId: resolution.waypointId,
                currentWaypointName: resolution.waypointName ?? displayName,
                previousWaypointName: previousName,
                notifyTransitions: notifyTransitions
            )
        )
        switch event {
        case .entered(let name):
            NotificationsUtil.send(
                title: Strings.notifWaypointEnterTitle,
                body: Strings.notifWaypointEnterBody(user.name, name),
                category: "WAYPOINT_ENTER_EXIT"
            )
        case .exited(let name):
            NotificationsUtil.send(
                title: Strings.notifWaypointExitTitle,
                body: Strings.notifWaypointExitBody(user.name, name),
                category: "WAYPOINT_ENTER_EXIT"
            )
        case .none:
            break
        }
    }

    private func resolveDisplayName(
        user: User,
        fix: LocationValue,
        resolvedWaypointName: String?
    ) async -> String {
        if let wpName = resolvedWaypointName {
            lastGeocodedByUser.removeValue(forKey: user.id)
            return wpName
        }

        let cached = lastGeocodedByUser[user.id]
        let needsGeocode = WaypointMembershipPolicy.shouldGeocode(
            GeocodeCheckInput(
                resolvedWaypointName: nil,
                currentLocationName: user.locationName,
                lastGeocodedLat: cached?.lat,
                lastGeocodedLon: cached?.lon,
                fixLat: fix.coord.lat,
                fixLon: fix.coord.lon
            )
        )
        if !needsGeocode {
            return cached?.label ?? user.locationName
        }

        if let fetched = await reverseGeocode(lat: fix.coord.lat, lon: fix.coord.lon),
           !fetched.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        {
            lastGeocodedByUser[user.id] = GeocodedPlace(lat: fix.coord.lat, lon: fix.coord.lon, label: fetched)
            return fetched
        }

        lastGeocodedByUser.removeValue(forKey: user.id)
        if user.lastWaypointId != nil
            || user.locationName.isEmpty
            || user.locationName == WaypointMembershipPolicy.unnamedLocation
        {
            return WaypointMembershipPolicy.unknownLocation
        }
        return user.locationName
    }

    private func reverseGeocode(lat: Double, lon: Double) async -> String? {
        guard FixPolicy.isValidCoordinate(lat: lat, lon: lon) else { return nil }
        let location = CLLocation(latitude: lat, longitude: lon)
        if #available(iOS 26.0, *) {
            do {
                guard let request = MKReverseGeocodingRequest(location: location) else { return nil }
                let items = try await request.mapItems
                if let item = items.first {
                    if let name = item.name, !name.isEmpty { return name }
                    if let short = item.address?.shortAddress, !short.isEmpty { return short }
                    if let city = item.addressRepresentations?.cityName, !city.isEmpty { return city }
                }
                return nil
            } catch {
                enrichLog.debug("MKReverseGeocodingRequest failed: \(error.localizedDescription)")
                return nil
            }
        } else {
            return await legacyReverseGeocode(location)
        }
    }

    @available(iOS, deprecated: 26.0)
    private func legacyReverseGeocode(_ location: CLLocation) async -> String? {
        let geocoder = CLGeocoder()
        do {
            let placemarks = try await geocoder.reverseGeocodeLocation(location)
            if let p = placemarks.first {
                return [p.name, p.thoroughfare, p.locality]
                    .compactMap { $0 }
                    .first { !$0.isEmpty }
            }
            return nil
        } catch {
            enrichLog.debug("CLGeocoder failed: \(error.localizedDescription)")
            return nil
        }
    }

    private static func selectBatchFix(
        userId: Int64,
        isSelf: Bool,
        acceptedFixes: [LocationValue],
        previousLatestByUser: [Int64: LocationValue]
    ) -> LocationValue? {
        let fromBatch = acceptedFixes
            .filter { $0.userid == userId }
            .max { $0.fixStamp() < $1.fixStamp() }
        return fromBatch ?? (isSelf ? previousLatestByUser[userId] : nil)
    }
}

extension Waypoint {
    func toZone() -> WaypointZone {
        WaypointZone(
            id: id,
            name: name,
            latitude: coord.lat,
            longitude: coord.lon,
            rangeMeters: range
        )
    }
}

extension LocationValue {
    func fixStamp() -> IngestSequencing.FixStamp {
        let rep = reportedAt ?? timestamp
        return IngestSequencing.FixStamp(
            reportedAtSec: Int64(rep.timeIntervalSince1970),
            measuredAtSec: Int64(timestamp.timeIntervalSince1970),
            payloadHash: IngestSequencing.payloadHash(
                lat: coord.lat,
                lon: coord.lon,
                speed: speed,
                acc: acc,
                battery: battery,
                sourceName: source
            )
        )
    }
}
