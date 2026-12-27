import Foundation

/// Learned stationary reference position for one Wi-Fi access point (BSSID).
///
/// Pure Foundation value type (zero CoreLocation/NetworkExtension dependencies)
/// maintained inside `WifiAnchorPolicy`'s bounded in-memory LRU cache.
public struct WifiAnchor: Sendable, Equatable, Codable {
    public let latitude: Double
    public let longitude: Double
    public let accuracyMeters: Double
    public let learnedAtMonotonicSeconds: TimeInterval
    public let confirmedFixes: Int

    public init(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Double,
        learnedAtMonotonicSeconds: TimeInterval,
        confirmedFixes: Int
    ) {
        self.latitude = latitude
        self.longitude = longitude
        self.accuracyMeters = accuracyMeters
        self.learnedAtMonotonicSeconds = learnedAtMonotonicSeconds
        self.confirmedFixes = confirmedFixes
    }

    /// True once enough consistent settled fixes have confirmed this AP as stationary.
    public var isConfirmed: Bool {
        confirmedFixes >= WifiAnchorPolicy.minConfirmations
    }
}

/// Result of evaluating an incoming location fix against `WifiAnchorPolicy`.
public enum WifiAnchorVerdict: Sendable, Equatable {
    /// Pass the incoming fix through unmodified.
    case passThrough
    /// Suppress an indoor drift jump by clamping to the confirmed stationary Wi-Fi anchor.
    case suppressed(WifiAnchor)
}

private struct EscapeObservation: Sendable, Equatable {
    let latitude: Double
    let longitude: Double
    let distanceFromAnchorMeters: Double
    let monotonicSeconds: TimeInterval
}

/// Deterministic Wi-Fi anchor filter that suppresses noisy indoor GPS/cell drift spikes
/// while connected to a stationary Wi-Fi access point (clean-room counterpart to Android `WifiAnchorPolicy`).
///
/// - Normalizes BSSID strings to lowercase `xx:xx:xx:xx:xx:xx` (padding single-digit hex octets
///   as returned by iOS `NEHotspotNetwork`), rejecting malformed, broadcast, multicast, and OS
///   sentinel values such as `00:00:00:00:00:00` and `02:00:00:00:00:00`.
/// - Learns and refines stationary anchors per BSSID in a bounded LRU table (up to `maxAnchors`
///   entries) from high-accuracy, low-speed fixes that agree within `consistencyRadiusMeters`.
/// - Suppresses indoor jumps outside the jitter band while still connected to a confirmed
///   stationary BSSID so they do not wake active GPS or trigger false movement or waypoint exits.
/// - Immediately stops anchoring on Wi-Fi disconnect or BSSID change.
/// - Includes a mobile-AP escape hatch (hotspots, car/train/plane Wi-Fi): `escapeStreakRequired`
///   consecutive non-coarse fixes showing sustained speed or displacement evict the anchor and
///   mark the BSSID mobile for the session so real travel always passes through unmodified.
public struct WifiAnchorPolicy: Sendable, Equatable {
    /// Maximum learned stationary BSSID anchors retained in memory (LRU).
    public static let maxAnchors: Int = 64

    /// Maximum mobile/moving BSSIDs remembered for the session (LRU).
    public static let maxMobileBssids: Int = 64

    /// Consistent settled fixes required before an anchor suppresses drift.
    public static let minConfirmations: Int = 2

    /// Maximum horizontal accuracy (meters) eligible to learn or refine an anchor.
    public static let maxAnchorAccuracyMeters: Double = 50.0

    /// Maximum effective speed (m/s) eligible to learn or refine a stationary anchor.
    public static let maxStationarySpeedMetersPerSecond: Double = 1.5

    /// Maximum separation (meters) for a settled fix to confirm or refine an anchor.
    public static let consistencyRadiusMeters: Double = 40.0

    /// Normal indoor jitter radius (meters) around a confirmed anchor that passes through.
    public static let indoorJitterBandMeters: Double = 35.0

