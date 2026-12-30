import Foundation

/// Pure snapshot of one platform location fix for validation, selection, and burst tracking.
///
/// Zero CoreLocation/UIKit dependencies so every acceptance rule is deterministic and
/// unit-testable on Linux and macOS without location hardware.
public struct FixCandidate: Sendable, Equatable, Codable {
    public let latitude: Double
    public let longitude: Double
    public let accuracyMeters: Double
    public let speedMetersPerSecond: Double?
    public let speedAccuracyMetersPerSecond: Double?
    public let measuredAt: Date
    public let monotonicSeconds: TimeInterval

    public init(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Double,
        speedMetersPerSecond: Double? = nil,
        speedAccuracyMetersPerSecond: Double? = nil,
        measuredAt: Date,
        monotonicSeconds: TimeInterval
    ) {
        self.latitude = latitude
        self.longitude = longitude
        self.accuracyMeters = accuracyMeters
        self.speedMetersPerSecond = speedMetersPerSecond
        self.speedAccuracyMetersPerSecond = speedAccuracyMetersPerSecond
        self.measuredAt = measuredAt
        self.monotonicSeconds = monotonicSeconds
    }
}

/// Tracks the best valid fix collected inside a bounded high-accuracy capture window
/// (on-demand ping, foreground open, stationary geofence exit, or active-check ceiling).
public struct BurstCaptureWindow: Sendable, Equatable {
    public let startedAtMonotonic: TimeInterval
    public let timeoutSeconds: TimeInterval
    public let targetAccuracyMeters: Double
    public private(set) var bestFix: FixCandidate?

    public init(
        startedAtMonotonic: TimeInterval,
        timeoutSeconds: TimeInterval = ForcedFixPolicy.burstTimeoutSeconds,
        targetAccuracyMeters: Double = FixPolicy.burstTargetAccuracyMeters
    ) {
        self.startedAtMonotonic = startedAtMonotonic
        self.timeoutSeconds = timeoutSeconds
        self.targetAccuracyMeters = targetAccuracyMeters
        self.bestFix = nil
    }

    /// True once a fix meeting `targetAccuracyMeters` has been captured in this window.
    public var reachedTargetAccuracy: Bool {
        guard let bestFix else { return false }
        return bestFix.accuracyMeters <= targetAccuracyMeters
    }

    /// True once the bounded capture window has elapsed.
    public func isTimedOut(nowMonotonic: TimeInterval) -> Bool {
        nowMonotonic - startedAtMonotonic >= timeoutSeconds
    }

    /// Records a candidate inside the active burst. Returns `true` if `bestFix` updated.
    @discardableResult
    public mutating func record(
        _ candidate: FixCandidate,
        now: Date,
        maxAge: TimeInterval = FixPolicy.maxIncomingStalenessSeconds
    ) -> Bool {
        guard FixPolicy.isAcceptableFix(
            lat: candidate.latitude,
            lon: candidate.longitude,
            accuracyMeters: candidate.accuracyMeters
        ) else {
            return false
        }
        guard FixPolicy.isFreshFix(measuredAt: candidate.measuredAt, now: now, maxAge: maxAge) else {
            return false
        }
        guard let existing = bestFix else {
            bestFix = candidate
            return true
        }
        if candidate.accuracyMeters < existing.accuracyMeters
            || (candidate.accuracyMeters == existing.accuracyMeters
                && candidate.monotonicSeconds > existing.monotonicSeconds)
        {
            bestFix = candidate
            return true
        }
        return false
    }
}

/// Single source of truth for WGS84 bounds, null-island rejection, 100 m accuracy gating,
/// staleness checks, and best-fix selection (matching Android `FixPolicy` and `docs/specs/findfamily-spec.md`).
public enum FixPolicy {
    /// Mean Earth radius in meters (matches `library/findfamily-core` `NoShowPolicy`).
    public static let earthRadiusMeters: Double = 6_371_000.0

    /// Maximum horizontal accuracy radius (meters) allowed for display, publish, and waypoints.
    public static let maxFixAccuracyMeters: Double = 100.0

    /// Target accuracy that ends an active high-accuracy burst early.
    public static let burstTargetAccuracyMeters: Double = 25.0

    /// How old the held fix must be before a coarser fix at the same spot may replace it.
    public static let fixMaxAgeSeconds: TimeInterval = 120.0

    /// Maximum wall-clock age of an incoming platform fix before it is rejected as stale/cached.
    public static let maxIncomingStalenessSeconds: TimeInterval = 120.0

    /// Scale applied to combined error radii (~95% circles) to distinguish real movement
    /// from coarse accuracy jitter at the same location.
    public static let displacementReplaceScale: Double = 2.0

