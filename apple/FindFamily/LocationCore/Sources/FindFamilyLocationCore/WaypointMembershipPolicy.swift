import Foundation

/// Pure geometry and label of one saved place (waypoint).
public struct WaypointZone: Sendable, Equatable {
    public let id: Int64
    public let name: String
    public let latitude: Double
    public let longitude: Double
    public let rangeMeters: Double

    public init(id: Int64, name: String, latitude: Double, longitude: Double, rangeMeters: Double) {
        self.id = id
        self.name = name
        self.latitude = latitude
        self.longitude = longitude
        self.rangeMeters = rangeMeters
    }
}

/// Result of evaluating a fix against all saved places.
public struct MembershipResolution: Sendable, Equatable {
    public let waypointId: Int64?
    public let waypointName: String?

    public init(waypointId: Int64?, waypointName: String?) {
        self.waypointId = waypointId
        self.waypointName = waypointName
    }
}

/// Pure decision for whether a peer location update should fire an arrival/departure notification.
public enum EntryExitEvent: Sendable, Equatable {
    case none
    case entered(String)
    case exited(String)
}

/// Inputs to `WaypointMembershipPolicy.shouldGeocode(_:)`.
public struct GeocodeCheckInput: Sendable, Equatable {
    public let resolvedWaypointName: String?
    public let currentLocationName: String
    public let lastGeocodedLat: Double?
    public let lastGeocodedLon: Double?
    public let fixLat: Double
    public let fixLon: Double

    public init(
        resolvedWaypointName: String?,
        currentLocationName: String,
        lastGeocodedLat: Double?,
        lastGeocodedLon: Double?,
        fixLat: Double,
        fixLon: Double
    ) {
        self.resolvedWaypointName = resolvedWaypointName
        self.currentLocationName = currentLocationName
        self.lastGeocodedLat = lastGeocodedLat
        self.lastGeocodedLon = lastGeocodedLon
        self.fixLat = fixLat
        self.fixLon = fixLon
    }
}

/// Inputs to `WaypointMembershipPolicy.entryExitEvent(_:)`.
public struct EntryExitInput: Sendable, Equatable {
    public let isSelf: Bool
    public let previousWaypointId: Int64?
    public let currentWaypointId: Int64?
    public let currentWaypointName: String?
    public let previousWaypointName: String?
    public let notifyTransitions: Bool

    public init(
        isSelf: Bool,
        previousWaypointId: Int64?,
        currentWaypointId: Int64?,
        currentWaypointName: String?,
        previousWaypointName: String?,
        notifyTransitions: Bool
    ) {
        self.isSelf = isSelf
        self.previousWaypointId = previousWaypointId
        self.currentWaypointId = currentWaypointId
        self.currentWaypointName = currentWaypointName
        self.previousWaypointName = previousWaypointName
        self.notifyTransitions = notifyTransitions
    }
}

/// Inputs to `WaypointMembershipPolicy.nextLocationChangeEpochSec(_:)`.
public struct LocationChangeTimeInput: Sendable, Equatable {
    public let previousWaypointId: Int64?
    public let currentWaypointId: Int64?
    public let previousLocationName: String
    public let newLocationName: String
    public let previousChangeEpochSec: Int64
    public let fixTimestampEpochSec: Int64

    public init(
        previousWaypointId: Int64?,
        currentWaypointId: Int64?,
        previousLocationName: String,
        newLocationName: String,
        previousChangeEpochSec: Int64,
        fixTimestampEpochSec: Int64
    ) {
        self.previousWaypointId = previousWaypointId
        self.currentWaypointId = currentWaypointId
        self.previousLocationName = previousLocationName
        self.newLocationName = newLocationName
        self.previousChangeEpochSec = previousChangeEpochSec
        self.fixTimestampEpochSec = fixTimestampEpochSec
    }
}

/// Pure policy for saved-place membership, specificity tie-breaking, 1.2x exit hysteresis,
/// geocode reuse throttling, arrival auto-toggles, and entry/exit + low-battery alerts.
///
/// Exact parity with Android `WaypointMembershipPolicy` (`57641ef42`) and `docs/specs/findfamily-spec.md`.
public enum WaypointMembershipPolicy {
    public static let unnamedLocation = "Unnamed Location"
    public static let unknownLocation = "Unknown Location"
    public static let lowBatteryThreshold: Float = 15.0
    public static let fullBattery: Float = 100.0
    public static let geocodeReuseRadiusMeters: Double = 50.0
    public static let exitHysteresis: Double = 1.2
    public static let maxAccuracyMeters: Double = FixPolicy.maxFixAccuracyMeters

    /// Enter semantics: whole error circle must fit inside `rangeMeters` (`dist + acc < range`).
    public static func isEnterInside(
        distanceMeters: Double,
        accuracyMeters: Double,
        rangeMeters: Double
    ) -> Bool {
        distanceMeters + accuracyMeters < rangeMeters
    }

    /// Exit semantics: stays inside while any part of the error circle overlaps `1.2 * range`.
    public static func isStillInside(
        distanceMeters: Double,
        accuracyMeters: Double,
        rangeMeters: Double
    ) -> Bool {
        distanceMeters - accuracyMeters < rangeMeters * exitHysteresis
    }