    /// Maximum accuracy (meters) for a non-coarse fix eligible to advance an escape streak.
    public static let maxEscapeAccuracyMeters: Double = FixPolicy.maxFixAccuracyMeters

    /// Distance from anchor (meters) that counts toward mobile-AP escape.
    public static let escapeDistanceMeters: Double = 150.0

    /// Effective speed (m/s) that counts toward mobile-AP escape.
    public static let escapeSpeedMetersPerSecond: Double = 2.5

    /// Minimum displacement step (meters) between consecutive progressive escape fixes.
    public static let progressiveStepMeters: Double = 75.0

    /// Consecutive non-coarse escape fixes required to evict an anchor and mark the AP mobile.
    public static let escapeStreakRequired: Int = 3

    /// Maximum monotonic gap (seconds) between consecutive fixes in an escape streak.
    public static let escapeStreakMaxGapSeconds: TimeInterval = 3.0 * 60.0

    /// Maximum age (seconds) of an incoming sample before it is ignored as stale/cached.
    public static let maxSampleAgeSeconds: TimeInterval = MovementDetector.maxSampleAgeSeconds

    /// Accuracy floor (meters) in inverse-variance anchor smoothing.
    public static let minWeightAccuracyMeters: Double = 5.0

    /// Cap on accumulated sample weight during inverse-variance smoothing.
    public static let maxSmoothingSamples: Int = 10

    private static let sentinelBssids: Set<String> = [
        "00:00:00:00:00:00",
        "02:00:00:00:00:00",
        "ff:ff:ff:ff:ff:ff",
    ]

    private var anchors: [String: WifiAnchor] = [:]
    private var anchorOrder: [String] = []
    private var mobileBssids: Set<String> = []
    private var mobileBssidOrder: [String] = []

    /// Currently connected normalized BSSID, or `nil` when disconnected/unavailable.
    public private(set) var connectedBssid: String?

    private var escapeStreak: Int = 0
    private var lastEscape: EscapeObservation?

    public init() {}

    /// Number of learned anchors currently retained in the LRU cache.
    public var anchorCount: Int {
        anchors.count
    }

    /// Returns the learned anchor for `bssid` (normalized), or `nil` if absent.
    public func anchor(for bssid: String?) -> WifiAnchor? {
        guard let normalized = Self.normalizeBssid(bssid) else { return nil }
        return anchors[normalized]
    }

    /// True iff `bssid` (normalized) has been marked mobile for this session.
    public func isMobileBssid(_ bssid: String?) -> Bool {
        guard let normalized = Self.normalizeBssid(bssid) else { return false }
        return mobileBssids.contains(normalized)
    }

    /// Normalizes a raw BSSID string to lowercase `xx:xx:xx:xx:xx:xx` (padding single-digit
    /// hex octets) and returns `nil` for blank, malformed, multicast, broadcast, or OS
    /// sentinel/anonymized BSSIDs.
    public static func normalizeBssid(_ raw: String?) -> String? {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
            return nil
        }
        let parts = trimmed.split(separator: ":", omittingEmptySubsequences: false)
        guard parts.count == 6 else { return nil }

