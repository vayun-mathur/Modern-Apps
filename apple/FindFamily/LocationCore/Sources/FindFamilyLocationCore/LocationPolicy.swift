import Foundation

/// Platform-free representation of iOS CoreLocation authorization state.
public enum AuthorizationLevel: String, Sendable, Equatable {
    case notDetermined
    case deniedOrRestricted
    case whenInUse
    case always

    public var canTrackForeground: Bool {
        self == .whenInUse || self == .always
    }

    public var canTrackBackground: Bool {
        self == .always
    }
}

/// High-level adaptive tracking mode selected by `LocationPolicy`.
public enum TrackingMode: String, Sendable, Equatable {
    /// Sharing disabled or unauthorized — zero CoreLocation radios, zero geofences, zero BG tasks.
    case off
    /// Bounded high-accuracy capture window (on-demand ping, foreground open, geofence exit, ceiling).
    case burst
    /// Foreground viewing or active movement — higher accuracy and responsive distance filter.
    case activeMoving
    /// Stationary in background — low-power distance-filtered updates + significant-change + exit geofence bubble.
    case stationaryBackground
}

/// Platform-free desired accuracy tier mapped onto `CLLocationAccuracy` by `LocationService`.
public enum AccuracyLevel: String, Sendable, Equatable {
    case best
    case nearestTenMeters
    case hundredMeters
    case kilometer
}

/// Circular exit geofence bubble armed around a stationary coordinate so iOS wakes the app
/// reliably when the user leaves home/work even if suspended or terminated.
public struct StationaryGeofence: Sendable, Equatable {
    public static let defaultIdentifier = "cc.findfamily.stationary.exit"
    public static let minRadiusMeters: Double = 100.0
    public static let maxRadiusMeters: Double = 300.0
    public static let accuracyScale: Double = 2.0
    /// Minimum center shift (meters) before replacing an already-armed stationary geofence.
    public static let recenterThresholdMeters: Double = 50.0

    public let identifier: String
    public let latitude: Double
    public let longitude: Double
    public let radiusMeters: Double

    public init(
        identifier: String = StationaryGeofence.defaultIdentifier,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double
    ) {
        self.identifier = identifier
        self.latitude = latitude
        self.longitude = longitude
        self.radiusMeters = radiusMeters
    }

    /// Computes a well-sized exit bubble radius (`clamp(max(100, 2 * accuracy), 100, 300)`).
    public static func radius(forFixAccuracyMeters accuracyMeters: Double) -> Double {
        let safeAcc = accuracyMeters.isFinite && accuracyMeters >= 0 ? accuracyMeters : minRadiusMeters
        return min(maxRadiusMeters, max(minRadiusMeters, safeAcc * accuracyScale))
    }

    /// Builds a stationary geofence for a valid anchor fix.
    public static func around(_ anchor: FixCandidate) -> StationaryGeofence? {
        guard FixPolicy.isValidCoordinate(lat: anchor.latitude, lon: anchor.longitude) else {
            return nil
        }
        return StationaryGeofence(
            latitude: anchor.latitude,
            longitude: anchor.longitude,
            radiusMeters: radius(forFixAccuracyMeters: anchor.accuracyMeters)
        )
    }

    /// True iff `self` and `other` differ enough to justify re-registering the CoreLocation region.
    public func requiresUpdate(from existing: StationaryGeofence?) -> Bool {
        guard let existing else { return true }
        if existing.identifier != identifier { return true }
        if abs(existing.radiusMeters - radiusMeters) >= 25.0 { return true }
        let shift = FixPolicy.haversineMeters(
            lat1: existing.latitude,
            lon1: existing.longitude,
            lat2: latitude,
            lon2: longitude
        )
        return shift >= Self.recenterThresholdMeters
    }
}

/// Declarative snapshot of every CoreLocation & BGTaskScheduler setting that should be active now.
public struct CoreLocationPlan: Sendable, Equatable {
    public let mode: TrackingMode
    public let continuousUpdates: Bool
    /// Whether iOS 17+ `CLLocationUpdate.liveUpdates(.default)` should stream alongside `CLLocationManager`.
    /// Enabled only during active moving/burst modes; turned off in stationary background to avoid holding GPS open.
    public let liveUpdatesStream: Bool
    public let desiredAccuracy: AccuracyLevel
    /// `nil` maps to `kCLDistanceFilterNone`.
    public let distanceFilterMeters: Double?
    public let significantLocationChanges: Bool
    /// Only `true` when actively sharing AND authorized `.always`.
    public let allowsBackgroundUpdates: Bool
    /// Only `true` when actively sharing AND authorized `.always` (drives `CLBackgroundActivitySession`).
    public let backgroundActivitySession: Bool
    /// Non-nil only in `.stationaryBackground` when an anchor coordinate exists.
    public let stationaryGeofence: StationaryGeofence?
    /// Periodic `BGAppRefreshTask` earliest-begin interval while sharing, or `nil` when stopped.
    public let bgAppRefreshIntervalSeconds: TimeInterval?