    /// Maximum allowed future clock skew for inbound peer timestamps (5 minutes, spec section 4).
    public static let maxFutureSkewSeconds: TimeInterval = 5.0 * 60.0

    private static let maxLatitude: Double = 90.0
    private static let maxLongitude: Double = 180.0

    /// Great-circle distance in meters (Haversine). Always finite, including antipodal points.
    public static func haversineMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ) -> Double {
        let halfDLat = (lat2 - lat1) * .pi / 360.0
        let halfDLon = (lon2 - lon1) * .pi / 360.0
        let lat1Rad = lat1 * .pi / 180.0
        let lat2Rad = lat2 * .pi / 180.0
        let rawA = sin(halfDLat) * sin(halfDLat)
            + cos(lat1Rad) * cos(lat2Rad) * sin(halfDLon) * sin(halfDLon)
        let a = min(1.0, max(0.0, rawA))
        return 2.0 * earthRadiusMeters * asin(sqrt(a))
    }

    /// True iff `(lat, lon)` are finite WGS84 coordinates and not the `(0, 0)` uninitialized sentinel.
    public static func isValidCoordinate(lat: Double, lon: Double) -> Bool {
        guard lat.isFinite, lon.isFinite else { return false }
        guard (-maxLatitude...maxLatitude).contains(lat),
              (-maxLongitude...maxLongitude).contains(lon) else {
            return false
        }
        return !(lat == 0.0 && lon == 0.0)
    }

    /// True iff `accuracyMeters` is present, finite, non-negative, and within `maxFixAccuracyMeters`.
    public static func isUsableAccuracy(_ accuracyMeters: Double?) -> Bool {
        guard let acc = accuracyMeters, acc.isFinite else { return false }
        return acc >= 0.0 && acc <= maxFixAccuracyMeters
    }

    /// True iff a fix carries valid WGS84 coordinates and usable accuracy.
    public static func isAcceptableFix(lat: Double, lon: Double, accuracyMeters: Double?) -> Bool {
        isValidCoordinate(lat: lat, lon: lon) && isUsableAccuracy(accuracyMeters)
    }

    /// True iff `measuredAt` is no older than `maxAge` relative to `now` (and not wildly in the future).
    public static func isFreshFix(
        measuredAt: Date,
        now: Date,
        maxAge: TimeInterval = maxIncomingStalenessSeconds
    ) -> Bool {
        let age = now.timeIntervalSince(measuredAt)
        return age <= maxAge && age >= -maxFutureSkewSeconds
    }

    /// Decides whether `candidate` should replace `held` as this device's best recent fix.
    ///
    /// Rules:
    /// 1. Invalid coordinates (including `(0,0)`), negative/coarse accuracy (`> 100 m`), or stale
    ///    fixes (`age > maxAge`) are always rejected.
    /// 2. With no held fix, any acceptable fresh candidate wins.
    /// 3. A fix not strictly newer on the monotonic clock is ignored.
    /// 4. A newer fix replaces `held` when it is at least as accurate, when `held` is older than
    ///    `fixMaxAgeSeconds`, or when the two fixes' ~95% error circles do not overlap (proving
    ///    real movement even if accuracy degraded, while blocking implausible accuracy jumps).
    public static func shouldAcceptFix(
        candidate: FixCandidate,
        held: FixCandidate?,
        now: Date,
        maxAge: TimeInterval = maxIncomingStalenessSeconds
    ) -> Bool {
        guard isAcceptableFix(
            lat: candidate.latitude,
            lon: candidate.longitude,
            accuracyMeters: candidate.accuracyMeters
        ) else {
            return false
        }
        guard isFreshFix(measuredAt: candidate.measuredAt, now: now, maxAge: maxAge) else {
            return false
        }
        guard let held else { return true }
        let ageMonotonic = candidate.monotonicSeconds - held.monotonicSeconds
        guard ageMonotonic > 0 else { return false }
        if ageMonotonic > fixMaxAgeSeconds || candidate.accuracyMeters <= held.accuracyMeters {
            return true
        }
        let distance = haversineMeters(
            lat1: held.latitude,
            lon1: held.longitude,
            lat2: candidate.latitude,
            lon2: candidate.longitude
        )
        return distance > displacementReplaceScale * (held.accuracyMeters + candidate.accuracyMeters)
    }

    /// Clamps a peer's `reportedAt` or `timestamp` against future clock skew (`now + 5 min`).
    public static func clampFutureTimestamp(_ date: Date, receiverNow: Date) -> Date {
        let ceiling = receiverNow.addingTimeInterval(maxFutureSkewSeconds)
        return date > ceiling ? ceiling : date
    }
}
