import Foundation

/// One location fix reduced to what movement detection needs.
///
/// Fixes of *any* horizontal accuracy feed `MovementDetector`, including ones coarser than
/// the 100 m display gate: a 600 m cell/Wi-Fi fix 2 km from home cannot pin the user on the
/// map, but it proves they left and wakes active tracking.
public struct FixSample: Sendable, Equatable {
    public let latitude: Double
    public let longitude: Double
    public let accuracyMeters: Double?
    public let speedMetersPerSecond: Double?
    public let speedAccuracyMetersPerSecond: Double?
    public let monotonicSeconds: TimeInterval

    public init(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Double?,
        speedMetersPerSecond: Double?,
        speedAccuracyMetersPerSecond: Double?,
        monotonicSeconds: TimeInterval
    ) {
        self.latitude = latitude
        self.longitude = longitude
        self.accuracyMeters = accuracyMeters
        self.speedMetersPerSecond = speedMetersPerSecond
        self.speedAccuracyMetersPerSecond = speedAccuracyMetersPerSecond
        self.monotonicSeconds = monotonicSeconds
    }
}

/// What a `MovementDetector` input changed so the caller knows when to switch CoreLocation modes.
public enum MotionTransition: Sendable, Equatable {
    case none
    case becameMoving
    case becameStill
}

/// Moving/stationary state machine mirroring Android `MovementDetector` (`57641ef42`).
///
/// Three kinds of evidence keep or mark the device moving:
/// - motion/wake signals (stationary geofence exit, CoreLocation `stationary == false`, cold start),
/// - provider-reported speed clearly above walking pace (`speed - speedAccuracy > 2.0 m/s`),
/// - displacement from the reference anchor by `> 75 m` AND `> 2.0 * (acc(anchor) + acc(sample))`.
///
/// Returning to stationary requires *both* motion signals quiet for `accelerationQuietSeconds` (60 s)
/// AND fix-based movement quiet for `fixQuietSeconds` (4 min).
public struct MovementDetector: Sendable, Equatable {
    /// Linear-acceleration / motion quiet window before "still" is allowed (seconds).
    public static let accelerationQuietSeconds: TimeInterval = 60.0

    /// Fix-based movement quiet window before "still" is allowed (seconds).
    public static let fixQuietSeconds: TimeInterval = 4.0 * 60.0

    /// Speed threshold above brisk walking (~1.7 m/s) indicating a run or vehicle.
    public static let walkingSpeedMetersPerSecond: Double = 2.0

    /// Minimum displacement (meters) that can count as movement on top of the error-circle test.
    public static let displacementThresholdMeters: Double = 75.0

    /// ~68% radius × 2 ≈ 95% error circles must not overlap to prove displacement.
    public static let errorRadiusScale: Double = 2.0

    /// Conservative error radius assumed when a fix reports no usable accuracy.
    public static let unknownAccuracyMeters: Double = 1_000.0

    /// Fixes older than this at arrival say nothing about current movement.
    public static let maxSampleAgeSeconds: TimeInterval = 2.0 * 60.0

    public private(set) var isMoving: Bool = false
    public private(set) var lastMotionWakeMonotonic: TimeInterval = 0
    public private(set) var lastFixMovementMonotonic: TimeInterval = 0
    public private(set) var anchor: FixSample?

    public init() {}

    /// Marks the device moving immediately (e.g. cold start with no fix, geofence exit,
    /// foreground open, or explicit on-demand burst). Restarts both quiet windows.
    @discardableResult
    public mutating func markMoving(nowMonotonic: TimeInterval) -> MotionTransition {
        lastMotionWakeMonotonic = nowMonotonic
        lastFixMovementMonotonic = nowMonotonic
        return becomeMoving()
    }

    /// Feeds CoreLocation's hardware stationary hint (`CLLocationUpdate.stationary`).
    /// Non-stationary immediately marks moving; stationary allows normal quiet-window evaluation
    /// without prematurely overriding recent fix speed or displacement.
    @discardableResult
    public mutating func onCoreLocationStationaryHint(
        _ isStationary: Bool,
        nowMonotonic: TimeInterval
    ) -> MotionTransition {
        if !isStationary {
            lastMotionWakeMonotonic = nowMonotonic
            return becomeMoving()
        }
        return evaluateStillness(nowMonotonic: nowMonotonic)
    }

    /// Feeds one fix of any accuracy. Ignores invalid coordinates and stale cached fixes.
    @discardableResult
    public mutating func onFix(
        _ sample: FixSample,
        nowMonotonic: TimeInterval
    ) -> MotionTransition {
        guard FixPolicy.isValidCoordinate(lat: sample.latitude, lon: sample.longitude) else {
            return evaluateStillness(nowMonotonic: nowMonotonic)
        }
        if nowMonotonic - sample.monotonicSeconds > Self.maxSampleAgeSeconds {
            return evaluateStillness(nowMonotonic: nowMonotonic)
        }
        let moved = isFastEnough(sample) || isDisplaced(sample)
        if let held = anchor {
            if moved || accuracyOf(sample) < accuracyOf(held) {
                anchor = sample
            }
        } else {
            anchor = sample
        }
        if moved {
            lastFixMovementMonotonic = nowMonotonic
            return becomeMoving()
        }
        return evaluateStillness(nowMonotonic: nowMonotonic)
    }

    /// Re-evaluates stillness on a heartbeat tick with no new fix.
    @discardableResult
    public mutating func onTick(nowMonotonic: TimeInterval) -> MotionTransition {
        evaluateStillness(nowMonotonic: nowMonotonic)
    }

    public mutating func reset() {
        isMoving = false
        lastMotionWakeMonotonic = 0
        lastFixMovementMonotonic = 0
        anchor = nil
    }

    private mutating func becomeMoving() -> MotionTransition {
        guard !isMoving else { return .none }
        isMoving = true
        return .becameMoving
    }

    private mutating func evaluateStillness(nowMonotonic: TimeInterval) -> MotionTransition {
        guard isMoving else { return .none }
        let motionQuiet = (nowMonotonic - lastMotionWakeMonotonic) > Self.accelerationQuietSeconds
        let fixesQuiet = (nowMonotonic - lastFixMovementMonotonic) > Self.fixQuietSeconds
        guard motionQuiet && fixesQuiet else { return .none }
        isMoving = false
        return .becameStill
    }

    private func isFastEnough(_ sample: FixSample) -> Bool {
        guard let speed = sample.speedMetersPerSecond, speed.isFinite, speed >= 0 else {
            return false
        }
        let uncertainty: Double
        if let sAcc = sample.speedAccuracyMetersPerSecond, sAcc.isFinite, sAcc >= 0 {
            uncertainty = sAcc
        } else {
            uncertainty = 0
        }
        return (speed - uncertainty) > Self.walkingSpeedMetersPerSecond
    }

    private func isDisplaced(_ sample: FixSample) -> Bool {
        guard let held = anchor else { return false }
        let distance = FixPolicy.haversineMeters(
            lat1: held.latitude,
            lon1: held.longitude,
            lat2: sample.latitude,
            lon2: sample.longitude
        )
        return distance > Self.displacementThresholdMeters
            && distance > Self.errorRadiusScale * (accuracyOf(held) + accuracyOf(sample))
    }

    private func accuracyOf(_ sample: FixSample) -> Double {
        if let acc = sample.accuracyMeters, acc.isFinite, acc >= 0 {
            return acc
        }
        return Self.unknownAccuracyMeters
    }
}