    public init(
        mode: TrackingMode,
        continuousUpdates: Bool,
        liveUpdatesStream: Bool = false,
        desiredAccuracy: AccuracyLevel,
        distanceFilterMeters: Double?,
        significantLocationChanges: Bool,
        allowsBackgroundUpdates: Bool,
        backgroundActivitySession: Bool,
        stationaryGeofence: StationaryGeofence?,
        bgAppRefreshIntervalSeconds: TimeInterval?
    ) {
        self.mode = mode
        self.continuousUpdates = continuousUpdates
        self.liveUpdatesStream = liveUpdatesStream
        self.desiredAccuracy = desiredAccuracy
        self.distanceFilterMeters = distanceFilterMeters
        self.significantLocationChanges = significantLocationChanges
        self.allowsBackgroundUpdates = allowsBackgroundUpdates
        self.backgroundActivitySession = backgroundActivitySession
        self.stationaryGeofence = stationaryGeofence
        self.bgAppRefreshIntervalSeconds = bgAppRefreshIntervalSeconds
    }

    public static let off = CoreLocationPlan(
        mode: .off,
        continuousUpdates: false,
        liveUpdatesStream: false,
        desiredAccuracy: .kilometer,
        distanceFilterMeters: nil,
        significantLocationChanges: false,
        allowsBackgroundUpdates: false,
        backgroundActivitySession: false,
        stationaryGeofence: nil,
        bgAppRefreshIntervalSeconds: nil
    )
}

/// Inputs to `LocationPolicy.plan(_:)`.
public struct LocationPolicyInput: Sendable, Equatable {
    public let isSharing: Bool
    public let authorization: AuthorizationLevel
    public let isForeground: Bool
    public let hasActiveViewers: Bool
    public let isMoving: Bool
    public let isBurstActive: Bool
    public let lowPowerMode: Bool
    public let stationaryAnchor: FixCandidate?

    public init(
        isSharing: Bool,
        authorization: AuthorizationLevel,
        isForeground: Bool,
        hasActiveViewers: Bool = false,
        isMoving: Bool,
        isBurstActive: Bool,
        lowPowerMode: Bool,
        stationaryAnchor: FixCandidate?
    ) {
        self.isSharing = isSharing
        self.authorization = authorization
        self.isForeground = isForeground
        self.hasActiveViewers = hasActiveViewers
        self.isMoving = isMoving
        self.isBurstActive = isBurstActive
        self.lowPowerMode = lowPowerMode
        self.stationaryAnchor = stationaryAnchor
    }
}

/// Pure iOS CoreLocation radio & geofence planner (iOS counterpart to Android `LocationProviderPolicy`).
public enum LocationPolicy {
    public static let foregroundDistanceFilterMeters: Double = 5.0
    public static let activeMovingDistanceFilterMeters: Double = 10.0
    public static let activeMovingLowPowerDistanceFilterMeters: Double = 25.0
    public static let stationaryDistanceFilterMeters: Double = 75.0
    public static let stationaryLowPowerDistanceFilterMeters: Double = 150.0
    public static let bgAppRefreshIntervalSeconds: TimeInterval = 15.0 * 60.0