        var normalizedParts: [String] = []
        normalizedParts.reserveCapacity(6)
        var firstByte: UInt8 = 0
        for (index, part) in parts.enumerated() {
            guard !part.isEmpty, part.count <= 2, let byte = UInt8(part, radix: 16) else {
                return nil
            }
            if index == 0 {
                firstByte = byte
            }
            let lower = part.lowercased()
            normalizedParts.append(lower.count == 1 ? "0\(lower)" : lower)
        }
        if (firstByte & 0x01) != 0 {
            return nil
        }
        let joined = normalizedParts.joined(separator: ":")
        return sentinelBssids.contains(joined) ? nil : joined
    }

    /// Updates the currently connected Wi-Fi BSSID. Passing `nil` or a sentinel BSSID
    /// immediately stops anchoring. Changing to a different BSSID resets any in-progress
    /// escape streak; repeating the same BSSID is a no-op.
    public mutating func setConnectedBssid(_ rawBssid: String?, at _: TimeInterval = 0) {
        let normalized = Self.normalizeBssid(rawBssid)
        guard normalized != connectedBssid else { return }
        connectedBssid = normalized
        resetEscapeStreak()
    }

    /// Clears all runtime anchor, mobile-BSSID, and connection state.
    public mutating func reset() {
        anchors.removeAll()
        anchorOrder.removeAll()
        mobileBssids.removeAll()
        mobileBssidOrder.removeAll()
        connectedBssid = nil
        resetEscapeStreak()
    }

    /// Evaluates one incoming `sample` at monotonic time `nowMonotonic` against the active
    /// Wi-Fi anchor state and updates learned anchors / escape tracking.
    public mutating func filter(_ sample: FixSample, nowMonotonic: TimeInterval) -> WifiAnchorVerdict {
        guard FixPolicy.isValidCoordinate(lat: sample.latitude, lon: sample.longitude) else {
            return .passThrough
        }
        if nowMonotonic - sample.monotonicSeconds > Self.maxSampleAgeSeconds {
            return .passThrough
        }
        guard let bssid = connectedBssid else {
            return .passThrough
        }
        if mobileBssids.contains(bssid) {
            touchMobileBssid(bssid)
            return .passThrough
        }

        let acc = validAccuracy(sample.accuracyMeters)
        let effSpeed = effectiveSpeed(sample)
        let isNonCoarse = acc != nil && (acc ?? .infinity) <= Self.maxEscapeAccuracyMeters
        let isFastEscape = isNonCoarse && effSpeed != nil && (effSpeed ?? 0) > Self.escapeSpeedMetersPerSecond
        let existing = touchAnchor(bssid)

        guard let existing, existing.isConfirmed else {
            return handleUnconfirmed(
                bssid: bssid,
                existing: existing,
                sample: sample,
                acc: acc,
                effSpeed: effSpeed,
                isNonCoarse: isNonCoarse,
                isFastEscape: isFastEscape,
                nowMonotonic: nowMonotonic
            )
        }
        return handleConfirmed(
            bssid: bssid,
            existing: existing,
            sample: sample,
            acc: acc,
            effSpeed: effSpeed,
            isNonCoarse: isNonCoarse,
            isFastEscape: isFastEscape
        )
    }

    private mutating func handleUnconfirmed(
        bssid: String,
        existing: WifiAnchor?,
        sample: FixSample,
        acc: Double?,
        effSpeed: Double?,
        isNonCoarse: Bool,
        isFastEscape: Bool,
        nowMonotonic: TimeInterval
    ) -> WifiAnchorVerdict {
        if isFastEscape {
            if advanceEscapeStreak(sample: sample, distanceFromAnchor: 0) {
                evictAndMarkMobile(bssid)
            }
            return .passThrough
        }
        if isNonCoarse {
            resetEscapeStreak()
        }

        if let acc, isGoodAnchorFix(acc: acc, effSpeed: effSpeed) {
            if let existing {
                let dist = distanceMeters(anchor: existing, sample: sample)
                let updated: WifiAnchor
                if dist <= Self.consistencyRadiusMeters {
                    updated = refineAnchor(
                        existing: existing,
                        lat: sample.latitude,
                        lon: sample.longitude,
                        accuracyMeters: acc
                    )
                } else {
                    updated = WifiAnchor(
                        latitude: sample.latitude,
                        longitude: sample.longitude,
                        accuracyMeters: acc,
                        learnedAtMonotonicSeconds: nowMonotonic,
                        confirmedFixes: 1
                    )
                }
                putAnchor(bssid, updated)
            } else {
                putAnchor(
                    bssid,
                    WifiAnchor(
                        latitude: sample.latitude,
                        longitude: sample.longitude,
                        accuracyMeters: acc,
                        learnedAtMonotonicSeconds: nowMonotonic,
                        confirmedFixes: 1
                    )
                )
            }
        }
        return .passThrough
    }

    private mutating func handleConfirmed(
        bssid: String,
        existing: WifiAnchor,
        sample: FixSample,
        acc: Double?,
        effSpeed: Double?,
        isNonCoarse: Bool,
        isFastEscape: Bool
    ) -> WifiAnchorVerdict {
        let dist = distanceMeters(anchor: existing, sample: sample)
        let jitterBand = max(Self.indoorJitterBandMeters, existing.accuracyMeters)
        if dist <= jitterBand && !isFastEscape {
            if isNonCoarse {
                resetEscapeStreak()
            }
            if let acc, isGoodAnchorFix(acc: acc, effSpeed: effSpeed), dist <= Self.consistencyRadiusMeters {
                putAnchor(
                    bssid,
                    refineAnchor(
                        existing: existing,
                        lat: sample.latitude,
                        lon: sample.longitude,
                        accuracyMeters: acc
                    )
                )
            }
            return .passThrough
        }

        guard isNonCoarse, let acc else {
            return .suppressed(existing)
        }
        return evaluateNonCoarseJump(
            bssid: bssid,
            existing: existing,
            sample: sample,
            acc: acc,
            dist: dist,
            isFastEscape: isFastEscape
        )
    }

    private mutating func evaluateNonCoarseJump(
        bssid: String,
        existing: WifiAnchor,
        sample: FixSample,
        acc: Double,
        dist: Double,
        isFastEscape: Bool
    ) -> WifiAnchorVerdict {
        if escapeStreak > 0, let prev = lastEscape, sample.monotonicSeconds <= prev.monotonicSeconds {
            return .suppressed(existing)
        }

        let farGoodAccuracy = dist > Self.escapeDistanceMeters && acc <= Self.maxAnchorAccuracyMeters
        let farProgressive = isProgressiveFarEscape(sample: sample, distFromAnchor: dist)
        if isFastEscape || farGoodAccuracy || farProgressive {
            if advanceEscapeStreak(sample: sample, distanceFromAnchor: dist) {
                evictAndMarkMobile(bssid)
                return .passThrough
            }
            return .suppressed(existing)
        }

        resetEscapeStreak()
        return .suppressed(existing)
    }

    private func isProgressiveFarEscape(sample: FixSample, distFromAnchor: Double) -> Bool {
        guard distFromAnchor > Self.escapeDistanceMeters else { return false }
        guard escapeStreak > 0, let prev = lastEscape else { return true }
        if sample.monotonicSeconds - prev.monotonicSeconds > Self.escapeStreakMaxGapSeconds {
            return true
        }
        let step = FixPolicy.haversineMeters(
            lat1: prev.latitude,
            lon1: prev.longitude,
            lat2: sample.latitude,
            lon2: sample.longitude
        )
        return step >= Self.progressiveStepMeters && distFromAnchor > prev.distanceFromAnchorMeters
    }

    private mutating func advanceEscapeStreak(sample: FixSample, distanceFromAnchor: Double) -> Bool {
        if escapeStreak > 0, let prev = lastEscape, sample.monotonicSeconds <= prev.monotonicSeconds {
            return false
        }
        let withinGap: Bool
        if let prev = lastEscape {
            withinGap = (sample.monotonicSeconds - prev.monotonicSeconds) <= Self.escapeStreakMaxGapSeconds
        } else {
            withinGap = false
        }
        escapeStreak = (escapeStreak > 0 && withinGap) ? (escapeStreak + 1) : 1
        lastEscape = EscapeObservation(
            latitude: sample.latitude,
            longitude: sample.longitude,
            distanceFromAnchorMeters: distanceFromAnchor,
            monotonicSeconds: sample.monotonicSeconds
        )
        return escapeStreak >= Self.escapeStreakRequired
    }

    private mutating func evictAndMarkMobile(_ bssid: String) {
        anchors.removeValue(forKey: bssid)
        anchorOrder.removeAll { $0 == bssid }
        touchMobileBssid(bssid)
        resetEscapeStreak()
    }

    private mutating func resetEscapeStreak() {
        escapeStreak = 0
        lastEscape = nil
    }

    private mutating func touchAnchor(_ bssid: String) -> WifiAnchor? {
        guard let existing = anchors[bssid] else { return nil }
        anchorOrder.removeAll { $0 == bssid }
        anchorOrder.append(bssid)
        return existing
    }

    private mutating func putAnchor(_ bssid: String, _ anchor: WifiAnchor) {
        anchors[bssid] = anchor
        anchorOrder.removeAll { $0 == bssid }
        anchorOrder.append(bssid)
        while anchorOrder.count > Self.maxAnchors {
            let eldest = anchorOrder.removeFirst()
            anchors.removeValue(forKey: eldest)
        }
    }

    private mutating func touchMobileBssid(_ bssid: String) {
        mobileBssids.insert(bssid)
        mobileBssidOrder.removeAll { $0 == bssid }
        mobileBssidOrder.append(bssid)
        while mobileBssidOrder.count > Self.maxMobileBssids {
            let eldest = mobileBssidOrder.removeFirst()
            mobileBssids.remove(eldest)
        }
    }

    private func isGoodAnchorFix(acc: Double?, effSpeed: Double?) -> Bool {
        guard let acc, acc <= Self.maxAnchorAccuracyMeters else { return false }
        if let effSpeed {
            return effSpeed <= Self.maxStationarySpeedMetersPerSecond
        }
        return true
    }

    private func validAccuracy(_ raw: Double?) -> Double? {
        guard let raw, raw.isFinite, raw >= 0 else { return nil }
        return raw
    }

    private func effectiveSpeed(_ sample: FixSample) -> Double? {
        guard let speed = sample.speedMetersPerSecond, speed.isFinite, speed >= 0 else {
            return nil
        }
        let unc: Double
        if let sAcc = sample.speedAccuracyMetersPerSecond, sAcc.isFinite, sAcc >= 0 {
            unc = sAcc
        } else {
            unc = 0
        }
        return max(0, speed - unc)
    }

    private func distanceMeters(anchor: WifiAnchor, sample: FixSample) -> Double {
        FixPolicy.haversineMeters(
            lat1: anchor.latitude,
            lon1: anchor.longitude,
            lat2: sample.latitude,
            lon2: sample.longitude
        )
    }

    private func refineAnchor(
        existing: WifiAnchor,
        lat: Double,
        lon: Double,
        accuracyMeters: Double
    ) -> WifiAnchor {
        let existingSamples = Double(min(existing.confirmedFixes, Self.maxSmoothingSamples))
        let existingSigma = max(existing.accuracyMeters, Self.minWeightAccuracyMeters)
        let sampleSigma = max(accuracyMeters, Self.minWeightAccuracyMeters)
        let wExisting = existingSamples / (existingSigma * existingSigma)
        let wSample = 1.0 / (sampleSigma * sampleSigma)
        let blendedLat = (existing.latitude * wExisting + lat * wSample) / (wExisting + wSample)
        let blendedLon = blendLongitude(lon1: existing.longitude, lon2: lon, w1: wExisting, w2: wSample)
        return WifiAnchor(
            latitude: blendedLat,
            longitude: blendedLon,
            accuracyMeters: min(existing.accuracyMeters, accuracyMeters),
            learnedAtMonotonicSeconds: existing.learnedAtMonotonicSeconds,
            confirmedFixes: existing.confirmedFixes + 1
        )
    }

    private func blendLongitude(lon1: Double, lon2: Double, w1: Double, w2: Double) -> Double {
        var delta = lon2 - lon1
        if delta > 180.0 { delta -= 360.0 }
        if delta < -180.0 { delta += 360.0 }
        var blended = lon1 + delta * (w2 / (w1 + w2))
        if blended > 180.0 { blended -= 360.0 }
        if blended < -180.0 { blended += 360.0 }
        return blended
    }
}