    /// Resolves which saved place (if any) a fix belongs to, honouring the 100 m accuracy gate,
    /// overlapping-zone specificity (smallest radius, then nearest centre, then id), and 1.2x exit hysteresis.
    public static func resolveWaypoint(
        previousWaypointId: Int64?,
        fixLat: Double,
        fixLon: Double,
        fixAccuracyMeters: Double,
        zones: [WaypointZone]
    ) -> MembershipResolution {
        let previousZone = previousWaypointId.flatMap { id in zones.first { $0.id == id } }
        guard FixPolicy.isUsableAccuracy(fixAccuracyMeters),
              FixPolicy.isValidCoordinate(lat: fixLat, lon: fixLon) else {
            return MembershipResolution(waypointId: previousZone?.id, waypointName: previousZone?.name)
        }

        let candidates: [(zone: WaypointZone, distance: Double)] = zones.compactMap { zone in
            guard zone.rangeMeters.isFinite, zone.rangeMeters > 0 else { return nil }
            let dist = FixPolicy.haversineMeters(
                lat1: fixLat, lon1: fixLon, lat2: zone.latitude, lon2: zone.longitude
            )
            return isEnterInside(distanceMeters: dist, accuracyMeters: fixAccuracyMeters, rangeMeters: zone.rangeMeters)
                ? (zone, dist)
                : nil
        }

        if let entered = candidates.min(by: { lhs, rhs in
            if lhs.zone.rangeMeters != rhs.zone.rangeMeters {
                return lhs.zone.rangeMeters < rhs.zone.rangeMeters
            }
            if lhs.distance != rhs.distance {
                return lhs.distance < rhs.distance
            }
            return lhs.zone.id < rhs.zone.id
        })?.zone {
            return MembershipResolution(waypointId: entered.id, waypointName: entered.name)
        }

        if let prev = previousZone, prev.rangeMeters.isFinite, prev.rangeMeters > 0 {
            let prevDist = FixPolicy.haversineMeters(
                lat1: fixLat, lon1: fixLon, lat2: prev.latitude, lon2: prev.longitude
            )
            if isStillInside(distanceMeters: prevDist, accuracyMeters: fixAccuracyMeters, rangeMeters: prev.rangeMeters) {
                return MembershipResolution(waypointId: prev.id, waypointName: prev.name)
            }
        }

        return MembershipResolution(waypointId: nil, waypointName: nil)
    }

    /// Returns every saved place ID that the fix proves arrival inside (`distance + accuracy < range`
    /// with accuracy `<= 100 m`), for arrival auto-toggles (spec section 3).
    public static func insideWaypointIdsForArrival(
        fixLat: Double,
        fixLon: Double,
        fixAccuracyMeters: Double,
        zones: [WaypointZone]
    ) -> [Int64] {
        guard FixPolicy.isUsableAccuracy(fixAccuracyMeters),
              FixPolicy.isValidCoordinate(lat: fixLat, lon: fixLon) else {
            return []
        }
        return zones.compactMap { zone in
            guard zone.rangeMeters.isFinite, zone.rangeMeters > 0 else { return nil }
            let dist = FixPolicy.haversineMeters(
                lat1: fixLat, lon1: fixLon, lat2: zone.latitude, lon2: zone.longitude
            )
            return isEnterInside(distanceMeters: dist, accuracyMeters: fixAccuracyMeters, rangeMeters: zone.rangeMeters)
                ? zone.id
                : nil
        }
    }

    /// True iff the caller should reverse-geocode `(fixLat, fixLon)` to refresh the outside-place name.
    /// Never geocodes inside a saved place; reuses cached label within `geocodeReuseRadiusMeters` (50 m).
    public static func shouldGeocode(_ input: GeocodeCheckInput) -> Bool {
        if input.resolvedWaypointName != nil { return false }
        let trimmed = input.currentLocationName.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || trimmed == unnamedLocation || trimmed == unknownLocation {
            return true
        }
        guard let prevLat = input.lastGeocodedLat, let prevLon = input.lastGeocodedLon else {
            return true
        }
        let moved = FixPolicy.haversineMeters(
            lat1: prevLat, lon1: prevLon, lat2: input.fixLat, lon2: input.fixLon
        )
        return moved >= geocodeReuseRadiusMeters
    }

    /// True iff a peer's battery just crossed down to or below `15%`. Never fires for self or network sightings.
    public static func shouldNotifyLowBattery(
        isSelf: Bool,
        isNetworkSighting: Bool,
        currentBattery: Float,
        previousBattery: Float?
    ) -> Bool {
        if isSelf || isNetworkSighting { return false }
        guard currentBattery.isFinite, currentBattery >= 0, currentBattery <= lowBatteryThreshold else {
            return false
        }
        let prev: Float
        if let p = previousBattery, p.isFinite, p >= 0 {
            prev = p
        } else {
            prev = fullBattery
        }
        return prev > lowBatteryThreshold
    }

    /// Decides whether an arrival or departure notification should fire.
    public static func entryExitEvent(_ input: EntryExitInput) -> EntryExitEvent {
        if input.isSelf || !input.notifyTransitions { return .none }
        if input.currentWaypointId == input.previousWaypointId { return .none }
        if input.currentWaypointId != nil {
            return .entered(input.currentWaypointName ?? unknownLocation)
        }
        if input.previousWaypointId != nil {
            return .exited(input.previousWaypointName ?? unknownLocation)
        }
        return .none
    }

    /// Computes updated `lastLocationChangeTime` (epoch seconds). Preserves dwell time when a
    /// saved place is renamed while the user remains in the same place.
    public static func nextLocationChangeEpochSec(_ input: LocationChangeTimeInput) -> Int64 {
        if let cur = input.currentWaypointId, cur == input.previousWaypointId {
            return input.previousChangeEpochSec
        }
        let changed = input.currentWaypointId != input.previousWaypointId
            || input.newLocationName != input.previousLocationName
        return changed ? input.fixTimestampEpochSec : input.previousChangeEpochSec
    }
}