    public static func plan(_ input: LocationPolicyInput) -> CoreLocationPlan {
        guard input.isSharing, input.authorization.canTrackForeground else {
            return .off
        }
        let canBg = input.authorization.canTrackBackground
        // With only When-In-Use authorization, do not attempt background location updates.
        if !input.isForeground && !canBg {
            return .off
        }

        let bgRefresh: TimeInterval? = canBg ? bgAppRefreshIntervalSeconds : nil

        if input.isBurstActive {
            return CoreLocationPlan(
                mode: .burst,
                continuousUpdates: true,
                liveUpdatesStream: canBg,
                desiredAccuracy: .best,
                distanceFilterMeters: nil,
                significantLocationChanges: canBg,
                allowsBackgroundUpdates: canBg,
                backgroundActivitySession: canBg,
                stationaryGeofence: nil,
                bgAppRefreshIntervalSeconds: bgRefresh
            )
        }

        if input.isForeground || input.hasActiveViewers || input.isMoving {
            let accuracy: AccuracyLevel
            let filter: Double
            if input.lowPowerMode {
                accuracy = .nearestTenMeters
                filter = activeMovingLowPowerDistanceFilterMeters
            } else if input.isForeground || input.hasActiveViewers {
                accuracy = .best
                filter = foregroundDistanceFilterMeters
            } else {
                accuracy = .nearestTenMeters
                filter = activeMovingDistanceFilterMeters
            }
            return CoreLocationPlan(
                mode: .activeMoving,
                continuousUpdates: true,
                liveUpdatesStream: canBg,
                desiredAccuracy: accuracy,
                distanceFilterMeters: filter,
                significantLocationChanges: canBg,
                allowsBackgroundUpdates: canBg,
                backgroundActivitySession: canBg,
                stationaryGeofence: nil,
                bgAppRefreshIntervalSeconds: bgRefresh
            )
        }

        // Stationary in background with Always authorization:
        // stop liveUpdates GPS stream; drop to 100 m accuracy + 75 m (150 m LPM) distance filter
        // + significant-change + stationary exit geofence bubble.
        let geofence = input.stationaryAnchor.flatMap { StationaryGeofence.around($0) }
        return CoreLocationPlan(
            mode: .stationaryBackground,
            continuousUpdates: true,
            liveUpdatesStream: false,
            desiredAccuracy: .hundredMeters,
            distanceFilterMeters: input.lowPowerMode
                ? stationaryLowPowerDistanceFilterMeters
                : stationaryDistanceFilterMeters,
            significantLocationChanges: true,
            allowsBackgroundUpdates: true,
            backgroundActivitySession: true,
            stationaryGeofence: geofence,
            bgAppRefreshIntervalSeconds: bgRefresh
        )
    }
}

/// Why the engine starts a bounded one-shot high-accuracy burst.
public enum ForcedFixReason: String, Sendable, Equatable {
    /// Held fix is older than the power-state staleness interval.
    case staleHeldFix
    /// No active check for `activeCheckDueSeconds` (15-min ceiling), however fresh the held fix.
    case activeCheckCeiling
    /// Explicit on-demand ping, app open, or stationary geofence exit.
    case onDemand
}

/// Power-aware staleness intervals and 15-minute active-check ceiling (matches Android `ForcedFixPolicy`).
public enum ForcedFixPolicy {
    public static let intervalChargingSeconds: TimeInterval = 5.0 * 60.0
    public static let intervalDefaultSeconds: TimeInterval = 10.0 * 60.0
    public static let intervalLowPowerSeconds: TimeInterval = 15.0 * 60.0

    /// Bounded duration of a high-accuracy burst before stepping back down.
    public static let burstTimeoutSeconds: TimeInterval = 25.0

    /// Longest a sharing device may go without an active location check in any power state.
    public static let activeCheckMaxGapSeconds: TimeInterval = 15.0 * 60.0

    /// Triggered 1 minute ahead of the ceiling so 30 s heartbeat granularity lands inside 15 min.
    public static let activeCheckDueSeconds: TimeInterval = activeCheckMaxGapSeconds - 60.0

    public static func intervalSeconds(isCharging: Bool, lowPowerMode: Bool) -> TimeInterval {
        if isCharging { return intervalChargingSeconds }
        if lowPowerMode { return intervalLowPowerSeconds }
        return intervalDefaultSeconds
    }

    public static func isDue(
        nowMonotonic: TimeInterval,
        heldFixMonotonic: TimeInterval?,
        lastAttemptMonotonic: TimeInterval?,
        intervalSeconds: TimeInterval
    ) -> Bool {
        let heldStale = heldFixMonotonic == nil || (nowMonotonic - (heldFixMonotonic ?? 0)) >= intervalSeconds
        let attemptGapOk = lastAttemptMonotonic == nil || (nowMonotonic - (lastAttemptMonotonic ?? 0)) >= intervalSeconds
        return heldStale && attemptGapOk
    }

    public static func isCeilingDue(
        nowMonotonic: TimeInterval,
        lastAttemptMonotonic: TimeInterval?
    ) -> Bool {
        guard let last = lastAttemptMonotonic else { return true }
        return (nowMonotonic - last) >= activeCheckDueSeconds
    }

    public static func dueReason(
        nowMonotonic: TimeInterval,
        heldFixMonotonic: TimeInterval?,
        lastAttemptMonotonic: TimeInterval?,
        intervalSeconds: TimeInterval,
        ceilingEnabled: Bool
    ) -> ForcedFixReason? {
        if ceilingEnabled && isCeilingDue(nowMonotonic: nowMonotonic, lastAttemptMonotonic: lastAttemptMonotonic) {
            return .activeCheckCeiling
        }
        if isDue(
            nowMonotonic: nowMonotonic,
            heldFixMonotonic: heldFixMonotonic,
            lastAttemptMonotonic: lastAttemptMonotonic,
            intervalSeconds: intervalSeconds
        ) {
            return .staleHeldFix
        }
        return nil
    }
}
